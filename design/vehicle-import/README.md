# Bulk vehicle import: AshVehicle and Superb Warfare

52 vehicles brought across in one pass so they can be play-tested together in a sandbox world. These are **first-pass
imports, not finished vehicles**: they have not been through the vehicle guide (docs/vehicle-development-guide.md),
and each needs its own brief and review before it ships. Credits: [CREDITS.md](CREDITS.md).

## What the import does

`convert.py` reads `vehicles.json` (one line per vehicle: source, kind, template, sound sources, spinning parts and
turret bones) and writes, for each vehicle:

- the model, unchanged apart from its identifier (SBW and AshVehicle models use jeg's coordinates as they are);
- the texture, scaled down to at most 2048 px (GeckoLib maps UVs by the model's declared size), and the glow texture
  where the source has one (AshVehicle's `-glow`/`_glow`, SBW's `_e`);
- `data/jeg/vehicles/<id>.json`: a standalone copy, starting from a jeg **template** vehicle of the same kind
  (mi28/ah6/ch47 for helicopters, a10 for jets, tom6 for propeller planes, yx100/bmp2/lav150 for ground vehicles,
  speedboat for boats, bl132 for the Annihilator), with the source's seats, cameras, dismount points, hit boxes,
  turret and weapons in place of the template's, and its handling tuned by **`handling.json`** (below);
- its own sound events, `vehicle.<id>.*` in sounds.json: copies of the entries of the vehicles in its `sounds_from`
  (the same recordings, so nothing is duplicated on disk). Point one at a new recording and only that vehicle changes;
- `handling_report.md`: the mass, health and top speed each vehicle got, and what changed them;
- an assembly recipe, the lang entries and the Carry On blacklist entries;
- `src/main/java/ttv/migami/jeg/vehicle/imported/ImportedVehicles.java`, the registry the Java reads.

Rerun after changing the manifest or the script:

    python3 design/vehicle-import/convert.py --ash <AshVehicle-neoforge>/src/main/resources --sbw <sbw fetch>

`--sbw` is a fetch made by `design/superbwarfare-port/fetch_sbw.py --pin 2026-11`. A rerun overwrites the imported
vehicles' files, so a vehicle that has been hand-tuned should be taken out of `vehicles.json` first.

## The Java

- `ImportedVehicles` (generated): each vehicle's entity size, gun kind, turret bones, spinning parts and its own copy
  of a ground vehicle's sound profile (GroundVehicleSounds' numbers, read from its source when converting).
- `ModEntities.IMPORTED`: registers them all; tanks and guns (`gun` set) as `ImportedShellGunEntity`, which fires
  the YX-100's shells (tanks) or the PLZ-05's on its top charge (artillery); the rest as configured vehicles.
- `ImportedVehicleRenderer` and `ImportedVehicleRig`: one renderer for all; the rig turns rotors (tail rotors at six
  times the main rotor, as the AH-6's), propellers and fans, and the turret and gun bones.
- Sounds: every lookup uses the vehicle's own id. Where jeg keeps a per-vehicle table in code (VehicleSoundHelper's
  engine and gun sounds, GroundVehicleSounds' profiles), an import falls back to its own `vehicle.<id>.*` sounds and
  its own profile copy. No import refers to another vehicle at run time. The wheelchair and the two airships are
  silent.
- The assembly table's allow-list takes every import.

## Handling (`handling.json`)

The file to tweak. For each vehicle, starting from the template's copy:

1. **Real figures**: top speed and mass against the template's real ones. Each field the kind lists under `scale` is
   multiplied by (vehicle / template) ^ exponent. JEGN's speeds are compressed (the A-10 flies about a quarter of its
   real speed), so jets use 0.35: an F-22, 3.4 times as fast as an A-10, flies about 1.5 times as fast. Helicopters
   and ground vehicles use 1.0. Mass is the real mass in tonnes, as JEGN's own vehicles have.
2. **Upstream tuning**: the source's own handling block (SBW's EngineInfo), divided by the block of the SBW vehicle
   the template was ported from, multiplies the matching JEGN field. This carries deliberate upstream tuning across:
   the AC-130's slow roll, the Ju 87's and KV-16's agility, the F-22's faster roll and yaw, the attack helicopters'
   lower lift. Where a source copied another vehicle's block, `upstream_ref` names the block to compare against.
3. **Limits** per kind, then your own **`multipliers`** and **`set`** per vehicle.

**What the upstream review found.** SBW's numbers are multipliers on formulas hard-coded per engine type in its
`VehicleEngineUtils.kt`, not speeds. A different physics model from JEGN's, so they cannot be copied across; they
can only be compared, as step 2 does. AshVehicle gives every fighter the same block (a copy of SBW's A-10), and its
attack and transport helicopters copies of SBW's Mi-28 and AH-6. Upstream alone would make every fighter fly alike;
the real figures are what tell them apart. Those figures are approximate public ones filled in for tuning.

## Weapons

Source weapons are mapped onto jeg's (`classify` in convert.py): air-to-air missiles to the 9M336, air-to-ground to
the AGM-65 (jets), 9M120 (helicopters) or the BMP-2's ATGM (ground), rockets to the 70 mm (the TOS to the 80 mm),
cannons to the 20 mm, GAU-8, 25 mm or 30 mm HE by vehicle, tank guns to the YX-100's four shells, artillery to the
PLZ-05's, machine guns to the coax, M240 or light machine gun. Each muzzle is the source's first firing point; a
mirrored pair alternates sides.

Not imported (jeg has no equivalent yet), listed per vehicle in `dropped_weapons.json`: every bomb (Mk 82, GBU,
CBU, nuclear), the KV-2's swarm drones, the RAH-66's bay door, the AC-130's 105 mm. The B-2, B-52, F-117, C-130 and
UH-60 are unarmed as a result. The Annihilator's beam fires the PLZ-05's shells instead.

## Known limits (to settle in play-testing)

- **V-22**: flies as a helicopter; its nacelles do not tilt yet (the bones LeftPropeller/RightPropeller pivot at the
  wingtips, ready for a tilt driver).
- **Hit boxes**: jeg's boxes cannot rotate, so a rotated source box is replaced by the box around it; swept wings come
  out fat.
- **Handling** is a first estimate from `handling.json`: speed, mass, health and the upstream's agility differ per
  vehicle, but turn rates come from the template unless the upstream tuned them.
- **No tracks or wheel animation**: the templates' track and wheel rigs name bones these models do not have.
- **Gunner cameras** come from the source and may sit oddly with jeg's camera code.
- **Size**: the entity box is the fuselage or hull, capped per kind; the largest (Zumwalt, B-52, C-130) may sit badly
  in tight spaces.

## Not imported

- Prism Tank and Kirov (SBW): units from another game franchise.
- Zelensky (AshVehicle): a caricature of a real person.
- Steel Coil (SBW): not a vehicle.
- Mle 1934 (SBW): dropped earlier (design/superbwarfare-port/triage/TRIAGE.md).
- J-16 (SBW): waiting for upstream to finish it (design/superbwarfare-port/PLAN.md).
- AshVehicle's M777 (no seats), and its T-90, M3A3 Bradley, AC-130U and M1A1, which SBW's T-90A, Bradley, AC-130H
  and M1A2 cover. Its MiG-15, TOM-7, Strv 103 and F-35 have models but no data.
