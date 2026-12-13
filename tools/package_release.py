#!/usr/bin/env python3
"""Create or reproducibility-check the versioned owner ZIP without overwriting artifacts."""
from __future__ import annotations
import hashlib
import io
import sys
from pathlib import Path
from zipfile import ZIP_DEFLATED, ZipFile, ZipInfo

ROOT = Path(__file__).resolve().parents[1]
VERSION = "1.3.3"
JAR = ROOT / "dist" / f"MaceRoulette-{VERSION}.jar"
OUTPUT = ROOT / "release" / f"MaceRoulette-{VERSION}.zip"
SIDECAR = ROOT / "release" / f"SHA256SUMS-{VERSION}.txt"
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


def main() -> None:
    verify_only = len(sys.argv) == 2 and sys.argv[1] == "--verify"
    if len(sys.argv) > 1 and not verify_only:
        raise SystemExit("usage: package_release.py [--verify]")
    archive_bytes = render_archive()
    if verify_only:
        if not OUTPUT.is_file():
            raise SystemExit(f"missing package to verify: {OUTPUT}")
        if OUTPUT.read_bytes() != archive_bytes:
            raise SystemExit("reproducibility check failed: existing owner ZIP differs from current inputs")
        print(f"reproducible ZIP verified: {OUTPUT.relative_to(ROOT)}")
        return

    if OUTPUT.exists() or SIDECAR.exists():
        raise SystemExit("refusing to overwrite an existing versioned package or checksum")
    OUTPUT.parent.mkdir(parents=True, exist_ok=True)
    OUTPUT.write_bytes(archive_bytes)
    zip_digest = hashlib.sha256(archive_bytes).hexdigest()
    SIDECAR.write_text(f"{zip_digest}  {OUTPUT.name}\n", encoding="utf-8")
    print(f"created {OUTPUT.relative_to(ROOT)} ({OUTPUT.stat().st_size} bytes)")
    print(f"created {SIDECAR.relative_to(ROOT)}")
    print(f"zip sha256 {zip_digest}")


if __name__ == "__main__":
    main()
