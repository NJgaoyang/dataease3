#!/usr/bin/env python3
"""Run real browser publication checks on the local DataEase test server."""
import getpass
import json
import subprocess
from pathlib import Path

if __name__ == '__main__':
    account = input('Test administrator [admin]: ').strip() or 'admin'
    password = getpass.getpass('Test password (not displayed): ')
    if not password:
        raise SystemExit('No password supplied; no changes made.')
    script = Path(__file__).resolve().parent.parent / 'tests/browser/canvas-publication-live.mjs'
    raise SystemExit(subprocess.run(
        ['node', str(script)], input=json.dumps({'account': account, 'password': password}),
        universal_newlines=True, check=False
    ).returncode)
