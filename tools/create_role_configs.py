#!/usr/bin/env python3
"""Write role-specific Paper config templates from the shared validated defaults."""
from pathlib import Path
import re
import sys

def main():
    if len(sys.argv) != 3:
        print('usage: create_role_configs.py SOURCE_CONFIG OUTPUT_DIR', file=sys.stderr)
        return 2
    source = Path(sys.argv[1]).read_text(encoding='utf-8')
    target = Path(sys.argv[2])
    target.mkdir(parents=True, exist_ok=True)
    for role in ('standalone', 'backend', 'frontend'):
        rendered, count = re.subn(r'(?m)^(  role:) [^\n]+$', r'\1 ' + role, source, count=1)
        if count != 1:
            print('network.role was not found in source config', file=sys.stderr)
            return 1
        (target / f'config-{role}.yml').write_text(rendered, encoding='utf-8')
    (target / 'config.yml').write_text(source, encoding='utf-8')
    return 0

if __name__ == '__main__':
    raise SystemExit(main())
