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


def main():
    classes_dir, resources_dir, jar_path, version = sys.argv[1:5]
    entries = collect_classes(classes_dir)
    if not entries:
        print('error: no compiled classes found', file=sys.stderr)
        return 1
    with zipfile.ZipFile(jar_path, 'w', zipfile.ZIP_DEFLATED) as jar:
        jar.writestr('META-INF/MANIFEST.MF', MANIFEST.format(version=version))
        for full, arc in entries:
            jar.write(full, arc)
        for name in ('plugin.yml', 'config.yml', 'messages.yml'):
            path = os.path.join(resources_dir, name)
            if not os.path.isfile(path):
                print('error: missing resource ' + name, file=sys.stderr)
                return 1
            jar.write(path, name)
        if os.path.isdir(os.path.join(resources_dir, 'assets')):
            for base, _dirs, files in os.walk(os.path.join(resources_dir, 'assets')):
                for name in files:
                    full = os.path.join(base, name)
                    arc = os.path.relpath(full, resources_dir).replace(os.sep, '/')
                    jar.write(full, arc)
    print('   packaged %d classes' % len(entries))
    return 0


if __name__ == '__main__':
    sys.exit(main())
