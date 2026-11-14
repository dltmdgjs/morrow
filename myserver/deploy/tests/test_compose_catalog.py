"""Offline catalog mount checks: synthetic files, no containers/DB/provider calls.

Only deployment templates are read from the repository. A temporary catalog,
fake secret files, empty env file and empty Docker config isolate local state.
"""
import hashlib
import json
import os
import shutil
import subprocess
import tempfile
import unittest
from pathlib import Path

DEPLOY = Path(__file__).resolve().parents[1]
CATALOG_ENV = {
    "APP_DINING_OFFICIALMENUCATALOG_CATALOGPATH": "/opt/morrow/catalog.json",
    "APP_DINING_OFFICIALMENUCATALOG_DEVELOPMENTPREVIEWENABLED": "false",
}


class ComposeCatalogConfigurationTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        compose = shutil.which("docker-compose")
        docker = shutil.which("docker")
        if not compose and not docker:
            raise unittest.SkipTest("Docker Compose v2+ is required for offline config validation")
        cls.command = [compose] if compose else [docker, "compose"]

    def setUp(self):
        self.temporary = tempfile.TemporaryDirectory(prefix="morrow-compose-catalog-synthetic-")
        self.addCleanup(self.temporary.cleanup)
        self.root = Path(self.temporary.name)
        self.deploy = self.root / "deploy"
        self.deploy.mkdir()
        for name in ("compose.yaml", "compose.catalog.yaml", "compose.apis.yaml", "compose.caddy-ip.yaml"):
            shutil.copyfile(DEPLOY / name, self.deploy / name)
        state = self.root / "synthetic-state"
        secret_dir = state / "secrets"
        secret_dir.mkdir(parents=True, mode=0o700)
        for name in ("DB_PASSWORD", "JWT_SECRET", "MYSQL_ROOT_PASSWORD",
                     "OPENAI_API_KEY", "GOOGLE_PLACES_API_KEY", "KSPO_API_KEY"):
            path = secret_dir / name
            path.write_text("SYNTHETIC-NOT-A-REAL-KEY-" + name, encoding="utf-8")
            path.chmod(0o400)
        self.catalog = self.root / "synthetic-catalog.json"
        self.catalog.write_text('{"synthetic":true}\n', encoding="utf-8")
        self.catalog.chmod(0o444)
        self.catalog_digest = hashlib.sha256(self.catalog.read_bytes()).hexdigest()
        docker_config = self.root / "empty-docker-config"
        docker_config.mkdir()
        empty_env = self.root / "empty.env"
        empty_env.touch()
        self.env = {
            "PATH": os.defpath,
            "DOCKER_CONFIG": str(docker_config),
            "MORROW_STATE_DIR": str(state),
            "MORROW_MENU_CATALOG_FILE": str(self.catalog),
            "SITE_ADDRESS": "api.example.invalid",
            "COMPOSE_DISABLE_ENV_FILE": "1",
        }
        self.config_args = ["--project-directory", str(self.root), "--env-file", str(empty_env)]

    def render(self, overlays=(), environment=None, success=True):
        args = self.command + self.config_args + ["-f", str(self.deploy / "compose.yaml")]
        for overlay in overlays:
            args += ["-f", str(self.deploy / overlay)]
        args += ["--profile", "bootstrap", "config", "--format", "json"]
        result = subprocess.run(args, cwd=self.root, env=self.env if environment is None else environment,
                                capture_output=True, text=True, timeout=30, check=False)
        if not success:
            self.assertNotEqual(result.returncode, 0)
            return result
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertNotIn("SYNTHETIC-NOT-A-REAL-KEY-", result.stdout)
        return json.loads(result.stdout)

    def test_base_remains_unchanged_and_catalog_does_not_enable_external_apis(self):
        base = self.render()
        active = self.render(("compose.catalog.yaml",))
        before = base["services"]["app"]["environment"]
        after = active["services"]["app"]["environment"]
        self.assertTrue(CATALOG_ENV.keys().isdisjoint(before))
        self.assertEqual(after, {**before, **CATALOG_ENV})
        self.assertEqual(after["SPRING_PROFILES_ACTIVE"], "cloud")
        self.assertEqual(after["SPRING_AI_MODEL_CHAT"], "none")
        self.assertEqual(after["APP_PLACES_ENABLED"], "false")

    def test_one_explicit_readonly_file_mount_without_implicit_host_creation(self):
        active = self.render(("compose.catalog.yaml",))
        app = active["services"]["app"]
        self.assertEqual(app["volumes"], [{
            "type": "bind", "source": str(self.catalog), "target": "/opt/morrow/catalog.json",
            "read_only": True, "bind": {"create_host_path": False},
        }])
        self.assertTrue(app["read_only"])
        self.assertEqual(hashlib.sha256(self.catalog.read_bytes()).hexdigest(), self.catalog_digest)

    def test_catalog_preserves_db_api_secrets_networks_and_bootstrap(self):
        before = self.render(("compose.apis.yaml",))
        after = self.render(("compose.apis.yaml", "compose.catalog.yaml"))
        for service in ("db", "caddy", "bootstrap"):
            self.assertEqual(after["services"][service], before["services"][service])
        for key in ("secrets", "networks", "volumes"):
            self.assertEqual(after[key], before[key])
        old_app = dict(before["services"]["app"])
        new_app = dict(after["services"]["app"])
        self.assertEqual(new_app.pop("environment"), {**old_app.pop("environment"), **CATALOG_ENV})
        new_app.pop("volumes")
        self.assertEqual(new_app, old_app)
        env = after["services"]["app"]["environment"]
        self.assertEqual(env["SPRING_PROFILES_ACTIVE"], "ai,cloud")
        self.assertEqual(env["SPRING_JPA_HIBERNATE_DDL_AUTO"], "validate")
        self.assertEqual(env["FOOD_MASTER_IMPORT_ENABLED"], "false")
        self.assertEqual(env["EXERCISE_MASTER_IMPORT_ENABLED"], "false")
        self.assertEqual(env["APP_KNOWLEDGE_ENABLED"], "false")

    def test_ip_api_and_catalog_overlays_compose_in_either_catalog_order(self):
        before = self.render(("compose.caddy-ip.yaml", "compose.apis.yaml"))
        after = self.render(("compose.caddy-ip.yaml", "compose.apis.yaml", "compose.catalog.yaml"))
        reordered = self.render(("compose.catalog.yaml", "compose.caddy-ip.yaml", "compose.apis.yaml"))
        self.assertEqual(after, reordered)
        self.assertEqual(after["services"]["caddy"], before["services"]["caddy"])
        self.assertEqual({str(p["target"]) for p in after["services"]["caddy"]["ports"]}, {"80", "443"})
        self.assertNotIn("ports", after["services"]["app"])

    def test_missing_or_empty_explicit_catalog_path_is_rejected(self):
        for value in (None, ""):
            with self.subTest(value=value):
                environment = dict(self.env)
                if value is None:
                    environment.pop("MORROW_MENU_CATALOG_FILE")
                else:
                    environment["MORROW_MENU_CATALOG_FILE"] = value
                result = self.render(("compose.catalog.yaml",), environment=environment, success=False)
                self.assertIn("MORROW_MENU_CATALOG_FILE", result.stderr)


if __name__ == "__main__":
    unittest.main()
