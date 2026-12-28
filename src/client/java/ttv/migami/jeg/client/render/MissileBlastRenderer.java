package ttv.migami.jeg.client.render;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Iterator;
import java.util.List;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.BlockParticleOption;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import ttv.migami.jeg.Reference;
import ttv.migami.jeg.client.GunCameraSwayHandler;
import ttv.migami.jeg.network.MissileBlastPayload;

/**
 * Missile and rocket detonations drawn on the client, scaled to the warhead:
 * <ul>
 *     <li>a blinding flash with a lens streak, a flash of the whole screen for anyone close and facing it, and firelight
 *     thrown across the ground;</li>
 *     <li>a fireball that billows out and cools from white through orange to soot, then rises into a rolling mushroom cap
 *     on a column of smoke;</li>
 *     <li>a shockwave: the air it compresses bends the light and condenses white, racing out as a sharp-edged sphere
 *     (BlastDistortion), raising a wall of dust behind it along the ground. When it reaches the camera the view is jolted
 *     and the boom is heard, so a far blast is seen before it is heard;</li>
 *     <li>burning debris arcing out on smoke trails, sparks and thrown earth.</li>
 * </ul>
 */
public final class MissileBlastRenderer {
    static final Identifier PUFF_TEXTURE = Reference.id("dynamic/blast_puff");
    private static final Identifier SOFT_TEXTURE = Reference.id("dynamic/blast_soft");
    private static final int FULL_BRIGHT = 0x00F000F0;
    /** A medium anti-ground missile (power 4.5) is the reference size. */
    private static final float REFERENCE_POWER = 4.5F;
    /** A blast's shake and boom are measured against this power. */
    private static final float BIGGEST_POWER = 9.0F;
    /** The view shake stops growing here, however big the warhead; nothing else about a blast is capped. */
    private static final float MAX_SHAKE = 1.3F;
    private static final int FLASH_TICKS = 6;
    /** How long the drawn shock shells (off in play, /jegblast shells on) are shown. */
    private static final int SHOCK_TICKS = 12;
    /** Small visual delay between detonation and the visible air compression ring (audio/jolt keep t=0). */
    private static final float SHOCK_VISUAL_DELAY_TICKS = 2.0F;
    private static final int RING_TICKS = SHOCK_TICKS + 8;
    /** 343 m/s in blocks per tick. */
    private static final double SOUND_SPEED = 17.15D;
    /**
     * What the shock front slows to: a little under the speed of sound (the user, 2026-12-02: "more accurate but slightly less
     * fast than real life"), so the boom at 150 blocks comes about 0.47 s after the flash rather than 0.44 s.
     */
    private static final double SHOCK_SPEED = SOUND_SPEED * 0.8D;
    /** How far past that steady speed the front runs in its supersonic start, as a share of the blast's shock reach. */
    private static final double SHOCK_HEAD_START = 0.45D;
    /** How quickly the supersonic start dies away, in ticks. */
    private static final double SHOCK_EASE_TICKS = 2.0D;
    /** How far the biggest blast's shock is felt; smaller ones by the square root of their size. */
    private static final double SHAKE_RANGE = 140.0D;
    private static final int TRAIL_TICKS = 36;
    /** Smoke puffs laid along each tick of a burning scrap's flight. */
    private static final int TRAIL_STEPS = 3;
    /** How strongly smoke and dust are lit from above and shadowed underneath; fire glows a little from below. */
    private static final float SMOKE_GRADIENT = 0.32F;
    private static final float DUST_GRADIENT = 0.36F;
    private static final float FIRE_GRADIENT = -0.14F;
    /** Sprite cell size: large enough to stay soft when a puff fills the view. */
    private static final int SPRITE_CELL = 128;
    /** The shock shell is a table of unit directions built once: rings of elevation, segments of azimuth (see Blast.shellGrid). */
    private static final int SHELL_RINGS = 12;
    private static final int SHELL_SEGMENTS = 32;
    private static final int SHELL_GRID = (SHELL_RINGS + 1) * (SHELL_SEGMENTS + 1);
    /** A full sphere (a blast in the air) and a dome standing just below the ground (a blast on it). */
    private static final float[] SHELL_FULL = shellTable(-Math.PI / 2.0D);
    private static final float[] SHELL_DOME = shellTable(-0.1D);
    /** Scratch for the shell being drawn: view-relative positions and alphas. Render thread only; nothing is allocated per frame. */
    private static final float[] SHELL_POS = new float[SHELL_GRID * 3];
    private static final float[] SHELL_ALPHA = new float[SHELL_GRID];
    /** How bright the veil of air is where the front passes over the camera. */
    private static final float PASS_GLOW = 0.9F;
    private static final List<Blast> BLASTS = new ArrayList<>();
    private static final List<SmokeScreen> SCREENS = new ArrayList<>();
    private static final List<Plume> PLUMES = new ArrayList<>();
    private static final List<Wisp> WISPS = new ArrayList<>();
    /** At most this many plume puffs in the air; the oldest give way. */
    private static final int MAX_PLUMES = 6000;
    private static final Vec3 PLUME_WIND = new Vec3(0.011D, 0.0D, 0.005D);
    private static int smokeScreensStarted;
    private static boolean texturesReady;
    private static int blastsStarted;
    private static int shocksFelt;
    private static int shockRimsDrawn;
    private static int shockBandsDrawn;
    private static float screenFlash;
    private static long screenFlashNanos;
    /** Play-tests only (/jegblast hold): blasts stop ageing at this tick and draw at it exactly; -1 (always in play) lets them run. */
    public static int holdAge = -1;
    /**
     * The drawn shock shells (a bright rim and a dark band): off, the shock is shown by bending the view instead
     * (BlastDistortion), which the user found far more real (2026-12-02: the rim looked cartoonish). /jegblast shells on
     * shows them again for comparison.
     */
    public static boolean drawShockShells = false;
    /** The view bend at the front, in radians at full strength (scaled by the warhead and the front's spread). */
    private static final float SHOCK_BEND = 0.022F;
    /** How thick the condensation mist at the front is at full strength (BlastDistortion). */
    private static final float MIST = 1.4F;
    /** The least blast power that shows the condensation mist (medium missiles show the bend only). */
    static final float MIST_MIN_POWER = 8.0F;
    /** Play-tests only (/jegblast distort <x>): scales the bend and the mist, 1 in play. */
    public static float distortionStrength = 1.0F;

    private MissileBlastRenderer() {}

    public static void add(MissileBlastPayload payload) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) {
            return;
        }
        ensureTextures(mc);
        // Seeded from the blast itself, so every player sees the same shape.
        long seed = blastSeed(payload);
        Blast blast = new Blast(payload, seed, Impact.of(mc, payload, seed));
        blast.findGround(mc);
        blast.throwDebris(mc);
        BLASTS.add(blast);
        blastsStarted++;
        flashScreen(mc, blast);
    }

    /** How many blasts have been drawn since the game started, for checks. */
    public static int blastsStarted() {
        return blastsStarted;
    }

    /**
     * Play-tests only (/jegblast last): how the most powerful live blast arrived and the shape worked out for it (the
     * strongest, so an AGM-65G's small secondary blasts that land after it don't hide it).
     */
    public static String describeNewest() {
        if (BLASTS.isEmpty()) {
            return "no blast";
        }
        Blast blast = BLASTS.get(BLASTS.size() - 1);
        for (Blast other : BLASTS) {
            if (other.power > blast.power) {
                blast = other;
            }
        }
        Impact impact = blast.impact;
        return String.format(java.util.Locale.ROOT,
                "power %.1f radius %.1f airBlast %b blasts %d shockScale %.2f shockRadius %.1f kind %d speed %.2f travel %s normal %s obliquity %.2f push %.2f",
                blast.power, blast.radius, blast.airBlast, BLASTS.size(), blast.shockScale, blast.shockRadius, impact.kind(), impact.speed(), impact.travel(),
                impact.normal(), impact.obliquity(), impact.pushAmp());
    }

    /** Checks only: every live blast as "power/airBlast/kind", oldest first. */
    public static String describeAll() {
        StringBuilder out = new StringBuilder();
        for (Blast blast : BLASTS) {
            out.append(String.format(java.util.Locale.ROOT, "%.1f/%b/%d ", blast.power, blast.airBlast, blast.impact.kind()));
        }
        return out.toString().trim();
    }

    /** How many frames drew a fallback shock rim, for checks (only with drawShockShells on). */
    public static int shockRimsDrawn() {
        return shockRimsDrawn;
    }

    /** How many frames drew a fallback shock band, for checks (only with drawShockShells on). */
    public static int shockBandsDrawn() {
        return shockBandsDrawn;
    }

    /** How many blasts' shockwaves have reached the camera since the game started, for checks. */
    public static int shocksFelt() {
        return shocksFelt;
    }

    /** A smoke screen going up (a vehicle's smoke dischargers, a smoke grenade or shell). */
    public static void addSmokeScreen(ttv.migami.jeg.network.SmokeScreenPayload payload) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) {
            return;
        }
        ensureTextures(mc);
        SCREENS.add(new SmokeScreen(mc, payload.position(), payload.radius(), payload.ticks(), mc.level.getRandom().nextLong()));
        smokeScreensStarted++;
    }

    /** How many smoke screens have been drawn since the game started, for checks. */
    public static int smokeScreensStarted() {
        return smokeScreensStarted;
    }

    /** How many smoke screens are in the air now, for checks. */
    public static int smokeScreensShown() {
        return SCREENS.size();
    }

    /**
     * The shock fronts the screen-space distortion bends the view with (BlastDistortion), newest first: per front 12 floats,
     * the sphere's centre relative to the camera (the ground point under a ground blast), its radius, the compressed layer's
     * thickness, the bend's strength in radians, 1 for a dome on the ground (0 in the air), the ground's height relative to
     * the camera, then the condensation mist's strength, its brightness (daylight), a noise seed and 0, then the front's
     * shape (Impact.shape): the push direction and strength and the two lobes, each a direction and an amplitude, already
     * faded for how far the front has spread. Same clock as the boom and jolt (shockFront). Returns how many were written.
     */
    public static int collectShockFronts(float[] out, int max, Vec3 camera, float partialTick) {
        Minecraft mc = Minecraft.getInstance();
        if (holdAge >= 0) {
            partialTick = 0.0F;
        }
        int count = 0;
        for (int i = BLASTS.size() - 1; i >= 0; i--) {
            Blast blast = BLASTS.get(i);
            if (!blast.airBlast) {
                // Small and ordinary blasts have no expanding air blast at all (MissileBlastPayload.showsAirBlast).
                continue;
            }
            float t = blast.age + partialTick - SHOCK_VISUAL_DELAY_TICKS;
            if (t <= 0.0F) {
                continue;
            }
            double front = blast.shockFront(t);
            // A real front stays visible well past the fireball: strong and supersonic near it, weakening as it spreads, gone
            // by about five times the blast's shock reach (about 0.9 s for the biggest).
            double end = blast.shockRadius * 5.0D;
            if (front >= end) {
                continue;
            }
            float fadeIn = Math.min(1.0F, t / 0.6F);
            float fadeOut = 1.0F - smooth(Mth.clamp((float) ((front - end * 0.45D) / (end * 0.55D)), 0.0F, 1.0F));
            float decay = (float) Math.min(1.6D, 1.0D / (0.35D + front / blast.shockRadius));
            float strength = SHOCK_BEND * distortionStrength * Mth.sqrt(blast.scale) * blast.shockScale * decay * fadeIn * fadeOut;
            if (strength <= 1.0E-5F) {
                continue;
            }
            // The white of compressed, condensing air riding just behind the front and swept outward with it: thick at
            // first, thinned to nothing by four times the blast's shock reach. Only heavy blasts (power 8 and up: howitzer, mortar,
            // Kh-39, AGM-65G) get it; naval and tank shells, rockets, Mavericks and wrecks do not (the player, 2026-12-08).
            float mistSize = blast.power >= MIST_MIN_POWER ? Mth.clamp((blast.power - 2.0F) / 7.0F, 0.0F, 1.2F) : 0.0F;
            float mistFade = 1.0F - smooth(Mth.clamp((float) ((front - 0.6D * blast.shockRadius) / (3.4D * blast.shockRadius)), 0.0F, 1.0F));
            float mist = MIST * distortionStrength * mistSize * blast.shockScale * Math.min(1.0F, t / 1.0F) * mistFade;
            // The strongest fronts get the slots: an AGM-65G's small secondary blasts arrive after it and, kept newest first,
            // pushed the big front itself out of the pass.
            float score = (strength + 0.02F * mist) * blast.shockRadius;
            int slot;
            if (count < max) {
                slot = count++;
            } else {
                slot = 0;
                for (int j = 1; j < max; j++) {
                    if (FRONT_SCORES[j] < FRONT_SCORES[slot]) {
                        slot = j;
                    }
                }
                if (score <= FRONT_SCORES[slot]) {
                    continue;
                }
            }
            FRONT_SCORES[slot] = score;
            boolean dome = !Double.isNaN(blast.groundY);
            int k = slot * 24;
            out[k] = (float) (blast.centre.x - camera.x);
            out[k + 1] = (float) ((dome ? blast.groundY : blast.centre.y) - camera.y);
            out[k + 2] = (float) (blast.centre.z - camera.z);
            out[k + 3] = (float) front;
            out[k + 4] = (float) (0.5D + 0.045D * front) * Math.max(0.8F, Mth.sqrt(blast.scale));
            out[k + 5] = strength;
            out[k + 6] = dome ? 1.0F : 0.0F;
            out[k + 7] = dome ? (float) (blast.groundY - camera.y) : -1.0E6F;
            out[k + 8] = mist;
            out[k + 9] = daylight(mc, blast.centre, 0.16F);
            out[k + 10] = (blast.seed & 1023L) * 0.173F;
            out[k + 11] = 0.0F;
            Impact impact = blast.impact;
            float shapeFade = blast.shapeFade(front);
            putShape(out, k + 12, impact.push(), impact.pushAmp() * shapeFade);
            putShape(out, k + 16, impact.lobeA(), impact.ampA() * shapeFade);
            putShape(out, k + 20, impact.lobeB(), impact.ampB() * shapeFade);
        }
        return count;
    }

    /** How much each collected front shows (collectShockFronts keeps the strongest). Render thread only. */
    private static final float[] FRONT_SCORES = new float[16];

    private static void putShape(float[] out, int k, Vec3 dir, float amplitude) {
        out[k] = (float) dir.x;
        out[k + 1] = (float) dir.y;
        out[k + 2] = (float) dir.z;
        out[k + 3] = amplitude;
    }

    /** A blast's seed from the blast itself (where, how big), so every player draws the same shape. */
    private static long blastSeed(MissileBlastPayload payload) {
        long h = Double.doubleToLongBits(payload.position().x) * 0x9E3779B97F4A7C15L;
        h ^= Double.doubleToLongBits(payload.position().y) * 0xC2B2AE3D27D4EB4FL;
        h ^= Double.doubleToLongBits(payload.position().z) * 0x165667B19E3779F9L;
        h ^= (long) Float.floatToIntBits(payload.power()) * 0x27D4EB2F165667C5L;
        h ^= h >>> 31;
        h *= 0x94D049BB133111EBL;
        return h ^ (h >>> 29);
    }

    /**
     * How a blast went off, worked out once when it arrives: the warhead's travel and speed, the surface it struck (a short
     * ray along the travel, else the ground just below, else none: an air burst), the ricochet off that surface, how
     * glancing the hit was, and two random lobes of its own. Near the warhead real blasts are lopsided this way: a moving
     * charge pushes its shock ahead, a shallow hit throws debris downrange, a shell's casing sprays sideways and a shaped
     * charge fires a jet; further out the shock rounds off (shape's fade), the fireball and debris keep their lean.
     */
    private record Impact(Vec3 travel, float speed, Vec3 normal, Vec3 ricochet, float obliquity, Vec3 downrange, Vec3 axis, float leanAmount,
                          float stretchAmount, Vec3 push, float pushAmp, Vec3 lobeA, float ampA, Vec3 lobeB, float ampB, byte kind) {
        private static final Vec3 UP = new Vec3(0.0D, 1.0D, 0.0D);

        static Impact of(Minecraft mc, MissileBlastPayload payload, long seed) {
            RandomSource random = RandomSource.create(seed ^ 0x3C6EF372FE94F82BL);
            Vec3 lobeA = randomUnit(random);
            Vec3 lobeB = randomUnit(random);
            float ampA = (0.06F + 0.09F * random.nextFloat()) * (random.nextBoolean() ? 1.0F : -1.0F);
            float ampB = (0.05F + 0.07F * random.nextFloat()) * (random.nextBoolean() ? 1.0F : -1.0F);

            Vec3 at = payload.position();
            Vec3 velocity = payload.velocity();
            double speedBlocks = velocity.length();
            // Missiles, rockets and shells arrive at 3 blocks a tick and more: fully lopsided; a lobbed grenade barely.
            float speed = (float) Mth.clamp(speedBlocks / 3.0D, 0.0D, 1.0D);
            Vec3 travel = speedBlocks > 0.05D ? velocity.scale(1.0D / speedBlocks) : Vec3.ZERO;

            Vec3 normal = Vec3.ZERO;
            if (travel != Vec3.ZERO && mc.player != null) {
                HitResult hit = mc.level.clip(new ClipContext(at.subtract(travel.scale(2.0D)), at.add(travel.scale(2.0D)),
                        ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, mc.player));
                if (hit instanceof net.minecraft.world.phys.BlockHitResult block && hit.getType() == HitResult.Type.BLOCK) {
                    net.minecraft.core.Direction face = block.getDirection();
                    normal = new Vec3(face.getStepX(), face.getStepY(), face.getStepZ());
                }
            }
            if (normal == Vec3.ZERO) {
                BlockPos below = BlockPos.containing(at);
                for (int dy = 0; dy <= 2; dy++) {
                    BlockState state = mc.level.getBlockState(below.below(dy));
                    if (!state.isAir() && !state.getCollisionShape(mc.level, below.below(dy)).isEmpty()) {
                        normal = UP;
                        break;
                    }
                }
            }

            boolean moving = travel != Vec3.ZERO;
            boolean surface = normal != Vec3.ZERO;
            float obliquity = moving && surface ? (float) (1.0D - Math.abs(travel.dot(normal))) : 0.0F;
            Vec3 ricochet = moving && surface ? travel.subtract(normal.scale(2.0D * travel.dot(normal))).normalize() : travel;
            Vec3 flat = new Vec3(ricochet.x, 0.0D, ricochet.z);
            Vec3 downrange = flat.lengthSqr() > 1.0E-4D ? flat.normalize() : Vec3.ZERO;

            Vec3 axis;
            float lean;
            float stretch;
            Vec3 push;
            float pushAmp;
            if (!moving) {
                axis = UP;
                lean = 0.0F;
                stretch = 0.0F;
                push = UP;
                pushAmp = 0.0F;
            } else if (surface) {
                // Off the surface, and downrange the shallower the hit.
                axis = normal.add(ricochet.scale(0.9D * obliquity)).normalize();
                lean = 0.15F + 0.75F * obliquity * speed;
                stretch = 0.45F * speed * (0.4F + obliquity);
                Vec3 tangent = ricochet.subtract(normal.scale(ricochet.dot(normal)));
                push = tangent.lengthSqr() > 1.0E-4D ? tangent.normalize() : normal;
                pushAmp = speed * (0.08F + 0.16F * obliquity);
            } else {
                // In the air (or into a vehicle): along the travel.
                axis = travel.add(0.0D, 0.25D, 0.0D).normalize();
                lean = 0.8F * speed;
                stretch = 0.55F * speed;
                push = travel;
                pushAmp = 0.22F * speed;
            }
            byte kind = payload.kind();
            if (kind == MissileBlastPayload.KIND_SHAPED) {
                pushAmp += 0.08F * speed;
            }
            return new Impact(travel, speed, normal, ricochet, obliquity, downrange, axis, lean, stretch, push, pushAmp,
                    lobeA, ampA, lobeB, ampB, kind);
        }

        private static Vec3 randomUnit(RandomSource random) {
            Vec3 v = new Vec3(random.nextGaussian(), random.nextGaussian(), random.nextGaussian());
            return v.lengthSqr() < 1.0E-6D ? UP : v.normalize();
        }

        /** The two lobes at {@code dir} (unit): about -0.1 to +0.15, the blast's own lumpiness. */
        double lobes(Vec3 dir) {
            double a = dir.dot(this.lobeA);
            double b = dir.dot(this.lobeB);
            return this.ampA * (1.5D * a * a - 0.5D) + this.ampB * (1.5D * b * b - 0.5D);
        }

        /** The shock front's radius toward {@code dir} (unit), as a share of the round one, with the lopsidedness faded by {@code fade}. */
        double shape(Vec3 dir, double fade) {
            return Mth.clamp(1.0D + fade * (this.pushAmp * dir.dot(this.push) + this.lobes(dir)), 0.6D, 1.6D);
        }

        /** A fireball puff's direction leaned toward the axis the hit throws it along. */
        Vec3 lean(Vec3 dir) {
            return this.leanAmount <= 0.0F ? dir : dir.add(this.axis.scale(this.leanAmount)).normalize();
        }

        /** How far a puff reaches that way: further along the axis, lumpy by the lobes. */
        double stretch(Vec3 dir) {
            return Math.max(0.4D, (1.0D + this.stretchAmount * Math.max(0.0D, dir.dot(this.axis))) * (1.0D + 1.8D * this.lobes(dir)));
        }

        /** A fragment's or scrap's direction: a shell's casing sprays sideways (a butterfly), the rest lean with the fireball. */
        Vec3 spray(Vec3 dir) {
            if (MissileBlastPayload.isShell(this.kind) && this.travel != Vec3.ZERO) {
                Vec3 side = dir.subtract(this.travel.scale(0.8D * dir.dot(this.travel)));
                if (side.lengthSqr() > 1.0E-4D) {
                    dir = side.normalize();
                }
            }
            return this.lean(dir);
        }

        /** A shaped charge's jet: ahead in the air, or the splash back along the ricochet off a surface it struck. */
        Vec3 jet() {
            if (this.travel == Vec3.ZERO) {
                return Vec3.ZERO;
            }
            return this.normal == Vec3.ZERO ? this.travel : this.ricochet.add(this.normal.scale(0.5D)).normalize();
        }
    }

    /** Whether any blast is live (BlastDistortion keeps the level's depth only then). */
    public static boolean hasBlasts() {
        return !BLASTS.isEmpty();
    }

    public static void clear() {
        BLASTS.clear();
        SCREENS.clear();
        PLUMES.clear();
        WISPS.clear();
        screenFlash = 0.0F;
    }

    public static void tick() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) {
            BLASTS.clear();
            SCREENS.clear();
            PLUMES.clear();
            WISPS.clear();
            return;
        }
        tickPlumes(mc);
        SCREENS.removeIf(screen -> ++screen.age > screen.lifetime);
        Iterator<Blast> iterator = BLASTS.iterator();
        while (iterator.hasNext()) {
            Blast blast = iterator.next();
            if (holdAge >= 0 && blast.age >= holdAge) {
                continue;
            }
            blast.age++;
            blast.tick(mc);
            if (blast.age > blast.lifetime) {
                iterator.remove();
            }
        }
    }

    static boolean texturesReady() {
        return texturesReady;
    }

    public static void render(PoseStack poseStack, MultiBufferSource bufferSource, float partialTick) {
        if ((BLASTS.isEmpty() && SCREENS.isEmpty() && PLUMES.isEmpty()) || !texturesReady) {
            return;
        }
        if (holdAge >= 0) {
            partialTick = 0.0F;
        }
        Minecraft mc = Minecraft.getInstance();
        Camera camera = mc.gameRenderer.getMainCamera();
        Vec3 view = camera.position();
        Vector3f forward = new Vector3f(camera.forwardVector());
        // Puffs face the camera but stay upright in the world: a banking helicopter's view rolls past them instead of
        // the whole cloud rolling with the screen, which is what gave it away as flat cards.
        Vector3f right = new Vector3f(forward).cross(0.0F, 1.0F, 0.0F);
        Vector3f up;
        if (right.lengthSquared() < 1.0E-4F) {
            right = camera.rotation().transform(new Vector3f(1.0F, 0.0F, 0.0F));
            up = camera.rotation().transform(new Vector3f(0.0F, 1.0F, 0.0F));
        } else {
            right.normalize();
            up = new Vector3f(right).cross(forward).normalize();
        }
        Matrix4f matrix = poseStack.last().pose();
        // A blast beyond the render distance is drawn as a smaller copy nearer the camera, the same on screen but inside
        // the fog (see FarDraw); the whole blast shrinks by one factor so it keeps its shape.
        float[] far = new float[BLASTS.size()];
        Matrix4f[] matrices = new Matrix4f[BLASTS.size()];
        for (int i = 0; i < BLASTS.size(); i++) {
            far[i] = FarDraw.scale(BLASTS.get(i).centre.subtract(view));
            matrices[i] = far[i] < 1.0F ? new Matrix4f(matrix).scale(far[i]) : matrix;
        }

        // Smoke and fire together, then light added on top last (no depth writes): flash, glare, sparks. No flat dust band on
        // the ground (a decal the terrain's blocks punched holes through: the user, 2026-12-02, "too minecrafty").
        // Smoke and fire are one cloud, sorted back to front as a whole: drawn as two layers, each puff's depth cut hard
        // edges out of the other wherever they overlapped.
        List<Quad> quads = new ArrayList<>();
        for (int i = 0; i < BLASTS.size(); i++) {
            int first = quads.size();
            BLASTS.get(i).collectSmoke(mc, quads, view, forward, partialTick);
            BLASTS.get(i).collectFire(quads, view, partialTick);
            if (far[i] < 1.0F) {
                for (int q = first; q < quads.size(); q++) {
                    quads.set(q, quads.get(q).scaled(far[i]));
                }
            }
        }
        collectPlumes(quads, view, partialTick);
        for (SmokeScreen screen : SCREENS) {
            int first = quads.size();
            screen.collect(mc, quads, view, forward, partialTick);
            float scale = FarDraw.scale(screen.centre.subtract(view));
            if (scale < 1.0F) {
                for (int q = first; q < quads.size(); q++) {
                    quads.set(q, quads.get(q).scaled(scale));
                }
            }
        }
        VertexConsumer puffs = bufferSource.getBuffer(RenderTypes.entityTranslucent(PUFF_TEXTURE));
        drawSorted(puffs, matrix, right, up, forward, quads);
        // The dark band of each shock front, over the smoke and under the added light. Its type writes no depth (vanilla's
        // shadow type: translucent, entity vertices): as entityTranslucent it shared the dust ring's batch, was drawn
        // before the smoke, and its faint quads cut the fireball into a box with shaders off.
        VertexConsumer band = bufferSource.getBuffer(RenderTypes.entityShadow(SOFT_TEXTURE));
        for (int i = 0; i < BLASTS.size(); i++) {
            BLASTS.get(i).renderShockBand(band, matrices[i], view, BLASTS.get(i).age + partialTick);
        }
        VertexConsumer glow = bufferSource.getBuffer(RenderTypes.lightning());
        for (int i = 0; i < BLASTS.size(); i++) {
            BLASTS.get(i).renderGlow(glow, matrices[i], view, right, up, partialTick);
        }
        if (ttv.migami.jeg.client.compat.ShaderPacks.inUse()) {
            // What the lightning pass cannot draw under a shader pack (see renderGlow), as soft sprites in the translucent pass.
            VertexConsumer soft = softLayer(bufferSource);
            for (int i = 0; i < BLASTS.size(); i++) {
                BLASTS.get(i).renderSoftGlow(soft, matrices[i], view, right, up, partialTick);
            }
        }
    }

    /** The soft sprite's translucent layer: a glow that fades by its own alpha under a shader pack, which the lightning pass loses. */
    public static VertexConsumer softLayer(net.minecraft.client.renderer.MultiBufferSource bufferSource) {
        ensureTextures(Minecraft.getInstance());
        return bufferSource.getBuffer(RenderTypes.entityTranslucent(SOFT_TEXTURE));
    }

    /** A vertex of a quad on the soft sprite's solid centre, so its colour and alpha are the vertex's own. */
    public static void softVertex(VertexConsumer consumer, Matrix4f matrix, float x, float y, float z, float r, float g, float b, float alpha) {
        corner(consumer, matrix, x, y, z, r, g, b, alpha, 0.5F, 0.5F, FULL_BRIGHT);
    }

    /** The whole screen whites out for a moment when a blast goes off close by and in view. */
    public static void renderScreenFlash(GuiGraphicsExtractor guiGraphics) {
        if (screenFlash <= 0.0F) {
            return;
        }
        double elapsed = (System.nanoTime() - screenFlashNanos) / 1.0E9D;
        float alpha = (float) (screenFlash * (0.75D * Math.exp(-elapsed / 0.07D) + 0.25D * Math.exp(-elapsed / 0.45D)));
        if (alpha < 0.004F) {
            screenFlash = 0.0F;
            return;
        }
        int a = Math.round(Mth.clamp(alpha, 0.0F, 1.0F) * 255.0F);
        guiGraphics.fill(0, 0, guiGraphics.guiWidth(), guiGraphics.guiHeight(), a << 24 | 0xFFF2DC);
    }

    private static void flashScreen(Minecraft mc, Blast blast) {
        Camera camera = mc.gameRenderer.getMainCamera();
        Vec3 eye = camera.position();
        Vec3 target = blast.centre.add(0.0D, 0.8D * blast.scale, 0.0D);
        Vec3 toBlast = target.subtract(eye);
        double distance = toBlast.length();
        double reach = 70.0D * Math.sqrt(blast.scale);
        if (distance >= reach) {
            return;
        }
        Vector3f forward = camera.rotation().transform(new Vector3f(0.0F, 0.0F, -1.0F));
        double facing = distance < 1.0E-3D ? 1.0D
                : Math.max(0.0D, (toBlast.x * forward.x() + toBlast.y * forward.y() + toBlast.z * forward.z()) / distance);
        float strength = (float) ((1.0D - distance / reach) * (0.3D + 0.7D * facing));
        HitResult hit = mc.level.clip(new ClipContext(eye, target, ClipContext.Block.VISUAL, ClipContext.Fluid.NONE, mc.player));
        if (hit.getType() != HitResult.Type.MISS) {
            strength *= 0.3F;
        }
        float now = renderedFlash();
        screenFlash = Math.max(now, Math.min(0.85F, strength));
        screenFlashNanos = System.nanoTime();
    }

    private static float renderedFlash() {
        if (screenFlash <= 0.0F) {
            return 0.0F;
        }
        double elapsed = (System.nanoTime() - screenFlashNanos) / 1.0E9D;
        return (float) (screenFlash * (0.75D * Math.exp(-elapsed / 0.07D) + 0.25D * Math.exp(-elapsed / 0.45D)));
    }

    private static final class Blast {
        final Vec3 centre;
        final float power;
        final float scale;
        final float radius;
        /** The blast's shock reach: sets the front's supersonic head start and how far its bend, mist and dust are seen. */
        final float shockRadius;
        /** The payload's shockScale: a smaller shockwave reaches less far and bends and whitens the air less (the Kh-39's 0.85). */
        final float shockScale;
        /** Whether it draws the expanding air blast: the bend, mist, rim and band (MissileBlastPayload.showsAirBlast). */
        final boolean airBlast;
        final boolean incendiary;
        final boolean boom;
        final long seed;
        /** How it went off: the warhead's travel, the surface it hit, and its own lobes. Shapes everything below. */
        final Impact impact;
        final List<Puff> fire = new ArrayList<>();
        final List<Puff> smoke = new ArrayList<>();
        final List<CapPuff> cap = new ArrayList<>();
        final List<WallPuff> wall = new ArrayList<>();
        final List<Streamer> streamers = new ArrayList<>();
        final List<Spark> sparks = new ArrayList<>();
        int lifetime;
        int age;
        boolean felt;
        double groundY = Double.NaN;
        BlockState ground;
        float dustR = 0.55F;
        float dustG = 0.5F;
        float dustB = 0.42F;

        Blast(MissileBlastPayload payload, long seed, Impact impact) {
            this.centre = payload.position();
            this.power = payload.power();
            this.scale = Math.max(0.55F, payload.power() / REFERENCE_POWER);
            this.radius = Math.max(payload.blastRadius(), 4.0F * this.scale);
            this.shockScale = Mth.clamp(payload.shockScale(), 0.3F, 2.0F);
            this.airBlast = payload.showsAirBlast();
            this.shockRadius = Math.max(this.radius * 2.2F, 12.0F * this.scale) * this.shockScale;
            this.incendiary = payload.incendiary();
            this.boom = payload.boom();
            this.seed = seed;
            this.impact = impact;
            RandomSource random = RandomSource.create(seed);

            // The fireball leans the way the hit throws it (off the surface and downrange for a shallow hit, along the travel
            // in the air), stretches that way, and is lumpy by the blast's own lobes: never the same ball twice.
            int fireCount = 46 + Math.round(36.0F * this.scale) + (this.incendiary ? 16 : 0);
            for (int i = 0; i < fireCount; i++) {
                Vec3 dir = impact.lean(new Vec3(random.nextGaussian(), Math.abs(random.nextGaussian()) * 0.8D + 0.15D, random.nextGaussian()).normalize());
                double reach = (0.3D + random.nextDouble() * 0.75D) * impact.stretch(dir);
                this.fire.add(new Puff(dir, reach, 0.45D + random.nextDouble() * 0.5D,
                        random.nextFloat() * Mth.TWO_PI, (random.nextFloat() - 0.5F) * 0.12F, 0,
                        (this.incendiary ? 30 : 20) + random.nextInt(12), random.nextFloat(), false));
            }
            // A shaped charge fires a jet of fire ahead (off a surface it struck, a splash back along the ricochet).
            if (impact.kind() == MissileBlastPayload.KIND_SHAPED && impact.jet().lengthSqr() > 0.5D) {
                for (int i = 0; i < 12; i++) {
                    Vec3 dir = impact.jet().add(random.nextGaussian() * 0.1D, random.nextGaussian() * 0.1D, random.nextGaussian() * 0.1D).normalize();
                    this.fire.add(new Puff(dir, 0.9D + random.nextDouble() * 1.6D, 0.3D + random.nextDouble() * 0.25D,
                            random.nextFloat() * Mth.TWO_PI, (random.nextFloat() - 0.5F) * 0.12F, 0, 12 + random.nextInt(8),
                            random.nextFloat(), false));
                }
            }

            // The stem and the low skirt of smoke.
            int smokeCount = 30 + Math.round(30.0F * this.scale);
            float smokeLife = 160.0F * Mth.sqrt(this.scale);
            for (int i = 0; i < smokeCount; i++) {
                boolean column = random.nextFloat() < 0.62F;
                Vec3 dir = new Vec3(random.nextGaussian(), 0.0D, random.nextGaussian()).normalize();
                this.smoke.add(new Puff(dir, column ? random.nextDouble() * 0.5D : 0.6D + random.nextDouble() * 0.6D,
                        0.7D + random.nextDouble() * 0.5D, random.nextFloat() * Mth.TWO_PI, (random.nextFloat() - 0.5F) * 0.02F,
                        8 + random.nextInt(11), Math.round(smokeLife * (0.7F + random.nextFloat() * 0.6F)), random.nextFloat(), column));
            }

            // The mushroom cap: puffs spread around a rising, rolling ring vortex.
            int capCount = 24 + Math.round(22.0F * this.scale);
            for (int i = 0; i < capCount; i++) {
                this.cap.add(new CapPuff(random.nextFloat() * Mth.TWO_PI, random.nextFloat() * Mth.TWO_PI,
                        0.75F + random.nextFloat() * 0.6F, random.nextFloat(),
                        Math.round(smokeLife * 1.15F * (0.8F + random.nextFloat() * 0.4F)),
                        random.nextFloat() * Mth.TWO_PI, (random.nextFloat() - 0.5F) * 0.015F));
            }

            // The wall of dust raised along the ground as the shock front passes.
            int wallCount = 60 + Math.round(50.0F * this.scale);
            for (int i = 0; i < wallCount; i++) {
                this.wall.add(new WallPuff(random.nextFloat() * Mth.TWO_PI, 0.15F + 0.85F * (float) Math.sqrt(random.nextFloat()),
                        0.8F + random.nextFloat() * 0.7F, random.nextFloat(), 50 + random.nextInt(50),
                        random.nextFloat() * Mth.TWO_PI, (random.nextFloat() - 0.5F) * 0.03F));
            }

            // Burning scraps flung out in arcs, trailing smoke.
            int streamerCount = Math.round(5.0F + 7.0F * this.scale) + (this.incendiary ? 4 : 0);
            for (int i = 0; i < streamerCount; i++) {
                double elevation = Math.toRadians(25.0D + random.nextDouble() * 50.0D);
                double azimuth = random.nextDouble() * Math.PI * 2.0D;
                double speed = (0.55D + random.nextDouble() * 0.6D) * Math.sqrt(this.scale);
                Vec3 velocity = impact.spray(new Vec3(Math.cos(elevation) * Math.cos(azimuth), Math.sin(elevation), Math.cos(elevation) * Math.sin(azimuth)))
                        .scale(speed);
                this.streamers.add(new Streamer(this.centre.add(0.0D, 0.4D, 0.0D), velocity, 22 + random.nextInt(20)));
            }

            // Hot fragments flung out: a few dozen, not a spray of white lines (the user, 2026-12-02: "cartoonish"), downrange
            // for a shallow hit and out to the sides of a shell's casing.
            int sparkCount = Math.round(16.0F + 14.0F * this.scale);
            for (int i = 0; i < sparkCount; i++) {
                Vec3 dir = impact.spray(new Vec3(random.nextGaussian(), Math.abs(random.nextGaussian()) * 0.9D + 0.1D, random.nextGaussian()).normalize());
                double speed = (0.8D + random.nextDouble() * 1.4D) * Math.sqrt(this.scale);
                this.sparks.add(new Spark(this.centre.add(0.0D, 0.3D, 0.0D), dir.scale(speed), 8 + random.nextInt(13)));
            }

            int longest = RING_TICKS + 2;
            for (Puff puff : this.smoke) {
                longest = Math.max(longest, puff.delay + puff.life);
            }
            for (CapPuff puff : this.cap) {
                longest = Math.max(longest, puff.life);
            }
            this.lifetime = longest;
        }

        /** The ground under the blast (for the dust and ring), unless it went off in the air. */
        void findGround(Minecraft mc) {
            BlockPos start = BlockPos.containing(this.centre);
            for (int dy = 0; dy <= Math.round(3.0F * this.scale) + 2; dy++) {
                BlockPos pos = start.below(dy);
                BlockState state = mc.level.getBlockState(pos);
                if (!state.isAir() && !state.getCollisionShape(mc.level, pos).isEmpty()) {
                    this.groundY = pos.getY() + state.getCollisionShape(mc.level, pos).max(net.minecraft.core.Direction.Axis.Y);
                    this.ground = state;
                    int colour = state.getMapColor(mc.level, pos).col;
                    // Dust is the ground's colour, washed out towards grey.
                    this.dustR = 0.5F + 0.25F * ((colour >> 16) & 0xFF) / 255.0F;
                    this.dustG = 0.44F + 0.2F * ((colour >> 8) & 0xFF) / 255.0F;
                    this.dustB = 0.34F + 0.2F * (colour & 0xFF) / 255.0F;
                    return;
                }
            }
        }

        /**
         * The blast arrives a moment before the blocks it destroyed are gone: look again at the ground once the crater
         * is there. The ring, dust wall and dome sit on the ground around the blast (the middle of a ring of samples, so
         * a crater or a roof does not lift or sink them).
         */
        void settleGround(Minecraft mc) {
            if (Double.isNaN(this.groundY)) {
                return;
            }
            double top = this.centre.y + 3.0D;
            int depth = Math.round(this.radius) + 8;
            List<Double> samples = new ArrayList<>();
            double around = Math.min(this.radius * 1.2D, 20.0D);
            for (int i = 0; i < 12; i++) {
                double angle = Math.PI * 2.0D * i / 12;
                double y = surfaceBelow(mc, this.centre.x + Math.cos(angle) * around, this.centre.z + Math.sin(angle) * around, top, depth);
                if (!Double.isNaN(y)) {
                    samples.add(y);
                }
            }
            if (samples.size() >= 4) {
                samples.sort(Double::compare);
                this.groundY = samples.get(samples.size() / 2);
            }
        }

        /** The top of the first solid block at or below {@code fromY} in that column, or NaN within {@code depth} blocks. */
        private static double surfaceBelow(Minecraft mc, double x, double z, double fromY, int depth) {
            BlockPos start = BlockPos.containing(x, fromY, z);
            for (int dy = 0; dy <= depth; dy++) {
                BlockPos pos = start.below(dy);
                BlockState state = mc.level.getBlockState(pos);
                if (!state.isAir() && !state.getCollisionShape(mc.level, pos).isEmpty()) {
                    return pos.getY() + state.getCollisionShape(mc.level, pos).max(net.minecraft.core.Direction.Axis.Y);
                }
            }
            return Double.NaN;
        }

        /** Earth and stone thrown up and out by the blast, and embers. */
        void throwDebris(Minecraft mc) {
            RandomSource random = RandomSource.create(this.seed ^ 0x5DEECE66DL);
            BlockState debris = this.ground != null ? this.ground : mc.level.getBlockState(BlockPos.containing(this.centre).below());
            int pieces = Math.round(48.0F * this.scale);
            // Thrown the way the hit throws it: a shallow hit sprays it downrange in a fan.
            Vec3 throwAlong = this.impact.downrange().scale(0.9D * this.impact.obliquity() * this.impact.speed() * this.scale);
            for (int i = 0; i < pieces && !debris.isAir(); i++) {
                double out = 0.25D + random.nextDouble() * 0.55D * this.scale;
                double angle = random.nextDouble() * Math.PI * 2.0D;
                double along = random.nextDouble();
                mc.level.addAlwaysVisibleParticle(new BlockParticleOption(ParticleTypes.BLOCK, debris), true,
                        this.centre.x, this.centre.y + 0.3D, this.centre.z,
                        Math.cos(angle) * out + throwAlong.x * along, 0.35D + random.nextDouble() * 0.7D * this.scale,
                        Math.sin(angle) * out + throwAlong.z * along);
            }
            int embers = Math.round((this.incendiary ? 30.0F : 14.0F) * this.scale);
            for (int i = 0; i < embers; i++) {
                double angle = random.nextDouble() * Math.PI * 2.0D;
                double out = random.nextDouble() * 0.5D * this.scale;
                mc.level.addAlwaysVisibleParticle(ParticleTypes.LAVA, true, this.centre.x, this.centre.y + 0.5D, this.centre.z,
                        Math.cos(angle) * out, 0.3D + random.nextDouble() * 0.4D, Math.sin(angle) * out);
            }
            if (this.incendiary) {
                for (int i = 0; i < 60; i++) {
                    double angle = random.nextDouble() * Math.PI * 2.0D;
                    double out = random.nextDouble() * 0.35D * this.scale;
                    mc.level.addAlwaysVisibleParticle(ParticleTypes.FLAME, true, this.centre.x, this.centre.y + 0.3D, this.centre.z,
                            Math.cos(angle) * out, 0.05D + random.nextDouble() * 0.25D, Math.sin(angle) * out);
                }
            }
        }

        void tick(Minecraft mc) {
            if (this.age == 1) {
                this.settleGround(mc);
            }
            this.kickUpDust(mc);
            for (Streamer streamer : this.streamers) {
                streamer.tick(this.age, this.groundY);
            }
            for (Spark spark : this.sparks) {
                spark.tick();
            }
            this.feelShock(mc);
        }

        /** Lifts a low puff so most of it sits above the ground; what still reaches it fades out (see billboard). */
        Vec3 aboveGround(Vec3 at, double size) {
            if (Double.isNaN(this.groundY)) {
                return at;
            }
            double floor = this.groundY + size * 0.55D;
            return at.y < floor ? new Vec3(at.x, floor, at.z) : at;
        }

        /** The base of the dome, ring and dust: the ground, or the blast itself in the air. */
        Vec3 base() {
            return Double.isNaN(this.groundY) ? this.centre : new Vec3(this.centre.x, this.groundY, this.centre.z);
        }

        /**
         * How far the shock front has travelled: one continuous curve, starting supersonic and slowing smoothly to its steady
         * speed, as a real blast wave does. It used to ease out to a standstill over 12 ticks and then jump to the speed of
         * sound, so the front (and the bend, mist, dust and boom that follow it) stalled and then shot off (the user,
         * 2026-12-02: "why is there a delay from stage 1 to stage 2?").
         */
        double shockFront(float t) {
            if (t <= 0.0F) {
                return 0.0D;
            }
            return SHOCK_SPEED * t + SHOCK_HEAD_START * this.shockRadius * (1.0D - Math.exp(-t / SHOCK_EASE_TICKS));
        }

        /** How much of the front's lopsidedness is left once it has spread to {@code front}: most near the blast, a little far out. */
        float shapeFade(double front) {
            return (float) (1.0D / (1.0D + front / (2.0D * this.shockRadius)));
        }

        /** The front's radius toward {@code dir} (unit) as a share of the round one, where the front is at {@code front}. */
        double shapeToward(Vec3 dir, double front) {
            return this.impact.shape(dir, this.shapeFade(front));
        }

        /** When the front reaches {@code distance}: shockFront's inverse (a few Newton steps; it only ever speeds less). */
        float shockArrival(double distance) {
            double t = distance / (SHOCK_SPEED + SHOCK_HEAD_START * this.shockRadius / SHOCK_EASE_TICKS);
            for (int i = 0; i < 5; i++) {
                double speed = SHOCK_SPEED + SHOCK_HEAD_START * this.shockRadius / SHOCK_EASE_TICKS * Math.exp(-t / SHOCK_EASE_TICKS);
                t -= (this.shockFront((float) t) - distance) / speed;
                t = Math.max(0.0D, t);
            }
            return (float) t;
        }

        /** When the front reaches the camera: the view is jolted, and (for missiles) the boom is heard. */
        void feelShock(Minecraft mc) {
            if (this.felt) {
                return;
            }
            Vec3 eye = mc.gameRenderer.getMainCamera().position();
            Vec3 toEye = eye.subtract(this.centre);
            double distance = toEye.length();
            double front = this.shockFront(this.age);
            Vec3 toward = distance > 1.0E-3D ? toEye.scale(1.0D / distance) : new Vec3(0.0D, 1.0D, 0.0D);
            // The front's own radius toward the camera: a lopsided blast reaches the side it was pushed toward first.
            if (front * this.shapeToward(toward, front) < distance) {
                return;
            }
            this.felt = true;
            shocksFelt++;
            float size = Math.max(0.1F, this.power / BIGGEST_POWER);
            float shake = Math.min(size, MAX_SHAKE);
            double range = SHAKE_RANGE * Math.sqrt(shake);
            if (distance < range) {
                GunCameraSwayHandler.addShake((float) (shake * (1.0D - distance / range)));
            }
            if (this.boom) {
                float volume = 8.0F + size * 18.0F;
                mc.level.playLocalSound(this.centre.x, this.centre.y, this.centre.z, SoundEvents.GENERIC_EXPLODE.value(), SoundSource.BLOCKS,
                        volume, Math.max(0.5F, 0.75F - size * 0.2F), false);
                mc.level.playLocalSound(this.centre.x, this.centre.y, this.centre.z, SoundEvents.GENERIC_EXPLODE.value(), SoundSource.BLOCKS,
                        volume, 0.5F, false);
                if (distance > 40.0D) {
                    // Far off, the bang arrives as a rolling rumble.
                    mc.level.playLocalSound(this.centre.x, this.centre.y, this.centre.z, SoundEvents.LIGHTNING_BOLT_THUNDER, SoundSource.BLOCKS,
                            2.0F + size * 8.0F, 0.5F + mc.level.getRandom().nextFloat() * 0.12F, false);
                }
            }
        }

        /** Dust and earth thrown up along the ground at the shock front as it passes. */
        void kickUpDust(Minecraft mc) {
            double front = this.shockFront(this.age);
            // Raised only while the front is strong, near the blast.
            if (Double.isNaN(this.groundY) || front > this.shockRadius * 1.6D) {
                return;
            }
            RandomSource random = mc.level.getRandom();
            int count = Math.round(12.0F * this.scale);
            for (int i = 0; i < count; i++) {
                double angle = random.nextDouble() * Math.PI * 2.0D;
                double reach = front * this.shapeToward(new Vec3(Math.cos(angle), 0.0D, Math.sin(angle)), front);
                double x = this.centre.x + Math.cos(angle) * reach;
                double z = this.centre.z + Math.sin(angle) * reach;
                double speed = 0.2D + random.nextDouble() * 0.3D;
                if (this.ground != null) {
                    mc.level.addAlwaysVisibleParticle(new BlockParticleOption(ParticleTypes.BLOCK, this.ground), true,
                            x, this.groundY + 0.1D, z, Math.cos(angle) * speed, 0.1D + random.nextDouble() * 0.25D, Math.sin(angle) * speed);
                }
            }
        }

        // ---- Smoke: stem, skirt, cap, dust wall, condensation dome and debris trails -------------------------

        void collectSmoke(Minecraft mc, List<Quad> quads, Vec3 view, Vector3f forward, float partialTick) {
            float t = this.age + partialTick;
            float daylight = daylight(mc, this.centre, 0.25F);
            Vec3 wind = new Vec3(0.02D, 0.0D, 0.008D);
            Vec3 look = new Vec3(forward.x(), forward.y(), forward.z());
            double floor = this.floor(view);

            for (Puff puff : this.smoke) {
                float tau = t - puff.delay;
                if (tau <= 0.0F || tau > puff.life) {
                    continue;
                }
                float life = tau / puff.life;
                Vec3 at;
                Vec3 middle;
                double size = Math.min(4.8D * this.scale, this.scale * puff.size * (1.0D + tau / 50.0D));
                if (puff.column) {
                    // The stem climbs fast, then slows and spreads as it cools, leaning with the wind.
                    double rise = (4.0D + 7.0D * puff.reach) * this.scale * (1.0D - Math.exp(-tau / 35.0D)) + 0.012D * tau;
                    double spread = (0.3D + 0.8D * puff.reach) * this.scale * (0.4D + rise / (8.0D * this.scale));
                    at = this.centre.add(puff.dir.scale(spread)).add(wind.scale(tau)).add(0.0D, rise, 0.0D);
                    middle = this.centre.add(wind.scale(tau)).add(0.0D, rise - 0.4D * size, 0.0D);
                } else {
                    // The skirt rolls outward along the ground with the blast, then lifts and thins.
                    double reach = 4.2D * this.scale * puff.reach * (1.0D - Math.exp(-tau / 7.0D)) + 0.01D * tau;
                    at = this.centre.add(puff.dir.scale(reach)).add(wind.scale(tau * 0.75D)).add(0.0D, 0.4D * this.scale + 0.012D * tau, 0.0D);
                    middle = this.centre.add(wind.scale(tau * 0.75D)).add(0.0D, -0.5D * size, 0.0D);
                }
                at = this.aboveGround(at, size);
                float grey = 0.13F + 0.3F * Math.min(1.0F, tau / 120.0F) + 0.06F * puff.shade;
                float warm = Math.max(0.0F, 1.0F - tau / 14.0F);
                float alpha = 0.82F * Math.min(1.0F, tau / 5.0F) * (1.0F - life * life);
                float lit = litFrom(at, middle, size, look) * daylight;
                quads.add(new Quad(at.subtract(view), (float) size, puff.rotation + puff.spin * tau,
                        new float[] {(grey + warm * 0.45F) * lit, (grey + warm * 0.18F) * lit, grey * lit * 0.97F},
                        alpha, FULL_BRIGHT, puff.variant(), SMOKE_GRADIENT, floor));
            }

            Vec3 capMiddle = this.capCentre(t, wind);
            for (CapPuff puff : this.cap) {
                if (t > puff.life || t < 2.0F) {
                    continue;
                }
                Vec3 at = this.capPosition(puff, t, wind);
                double size = this.capSize(puff, t);
                float fire = this.capFireWeight(t);
                float life = t / puff.life;
                float alpha = 0.88F * Mth.clamp((t - 2.0F) / 6.0F, 0.0F, 1.0F) * (1.0F - life * life) * (1.0F - fire * 0.75F);
                float grey = 0.12F + 0.3F * Math.min(1.0F, t / 140.0F) + 0.07F * puff.shade;
                // The underside glows with the fire below for a while.
                float underside = Mth.clamp(-Mth.sin(puff.theta(t)), 0.0F, 1.0F);
                float warm = Math.max(0.0F, 1.0F - t / 45.0F) * (0.35F + 0.65F * underside);
                float lit = litFrom(at, capMiddle, size, look) * daylight;
                quads.add(new Quad(at.subtract(view), (float) size, puff.rotation + puff.spin * t,
                        new float[] {(grey + warm * 0.55F) * lit, (grey + warm * 0.22F) * lit, grey * lit},
                        alpha, FULL_BRIGHT, puff.variant(), SMOKE_GRADIENT, floor));
            }

            if (!Double.isNaN(this.groundY)) {
                Vec3 base = this.base();
                for (WallPuff puff : this.wall) {
                    float tau = t - this.wallBirth(puff);
                    if (tau <= 0.0F || tau > puff.life) {
                        continue;
                    }
                    Vec3 way = new Vec3(Math.cos(puff.angle), 0.0D, Math.sin(puff.angle));
                    double from = puff.reach * this.shockRadius * this.shapeToward(way, puff.reach * this.shockRadius);
                    // Heavier where the hit threw it (downrange of a shallow hit) and lumpy by the blast's own lobes.
                    double weight = Mth.clamp(1.0D + 0.8D * this.impact.obliquity() * this.impact.speed() * way.dot(this.impact.downrange())
                            + 2.5D * this.impact.lobes(way), 0.35D, 2.0D);
                    double out = from + this.scale * 1.8D * (1.0D - Math.exp(-tau / 10.0D));
                    double size = Math.min(3.4D * this.scale, this.scale * puff.size * (0.6D + 1.3D * (1.0D - Math.exp(-tau / 18.0D))) * (1.2D - 0.4D * puff.reach))
                            * Math.sqrt(weight);
                    double rise = (size * 0.6D + 1.2D * this.scale * (1.0D - Math.exp(-tau / 20.0D)) + 0.006D * tau) * weight;
                    Vec3 at = new Vec3(this.centre.x + Math.cos(puff.angle) * out, this.groundY + rise, this.centre.z + Math.sin(puff.angle) * out)
                            .add(wind.scale(tau * 0.5D));
                    float life = tau / puff.life;
                    float alpha = 0.72F * Math.min(1.0F, tau / 3.0F) * (1.0F - life * life) * (float) Math.min(1.0D, weight);
                    float shade = (0.85F + 0.3F * puff.shade) * daylight * litFrom(at, base, size, look);
                    quads.add(new Quad(at.subtract(view), (float) size, puff.rotation + puff.spin * tau,
                            new float[] {this.dustR * shade, this.dustG * shade, this.dustB * shade}, alpha, FULL_BRIGHT, puff.variant(),
                            DUST_GRADIENT, floor));
                }
            }

            // No sprite skirt of condensation: from near it lay as a flat white pool on the ground. The white of the compressed
            // air is drawn with the front itself (BlastDistortion's mist).

            // Thin grey trails behind the burning scraps, breaking up and drifting away rather than hanging as thick ropes.
            for (Streamer streamer : this.streamers) {
                int index = 0;
                for (TrailPoint point : streamer.trail) {
                    float tau = t - point.born();
                    if (tau < 0.0F || tau > TRAIL_TICKS) {
                        continue;
                    }
                    index++;
                    float fade = 1.0F - tau / TRAIL_TICKS;
                    double size = (0.24D + 0.03D * tau) * Math.sqrt(this.scale);
                    float grey = (0.3F + 0.22F * Math.min(1.0F, tau / 25.0F)) * daylight;
                    float warm = Math.max(0.0F, 1.0F - tau / 5.0F) * daylight;
                    Vec3 drift = new Vec3(Mth.sin(index * 2.1F + tau * 0.05F), 0.6D, Mth.cos(index * 1.7F + tau * 0.05F)).scale(0.02D * tau);
                    quads.add(new Quad(point.at().add(drift).add(wind.scale(tau)).subtract(view), (float) size, index * 2.39996F,
                            new float[] {grey + warm * 0.5F, grey + warm * 0.22F, grey}, 0.26F * fade * fade, FULL_BRIGHT, (index * 7 + 3) & 3,
                            SMOKE_GRADIENT, floor));
                }
            }
        }

        // ---- Fire: fireball, the cap while it still burns, debris heads ---------------------------------------

        void collectFire(List<Quad> quads, Vec3 view, float partialTick) {
            float t = this.age + partialTick;
            double floor = this.floor(view);
            for (Puff puff : this.fire) {
                if (t > puff.life) {
                    continue;
                }
                // The core burns hottest and longest; the edges cool first and some pockets are already soot.
                float heat = Mth.clamp(t / puff.life + (float) (puff.reach - 0.6D) * 0.35F + (puff.shade < 0.22F ? 0.3F : 0.0F), 0.0F, 1.0F);
                double reach = 2.8D * this.scale * puff.reach * (1.0D - Math.exp(-t / 2.5D));
                Vec3 at = this.centre.add(puff.dir.scale(reach)).add(0.0D, 0.07D * this.scale * t, 0.0D);
                double size = this.scale * puff.size * (0.6D + 1.6D * (1.0D - Math.exp(-t / 3.0D)));
                float alpha = heat < 0.55F ? 1.0F : 1.0F - (heat - 0.55F) / 0.45F;
                at = this.aboveGround(at, size);
                quads.add(new Quad(at.subtract(view), (float) size, puff.rotation + puff.spin * t, fireColour(heat, puff.shade), alpha * 0.95F,
                        FULL_BRIGHT, puff.variant(), FIRE_GRADIENT, floor));
            }
            float capFire = this.capFireWeight(t);
            if (capFire > 0.0F) {
                Vec3 wind = new Vec3(0.02D, 0.0D, 0.008D);
                for (CapPuff puff : this.cap) {
                    if (t < 1.0F) {
                        continue;
                    }
                    float heat = Mth.clamp(t / 28.0F + puff.shade * 0.15F, 0.0F, 1.0F);
                    float alpha = capFire * 0.92F * Mth.clamp((t - 1.0F) / 3.0F, 0.0F, 1.0F);
                    quads.add(new Quad(this.capPosition(puff, t, wind).subtract(view), (float) (this.capSize(puff, t) * 0.92D),
                            puff.rotation + puff.spin * t, fireColour(heat, puff.shade), alpha, FULL_BRIGHT, puff.variant(), FIRE_GRADIENT, floor));
                }
            }
            for (Streamer streamer : this.streamers) {
                if (streamer.dead) {
                    continue;
                }
                float burn = streamer.age / (float) streamer.life;
                Vec3 at = streamer.position(partialTick);
                quads.add(new Quad(at.subtract(view), (float) (0.42D * Math.sqrt(this.scale) * (1.0F - 0.5F * burn)), t * 0.3F,
                        fireColour(0.12F + 0.5F * burn, 0.5F), 1.0F, FULL_BRIGHT, 0, FIRE_GRADIENT, Double.NaN));
            }
        }

        /** The ground's height relative to the camera, which puffs fade into instead of being cut off; NaN in the air. */
        double floor(Vec3 view) {
            return Double.isNaN(this.groundY) ? Double.NaN : this.groundY - view.y;
        }

        /** The middle of the mushroom cap's ring. */
        Vec3 capCentre(float t, Vec3 wind) {
            double height = this.scale * (1.0D + 7.5D * (1.0D - Math.exp(-t / 40.0D))) + 0.01D * t;
            return this.centre.add(0.0D, height, 0.0D).add(wind.scale(t));
        }

        // ---- Light added on top ---------------------------------------------------------------------------------

        /**
         * Under a shader pack, the ground firelight and the sparks as soft sprites: Photon draws the lightning pass without
         * the vertex fade, so the firelight showed as a flat white saucer and the sparks as white sticks (2026-12-05).
         */
        void renderSoftGlow(VertexConsumer consumer, Matrix4f matrix, Vec3 view, Vector3f right, Vector3f up, float partialTick) {
            float t = this.age + partialTick;
            // Under Photon, entityTranslucent alpha-cuts the flat ground ring into a hard-edged orange saucer; skip it for
            // Mk42/BL-132 naval shells (KIND_NAVAL_SHELL) while keeping soft sparks and leaving all other weapons unchanged.
            if (!Double.isNaN(this.groundY) && this.impact.kind() != MissileBlastPayload.KIND_NAVAL_SHELL) {
                float light = t < 16.0F ? 0.55F * (float) Math.pow(1.0F - t / 16.0F, 1.3D) : 0.0F;
                if (this.incendiary && t < 140.0F) {
                    light = Math.max(light, 0.22F * (1.0F - t / 140.0F) * (0.8F + 0.2F * Mth.sin(t * 1.7F) * Mth.sin(t * 0.63F)));
                }
                if (light > 0.003F) {
                    double reach = this.radius * 0.6D + 2.0D * this.scale;
                    Vec3 base = this.base().subtract(view).add(0.0D, 0.06D, 0.0D);
                    ring(consumer, matrix, base, 0.0D, 0.0D, reach, 1.0F, 0.45F, 0.12F, light * 0.6F, true);
                }
            }
            for (Spark spark : this.sparks) {
                if (spark.age >= spark.life) {
                    continue;
                }
                float f = (spark.age + partialTick) / spark.life;
                Vec3 head = spark.position(partialTick).subtract(view);
                Vec3 mid = head.subtract(spark.velocity.scale(0.35D));
                float size = 0.07F * Mth.sqrt(this.scale);
                float alpha = 0.85F * (1.0F - f) * (1.0F - f);
                dot(consumer, matrix, head, right, up, size, 1.0F, 0.62F - 0.32F * f, 0.26F - 0.2F * f, alpha);
                dot(consumer, matrix, mid, right, up, size * 0.7F, 1.0F, 0.55F - 0.3F * f, 0.2F - 0.15F * f, alpha * 0.6F);
            }
        }

        void renderGlow(VertexConsumer consumer, Matrix4f matrix, Vec3 view, Vector3f right, Vector3f up, float partialTick) {
            float t = this.age + partialTick;
            Vec3 core = this.centre.add(0.0D, 0.6D * this.scale, 0.0D).subtract(view);

            // The flash: a blinding core, a wide bloom and a streak across the lens.
            if (t < FLASH_TICKS) {
                float fade = 1.0F - t / FLASH_TICKS;
                float size = this.scale * (3.5F + 5.5F * t / FLASH_TICKS);
                disc(consumer, matrix, core, right, up, size * 3.0F, 1.0F, 0.78F, 0.5F, fade * fade * 0.7F);
                disc(consumer, matrix, core, right, up, size, 1.0F, 0.98F, 0.92F, fade * fade);
                // Not under a shader pack: Photon draws this pass without its fade, a flat grey bar across the sky, and adds
                // its own bloom to the flash anyway.
                if (!ttv.migami.jeg.client.compat.ShaderPacks.inUse()) {
                    streak(consumer, matrix, core, right, up, size * 5.5F, size * 0.11F, 1.0F, 0.86F, 0.72F, fade * fade * 0.65F);
                }
            }

            // The fireball's glare while it burns.
            float burn = this.incendiary ? 34.0F : 24.0F;
            if (t < burn) {
                float strength = 0.6F * (1.0F - t / burn) * Math.min(1.0F, t / 1.5F + 0.3F);
                Vec3 at = this.centre.add(0.0D, (1.0D + 0.08D * t) * this.scale, 0.0D).subtract(view);
                float size = this.scale * (5.0F + 4.0F * (1.0F - (float) Math.exp(-t / 4.0D)));
                disc(consumer, matrix, at, right, up, size, 1.0F, 0.55F, 0.18F, strength);
            }

            // Firelight thrown across the ground; an incendiary keeps flickering as the ground burns.
            if (!Double.isNaN(this.groundY)) {
                float light = t < 16.0F ? 0.55F * (float) Math.pow(1.0F - t / 16.0F, 1.3D) : 0.0F;
                if (this.incendiary && t < 140.0F) {
                    light = Math.max(light, 0.22F * (1.0F - t / 140.0F) * (0.8F + 0.2F * Mth.sin(t * 1.7F) * Mth.sin(t * 0.63F)));
                }
                if (light > 0.003F && !ttv.migami.jeg.client.compat.ShaderPacks.inUse()) {
                    // Close round the fireball only: spread to 1.3x the radius it lay as a pale flat pool on the ground under
                    // the pack's shaders (the user, 2026-12-02: "cartoonish"); real firelight falls off fast.
                    double reach = this.radius * 0.6D + 2.0D * this.scale;
                    Vec3 base = this.base().subtract(view).add(0.0D, 0.06D, 0.0D);
                    ring(consumer, matrix, base, 0.0D, 0.0D, reach, 1.0F, 0.45F, 0.12F, light * 0.75F, false);
                }

                // No bright ring at the shock front on the ground: it read as a white cartoon outline (the user, 2026-12-02); the
                // front shows by the air it bends (BlastDistortion) and the dust it raises.
            }

            // The shock bubble's rim, where the light bends most.
            float ringT = t - SHOCK_VISUAL_DELAY_TICKS;
            if (ringT > 0.0F && ringT < SHOCK_TICKS) {
                this.renderShockBubble(consumer, matrix, view, ringT);
            }

            for (Spark spark : this.sparks) {
                if (spark.age >= spark.life || ttv.migami.jeg.client.compat.ShaderPacks.inUse()) {
                    continue;
                }
                float f = (spark.age + partialTick) / spark.life;
                Vec3 head = spark.position(partialTick).subtract(view);
                // A short streak, about what one frame's travel smears (a camera's motion blur), cooling from yellow-orange to red.
                Vec3 tail = head.subtract(spark.velocity.scale(0.7D));
                line(consumer, matrix, head, tail, 0.045D * Math.sqrt(this.scale), 1.0F, 0.62F - 0.32F * f, 0.26F - 0.2F * f,
                        0.85F * (1.0F - f) * (1.0F - f));
            }

            for (Streamer streamer : this.streamers) {
                if (!streamer.dead) {
                    float fade = 1.0F - streamer.age / (float) streamer.life;
                    disc(consumer, matrix, streamer.position(partialTick).subtract(view), right, up,
                            (float) (1.4D * Math.sqrt(this.scale)), 1.0F, 0.6F, 0.25F, 0.45F * fade);
                }
            }
        }

        /** The shock shell's strength: in over the first ticks, out over the visible shock, bigger for bigger warheads. */
        float shellStrength(float t) {
            if (t >= SHOCK_TICKS) {
                return 0.0F;
            }
            float left = 1.0F - t / SHOCK_TICKS;
            return 0.34F * Mth.clamp(0.7F + 0.3F * this.scale, 0.8F, 1.4F) * Math.min(1.0F, t * 1.5F) * left * Mth.sqrt(left);
        }

        /**
         * The bright rim of the compressed air: a sphere (a dome on the ground) racing out with the shock front, seen only
         * where it is seen edge-on, so the air in front of it shows as a thin sharp-edged ring. Added light; with the dark
         * band (renderShockBand) it reads as the bent light of a shock front in footage.
         */
        void renderShockBubble(VertexConsumer consumer, Matrix4f matrix, Vec3 view, float t) {
            float strength = drawShockShells && this.airBlast ? this.shellStrength(t) : 0.0F;
            if (strength <= 0.003F) {
                return;
            }
            double front = this.shockFront(t);
            if (this.shellGrid(view, front, front, strength, true, true)) {
                shockRimsDrawn++;
                emitShell(consumer, matrix, 1.0F, 0.97F, 0.92F, false);
            }
        }

        /** The faint dark band just inside the bright rim: the scene behind the front is dimmed where the air is thickest. */
        void renderShockBand(VertexConsumer consumer, Matrix4f matrix, Vec3 view, float t) {
            float ringT = t - SHOCK_VISUAL_DELAY_TICKS;
            if (ringT <= 0.0F) {
                return;
            }
            float strength = drawShockShells && this.airBlast ? this.shellStrength(ringT) * 1.1F : 0.0F;
            if (strength <= 0.003F) {
                return;
            }
            double front = this.shockFront(ringT);
            if (this.shellGrid(view, front, front * 0.965D, strength, false, false)) {
                shockBandsDrawn++;
                emitShell(consumer, matrix, 0.04F, 0.045F, 0.06F, true);
            }
        }

        /**
         * Fills SHELL_POS (view-relative) and SHELL_ALPHA for the shell at {@code radius}; false when nothing would show.
         * Seen face-on the shell is clear, along its edge it shows (the Fresnel look: sharp edge {@code (1-facing)^3}, the
         * dark band's softer {@code ^2}); right at the eye it thins out so it never flashes as a sheet across the view; the
         * dome melts into the ground. With the camera inside the radius the inner face is drawn too, fading in over the
         * first blocks past the front, and where the front is crossing the camera a soft veil ({@code pass}) marks the moment
         * it goes over, with the jolt and boom that arrive then (see feelShock).
         */
        private boolean shellGrid(Vec3 view, double front, double radius, float strength, boolean sharp, boolean pass) {
            boolean dome = !Double.isNaN(this.groundY);
            float[] table = dome ? SHELL_DOME : SHELL_FULL;
            double bx = this.centre.x - view.x;
            double by = (dome ? this.groundY : this.centre.y) - view.y;
            double bz = this.centre.z - view.z;
            double gap = front - Math.sqrt(bx * bx + by * by + bz * bz);
            float width = (float) (2.0D + 0.05D * front);
            float crossing = pass ? (float) Math.exp(-(gap / width) * (gap / width)) : 0.0F;
            float inside = gap > 0.0D ? 0.4F + 0.6F * Mth.clamp((float) (gap / (2.0D * width)), 0.0F, 1.0F) : 1.0F;
            boolean any = false;
            for (int i = 0, k = 0; i < SHELL_GRID; i++, k += 3) {
                float nx = table[k];
                float ny = table[k + 1];
                float nz = table[k + 2];
                float px = (float) (bx + nx * radius);
                float py = (float) (by + ny * radius);
                float pz = (float) (bz + nz * radius);
                SHELL_POS[k] = px;
                SHELL_POS[k + 1] = py;
                SHELL_POS[k + 2] = pz;
                float dist = (float) Math.sqrt(px * px + py * py + pz * pz);
                float facing = dist < 1.0E-3F ? 1.0F : Math.abs(nx * px + ny * py + nz * pz) / dist;
                float edge = 1.0F - facing;
                edge = sharp ? edge * edge * edge : edge * edge;
                float alpha = edge * Mth.clamp((dist - 1.5F) / 4.0F, 0.0F, 1.0F) * inside;
                if (crossing > 0.0F) {
                    alpha += PASS_GLOW * crossing * Mth.clamp(1.0F - dist / (3.0F * width), 0.0F, 1.0F);
                }
                if (dome) {
                    alpha *= Mth.clamp((ny + 0.05F) / 0.2F, 0.0F, 1.0F);
                }
                alpha *= strength;
                SHELL_ALPHA[i] = alpha;
                any |= alpha > 0.004F;
            }
            return any;
        }

        // ---- The mushroom cap -----------------------------------------------------------------------------------

        /** Burning at first, it is still the fireball as it starts to rise; then it cools into smoke. */
        float capFireWeight(float t) {
            float burn = this.incendiary ? 34.0F : 24.0F;
            return Mth.clamp(1.0F - (t - 2.0F) / burn, 0.0F, 1.0F);
        }

        /**
         * A ring vortex: rising, widening and rolling over, so the smoke flows up the middle, out over the top and
         * down the outside.
         */
        Vec3 capPosition(CapPuff puff, float t, Vec3 wind) {
            double grow = 1.0D - Math.exp(-t / 30.0D);
            double ring = this.scale * (0.6D + 2.4D * grow);
            double tube = this.scale * (0.5D + 1.3D * grow);
            float theta = puff.theta(t);
            double out = ring + tube * Mth.cos(theta);
            return this.capCentre(t, wind).add(Math.cos(puff.phi) * out, tube * Mth.sin(theta), Math.sin(puff.phi) * out);
        }

        double capSize(CapPuff puff, float t) {
            return this.scale * puff.size * (0.9D + 1.0D * (1.0D - Math.exp(-t / 35.0D)));
        }

        /** When the shock front reaches this dust puff's spot on the ground. */
        float wallBirth(WallPuff puff) {
            // Raised as the front reaches it, along its own direction.
            double distance = puff.reach * this.shockRadius;
            return this.shockArrival(distance / this.shapeToward(new Vec3(Math.cos(puff.angle), 0.0D, Math.sin(puff.angle)), distance));
        }

    }

    /** Unit directions for the shock shell, ring by ring from {@code from} up to the pole (x, y, z per grid point). */
    private static float[] shellTable(double from) {
        float[] table = new float[SHELL_GRID * 3];
        int k = 0;
        for (int ring = 0; ring <= SHELL_RINGS; ring++) {
            double elevation = from + (Math.PI / 2.0D - from) * ring / SHELL_RINGS;
            double horizontal = Math.cos(elevation);
            float y = (float) Math.sin(elevation);
            for (int seg = 0; seg <= SHELL_SEGMENTS; seg++) {
                double azimuth = Math.PI * 2.0D * seg / SHELL_SEGMENTS;
                table[k++] = (float) (horizontal * Math.cos(azimuth));
                table[k++] = y;
                table[k++] = (float) (horizontal * Math.sin(azimuth));
            }
        }
        return table;
    }

    /** Draws the shell Blast.shellGrid filled in, skipping the quads that are clear (most of the face-on side). */
    private static void emitShell(VertexConsumer consumer, Matrix4f matrix, float r, float g, float b, boolean textured) {
        int stride = SHELL_SEGMENTS + 1;
        for (int ring = 0; ring < SHELL_RINGS; ring++) {
            for (int seg = 0; seg < SHELL_SEGMENTS; seg++) {
                int i00 = ring * stride + seg;
                int i01 = i00 + 1;
                int i10 = i00 + stride;
                int i11 = i10 + 1;
                if (Math.max(Math.max(SHELL_ALPHA[i00], SHELL_ALPHA[i01]), Math.max(SHELL_ALPHA[i10], SHELL_ALPHA[i11])) < 0.004F) {
                    continue;
                }
                shellVertex(consumer, matrix, i00, r, g, b, textured);
                shellVertex(consumer, matrix, i01, r, g, b, textured);
                shellVertex(consumer, matrix, i11, r, g, b, textured);
                shellVertex(consumer, matrix, i10, r, g, b, textured);
            }
        }
    }

    private static void shellVertex(VertexConsumer consumer, Matrix4f matrix, int index, float r, float g, float b, boolean textured) {
        int k = index * 3;
        if (textured) {
            groundVertex(consumer, matrix, SHELL_POS[k], SHELL_POS[k + 1], SHELL_POS[k + 2], r, g, b, SHELL_ALPHA[index], 0.5F, 0.5F);
        } else {
            consumer.addVertex(matrix, SHELL_POS[k], SHELL_POS[k + 1], SHELL_POS[k + 2]).setColor(r, g, b, SHELL_ALPHA[index]);
        }
    }

    /** How brightly the world lights the smoke there. */
    private static float daylight(Minecraft mc, Vec3 at, float floor) {
        return Mth.clamp(mc.level.getMaxLocalRawBrightness(BlockPos.containing(at).above(2)) / 15.0F, floor, 1.0F);
    }

    /**
     * A flat ring on the ground: transparent at {@code inner}, full {@code alpha} at {@code mid}, transparent again at
     * {@code outer}. With {@code inner == mid == 0} it is a disc fading outward. Textured (the soft sprite's centre) for
     * the lit layers, or plain coloured vertices for added light.
     */
    private static void ring(VertexConsumer consumer, Matrix4f matrix, Vec3 centre, double inner, double mid, double outer,
                             float r, float g, float b, float alpha, boolean textured) {
        if (alpha <= 0.003F) {
            return;
        }
        int segments = 56;
        boolean disc = mid <= 1.0E-3D;
        for (int seg = 0; seg < segments; seg++) {
            double a0 = Math.PI * 2.0D * seg / segments;
            double a1 = Math.PI * 2.0D * (seg + 1) / segments;
            double c0 = Math.cos(a0);
            double s0 = Math.sin(a0);
            double c1 = Math.cos(a1);
            double s1 = Math.sin(a1);
            if (!disc) {
                flatVertex(consumer, matrix, centre, c0 * inner, s0 * inner, r, g, b, 0.0F, textured);
                flatVertex(consumer, matrix, centre, c1 * inner, s1 * inner, r, g, b, 0.0F, textured);
                flatVertex(consumer, matrix, centre, c1 * mid, s1 * mid, r, g, b, alpha, textured);
                flatVertex(consumer, matrix, centre, c0 * mid, s0 * mid, r, g, b, alpha, textured);
            }
            flatVertex(consumer, matrix, centre, c0 * mid, s0 * mid, r, g, b, alpha, textured);
            flatVertex(consumer, matrix, centre, c1 * mid, s1 * mid, r, g, b, alpha, textured);
            flatVertex(consumer, matrix, centre, c1 * outer, s1 * outer, r, g, b, 0.0F, textured);
            flatVertex(consumer, matrix, centre, c0 * outer, s0 * outer, r, g, b, 0.0F, textured);
        }
    }

    private static void flatVertex(VertexConsumer consumer, Matrix4f matrix, Vec3 centre, double dx, double dz,
                                   float r, float g, float b, float alpha, boolean textured) {
        if (textured) {
            groundVertex(consumer, matrix, centre.x + dx, centre.y, centre.z + dz, r, g, b, alpha, 0.5F, 0.5F);
        } else {
            consumer.addVertex(matrix, (float) (centre.x + dx), (float) centre.y, (float) (centre.z + dz)).setColor(r, g, b, alpha);
        }
    }

    private static void groundVertex(VertexConsumer consumer, Matrix4f matrix, double x, double y, double z,
                                     float r, float g, float b, float alpha, float u, float v) {
        consumer.addVertex(matrix, (float) x, (float) y, (float) z)
                .setColor(r, g, b, alpha)
                .setUv(u, v)
                .setOverlay(OverlayTexture.NO_OVERLAY)
                .setLight(FULL_BRIGHT)
                .setNormal(0.0F, 1.0F, 0.0F);
    }

    /** A bright line from {@code head} to {@code tail}, turned to face the camera and fading towards the tail. */
    private static void line(VertexConsumer consumer, Matrix4f matrix, Vec3 head, Vec3 tail, double width,
                             float r, float g, float b, float alpha) {
        if (alpha <= 0.003F) {
            return;
        }
        Vec3 along = head.subtract(tail);
        Vec3 side = along.cross(head.add(tail).scale(0.5D));
        if (side.lengthSqr() < 1.0E-10D) {
            return;
        }
        side = side.normalize().scale(width);
        consumer.addVertex(matrix, (float) (tail.x - side.x), (float) (tail.y - side.y), (float) (tail.z - side.z)).setColor(r, g, b, 0.0F);
        consumer.addVertex(matrix, (float) (head.x - side.x), (float) (head.y - side.y), (float) (head.z - side.z)).setColor(r, g, b, alpha);
        consumer.addVertex(matrix, (float) (head.x + side.x), (float) (head.y + side.y), (float) (head.z + side.z)).setColor(r, g, b, alpha);
        consumer.addVertex(matrix, (float) (tail.x + side.x), (float) (tail.y + side.y), (float) (tail.z + side.z)).setColor(r, g, b, 0.0F);
    }

    /** A thin horizontal streak across the view, brightest in the middle: a lens flare off the flash. */
    private static void streak(VertexConsumer consumer, Matrix4f matrix, Vec3 at, Vector3f right, Vector3f up,
                               float halfLength, float halfHeight, float r, float g, float b, float alpha) {
        if (alpha <= 0.003F) {
            return;
        }
        float x = (float) at.x;
        float y = (float) at.y;
        float z = (float) at.z;
        for (int side = -1; side <= 1; side += 2) {
            float ex = right.x() * halfLength * side;
            float ey = right.y() * halfLength * side;
            float ez = right.z() * halfLength * side;
            float ux = up.x() * halfHeight;
            float uy = up.y() * halfHeight;
            float uz = up.z() * halfHeight;
            // Both halves wound the same way (a shader pack culls back faces here and dropped the left half), and faded to
            // black as well as to clear at the tips: the pass is additive, and under Photon the alpha alone left a flat bar.
            float s = side * 1.0F;
            consumer.addVertex(matrix, x - ux * s, y - uy * s, z - uz * s).setColor(r, g, b, alpha);
            consumer.addVertex(matrix, x + ex - ux * 0.2F * s, y + ey - uy * 0.2F * s, z + ez - uz * 0.2F * s).setColor(0.0F, 0.0F, 0.0F, 0.0F);
            consumer.addVertex(matrix, x + ex + ux * 0.2F * s, y + ey + uy * 0.2F * s, z + ez + uz * 0.2F * s).setColor(0.0F, 0.0F, 0.0F, 0.0F);
            consumer.addVertex(matrix, x + ux * s, y + uy * s, z + uz * s).setColor(r, g, b, alpha);
        }
    }

    /** White-hot, then yellow, orange, deep red and finally soot as the fireball cools. */
    private static float[] fireColour(float heat, float shade) {
        float[][] stops = {
                {1.0F, 0.98F, 0.88F},
                {1.0F, 0.82F, 0.42F},
                {1.0F, 0.52F, 0.14F},
                {0.72F, 0.2F, 0.05F},
                {0.22F, 0.11F, 0.07F}
        };
        float[] at = {0.0F, 0.12F, 0.32F, 0.58F, 1.0F};
        heat = Mth.clamp(heat + (shade - 0.5F) * 0.12F, 0.0F, 1.0F);
        for (int i = 1; i < at.length; i++) {
            if (heat <= at[i]) {
                float f = (heat - at[i - 1]) / (at[i] - at[i - 1]);
                return new float[] {
                        Mth.lerp(f, stops[i - 1][0], stops[i][0]),
                        Mth.lerp(f, stops[i - 1][1], stops[i][1]),
                        Mth.lerp(f, stops[i - 1][2], stops[i][2])
                };
            }
        }
        return stops[stops.length - 1];
    }

    private record Puff(Vec3 dir, double reach, double size, float rotation, float spin, int delay, int life, float shade, boolean column) {
        int variant() {
            return Math.min(3, (int) (this.shade * 4.0F));
        }
    }

    /** A puff of the mushroom cap: where it sits around the ring ({@code phi}) and on the rolling tube ({@code theta}). */
    private record CapPuff(float phi, float theta0, float size, float shade, int life, float rotation, float spin) {
        float theta(float t) {
            // Rolling over the top and down the outside, slowing as the cap cools.
            return this.theta0 - 1.8F * (1.0F - (float) Math.exp(-t / 50.0D));
        }

        int variant() {
            return Math.min(3, (int) (this.shade * 4.0F));
        }
    }

    /** A puff of the dust wall, raised where the shock front crosses {@code reach} of the way out. */
    private record WallPuff(float angle, float reach, float size, float shade, int life, float rotation, float spin) {
        int variant() {
            return Math.min(3, (int) (this.shade * 4.0F));
        }
    }

    private record TrailPoint(Vec3 at, int born) {}

    /**
     * A smoke screen: the canisters burn for a few seconds, pouring out thick white smoke that rolls outward low along
     * the ground and billows up as it spreads, drifting downwind; it holds as a wall for {@code hold} ticks and then thins
     * away, puff by puff, over the next few seconds. Lit like the blasts' smoke (light on top, shadow underneath), soft
     * at its edges and thinner there, so it screens without being a solid block (the user's review, R17).
     */
    private static final class SmokeScreen {
        /** Ticks the canisters pour smoke; the cloud keeps topping up more slowly after that while it holds. */
        private static final int BURST_TICKS = 50;
        private static final int FADE_TICKS = 90;
        private static final Vec3 WIND = new Vec3(0.011D, 0.0D, 0.005D);

        final Vec3 centre;
        final double radius;
        final int hold;
        final int lifetime;
        final double groundY;
        final List<ScreenPuff> puffs = new ArrayList<>();
        int age;

        SmokeScreen(Minecraft mc, Vec3 at, float radius, int hold, long seed) {
            this.radius = Math.max(1.5D, radius);
            this.hold = Math.max(40, hold);
            this.groundY = groundBelow(mc, at);
            this.centre = Double.isNaN(this.groundY) ? at : new Vec3(at.x, this.groundY, at.z);
            RandomSource random = RandomSource.create(seed);
            double scale = this.radius / 4.0D;
            int burst = (int) Math.round(22 + 12 * scale);
            int sustain = (int) Math.round(Math.max(0, this.hold - BURST_TICKS) / 14.0D);
            int longest = 0;
            for (int i = 0; i < burst + sustain; i++) {
                boolean early = i < burst;
                int delay = early ? Math.round(BURST_TICKS * (float) Math.pow(random.nextFloat(), 1.4D))
                        : BURST_TICKS + random.nextInt(Math.max(1, this.hold - BURST_TICKS));
                // Each puff lives out the hold and then thins away, the last of it a little after the rest.
                int life = Math.max(40, this.hold - delay) + Math.round(FADE_TICKS * (0.4F + 0.6F * random.nextFloat()));
                double angle = random.nextDouble() * Mth.TWO_PI;
                double reach = Math.sqrt(random.nextDouble());
                this.puffs.add(new ScreenPuff(new Vec3(Math.cos(angle), 0.0D, Math.sin(angle)), reach,
                        (1.3D + random.nextDouble() * 1.1D) * Math.sqrt(scale), random.nextFloat() * Mth.TWO_PI,
                        (random.nextFloat() - 0.5F) * 0.012F, delay, life, random.nextFloat(), random.nextFloat()));
                longest = Math.max(longest, delay + life);
            }
            this.lifetime = longest + 2;
        }

        private static double groundBelow(Minecraft mc, Vec3 at) {
            BlockPos start = BlockPos.containing(at.add(0.0D, 0.5D, 0.0D));
            for (int dy = 0; dy <= 6; dy++) {
                BlockPos pos = start.below(dy);
                BlockState state = mc.level.getBlockState(pos);
                if (!state.isAir() && !state.getCollisionShape(mc.level, pos).isEmpty()) {
                    return pos.getY() + state.getCollisionShape(mc.level, pos).max(net.minecraft.core.Direction.Axis.Y);
                }
            }
            return Double.NaN;
        }

        void collect(Minecraft mc, List<Quad> quads, Vec3 view, Vector3f forward, float partialTick) {
            float t = this.age + partialTick;
            float daylight = daylight(mc, this.centre, 0.22F);
            Vec3 look = new Vec3(forward.x(), forward.y(), forward.z());
            double floor = Double.isNaN(this.groundY) ? Double.NaN : this.groundY - view.y;
            double height = 1.2D + 0.55D * this.radius;
            for (ScreenPuff puff : this.puffs) {
                float tau = t - puff.delay();
                if (tau <= 0.0F || tau > puff.life()) {
                    continue;
                }
                // Pushed out from the canister fast, then rolling on more slowly as it spreads.
                double out = this.radius * puff.reach() * (0.25D + 0.75D * (1.0D - Math.exp(-tau / 30.0D))) + 0.004D * tau;
                double size = puff.size() * (0.55D + 0.9D * (1.0D - Math.exp(-tau / 35.0D)) + tau / 900.0D);
                // Low and heavy at first; some of it climbs higher as it billows.
                double rise = size * 0.45D + height * puff.lift() * (1.0D - Math.exp(-tau / 70.0D)) + 0.002D * tau;
                Vec3 drift = WIND.scale(tau);
                Vec3 at = this.centre.add(puff.dir().scale(out)).add(drift).add(0.0D, rise, 0.0D);
                if (!Double.isNaN(this.groundY) && at.y < this.groundY + size * 0.45D) {
                    at = new Vec3(at.x, this.groundY + size * 0.45D, at.z);
                }
                Vec3 middle = this.centre.add(drift).add(0.0D, height * 0.4D, 0.0D);
                float remaining = (puff.life() - tau) / FADE_TICKS;
                // Thinner at the screen's edge, where it trails off into wisps.
                float alpha = 0.5F * Math.min(1.0F, tau / 6.0F) * Mth.clamp(remaining, 0.0F, 1.0F)
                        * (float) (1.0D - 0.55D * puff.reach() * puff.reach());
                if (alpha <= 0.004F) {
                    continue;
                }
                // Screening smoke is white; fresh out of the canister it is brightest, greying a little as it hangs.
                float grey = 0.8F + 0.1F * puff.shade() - 0.08F * Math.min(1.0F, tau / 300.0F);
                float lit = litFrom(at, middle, size, look) * daylight;
                quads.add(new Quad(at.subtract(view), (float) size, puff.rotation() + puff.spin() * tau,
                        new float[] {grey * lit, grey * lit, grey * lit * 1.01F}, alpha, FULL_BRIGHT,
                        Math.min(3, (int) (puff.shade() * 4.0F)), SMOKE_GRADIENT, floor));
            }
        }
    }

    // ---- Plumes: damage and wreck smoke and fire, gun smoke, flare trails (SmokeFx) ---------------------------

    /**
     * One puff of smoke or flame: it moves off at its velocity, slowing, rises on its own heat, drifts downwind and grows
     * as it thins. Drawn as the blasts' smoke is (soft, lit from above and shaded under), sorted with it.
     */
    private static final class Plume {
        double x, y, z, px, py, pz, vx, vy, vz;
        float size, grow, rise, drag, alpha, grey, lit = 1.0F, rotation, spin;
        float r = 1.0F, g = 1.0F, b = 1.0F;
        /** How far from its edge the puff thins out as the camera comes into it (blocks; 0 never). */
        float nearFade;
        int life, age, variant;
        boolean fire;
    }

    /** Smoke still curling off a gun's muzzle after a shot, for a few seconds. */
    private static final class Wisp {
        final int gunId;
        final Vec3 offset;
        int left;

        Wisp(int gunId, Vec3 offset, int left) {
            this.gunId = gunId;
            this.offset = offset;
            this.left = left;
        }
    }

    /** SmokeFx's client side: one puff of the kind asked for. */
    public static void emitPlume(net.minecraft.world.level.Level level, Vec3 at, Vec3 velocity, int kind, float scale) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || level != mc.level) {
            return;
        }
        ensureTextures(mc);
        RandomSource random = mc.level.getRandom();
        Plume p = new Plume();
        p.x = p.px = at.x;
        p.y = p.py = at.y;
        p.z = p.pz = at.z;
        p.vx = velocity.x;
        p.vy = velocity.y;
        p.vz = velocity.z;
        p.rotation = random.nextFloat() * Mth.TWO_PI;
        p.spin = (random.nextFloat() - 0.5F) * 0.02F;
        p.variant = random.nextInt(4);
        float jitter = 0.8F + random.nextFloat() * 0.4F;
        switch (kind) {
            case ttv.migami.jeg.vehicle.effect.SmokeFx.GREY -> set(p, 0.5F, 0.022F, 0.0015F, 0.96F, 0.42F, 0.58F, 80 + random.nextInt(40));
            case ttv.migami.jeg.vehicle.effect.SmokeFx.DARK -> set(p, 0.6F, 0.03F, 0.002F, 0.97F, 0.55F, 0.3F, 110 + random.nextInt(50));
            case ttv.migami.jeg.vehicle.effect.SmokeFx.BLACK -> set(p, 0.8F, 0.04F, 0.003F, 0.97F, 0.7F, 0.11F, 150 + random.nextInt(70));
            case ttv.migami.jeg.vehicle.effect.SmokeFx.FIRE -> {
                set(p, 0.45F, 0.02F, 0.004F, 0.95F, 0.85F, 1.0F, 10 + random.nextInt(9));
                p.fire = true;
            }
            case ttv.migami.jeg.vehicle.effect.SmokeFx.WHITE -> set(p, 0.35F, 0.025F, 0.001F, 0.9F, 0.55F, 0.93F, 70 + random.nextInt(40));
            default -> set(p, 0.5F, 0.05F, 0.0015F, 0.85F, 0.5F, 0.82F, 70 + random.nextInt(50));
        }
        p.size *= scale * jitter;
        p.grow *= scale * jitter;
        add(p);
    }

    private static void set(Plume p, float size, float grow, float rise, float drag, float alpha, float grey, int life) {
        p.size = size;
        p.grow = grow;
        p.rise = rise;
        p.drag = drag;
        p.alpha = alpha;
        p.grey = grey;
        p.life = life;
    }

    private static void add(Plume p) {
        if (PLUMES.size() >= MAX_PLUMES) {
            PLUMES.remove(0);
        }
        PLUMES.add(p);
    }

    /**
     * A shell gun has fired (its report has come in, GunReportAudio): the muzzle blast's cloud thrown forward along the
     * bore and out sideways through the muzzle brake, then slowing, billowing and drifting off, and smoke curling off the
     * muzzle for a few seconds after. A rocket's is its backblast behind the launcher. Placed on the gun as drawn (the user's review, 2026-11-19: "smoke from the barrel should
     * be realistic and animated"), replacing the campfire puffs the server sent.
     */
    public static void gunFired(ttv.migami.jeg.network.GunReportPayload payload) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || !(mc.level.getEntity(payload.gunId()) instanceof ttv.migami.jeg.vehicle.entity.ShellGunEntity gun)) {
            return;
        }
        ensureTextures(mc);
        RandomSource random = mc.level.getRandom();
        Vec3 bore = gun.barrelDirection(1.0F).normalize();
        Vec3 muzzle = payload.muzzle();
        float scale = Mth.clamp(payload.loudness() / 2.4F, 0.8F, 1.6F);
        Vec3 side = bore.cross(new Vec3(0.0D, 1.0D, 0.0D));
        side = side.lengthSqr() < 1.0E-4D ? new Vec3(1.0D, 0.0D, 0.0D) : side.normalize();
        Vec3 up = side.cross(bore).normalize();
        if (gun.shellsAreRockets()) {
            Vec3 back = muzzle.subtract(bore.scale(1.2D));
            for (int i = 0; i < 12; i++) {
                Vec3 v = bore.scale(-(0.25D + random.nextDouble() * 0.55D)).add(jitter(random, 0.12D));
                // Thinned out as the camera comes into it: the rocket technical's chase camera sits where the backblast
                // drifts, and a ripple filled that whole view with grey (2026-11-26). Seen from aside it is all there.
                muzzlePuff(back, v, 0.7F * scale, 0.78F, random).nearFade = BACKBLAST_NEAR_FADE;
            }
            for (int i = 0; i < 3; i++) {
                muzzlePuff(muzzle, bore.scale(0.15D + random.nextDouble() * 0.2D).add(jitter(random, 0.04D)), 0.4F * scale, 0.8F, random);
            }
            return;
        }
        int jet = Math.round(12 * scale);
        for (int i = 0; i < jet; i++) {
            double speed = (0.35D + random.nextDouble() * 1.2D) * Math.sqrt(scale);
            muzzlePuff(muzzle, bore.scale(speed).add(jitter(random, 0.08D)), 0.55F * scale, 0.8F, random);
        }
        // The muzzle brake throws the gas out sideways in two lobes, and a little up and down.
        for (int i = 0; i < 8; i++) {
            double angle = (i % 2 == 0 ? 0.0D : Math.PI) + (random.nextDouble() - 0.5D) * 0.9D;
            Vec3 out = side.scale(Math.cos(angle)).add(up.scale(Math.sin(angle) * 0.5D)).scale(0.22D + random.nextDouble() * 0.15D);
            muzzlePuff(muzzle, out.add(bore.scale(0.08D)), 0.5F * scale, 0.78F, random);
        }
        WISPS.add(new Wisp(gun.getId(), muzzle.subtract(gun.position()), 70));
    }

    /** How far from a backblast puff's edge the camera sees through it (blocks). */
    private static final float BACKBLAST_NEAR_FADE = 4.0F;

    private static Plume muzzlePuff(Vec3 at, Vec3 velocity, float size, float grey, RandomSource random) {
        Plume p = new Plume();
        p.x = p.px = at.x;
        p.y = p.py = at.y;
        p.z = p.pz = at.z;
        p.vx = velocity.x;
        p.vy = velocity.y;
        p.vz = velocity.z;
        p.rotation = random.nextFloat() * Mth.TWO_PI;
        p.spin = (random.nextFloat() - 0.5F) * 0.03F;
        p.variant = random.nextInt(4);
        set(p, size, 0.045F * size / 0.55F, 0.0015F, 0.86F, 0.5F, grey + random.nextFloat() * 0.06F, 70 + random.nextInt(60));
        add(p);
        return p;
    }

    private static Vec3 jitter(RandomSource random, double amount) {
        return new Vec3(random.nextGaussian() * amount, random.nextGaussian() * amount, random.nextGaussian() * amount);
    }

    private static void tickPlumes(Minecraft mc) {
        java.util.Iterator<Wisp> wisps = WISPS.iterator();
        while (wisps.hasNext()) {
            Wisp wisp = wisps.next();
            if (--wisp.left <= 0 || !(mc.level.getEntity(wisp.gunId) instanceof ttv.migami.jeg.vehicle.entity.ShellGunEntity gun)) {
                wisps.remove();
                continue;
            }
            if (wisp.left % 2 == 0) {
                RandomSource random = mc.level.getRandom();
                Vec3 at = gun.position().add(wisp.offset);
                Plume p = muzzlePuff(at, new Vec3(random.nextGaussian() * 0.006D, 0.025D + random.nextDouble() * 0.02D,
                        random.nextGaussian() * 0.006D), 0.22F, 0.86F, random);
                p.alpha = 0.35F * wisp.left / 70.0F;
                p.grow = 0.012F;
                p.drag = 0.97F;
                p.life = 50 + random.nextInt(30);
            }
        }
        java.util.Iterator<Plume> it = PLUMES.iterator();
        while (it.hasNext()) {
            Plume p = it.next();
            p.px = p.x;
            p.py = p.y;
            p.pz = p.z;
            if (++p.age >= p.life) {
                it.remove();
                continue;
            }
            p.vx *= p.drag;
            p.vy = p.vy * p.drag + p.rise;
            p.vz *= p.drag;
            // The wind takes it more as its own push dies away.
            double windShare = Math.min(1.0D, p.age / 20.0D);
            p.x += p.vx + PLUME_WIND.x * windShare;
            p.y += p.vy;
            p.z += p.vz + PLUME_WIND.z * windShare;
            p.size += p.grow * (1.0F - 0.6F * p.age / p.life);
            if ((p.age & 7) == 1) {
                p.lit = daylight(mc, new Vec3(p.x, p.y, p.z), 0.2F);
            }
            // Smoke has no collision: none inside a deployed FSV-6's room (it rose through the floor there).
            if ((p.age & 3) == 0 && ttv.migami.jeg.vehicle.entity.SupportVehicleEntity.insideClientRoom(p.x, p.y, p.z, p.size * 0.5F)) {
                it.remove();
            }
        }
    }

    private static void collectPlumes(List<Quad> quads, Vec3 view, float partialTick) {
        for (Plume p : PLUMES) {
            float t = p.age + partialTick;
            float life = t / p.life;
            float fade = Math.min(1.0F, t / 3.0F) * (1.0F - life * life);
            if (fade <= 0.003F) {
                continue;
            }
            Vec3 rel = new Vec3(Mth.lerp(partialTick, p.px, p.x) - view.x, Mth.lerp(partialTick, p.py, p.y) - view.y,
                    Mth.lerp(partialTick, p.pz, p.z) - view.z);
            float size = p.size + p.grow * partialTick;
            if (p.nearFade > 0.0F) {
                fade *= (float) Mth.clamp((rel.length() - size * 0.5D) / p.nearFade, 0.0D, 1.0D);
                if (fade <= 0.003F) {
                    continue;
                }
            }
            Quad quad;
            if (p.fire) {
                float[] c = fireColour(Math.min(1.0F, life * 1.15F), p.variant / 3.0F);
                quad = new Quad(rel, size, p.rotation + p.spin * t, c, p.alpha * fade, FULL_BRIGHT, p.variant, FIRE_GRADIENT, Double.NaN);
            } else {
                float shade = p.grey * p.lit;
                quad = new Quad(rel, size, p.rotation + p.spin * t, new float[] {shade * p.r, shade * p.g, shade * p.b},
                        p.alpha * fade, FULL_BRIGHT, p.variant, SMOKE_GRADIENT, Double.NaN);
            }
            float scale = FarDraw.scale(rel);
            quads.add(scale < 1.0F ? quad.scaled(scale) : quad);
        }
    }

    /** For checks: puffs in the air now. */
    public static int plumesShown() {
        return PLUMES.size();
    }

    private record ScreenPuff(Vec3 dir, double reach, double size, float rotation, float spin, int delay, int life, float shade,
                              float lift) {}


    /** A burning scrap on a ballistic arc, leaving smoke behind it until it lands or burns out. */
    private static final class Streamer {
        Vec3 position;
        Vec3 velocity;
        final int life;
        int age;
        boolean dead;
        final ArrayDeque<TrailPoint> trail = new ArrayDeque<>();

        Streamer(Vec3 position, Vec3 velocity, int life) {
            this.position = position;
            this.velocity = velocity;
            this.life = life;
        }

        void tick(int blastAge, double groundY) {
            while (!this.trail.isEmpty() && blastAge - this.trail.peekFirst().born() > TRAIL_TICKS) {
                this.trail.pollFirst();
            }
            if (this.dead) {
                return;
            }
            this.age++;
            Vec3 from = this.position;
            this.velocity = this.velocity.scale(0.985D).add(0.0D, -0.035D, 0.0D);
            this.position = this.position.add(this.velocity);
            // Several puffs along each tick's flight, so the trail is a continuous ribbon of smoke, not a string of beads.
            for (int i = 1; i <= TRAIL_STEPS; i++) {
                this.trail.addLast(new TrailPoint(from.lerp(this.position, i / (double) TRAIL_STEPS), blastAge));
            }
            if (this.age >= this.life || (!Double.isNaN(groundY) && this.position.y <= groundY && this.velocity.y < 0.0D)) {
                this.dead = true;
            }
        }

        Vec3 position(float partialTick) {
            return this.position.add(this.velocity.scale(partialTick));
        }
    }

    private static final class Spark {
        Vec3 position;
        Vec3 velocity;
        final int life;
        int age;

        Spark(Vec3 position, Vec3 velocity, int life) {
            this.position = position;
            this.velocity = velocity;
            this.life = life;
        }

        void tick() {
            if (this.age >= this.life) {
                return;
            }
            this.age++;
            this.position = this.position.add(this.velocity);
            this.velocity = this.velocity.scale(0.93D).add(0.0D, -0.05D, 0.0D);
        }

        Vec3 position(float partialTick) {
            return this.position.add(this.velocity.scale(partialTick));
        }
    }

    /**
     * One puff to draw. {@code gradient} shades it from below to above: positive is lit from the sky (a darker,
     * self-shadowed underside), negative from below (fire under smoke).
     */
    private record Quad(Vec3 at, float size, float rotation, float[] colour, float alpha, int light, int variant, float gradient, double floor) {
        /** The same puff shrunk towards the camera by {@code factor}: positions, size and the ground below it alike. */
        Quad scaled(float factor) {
            return new Quad(this.at.scale(factor), this.size * factor, this.rotation, this.colour, this.alpha, this.light,
                    this.variant, this.gradient, this.floor * factor);
        }
    }

    /** The direction light falls on the smoke from: high and to one side, like the sun. */
    private static final Vec3 LIGHT = new Vec3(0.5D, 0.78D, 0.38D).normalize();

    /**
     * How brightly a puff is lit for where it sits in its cloud: puffs on the sunny side of the column or cap are lighter,
     * those on the far side and underneath darker, and puffs behind the middle of the cloud (seen through it) a little
     * darker again. That shading across the cloud is what makes it read as a solid billow rather than a flat cut-out.
     */
    private static float litFrom(Vec3 at, Vec3 middle, double size, Vec3 look) {
        Vec3 out = at.subtract(middle);
        double length = out.length();
        if (length < 1.0E-3D) {
            return 1.0F;
        }
        double weight = Math.min(1.0D, length / Math.max(0.5D, size * 0.8D));
        double sun = out.scale(1.0D / length).dot(LIGHT) * weight;
        double behind = Mth.clamp(out.dot(look) / Math.max(0.5D, size), 0.0D, 1.0D);
        return (float) Mth.clamp(0.94D + 0.36D * sun - 0.16D * behind, 0.5D, 1.35D);
    }

    /**
     * Back to front, so overlapping translucent puffs blend correctly. A puff stays solid until it is about to reach the
     * camera, then thins smoothly to nothing just before it passes the eye, so smoke rolling over a helicopter surrounds
     * it instead of vanishing (it used to thin to a faint haze anywhere within two puff-widths) or popping out of view.
     */
    private static void drawSorted(VertexConsumer consumer, Matrix4f matrix, Vector3f right, Vector3f up, Vector3f forward, List<Quad> quads) {
        quads.sort(Comparator.comparingDouble((Quad quad) -> quad.at().lengthSqr()).reversed());
        for (Quad quad : quads) {
            Vec3 at = quad.at();
            double depth = at.x * forward.x() + at.y * forward.y() + at.z * forward.z();
            float near = (float) Mth.clamp((depth - 0.3D) / Math.max(0.6D, quad.size() * 0.9D), 0.0D, 1.0D);
            near = near * near * (3.0F - 2.0F * near);
            billboard(consumer, matrix, at, right, up, quad.size(), quad.rotation(),
                    quad.colour()[0], quad.colour()[1], quad.colour()[2], quad.alpha() * near, quad.light(), quad.variant(), quad.gradient(),
                    quad.floor());
        }
    }

    /** A glowing disc facing the camera: bright in the middle, fading to nothing at its edge. */
    static void disc(VertexConsumer consumer, Matrix4f matrix, Vec3 at, Vector3f right, Vector3f up, float radius,
                             float r, float g, float b, float alpha) {
        if (alpha <= 0.003F) {
            return;
        }
        int segments = 24;
        float x = (float) at.x;
        float y = (float) at.y;
        float z = (float) at.z;
        for (int i = 0; i < segments; i++) {
            float a0 = Mth.TWO_PI * i / segments;
            float a1 = Mth.TWO_PI * (i + 1) / segments;
            float c0 = Mth.cos(a0) * radius;
            float s0 = Mth.sin(a0) * radius;
            float c1 = Mth.cos(a1) * radius;
            float s1 = Mth.sin(a1) * radius;
            consumer.addVertex(matrix, x, y, z).setColor(r, g, b, alpha);
            consumer.addVertex(matrix, x, y, z).setColor(r, g, b, alpha);
            consumer.addVertex(matrix, x + right.x() * c1 + up.x() * s1, y + right.y() * c1 + up.y() * s1, z + right.z() * c1 + up.z() * s1)
                    .setColor(r, g, b, 0.0F);
            consumer.addVertex(matrix, x + right.x() * c0 + up.x() * s0, y + right.y() * c0 + up.y() * s0, z + right.z() * c0 + up.z() * s0)
                    .setColor(r, g, b, 0.0F);
        }
    }

    /** The soft round sprite, for points of light that have to show against a bright sky (see {@link #dot}). */
    static Identifier softTexture() {
        return SOFT_TEXTURE;
    }

    /**
     * A soft round spot facing the camera, drawn with the soft sprite and ordinary blending. Added light (see
     * {@link #disc}) washes out to nothing against a pale daytime sky; this stays a visible spot of colour.
     */
    static void dot(VertexConsumer consumer, Matrix4f matrix, Vec3 at, Vector3f right, Vector3f up, float size,
                    float r, float g, float b, float alpha) {
        if (alpha <= 0.003F) {
            return;
        }
        float ax = right.x() * size;
        float ay = right.y() * size;
        float az = right.z() * size;
        float bx = up.x() * size;
        float by = up.y() * size;
        float bz = up.z() * size;
        float x = (float) at.x;
        float y = (float) at.y;
        float z = (float) at.z;
        corner(consumer, matrix, x - ax - bx, y - ay - by, z - az - bz, r, g, b, alpha, 0.0F, 1.0F, FULL_BRIGHT);
        corner(consumer, matrix, x + ax - bx, y + ay - by, z + az - bz, r, g, b, alpha, 1.0F, 1.0F, FULL_BRIGHT);
        corner(consumer, matrix, x + ax + bx, y + ay + by, z + az + bz, r, g, b, alpha, 1.0F, 0.0F, FULL_BRIGHT);
        corner(consumer, matrix, x - ax + bx, y - ay + by, z - az + bz, r, g, b, alpha, 0.0F, 0.0F, FULL_BRIGHT);
    }

    static void billboard(VertexConsumer consumer, Matrix4f matrix, Vec3 at, Vector3f right, Vector3f up, float size,
                                  float rotation, float r, float g, float b, float alpha, int light, int variant) {
        billboard(consumer, matrix, at, right, up, size, rotation, r, g, b, alpha, light, variant, 0.0F, Double.NaN);
    }

    /**
     * A camera-facing puff. With a {@code gradient} its corners are shaded by how high they sit, so it reads as a
     * lit, rounded billow rather than a flat cut-out.
     */
    static void billboard(VertexConsumer consumer, Matrix4f matrix, Vec3 at, Vector3f right, Vector3f up, float size,
                                  float rotation, float r, float g, float b, float alpha, int light, int variant, float gradient) {
        billboard(consumer, matrix, at, right, up, size, rotation, r, g, b, alpha, light, variant, gradient, Double.NaN);
    }

    /**
     * As above; with a {@code floor} (the height of the ground relative to the camera) the part of the puff that reaches
     * down to the ground fades out towards it, instead of the ground slicing it off in a hard straight line.
     */
    static void billboard(VertexConsumer consumer, Matrix4f matrix, Vec3 at, Vector3f right, Vector3f up, float size,
                                  float rotation, float r, float g, float b, float alpha, int light, int variant, float gradient, double floor) {
        if (alpha <= 0.003F) {
            return;
        }
        float cos = Mth.cos(rotation) * size;
        float sin = Mth.sin(rotation) * size;
        // The quad's corners, turned about the line of sight so neighbouring puffs do not repeat.
        float ax = right.x() * cos + up.x() * sin;
        float ay = right.y() * cos + up.y() * sin;
        float az = right.z() * cos + up.z() * sin;
        float bx = -right.x() * sin + up.x() * cos;
        float by = -right.y() * sin + up.y() * cos;
        float bz = -right.z() * sin + up.z() * cos;
        float x = (float) at.x;
        float y = (float) at.y;
        float z = (float) at.z;
        // Four cloud shapes share the sprite sheet, one per quarter.
        float u0 = (variant & 1) * 0.5F;
        float v0 = ((variant >> 1) & 1) * 0.5F;
        float inv = size <= 1.0E-4F ? 0.0F : gradient / (size * 1.4142F);
        float s0 = 1.0F + (-ay - by) * inv;
        float s1 = 1.0F + (ay - by) * inv;
        float s2 = 1.0F + (ay + by) * inv;
        float s3 = 1.0F + (-ay + by) * inv;
        float a0 = alpha * groundFade(y - ay - by, floor, size);
        float a1 = alpha * groundFade(y + ay - by, floor, size);
        float a2 = alpha * groundFade(y + ay + by, floor, size);
        float a3 = alpha * groundFade(y - ay + by, floor, size);
        corner(consumer, matrix, x - ax - bx, y - ay - by, z - az - bz, r * s0, g * s0, b * s0, a0, u0, v0 + 0.5F, light);
        corner(consumer, matrix, x + ax - bx, y + ay - by, z + az - bz, r * s1, g * s1, b * s1, a1, u0 + 0.5F, v0 + 0.5F, light);
        corner(consumer, matrix, x + ax + bx, y + ay + by, z + az + bz, r * s2, g * s2, b * s2, a2, u0 + 0.5F, v0, light);
        corner(consumer, matrix, x - ax + bx, y - ay + by, z - az + bz, r * s3, g * s3, b * s3, a3, u0, v0, light);
    }

    /** A puff corner at or below the ground is clear, rising to full strength most of a puff-width above it. */
    private static float groundFade(float cornerY, double floor, float size) {
        if (Double.isNaN(floor)) {
            return 1.0F;
        }
        return (float) Mth.clamp((cornerY - floor) / Math.max(0.3D, size * 0.9D), 0.0D, 1.0D);
    }

    private static void corner(VertexConsumer consumer, Matrix4f matrix, float x, float y, float z,
                               float r, float g, float b, float alpha, float u, float v, int light) {
        consumer.addVertex(matrix, x, y, z)
                .setColor(Math.min(1.0F, r), Math.min(1.0F, g), Math.min(1.0F, b), alpha)
                .setUv(u, v)
                .setOverlay(OverlayTexture.NO_OVERLAY)
                .setLight(light)
                .setNormal(0.0F, 1.0F, 0.0F);
    }

    /** A billowing cloud sprite (soft edge broken up by noise) and a plain soft glow, made once on first use. */
    static void ensureTextures(Minecraft mc) {
        if (texturesReady) {
            return;
        }
        int cellSize = SPRITE_CELL;
        NativeImage atlas = new NativeImage(cellSize * 2, cellSize * 2, false);
        for (int variant = 0; variant < 4; variant++) {
            NativeImage cell = cloudImage(cellSize, 1337L + variant * 7919L);
            for (int y = 0; y < cellSize; y++) {
                for (int x = 0; x < cellSize; x++) {
                    atlas.setPixel((variant & 1) * cellSize + x, ((variant >> 1) & 1) * cellSize + y, cell.getPixel(x, y));
                }
            }
            cell.close();
        }
        mc.getTextureManager().register(PUFF_TEXTURE, new SmoothTexture(PUFF_TEXTURE::toString, atlas));
        mc.getTextureManager().register(SOFT_TEXTURE, new SmoothTexture(SOFT_TEXTURE::toString, softImage(64)));
        texturesReady = true;
    }

    /**
     * A texture sampled smoothly (bilinear) rather than as crisp texels: smoke and glow are soft, and blocky stair-step
     * edges on a puff filling the view are what made the blast look like a game sprite.
     */
    private static final class SmoothTexture extends DynamicTexture {
        SmoothTexture(java.util.function.Supplier<String> label, NativeImage image) {
            super(label, image);
            this.sampler = com.mojang.blaze3d.systems.RenderSystem.getSamplerCache()
                    .getClampToEdge(com.mojang.blaze3d.textures.FilterMode.LINEAR);
        }
    }

    private static NativeImage cloudImage(int size, long seed) {
        NativeImage image = new NativeImage(size, size, false);
        float[][] noise = fractalNoise(size, seed);
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) {
                float dx = (x + 0.5F) / size * 2.0F - 1.0F;
                float dy = (y + 0.5F) / size * 2.0F - 1.0F;
                float d = Mth.sqrt(dx * dx + dy * dy);
                // The outline is pushed in and out by the noise, so puffs are lumpy rather than round.
                float lumpy = d + (0.5F - noise[(x * 3) % size][(y * 3) % size]) * 0.45F;
                float edge = Mth.clamp((1.0F - lumpy) / 0.5F, 0.0F, 1.0F);
                edge = edge * edge * (3.0F - 2.0F * edge);
                float density = Mth.clamp(edge * (0.35F + 1.0F * noise[x][y]) - 0.1F, 0.0F, 1.0F);
                // Lighter on top, as if lit from above, so the cloud reads as a solid billow rather than a flat disc.
                float lightShade = Mth.clamp(0.78F + 0.22F * (-dy) + 0.15F * (noise[x][y] - 0.5F), 0.55F, 1.0F);
                int value = Math.round(lightShade * 255.0F);
                int alpha = Math.round(density * 255.0F);
                image.setPixel(x, y, alpha << 24 | value << 16 | value << 8 | value);
            }
        }
        return image;
    }

    /** A soft round glow: opaque in the middle, fading to nothing at the edge. Its centre texel is solid white. */
    private static NativeImage softImage(int size) {
        NativeImage image = new NativeImage(size, size, false);
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) {
                float dx = (x + 0.5F) / size * 2.0F - 1.0F;
                float dy = (y + 0.5F) / size * 2.0F - 1.0F;
                float d = Math.min(1.0F, Mth.sqrt(dx * dx + dy * dy));
                // Flat-topped, then falling away smoothly.
                float alpha = Mth.clamp((1.0F - d) * 1.6F, 0.0F, 1.0F);
                alpha = alpha * alpha * (3.0F - 2.0F * alpha);
                image.setPixel(x, y, Math.round(alpha * 255.0F) << 24 | 0xFFFFFF);
            }
        }
        return image;
    }

    /** Smooth value noise summed over a few octaves, 0..1, wrapping so the sprite has no seams. */
    private static float[][] fractalNoise(int size, long seed) {
        RandomSource random = RandomSource.create(seed);
        float[][] out = new float[size][size];
        float amplitude = 1.0F;
        float total = 0.0F;
        for (int cells = 4; cells <= Math.min(64, size / 2); cells *= 2) {
            float[][] lattice = new float[cells][cells];
            for (int i = 0; i < cells; i++) {
                for (int j = 0; j < cells; j++) {
                    lattice[i][j] = random.nextFloat();
                }
            }
            for (int y = 0; y < size; y++) {
                for (int x = 0; x < size; x++) {
                    float fx = (float) x / size * cells;
                    float fy = (float) y / size * cells;
                    int x0 = (int) fx;
                    int y0 = (int) fy;
                    float tx = smooth(fx - x0);
                    float ty = smooth(fy - y0);
                    float a = Mth.lerp(tx, lattice[x0 % cells][y0 % cells], lattice[(x0 + 1) % cells][y0 % cells]);
                    float b = Mth.lerp(tx, lattice[x0 % cells][(y0 + 1) % cells], lattice[(x0 + 1) % cells][(y0 + 1) % cells]);
                    out[x][y] += Mth.lerp(ty, a, b) * amplitude;
                }
            }
            total += amplitude;
            amplitude *= 0.55F;
        }
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) {
                out[x][y] /= total;
            }
        }
        return out;
    }

    private static float smooth(float t) {
        return t * t * (3.0F - 2.0F * t);
    }
}
