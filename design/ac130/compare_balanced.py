"""Compare two matched six-pair exterior benchmarks offline."""

import argparse
import csv
from fractions import Fraction
from pathlib import Path
import re
from statistics import median


def paired_median(path):
    with path.open(encoding="utf8", newline="") as stream:
        rows = list(csv.reader(stream, strict=True))
    header = ["round", "kind", "frame_median_ms", "phase", "sequence", "position"]
    if len(rows) != 15 or rows[0] != header:
        raise ValueError(f"{path}: expected balanced header, two warmups and six pairs")

    ratios = []
    for number in range(7):
        phase = "scored" if number else "warmup"
        order = ("ac130", "lav150") if number in (2, 4, 6) else ("lav150", "ac130")
        times = {}
        for position, kind in enumerate(order, 1):
            sequence = 2 * number + position
            row = rows[sequence]
            if (row[:2] != [str(number), kind] or
                    row[3:] != [phase, str(sequence), str(position)]):
                raise ValueError(f"{path}: unexpected order or fields at sample {sequence}")
            if not re.fullmatch(r"[0-9]+(?:\.[0-9]+)?", row[2]) or Fraction(row[2]) <= 0:
                raise ValueError(f"{path}: invalid frame time at sample {sequence}")
            times[kind] = Fraction(row[2])
        if number:
            ratios.append(times["ac130"] / times["lav150"])
    return median(ratios)


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("baseline", type=Path)
    parser.add_argument("current", type=Path)
    args = parser.parse_args(argv)
    try:
        if args.baseline.samefile(args.current):
            raise ValueError("Supply separate baseline and current files")
        before = paired_median(args.baseline)
        after = paired_median(args.current)
    except (OSError, ValueError, csv.Error) as error:
        parser.error(str(error))

    change = after / before - 1
    over = change > Fraction(5, 100)
    print(f"Median AC/LAV (6 pairs each): baseline {float(before):.6f}, "
          f"current {float(after):.6f}, change {float(change):+.2%}, "
          f"5% budget {'FAIL' if over else 'PASS'}")
    return int(over)


if __name__ == "__main__":
    raise SystemExit(main())
