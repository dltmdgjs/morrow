"""Only synthetic XML/keys/certificates in disposable directories; no AWS/provider calls."""
import contextlib
import hashlib
import importlib.util
import io
import json
import os
import subprocess
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

SPEC = importlib.util.spec_from_file_location("api_secret_envelope",
    Path(__file__).resolve().parents[1] / "scripts/api-secret-envelope.py")
envelope = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(envelope)
SYNTHETIC = {name: "synthetic-not-a-real-key-" + name.lower() for name in envelope.KEYS}


def xml(additional=""):
    entries = "".join(f'<env name="{name}" value="{value}"/>' for name, value in SYNTHETIC.items())
    return ("<project><component><configuration><envs>" + entries + additional
            + "</envs></configuration></component></project>").encode()


class EnvelopeValidationTest(unittest.TestCase):
    def test_extracts_only_three_keys_and_trims_same_duplicates(self):
        extra = ('<env name="DB_PASSWORD" value="synthetic-database-password"/>'
                 '<env name="JWT_SECRET" value="synthetic-jwt-secret-value"/>'
                 f'<env name="OPENAI_API_KEY" value=" {SYNTHETIC["OPENAI_API_KEY"]} "/>')
        self.assertEqual(envelope.extract_keys(xml(extra)), SYNTHETIC)

    def test_conflicting_duplicates_missing_keys_and_entities_rejected(self):
        for data in (xml('<env name="OPENAI_API_KEY" value="different-synthetic-value"/>'),
                     b"<project/>", b'<!DOCTYPE project [<!ENTITY x "synthetic">]><project/>',
                     '<!DOCTYPE project [<!ENTITY x "synthetic">]><project/>'.encode("utf-16"),
                     b"x" * (2 * 1024**2 + 1)):
            with self.subTest(size=len(data)), self.assertRaises((ValueError, envelope.ET.ParseError)):
                envelope.extract_keys(data)

    def test_key_control_length_whitespace_placeholder_validation(self):
        for value in (None, "short", "synthetic\nkey", "synthetic\tkey", "synthetic key",
                      "synthetic\x7fkey", "${ENV_VALUE}", "x" * 4097, "한글-synthetic-key"):
            with self.subTest(value_type=type(value).__name__), self.assertRaises(ValueError):
                envelope.checked_value(value)
        self.assertEqual(envelope.checked_value(" synthetic-valid-key "), "synthetic-valid-key")

    def test_json_duplicates_extras_types_version_and_shape_rejected(self):
        valid = {"version": 1, **SYNTHETIC}
        self.assertEqual(envelope.decode_envelope(json.dumps(valid).encode()), SYNTHETIC)
        invalid = [{**valid, "DB_PASSWORD": "synthetic-extra"}, {**valid, "version": True},
                   {**valid, "version": 2}, {"version": 1}, [valid], None]
        for item in invalid:
            with self.subTest(shape=type(item).__name__), self.assertRaises(ValueError):
                envelope.decode_envelope(json.dumps(item).encode())
        duplicate = json.dumps(valid)[:-1] + ',"OPENAI_API_KEY":"synthetic-duplicate"}'
        with self.assertRaises(ValueError):
            envelope.decode_envelope(duplicate.encode())

    def test_new_secret_files_only_protected_existing_db_jwt_unchanged(self):
        with tempfile.TemporaryDirectory(prefix="morrow-envelope-synthetic-") as temporary:
            directory = Path(temporary).resolve()
            for name in ("DB_PASSWORD", "JWT_SECRET"):
                (directory / name).write_text("synthetic-existing-file")
            envelope.store_new_keys(SYNTHETIC, directory, owner=None)
            for name, value in SYNTHETIC.items():
                self.assertEqual((directory / name).read_text(), value)
                self.assertEqual((directory / name).stat().st_mode & 0o777, 0o400)
            for name in ("DB_PASSWORD", "JWT_SECRET"):
                self.assertEqual((directory / name).read_text(), "synthetic-existing-file")
            with self.assertRaises(ValueError):
                envelope.store_new_keys(SYNTHETIC, directory, owner=None)

    def test_collision_symlink_bad_directory_or_shape_writes_nothing(self):
        with tempfile.TemporaryDirectory(prefix="morrow-envelope-synthetic-") as temporary:
            directory = Path(temporary).resolve()
            (directory / "OPENAI_API_KEY").symlink_to(directory / "not-created")
            with self.assertRaises(ValueError):
                envelope.store_new_keys(SYNTHETIC, directory, owner=None)
            self.assertFalse((directory / "GOOGLE_PLACES_API_KEY").exists())
            self.assertFalse((directory / "KSPO_API_KEY").exists())
            for bad in ({**SYNTHETIC, "DB_PASSWORD": "synthetic-extra"}, {}, []):
                with self.assertRaises(ValueError):
                    envelope.store_new_keys(bad, directory, owner=None)
            with self.assertRaises(ValueError):
                envelope.store_new_keys(SYNTHETIC, Path("relative"), owner=None)

    def test_cli_install_requires_root_before_decryption(self):
        arguments = ["helper", "install", "--ciphertext", "/nonexistent-synthetic.cms",
                     "--sha256", "0" * 64, "--receiver-key", "/nonexistent-synthetic.key"]
        with patch("sys.argv", arguments), patch.object(os, "geteuid", return_value=12345), \
                patch.object(envelope, "decrypt") as decrypt:
            with self.assertRaises(ValueError):
                envelope.main()
            decrypt.assert_not_called()

    def test_receiver_is_restricted_to_generated_directory_and_fixed_filename(self):
        self.assertIsNotNone(envelope.RECEIVER_PATH.fullmatch(
            "/opt/morrow/incoming/api-receiver-e5sie9qr/recipient.key"))
        for path in ("/tmp/api-receiver-e5sie9qr/recipient.key",
                     "/opt/morrow/incoming/api-receiver-e5sie9qr/other.key",
                     "/opt/morrow/incoming/api-receiver-e5sie9qr/../recipient.key",
                     "/opt/morrow/incoming/api-receiver-abc/recipient.key",
                     "/opt/morrow/incoming/api-receiver-" + "x" * 65 + "/recipient.key"):
            self.assertIsNone(envelope.RECEIVER_PATH.fullmatch(path))


class SyntheticCmsRoundtripTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.temporary = tempfile.TemporaryDirectory(prefix="morrow-cms-synthetic-")
        cls.directory = Path(cls.temporary.name).resolve()
        cls.key, cls.cert = cls.directory / "synthetic.key", cls.directory / "synthetic.crt"
        result = subprocess.run(["openssl", "req", "-x509", "-newkey", "rsa:2048", "-nodes",
                                 "-keyout", str(cls.key), "-out", str(cls.cert), "-days", "1",
                                 "-subj", "/CN=synthetic-api-envelope-test"],
                                capture_output=True, check=False, timeout=30)
        if result.returncode:
            raise RuntimeError("Synthetic OpenSSL fixture generation failed")

    @classmethod
    def tearDownClass(cls):
        cls.temporary.cleanup()

    def test_gcm_roundtrip_contains_only_approved_keys_no_plaintext_output_or_files(self):
        source, target = self.directory / "fixture.xml", self.directory / "roundtrip.cms"
        source.write_bytes(xml('<env name="DB_PASSWORD" value="synthetic-excluded-password"/>'))
        output = io.StringIO()
        with contextlib.redirect_stdout(output), contextlib.redirect_stderr(output):
            digest = envelope.encrypt(source, self.cert, target)
            self.assertEqual(envelope.decrypt(target.read_bytes(), self.key, digest), SYNTHETIC)
        self.assertEqual(output.getvalue(), "")
        self.assertEqual(target.stat().st_mode & 0o777, 0o600)
        for value in SYNTHETIC.values():
            self.assertNotIn(value.encode(), target.read_bytes())
        with self.assertRaises(FileExistsError):
            envelope.encrypt(source, self.cert, target)

    def test_sha_mismatch_and_gcm_tampering_rejected_even_with_updated_hash(self):
        source, target = self.directory / "tamper.xml", self.directory / "tamper.cms"
        source.write_bytes(xml())
        digest = envelope.encrypt(source, self.cert, target)
        ciphertext = target.read_bytes()
        with self.assertRaises(ValueError):
            envelope.decrypt(ciphertext, self.key, "0" * 64)
        tampered = ciphertext[:-1] + bytes([ciphertext[-1] ^ 1])
        with self.assertRaises(ValueError):
            envelope.decrypt(tampered, self.key, hashlib.sha256(tampered).hexdigest())
        self.assertEqual(hashlib.sha256(ciphertext).hexdigest(), digest)

    def test_unauthenticated_cbc_envelope_is_rejected(self):
        plaintext = json.dumps({"version": 1, **SYNTHETIC}).encode()
        ciphertext = envelope.openssl(["-encrypt", "-aes-256-cbc", "-binary", "-outform", "DER",
                                       "-recip", str(self.cert)], plaintext)
        with self.assertRaises(ValueError):
            envelope.decrypt(ciphertext, self.key, hashlib.sha256(ciphertext).hexdigest())

    def test_symlink_input_output_and_wrong_extension_rejected(self):
        source = self.directory / "paths.xml"
        source.write_bytes(xml())
        alias, output = self.directory / "alias.xml", self.directory / "alias.cms"
        alias.symlink_to(source)
        with self.assertRaises(ValueError):
            envelope.encrypt(alias, self.cert, output)
        output.symlink_to(self.directory / "not-created")
        with self.assertRaises(FileExistsError):
            envelope.encrypt(source, self.cert, output)
        self.assertFalse((self.directory / "not-created").exists())
        with self.assertRaises(ValueError):
            envelope.encrypt(source, self.cert, self.directory / "bad.txt")


if __name__ == "__main__":
    unittest.main()
