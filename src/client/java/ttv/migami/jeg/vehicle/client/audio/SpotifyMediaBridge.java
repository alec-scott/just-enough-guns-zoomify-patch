package ttv.migami.jeg.vehicle.client.audio;

import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.concurrent.BlockingDeque;
import java.util.concurrent.LinkedBlockingDeque;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Pure Java 25 FFM Windows GSMTC (Global System Media Transport Controls) bridge for {@code Spotify.exe}.
 * <p>
 * Talks directly to the official Windows 10/11 WinRT {@code Windows.Media.Control.GlobalSystemMediaTransportControlsSessionManager}
 * ABI via {@code combase.dll} — zero subprocesses, zero PowerShell, zero antivirus alerts, and instant non-blocking shutdown.
 * Provides live track title, artist, playing/paused state, timeline position/duration (even when Spotify is minimized
 * to tray), and direct Play/Pause, Next, and Previous commands targeting only Spotify.
 */
public final class SpotifyMediaBridge implements AutoCloseable {
    private static final Logger LOGGER = LoggerFactory.getLogger("jeg-spotify-media");
    private static final Linker LINKER = Linker.nativeLinker();
    private static final int RO_INIT_MULTITHREADED = 1;
    private static final int PLAYBACK_STATUS_PLAYING = 4;

    private enum Command { TOGGLE, PAUSE, NEXT, PREV, QUIT }

    /** Latest snapshot reported by Windows GSMTC for Spotify. */
    public record MediaSnapshot(
            boolean found,
            boolean playing,
            String title,
            String artist,
            long positionMs,
            long durationMs,
            long capturedAtMillis
    ) {
        public static final MediaSnapshot EMPTY = new MediaSnapshot(false, false, "", "", 0L, 0L, 0L);

        /** Interpolates current playback position smoothly between 500 ms GSMTC polls. */
        public long estimatedPositionMs() {
            if (!this.playing || this.capturedAtMillis <= 0L) {
                return this.positionMs;
            }
            long elapsed = Math.max(0L, System.currentTimeMillis() - this.capturedAtMillis);
            long est = this.positionMs + elapsed;
            return this.durationMs > 0L ? Math.min(this.durationMs, est) : est;
        }
    }

    private final AtomicBoolean running = new AtomicBoolean(true);
    private final BlockingDeque<Command> commands = new LinkedBlockingDeque<>();
    private final Thread worker;
    private volatile MediaSnapshot snapshot = MediaSnapshot.EMPTY;

    public SpotifyMediaBridge() {
        this.worker = new Thread(this::runLoop, "jeg-spotify-gsmtc");
        this.worker.setDaemon(true);
        if (SpotifyWasapiCapture.isWindows()) {
            this.worker.start();
        } else {
            this.running.set(false);
        }
    }

    public MediaSnapshot snapshot() {
        return this.snapshot;
    }

    public void togglePlayPause() {
        if (this.running.get()) this.commands.offer(Command.TOGGLE);
    }

    public void nextTrack() {
        if (this.running.get()) this.commands.offer(Command.NEXT);
    }

    public void previousTrack() {
        if (this.running.get()) this.commands.offer(Command.PREV);
    }

    /** Non-blocking stop request safe to call on the Minecraft main thread. */
    public void requestStop() {
        if (this.running.compareAndSet(true, false)) {
            this.commands.offer(Command.QUIT);
            this.worker.interrupt();
        }
        this.snapshot = MediaSnapshot.EMPTY;
    }

    /**
     * Requests Spotify to pause (explicit {@code TryPauseAsync}, never unpauses) and stops the bridge.
     * Intended to run on the background lifecycle thread before restoring Spotify's Windows audio output
     * so music never unexpectedly starts playing through desktop speakers when leaving vehicle range.
     *
     * @return {@code true} if Spotify was actively playing when pause was requested
     */
    public boolean pauseAndClose() {
        boolean wasPlaying = this.snapshot.found() && this.snapshot.playing();
        this.snapshot = MediaSnapshot.EMPTY;
        if (this.running.get()) {
            this.commands.offer(Command.PAUSE);
            this.commands.offer(Command.QUIT);
            try {
                this.worker.join(700L);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
        }
        close();
        return wasPlaying;
    }

    @Override
    public void close() {
        requestStop();
        try {
            this.worker.join(300L);
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        }
    }

    private void runLoop() {
        boolean roInitialized = false;
        MethodHandle roUninit = null;
        MemorySegment statics = MemorySegment.NULL;
        MemorySegment manager = MemorySegment.NULL;

        try (Arena arena = Arena.ofConfined()) {
            SymbolLookup combase = SymbolLookup.libraryLookup("combase.dll", arena);
            MethodHandle roInit = LINKER.downcallHandle(combase.find("RoInitialize").orElseThrow(),
                    FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.JAVA_INT));
            roUninit = LINKER.downcallHandle(combase.find("RoUninitialize").orElseThrow(),
                    FunctionDescriptor.ofVoid());
            MethodHandle createStr = LINKER.downcallHandle(combase.find("WindowsCreateString").orElseThrow(),
                    FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.ADDRESS));
            MethodHandle deleteStr = LINKER.downcallHandle(combase.find("WindowsDeleteString").orElseThrow(),
                    FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS));
            MethodHandle getRaw = LINKER.downcallHandle(combase.find("WindowsGetStringRawBuffer").orElseThrow(),
                    FunctionDescriptor.of(ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS));
            MethodHandle roGetFact = LINKER.downcallHandle(combase.find("RoGetActivationFactory").orElseThrow(),
                    FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS));

            int hrInit = (int) roInit.invokeExact(RO_INIT_MULTITHREADED);
            if (hrInit == 0 || hrInit == 1) {
                roInitialized = true;
            }

            MemorySegment iidAsyncInfo = guid(arena, 0x00000036, 0x0000, 0x0000, 0xC0, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x46);
            MemorySegment iidStatics = guid(arena, 0x2050c4ee, 0x11a0, 0x57de, 0xae, 0xd7, 0xc9, 0x7c, 0x70, 0x33, 0x82, 0x45);

            MemorySegment clsH = makeHString(arena, createStr,
                    "Windows.Media.Control.GlobalSystemMediaTransportControlsSessionManager");
            try {
                MemorySegment facOut = arena.allocate(ValueLayout.ADDRESS);
                int hrFac = (int) roGetFact.invokeExact(clsH, iidStatics, facOut);
                if (hrFac != 0) {
                    LOGGER.debug("GSMTC RoGetActivationFactory failed: 0x{}", Integer.toHexString(hrFac));
                    return;
                }
                statics = facOut.get(ValueLayout.ADDRESS, 0);
            } finally {
                deleteHString(deleteStr, clsH);
            }

            MemorySegment staticsV = statics.reinterpret(8).get(ValueLayout.ADDRESS, 0).reinterpret(10 * 8);
            MemorySegment reqOpOut = arena.allocate(ValueLayout.ADDRESS);
            int hrReq = (int) LINKER.downcallHandle(staticsV.get(ValueLayout.ADDRESS, 6 * 8),
                    FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS))
                    .invokeExact(statics, reqOpOut);
            if (hrReq != 0) return;
            MemorySegment reqOp = reqOpOut.get(ValueLayout.ADDRESS, 0);
            try {
                manager = awaitAsyncObject(arena, reqOp, iidAsyncInfo);
            } finally {
                comRelease(reqOp);
            }
            if (manager.equals(MemorySegment.NULL)) return;

            MemorySegment mgrV = manager.reinterpret(8).get(ValueLayout.ADDRESS, 0).reinterpret(12 * 8);
            MethodHandle getSessionsFn = LINKER.downcallHandle(mgrV.get(ValueLayout.ADDRESS, 7 * 8),
                    FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS));

            while (this.running.get()) {
                pollAndHandleCommands(manager, getSessionsFn, iidAsyncInfo, getRaw, deleteStr);
                Command cmd;
                try {
                    cmd = this.commands.poll(500L, TimeUnit.MILLISECONDS);
                } catch (InterruptedException ignored) {
                    break;
                }
                if (cmd == Command.QUIT) break;
                if (cmd != null) {
                    // Put back at the front so queued commands (e.g. PAUSE before QUIT) keep exact order.
                    this.commands.offerFirst(cmd);
                }
            }
        } catch (Throwable t) {
            if (this.running.get()) {
                LOGGER.debug("Windows GSMTC bridge stopped: {}", t.getMessage());
            }
        } finally {
            comRelease(manager);
            comRelease(statics);
            if (roInitialized && roUninit != null) {
                try {
                    roUninit.invokeExact();
                } catch (Throwable ignored) {
                }
            }
            this.running.set(false);
        }
    }

    private void pollAndHandleCommands(MemorySegment manager, MethodHandle getSessionsFn,
                                       MemorySegment iidAsyncInfo, MethodHandle getRaw, MethodHandle deleteStr) {
        try (Arena tickArena = Arena.ofConfined()) {
            MemorySegment vecOut = tickArena.allocate(ValueLayout.ADDRESS);
            if ((int) getSessionsFn.invokeExact(manager, vecOut) != 0) {
                this.snapshot = MediaSnapshot.EMPTY;
                return;
            }
            MemorySegment vec = vecOut.get(ValueLayout.ADDRESS, 0);
            if (vec.equals(MemorySegment.NULL)) {
                this.snapshot = MediaSnapshot.EMPTY;
                return;
            }
            MemorySegment spotifySession = MemorySegment.NULL;
            try {
                MemorySegment vecV = vec.reinterpret(8).get(ValueLayout.ADDRESS, 0).reinterpret(10 * 8);
                MemorySegment szOut = tickArena.allocate(ValueLayout.JAVA_INT);
                if ((int) LINKER.downcallHandle(vecV.get(ValueLayout.ADDRESS, 7 * 8),
                        FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS))
                        .invokeExact(vec, szOut) != 0) {
                    return;
                }
                int count = szOut.get(ValueLayout.JAVA_INT, 0);
                MethodHandle getAtFn = LINKER.downcallHandle(vecV.get(ValueLayout.ADDRESS, 6 * 8),
                        FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.ADDRESS));
                for (int i = 0; i < count; i++) {
                    MemorySegment sOut = tickArena.allocate(ValueLayout.ADDRESS);
                    if ((int) getAtFn.invokeExact(vec, i, sOut) != 0) continue;
                    MemorySegment s = sOut.get(ValueLayout.ADDRESS, 0);
                    if (s.equals(MemorySegment.NULL)) continue;
                    String appId = readSessionAppId(tickArena, s, getRaw, deleteStr);
                    if (appId.toLowerCase(Locale.ROOT).contains("spotify")) {
                        spotifySession = s;
                        break;
                    }
                    comRelease(s);
                }
            } finally {
                comRelease(vec);
            }

            if (spotifySession.equals(MemorySegment.NULL)) {
                this.snapshot = MediaSnapshot.EMPTY;
                // Drain queued commands so stale clicks don't fire later when Spotify opens.
                while (this.commands.poll() != null) {}
                return;
            }

            try {
                MemorySegment sV = spotifySession.reinterpret(8).get(ValueLayout.ADDRESS, 0).reinterpret(26 * 8);

                // Execute any pending transport commands directly on Spotify's session.
                Command cmd;
                while ((cmd = this.commands.poll()) != null) {
                    if (cmd == Command.QUIT) {
                        this.running.set(false);
                        return;
                    }
                    int slot = switch (cmd) {
                        case PAUSE -> 11;  // TryPauseAsync
                        case NEXT -> 16;   // TrySkipNextAsync
                        case PREV -> 17;   // TrySkipPreviousAsync
                        case TOGGLE -> 20; // TryTogglePlayPauseAsync
                        default -> -1;
                    };
                    if (slot > 0) {
                        MemorySegment cmdOpOut = tickArena.allocate(ValueLayout.ADDRESS);
                        int hrCmd = (int) LINKER.downcallHandle(sV.get(ValueLayout.ADDRESS, slot * 8L),
                                FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS))
                                .invokeExact(spotifySession, cmdOpOut);
                        if (hrCmd == 0) {
                            MemorySegment cmdOp = cmdOpOut.get(ValueLayout.ADDRESS, 0);
                            try {
                                awaitAsyncStatus(tickArena, cmdOp, iidAsyncInfo);
                            } finally {
                                comRelease(cmdOp);
                            }
                        }
                    }
                }

                // 1. Playback status (slot 9: GetPlaybackInfo -> slot 7: get_PlaybackStatus).
                boolean playing = false;
                MemorySegment pbOut = tickArena.allocate(ValueLayout.ADDRESS);
                if ((int) LINKER.downcallHandle(sV.get(ValueLayout.ADDRESS, 9 * 8),
                        FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS))
                        .invokeExact(spotifySession, pbOut) == 0) {
                    MemorySegment pb = pbOut.get(ValueLayout.ADDRESS, 0);
                    try {
                        if (!pb.equals(MemorySegment.NULL)) {
                            MemorySegment pbV = pb.reinterpret(8).get(ValueLayout.ADDRESS, 0).reinterpret(12 * 8);
                            MemorySegment stVal = tickArena.allocate(ValueLayout.JAVA_INT);
                            if ((int) LINKER.downcallHandle(pbV.get(ValueLayout.ADDRESS, 7 * 8),
                                    FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS))
                                    .invokeExact(pb, stVal) == 0) {
                                playing = stVal.get(ValueLayout.JAVA_INT, 0) == PLAYBACK_STATUS_PLAYING;
                            }
                        }
                    } finally {
                        comRelease(pb);
                    }
                }

                // 2. Timeline properties (slot 8: GetTimelineProperties -> slot 7: EndTime, slot 10: Position).
                long posMs = 0L;
                long durMs = 0L;
                MemorySegment tlOut = tickArena.allocate(ValueLayout.ADDRESS);
                if ((int) LINKER.downcallHandle(sV.get(ValueLayout.ADDRESS, 8 * 8),
                        FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS))
                        .invokeExact(spotifySession, tlOut) == 0) {
                    MemorySegment tl = tlOut.get(ValueLayout.ADDRESS, 0);
                    try {
                        if (!tl.equals(MemorySegment.NULL)) {
                            MemorySegment tlV = tl.reinterpret(8).get(ValueLayout.ADDRESS, 0).reinterpret(14 * 8);
                            MemorySegment durVal = tickArena.allocate(ValueLayout.JAVA_LONG);
                            MemorySegment posVal = tickArena.allocate(ValueLayout.JAVA_LONG);
                            if ((int) LINKER.downcallHandle(tlV.get(ValueLayout.ADDRESS, 7 * 8),
                                    FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS))
                                    .invokeExact(tl, durVal) == 0) {
                                durMs = Math.max(0L, durVal.get(ValueLayout.JAVA_LONG, 0) / 10_000L);
                            }
                            if ((int) LINKER.downcallHandle(tlV.get(ValueLayout.ADDRESS, 10 * 8),
                                    FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS))
                                    .invokeExact(tl, posVal) == 0) {
                                posMs = Math.max(0L, posVal.get(ValueLayout.JAVA_LONG, 0) / 10_000L);
                            }
                        }
                    } finally {
                        comRelease(tl);
                    }
                }

                // 3. Media properties (slot 7: TryGetMediaPropertiesAsync -> slot 6: Title, slot 9: Artist).
                String title = "";
                String artist = "";
                MemorySegment mpOpOut = tickArena.allocate(ValueLayout.ADDRESS);
                if ((int) LINKER.downcallHandle(sV.get(ValueLayout.ADDRESS, 7 * 8),
                        FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS))
                        .invokeExact(spotifySession, mpOpOut) == 0) {
                    MemorySegment mpOp = mpOpOut.get(ValueLayout.ADDRESS, 0);
                    MemorySegment mp = MemorySegment.NULL;
                    try {
                        mp = awaitAsyncObject(tickArena, mpOp, iidAsyncInfo);
                    } finally {
                        comRelease(mpOp);
                    }
                    try {
                        if (!mp.equals(MemorySegment.NULL)) {
                            MemorySegment mpV = mp.reinterpret(8).get(ValueLayout.ADDRESS, 0).reinterpret(16 * 8);
                            MemorySegment tH = tickArena.allocate(ValueLayout.ADDRESS);
                            MemorySegment aH = tickArena.allocate(ValueLayout.ADDRESS);
                            if ((int) LINKER.downcallHandle(mpV.get(ValueLayout.ADDRESS, 6 * 8),
                                    FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS))
                                    .invokeExact(mp, tH) == 0) {
                                title = readAndDeleteHString(tickArena, getRaw, deleteStr, tH.get(ValueLayout.ADDRESS, 0));
                            }
                            if ((int) LINKER.downcallHandle(mpV.get(ValueLayout.ADDRESS, 9 * 8),
                                    FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS))
                                    .invokeExact(mp, aH) == 0) {
                                artist = readAndDeleteHString(tickArena, getRaw, deleteStr, aH.get(ValueLayout.ADDRESS, 0));
                            }
                        }
                    } finally {
                        comRelease(mp);
                    }
                }

                this.snapshot = new MediaSnapshot(true, playing, title.trim(), artist.trim(),
                        posMs, durMs, System.currentTimeMillis());
            } finally {
                comRelease(spotifySession);
            }
        } catch (Throwable ignored) {
        }
    }

    private static String readSessionAppId(Arena arena, MemorySegment session,
                                           MethodHandle getRaw, MethodHandle deleteStr) throws Throwable {
        MemorySegment sV = session.reinterpret(8).get(ValueLayout.ADDRESS, 0).reinterpret(10 * 8);
        MemorySegment idOut = arena.allocate(ValueLayout.ADDRESS);
        if ((int) LINKER.downcallHandle(sV.get(ValueLayout.ADDRESS, 6 * 8),
                FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS))
                .invokeExact(session, idOut) != 0) {
            return "";
        }
        return readAndDeleteHString(arena, getRaw, deleteStr, idOut.get(ValueLayout.ADDRESS, 0));
    }

    private boolean awaitAsyncStatus(Arena arena, MemorySegment op, MemorySegment iidAsyncInfo) throws Throwable {
        if (op.equals(MemorySegment.NULL)) return false;
        MemorySegment opV = op.reinterpret(8).get(ValueLayout.ADDRESS, 0).reinterpret(12 * 8);
        MemorySegment infoOut = arena.allocate(ValueLayout.ADDRESS);
        if ((int) LINKER.downcallHandle(opV.get(ValueLayout.ADDRESS, 0),
                FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS))
                .invokeExact(op, iidAsyncInfo, infoOut) != 0) {
            return false;
        }
        MemorySegment info = infoOut.get(ValueLayout.ADDRESS, 0);
        try {
            MemorySegment infoV = info.reinterpret(8).get(ValueLayout.ADDRESS, 0).reinterpret(12 * 8);
            MethodHandle getStatus = LINKER.downcallHandle(infoV.get(ValueLayout.ADDRESS, 7 * 8),
                    FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS));
            MemorySegment stOut = arena.allocate(ValueLayout.JAVA_INT);
            for (int i = 0; i < 150 && this.running.get(); i++) {
                if ((int) getStatus.invokeExact(info, stOut) != 0) return false;
                int st = stOut.get(ValueLayout.JAVA_INT, 0);
                if (st == 1) return true; // Completed
                if (st != 0) return false; // Canceled / Error
                Thread.sleep(5L);
            }
            return false;
        } finally {
            comRelease(info);
        }
    }

    private MemorySegment awaitAsyncObject(Arena arena, MemorySegment op, MemorySegment iidAsyncInfo) throws Throwable {
        if (!awaitAsyncStatus(arena, op, iidAsyncInfo)) {
            return MemorySegment.NULL;
        }
        MemorySegment opV = op.reinterpret(8).get(ValueLayout.ADDRESS, 0).reinterpret(12 * 8);
        MemorySegment resOut = arena.allocate(ValueLayout.ADDRESS);
        int hrRes = (int) LINKER.downcallHandle(opV.get(ValueLayout.ADDRESS, 8 * 8),
                FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS))
                .invokeExact(op, resOut);
        return hrRes == 0 ? resOut.get(ValueLayout.ADDRESS, 0) : MemorySegment.NULL;
    }

    private static MemorySegment makeHString(Arena arena, MethodHandle createStr, String s) throws Throwable {
        byte[] u16 = (s + "\0").getBytes(StandardCharsets.UTF_16LE);
        MemorySegment buf = arena.allocate(u16.length, 2);
        buf.copyFrom(MemorySegment.ofArray(u16));
        MemorySegment out = arena.allocate(ValueLayout.ADDRESS);
        int hr = (int) createStr.invokeExact(buf, s.length(), out);
        return hr == 0 ? out.get(ValueLayout.ADDRESS, 0) : MemorySegment.NULL;
    }

    private static String readAndDeleteHString(Arena arena, MethodHandle getRaw, MethodHandle deleteStr,
                                               MemorySegment hstr) throws Throwable {
        if (hstr == null || hstr.equals(MemorySegment.NULL)) return "";
        try {
            MemorySegment lenOut = arena.allocate(ValueLayout.JAVA_INT);
            MemorySegment ptr = (MemorySegment) getRaw.invokeExact(hstr, lenOut);
            int len = lenOut.get(ValueLayout.JAVA_INT, 0);
            if (len <= 0 || ptr.equals(MemorySegment.NULL)) return "";
            MemorySegment mem = ptr.reinterpret(len * 2L);
            StringBuilder sb = new StringBuilder(len);
            for (int i = 0; i < len; i++) sb.append(mem.get(ValueLayout.JAVA_CHAR, i * 2L));
            return sb.toString();
        } finally {
            deleteHString(deleteStr, hstr);
        }
    }

    private static void deleteHString(MethodHandle deleteStr, MemorySegment hstr) {
        if (hstr == null || hstr.equals(MemorySegment.NULL)) return;
        try {
            int ignored = (int) deleteStr.invokeExact(hstr);
        } catch (Throwable ignored) {
        }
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
