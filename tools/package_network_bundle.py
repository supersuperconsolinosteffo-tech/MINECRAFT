#!/usr/bin/env python3
"""Assemble a deterministic local-install bundle for the built Paper roles and Velocity bridge."""
import hashlib
import os
from pathlib import Path
import re
import sys
import zipfile

FIXED = (2024, 1, 1, 0, 0, 0)

def digest(data):
    return hashlib.sha256(data).hexdigest()

def add(zf, name, data):
    info = zipfile.ZipInfo(name, FIXED)
    info.compress_type = zipfile.ZIP_DEFLATED
    info.external_attr = 0o644 << 16
    zf.writestr(info, data)

def main():
    if len(sys.argv) != 4:
        print('usage: package_network_bundle.py DIST_ROOT VELOCITY_JAR VERSION', file=sys.stderr)
        return 2
    dist = Path(sys.argv[1]).resolve()
    velocity = Path(sys.argv[2]).resolve()
    version = sys.argv[3]
    paper_version = '1.2.5'
    files = {
        f'Paper/Hub-MaceRoulette-Frontend-{paper_version}.jar': dist / f'MaceRoulette-Frontend-{paper_version}.jar',
        f'Paper/Dedicated-MaceRoulette-Backend-{paper_version}.jar': dist / f'MaceRoulette-Backend-{paper_version}.jar',
        f'Velocity/MaceRoulette-Velocity-{version}.jar': velocity,
        'config/paper.yml': dist / 'config.yml',
        'config/paper-frontend.yml': dist / 'config-frontend.yml',
        'config/paper-backend.yml': dist / 'config-backend.yml',
        'config/velocity.properties': Path(__file__).resolve().parents[1] / 'velocity-plugin/src/main/resources/config.properties',
        'INSTALL.md': Path(__file__).resolve().parents[1] / 'docs/network/INSTALL_NETWORK.md',
        'tools/install_network_bundle.py': Path(__file__).resolve().parents[0] / 'install_network_bundle.py',
    }
    for label, path in files.items():
        if not path.is_file():
            print(f'missing bundle input: {label} ({path})', file=sys.stderr)
            return 1
    contents = {name: path.read_bytes() for name, path in files.items()}
    listing = ''.join(f'{digest(data)}  {name}\n' for name, data in sorted(contents.items()))
    contents['SHA256SUMS'] = listing.encode()
    output = dist / f'MaceRoulette-Network-{version}.zip'
    with zipfile.ZipFile(output, 'w') as archive:
        for name, data in sorted(contents.items()):
            add(archive, name, data)
    print(f'network bundle: {output} ({output.stat().st_size} bytes) sha256={digest(output.read_bytes())}')
    return 0

if __name__ == '__main__':
    raise SystemExit(main())
