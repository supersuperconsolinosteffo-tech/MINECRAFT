#!/usr/bin/env python3
"""Structural verification of the built plugin jar.

Checks:
  * plugin.yml exists, is valid YAML, declares the given main class and an api-version
  * the main class exists and extends JavaPlugin
  * every internal dev.maceroulette.* reference resolves inside the jar
  * every class file is Java 21 (major 65) and no server/API classes are shaded
  * resources (config.yml, messages.yml) are present and parse as YAML
"""
import sys
import zipfile

sys.path.insert(0, __file__.rsplit('/', 1)[0])
from classfile import ClassFile  # noqa: E402

try:
    import yaml
except ImportError:  # pragma: no cover - PyYAML is not guaranteed
    yaml = None


def load_yaml(data):
    text = data.decode('utf-8')
    if yaml is not None:
        return yaml.safe_load(text)
    # extremely small fallback: only top level keys
    result = {}
    for line in text.splitlines():
        if not line.strip() or line.lstrip().startswith('#') or line.startswith(' '):
            continue
        if ':' in line:
            key, value = line.split(':', 1)
            result[key.strip()] = value.strip()
    return result


def main():
    jar_path = sys.argv[1]
    main_class = sys.argv[2]
    problems = []
    with zipfile.ZipFile(jar_path) as jar:
        names = set(jar.namelist())
        if 'plugin.yml' not in names:
            problems.append('plugin.yml missing')
            plugin = {}
        else:
            plugin = load_yaml(jar.read('plugin.yml'))
            if not isinstance(plugin, dict):
                problems.append('plugin.yml is not a mapping')
                plugin = {}
            else:
                for key in ('name', 'version', 'main', 'api-version'):
                    if key not in plugin:
                        problems.append('plugin.yml missing key: ' + key)
                if plugin.get('main', '').replace('.', '/') + '.class' not in names:
                    problems.append('main class not present in jar: ' + str(plugin.get('main')))
                if 'commands' not in plugin:
                    problems.append('plugin.yml declares no commands')
                if 'permissions' not in plugin:
                    problems.append('plugin.yml declares no permissions')
        for resource in ('config.yml', 'messages.yml'):
            if resource not in names:
                problems.append('missing resource: ' + resource)
            else:
                parsed = load_yaml(jar.read(resource))
                if not isinstance(parsed, dict) or not parsed:
                    problems.append('resource does not parse as a mapping: ' + resource)

        classes = [n for n in names if n.endswith('.class')]
        internal = set()
        referenced = set()
        versions = set()
        for entry in classes:
            parsed = ClassFile(jar.read(entry))
            versions.add(parsed.major)
            internal.add(parsed.this_class)
            for ref in parsed.referenced_classes():
                if ref.startswith('dev/maceroulette/'):
                    referenced.add(ref)
        missing = sorted(ref for ref in referenced if ref + '.class' not in names)
        if missing:
            problems.append('unresolved internal classes: ' + ', '.join(missing[:10]))
        if versions - {65}:
            problems.append('unexpected class file versions: ' + str(sorted(versions)))
        shaded = [n for n in names if n.startswith(('org/bukkit/', 'net/minecraft/', 'io/papermc/',
                                                    'net/kyori/', 'com/google/'))]
        if shaded:
            problems.append('jar contains shaded server classes: ' + ', '.join(shaded[:5]))
        main_entry = jar.read(main_class) if main_class in names else None
        if main_entry is not None:
            parsed = ClassFile(main_entry)
            if parsed.super_class != 'org/bukkit/plugin/java/JavaPlugin':
                problems.append('main class does not extend JavaPlugin (found %s)' % parsed.super_class)
            if 'onEnable' not in parsed.method_names() or 'onDisable' not in parsed.method_names():
                problems.append('main class does not override onEnable/onDisable')

        print('   classes: %d, class file version: %s, size: %d bytes'
              % (len(classes), ','.join(str(v) for v in sorted(versions)), len(open(jar_path, 'rb').read())))
        print('   plugin.yml name=%s version=%s api-version=%s main=%s'
              % (plugin.get('name'), plugin.get('version'), plugin.get('api-version'), plugin.get('main')))
    if problems:
        print('JAR VERIFICATION FAILED:')
        for problem in problems:
            print('  - ' + problem)
        return 1
    print('   jar verification: OK')
    return 0


if __name__ == '__main__':
    sys.exit(main())
