#!/usr/bin/env python3
"""One-time CloudShell -> one EC2 staging directory, using existing SSM access.

Only reviewed source/public masters belong here: Run Command retains its input.
No credentials, deployment replacement, builds, DB access or remote deletion.
"""
import argparse
import base64
import gzip
import hashlib
import inspect
import io
import re
import tarfile
import time
import uuid
from pathlib import Path, PurePosixPath

MAX_COMPRESSED, MAX_EXPANDED, MAX_FILES, CHUNK = 5 * 1024**2, 30 * 1024**2, 3000, 24 * 1024
FIXED = frozenset("""Dockerfile .dockerignore build.gradle settings.gradle gradlew
gradle/wrapper/gradle-wrapper.jar gradle/wrapper/gradle-wrapper.properties
src/main/resources/application.properties src/main/resources/application-ai.properties
src/main/resources/application-cloud.properties
src/main/resources/data/food-catalog-review-v1.json
src/main/resources/data/food-identities-review-v1.json src/main/resources/data/food-identities-v1.json
src/main/resources/prompts/ai-food-vision-system.txt src/main/resources/prompts/ai-health-chat-system.txt
src/main/resources/prompts/ai-health-feedback-system.txt
deploy/README.md deploy/Caddyfile deploy/Caddyfile.ip deploy/compose.yaml deploy/compose.caddy-ip.yaml deploy/compose.apis.yaml deploy/compose.catalog.yaml
deploy/aws/README.md deploy/aws/ec2-dev.yaml deploy/scripts/entrypoint.sh
deploy/scripts/EmptyDatabaseBootstrap.java deploy/scripts/init-secrets.sh
deploy/scripts/install-docker-plugins.sh
deploy/scripts/bootstrap-empty-db.sh deploy/scripts/transfer-bundle.py
deploy/scripts/api-secret-envelope.py
deploy/scripts/deploy-menu-catalog.py
deploy/tests/DockerContextAllowlistTest.java deploy/tests/test_transfer_bundle.py
deploy/tests/test_compose_apis.py deploy/tests/test_api_secret_envelope.py
deploy/tests/test_compose_catalog.py deploy/tests/test_deploy_menu_catalog.py
import/data/food-master-v1.csv import/data/exercise-master-v1.csv""".split())
REQUIRED = frozenset(("Dockerfile", ".dockerignore", "build.gradle", "settings.gradle", "gradlew",
                      "import/data/food-master-v1.csv", "import/data/exercise-master-v1.csv"))


def validate_bundle(data):
    """Validate bounded decompression and file-only paths before any writes/AWS call."""
    if not 0 < len(data) <= MAX_COMPRESSED:
        raise ValueError("Bundle exceeds compressed limit")
    with gzip.GzipFile(fileobj=io.BytesIO(data)) as stream:
        raw = stream.read(MAX_EXPANDED + 1)
    if len(raw) > MAX_EXPANDED:
        raise ValueError("Bundle exceeds expanded limit")
    names, size = set(), 0
    with tarfile.open(fileobj=io.BytesIO(raw), mode="r:") as archive:
        for member in archive:
            name, path = member.name, PurePosixPath(member.name)
            if (not member.isfile() or member.issparse() or name in names or path.is_absolute()
                    or path.as_posix() != name or any(x in ("", ".", "..") for x in name.split("/"))):
                raise ValueError("Unsafe or duplicate archive member")
            if name not in FIXED and not re.fullmatch(r"src/main/java/com/example/myserver/[A-Za-z0-9_/]+\.java", name):
                raise ValueError("Member outside deployment allowlist")
            names.add(name)
            size += member.size
            if len(names) > MAX_FILES or size > MAX_EXPANDED or member.size <= 0:
                raise ValueError("Invalid member size/count")
    if not REQUIRED <= names:
        raise ValueError("Required bundle files missing")
    return raw, sorted(names)


def remote_prelude():
    # The exact same validator runs locally and on EC2; no separate permissive tar extraction.
    return ("import base64,gzip,hashlib,io,os,re,tarfile\nfrom pathlib import Path,PurePosixPath\n"
            + f"MAX_COMPRESSED={MAX_COMPRESSED};MAX_EXPANDED={MAX_EXPANDED};MAX_FILES={MAX_FILES}\n"
            + f"FIXED=frozenset({sorted(FIXED)!r});REQUIRED=frozenset({sorted(REQUIRED)!r})\n"
            + inspect.getsource(validate_bundle) + "\nos.umask(0o077)\n")


def run_command(client, script, sleep=time.sleep):
    command = "python3 -I - <<'MORROW_TRANSFER'\n" + script + "\nMORROW_TRANSFER"
    if len(command.encode()) > 48 * 1024:
        raise ValueError("SSM payload exceeds local safety limit")
    result = client.send_command(DocumentName="AWS-RunShellScript", InstanceIds=[client.target],
                                 Parameters={"commands": [command], "executionTimeout": ["60"]},
                                 TimeoutSeconds=60, Comment="Morrow initial source staging")
    command_id = result["Command"]["CommandId"]
    for _ in range(90):
        try:
            invocation = client.get_command_invocation(CommandId=command_id, InstanceId=client.target)
        except Exception as error:
            if getattr(error, "response", {}).get("Error", {}).get("Code") != "InvocationDoesNotExist":
                raise RuntimeError("SSM invocation lookup failed") from None
        else:
            status = invocation["Status"]
            if status == "Success":
                if invocation["ResponseCode"] != 0:
                    raise RuntimeError("Remote command returned nonzero status")
                return
            if status not in ("Pending", "InProgress", "Delayed"):
                raise RuntimeError("Remote transfer command failed")
        sleep(2)
    raise RuntimeError("Remote transfer command did not finish in time")


def transfer(client, data, expected_sha, sleep=time.sleep):
    validate_bundle(data)
    if not re.fullmatch(r"[a-f0-9]{64}", expected_sha) or hashlib.sha256(data).hexdigest() != expected_sha:
        raise ValueError("Bundle SHA-256 mismatch")
    stage = "/opt/morrow/incoming/" + uuid.uuid4().hex
    common = remote_prelude() + f"stage=Path({stage!r})\n"
    run_command(client, common + """
for parent in (Path('/opt/morrow'), Path('/opt/morrow/incoming')):
    if parent.is_symlink() or (parent.exists() and not parent.is_dir()): raise ValueError('Unsafe parent')
    parent.mkdir(mode=0o700, exist_ok=True)
stage.mkdir(mode=0o700)
(stage/'chunks').mkdir(mode=0o700)
""", sleep)
    count = (len(data) + CHUNK - 1) // CHUNK
    for index in range(count):
        chunk = data[index * CHUNK:(index + 1) * CHUNK]
        code = common + f"part=base64.b64decode({base64.b64encode(chunk).decode()!r},validate=True)\n"
        code += f"expected={hashlib.sha256(chunk).hexdigest()!r};path=stage/'chunks'/{str(index).zfill(6)!r}\n"
        code += """
if stage.is_symlink() or (stage/'chunks').is_symlink(): raise ValueError('Unsafe staging path')
if hashlib.sha256(part).hexdigest()!=expected: raise ValueError('Chunk checksum mismatch')
if path.exists() or path.is_symlink():
    if path.is_symlink() or not path.is_file() or path.read_bytes()!=part: raise ValueError('Chunk collision')
else:
    with path.open('xb') as output: output.write(part)
"""
        run_command(client, code, sleep)
    run_command(client, common + f"count={count};expected={expected_sha!r};size={len(data)}\n" + """
chunks=stage/'chunks'
if stage.is_symlink() or chunks.is_symlink(): raise ValueError('Unsafe staging path')
parts=[chunks/f'{i:06d}' for i in range(count)]
if set(chunks.iterdir())!=set(parts) or any(p.is_symlink() or not p.is_file() for p in parts): raise ValueError('Invalid chunks')
if sum(p.stat().st_size for p in parts)!=size or size>MAX_COMPRESSED: raise ValueError('Invalid bundle size')
data=b''.join(p.read_bytes() for p in parts)
if hashlib.sha256(data).hexdigest()!=expected: raise ValueError('Bundle checksum mismatch')
raw,names=validate_bundle(data)
destination=stage/'source'
destination.mkdir(mode=0o700)
with tarfile.open(fileobj=io.BytesIO(raw), mode='r:') as archive:
    for name in names:
        path=destination/name
        path.parent.mkdir(mode=0o700, parents=True, exist_ok=True)
        with archive.extractfile(name) as source, path.open('xb') as output: output.write(source.read())
        path.chmod(0o755 if name=='gradlew' else 0o644)
print('Verified staging only:',len(names),'files; sha256',expected)
""", sleep)
    return stage + "/source"


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--bundle", type=Path, required=True)
    parser.add_argument("--sha256", required=True)
    parser.add_argument("--instance-id", required=True)
    parser.add_argument("--region", default="ap-southeast-2")
    parser.add_argument("--confirm-new-staging", action="store_true", required=True)
    args = parser.parse_args()
    if not re.fullmatch(r"i-(?:[a-f0-9]{8}|[a-f0-9]{17})", args.instance_id):
        parser.error("A single explicit EC2 instance ID is required")
    if args.bundle.is_symlink() or not args.bundle.is_file() or args.bundle.stat().st_size > MAX_COMPRESSED:
        parser.error("Use a regular bundle file, at most 5 MiB")
    data = args.bundle.read_bytes()
    validate_bundle(data)
    if hashlib.sha256(data).hexdigest() != args.sha256:
        parser.error("Bundle SHA-256 mismatch")
    import boto3  # CloudShell provides this; never imported by the offline tests.
    client = boto3.client("ssm", region_name=args.region)
    client.target = args.instance_id
    print(transfer(client, data, args.sha256))


if __name__ == "__main__":
    try:
        main()
    except Exception:
        raise SystemExit("Transfer failed. Payloads are not printed; inspect the new staging directory before retrying.") from None
