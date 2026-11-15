#!/usr/bin/env python3
"""Encrypt three approved API keys locally; install ciphertext on the Linux host.

No provider calls. Plaintext exists only in memory/subprocess stdin, never files
or output. Existing DB/JWT/API secrets are never overwritten.
"""
import argparse
import hashlib
import json
import os
import re
import stat
import subprocess
import xml.etree.ElementTree as ET
from pathlib import Path

KEYS = frozenset(("OPENAI_API_KEY", "GOOGLE_PLACES_API_KEY", "KSPO_API_KEY"))
SECRETS = Path("/opt/morrow/secrets")
RECEIVER_PATH = re.compile(r"/opt/morrow/incoming/api-receiver-[A-Za-z0-9_-]{6,64}/recipient\.key")


def read_bounded(path, limit):
    path = Path(path)
    if path.is_symlink() or not path.is_file() or path.stat().st_size > limit:
        raise ValueError("Invalid input file")
    with path.open("rb") as source:
        result = source.read(limit + 1)
    if not 0 < len(result) <= limit:
        raise ValueError("Invalid input length")
    return result


def checked_value(value):
    if not isinstance(value, str) or any(ord(c) < 32 or ord(c) == 127 for c in value):
        raise ValueError("Invalid key value")
    value = value.strip()
    if (not 8 <= len(value) <= 4096 or any(c.isspace() or not 33 <= ord(c) <= 126 for c in value)
            or value.startswith(("${", "$", "<"))):
        raise ValueError("Invalid key value")
    return value


def extract_keys(xml):
    if (not 0 < len(xml) <= 2 * 1024**2 or b"\x00" in xml
            or re.search(br"<!\s*(?:DOCTYPE|ENTITY)\b", xml, re.I)):
        raise ValueError("Invalid XML input")
    keys = {}
    for element in ET.fromstring(xml).iter("env"):
        name = element.get("name")
        if name not in KEYS:
            continue
        value = checked_value(element.get("value"))
        if name in keys and keys[name] != value:
            raise ValueError("Conflicting API key definitions")
        keys[name] = value
    if keys.keys() != KEYS:
        raise ValueError("Required API keys missing")
    return keys


def no_duplicates(pairs):
    result = {}
    for name, value in pairs:
        if name in result:
            raise ValueError("Duplicate envelope field")
        result[name] = value
    return result


def decode_envelope(plaintext):
    if not 0 < len(plaintext) <= 16 * 1024:
        raise ValueError("Invalid envelope length")
    document = json.loads(plaintext.decode("utf-8"), object_pairs_hook=no_duplicates)
    if (not isinstance(document, dict) or document.keys() != KEYS | {"version"}
            or type(document["version"]) is not int or document["version"] != 1):
        raise ValueError("Invalid envelope shape/version")
    return {name: checked_value(document[name]) for name in sorted(KEYS)}


def openssl(arguments, data):
    result = subprocess.run(["openssl", "cms", *arguments], input=data, capture_output=True,
                            check=False, timeout=30)
    if result.returncode != 0:
        raise ValueError("CMS operation failed")
    return result.stdout


def encrypt(xml_path, certificate_path, output_path):
    keys = extract_keys(read_bounded(xml_path, 2 * 1024**2))
    read_bounded(certificate_path, 64 * 1024)  # Only the public recipient certificate.
    output_path = Path(output_path)
    if output_path.suffix != ".cms":
        raise ValueError("Expected a new .cms output")
    plaintext = json.dumps({"version": 1, **keys}, separators=(",", ":")).encode()
    ciphertext = openssl(["-encrypt", "-aes-256-gcm", "-binary", "-outform", "DER",
                          "-recip", str(certificate_path)], plaintext)
    descriptor = os.open(output_path, os.O_WRONLY | os.O_CREAT | os.O_EXCL | os.O_NOFOLLOW, 0o600)
    with os.fdopen(descriptor, "wb") as output:
        os.fchmod(output.fileno(), 0o600)
        output.write(ciphertext)
    return hashlib.sha256(ciphertext).hexdigest()


def decrypt(ciphertext, private_key_path, expected_sha):
    if (not 0 < len(ciphertext) <= 64 * 1024 or not re.fullmatch(r"[0-9a-f]{64}", expected_sha)
            or hashlib.sha256(ciphertext).hexdigest() != expected_sha):
        raise ValueError("Ciphertext checksum/length mismatch")
    metadata = openssl(["-cmsout", "-print", "-inform", "DER"], ciphertext)
    if (not re.search(rb"contentType:\s+id-smime-ct-authEnvelopedData\s+\(", metadata)
            or not re.search(rb"algorithm:\s+aes-256-gcm\s+\(", metadata)):
        raise ValueError("Expected authenticated AES-256-GCM envelope")
    read_bounded(private_key_path, 64 * 1024)
    plaintext = openssl(["-decrypt", "-binary", "-inform", "DER", "-inkey", str(private_key_path)], ciphertext)
    return decode_envelope(plaintext)


def store_new_keys(keys, directory=SECRETS, owner=(10001, 10001)):
    if not isinstance(keys, dict) or keys.keys() != KEYS:
        raise ValueError("Invalid key set")
    values = {name: checked_value(keys[name]).encode() for name in sorted(KEYS)}
    directory = Path(directory)
    if (not directory.is_absolute() or directory.is_symlink() or not directory.is_dir()
            or directory.resolve() != directory or directory.stat().st_mode & 0o022):
        raise ValueError("Unsafe secrets directory")
    paths = {name: directory / name for name in values}
    if any(path.exists() or path.is_symlink() for path in paths.values()):
        raise ValueError("API secret already exists; nothing overwritten")
    # All collisions are checked before any creation; O_EXCL also defeats races.
    # On filesystem failure, review newly created files manually before retrying.
    for name, path in paths.items():
        descriptor = os.open(path, os.O_WRONLY | os.O_CREAT | os.O_EXCL | os.O_NOFOLLOW, 0o400)
        with os.fdopen(descriptor, "wb") as output:
            os.fchmod(output.fileno(), 0o400)
            if owner is not None:
                os.fchown(output.fileno(), *owner)
            output.write(values[name])


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    modes = parser.add_subparsers(dest="mode", required=True)
    local = modes.add_parser("encrypt")
    local.add_argument("--workspace-xml", type=Path, required=True)
    local.add_argument("--certificate", type=Path, required=True)
    local.add_argument("--output", type=Path, required=True)
    server = modes.add_parser("install")
    server.add_argument("--ciphertext", type=Path, required=True)
    server.add_argument("--sha256", required=True)
    server.add_argument("--receiver-key", type=Path, required=True)
    args = parser.parse_args()
    if args.mode == "encrypt":
        print("Created encrypted envelope; sha256:", encrypt(args.workspace_xml, args.certificate, args.output))
    else:
        if os.geteuid() != 0:
            raise ValueError("Root required on the Linux server")
        if SECRETS.stat().st_uid != 0:
            raise ValueError("Secrets directory must be root-owned")
        key = args.receiver_key
        if (not RECEIVER_PATH.fullmatch(str(key))
                or key.is_symlink() or key.resolve() != key
                or key.stat().st_uid != 0 or stat.S_IMODE(key.stat().st_mode) != 0o400):
            raise ValueError("Unsafe receiver key path/permissions")
        keys = decrypt(read_bounded(args.ciphertext, 64 * 1024), key, args.sha256)
        store_new_keys(keys)
        print("Installed three new API secret files; existing DB/JWT files unchanged.")


if __name__ == "__main__":
    try:
        main()
    except Exception:
        raise SystemExit("API secret operation failed. Values and provider errors are not displayed.") from None
