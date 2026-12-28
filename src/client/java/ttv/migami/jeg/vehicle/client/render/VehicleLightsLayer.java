package ttv.migami.jeg.vehicle.client.render;

import com.geckolib.cache.model.GeoBone;
import com.geckolib.renderer.base.GeoRenderer;
import com.geckolib.renderer.base.RenderPassInfo;
import com.geckolib.renderer.layer.GeoRenderLayer;
import com.geckolib.util.RenderUtil;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.Direction;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import ttv.migami.jeg.vehicle.client.resource.DefaultVehicleResource;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;

/**
 * Draws {@link AircraftLights}: a glow at each light, the light it casts on the airframe round it, formation strips,
 * rotor-tip lights, and a searchlight's beam, lens and the pool where it lands.
 * <p>
 * The airframe is lit by drawing the model again over itself, its own texture tinted by the lights near each vertex and
 * faded out beyond their reach, so a lit panel keeps its paint and rivets rather than turning a flat colour. Glows face
 * the camera; a beam is a strip along its axis turned to face the camera, soft at the edges, fading with distance.
 * <p>
 * From the pilot's seat the lights stay out of the way: no beam across the view, the glows smaller and dimmer, the
 * strobes faint, and the cockpit lighting kept low.
 */
final class VehicleLightsLayer<T extends VehicleEntity> extends GeoRenderLayer<T, Void, VehicleRenderState> {
    private static final Identifier GLOW = Identifier.fromNamespaceAndPath("jeg", "textures/effect/light_glow.png");
    /**
     * The glow under a shader pack: a soft halo whose colour fades with its alpha (premultiplied). The packs take the
     * colour as emitted light, so the plain glow, white to its rim, showed as a hard white or coloured disc: the Mi-28's
     * wingtip and tail lamps, the AH-6's, the A-10's tail lamp and the bush plane's (the user's review, 2026-11-19).
     */
    private static final Identifier GLOW_SOFT = Identifier.fromNamespaceAndPath("jeg", "textures/effect/light_glow_soft.png");
    /**
     * A lamp is drawn in four parts, each its own texture (plain for the eyes type, premultiplied "_soft" under a shader
     * pack): a faint wide bloom (light scattered in the air), a horizontal streak (steady lamps), rays (flashing lamps, as
     * they flash) and a tight hot core (the lamp itself). A soft disc with a smaller one on it read as a plain sphere
     * (the user, 2026-12-03: "ensure it doesn't look like a plain sphere"). Made by design/effects/light_textures.py.
     */
    private static final String[] LAMP_PARTS = {"light_bloom", "light_streak", "light_star", "light_core"};
    private static final Identifier[] LAMP_PLAIN = new Identifier[LAMP_PARTS.length];
    private static final Identifier[] LAMP_SOFT = new Identifier[LAMP_PARTS.length];
    static {
        for (int i = 0; i < LAMP_PARTS.length; i++) {
            LAMP_PLAIN[i] = Identifier.fromNamespaceAndPath("jeg", "textures/effect/" + LAMP_PARTS[i] + ".png");
            LAMP_SOFT[i] = Identifier.fromNamespaceAndPath("jeg", "textures/effect/" + LAMP_PARTS[i] + "_soft.png");
        }
    }
    /** Each part's size against the lamp's glow, and how far its colour goes toward white. */
    private static final float[] LAMP_PART_SCALE = {1.8F, 2.6F, 2.4F, 1.0F};
    private static final float[] LAMP_PART_WHITE = {0.0F, 0.3F, 0.45F, 0.65F};
    /** A steady lamp's streak, against its glow. */
    private static final float STEADY_STREAK = 0.35F;
    /** Under a shader pack the halo is dimmer: the pack's bloom spreads it. */
    private static final float SHADER_GLOW_ALPHA = 0.6F;
    private static final Identifier BEAM = Identifier.fromNamespaceAndPath("jeg", "textures/effect/light_beam.png");
    private static final Identifier POOL = Identifier.fromNamespaceAndPath("jeg", "textures/effect/light_pool.png");
    /** The drawn pool's strength under a shader pack with no dynamic lights to light the ground instead. */
    private static final float SHADER_POOL_ALPHA = 0.25F;
    /**
     * The airframe is lit only within this many blocks of the camera; beyond, the glows alone show. (128 until
     * 2026-12-03: every lit vehicle at a base redrew its whole model each frame, the FSV-6 and CH-47 parked together a
     * quarter of the render thread's work in the player's profile, for a wash a few pixels wide at that range.)
     */
    private static final float SPILL_DISTANCE = 48.0F;
    /** Beyond these distances (blocks) a face lit cell by cell takes cells twice and four times as large. */
    private static final float SPILL_COARSE_DISTANCE = 16.0F;
    private static final float SPILL_COARSER_DISTANCE = 32.0F;
    /**
     * Light on a surface can at most bring it up to its own texture's colour, and much of the airframe and cockpit is
     * dark grey: these scale the lights' spill so that close to a lamp the paint shows in its colour.
     */
    private static final float SPILL_GAIN = 1.8F;
    private static final float COCKPIT_GAIN = 3.0F;
    /**
     * An aircraft's instrument light on its cockpit, under a shader pack: the spill is drawn additive, which the pack
     * takes as emissive and blooms (the AH-6's windscreen pillar glowed lime and the Mi-28's frame orange, 2026-11-17).
     */
    private static final float SHADER_COCKPIT_SPILL = 0.3F;
    /** The wash of blocks giving light in a walk-in cabin, under a shader pack (which blooms what this draws). */
    private static final float SHADER_CABIN_SPILL = 0.6F;
    /** Spilled light is worked out at the corners of faces no longer than this (blocks) near a light. */
    private static final float SPILL_CELL = 0.4F;

    VehicleLightsLayer(GeoRenderer<T, Void, VehicleRenderState> renderer) {
        super(renderer);
    }

    @Override
    public void submitRenderTask(RenderPassInfo<VehicleRenderState> passInfo, SubmitNodeCollector collector) {
        VehicleEntity vehicle = passInfo.renderState().vehicle;
        if (vehicle == null) {
            return;
        }
        AircraftLights.LightSet set = AircraftLights.forVehicle(vehicle);
        if (set == null) {
            return;
        }
        // Lit while someone is aboard or the vehicle runs (AircraftLights#lampsOn); a wreck has none.
        if (!AircraftLights.lampsOn(vehicle)) {
            return;
        }
        float partialTick = Mth.clamp(passInfo.renderState().ageInTicks - vehicle.tickCount, 0.0F, 1.0F);
        boolean occupant = AircraftLights.isOccupantView(vehicle);
        boolean openSeat = occupant && set.openSeat();
        float seconds = (vehicle.level().getGameTime() + partialTick) / 20.0F;
        float seed = AircraftLights.seed(vehicle);
        CameraRenderState camera = passInfo.cameraState();
        Quaternionf facing = new Quaternionf(camera.orientation);
        Matrix4f model = new Matrix4f(passInfo.getModelRenderMatrixState());
        String sprungHull = AbstractVehicleGeoRenderer.sprungHullBone(vehicle);
        if (sprungHull != null) {
            passInfo.renderPosed(() -> {
                GeoBone hull = passInfo.model().getBone(sprungHull).orElse(null);
                if (hull != null) {
                    PoseStack bonePose = new PoseStack();
                    bonePose.last().set(passInfo.getModelRenderMatrixPose());
                    Deque<GeoBone> chain = new ArrayDeque<>();
                    for (GeoBone bone = hull; bone != null; bone = bone.parent()) {
                        chain.push(bone);
                    }
                    for (GeoBone bone : chain) {
                        RenderUtil.prepMatrixForBone(bonePose, bone);
                    }
                    model.set(bonePose.last().pose());
                }
            });
        }
        float cameraDistance = model.transformPosition(new Vector3f()).length();
        boolean aircraft = vehicle.isJet()
                || vehicle.vehicleData().defaults().vehicleType() == ttv.migami.jeg.vehicle.data.subdata.VehicleType.HELICOPTER;
        boolean shaders = ttv.migami.jeg.client.compat.ShaderPacks.inUse();
        boolean ac130 = vehicle.vehicleDataId().getPath().equals("ac130");

        boolean litLenses = DefaultVehicleResource.hasGlowTexture(vehicle);
        // Each light's glow and the light it casts, in the camera-relative frame the model is drawn in.
        List<Glow> glows = new ArrayList<>();
        List<LitLens> lenses = new ArrayList<>();
        List<float[]> spills = new ArrayList<>();
        for (AircraftLights.PointLight light : set.lights()) {
            Vector3f at = model.transformPosition(new Vector3f(light.x() / 16.0F, light.y() / 16.0F, light.z() / 16.0F));
            float r = ((light.colour() >> 16) & 0xFF) / 255.0F;
            float g = ((light.colour() >> 8) & 0xFF) / 255.0F;
            float b = (light.colour() & 0xFF) / 255.0F;
            if (light.kind() == AircraftLights.Kind.COCKPIT) {
                float level = COCKPIT_GAIN * (occupant ? 0.6F : 1.0F);
                if (aircraft) {
                    // Instrument light shows on the cockpit only once it is dark: by day the sun drowns it, and drawn
                    // anyway it painted the AH-6's pillar lime at noon.
                    level *= AircraftLights.nightSwitch(partialTick) * (shaders ? SHADER_COCKPIT_SPILL : 1.0F);
                    if (level <= 0.01F) {
                        continue;
                    }
                }
                // Instrument light falls mostly forward and down, but bounces round a small cockpit: wrap it.
                spills.add(new float[]{at.x, at.y, at.z, r, g, b, light.spill() * level, light.spillRadius() * 1.25F, 0.4F});
                continue;
            }
            float flash = AircraftLights.flash(vehicle, light, seconds, seed);
            if (light.kind() == AircraftLights.Kind.BEACON && !aircraft && litLenses) {
                if (!openSeat) {
                    float spillFlash = flash > 0.12F ? 1.0F : 0.0F;
                    spills.add(new float[]{at.x, at.y, at.z, r, g, b, light.spill() * SPILL_GAIN * spillFlash,
                            light.spillRadius() * 1.2F, 0.1F});
                }
                continue;
            }
            if (flash <= 0.002F) {
                continue;
            }
            if (openSeat && light.kind() != AircraftLights.Kind.BEACON) {
                // Lamps around an open seat face away from the operator: no glare, and no spill on the canopy beside them.
                continue;
            }
            float facingLevel = lampFacing(vehicle, light, at, model, aircraft);
            float shown = flash * facingLevel;
            if (shown <= 0.002F) {
                continue;
            }
            // A road lamp keeps its size and only brightens (tail to brake, off to reversing): shrunk with its level, the
            // tail glow looked tiny beside the lit one (the user's review, 2026-11-18).
            boolean roadLamp = light.kind() == AircraftLights.Kind.BRAKE || light.kind() == AircraftLights.Kind.REVERSE;
            float size = light.size() * (roadLamp ? 1.0F : 0.55F + 0.45F * flash);
            if (occupant) {
                shown *= openSeat ? 0.3F : light.kind() == AircraftLights.Kind.STROBE ? 0.25F : 0.5F;
                size *= 0.7F;
            }
            boolean cabinLamp = light.kind() == AircraftLights.Kind.CABIN;
            boolean jumpLight = light.kind() == AircraftLights.Kind.JUMP_RED || light.kind() == AircraftLights.Kind.JUMP_GREEN;
            if ((cabinLamp || jumpLight) && light.lens() != null) {
                // A lamp inside a cabin is its fixture's face lit flat, and the light it casts on the cabin: no glow
                // sprite (a small one still read as a ball floating under the fixture, the user's report, 2026-12-09;
                // the green jump light's halo filled a quarter of the view, 2026-11-25).
                AircraftLights.Lens spec = light.lens();
                lenses.add(new LitLens(lens(model, light, spec.hx(), spec.hy(), spec.dz(), spec.pitchDeg()),
                        r, g, b, flash * (shaders ? 0.95F : 1.0F)));
            } else if (cabinLamp || jumpLight) {
                // Seen from a metre or two inside the cabin: a small lit lens, not a flare (the green jump light's halo
                // filled a quarter of the view and the dome lights showed white stars, the user's report, 2026-11-25).
                size *= jumpLight ? 0.45F : 0.6F;
                shown *= 0.7F;
            }
            // A tail or reversing lamp whose lens the glow texture already lights (the FSV-6's) takes no halo of its own:
            // sat on the flat lens it read as a ball stuck to it, plain while reversing (the user, 2026-12-03). The lit
            // lens and its light on the bumper show it.
            if ((cabinLamp || jumpLight) && light.lens() != null) {
                // Drawn above as a lens.
            } else if (!(roadLamp && litLenses)) {
                // Flashing lamps throw rays as they flash; steady ones a faint streak; a lamp seen inside a cabin neither.
                boolean flashing = light.kind() == AircraftLights.Kind.BEACON || light.kind() == AircraftLights.Kind.STROBE;
                float sparkle = flashing ? flash : 0.0F;
                float streak = flashing || cabinLamp || jumpLight || occupant ? 0.0F : STEADY_STREAK;
                boolean rangeFlash = !occupant && ac130 && (light.kind() == AircraftLights.Kind.STROBE
                        || (light.kind() == AircraftLights.Kind.BEACON && Math.abs(light.x()) > 320.0F));
                glows.add(new Glow(at, size, r, g, b, shown, !occupant, sparkle, streak, rangeFlash));
            } else if (light.kind() == AircraftLights.Kind.BRAKE && flash > TAIL_LEVEL) {
                // The texture's red lens is the tail lamp; braking lights the lens itself (with no halo its red block
                // never lit, the user's report, 2026-12-03).
                lenses.add(new LitLens(brakeLens(model, light), 1.0F, 0.16F, 0.1F, (flash - TAIL_LEVEL) / (1.0F - TAIL_LEVEL)));
            }
            if (!litLenses && !occupant) {
                AircraftLights.Lens spec = light.lens();
                if (spec != null) {
                    Vector3f[] quad = lens(model, light, spec.hx(), spec.hy(), spec.dz(), spec.pitchDeg());
                    if (light.kind() == AircraftLights.Kind.BRAKE) {
                        boolean braking = flash > TAIL_LEVEL;
                        lenses.add(braking
                                ? new LitLens(quad, 1.0F, 0.18F, 0.08F, facingLevel)
                                : new LitLens(quad, 0.85F, 0.06F, 0.03F, 0.48F * facingLevel));
                    } else if (light.kind() == AircraftLights.Kind.REVERSE) {
                        lenses.add(new LitLens(quad, 1.0F, 1.0F, 1.0F, shown));
                    } else if (light.kind() == AircraftLights.Kind.POSITION) {
                        lenses.add(new LitLens(quad, r, g, b, shown * (shaders ? 0.92F : 0.95F)));
                    }
                } else if (light.kind() == AircraftLights.Kind.REVERSE) {
                    // A point glow alone was a spark too small to read as a lamp (2026-12-06): light a small white lens on the
                    // housing, just proud of its face, as the brake lens is.
                    lenses.add(new LitLens(lens(model, light, REVERSE_HALF, REVERSE_HALF, 0.15F, 0.0F), 1.0F, 1.0F, 1.0F, flash));
                }
            }
            // A cabin lamp lights the cabin as a torch does, through the model's light values (AircraftLights#interiorLamp),
            // not with a drawn wash: that threw a hard-edged pool round a bright dot (the user, 2026-12-03).
            // A jump light is its lit face alone: the red and green wash it threw on the cabin's side walls beside it read
            // as coloured reflections and was removed (the user, 2026-12-09). The box sits half a block from the wall, so
            // no smaller reach keeps the wash off it.
            if (!openSeat && !cabinLamp && !jumpLight) {
                spills.add(new float[]{at.x, at.y, at.z, r, g, b, light.spill() * SPILL_GAIN * flash,
                        light.spillRadius() * 1.2F, 0.1F});
            }
        }

        // Blocks placed in the CH-47's cabin that give light wash the cabin round them in their colour (a furnace from its
        // mouth, flickering as fire does, as torches, lanterns and candles do), as far and as bright as their light level
        // reaches: warm light on the floor and walls beside them, more of it at night (the user, 2026-11-25: "lighting
        // looks off"; 2026-11-26: every placeable block's light).
        if (vehicle instanceof ttv.migami.jeg.vehicle.entity.ChinookEntity chinook) {
            var grid = ttv.migami.jeg.vehicle.cabin.CabinClient.grid(chinook.getId());
            float night = AircraftLights.nightSwitch(partialTick);
            // The brightest 16 (each light is worked out at every vertex of the model): a cabin full of lamps is lit
            // by them alone anyway.
            List<net.minecraft.core.BlockPos> emitters = new ArrayList<>(ttv.migami.jeg.vehicle.cabin.CabinBlockEffects.emitters(grid));
            emitters.sort(java.util.Comparator.comparingInt(cell -> -ttv.migami.jeg.vehicle.cabin.CabinBlockEffects.emission(grid.get(cell))));
            for (net.minecraft.core.BlockPos cell : emitters.subList(0, Math.min(16, emitters.size()))) {
                var state = grid.get(cell);
                var corner = ttv.migami.jeg.vehicle.entity.ChinookEntity.LAYOUT.cellCorner(cell);
                float x = (float) (-(corner.x + 1.0D) + 0.5D);
                float y = (float) (corner.y + 0.5D);
                float z = (float) (-(corner.z + 1.0D) + 0.5D);
                if (ttv.migami.jeg.vehicle.cabin.CabinBlockEffects.furnace(state)) {
                    net.minecraft.core.Direction drawn = state.getValue(
                            net.minecraft.world.level.block.state.properties.BlockStateProperties.HORIZONTAL_FACING);
                    x += drawn.getStepX() * 0.7F;
                    y -= 0.15F;
                    z += drawn.getStepZ() * 0.7F;
                }
                Vector3f at = model.transformPosition(new Vector3f(x, y, z));
                float strength = ttv.migami.jeg.vehicle.cabin.CabinBlockEffects.emission(state) / 13.0F;
                float flicker = 1.0F;
                if (ttv.migami.jeg.vehicle.cabin.CabinBlockEffects.flame(state)) {
                    float phase = (cell.hashCode() & 255) * 0.1F;
                    flicker = 0.82F + 0.1F * Mth.sin(seconds * 7.3F + phase) + 0.08F * Mth.sin(seconds * 17.9F + phase * 2.0F);
                }
                float[] c = ttv.migami.jeg.vehicle.cabin.CabinBlockEffects.colour(state);
                spills.add(new float[]{at.x, at.y, at.z, c[0], c[1], c[2],
                        0.55F * Math.min(strength, 1.0F) * flicker * (0.45F + 0.55F * night) * (shaders ? SHADER_CABIN_SPILL : 1.0F),
                        3.2F * strength, 0.3F});
            }
        }

        // Formation strips: flat panels of soft light on the skin, and a little of it on the panels round them.
        List<Vector3f[]> strips = new ArrayList<>();
        List<float[]> stripColours = new ArrayList<>();
        float night = AircraftLights.nightSwitch(partialTick);
        for (AircraftLights.Strip strip : set.strips()) {
            // Formation lights are a night light: by day they are dark panels (the CH-47's read as neon bars, 2026-11-21).
            float level = strip.nightOnly() ? night : 1.0F;
            if (level <= 0.01F) {
                continue;
            }
            float out = Math.signum(strip.x()) * 0.15F;
            float x = (strip.x() + out) / 16.0F;
            float y0 = (strip.y() - strip.height() * 0.5F) / 16.0F;
            float y1 = (strip.y() + strip.height() * 0.5F) / 16.0F;
            float z0 = strip.z0() / 16.0F;
            float z1 = strip.z1() / 16.0F;
            strips.add(new Vector3f[]{
                    model.transformPosition(new Vector3f(x, y0, z0)), model.transformPosition(new Vector3f(x, y0, z1)),
                    model.transformPosition(new Vector3f(x, y1, z1)), model.transformPosition(new Vector3f(x, y1, z0))});
            float r = ((strip.colour() >> 16) & 0xFF) / 255.0F;
            float g = ((strip.colour() >> 8) & 0xFF) / 255.0F;
            float b = (strip.colour() & 0xFF) / 255.0F;
            stripColours.add(new float[]{r, g, b, level});
            Vector3f centre = model.transformPosition(new Vector3f(x, strip.y() / 16.0F, (z0 + z1) * 0.5F));
            // Only on the skin round it: with a wrap it showed through the CH-47's walls on its cabin's cable runs.
            spills.add(new float[]{centre.x, centre.y, centre.z, r, g, b, 0.5F * level, 1.0F, 0.0F});
        }

        // The searchlight: from the lens along the beam to the first block it meets.
        AircraftLights.Searchlight search = set.searchlight();
        float searchLevel = search == null ? 0.0F : AircraftLights.searchlightLevel(vehicle, search, partialTick);
        Beam beam = null;
        if (searchLevel > 0.0F) {
            beam = beam(vehicle, search, searchLevel, model, camera);
            float r = ((search.colour() >> 16) & 0xFF) / 255.0F;
            float g = ((search.colour() >> 8) & 0xFF) / 255.0F;
            float b = (search.colour() & 0xFF) / 255.0F;
            if (!openSeat) {
                spills.add(new float[]{beam.lens.x, beam.lens.y, beam.lens.z, r, g, b, 0.55F * searchLevel, 1.1F, 0.0F});
            }
        }

        PoseStack modelPose = new PoseStack();
        modelPose.last().set(passInfo.getModelRenderMatrixPose());
        // Not in a shader pack's shadow pass: the wash is drawn additive and casts no shadow.
        if (!spills.isEmpty() && cameraDistance < SPILL_DISTANCE && !(shaders && ttv.migami.jeg.client.compat.ShaderPacks.renderingShadowPass())) {
            float[][] lights = spills.toArray(new float[0][]);
            float cellSize = SPILL_CELL * (cameraDistance < SPILL_COARSE_DISTANCE ? 1.0F
                    : cameraDistance < SPILL_COARSER_DISTANCE ? 2.0F : 4.0F);
            SpillCache cache = SpillCache.of(vehicle.getId());
            collector.order(1).submitCustomGeometry(modelPose,
                    RenderTypes.eyes(DefaultVehicleResource.texture(vehicle)),
                    (pose, buffer) -> {
                        PoseStack spillPose = new PoseStack();
                        spillPose.last().set(pose);
                        SpillConsumer lit = new SpillConsumer(buffer, lights, cellSize,
                                VehicleDrawCulling.spillReuse && VehicleDrawCulling.spillCache && !VehicleDrawCulling.spillCheck ? cache : null, pose.pose());
                        // Children skip whatever the battle damage hides.
                        long start = System.nanoTime();
                        passInfo.renderPosed(() -> VehicleBones.drawAll(passInfo, spillPose, lit, 0x00F000F0, null, lit));
                        VehicleDrawCulling.spillNanos += System.nanoTime() - start;
                        VehicleDrawCulling.spillDraws++;
                    });
        }

        // Glows and the beam are built in the camera-relative frame directly; an identity pose leaves them there.
        PoseStack identity = new PoseStack();
        if (!strips.isEmpty()) {
            collector.order(2).submitCustomGeometry(identity, RenderTypes.eyes(POOL), (pose, buffer) -> {
                for (int i = 0; i < strips.size(); i++) {
                    Vector3f[] c = strips.get(i);
                    float[] rgb = stripColours.get(i);
                    // Faded in at dusk: the eyes type adds its colour, so the colour itself is scaled.
                    int[] colour = colour(rgb[0] * rgb[3], rgb[1] * rgb[3], rgb[2] * rgb[3], 0.95F * rgb[3]);
                    quad(buffer, c[0], c[1], c[2], c[3], 0.0F, 1.0F, colour, colour);
                }
            });
        }
        AircraftLights.RotorTips tips = set.rotorTips();
        if (tips != null) {
            // Radians the rotor turns in a tick: the tip lights are drawn smeared over half of that, as the eye sees a
            // spinning light, which closes into a ring once the rotor is up to speed.
            float turn = Math.abs(vehicle.propellerRot(1.0F) - vehicle.propellerRot(0.0F));
            float tipAlpha = occupant ? 0.45F : 0.9F;
            collector.order(2).submitCustomGeometry(modelPose, shaders ? RenderTypes.entityTranslucentEmissive(GLOW_SOFT) : RenderTypes.eyes(GLOW),
                    (pose, buffer) -> rotorTips(passInfo, pose, buffer, tips, turn, facing, shaders ? tipAlpha * SHADER_GLOW_ALPHA : tipAlpha));
        }
        if (!lenses.isEmpty()) {
            collector.order(2).submitCustomGeometry(identity,
                    shaders ? RenderTypes.entityTranslucentEmissive(GLOW_SOFT) : RenderTypes.eyes(GLOW), (pose, buffer) -> {
                        for (LitLens lit : lenses) {
                            Vector3f[] c = lit.corners;
                            int[] colour = colour(lit.r, lit.g, lit.b, lit.alpha);
                            for (int k = 0; k < 4; k++) lensVertex(buffer, c[k], colour);
                            for (int k = 3; k >= 0; k--) lensVertex(buffer, c[k], colour);
                        }
                    });
        }
        if (!glows.isEmpty() || beam != null) {
            Beam lensBeam = beam;
            // Under a shader pack (Iris) the eyes type cut the glow's soft edge into a hard disc, a bare white bulb (the
            // AH-6, Mi-28 and A-10 at night, the user's review, 2026-11-18): the translucent emissive type keeps the
            // falloff and still blooms. The lamps also light what is round them (LambDynamicLightsCompat).
            float glowAlpha = shaders ? SHADER_GLOW_ALPHA : 1.0F;
            List<Glow> drawn = new ArrayList<>(glows);
            if (lensBeam != null && !openSeat && set.searchlight().lensGlow()) {
                // Under a shader pack the glare is smaller and fainter: the pack's bloom makes the rest, and full size
                // it was a white ball under the nose (the user's review, 2026-11-19).
                float lensSize = shaders ? lensBeam.lensSize * 0.45F : lensBeam.lensSize;
                drawn.add(new Glow(lensBeam.lens, lensSize, lensBeam.r, lensBeam.g, lensBeam.b, lensBeam.lensAlpha, !occupant,
                        0.0F, occupant ? 0.0F : STEADY_STREAK, false));
            }
            for (int part = 0; part < LAMP_PARTS.length; part++) {
                int which = part;
                Identifier texture = shaders ? LAMP_SOFT[part] : LAMP_PLAIN[part];
                var type = shaders ? RenderTypes.entityTranslucentEmissive(texture) : RenderTypes.eyes(texture);
                collector.order(2).submitCustomGeometry(identity, type, (pose, buffer) -> {
                    for (Glow glow : drawn) {
                        lampPart(buffer, facing, glow, which, glowAlpha);
                    }
                });
            }
        }
        if (beam != null) {
            Beam shaft = beam;
            // No shaft for a pair of headlamps (no lens glow of its own): the beam is modelled from one point between the
            // lamps, so its strip floated off the grille as a white sliver from the side (the FSV-6 at night, 2026-11-17).
            // The ground pool and the lamps' own glows show the headlights.
            // Only an aircraft's searchlight shows its shaft: a ground vehicle's drawn beam read as a hand-drawn shape and
            // flickered as the hull rocked (the BD-40, the user's review, 2026-11-18); its light on the ground shows it.
            // Under a shader pack the drawn shaft is bloomed into a hard white stick (the AH-6's, 2026-11-19); there the
            // beam lights the ground for real (LambDynamicLights) and the air shows no shaft.
            if (!occupant && aircraft && !shaders && shaft.shaftAlpha > 0.003F && set.searchlight().lensGlow()) {
                collector.order(2).submitCustomGeometry(identity, RenderTypes.eyes(BEAM),
                        (pose, buffer) -> shaft(buffer, shaft));
            }
            // Under a shader pack the drawn pool is bloomed into a hard white blob (the FSV-6's headlights at night on
            // yftm). There the ground is lit for real by LambDynamicLights (LambDynamicLightsCompat), so the drawn pool
            // is left out; without that mod it is kept but faint enough not to blow out.
            if (shaft.hit != null && !(shaders && ttv.migami.jeg.client.compat.ShaderPacks.dynamicLights())) {
                if (shaders) {
                    shaft.poolAlpha *= SHADER_POOL_ALPHA;
                }
                collector.order(2).submitCustomGeometry(identity, RenderTypes.eyes(POOL),
                        (pose, buffer) -> pool(buffer, shaft));
            }
        }
    }

    private record Glow(Vector3f at, float size, float r, float g, float b, float alpha, boolean pullForward, float sparkle,
                        float streak, boolean rangeFlash) {
    }

    private record LitLens(Vector3f[] corners, float r, float g, float b, float alpha) {
    }

    private static float lampHalfSize(float size, float distance, boolean rangeFlash) {
        float half = Math.max(size * 0.7F, distance * 0.006F);
        // The soft textures' bright centers occupy only a fraction of the quad.
        return rangeFlash ? Math.max(half, Math.min((distance - 32.0F) * 0.018F, 4.8F)) : half;
    }

    /** One part of a lamp's look ({@link #LAMP_PARTS}), facing the camera, placed and sized as {@link #glow} places a glow. */
    private static void lampPart(VertexConsumer buffer, Quaternionf facing, Glow glow, int part, float gain) {
        float alpha = glow.alpha * gain * switch (part) {
            case 0 -> 0.5F;
            case 1 -> glow.streak;
            case 2 -> glow.sparkle;
            default -> 1.0F;
        };
        if (alpha <= 0.003F) {
            return;
        }
        float distance = glow.at.length();
        float half = lampHalfSize(glow.size, distance, glow.rangeFlash);
        Vector3f centre = new Vector3f(glow.at);
        if (glow.pullForward && distance > 0.5F) {
            centre.mul(1.0F - Math.min(0.3F, half * 0.6F) / distance);
        }
        float scale = half * LAMP_PART_SCALE[part];
        float white = LAMP_PART_WHITE[part];
        Vector3f right = facing.transform(new Vector3f(scale, 0.0F, 0.0F));
        Vector3f up = facing.transform(new Vector3f(0.0F, scale, 0.0F));
        billboard(buffer, centre, right, up, colour(Mth.lerp(white, glow.r, 1.0F), Mth.lerp(white, glow.g, 1.0F),
                Mth.lerp(white, glow.b, 1.0F), alpha));
    }

    /** A tail lamp's level while not braking (AircraftLights#flash). */
    private static final float TAIL_LEVEL = 0.28F;

    /**
     * The FSV-6's tail lens a brake lamp lights, as four corners in the camera-relative frame: just proud of the lens's
     * face (the lamp's point is 0.1 px behind it). The two at the bumper are 4.6 x 4.2 px, the high centre one 8 x 1.4.
     */
    private static Vector3f[] brakeLens(Matrix4f model, AircraftLights.PointLight light) {
        boolean high = light.y() > 30.0F;
        return lens(model, light, high ? 4.0F : 2.3F, high ? 0.7F : 2.1F, -0.05F, 0.0F);
    }

    /** A reversing lens, half its width and height in px: a real one is a small square. */
    private static final float REVERSE_HALF = 1.6F;

    private static Vector3f[] lens(Matrix4f model, AircraftLights.PointLight light, float hx, float hy, float dz, float pitchDeg) {
        float rad = pitchDeg * Mth.DEG_TO_RAD;
        float cos = Mth.cos(rad);
        float sin = Mth.sin(rad);
        float[][] corners = {{-hx, -hy}, {hx, -hy}, {hx, hy}, {-hx, hy}};
        Vector3f[] out = new Vector3f[4];
        for (int i = 0; i < 4; i++) {
            float dy = corners[i][1];
            out[i] = model.transformPosition(new Vector3f(
                    (light.x() + corners[i][0]) / 16.0F,
                    (light.y() + dy * cos) / 16.0F,
                    (light.z() + dz - dy * sin) / 16.0F));
        }
        return out;
    }

    private static void lensVertex(VertexConsumer buffer, Vector3f p, int[] colour) {
        buffer.addVertex(p.x, p.y, p.z)
                .setColor(colour[0], colour[1], colour[2], colour[3])
                .setUv(0.5F, 0.5F)
                .setOverlay(OverlayTexture.NO_OVERLAY)
                .setLight(0x00F000F0)
                .setNormal(0.0F, 0.0F, 1.0F);
    }

    /** White lamps (headlamps, work lights) on a land vehicle's or gun's hull. */
    private static final int HEADLAMP_WHITE = 0xFFF2DC;

    /**
     * How much of a land vehicle's headlamp or tail lamp glow shows from where the camera is: a lamp shines one way, ahead
     * for a lamp in the front half, astern for one in the back half and for brake and reversing lamps. From behind it the
     * lens is out of sight: the LAV-150's headlamps glowed as balls above their cages in the driver's view (the user's
     * report, 2026-11-19). Navigation lights, beacons and aircraft lights show all round.
     */
    private static float lampFacing(VehicleEntity vehicle, AircraftLights.PointLight light, Vector3f at, Matrix4f model, boolean aircraft) {
        if (aircraft || vehicle.vehicleData().defaults().vehicleType() == ttv.migami.jeg.vehicle.data.subdata.VehicleType.BOAT) {
            return 1.0F;
        }
        boolean road = light.kind() == AircraftLights.Kind.BRAKE || light.kind() == AircraftLights.Kind.REVERSE;
        boolean headlamp = light.kind() == AircraftLights.Kind.POSITION
                && (light.colour() == HEADLAMP_WHITE || light.lens() != null);
        if (!road && !headlamp) {
            return 1.0F;
        }
        float ahead = road || light.z() > 0.0F ? 1.0F : -1.0F;
        Vector3f shines = model.transformDirection(new Vector3f(0.0F, 0.0F, ahead), new Vector3f());
        if (shines.lengthSquared() < 1.0E-6F || at.lengthSquared() < 1.0E-6F) {
            return 1.0F;
        }
        float facing = -new Vector3f(at).normalize().dot(shines.normalize());
        float t = Mth.clamp((facing + 0.15F) / 0.45F, 0.0F, 1.0F);
        return t * t * (3.0F - 2.0F * t);
    }

    /** Each blade's tip light, smeared along its arc by {@code turn} (radians a tick) about the hub. */
    private static void rotorTips(RenderPassInfo<VehicleRenderState> passInfo, PoseStack.Pose pose, VertexConsumer buffer,
                                  AircraftLights.RotorTips tips, float turn, Quaternionf facing, float alpha) {
        float r = ((tips.colour() >> 16) & 0xFF) / 255.0F;
        float g = ((tips.colour() >> 8) & 0xFF) / 255.0F;
        float b = (tips.colour() & 0xFF) / 255.0F;
        float half = Math.min(turn * 0.5F, Mth.PI / 5.0F + 0.05F);
        float step = 1.5F * Mth.DEG_TO_RAD;
        int points = Math.max(1, Mth.ceil(2.0F * half / step));
        float each = alpha * Mth.clamp(3.0F / points, 0.1F, 1.0F);
        Vector3f tipModel = new Vector3f(tips.tip()).div(16.0F);
        Vector3f hubModel = new Vector3f(tips.hub()).div(16.0F);
        passInfo.renderPosed(() -> {
            for (String name : tips.blades()) {
                GeoBone blade = passInfo.model().getBone(name).orElse(null);
                if (blade == null) {
                    continue;
                }
                PoseStack bonePose = new PoseStack();
                bonePose.last().set(pose);
                Deque<GeoBone> chain = new ArrayDeque<>();
                for (GeoBone bone = blade; bone != null; bone = bone.parent()) {
                    chain.push(bone);
                }
                for (GeoBone bone : chain) {
                    RenderUtil.prepMatrixForBone(bonePose, bone);
                }
                Matrix4f matrix = bonePose.last().pose();
                Vector3f tip = matrix.transformPosition(new Vector3f(tipModel));
                Vector3f hub = matrix.transformPosition(new Vector3f(hubModel));
                Vector3f axis = matrix.transformDirection(new Vector3f(0.0F, 1.0F, 0.0F)).normalize();
                Vector3f arm = new Vector3f(tip).sub(hub);
                for (int i = 0; i < points; i++) {
                    float angle = points == 1 ? 0.0F : -half + 2.0F * half * i / (points - 1);
                    Vector3f at = new Quaternionf().fromAxisAngleRad(axis, angle).transform(new Vector3f(arm)).add(hub);
                    glow(buffer, facing, at, 0.36F, r, g, b, each, false);
                }
            }
        });
    }

    /** A searchlight this frame, in the camera-relative frame. */
    private static final class Beam {
        Vector3f lens;
        Vector3f dir;
        float length;
        float halfAngle;
        float r;
        float g;
        float b;
        float lensSize;
        float lensAlpha;
        float shaftAlpha;
        BlockHitResult hit;
        Vector3f hitAt;
        float poolRadius;
        float poolAlpha;
    }

    private static Beam beam(VehicleEntity vehicle, AircraftLights.Searchlight light, float level, Matrix4f model,
                             CameraRenderState camera) {
        Beam beam = new Beam();
        beam.lens = model.transformPosition(light.modelPos());
        beam.dir = model.transformDirection(light.modelDir()).normalize();
        beam.halfAngle = light.halfAngle() * Mth.DEG_TO_RAD;
        beam.r = ((light.colour() >> 16) & 0xFF) / 255.0F;
        beam.g = ((light.colour() >> 8) & 0xFF) / 255.0F;
        beam.b = (light.colour() & 0xFF) / 255.0F;
        Vec3 from = camera.pos.add(beam.lens.x, beam.lens.y, beam.lens.z);
        beam.hit = AircraftLights.clip(vehicle.level(), vehicle, from, beam.dir, light.range());
        float distance = beam.hit == null ? light.range() : (float) beam.hit.getLocation().distanceTo(from);
        beam.length = Math.min(distance, 40.0F);
        // Glare: the lens flares when the beam points at the camera.
        Vector3f toCamera = new Vector3f(beam.lens).negate().normalize();
        float glare = (float) Math.pow(Math.max(0.0F, toCamera.dot(beam.dir)), 6.0D);
        beam.lensSize = 0.55F + 2.4F * glare;
        beam.lensAlpha = level * (0.85F + 0.15F * glare);
        // A faint shaft through the air, plainer in rain.
        float rain = vehicle.level().getRainLevel(1.0F);
        beam.shaftAlpha = level * 0.17F * (1.0F + 1.3F * rain);
        if (beam.hit != null) {
            Vec3 hit = beam.hit.getLocation().subtract(camera.pos);
            beam.hitAt = new Vector3f((float) hit.x, (float) hit.y, (float) hit.z);
            beam.poolRadius = Mth.clamp(0.4F + distance * Mth.sin(beam.halfAngle), 1.0F, 8.0F);
            beam.poolAlpha = level * 0.6F * Mth.clamp(1.25F - distance / light.range(), 0.0F, 1.0F);
        }
        return beam;
    }

    /**
     * A glow facing the camera. Pulled a little towards the camera so a light set on a curved skin is not cut in half by
     * it (not from the pilot's seat, where it would show through the airframe).
     */
    private static void glow(VertexConsumer buffer, Quaternionf facing, Vector3f at, float size, float r, float g,
                             float b, float alpha, boolean pullForward) {
        float distance = at.length();
        // Far off, a light keeps a minimum apparent size, so a distant aircraft still shows as a point of light.
        float half = Math.max(size * 0.7F, distance * 0.006F);
        Vector3f centre = new Vector3f(at);
        if (pullForward && distance > 0.5F) {
            centre.mul(1.0F - Math.min(0.3F, half * 0.6F) / distance);
        }
        Vector3f right = facing.transform(new Vector3f(half, 0.0F, 0.0F));
        Vector3f up = facing.transform(new Vector3f(0.0F, half, 0.0F));
        // A coloured halo round a core near white, as a bright lamp looks to the eye.
        billboard(buffer, centre, right, up, colour(r, g, b, alpha));
        float core = 0.38F;
        billboard(buffer, centre, new Vector3f(right).mul(core), new Vector3f(up).mul(core),
                colour(Mth.lerp(0.6F, r, 1.0F), Mth.lerp(0.6F, g, 1.0F), Mth.lerp(0.6F, b, 1.0F), alpha));
    }

    private static void billboard(VertexConsumer buffer, Vector3f centre, Vector3f right, Vector3f up, int[] colour) {
        quad(buffer,
                new Vector3f(centre).sub(right).sub(up),
                new Vector3f(centre).add(right).sub(up),
                new Vector3f(centre).add(right).add(up),
                new Vector3f(centre).sub(right).add(up),
                0.0F, 1.0F, colour, colour);
    }

    /** The beam: a strip along its axis turned to face the camera, widening with the cone, fading as it goes. */
    private static void shaft(VertexConsumer buffer, Beam beam) {
        int segments = 5;
        float tan = Mth.sin(beam.halfAngle) / Mth.cos(beam.halfAngle);
        for (int i = 0; i < segments; i++) {
            float s0 = beam.length * i / segments;
            float s1 = beam.length * (i + 1) / segments;
            Vector3f p0 = new Vector3f(beam.dir).mul(s0).add(beam.lens);
            Vector3f p1 = new Vector3f(beam.dir).mul(s1).add(beam.lens);
            Vector3f middle = new Vector3f(p0).add(p1).mul(0.5F);
            Vector3f side = new Vector3f(beam.dir).cross(middle);
            if (side.lengthSquared() < 1.0E-6F) {
                continue;
            }
            side.normalize();
            // Seen end on the strip has no width to show; let it go rather than flicker as a line.
            float endOn = Math.abs(new Vector3f(middle).normalize().dot(beam.dir));
            float view = 1.0F - endOn * endOn * endOn * endOn;
            float w0 = 0.12F + s0 * tan * 0.85F;
            float w1 = 0.12F + s1 * tan * 0.85F;
            int[] c0 = colour(beam.r, beam.g, beam.b, beam.shaftAlpha * view * fade(s0, beam.length));
            int[] c1 = colour(beam.r, beam.g, beam.b, beam.shaftAlpha * view * fade(s1, beam.length));
            quad(buffer,
                    new Vector3f(side).mul(-w0).add(p0),
                    new Vector3f(side).mul(w0).add(p0),
                    new Vector3f(side).mul(w1).add(p1),
                    new Vector3f(side).mul(-w1).add(p1),
                    0.0F, 1.0F, c0, c1);
        }
    }

    private static float fade(float s, float length) {
        float along = 1.0F - s / length;
        return along * along / (1.0F + s / 20.0F);
    }

    /** The pool of light on the surface the beam meets: stretched along the beam where it strikes at a slant. */
    private static void pool(VertexConsumer buffer, Beam beam) {
        Direction face = beam.hit.getDirection();
        Vector3f normal = new Vector3f(face.getStepX(), face.getStepY(), face.getStepZ());
        Vector3f along = new Vector3f(beam.dir).sub(new Vector3f(normal).mul(beam.dir.dot(normal)));
        if (along.lengthSquared() < 1.0E-4F) {
            along = Math.abs(normal.y) > 0.5F ? new Vector3f(1.0F, 0.0F, 0.0F) : new Vector3f(0.0F, 1.0F, 0.0F);
        }
        along.normalize();
        Vector3f across = new Vector3f(normal).cross(along).normalize();
        // A low beam's pool runs long; past two and a half times as long as wide it only spreads thin.
        float slant = Math.max(Math.abs(beam.dir.dot(normal)), 0.4F);
        float lengthways = beam.poolRadius / slant;
        Vector3f centre = new Vector3f(normal).mul(0.04F).add(beam.hitAt);
        Vector3f a = new Vector3f(along).mul(lengthways);
        Vector3f c = new Vector3f(across).mul(beam.poolRadius);
        int[] colour = colour(beam.r, beam.g, beam.b, beam.poolAlpha);
        quad(buffer,
                new Vector3f(centre).sub(a).sub(c),
                new Vector3f(centre).add(a).sub(c),
                new Vector3f(centre).add(a).add(c),
                new Vector3f(centre).sub(a).add(c),
                0.0F, 1.0F, colour, colour);
    }

    private static int[] colour(float r, float g, float b, float alpha) {
        float a = Mth.clamp(alpha, 0.0F, 1.0F);
        return new int[]{Math.round(r * 255.0F), Math.round(g * 255.0F), Math.round(b * 255.0F), Math.round(a * 255.0F)};
    }

    /** A quad drawn from both sides: v0 at the first two corners, v1 at the last two. */
    private static void quad(VertexConsumer buffer, Vector3f p0, Vector3f p1, Vector3f p2, Vector3f p3, float v0,
                             float v1, int[] c0, int[] c1) {
        vertex(buffer, p0, 0.0F, v0, c0);
        vertex(buffer, p1, 1.0F, v0, c0);
        vertex(buffer, p2, 1.0F, v1, c1);
        vertex(buffer, p3, 0.0F, v1, c1);
        vertex(buffer, p3, 0.0F, v1, c1);
        vertex(buffer, p2, 1.0F, v1, c1);
        vertex(buffer, p1, 1.0F, v0, c0);
        vertex(buffer, p0, 0.0F, v0, c0);
    }

    private static void vertex(VertexConsumer buffer, Vector3f p, float u, float v, int[] colour) {
        buffer.addVertex(p.x, p.y, p.z)
                .setColor(colour[0], colour[1], colour[2], colour[3])
                .setUv(u, v)
                .setOverlay(OverlayTexture.NO_OVERLAY)
                .setLight(0x00F000F0)
                .setNormal(0.0F, 1.0F, 0.0F);
    }

    /**
     * Takes the model's quads as GeckoLib writes them and passes on only those a light reaches, each vertex coloured by
     * the lights round it: brighter nearer, and on the side that faces the light ({@code wrap} lets some round the
     * back, as light does in a small cockpit). Each light is {x, y, z, r, g, b, intensity, radius, wrap}.
     */
    private static final class SpillConsumer implements VertexConsumer, VehicleBones.CubeTest {
        private final VertexConsumer out;
        private final float[][] lights;
        private final float[] position = new float[12];
        private final float[] uv = new float[8];
        private final int[] colour = new int[4];
        private final float[] normal = new float[3];
        private int overlay;
        private int count;

        /** The lights that can reach the face being drawn (indices into {@link #lights}), on the reuse path. */
        private final int[] reach;
        private int reachCount;
        /** A face lit cell by cell, on the reuse path: its (n + 1) x (n + 1) corner points, each worked out once. */
        private final float[] gridAt = new float[(MAX_CELLS + 1) * (MAX_CELLS + 1) * 3];
        private final float[] gridTex = new float[(MAX_CELLS + 1) * (MAX_CELLS + 1) * 2];
        private final int[] gridLit = new int[(MAX_CELLS + 1) * (MAX_CELLS + 1)];

        /** Faces no longer than this (blocks) near a light are lit at their corners; longer ones cell by cell. */
        private final float cellSize;
        /** The light worked out for each face on earlier frames, reused while nothing it depends on changed; or null. */
        @org.jetbrains.annotations.Nullable private final SpillCache cache;
        /** From the frame the vertices arrive in (camera-relative) to the model's own, where a parked vehicle stands still. */
        private final Matrix4f toModel;
        /** The face being drawn, counted from the first this draw. */
        private int face;
        private final float[] modelCorners = new float[12];

        SpillConsumer(VertexConsumer out, float[][] lights, float cellSize, @org.jetbrains.annotations.Nullable SpillCache cache,
                      Matrix4f pose) {
            this.out = out;
            this.lights = lights;
            this.reach = new int[lights.length];
            this.cellSize = cellSize;
            this.cache = cache;
            this.toModel = new Matrix4f(pose).invert();
            if (cache != null) {
                float[][] inModel = new float[lights.length][];
                Vector3f at = new Vector3f();
                for (int k = 0; k < lights.length; k++) {
                    float[] light = lights[k].clone();
                    this.toModel.transformPosition(at.set(light[0], light[1], light[2]));
                    light[0] = at.x;
                    light[1] = at.y;
                    light[2] = at.z;
                    inModel[k] = light;
                }
                cache.beginDraw(inModel);
            }
        }

        @Override
        public void addVertex(float x, float y, float z, int argb, float u, float v, int overlay, int light,
                              float nx, float ny, float nz) {
            int i = this.count;
            this.position[i * 3] = x;
            this.position[i * 3 + 1] = y;
            this.position[i * 3 + 2] = z;
            this.uv[i * 2] = u;
            this.uv[i * 2 + 1] = v;
            if (i == 0) {
                float length = Mth.sqrt(nx * nx + ny * ny + nz * nz);
                float scale = length > 1.0E-6F ? 1.0F / length : 0.0F;
                this.normal[0] = nx * scale;
                this.normal[1] = ny * scale;
                this.normal[2] = nz * scale;
                this.overlay = overlay;
            }
            if (++this.count == 4) {
                this.count = 0;
                this.flush();
            }
        }

        /** At most this many cells along a face's side. */
        private static final int MAX_CELLS = 16;

        /** Check mode: the cube being drawn is one {@link #wanted} would leave out, so it must come out dark. */
        private boolean expectDark;

        /**
         * Whether any light can reach the cube (in its bone's frame {@code bone}): its sphere's middle in the camera's
         * frame, its radius scaled by the bone's (Frobenius norm, never less than the largest stretch). A light farther
         * than its radius plus three of the sphere's radii, plus the 0.1% pull and rounding {@link #gatherReach} allows,
         * misses every face's own reach test (each face's middle is within one radius of the sphere's, its corners within
         * two), so a cube with no light that near draws nothing, and GeckoLib needn't move its vertices.
         */
        @Override
        public boolean wanted(com.geckolib.cache.model.cuboid.GeoCube cube, VehicleBones.Sphere sphere, org.joml.Matrix4f m) {
            if (!VehicleDrawCulling.spillReuse && !VehicleDrawCulling.spillCheck) {
                return true;
            }
            float x = sphere.x();
            float y = sphere.y();
            float z = sphere.z();
            float cx = m.m00() * x + m.m10() * y + m.m20() * z + m.m30();
            float cy = m.m01() * x + m.m11() * y + m.m21() * z + m.m31();
            float cz = m.m02() * x + m.m12() * y + m.m22() * z + m.m32();
            float scale = Mth.sqrt(m.m00() * m.m00() + m.m01() * m.m01() + m.m02() * m.m02() + m.m10() * m.m10() + m.m11() * m.m11()
                    + m.m12() * m.m12() + m.m20() * m.m20() + m.m21() * m.m21() + m.m22() * m.m22());
            float r = sphere.radius() * scale;
            float margin = 3.0F * r + 0.001F * (Mth.sqrt(cx * cx + cy * cy + cz * cz) + r) + 0.05F;
            boolean reach = false;
            for (float[] light : this.lights) {
                float limit = light[7] + margin;
                if (square(light[0] - cx) + square(light[1] - cy) + square(light[2] - cz) < limit * limit) {
                    reach = true;
                    break;
                }
            }
            if (!reach) {
                VehicleDrawCulling.spillCubesSkipped++;
            }
            if (VehicleDrawCulling.spillCheck) {
                // Drawn anyway, and flushed faces checked: none of it may come out lit.
                this.expectDark = !reach;
                return true;
            }
            return reach;
        }

        private void flush() {
            if (VehicleDrawCulling.spillCheck) {
                // Both ways, compared vertex by vertex: the reuse path must write exactly what the full one does.
                Recorder full = new Recorder();
                Recorder reused = new Recorder();
                this.flushTo(full, false);
                this.flushTo(reused, true);
                VehicleDrawCulling.spillFacesChecked++;
                if (!full.sameAs(reused) || this.expectDark && !full.isEmpty()) {
                    VehicleDrawCulling.spillFacesDiffering++;
                }
                full.replay(this.out);
                return;
            }
            this.flushTo(this.out, VehicleDrawCulling.spillReuse);
        }

        /**
         * One face. The full path works out every corner's light from every light. The reuse path (2026-11-26: the FSV-6's
         * room lamp sent this pass to 42% of the render thread) writes the same vertices with less work: only the lights
         * that can reach the face are summed (the others add nothing anywhere on it), and a face lit cell by cell works
         * out each grid point once instead of once for each of the up to four cells round it.
         */
        private void flushTo(VertexConsumer target, boolean reuse) {
            // Counted before any face is left out, so a face that drops out of reach doesn't shift the ones after it.
            int faceIndex = this.face++;
            float[] p = this.position;
            float edgeU = Mth.sqrt(square(p[3] - p[0]) + square(p[4] - p[1]) + square(p[5] - p[2]));
            float edgeV = Mth.sqrt(square(p[9] - p[0]) + square(p[10] - p[1]) + square(p[11] - p[2]));
            int n = Math.min(MAX_CELLS, Math.max(1, (int) Math.ceil(Math.max(edgeU, edgeV) / this.cellSize)));
            boolean cells = n > 1 && this.nearLight(edgeU, edgeV);
            if (reuse) {
                this.gatherReach();
                if (this.reachCount == 0) {
                    // No light reaches any point of it: every corner would come out dark, and a dark face isn't drawn.
                    return;
                }
                if (this.cache != null) {
                    this.cachedFace(target, faceIndex, cells ? n : 0);
                    return;
                }
            }
            if (cells) {
                // A long face near a light (a cabin's cable run, a ceiling panel) is lit cell by cell: worked out only at
                // its corners, one end's colour ran its whole length as a neon line, and a panel whose corners were all
                // out of a lamp's reach stayed black round it (the CH-47's cabin at night, 2026-11-25). The cells are
                // an n by n grid laid on the face's own two triangles (split along corners 0-2, as it is drawn), so on a
                // face that isn't flat they stay on the drawn surface: laid on a bilinear patch, they sank behind it in
                // dark jagged streaks.
                if (reuse) {
                    this.grid(target, n);
                } else {
                    for (int j = 0; j < n; j++) {
                        for (int i = 0; i < n; i++) {
                            this.cell(target, i / (float) n, j / (float) n, (i + 1) / (float) n, (j + 1) / (float) n);
                        }
                    }
                }
                return;
            }
            boolean any = false;
            for (int i = 0; i < 4; i++) {
                this.colour[i] = reuse ? this.shade(p[i * 3], p[i * 3 + 1], p[i * 3 + 2], this.reach, this.reachCount)
                        : this.light(p[i * 3], p[i * 3 + 1], p[i * 3 + 2]);
                any |= (this.colour[i] >>> 24) > 1;
            }
            if (!any) {
                return;
            }
            for (int i = 0; i < 4; i++) {
                target.addVertex(p[i * 3], p[i * 3 + 1], p[i * 3 + 2],
                        this.colour[i], this.uv[i * 2], this.uv[i * 2 + 1], this.overlay, 0x00F000F0,
                        this.normal[0], this.normal[1], this.normal[2]);
            }
            VehicleDrawCulling.spillQuads++;
        }

        private static float square(float v) {
            return v * v;
        }

        /** Whether any light reaches the face: from its middle, within its radius and half the face's size. */
        private boolean nearLight(float edgeU, float edgeV) {
            float[] p = this.position;
            float cx = (p[0] + p[3] + p[6] + p[9]) * 0.25F;
            float cy = (p[1] + p[4] + p[7] + p[10]) * 0.25F;
            float cz = (p[2] + p[5] + p[8] + p[11]) * 0.25F;
            float half = 0.5F * Mth.sqrt(edgeU * edgeU + edgeV * edgeV);
            for (float[] light : this.lights) {
                float reach = light[7] + half;
                if (square(light[0] - cx) + square(light[1] - cy) + square(light[2] - cz) < reach * reach) {
                    return true;
                }
            }
            return false;
        }

        /**
         * The lights that may reach some point drawn for this face, in their order. Every point drawn lies among the
         * face's corners (a cell's corners are on its two triangles), pulled toward the camera by at most 0.1% of its
         * distance ({@link #point}): so within the farthest corner's distance of the face's middle, plus that 0.1%, plus a
         * margin for rounding. A light farther than that plus its radius adds nothing at any of them.
         */
        private void gatherReach() {
            float[] p = this.position;
            float cx = (p[0] + p[3] + p[6] + p[9]) * 0.25F;
            float cy = (p[1] + p[4] + p[7] + p[10]) * 0.25F;
            float cz = (p[2] + p[5] + p[8] + p[11]) * 0.25F;
            float corner = 0.0F;
            float far = 0.0F;
            for (int k = 0; k < 4; k++) {
                corner = Math.max(corner, square(p[k * 3] - cx) + square(p[k * 3 + 1] - cy) + square(p[k * 3 + 2] - cz));
                far = Math.max(far, square(p[k * 3]) + square(p[k * 3 + 1]) + square(p[k * 3 + 2]));
            }
            float margin = Mth.sqrt(corner) + 0.001F * Mth.sqrt(far) + 0.01F;
            int count = 0;
            for (int k = 0; k < this.lights.length; k++) {
                float[] light = this.lights[k];
                float reach = light[7] + margin;
                if (square(light[0] - cx) + square(light[1] - cy) + square(light[2] - cz) < reach * reach) {
                    this.reach[count++] = k;
                }
            }
            this.reachCount = count;
        }

        /** The cells of a face, as {@link #cell} draws them one by one, from a grid of corner points each lit once. */
        private void grid(VertexConsumer target, int n) {
            this.gridPoints(n);
            this.gridShade(n);
            this.gridCells(target, n);
        }

        /** The grid's corner points and texture coordinates. */
        private void gridPoints(int n) {
            int side = n + 1;
            for (int j = 0; j <= n; j++) {
                for (int i = 0; i <= n; i++) {
                    int q = j * side + i;
                    this.point(i / (float) n, j / (float) n, this.gridAt, q * 3, this.gridTex, q * 2);
                }
            }
        }

        /** The light at each of the grid's points, from the lights in reach. */
        private void gridShade(int n) {
            int points = (n + 1) * (n + 1);
            for (int q = 0; q < points; q++) {
                this.gridLit[q] = this.shade(this.gridAt[q * 3], this.gridAt[q * 3 + 1], this.gridAt[q * 3 + 2],
                        this.reach, this.reachCount);
            }
        }

        /**
         * A face on the reuse path, its light taken from {@link #cache} when the face, the lights in reach of it and those
         * lights themselves are where and as they were when it was worked out (in the model's own frame: a parked or
         * driven vehicle's hull and its lamps don't move in it, only turning parts do). The light is worked out from the
         * points a hair toward the camera ({@link #point}), so reused from another camera position it differs from a fresh
         * one by that 0.1% shift, far less than a pixel; positions and texture coordinates are always fresh.
         *
         * @param n the face's cells along each side, or 0 for a face lit at its corners
         */
        private void cachedFace(VertexConsumer target, int faceIndex, int n) {
            this.modelCorners();
            long mask = this.reachMask();
            int[] known = this.cache.lookup(faceIndex, n, mask, this.modelCorners);
            if (known != null) {
                VehicleDrawCulling.spillFacesReused++;
            } else {
                VehicleDrawCulling.spillFacesWorkedOut++;
            }
            if (n > 0) {
                int points = (n + 1) * (n + 1);
                this.gridPoints(n);
                int[] blocks;
                if (known != null && known.length == points) {
                    System.arraycopy(known, 0, this.gridLit, 0, points);
                    blocks = this.cache.blocks(faceIndex);
                } else {
                    this.gridShade(n);
                    blocks = this.flat() ? this.mergeCells(n) : null;
                    this.cache.store(faceIndex, n, mask, this.modelCorners, this.gridLit, points, blocks);
                }
                if (blocks != null) {
                    this.drawBlocks(target, n, blocks);
                } else {
                    this.gridCells(target, n);
                }
                return;
            }
            float[] p = this.position;
            if (known != null && known.length == 4) {
                System.arraycopy(known, 0, this.colour, 0, 4);
            } else {
                for (int i = 0; i < 4; i++) {
                    this.colour[i] = this.shade(p[i * 3], p[i * 3 + 1], p[i * 3 + 2], this.reach, this.reachCount);
                }
                this.cache.store(faceIndex, 0, mask, this.modelCorners, this.colour, 4, null);
            }
            boolean any = false;
            for (int i = 0; i < 4; i++) {
                any |= (this.colour[i] >>> 24) > 1;
            }
            if (!any) {
                return;
            }
            for (int i = 0; i < 4; i++) {
                target.addVertex(p[i * 3], p[i * 3 + 1], p[i * 3 + 2],
                        this.colour[i], this.uv[i * 2], this.uv[i * 2 + 1], this.overlay, 0x00F000F0,
                        this.normal[0], this.normal[1], this.normal[2]);
            }
            VehicleDrawCulling.spillQuads++;
        }

        /** Largest difference (0-255, any channel) between a cell's light and what a merged quad draws there. */
        private static final int MERGE_TOLERANCE = 3;
        private final int[] blockScratch = new int[MAX_CELLS * MAX_CELLS * 4];
        private int blockCount;

        /**
         * Whether the face is flat: on a flat face a quad over several cells draws on the same surface as the cells. (A
         * bent face is drawn cell by cell on its two triangles, as before.)
         */
        private boolean flat() {
            float[] p = this.position;
            float ax = p[3] - p[0], ay = p[4] - p[1], az = p[5] - p[2];
            float bx = p[9] - p[0], by = p[10] - p[1], bz = p[11] - p[2];
            float nx = ay * bz - az * by, ny = az * bx - ax * bz, nz = ax * by - ay * bx;
            float length = Mth.sqrt(nx * nx + ny * ny + nz * nz);
            if (length < 1.0E-8F) {
                return false;
            }
            float off = Math.abs((p[6] - p[0]) * nx + (p[7] - p[1]) * ny + (p[8] - p[2]) * nz) / length;
            return off < 1.0E-3F;
        }

        /**
         * The face's cells merged where the light changes evenly across them (2026-12-03: writing the vertices, with
         * Iris's extra data on each, was most of what was left of the spill pass once its light was cached). A block of
         * cells is drawn as one quad when the light the GPU spreads over that quad (linearly on each of its two triangles,
         * split along corners 0-2, as each cell's is) comes within {@link #MERGE_TOLERANCE} of every grid point inside it;
         * otherwise it is halved along its longer side, down to single cells. All-dark blocks are left out, as dark cells
         * were. Returns blocks of four grid indices (i0, j0, i1, j1).
         */
        private int[] mergeCells(int n) {
            this.blockCount = 0;
            this.mergeBlock(n, 0, 0, n, n);
            return java.util.Arrays.copyOf(this.blockScratch, this.blockCount * 4);
        }

        private void mergeBlock(int n, int i0, int j0, int i1, int j1) {
            int side = n + 1;
            boolean lit = false;
            for (int j = j0; j <= j1 && !lit; j++) {
                for (int i = i0; i <= i1; i++) {
                    if ((this.gridLit[j * side + i] >>> 24) > 1) {
                        lit = true;
                        break;
                    }
                }
            }
            if (!lit) {
                return;
            }
            if ((i1 - i0 == 1 && j1 - j0 == 1) || this.evenAcross(side, i0, j0, i1, j1)) {
                int k = this.blockCount++ * 4;
                this.blockScratch[k] = i0;
                this.blockScratch[k + 1] = j0;
                this.blockScratch[k + 2] = i1;
                this.blockScratch[k + 3] = j1;
                return;
            }
            if (i1 - i0 >= j1 - j0) {
                int mid = (i0 + i1) >>> 1;
                this.mergeBlock(n, i0, j0, mid, j1);
                this.mergeBlock(n, mid, j0, i1, j1);
            } else {
                int mid = (j0 + j1) >>> 1;
                this.mergeBlock(n, i0, j0, i1, mid);
                this.mergeBlock(n, i0, mid, i1, j1);
            }
        }

        /** Whether one quad over the block reproduces the light at each grid point in it. */
        private boolean evenAcross(int side, int i0, int j0, int i1, int j1) {
            int c0 = this.gridLit[j0 * side + i0];
            int c1 = this.gridLit[j0 * side + i1];
            int c2 = this.gridLit[j1 * side + i1];
            int c3 = this.gridLit[j1 * side + i0];
            float di = i1 - i0;
            float dj = j1 - j0;
            for (int j = j0; j <= j1; j++) {
                float t = (j - j0) / dj;
                for (int i = i0; i <= i1; i++) {
                    float s = (i - i0) / di;
                    float w0, w1, w2, w3;
                    if (s >= t) {
                        w0 = 1 - s;
                        w1 = s - t;
                        w2 = t;
                        w3 = 0;
                    } else {
                        w0 = 1 - t;
                        w1 = 0;
                        w2 = s;
                        w3 = t - s;
                    }
                    int actual = this.gridLit[j * side + i];
                    for (int shift = 0; shift < 32; shift += 8) {
                        float expected = w0 * ((c0 >>> shift) & 0xFF) + w1 * ((c1 >>> shift) & 0xFF)
                                + w2 * ((c2 >>> shift) & 0xFF) + w3 * ((c3 >>> shift) & 0xFF);
                        if (Math.abs(expected - ((actual >>> shift) & 0xFF)) > MERGE_TOLERANCE) {
                            return false;
                        }
                    }
                }
            }
            return true;
        }

        private void drawBlocks(VertexConsumer target, int n, int[] blocks) {
            int side = n + 1;
            for (int k = 0; k < blocks.length; k += 4) {
                int i0 = blocks[k];
                int j0 = blocks[k + 1];
                int i1 = blocks[k + 2];
                int j1 = blocks[k + 3];
                this.gridVertex(target, j0 * side + i0);
                this.gridVertex(target, j0 * side + i1);
                this.gridVertex(target, j1 * side + i1);
                this.gridVertex(target, j1 * side + i0);
            }
            VehicleDrawCulling.spillQuads += blocks.length / 4;
        }

        /** The face's corners in the model's own frame. */
        private void modelCorners() {
            Matrix4f m = this.toModel;
            float[] p = this.position;
            float[] c = this.modelCorners;
            for (int k = 0; k < 4; k++) {
                float x = p[k * 3];
                float y = p[k * 3 + 1];
                float z = p[k * 3 + 2];
                c[k * 3] = m.m00() * x + m.m10() * y + m.m20() * z + m.m30();
                c[k * 3 + 1] = m.m01() * x + m.m11() * y + m.m21() * z + m.m31();
                c[k * 3 + 2] = m.m02() * x + m.m12() * y + m.m22() * z + m.m32();
            }
        }

        /** The lights in reach as bits (light k as bit k), or 0 when one of them lies past the 64 a mask can hold. */
        private long reachMask() {
            long mask = 0L;
            for (int k = 0; k < this.reachCount; k++) {
                int light = this.reach[k];
                if (light >= 64) {
                    return 0L;
                }
                mask |= 1L << light;
            }
            return mask;
        }

        /** The grid's cells, each drawn unless all four of its corners are dark. */
        private void gridCells(VertexConsumer target, int n) {
            int side = n + 1;
            for (int j = 0; j < n; j++) {
                for (int i = 0; i < n; i++) {
                    int q0 = j * side + i;
                    int q1 = q0 + 1;
                    int q2 = q0 + side + 1;
                    int q3 = q0 + side;
                    if ((this.gridLit[q0] >>> 24) <= 1 && (this.gridLit[q1] >>> 24) <= 1
                            && (this.gridLit[q2] >>> 24) <= 1 && (this.gridLit[q3] >>> 24) <= 1) {
                        continue;
                    }
                    this.gridVertex(target, q0);
                    this.gridVertex(target, q1);
                    this.gridVertex(target, q2);
                    this.gridVertex(target, q3);
                    VehicleDrawCulling.spillQuads++;
                }
            }
        }

        private void gridVertex(VertexConsumer target, int q) {
            target.addVertex(this.gridAt[q * 3], this.gridAt[q * 3 + 1], this.gridAt[q * 3 + 2], this.gridLit[q],
                    this.gridTex[q * 2], this.gridTex[q * 2 + 1], this.overlay, 0x00F000F0,
                    this.normal[0], this.normal[1], this.normal[2]);
        }

        /**
         * The point (s, t) across the face (s along corners 0-1, t along 0-3) on its two triangles, a hair toward the
         * camera (positions are camera-relative), so the wash never loses the depth test to the face it lights; and its
         * texture coordinates.
         */
        private void point(float s, float t, float[] at, int a, float[] tex, int b) {
            // On triangle (0, 1, 2) below the diagonal, (0, 2, 3) above it.
            float w0;
            float w1;
            float w2;
            float w3;
            if (s >= t) {
                w0 = 1 - s;
                w1 = s - t;
                w2 = t;
                w3 = 0;
            } else {
                w0 = 1 - t;
                w1 = 0;
                w2 = s;
                w3 = t - s;
            }
            for (int c = 0; c < 3; c++) {
                at[a + c] = (w0 * this.position[c] + w1 * this.position[3 + c] + w2 * this.position[6 + c] + w3 * this.position[9 + c]) * 0.999F;
            }
            for (int c = 0; c < 2; c++) {
                tex[b + c] = w0 * this.uv[c] + w1 * this.uv[2 + c] + w2 * this.uv[4 + c] + w3 * this.uv[6 + c];
            }
        }

        /** One cell of the face, from (u0, v0) to (u1, v1) across it (corners 0-1 along u, 0-3 along v): the full path. */
        private void cell(VertexConsumer target, float u0, float v0, float u1, float v1) {
            float[][] corners = {{u0, v0}, {u1, v0}, {u1, v1}, {u0, v1}};
            float[] at = new float[12];
            float[] tex = new float[8];
            int[] lit = new int[4];
            boolean any = false;
            for (int k = 0; k < 4; k++) {
                this.point(corners[k][0], corners[k][1], at, k * 3, tex, k * 2);
                lit[k] = this.light(at[k * 3], at[k * 3 + 1], at[k * 3 + 2]);
                any |= (lit[k] >>> 24) > 1;
            }
            if (!any) {
                return;
            }
            for (int k = 0; k < 4; k++) {
                target.addVertex(at[k * 3], at[k * 3 + 1], at[k * 3 + 2], lit[k], tex[k * 2], tex[k * 2 + 1], this.overlay,
                        0x00F000F0, this.normal[0], this.normal[1], this.normal[2]);
            }
        }

        /** The colour and strength of the light at a point, from every light. */
        private int light(float x, float y, float z) {
            return this.shade(x, y, z, null, this.lights.length);
        }

        /** The light at a point from the first {@code count} lights, or those listed in {@code only}, in that order. */
        private int shade(float x, float y, float z, int[] only, int count) {
            float r = 0.0F;
            float g = 0.0F;
            float b = 0.0F;
            for (int k = 0; k < count; k++) {
                float[] light = this.lights[only == null ? k : only[k]];
                float dx = light[0] - x;
                float dy = light[1] - y;
                float dz = light[2] - z;
                float d2 = dx * dx + dy * dy + dz * dz;
                float radius = light[7];
                if (d2 >= radius * radius) {
                    continue;
                }
                float d = Mth.sqrt(d2);
                float reach = 1.0F - d / radius;
                float facing = d > 1.0E-4F ? (this.normal[0] * dx + this.normal[1] * dy + this.normal[2] * dz) / d : 1.0F;
                float wrap = light[8];
                float lit = Math.max(0.0F, facing * (1.0F - wrap) + wrap);
                float w = light[6] * reach * reach * lit;
                r += light[3] * w;
                g += light[4] * w;
                b += light[5] * w;
            }
            float max = Math.max(r, Math.max(g, b));
            if (max <= 0.004F) {
                return 0;
            }
            float alpha = Math.min(1.0F, max);
            return (Math.round(alpha * 255.0F) << 24)
                    | (Math.round(r / max * 255.0F) << 16)
                    | (Math.round(g / max * 255.0F) << 8)
                    | Math.round(b / max * 255.0F);
        }

        @Override
        public VertexConsumer addVertex(float x, float y, float z) {
            return this;
        }

        @Override
        public VertexConsumer setColor(int r, int g, int b, int a) {
            return this;
        }

        @Override
        public VertexConsumer setColor(int argb) {
            return this;
        }

        @Override
        public VertexConsumer setUv(float u, float v) {
            return this;
        }

        @Override
        public VertexConsumer setUv1(int u, int v) {
            return this;
        }

        @Override
        public VertexConsumer setUv2(int u, int v) {
            return this;
        }

        @Override
        public VertexConsumer setNormal(float x, float y, float z) {
            return this;
        }

        @Override
        public VertexConsumer setLineWidth(float width) {
            return this;
        }
    }

    /**
     * One vehicle's lamp spill from earlier frames: for each face (in the order the model draws them) its corners in the
     * model's own frame, the lights in reach of it, when it was worked out and the light at its points. The light falling
     * on a parked FSV-6 or CH-47 doesn't change from frame to frame, so it is worked out once, as a torch's light is
     * stored in the world rather than worked out every frame (2026-12-03: this pass was a quarter of the render thread's
     * work at the player's base). Render thread only.
     */
    static final class SpillCache {
        private static final it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap<SpillCache> BY_VEHICLE =
                new it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap<>();
        private static final long FORGET_NANOS = 10_000_000_000L;
        private static long lastPrune;
        /** How far (blocks) a corner or light may move, in the model's frame, before the light is worked out again. */
        private static final float MOVED = 2.0E-3F;
        /** How much a light's colour, strength, reach or wrap may change before it counts as changed. */
        private static final float CHANGED = 1.0E-4F;

        private long lastUsed;
        /** Draws so far; a face remembers the draw it was worked out in, a light the draw it last changed in. */
        private int draw;
        private float[][] lights = new float[0][];
        private final int[] lightChangedAt = new int[64];
        private float[] corners = new float[12 * 256];
        private int[] cells = new int[256];
        private long[] masks = new long[256];
        private int[] workedOutAt = new int[256];
        private int[][] lit = new int[256][];
        /** A face's merged blocks (see {@code SpillConsumer.mergeCells}), or null when it is drawn cell by cell. */
        private int[][] blocks = new int[256][];

        static SpillCache of(int vehicleId) {
            long now = System.nanoTime();
            if (now - lastPrune > FORGET_NANOS) {
                BY_VEHICLE.values().removeIf(cache -> now - cache.lastUsed > FORGET_NANOS);
                lastPrune = now;
            }
            SpillCache cache = BY_VEHICLE.computeIfAbsent(vehicleId, id -> new SpillCache());
            cache.lastUsed = now;
            return cache;
        }

        /**
         * A new draw with these lights (model frame). A light that moved or changed counts from this draw; one within the
         * tolerances keeps the values it was last worked out with, so a slow drift still adds up to a change.
         */
        void beginDraw(float[][] now) {
            this.draw++;
            if (this.lights.length < now.length) {
                this.lights = java.util.Arrays.copyOf(this.lights, now.length);
            }
            for (int k = 0; k < Math.min(now.length, 64); k++) {
                if (this.lights[k] == null || !same(this.lights[k], now[k])) {
                    this.lights[k] = now[k];
                    this.lightChangedAt[k] = this.draw;
                }
            }
        }

        private static boolean same(float[] a, float[] b) {
            for (int i = 0; i < a.length; i++) {
                if (Math.abs(a[i] - b[i]) > (i < 3 ? MOVED : CHANGED)) {
                    return false;
                }
            }
            return true;
        }

        /** The light at the face's points worked out before, or null if anything it depends on changed since. */
        @org.jetbrains.annotations.Nullable
        int[] lookup(int face, int cells, long mask, float[] modelCorners) {
            if (mask == 0L || face >= this.lit.length || this.lit[face] == null || this.cells[face] != cells
                    || this.masks[face] != mask) {
                return null;
            }
            int at = face * 12;
            for (int i = 0; i < 12; i++) {
                if (Math.abs(this.corners[at + i] - modelCorners[i]) > MOVED) {
                    return null;
                }
            }
            int when = this.workedOutAt[face];
            for (long m = mask; m != 0L; m &= m - 1L) {
                if (this.lightChangedAt[Long.numberOfTrailingZeros(m)] > when) {
                    return null;
                }
            }
            return this.lit[face];
        }

        void store(int face, int cells, long mask, float[] modelCorners, int[] values, int count,
                   int @org.jetbrains.annotations.Nullable [] merged) {
            if (mask == 0L) {
                return;
            }
            if (face >= this.lit.length) {
                int size = Math.max(face + 1, this.lit.length * 2);
                this.corners = java.util.Arrays.copyOf(this.corners, size * 12);
                this.cells = java.util.Arrays.copyOf(this.cells, size);
                this.masks = java.util.Arrays.copyOf(this.masks, size);
                this.workedOutAt = java.util.Arrays.copyOf(this.workedOutAt, size);
                this.lit = java.util.Arrays.copyOf(this.lit, size);
                this.blocks = java.util.Arrays.copyOf(this.blocks, size);
            }
            System.arraycopy(modelCorners, 0, this.corners, face * 12, 12);
            this.cells[face] = cells;
            this.masks[face] = mask;
            this.workedOutAt[face] = this.draw;
            this.blocks[face] = merged;
            int[] slot = this.lit[face];
            if (slot == null || slot.length != count) {
                slot = new int[count];
                this.lit[face] = slot;
            }
            System.arraycopy(values, 0, slot, 0, count);
        }

        int @org.jetbrains.annotations.Nullable [] blocks(int face) {
            return this.blocks[face];
        }
    }

    /** The vertices a draw wrote, to compare two ways of drawing the same thing (VehicleDrawCulling.spillCheck). */
    private static final class Recorder implements VertexConsumer {
        private float[] floats = new float[8 * 64];
        private int[] ints = new int[3 * 64];
        private int count;

        @Override
        public void addVertex(float x, float y, float z, int argb, float u, float v, int overlay, int light,
                              float nx, float ny, float nz) {
            if ((this.count + 1) * 8 > this.floats.length) {
                this.floats = java.util.Arrays.copyOf(this.floats, this.floats.length * 2);
                this.ints = java.util.Arrays.copyOf(this.ints, this.ints.length * 2);
            }
            int f = this.count * 8;
            int i = this.count * 3;
            this.floats[f] = x;
            this.floats[f + 1] = y;
            this.floats[f + 2] = z;
            this.floats[f + 3] = u;
            this.floats[f + 4] = v;
            this.floats[f + 5] = nx;
            this.floats[f + 6] = ny;
            this.floats[f + 7] = nz;
            this.ints[i] = argb;
            this.ints[i + 1] = overlay;
            this.ints[i + 2] = light;
            this.count++;
        }

        boolean isEmpty() {
            return this.count == 0;
        }

        /** The same vertices, bit for bit, in the same order. */
        boolean sameAs(Recorder other) {
            if (this.count != other.count) {
                return false;
            }
            for (int k = 0; k < this.count * 8; k++) {
                if (Float.floatToRawIntBits(this.floats[k]) != Float.floatToRawIntBits(other.floats[k])) {
                    return false;
                }
            }
            return java.util.Arrays.equals(this.ints, 0, this.count * 3, other.ints, 0, this.count * 3);
        }

        void replay(VertexConsumer out) {
            for (int k = 0; k < this.count; k++) {
                int f = k * 8;
                int i = k * 3;
                out.addVertex(this.floats[f], this.floats[f + 1], this.floats[f + 2], this.ints[i], this.floats[f + 3],
                        this.floats[f + 4], this.ints[i + 1], this.ints[i + 2], this.floats[f + 5], this.floats[f + 6],
                        this.floats[f + 7]);
            }
        }

        @Override
        public VertexConsumer addVertex(float x, float y, float z) {
            return this;
        }

        @Override
        public VertexConsumer setColor(int r, int g, int b, int a) {
            return this;
        }

        @Override
        public VertexConsumer setColor(int argb) {
            return this;
        }

        @Override
        public VertexConsumer setUv(float u, float v) {
            return this;
        }

        @Override
        public VertexConsumer setUv1(int u, int v) {
            return this;
        }

        @Override
        public VertexConsumer setUv2(int u, int v) {
            return this;
        }

        @Override
        public VertexConsumer setNormal(float x, float y, float z) {
            return this;
        }

        @Override
        public VertexConsumer setLineWidth(float width) {
            return this;
        }
    }
}
