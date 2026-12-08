package ttv.migami.jeg.gametest;

import net.fabricmc.loader.api.entrypoint.PreLaunchEntrypoint;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.PrintStream;
import java.lang.management.ManagementFactory;
import java.lang.management.ThreadInfo;
import java.time.Duration;
import java.util.concurrent.TimeUnit;

public final class GameTestWatchdog implements PreLaunchEntrypoint {
    private static final Logger LOGGER = LoggerFactory.getLogger("jeg-gametest-watchdog");
    private static final long DEFAULT_STALL_SECONDS = 360;
    private static final long STALL_NANOS = seconds("stallSeconds", DEFAULT_STALL_SECONDS);
    private static final long CLASS_NANOS = seconds("classSeconds", 1500);
    private static final long STARTUP_NANOS = Math.max(STALL_NANOS, TimeUnit.SECONDS.toNanos(DEFAULT_STALL_SECONDS));
    private static final Object LOCK = new Object();

    private static String testClass;
    private static String step;
    private static String phase;
    private static long classStarted;
    private static long lastProgress;
    private static long stallWindow;
    private static long ticks;

    @Override
    public void onPreLaunch() {
        if (System.getProperty("fabric.client.gametest") == null) {
            return;
        }
        synchronized (LOCK) {
            step = "client startup";
            lastProgress = System.nanoTime();
            stallWindow = STARTUP_NANOS;
            PrintStream output = System.err;
            Thread.ofPlatform().daemon().name("JEG game test watchdog").start(() -> watch(output));
        }
    }

    public static void startClass(String name) {
        synchronized (LOCK) {
            testClass = name;
            step = "test setup";
            phase = null;
            classStarted = System.nanoTime();
            lastProgress = classStarted;
            stallWindow = STALL_NANOS;
            ticks = 0;
        }
        LOGGER.info("START {}", name);
    }

    public static void completeClass() {
        String name;
        long tickCount;
        long elapsed;
        synchronized (LOCK) {
            name = testClass;
            tickCount = ticks;
            elapsed = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - classStarted);
            testClass = null;
            step = "between tests";
            lastProgress = System.nanoTime();
        }
        LOGGER.info("COMPLETE {} ({} ticks, {} ms)", name, tickCount, elapsed);
    }

    public static void step(String description) {
        synchronized (LOCK) {
            step = description;
            lastProgress = System.nanoTime();
        }
    }

    public static void tickCompleted() {
        synchronized (LOCK) {
            ticks++;
            lastProgress = System.nanoTime();
        }
    }

    public static void withStallTimeout(String description, Duration timeout, Runnable action) {
        long previousWindow;
        String previousPhase;
        synchronized (LOCK) {
            previousWindow = stallWindow;
            previousPhase = phase;
            stallWindow = Math.max(stallWindow, timeout.toNanos());
            phase = description;
            step("started phase");
        }
        try {
            action.run();
        } finally {
            synchronized (LOCK) {
                stallWindow = previousWindow;
                phase = previousPhase;
                step("completed phase " + description);
            }
        }
    }

    private static void watch(PrintStream output) {
        try {
            while (true) {
                Thread.sleep(1000);
                String failure;
                synchronized (LOCK) {
                    long now = System.nanoTime();
                    boolean classExpired = testClass != null && now - classStarted >= CLASS_NANOS;
                    if (!classExpired && now - lastProgress < stallWindow) {
                        continue;
                    }
                    String reason = classExpired ? "whole-class cap exceeded"
                            : "no progress for " + TimeUnit.NANOSECONDS.toSeconds(now - lastProgress) + " s";
                    failure = "STALLED " + (testClass == null ? "game test runner" : testClass)
                            + " (" + reason + "); last step: " + (phase == null ? "" : phase + " / ")
                            + step + "; completed ticks: " + ticks;
                }
                fail(output, failure);
            }
        } catch (InterruptedException finished) {
            Thread.currentThread().interrupt();
        }
    }

    private static void fail(PrintStream output, String failure) {
        try {
            output.println(failure);
            output.println("JEG game test watchdog thread dump:");
            for (ThreadInfo thread : ManagementFactory.getThreadMXBean().dumpAllThreads(true, true)) {
                output.printf("\"%s\" #%d %s%n", thread.getThreadName(), thread.getThreadId(), thread.getThreadState());
                if (thread.getLockInfo() != null) {
                    output.printf("    waiting on %s (owner: %s)%n", thread.getLockInfo(), thread.getLockOwnerName());
                }
                for (StackTraceElement frame : thread.getStackTrace()) {
                    output.println("    at " + frame);
                }
            }
            output.flush();
        } finally {
            Runtime.getRuntime().halt(124);
        }
    }

    private static long seconds(String name, long fallback) {
        long value = Long.parseLong(System.getProperty("jeg.gametest." + name, Long.toString(fallback)));
        if (value <= 0) {
            throw new IllegalArgumentException("jeg.gametest." + name + " must be positive");
        }
        return TimeUnit.SECONDS.toNanos(value);
    }
}
