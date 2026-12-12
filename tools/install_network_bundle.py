#!/usr/bin/env python3
"""Offline, explicit-path installer/rollback tool for a Mace Roulette network ZIP.

This tool never connects to a panel, remote host, or Minecraft process. It requires all target
server roots and an externally obtained bundle SHA-256. Stop all three server processes first.
"""
from __future__ import annotations
import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import stat
import subprocess
import sys
import tempfile
import time
import uuid
import zipfile

PAPER_FILES = {
    "frontend": ("Paper/Hub-MaceRoulette-Frontend-1.2.5.jar", "MaceRoulette-Frontend-"),
    "backend": ("Paper/Dedicated-MaceRoulette-Backend-1.2.5.jar", "MaceRoulette-Backend-"),
}
VELOCITY_FILE = ("Velocity/MaceRoulette-Velocity-1.3.1.jar", "MaceRoulette-Velocity-")
CONFIG_FILES = {
    "frontend": ("config/paper-frontend.yml", "MaceRoulette/config.yml"),
    "backend": ("config/paper-backend.yml", "MaceRoulette/config.yml"),
    "velocity": ("config/velocity.properties", "maceroulette-velocity/config.properties"),
}
ROLE_ROOTS = ("hub", "backend", "velocity")

class InstallError(RuntimeError):
    pass

def sha256(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()

def safe_relative(name: str) -> Path:
    path = Path(name)
    if path.is_absolute() or ".." in path.parts or not path.parts:
        raise InstallError(f"unsafe archive member: {name!r}")
    return path

def read_bundle(bundle: Path, expected: str) -> dict[str, bytes]:
    if not re.fullmatch(r"[0-9a-fA-F]{64}", expected or ""):
        raise InstallError("--bundle-sha256 must be a 64-digit SHA-256 obtained from trusted CI output")
    raw = bundle.read_bytes()
    if sha256(raw).lower() != expected.lower():
        raise InstallError("bundle SHA-256 mismatch; no target files were changed")
    try:
        with zipfile.ZipFile(bundle) as archive:
            names = archive.namelist()
            if len(names) != len(set(names)):
                raise InstallError("bundle contains duplicate paths")
            for name in names:
                safe_relative(name)
            if "SHA256SUMS" not in names:
                raise InstallError("bundle does not contain SHA256SUMS")
            contents = {name: archive.read(name) for name in names if not name.endswith("/")}
    except (OSError, zipfile.BadZipFile, KeyError) as failure:
        raise InstallError(f"could not safely read bundle: {failure}") from failure
    declared: dict[str, str] = {}
    for line in contents["SHA256SUMS"].decode("utf-8").splitlines():
        match = re.fullmatch(r"([0-9a-f]{64})  ([^\r\n]+)", line)
        if not match:
            raise InstallError("malformed bundle SHA256SUMS")
        digest, name = match.groups()
        safe_relative(name)
        if name in declared:
            raise InstallError(f"duplicate checksum entry for {name}")
        declared[name] = digest
    actual_members = set(contents) - {"SHA256SUMS"}
    if set(declared) != actual_members:
        raise InstallError("bundle checksum manifest does not exactly cover its files")
    for name, digest in declared.items():
        if sha256(contents[name]) != digest:
            raise InstallError(f"bundle member checksum mismatch: {name}")
    required = {PAPER_FILES["frontend"][0], PAPER_FILES["backend"][0], VELOCITY_FILE[0],
                "config/paper.yml", *(item[0] for item in CONFIG_FILES.values()),
                "INSTALL.md", "tools/install_network_bundle.py",
                "runtime-lock.json", "RELEASE-MANIFEST.json"}
    missing = required - set(contents)
    if missing:
        raise InstallError("required package files are missing: " + ", ".join(sorted(missing)))
    try:
        runtime_lock = json.loads(contents["runtime-lock.json"])
        release_manifest = json.loads(contents["RELEASE-MANIFEST.json"])
    except (json.JSONDecodeError, UnicodeDecodeError) as failure:
        raise InstallError(f"release metadata is not valid JSON: {failure}") from failure
    assertions = release_manifest.get("acceptance_assertions")
    if (runtime_lock.get("schema") != 1
            or set(runtime_lock.get("artifacts", {})) != {"paper", "velocity", "citizens"}
            or release_manifest.get("schema") != 1
            or release_manifest.get("verdict") != "PASS"
            or not re.fullmatch(r"[0-9a-f]{40}", str(release_manifest.get("source_commit", "")))
            or release_manifest.get("runtime_lock_sha256") != sha256(contents["runtime-lock.json"])
            or not isinstance(assertions, dict) or not assertions
            or any(not isinstance(row, dict) or row.get("status") != "PASS" for row in assertions.values())):
        raise InstallError("release manifest does not match a PASS acceptance and pinned runtime lock")
    return contents

def java_major(command: str) -> int:
    try:
        result = subprocess.run([command, "-version"], text=True, stdout=subprocess.PIPE,
                                stderr=subprocess.STDOUT, timeout=10, check=False)
    except (OSError, subprocess.TimeoutExpired) as failure:
        raise InstallError(f"could not run configured Java executable {command!r}: {failure}") from failure
    text = result.stdout
    match = re.search(r'version "(?:1\.)?(\d+)', text)
    if result.returncode != 0 or not match:
        raise InstallError(f"could not determine Java version from {command!r}")
    return int(match.group(1))

def validate_roots(args: argparse.Namespace) -> dict[str, Path]:
    roots = {"hub": Path(args.hub_dir).resolve(strict=True),
             "backend": Path(args.backend_dir).resolve(strict=True),
             "velocity": Path(args.velocity_dir).resolve(strict=True)}
    if len({str(p) for p in roots.values()}) != 3:
        raise InstallError("Hub, backend, and Velocity paths must be three distinct directories")
    for role, root in roots.items():
        if not root.is_dir() or root.is_symlink():
            raise InstallError(f"{role} root must be an existing real directory: {root}")
        plugin_dir = root / "plugins"
        if plugin_dir.exists() and (plugin_dir.is_symlink() or not plugin_dir.is_dir()):
            raise InstallError(f"unsafe plugins directory for {role}: {plugin_dir}")
        if role in ("hub", "backend"):
            if not (root / "server.properties").is_file():
                raise InstallError(f"{role} root does not look like a Paper server (server.properties missing)")
            if role == "hub" and not any((plugin_dir).glob("Citizens*.jar")):
                raise InstallError("Hub/frontend is missing a Citizens*.jar dependency in plugins/")
        elif not (root / "velocity.toml").is_file():
            raise InstallError("Velocity root does not contain velocity.toml")
        if plugin_dir.exists():
            for candidate in plugin_dir.glob("MaceRoulette*.jar"):
                if candidate.is_symlink() or not candidate.is_file():
                    raise InstallError(f"unsafe existing Mace Roulette artifact path: {candidate}")
    for role in ("hub", "backend"):
        config = roots[role] / "plugins" / "MaceRoulette" / "config.yml"
        expected_role = "frontend" if role == "hub" else "backend"
        if config.exists():
            if config.is_symlink() or not config.is_file():
                raise InstallError(f"unsafe existing {role} Mace Roulette config: {config}")
            match = re.search(r"(?m)^  role:\s*([A-Za-z_-]+)\s*$", config.read_text(encoding="utf-8"))
            if not match or match.group(1).lower() != expected_role:
                raise InstallError(f"existing {role} config role must be {expected_role}; refusing to overwrite it")
    velocity_config = roots["velocity"] / "plugins" / "maceroulette-velocity" / "config.properties"
    if velocity_config.exists() and (velocity_config.is_symlink() or not velocity_config.is_file()):
        raise InstallError(f"unsafe existing Velocity role config: {velocity_config}")
    return roots

def atomic_write(path: Path, data: bytes, mode: int = 0o644) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    if path.parent.is_symlink() or path.is_symlink():
        raise InstallError(f"refusing symlink install path: {path}")
    fd, temp_name = tempfile.mkstemp(prefix="." + path.name + ".", suffix=".tmp", dir=path.parent)
    temp = Path(temp_name)
    try:
        with os.fdopen(fd, "wb") as out:
            out.write(data)
            out.flush()
            os.fsync(out.fileno())
        os.chmod(temp, mode)
        os.replace(temp, path)
        try:
            directory_fd = os.open(path.parent, os.O_RDONLY)
            try: os.fsync(directory_fd)
            finally: os.close(directory_fd)
        except OSError:
            pass
    finally:
        temp.unlink(missing_ok=True)

def role_plugins(role: str, root: Path) -> list[Path]:
    plugin_dir = root / "plugins"
    if not plugin_dir.exists(): return []
    return sorted(path for path in plugin_dir.glob("MaceRoulette*.jar") if path.is_file() and not path.is_symlink())

def persist_manifest(backup: Path, manifest: dict) -> None:
    atomic_write(backup / "manifest.json",
                 (json.dumps(manifest, indent=2, sort_keys=True) + "\n").encode(), 0o600)

def backup_state(roots: dict[str, Path], backup_root: Path, backup_id: str) -> tuple[Path, dict]:
    backup = backup_root / backup_id
    backup.mkdir(parents=True, mode=0o700)
    os.chmod(backup, 0o700)
    manifest = {"schema": 1, "backup_id": backup_id, "created_utc": int(time.time()), "roles": {}}
    for role, root in roots.items():
        role_data = {"root": str(root), "jars": [], "configs": []}
        for path in role_plugins(role, root):
            relative = path.relative_to(root).as_posix()
            data = path.read_bytes()
            saved = backup / role / relative
            saved.parent.mkdir(parents=True, exist_ok=True, mode=0o700)
            atomic_write(saved, data, 0o600)
            role_data["jars"].append({"path": relative, "backup": saved.relative_to(backup).as_posix(),
                                      "sha256": sha256(data), "mode": stat.S_IMODE(path.stat().st_mode)})
        config_role = "frontend" if role == "hub" else role
        config_rel = CONFIG_FILES[config_role][1]
        config_path = root / "plugins" / config_rel
        cfg = {"path": str(config_path), "existed": config_path.is_file() and not config_path.is_symlink()}
        if cfg["existed"]:
            data = config_path.read_bytes()
            saved = backup / role / "config-backup" / config_path.name
            saved.parent.mkdir(parents=True, exist_ok=True, mode=0o700)
            atomic_write(saved, data, 0o600)
            cfg.update({"backup": saved.relative_to(backup).as_posix(), "sha256": sha256(data),
                        "mode": stat.S_IMODE(config_path.stat().st_mode)})
        role_data["configs"].append(cfg)
        manifest["roles"][role] = role_data
    return backup, manifest

def install(args: argparse.Namespace) -> int:
    if not args.servers_stopped:
        raise InstallError("refusing install without explicit --servers-stopped acknowledgement")
    contents = read_bundle(Path(args.bundle), args.bundle_sha256)
    roots = validate_roots(args)
    if java_major(args.java21) != 21:
        raise InstallError("Paper roles require the supplied --java21 executable to be Java 21")
    if java_major(args.java25) != 25:
        raise InstallError("Velocity 4.3.1 requires the supplied --java25 executable to be Java 25")
    for root in roots.values():
        if not os.access(root, os.W_OK) or (root / "plugins").exists() and not os.access(root / "plugins", os.W_OK):
            raise InstallError(f"target path is not writable: {root}")
    backup_root = Path(args.backup_dir).resolve()
    if backup_root in roots.values() or any(root in backup_root.parents for root in roots.values()):
        raise InstallError("backup directory must be outside all target server roots")
    if args.dry_run:
        print("DRY RUN: checksum, Java, role, Citizens, path, and permissions preflight passed")
        for role, root in roots.items(): print(f"would install {role} under {root}")
        return 0

    backup_root.mkdir(parents=True, exist_ok=True, mode=0o700)
    os.chmod(backup_root, 0o700)
    backup_id = time.strftime("%Y%m%dT%H%M%SZ", time.gmtime()) + "-" + uuid.uuid4().hex[:8]
    backup, manifest = backup_state(roots, backup_root, backup_id)
    # Persist rollback intent before the first live file changes. Planned template hashes let a
    # subsequent process safely remove a default config even if the installer was killed mid-run.
    for role, root in roots.items():
        config_role = "frontend" if role == "hub" else role
        cfg_member, cfg_rel = CONFIG_FILES[config_role]
        cfg_record = manifest["roles"][role]["configs"][0]
        if not cfg_record["existed"]:
            cfg_record["installed_sha256"] = sha256(contents[cfg_member])
    persist_manifest(backup, manifest)
    installs = {
        "hub": (PAPER_FILES["frontend"][0], "MaceRoulette-Frontend-1.2.5.jar"),
        "backend": (PAPER_FILES["backend"][0], "MaceRoulette-Backend-1.2.5.jar"),
        "velocity": (VELOCITY_FILE[0], "MaceRoulette-Velocity-1.3.1.jar"),
    }
    installed: list[Path] = []
    try:
        for role, root in roots.items():
            plugin_dir = root / "plugins"
            plugin_dir.mkdir(parents=True, exist_ok=True)
            for old in role_plugins(role, root):
                old.unlink()
            member, filename = installs[role]
            target = plugin_dir / filename
            atomic_write(target, contents[member])
            installed.append(target)
            test_fail_after = os.environ.get("MACE_INSTALLER_TEST_FAIL_AFTER_ROLE")
            if os.environ.get("MACE_INSTALLER_TEST_MODE") == "1" and test_fail_after == role:
                raise OSError(f"injected test failure after installing {role}")
            config_role = "frontend" if role == "hub" else role
            cfg_member, cfg_rel = CONFIG_FILES[config_role]
            cfg_target = plugin_dir / cfg_rel
            if not cfg_target.exists():
                atomic_write(cfg_target, contents[cfg_member], 0o600 if role == "velocity" else 0o640)
            if os.environ.get("MACE_INSTALLER_TEST_MODE") == "1" and os.environ.get(
                    "MACE_INSTALLER_TEST_CRASH_AFTER_ROLE") == role:
                os._exit(97)  # child-process crash simulation; never enabled outside fixture tests
        manifest["installed"] = [{"path": str(path), "sha256": sha256(path.read_bytes())} for path in installed]
        persist_manifest(backup, manifest)
        print(f"Installed all three roles. Verified rollback backup: {backup}")
        print("Post-install: confirm each plugin's startup log, role/identity, secret environment, private ACLs, and /mrnetwork status before opening access.")
        return 0
    except Exception as failure:
        print(f"installation failed; attempting rollback from verified backup {backup}: {failure}", file=sys.stderr)
        try:
            rollback_manifest(backup, manifest)
        except Exception as rollback_failure:
            raise InstallError(f"installation failed ({failure}); automatic rollback also failed ({rollback_failure}); preserve {backup}") from failure
        raise InstallError(f"installation failed and previous local files were restored: {failure}") from failure

def verified_backup_file(backup: Path, relative: Path) -> Path:
    candidate = backup
    for part in relative.parts:
        candidate = candidate / part
        if candidate.is_symlink(): raise InstallError(f"symlink in rollback backup path: {candidate}")
    if not candidate.is_file(): raise InstallError(f"missing rollback backup file: {candidate}")
    if not candidate.resolve(strict=True).is_relative_to(backup.resolve(strict=True)):
        raise InstallError(f"rollback backup file escapes its root: {candidate}")
    return candidate

def rollback_plan(backup: Path, manifest: dict, supplied_roots: dict[str, Path] | None = None) -> list[tuple[str, Path, list[tuple[Path, bytes, int]], list[tuple[Path, str | None]]]]:
    if (manifest.get("schema") != 1 or not isinstance(manifest.get("roles"), dict)
            or set(manifest["roles"]) != set(ROLE_ROOTS)):
        raise InstallError("rollback manifest schema/roles mismatch")
    plan = []
    for role in ROLE_ROOTS:
        role_data = manifest["roles"][role]
        if not isinstance(role_data, dict) or not isinstance(role_data.get("root"), str):
            raise InstallError(f"invalid rollback role record: {role}")
        root = Path(role_data["root"]).resolve(strict=True)
        if not root.is_dir() or root.is_symlink():
            raise InstallError(f"rollback target changed or unavailable: {root}")
        if supplied_roots and root != supplied_roots[role]:
            raise InstallError(f"{role} path does not match the selected backup")
        plugin_dir = root / "plugins"
        if plugin_dir.is_symlink() or (plugin_dir.exists() and not plugin_dir.is_dir()):
            raise InstallError(f"unsafe rollback plugins directory: {plugin_dir}")
        restores = []
        for item in role_data.get("jars", []):
            if not isinstance(item, dict): raise InstallError(f"invalid backup JAR record for {role}")
            relative = safe_relative(item.get("path", ""))
            saved_rel = safe_relative(item.get("backup", ""))
            if relative.parent.as_posix() != "plugins" or not relative.name.startswith("MaceRoulette") or not relative.name.endswith(".jar"):
                raise InstallError(f"unsafe rollback artifact path: {relative}")
            if not re.fullmatch(r"[0-9a-f]{64}", str(item.get("sha256", ""))) or not isinstance(item.get("mode"), int):
                raise InstallError(f"invalid backup digest/permissions for {relative}")
            saved = verified_backup_file(backup, saved_rel)
            data = saved.read_bytes()
            if sha256(data) != item["sha256"]: raise InstallError(f"backup checksum mismatch: {saved}")
            restores.append((root / relative, data, item["mode"] & 0o777))
        config_role = "frontend" if role == "hub" else role
        expected_config = root / "plugins" / CONFIG_FILES[config_role][1]
        configs = role_data.get("configs")
        if not isinstance(configs, list) or len(configs) != 1 or not isinstance(configs[0], dict):
            raise InstallError(f"invalid config backup record for {role}")
        cfg = configs[0]
        config_path = Path(cfg.get("path", "")).resolve(strict=False)
        if config_path != expected_config or not isinstance(cfg.get("existed"), bool):
            raise InstallError(f"unsafe rollback config path/record for {role}")
        if cfg["existed"]:
            saved_rel = safe_relative(cfg.get("backup", ""))
            saved = verified_backup_file(backup, saved_rel)
            if sha256(saved.read_bytes()) != cfg.get("sha256"):
                raise InstallError(f"config backup checksum mismatch for {role}")
        elif cfg.get("installed_sha256") is not None and not re.fullmatch(r"[0-9a-f]{64}", cfg["installed_sha256"]):
            raise InstallError(f"invalid installed config digest for {role}")
        remove_config = None
        if not cfg["existed"]:
            remove_config = (expected_config, cfg.get("installed_sha256"))
        plan.append((role, root, restores, [remove_config] if remove_config else []))
    return plan

def rollback_manifest(backup: Path, manifest: dict, supplied_roots: dict[str, Path] | None = None) -> None:
    plan = rollback_plan(backup, manifest, supplied_roots)
    # Validate every target path before mutating any role. No symlink is followed during cleanup.
    for role, root, restores, configs in plan:
        plugin_dir = root / "plugins"
        if plugin_dir.exists():
            for current in plugin_dir.glob("MaceRoulette*.jar"):
                if current.is_symlink() or not current.is_file():
                    raise InstallError(f"unsafe current rollback artifact: {current}")
        for target, _, _ in restores:
            if target.parent.is_symlink() or (target.exists() and target.is_symlink()):
                raise InstallError(f"unsafe rollback destination: {target}")
        for path, _ in configs:
            if path.parent.is_symlink() or (path.exists() and path.is_symlink()):
                raise InstallError(f"unsafe rollback config destination: {path}")
    for role, root, restores, configs in plan:
        plugin_dir = root / "plugins"
        if plugin_dir.exists():
            for current in plugin_dir.glob("MaceRoulette*.jar"): current.unlink()
        for target, data, mode in restores: atomic_write(target, data, mode)
        # Configs are never overwritten. Remove only a newly-installed exact template, if unchanged.
        for path, expected_hash in configs:
            if path.exists() and expected_hash and sha256(path.read_bytes()) == expected_hash:
                path.unlink()

def rollback(args: argparse.Namespace) -> int:
    if not re.fullmatch(r"[0-9]{8}T[0-9]{6}Z-[0-9a-f]{8}", args.backup_id or ""):
        raise InstallError("invalid rollback backup ID")
    backup_root = Path(args.backup_dir).resolve(strict=True)
    backup = backup_root / args.backup_id
    if backup.is_symlink() or not backup.is_dir(): raise InstallError("unknown rollback backup ID")
    manifest_path = backup / "manifest.json"
    if manifest_path.is_symlink() or not manifest_path.is_file():
        raise InstallError("rollback manifest missing or unsafe")
    manifest = json.loads(manifest_path.read_text(encoding="utf-8"))
    if manifest.get("backup_id") != args.backup_id:
        raise InstallError("rollback manifest identity mismatch")
    if not args.servers_stopped: raise InstallError("refusing rollback without --servers-stopped acknowledgement")
    supplied_roots = {"hub": Path(args.hub_dir).resolve(strict=True),
                      "backend": Path(args.backend_dir).resolve(strict=True),
                      "velocity": Path(args.velocity_dir).resolve(strict=True)}
    if len(set(supplied_roots.values())) != len(ROLE_ROOTS):
        raise InstallError("rollback requires three distinct server paths")
    rollback_plan(backup, manifest, supplied_roots)
    if args.dry_run:
        print(f"DRY RUN: verified rollback backup {backup}")
        return 0
    rollback_manifest(backup, manifest, supplied_roots)
    print(f"Rolled back from verified backup {backup}")
    return 0

def parse_args(argv: list[str]) -> argparse.Namespace:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("mode", choices=("install", "rollback"))
    parser.add_argument("--bundle")
    parser.add_argument("--bundle-sha256")
    parser.add_argument("--hub-dir", required=True)
    parser.add_argument("--backend-dir", required=True)
    parser.add_argument("--velocity-dir", required=True)
    parser.add_argument("--backup-dir", required=True)
    parser.add_argument("--backup-id")
    parser.add_argument("--java21", default="java")
    parser.add_argument("--java25", default="java")
    parser.add_argument("--servers-stopped", action="store_true")
    parser.add_argument("--dry-run", action="store_true")
    args = parser.parse_args(argv)
    if args.mode == "install" and not args.bundle: parser.error("install requires --bundle")
    if args.mode == "rollback" and not args.backup_id: parser.error("rollback requires --backup-id")
    return args

def main(argv: list[str]) -> int:
    args = parse_args(argv)
    try:
        return install(args) if args.mode == "install" else rollback(args)
    except (InstallError, OSError, ValueError, KeyError, json.JSONDecodeError) as failure:
        print(f"ERROR: {failure}", file=sys.stderr)
        return 1

if __name__ == "__main__":
    raise SystemExit(main(sys.argv[1:]))
