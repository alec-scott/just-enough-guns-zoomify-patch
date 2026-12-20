"""Offline only. Load walkaround with a fake playtest module and temporary files."""

import csv
import importlib.util
import io
import sys
import unittest
from contextlib import redirect_stderr, redirect_stdout
from pathlib import Path
from tempfile import TemporaryDirectory
from types import SimpleNamespace
from unittest.mock import MagicMock, Mock, patch

import compare_balanced


class BenchmarkTest(unittest.TestCase):
    def setUp(self):
        temp = TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        root = Path(temp.name)
        log = root / "logs/latest.log"
        log.parent.mkdir()
        log.touch()
        self.commands = []

        def chat(command):
            self.commands.append(command)
            if command == "jegfps 15":
                with log.open("a") as stream:
                    stream.write(f"[jegfps] avg fake frame median {self.commands.count(command)}.25 ms\n")

        fake = SimpleNamespace(ROOT=root, RUN=root, chat=chat)
        spec = importlib.util.spec_from_file_location("walkaround", Path(__file__).with_name("walkaround.py"))
        self.walk = importlib.util.module_from_spec(spec)
        with patch.dict(sys.modules, playtest=fake):
            spec.loader.exec_module(self.walk)
        self.waits = []
        self.walk.time = SimpleNamespace(sleep=self.waits.append, monotonic=lambda: sum(self.waits))

    def test_manual_client_without_bridge(self):
        self.walk.pack.game_processes = Mock(return_value=["123 javaw KnotClient"])
        self.walk.socket = MagicMock()
        self.walk.socket.socket.return_value.__enter__.return_value.connect_ex.return_value = 1
        self.walk.subprocess = Mock()
        self.walk.shutil = Mock()
        self.walk.os = SimpleNamespace(environ={})
        for flag in ("--bench=old", "--bench-balanced=new"):
            with patch.object(sys, "argv", ["walkaround.py", flag]), patch.object(Path, "open") as opened:
                with self.assertRaisesRegex(RuntimeError, "Minecraft client already running"):
                    self.walk.main()
                opened.assert_not_called()
        self.assertEqual(self.walk.pack.game_processes.call_count, 2)
        self.assertEqual(self.walk.os.environ, {})
        self.walk.socket.socket.assert_not_called()
        self.walk.shutil.copytree.assert_not_called()
        self.walk.subprocess.Popen.assert_not_called()
        self.assertEqual(self.commands, [])

    def test_balanced(self):
        args = ["--bench-balanced=block"]
        self.assertEqual(self.walk.benchmark_args(args), ("block", True, []))
        with self.assertRaises(SystemExit):
            self.walk.benchmark_args(args + ["--bench=old"])
        with redirect_stdout(io.StringIO()):
            self.walk.benchmark("block", balanced=True)
        path = self.walk.balanced_path("block")
        self.assertAlmostEqual(float(compare_balanced.paired_median(path)),
                               (13.25 / 14.25 + 12.25 / 11.25) / 2)
        original = path.read_bytes()
        with path.open() as stream:
            rows = list(csv.DictReader(stream))
        lav, ac = "lav150", "ac130"
        order = [lav, ac] + [lav, ac, ac, lav] * 3
        self.assertEqual([r["kind"] for r in rows], order)
        self.assertEqual(self.waits, [12] * 14)
        summons = [c.split()[1] for c in self.commands if c.startswith("summon ")]
        self.assertEqual(summons, [f"jeg:{kind}" for kind in order for _ in range(12)])
        for i, row in enumerate(rows):
            self.assertEqual(row["phase"], "warmup" if i < 2 else "scored")
            self.assertEqual(int(row["round"]), i // 2)
            self.assertEqual(int(row["position"]), i % 2 + 1)
            self.assertEqual(int(row["sequence"]), i + 1)
            self.assertEqual(row["frame_median_ms"], f"{i + 1}.25")
        with self.assertRaises(FileExistsError):
            self.walk.benchmark_args(args)
        with self.assertRaises(FileExistsError):
            self.walk.benchmark("block", balanced=True)
        self.assertEqual(path.read_bytes(), original)
        with self.assertRaises(ValueError):
            self.walk.balanced_path("../old")

    def test_legacy(self):
        self.assertEqual(self.walk.benchmark_args(["--bench=legacy", "--followup"]),
                         ("legacy", False, ["--followup"]))
        with redirect_stdout(io.StringIO()):
            self.walk.benchmark("legacy")
        self.assertEqual((self.walk.FOLLOWUP / "draw-legacy.csv").read_text(),
                         "round,kind,frame_median_ms\n"
                         "1,lav150,1.25\n1,ac130,2.25\n2,lav150,3.25\n"
                         "2,ac130,4.25\n3,lav150,5.25\n3,ac130,6.25\n")


class ComparisonTest(unittest.TestCase):
    def setUp(self):
        temp = TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.base = Path(temp.name) / "baseline.csv"
        self.current = self.base.with_name("current.csv")
        self.args = [str(self.base), str(self.current)]
        self.base.write_text(self.fixture([6, 7, 7, 9, 10, 20]))

    @staticmethod
    def fixture(ac_times):
        lines = ["round,kind,frame_median_ms,phase,sequence,position",
                 "0,lav150,1,warmup,1,1", "0,ac130,99,warmup,2,2"]
        for number, ac in enumerate(ac_times, 1):
            pair = [("lav150", 10), ("ac130", ac)]
            if number % 2 == 0:
                pair.reverse()
            for pos, (kind, ms) in enumerate(pair, 1):
                lines.append(f"{number},{kind},{ms},scored,{len(lines)},{pos}")
        return "\n".join(lines) + "\n"

    def test_threshold(self):
        for ac, code in [(8.39, 0), (8.40, 0), (8.41, 1)]:
            self.current.write_text(self.fixture([ac] * 6))
            with redirect_stdout(io.StringIO()) as output:
                self.assertEqual(compare_balanced.main(self.args), code)
            self.assertIn("baseline 0.800000", output.getvalue())
            if ac == 8.40:
                self.assertIn("current 0.840000, change +5.00%", output.getvalue())

    def test_invalid_inputs(self):
        valid = self.base.read_text()
        lines = valid.splitlines(keepends=True)
        bad = ["round,kind,frame_median_ms\n", "".join(lines[:-1]), valid + lines[-1],
               valid.replace(lines[2], lines[1]), valid.replace(lines[4], lines[3]),
               valid.replace("0,lav150", "0,ac130"), valid.replace("warmup", "scored"),
               valid.replace("scored,3,1", "scored,4,1"), valid.replace("scored,3,1", "scored,3,2"),
               valid.replace("2,ac130", "3,ac130"), valid.replace("1,ac130", "1,lav150")]
        bad.extend(valid.replace(",6,scored", f",{ms},scored") for ms in ("", "0", "-1", "nan", "inf"))
        for data in bad:
            self.current.write_text(data)
            with self.subTest(data=data), self.assertRaises(ValueError):
                compare_balanced.paired_median(self.current)
        for args in (self.args, self.args[::-1], [self.args[0]] * 2):
            with redirect_stderr(io.StringIO()), self.assertRaises(SystemExit) as error:
                compare_balanced.main(args)
            self.assertEqual(error.exception.code, 2)


if __name__ == "__main__":
    unittest.main()
