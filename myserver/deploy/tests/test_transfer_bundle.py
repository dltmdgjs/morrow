"""Synthetic archive/mock SSM only: no boto3, credentials, AWS, DB or repository data."""
import gzip
import hashlib
import importlib.util
import io
import subprocess
import sys
import tarfile
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

MODULE = Path(__file__).resolve().parents[1] / "scripts/transfer-bundle.py"
SPEC = importlib.util.spec_from_file_location("morrow_transfer", MODULE)
transfer = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(transfer)


def bundle(extra=(), required=True):
    stream = io.BytesIO()
    with tarfile.open(fileobj=stream, mode="w:") as archive:
        for name in sorted(transfer.REQUIRED) if required else ():
            member = tarfile.TarInfo(name)
            content = b"synthetic public fixture\n"
            member.size = len(content)
            archive.addfile(member, io.BytesIO(content))
        for member, content in extra:
            if member.isfile():
                member.size = len(content)
            archive.addfile(member, io.BytesIO(content) if member.isfile() else None)
    return gzip.compress(stream.getvalue(), mtime=0)


def file(name, content=b"synthetic"):
    return tarfile.TarInfo(name), content


class MockSSM:
    target = "i-0123456789abcdef0"

    def __init__(self, fail_at=None, pending=False):
        self.commands, self.fail_at, self.pending, self.polls = [], fail_at, pending, {}

    def send_command(self, **request):
        self.commands.append(request)
        return {"Command": {"CommandId": str(len(self.commands))}}

    def get_command_invocation(self, CommandId, InstanceId):
        if InstanceId != self.target:
            raise AssertionError("Unexpected instance")
        self.polls[CommandId] = self.polls.get(CommandId, 0) + 1
        if self.pending and self.polls[CommandId] == 1:
            return {"Status": "InProgress", "ResponseCode": -1}
        if int(CommandId) == self.fail_at:
            return {"Status": "Failed", "ResponseCode": 1}
        return {"Status": "Success", "ResponseCode": 0}


class BundleValidationTest(unittest.TestCase):
    def test_source_deploy_and_only_two_import_csvs_are_allowed(self):
        allowed = ("src/main/java/com/example/myserver/controller/Example.java",
                   "deploy/scripts/init-secrets.sh", "src/main/resources/application-cloud.properties",
                   "deploy/compose.catalog.yaml", "deploy/scripts/deploy-menu-catalog.py",
                   "deploy/tests/test_compose_catalog.py", "deploy/tests/test_deploy_menu_catalog.py")
        _, names = transfer.validate_bundle(bundle([file(name) for name in allowed]))
        self.assertTrue(set(allowed) <= set(names))

    def test_properties_env_dumps_and_runtime_csv_namespace_are_rejected(self):
        for name in ("src/private.properties", "src/main/java/private.env", ".env",
                     "src/main/resources/application-local.properties", "backup.sql",
                     "deploy/secrets/DB_PASSWORD", "deploy/scripts/private.env",
                     "src/main/resources/data/food-master-v1.csv", "import/data/other.csv",
                     "myserver/Dockerfile", "src/main/java/com/example/myserver/Secret.properties",
                     "dining/local/official-menu-catalog.json", "official-menu-catalog.json"):
            with self.subTest(name=name), self.assertRaises(ValueError):
                transfer.validate_bundle(bundle([file(name)]))

    def test_path_escape_noncanonical_duplicate_and_links_are_rejected(self):
        for name in ("/Dockerfile", "../Dockerfile", "./Dockerfile", "src//Example.java", "Dockerfile"):
            with self.subTest(name=name), self.assertRaises(ValueError):
                transfer.validate_bundle(bundle([file(name)]))
        for member_type in (tarfile.SYMTYPE, tarfile.LNKTYPE, tarfile.DIRTYPE, tarfile.CHRTYPE):
            member = tarfile.TarInfo("deploy/README.md")
            member.type, member.linkname = member_type, "/outside"
            with self.subTest(member_type=member_type), self.assertRaises(ValueError):
                transfer.validate_bundle(bundle([(member, b"")]))

    def test_missing_required_empty_and_size_limits_are_rejected(self):
        with self.assertRaises(ValueError):
            transfer.validate_bundle(bundle(required=False))
        with self.assertRaises(ValueError):
            transfer.validate_bundle(bundle([file("deploy/README.md", b"")]))
        data = bundle()
        with patch.object(transfer, "MAX_COMPRESSED", len(data) - 1), self.assertRaises(ValueError):
            transfer.validate_bundle(data)
        with patch.object(transfer, "MAX_EXPANDED", 100), self.assertRaises(ValueError):
            transfer.validate_bundle(data)
        with patch.object(transfer, "MAX_FILES", 1), self.assertRaises(ValueError):
            transfer.validate_bundle(data)

    def test_remote_uses_identical_validator_and_allowlist(self):
        namespace = {}
        exec(transfer.remote_prelude(), namespace)
        self.assertEqual(namespace["FIXED"], transfer.FIXED)
        self.assertEqual(namespace["REQUIRED"], transfer.REQUIRED)
        samples = [bundle(), bundle([file("deploy/secrets/DB_PASSWORD")]), bundle([file("../Dockerfile")])]
        for data in samples:
            def outcome(validate):
                try:
                    return validate(data)[1]
                except ValueError:
                    return "REJECTED"
            self.assertEqual(outcome(namespace["validate_bundle"]), outcome(transfer.validate_bundle))


class MockTransferTest(unittest.TestCase):
    def test_generated_remote_program_extracts_only_into_new_staging(self):
        with tempfile.TemporaryDirectory(prefix="morrow-transfer-synthetic-") as temporary:
            class ScriptSSM(MockSSM):
                def send_command(self, **request):
                    result = super().send_command(**request)
                    command = request["Parameters"]["commands"][0]
                    program = command.split("\n", 1)[1].rsplit("\nMORROW_TRANSFER", 1)[0]
                    program = program.replace("/opt/morrow", str(Path(temporary) / "morrow"))
                    executed = subprocess.run([sys.executable, "-I", "-c", program],
                                              capture_output=True, text=True, check=False)
                    if executed.returncode != 0:
                        self.fail_at = len(self.commands)
                    return result

            client, data = ScriptSSM(), bundle([file("deploy/README.md")])
            destination = transfer.transfer(client, data, hashlib.sha256(data).hexdigest(), sleep=lambda _: None)
            local = Path(destination.replace("/opt/morrow", str(Path(temporary) / "morrow")))
            self.assertTrue(local.is_dir())
            _, names = transfer.validate_bundle(data)
            self.assertEqual(sorted(str(p.relative_to(local)) for p in local.rglob("*") if p.is_file()), names)
            self.assertEqual((local / "gradlew").stat().st_mode & 0o777, 0o755)
            for name in names:
                self.assertEqual((local / name).read_bytes(),
                                 b"synthetic" if name == "deploy/README.md" else b"synthetic public fixture\n")
            # Re-running initialization for the same id must refuse; it must not
            # overwrite the files from the first completed synthetic transfer.
            fixed_id = type("FixedId", (), {"hex": local.parent.name})()
            with patch.object(transfer.uuid, "uuid4", return_value=fixed_id), self.assertRaises(RuntimeError):
                transfer.transfer(client, data, hashlib.sha256(data).hexdigest(), sleep=lambda _: None)
            self.assertEqual((local / "Dockerfile").read_bytes(), b"synthetic public fixture\n")

    def test_chunks_are_sequential_same_target_bounded_and_finish_with_verification(self):
        data, client = bundle(), MockSSM(pending=True)
        with patch.object(transfer, "CHUNK", 128):
            destination = transfer.transfer(client, data, hashlib.sha256(data).hexdigest(), sleep=lambda _: None)
        expected_chunks = (len(data) + 127) // 128
        self.assertEqual(len(client.commands), expected_chunks + 2)
        self.assertTrue(destination.startswith("/opt/morrow/incoming/"))
        self.assertTrue(destination.endswith("/source"))
        for command in client.commands:
            self.assertEqual(command["InstanceIds"], [client.target])
            self.assertEqual(command["DocumentName"], "AWS-RunShellScript")
            self.assertNotIn("OutputS3BucketName", command)
            self.assertLess(len(command["Parameters"]["commands"][0].encode()), 48 * 1024)
        for index in range(expected_chunks):
            self.assertIn(repr(str(index).zfill(6)), client.commands[index + 1]["Parameters"]["commands"][0])
        final = client.commands[-1]["Parameters"]["commands"][0]
        self.assertIn("raw,names=validate_bundle(data)", final)
        self.assertIn("path.open('xb')", final)
        self.assertNotIn("extractall", final)

    def test_invalid_bundle_or_hash_causes_no_send(self):
        client, data = MockSSM(), bundle()
        with self.assertRaises(ValueError):
            transfer.transfer(client, data, "0" * 64)
        with self.assertRaises(ValueError):
            transfer.transfer(client, bundle([file(".env")]), "0" * 64)
        self.assertEqual(client.commands, [])

    def test_remote_failure_stops_without_next_chunk_or_finalize(self):
        client, data = MockSSM(fail_at=2), bundle()
        with patch.object(transfer, "CHUNK", 32), self.assertRaises(RuntimeError):
            transfer.transfer(client, data, hashlib.sha256(data).hexdigest(), sleep=lambda _: None)
        self.assertEqual(len(client.commands), 2)

    def test_eventual_consistency_notfound_then_success(self):
        class NotYetVisible(Exception):
            response = {"Error": {"Code": "InvocationDoesNotExist"}}

        class EventualSSM(MockSSM):
            def get_command_invocation(self, **request):
                if not hasattr(self, "seen"):
                    self.seen = True
                    raise NotYetVisible()
                return super().get_command_invocation(**request)

        client = EventualSSM()
        transfer.run_command(client, "print('synthetic')", sleep=lambda _: None)
        self.assertEqual(len(client.commands), 1)

    def test_success_with_nonzero_exit_is_not_accepted(self):
        class NonzeroSSM(MockSSM):
            def get_command_invocation(self, **request):
                return {"Status": "Success", "ResponseCode": 1}
        with self.assertRaises(RuntimeError):
            transfer.run_command(NonzeroSSM(), "pass", sleep=lambda _: None)


if __name__ == "__main__":
    unittest.main()
