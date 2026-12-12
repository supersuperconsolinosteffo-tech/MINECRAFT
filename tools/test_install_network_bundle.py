#!/usr/bin/env python3
"""Fixture-only tests for the local bundle installer; no Minecraft process/network is used."""
from __future__ import annotations
import hashlib
import json
import os
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest
import zipfile

TOOL = Path(__file__).with_name("install_network_bundle.py")

def digest(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()

def make_bundle(path: Path, release: str) -> str:
    files = {
        "Paper/Hub-MaceRoulette-Frontend-1.2.5.jar": f"hub frontend {release}".encode(),
        "Paper/Dedicated-MaceRoulette-Backend-1.2.5.jar": f"paper backend {release}".encode(),
        "Velocity/MaceRoulette-Velocity-1.3.1.jar": f"velocity {release}".encode(),
        "config/paper.yml": b"network:\n  role: standalone\n",
        "config/paper-frontend.yml": b"network:\n  role: frontend\n",
        "config/paper-backend.yml": b"network:\n  role: backend\n",
        "config/velocity.properties": b"identity=velocity-main\n",
        "INSTALL.md": b"fixture instructions\n",
        "tools/install_network_bundle.py": TOOL.read_bytes(),
        "runtime-lock.json": json.dumps({"schema": 1, "artifacts": {
            role: {"version": f"fixture-{role}", "sha256": "a" * 64}
            for role in ("paper", "velocity", "citizens")}}, sort_keys=True).encode(),
    }
    runtime_lock = files["runtime-lock.json"]
    manifest = {"schema": 1, "verdict": "PASS", "source_commit": "1" * 40,
                "runtime_lock_sha256": digest(runtime_lock),
                "acceptance_assertions": {"fixture": {"status": "PASS"}}}
    files["RELEASE-MANIFEST.json"] = json.dumps(manifest, sort_keys=True).encode()
    sums = "".join(f"{digest(data)}  {name}\n" for name, data in sorted(files.items()))
    files["SHA256SUMS"] = sums.encode()
    with zipfile.ZipFile(path, "w", zipfile.ZIP_DEFLATED) as archive:
        for name, data in sorted(files.items()): archive.writestr(name, data)
    return digest(path.read_bytes())

def fake_java(path: Path, major: int) -> Path:
    path.write_text(f"#!/bin/sh\necho 'openjdk version \"{major}.0.1\"' >&2\n", encoding="utf-8")
    path.chmod(0o755)
    return path

class InstallerTests(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory(prefix="mr-installer-test-")
        self.base = Path(self.tmp.name)
        self.roots = {name: self.base / name for name in ("hub", "backend", "velocity")}
        for name, root in self.roots.items():
            root.mkdir()
            if name == "velocity": (root / "velocity.toml").write_text("", encoding="utf-8")
            else: (root / "server.properties").write_text("", encoding="utf-8")
            (root / "plugins").mkdir()
        (self.roots["hub"] / "plugins" / "Citizens-2.0.37.jar").write_bytes(b"fixture-citizens")
        self.java21 = fake_java(self.base / "java21", 21)
        self.java25 = fake_java(self.base / "java25", 25)
        self.backups = self.base / "backups"
        self.bundle = self.base / "network.zip"
        self.bundle_hash = make_bundle(self.bundle, "initial")

    def tearDown(self): self.tmp.cleanup()

    def cmd(self, mode="install", bundle=None, bundle_hash=None, extra=(), env=None):
        command = [sys.executable, str(TOOL), mode,
                   "--hub-dir", str(self.roots["hub"]),
                   "--backend-dir", str(self.roots["backend"]),
                   "--velocity-dir", str(self.roots["velocity"]),
                   "--backup-dir", str(self.backups), "--java21", str(self.java21),
                   "--java25", str(self.java25), "--servers-stopped"]
        if mode == "install":
            command += ["--bundle", str(bundle or self.bundle), "--bundle-sha256", bundle_hash or self.bundle_hash]
        command += list(extra)
        return subprocess.run(command, text=True, stdout=subprocess.PIPE, stderr=subprocess.PIPE,
                              env={**os.environ, **(env or {})}, check=False)

    def test_dry_run_does_not_modify_targets(self):
        result = self.cmd(extra=("--dry-run",))
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertFalse((self.roots["hub"] / "plugins" / "MaceRoulette-Frontend-1.2.5.jar").exists())
        self.assertFalse(self.backups.exists())

    def test_nonexistent_target_directory_is_rejected_without_creation(self):
        missing = self.base / "never-created-hub"
        self.roots["hub"] = missing
        result = self.cmd()
        self.assertNotEqual(result.returncode, 0)
        self.assertFalse(missing.exists())

    def test_checksum_mismatch_changes_nothing(self):
        result = self.cmd(bundle_hash="0" * 64)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("SHA-256 mismatch", result.stderr)
        self.assertFalse((self.roots["hub"] / "plugins" / "MaceRoulette-Frontend-1.2.5.jar").exists())

    def test_install_preserves_existing_configs_and_upgrade_rolls_back(self):
        hub_cfg = self.roots["hub"] / "plugins" / "MaceRoulette" / "config.yml"
        hub_cfg.parent.mkdir()
        hub_cfg.write_text("network:\n  role: frontend\ncustom-secret-placeholder: preserved-by-fixture\n", encoding="utf-8")
        old_jar = self.roots["hub"] / "plugins" / "MaceRoulette-Frontend-1.1.0.jar"
        old_jar.write_bytes(b"old verified plugin")
        first = self.cmd()
        self.assertEqual(first.returncode, 0, first.stderr)
        self.assertEqual((self.roots["hub"] / "plugins" / "MaceRoulette-Frontend-1.2.5.jar").read_bytes(),
                         b"hub frontend initial")
        self.assertIn("preserved-by-fixture", hub_cfg.read_text(encoding="utf-8"))
        backup_id = next(self.backups.iterdir()).name

        upgrade_bundle = self.base / "network-upgrade.zip"
        upgrade_hash = make_bundle(upgrade_bundle, "upgrade")
        upgrade = self.cmd(bundle=upgrade_bundle, bundle_hash=upgrade_hash)
        self.assertEqual(upgrade.returncode, 0, upgrade.stderr)
        self.assertEqual((self.roots["hub"] / "plugins" / "MaceRoulette-Frontend-1.2.5.jar").read_bytes(),
                         b"hub frontend upgrade")
        self.assertIn("preserved-by-fixture", hub_cfg.read_text(encoding="utf-8"))
        rollback = self.cmd(mode="rollback", extra=("--backup-id", backup_id))
        self.assertEqual(rollback.returncode, 0, rollback.stderr)
        self.assertEqual(old_jar.read_bytes(), b"old verified plugin")
        self.assertFalse((self.roots["hub"] / "plugins" / "MaceRoulette-Frontend-1.2.5.jar").exists())
        self.assertIn("preserved-by-fixture", hub_cfg.read_text(encoding="utf-8"))

    def test_partial_upgrade_failure_automatically_restores_old_artifacts(self):
        old_hub = self.roots["hub"] / "plugins" / "MaceRoulette-Frontend-1.0.0.jar"
        old_backend = self.roots["backend"] / "plugins" / "MaceRoulette-Backend-1.0.0.jar"
        old_velocity = self.roots["velocity"] / "plugins" / "MaceRoulette-Velocity-1.0.0.jar"
        old_hub.write_bytes(b"old hub")
        old_backend.write_bytes(b"old backend")
        old_velocity.write_bytes(b"old velocity")
        env = {"MACE_INSTALLER_TEST_MODE": "1", "MACE_INSTALLER_TEST_FAIL_AFTER_ROLE": "hub"}
        result = self.cmd(env=env)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("previous local files were restored", result.stderr)
        self.assertEqual(old_hub.read_bytes(), b"old hub")
        self.assertEqual(old_backend.read_bytes(), b"old backend")
        self.assertEqual(old_velocity.read_bytes(), b"old velocity")
        self.assertFalse((self.roots["hub"] / "plugins" / "MaceRoulette-Frontend-1.2.5.jar").exists())

    def test_interrupted_install_can_be_rolled_back_from_precommitted_manifest(self):
        old_hub = self.roots["hub"] / "plugins" / "MaceRoulette-Frontend-1.0.0.jar"
        old_backend = self.roots["backend"] / "plugins" / "MaceRoulette-Backend-1.0.0.jar"
        old_velocity = self.roots["velocity"] / "plugins" / "MaceRoulette-Velocity-1.0.0.jar"
        old_hub.write_bytes(b"old hub")
        old_backend.write_bytes(b"old backend")
        old_velocity.write_bytes(b"old velocity")
        env = {"MACE_INSTALLER_TEST_MODE": "1", "MACE_INSTALLER_TEST_CRASH_AFTER_ROLE": "hub"}
        crashed = self.cmd(env=env)
        self.assertEqual(crashed.returncode, 97)
        backup_id = next(self.backups.iterdir()).name
        manifest = self.backups / backup_id / "manifest.json"
        self.assertTrue(manifest.is_file())
        self.assertTrue((self.roots["hub"] / "plugins" / "MaceRoulette-Frontend-1.2.5.jar").is_file())
        rollback = self.cmd(mode="rollback", extra=("--backup-id", backup_id))
        self.assertEqual(rollback.returncode, 0, rollback.stderr)
        self.assertEqual(old_hub.read_bytes(), b"old hub")
        self.assertEqual(old_backend.read_bytes(), b"old backend")
        self.assertEqual(old_velocity.read_bytes(), b"old velocity")
        self.assertFalse((self.roots["hub"] / "plugins" / "MaceRoulette-Frontend-1.2.5.jar").exists())
        self.assertFalse((self.roots["hub"] / "plugins" / "MaceRoulette" / "config.yml").exists())

    def test_role_mismatch_and_missing_citizens_fail_preflight(self):
        cfg = self.roots["backend"] / "plugins" / "MaceRoulette" / "config.yml"
        cfg.parent.mkdir(); cfg.write_text("network:\n  role: frontend\n", encoding="utf-8")
        mismatch = self.cmd()
        self.assertNotEqual(mismatch.returncode, 0)
        self.assertIn("role must be backend", mismatch.stderr)
        cfg.unlink()
        (self.roots["hub"] / "plugins" / "Citizens-2.0.37.jar").unlink()
        missing = self.cmd()
        self.assertNotEqual(missing.returncode, 0)
        self.assertIn("Citizens", missing.stderr)

    def test_built_network_package_installs_and_rolls_back(self):
        package_text = os.environ.get("MACE_NETWORK_BUNDLE")
        if not package_text:
            self.skipTest("CI did not provide the built network package")
        package = Path(package_text).resolve(strict=True)
        package_hash = digest(package.read_bytes())
        with zipfile.ZipFile(package) as archive:
            sums = {
                name: expected
                for line in archive.read("SHA256SUMS").decode("utf-8").splitlines()
                for expected, name in [line.split("  ", 1)]
            }
            members = {
                "hub": ("Paper/Hub-MaceRoulette-Frontend-1.2.5.jar",
                       archive.read("Paper/Hub-MaceRoulette-Frontend-1.2.5.jar")),
                "backend": ("Paper/Dedicated-MaceRoulette-Backend-1.2.5.jar",
                            archive.read("Paper/Dedicated-MaceRoulette-Backend-1.2.5.jar")),
                "velocity": ("Velocity/MaceRoulette-Velocity-1.3.1.jar",
                             archive.read("Velocity/MaceRoulette-Velocity-1.3.1.jar")),
            }
            for role, (member, data) in members.items():
                self.assertEqual(sums.get(member), digest(data), f"packaged {role} checksum differs")
        install = self.cmd(bundle=package, bundle_hash=package_hash)
        self.assertEqual(install.returncode, 0, install.stderr)
        backup_id = next(self.backups.iterdir()).name
        installed = {
            "hub": self.roots["hub"] / "plugins" / "MaceRoulette-Frontend-1.2.5.jar",
            "backend": self.roots["backend"] / "plugins" / "MaceRoulette-Backend-1.2.5.jar",
            "velocity": self.roots["velocity"] / "plugins" / "MaceRoulette-Velocity-1.3.1.jar",
        }
        for role, target in installed.items():
            self.assertTrue(target.is_file(), f"installer omitted {target}")
            self.assertEqual(target.read_bytes(), members[role][1], f"installed {role} bytes differ from package")
        rollback = self.cmd(mode="rollback", extra=("--backup-id", backup_id))
        self.assertEqual(rollback.returncode, 0, rollback.stderr)
        self.assertFalse((self.roots["hub"] / "plugins" / "MaceRoulette-Frontend-1.2.5.jar").exists())

if __name__ == "__main__": unittest.main(verbosity=2)
