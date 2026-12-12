#!/usr/bin/env python3
"""Assemble a deterministic local-install bundle for the built Paper roles and Velocity bridge."""
import hashlib
import json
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
    if len(sys.argv) not in (4, 6):
        print('usage: package_network_bundle.py DIST_ROOT VELOCITY_JAR VERSION [RUNTIME_LOCK RELEASE_MANIFEST]', file=sys.stderr)
        return 2
    dist = Path(sys.argv[1]).resolve()
    velocity = Path(sys.argv[2]).resolve()
    version = sys.argv[3]
    if not re.fullmatch(r"[0-9]+\.[0-9]+\.[0-9]+", version):
        print('VERSION must be a numeric semantic version', file=sys.stderr)
        return 2
    runtime_lock = Path(sys.argv[4]).resolve() if len(sys.argv) == 6 else None
    release_manifest = Path(sys.argv[5]).resolve() if len(sys.argv) == 6 else None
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
    if (runtime_lock is None) != (release_manifest is None):
        print('RUNTIME_LOCK and RELEASE_MANIFEST must be supplied together', file=sys.stderr)
        return 2
    if runtime_lock is not None and release_manifest is not None:
        try:
            lock_data = runtime_lock.read_bytes()
            lock = json.loads(lock_data)
            manifest = json.loads(release_manifest.read_bytes())
        except (OSError, json.JSONDecodeError) as failure:
            print(f'invalid release metadata: {failure}', file=sys.stderr)
            return 1
        if lock.get('schema') != 1 or set(lock.get('artifacts', {})) != {'paper', 'velocity', 'citizens'}:
            print('runtime lock is missing pinned Paper, Velocity, or Citizens provenance', file=sys.stderr)
            return 1
        assertions = manifest.get('acceptance_assertions')
        if (manifest.get('schema') != 1 or manifest.get('verdict') != 'PASS'
                or not re.fullmatch(r'[0-9a-f]{40}', str(manifest.get('source_commit', '')))
                or manifest.get('runtime_lock_sha256') != digest(lock_data)
                or not isinstance(assertions, dict) or not assertions
                or any(not isinstance(row, dict) or row.get('status') != 'PASS' for row in assertions.values())):
            print('release manifest does not prove exact-source acceptance and runtime provenance', file=sys.stderr)
            return 1
        files['runtime-lock.json'] = runtime_lock
        files['RELEASE-MANIFEST.json'] = release_manifest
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
