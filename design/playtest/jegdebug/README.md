# jegdebug: read a player's live sound state

A temporary client mod for a player's own instance (not the dev run). While a vehicle radio plays, it logs one line a
second to `latest.log`. Each line covers:
- the radio's volume, bearing and distance;
- HRTF on, its status and the output mode (`ALC_HRTF_SOFT`, `ALC_HRTF_STATUS_SOFT`, `ALC_OUTPUT_MODE_SOFT`);
- the listener's position and orientation;
- the radio source's OpenAL state (position, relative, gain, channels, spatialize, filters).

Client commands:
- `/jegdebug`: logging on or off.
- `/jegdebug attrs`: the device's current attribute list.
- `/jegdebug probe`: opens a second device inside the game with Minecraft's attributes and prints what OpenAL chose.
- `/jegdebug reset` and `/jegdebug resetplain`: reset the device asking for stereo HRTF, with and without an explicit
  output mode.

It found the 7.1-on-headphones fault on 2026-12-03 (see the vehicle guide, section 7, "Behind the listener").

Build it with javac and jar. The classpath is the player's Prism `libraries`, the Fabric API modules nested in the
pack's `fabric-api` jar, GeckoLib, the jegn jar, and the 26.1.2 client and common jars from `.gradle/loom-cache`.
26.1 is unobfuscated, so no remapping is needed. Put it in the instance's `mods` with mcpfabric (for `chat.send` and
`control.look`). Record the game with `../ProcRecorder.java pid:<javaw pid> out.wav <seconds> [stopfile]`, then read
its direction cues with `../direction_cues.py out.wav`.
