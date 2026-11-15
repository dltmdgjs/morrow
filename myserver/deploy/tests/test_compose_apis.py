"""Offline Compose config checks; all secret files are synthetic and local.

No containers, images, database connections or provider/AWS requests are made.
Only checked-in Compose templates are copied from the repository. A fresh
DOCKER_CONFIG and explicit empty env file avoid developer credential/env files.
"""
import json
import os
import shutil
import subprocess
import tempfile
import unittest
from pathlib import Path

DEPLOY = Path(__file__).resolve().parents[1]
RUNTIME_SECRETS = {"DB_PASSWORD", "JWT_SECRET", "MYSQL_ROOT_PASSWORD"}
API_SECRETS = {"OPENAI_API_KEY", "GOOGLE_PLACES_API_KEY", "KSPO_API_KEY"}


class ComposeApisConfigurationTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        compose = shutil.which("docker-compose")
        docker = shutil.which("docker")
        if not compose and not docker:
            raise unittest.SkipTest("Docker Compose v2+ is required for offline config validation")
        cls.command = [compose] if compose else [docker, "compose"]

    def setUp(self):
        self.temporary = tempfile.TemporaryDirectory(prefix="morrow-compose-apis-synthetic-")
        self.addCleanup(self.temporary.cleanup)
        self.root = Path(self.temporary.name)
        self.deploy = self.root / "deploy"
        self.deploy.mkdir()
        for name in ("compose.yaml", "compose.apis.yaml", "compose.caddy-ip.yaml"):
            shutil.copyfile(DEPLOY / name, self.deploy / name)
        self.state = self.root / "synthetic-state"
        secret_dir = self.state / "secrets"
        secret_dir.mkdir(parents=True, mode=0o700)
        for name in RUNTIME_SECRETS | API_SECRETS:
            path = secret_dir / name
            path.write_text("SYNTHETIC-NOT-A-REAL-KEY-" + name, encoding="utf-8")
            path.chmod(0o400)
        docker_config = self.root / "empty-docker-config"
        docker_config.mkdir()
        empty_env = self.root / "empty.env"
        empty_env.touch()
        self.env = {
            "PATH": os.defpath,
            "DOCKER_CONFIG": str(docker_config),
            "MORROW_STATE_DIR": str(self.state),
            "SITE_ADDRESS": "api.example.invalid",
            "COMPOSE_DISABLE_ENV_FILE": "1",
        }
        self.config_args = ["--project-directory", str(self.root), "--env-file", str(empty_env)]

    def render(self, overlays=(), include_bootstrap=False, environment=None, success=True):
        args = self.command + self.config_args + ["-f", str(self.deploy / "compose.yaml")]
        for overlay in overlays:
            args += ["-f", str(self.deploy / overlay)]
        if include_bootstrap:
            args += ["--profile", "bootstrap"]
        args += ["config", "--format", "json"]
        result = subprocess.run(args, cwd=self.root, env=self.env if environment is None else environment,
                                capture_output=True, text=True, timeout=30, check=False)
        if not success:
            self.assertNotEqual(result.returncode, 0)
            return result
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertNotIn("SYNTHETIC-NOT-A-REAL-KEY-", result.stdout)
        return json.loads(result.stdout)

    def test_base_remains_off_and_overlay_explicitly_enables_approved_apis(self):
        base = self.render()
        active = self.render(("compose.apis.yaml",))
        before = base["services"]["app"]["environment"]
        after = active["services"]["app"]["environment"]
        self.assertEqual(before["SPRING_PROFILES_ACTIVE"], "cloud")
        self.assertEqual(after["SPRING_PROFILES_ACTIVE"], "ai,cloud")
        self.assertEqual(before["SPRING_AI_MODEL_CHAT"], "none")
        self.assertEqual(after["SPRING_AI_MODEL_CHAT"], "openai")
        flags = ("SPRING_AI_CHAT_CLIENT_ENABLED", "APP_AI_DINING_ENABLED",
                 "APP_AI_DINING_GUIDANCE_ENABLED", "APP_AI_DINING_RECORD_MENU_ENABLED",
                 "APP_PLACES_ENABLED", "APP_EXERCISE_GUIDES_ENABLED", "GOOGLE_AUTH_ENABLED")
        for flag in flags:
            with self.subTest(flag=flag):
                self.assertEqual(before[flag], "false")
                self.assertEqual(after[flag], "true")
        self.assertEqual(after["EXERCISE_GUIDES_ENABLED"], "true")
        self.assertNotIn("GOOGLE_AUTH_CLIENT_ID", after)  # Existing public default, not a new credential.

    def test_database_schema_imports_readonly_and_disabled_models_are_preserved(self):
        base = self.render()
        active = self.render(("compose.apis.yaml",))
        before = base["services"]["app"]
        after = active["services"]["app"]
        for key in ("DB_URL", "DB_USERNAME", "SPRING_JPA_HIBERNATE_DDL_AUTO",
                    "FOOD_MASTER_IMPORT_ENABLED", "EXERCISE_MASTER_IMPORT_ENABLED"):
            self.assertEqual(after["environment"][key], before["environment"][key])
        self.assertEqual(after["environment"]["SPRING_JPA_HIBERNATE_DDL_AUTO"], "validate")
        for key in ("APP_KNOWLEDGE_ENABLED", "APP_KNOWLEDGE_ARCHIVE_ENABLED"):
            self.assertEqual(after["environment"][key], "false")
        for suffix in ("EMBEDDING", "IMAGE", "AUDIO_SPEECH", "AUDIO_TRANSCRIPTION", "MODERATION"):
            self.assertEqual(after["environment"]["SPRING_AI_MODEL_" + suffix], "none")
        for key in ("read_only", "mem_limit", "cap_drop", "security_opt", "networks"):
            self.assertEqual(after[key], before[key])
        self.assertTrue(after["read_only"])
        self.assertNotIn("ports", after)
        self.assertNotIn("volumes", after)  # Images are MySQL blobs; no broad writable host mount.
        self.assertEqual(active["services"]["db"], base["services"]["db"])

    def test_secret_files_are_paths_only_and_mounted_only_in_the_normal_app(self):
        config = self.render(("compose.apis.yaml",), include_bootstrap=True)
        app = config["services"]["app"]
        self.assertEqual(app["environment"]["SPRING_CONFIG_IMPORT"], "configtree:/run/secrets/")
        sources = {entry["source"] for entry in app["secrets"]}
        self.assertEqual(sources, {"DB_PASSWORD", "JWT_SECRET"} | API_SECRETS)
        for name in API_SECRETS:
            with self.subTest(secret=name):
                self.assertNotIn(name, app["environment"])
                self.assertEqual(config["secrets"][name]["file"], str(self.state / "secrets" / name))
                self.assertNotIn("environment", config["secrets"][name])
        self.assertEqual({entry["source"] for entry in config["services"]["db"]["secrets"]},
                         {"DB_PASSWORD", "MYSQL_ROOT_PASSWORD"})
        bootstrap = config["services"]["bootstrap"]
        self.assertEqual({entry["source"] for entry in bootstrap["secrets"]}, {"DB_PASSWORD", "JWT_SECRET"})
        self.assertEqual(bootstrap["environment"]["SPRING_PROFILES_ACTIVE"], "cloud")
        self.assertEqual(bootstrap["environment"]["SPRING_AI_MODEL_CHAT"], "none")
        self.assertEqual(bootstrap["environment"]["APP_PLACES_ENABLED"], "false")

    def test_ip_certificate_overlay_coexists_without_changing_database_or_public_ports(self):
        config = self.render(("compose.caddy-ip.yaml", "compose.apis.yaml"))
        caddy = config["services"]["caddy"]
        self.assertEqual({str(port["target"]) for port in caddy["ports"]}, {"80", "443"})
        self.assertTrue(any(volume["target"] == "/etc/caddy/Caddyfile"
                            and volume["source"].endswith("/Caddyfile.ip") for volume in caddy["volumes"]))
        self.assertEqual(config["services"]["app"]["environment"]["SPRING_PROFILES_ACTIVE"], "ai,cloud")

    def test_required_site_input_is_still_rejected_when_missing_or_empty(self):
        for value in (None, ""):
            with self.subTest(value=value):
                environment = dict(self.env)
                if value is None:
                    environment.pop("SITE_ADDRESS")
                else:
                    environment["SITE_ADDRESS"] = value
                result = self.render(("compose.apis.yaml",), environment=environment, success=False)
                self.assertIn("SITE_ADDRESS", result.stderr)


if __name__ == "__main__":
    unittest.main()
