#!/usr/bin/env python3
"""Create, deterministically regenerate, or verify the versioned owner ZIP."""
from __future__ import annotations
import hashlib
import io
import os
import sys
import tempfile
from pathlib import Path
from zipfile import ZIP_DEFLATED, BadZipFile, ZipFile, ZipInfo

ROOT = Path(__file__).resolve().parents[1]
VERSION = "1.3.3"
JAR = ROOT / "dist" / f"MaceRoulette-{VERSION}.jar"
OUTPUT = ROOT / "release" / f"MaceRoulette-{VERSION}.zip"
SIDECAR = ROOT / "release" / f"SHA256SUMS-{VERSION}.txt"
GLOBAL_SUMS = ROOT / "release" / "SHA256SUMS.txt"
JAR_MANIFEST_PATH = f"dist/MaceRoulette-{VERSION}.jar"
ZIP_MANIFEST_PATH = f"release/MaceRoulette-{VERSION}.zip"
ROOT_NAME = f"MaceRoulette-{VERSION}"

FILES = {
    f"{ROOT_NAME}/README.md": ROOT / "release" / f"README-{VERSION}.md",
    f"{ROOT_NAME}/MaceRoulette-{VERSION}.jar": JAR,
    f"{ROOT_NAME}/defaults/config.yml": ROOT / "src/main/resources/config.yml",
    f"{ROOT_NAME}/defaults/messages.yml": ROOT / "src/main/resources/messages.yml",
    f"{ROOT_NAME}/docs/SETUP.md": ROOT / "docs/SETUP.md",
    f"{ROOT_NAME}/docs/COMMANDS_PERMISSIONS.md": ROOT / "docs/COMMANDS_PERMISSIONS.md",
    f"{ROOT_NAME}/docs/CONFIGURATION.md": ROOT / "docs/CONFIGURATION.md",
    f"{ROOT_NAME}/docs/OPTIONAL_INTEGRATIONS.md": ROOT / "docs/OPTIONAL_INTEGRATIONS.md",
    f"{ROOT_NAME}/docs/TROUBLESHOOTING.md": ROOT / "docs/TROUBLESHOOTING.md",
    f"{ROOT_NAME}/docs/TESTING.md": ROOT / "docs/TESTING.md",
    f"{ROOT_NAME}/docs/ARCHITECTURE.md": ROOT / "docs/ARCHITECTURE.md",
}


def render_archive() -> bytes:
    missing = [str(path.relative_to(ROOT)) for path in FILES.values() if not path.is_file()]
    if missing:
        raise SystemExit("missing release inputs: " + ", ".join(missing))
    payloads = {name: path.read_bytes() for name, path in FILES.items()}
    checksums = []
    for name, data in sorted(payloads.items()):
        relative = name.removeprefix(ROOT_NAME + "/")
        checksums.append(f"{hashlib.sha256(data).hexdigest()}  {relative}")
    payloads[f"{ROOT_NAME}/checksums/SHA256SUMS.txt"] = (
        "\n".join(checksums) + "\n"
    ).encode("utf-8")

    output = io.BytesIO()
    with ZipFile(output, "w", compression=ZIP_DEFLATED, compresslevel=9) as archive:
        for name, data in sorted(payloads.items()):
            info = ZipInfo(name, date_time=(2026, 12, 13, 0, 0, 0))
            info.compress_type = ZIP_DEFLATED
            info.external_attr = 0o644 << 16
            archive.writestr(info, data)
    return output.getvalue()


def _sha256(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


def _manifest_payloads(archive_bytes: bytes) -> tuple[bytes, bytes]:
    jar_bytes = JAR.read_bytes()
    zip_digest = _sha256(archive_bytes)
    jar_digest = _sha256(jar_bytes)
    current_entries = {
        JAR_MANIFEST_PATH: f"{jar_digest}  {JAR_MANIFEST_PATH}",
        ZIP_MANIFEST_PATH: f"{zip_digest}  {ZIP_MANIFEST_PATH}",
    }
    # The downloadable versioned sidecar is portable beside the ZIP; the global manifest also
    # includes the build JAR and uses repository-root-relative paths.
    sidecar = f"{zip_digest}  {OUTPUT.name}\n".encode("utf-8")

    # Retain checksums for other versions while replacing only the two 1.3.3 package entries.
    prior: dict[str, str] = {}
    if GLOBAL_SUMS.is_file():
        for line_number, raw in enumerate(GLOBAL_SUMS.read_text(encoding="utf-8").splitlines(), 1):
            if not raw.strip():
                continue
            parts = raw.split("  ", 1)
            if len(parts) != 2 or len(parts[0]) != 64 or not parts[1]:
                raise SystemExit(f"invalid checksum entry at {GLOBAL_SUMS.relative_to(ROOT)}:{line_number}")
            path = parts[1]
            if path not in current_entries:
                prior[path] = raw
    merged = {**prior, **current_entries}
    global_manifest = ("\n".join(merged[path] for path in sorted(merged)) + "\n").encode("utf-8")
    return sidecar, global_manifest


def _verify_archive(archive_bytes: bytes) -> None:
    try:
        with ZipFile(io.BytesIO(archive_bytes), "r") as archive:
            damaged = archive.testzip()
            if damaged is not None:
                raise SystemExit(f"ZIP integrity check failed at {damaged}")
            embedded_jar = archive.read(f"{ROOT_NAME}/MaceRoulette-{VERSION}.jar")
    except (OSError, BadZipFile, KeyError, ValueError) as failure:
        raise SystemExit(f"invalid owner ZIP: {failure}") from failure
    if embedded_jar != JAR.read_bytes():
        raise SystemExit("owner ZIP's embedded JAR is not byte-identical to the build JAR")


def _write_atomically(outputs: dict[Path, bytes]) -> None:
    staged: list[tuple[Path, Path]] = []
    try:
        for target, data in outputs.items():
            target.parent.mkdir(parents=True, exist_ok=True)
            with tempfile.NamedTemporaryFile(dir=target.parent, prefix=target.name + ".",
                                             suffix=".tmp", delete=False) as handle:
                handle.write(data)
                staged.append((Path(handle.name), target))
        for temporary, target in staged:
            os.replace(temporary, target)
    finally:
        for temporary, _target in staged:
            if temporary.exists():
                temporary.unlink()


def main() -> int:
    if len(sys.argv) != 2 or sys.argv[1] not in ("--create", "--regenerate", "--verify"):
        print("usage: package_release.py --create|--regenerate|--verify", file=sys.stderr)
        return 2
    mode = sys.argv[1]
    archive_bytes = render_archive()
    _verify_archive(archive_bytes)
    sidecar, global_manifest = _manifest_payloads(archive_bytes)

    if mode == "--verify":
        missing = [path.relative_to(ROOT) for path in (OUTPUT, SIDECAR, GLOBAL_SUMS) if not path.is_file()]
        if missing:
            raise SystemExit("missing release verification files: " + ", ".join(map(str, missing)))
        existing_archive = OUTPUT.read_bytes()
        if existing_archive != archive_bytes:
            raise SystemExit("reproducibility check failed: existing owner ZIP differs from current inputs")
        _verify_archive(existing_archive)
        if SIDECAR.read_bytes() != sidecar:
            raise SystemExit("versioned SHA-256 manifest does not match the JAR and ZIP")
        if GLOBAL_SUMS.read_bytes() != global_manifest:
            raise SystemExit("global SHA-256 manifest does not match the release artifacts")
        print(f"reproducible ZIP, embedded JAR, and SHA-256 manifests verified: {OUTPUT.relative_to(ROOT)}")
        return 0

    if mode == "--create" and any(path.exists() for path in (OUTPUT, SIDECAR)):
        raise SystemExit("refusing to overwrite an existing release; use --regenerate explicitly")
    _write_atomically({OUTPUT: archive_bytes, SIDECAR: sidecar, GLOBAL_SUMS: global_manifest})
    verb = "created" if mode == "--create" else "regenerated"
    print(f"{verb} {OUTPUT.relative_to(ROOT)} ({OUTPUT.stat().st_size} bytes)")
    print(f"updated {SIDECAR.relative_to(ROOT)} and {GLOBAL_SUMS.relative_to(ROOT)}")
    print(f"JAR sha256 {_sha256(JAR.read_bytes())}")
    print(f"ZIP sha256 {_sha256(archive_bytes)}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
