package ttv.migami.jeg.vehicle.client.audio;

import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import javax.annotation.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Read-only Windows Core Audio session isolation verifier for {@code Spotify.exe}.
 * <p>
 * Because Windows WASAPI Process Loopback captures post-mute (muting an app in Volume Mixer produces silence),
 * hearing Spotify locally through Minecraft's 3D vehicle radio without double audio requires Spotify to render
 * exclusively to a silent non-default virtual cable (such as VB-Audio Virtual Cable) distinct from Minecraft's
 * own audio output.
 * <p>
 * This class never writes to Windows' persisted per-app audio policy ({@code AudioPolicyConfig}) and never alters
 * any application's or OS's audio routing. Instead, it inspects live active render sessions via documented Core
 * Audio COM interfaces ({@code IMMDeviceEnumerator}, {@code IAudioSessionManager2}, {@code IAudioSessionEnumerator},
 * {@code IAudioSessionControl2}) and enables local 3D replay only when every active {@code Spotify.exe} render
 * session is verified isolated on an unmonitored silent virtual cable distinct from Minecraft's output and Windows
 * default render endpoints.
 */
public final class SpotifyAudioRouter {
    private static final Logger LOGGER = LoggerFactory.getLogger("jeg-spotify-router");
    private static final Linker LINKER = Linker.nativeLinker();
    private static final int E_RENDER = 0;
    private static final int E_CONSOLE = 0;
    private static final int E_MULTIMEDIA = 1;
    private static final int DEVICE_STATE_ACTIVE = 1;
    private static final int CLSCTX_ALL = 23;
    private static final int AUDIO_SESSION_STATE_ACTIVE = 1;
    private static final int AUDIO_SESSION_STATE_EXPIRED = 2;

    public record RenderEndpoint(String id, String name, boolean isDefaultConsole, boolean isDefaultMultimedia) {
        public boolean isAnyDefault() {
            return this.isDefaultConsole || this.isDefaultMultimedia;
        }
    }

    public record RenderSession(String endpointId, int pid, boolean active, boolean expired) {}

    public enum IsolationStatus {
        ISOLATED,
        NO_TARGET_PROCESS,
        NO_ACTIVE_AUDIO_SESSION,
        NO_SILENT_SINK_FOUND,
        NOT_ISOLATED_ON_DEFAULT,
        SAME_AS_MINECRAFT_OUTPUT,
        MIXED_ENDPOINTS,
        MONITORED_SINK,
        UNSUPPORTED_PLATFORM
    }

    public record IsolationDecision(
            boolean isolated,
            IsolationStatus status,
            String sinkId,
            String sinkName,
            boolean silentSinkAvailable,
            String suggestedSinkName
    ) {
        public static final IsolationDecision UNSUPPORTED = new IsolationDecision(
                false, IsolationStatus.UNSUPPORTED_PLATFORM, "", "", false, "");
    }

    public record AudioSnapshot(List<RenderEndpoint> endpoints, List<RenderSession> sessions) {}

    private static final Object LOCK = new Object();
    private static volatile IsolationDecision lastDecision = IsolationDecision.UNSUPPORTED;
    private static volatile boolean isolated;
    private static volatile String activeSinkName = "";

    private SpotifyAudioRouter() {}

    /**
     * Verifies (read-only) whether all active {@code Spotify.exe} render sessions are currently isolated on a
     * silent non-default virtual cable distinct from Minecraft's output. Never mutates Windows audio settings.
     */
    public static boolean isolateSpotifyOutput() {
        return refreshSpotifyIsolation();
    }

    /** Re-verifies live {@code Spotify.exe} render sessions (read-only). */
    public static boolean refreshSpotifyIsolation() {
        if (!SpotifyWasapiCapture.isWindows()) {
            synchronized (LOCK) {
                lastDecision = IsolationDecision.UNSUPPORTED;
                isolated = false;
                activeSinkName = "";
            }
            return false;
        }
        Set<Integer> spotifyPids = new HashSet<>(findAllSpotifyPids());
        long mcPid = ProcessHandle.current().pid();
        IsolationDecision decision = verifyProcessIsolation(spotifyPids, mcPid);
        synchronized (LOCK) {
            boolean wasIsolated = isolated;
            String prevSink = activeSinkName;
            lastDecision = decision;
            isolated = decision.isolated();
            activeSinkName = decision.isolated() ? decision.sinkName() : "";
            if (decision.isolated() && (!wasIsolated || !prevSink.equals(decision.sinkName()))) {
                LOGGER.info("Verified active Spotify.exe audio isolated on silent sink '{}'; enabling local 3D radio",
                        decision.sinkName());
            } else if (!decision.isolated() && wasIsolated) {
                LOGGER.info("Spotify.exe is no longer isolated on a silent sink (status={}); muting local radio to prevent echo",
                        decision.status());
            }
            return decision.isolated();
        }
    }

    /** Backwards-compatible hook called periodically while broadcasting. */
    public static void refreshNewSpotifyProcesses() {
        refreshSpotifyIsolation();
    }

    /** Clears cached in-memory isolation state when streaming stops. Never modifies Windows audio settings. */
    public static void restoreSpotifyOutput() {
        synchronized (LOCK) {
            isolated = false;
            activeSinkName = "";
            lastDecision = IsolationDecision.UNSUPPORTED;
        }
    }

    public static boolean isSpotifyIsolated() {
        return isolated;
    }

    public static String activeSinkName() {
        return activeSinkName;
    }

    public static IsolationDecision lastDecision() {
        return lastDecision;
    }

    /**
     * Queries live Windows Core Audio endpoints and sessions (read-only) and evaluates whether all active
     * render sessions belonging to {@code targetPids} are isolated on a silent virtual cable distinct from
     * {@code minecraftPid}'s output and Windows default render endpoints.
     */
    public static IsolationDecision verifyProcessIsolation(Set<Integer> targetPids, long minecraftPid) {
        if (!SpotifyWasapiCapture.isWindows()) {
            return IsolationDecision.UNSUPPORTED;
        }
        if (targetPids.isEmpty()) {
            AudioSnapshot snap = captureAudioSnapshot();
            return evaluateIsolation(targetPids, minecraftPid, snap.endpoints(), snap.sessions(), isVoiceMeeterRunning());
        }
        AudioSnapshot snap = captureAudioSnapshot();
        return evaluateIsolation(targetPids, minecraftPid, snap.endpoints(), snap.sessions(), isVoiceMeeterRunning());
    }

    /**
     * Pure deterministic isolation evaluator over a snapshot of render endpoints and sessions.
     * Local 3D replay is allowed ONLY when:
     * <ol>
     *     <li>At least one active render session belongs to {@code targetPids};</li>
     *     <li>Every active render session of {@code targetPids} is on the same single endpoint;</li>
     *     <li>That endpoint is a recognized silent virtual cable (not VoiceMeeter while VoiceMeeter is running);</li>
     *     <li>That endpoint is NOT a Windows default render endpoint (Console or Multimedia);</li>
     *     <li>That endpoint is NOT used by {@code minecraftPid} (active or non-expired render session).</li>
     * </ol>
     */
    public static IsolationDecision evaluateIsolation(
            Set<Integer> targetPids,
            long minecraftPid,
            List<RenderEndpoint> endpoints,
            List<RenderSession> sessions,
            boolean voiceMeeterRunning
    ) {
        Map<String, RenderEndpoint> byId = new HashMap<>();
        for (RenderEndpoint ep : endpoints) {
            byId.put(ep.id().toLowerCase(Locale.ROOT), ep);
        }

        Set<String> minecraftOutputIds = new HashSet<>();
        for (RenderSession s : sessions) {
            if ((long) s.pid() == minecraftPid && !s.expired()) {
                minecraftOutputIds.add(s.endpointId().toLowerCase(Locale.ROOT));
            }
        }

        RenderEndpoint suggestedSink = chooseAvailableSilentCable(endpoints, minecraftOutputIds, voiceMeeterRunning);
        boolean sinkAvailable = suggestedSink != null;
        String suggestedName = suggestedSink != null ? suggestedSink.name() : "";

        if (targetPids.isEmpty()) {
            return new IsolationDecision(false, IsolationStatus.NO_TARGET_PROCESS, "", "", sinkAvailable, suggestedName);
        }

        Set<String> activeTargetEndpoints = new HashSet<>();
        for (RenderSession s : sessions) {
            if (s.active() && targetPids.contains(s.pid())) {
                activeTargetEndpoints.add(s.endpointId().toLowerCase(Locale.ROOT));
            }
        }

        if (activeTargetEndpoints.isEmpty()) {
            return new IsolationDecision(
                    false,
                    sinkAvailable ? IsolationStatus.NO_ACTIVE_AUDIO_SESSION : IsolationStatus.NO_SILENT_SINK_FOUND,
                    "",
                    "",
                    sinkAvailable,
                    suggestedName
            );
        }

        if (activeTargetEndpoints.size() > 1) {
            return new IsolationDecision(false, IsolationStatus.MIXED_ENDPOINTS, "", "", sinkAvailable, suggestedName);
        }

        String singleId = activeTargetEndpoints.iterator().next();
        RenderEndpoint ep = byId.get(singleId);
        if (ep == null || ep.isAnyDefault()) {
            return new IsolationDecision(
                    false,
                    sinkAvailable ? IsolationStatus.NOT_ISOLATED_ON_DEFAULT : IsolationStatus.NO_SILENT_SINK_FOUND,
                    "",
                    "",
                    sinkAvailable,
                    suggestedName
            );
        }

        if (minecraftOutputIds.contains(singleId)) {
            return new IsolationDecision(false, IsolationStatus.SAME_AS_MINECRAFT_OUTPUT, "", "", sinkAvailable, suggestedName);
        }

        if (isVoiceMeeterEndpoint(ep.name()) && voiceMeeterRunning) {
            return new IsolationDecision(false, IsolationStatus.MONITORED_SINK, "", "", sinkAvailable, suggestedName);
        }

        if (!isSilentVirtualCableName(ep.name(), voiceMeeterRunning)) {
            return new IsolationDecision(
                    false,
                    sinkAvailable ? IsolationStatus.NOT_ISOLATED_ON_DEFAULT : IsolationStatus.NO_SILENT_SINK_FOUND,
                    "",
                    "",
                    sinkAvailable,
                    suggestedName
            );
        }

        return new IsolationDecision(true, IsolationStatus.ISOLATED, ep.id(), ep.name(), true, ep.name());
    }

    static boolean isVoiceMeeterEndpoint(String name) {
        return name != null && name.toLowerCase(Locale.ROOT).contains("voicemeeter");
    }

    static boolean isSilentVirtualCableName(String name, boolean voiceMeeterRunning) {
        if (name == null || name.isBlank()) {
            return false;
        }
        String lower = name.toLowerCase(Locale.ROOT);
        if (lower.contains("voicemeeter") && voiceMeeterRunning) {
            return false;
        }
        return lower.contains("vb-audio")
                || lower.contains("cable input")
                || lower.contains("vb-cable")
                || lower.contains("virtual cable")
                || lower.contains("virtual audio");
    }

    @Nullable
    private static RenderEndpoint chooseAvailableSilentCable(
            List<RenderEndpoint> endpoints,
            Set<String> minecraftOutputIds,
            boolean voiceMeeterRunning
    ) {
        RenderEndpoint best = null;
        int bestScore = 0;
        for (RenderEndpoint ep : endpoints) {
            if (ep.isAnyDefault()) continue;
            if (minecraftOutputIds.contains(ep.id().toLowerCase(Locale.ROOT))) continue;
            if (!isSilentVirtualCableName(ep.name(), voiceMeeterRunning)) continue;
            String lower = ep.name().toLowerCase(Locale.ROOT);
            int score = lower.contains("cable input") ? 200 : 100;
            if (score > bestScore) {
                bestScore = score;
                best = ep;
            }
        }
        return best;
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

    /** Captures a live read-only snapshot of active Windows render endpoints and their audio sessions. */
    public static AudioSnapshot captureAudioSnapshot() {
        if (!SpotifyWasapiCapture.isWindows()) {
            return new AudioSnapshot(List.of(), List.of());
        }
        try (Arena arena = Arena.ofConfined()) {
            SymbolLookup ole32 = SymbolLookup.libraryLookup("ole32.dll", arena);
            int hrInit = (int) LINKER.downcallHandle(ole32.find("CoInitializeEx").orElseThrow(),
                    FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.JAVA_INT))
                    .invokeExact(MemorySegment.NULL, 0);
            boolean shouldUninit = (hrInit == 0 || hrInit == 1);
            try {
                return enumerateEndpointsAndSessions(arena, ole32);
            } finally {
                if (shouldUninit) {
                    LINKER.downcallHandle(ole32.find("CoUninitialize").orElseThrow(),
                            FunctionDescriptor.ofVoid()).invokeExact();
                }
            }
        } catch (Throwable t) {
            LOGGER.warn("Could not inspect Windows audio sessions: {}", t.getMessage());
            return new AudioSnapshot(List.of(), List.of());
        }
    }

    private static AudioSnapshot enumerateEndpointsAndSessions(Arena arena, SymbolLookup ole32) throws Throwable {
        List<RenderEndpoint> endpoints = new ArrayList<>();
        List<RenderSession> sessions = new ArrayList<>();

        MemorySegment clsidEnum = guid(arena, 0xBCDE0395, 0xE52F, 0x467C, 0x8E, 0x3D, 0xC4, 0x57, 0x92, 0x91, 0x69, 0x2E);
        MemorySegment iidEnum = guid(arena, 0xA95664D2, 0x9614, 0x4F35, 0xA7, 0x46, 0xDE, 0x8D, 0xB6, 0x36, 0x17, 0xE6);
        MemorySegment iidSessionMgr2 = guid(arena, 0x77AA99A0, 0x1BD6, 0x484F, 0x8B, 0xC7, 0x2C, 0x65, 0x4C, 0x9A, 0x9B, 0x6F);
        MemorySegment iidSessionCtrl2 = guid(arena, 0xBFB7FF88, 0x7239, 0x4FC9, 0x8F, 0xA2, 0x07, 0xC9, 0x50, 0xBE, 0x9C, 0x6D);

        MemorySegment pkeyName = arena.allocate(20, 4);
        pkeyName.copyFrom(guid(arena, 0xa45c254e, 0xdf1c, 0x4efd, 0x80, 0x20, 0x67, 0xd1, 0x46, 0xa8, 0x50, 0xe0));
        pkeyName.set(ValueLayout.JAVA_INT, 16, 14);

        MethodHandle coCreate = LINKER.downcallHandle(ole32.find("CoCreateInstance").orElseThrow(),
                FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS,
                        ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS));
        MethodHandle coTaskFree = LINKER.downcallHandle(ole32.find("CoTaskMemFree").orElseThrow(),
                FunctionDescriptor.ofVoid(ValueLayout.ADDRESS));

        MemorySegment enumOut = arena.allocate(ValueLayout.ADDRESS);
        if ((int) coCreate.invokeExact(clsidEnum, MemorySegment.NULL, CLSCTX_ALL, iidEnum, enumOut) != 0) {
            return new AudioSnapshot(endpoints, sessions);
        }
        MemorySegment enumerator = enumOut.get(ValueLayout.ADDRESS, 0);
        try {
            MemorySegment enV = enumerator.reinterpret(8).get(ValueLayout.ADDRESS, 0).reinterpret(64);
            MethodHandle getDefaultFn = LINKER.downcallHandle(enV.get(ValueLayout.ADDRESS, 4 * 8),
                    FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.ADDRESS));

            String defaultConsoleId = readDefaultEndpointId(arena, enumerator, getDefaultFn, E_CONSOLE, coTaskFree);
            String defaultMultimediaId = readDefaultEndpointId(arena, enumerator, getDefaultFn, E_MULTIMEDIA, coTaskFree);

            MemorySegment collOut = arena.allocate(ValueLayout.ADDRESS);
            int hrColl = (int) LINKER.downcallHandle(enV.get(ValueLayout.ADDRESS, 3 * 8),
                    FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.ADDRESS))
                    .invokeExact(enumerator, E_RENDER, DEVICE_STATE_ACTIVE, collOut);
            if (hrColl == 0) {
                MemorySegment coll = collOut.get(ValueLayout.ADDRESS, 0);
                try {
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
                            try {
                                String id = readDeviceId(arena, dev, coTaskFree);
                                String name = readFriendlyName(arena, dev, pkeyName, coTaskFree);
                                if (!id.isEmpty()) {
                                    endpoints.add(new RenderEndpoint(
                                            id,
                                            name,
                                            id.equalsIgnoreCase(defaultConsoleId),
                                            id.equalsIgnoreCase(defaultMultimediaId)
                                    ));
                                    collectEndpointSessions(arena, dev, id, iidSessionMgr2, iidSessionCtrl2, sessions);
                                }
                            } finally {
                                comRelease(dev);
                            }
                        }
                    }
                } finally {
                    comRelease(coll);
                }
            }
        } finally {
            comRelease(enumerator);
        }
        return new AudioSnapshot(endpoints, sessions);
    }

    private static String readDefaultEndpointId(
            Arena arena,
            MemorySegment enumerator,
            MethodHandle getDefaultFn,
            int role,
            MethodHandle coTaskFree
    ) throws Throwable {
        MemorySegment defOut = arena.allocate(ValueLayout.ADDRESS);
        int hrDef = (int) getDefaultFn.invokeExact(enumerator, E_RENDER, role, defOut);
        if (hrDef != 0) return "";
        MemorySegment defDev = defOut.get(ValueLayout.ADDRESS, 0);
        try {
            return readDeviceId(arena, defDev, coTaskFree);
        } finally {
            comRelease(defDev);
        }
    }

    private static void collectEndpointSessions(
            Arena arena,
            MemorySegment dev,
            String endpointId,
            MemorySegment iidSessionMgr2,
            MemorySegment iidSessionCtrl2,
            List<RenderSession> out
    ) throws Throwable {
        MemorySegment dV = dev.reinterpret(8).get(ValueLayout.ADDRESS, 0).reinterpret(64);
        MemorySegment mgrOut = arena.allocate(ValueLayout.ADDRESS);
        int hrAct = (int) LINKER.downcallHandle(dV.get(ValueLayout.ADDRESS, 3 * 8),
                FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS,
                        ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS))
                .invokeExact(dev, iidSessionMgr2, CLSCTX_ALL, MemorySegment.NULL, mgrOut);
        if (hrAct != 0) return;

        MemorySegment mgr = mgrOut.get(ValueLayout.ADDRESS, 0);
        if (mgr.equals(MemorySegment.NULL)) return;
        try {
            MemorySegment mgrV = mgr.reinterpret(8).get(ValueLayout.ADDRESS, 0).reinterpret(64);
            MemorySegment enumOut = arena.allocate(ValueLayout.ADDRESS);
            int hrEnum = (int) LINKER.downcallHandle(mgrV.get(ValueLayout.ADDRESS, 5 * 8),
                    FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS))
                    .invokeExact(mgr, enumOut);
            if (hrEnum != 0) return;

            MemorySegment sessionEnum = enumOut.get(ValueLayout.ADDRESS, 0);
            if (sessionEnum.equals(MemorySegment.NULL)) return;
            try {
                MemorySegment seV = sessionEnum.reinterpret(8).get(ValueLayout.ADDRESS, 0).reinterpret(48);
                MemorySegment cntOut = arena.allocate(ValueLayout.JAVA_INT);
                int hrCnt = (int) LINKER.downcallHandle(seV.get(ValueLayout.ADDRESS, 3 * 8),
                        FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS))
                        .invokeExact(sessionEnum, cntOut);
                if (hrCnt != 0) return;

                int count = cntOut.get(ValueLayout.JAVA_INT, 0);
                MethodHandle getSessFn = LINKER.downcallHandle(seV.get(ValueLayout.ADDRESS, 4 * 8),
                        FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.ADDRESS));
                MemorySegment sessOut = arena.allocate(ValueLayout.ADDRESS);
                MemorySegment stateOut = arena.allocate(ValueLayout.JAVA_INT);
                MemorySegment ctrl2Out = arena.allocate(ValueLayout.ADDRESS);
                MemorySegment pidOut = arena.allocate(ValueLayout.JAVA_INT);

                for (int i = 0; i < count; i++) {
                    if ((int) getSessFn.invokeExact(sessionEnum, i, sessOut) != 0) continue;
                    MemorySegment ctrl = sessOut.get(ValueLayout.ADDRESS, 0);
                    if (ctrl.equals(MemorySegment.NULL)) continue;
                    try {
                        MemorySegment cV = ctrl.reinterpret(8).get(ValueLayout.ADDRESS, 0).reinterpret(96);
                        int hrState = (int) LINKER.downcallHandle(cV.get(ValueLayout.ADDRESS, 3 * 8),
                                FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS))
                                .invokeExact(ctrl, stateOut);
                        if (hrState != 0) continue;
                        int state = stateOut.get(ValueLayout.JAVA_INT, 0);

                        int hrQi = (int) LINKER.downcallHandle(cV.get(ValueLayout.ADDRESS, 0),
                                FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS))
                                .invokeExact(ctrl, iidSessionCtrl2, ctrl2Out);
                        if (hrQi != 0) continue;
                        MemorySegment ctrl2 = ctrl2Out.get(ValueLayout.ADDRESS, 0);
                        if (ctrl2.equals(MemorySegment.NULL)) continue;
                        try {
                            MemorySegment c2V = ctrl2.reinterpret(8).get(ValueLayout.ADDRESS, 0).reinterpret(144);
                            int hrPid = (int) LINKER.downcallHandle(c2V.get(ValueLayout.ADDRESS, 14 * 8),
                                    FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS))
                                    .invokeExact(ctrl2, pidOut);
                            if (hrPid == 0) {
                                int pid = pidOut.get(ValueLayout.JAVA_INT, 0);
                                if (pid != 0) {
                                    out.add(new RenderSession(
                                            endpointId,
                                            pid,
                                            state == AUDIO_SESSION_STATE_ACTIVE,
                                            state == AUDIO_SESSION_STATE_EXPIRED
                                    ));
                                }
                            }
                        } finally {
                            comRelease(ctrl2);
                        }
                    } finally {
                        comRelease(ctrl);
                    }
                }
            } finally {
                comRelease(sessionEnum);
            }
        } finally {
            comRelease(mgr);
        }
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
