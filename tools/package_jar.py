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


def _stamp_version(plugin_yml, version):
    """Replace the top-level ``version:`` line of plugin.yml with the build's version."""
    out = []
    stamped = False
    for line in plugin_yml.splitlines():
        if not stamped and line.startswith('version:'):
            out.append('version: ' + version)
            stamped = True
        else:
            out.append(line)
    if not stamped:
        out.append('version: ' + version)
    return '\n'.join(out) + '\n'


def main():
    if len(sys.argv) not in (5, 6):
        print('usage: package_jar.py CLASSES RESOURCES OUTPUT VERSION [ROLE]', file=sys.stderr)
        return 2
    classes_dir, resources_dir, jar_path, version = sys.argv[1:5]
    role = sys.argv[5] if len(sys.argv) == 6 else None
    if role not in (None, 'standalone', 'backend', 'frontend'):
        print('error: unsupported Paper role ' + str(role), file=sys.stderr)
        return 2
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
                data = handle.read()
            if name == 'plugin.yml':
                # The build script owns the version (it also names the jar and fills the manifest),
                # so a stale literal can never make the running plugin report the wrong version.
                data = _stamp_version(data.decode('utf-8'), version).encode('utf-8')
            elif name == 'config.yml' and role is not None:
                import re
                text = data.decode('utf-8')
                text, count = re.subn(r'(?m)^(  role:) [^\n]+$', r'\1 ' + role, text, count=1)
                if count != 1:
                    print('error: config.yml has no network.role default', file=sys.stderr)
                    return 1
                data = text.encode('utf-8')
            _add(jar, name, data)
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
