#!/usr/bin/env python3
"""Explicit CloudShell -> existing Morrow app catalog deployment.

Transfers only reviewed catalog facts and the pinned read-only overlay. SSM keeps
command input: never use this tool for keys, records, photographs or DB dumps.
No provider requests, schema updates, image builds or DB restarts are performed.
"""
import argparse
import base64
import gzip
import hashlib
import inspect
import io
import json
import os
import re
import subprocess
import time
import uuid
from pathlib import Path

MAX_RAW, MAX_PACKED, CHUNK = 8 * 1024**2, 2 * 1024**2, 24 * 1024
OVERLAY_SHA = "563e791f24117b5a4af97c43f0694f8d8166908c845f647b65bb011248d84e06"
PLACEHOLDER = "${MORROW_MENU_CATALOG_FILE:?Set MORROW_MENU_CATALOG_FILE to the validated catalog JSON file}"
STATE = "/opt/morrow/catalogs"
SOURCE_PATTERN = r"/opt/morrow/incoming/[a-f0-9]{32}/source"


def bounded_file(path, limit):
    path = Path(path)
    if path.is_symlink() or not path.is_file() or not 0 < path.stat().st_size <= limit:
        raise ValueError("Invalid regular input file")
    with path.open("rb") as stream:
        data = stream.read(limit + 1)
    if not 0 < len(data) <= limit:
        raise ValueError("Input limit exceeded")
    return data


def validate_catalog(data, sha):
    if (not 0 < len(data) <= MAX_RAW or not re.fullmatch(r"[a-f0-9]{64}", sha)
            or hashlib.sha256(data).hexdigest() != sha):
        raise ValueError("Catalog checksum/size mismatch")
    document = json.loads(data)
    if (not isinstance(document, dict) or document.get("schemaVersion") != 2
            or not isinstance(document.get("menus"), list) or not document["menus"]):
        raise ValueError("Expected a reviewed schema 2 menu catalog")


def checked_report(report, sha):
    keys = ("activePlaceMenuEntryCount", "activeBrandMenuEntryCount")
    if (not isinstance(report, dict) or report.get("valid") is not True or report.get("sha256") != sha
            or any(type(report.get(key)) is not int or report[key] < 0 for key in keys)
            or sum(report[key] for key in keys) <= 0):
        raise ValueError("Catalog has no eligible active menus or validation failed")
    return {key: report.get(key) for key in ("catalogVersion", "asOfDate", "sha256", "eligibleMenuCount",
            "expiredMenuCount", "activeBrandMenuScopeCount", *keys)}


def command(args, env=None):
    result = subprocess.run(args, env=env, capture_output=True, text=True, timeout=240, check=False)
    if result.returncode:
        raise RuntimeError("Host command failed; output withheld")
    return result.stdout


def apply_catalog(stage, source, sha, overlay):
    """Runs only on the host; offline Java validation precedes any app change."""
    stage, source = Path(stage), Path(source)
    if (not re.fullmatch(SOURCE_PATTERN, str(source)) or source.resolve() != source
            or stage.parent != Path(STATE) or not re.fullmatch(r"[a-f0-9]{32}", stage.name)
            or stage.resolve() != stage or stage.is_symlink()):
        raise ValueError("Unexpected deployment path")
    if hashlib.sha256(overlay).hexdigest() != OVERLAY_SHA:
        raise ValueError("Unexpected catalog overlay")
    original = [str(source / "deploy" / name) for name in
                ("compose.yaml", "compose.caddy-ip.yaml", "compose.apis.yaml")]
    if any(Path(name).resolve() != Path(name) or not Path(name).is_file() for name in original):
        raise ValueError("Missing existing deployment configuration")
    labels = json.loads(command(["docker", "inspect", "--format", "{{json .Config.Labels}}", "morrow-app-1"]))
    if (labels.get("com.docker.compose.project") != "morrow"
            or labels.get("com.docker.compose.service") != "app"
            or labels.get("com.docker.compose.project.config_files", "").split(",") != original):
        # Deliberately first-apply only: never guess an existing catalog/other operator overlay.
        raise ValueError("Existing app configuration differs; explicit review required")
    image = command(["docker", "inspect", "--format", "{{.Image}}", "morrow-app-1"]).strip()
    if not re.fullmatch(r"sha256:[a-f0-9]{64}", image):
        raise ValueError("Invalid existing app image identity")
    if command(["docker", "image", "inspect", "--format", "{{.Id}}", "morrow-server:local"]).strip() != image:
        raise ValueError("Existing app image tag changed; explicit review required")
    catalog = stage / "official-menu-catalog.json"
    raw = bounded_file(catalog, MAX_RAW)
    validate_catalog(raw, sha)
    report = json.loads(command(["docker", "run", "--rm", "--network", "none", "--read-only",
        "--cap-drop", "ALL", "--security-opt", "no-new-privileges", "--memory", "256m",
        "--mount", f"type=bind,source={catalog},target=/opt/morrow/catalog.json,readonly",
        "--entrypoint", "java", image, "-Xmx128m",
        "-Dloader.main=com.example.myserver.service.places.MenuCatalogValidationCommand",
        "-cp", "/opt/morrow/app.jar", "org.springframework.boot.loader.launch.PropertiesLauncher",
        "/opt/morrow/catalog.json"]))
    safe_report = checked_report(report, sha)
    environment = json.loads(command(["docker", "inspect", "--format", "{{json .Config.Env}}", "morrow-caddy-1"]))
    addresses = [value.split("=", 1)[1] for value in environment if value.startswith("SITE_ADDRESS=")]
    if len(addresses) != 1 or not re.fullmatch(r"[A-Za-z0-9.-]{1,253}", addresses[0]):
        raise ValueError("Expected one existing public SITE_ADDRESS")
    rendered = overlay.decode("utf-8").replace(PLACEHOLDER, str(catalog))
    if PLACEHOLDER in rendered or "${" in rendered or rendered == overlay.decode("utf-8"):
        raise ValueError("Overlay path replacement failed")
    overlay_path = stage / "compose.catalog.yaml"
    with overlay_path.open("x", encoding="utf-8") as output:
        output.write(rendered)
    overlay_path.chmod(0o444)
    env = dict(os.environ, SITE_ADDRESS=addresses[0], COMPOSE_DISABLE_ENV_FILE="1")
    base = ["docker", "compose", "--project-name", "morrow", "--project-directory", str(source / "deploy")]
    for name in original:
        base += ["-f", name]
    action = ["up", "-d", "--no-deps", "--no-build", "--pull", "never", "--wait", "--wait-timeout", "180", "app"]
    try:
        command(base + ["-f", str(overlay_path)] + action, env)
        actual = json.loads(command(["docker", "inspect", "--format", "{{json .Config.Labels}}", "morrow-app-1"]))
        if (actual.get("com.docker.compose.project") != "morrow" or actual.get("com.docker.compose.service") != "app"
                or actual.get("com.docker.compose.project.config_files", "").split(",") != original + [str(overlay_path)]):
            raise ValueError("Runtime configuration chain not confirmed")
        mounts = json.loads(command(["docker", "inspect", "--format", "{{json .Mounts}}", "morrow-app-1"]))
        selected = [mount for mount in mounts if mount.get("Destination") == "/opt/morrow/catalog.json"]
        if len(selected) != 1 or selected[0].get("Source") != str(catalog) or selected[0].get("RW") is not False:
            raise ValueError("Runtime read-only catalog mount not confirmed")
        healthy = json.loads(command(["docker", "exec", "morrow-app-1", "curl", "--fail", "--silent",
                                      "--max-time", "5", "http://127.0.0.1:8080/healthz"]))
        if healthy != {"status": "UP"}:
            raise ValueError("Readiness not confirmed")
    except Exception:
        try:
            command(base + action, env)
        except Exception:
            raise RuntimeError("Activation and rollback failed; inspect the app, no DB/key changes made") from None
        raise RuntimeError("Activation failed; previous app configuration restored") from None
    return {"status": "APPLIED", "catalogFile": str(catalog), "overlayFile": str(overlay_path), **safe_report}


def remote_prelude():
    return ("import base64,gzip,hashlib,io,json,os,re,subprocess\nfrom pathlib import Path\n"
            + f"MAX_RAW={MAX_RAW};MAX_PACKED={MAX_PACKED};CHUNK={CHUNK};OVERLAY_SHA={OVERLAY_SHA!r};PLACEHOLDER={PLACEHOLDER!r};STATE={STATE!r};SOURCE_PATTERN={SOURCE_PATTERN!r}\n"
            + "\n".join(inspect.getsource(fn) for fn in (bounded_file, validate_catalog, checked_report, command, apply_catalog))
            + "\nif os.geteuid()!=0: raise SystemExit('Root SSM host execution required')\nos.umask(0o077)\n")


def run_command(client, script, sleep=time.sleep):
    program = "python3 -I - <<'MORROW_CATALOG'\n" + script + "\nMORROW_CATALOG"
    if len(program.encode()) > 48 * 1024:
        raise ValueError("SSM command exceeds size limit")
    result = client.send_command(DocumentName="AWS-RunShellScript", InstanceIds=[client.target],
        Parameters={"commands": [program], "executionTimeout": ["600"]}, TimeoutSeconds=60,
        Comment="Morrow reviewed catalog deployment; preserve records")
    identifier = result["Command"]["CommandId"]
    for _ in range(310):
        try:
            invocation = client.get_command_invocation(CommandId=identifier, InstanceId=client.target)
        except Exception as error:
            if getattr(error, "response", {}).get("Error", {}).get("Code") != "InvocationDoesNotExist":
                raise RuntimeError("SSM lookup failed; output withheld") from None
        else:
            if invocation["Status"] == "Success" and invocation["ResponseCode"] == 0:
                return invocation.get("StandardOutputContent", "")
            if invocation["Status"] not in ("Pending", "InProgress", "Delayed"):
                raise RuntimeError("SSM command failed; output withheld")
        sleep(2)
    raise RuntimeError("SSM operation timed out; inspect the app before retrying")


def deploy(client, raw, sha, overlay, source, sleep=time.sleep):
    validate_catalog(raw, sha)
    if hashlib.sha256(overlay).hexdigest() != OVERLAY_SHA or not re.fullmatch(SOURCE_PATTERN, source):
        raise ValueError("Unexpected overlay or source directory")
    packed = gzip.compress(raw, mtime=0)
    if len(packed) > MAX_PACKED:
        raise ValueError("Compressed catalog too large")
    stage = STATE + "/" + uuid.uuid4().hex
    prelude = remote_prelude() + f"stage=Path({stage!r})\n"
    run_command(client, prelude + """
parent=Path(STATE)
if parent.resolve()!=parent or parent.is_symlink() or parent.exists() and not parent.is_dir(): raise ValueError('Unsafe catalog parent')
if not parent.exists():
    parent.mkdir(mode=0o755)
    parent.chmod(0o755)
stage.mkdir(mode=0o755)
stage.chmod(0o755)
(stage/'chunks').mkdir(mode=0o700)
""", sleep)
    count = (len(packed) + CHUNK - 1) // CHUNK
    for index in range(count):
        part = packed[index * CHUNK:(index + 1) * CHUNK]
        code = prelude + f"part=base64.b64decode({base64.b64encode(part).decode()!r},validate=True)\n"
        code += f"expected={hashlib.sha256(part).hexdigest()!r};target=stage/'chunks'/{str(index).zfill(6)!r}\n"
        code += "if stage.resolve()!=stage or target.parent.is_symlink() or hashlib.sha256(part).hexdigest()!=expected: raise ValueError('Unsafe chunk')\nwith target.open('xb') as out: out.write(part)\n"
        run_command(client, code, sleep)
    final = prelude + f"count={count};expected={sha!r};source={source!r};overlay=base64.b64decode({base64.b64encode(overlay).decode()!r},validate=True)\n"
    final += """
chunks=stage/'chunks'
parts=[chunks/f'{i:06d}' for i in range(count)]
if stage.resolve()!=stage or chunks.is_symlink() or set(chunks.iterdir())!=set(parts) or any(p.is_symlink() or not p.is_file() for p in parts): raise ValueError('Unsafe transferred chunks')
if sum(p.stat().st_size for p in parts)>MAX_PACKED or any(p.stat().st_size>CHUNK for p in parts): raise ValueError('Transferred chunk size limit')
with gzip.GzipFile(fileobj=io.BytesIO(b''.join(p.read_bytes() for p in parts))) as stream: raw=stream.read(MAX_RAW+1)
validate_catalog(raw,expected)
with (stage/'official-menu-catalog.json').open('xb') as out: out.write(raw)
(stage/'official-menu-catalog.json').chmod(0o444)
print(json.dumps(apply_catalog(stage,source,expected,overlay),ensure_ascii=False))
"""
    return checked_deployment_output(run_command(client, final, sleep), sha)


def checked_deployment_output(text, sha):
    result = json.loads(text)
    if result.get("status") != "APPLIED":
        raise ValueError("Missing deployment confirmation")
    checked_report(dict(result, valid=True), sha)
    return result


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    for flag in ("catalog", "sha256", "instance-id", "compose-directory", "overlay-file"):
        parser.add_argument("--" + flag, required=True)
    parser.add_argument("--region", default="ap-southeast-2")
    parser.add_argument("--confirm-preserve-data", action="store_true", required=True)
    args = parser.parse_args()
    if not re.fullmatch(r"i-(?:[a-f0-9]{8}|[a-f0-9]{17})", args.instance_id):
        raise ValueError("One explicit EC2 instance required")
    raw, overlay = bounded_file(args.catalog, MAX_RAW), bounded_file(args.overlay_file, 4096)
    validate_catalog(raw, args.sha256)
    if hashlib.sha256(overlay).hexdigest() != OVERLAY_SHA or not re.fullmatch(SOURCE_PATTERN, args.compose_directory):
        raise ValueError("Invalid deployment configuration")
    import boto3  # Existing CloudShell credentials only; not imported by offline tests.
    client = boto3.client("ssm", region_name=args.region)
    client.target = args.instance_id
    print(json.dumps(deploy(client, raw, args.sha256, overlay, args.compose_directory), ensure_ascii=False, indent=2))


if __name__ == "__main__":
    try:
        main()
    except Exception:
        raise SystemExit("Catalog deployment not confirmed. No provider/DB/key operations requested; inspect the app before retrying. Details withheld.") from None
