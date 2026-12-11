#!/usr/bin/env python3
"""Reject unsafe tar members before a destructive recovery operation."""
import sys, tarfile
from pathlib import PurePosixPath

def validate(path):
    with tarfile.open(path, 'r:gz') as archive:
        for member in archive:
            p = PurePosixPath(member.name)
            if p.is_absolute() or '..' in p.parts or not (member.isfile() or member.isdir()):
                raise ValueError(f'Unsafe snapshot member: {member.name!r}')

if __name__ == '__main__':
    try:
        validate(sys.argv[1])
    except (ValueError, OSError, tarfile.TarError) as exc:
        print(f'Snapshot rejected: {exc}', file=sys.stderr)
        sys.exit(1)
