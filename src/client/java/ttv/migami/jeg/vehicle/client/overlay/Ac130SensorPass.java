package ttv.migami.jeg.vehicle.client.overlay;

import com.mojang.blaze3d.buffers.GpuBuffer;
import com.mojang.blaze3d.buffers.Std140Builder;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.shaders.UniformType;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.FilterMode;
import com.mojang.blaze3d.textures.GpuTexture;
import it.unimi.dsi.fastutil.ints.Int2LongOpenHashMap;
import java.util.Arrays;
import java.util.OptionalInt;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.MappableRingBuffer;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import org.joml.FrustumIntersection;
import org.joml.Matrix4f;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import ttv.migami.jeg.Reference;
import ttv.migami.jeg.client.compat.ShaderPacks;

/**
 * The AC-130 sensor's TV/thermal image. Thermal marks at most {@link #LIMIT} mobs; the shader keeps occlusion per pixel
 * against scene depth. Only when more mobs are in view than slots does the CPU rank them, mobs a cached line-of-sight
 * check found visible first (nearest first), so mobs hidden behind terrain cannot crowd out a visible one. A failure backs off and retries; reloads, world
 * changes, a new main target and Iris toggles reset it; GPU memory is released after the sensor has been idle a while.
 */
public final class Ac130SensorPass {
    public enum Status { READY, LIMITED, OFFLINE }

    static final int LIMIT = 48;
    /** Line-of-sight checks per frame (up to two rays each); the rest keep their cached answer. */
    static final int CHECKS_PER_FRAME = 24;
    private static final int RECHECK_TICKS = 5;
    private static final int FORGET_TICKS = 100;
    private static final int IDLE_RELEASE_TICKS = 600;
    private static final long FIRST_RETRY_NANOS = 1_000_000_000L;
    private static final long MAX_RETRY_NANOS = 30_000_000_000L;
    private static final int VISIBLE = 0, UNKNOWN = 1, HIDDEN = 2;
    private static final Logger LOG = LoggerFactory.getLogger("jeg/Ac130Sensor");
    private static final RenderPipeline PIPELINE = RenderPipeline.builder(RenderPipelines.POST_PROCESSING_SNIPPET)
            .withLocation(Reference.id("pipeline/ac130_sensor"))
            .withVertexShader("core/screenquad")
            .withFragmentShader(Reference.id("post/ac130_sensor"))
            .withSampler("InSampler")
            .withSampler("SceneDepthSampler")
            .withUniform("SensorInfo", UniformType.UNIFORM_BUFFER)
            .build();

    private static TextureTarget scene;
    private static MappableRingBuffer buffer;
    private static GpuTexture mainColor;
    private static boolean depthReady;
    private static final Failure PASS = new Failure("Sensor pass");
    private static final Failure DEPTH = new Failure("Thermal depth mask");
    private static ClientLevel level;
    private static Boolean shaderPack;
    private static int idleTicks;

    private static final Int2LongOpenHashMap SIGHT = new Int2LongOpenHashMap();
    private static LivingEntity[] candidates = new LivingEntity[64];
    private static long[] order = new long[64];
    private static final float[] CHOSEN = new float[LIMIT * 5];
    private static int lastChecks, lastCandidates, lastVisibleChosen, nextCheck;
    private static boolean lastRanked;
    private static int allocations, releases, resets;

    private Ac130SensorPass() {}

    /** A part of the pass that failed: off until its retry time, then tried again, the wait doubling each time. */
    private static final class Failure {
        private final String what;
        private int count;
        private long retryAt;

        Failure(String what) {
            this.what = what;
        }

        boolean blocked() {
            return this.count > 0 && System.nanoTime() < this.retryAt;
        }

        void fail(RuntimeException e) {
            long wait = Math.min(MAX_RETRY_NANOS, FIRST_RETRY_NANOS << Math.min(this.count, 5));
            this.count++;
            this.retryAt = System.nanoTime() + wait;
            if (this.count == 1) LOG.warn("{} failed; retrying in {} s", this.what, wait / 1_000_000_000L, e);
            else LOG.warn("{} failed again ({}x); retrying in {} s: {}", this.what, this.count, wait / 1_000_000_000L, e.toString());
        }

        void succeed() {
            if (this.count > 0) LOG.info("{} recovered after {} failure(s)", this.what, this.count);
            this.count = 0;
        }

        void clear() {
            this.count = 0;
        }
    }

    /** What the sensor can show now in this mode: the HUD names a degraded or missing image. */
    public static Status status(Ac130Sensor.Mode mode) {
        if (mode == Ac130Sensor.Mode.NORMAL) return Status.READY;
        if (PASS.count > 0) return Status.OFFLINE;
        if (mode == Ac130Sensor.Mode.THERMAL && DEPTH.count > 0) return Status.LIMITED;
        return Status.READY;
    }

    /** Resource reload: shaders and targets may be new, so start clean and try again at once. */
    public static void reset() {
        release();
        PASS.clear();
        DEPTH.clear();
        SIGHT.clear();
        nextCheck = 0;
        Arrays.fill(candidates, null);
        resets++;
    }

    /** Frees the GPU copy and the uniform ring (world exit, idle, reset); both come back on the next sensor frame. */
    private static void release() {
        if (scene != null) {
            scene.destroyBuffers();
            scene = null;
            releases++;
        }
        if (buffer != null) {
            buffer.close();
            buffer = null;
        }
        mainColor = null;
        depthReady = false;
    }

    /** Per client tick: drops state from another world and frees memory after a spell with the sensor unused. */
    public static void tick(Minecraft mc, boolean inUse) {
        if (mc.level != level) {
            level = mc.level;
            reset();
        }
        if (inUse) {
            idleTicks = 0;
        } else if (scene != null && ++idleTicks >= IDLE_RELEASE_TICKS) {
            release();
        }
        if (level != null && !SIGHT.isEmpty() && level.getGameTime() % 20 == 0) {
            long now = level.getGameTime();
            SIGHT.int2LongEntrySet().removeIf(e -> now - (e.getLongValue() >> 2) > FORGET_TICKS);
        }
    }

    static void disconnect() {
        level = null;
        shaderPack = null;
        reset();
    }

    private static void watchShaderPack() {
        boolean inUse = ShaderPacks.inUse();
        if (shaderPack != null && shaderPack != inUse) reset();
        shaderPack = inUse;
    }

    private static void prepare(RenderTarget main) {
        if (scene != null && (mainColor != main.getColorTexture() || scene.width != main.width || scene.height != main.height)) {
            // The main target was rebuilt (resize, fullscreen, a shader pack): its copy follows.
            scene.destroyBuffers();
            scene = null;
            releases++;
        }
        if (scene == null) {
            scene = new TextureTarget("AC130 sensor", main.width, main.height, true);
            mainColor = main.getColorTexture();
            depthReady = false;
            allocations++;
        }
        if (buffer == null) {
            buffer = new MappableRingBuffer(() -> "AC130 sensor", GpuBuffer.USAGE_UNIFORM | GpuBuffer.USAGE_MAP_WRITE,
                    80 + LIMIT * 32);
        }
    }

    public static void keepDepth() {
        depthReady = false;
        var mc = Minecraft.getInstance();
        if (Ac130Sensor.mode(mc) != Ac130Sensor.Mode.THERMAL) return;
        watchShaderPack();
        if (PASS.blocked() || DEPTH.blocked()) return;
        var main = mc.getMainRenderTarget();
        try {
            if (main.getDepthTexture() == null) throw new IllegalStateException("Missing scene depth");
            prepare(main);
            RenderSystem.getDevice().createCommandEncoder().copyTextureToTexture(main.getDepthTexture(),
                    scene.getDepthTexture(), 0, 0, 0, 0, 0, main.width, main.height);
            depthReady = true;
            DEPTH.succeed();
        } catch (RuntimeException e) {
            DEPTH.fail(e);
        }
    }

    public static void run() {
        var mc = Minecraft.getInstance();
        var mode = Ac130Sensor.mode(mc);
        if (mode == Ac130Sensor.Mode.NORMAL || mc.level == null) return;
        watchShaderPack();
        if (PASS.blocked()) return;
        try {
            draw(mc, mode == Ac130Sensor.Mode.THERMAL);
            PASS.succeed();
        } catch (RuntimeException e) {
            PASS.fail(e);
            // Rebuild everything on the retry, in case a stale target caused it.
            release();
        } finally {
            depthReady = false;
        }
    }

    private static void draw(Minecraft mc, boolean thermal) {
        var main = mc.getMainRenderTarget();
        if (main.getColorTexture() == null) throw new IllegalStateException("Missing scene color");
        prepare(main);
        var camera = mc.gameRenderer.getMainCamera();
        var matrix = new Matrix4f();
        camera.getViewRotationProjectionMatrix(matrix);
        int count = thermal && depthReady ? choose(mc, camera.position(), new FrustumIntersection(matrix)) : 0;
        var encoder = RenderSystem.getDevice().createCommandEncoder();
        encoder.copyTextureToTexture(main.getColorTexture(), scene.getColorTexture(), 0, 0, 0, 0, 0, main.width, main.height);
        try (var view = encoder.mapBuffer(buffer.currentBuffer(), false, true)) {
            var builder = Std140Builder.intoBuffer(view.data());
            for (int i = 0; i < count; i++) {
                int at = 5 * i;
                builder.putVec4(CHOSEN[at], CHOSEN[at + 1], CHOSEN[at + 2], CHOSEN[at + 3]);
                builder.putVec4(CHOSEN[at + 4], 0, 0, 0);
            }
            for (int i = count; i < LIMIT; i++) {
                builder.putVec4(0, 0, 0, 0);
                builder.putVec4(0, 0, 0, 0);
            }
            builder.putMat4f(matrix.invert());
            builder.putVec4(thermal ? 1 : 0, count, mc.level.getGameTime() % 1024, Ac130Sensor.zoomView(mc) ? 1 : 0);
        }
        try (var pass = encoder.createRenderPass(() -> "AC130 sensor", main.getColorTextureView(), OptionalInt.empty())) {
            pass.setPipeline(PIPELINE);
            pass.setUniform("SensorInfo", buffer.currentBuffer());
            var sampler = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST);
            pass.bindTexture("InSampler", scene.getColorTextureView(), sampler);
            pass.bindTexture("SceneDepthSampler", scene.getDepthTextureView(), sampler);
            pass.draw(0, 3);
        }
        buffer.rotate();
    }

    /**
     * Fills the thermal slots: mobs in view, ranked seen, not yet checked, then hidden, nearest first in each rank. Line of
     * sight is cached a few ticks per mob, and only {@link #CHECKS_PER_FRAME} stale ones are re-checked each frame,
     * rotating through distance order to bound the number of rays. Returns the number filled, positions camera-relative.
     */
    static int choose(Minecraft mc, Vec3 eye, FrustumIntersection frustum) {
        float partial = mc.getDeltaTracker().getGameTimeDeltaPartialTick(false);
        long now = mc.level.getGameTime();
        int n = 0;
        for (var entity : mc.level.entitiesForRendering()) {
            if (!(entity instanceof LivingEntity living) || living == mc.player || !living.isAlive()
                    || living.isInvisibleTo(mc.player) || living.getVehicle() == mc.player.getVehicle()) continue;
            Vec3 p = living.getPosition(partial);
            float x = (float) (p.x - eye.x), y = (float) (p.y - eye.y), z = (float) (p.z - eye.z);
            float r = living.getBbWidth() * 0.6F, h = living.getBbHeight();
            if (!frustum.testAab(x - r, y, z - r, x + r, y + h, z + r)) continue;
            if (n == candidates.length) {
                candidates = Arrays.copyOf(candidates, n * 2);
                order = Arrays.copyOf(order, n * 2);
            }
            candidates[n] = living;
            float distance = x * x + y * y + z * z;
            order[n] = (long) Float.floatToIntBits(distance) << 32 | n;
            n++;
        }
        if (n <= LIMIT) {
            // Every mob in view fits: the shader's depth test alone keeps hidden ones dark, so skip ranking entirely.
            for (int i = 0; i < n; i++) put(i, candidates[i], eye, partial);
            Arrays.fill(candidates, 0, n, null);
            lastChecks = 0;
            lastCandidates = n;
            lastVisibleChosen = 0;
            lastRanked = false;
            return n;
        }
        Arrays.sort(order, 0, n);
        int checks = 0;
        // Continue where the budget ran out so even a distant mob in a dense crowd gets checked.
        for (int i = 0; i < n && checks < CHECKS_PER_FRAME; i++) {
            if (nextCheck >= n) nextCheck = 0;
            LivingEntity living = candidates[(int) order[nextCheck++]];
            long cached = SIGHT.getOrDefault(living.getId(), -1L);
            if (cached >= 0 && now - (cached >> 2) < RECHECK_TICKS) continue;
            boolean seen = lineOfSight(mc, eye, living, partial);
            SIGHT.put(living.getId(), now << 2 | (seen ? VISIBLE : HIDDEN));
            checks++;
        }
        int count = 0;
        int visibleChosen = 0;
        for (int rank = VISIBLE; rank <= HIDDEN && count < LIMIT; rank++) {
            for (int i = 0; i < n && count < LIMIT; i++) {
                LivingEntity living = candidates[(int) order[i]];
                long cached = SIGHT.getOrDefault(living.getId(), -1L);
                int sight = cached < 0 || now - (cached >> 2) > FORGET_TICKS ? UNKNOWN : (int) (cached & 3);
                if (sight != rank) continue;
                put(count++, living, eye, partial);
                if (rank == VISIBLE) visibleChosen++;
            }
        }
        Arrays.fill(candidates, 0, n, null);
        lastChecks = checks;
        lastCandidates = n;
        lastVisibleChosen = visibleChosen;
        lastRanked = true;
        return count;
    }

    private static void put(int slot, LivingEntity living, Vec3 eye, float partial) {
        Vec3 p = living.getPosition(partial);
        float h = living.getBbHeight();
        int at = 5 * slot;
        CHOSEN[at] = (float) (p.x - eye.x);
        CHOSEN[at + 1] = (float) (p.y - eye.y) + h * 0.5F;
        CHOSEN[at + 2] = (float) (p.z - eye.z);
        CHOSEN[at + 3] = living.getBbWidth() * 0.6F;
        CHOSEN[at + 4] = h * 0.5F;
    }

    /** A clear line from the eye to the mob's middle or top (terrain and solid blocks only). */
    private static boolean lineOfSight(Minecraft mc, Vec3 eye, LivingEntity living, float partial) {
        Vec3 p = living.getPosition(partial);
        double h = living.getBbHeight();
        return clear(mc, eye, p.add(0, h * 0.5D, 0)) || clear(mc, eye, p.add(0, h * 0.95D, 0));
    }

    private static boolean clear(Minecraft mc, Vec3 eye, Vec3 target) {
        var hit = mc.level.clip(new ClipContext(eye, target, ClipContext.Block.VISUAL, ClipContext.Fluid.NONE, CollisionContext.empty()));
        return hit.getType() == HitResult.Type.MISS || hit.getLocation().distanceToSqr(target) < 0.25D;
    }

    /**
     * For tests and benchmarks, last thermal frame: mobs in view, slots filled with seen mobs, sight checks spent, whether
     * it had to rank (more mobs than slots), and the cached sight entries.
     */
    public static int[] lastSelection() {
        return new int[]{lastCandidates, lastVisibleChosen, lastChecks, lastRanked ? 1 : 0, SIGHT.size()};
    }

    /** For tests: whether GPU memory is held, and the allocation, release and reset counts since launch. */
    public static int[] lifetime() {
        return new int[]{scene != null || buffer != null ? 1 : 0, allocations, releases, resets};
    }
}
