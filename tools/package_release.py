#!/usr/bin/env python3
"""Create the owner-facing, versioned distribution ZIP deterministically."""
from __future__ import annotations
import hashlib
from pathlib import Path
from zipfile import ZIP_DEFLATED, ZipFile, ZipInfo

ROOT = Path(__file__).resolve().parents[1]
VERSION = "1.3.1"
JAR = ROOT / "dist" / f"MaceRoulette-{VERSION}.jar"
OUTPUT = ROOT / "release" / f"MaceRoulette-{VERSION}.zip"
ROOT_NAME = f"MaceRoulette-{VERSION}"

FILES = {
    f"{ROOT_NAME}/README.txt": ROOT / "release" / "PACKAGE_README.txt",
    f"{ROOT_NAME}/MaceRoulette-{VERSION}.jar": JAR,
    f"{ROOT_NAME}/optional-integrations/README.txt": ROOT / "release" / "OPTIONAL_INTEGRATIONS_README.txt",
    f"{ROOT_NAME}/defaults/config.yml": ROOT / "src/main/resources/config.yml",
    f"{ROOT_NAME}/defaults/messages.yml": ROOT / "src/main/resources/messages.yml",
    f"{ROOT_NAME}/docs/SETUP.md": ROOT / "docs/SETUP.md",
    f"{ROOT_NAME}/docs/COMMANDS_PERMISSIONS.md": ROOT / "docs/COMMANDS_PERMISSIONS.md",
    f"{ROOT_NAME}/docs/CONFIGURATION.md": ROOT / "docs/CONFIGURATION.md",
    f"{ROOT_NAME}/docs/ARCHITECTURE.md": ROOT / "docs/ARCHITECTURE.md",
    f"{ROOT_NAME}/docs/OPTIONAL_INTEGRATIONS.md": ROOT / "docs/OPTIONAL_INTEGRATIONS.md",
    f"{ROOT_NAME}/docs/TESTING.md": ROOT / "docs/TESTING.md",
    f"{ROOT_NAME}/docs/REFERENCE_REVIEW.md": ROOT / "docs/REFERENCE_REVIEW.md",
}

def main() -> None:
    missing = [str(path.relative_to(ROOT)) for path in [JAR, *FILES.values()] if not path.is_file()]
    if missing:
        raise SystemExit("missing release inputs: " + ", ".join(missing))
    OUTPUT.parent.mkdir(parents=True, exist_ok=True)
    with ZipFile(OUTPUT, "w", compression=ZIP_DEFLATED, compresslevel=9) as archive:
        for name, path in sorted(FILES.items()):
            info = ZipInfo(name, date_time=(2026, 12, 13, 0, 0, 0))
            info.compress_type = ZIP_DEFLATED
            info.external_attr = 0o644 << 16
            archive.writestr(info, path.read_bytes())
    digest = hashlib.sha256(OUTPUT.read_bytes()).hexdigest()
    print(f"created {OUTPUT.relative_to(ROOT)} ({OUTPUT.stat().st_size} bytes)")
    print(f"sha256 {digest}")

if __name__ == "__main__":
    main()
