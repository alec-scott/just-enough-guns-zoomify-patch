# Part damage benchmark

Run from the repository root in PowerShell. Use a prepared YFTM development pack with a matching JDK 25, compiled common and client classes, processed resources, Loom launch configuration, packClient2 argument file, packClient save PartDamagePlay, mcpfabric and spark 1.10.187. The local defaults for the JDK bin directory and Prism instance are in bench.py. Override the JDK with JEG_BENCH_JDK.

```powershell
$env:JEG_BENCH_BUILD = "build/lanes/b"
python -I -B design/part-damage-bench/recheck.py
python -I -B design/part-damage-bench/recheck.py --air --snapshot "$env:TEMP/jeg-part-cost-01a27984/air-1797460691710154900/snapshot"
```

The first command uses a mixed fleet. The second reproduces the aircraft workload using the original frozen classes if still available. Omit --snapshot for a new snapshot from JEG_BENCH_BUILD (default build). Use a fully built, idle source directory when taking the first copy. No Gradle invocation is needed. Supply --port to select a free local port instead of 25784. Each fresh client uses its own save copy, credentials and MCP_RUN. The runner checks RaidProbe in sp:RaidCost before every command. Keep the port exclusive until the series finishes.

Each series starts three fresh pairs in alternating order. A pair differs only in whether the tested vehicle definitions declare breakable parts. The first enabled snapshot supplies every subsequent copy. Use --pairs 1 for a smoke test. Results remain under %TEMP%/jeg-part-cost-01a28107. Pass one or more run directories as positional arguments to summarize CSVs without launching clients.

## Workload and interpretation

The integrated server handles 32 stationary vehicles on platforms. Air mode uses 16 each of AH-6 and A-10. Mixed mode uses four each of AH-6, A-10, speedboat and sentry, plus eight each of YX100 and pickup. This tests damage and synchronization on the mixed models. It does not simulate driving, sailing or projectile flight. Health is replenished to avoid wrecks. Check the broken bit mask against the repeating eight-model order in Probe.java. A zero mask invalidates an enabled break test.

After 240 warmup ticks, two damage calls per tick run for 600 ticks, followed by 60 idle ticks. Read durations from ticks.csv rows labelled 241 through 840 because the timing ring lags by one tick. Counters use row 839 minus row 239. Packet counts include all outbound play traffic to one local spectator before compression. Spawn bundles in warmup are outside this interval. Stage changes ride on vehicle metadata.

For an outlier in row N, inspect row N-1 for JVM epoch timestamps, server thread CPU, cumulative hit and stage counts and broken mask. Compare the interval with pauses.log and cost.jfr in the same run. The callbacks bound the work approximately. Check config/spark for the saved 2 ms profile. A coincident compiler event alone cannot establish a cause. Keep run directories private because they contain temporary credentials and local save data.
