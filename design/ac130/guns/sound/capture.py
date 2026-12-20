"""Lane A pack capture. Run through team_run_check with the gradle lock."""
from pathlib import Path
import sys
import time

ac = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ac / "sound"))
import listen as pack
sys.path.insert(0, str(ac / "playtest"))
import guns

pack.OUT = ac / "review-gun-sound"
pack.LABEL = "reports"
pack.OUT.mkdir(exist_ok=True)
marks = []


def capture():
    pack.chat("gamemode creative")
    pack.chat("tp @s 4 -59 -30")
    time.sleep(2)
    guns.summon_plane("audio_ac", "0.5", "-60", "-30")
    guns.board("audio_ac")
    pack.mark(("mounted", pack.flightstate()))
    pack.chat("jegsounds 1800")
    for station, gun, ticks in [(1, 20, 86), (2, 40, 43), (3, 105, 2)]:
        pack.key("vehicle_change_seat" if station == 1 else "vehicle_switch_weapon")
        time.sleep(7.6 if gun == 105 else 3.8)
        seat = pack.flightstate()[0]
        if seat != 1:
            raise RuntimeError(f"Unexpected seat {seat}")
        for perspective in ("cabin", "exterior"):
            if perspective == "exterior":
                pack.key("key.togglePerspective")
                time.sleep(.7)
            guns.aim(400, -54, -30)
            pack.chat("jegclearchat")
            time.sleep(.45)
            label = f"{gun}-{perspective}"
            pack.mark(label)
            start = wav.stat().st_size
            pack.key("key.attack", ticks)
            time.sleep(ticks / 20 + (7.5 if gun == 105 else 2.1))
            marks.append((label, start, wav.stat().st_size))
        for _ in range(2):
            pack.key("key.togglePerspective")
            time.sleep(.45)


if __name__ == "__main__":
    wav = pack.OUT / "reports.wav"
    (pack.OUT / "reports.log").write_text("")
    pack.listen = capture
    pack.main()
    import soundfile as sf
    import numpy as np

    with sf.SoundFile(wav) as recording:
        stride = recording.channels * 2
        for name, start, end in marks:
            recording.seek(start // stride)
            clip = recording.read((end-start)//stride)
            print(name, recording.samplerate, recording.channels, np.max(abs(clip)), flush=True)
            sf.write(pack.OUT / (name + ".flac"), clip, recording.samplerate)
    log = (pack.OUT / "reports-playing.log").read_text(encoding="utf8")
    for gun in (20, 40, 105):
        reports = [line for line in log.splitlines() if f"jeg:vehicle.ac130.gun_{gun}.fire" in line and " rel " in line]
        print(gun, len(reports), reports[:1], reports[-1:])
        assert any(f"gun_{gun}.fire_interior" in line for line in reports)
        assert any(f"gun_{gun}.fire" in line and "fire_interior" not in line for line in reports)
