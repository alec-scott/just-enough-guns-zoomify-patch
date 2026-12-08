package ttv.migami.jeg.vehicle.client;

import com.mojang.blaze3d.vertex.PoseStack;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import javax.annotation.Nullable;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelExtractionContext;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.util.LightCoordsUtil;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import ttv.migami.jeg.client.compat.ShaderPacks;
import ttv.migami.jeg.client.render.FarDraw;
import ttv.migami.jeg.network.EnemyContactsPayload;
import ttv.migami.jeg.vehicle.client.overlay.HudKit;
import ttv.migami.jeg.vehicle.client.overlay.VehicleHudOverlay;
import ttv.migami.jeg.vehicle.data.VehicleDataManager;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;

/**
 * The enemy contacts the server sends an aircraft crew once a second (EnemyContacts): enemy vehicles out to the aircraft's
 * seek range, most of them far beyond where this client has the world loaded.
 * <p>
 * Each contact is drawn as its vehicle's model (the lowest detail level), lit by the sky for the time of day. A far one is
 * pulled in towards the camera and shrunk by the same factor ({@link FarDraw}), so it covers the same pixels but sits inside
 * the fog shader packs draw at the chunk render distance. When this client has the real vehicle the stand-in follows it, and
 * it is drawn as the stand-in until it comes inside FarDraw's knee, where the pulling stops: there the stand-in and the real
 * vehicle are drawn at the same place and size, so the handover does not show. A HUD diamond with the range marks each
 * contact drawn this way; it turns red when the crew's lock is on it.
 * <p>
 * At most {@link #MAX_DRAWN} are drawn, nearest first, and only those in view. The contacts go when no packet has come for
 * {@link #EXPIRE_TICKS} ticks (the player left the aircraft, or the server stopped sending).
 */
public final class EnemyContactsClient {
    private static final int MAX_DRAWN = 16;
    private static final int MAX_MARKERS = 32;
    private static final int EXPIRE_TICKS = 50;
    /** Pulled in by less than this share: the real vehicle is drawn as itself. */
    private static final float PULL_EPSILON = 0.999F;
    private static final int FULL_SKY = LightCoordsUtil.pack(0, 15);
    private static final int MARK = 0xF0FFB04A;
    private static final int LOCKED = 0xF0FF4A4A;

    private static final Map<UUID, Contact> CONTACTS = new LinkedHashMap<>();
    private static final Map<UUID, VehicleEntity> DUMMIES = new HashMap<>();
    /** Vehicles drawn far this frame (stand-ins, and real vehicles drawn as their stand-in): lit by the sky alone. */
    private static final Set<VehicleEntity> FAR_DRAWN = Collections.newSetFromMap(new IdentityHashMap<>());
    private static final List<Drawn> DRAWN = new ArrayList<>();
    @Nullable
    private static ClientLevel dummyLevel;
    private static long ticks;
    private static long lastReceived = Long.MIN_VALUE / 2;
    private static int nextDummyId = -1_000_000;
    /** Measured: nanoseconds spent extracting and submitting stand-ins, frames, and stand-ins drawn. */
    public static long extractNanos, submitNanos, frames, drawnTotal;

    private EnemyContactsClient() {}

    public static final class Contact {
        public final int id;
        public final UUID uuid;
        public final Identifier kind;
        public final Vec3 position;
        public final float yaw;
        public final float height;
        @Nullable
        VehicleEntity real;

        Contact(EnemyContactsPayload.Entry entry, @Nullable Contact before) {
            this.id = entry.id();
            this.uuid = entry.uuid();
            Identifier parsed = Identifier.tryParse(entry.kind());
            this.kind = parsed == null ? Identifier.withDefaultNamespace("missing") : parsed;
            this.position = new Vec3(entry.x(), entry.y(), entry.z());
            this.yaw = entry.yaw();
            this.height = entry.height();
            this.real = before == null ? null : before.real;
        }
    }

    private record Drawn(EntityRenderState state, Vec3 position) {}

    public static void receive(EnemyContactsPayload payload) {
        Map<UUID, Contact> before = new HashMap<>(CONTACTS);
        CONTACTS.clear();
        for (EnemyContactsPayload.Entry entry : payload.contacts()) {
            CONTACTS.put(entry.uuid(), new Contact(entry, before.get(entry.uuid())));
        }
        DUMMIES.keySet().retainAll(CONTACTS.keySet());
        lastReceived = ticks;
    }

    /** The contacts now (empty unless this player crews an aircraft), for the HUD and checks. */
    public static List<Contact> contacts() {
        return List.copyOf(CONTACTS.values());
    }

    public static void tick(Minecraft mc) {
        ticks++;
        if (mc.level != dummyLevel) {
            DUMMIES.clear();
            dummyLevel = mc.level;
        }
        if (mc.level == null || mc.player == null || ticks - lastReceived > EXPIRE_TICKS) {
            clear();
            return;
        }
        if (CONTACTS.isEmpty()) {
            return;
        }
        // The real vehicles this client has, by uuid (the level is searched once a tick, not per frame).
        for (Contact contact : CONTACTS.values()) {
            if (contact.real != null && contact.real.isRemoved()) {
                contact.real = null;
            }
        }
        for (Entity entity : mc.level.entitiesForRendering()) {
            if (entity instanceof VehicleEntity vehicle) {
                Contact contact = CONTACTS.get(vehicle.getUUID());
                if (contact != null) {
                    contact.real = vehicle;
                }
            }
        }
    }

    public static void clear() {
        CONTACTS.clear();
        DUMMIES.clear();
        FAR_DRAWN.clear();
        DRAWN.clear();
    }

    /** Whether this vehicle is drawn far this frame (as a stand-in): its model is lit by the sky, not the blocks at its vertices. */
    public static boolean isFarDrawn(@Nullable VehicleEntity vehicle) {
        return vehicle != null && !FAR_DRAWN.isEmpty() && FAR_DRAWN.contains(vehicle);
    }

    /** A real vehicle this client has that is a contact beyond FarDraw's knee: drawn as its stand-in, so not as itself. */
    public static boolean coveredByStandIn(VehicleEntity vehicle, double cameraX, double cameraY, double cameraZ) {
        return !CONTACTS.isEmpty() && CONTACTS.containsKey(vehicle.getUUID())
                && FarDraw.scale(vehicle.getX() - cameraX, vehicle.getY() - cameraY, vehicle.getZ() - cameraZ) < PULL_EPSILON;
    }

    /** Where a contact is drawn this frame, or null when its real vehicle is drawn as itself. */
    @Nullable
    private static Vec3 drawnAt(Contact contact, Vec3 camera, float partialTick) {
        VehicleEntity real = contact.real;
        Vec3 at = real != null && !real.isRemoved() ? real.getPosition(partialTick) : contact.position;
        if (real != null && !real.isRemoved() && FarDraw.scale(at.subtract(camera)) >= PULL_EPSILON) {
            return null;
        }
        return at;
    }

    /** End of the level's extraction: the stand-ins in view, nearest first, turned into render states. */
    public static void extract(LevelExtractionContext context) {
        DRAWN.clear();
        FAR_DRAWN.clear();
        if (CONTACTS.isEmpty()) {
            return;
        }
        long start = System.nanoTime();
        Minecraft mc = Minecraft.getInstance();
        Camera camera = context.camera();
        Vec3 eye = camera.position();
        float partialTick = context.deltaTracker().getGameTimeDeltaPartialTick(false);
        Frustum frustum = context.levelState().cameraRenderState.cullFrustum;
        List<Contact> order = new ArrayList<>(CONTACTS.values());
        order.sort((a, b) -> Double.compare(a.position.distanceToSqr(eye), b.position.distanceToSqr(eye)));
        EntityRenderDispatcher dispatcher = mc.getEntityRenderDispatcher();
        for (Contact contact : order) {
            if (DRAWN.size() >= MAX_DRAWN) {
                break;
            }
            Vec3 at = drawnAt(contact, eye, partialTick);
            if (at == null || frustum != null && !frustum.isVisible(new AABB(at.x - 10.0D, at.y - 4.0D, at.z - 10.0D, at.x + 10.0D, at.y + 12.0D, at.z + 10.0D))) {
                continue;
            }
            VehicleEntity real = contact.real != null && !contact.real.isRemoved() ? contact.real : null;
            VehicleEntity drawn = real != null ? real : dummy(contact, mc.level);
            if (drawn == null) {
                continue;
            }
            if (real == null) {
                drawn.snapTo(at.x, at.y, at.z, contact.yaw, 0.0F);
                drawn.yRotO = contact.yaw;
                drawn.xRotO = 0.0F;
                drawn.xo = drawn.xOld = at.x;
                drawn.yo = drawn.yOld = at.y;
                drawn.zo = drawn.zOld = at.z;
            }
            EntityRenderState state;
            try {
                EntityRenderer<? super VehicleEntity, ?> renderer = dispatcher.getRenderer(drawn);
                state = renderer.createRenderState(drawn, partialTick);
            } catch (RuntimeException e) {
                continue;
            }
            state.shadowPieces.clear();
            state.shadowRadius = 0.0F;
            state.outlineColor = 0;
            state.nameTag = null;
            if (real == null) {
                state.lightCoords = FULL_SKY;
            }
            state.distanceToCameraSq = at.distanceToSqr(eye);
            FAR_DRAWN.add(drawn);
            DRAWN.add(new Drawn(state, at));
        }
        extractNanos += System.nanoTime() - start;
        frames++;
        drawnTotal += DRAWN.size();
    }

    /** The stand-ins, submitted with the entities: each pulled in and shrunk by FarDraw around the camera. */
    public static void submit(LevelRenderContext context) {
        if (DRAWN.isEmpty() || ShaderPacks.renderingShadowPass()) {
            return;
        }
        long start = System.nanoTime();
        CameraRenderState camera = context.levelState().cameraRenderState;
        EntityRenderDispatcher dispatcher = Minecraft.getInstance().getEntityRenderDispatcher();
        Vec3 eye = camera.pos;
        for (Drawn drawn : DRAWN) {
            Vec3 relative = drawn.position.subtract(eye);
            float scale = FarDraw.scale(relative);
            PoseStack poseStack = new PoseStack();
            poseStack.translate(relative.x * scale, relative.y * scale, relative.z * scale);
            poseStack.scale(scale, scale, scale);
            try {
                dispatcher.submit(drawn.state, camera, 0.0D, 0.0D, 0.0D, poseStack, context.submitNodeCollector());
            } catch (RuntimeException ignored) {
                // A model that cannot be drawn here is left out rather than taking the frame down.
            }
        }
        submitNanos += System.nanoTime() - start;
    }

    /** A client-only copy of a contact's vehicle to draw: never added to the level. */
    @Nullable
    private static VehicleEntity dummy(Contact contact, @Nullable ClientLevel level) {
        if (level == null) {
            return null;
        }
        VehicleEntity dummy = DUMMIES.get(contact.uuid);
        if (dummy != null) {
            return dummy;
        }
        try {
            EntityType<?> type = BuiltInRegistries.ENTITY_TYPE.getValue(Identifier.parse(VehicleDataManager.get(contact.kind).defaults().entityType()));
            if (type.create(level, EntitySpawnReason.LOAD) instanceof VehicleEntity made) {
                // An id no server entity has, so nothing keyed by entity id (animation caches) is shared with a real one.
                made.setId(nextDummyId--);
                dummy = made;
            }
        } catch (RuntimeException ignored) {
            dummy = null;
        }
        if (dummy != null) {
            DUMMIES.put(contact.uuid, dummy);
        }
        return dummy;
    }

    /**
     * The HUD's contact markers, for a crew member of an aircraft: a diamond of dots on each contact drawn far, with its range
     * beneath, red when this vehicle's lock (seek key or hold-fire) is on it. Drawn in the HUD's own smooth dots and font.
     */
    public static void renderHud(GuiGraphicsExtractor g, Minecraft mc, VehicleEntity vehicle) {
        if (CONTACTS.isEmpty() || mc.level == null) {
            return;
        }
        float partialTick = mc.getDeltaTracker().getGameTimeDeltaPartialTick(false);
        Camera camera = mc.gameRenderer.getMainCamera();
        Vec3 eye = camera.position();
        int lockedContact = vehicle.missileLockContactId();
        Vec3 holdPoint = vehicle.holdLockTargetId() < 0 && vehicle.holdLockProgress() > 0 ? vehicle.holdLockPoint() : null;
        boolean pod = vehicle.isJetPodView(mc.player);
        float roll = !camera.isDetached() && !pod ? vehicle.cameraRoll(partialTick) * Mth.DEG_TO_RAD : 0.0F;
        float width = g.guiWidth();
        float height = g.guiHeight();
        float tanHalf = (float) Math.tan(Math.toRadians(camera.getFov() * 0.5D));
        float scale = HudKit.scale(mc);
        org.joml.Quaternionf inverse = camera.rotation().conjugate(new org.joml.Quaternionf());
        int shown = 0;
        java.util.List<float[]> labels = new java.util.ArrayList<>();
        java.util.List<Contact> order = new java.util.ArrayList<>(CONTACTS.values());
        order.sort(java.util.Comparator.comparingInt((Contact c) -> c.id == lockedContact ? 0 : 1)
                .thenComparingDouble(c -> c.position.distanceToSqr(eye)));
        for (Contact contact : order) {
            if (shown >= MAX_MARKERS) {
                break;
            }
            Vec3 at = drawnAt(contact, eye, partialTick);
            if (at == null) {
                continue;
            }
            Vec3 centre = at.add(0.0D, contact.height * 0.5D, 0.0D);
            org.joml.Vector3f local = new org.joml.Vector3f((float) (centre.x - eye.x), (float) (centre.y - eye.y), (float) (centre.z - eye.z));
            inverse.transform(local);
            if (local.z >= -0.5F) {
                continue;
            }
            float x = local.x / -local.z;
            float y = local.y / -local.z;
            if (roll != 0.0F) {
                float rx = x * Mth.cos(roll) - y * Mth.sin(roll);
                y = x * Mth.sin(roll) + y * Mth.cos(roll);
                x = rx;
            }
            float screenX = width * 0.5F + x / (tanHalf * width / height) * width * 0.5F;
            float screenY = height * 0.5F - y / tanHalf * height * 0.5F;
            if (screenX < -20.0F || screenY < -20.0F || screenX > width + 20.0F || screenY > height + 20.0F) {
                continue;
            }
            boolean locked = contact.id == lockedContact || holdPoint != null && holdPoint.distanceToSqr(contact.position.add(0.0D, contact.height * 0.5D, 0.0D)) < 4.0D;
            int colour = locked ? LOCKED : MARK;
            var pose = g.pose();
            pose.pushMatrix();
            pose.translate(screenX, screenY);
            pose.scale(scale, scale);
            diamond(g, 7, colour);
            var label = HudKit.hud(VehicleHudOverlay.lockRange(vehicle.position().distanceTo(centre)));
            float half = mc.font.width(label) * 0.5F * scale + 2.0F;
            float[] box = {screenX - half, screenY + 9.0F * scale, screenX + half, screenY + 21.0F * scale};
            // The nearest (and the locked) contact keeps its range when labels would overlap.
            boolean free = labels.stream().noneMatch(o -> box[0] < o[2] && o[0] < box[2] && box[1] < o[3] && o[1] < box[3]);
            if (free) {
                labels.add(box);
                HudKit.centred(g, mc.font, label, 0, 11, colour);
            }
            pose.popMatrix();
            shown++;
        }
    }

    /** A diamond of round dots, {@code radius} HUD units from the middle to each point. */
    private static void diamond(GuiGraphicsExtractor g, int radius, int colour) {
        int perSide = 4;
        for (int side = 0; side < 4; side++) {
            float ax = side == 0 ? 0 : side == 1 ? radius : side == 2 ? 0 : -radius;
            float ay = side == 0 ? -radius : side == 1 ? 0 : side == 2 ? radius : 0;
            float bx = side == 0 ? radius : side == 1 ? 0 : side == 2 ? -radius : 0;
            float by = side == 0 ? 0 : side == 1 ? radius : side == 2 ? 0 : -radius;
            for (int i = 0; i < perSide; i++) {
                float t = (float) i / perSide;
                HudKit.dot(g, Math.round(Mth.lerp(t, ax, bx)) - 1, Math.round(Mth.lerp(t, ay, by)) - 2, colour);
            }
        }
    }

    /** For checks: the contacts as text. */
    public static String describe() {
        StringBuilder out = new StringBuilder();
        for (Contact c : CONTACTS.values()) {
            out.append(String.format(Locale.ROOT, "%d %s %.1f %.1f %.1f real=%s; ", c.id, c.kind.getPath(), c.position.x, c.position.y, c.position.z,
                    c.real != null));
        }
        return out.toString();
    }
}
