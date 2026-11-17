"""Synthetic catalog/files and mocked SSM/Docker only; no credentials or network."""
import base64
import hashlib
import importlib.util
import json
import os
import re
import subprocess
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

SCRIPT = Path(__file__).resolve().parents[1] / "scripts/deploy-menu-catalog.py"
SPEC = importlib.util.spec_from_file_location("catalog_deploy", SCRIPT)
deploy = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(deploy)
OVERLAY = (SCRIPT.parents[1] / "compose.catalog.yaml").read_bytes()
RAW = b'{"schemaVersion":2,"menus":[{"id":"synthetic-menu"}]}'
SHA = hashlib.sha256(RAW).hexdigest()
SOURCE = "/opt/morrow/incoming/" + "a" * 32 + "/source"


def report(sha=SHA, count=1):
    return {"valid": True, "sha256": sha, "activePlaceMenuEntryCount": 0,
            "activeBrandMenuEntryCount": count, "catalogVersion": "SYNTHETIC",
            "asOfDate": "2026-01-01", "eligibleMenuCount": count,
            "expiredMenuCount": 1, "activeBrandMenuScopeCount": 1}


class MockSSM:
    target = "i-0123456789abcdef0"

    def __init__(self, fail=None):
        self.requests, self.fail = [], fail

    def send_command(self, **request):
        self.requests.append(request)
        return {"Command": {"CommandId": str(len(self.requests))}}

    def get_command_invocation(self, CommandId, InstanceId):
        if InstanceId != self.target:
            raise AssertionError("Wrong instance")
        if int(CommandId) == self.fail:
            return {"Status": "Failed", "ResponseCode": 1,
                    "StandardErrorContent": "SYNTHETIC-SECRET-MUST-NOT-BE-PRINTED"}
        result = dict(report(), status="APPLIED", catalogFile="synthetic", overlayFile="synthetic")
        return {"Status": "Success", "ResponseCode": 0, "StandardOutputContent": json.dumps(result)}


class InputAndTransferTest(unittest.TestCase):
    def test_bad_json_schema_size_hash_and_overlay_make_no_ssm_calls(self):
        samples = [b"not-json", b"{}", b'{"schemaVersion":1,"menus":[1]}',
                   b'{"schemaVersion":2,"menus":[]}']
        for raw in samples:
            client = MockSSM()
            with self.subTest(raw=raw), self.assertRaises((ValueError, json.JSONDecodeError)):
                deploy.deploy(client, raw, hashlib.sha256(raw).hexdigest(), OVERLAY, SOURCE)
            self.assertEqual(client.requests, [])
        for sha, overlay, source in [("0" * 64, OVERLAY, SOURCE), (SHA, b"unsafe", SOURCE),
                                     (SHA, OVERLAY, "/other/source")]:
            client = MockSSM()
            with self.assertRaises(ValueError):
                deploy.deploy(client, RAW, sha, overlay, source)
            self.assertEqual(client.requests, [])
        with patch.object(deploy, "MAX_RAW", 2), self.assertRaises(ValueError):
            deploy.validate_catalog(RAW, SHA)
        with patch.object(deploy, "MAX_PACKED", 2), self.assertRaises(ValueError):
            deploy.deploy(MockSSM(), RAW, SHA, OVERLAY, SOURCE)

    def test_regular_file_only_and_bounded_reads(self):
        with tempfile.TemporaryDirectory(prefix="morrow-catalog-input-synthetic-") as directory:
            path = Path(directory) / "fixture.json"
            path.write_bytes(RAW)
            link = Path(directory) / "link.json"
            link.symlink_to(path)
            self.assertEqual(deploy.bounded_file(path, 1024), RAW)
            for candidate, maximum in [(link, 1024), (path, 2), (Path(directory), 1024)]:
                with self.assertRaises(ValueError):
                    deploy.bounded_file(candidate, maximum)

    def test_bounded_same_target_transfer_and_remote_program_compiles(self):
        random = base64.b64encode(os.urandom(90 * 1024)).decode()
        raw = json.dumps({"schemaVersion": 2, "menus": [random]}).encode()
        sha = hashlib.sha256(raw).hexdigest()
        client = MockSSM()
        original_get = client.get_command_invocation
        def result(**kwargs):
            value = original_get(**kwargs)
            value["StandardOutputContent"] = json.dumps(dict(report(sha), status="APPLIED"))
            return value
        client.get_command_invocation = result
        output = deploy.deploy(client, raw, sha, OVERLAY, SOURCE, sleep=lambda _: None)
        self.assertEqual(output["sha256"], sha)
        self.assertGreater(len(client.requests), 3)
        for request in client.requests:
            self.assertEqual(request["InstanceIds"], [client.target])
            program = request["Parameters"]["commands"][0]
            self.assertLessEqual(len(program.encode()), 48 * 1024)
            body = program.split("\n", 1)[1].rsplit("\nMORROW_CATALOG", 1)[0]
            compile(body, "synthetic-ssm-command", "exec")
            self.assertNotIn("--as-of", program)
        chunks = client.requests[1:-1]
        for index, request in enumerate(chunks):
            body = request["Parameters"]["commands"][0]
            encoded = re.search(r"part=base64.b64decode\('([^']+)'", body).group(1)
            self.assertLessEqual(len(base64.b64decode(encoded)), deploy.CHUNK)
            self.assertIn(repr(str(index).zfill(6)), body)
        self.assertIn('"--network", "none"', client.requests[-1]["Parameters"]["commands"][0])
        self.assertIn("stage.chmod(0o755)", client.requests[0]["Parameters"]["commands"][0])

    def test_remote_failure_stops_and_provider_error_is_not_exposed(self):
        client = MockSSM(fail=2)
        with self.assertRaisesRegex(RuntimeError, "output withheld") as raised:
            deploy.deploy(client, RAW, SHA, OVERLAY, SOURCE, sleep=lambda _: None)
        self.assertEqual(len(client.requests), 2)
        self.assertNotIn("SYNTHETIC-SECRET", str(raised.exception))

    def test_zero_active_and_false_invalid_counts_are_rejected(self):
        for data in (report(count=0), dict(report(), valid=False), report("0" * 64),
                     dict(report(), activeBrandMenuEntryCount=True),
                     dict(report(), activePlaceMenuEntryCount=-1)):
            with self.assertRaises(ValueError):
                deploy.checked_report(data, SHA)

    def test_main_rejects_invalid_inputs_before_importing_boto3(self):
        with tempfile.TemporaryDirectory(prefix="morrow-catalog-cli-synthetic-") as directory:
            catalog = Path(directory) / "catalog.json"
            catalog.write_bytes(RAW)
            arguments = [str(SCRIPT), "--catalog", str(catalog), "--sha256", "0" * 64,
                         "--instance-id", MockSSM.target, "--compose-directory", SOURCE,
                         "--overlay-file", str(SCRIPT.parents[1] / "compose.catalog.yaml"),
                         "--confirm-preserve-data"]
            import builtins
            original_import = builtins.__import__
            def guarded_import(name, *args, **kwargs):
                self.assertNotEqual(name, "boto3", "AWS imported before local validation")
                return original_import(name, *args, **kwargs)
            with patch("sys.argv", arguments), patch("builtins.__import__", guarded_import), self.assertRaises(ValueError):
                deploy.main()


class HostApplicationTest(unittest.TestCase):
    def setUp(self):
        self.temporary = tempfile.TemporaryDirectory(prefix="morrow-catalog-host-synthetic-")
        self.addCleanup(self.temporary.cleanup)
        self.root = Path(self.temporary.name).resolve()
        self.source = self.root / "incoming" / ("a" * 32) / "source"
        self.stage = self.root / "catalogs" / ("b" * 32)
        (self.source / "deploy").mkdir(parents=True)
        self.stage.mkdir(parents=True)
        (self.stage / "official-menu-catalog.json").write_bytes(RAW)
        self.original = [str(self.source / "deploy" / name) for name in
                         ("compose.yaml", "compose.caddy-ip.yaml", "compose.apis.yaml")]
        for name in self.original:
            Path(name).write_text("SYNTHETIC EXISTING CONFIG")
        self.addCleanup(patch.stopall)
        patch.object(deploy, "STATE", str(self.stage.parent)).start()
        patch.object(deploy, "SOURCE_PATTERN", re.escape(str(self.root)) + r"/incoming/[a-f0-9]{32}/source").start()
        self.calls, self.activations = [], []
        self.zero, self.writable, self.unhealthy, self.foreign, self.fail_all, self.badlabels, self.movedtag = (False,) * 7
        patch.object(deploy, "command", self.command).start()

    def command(self, args, env=None):
        self.calls.append(args)
        if args[:2] == ["docker", "inspect"]:
            form = args[3]
            if "Labels" in form:
                suffix = [str(self.stage / "compose.catalog.yaml")] if self.activations and not self.badlabels else []
                return json.dumps({"com.docker.compose.project": "morrow", "com.docker.compose.service": "app",
                    "com.docker.compose.project.config_files": ",".join(self.original + suffix + (["/unexpected.yaml"] if self.foreign else []))})
            if form == "{{.Image}}":
                return "sha256:" + "c" * 64
            if "Config.Env" in form:
                return json.dumps(["SITE_ADDRESS=192.0.2.1", "UNRELATED=SYNTHETIC"])
            if "Mounts" in form:
                return json.dumps([{"Destination": "/opt/morrow/catalog.json",
                                    "Source": str(self.stage / "official-menu-catalog.json"), "RW": self.writable}])
        if args[:3] == ["docker", "image", "inspect"]:
            return "sha256:" + ("d" if self.movedtag else "c") * 64
        if args[:2] == ["docker", "run"]:
            self.assertIn("none", args)
            self.assertNotIn("/run/secrets", " ".join(args))
            return json.dumps(report(count=0 if self.zero else 1))
        if args[:2] == ["docker", "compose"]:
            self.activations.append(args)
            self.assertEqual(args[-10:], ["up", "-d", "--no-deps", "--no-build", "--pull", "never", "--wait", "--wait-timeout", "180", "app"])
            self.assertEqual(env["SITE_ADDRESS"], "192.0.2.1")
            self.assertTrue(all(Path(name).read_text() == "SYNTHETIC EXISTING CONFIG" for name in self.original))
            if self.fail_all or self.unhealthy and len(self.activations) == 1:
                raise RuntimeError("SYNTHETIC-SECRET-MUST-NOT-BE-PRINTED")
            return ""
        if args[:2] == ["docker", "exec"]:
            return '{"status":"UP"}'
        raise AssertionError("Unexpected command")

    def test_first_apply_validates_offline_then_only_recreates_app(self):
        output = deploy.apply_catalog(self.stage, self.source, SHA, OVERLAY)
        self.assertEqual(output["status"], "APPLIED")
        self.assertEqual(len(self.activations), 1)
        overlay = self.stage / "compose.catalog.yaml"
        self.assertIn(str(self.stage / "official-menu-catalog.json"), overlay.read_text())
        self.assertEqual(overlay.stat().st_mode & 0o777, 0o444)
        run_at = next(i for i, call in enumerate(self.calls) if call[:2] == ["docker", "run"])
        activation_at = next(i for i, call in enumerate(self.calls) if call[:2] == ["docker", "compose"])
        self.assertLess(run_at, activation_at)

    def test_zero_active_or_foreign_configuration_never_changes_app(self):
        for option in ("zero", "foreign", "movedtag"):
            setattr(self, option, True)
            with self.subTest(option=option), self.assertRaises(ValueError):
                deploy.apply_catalog(self.stage, self.source, SHA, OVERLAY)
            setattr(self, option, False)
            self.assertEqual(self.activations, [])
            self.assertFalse((self.stage / "compose.catalog.yaml").exists())

    def test_activation_or_writable_mount_rolls_back_original_chain_app_only(self):
        for option in ("unhealthy", "writable", "badlabels"):
            with self.subTest(option=option):
                setattr(self, option, True)
                with self.assertRaisesRegex(RuntimeError, "previous app configuration restored"):
                    deploy.apply_catalog(self.stage, self.source, SHA, OVERLAY)
                self.assertEqual(len(self.activations), 2)
                self.assertIn(str(self.stage / "compose.catalog.yaml"), self.activations[0])
                self.assertNotIn(str(self.stage / "compose.catalog.yaml"), self.activations[1])
                self.activations.clear()
                (self.stage / "compose.catalog.yaml").unlink()
                setattr(self, option, False)

    def test_failed_rollback_is_redacted_and_no_destructive_command_is_requested(self):
        self.fail_all = True
        with self.assertRaisesRegex(RuntimeError, "Activation and rollback failed") as raised:
            deploy.apply_catalog(self.stage, self.source, SHA, OVERLAY)
        self.assertNotIn("SYNTHETIC-SECRET", str(raised.exception))
        flattened = " ".join(" ".join(call) for call in self.calls)
        for forbidden in (" down", "bootstrap", " build", "mysql", "JWT_SECRET", "DB_PASSWORD"):
            self.assertNotIn(forbidden, flattened)


class CommandRedactionTest(unittest.TestCase):
    def test_subprocess_failure_does_not_expose_output(self):
        result = subprocess.CompletedProcess(["synthetic"], 1, "SECRET", "SECRET")
        with patch.object(deploy.subprocess, "run", return_value=result), self.assertRaisesRegex(RuntimeError, "output withheld"):
            deploy.command(["synthetic"])


if __name__ == "__main__":
    unittest.main()
