package ttv.migami.jeg.vehicle.client.render;

import com.geckolib.renderer.base.BoneSnapshots;
import com.geckolib.renderer.base.RenderPassInfo;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Mth;
import java.util.Map;
import java.util.WeakHashMap;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;
import ttv.migami.jeg.Reference;
import ttv.migami.jeg.vehicle.client.resource.VehiclePaintTextures;
import ttv.migami.jeg.vehicle.client.resource.VehicleGlassTextures;
import ttv.migami.jeg.vehicle.entity.Ac130Entity;

public final class Ac130Renderer extends AbstractVehicleGeoRenderer<Ac130Entity> {
    private static final Identifier MESH = Reference.id("models/mesh/ac130.bin");
    private static final Identifier MESH_LOD1 = Reference.id("models/mesh/ac130_lod1.bin");
    private static final Identifier MESH_LOD2 = Reference.id("models/mesh/ac130_lod2.bin");
    private static final Identifier TEXTURE = Reference.id("textures/entity/vehicle/ac130.png");
    private static final Identifier GLASS = Reference.id("textures/entity/vehicle/ac130_glass.png");

    // Radius in model pixels and half angle in degrees at the root, shoulder and tip of a blade.
    private static final float[] BLADE_RADIUS = {3.5F, 11.1F, 31F, 35.1F};
    private static final float[] HALF_ANGLE = {34.439F, 25.101F, 9.522F, 5.695F};

    public Ac130Renderer(EntityRendererProvider.Context context) {
        super(context, new VehicleGeoModel());
        this.withRenderLayer(new Ac130CockpitLayer<>(this));
    }

    private static final String[] PROPS = {"propeller_left_inner", "propeller_right_inner",
            "propeller_left_outer", "propeller_right_outer"};
    private static final Map<VehicleEntity, PropPose> PROP_POSES = new WeakHashMap<>();

    private static final class Propeller {
        private final int index;
        private float phase;
        private float previousRate;
        private float rate;
        private float previousBlur;
        private float blur;
        private float engagement;
        private boolean broken;
        private boolean windmilling;

        Propeller(int index) {
            this.index = index;
            phase = index * 23F;
        }

        void advance(int elapsed, float spool, float throttle, float windmill, boolean broken, float airspeed) {
            this.broken = broken;
            engagement = Ac130Props.engagement(spool, index);
            float target = Ac130Props.targetRate(index, spool, throttle, windmill, broken);
            windmilling = broken || target <= windmill;
            float disc = Ac130Props.disc(target, airspeed);
            while (elapsed > 0) {
                if (previousRate == target && rate == target && previousBlur == disc && blur == disc) {
                    phase = (float) ((phase + elapsed * (double) rate) % 360D);
                    break;
                }
                phase = angle(1F) % 360F;
                previousRate = rate;
                rate += Math.clamp(target - rate, -1F, 1F);
                previousBlur = blur;
                blur += Math.clamp(disc - blur, -.065F, .065F);
                elapsed--;
            }
        }

        Ac130Props.Snapshot snapshot() {
            return new Ac130Props.Snapshot(rate, engagement, blur, broken, windmilling);
        }

        float angle(float partialTick) {
            return phase + partialTick * (previousRate + .5F * partialTick * (rate - previousRate));
        }

        float blur(float partialTick) {
            return previousBlur + partialTick * (blur - previousBlur);
        }

        // Integrate a full-width blade over a shutter interval. Adjacent blades repeat at 90 degrees.
        static float coverage(float offset, float halfBlade, float exposure) {
            float span = Math.min(2F * halfBlade, exposure);
            float edge = halfBlade + exposure * .5F;
            float own = Math.clamp(edge - offset, 0F, span);
            float adjacent = Math.max(0F, edge + offset - 90F);
            return (own + adjacent) / exposure;
        }
    }

    private static final class PropPose {
        final Ac130Flaps flaps = new Ac130Flaps();
        final Propeller[] props = {new Propeller(0), new Propeller(1), new Propeller(2), new Propeller(3)};
        int tick = -1;
        int touchdownTick = -100;
        int gearMotorTick = -100;
        int gearLockTick = -100;
        float gear;
        float roll;
        float lastRollStep, lastPitchStep, lastYawStep;
        boolean grounded;
        float compression;
        double descent;
        double x, y, z;
        float wheelPhase, wheelStep;
        SurfaceAngles previous = new SurfaceAngles(0F, 0F, 0F);
        SurfaceAngles current = previous;
    }

    private static final String[] TIRES = {"tire_nose", "tire_left_front", "tire_right_front",
            "tire_left_rear", "tire_right_rear"};

    private static PropPose motion(VehicleEntity vehicle) {
        PropPose pose = PROP_POSES.computeIfAbsent(vehicle, ignored -> new PropPose());
        if (pose.tick == vehicle.tickCount) return pose;
        int elapsed = pose.tick < 0 ? 1 : vehicle.tickCount - pose.tick;
        if (elapsed == 1 && pose.tick >= 0 && !pose.grounded && vehicle.onGround()) {
            pose.touchdownTick = vehicle.tickCount;
            pose.compression = Mth.clamp((float) -pose.descent * 9F, 0F, 3F);
        }
        float gear = vehicle.jetGear();
        if (pose.tick >= 0 && elapsed == 1 && gear != pose.gear) {
            if (pose.gear == 0F || pose.gear == 1F) pose.gearMotorTick = vehicle.tickCount;
            if (gear == 0F || gear == 1F) pose.gearLockTick = vehicle.tickCount;
        }
        pose.previous = pose.current;
        boolean sampled = elapsed == 1 && pose.tick >= 0;
        float rollStep = sampled ? Mth.wrapDegrees(vehicle.roll() - pose.roll) : 0F;
        float pitchStep = sampled ? vehicle.getXRot() - vehicle.xRotO : 0F;
        float yawStep = sampled ? Mth.wrapDegrees(vehicle.getYRot() - vehicle.yRotO) : 0F;
        // Observer packets can advance two ticks of rotation at once.
        float rollRate = sampled ? (rollStep + pose.lastRollStep) * .5F : 0F;
        float pitchRate = sampled ? (pitchStep + pose.lastPitchStep) * .5F : 0F;
        float yawRate = sampled ? (yawStep + pose.lastYawStep) * .5F : 0F;
        pose.current = new SurfaceAngles(
                deflection(pose.previous.aileron(), rollRate * 16F, -25F, 25F),
                deflection(pose.previous.elevator(), pitchRate * (pitchRate < 0F ? 16F : 6F), -40F, 15F),
                deflection(pose.previous.rudder(), yawRate * 12F, -35F, 35F));
        pose.lastRollStep = rollStep;
        pose.lastPitchStep = pitchStep;
        pose.lastYawStep = yawStep;
        pose.roll = vehicle.roll();
        pose.gear = gear;
        boolean continuous = pose.tick >= 0 && elapsed == 1;
        pose.wheelPhase = (pose.wheelPhase + pose.wheelStep) % 360F;
        double distance = Math.hypot(vehicle.getX() - pose.x, vehicle.getZ() - pose.z);
        pose.wheelStep = continuous && vehicle.onGround() && distance < 6D
                ? (float) Math.min(40D, Math.toDegrees(distance / .55D)) : 0F;
        pose.descent = continuous ? vehicle.getY() - pose.y : 0D;
        pose.flaps.advance(vehicle, elapsed, pose.descent);
        pose.x = vehicle.getX();
        pose.y = vehicle.getY();
        pose.z = vehicle.getZ();
        pose.tick = vehicle.tickCount;
        pose.grounded = vehicle.onGround();
        double speed = vehicle.getDeltaMovement().length();
        float windmill = Ac130Props.windmillRate(speed, vehicle.jetTopSpeed());
        float airspeed = pose.grounded ? 0F : (float) Math.max(speed, Math.abs(vehicle.clientForwardSpeed()));
        float spool = vehicle.jetSpool();
        float throttle = vehicle.jetThrottle();
        for (int i = 0; i < pose.props.length; i++) {
            pose.props[i].advance(elapsed, spool, throttle, windmill, Ac130Props.broken(vehicle, i), airspeed);
        }
        return pose;
    }

    public record SurfaceAngles(float aileron, float elevator, float rudder) {
        public float leftAileron() { return aileron > 0F ? aileron * .6F : aileron; }
        public float rightAileron() { return aileron < 0F ? -aileron * .6F : -aileron; }
    }

    private static float deflection(float previous, float demand, float min, float max) {
        return Mth.lerp(.35F, previous, Mth.clamp(demand, min, max));
    }

    public static SurfaceAngles surfaceAngles(VehicleEntity vehicle, float partialTick) {
        PropPose pose = motion(vehicle);
        return new SurfaceAngles(Mth.lerp(partialTick, pose.previous.aileron(), pose.current.aileron()),
                Mth.lerp(partialTick, pose.previous.elevator(), pose.current.elevator()),
                Mth.lerp(partialTick, pose.previous.rudder(), pose.current.rudder()));
    }

    public static float propDegreesPerTick(VehicleEntity vehicle, int engine) {
        return motion(vehicle).props[engine].rate;
    }

    /** The state the propeller sound is built from: the numbers the blades are drawn with. */
    public static Ac130Props.Snapshot propSnapshot(VehicleEntity vehicle, int engine) {
        return motion(vehicle).props[engine].snapshot();
    }

    public static float propAngle(VehicleEntity vehicle, int engine, float partialTick) {
        return motion(vehicle).props[engine].angle(partialTick);
    }

    public static int lastTouchdownTick(VehicleEntity vehicle) {
        return motion(vehicle).touchdownTick;
    }

    public static int lastGearMotorStartTick(VehicleEntity vehicle) {
        return motion(vehicle).gearMotorTick;
    }

    public static int lastGearLockTick(VehicleEntity vehicle) {
        return motion(vehicle).gearLockTick;
    }

    public static float wheelAngle(VehicleEntity vehicle, float partialTick) {
        PropPose pose = motion(vehicle);
        return pose.wheelPhase + pose.wheelStep * partialTick;
    }

    public static float flapTravel(VehicleEntity vehicle) {
        return flapTravel(vehicle, 1F);
    }

    public static float flapTravel(VehicleEntity vehicle, float partialTick) {
        return motion(vehicle).flaps.travel(partialTick);
    }

    public static float noseStrutOffset(VehicleEntity vehicle, float partialTick) {
        if (!vehicle.onGround() || vehicle.jetGear(partialTick) < .99F) return 0F;
        // With both tick poses level, interpolating their headings cannot raise the nose.
        if (vehicle.xRotO == 0F && vehicle.getXRot() == 0F
                && vehicle.roll(0F) == 0F && vehicle.roll() == 0F) return 0F;
        var transform = vehicle.localToWorld(partialTick);
        double rise = transform.m21() * 9.29;
        if (rise <= 0 || rise >= .40 || transform.m11() < .9) return 0F;
        PropPose pose = motion(vehicle);
        float contact = Mth.clamp((vehicle.tickCount - pose.touchdownTick + partialTick) / 3F, 0F, 1F);
        return (float) (-rise / transform.m11() * Mth.clamp((.40 - rise) / .15, 0, 1)) * contact;
    }

    public static float tireCompression(VehicleEntity vehicle, float partialTick) {
        PropPose pose = motion(vehicle);
        float age = vehicle.tickCount - pose.touchdownTick + partialTick;
        return pose.compression * Mth.clamp(age / 2F, 0F, 1F) * Mth.clamp((9F - age) / 7F, 0F, 1F);
    }

    static void posePropellers(BoneSnapshots snapshots, VehicleEntity vehicle, float partialTick) {
        float compression = tireCompression(vehicle, partialTick);
        float wheel = -wheelAngle(vehicle, partialTick) * Mth.DEG_TO_RAD;
        snapshots.ifPresent("gear_nose", bone -> bone.setTranslateY(16F * noseStrutOffset(vehicle, partialTick)));
        for (String tire : TIRES) {
            snapshots.ifPresent(tire, bone -> {
                bone.setRotX(wheel);
                bone.setTranslateY(compression);
            });
        }
        PropPose pose = motion(vehicle);
        for (int i = 0; i < PROPS.length; i++) {
            Propeller prop = pose.props[i];
            float angle = prop.angle(partialTick) * Mth.DEG_TO_RAD;
            snapshots.ifPresent(PROPS[i], bone -> bone.setRotZ(angle));
            if (prop.blur(partialTick) > 0F) {
                for (int blade = 1; blade <= 4; blade++) {
                    snapshots.ifPresent(PROPS[i] + "_detail_" + blade, bone -> bone.skipRender(true));
                }
            }
        }
    }

    static void poseLamps(BoneSnapshots snapshots, VehicleEntity vehicle, float partialTick) {
        float seconds = (vehicle.level().getGameTime() + partialTick) / 20.0F;
        var lights = AircraftLights.forVehicle(vehicle);
        var beacon = lights.lights().get(3);
        if (!AircraftLights.lampsOn(vehicle) || AircraftLights.flash(beacon, seconds, AircraftLights.seed(vehicle)) < .10F) {
            snapshots.ifPresent("beacon_dorsal", bone -> bone.skipRender(true));
            snapshots.ifPresent("beacon_ventral", bone -> bone.skipRender(true));
        }
        if (AircraftLights.searchlightLevel(vehicle, lights.searchlight(), partialTick) <= .01F) {
            snapshots.ifPresent("taxi_lens", bone -> bone.skipRender(true));
        }
    }

    static void poseGear(BoneSnapshots snapshots, float deployed) {
        float stowed = 1.0F - deployed;
        float noseRotation = Math.min(1.0F, stowed / 0.5167F) * -120.0F * Mth.DEG_TO_RAD;
        snapshots.ifPresent("gear_nose", bone -> bone.setRotX(noseRotation));
        snapshots.ifPresent("gear_main", bone -> bone.setTranslateY(stowed * 28.08F));
        snapshots.ifPresent("gear_leaf_left", bone -> bone.skipRender(deployed > .001F));
        snapshots.ifPresent("gear_leaf_right", bone -> bone.skipRender(deployed > .001F));
        float doorClose = Mth.clamp((stowed - 0.4917F) / 0.4F, 0.0F, 1.0F);
        float latch = Mth.clamp((stowed - 0.8917F) / 0.1083F, 0.0F, 1.0F);
        snapshots.ifPresent("gear_door_nose", bone -> {
            bone.setTranslateY(doorClose * 3.6F + latch * 1.44F);
            bone.setTranslateZ(-20.06F * doorClose);
        });
    }

    private static final Map<VehicleEntity, GunPose> GUN_POSES = new WeakHashMap<>();
    /** How far each recoiling barrel runs back (model px): the Bofors' short stroke, the M102's long one. */
    private static final float RECOIL_40 = 3.0F;
    private static final float RECOIL_105 = 9.0F;
    /** The M61s' barrel speed when firing (degrees a tick) and the ticks it takes to spool up. */
    private static final float ROTARY_RATE = 55.0F;
    private static final float ROTARY_SPOOL_TICKS = 6.0F;

    private static final class GunPose {
        final int[] shots = {-1, -1, -1, -1};
        final int[] shotTick = {-100, -100, -100, -100};
        float spin;
        float rate;
        int tick = -1;
    }

    private static GunPose guns(Ac130Entity vehicle) {
        GunPose pose = GUN_POSES.computeIfAbsent(vehicle, ignored -> new GunPose());
        if (pose.tick == vehicle.tickCount) return pose;
        int elapsed = pose.tick < 0 ? 1 : Math.max(1, vehicle.tickCount - pose.tick);
        for (int station = Ac130Entity.STATION_20; station <= Ac130Entity.STATION_105; station++) {
            int shots = vehicle.shots(station);
            if (pose.shots[station] >= 0 && shots != pose.shots[station]) pose.shotTick[station] = vehicle.tickCount;
            pose.shots[station] = shots;
        }
        boolean firing = vehicle.tickCount - pose.shotTick[Ac130Entity.STATION_20] <= 3;
        pose.spin = (pose.spin + pose.rate * elapsed) % 360F;
        pose.rate = Mth.approach(pose.rate, firing ? ROTARY_RATE : 0F, elapsed * ROTARY_RATE / ROTARY_SPOOL_TICKS * (firing ? 1F : .35F));
        pose.tick = vehicle.tickCount;
        return pose;
    }

    /** How far back a barrel is (0..1) this long after its shot: slammed back at once, run out again. */
    private static float recoil(GunPose pose, Ac130Entity vehicle, int station, float partialTick, float runOutTicks) {
        float age = vehicle.tickCount - pose.shotTick[station] + partialTick;
        if (age < 0F || age > runOutTicks + 1F) return 0F;
        return age < 1F ? age : 1F - Mth.clamp((age - 1F) / runOutTicks, 0F, 1F);
    }

    static void poseGuns(BoneSnapshots snapshots, Ac130Entity vehicle, float partialTick) {
        GunPose pose = guns(vehicle);
        for (int station = Ac130Entity.STATION_20; station <= Ac130Entity.STATION_105; station++) {
            Ac130Entity.StationAim aim = vehicle.gunnerAim(station, partialTick);
            String[] mounts = station == Ac130Entity.STATION_20 ? new String[]{"gun_20_forward", "gun_20_aft"}
                    : station == Ac130Entity.STATION_40 ? new String[]{"gun_40"} : new String[]{"gun_105"};
            Ac130Entity.Mount rest = station == Ac130Entity.STATION_20 ? Ac130Entity.GUN_20_FORWARD
                    : station == Ac130Entity.STATION_40 ? Ac130Entity.GUN_40 : Ac130Entity.GUN_105;
            // Measured with design/ac130/guns/gun_rig.py: file rz lowers the bore, file ry swings it forward.
            float elevation = (rest.restElevation() - aim.elevation()) * Mth.DEG_TO_RAD;
            float traverse = -aim.traverse() * Mth.DEG_TO_RAD;
            for (String mount : mounts) {
                snapshots.ifPresent(mount + "_traverse", bone -> bone.setRotY(traverse));
                snapshots.ifPresent(mount + "_elevation", bone -> bone.setRotZ(elevation));
            }
        }
        float back40 = RECOIL_40 * recoil(pose, vehicle, Ac130Entity.STATION_40, partialTick, 6F);
        float back105 = RECOIL_105 * recoil(pose, vehicle, Ac130Entity.STATION_105, partialTick, 24F);
        snapshots.ifPresent("recoil_40", bone -> bone.setTranslateZ(back40));
        snapshots.ifPresent("recoil_105", bone -> bone.setTranslateZ(back105));
        float spin = (pose.spin + pose.rate * partialTick) * Mth.DEG_TO_RAD;
        snapshots.ifPresent("rotary_forward", bone -> bone.setRotZ(spin));
        snapshots.ifPresent("rotary_aft", bone -> bone.setRotZ(spin));
    }

    @Override
    public void preRenderPass(RenderPassInfo<VehicleRenderState> pass, SubmitNodeCollector collector) {
        super.preRenderPass(pass, collector);
        var vehicle = pass.renderState().vehicle;
        if (vehicle == null) return;
        pass.addBoneUpdater((info, snapshots) -> {
            SurfaceAngles angles = surfaceAngles(vehicle, info.renderState().ageInTicks - vehicle.tickCount);
            snapshots.ifPresent("aileron_left", bone -> bone.setRotX(angles.leftAileron() * Mth.DEG_TO_RAD));
            snapshots.ifPresent("aileron_right", bone -> bone.setRotX(angles.rightAileron() * Mth.DEG_TO_RAD));
            float flap = 36F * flapTravel(vehicle, info.renderState().ageInTicks - vehicle.tickCount) * Mth.DEG_TO_RAD;
            snapshots.ifPresent("flap_left", bone -> bone.setRotX(flap));
            snapshots.ifPresent("flap_right", bone -> bone.setRotX(flap));
            snapshots.ifPresent("elevator_left", bone -> bone.setRotX(angles.elevator() * Mth.DEG_TO_RAD));
            snapshots.ifPresent("elevator_right", bone -> bone.setRotX(angles.elevator() * Mth.DEG_TO_RAD));
            snapshots.ifPresent("rudder", bone -> bone.setRotY(-angles.rudder() * Mth.DEG_TO_RAD));
            if (vehicle instanceof Ac130Entity gunship) {
                float partialTick = info.renderState().ageInTicks - vehicle.tickCount;
                poseGuns(snapshots, gunship, partialTick);
            }
        });
        PropPose propPose = motion(vehicle);
        float partialTick = pass.renderState().ageInTicks - vehicle.tickCount;
        for (int i = 0; i < PROPS.length; i++) {
            float blur = propPose.props[i].blur(partialTick);
            if (blur <= 0F) continue;
            float exposure = Math.max(.1F, 86F * blur);
            pass.model().getBone(PROPS[i]).ifPresent(hub -> pass.addPerBoneRender(hub, (info, drawn, out) ->
                    out.submitCustomGeometry(info.poseStack(), RenderTypes.entityTranslucent(TEXTURE),
                            (pose, buffer) -> drawPropeller(pose, buffer, exposure, pass.packedLight()))));
        }
        var paint = vehicle.paint();
        var texture = paint == null ? TEXTURE : VehiclePaintTextures.painted(TEXTURE, paint, "ac130");
        int lod = ttv.migami.jeg.vehicle.client.resource.DefaultVehicleResource.lodLevel(vehicle);
        var mesh = lod == 0 ? MESH : lod == 1 ? MESH_LOD1 : MESH_LOD2;
        VehicleMesh.get(mesh).attach(pass, texture, VehicleGlassTextures.styled(GLASS,
                VehicleGlassTextures.GlassStyle.CLEAR), lod == 0);
    }

    private static void drawPropeller(PoseStack.Pose pose, VertexConsumer buffer, float exposure, int light) {
        // One non-overlapping surface in the rotating hub frame. Sample opaque blade paint so
        // Minecraft's texture alpha cutoff cannot clip the soft vertex opacity gradient.
        for (int ring = 0; ring < BLADE_RADIUS.length - 1; ring++) {
            for (int blade = 0; blade < 4; blade++) {
                for (int sector = -4; sector < 4; sector++) {
                    for (int corner = 0; corner < 4; corner++) {
                        int row = ring + (corner < 2 ? 1 : 0);
                        int edge = sector + (corner == 1 || corner == 2 ? 1 : 0);
                        float radius = BLADE_RADIUS[row];
                        float half = HALF_ANGLE[row];
                        float end = Math.min(45F, half + exposure * .5F);
                        float flat = Math.abs(half - exposure * .5F);
                        float offset = switch (Math.abs(edge)) {
                            case 0 -> 0F;
                            case 1 -> flat * .5F;
                            case 2 -> flat;
                            case 3 -> half + exposure * .5F > 45F ? 90F - half - exposure * .5F : (flat + end) * .5F;
                            default -> end;
                        };
                        float angle = (90F * blade + Math.copySign(offset, edge)) * Mth.DEG_TO_RAD;
                        int alpha = Math.round(255F * Propeller.coverage(offset, half, exposure));
                        buffer.addVertex(pose, radius * Mth.cos(angle) / 16F, -radius * Mth.sin(angle) / 16F, -5.8F / 16F)
                                .setColor(255, 255, 255, alpha).setUv(1636F / 2048F, 823F / 1104F)
                                .setOverlay(OverlayTexture.NO_OVERLAY).setLight(light)
                                .setNormal(pose, 0F, 0F, -1F);
                    }
                }
            }
        }
    }
}
