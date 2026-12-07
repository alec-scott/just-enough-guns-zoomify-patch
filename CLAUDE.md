# Working in this repo

## Testing changes (efficiency)

- Use dual lanes only when the Lead enables them, and skip `clean` during dual mode. From the project directory,
  set `$laneBNatives = Join-Path $PWD.Path 'build/lanes/b/natives'` and
  `` $env:JAVA_TOOL_OPTIONS = "-Dorg.lwjgl.system.SharedLibraryExtractPath=`"$laneBNatives`"" ``
  for lane b. Use lane a for `runClient`, `runServer`, `second_client.py`, and the parent-walking
  `A10SandboxSetup` and `HeliSandboxSetup` tests. See vehicle guide section 9 for lane-b launch modes and ports.

- **Play-test with mcpfabric first; it is required.** Verify every gameplay or visual change by playing the pack
  client as a player through mcpfabric, and prefer that over writing new scripted tests:
  `./gradlew runPackClient -PwithPack -PwithMcp -Pminecraft_version=26.1.2 -Pfabric_version=0.155.3+26.1.2 -Ploader_version=0.20.1`,
  then drive it with `design/playtest/mcp.py` (join a sandbox world, screenshots, keys, clicks, `/jegkey`). It finds
  what scripted tests miss and iterates faster, especially when porting vehicles. Write a hand-written game test only
  when needed: to pin a number that must not regress (range, damage, turning radius, light level), for something
  that can't be done by hand, or to guard a bug that was found. Say in the report what was played and what was tested.
  The vehicle guide (section 9) has the workflow and the bridge's gotchas.
- Verify changes with the Fabric client game tests in `src/gametest/`, but run **only the tests that cover what you
  changed**, at the smallest settings that prove it (standing order). The full pack pass runs once, at release.
  - Cost tests only for the vehicles you touched (`-Djeg.serverCost.kinds=...`; the driven pass only if driving
    changed).
  - Re-run a shared suite (for example the lock tests) only if you changed the shared code it covers.
  - Never repeat a run that already passed on unchanged code.
- **Before every release, run the full pack pass:** every game test class with `-PwithPack`, in batches that fit the
  run time limit, with `BulldozerClientGameTest` on its own (it exits the JVM). Check that each class logged COMPLETE.
  The full suite takes 10+ minutes on the bare client, much longer in the pack, and stops at the first failure.
- Pick tests by class name (the `ClientGameTest` suffix is optional):
  `./gradlew runClientGameTest -PgameTests=HelicopterStartup,VehiclePaint`
- If no test covers the change, add one (a class in `src/gametest/java/ttv/migami/jeg/gametest/` plus its entry in
  `src/gametest/resources/fabric.mod.json`) and run just that.
- **Test inside the modpack before every release.** The mod ships in the yftm pack, so a bare dev-client pass is not
  enough: before bumping `yftm_build`, run the tests covering the change again with the pack's mods and shaders
  (Minecraft 26.1.2, loader 0.20.1):
  `./gradlew runClientGameTest -PgameTests=<tests> -PwithPack -Pminecraft_version=26.1.2 -Pfabric_version=0.155.3+26.1.2 -Ploader_version=0.20.1`
  - This shares the user's GPU: check that their own Minecraft client is not running first, and ask if it is.
  - Check what else the pack does in the area being changed (other mods' mixins, configs, keys, sounds, view and
    simulation distance) with the `yftm` MCP tools, and write tests at the server's settings or harsher.
  - `-PwithPack` is a singleplayer world with the subset of pack mods listed in `build.gradle`; it is not the dedicated
    server and lacks server mods such as Sable. If a change touches something a missing mod affects, add that mod to
    `packMods` first. Say in the release report what the pack run did and did not cover.
  - yftm.13 shipped a "missiles fly their full range" fix tested only on the bare client; helicopter rockets, a
    different projectile, were never fired at range and still vanished on the server. Test every weapon or path a fix
    claims to cover, not just the one that was changed.
- Screenshots land in `build/run/clientGameTest/screenshots/`.
- Never relaunch or close the user's own `runClient` instance unless they ask.

## Build

- `java` is not on PATH: set `JAVA_HOME` to the Temurin JDK 25 at
  `C:\Users\User\Desktop\Projects\forge-to-fabric-portlab\.local\jdk\jdk-25.0.4.1+1` before running `./gradlew`.
- Compile check without launching the game: `./gradlew compileJava compileClientJava compileGametestJava`.

## New vehicles

- Follow [docs/vehicle-development-guide.md](docs/vehicle-development-guide.md) and start from
  [docs/vehicle-brief-template.md](docs/vehicle-brief-template.md) (copied to `design/<vehicle>/BRIEF.md`). The BD-40
  bulldozer in `design/bulldozer/` is the worked example.
- Whenever a fix on one vehicle would apply to others, add it to that guide in the same change.
- Test the feature you changed with a small focused test class (e.g. `BulldozerBankClientGameTest`), not the full
  vehicle test, unless the change affects the whole vehicle.
