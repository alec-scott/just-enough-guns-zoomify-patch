import java.io.File;
import java.io.IOException;
import java.io.PrintStream;
import java.io.RandomAccessFile;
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
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Records one process tree's audio (Windows WASAPI process loopback, as JEG's SpotifyWasapiCapture) to a 48 kHz
 * stereo 16-bit WAV, exactly what that process sends to the output device.
 *
 * java --enable-native-access=ALL-UNNAMED ProcRecorder.java <command-line match> <out.wav> <max seconds> [stop file]
 *
 * Waits for a java process whose command line contains the match, records it until the max time, the stop file
 * appears or the process ends, and prints each second's RMS (dBFS) of left and right with the wall-clock time.
 */
public final class ProcRecorder {
    static final Linker LINKER = Linker.nativeLinker();
    static final ValueLayout.OfShort SHORT_LE = ValueLayout.JAVA_SHORT.withOrder(ByteOrder.LITTLE_ENDIAN);
    static final int RATE = 48_000;
    static final int CH = 2;
    static final AtomicReference<CompletableFuture<Object[]>> PENDING = new AtomicReference<>();
    static MemorySegment IID_UNKNOWN, IID_AGILE, IID_COMPLETION, HANDLER;

    public static void main(String[] args) throws Throwable {
        String match = args[0];
        File out = new File(args[1]);
        long maxSeconds = Long.parseLong(args[2]);
        File stop = args.length > 3 ? new File(args[3]) : null;
        PrintStream log = System.out;

        long pid = -1;
        log.println("waiting for a java process matching: " + match);
        if (match.startsWith("pid:")) {
            pid = Long.parseLong(match.substring(4));
        }
        while (pid < 0) {
            pid = ProcessHandle.allProcesses()
                    .filter(p -> match.startsWith("exe:")
                            ? p.info().command().map(c -> c.toLowerCase(Locale.ROOT).endsWith(match.substring(4))).orElse(false)
                            : p.info().commandLine().map(c -> c.contains(match)).orElse(false)
                                    && p.info().command().map(c -> c.toLowerCase(Locale.ROOT).contains("java")).orElse(false))
                    .mapToLong(ProcessHandle::pid).findFirst().orElse(-1L);
            if (pid < 0) Thread.sleep(2000);
            if (stop != null && stop.exists()) return;
        }
        log.println("recording pid " + pid);
        setupHandler();

        try (Arena arena = Arena.ofConfined(); RandomAccessFile wav = new RandomAccessFile(out, "rw")) {
            wav.setLength(0);
            wav.write(new byte[44]);
            SymbolLookup ole32 = SymbolLookup.libraryLookup("ole32.dll", arena);
            SymbolLookup mmdevapi = SymbolLookup.libraryLookup("mmdevapi.dll", arena);
            MethodHandle coInit = LINKER.downcallHandle(ole32.find("CoInitializeEx").orElseThrow(),
                    FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.JAVA_INT));
            int ignoredInit = (int) coInit.invokeExact(MemorySegment.NULL, 0);

            MemorySegment iidAudioClient = guid(arena, 0x1CB9AD4C, 0xDBFA, 0x4C32, 0xB1, 0x78, 0xC2, 0xF5, 0x68, 0xA7, 0x03, 0xB2);
            MemorySegment iidCaptureClient = guid(arena, 0xC8ADBD64, 0xE71E, 0x48A0, 0xA4, 0xDE, 0x18, 0x5C, 0x39, 0x5C, 0xD3, 0x17);
            MemorySegment act = arena.allocate(16, 4);
            act.set(ValueLayout.JAVA_INT, 0, 1);
            act.set(ValueLayout.JAVA_INT, 4, (int) pid);
            act.set(ValueLayout.JAVA_INT, 8, 0);
            MemorySegment pv = arena.allocate(24, 8);
            pv.set(ValueLayout.JAVA_SHORT, 0, (short) 65);
            pv.set(ValueLayout.JAVA_INT, 8, 12);
            pv.set(ValueLayout.ADDRESS, 16, act);
            byte[] dev = "VAD\\Process_Loopback\0".getBytes(StandardCharsets.UTF_16LE);
            MemorySegment devPath = arena.allocate(dev.length, 2);
            devPath.copyFrom(MemorySegment.ofArray(dev));
            MethodHandle activate = LINKER.downcallHandle(mmdevapi.find("ActivateAudioInterfaceAsync").orElseThrow(),
                    FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS,
                            ValueLayout.ADDRESS, ValueLayout.ADDRESS));
            CompletableFuture<Object[]> fut = new CompletableFuture<>();
            PENDING.set(fut);
            MemorySegment opOut = arena.allocate(ValueLayout.ADDRESS);
            int hr = (int) activate.invokeExact(devPath, iidAudioClient, pv, HANDLER, opOut);
            if (hr != 0) throw new IllegalStateException("ActivateAudioInterfaceAsync 0x" + Integer.toHexString(hr));
            Object[] res = fut.get(10, TimeUnit.SECONDS);
            if ((int) res[0] != 0) throw new IllegalStateException("activation 0x" + Integer.toHexString((int) res[0]));
            MemorySegment client = (MemorySegment) res[1];

            MemorySegment vt = client.reinterpret(8).get(ValueLayout.ADDRESS, 0).reinterpret(160);
            MemorySegment wfx = arena.allocate(18, 2);
            wfx.set(ValueLayout.JAVA_SHORT, 0, (short) 1);
            wfx.set(ValueLayout.JAVA_SHORT, 2, (short) CH);
            wfx.set(ValueLayout.JAVA_INT, 4, RATE);
            wfx.set(ValueLayout.JAVA_INT, 8, RATE * CH * 2);
            wfx.set(ValueLayout.JAVA_SHORT, 12, (short) (CH * 2));
            wfx.set(ValueLayout.JAVA_SHORT, 14, (short) 16);
            MethodHandle init = LINKER.downcallHandle(vt.get(ValueLayout.ADDRESS, 3 * 8), FunctionDescriptor.of(ValueLayout.JAVA_INT,
                    ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG,
                    ValueLayout.ADDRESS, ValueLayout.ADDRESS));
            hr = (int) init.invokeExact(client, 0, 0x00020000 | 0x80000000 | 0x08000000, 2_000_000L, 0L, wfx, MemorySegment.NULL);
            if (hr != 0) throw new IllegalStateException("Initialize 0x" + Integer.toHexString(hr));
            MemorySegment capOut = arena.allocate(ValueLayout.ADDRESS);
            MethodHandle getService = LINKER.downcallHandle(vt.get(ValueLayout.ADDRESS, 14 * 8),
                    FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS));
            hr = (int) getService.invokeExact(client, iidCaptureClient, capOut);
            if (hr != 0) throw new IllegalStateException("GetService 0x" + Integer.toHexString(hr));
            MemorySegment cap = capOut.get(ValueLayout.ADDRESS, 0);
            MemorySegment cvt = cap.reinterpret(8).get(ValueLayout.ADDRESS, 0).reinterpret(64);
            MethodHandle start = LINKER.downcallHandle(vt.get(ValueLayout.ADDRESS, 10 * 8), FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS));
            MethodHandle nextPacket = LINKER.downcallHandle(cvt.get(ValueLayout.ADDRESS, 5 * 8),
                    FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS));
            MethodHandle getBuffer = LINKER.downcallHandle(cvt.get(ValueLayout.ADDRESS, 3 * 8), FunctionDescriptor.of(ValueLayout.JAVA_INT,
                    ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS));
            MethodHandle releaseBuffer = LINKER.downcallHandle(cvt.get(ValueLayout.ADDRESS, 4 * 8),
                    FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.JAVA_INT));
            hr = (int) start.invokeExact(client);
            if (hr != 0) throw new IllegalStateException("Start 0x" + Integer.toHexString(hr));
            long t0 = System.currentTimeMillis();
            log.println("started " + t0);

            MemorySegment nFrames = arena.allocate(ValueLayout.JAVA_INT);
            MemorySegment data = arena.allocate(ValueLayout.ADDRESS);
            MemorySegment read = arena.allocate(ValueLayout.JAVA_INT);
            MemorySegment flags = arena.allocate(ValueLayout.JAVA_INT);
            long written = 0;
            double sl = 0, sr = 0;
            long secFrames = 0;
            // Silence the process doesn't send still advances real time: pad with zeros so the file stays on the clock.
            long startNanos = System.nanoTime();
            while (true) {
                if ((System.currentTimeMillis() - t0) / 1000 >= maxSeconds) break;
                if (stop != null && stop.exists()) break;
                if (!ProcessHandle.of(pid).map(ProcessHandle::isAlive).orElse(false)) break;
                boolean got = false;
                while (true) {
                    int h = (int) nextPacket.invokeExact(cap, nFrames);
                    if (h != 0 || nFrames.get(ValueLayout.JAVA_INT, 0) <= 0) break;
                    h = (int) getBuffer.invokeExact(cap, data, read, flags, MemorySegment.NULL, MemorySegment.NULL);
                    if (h != 0) break;
                    int n = read.get(ValueLayout.JAVA_INT, 0);
                    boolean silent = (flags.get(ValueLayout.JAVA_INT, 0) & 2) != 0;
                    byte[] buf = new byte[n * 4];
                    if (!silent && n > 0) {
                        MemorySegment raw = data.get(ValueLayout.ADDRESS, 0).reinterpret((long) n * 4);
                        MemorySegment.ofArray(buf).copyFrom(raw);
                        for (int i = 0; i < n; i++) {
                            double l = raw.get(SHORT_LE, i * 4L) / 32768.0, r = raw.get(SHORT_LE, i * 4L + 2) / 32768.0;
                            sl += l * l;
                            sr += r * r;
                        }
                    }
                    wav.write(buf);
                    written += n;
                    secFrames += n;
                    got = true;
                    int ignoredRel = (int) releaseBuffer.invokeExact(cap, n);
                    if (secFrames >= RATE) {
                        log.printf(Locale.ROOT, "%d %.1f %.1f%n", System.currentTimeMillis(),
                                10 * Math.log10(sl / secFrames + 1e-12), 10 * Math.log10(sr / secFrames + 1e-12));
                        log.flush();
                        sl = sr = 0;
                        secFrames = 0;
                    }
                }
                if (!got) {
                    long expected = (System.nanoTime() - startNanos) * RATE / 1_000_000_000L;
                    long behind = expected - written - RATE / 10;
                    if (behind > 0) {
                        wav.write(new byte[(int) behind * 4]);
                        written += behind;
                    }
                    Thread.sleep(10);
                }
            }
            long bytes = written * 4;
            wav.seek(0);
            wav.write(header(bytes));
            log.println("done " + written / (double) RATE + " s, start " + t0);
        }
    }

    static byte[] header(long dataBytes) {
        java.nio.ByteBuffer b = java.nio.ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN);
        b.put("RIFF".getBytes()).putInt((int) (36 + dataBytes)).put("WAVE".getBytes()).put("fmt ".getBytes()).putInt(16)
                .putShort((short) 1).putShort((short) CH).putInt(RATE).putInt(RATE * CH * 2).putShort((short) (CH * 2))
                .putShort((short) 16).put("data".getBytes()).putInt((int) dataBytes);
        return b.array();
    }

    static void setupHandler() throws ReflectiveOperationException {
        Arena g = Arena.global();
        IID_UNKNOWN = guid(g, 0x00000000, 0x0000, 0x0000, 0xC0, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x46);
        IID_AGILE = guid(g, 0x94EA2B94, 0xE9CC, 0x49E0, 0xC0, 0xFF, 0xEE, 0x64, 0xCA, 0x8F, 0x5B, 0x90);
        IID_COMPLETION = guid(g, 0x41D949AB, 0x9862, 0x444A, 0x80, 0xF6, 0xC2, 0x61, 0x33, 0x4D, 0xA5, 0xEB);
        MethodHandles.Lookup lk = MethodHandles.lookup();
        MemorySegment qi = LINKER.upcallStub(lk.findStatic(ProcRecorder.class, "qi",
                        MethodType.methodType(int.class, MemorySegment.class, MemorySegment.class, MemorySegment.class)),
                FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS), g);
        MemorySegment add = LINKER.upcallStub(lk.findStatic(ProcRecorder.class, "addRef", MethodType.methodType(int.class, MemorySegment.class)),
                FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS), g);
        MemorySegment rel = LINKER.upcallStub(lk.findStatic(ProcRecorder.class, "release", MethodType.methodType(int.class, MemorySegment.class)),
                FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS), g);
        MemorySegment done = LINKER.upcallStub(lk.findStatic(ProcRecorder.class, "completed",
                        MethodType.methodType(int.class, MemorySegment.class, MemorySegment.class)),
                FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS), g);
        MemorySegment vtbl = g.allocate(32, 8);
        vtbl.set(ValueLayout.ADDRESS, 0, qi);
        vtbl.set(ValueLayout.ADDRESS, 8, add);
        vtbl.set(ValueLayout.ADDRESS, 16, rel);
        vtbl.set(ValueLayout.ADDRESS, 24, done);
        HANDLER = g.allocate(8, 8);
        HANDLER.set(ValueLayout.ADDRESS, 0, vtbl);
    }

    static MemorySegment guid(Arena a, int d1, int d2, int d3, int... b) {
        MemorySegment s = a.allocate(16, 4);
        s.set(ValueLayout.JAVA_INT, 0, d1);
        s.set(ValueLayout.JAVA_SHORT, 4, (short) d2);
        s.set(ValueLayout.JAVA_SHORT, 6, (short) d3);
        for (int i = 0; i < 8; i++) s.set(ValueLayout.JAVA_BYTE, 8 + i, (byte) b[i]);
        return s;
    }

    static boolean same(MemorySegment a, MemorySegment b) {
        return a.get(ValueLayout.JAVA_LONG, 0) == b.get(ValueLayout.JAVA_LONG, 0) && a.get(ValueLayout.JAVA_LONG, 8) == b.get(ValueLayout.JAVA_LONG, 8);
    }

    static int qi(MemorySegment self, MemorySegment riid, MemorySegment ppv) {
        MemorySegment id = riid.reinterpret(16);
        MemorySegment out = ppv.reinterpret(8);
        if (same(id, IID_UNKNOWN) || same(id, IID_AGILE) || same(id, IID_COMPLETION)) {
            out.set(ValueLayout.ADDRESS, 0, self);
            return 0;
        }
        out.set(ValueLayout.ADDRESS, 0, MemorySegment.NULL);
        return 0x80004002;
    }

    static int addRef(MemorySegment self) { return 2; }

    static int release(MemorySegment self) { return 1; }

    static int completed(MemorySegment self, MemorySegment op) {
        try {
            MemorySegment vt = op.reinterpret(8).get(ValueLayout.ADDRESS, 0).reinterpret(64);
            MethodHandle getRes = LINKER.downcallHandle(vt.get(ValueLayout.ADDRESS, 3 * 8),
                    FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS));
            try (Arena t = Arena.ofConfined()) {
                MemorySegment hrOut = t.allocate(ValueLayout.JAVA_INT);
                MemorySegment unk = t.allocate(ValueLayout.ADDRESS);
                int call = (int) getRes.invokeExact(op, hrOut, unk);
                PENDING.get().complete(new Object[]{call == 0 ? hrOut.get(ValueLayout.JAVA_INT, 0) : call, unk.get(ValueLayout.ADDRESS, 0)});
            }
        } catch (Throwable e) {
            PENDING.get().complete(new Object[]{-1, MemorySegment.NULL});
        }
        return 0;
    }
}
