"""Build the versioned coastal bunker template, independently of the old yards."""

from pathlib import Path
import sys

sys.path.insert(0, str(Path(__file__).resolve().parent))

from coastal_battery import build


if __name__ == '__main__':
    build()
