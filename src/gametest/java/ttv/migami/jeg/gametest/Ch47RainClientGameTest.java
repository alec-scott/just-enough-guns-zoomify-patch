package ttv.migami.jeg.gametest;

import java.util.List;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.renderer.WeatherEffectRenderer;
import net.minecraft.client.renderer.WeatherEffectRenderer.ColumnInstance;
import net.minecraft.client.renderer.state.level.WeatherRenderState;
import net.minecraft.world.phys.Vec3;
import ttv.migami.jeg.vehicle.cabin.CabinMath;
import ttv.migami.jeg.vehicle.cabin.CabinWeather;
import ttv.migami.jeg.vehicle.entity.ChinookEntity;

public final class Ch47RainClientGameTest implements FabricClientGameTest {
    @Override
    public void runTest(ClientGameTestContext context) {
        try (var world = context.worldBuilder().create()) {
            var server = world.getServer();
            server.runCommand("gamemode creative @a");
            server.runCommand("weather rain");
            server.runCommand("summon jeg:ch47 0.5 -60 10.5 {Tags:[\"rain_test\"]}");
            server.runCommand("tp @a 0.5 -59 7.8 0 0");
            world.getClientLevel().waitForChunksRender();
            context.waitTicks(130);
            context.runOnClient(mc -> {
                ChinookEntity cabin = null;
                for (var entity : mc.level.entitiesForRendering()) {
                    if (entity instanceof ChinookEntity chinook) {
                        cabin = chinook;
                        break;
                    }
                }
                if (cabin == null) {
                    throw new AssertionError("Chinook did not spawn");
                }
                Vec3 camera = mc.gameRenderer.getMainCamera().position();
                List<CabinWeather.Cover> covers = CabinWeather.near(mc.level, camera, 8, 1.0F);
                var room = covers.stream().filter(cover -> cover.contains(camera)).findFirst()
                        .orElseThrow(() -> new AssertionError("camera never entered the walk-in cabin"));
                if (room.openToRain() || CabinWeather.rainTransmission() >= 0.3F) {
                    throw new AssertionError("a closed ramp should muffle rain");
                }
                WeatherEffectRenderer weather = new WeatherEffectRenderer();
                WeatherRenderState state = new WeatherRenderState();
                weather.extractRenderState(mc.level, 140, 1.0F, camera, state);
                double roof = CabinMath.toWorld(cabin.localToWorld(1.0F), new Vec3(0, ChinookEntity.ROOF_Y, 0)).y;
                if (state.intensity < 0.5F || state.rainColumns.isEmpty()) {
                    throw new AssertionError("weather extraction did not see outdoor rain");
                }
                assertColumnAbove(state.rainColumns, 0, 10, roof);
                if (state.rainColumns.stream().noneMatch(column -> column.x() == 5 && column.z() == 10 && column.bottomY() < roof)) {
                    throw new AssertionError("outdoor rain alongside cabin disappeared");
                }
                if (!CabinWeather.blocksSplash(covers, camera.x, camera.y, camera.z)
                        || CabinWeather.blocksSplash(covers, 5.5, camera.y, camera.z)) {
                    throw new AssertionError("rain splash cover did not distinguish inside and outside");
                }
                Vec3 pilot = CabinMath.toWorld(cabin.localToWorld(1.0F), new Vec3(-0.85, 2.5, 6.75));
                Vec3 copilot = CabinMath.toWorld(cabin.localToWorld(1.0F), new Vec3(0.85, 2.5, 6.75));
                if (covers.stream().noneMatch(cover -> cover.contains(pilot) && cover.contains(copilot))) {
                    throw new AssertionError("both cockpit seats should have a roof");
                }

                // Exercise the same column and splash paths with an airborne hull, yaw, pitch and bank.
                cabin.setPos(0.5, -54.0, 10.5);
                cabin.setYRot(25.0F);
                cabin.setXRot(-12.0F);
                cabin.setRoll(28.0F);
                var bankedPose = cabin.localToWorld(1.0F);
                Vec3 bankedCamera = CabinMath.toWorld(bankedPose, new Vec3(0.0, 2.6, 0.0));
                var bankedCovers = CabinWeather.near(mc.level, bankedCamera, 8, 1.0F);
                state.reset();
                weather.extractRenderState(mc.level, 141, 1.0F, bankedCamera, state);
                assertColumnAbove(state.rainColumns, (int) Math.floor(bankedCamera.x),
                        (int) Math.floor(bankedCamera.z), bankedCamera.y);
                if (!CabinWeather.blocksSplash(bankedCovers, bankedCamera.x, bankedCamera.y, bankedCamera.z)) {
                    throw new AssertionError("airborne banked cabin lost splash cover");
                }
            });
            server.runCommand("data merge entity @e[tag=rain_test,limit=1] {RampTarget:2,RampAngle:-25f}");
            context.waitTicks(100);
            context.runOnClient(mc -> {
                Vec3 camera = mc.gameRenderer.getMainCamera().position();
                var cover = CabinWeather.near(mc.level, camera, 8, 1.0F).stream()
                        .filter(item -> item.contains(camera)).findFirst()
                        .orElseThrow(() -> new AssertionError("camera left the cabin"));
                if (!cover.openToRain() || CabinWeather.rainTransmission() <= 0.3F || CabinWeather.rainTransmission() >= 1.0F) {
                    throw new AssertionError("opening the ramp should open up the rain sound");
                }
            });
            server.runCommand("fillbiome -12 -64 -3 12 -40 26 minecraft:snowy_plains");
            context.waitTicks(40);
            context.runOnClient(mc -> {
                Vec3 camera = mc.gameRenderer.getMainCamera().position();
                WeatherRenderState snow = new WeatherRenderState();
                new WeatherEffectRenderer().extractRenderState(mc.level, 180, 1.0F, camera, snow);
                assertColumnAbove(snow.snowColumns, 0, 10, -56.0D);
                if (snow.snowColumns.stream().noneMatch(column -> column.x() == 5 && column.z() == 10 && column.bottomY() < -56.0D)) {
                    throw new AssertionError("outdoor snow alongside cabin disappeared");
                }
            });
        }
    }

    private static void assertColumnAbove(List<ColumnInstance> columns, int x, int z, double protectedY) {
        var overhead = columns.stream().filter(column -> column.x() == x && column.z() == z).findFirst();
        if (overhead.isEmpty() || overhead.orElseThrow().bottomY() < protectedY) {
            throw new AssertionError("weather column should end above the cabin at " + x + ", " + z + " (roof " + protectedY + "): " + overhead);
        }
    }
}
