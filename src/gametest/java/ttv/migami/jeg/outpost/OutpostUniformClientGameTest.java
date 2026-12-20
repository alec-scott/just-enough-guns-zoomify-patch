package ttv.migami.jeg.outpost;

import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.rendering.v1.FabricRenderState;
import net.minecraft.client.renderer.entity.PillagerRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.monster.illager.Pillager;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.TagValueOutput;
import ttv.migami.jeg.client.render.outpost.OutpostUniformLayer;
import ttv.migami.jeg.init.ModEntities;
import ttv.migami.jeg.vehicle.entity.Mk42Entity;

public final class OutpostUniformClientGameTest implements FabricClientGameTest {
    private UUID operatorId;
    private UUID mountId;
    private final int[] ids = new int[5];
    private final OutpostUniform[] expected = new OutpostUniform[5];

    @Override
    public void runTest(ClientGameTestContext context) {
        try (var world = context.worldBuilder().create()) {
            var server = world.getServer();
            server.runCommand("forceload add -16 -16 16 16");
            server.runCommand("difficulty normal");
            server.runCommand("time set noon");
            server.runCommand("gamemode survival @a");
            context.waitTicks(60);
            server.runOnServer(s -> {
                var level = s.overworld();
                for (int x = -10; x <= 10; x++)
                    for (int z = -5; z <= 12; z++)
                        level.setBlockAndUpdate(new BlockPos(x, 199, z), Blocks.SMOOTH_STONE.defaultBlockState());
            });
            String camera = "tp @a 0.0 200 4.5 180 9";
            server.runCommand(camera);
            context.waitTicks(30);
            server.runOnServer(s -> setup(s.overworld()));
            server.runCommand("gamemode creative @a");
            context.waitTicks(40);
            check(context);
            world.getClientLevel().waitForChunksRender();
            context.runOnClient(mc -> {
                mc.gui.getChat().clearMessages(true);
                mc.options.hideGui = true;
            });
            context.takeScreenshot("uniform_snow_vanilla_desert_cliff");
            server.runOnServer(s -> {
                var guard = (Pillager) s.overworld().getEntity(ids[3]);
                guard.setItemSlot(net.minecraft.world.entity.EquipmentSlot.MAINHAND,
                        new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.CROSSBOW));
                guard.setAggressive(true);
            });
            if (Boolean.getBoolean("jeg.uniformReload")) {
                var reload = context.computeOnClient(mc -> mc.reloadResourcePacks());
                context.waitFor(mc -> reload.isDone(), 2400);
                context.waitFor(mc -> mc.getOverlay() == null, 1200);
                reload.join();
                check(context);
            }
            server.runCommand("tp @a 4.0 200 -3.5 39 8");
            context.waitTicks(25);
            context.runOnClient(mc -> mc.gui.getChat().clearMessages(true));
            context.takeScreenshot("uniform_rear_aim");
            server.runCommand("tp @a 4.0 200 1.0 102 12");
            context.waitTicks(20);
            context.runOnClient(mc -> mc.gui.getChat().clearMessages(true));
            context.takeScreenshot("uniform_sleeve");
            server.runCommand("tp @a 0 200 400");
            context.waitTicks(50);
            context.runOnClient(mc -> {
                if (mc.level.getEntity(ids[0]) != null || mc.level.getEntity(ids[4]) != null) throw new AssertionError("Still tracking");
            });
            server.runOnServer(s -> {
                checkOperator(s.overworld(), true);
            });
            server.runCommand(camera);
            context.waitTicks(80);
            check(context);
            server.runOnServer(s -> {
                var level = s.overworld();
                checkOperator(level, true);
                level.getEntity(ids[4]).stopRiding();
                checkOperator(level, false);
            });
            context.waitTicks(10);
            context.runOnClient(mc -> {
                checkOperator(mc.level, false);
                mc.options.hideGui = false;
            });
        }
        System.out.println("OUTPOST UNIFORM COMPLETE");
    }

    private void setup(ServerLevel level) {
        var sites = OutpostSites.get(level);
        var origin = new BlockPos(0, 200, 0);
        if (OutpostUniform.forSite(sites.register(level, origin.west(512), Rotation.NONE, 0, true)) != null)
            throw new AssertionError("Variant zero");
        for (int v = 1; v <= 8; v++) {
            var site = sites.register(level, origin.east(512 * v), Rotation.NONE, v, true);
            if (!OutpostUniform.forSite(site).clothing().getPath().endsWith("/" + Outposts.variantName(v) + "/other.png"))
                throw new AssertionError("Legacy variant " + v);
        }
        var regions = new OutpostRegion[]{OutpostRegion.SNOW, null, OutpostRegion.DESERT, OutpostRegion.MOUNTAIN};
        for (int i = 0; i < 4; i++) {
            var pos = origin.offset(i - 2, 0, 0);
            Pillager guard;
            if (i == 1) {
                guard = EntityType.PILLAGER.create(level, EntitySpawnReason.COMMAND);
                guard.addTag("jeg_gunner_spawn_checked");
                guard.snapTo(pos, 0, 0);
                level.addFreshEntity(guard);
            } else {
                var profile = new OutpostProfile(1, 42 + i, regions[i], 0, false,
                        i == 3 ? Optional.of(new OutpostProfile.Battery(origin, Rotation.NONE)) : Optional.empty());
                var site = sites.register(level, origin.west(24 + i).north(24), Rotation.NONE, i == 3 ? 8 : 1, true, profile);
                if (!OutpostGuards.spawn(level, site, pos, pos, i, i == 3)) throw new AssertionError("Spawn " + i);
                guard = (Pillager) level.getEntity(site.homes.keySet().iterator().next());
                if (i == 3 && !site.responders.contains(guard.getUUID())) throw new AssertionError("Responder");
                expected[i] = OutpostUniform.forSite(site);
            }
            guard.setNoAi(true);
            guard.setPersistenceRequired();
            ids[i] = guard.getId();
        }
        if (expected[0].clothing().equals(expected[2].clothing())) throw new AssertionError("Region");
        var coast = sites.register(level, origin.east(256), Rotation.NONE, 1, true,
                new OutpostProfile(1, 7, OutpostRegion.PLAINS, 0, false,
                        Optional.of(new OutpostProfile.Battery(origin, Rotation.NONE))));
        var gun = ModEntities.MK42.get().create(level, EntitySpawnReason.COMMAND);
        gun.addTag(Mk42Entity.OUTPOST_TAG);
        gun.setPos(0, 200, 10);
        level.addFreshEntity(gun);
        sites.deployed(coast, "mk42_coast", gun.getUUID());
        var operator = EntityType.PILLAGER.create(level, EntitySpawnReason.STRUCTURE);
        operator.addTag(OutpostDefences.GUNNER);
        operator.addTag("jeg_outpost_gun:" + gun.getUUID());
        operator.addTag("jeg_gunner_spawn_checked");
        operator.setPersistenceRequired();
        operator.setCanJoinRaid(false);
        operator.setNoAi(true);
        operator.setPos(gun.position());
        gun.getPersistentData().putString("JegOutpostGunner", operator.getUUID().toString());
        level.addFreshEntity(operator);
        expected[4] = OutpostUniform.forSite(coast);
        ids[4] = operator.getId();
        if (!gun.boardOutpostDriver(operator) || !expected[4].insignia().getPath().contains("/coast_"))
            throw new AssertionError("Coast");
        operatorId = operator.getUUID();
        mountId = gun.getUUID();
        checkOperator(level, true);
        var out = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, level.registryAccess());
        operator.saveWithoutId(out);
        var copy = EntityType.PILLAGER.create(level, EntitySpawnReason.LOAD);
        copy.load(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), out.buildResult()));
        if (!expected[4].equals(OutpostUniform.get(copy))) throw new AssertionError("Operator reload");
    }

    private void checkOperator(net.minecraft.world.level.Level level, boolean seated) {
        if (!(level.getEntity(ids[4]) instanceof Pillager operator) || !operatorId.equals(operator.getUUID()))
            throw new AssertionError("Missing operator " + operatorId);
        var vehicle = operator.getVehicle();
        if (seated ? vehicle == null || !mountId.equals(vehicle.getUUID()) : vehicle != null)
            throw new AssertionError("Unexpected operator mount " + vehicle);
        if (!expected[4].equals(OutpostUniform.get(operator)))
            throw new AssertionError("Operator clothing " + OutpostUniform.get(operator));
    }

    private void check(ClientGameTestContext context) {
        context.runOnClient(mc -> {
            checkOperator(mc.level, true);
            var dressed = (Pillager) mc.level.getEntity(ids[0]);
            var vanilla = (Pillager) mc.level.getEntity(ids[1]);
            if (!(mc.getEntityRenderDispatcher().getRenderer(dressed) instanceof PillagerRenderer renderer))
                throw new AssertionError("Missing Pillager renderer");
            var state = renderer.createRenderState();
            renderer.extractRenderState(dressed, state, 0);
            if (!expected[0].equals(((FabricRenderState) state).getData(OutpostUniformLayer.UNIFORM)))
                throw new AssertionError("Missing clothing");
            renderer.extractRenderState(vanilla, state, 0);
            if (((FabricRenderState) state).getData(OutpostUniformLayer.UNIFORM) != null) throw new AssertionError("Uniform leaked");
            for (int i = 0; i < ids.length; i++) {
                if (!(mc.level.getEntity(ids[i]) instanceof Pillager mob)
                        || !Objects.equals(expected[i], OutpostUniform.get(mob)))
                    throw new AssertionError("Uniform sync " + i + " expected " + expected[i]);
            }
        });
    }
}
