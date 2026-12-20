"""Report residuals and unique tick boundaries with a position residual over 0.05 blocks."""
import csv
import math
from pathlib import Path


def residuals(path, contiguous=False):
    with path.open() as stream:
        rows = list(csv.DictReader(stream))
    times = [int(r['tick']) + float(r['partial']) for r in rows]
    maxima = [0.] * 5
    boundaries = {}
    for i in range(1, len(rows) - 1):
        if rows[i - 1]['tick'] == rows[i + 1]['tick']:
            continue
        a, b, c = times[i - 1:i + 2]
        if contiguous and (int(rows[i + 1]['tick']) - int(rows[i - 1]['tick']) > 1):
            continue
        if not a < b < c:
            continue
        weight = (b - a) / (c - a)
        def error(key, periodic=False):
            v = [float(r[key]) for r in rows[i - 1:i + 2]]
            left, right = v[0] - v[1], v[2] - v[1]
            if periodic:
                left, right = math.remainder(left, 360), math.remainder(right, 360)
            return abs((1 - weight) * left + weight * right)
        result = [math.hypot(*(error(k) for k in 'xyz')),
                  max(error('prop' + str(j), True) for j in range(4)),
                  *(error(k) for k in ('aileron', 'elevator', 'rudder'))]
        maxima = list(map(max, maxima, result))
        if int(rows[i + 1]['tick']) - int(rows[i - 1]['tick']) == 1:
            boundary = int(rows[i + 1]['tick'])
            boundaries[boundary] = max(boundaries.get(boundary, 0), result[0])
    return len(rows), maxima, sum(error > .05 for error in boundaries.values()), len(boundaries)


if __name__ == '__main__':
    import argparse
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--contiguous', action='store_true', help='Exclude windows spanning more than one tick boundary')
    parser.add_argument('paths', nargs='+')
    args = parser.parse_args()
    for name in args.paths:
        count, results, over, boundaries = residuals(Path(name), args.contiguous)
        print(name, count, *(f'{v:.6f}' for v in results), f'{over}/{boundaries} boundaries > 0.05 blocks')
