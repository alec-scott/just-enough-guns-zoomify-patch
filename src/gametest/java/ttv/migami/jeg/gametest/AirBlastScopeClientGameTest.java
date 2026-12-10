package ttv.migami.jeg.gametest;

import io.netty.buffer.Unpooled;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.CameraType;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import ttv.migami.jeg.Reference;
import ttv.migami.jeg.client.render.MissileBlastRenderer;
import ttv.migami.jeg.entity.BulletEntity;
import ttv.migami.jeg.network.MissileBlastPayload;
import ttv.migami.jeg.vehicle.projectile.VehicleMissileEntity;
import ttv.migami.jeg.vehicle.util.VehicleWeaponStats;

/**
 * Only medium and large missiles (by their ammunition) and heavy unlabelled blasts draw the expanding air blast; a small
 * rocket's impact draws its fireball without one (the user, 2026-12-08). Fires a real 80 mm rocket, 9M120 and Kh-39 at
 * the ground in front of the watcher and checks which blasts feed a pressure front to the distortion pass.
 */
public class AirBlastScopeClientGameTest implements FabricClientGameTest {
    private static final Logger LOGGER = LoggerFactory.getLogger("jeg-gametest");
    private static final String[] SIZED = {"vehicle_bmp2_missile", "vehicle_9m120_driver_missile", "vehicle_9m120_passenger_missile",
            "vehicle_kh39_missile", "vehicle_agm65_missile", "vehicle_agm65g_missile", "vehicle_9m336_missile", "vehicle_tow_missile",
            "vehicle_fim92_missile"};

    @Override
    public void runTest(ClientGameTestContext context) {
        try (TestSingleplayerContext world = context.worldBuilder().create()) {
            world.getClientLevel().waitForChunksRender();
            TestServerContext server = world.getServer();
            server.runCommand("gamemode creative @a");
            server.runCommand("time set noon");
            server.runCommand("gamerule mob_griefing false");
            context.runOnClient(mc -> {
                mc.options.setCameraType(CameraType.FIRST_PERSON);
                mc.options.hideGui = true;
            });
            this.checkCodec(context);
            for (String weapon : SIZED) {
                check(server.computeOnServer(s -> VehicleMissileEntity.sizedWarhead(Reference.id(weapon))), weapon + " should be sized ammunition");
            }
            check(!server.computeOnServer(s -> VehicleMissileEntity.sizedWarhead(Reference.id("vehicle_80mm_rocket"))), "a rocket is not sized");
            check(!new MissileBlastPayload(Vec3.ZERO, 9.0F, 6.0F, false, true).moving(Vec3.ZERO, MissileBlastPayload.KIND_NAVAL_SHELL).showsAirBlast(),
                    "a naval shell never shows the air blast");
            check(new MissileBlastPayload(Vec3.ZERO, 8.0F, 6.0F, false, true).moving(Vec3.ZERO, MissileBlastPayload.KIND_SHELL).showsAirBlast(),
                    "a heavy unlabelled shell shows the air blast");
            this.strike(context, server, "vehicle_80mm_rocket", false, 0, false);
            this.strike(context, server, "vehicle_9m120_passenger_missile", true, 120, true);
            this.strike(context, server, "vehicle_kh39_missile", true, 240, true);
            context.runOnClient(mc -> mc.options.hideGui = false);
        }
    }

    private void checkCodec(ClientGameTestContext context) {
        context.runOnClient(mc -> {
            for (boolean sized : new boolean[]{false, true}) {
                for (byte kind = 0; kind <= MissileBlastPayload.KIND_NAVAL_SHELL; kind++) {
                    MissileBlastPayload sent = new MissileBlastPayload(new Vec3(1, 2, 3), 6.0F, 5.0F, false, true)
                            .moving(new Vec3(0.0D, -1.0D, 0.0D), kind).withSizedWarhead(sized);
                    RegistryFriendlyByteBuf buf = new RegistryFriendlyByteBuf(Unpooled.buffer(), mc.level.registryAccess());
                    MissileBlastPayload.STREAM_CODEC.encode(buf, sent);
                    // The packet keeps its pre-flag length: 3 doubles, 2 floats, 2 booleans, 3 floats, a byte, a float.
                    check(buf.readableBytes() == 51, "payload length changed: " + buf.readableBytes());
                    MissileBlastPayload got = MissileBlastPayload.STREAM_CODEC.decode(buf);
                    check(got.kind() == kind && got.sizedWarhead() == sized, "round trip lost kind/flag: " + got);
                }
            }
        });
    }

    private void strike(ClientGameTestContext context, TestServerContext server, String weapon, boolean missile, int x, boolean expectAirBlast) {
        int z = 40;
        server.runCommand("tp @p " + x + " -59 " + (z - 30) + " 0 8");
        context.waitTicks(40);
        context.runOnClient(mc -> MissileBlastRenderer.clear());
        int blasts = MissileBlastRenderer.blastsStarted();
        server.runOnServer(s -> {
            var level = s.overworld();
            Vec3 start = new Vec3(x + 0.5D, -50.0D, z + 0.5D);
            if (missile) {
                Entity owner = net.minecraft.world.entity.EntityType.MARKER.create(level, net.minecraft.world.entity.EntitySpawnReason.COMMAND);
                owner.setPos(x + 0.5D, -40.0D, z + 0.5D);
                level.addFreshEntity(owner);
                level.addFreshEntity(new VehicleMissileEntity(level, owner, null, start, new Vec3(0.0D, -1.5D, 0.0D), Reference.id(weapon)));
            } else {
                var player = s.getPlayerList().getPlayers().get(0);
                var stats = VehicleWeaponStats.get(Reference.id(weapon));
                BulletEntity rocket = new BulletEntity(level, player, stats, new Vec3(0.0D, -stats.projectileSpeed(), 0.0D));
                rocket.initialisePosition(start);
                level.addFreshEntity(rocket);
            }
        });
        context.waitFor(mc -> MissileBlastRenderer.blastsStarted() > blasts, 100);
        context.waitTicks(5);
        int fronts = context.computeOnClient(mc -> MissileBlastRenderer.collectShockFronts(new float[12 * 16], 16,
                mc.gameRenderer.getMainCamera().position(), 0.0F));
        String blast = context.computeOnClient(mc -> MissileBlastRenderer.describeNewest());
        context.takeScreenshot("airblast_" + weapon + "_t5");
        context.waitTicks(4);
        context.takeScreenshot("airblast_" + weapon + "_t9");
        LOGGER.info("[air-blast-scope] {} fronts={} {}", weapon, fronts, blast);
        check(blast.contains("airBlast " + expectAirBlast), weapon + ": expected airBlast " + expectAirBlast + ", got " + blast);
        check((fronts > 0) == expectAirBlast, weapon + ": expected pressure fronts " + expectAirBlast + ", got " + fronts);
        LOGGER.info("[air-blast-scope] {} COMPLETE", weapon);
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }
}
