# AC-130H verification on the 26.1.2 pack

## Flight and crew

See [controls and credits](README.md). The 771-tick Ac130Airframe check covered runway departure, collision, transfer between the two seats, power loss, removal of ground support and a server save/load round trip. It exercised simulated players and entity data.

The [packed restart check](review-performance/multiplayer/reload.py) previously showed pilot seat 0 on the client after saving crew seat 1. A seat update can arrive before the client knows the aircraft ID. The AC-130 now resends its seat map when a player starts tracking it. After a full process restart, the same rider and aircraft UUIDs matched. Client and integrated server both reported seat 1 at the first available mounted sample and six seconds later. Forward left throttle at zero until the rider switched to pilot seat 0, then reached 0.45. The rider dismounted with 20 health.

In the [two-client loopback check](review-performance/multiplayer/loopback.py) (012dbb), both clients and the server agreed on one aircraft UUID. The rider returned to free seat 1 while the pilot stayed in 0. When the pilot took 1 before the next reconnect, the returning rider stayed off and only the holder remained mapped. Sneak and dismount were unbound. Both saves included the return attachment, so the fallback for a missing attachment was not tested separately.

An airborne save can resume a circle if the same pilot returns within 100 ticks, the seat is available and the flight remains safe. A different pilot cancels it. Older saves default to cold engines and lowered gear.

The [flight trace](review-flight-revision/after.csv) first sampled liftoff at 181.46 blocks against [152.29 previously](review-flight-revision/before.csv). One circle swept 363.52 degrees in 32.16 seconds and lost about two blocks of altitude. These are observations from the [scripted flight](review-flight-revision/fly.py). Load, attitude and terrain can change the outcome. The earlier [transfer trace](review-handover/after.csv) showed steady heading and throttle through a seat change. The historical script did not establish a runway stop.

A separate Ac130Airframe landing simulation started 0.5 blocks above the runway at 32 m/s with gear down and engines idle. Braking from touchdown brought the aircraft to 0.00 m/s in 58.15 blocks over 74 ticks (3.70 seconds), without damage.

## Client frame time

**The fleet target remains unmet.** The table shows the median of three frame-time medians per scene in milliseconds. Lower is better. Fleet windows were 15 seconds, singles 8 seconds and onboard or moving views 5 seconds.

| Photon scene | [Before](review-performance/client/before.csv) | [Intermediate](review-performance/client/after.csv) | [Retained](review-performance/client/second.csv) |
| --- | ---: | ---: | ---: |
| 12 AC-130H | 9.08 | 8.61 | 8.20 |
| 12 LAV-150 | 5.55 | 5.30 | 6.43 |
| One AC-130H | 2.65 | 2.84 | 2.60 |
| One LAV-150 | 2.24 | 2.34 | 2.72 |
| Pilot | 5.18 | 5.34 | 5.10 |
| Moving rear view | 4.97 | 8.27 | 5.70 |

Fleet frame time fell 9.7%. The ratio of fleet medians went from 1.636 to 1.275 against a 1.017369 ceiling. The slower LAV run contributed to that change. Rear flight worsened across sessions, with median p99 rising from 23.39 to 32.98 ms. Terrain varied during flight.

In [three alternating pairs](review-performance/client/paired.csv) within one session, switching on bulk submission and the light grid reduced fleet time from 11.75 to 8.48 ms with the same props. All three fleet pairs improved. The temporary switch was removed. Flight kept advancing during the samples labelled held. These results establish neither steady tail latency nor a gain on other hardware. Recheck the optimized path when changing Iris 1.11.4 or Sodium 0.9.1.

The renderer review recorded powered propeller discs and dorsal red light in both pack render modes. Photon visibility at 90 blocks remains uncertain. The light test ran with orbit evidence enabled. The pack's shader-off checks retained Iris. A separate plain Fabric run without Iris or Sodium rendered the cockpit and HUD during free look and after recentering, then exited cleanly after 793 test ticks.

In the Photon sensor test, the visible cow's sampled area was 100% hot in both sparse and crowded scenes. The stone box scored 0%. Of 61 candidates, one was visible. The cached frame needed no fresh visibility checks, and all 61 entries expired after 130 ticks.

## Earlier Photon runs

These historical reports use the median of paired fleet ratios with LAV first. Their capture links may require local media.

| Build and raw samples | Pairs | Median ratio |
| --- | ---: | ---: |
| Historical [run A](review-model/fix2/draw-followup.csv) and [run B](review-model/fix2/draw-followup-repeat.csv) | 6 | 0.968923 |
| Retained overhaul [run A](review-model/pack-overhaul/draw-corrected-01a26a21.csv) and [run B](review-model/pack-overhaul/draw-corrected-01a26a21-repeat.csv) | 6 | 1.474644 |
| Rejected [full-vertex emitter](review-model/emit-probe/draw-emit-01a26a65.csv) | 3 | 1.802761 |
| [Pre-optimization revision](review-model/final-revision/README.md) | 6 | 1.616290 |

## Server and audio costs

The [server samples](review-performance/server/tick-cost.csv) cover entity work only. Across five measured rounds the parked median fell from 4.8 to 1.1 microseconds per tick and allocation from 3,048 to 621 bytes. Flight stayed at 17.8 microseconds while allocation fell from 8,213 to 6,833 bytes. Dirty field counts were unchanged.

The [history probe](review-performance/audio-history/measure.py) matched 1,542 delay comparisons and measured 2,632 versus 24 bytes per history insertion. The packed far-sound regression used the A-10. For AC-130 recording provenance consult the in-package credits at `assets/jeg/sounds/vehicle/ac130/CREDITS.md` and the [design credits](CREDITS.md). Listening quality needs separate review.

## Reproduce checks and captures

Use JDK 25 from the project root in a disposable checkout with the pack and offline dependencies available. Run one check at a time through the team's timed Gradle lock. Keep game directories, saves, build outputs and bridge ports separate from any other session.

```powershell
$pack = @('--offline', '-PwithPack', '-Pminecraft_version=26.1.2', '-Pfabric_version=0.155.3+26.1.2', '-Ploader_version=0.20.1')
.\gradlew.bat @pack runClientGameTest '-PgameTests=Ac130Airframe'
```

- For lighting, set `$env:JEG_AC130_ORBIT_EVIDENCE='1'` and substitute `'-PgameTests=Ac130Lights'`. Copy screenshots from `build/run/clientGameTest/screenshots/` before another run.
- For server costs select `'-PgameTests=VehicleServerCost'` with `-Djeg.serverCost.kinds=ac130` in JAVA_TOOL_OPTIONS for that process only. For history run `python -B design/ac130/review-performance/audio-history/measure.py`.
- For new renderer media, first select `'-PgameTests=Ac130SandboxSetup'` in a fresh workspace to create the AC130Airframe fixture. The setup refuses an existing save. With Photon (`photon-yftm.zip`) enabled, the bridge free and clients closed, run `python -B -u design/ac130/review-performance/client/session.py Replay01` under the same lock. Use a fresh alphanumeric label each time. The [driver](review-performance/client/session.py) launches the pack on a copy, records frame samples, profiles the fleet and captures views. Find the labelled folder under `build/ac130-release-qa/01a27370-9c12-75b2-9c90-cfb5eb61a818/`. Verify shutdown before releasing the lock.
