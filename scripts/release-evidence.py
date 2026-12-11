#!/usr/bin/env python3
"""Bind a successful disposable integration run to the exact deployable source tree.
This is a local release guard, not a cryptographic attestation or production certification.
"""
import argparse
import hashlib
import json
from datetime import datetime, timezone
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
RECEIPT = 'verification/release-evidence.json'
ROOT_FILES = ('Makefile', '.env.example', 'docker-compose.yml', 'docker-compose.prod.yml')
SOURCE_DIRS = ('backend', 'frontend', 'automation', 'infra', 'scripts', '.github')
EXCLUDED = {'.git', 'node_modules', 'dist', 'build', '.gradle', 'out', '__pycache__', '.vite', 'test-results', 'playwright-report'}

def digest(root):
    root = Path(root)
    paths = [root / name for name in ROOT_FILES]
    for directory in SOURCE_DIRS:
        base = root / directory
        if not base.is_dir():
            raise ValueError(f'Missing source directory: {directory}')
        paths.extend(p for p in base.rglob('*') if p.is_file() and not EXCLUDED.intersection(p.relative_to(root).parts) and not p.name.endswith(('.pyc', '.tsbuildinfo', '.log')) and p.name not in ('.env',))
    h = hashlib.sha256()
    for p in sorted(paths, key=lambda p: p.relative_to(root).as_posix()):
        if p.is_symlink():
            raise ValueError(f'Symlink in deployable source: {p.relative_to(root)}')
        h.update(p.relative_to(root).as_posix().encode() + b'\0' + hashlib.sha256(p.read_bytes()).digest())
    return h.hexdigest()

def check(root):
    try:
        evidence = json.loads((Path(root)/RECEIPT).read_text())
        if evidence.get('schema') != 1 or evidence.get('integration') != 'passed' or evidence.get('sourceSha256') != digest(root):
            raise ValueError('Release evidence does not match source; rerun release-check')
    except (OSError, ValueError, TypeError, AttributeError) as exc:
        raise ValueError(f'No valid release evidence: {exc}') from exc

def main():
    parser = argparse.ArgumentParser(); parser.add_argument('operation', choices=['fingerprint','record','check']); parser.add_argument('--expected'); args=parser.parse_args()
    try:
        if args.operation == 'fingerprint': print(digest(ROOT)); return
        if args.operation == 'record':
            sha = digest(ROOT)
            if not args.expected or args.expected != sha: raise ValueError('Source changed during integration tests')
            (ROOT/RECEIPT).parent.mkdir(exist_ok=True)
            (ROOT/RECEIPT).write_text(json.dumps({'schema':1,'integration':'passed','sourceSha256':sha,'completedAt':datetime.now(timezone.utc).isoformat()}, indent=2)+'\n')
        else: check(ROOT)
        print('Source-bound integration evidence is present. Staging and operational acceptance are separate gates.')
    except (ValueError, OSError) as exc:
        parser.exit(1, str(exc)+'\n')
if __name__ == '__main__': main()
