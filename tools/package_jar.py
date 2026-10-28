#!/usr/bin/env python3
"""Packages compiled classes and resources into a Bukkit/Paper plugin jar (no `jar` tool needed)."""
import os
import sys
import zipfile

MANIFEST = """Manifest-Version: 1.0
Implementation-Title: MaceRoulette
Implementation-Version: {version}
Created-By: Mace Roulette build script

"""


def collect_classes(root):
    out = []
    for base, _dirs, files in os.walk(root):
        for name in files:
            if name.endswith('.class'):
                full = os.path.join(base, name)
                arc = os.path.relpath(full, root)
                out.append((full, arc.replace(os.sep, '/')))
    return sorted(out, key=lambda item: item[1])


# A fixed timestamp makes the jar reproducible: rebuilding the same sources yields the exact same
# bytes, so a published SHA-256 can be verified by anyone.
FIXED_DATE = (2024, 1, 1, 0, 0, 0)


def _add(jar, arc_name, data):
    info = zipfile.ZipInfo(arc_name, date_time=FIXED_DATE)
    info.compress_type = zipfile.ZIP_DEFLATED
    info.external_attr = 0o644 << 16
    jar.writestr(info, data)


def main():
    classes_dir, resources_dir, jar_path, version = sys.argv[1:5]
    entries = collect_classes(classes_dir)
    if not entries:
        print('error: no compiled classes found', file=sys.stderr)
        return 1
    with zipfile.ZipFile(jar_path, 'w', zipfile.ZIP_DEFLATED) as jar:
        _add(jar, 'META-INF/MANIFEST.MF', MANIFEST.format(version=version).encode('utf-8'))
        for full, arc in entries:
            with open(full, 'rb') as handle:
                _add(jar, arc, handle.read())
        for name in ('plugin.yml', 'config.yml', 'messages.yml'):
            path = os.path.join(resources_dir, name)
            if not os.path.isfile(path):
                print('error: missing resource ' + name, file=sys.stderr)
                return 1
            with open(path, 'rb') as handle:
                _add(jar, name, handle.read())
        if os.path.isdir(os.path.join(resources_dir, 'assets')):
            for base, _dirs, files in os.walk(os.path.join(resources_dir, 'assets')):
                for name in files:
                    full = os.path.join(base, name)
                    arc = os.path.relpath(full, resources_dir).replace(os.sep, '/')
                    with open(full, 'rb') as handle:
                        _add(jar, arc, handle.read())
    print('   packaged %d classes' % len(entries))
    return 0


if __name__ == '__main__':
    sys.exit(main())
