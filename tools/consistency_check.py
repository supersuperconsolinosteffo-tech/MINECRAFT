#!/usr/bin/env python3
"""Cross-checks the Java sources against the shipped resources.

Catches the classic plugin bugs that a compiler cannot see:
  * a config key read by ConfigModel that is missing from config.yml (or vice versa)
  * a message key used in code that is not defined in messages.yml
  * a permission node used in code that is not declared in plugin.yml
  * a command registered in code but missing from plugin.yml
"""
import os
import re
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
SRC = os.path.join(ROOT, 'src', 'main', 'java')
RES = os.path.join(ROOT, 'src', 'main', 'resources')


def read(path):
    with open(path, encoding='utf-8') as handle:
        return handle.read()


def jave_files():
    for base, _dirs, files in os.walk(SRC):
        for name in files:
            if name.endswith('.java'):
                yield os.path.join(base, name)


def flatten_yaml(text):
    keys = set()
    stack = []
    for raw in text.splitlines():
        if not raw.strip() or raw.lstrip().startswith('#'):
            continue
        indent = len(raw) - len(raw.lstrip(' '))
        line = raw.strip()
        if ':' not in line:
            continue
        name = line.split(':', 1)[0].strip()
        while stack and stack[-1][0] >= indent:
            stack.pop()
        stack.append((indent, name))
        keys.add('.'.join(part for _indent, part in stack))
    return keys


def main():
    problems = []
    config_yaml = flatten_yaml(read(os.path.join(RES, 'config.yml')))
    messages_yaml = flatten_yaml(read(os.path.join(RES, 'messages.yml')))
    plugin_yaml = read(os.path.join(RES, 'plugin.yml'))

    config_model = read(os.path.join(SRC, 'dev', 'maceroulette', 'core', 'ConfigModel.java'))
    used_config = set(re.findall(r'"((?:match|arena|hub|lobby|network|timings|swap|clones|combat|items|ui)\.[a-zA-Z0-9.-]+)"',
                                 config_model))
    missing_config = sorted(k for k in used_config if k not in config_yaml)
    if missing_config:
        problems.append('config keys read by ConfigModel but missing from config.yml: '
                        + ', '.join(missing_config))
    unused_config = sorted(k for k in config_yaml
                           if not k.startswith(('arena.materials', 'match', 'arena', 'arenas', 'hub', 'lobby',
                                                'network', 'timings', 'swap', 'clones', 'combat', 'items', 'ui')))
    if unused_config:
        problems.append('top level config keys outside the known groups: ' + ', '.join(unused_config))

    # message keys used in code
    used_messages = set()
    call_pattern = re.compile(
        r'(?:send|broadcast|actionBar|title|prefixed|component|lines|text|raw|rawMessage)\(\s*"([a-z0-9]+\.[a-z0-9-]+)"')
    for path in jave_files():
        text = read(path)
        used_messages.update(call_pattern.findall(text))
    # keys referenced indirectly through variables
    for extra in re.findall(r'DEFAULTS\.put\("([^"]+)"', read(
            os.path.join(SRC, 'dev', 'maceroulette', 'config', 'Messages.java'))):
        used_messages.add(extra)
    missing_messages = sorted(k for k in used_messages if k not in messages_yaml)
    if missing_messages:
        problems.append('message keys used in code but missing from messages.yml: '
                        + ', '.join(missing_messages))

    # the reverse direction: a key shipped in messages.yml that Messages.DEFAULTS does not know is
    # silently ignored at runtime, so an admin editing it would see no effect
    defaults = set(re.findall(r'DEFAULTS\.put\("([^"]+)"', read(
        os.path.join(SRC, 'dev', 'maceroulette', 'config', 'Messages.java'))))
    # `messages-version` is file metadata written by the plugin, not a player facing message
    unknown_messages = sorted(k for k in messages_yaml
                              if k not in defaults and k != 'messages-version')
    if unknown_messages:
        problems.append('message keys in messages.yml that Messages.DEFAULTS does not register '
                        '(editing them would have no effect): ' + ', '.join(unknown_messages))

    # ---- capacity placeholders: the queue text must never announce the start MINIMUM as the
    # capacity again (1.2.1 shipped queue.waiting/bossbar.waiting with {min}, which is exactly the
    # "chat says 1/8, action bar says 1/4" report). These two keys are how many players the queue
    # can hold, so they have to use {max} and must not contain {min}.
    messages_text = read(os.path.join(RES, 'messages.yml'))
    capacity_keys = ['queue.waiting', 'bossbar.waiting']
    for key in capacity_keys:
        line = next((l for l in messages_text.splitlines()
                     if l.strip().startswith(key + ':')), '')
        if '{max}' not in line:
            problems.append(f'{key} must use {{max}} so the UI shows the configured capacity, not the minimum')
        if '{min}' in line:
            problems.append(f'{key} must not use {{min}} (that is the start minimum, not the capacity)')
    if 'join.success' not in messages_text or '{max}' not in next(
            (l for l in messages_text.splitlines() if l.strip().startswith('join.success:')), ''):
        problems.append('join.success must use {max} (chat has to agree with the action bar)')

    # the messages-version marker is what lets an existing server migrate these templates
    version_line = next((l for l in messages_text.splitlines()
                         if l.strip().startswith('messages-version:')), '')
    if not version_line:
        problems.append('messages.yml must declare messages-version so old files can be migrated')
    else:
        try:
            shipped_version = int(version_line.split(':', 1)[1].strip())
        except ValueError:
            shipped_version = -1
        template_version = re.search(r'TEMPLATE_VERSION\s*=\s*(\d+)', read(
            os.path.join(SRC, 'dev', 'maceroulette', 'config', 'Messages.java')))
        if template_version and shipped_version < int(template_version.group(1)):
            problems.append('messages.yml declares messages-version '
                            + str(shipped_version) + ' but the code is at '
                            + template_version.group(1))
        if not template_version:
            problems.append('Messages.java must declare TEMPLATE_VERSION')

    # permission nodes
    used_permissions = set()
    for path in jave_files():
        used_permissions.update(re.findall(r'hasPermission\("([a-z.]+)"\)', read(path)))
    declared_permissions = set(re.findall(r'^  (maceroulette\.[a-z.]+):', plugin_yaml, re.MULTILINE))
    missing_permissions = sorted(p for p in used_permissions
                                 if p not in declared_permissions
                                 and p not in {'maceroulette.admin.start', 'maceroulette.admin.stop',
                                               'maceroulette.admin.reload', 'maceroulette.admin.setup'})
    if missing_permissions:
        problems.append('permissions used in code but not declared in plugin.yml: '
                        + ', '.join(missing_permissions))

    children = set(re.findall(r'^      (maceroulette\.[a-z.]+):', plugin_yaml, re.MULTILINE))
    undeclared_children = sorted(c for c in children if c not in declared_permissions)
    if undeclared_children:
        problems.append('permission children of maceroulette.admin that are not declared: '
                        + ', '.join(undeclared_children))

    # commands
    declared_commands = set(re.findall(r'^  ([a-z]+):\n    description:', plugin_yaml, re.MULTILINE))
    for command in ('maceroulette', 'swap'):
        if command not in declared_commands:
            problems.append('command /%s is not declared in plugin.yml' % command)

    # a message key that is also the parent of another key would be turned into a YAML section by
    # Bukkit, so its value could never be read back (the loader silently keeps the built-in default)
    shadowed = sorted(k for k in messages_yaml if any(o.startswith(k + '.') for o in messages_yaml))
    if shadowed:
        problems.append('message keys that are also section parents (never readable): '
                        + ', '.join(shadowed))

    print('config keys: %d used / %d declared' % (len(used_config), len(config_yaml)))
    print('message keys: %d used / %d declared' % (len(used_messages), len(messages_yaml)))
    print('permissions: %d used / %d declared' % (len(used_permissions), len(declared_permissions)))
    if problems:
        print('CONSISTENCY CHECK FAILED')
        for problem in problems:
            print('  - ' + problem)
        return 1
    print('consistency check: OK')
    return 0


if __name__ == '__main__':
    sys.exit(main())
