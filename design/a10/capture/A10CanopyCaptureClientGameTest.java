package ttv.migami.jeg.gametest;

import com.google.gson.JsonParser;
import java.io.IOException;
import java.util.concurrent.atomic.AtomicBoolean;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.irisshaders.iris.api.v0.IrisApi;
import net.minecraft.client.CameraType;
import net.minecraft.client.Screenshot;
import ttv.migami.jeg.Reference;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;

public final class A10CanopyCaptureClientGameTest implements FabricClientGameTest {
    @Override
    public void runTest(ClientGameTestContext context) {
        context.runOnClient(mc -> {
            var model = Reference.id("geckolib/models/entity/vehicle/a10.geo.json");
            try (var reader = mc.getResourceManager().openAsReader(model)) {
                var bones = JsonParser.parseReader(reader).getAsJsonObject().getAsJsonArray("minecraft:geometry")
                        .get(0).getAsJsonObject().getAsJsonArray("bones");
                var body = bones.asList().stream().map(bone -> bone.getAsJsonObject())
                        .filter(bone -> bone.get("name").getAsString().equals("body")).findFirst().orElseThrow();
                long fragments = body.getAsJsonArray("cubes").asList().stream()
                        .map(cube -> cube.getAsJsonObject().getAsJsonArray("size"))
                        .filter(size -> size.get(0).getAsDouble() == 1 && size.get(1).getAsDouble() == 1
                                && size.get(2).getAsDouble() == 0.05)
                        .count();
                int expected = Boolean.getBoolean("jeg.a10CanopyBaseline") ? 12 : 0;
                if (fragments != expected) {
                    throw new AssertionError("Expected " + expected + " stray cubes in the A-10 resource, got " + fragments);
                }
            } catch (IOException e) {
                throw new AssertionError("Could not read the A-10 model", e);
            }
        });
        try (var world = context.worldBuilder().create()) {
            var server = world.getServer();
            server.runCommand("gamerule advance_time false");
            server.runCommand("gamerule advance_weather false");
            server.runCommand("gamerule spawn_mobs false");
            server.runCommand("weather clear");
            server.runCommand("time set noon");
            server.runCommand("gamemode creative @a");
            server.runCommand("tp @a 0.5 -60 0.5 0 0");
            server.runCommand("summon jeg:a10 0.5 -60 0.5");
            world.getClientLevel().waitForChunksRender();
            context.waitTicks(40);
            server.runCommand("ride @p mount @e[type=jeg:a10,limit=1]");
            context.runOnClient(mc -> {
                mc.options.setCameraType(CameraType.FIRST_PERSON);
                mc.options.hideGui = true;
            });
            context.waitTicks(65);
            context.runOnClient(mc -> {
                if (!(mc.player.getVehicle() instanceof VehicleEntity jet)
                        || !jet.vehicleDataId().getPath().equals("a10")) {
                    throw new AssertionError("Pilot must be seated in the A-10");
                }
            });
            for (boolean shader : new boolean[]{true, false}) {
                context.runOnClient(mc -> IrisApi.getInstance().getConfig().setShadersEnabledAndApply(shader));
                context.waitTicks(30);
                context.runOnClient(mc -> {
                    if (IrisApi.getInstance().isShaderPackInUse() != shader) {
                        throw new AssertionError("Unexpected shader state");
                    }
                });
                String mode = shader ? "photon" : "plain";
                server.runCommand("time set noon");
                context.waitTicks(35);
                capture(context, "canopy-" + mode + "-day");
                server.runCommand("time set midnight");
                context.waitTicks(70);
                capture(context, "canopy-" + mode + "-night");
            }
            server.runCommand("ride @p dismount");
            server.runCommand("gamemode spectator @a");
            server.runCommand("time set noon");
            server.runCommand("tp @a 6.5 -58.12 8.5 facing 0.5 -56.5 0.5");
            context.waitTicks(65);
            capture(context, "canopy-exterior-10-blocks");
            context.runOnClient(mc -> {
                mc.options.hideGui = false;
                IrisApi.getInstance().getConfig().setShadersEnabledAndApply(true);
            });
        }
    }

    private static void capture(ClientGameTestContext context, String name) {
        context.runOnClient(mc -> mc.gui.getChat().clearMessages(true));
        context.waitTicks(2);
        String filename = name + ".png";
        var saved = new AtomicBoolean();
        context.runOnClient(mc -> Screenshot.grab(mc.gameDirectory, filename, mc.getMainRenderTarget(),
                1, message -> saved.set(true)));
        context.waitFor(mc -> saved.get());
        if (!context.computeOnClient(mc -> new java.io.File(mc.gameDirectory, "screenshots/" + filename).isFile())) {
            throw new AssertionError("Missing screenshot " + filename);
        }
    }
}
