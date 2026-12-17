"""Compare two local benchmark summaries for the same workload."""
import json
import sys
from pathlib import Path


def compare(before, after):
    if before['profile'] != after['profile']:
        raise ValueError('Choose the same profile for both runs')
    if not (before['verified'] and after['verified']):
        raise ValueError('Only verified runs can be used as baselines')
    print('Operation                          p95 ms (before -> after)    p99 ms (before -> after)')
    for name, old in sorted(before['metrics'].items()):
        if 'p(95)' not in old:
            continue
        new = after['metrics'][name]
        print(f'{name:34}', '    '.join(f'{old[k]:9.2f} -> {new[k]:9.2f}' for k in ['p(95)', 'p(99)']))


if __name__ == '__main__':
    if len(sys.argv) != 3:
        raise SystemExit('Usage: python3 scripts/k6/compare.py baseline.json candidate.json')
    compare(*(json.loads(Path(path).read_text()) for path in sys.argv[1:]))
