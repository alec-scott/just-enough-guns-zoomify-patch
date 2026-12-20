package ttv.migami.jeg.vehicle.client.render;

import com.geckolib.renderer.base.GeoRenderer;
import com.geckolib.renderer.base.RenderPassInfo;
import com.geckolib.renderer.layer.GeoRenderLayer;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;

final class Ac130CockpitLayer<T extends VehicleEntity> extends GeoRenderLayer<T, Void, VehicleRenderState> {
    private static final Identifier FLIGHT = A10CockpitLayer.id("ac130_flight");
    private static final Identifier SYSTEMS = A10CockpitLayer.id("ac130_engineer");
    private static final Identifier SWITCHES = A10CockpitLayer.id("ac130_switches");
    private static final Identifier CREW = A10CockpitLayer.id("ac130_crew");
    private static final Identifier VENT = A10CockpitLayer.id("ac130_vent");
    private static final Identifier CABIN_LINING = A10CockpitLayer.id("ac130_cabin_lining");
    private static final Identifier CABIN_AIR = A10CockpitLayer.id("ac130_cabin_air");
    private static final Identifier WHITE = A10CockpitLayer.id("screen_white");
    private static final float FLIGHT_SCALE = .55F;
    private static final float ENGINEER_SCALE = .52F;
    private static final CockpitPanel PILOT = panel(-14.59F, 57.9F, -159.29F, FLIGHT_SCALE);
    private static final CockpitPanel COPILOT = panel(4.69F, 57.9F, -159.29F, FLIGHT_SCALE);
    private static final CockpitPanel ENGINEER = panel(-3.64F, 56.2F, -142.94F, ENGINEER_SCALE);
    private static final float[] CREW_SCALES = {.76F, .38F, .27F};
    private static final CockpitPanel[] CREW_SILLS = {
            crewSill(-43.7F, -89.87F, CREW_SCALES[0]),
            crewSill(-40.55F, 35.78F, CREW_SCALES[1]),
            crewSill(-39.35F, 71.78F, CREW_SCALES[2])
    };

    Ac130CockpitLayer(GeoRenderer<T, Void, VehicleRenderState> renderer) {
        super(renderer);
    }

    private static CockpitPanel panel(float x, float y, float z, float scale) {
        return new CockpitPanel(new Vector3f(x, y, z).div(scale), new Vector3f(1, 0, 0),
                new Vector3f(0, -1, .12F), new Vector3f(0, .12F, 1));
    }

    private static CockpitPanel crewSill(float x, float z, float scale) {
        return new CockpitPanel(new Vector3f(x, 34.88F - 2.2F * scale, z + 5 * scale).div(scale),
                new Vector3f(0, 0, -1), new Vector3f(-.22F, -1, 0), new Vector3f(1, -.22F, 0));
    }

    @Override
    public void submitRenderTask(RenderPassInfo<VehicleRenderState> pass, SubmitNodeCollector collector) {
        VehicleEntity plane = pass.renderState().vehicle;
        var mc = Minecraft.getInstance();
        if (plane == null || mc.player == null || mc.player.getVehicle() != plane
                || !mc.options.getCameraType().isFirstPerson()) return;
        int seat = plane.getSeatIndex(mc.player);
        if (seat < 0 || seat > 5 || plane.isPortCrewStation(seat)) return;
        PoseStack model = new PoseStack();
        model.last().set(pass.getModelRenderMatrixPose());
        boolean powered = AircraftLights.lampsOn(plane);
        float partial = Mth.clamp(pass.renderState().ageInTicks - plane.tickCount, 0, 1);
        float level = Mth.lerp(AircraftLights.nightSwitch(partial), 1F, .62F);
        if (seat >= 1 && seat <= 3) {
            submitCrewSill(collector, model, seat - 1, pass.packedLight(), powered, level);
            return;
        }

        boolean engineer = seat == 5;
        CockpitPanel panel = engineer ? ENGINEER : seat == 0 ? PILOT : COPILOT;
        float scale = engineer ? ENGINEER_SCALE : FLIGHT_SCALE;
        model.scale(scale, scale, scale);
        int faceLight = powered ? CockpitPanel.FULL_BRIGHT : pass.packedLight();
        collector.submitCustomGeometry(model, RenderTypes.entityCutout(WHITE), (p, b) -> {
            housing(panel, p, b, engineer, faceLight);
            paddedRail(panel, p, b, -.95F, 18.95F, -.4F, pass.packedLight());
            if (engineer) {
                paddedRail(panel, p, b, -5.7F, -.75F, 1.25F, pass.packedLight());
                paddedRail(panel, p, b, 18.75F, 23.7F, 1.25F, pass.packedLight());
            } else {
                housingQuad(p, b, panel.p(17.9F, 1.24F, -.32F), panel.p(26.45F, 1.24F, -2.29F),
                        panel.p(26.45F, 7.17F, -2.29F), panel.p(17.9F, 7.17F, -.32F),
                        panel.out, 0xFF2B3439, faceLight);
                paddedRail(panel, p, b, -5.5F, -.85F, 1.25F, pass.packedLight());
            }
        });
        collector.submitCustomGeometry(model, RenderTypes.entityCutout(engineer ? SYSTEMS : FLIGHT), (p, b) ->
                CockpitPanel.quad(p, b, panel.p(0,0,0), panel.p(18,0,0), panel.p(18,7,0), panel.p(0,7,0),
                        0,0,1,1, CockpitPanel.grey(level), faceLight, panel.out));
        collector.submitCustomGeometry(model, RenderTypes.entityCutout(VENT), (p, b) -> {
            vent(panel, p, b, engineer ? -5.5F : -5.35F, faceLight, level);
            if (engineer) vent(panel, p, b, 18.95F, faceLight, level);
        });
        if (!engineer) {
            collector.submitCustomGeometry(model, RenderTypes.entityCutout(SWITCHES), (p, b) ->
                    CockpitPanel.quad(p, b, panel.p(18.35F, 1.55F, -.15F), panel.p(26.1F, 1.55F, -2.1F),
                            panel.p(26.1F, 6.75F, -2.1F), panel.p(18.35F, 6.75F, -.15F),
                            0, 0, 1, 1, CockpitPanel.grey(level), faceLight, panel.out));
        }
        if (!powered) return;

        Vec3 angles = plane.poseAngles(partial);
        Vec3 velocity = plane.getDeltaMovement();
        int ink = CockpitPanel.argb(0xACDFD6, level * .83F);
        float gear = plane.jetGear(partial);
        boolean flaps = Ac130Renderer.flapTravel(plane, partial) > .01F;
        int hull = Math.round(100 * plane.vehicleHealth() / Math.max(1, plane.maxVehicleHealth()));
        int energy = Math.round(100F * plane.vehicleEnergy() / Math.max(1, plane.maxVehicleEnergy()));
        int altitude = engineer ? 0 : (int) Math.round(plane.exactAltitudeAboveGround());
        collector.order(1).submitCustomGeometry(model, RenderTypes.eyes(WHITE), (p, b) -> {
            if (!engineer) {
                panel.ground(p,b,2.63F,2.72F,.45F,1.03F,4.79F,4.34F,(float)-angles.y,(float)angles.z,
                        .04F,.04F,CockpitPanel.argb(0x72513B,level));
                panel.attitude(p,b,2.63F,2.72F,.45F,1.03F,4.79F,4.34F,(float)-angles.y,(float)angles.z,
                        .04F,.06F,0xF0F1DA,level,0,.16F,.055F);
                digits(panel,p,b,5.77F,1.2F,1.04F,(int)Math.round(velocity.length()*20),ink);
                digits(panel,p,b,9.86F,1.2F,.88F,altitude,ink);
                digits(panel,p,b,14.05F,1.2F,.96F,(int)Math.round(velocity.y*20),ink);
                digits(panel,p,b,5.8F,3.56F,.71F,Math.round(Mth.positiveModulo((float)angles.x+180,360))%360,ink);
                indicator(panel, p, b, 15.22F, 0x8ECEB9, level, true);
                indicator(panel, p, b, 16.2F, 0x92D99A, level, plane.jetSpool() > .1F);
                indicator(panel, p, b, 17.18F, 0xF9BA69, level, energy < 15);
            }
            for (int i=0; i<4; i++) {
                float spool = Mth.clamp((plane.jetSpool()-i*.018F)/(1-i*.018F),0,1);
                panel.needle(p,b,engineer ? 2.3F+i*4.4F : 1.05F+i*1.88F,engineer ? 2.7F : 6.02F,
                        engineer ? 1.26F : .51F,(-135+270*spool)*Mth.DEG_TO_RAD,.07F,.08F,ink);
            }
            digits(panel,p,b,engineer ? 5.21F : 8.32F,engineer ? 5.49F : 5.66F,.81F,hull,ink);
            digits(panel,p,b,engineer ? .93F : 11.59F,engineer ? 5.49F : 5.66F,.81F,energy,ink);
            digits(panel,p,b,engineer ? 9.55F : 10.05F,engineer ? 5.49F : 3.56F,.71F,Math.round(100*gear),ink);
            digits(panel,p,b,engineer ? 13.87F : 14.28F,engineer ? 5.49F : 3.56F,.71F,flaps ? 1 : 0,ink);
        });
    }

    private static void submitCrewSill(SubmitNodeCollector collector, PoseStack model, int index, int light,
                                       boolean powered, float level) {
        CockpitPanel sill = CREW_SILLS[index];
        model.scale(CREW_SCALES[index], CREW_SCALES[index], CREW_SCALES[index]);
        int faceLight = powered ? CockpitPanel.FULL_BRIGHT : light;
        collector.submitCustomGeometry(model, RenderTypes.entityCutout(WHITE), (p, b) -> {
            paddedRail(sill, p, b, -.5F, 10.5F, 0, light);
            housingQuad(p, b, sill.p(-.5F, 0, -.05F), sill.p(10.5F, 0, -.05F),
                    sill.p(10.5F, 3.33F, -.05F), sill.p(-.5F, 3.33F, -.05F),
                    sill.out, 0xFF202B31, light);
            housingQuad(p, b, sill.p(-.5F, 2.85F, .12F), sill.p(10.5F, 2.85F, .12F),
                    sill.p(10.5F, 3.08F, .52F), sill.p(-.5F, 3.08F, .52F),
                    sill.out, 0xFF2B363C, light);
        });
        collector.submitCustomGeometry(model, RenderTypes.entityCutout(CREW), (p, b) ->
                CockpitPanel.quad(p, b, sill.p(0, .26F, 0), sill.p(10, .26F, 0),
                        sill.p(10, 2.8F, 0), sill.p(0, 2.8F, 0), 0, index / 3F, 1, (index + 1) / 3F,
                        CockpitPanel.grey(level * .81F), faceLight, sill.out));
        if (index > 0) {
            collector.submitCustomGeometry(model, RenderTypes.entityCutout(CABIN_LINING), (p, b) -> {
                trimFace(sill, p, b, -3.15F, -6.7F, .1F, -.38F, .07F, level * .65F, faceLight);
                trimFace(sill, p, b, 9.9F, -6.7F, 13.15F, -.38F, .07F, level * .65F, faceLight);
            });
            collector.submitCustomGeometry(model, RenderTypes.entityCutout(CABIN_AIR), (p, b) ->
                    trimFace(sill, p, b, 10.05F, -4.5F, 12.65F, -1.65F, .26F, level * .80F, faceLight));
        }
    }

    private static void trimFace(CockpitPanel panel, PoseStack.Pose pose, VertexConsumer buffer, float left,
                                 float top, float right, float bottom, float depth, float level, int light) {
        CockpitPanel.quad(pose, buffer, panel.p(left, top, depth), panel.p(right, top, depth),
                panel.p(right, bottom, depth), panel.p(left, bottom, depth),
                0, 0, 1, 1, CockpitPanel.grey(level), light, panel.out);
    }

    private static void vent(CockpitPanel panel, PoseStack.Pose pose, VertexConsumer buffer, float left,
                             int light, float level) {
        CockpitPanel.quad(pose, buffer, panel.p(left, 1.36F, .03F), panel.p(left + 4.46F, 1.36F, .03F),
                panel.p(left + 4.46F, 5.45F, .03F), panel.p(left, 5.45F, .03F),
                0, 0, 1, 1, CockpitPanel.grey(level * .79F), light, panel.out);
    }

    private static void paddedRail(CockpitPanel panel, PoseStack.Pose pose, VertexConsumer buffer,
                                   float left, float right, float v, int light) {
        Vector3f topNormal = new Vector3f(panel.down).negate();
        housingQuad(pose, buffer, panel.p(left, v - .72F, -.92F), panel.p(right, v - .72F, -.92F),
                panel.p(right, v - .65F, .44F), panel.p(left, v - .65F, .44F), topNormal, 0xFF344047, light);
        housingQuad(pose, buffer, panel.p(left, v - .65F, .44F), panel.p(right, v - .65F, .44F),
                panel.p(right, v - .27F, 1F), panel.p(left, v - .27F, 1F), topNormal, 0xFF455057, light);
        housingQuad(pose, buffer, panel.p(left, v - .27F, 1F), panel.p(right, v - .27F, 1F),
                panel.p(right, v + .23F, .88F), panel.p(left, v + .23F, .88F), panel.out, 0xFF303B40, light);
        housingQuad(pose, buffer, panel.p(left, v + .23F, .88F), panel.p(right, v + .23F, .88F),
                panel.p(right, v + .26F, -.05F), panel.p(left, v + .26F, -.05F), panel.out, 0xFF222B30, light);
    }

    private static void indicator(CockpitPanel panel, PoseStack.Pose pose, VertexConsumer buffer,
                                  float x, int colour, float level, boolean active) {
        if (active) {
            panel.face(pose, buffer, x - .15F, 5.95F, .30F, .16F, .09F,
                    CockpitPanel.argb(colour, level * .8F));
        }
    }

    private static void housing(CockpitPanel panel, PoseStack.Pose pose, VertexConsumer buffer,
                                boolean engineer, int light) {
        float left = -.45F, right = 18.45F, top = -.4F, bottom = engineer ? 20F : 15F;
        float back = engineer ? -3F : -8F;
        float rearTop = engineer ? top : 3F;
        int edge = 0xFF252F34;
        int apron = 0xFF1C252B;
        housingQuad(pose, buffer, panel.p(left, top, -.1F), panel.p(right, top, -.1F),
                panel.p(right, bottom, -.1F), panel.p(left, bottom, -.1F), panel.out, apron, light);
        housingQuad(pose, buffer, panel.p(left, rearTop, back), panel.p(right, rearTop, back),
                panel.p(right, top, -.1F), panel.p(left, top, -.1F), new Vector3f(panel.down).negate(), edge, light);
        housingQuad(pose, buffer, panel.p(left, top, -.1F), panel.p(right, top, -.1F),
                panel.p(right, top, .65F), panel.p(left, top, .65F), new Vector3f(panel.down).negate(), edge, light);
        housingQuad(pose, buffer, panel.p(left, top, .65F), panel.p(right, top, .65F),
                panel.p(right, -.08F, .65F), panel.p(left, -.08F, .65F), panel.out, edge, light);
        housingQuad(pose, buffer, panel.p(left, top, -.1F), panel.p(left, bottom, -.1F),
                panel.p(left, bottom, back), panel.p(left, rearTop, back), new Vector3f(panel.across).negate(), edge, light);
        housingQuad(pose, buffer, panel.p(right, rearTop, back), panel.p(right, bottom, back),
                panel.p(right, bottom, -.1F), panel.p(right, top, -.1F), panel.across, edge, light);
    }

    private static void housingQuad(PoseStack.Pose pose, VertexConsumer buffer, Vector3f a, Vector3f b,
                                    Vector3f c, Vector3f d, Vector3f normal, int colour, int light) {
        CockpitPanel.quad(pose, buffer, a, b, c, d, .5F, .5F, .5F, .5F, colour, light, normal);
    }

    private static void digits(CockpitPanel panel, PoseStack.Pose pose, VertexConsumer buffer,
                               float x, float y, float h, int value, int ink) {
        panel.text(pose,buffer,Integer.toString(value),x,y,h,.09F,ink,0,0,18,7);
    }
}
