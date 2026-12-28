package ttv.migami.jeg.vehicle.client.render;

import com.mojang.blaze3d.vertex.VertexConsumer;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.LightCoordsUtil;
import net.minecraft.util.Mth;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector3f;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;

/**
 * Lights a vehicle's model vertex by vertex. Minecraft draws an entity with one light value, read at its origin, so a
 * vehicle half in a hangar was lit wholly as daylight, the half under the roof as bright as the cab in the sun, or wholly
 * dark with only its origin under cover. Shader packs make it plain: Photon's interiors are far darker than vanilla's
 * (played 2026-11-26, the FSV-6 nosed into a stone hangar).
 *
 * <p>Each vertex takes the sky light of the block it is in; a vertex inside a solid block (a wheel sunk into the ground, a
 * hull through a wall) takes the brightest of the open blocks round it. Block light keeps the vehicle's own (the
 * renderer's: the FSV-6 room lamp, LambDynamicLights at the origin) unless the vertex's block is brighter, so lamps
 * still light the whole vehicle as before.
 *
 * <p>GeckoLib transforms each vertex by the pose before handing it on, and an entity's pose is relative to the camera, so
 * a vertex's world position is the camera's position plus the vertex's.
 *
 * <p>A walk-in cabin's lamp ({@link AircraftLights#interiorLamp}) adds its block light inside the cabin, falling off
 * from the lamp as a torch's does. Its light is not whole levels: a light value's low four bits are a fraction of a
 * level, which the lightmap and shader packs both blend, so it fades smoothly. Near the camera, the main pass also cuts
 * the cabin's long faces (a ceiling, a wall) into cells half a block across: a face's light is only set at its corners,
 * so a ceiling with its corners all as far from the lamp would have been lit evenly, with no brighter patch over the
 * lamp.
 */
final class VehicleVertexLight implements VertexConsumer {
    private final VertexConsumer delegate;
    private final Level level;
    private final double cameraX;
    private final double cameraY;
    private final double cameraZ;
    private final int vehicleBlock;
    private final int vehicleSky;
    /** Packed light per block position, for this draw: neighbouring vertices share blocks. */
    private final Long2IntOpenHashMap cache;
    private final LightGrid grid;
    private final int generation;

    // Adjacent aircraft vertices repeatedly sample the same small volume. Tag entries by draw
    // and check the full position so a wrap or collision can only cause another world lookup.
    private static final class LightGrid {
        static final ThreadLocal<LightGrid> LOCAL = ThreadLocal.withInitial(LightGrid::new);
        final long[] keys = new long[1 << 15];
        final int[] stamps = new int[keys.length];
        final int[] values = new int[keys.length];
        int draw;

        int next() {
            if (++draw == 0) {
                java.util.Arrays.fill(stamps, 0);
                draw = 1;
            }
            return draw;
        }
    }
    private final BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
    private final BlockPos.MutableBlockPos neighbour = new BlockPos.MutableBlockPos();
    private float x;
    private float y;
    private float z;

    /** The cabin's lamp while lit, or null; and from the frame vertices arrive in to the model's own, where it is. */
    @org.jetbrains.annotations.Nullable private final AircraftLights.InteriorLamp lamp;
    @org.jetbrains.annotations.Nullable private final Matrix4f toModel;
    /** Whether to cut the cabin's long faces into cells (the main pass, near the camera). */
    private final boolean cells;
    private final Vector3f modelAt = new Vector3f();
    private final int scorchedWings;

    private static int scorchedWings(VehicleEntity vehicle) {
        if (vehicle == null || vehicle.brokenPartMask() == 0 || !vehicle.vehicleDataId().getPath().equals("a10")) return 0;
        int sides = 0;
        var parts = vehicle.vehicleData().defaults().obb().breakableParts();
        for (int bits = vehicle.brokenPartMask(); bits != 0; bits &= bits - 1) {
            int slot = Integer.numberOfTrailingZeros(bits);
            if (slot >= parts.size()) break;
            var part = parts.get(slot);
            if (part.effect() == ttv.migami.jeg.vehicle.data.subdata.OBBInfo.Effect.ROLL) {
                sides |= part.x() > 0 ? 1 : 2;
            }
        }
        return sides;
    }

    private int scorch(int colour, float x, float y, float z) {
        this.toModel.transformPosition(x, y, z, this.modelAt);
        // GeckoLib mirrors the model X axis. The exposed A-10 wing ribs are three blocks off centre.
        if ((this.scorchedWings & (this.modelAt.x < 0 ? 1 : 2)) == 0) return colour;
        float dx = Math.abs(this.modelAt.x) - 3.04F;
        float dy = this.modelAt.y - 2.3F;
        float dz = this.modelAt.z - 0.4F;
        float d = dx * dx + dy * dy + 0.32F * dz * dz;
        if (d >= 3F) return colour;
        float shade = 0.14F + 0.86F * d / 3F;
        int r = Math.round(((colour >> 16) & 255) * shade);
        int g = Math.round(((colour >> 8) & 255) * shade);
        int b = Math.round((colour & 255) * shade);
        return (colour & 0xff000000) | r << 16 | g << 8 | b;
    }

    private VehicleVertexLight(VertexConsumer delegate, Level level, Vec3 camera, int vehicleLight,
                               @org.jetbrains.annotations.Nullable AircraftLights.InteriorLamp lamp,
                               @org.jetbrains.annotations.Nullable Matrix4fc model, boolean cells, boolean indexed, int scorchedWings) {
        this.delegate = delegate;
        this.level = level;
        this.cameraX = camera.x;
        this.cameraY = camera.y;
        this.cameraZ = camera.z;
        this.vehicleBlock = LightCoordsUtil.block(vehicleLight);
        this.vehicleSky = LightCoordsUtil.sky(vehicleLight);
        grid = indexed ? LightGrid.LOCAL.get() : null;
        generation = indexed ? grid.next() : 0;
        cache = indexed ? null : new Long2IntOpenHashMap();
        if (cache != null) cache.defaultReturnValue(-1);
        this.lamp = model == null ? null : lamp;
        this.scorchedWings = scorchedWings;
        this.toModel = this.lamp == null && scorchedWings == 0 ? null : new Matrix4f(model).invert();
        // Cells only where they show: the lamp within LAMP_CELL_DISTANCE of the camera.
        boolean near = false;
        if (this.lamp != null && cells) {
            Vector3f at = new Matrix4f(model).transformPosition(new Vector3f(this.lamp.x(), this.lamp.y(), this.lamp.z()));
            near = at.lengthSquared() < LAMP_CELL_DISTANCE * LAMP_CELL_DISTANCE;
        }
        this.cells = near;
    }

    /** A cabin's long faces are cut into cells this long (blocks) while its lamp is within this many blocks of the camera. */
    private static final float LAMP_CELL = 0.5F;
    private static final float LAMP_CELL_DISTANCE = 24.0F;
    /** At most this many cells along a face's side. */
    private static final int MAX_CELLS = 16;

    /** How long (ticks) a vehicle found evenly lit is drawn with that one light before it is looked at vertex by vertex again. */
    static final int RECHECK_TICKS = 4;
    /**
     * Vehicles whose last vertex-by-vertex pass found one light everywhere (the usual case, out in the open): drawn with
     * that light, as GeckoLib draws any entity, until something could have changed it. Render thread only.
     */
    private static final java.util.Map<VehicleEntity, Even> EVEN = new java.util.WeakHashMap<>();

    /** The light every vertex had, and what it was found under: the vehicle's block, heading and own light. */
    private record Even(int packed, int untilTick, long blockPos, int heading, int vehicleLight) {
        boolean holds(VehicleEntity vehicle, int vehicleLight) {
            return vehicle.tickCount < this.untilTick && vehicleLight == this.vehicleLight
                    && vehicle.blockPosition().asLong() == this.blockPos && headingStep(vehicle) == this.heading;
        }
    }

    /** The heading in 10-degree steps: turning moves the model's vertices into other blocks. */
    private static int headingStep(VehicleEntity vehicle) {
        return Mth.floor(Mth.wrapDegrees(vehicle.getYRot()) / 10.0F);
    }

    /** One draw of a vehicle's model: the buffer to write to and the light to give GeckoLib. */
    static final class Draw {
        private final VertexConsumer consumer;
        private final int light;
        private final VehicleVertexLight lit;
        private final VehicleEntity vehicle;
        private final int vehicleLight;

        private Draw(VertexConsumer consumer, int light, VehicleVertexLight lit, VehicleEntity vehicle, int vehicleLight) {
            this.consumer = consumer;
            this.light = light;
            this.lit = lit;
            this.vehicle = vehicle;
            this.vehicleLight = vehicleLight;
        }

        VertexConsumer consumer() {
            return this.consumer;
        }

        int light() {
            return this.light;
        }

        /** After a layer's draw (the glass): it only covers part of the model, so it can't say the whole is even. */
        void end() {
        }

        /**
         * After the main pass, which draws the whole model: if every vertex had the same light, remember it for
         * {@link #RECHECK_TICKS} ticks; otherwise keep lighting vertex by vertex.
         */
        void endWholeModel() {
            if (this.lit == null || this.vehicle == null) {
                return;
            }
            if (this.lit.even()) {
                EVEN.put(this.vehicle, new Even(this.lit.first, this.vehicle.tickCount + RECHECK_TICKS,
                        this.vehicle.blockPosition().asLong(), headingStep(this.vehicle), this.vehicleLight));
            } else {
                EVEN.remove(this.vehicle);
            }
        }
    }

    /**
     * How to draw a vehicle's model: lit vertex by vertex, or with one light where that changes nothing. One light is
     * used for a full-bright draw (the assembling screen), with no world (a vehicle drawn on a screen), in Iris's shadow
     * pass (which keeps depth, not lighting), and while the vehicle's last full pass found the same light at every
     * vertex (re-checked every {@link #RECHECK_TICKS} ticks and whenever it moves to another block, turns or its own
     * light changes). Measured 2026-11-26 without shaders, where the CPU sets the pace: the per-vertex lookups were 18%
     * of the render thread with the ArmourTest fleet in view.
     *
     * <p>The vehicle's cabin lamp, while it is lit ({@code lamp}, in the model's frame, which {@code model} takes to the
     * camera's), lights its cabin. With {@code cells} (the main pass, which draws the whole model), the cabin's long
     * faces near the camera are cut into cells so the lamp's light falls off across them.
     */
    static Draw begin(VertexConsumer buffer, Vec3 camera, int vehicleLight, VehicleEntity vehicle,
                      @org.jetbrains.annotations.Nullable AircraftLights.InteriorLamp lamp,
                      @org.jetbrains.annotations.Nullable Matrix4fc model, boolean cells) {
        Level level = Minecraft.getInstance().level;
        if (level == null || camera == null || vehicleLight == LightCoordsUtil.FULL_BRIGHT
                || ttv.migami.jeg.vehicle.client.EnemyContactsClient.isFarDrawn(vehicle)
                || VehicleDrawCulling.shadowPassLight && ttv.migami.jeg.client.compat.ShaderPacks.renderingShadowPass()) {
            return new Draw(buffer, vehicleLight, null, null, vehicleLight);
        }
        boolean lampLit = lamp != null && model != null;
        int scorch = model == null ? 0 : scorchedWings(vehicle);
        if (!lampLit && scorch == 0 && vehicle != null && VehicleDrawCulling.evenLight) {
            Even even = EVEN.get(vehicle);
            if (even != null && even.holds(vehicle, vehicleLight)) {
                VehicleDrawCulling.evenDraws++;
                return new Draw(buffer, even.packed(), null, null, vehicleLight);
            }
        }
        VehicleVertexLight lit = new VehicleVertexLight(buffer, level, camera, vehicleLight, lamp, model, cells,
                vehicle instanceof ttv.migami.jeg.vehicle.entity.Ac130Entity, scorch);
        // A lit cabin is never evenly lit: not remembered as even.
        return new Draw(lit, vehicleLight, lit, lampLit ? null : vehicle, vehicleLight);
    }

    /** The first light found this draw, and whether any other was. */
    private int first = -1;
    private boolean mixed;

    private boolean even() {
        return this.first != -1 && !this.mixed;
    }

    /**
     * A vertex's light is looked up a little way out along its face's normal, so a face lying on a block's edge reads the
     * block it faces; and a coordinate within {@code SNAP} of a block edge is taken as on it. Vertices come relative to
     * the camera, so one on an edge came out a hair either side of it as the camera moved, and read the block inside or
     * outside by turns: a grid-aligned vehicle (the FSV-6 deployed, its walls on block edges) flickered as the player
     * walked round it (the user's reports, 2026-12-03).
     */
    private static final float NORMAL_OFFSET = 0.05F;
    private static final double SNAP = 1.0E-3;

    private static int block(double at) {
        return Mth.floor(at + SNAP);
    }

    private int lightAt(float vx, float vy, float vz) {
        int x = block(cameraX + vx), y = block(cameraY + vy), z = block(cameraZ + vz);
        long key = BlockPos.asLong(x, y, z);
        int slot = (x & 63) | ((z & 31) << 6) | ((y & 15) << 11);
        if (grid != null) {
            if (grid.stamps[slot] == generation && grid.keys[slot] == key) return grid.values[slot];
        } else {
            int hit = cache.get(key);
            if (hit != -1) return hit;
        }
        cursor.set(x, y, z);
        int packed;
        int sky;
        int block;
        if (this.level.getBlockState(this.cursor).isSolidRender()) {
            // Inside a solid block, whose own light is nothing: the brightest open block round it.
            sky = -1;
            block = 0;
            for (Direction direction : Direction.values()) {
                this.neighbour.setWithOffset(this.cursor, direction);
                if (this.level.getBlockState(this.neighbour).isSolidRender()) {
                    continue;
                }
                sky = Math.max(sky, this.level.getBrightness(LightLayer.SKY, this.neighbour));
                block = Math.max(block, this.level.getBrightness(LightLayer.BLOCK, this.neighbour));
            }
            if (sky < 0) {
                // Buried on every side: keep the vehicle's own.
                sky = this.vehicleSky;
            }
        } else {
            sky = this.level.getBrightness(LightLayer.SKY, this.cursor);
            block = this.level.getBrightness(LightLayer.BLOCK, this.cursor);
        }
        packed = LightCoordsUtil.pack(Math.max(block, this.vehicleBlock), sky);
        if (grid != null) {
            grid.keys[slot] = key;
            grid.stamps[slot] = generation;
            grid.values[slot] = packed;
        } else {
            cache.put(key, packed);
        }
        if (this.first == -1) {
            this.first = packed;
        } else if (packed != this.first) {
            this.mixed = true;
        }
        return packed;
    }

    /** As {@link #litAt(float, float, float)}, the world's light read off the face, along its normal. */
    private int litAt(float vx, float vy, float vz, float nx, float ny, float nz) {
        int packed = this.lightAt(vx + nx * NORMAL_OFFSET, vy + ny * NORMAL_OFFSET, vz + nz * NORMAL_OFFSET);
        return this.withLamp(packed, vx, vy, vz);
    }

    /** The light at a vertex: the world's ({@link #lightAt}), raised by the cabin lamp's inside the cabin. */
    private int litAt(float vx, float vy, float vz) {
        return this.withLamp(this.lightAt(vx, vy, vz), vx, vy, vz);
    }

    private int withLamp(int packed, float vx, float vy, float vz) {
        if (this.lamp == null) {
            return packed;
        }
        this.toModel.transformPosition(vx, vy, vz, this.modelAt);
        float lamp = this.lamp.lightAt(this.modelAt.x, this.modelAt.y, this.modelAt.z);
        // Sixteenths of a level: the block half of a light value is the level times 16.
        int units = Math.round(Math.min(lamp, 15.0F) * 16.0F);
        return units > (packed & 0xFFFF) ? (packed & 0xFFFF0000) | units : packed;
    }

    /** The quad being gathered, on the cell path: positions, texture coordinates, and its first vertex's other values. */
    private final float[] quad = new float[12];
    private final float[] quadUv = new float[8];
    private int quadColour;
    private int quadOverlay;
    private float quadNx;
    private float quadNy;
    private float quadNz;
    private int quadCount;
    private final int[] gridLight = new int[(MAX_CELLS + 1) * (MAX_CELLS + 1)];
    private final float[] gridAt = new float[(MAX_CELLS + 1) * (MAX_CELLS + 1) * 5];

    @Override
    public void addVertex(float x, float y, float z, int colour, float u, float v, int overlay, int light,
                          float normalX, float normalY, float normalZ) {
        if (this.scorchedWings != 0) colour = this.scorch(colour, x, y, z);
        if (!this.cells) {
            this.delegate.addVertex(x, y, z, colour, u, v, overlay, this.litAt(x, y, z, normalX, normalY, normalZ),
                    normalX, normalY, normalZ);
            return;
        }
        int i = this.quadCount;
        this.quad[i * 3] = x;
        this.quad[i * 3 + 1] = y;
        this.quad[i * 3 + 2] = z;
        this.quadUv[i * 2] = u;
        this.quadUv[i * 2 + 1] = v;
        if (i == 0) {
            this.quadColour = colour;
            this.quadOverlay = overlay;
            this.quadNx = normalX;
            this.quadNy = normalY;
            this.quadNz = normalZ;
        }
        if (++this.quadCount == 4) {
            this.quadCount = 0;
            this.flushQuad();
        }
    }

    /**
     * A quad on the cell path: a flat one longer than a cell, in the cabin, is drawn as a grid of cells laid on it, each
     * corner lit; any other as it came, lit at its corners. Every cell carries the quad's colour, normal and overlay.
     */
    private void flushQuad() {
        float[] p = this.quad;
        float edgeU = Mth.sqrt(square(p[3] - p[0]) + square(p[4] - p[1]) + square(p[5] - p[2]));
        float edgeV = Mth.sqrt(square(p[9] - p[0]) + square(p[10] - p[1]) + square(p[11] - p[2]));
        int nu = Math.min(MAX_CELLS, Math.max(1, (int) Math.ceil(edgeU / LAMP_CELL)));
        int nv = Math.min(MAX_CELLS, Math.max(1, (int) Math.ceil(edgeV / LAMP_CELL)));
        boolean cut = (nu > 1 || nv > 1) && this.flat() && this.inCabin();
        if (!cut) {
            for (int i = 0; i < 4; i++) {
                this.delegate.addVertex(p[i * 3], p[i * 3 + 1], p[i * 3 + 2], this.quadColour, this.quadUv[i * 2], this.quadUv[i * 2 + 1],
                        this.quadOverlay, this.litAt(p[i * 3], p[i * 3 + 1], p[i * 3 + 2], this.quadNx, this.quadNy, this.quadNz),
                        this.quadNx, this.quadNy, this.quadNz);
            }
            return;
        }
        // The grid's points, laid bilinearly on the quad (flat, so they stay on it), each lit once.
        int side = nu + 1;
        for (int j = 0; j <= nv; j++) {
            float t = j / (float) nv;
            for (int i = 0; i <= nu; i++) {
                float s = i / (float) nu;
                float w0 = (1 - s) * (1 - t);
                float w1 = s * (1 - t);
                float w2 = s * t;
                float w3 = (1 - s) * t;
                int q = j * side + i;
                float x = w0 * p[0] + w1 * p[3] + w2 * p[6] + w3 * p[9];
                float y = w0 * p[1] + w1 * p[4] + w2 * p[7] + w3 * p[10];
                float z = w0 * p[2] + w1 * p[5] + w2 * p[8] + w3 * p[11];
                this.gridAt[q * 5] = x;
                this.gridAt[q * 5 + 1] = y;
                this.gridAt[q * 5 + 2] = z;
                this.gridAt[q * 5 + 3] = w0 * this.quadUv[0] + w1 * this.quadUv[2] + w2 * this.quadUv[4] + w3 * this.quadUv[6];
                this.gridAt[q * 5 + 4] = w0 * this.quadUv[1] + w1 * this.quadUv[3] + w2 * this.quadUv[5] + w3 * this.quadUv[7];
                this.gridLight[q] = this.litAt(x, y, z, this.quadNx, this.quadNy, this.quadNz);
            }
        }
        // Each cell's corners in the quad's own order: (s, t), (s+1, t), (s+1, t+1), (s, t+1).
        for (int j = 0; j < nv; j++) {
            for (int i = 0; i < nu; i++) {
                this.gridVertex(j * side + i);
                this.gridVertex(j * side + i + 1);
                this.gridVertex((j + 1) * side + i + 1);
                this.gridVertex((j + 1) * side + i);
            }
        }
        VehicleDrawCulling.lampCells += nu * nv;
    }

    private void gridVertex(int q) {
        this.delegate.addVertex(this.gridAt[q * 5], this.gridAt[q * 5 + 1], this.gridAt[q * 5 + 2], this.quadColour,
                this.gridAt[q * 5 + 3], this.gridAt[q * 5 + 4], this.quadOverlay, this.gridLight[q], this.quadNx, this.quadNy, this.quadNz);
    }

    /** The quad's fourth corner lies in the plane of the other three (within a hair): laid cells stay on it. */
    private boolean flat() {
        float[] p = this.quad;
        float ax = p[3] - p[0], ay = p[4] - p[1], az = p[5] - p[2];
        float bx = p[9] - p[0], by = p[10] - p[1], bz = p[11] - p[2];
        float nx = ay * bz - az * by, ny = az * bx - ax * bz, nz = ax * by - ay * bx;
        float length = Mth.sqrt(nx * nx + ny * ny + nz * nz);
        if (length < 1.0E-8F) {
            return false;
        }
        float d = ((p[6] - p[0]) * nx + (p[7] - p[1]) * ny + (p[8] - p[2]) * nz) / length;
        return Math.abs(d) < 0.002F;
    }

    /** Some corner of the quad is in the lamp's cabin. */
    private boolean inCabin() {
        for (int i = 0; i < 4; i++) {
            this.toModel.transformPosition(this.quad[i * 3], this.quad[i * 3 + 1], this.quad[i * 3 + 2], this.modelAt);
            if (this.lamp.inside(this.modelAt.x, this.modelAt.y, this.modelAt.z)) {
                return true;
            }
        }
        return false;
    }

    private static float square(float v) {
        return v * v;
    }

    @Override
    public VertexConsumer addVertex(float x, float y, float z) {
        this.x = x;
        this.y = y;
        this.z = z;
        this.delegate.addVertex(x, y, z);
        return this;
    }

    @Override
    public VertexConsumer setColor(int r, int g, int b, int a) {
        if (this.scorchedWings != 0) return this.setColor(a << 24 | r << 16 | g << 8 | b);
        this.delegate.setColor(r, g, b, a);
        return this;
    }

    @Override
    public VertexConsumer setColor(int colour) {
        this.delegate.setColor(this.scorchedWings == 0 ? colour : this.scorch(colour, this.x, this.y, this.z));
        return this;
    }

    @Override
    public VertexConsumer setUv(float u, float v) {
        this.delegate.setUv(u, v);
        return this;
    }

    @Override
    public VertexConsumer setUv1(int u, int v) {
        this.delegate.setUv1(u, v);
        return this;
    }

    @Override
    public VertexConsumer setUv2(int u, int v) {
        int light = this.litAt(this.x, this.y, this.z);
        this.delegate.setUv2(light & 0xFFFF, light >>> 16);
        return this;
    }

    @Override
    public VertexConsumer setNormal(float x, float y, float z) {
        this.delegate.setNormal(x, y, z);
        return this;
    }

    @Override
    public VertexConsumer setLineWidth(float width) {
        this.delegate.setLineWidth(width);
        return this;
    }
}
