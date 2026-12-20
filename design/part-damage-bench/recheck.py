"""Run three independent pairs or summarize existing run directories."""
import argparse
import csv
import statistics
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import bench


def report(path):
    with (path / 'ticks.csv').open() as f:
        rows = list(csv.DictReader(f))
    if len(rows) != 901 or any(int(row['tick']) != i for i, row in enumerate(rows)):
        raise ValueError(f'Incomplete trial {path}')
    # The duration ring is filled after END_SERVER_TICK, one row behind counters.
    times = [float(row['ms']) for row in rows[241:841]]
    peak = times.index(max(times)) + 240
    metrics = (statistics.mean(times), statistics.median(times),
               statistics.quantiles(times, n=100)[94], max(times))
    counters = {k: int(rows[839][k]) - int(rows[239][k])
                for k in ('packets', 'bytes', 'fleetMetadataBytes', 'stages', 'failed', 'hits', 'bursts')}
    print(path.name, 'mean/median/p95/max', *(round(x, 4) for x in metrics),
          'peak tick', peak, counters, flush=True)
    if counters['failed']:
        raise ValueError('Packets lost during measurement')
    if 'broken' in rows[0]:
        print('peak start/end/CPU', *(rows[peak][k] for k in ('startMs', 'endMs', 'serverCpuMs')),
              'final broken mask', hex(int(rows[839]['broken']) & 0xffffffff))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--air', action='store_true')
    parser.add_argument('--snapshot', type=Path)
    parser.add_argument('--port', type=int, default=25784)
    parser.add_argument('--pairs', type=int, default=3)
    parser.add_argument('runs', nargs='*', type=Path)
    args = parser.parse_args()
    if args.runs:
        for path in args.runs:
            report(path)
        return
    frozen = args.snapshot
    if args.pairs < 1:
        parser.error('Specify at least one pair')
    for pair in range(args.pairs):
        arms = ('enabled', 'disabled')
        for arm in (arms[::-1] if pair % 2 else arms):
            path = bench.run(arm, frozen, not args.air, args.port)
            if frozen is None:
                frozen = path / 'snapshot'
            report(path)


if __name__ == '__main__':
    main()
