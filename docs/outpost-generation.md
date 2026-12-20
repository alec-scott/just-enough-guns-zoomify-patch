# Natural Pillager outposts

The default-enabled `jeg:outposts` pack supplies the rigid yard catalog `minecraft:pillager_outpost/jeg_yards`. Vanilla owns `base_plates`, structure placement, exclusion zones and biome validation. Change pack selection on world load so Minecraft rebuilds the worldgen registries.

For each valid Overworld outpost start, a hash of the world seed and signed start chunk coordinates reserves one residue out of ten for vanilla. That branch keeps the original generator, random state, tower, auxiliary pieces and loot. Its structure start saves `jeg:intentional_vanilla` so visits and upgrades can skip it via `OutpostGeneration.isIntentionalVanilla(start)`. Old starts and starts generated with the pack disabled have no marker. Loading a start never rolls a new decision.

The remaining starts use the vanilla anchor and a separate deterministic yard choice. A 5 by 5 grid spans 80 blocks. Airfield requires dry samples and at most five blocks of relief. Highland is favoured at 32 blocks above sea level, in mountain terrain or with at least 14 blocks of relief. Desert, badlands and savanna favour Depot. Snow, taiga and meadow favour Field. A rejected Airfield stays in the JEG branch. Sampling uses generator heights, so small dips between samples and later player edits are outside this estimate.

## Focused regression

The private check registers `ttv.migami.jeg.outpost.OutpostGenerationClientGameTest` only in its own output. For permanent integration add this entry to the gametest manifest and pass `-Dc2me.base.config.override.fixes.disableLoggingShutdownHook=false` to the game JVM so the dedicated server can close without exiting the test runner. Run with `-PgameTests=OutpostGeneration -PwithPack` on 26.1.2 and require watchdog completion.

The test compares a disposable integrated world with a disabled-pack dedicated control on seed 481924. It compares complete starts at generation and after structure deserialization, removing only the marker. It also installs the deserialized vanilla start back in its chunk and checks upgrade preview and visit exclusion.
