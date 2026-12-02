package ttv.migami.jeg.vehicle.client.audio;

import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import javax.annotation.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Pure Java 25 FFM Windows per-app audio endpoint router for {@code Spotify.exe}.
 * <p>
 * Because Windows WASAPI Process Loopback captures post-mute (muting an app in Volume Mixer produces silence),
 * hearing Spotify exclusively through Minecraft's 3D vehicle radio without double audio requires routing
 * {@code Spotify.exe} to a silent non-default audio sink (such as VB-Audio Virtual Cable) while capturing its
 * unmuted process loopback stream.
 * <p>
 * Uses Windows 10 21H2+ / Windows 11 {@code Windows.Media.Internal.AudioPolicyConfig}
 * ({@code IAudioPolicyConfigFactory::SetPersistedDefaultAudioEndpoint}) — the same API used by Windows Sound
 * Mixer and EarTrumpet — and installs a JVM shutdown hook so {@code Spotify.exe} is always restored to its
 * previous output device when streaming stops or Minecraft exits.
 */
public final class SpotifyAudioRouter {
    private static final Logger LOGGER = LoggerFactory.getLogger("jeg-spotify-router");
    private static final Linker LINKER = Linker.nativeLinker();
    private static final String MMDEVAPI_PREFIX = "\\\\?\\SWD#MMDEVAPI#";
    private static final String RENDER_SUFFIX = "#{e6327cad-dcec-4949-ae8a-991e976a79d2}";
    private static final int E_RENDER = 0;
    private static final int E_CONSOLE = 0;
    private static final int E_MULTIMEDIA = 1;

    private static final Object LOCK = new Object();
    private static boolean shutdownHookInstalled;
    /** PIDs we redirected -> their previous persisted endpoint HSTRING value (empty = Windows default). */
    private static final Map<Integer, String> SAVED_ROUTES = new HashMap<>();
    @Nullable
    private static String activeSinkSwdId;
    @Nullable
    private static String activeSinkName;
    private static boolean isolated;
    private static boolean userPreRouted;

    private record RenderEndpoint(String id, String name, boolean isDefault) {}

    private SpotifyAudioRouter() {}

    /**
     * Attempts to isolate {@code Spotify.exe} from the user's speakers so its music is heard ONLY through
     * Minecraft's 3D vehicle radio.
     *
     * @return {@code true} if Spotify's local output is isolated on a silent sink (safe to play locally in Minecraft),
     *         {@code false} if no silent virtual/digital sink is available (fall back to muting Minecraft's local radio).
     */
    public static boolean isolateSpotifyOutput() {
        if (!SpotifyWasapiCapture.isWindows()) {
            return false;
        }
        synchronized (LOCK) {
            ensureShutdownHook();
            List<Integer> pids = findAllSpotifyPids();
            if (pids.isEmpty()) {
                return false;
            }
            try (Arena arena = Arena.ofConfined()) {
                SymbolLookup ole32 = SymbolLookup.libraryLookup("ole32.dll", arena);
                SymbolLookup combase = SymbolLookup.libraryLookup("combase.dll", arena);
                int hrInit = (int) LINKER.downcallHandle(ole32.find("CoInitializeEx").orElseThrow(),
                        FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.JAVA_INT))
                        .invokeExact(MemorySegment.NULL, 0);
                boolean shouldUninit = (hrInit == 0 || hrInit == 1);
                try {
                    List<RenderEndpoint> endpoints = enumerateRenderEndpoints(arena, ole32);
                    RenderEndpoint defaultEp = endpoints.stream().filter(RenderEndpoint::isDefault).findFirst().orElse(null);

                    PolicyApi policy = openPolicyApi(arena, combase);
                    if (policy == null) {
                        return false;
                    }

                    // Check if the user has ALREADY routed Spotify to a non-default device (e.g. VB-Cable manually).
                    if (defaultEp != null) {
                        String defaultSwd = toSwdRenderId(defaultEp.id());
                        for (int pid : pids) {
                            String cur = policy.getPersisted(arena, pid);
                            if (!cur.isEmpty() && !cur.equalsIgnoreCase(defaultSwd)) {
                                isolated = true;
                                userPreRouted = true;
                                activeSinkSwdId = cur;
                                activeSinkName = friendlyNameFor(endpoints, cur);
                                LOGGER.info("Spotify is already routed to non-default output '{}'; enabling in-game 3D radio", activeSinkName);
                                return true;
                            }
                        }
                    }

                    RenderEndpoint sink = chooseSilentSink(endpoints);
                    if (sink == null) {
                        LOGGER.info("No silent virtual/digital render endpoint found; falling back to no-echo mode");
                        return false;
                    }

                    String sinkSwd = toSwdRenderId(sink.id());
                    int routedCount = 0;
                    for (int pid : pids) {
                        String prev = policy.getPersisted(arena, pid);
                        if (policy.setPersisted(arena, pid, sinkSwd)) {
                            SAVED_ROUTES.putIfAbsent(pid, prev);
                            routedCount++;
                        }
                    }
                    if (routedCount > 0) {
                        isolated = true;
                        userPreRouted = false;
                        activeSinkSwdId = sinkSwd;
                        activeSinkName = sink.name();
                        LOGGER.info("Routed {} Spotify.exe process(es) to silent sink '{}' for in-game 3D vehicle radio",
                                routedCount, sink.name());
                        return true;
                    }
                    return false;
                } finally {
                    if (shouldUninit) {
                        LINKER.downcallHandle(ole32.find("CoUninitialize").orElseThrow(),
                                FunctionDescriptor.ofVoid()).invokeExact();
                    }
                }
            } catch (Throwable t) {
                LOGGER.warn("Could not isolate Spotify audio endpoint: {}", t.getMessage());
                return false;
            }
        }
    }

    /** Routes any newly spawned Spotify child processes while an isolated broadcast is active. */
    public static void refreshNewSpotifyProcesses() {
        synchronized (LOCK) {
            if (!isolated || userPreRouted || activeSinkSwdId == null) return;
            List<Integer> pids = findAllSpotifyPids();
            List<Integer> unrouted = new ArrayList<>();
            for (int pid : pids) {
                if (!SAVED_ROUTES.containsKey(pid)) {
                    unrouted.add(pid);
                }
            }
            if (unrouted.isEmpty()) return;
            try (Arena arena = Arena.ofConfined()) {
                SymbolLookup ole32 = SymbolLookup.libraryLookup("ole32.dll", arena);
                SymbolLookup combase = SymbolLookup.libraryLookup("combase.dll", arena);
                int hrInit = (int) LINKER.downcallHandle(ole32.find("CoInitializeEx").orElseThrow(),
                        FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.JAVA_INT))
                        .invokeExact(MemorySegment.NULL, 0);
                boolean shouldUninit = (hrInit == 0 || hrInit == 1);
                try {
                    PolicyApi policy = openPolicyApi(arena, combase);
                    if (policy == null) return;
                    for (int pid : unrouted) {
                        String prev = policy.getPersisted(arena, pid);
                        if (policy.setPersisted(arena, pid, activeSinkSwdId)) {
                            SAVED_ROUTES.put(pid, prev);
                        }
                    }
                } finally {
                    if (shouldUninit) {
                        LINKER.downcallHandle(ole32.find("CoUninitialize").orElseThrow(),
                                FunctionDescriptor.ofVoid()).invokeExact();
                    }
                }
            } catch (Throwable ignored) {
            }
        }
    }

    /** Restores {@code Spotify.exe} back to its previous Windows audio output device. Safe to call repeatedly. */
    public static void restoreSpotifyOutput() {
        synchronized (LOCK) {
            boolean hadRoutes = !SAVED_ROUTES.isEmpty();
            Map<Integer, String> toRestore = new HashMap<>(SAVED_ROUTES);
            SAVED_ROUTES.clear();
            isolated = false;
            userPreRouted = false;
            activeSinkSwdId = null;
            activeSinkName = null;
            if (!hadRoutes || !SpotifyWasapiCapture.isWindows()) {
                return;
            }
            // Also restore any live Spotify.exe PIDs back to default in case a child PID restarted.
            for (int pid : findAllSpotifyPids()) {
                toRestore.putIfAbsent(pid, "");
            }
            try (Arena arena = Arena.ofConfined()) {
                SymbolLookup ole32 = SymbolLookup.libraryLookup("ole32.dll", arena);
                SymbolLookup combase = SymbolLookup.libraryLookup("combase.dll", arena);
                int hrInit = (int) LINKER.downcallHandle(ole32.find("CoInitializeEx").orElseThrow(),
                        FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.JAVA_INT))
                        .invokeExact(MemorySegment.NULL, 0);
                boolean shouldUninit = (hrInit == 0 || hrInit == 1);
                try {
                    PolicyApi policy = openPolicyApi(arena, combase);
                    if (policy == null) return;
                    int restored = 0;
                    for (Map.Entry<Integer, String> entry : toRestore.entrySet()) {
                        String prev = entry.getValue();
                        if (policy.setPersisted(arena, entry.getKey(), prev == null || prev.isEmpty() ? null : prev)) {
                            restored++;
                        }
                    }
                    LOGGER.info("Restored {} Spotify.exe process(es) back to normal Windows audio output", restored);
                } finally {
                    if (shouldUninit) {
                        LINKER.downcallHandle(ole32.find("CoUninitialize").orElseThrow(),
                                FunctionDescriptor.ofVoid()).invokeExact();
                    }
                }
            } catch (Throwable t) {
                LOGGER.warn("Failed restoring Spotify audio endpoint: {}", t.getMessage());
            }
        }
    }

    public static boolean isSpotifyIsolated() {
        return isolated;
    }

    public static String activeSinkName() {
        return activeSinkName == null ? "" : activeSinkName;
    }

    private static void ensureShutdownHook() {
        if (!shutdownHookInstalled) {
            shutdownHookInstalled = true;
            Runtime.getRuntime().addShutdownHook(new Thread(SpotifyAudioRouter::restoreSpotifyOutput, "jeg-spotify-route-restore"));
        }
    }

    private static List<Integer> findAllSpotifyPids() {
        return ProcessHandle.allProcesses()
                .filter(p -> p.info().command()
                        .map(cmd -> {
                            String lower = cmd.toLowerCase(Locale.ROOT);
                            return lower.endsWith("\\spotify.exe") || lower.equals("spotify.exe");
                        })
                        .orElse(false))
                .map(p -> (int) p.pid())
                .toList();
    }

    private static boolean isVoiceMeeterRunning() {
        return ProcessHandle.allProcesses()
                .anyMatch(p -> p.info().command()
                        .map(cmd -> cmd.toLowerCase(Locale.ROOT).contains("voicemeeter"))
                        .orElse(false));
    }

    @Nullable
    private static RenderEndpoint chooseSilentSink(List<RenderEndpoint> endpoints) {
        boolean voiceMeeterAlive = isVoiceMeeterRunning();
        RenderEndpoint best = null;
        int bestScore = 0;
        for (RenderEndpoint ep : endpoints) {
            if (ep.isDefault()) continue;
            String lower = ep.name().toLowerCase(Locale.ROOT);
            int score = 0;
            if (lower.contains("vb-audio") || lower.contains("cable input") || lower.contains("vb-cable")
                    || lower.contains("virtual cable") || lower.contains("virtual audio")) {
                if (lower.contains("voicemeeter") && voiceMeeterAlive) {
                    // VoiceMeeter is actively monitoring this input -> it would play to speakers!
                    score = 0;
                } else {
                    score = 100;
                }
            } else if (lower.contains("digital audio") || lower.contains("s/pdif") || lower.contains("spdif")
                    || lower.contains("optical")) {
                score = 50;
            }
            if (score > bestScore) {
                bestScore = score;
                best = ep;
            }
        }
        return best;
    }

    private static String friendlyNameFor(List<RenderEndpoint> endpoints, String swdId) {
        for (RenderEndpoint ep : endpoints) {
            if (swdId.toLowerCase(Locale.ROOT).contains(ep.id().toLowerCase(Locale.ROOT))) {
                return ep.name();
            }
        }
        return "Alternate Output";
    }

    private static String toSwdRenderId(String mmDeviceId) {
        return MMDEVAPI_PREFIX + mmDeviceId + RENDER_SUFFIX;
    }

    private static List<RenderEndpoint> enumerateRenderEndpoints(Arena arena, SymbolLookup ole32) throws Throwable {
        List<RenderEndpoint> result = new ArrayList<>();
        MemorySegment clsidEnum = guid(arena, 0xBCDE0395, 0xE52F, 0x467C, 0x8E, 0x3D, 0xC4, 0x57, 0x92, 0x91, 0x69, 0x2E);
        MemorySegment iidEnum = guid(arena, 0xA95664D2, 0x9614, 0x4F35, 0xA7, 0x46, 0xDE, 0x8D, 0xB6, 0x36, 0x17, 0xE6);
        MemorySegment pkeyName = arena.allocate(20, 4);
        pkeyName.copyFrom(guid(arena, 0xa45c254e, 0xdf1c, 0x4efd, 0x80, 0x20, 0x67, 0xd1, 0x46, 0xa8, 0x50, 0xe0));
        pkeyName.set(ValueLayout.JAVA_INT, 16, 14);

        MethodHandle coCreate = LINKER.downcallHandle(ole32.find("CoCreateInstance").orElseThrow(),
                FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS,
                        ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS));
        MethodHandle coTaskFree = LINKER.downcallHandle(ole32.find("CoTaskMemFree").orElseThrow(),
                FunctionDescriptor.ofVoid(ValueLayout.ADDRESS));

        MemorySegment enumOut = arena.allocate(ValueLayout.ADDRESS);
        if ((int) coCreate.invokeExact(clsidEnum, MemorySegment.NULL, 23, iidEnum, enumOut) != 0) {
            return result;
        }
        MemorySegment enumerator = enumOut.get(ValueLayout.ADDRESS, 0);
        MemorySegment enV = enumerator.reinterpret(8).get(ValueLayout.ADDRESS, 0).reinterpret(64);

        // Default multimedia render endpoint.
        String defaultId = "";
        MemorySegment defOut = arena.allocate(ValueLayout.ADDRESS);
        int hrDef = (int) LINKER.downcallHandle(enV.get(ValueLayout.ADDRESS, 4 * 8),
                FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.ADDRESS))
                .invokeExact(enumerator, E_RENDER, E_MULTIMEDIA, defOut);
        if (hrDef == 0) {
            MemorySegment defDev = defOut.get(ValueLayout.ADDRESS, 0);
            defaultId = readDeviceId(arena, defDev, coTaskFree);
            comRelease(defDev);
        }

        // EnumAudioEndpoints(eRender, DEVICE_STATE_ACTIVE=1)
        MemorySegment collOut = arena.allocate(ValueLayout.ADDRESS);
        int hrColl = (int) LINKER.downcallHandle(enV.get(ValueLayout.ADDRESS, 3 * 8),
                FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.ADDRESS))
                .invokeExact(enumerator, E_RENDER, 1, collOut);
        if (hrColl == 0) {
            MemorySegment coll = collOut.get(ValueLayout.ADDRESS, 0);
            MemorySegment collV = coll.reinterpret(8).get(ValueLayout.ADDRESS, 0).reinterpret(48);
            MemorySegment cntOut = arena.allocate(ValueLayout.JAVA_INT);
            int hrCnt = (int) LINKER.downcallHandle(collV.get(ValueLayout.ADDRESS, 3 * 8),
                    FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS))
                    .invokeExact(coll, cntOut);
            if (hrCnt == 0) {
                int count = cntOut.get(ValueLayout.JAVA_INT, 0);
                MethodHandle itemFn = LINKER.downcallHandle(collV.get(ValueLayout.ADDRESS, 4 * 8),
                        FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.ADDRESS));
                for (int i = 0; i < count; i++) {
                    MemorySegment devOut = arena.allocate(ValueLayout.ADDRESS);
                    if ((int) itemFn.invokeExact(coll, i, devOut) != 0) continue;
                    MemorySegment dev = devOut.get(ValueLayout.ADDRESS, 0);
                    String id = readDeviceId(arena, dev, coTaskFree);
                    String name = readFriendlyName(arena, dev, pkeyName, coTaskFree);
                    comRelease(dev);
                    if (!id.isEmpty()) {
                        result.add(new RenderEndpoint(id, name, id.equalsIgnoreCase(defaultId)));
                    }
                }
            }
            comRelease(coll);
        }
        comRelease(enumerator);
        return result;
    }

    private static String readDeviceId(Arena arena, MemorySegment dev, MethodHandle coTaskFree) throws Throwable {
        MemorySegment dV = dev.reinterpret(8).get(ValueLayout.ADDRESS, 0).reinterpret(64);
        MemorySegment idOut = arena.allocate(ValueLayout.ADDRESS);
        int hr = (int) LINKER.downcallHandle(dV.get(ValueLayout.ADDRESS, 5 * 8),
                FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS)).invokeExact(dev, idOut);
        if (hr != 0) return "";
        MemorySegment ptr = idOut.get(ValueLayout.ADDRESS, 0);
        String id = readWideStr(ptr);
        if (!ptr.equals(MemorySegment.NULL)) coTaskFree.invokeExact(ptr);
        return id;
    }

    private static String readFriendlyName(Arena arena, MemorySegment dev, MemorySegment pkeyName, MethodHandle coTaskFree) throws Throwable {
        MemorySegment dV = dev.reinterpret(8).get(ValueLayout.ADDRESS, 0).reinterpret(64);
        MemorySegment stOut = arena.allocate(ValueLayout.ADDRESS);
        int hrSt = (int) LINKER.downcallHandle(dV.get(ValueLayout.ADDRESS, 4 * 8),
                FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.ADDRESS))
                .invokeExact(dev, 0, stOut);
        if (hrSt != 0) return "";
        MemorySegment store = stOut.get(ValueLayout.ADDRESS, 0);
        String name = "";
        try {
            MemorySegment stV = store.reinterpret(8).get(ValueLayout.ADDRESS, 0).reinterpret(64);
            MemorySegment pv = arena.allocate(24, 8);
            int hrVal = (int) LINKER.downcallHandle(stV.get(ValueLayout.ADDRESS, 5 * 8),
                    FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS))
                    .invokeExact(store, pkeyName, pv);
            if (hrVal == 0 && pv.get(ValueLayout.JAVA_SHORT, 0) == 31) {
                MemorySegment strPtr = pv.get(ValueLayout.ADDRESS, 8);
                name = readWideStr(strPtr);
                if (!strPtr.equals(MemorySegment.NULL)) coTaskFree.invokeExact(strPtr);
            }
        } finally {
            comRelease(store);
        }
        return name;
    }

    private static final class PolicyApi {
        final MemorySegment factory;
        final MethodHandle createStr;
        final MethodHandle deleteStr;
        final MethodHandle getRaw;
        final MethodHandle setPersistedFn;
        final MethodHandle getPersistedFn;

        PolicyApi(MemorySegment factory, MethodHandle createStr, MethodHandle deleteStr, MethodHandle getRaw,
                  MethodHandle setPersistedFn, MethodHandle getPersistedFn) {
            this.factory = factory;
            this.createStr = createStr;
            this.deleteStr = deleteStr;
            this.getRaw = getRaw;
            this.setPersistedFn = setPersistedFn;
            this.getPersistedFn = getPersistedFn;
        }

        boolean setPersisted(Arena arena, int pid, @Nullable String swdId) throws Throwable {
            MemorySegment hstr = swdId == null || swdId.isEmpty() ? MemorySegment.NULL : makeHString(arena, this.createStr, swdId);
            try {
                int hr0 = (int) this.setPersistedFn.invokeExact(this.factory, pid, E_RENDER, E_CONSOLE, hstr);
                int hr1 = (int) this.setPersistedFn.invokeExact(this.factory, pid, E_RENDER, E_MULTIMEDIA, hstr);
                return hr0 == 0 || hr1 == 0;
            } finally {
                if (!hstr.equals(MemorySegment.NULL)) {
                    int ignored = (int) this.deleteStr.invokeExact(hstr);
                }
            }
        }

        String getPersisted(Arena arena, int pid) throws Throwable {
            MemorySegment out = arena.allocate(ValueLayout.ADDRESS);
            int hr = (int) this.getPersistedFn.invokeExact(this.factory, pid, E_RENDER, E_MULTIMEDIA, out);
            if (hr != 0) return "";
            MemorySegment hstr = out.get(ValueLayout.ADDRESS, 0);
            if (hstr.equals(MemorySegment.NULL)) return "";
            try {
                MemorySegment lenOut = arena.allocate(ValueLayout.JAVA_INT);
                MemorySegment ptr = (MemorySegment) this.getRaw.invokeExact(hstr, lenOut);
                int len = lenOut.get(ValueLayout.JAVA_INT, 0);
                if (len <= 0 || ptr.equals(MemorySegment.NULL)) return "";
                MemorySegment mem = ptr.reinterpret(len * 2L);
                StringBuilder sb = new StringBuilder(len);
                for (int i = 0; i < len; i++) sb.append(mem.get(ValueLayout.JAVA_CHAR, i * 2L));
                return sb.toString();
            } finally {
                int ignored = (int) this.deleteStr.invokeExact(hstr);
            }
        }
    }

    @Nullable
    private static PolicyApi openPolicyApi(Arena arena, SymbolLookup combase) throws Throwable {
        MethodHandle createStr = LINKER.downcallHandle(combase.find("WindowsCreateString").orElseThrow(),
                FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.ADDRESS));
        MethodHandle deleteStr = LINKER.downcallHandle(combase.find("WindowsDeleteString").orElseThrow(),
                FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS));
        MethodHandle getRaw = LINKER.downcallHandle(combase.find("WindowsGetStringRawBuffer").orElseThrow(),
                FunctionDescriptor.of(ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS));
        MethodHandle roGetFact = LINKER.downcallHandle(combase.find("RoGetActivationFactory").orElseThrow(),
                FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS));

        MemorySegment clsH = makeHString(arena, createStr, "Windows.Media.Internal.AudioPolicyConfig");
        try {
            // Win10 21H2 / Win11 IID (ab3d4648-e242-459f-b02f-541c70306324): slot 25 = Set, slot 26 = Get.
            MemorySegment iid21H2 = guid(arena, 0xab3d4648, 0xe242, 0x459f, 0xb0, 0x2f, 0x54, 0x1c, 0x70, 0x30, 0x63, 0x24);
            MemorySegment facOut = arena.allocate(ValueLayout.ADDRESS);
            int hr = (int) roGetFact.invokeExact(clsH, iid21H2, facOut);
            if (hr != 0) {
                return null;
            }
            MemorySegment fac = facOut.get(ValueLayout.ADDRESS, 0);
            MemorySegment facV = fac.reinterpret(8).get(ValueLayout.ADDRESS, 0).reinterpret(30 * 8);
            MethodHandle setFn = LINKER.downcallHandle(facV.get(ValueLayout.ADDRESS, 25 * 8L),
                    FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.JAVA_INT,
                            ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.ADDRESS));
            MethodHandle getFn = LINKER.downcallHandle(facV.get(ValueLayout.ADDRESS, 26 * 8L),
                    FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.JAVA_INT,
                            ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.ADDRESS));
            return new PolicyApi(fac, createStr, deleteStr, getRaw, setFn, getFn);
        } finally {
            int ignored = (int) deleteStr.invokeExact(clsH);
        }
    }

    private static MemorySegment makeHString(Arena arena, MethodHandle createStr, String s) throws Throwable {
        byte[] u16 = (s + "\0").getBytes(StandardCharsets.UTF_16LE);
        MemorySegment buf = arena.allocate(u16.length, 2);
        buf.copyFrom(MemorySegment.ofArray(u16));
        MemorySegment out = arena.allocate(ValueLayout.ADDRESS);
        int hr = (int) createStr.invokeExact(buf, s.length(), out);
        return hr == 0 ? out.get(ValueLayout.ADDRESS, 0) : MemorySegment.NULL;
    }

    private static String readWideStr(MemorySegment ptr) {
        if (ptr == null || ptr.equals(MemorySegment.NULL)) return "";
        MemorySegment mem = ptr.reinterpret(1024);
        StringBuilder sb = new StringBuilder();
        for (long i = 0; i < 512; i++) {
            char c = mem.get(ValueLayout.JAVA_CHAR, i * 2L);
            if (c == 0) break;
            sb.append(c);
        }
        return sb.toString();
    }

    private static MemorySegment guid(Arena a, int d1, int d2, int d3, int... b) {
        MemorySegment s = a.allocate(16, 4);
        s.set(ValueLayout.JAVA_INT, 0, d1);
        s.set(ValueLayout.JAVA_SHORT, 4, (short) d2);
        s.set(ValueLayout.JAVA_SHORT, 6, (short) d3);
        for (int i = 0; i < 8; i++) s.set(ValueLayout.JAVA_BYTE, 8 + i, (byte) b[i]);
        return s;
    }

    private static void comRelease(MemorySegment ptr) {
        if (ptr == null || ptr.equals(MemorySegment.NULL)) return;
        try {
            MemorySegment vtbl = ptr.reinterpret(8).get(ValueLayout.ADDRESS, 0).reinterpret(24);
            MethodHandle rel = LINKER.downcallHandle(vtbl.get(ValueLayout.ADDRESS, 2 * 8),
                    FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS));
            int ignored = (int) rel.invokeExact(ptr);
        } catch (Throwable ignored) {
        }
    }
}
