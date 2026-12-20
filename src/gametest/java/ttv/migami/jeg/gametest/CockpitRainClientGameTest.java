package ttv.migami.jeg.gametest;

import java.util.ArrayList;
import java.util.List;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.renderer.WeatherEffectRenderer.ColumnInstance;
import net.minecraft.util.Mth;
import net.minecraft.client.CameraType;
import net.fabricmc.loader.api.FabricLoader;
import net.irisshaders.iris.api.v0.IrisApi;
import net.minecraft.world.phys.Vec3;
import ttv.migami.jeg.Reference;
import ttv.migami.jeg.vehicle.data.VehicleDataManager;
import ttv.migami.jeg.vehicle.cabin.CabinMath;
import ttv.migami.jeg.vehicle.cabin.CabinWeather;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;

public final class CockpitRainClientGameTest implements FabricClientGameTest {
    private static final List<String> OPEN_MOUNTS = List.of("sentry", "laser_tower", "waveforce_tower",
            "hpj11", "light_combat_vehicle");

    @Override
    public void runTest(ClientGameTestContext context) {
        try (var world = context.worldBuilder().create()) {
            var server = world.getServer();
            server.runCommand("summon jeg:a10 0 -60 0");
            server.runCommand("summon jeg:ac130 24 -60 0");
            world.getClientLevel().waitForChunksRender();
            context.waitTicks(30);
            context.runOnClient(mc -> {
                for (String kind : OPEN_MOUNTS) {
                    var id = Reference.id(kind);
                    var data = VehicleDataManager.get(id);
                    if (!data.id().equals(id) || !data.weatherCover().isEmpty()) {
                        throw new AssertionError("Expected an exposed mount definition for " + id);
                    }
                }
                int stations = 0;
                for (var entity : mc.level.entitiesForRendering()) {
                    if (!(entity instanceof VehicleEntity vehicle)) continue;
                    for (var seat : vehicle.vehicleData().defaults().seats()) {
                        if (!seat.enclosed()) continue;
                        var eye = CabinMath.toWorld(vehicle.localToWorld(1), new Vec3(seat.x(), seat.y() + 1.5, seat.z()));
                        var covers = CabinWeather.near(mc.level, eye, 10, 1);
                        int x = Mth.floor(eye.x), z = Mth.floor(eye.z);
                        var outside = new ColumnInstance(x + 8, z, -64, 100, 0, 0, 0);
                        var columns = new ArrayList<>(List.of(new ColumnInstance(x, z, -64, 100, 0, 0, 0), outside));
                        CabinWeather.trimColumns(columns, covers);
                        if (columns.getFirst().bottomY() <= eye.y || !columns.contains(outside)) {
                            throw new AssertionError(vehicle.getType() + " seat " + seat.index() + " rain columns " + columns);
                        }
                        stations++;
                    }
                }
                if (stations != 7) throw new AssertionError("Expected seven aircraft stations, found " + stations);
            });
            server.runCommand("weather rain");
            server.runCommand("gamemode creative @a");
            if (!FabricLoader.getInstance().isModLoaded("iris")) {
                server.runCommand("ride @p mount @e[type=jeg:a10,limit=1]");
                context.runOnClient(mc -> mc.options.setCameraType(CameraType.FIRST_PERSON));
                context.waitTicks(110);
                context.runOnClient(mc -> {
                    if (!(mc.player.getVehicle() instanceof VehicleEntity vehicle)
                            || mc.level.getRainLevel(1) <= 0
                            || CabinWeather.volumes(vehicle).stream().noneMatch(box -> box.contains(
                                    CabinMath.toLocal(vehicle.localToWorld(1), mc.gameRenderer.getMainCamera().position())))) {
                        throw new AssertionError("Expected a rainy cockpit with Iris absent");
                    }
                });
            } else {
                server.runCommand("summon jeg:ch47 -24 -60 0");
                context.waitTicks(110);
                boolean original = context.computeOnClient(mc -> IrisApi.getInstance().getConfig().areShadersEnabled());
                try {
                    for (String kind : List.of("ch47", "a10", "ac130")) {
                        server.runCommand("ride @p mount @e[type=jeg:" + kind + ",limit=1]");
                        context.runOnClient(mc -> mc.options.setCameraType(CameraType.FIRST_PERSON));
                        context.waitTicks(12);
                        for (int step = 0; step < 4; step++) {
                            boolean enabled = step % 2 == 0;
                            context.runOnClient(mc -> IrisApi.getInstance().getConfig().setShadersEnabledAndApply(enabled));
                            context.waitTicks(8);
                            context.runOnClient(mc -> {
                                var camera = mc.gameRenderer.getMainCamera().position();
                                if (IrisApi.getInstance().isShaderPackInUse() != enabled
                                        || !(mc.player.getVehicle() instanceof VehicleEntity mounted)
                                        || !mounted.vehicleDataId().getPath().equals(kind)
                                        || !CabinWeather.volumes(mounted).stream().anyMatch(box -> box.contains(
                                                CabinMath.toLocal(mounted.localToWorld(1), camera)))) {
                                    throw new AssertionError(kind + " shader toggle did not render the sheltered camera " + camera);
                                }
                                mc.gui.getChat().clearMessages(true);
                            });
                            context.waitTicks(2);
                            String filename = "weather_toggle_" + kind + "_" + step + ".png";
                            var saved = new java.util.concurrent.atomic.AtomicBoolean();
                            context.runOnClient(mc -> net.minecraft.client.Screenshot.grab(mc.gameDirectory,
                                    filename, mc.getMainRenderTarget(), 1, message -> saved.set(true)));
                            context.waitFor(mc -> saved.get());
                            if (!context.computeOnClient(mc -> new java.io.File(mc.gameDirectory, "screenshots/" + filename).isFile())) {
                                throw new AssertionError("Missing cockpit frame " + filename);
                            }
                        }
                        server.runCommand("ride @p dismount");
                    }
                } finally {
                    context.runOnClient(mc -> IrisApi.getInstance().getConfig().setShadersEnabledAndApply(original));
                }
            }
        }
    }
}
