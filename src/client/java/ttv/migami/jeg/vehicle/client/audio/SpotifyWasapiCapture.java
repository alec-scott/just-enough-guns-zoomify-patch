package ttv.migami.jeg.vehicle.client.audio;

import io.github.jaredmdobson.concentus.OpusApplication;
import io.github.jaredmdobson.concentus.OpusEncoder;
import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import javax.annotation.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Pure Java 25 FFM ({@code java.lang.foreign}) Windows WASAPI Process Loopback capture for {@code Spotify.exe}.
 * <p>
 * Safety guarantees:
 * <ul>
 *     <li>The COM {@code IActivateAudioInterfaceCompletionHandler} object, vtable, upcall stubs, and static IIDs live
 *     in {@link Arena#global()} (initialized once for the JVM lifetime), so even if Windows completes an activation
 *     after a timeout, the callback executes in valid memory and immediately {@code Release()}s the late interface —
 *     preventing any use-after-free crash.</li>
 *     <li>All COM interfaces ({@code IAudioCaptureClient}, {@code IAudioClient}, {@code IActivateAudioInterfaceAsyncOperation})
 *     and {@code CoUninitialize()} are cleaned up in a single guaranteed {@code finally} block on every exit path.</li>
 * </ul>
 */
public final class SpotifyWasapiCapture implements AutoCloseable {
    private static final Logger LOGGER = LoggerFactory.getLogger("jeg-spotify-capture");
    public static final int SAMPLE_RATE = 48_000;
    public static final int CHANNELS = 2;
    public static final int FRAME_SAMPLES = 960; // 20 ms at 48 kHz
    private static final int MAX_QUEUED_FRAMES = 16;
    private static final int SILENCE_HOLD_FRAMES = 20; // 400 ms tail before pausing frame emission on silence
    private static final int AUDCLNT_BUFFERFLAGS_SILENT = 0x2;
    private static final int AUDCLNT_STREAMFLAGS_LOOPBACK = 0x00020000;
    private static final int AUDCLNT_STREAMFLAGS_AUTOCONVERTPCM = 0x80000000;
    private static final int AUDCLNT_STREAMFLAGS_SRC_DEFAULT_QUALITY = 0x08000000;
    private static final int COINIT_MULTITHREADED = 0x0;
    private static final int VT_BLOB = 65;

    private static final Linker LINKER = Linker.nativeLinker();
    private static final ValueLayout.OfShort SHORT_LE = ValueLayout.JAVA_SHORT.withOrder(ByteOrder.LITTLE_ENDIAN);

    private record ActivationResult(int hr, MemorySegment audioClient) {}

    /**
     * Process-lifetime COM completion handler allocated in {@link Arena#global()} so native callbacks from Windows
     * WASAPI can never jump into freed memory even after a timeout.
     */
    private static final class GlobalCallback {
        static final MemorySegment IID_UNKNOWN;
        static final MemorySegment IID_AGILE;
        static final MemorySegment IID_COMPLETION;
        static final MemorySegment HANDLER_OBJ;

        static {
            Arena global = Arena.global();
            IID_UNKNOWN = guid(global, 0x00000000, 0x0000, 0x0000, 0xC0, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x46);
            IID_AGILE = guid(global, 0x94EA2B94, 0xE9CC, 0x49E0, 0xC0, 0xFF, 0xEE, 0x64, 0xCA, 0x8F, 0x5B, 0x90);
            IID_COMPLETION = guid(global, 0x41D949AB, 0x9862, 0x444A, 0x80, 0xF6, 0xC2, 0x61, 0x33, 0x4D, 0xA5, 0xEB);
            try {
                MethodHandles.Lookup lk = MethodHandles.lookup();
                MemorySegment stubQi = LINKER.upcallStub(
                        lk.findStatic(SpotifyWasapiCapture.class, "comQueryInterface",
                                MethodType.methodType(int.class, MemorySegment.class, MemorySegment.class, MemorySegment.class)),
                        FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS), global);
                MemorySegment stubAddRef = LINKER.upcallStub(
                        lk.findStatic(SpotifyWasapiCapture.class, "comAddRef", MethodType.methodType(int.class, MemorySegment.class)),
                        FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS), global);
                MemorySegment stubRelease = LINKER.upcallStub(
                        lk.findStatic(SpotifyWasapiCapture.class, "comRelease", MethodType.methodType(int.class, MemorySegment.class)),
                        FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS), global);
                MemorySegment stubDone = LINKER.upcallStub(
                        lk.findStatic(SpotifyWasapiCapture.class, "comActivateCompleted",
                                MethodType.methodType(int.class, MemorySegment.class, MemorySegment.class)),
                        FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS), global);
                MemorySegment vtbl = global.allocate(32, 8);
                vtbl.set(ValueLayout.ADDRESS, 0, stubQi);
                vtbl.set(ValueLayout.ADDRESS, 8, stubAddRef);
                vtbl.set(ValueLayout.ADDRESS, 16, stubRelease);
                vtbl.set(ValueLayout.ADDRESS, 24, stubDone);
                MemorySegment obj = global.allocate(8, 8);
                obj.set(ValueLayout.ADDRESS, 0, vtbl);
                HANDLER_OBJ = obj;
            } catch (ReflectiveOperationException e) {
                throw new ExceptionInInitializerError(e);
            }
        }
    }

    private static final Object ACTIVATE_LOCK = new Object();
    private static final AtomicReference<CompletableFuture<ActivationResult>> PENDING_ACTIVATION = new AtomicReference<>();

    private final AtomicBoolean running = new AtomicBoolean(true);
    private final ConcurrentLinkedQueue<byte[]> opusQueue = new ConcurrentLinkedQueue<>();
    private final Thread worker;

    private volatile float signalRms;
    private volatile boolean audioFlowing;
    private volatile long capturedFrames;
    @Nullable
    private volatile String failureReason;

    private SpotifyWasapiCapture(long rootPid) {
        this.worker = new Thread(() -> runCaptureLoop(rootPid), "jeg-spotify-wasapi");
        this.worker.setDaemon(true);
        this.worker.start();
    }

    public static boolean isWindows() {
        return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
    }

    /** Finds the root {@code Spotify.exe} process ID (the top of Spotify's process tree), or -1 if not running. */
    public static long findSpotifyRootPid() {
        if (!isWindows()) return -1L;
        List<ProcessHandle> spots = ProcessHandle.allProcesses()
                .filter(p -> p.info().command()
                        .map(cmd -> {
                            String lower = cmd.toLowerCase(Locale.ROOT);
                            return lower.endsWith("\\spotify.exe") || lower.equals("spotify.exe");
                        })
                        .orElse(false))
                .toList();
        if (spots.isEmpty()) return -1L;
        Set<Long> pidSet = new HashSet<>();
        Map<Long, Integer> childCounts = new HashMap<>();
        for (ProcessHandle p : spots) {
            pidSet.add(p.pid());
        }
        for (ProcessHandle p : spots) {
            p.parent().map(ProcessHandle::pid).ifPresent(parent -> {
                if (pidSet.contains(parent)) {
                    childCounts.merge(parent, 1, Integer::sum);
                }
            });
        }
        long bestPid = -1L;
        int bestScore = -1;
        for (ProcessHandle p : spots) {
            long parent = p.parent().map(ProcessHandle::pid).orElse(-1L);
            boolean isRoot = !pidSet.contains(parent);
            int score = (isRoot ? 1000 : 0) + childCounts.getOrDefault(p.pid(), 0);
            if (score > bestScore) {
                bestScore = score;
                bestPid = p.pid();
            }
        }
        return bestPid;
    }

    /** Starts capturing {@code Spotify.exe}. Returns null if unsupported or Spotify is not open. */
    @Nullable
    public static SpotifyWasapiCapture tryStart(@Nullable java.util.function.Consumer<String> errorOut) {
        if (!isWindows()) {
            if (errorOut != null) errorOut.accept("Spotify App streaming requires Windows 10/11");
            return null;
        }
        long pid = findSpotifyRootPid();
        if (pid < 0L) {
            if (errorOut != null) errorOut.accept("Open Spotify on your PC first");
            return null;
        }
        return new SpotifyWasapiCapture(pid);
    }

    /** Drains up to {@code maxCount} encoded 20 ms Opus frames ready for upload. */
    public List<byte[]> drainOpusFrames(int maxCount) {
        if (this.opusQueue.isEmpty()) return List.of();
        List<byte[]> batch = new ArrayList<>(Math.min(maxCount, 6));
        while (batch.size() < maxCount) {
            byte[] frame = this.opusQueue.poll();
            if (frame == null) break;
            batch.add(frame);
        }
        return batch;
    }

    public boolean isRunning() {
        return this.running.get() && this.failureReason == null;
    }

    public boolean isAudioFlowing() {
        return this.audioFlowing;
    }

    public float signalRms() {
        return this.signalRms;
    }

    public long capturedFrames() {
        return this.capturedFrames;
    }

    @Nullable
    public String failureReason() {
        return this.failureReason;
    }

    /** Signals capture to stop immediately without blocking the calling thread. */
    public void requestStop() {
        this.running.set(false);
        this.worker.interrupt();
        this.opusQueue.clear();
        this.signalRms = 0.0F;
        this.audioFlowing = false;
    }

    /** Stops capture and waits for the worker thread to release COM handles (call off the game main thread). */
    @Override
    public void close() {
        requestStop();
        try {
            this.worker.join(800L);
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        }
        this.opusQueue.clear();
    }

    private void runCaptureLoop(long rootPid) {
        OpusEncoder encoder;
        try {
            encoder = new OpusEncoder(SAMPLE_RATE, CHANNELS, OpusApplication.OPUS_APPLICATION_AUDIO);
            encoder.setBitrate(64_000);
        } catch (Exception e) {
            this.failureReason = "Opus encoder error";
            this.running.set(false);
            LOGGER.warn("Failed creating OpusEncoder for Spotify capture", e);
            return;
        }

        boolean comInitialized = false;
        MethodHandle coUninit = null;
        MethodHandle stopFn = null;
        MemorySegment asyncOpPtr = MemorySegment.NULL;
        MemorySegment audioClient = MemorySegment.NULL;
        MemorySegment captureClient = MemorySegment.NULL;
        boolean started = false;

        try (Arena arena = Arena.ofConfined()) {
            SymbolLookup ole32 = SymbolLookup.libraryLookup("ole32.dll", arena);
            SymbolLookup mmdevapi = SymbolLookup.libraryLookup("mmdevapi.dll", arena);

            MethodHandle coInit = LINKER.downcallHandle(
                    ole32.find("CoInitializeEx").orElseThrow(),
                    FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.JAVA_INT));
            coUninit = LINKER.downcallHandle(
                    ole32.find("CoUninitialize").orElseThrow(),
                    FunctionDescriptor.ofVoid());
            int hrInit = (int) coInit.invokeExact(MemorySegment.NULL, COINIT_MULTITHREADED);
            if (hrInit == 0 || hrInit == 1) {
                comInitialized = true;
            }

            MemorySegment iidAudioClient = guid(arena, 0x1CB9AD4C, 0xDBFA, 0x4C32, 0xB1, 0x78, 0xC2, 0xF5, 0x68, 0xA7, 0x03, 0xB2);
            MemorySegment iidCaptureClient = guid(arena, 0xC8ADBD64, 0xE71E, 0x48A0, 0xA4, 0xDE, 0x18, 0x5C, 0x39, 0x5C, 0xD3, 0x17);

            // AUDIOCLIENT_ACTIVATION_PARAMS: ActivationType=1 (PROCESS_LOOPBACK), TargetProcessId, Mode=0 (INCLUDE_TREE).
            MemorySegment actParams = arena.allocate(16, 4);
            actParams.set(ValueLayout.JAVA_INT, 0, 1);
            actParams.set(ValueLayout.JAVA_INT, 4, (int) rootPid);
            actParams.set(ValueLayout.JAVA_INT, 8, 0);

            // PROPVARIANT on x64: vt=VT_BLOB(65) @0, blob.cbSize=12 @8, blob.pBlobData @16.
            MemorySegment propVar = arena.allocate(24, 8);
            propVar.set(ValueLayout.JAVA_SHORT, 0, (short) VT_BLOB);
            propVar.set(ValueLayout.JAVA_INT, 8, 12);
            propVar.set(ValueLayout.ADDRESS, 16, actParams);

            byte[] devUtf16 = "VAD\\Process_Loopback\0".getBytes(StandardCharsets.UTF_16LE);
            MemorySegment devPath = arena.allocate(devUtf16.length, 2);
            devPath.copyFrom(MemorySegment.ofArray(devUtf16));

            MethodHandle activateAsync = LINKER.downcallHandle(
                    mmdevapi.find("ActivateAudioInterfaceAsync").orElseThrow(),
                    FunctionDescriptor.of(ValueLayout.JAVA_INT,
                            ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS,
                            ValueLayout.ADDRESS, ValueLayout.ADDRESS));

            CompletableFuture<ActivationResult> future = new CompletableFuture<>();
            synchronized (ACTIVATE_LOCK) {
                PENDING_ACTIVATION.set(future);
                MemorySegment asyncOpOut = arena.allocate(ValueLayout.ADDRESS);
                int hrAct = (int) activateAsync.invokeExact(devPath, iidAudioClient, propVar, GlobalCallback.HANDLER_OBJ, asyncOpOut);
                asyncOpPtr = asyncOpOut.get(ValueLayout.ADDRESS, 0);
                if (hrAct != 0) {
                    PENDING_ACTIVATION.compareAndSet(future, null);
                    this.failureReason = "WASAPI loopback unsupported (requires Win10 21H2+/Win11)";
                    LOGGER.warn("ActivateAudioInterfaceAsync failed: 0x{}", Integer.toHexString(hrAct));
                    return;
                }
                ActivationResult res;
                try {
                    res = future.get(5L, TimeUnit.SECONDS);
                } catch (TimeoutException te) {
                    // Cancel future so if Windows completes late in GlobalCallback, it releases the late pointer safely.
                    future.cancel(false);
                    PENDING_ACTIVATION.compareAndSet(future, null);
                    this.failureReason = "Audio activation timed out";
                    return;
                } catch (InterruptedException ie) {
                    future.cancel(false);
                    PENDING_ACTIVATION.compareAndSet(future, null);
                    Thread.currentThread().interrupt();
                    return;
                } finally {
                    PENDING_ACTIVATION.compareAndSet(future, null);
                }
                if (res.hr() != 0 || res.audioClient().equals(MemorySegment.NULL)) {
                    this.failureReason = "Could not attach to Spotify audio";
                    LOGGER.warn("WASAPI process loopback activateResult=0x{}", Integer.toHexString(res.hr()));
                    return;
                }
                audioClient = res.audioClient();
            }

            if (!this.running.get()) {
                return;
            }

            MemorySegment clientVtbl = audioClient.reinterpret(8).get(ValueLayout.ADDRESS, 0).reinterpret(160);
            MemorySegment wfx = arena.allocate(18, 2);
            wfx.set(ValueLayout.JAVA_SHORT, 0, (short) 1);
            wfx.set(ValueLayout.JAVA_SHORT, 2, (short) CHANNELS);
            wfx.set(ValueLayout.JAVA_INT, 4, SAMPLE_RATE);
            wfx.set(ValueLayout.JAVA_INT, 8, SAMPLE_RATE * CHANNELS * 2);
            wfx.set(ValueLayout.JAVA_SHORT, 12, (short) (CHANNELS * 2));
            wfx.set(ValueLayout.JAVA_SHORT, 14, (short) 16);
            wfx.set(ValueLayout.JAVA_SHORT, 16, (short) 0);

            int streamFlags = AUDCLNT_STREAMFLAGS_LOOPBACK | AUDCLNT_STREAMFLAGS_AUTOCONVERTPCM | AUDCLNT_STREAMFLAGS_SRC_DEFAULT_QUALITY;
            MethodHandle initFn = LINKER.downcallHandle(clientVtbl.get(ValueLayout.ADDRESS, 3 * 8),
                    FunctionDescriptor.of(ValueLayout.JAVA_INT,
                            ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT,
                            ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG, ValueLayout.ADDRESS, ValueLayout.ADDRESS));
            int hrInitClient = (int) initFn.invokeExact(audioClient, 0, streamFlags, 400_000L, 0L, wfx, MemorySegment.NULL);
            if (hrInitClient != 0) {
                this.failureReason = "WASAPI init failed (0x" + Integer.toHexString(hrInitClient) + ")";
                LOGGER.warn("IAudioClient::Initialize failed: 0x{}", Integer.toHexString(hrInitClient));
                return;
            }

            MemorySegment capOut = arena.allocate(ValueLayout.ADDRESS);
            MethodHandle getServiceFn = LINKER.downcallHandle(clientVtbl.get(ValueLayout.ADDRESS, 14 * 8),
                    FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS));
            int hrSvc = (int) getServiceFn.invokeExact(audioClient, iidCaptureClient, capOut);
            if (hrSvc != 0) {
                this.failureReason = "WASAPI capture client failed";
                return;
            }
            captureClient = capOut.get(ValueLayout.ADDRESS, 0);
            MemorySegment capVtbl = captureClient.reinterpret(8).get(ValueLayout.ADDRESS, 0).reinterpret(64);

            MethodHandle startFn = LINKER.downcallHandle(clientVtbl.get(ValueLayout.ADDRESS, 10 * 8),
                    FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS));
            stopFn = LINKER.downcallHandle(clientVtbl.get(ValueLayout.ADDRESS, 11 * 8),
                    FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS));
            MethodHandle getNextPacketFn = LINKER.downcallHandle(capVtbl.get(ValueLayout.ADDRESS, 5 * 8),
                    FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS));
            MethodHandle getBufferFn = LINKER.downcallHandle(capVtbl.get(ValueLayout.ADDRESS, 3 * 8),
                    FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS,
                            ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS));
            MethodHandle releaseBufferFn = LINKER.downcallHandle(capVtbl.get(ValueLayout.ADDRESS, 4 * 8),
                    FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.JAVA_INT));

            int hrStart = (int) startFn.invokeExact(audioClient);
            if (hrStart != 0) {
                this.failureReason = "WASAPI start failed";
                return;
            }
            started = true;
            LOGGER.info("Attached Windows WASAPI process loopback to Spotify.exe (root PID {})", rootPid);

            MemorySegment packetFramesOut = arena.allocate(ValueLayout.JAVA_INT);
            MemorySegment dataPtrOut = arena.allocate(ValueLayout.ADDRESS);
            MemorySegment framesReadOut = arena.allocate(ValueLayout.JAVA_INT);
            MemorySegment flagsOut = arena.allocate(ValueLayout.JAVA_INT);

            short[] accumPcm = new short[FRAME_SAMPLES * CHANNELS];
            int accumFrames = 0;
            byte[] opusOut = new byte[1024];
            int silentRun = SILENCE_HOLD_FRAMES;
            long lastAliveCheck = System.nanoTime();

            while (this.running.get()) {
                long now = System.nanoTime();
                if (now - lastAliveCheck > 2_000_000_000L) {
                    lastAliveCheck = now;
                    boolean alive = ProcessHandle.of(rootPid).map(ProcessHandle::isAlive).orElse(false);
                    if (!alive) {
                        this.failureReason = "Spotify closed";
                        break;
                    }
                }

                boolean gotData = false;
                while (this.running.get()) {
                    int hrNext = (int) getNextPacketFn.invokeExact(captureClient, packetFramesOut);
                    if (hrNext != 0) {
                        this.failureReason = "Spotify audio stream lost";
                        this.running.set(false);
                        break;
                    }
                    int nextFrames = packetFramesOut.get(ValueLayout.JAVA_INT, 0);
                    if (nextFrames <= 0) break;

                    int hrBuf = (int) getBufferFn.invokeExact(
                            captureClient, dataPtrOut, framesReadOut, flagsOut, MemorySegment.NULL, MemorySegment.NULL);
                    if (hrBuf != 0) {
                        break;
                    }
                    int numFrames = framesReadOut.get(ValueLayout.JAVA_INT, 0);
                    int flags = flagsOut.get(ValueLayout.JAVA_INT, 0);
                    boolean silentFlag = (flags & AUDCLNT_BUFFERFLAGS_SILENT) != 0;

                    if (numFrames > 0) {
                        gotData = true;
                        MemorySegment rawBytes = silentFlag
                                ? MemorySegment.NULL
                                : dataPtrOut.get(ValueLayout.ADDRESS, 0).reinterpret((long) numFrames * CHANNELS * 2L);
                        int srcFrame = 0;
                        while (srcFrame < numFrames) {
                            int copy = Math.min(FRAME_SAMPLES - accumFrames, numFrames - srcFrame);
                            if (silentFlag) {
                                int base = accumFrames * CHANNELS;
                                int end = (accumFrames + copy) * CHANNELS;
                                for (int k = base; k < end; k++) accumPcm[k] = 0;
                            } else {
                                for (int f = 0; f < copy; f++) {
                                    long off = (long) (srcFrame + f) * 4L;
                                    int dst = (accumFrames + f) * 2;
                                    accumPcm[dst] = rawBytes.get(SHORT_LE, off);
                                    accumPcm[dst + 1] = rawBytes.get(SHORT_LE, off + 2L);
                                }
                            }
                            accumFrames += copy;
                            srcFrame += copy;
                            if (accumFrames == FRAME_SAMPLES) {
                                accumFrames = 0;
                                double sumSq = 0.0D;
                                for (int s = 0; s < accumPcm.length; s++) {
                                    float v = accumPcm[s] / 32768.0F;
                                    sumSq += v * v;
                                }
                                float rms = (float) Math.sqrt(sumSq / accumPcm.length);
                                this.signalRms = rms;
                                if (rms > 0.0006F) {
                                    silentRun = 0;
                                    this.audioFlowing = true;
                                } else {
                                    silentRun = Math.min(SILENCE_HOLD_FRAMES + 1, silentRun + 1);
                                    if (silentRun > SILENCE_HOLD_FRAMES) {
                                        this.audioFlowing = false;
                                    }
                                }
                                if (silentRun <= SILENCE_HOLD_FRAMES) {
                                    int encodedBytes = encoder.encode(accumPcm, 0, FRAME_SAMPLES, opusOut, 0, opusOut.length);
                                    if (encodedBytes > 0) {
                                        byte[] packet = new byte[encodedBytes];
                                        System.arraycopy(opusOut, 0, packet, 0, encodedBytes);
                                        while (this.opusQueue.size() >= MAX_QUEUED_FRAMES) {
                                            this.opusQueue.poll();
                                        }
                                        this.opusQueue.add(packet);
                                        this.capturedFrames++;
                                    }
                                }
                            }
                        }
                    }
                    int ignoredRel = (int) releaseBufferFn.invokeExact(captureClient, numFrames);
                }

                if (!gotData) {
                    this.signalRms *= 0.72F;
                    if (this.signalRms < 0.001F) {
                        this.signalRms = 0.0F;
                        this.audioFlowing = false;
                    }
                    try {
                        Thread.sleep(10L);
                    } catch (InterruptedException ignored) {
                        break;
                    }
                }
            }
        } catch (Throwable t) {
            if (this.running.get()) {
                this.failureReason = "Audio capture error: " + (t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage());
                LOGGER.warn("Spotify WASAPI capture stopped with error", t);
            }
        } finally {
            // Always stop and release every COM interface on every exit path (no leaks).
            try {
                if (started && stopFn != null && !audioClient.equals(MemorySegment.NULL)) {
                    int ignoredStop = (int) stopFn.invokeExact(audioClient);
                }
            } catch (Throwable ignored) {
            }
            comReleasePtr(captureClient);
            comReleasePtr(audioClient);
            comReleasePtr(asyncOpPtr);
            if (comInitialized && coUninit != null) {
                try {
                    coUninit.invokeExact();
                } catch (Throwable ignored) {
                }
            }
            this.running.set(false);
            this.audioFlowing = false;
            this.signalRms = 0.0F;
        }
    }

    private static void comReleasePtr(MemorySegment ptr) {
        if (ptr == null || ptr.equals(MemorySegment.NULL)) return;
        try {
            MemorySegment vtbl = ptr.reinterpret(8).get(ValueLayout.ADDRESS, 0).reinterpret(24);
            MethodHandle rel = LINKER.downcallHandle(vtbl.get(ValueLayout.ADDRESS, 2 * 8),
                    FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS));
            int ignored = (int) rel.invokeExact(ptr);
        } catch (Throwable ignored) {
        }
    }

    private static MemorySegment guid(Arena arena, int d1, int d2, int d3, int... b) {
        MemorySegment s = arena.allocate(16, 4);
        s.set(ValueLayout.JAVA_INT, 0, d1);
        s.set(ValueLayout.JAVA_SHORT, 4, (short) d2);
        s.set(ValueLayout.JAVA_SHORT, 6, (short) d3);
        for (int i = 0; i < 8; i++) {
            s.set(ValueLayout.JAVA_BYTE, 8 + i, (byte) b[i]);
        }
        return s;
    }

    private static boolean guidEquals(MemorySegment a, MemorySegment b) {
        return a.get(ValueLayout.JAVA_LONG, 0) == b.get(ValueLayout.JAVA_LONG, 0)
                && a.get(ValueLayout.JAVA_LONG, 8) == b.get(ValueLayout.JAVA_LONG, 8);
    }

    // ---- Global COM upcall targets for IActivateAudioInterfaceCompletionHandler ----

    @SuppressWarnings("unused")
    private static int comQueryInterface(MemorySegment self, MemorySegment riid, MemorySegment ppv) {
        MemorySegment id = riid.reinterpret(16);
        MemorySegment out = ppv.reinterpret(8);
        if (guidEquals(id, GlobalCallback.IID_UNKNOWN)
                || guidEquals(id, GlobalCallback.IID_AGILE)
                || guidEquals(id, GlobalCallback.IID_COMPLETION)) {
            out.set(ValueLayout.ADDRESS, 0, self);
            return 0; // S_OK
        }
        out.set(ValueLayout.ADDRESS, 0, MemorySegment.NULL);
        return 0x80004002; // E_NOINTERFACE
    }

    @SuppressWarnings("unused")
    private static int comAddRef(MemorySegment self) {
        return 2;
    }

    @SuppressWarnings("unused")
    private static int comRelease(MemorySegment self) {
        return 1;
    }

    @SuppressWarnings("unused")
    private static int comActivateCompleted(MemorySegment self, MemorySegment opPtr) {
        MemorySegment lateClient = MemorySegment.NULL;
        try {
            MemorySegment op = opPtr.reinterpret(8);
            MemorySegment vtbl = op.get(ValueLayout.ADDRESS, 0).reinterpret(64);
            MethodHandle getRes = LINKER.downcallHandle(vtbl.get(ValueLayout.ADDRESS, 3 * 8),
                    FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS));
            int hrFinal;
            try (Arena tmp = Arena.ofConfined()) {
                MemorySegment hrOut = tmp.allocate(ValueLayout.JAVA_INT);
                MemorySegment unkOut = tmp.allocate(ValueLayout.ADDRESS);
                int hrCall = (int) getRes.invokeExact(opPtr, hrOut, unkOut);
                int hrAct = hrOut.get(ValueLayout.JAVA_INT, 0);
                hrFinal = hrCall == 0 ? hrAct : hrCall;
                lateClient = unkOut.get(ValueLayout.ADDRESS, 0);
            }
            CompletableFuture<ActivationResult> pending = PENDING_ACTIVATION.get();
            if (pending == null || !pending.complete(new ActivationResult(hrFinal, lateClient))) {
                // Caller already timed out or cancelled: release the late IAudioClient immediately to avoid leaking.
                comReleasePtr(lateClient);
            }
        } catch (Throwable t) {
            comReleasePtr(lateClient);
            LOGGER.warn("WASAPI ActivateCompleted callback error", t);
            CompletableFuture<ActivationResult> pending = PENDING_ACTIVATION.get();
            if (pending != null) {
                pending.complete(new ActivationResult(-1, MemorySegment.NULL));
            }
        }
        return 0;
    }
}
