"""data/jeg/vehicles/lavad.json from the refit's draft (design/lavad/lavad.draft.json) and the choices made in play
(design/lavad/BRIEF.md): the gunner's sight, the crew's exits. Rerun after the refit.
python -I design/lavad/make_data.py"""
import json
import pathlib

HERE = pathlib.Path(__file__).resolve().parent
ROOT = HERE.parents[1]
draft = json.loads((HERE / "lavad.draft.json").read_text(encoding="utf-8"))
seats = draft["seats"]
# The gunner sits in the turret's left glazed station: the sight is on the turret's left flank above it (the real FTS),
# forward of the masts, turning with the turret and looking where the gunner looks (the gun and pods follow at 57 degrees a
# second). Played 2026-12-04: further in, the left pod filled a third of the view; further back, a mast stood in it.
seats[1]["zoom_camera"] = {"x": 0.85, "y": 0.95, "z": 0.75, "use_fixed_camera_pos": True, "transform": "turret"}
# The commander's station, the right one. The right Stinger pod runs alongside (hull x -1.2..-1.0, y 2.2..3.1, z -1.7..-0.1)
# and filled the right third of the view from the mirrored gunner's eye (played 2026-12-05): the eye is raised over the pod's
# top and brought in, as at a roof hatch, forward of the masts.
seats[2]["zoom_camera"] = {"x": -0.45, "y": 1.45, "z": 0.95, "use_fixed_camera_pos": True, "transform": "turret"}
order = ["entity_type", "vehicle_type", "mass", "max_health", "auto_repair_per_tick", "auto_repair_cooldown_ticks", "max_energy",
         "up_step", "allow_free_cam", "has_decoy", "container_type", "seats", "turret_riders", "amphibious", "engine",
         "third_person_camera", "dismount", "collision_level", "obb", "wheels", "weapons", "turret", "destroy", "seek", "armor"]
data = {k: draft[k] for k in order if k in draft}
text = json.dumps(data, indent=2)
# One line per hitbox row and muzzle tube, as lav25.json.
rows = ",\n".join("    " + json.dumps(r, separators=(", ", ": ")) for r in data["obb"])
start = text.index('"obb": [')
end = text.index("]", text.index("}", text.rindex('"half_depth"', 0, text.index('"wheels"')))) + 1
text = text[:start] + '"obb": [\n' + rows + "\n  ]" + text[end:]
out = ROOT / "src/main/resources/data/jeg/vehicles/lavad.json"
out.write_text(text + "\n", encoding="utf-8")
json.loads(out.read_text(encoding="utf-8"))
print("wrote", out)
