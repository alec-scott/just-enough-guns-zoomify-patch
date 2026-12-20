package ttv.migami.jeg.gametest;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.minecraft.client.CameraType;
import net.minecraft.util.Mth;
import ttv.migami.jeg.client.KeyBindings;
import ttv.migami.jeg.vehicle.client.PilotHeadLook;
import ttv.migami.jeg.vehicle.client.VehicleCameraHandler;
import ttv.migami.jeg.vehicle.client.VehicleClientState;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import ttv.migami.jeg.init.ModEntities;
import ttv.migami.jeg.vehicle.ai.EnemyVehicleController;
import ttv.migami.jeg.vehicle.data.subdata.AircraftInfo;
import net.minecraft.world.level.block.Blocks;
import org.joml.Vector3d;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.minecraft.world.phys.Vec3;
import ttv.migami.jeg.vehicle.entity.Ac130Entity;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;
import ttv.migami.jeg.vehicle.entity.base.VehicleInput;

public final class Ac130AirframeClientGameTest implements FabricClientGameTest {
    @Override
    public void runTest(ClientGameTestContext context) {
        try (var world = context.worldBuilder().create()) {
            world.getClientLevel().waitForChunksRender();
            var server = world.getServer();
            server.runCommand("gamemode survival @a");
            server.runCommand("gamerule spawn_mobs false");
            checkBoarding(context, server);
            server.runOnServer(mc -> checkSeats(mc.overworld()));
            server.runOnServer(mc -> checkColdStart(mc.overworld()));
            server.runOnServer(mc -> checkReload(mc.overworld()));
            server.runOnServer(mc -> checkRunway(mc.overworld()));
            server.runCommand("summon jeg:ac130 0 -60 0 {Rotation:[0f,0f]}");
            context.waitTicks(15);
            server.runOnServer(mc -> {
                for (var entity : mc.overworld().getAllEntities()) {
                    if (entity instanceof VehicleEntity plane && plane.vehicleDataId().getPath().equals("ac130")) {
                        var engine = plane.vehicleData().defaults().engine();
                        var aircraft = plane.vehicleData().aircraft();
                        var points = aircraft.strikePoints();
                        if (Math.abs(aircraft.groundSpoolUp() - 0.008) > 1E-6
                                || Math.abs(aircraft.rolloutBrakeFactor() - 0.87) > 1E-6) {
                            throw new AssertionError("AC-130 runway tuning missing");
                        }
                        checkStrikeContacts(plane);
                        if (Math.abs(engine.jetStallSpeed() - 1.55) > 0.001
                                || Math.abs(engine.jetRotateSpeed() - 1.70) > 0.001
                                || points.size() != 7 || points.stream().noneMatch(p -> p[0] >= 20 && p[3] == 1)
                                || points.stream().noneMatch(p -> p[0] <= -20 && p[3] == 1)) {
                            throw new AssertionError("Flight envelope or wingtip strike points changed");
                        }
                        return;
                    }
                }
                throw new AssertionError("Missing AC-130H");
            });
            double underWing = walk(context, server, 15, -60, 6, 70);
            if (underWing >= -4) throw new AssertionError("Blocked under outer wing at z=" + underWing);
            // A shallow inspection pit puts the player below the radome, isolating the deployed nose gear.
            server.runCommand("fill -2 -62 8 2 -61 14 air");
            server.runCommand("fill -2 -62 8 2 -62 14 smooth_stone_slab");
            double noseGear = walk(context, server, 0.5, -61.5, 13, 45);
            if (noseGear < 9.2 || noseGear > 10.8) throw new AssertionError("Nose gear contact at z=" + noseGear);
            server.runCommand("fill 4 -60 2 6 -59 12 stone");
            double nacelle = walk(context, server, 5.2, -58, 9, 65);
            if (nacelle < 3 || nacelle > 4.3) throw new AssertionError("Inner nacelle contact at z=" + nacelle);
            server.runCommand("summon jeg:ac130 40 -60 0 {Tags:[\"rotation_test\"]}");
            server.runCommand("ride @p mount @e[tag=rotation_test,limit=1]");
            context.waitTicks(12);
            checkCockpit(context);
            context.runOnClient(mc -> {
                var plane = (Ac130Entity) mc.player.getVehicle();
                if (plane.jetSpool() != 0 || plane.jetThrottle() != 0 || plane.jetFanRate() != 0)
                    throw new AssertionError("Cold pilot prediction started engines");
            });
            checkFullRotation(context);
            checkSeatHandover(context, server);
        }
    }

    private static void checkBoarding(ClientGameTestContext context, TestServerContext server) {
        context.runOnClient(mc -> mc.options.setCameraType(CameraType.FIRST_PERSON));
        server.runCommand("summon jeg:ac130 0 -60 12 {Tags:[\"boarding\"]}");
        click(context, server, "middle", "4 -60 12 90 0", false);
        click(context, server, "rear", "4 -60 6 90 0", false);
        click(context, server, "wing", "12 -60 12 90 -45", false);
        click(context, server, "away", "4 -60 21.4 -90 0", false);
        click(context, server, "too far", "6 -60 21.4 90 -15", false);
        server.runCommand("fill 3 -60 21 3 -57 21 stone");
        click(context, server, "wall", "4.5 -60 21.4 90 -15", false);
        server.runCommand("fill 3 -60 21 3 -57 21 air");
        server.runCommand("summon villager 3.3 -60 21.4 {NoAI:1b,Tags:[\"blocker\"]}");
        click(context, server, "villager", "4.5 -60 21.4 90 0", false);
        discardTagged(server, "blocker");
        click(context, server, "left", "4 -60 21.4 90 -20", true);
        click(context, server, "right", "-4 -60 21.4 -90 0", true);
        discardTagged(server, "boarding");
        server.runCommand("summon jeg:ac130 0.0 -60 12.0 {Rotation:[45f,0f],Tags:[\"boarding\"]}");
        click(context, server, "diagonal", "-3.82 -60 21.48 135 -20", true);
        discardTagged(server, "boarding");
        context.waitTicks(10);
    }

    private static void discardTagged(TestServerContext server, String tag) {
        server.runOnServer(mc -> {
            for (Entity entity : mc.overworld().getAllEntities()) {
                if (entity.entityTags().contains(tag)) {
                    entity.discard();
                    return;
                }
            }
            throw new AssertionError("Missing " + tag);
        });
    }

    private static void click(ClientGameTestContext context, TestServerContext server, String name,
                              String pose, boolean expected) {
        server.runCommand("tp @p " + pose);
        context.waitTicks(12);
        server.runOnServer(mc -> {
            var player = mc.getPlayerList().getPlayers().getFirst();
            for (Entity entity : mc.overworld().getAllEntities()) {
                if (entity instanceof Ac130Entity plane && plane.entityTags().contains("boarding") && plane.isAlive()) {
                    if (plane.canBoardByUse(player) != expected) {
                        throw new AssertionError(name + " server ray " + player.getEyePosition()
                                + " look=" + player.getLookAngle() + " plane=" + plane.position() + " yaw=" + plane.getYRot());
                    }
                    return;
                }
            }
            throw new AssertionError(name + " missing plane");
        });
        context.runOnClient(mc -> {
            boolean picked = mc.hitResult instanceof net.minecraft.world.phys.EntityHitResult hit
                    && hit.getEntity() instanceof Ac130Entity;
            if (!mc.player.onGround() || picked != (expected || name.equals("middle"))) {
                throw new AssertionError(name + " eye=" + mc.player.getEyePosition() + " hit=" + mc.hitResult);
            }
        });
        context.getInput().pressKey(options -> options.keyUse);
        context.waitTicks(10);
        boolean mounted = server.computeOnServer(mc ->
                mc.getPlayerList().getPlayers().getFirst().getVehicle() instanceof Ac130Entity);
        boolean riding = context.computeOnClient(mc -> mc.player.getVehicle() instanceof Ac130Entity);
        if (mounted != expected || riding != expected) {
            throw new AssertionError(name + " mounted server=" + mounted + " client=" + riding);
        }
        if (expected) {
            server.runCommand("ride @p dismount");
            context.waitTicks(15);
        }
    }

    private static void checkCockpit(ClientGameTestContext context) {
        context.runOnClient(mc -> mc.options.setCameraType(CameraType.FIRST_PERSON));
        context.waitTicks(5);
        context.getInput().holdKey(KeyBindings.VEHICLE_FREE_LOOK);
        try {
            context.waitTicks(3);
            context.runOnClient(mc -> {
                var plane = (Ac130Entity) mc.player.getVehicle();
                if (!PilotHeadLook.applies(mc.player, plane) || !VehicleCameraHandler.isFreeLookActive(plane)) {
                    throw new AssertionError("Pilot free look inactive: seat=" + plane.getSeatIndex(mc.player)
                            + " camera=" + mc.options.getCameraType() + " key=" + KeyBindings.VEHICLE_FREE_LOOK.saveString()
                            + " held=" + KeyBindings.vehicleFreeLookDown() + " zoom=" + VehicleClientState.zoomDown());
                }
            });
            for (int i = 0; i < 3; i++) {
                context.getInput().moveCursor(120, 40);
                context.waitTick();
                context.runOnClient(mc -> {
                    if (VehicleClientState.mouseLerpX() != 0 || VehicleClientState.mouseLerpY() != 0) {
                        throw new AssertionError("Head turn reached the flight controls");
                    }
                });
            }
            context.waitTicks(5);
            context.runOnClient(mc -> {
                var plane = (Ac130Entity) mc.player.getVehicle();
                var camera = mc.gameRenderer.getMainCamera();
                float yaw = Mth.wrapDegrees(camera.yRot() - plane.renderYaw(1));
                float pitch = camera.xRot() - plane.cameraPitch(1);
                if (Math.abs(yaw) < 15 || Math.abs(pitch) < 5 || Math.abs(yaw - PilotHeadLook.yaw()) > 1
                        || Math.abs(pitch - PilotHeadLook.pitch()) > 1) {
                    throw new AssertionError("Pilot camera " + yaw + "/" + pitch
                            + " head " + PilotHeadLook.yaw() + "/" + PilotHeadLook.pitch());
                }
                mc.gui.getChat().clearMessages(true);
            });
            context.takeScreenshot("ac130_pilot_look");
        } finally {
            context.getInput().releaseKey(KeyBindings.VEHICLE_FREE_LOOK);
        }
        context.waitTicks(20);
        context.runOnClient(mc -> {
            var plane = (Ac130Entity) mc.player.getVehicle();
            var camera = mc.gameRenderer.getMainCamera();
            if (Math.abs(Mth.wrapDegrees(camera.yRot() - plane.renderYaw(1))) > 1
                    || Math.abs(camera.xRot() - plane.cameraPitch(1)) > 1) {
                throw new AssertionError("Pilot view did not return to the nose");
            }
            if (!plane.hasBuiltInDecoy() || plane.vehicleDecoyCooldown() != 0) {
                throw new AssertionError("Built-in flares unavailable");
            }
            mc.gui.getChat().clearMessages(true);
        });
        context.takeScreenshot("ac130_pilot_return");
        context.getInput().pressKey(KeyBindings.VEHICLE_DEPLOY_DECOY);
        context.waitTicks(6);
        context.runOnClient(mc -> {
            if (((Ac130Entity) mc.player.getVehicle()).vehicleDecoyCooldown() <= 0) {
                throw new AssertionError("Pilot flare binding did not trigger cooldown");
            }
        });
    }

    private static void seatEvent(String method, ServerPlayer player) {
        try {
            var hook = ttv.migami.jeg.event.GunEvents.class.getDeclaredMethod(method, ServerPlayer.class);
            hook.setAccessible(true);
            hook.invoke(null, player);
        } catch (ReflectiveOperationException failure) {
            throw new AssertionError(failure);
        }
    }

    private static Ac130Entity reload(ServerLevel level, CompoundTag tag) {
        var copy = ModEntities.AC130.get().create(level, EntitySpawnReason.LOAD);
        copy.load(net.minecraft.world.level.storage.TagValueInput.create(net.minecraft.util.ProblemReporter.DISCARDING,
                level.registryAccess(), tag));
        return copy;
    }

    private static ServerPlayer crew(ServerLevel level, String name) {
        // Fabric's FakePlayer rejects every startRiding call. Only fake the network endpoint.
        var player = new ServerPlayer(level.getServer(), level,
                new com.mojang.authlib.GameProfile(java.util.UUID.randomUUID(), name),
                net.minecraft.server.level.ClientInformation.createDefault());
        player.connection = new net.fabricmc.fabric.impl.event.interaction.FakePlayerPacketListener(player);
        return player;
    }

    private static void checkColdStart(ServerLevel level) {
        var plane = ModEntities.AC130.get().create(level, EntitySpawnReason.COMMAND);
        var pilot = crew(level, "Starter");
        plane.snapTo(48, -60, 0, 0, 0);
        level.addFreshEntity(plane);
        pilot.snapTo(plane.position());
        plane.tick();
        if (!pilot.startRiding(plane, true, true) || !plane.canPowerJet()) throw new AssertionError("Cold mount");
        var start = plane.position();
        int energy = plane.vehicleEnergy();
        var reverse = new VehicleInput(false, true, false, false, false, false, false, false,
                false, false, false, false, -1, false, false, 0, 0);
        var brake = new VehicleInput(false, false, false, false, true, false, false, false,
                false, false, false, false, -1, false, false, 0, 0);
        for (int i = 0; i < 160; i++) {
            if (i == 5) {
                plane.setOnGround(false);
                plane.verticalCollisionBelow = false;
            }
            if (i == 10 || i == 15) plane.changeSeat(pilot);
            plane.processInput(pilot, i < 120 ? VehicleInput.EMPTY : i < 140 ? brake : reverse);
            plane.tick();
            if (plane.jetSpool() != 0 || plane.jetThrottle() != 0 || plane.propellerSpeed() != 0
                    || plane.vehicleEnergy() != energy || !plane.position().equals(start))
                throw new AssertionError("Cold tick " + i + " spool=" + plane.jetSpool() + " pos=" + plane.position()
                        + " energy=" + plane.vehicleEnergy() + "/" + energy);
        }
        plane.processInput(pilot, forward());
        plane.tick();
        float first = plane.jetSpool();
        plane.processInput(pilot, VehicleInput.EMPTY);
        for (int i = 2; i <= 60; i++) plane.tick();
        float halfway = plane.jetSpool();
        for (int i = 61; i <= 120; i++) plane.tick();
        float idle = plane.jetSpool();
        for (int i = 0; i < 60; i++) plane.tick();
        if (Math.abs(first - 0.08 / 120) > 1E-6 || Math.abs(halfway - 0.04) > 1E-6
                || Math.abs(idle - 0.08) > 1E-6 || plane.jetSpool() != idle || plane.jetThrottle() != 0
                || Math.abs(plane.propellerSpeed() - idle) > 0.0041 || plane.vehicleEnergy() >= energy)
            throw new AssertionError("Start ramp " + first + "/" + halfway + "/" + idle + "/" + plane.jetSpool());
        plane.changeSeat(pilot);
        plane.tick();
        if (plane.getControllingPassenger() != null || plane.jetSpool() >= idle) throw new AssertionError("Seat transfer");
        plane.changeSeat(pilot);
        for (int i = 0; i < 10; i++) plane.tick();
        if (plane.jetSpool() < idle) throw new AssertionError("Lost warm idle");
        plane.processInput(pilot, reverse);
        plane.tick();
        if (plane.getZ() >= start.z) throw new AssertionError("No powered reverse");
        pilot.stopRiding();
        int shutdown = 0;
        while (plane.jetSpool() > 0 && shutdown < 200) {
            plane.tick();
            shutdown++;
        }
        if (plane.jetSpool() != 0 || plane.propellerSpeed() != 0 || !pilot.startRiding(plane, true, true))
            throw new AssertionError("Empty shutdown or remount failed");
        for (int i = 0; i < 20; i++) plane.tick();
        if (plane.jetSpool() != 0 || plane.getControllingPassenger() != pilot) throw new AssertionError("Cold re-entry");
        System.out.println("AC130 cold 160 ticks, spool 1/60/120=" + first + "/" + halfway + "/" + idle
                + " sustained 60 ticks, warm transfer, reverse, shutdown ticks=" + shutdown + ", cold re-entry");
        pilot.stopRiding();
        plane.discard();
    }

    private static VehicleInput forward() {
        return new VehicleInput(true, false, false, false, false, false, false, false,
                false, false, false, false, -1, false, false, 0, 0);
    }

    private static void checkReload(ServerLevel level) {
        var owner = crew(level, "Pilot");
        var other = crew(level, "OtherCrew");
        var plane = ModEntities.AC130.get().create(level, EntitySpawnReason.COMMAND);
        plane.snapTo(32, 140, 0, 0, 0);
        level.addFreshEntity(plane);
        owner.snapTo(32, 140, 0, 0, 0);
        other.snapTo(32, 140, 0, 0, 0);
        if (!owner.startRiding(plane, true, true)) throw new AssertionError("Pilot mount");
        var power = forward();
        for (int i = 0; i < 220; i++) {
            plane.snapTo(32, 140, 0, 0, -3);
            plane.setDeltaMovement(0, 0, 2.6);
            plane.processInput(owner, power);
            plane.tickCount++;
            plane.tick();
        }
        plane.processInput(owner, VehicleInput.EMPTY);
        plane.startScenicCircle(new BlockPos(292, 140, 0));
        plane.changeSeat(owner);
        plane.tick();
        if (plane.jetThrottle() < 0.4 || plane.jetSpool() < 0.08 || plane.jetGear() != 0
                || plane.scenicCenter() == null || plane.getSeatIndex(owner) != 1) throw new AssertionError("Invalid cruise setup");
        var out = net.minecraft.world.level.storage.TagValueOutput.createWithContext(
                net.minecraft.util.ProblemReporter.DISCARDING, level.registryAccess());
        plane.saveWithoutId(out);
        var tag = out.buildResult();
        var copy = reload(level, tag);
        if (copy.jetThrottle() != plane.jetThrottle() || copy.jetSpool() != plane.jetSpool()
                || copy.jetGear() != plane.jetGear() || copy.vehicleEnergy() != plane.vehicleEnergy()
                || copy.scenicCenter() != null) throw new AssertionError("Invalid unoccupied reload");
        var center = plane.scenicCenter();
        owner.stopRiding();
        plane.discard();
        copy.setUUID(java.util.UUID.randomUUID());
        level.addFreshEntity(copy);
        owner.startRiding(copy, true, true);
        copy.tick();
        if (copy.getSeatIndex(owner) != 1 || copy.getControllingPassenger() != null || !center.equals(copy.scenicCenter()))
            throw new AssertionError("Solo owner lost orbit");
        other.startRiding(copy, true, true);
        copy.processInput(other, VehicleInput.EMPTY);
        if (copy.getControllingPassenger() != other || copy.scenicCenter() != null) throw new AssertionError("Inherited orbit");
        seatEvent("saveVehicleSeat", owner);
        owner.stopRiding();
        copy.startScenicCircle(center);
        copy.changeSeat(other);
        seatEvent("restoreVehicleSeat", owner);
        if (owner.isPassenger() || copy.getControllingPassenger() != null || !center.equals(copy.scenicCenter()))
            throw new AssertionError("Occupied reconnect took controls");
        seatEvent("saveVehicleSeat", other);
        other.stopRiding();
        seatEvent("restoreVehicleSeat", other);
        if (copy.getSeatIndex(other) != 1 || copy.scenicCenter() != null) throw new AssertionError("Free reconnect");
        other.stopRiding();
        copy.discard();
        var transit = tag.copy();
        var flight = transit.getCompound("Ac130Flight").orElseThrow();
        flight.putFloat("Gear", 0.75F);
        flight.putBoolean("GearDown", false);
        flight.putInt("AirborneTicks", 1);
        var retracting = reload(level, transit);
        if (retracting.jetGear() != 0.75F) throw new AssertionError("Gear position lost");
        retracting.tick();
        if (retracting.jetGear() >= 0.75F) throw new AssertionError("Gear direction lost");
        var grounded = reload(level, tag);
        grounded.setOnGround(true);
        owner.startRiding(grounded, true, true);
        if (grounded.scenicCenter() != null) throw new AssertionError("Grounded orbit");
        owner.stopRiding();
        for (int energy : new int[]{20, 0}) {
            tag.putInt("Energy", energy);
            var empty = reload(level, tag);
            owner.startRiding(empty, true, true);
            if (empty.getSeatIndex(owner) != 1 || empty.scenicCenter() != null
                    || empty.jetThrottle() != 0 || empty.jetSpool() != 0)
                throw new AssertionError("Unpowered restore at " + energy);
            owner.stopRiding();
        }
        tag.remove("Ac130Flight");
        tag.putFloat("Health", 600);
        tag.putInt("RepairCooldown", 0);
        var legacy = reload(level, tag);
        if (legacy.jetGear() != 1 || legacy.jetThrottle() != 0 || legacy.scenicCenter() != null)
            throw new AssertionError("Legacy defaults");
        legacy.snapTo(32, -60, 0, 0, 0);
        legacy.setDeltaMovement(Vec3.ZERO);
        legacy.vehicleInventory().setItem(0, new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.REDSTONE, 4));
        for (int i = 0; i < 81; i++) legacy.tick();
        if (!legacy.canPowerJet()) throw new AssertionError("Parked recharge");
        if (legacy.vehicleHealth() <= 600) throw new AssertionError("Parked repair");
        owner.snapTo(32, -60, 0, 0, 0);
        owner.startRiding(legacy, true, true);
        if (legacy.getSeatIndex(owner) != 1 || !legacy.canDismountPlayer(owner)) throw new AssertionError("Ground exit");
        owner.stopRiding();
        for (int i = 0; i < 8; i++) legacy.tick();
        legacy.setDeltaMovement(0, 0, 0.45);
        double beforePush = legacy.getZ();
        legacy.tick();
        if (legacy.getZ() <= beforePush) throw new AssertionError("External motion ignored");
        legacy.setDeltaMovement(Vec3.ZERO);
        for (int i = 0; i < 8; i++) legacy.tick();
        other.startRiding(legacy, true, true);
        legacy.processInput(other, power);
        legacy.tick();
        if (legacy.getControllingPassenger() != other || legacy.jetSpool() <= 0) throw new AssertionError("Pilot failed to wake");
        other.stopRiding();
        var support = new BlockPos(32, 80, 0);
        var previous = level.getBlockState(support);
        try {
            level.setBlockAndUpdate(support, Blocks.STONE.defaultBlockState());
            legacy.snapTo(32.5, 81, 0.5, 0, 0);
            legacy.setDeltaMovement(Vec3.ZERO);
            for (int i = 0; i < 20; i++) legacy.tick();
            if (!legacy.onGround()) throw new AssertionError("Missing support");
            level.setBlockAndUpdate(support, Blocks.AIR.defaultBlockState());
            legacy.tick();
            if (legacy.onGround() || legacy.getY() >= 81) throw new AssertionError("Parked over missing support");
        } finally {
            level.setBlockAndUpdate(support, previous);
        }
        System.out.println("AC130 reload, two crew, occupied/free reconnect, legacy, exit, repair, recharge and support passed");
    }

    private static void checkSeats(ServerLevel level) {
        var plane = ModEntities.AC130.get().create(level, EntitySpawnReason.COMMAND);
        plane.snapTo(48, -60, 0, 0, 0);
        level.addFreshEntity(plane);
        var data = plane.vehicleData();
        if (data.defaults().seats().size() != 2 || !plane.isDriverSeat(0) || plane.isDriverSeat(1)
                || !data.standingSeats().equals(List.of(1)) || !data.gripSeats().equals(List.of(1))) {
            throw new AssertionError("Expected pilot and one standing crew seat");
        }
        for (int index : new int[]{2, 3, 4, 5, 1, 0}) {
            var rider = EntityType.VILLAGER.create(level, EntitySpawnReason.COMMAND);
            rider.addTag(EnemyVehicleController.ENEMY_VEHICLE_CREW_TAG);
            rider.snapTo(48, -60, 0, 0, 0);
            level.addFreshEntity(rider);
            var saved = plane.saveVehicleContainerState();
            var seats = new ListTag();
            var seat = new CompoundTag();
            seat.putString("Passenger", rider.getUUID().toString());
            seat.putInt("Seat", index);
            seats.add(seat);
            saved.put("SeatAssignments", seats);
            plane.loadVehicleContainerState(saved);
            rider.startRiding(plane, true, true);
            if (index >= 2) {
                if (plane.getControllingPassenger() != null) throw new AssertionError("Observer promoted to pilot");
                plane.tick();
            }
            if (index >= 2 ? rider.isPassenger() : rider.getVehicle() != plane || plane.getSeatIndex(rider) != index) {
                throw new AssertionError("Incorrect restore for saved seat " + index);
            }
            if (index >= 2) {
                plane.rememberSeatAssignment(rider, index);
                rider.startRiding(plane, true, true);
                plane.tick();
                if (rider.isPassenger()) throw new AssertionError("Reconnected into a retired seat " + index);
            }
            rider.stopRiding();
            rider.discard();
        }
        var crew = new ArrayList<Entity>();
        for (int i = 0; i < 3; i++) {
            var rider = EntityType.VILLAGER.create(level, EntitySpawnReason.COMMAND);
            rider.addTag(EnemyVehicleController.ENEMY_VEHICLE_CREW_TAG);
            rider.snapTo(48, -60, 0, 0, 0);
            level.addFreshEntity(rider);
            crew.add(rider);
            if (rider.startRiding(plane, false, true) != (i < 2)) throw new AssertionError("Boarding rider " + i);
            if (i < 2 && plane.getSeatIndex(rider) != i) throw new AssertionError("Wrong seat " + i);
        }
        if (crew.getLast().startRiding(plane, true, true)) throw new AssertionError("Forced third rider");
        for (var rider : crew) {
            rider.stopRiding();
            rider.discard();
        }
        if (!plane.getPassengers().isEmpty()) throw new AssertionError("Failed to dismount");
        plane.discard();
    }

    private record Run(int ticks, double distance) {}

    private enum Phase { RUNUP, TAKEOFF, LANDING }

    private static void checkRunway(ServerLevel level) {
        for (Phase phase : Phase.values()) {
            Run before = measure(level, phase, true);
            Run after = measure(level, phase, false);
            if (after.ticks <= before.ticks || after.distance > 200
                    || phase != Phase.RUNUP && after.distance <= before.distance
                    || phase == Phase.LANDING && after.distance > before.distance * 1.25) {
                throw new AssertionError(phase + " before " + before + " after " + after);
            }
        }
    }

    private static Run measure(ServerLevel level, Phase phase, boolean baseline) {
        var plane = ModEntities.AC130.get().create(level, EntitySpawnReason.COMMAND);
        var pilot = EntityType.VILLAGER.create(level, EntitySpawnReason.COMMAND);
        plane.snapTo(48, -60, 0, 0, 0);
        level.addFreshEntity(plane);
        pilot.setNoAi(true);
        pilot.addTag(EnemyVehicleController.ENEMY_VEHICLE_CREW_TAG);
        pilot.snapTo(48, -60, 0, 0, 0);
        level.addFreshEntity(pilot);
        var data = plane.vehicleData();
        var a = data.aircraft();
        try {
            // Run both settings synchronously within one server callback so no world tick sees the baseline.
            if (baseline) data.withAircraft(new AircraftInfo(a.thrustLapse(), a.fixedGear(), a.flapStallFactor(),
                    a.flapSpeedFactor(), a.strikePoints(), a.wingCamera(), 0.013, 0.036, 1));
            plane.tick();
            if (!pilot.startRiding(plane, true, true)) throw new AssertionError("Pilot mount failed");
            boolean landing = phase == Phase.LANDING;
            if (landing) {
                plane.setAiVehicleInput(forward());
                plane.tick();
                plane.setAiVehicleInput(VehicleInput.EMPTY);
                for (int i = 1; i < 130; i++) plane.tick();
                plane.setPos(48, -59.5, 0);
                plane.setOnGround(false);
                plane.verticalCollisionBelow = false;
                plane.setDeltaMovement(0, -0.08, 1.6);
                for (int i = 0; i < 20 && !plane.onGround(); i++) plane.tick();
                if (!plane.onGround()) throw new AssertionError("Missed touchdown");
            }
            Vec3 start = plane.position();
            var input = new VehicleInput(!landing, false, false, false, phase != Phase.TAKEOFF, false, false,
                    false, false, false, false, false, -1, false, false, 0, phase == Phase.TAKEOFF ? -1 : 0);
            for (int tick = 1; tick <= 850; tick++) {
                // Chock both run-ups. At full power thrust exceeds the stock wheel brake.
                if (phase == Phase.RUNUP) {
                    plane.setPos(start.x, start.y, start.z);
                    plane.setDeltaMovement(Vec3.ZERO);
                }
                plane.setAiVehicleInput(input);
                plane.tick();
                if (plane.vehicleHealth() < plane.maxVehicleHealth()) throw new AssertionError(phase + " airframe damage");
                boolean done = switch (phase) {
                    case RUNUP -> Math.round(plane.jetSpool() * 100) == 100;
                    case TAKEOFF -> !plane.onGround() && plane.getDeltaMovement().y > 0;
                    case LANDING -> plane.onGround() && plane.getDeltaMovement().horizontalDistance() < 0.001;
                };
                if (done) {
                    double distance = plane.position().subtract(start).horizontalDistance();
                    System.out.printf(Locale.ROOT, "AC130 %s %s %d ticks %.2f blocks %.2f m/s %.2f%% spool %.2f pitch%n",
                            phase, baseline ? "before" : "after", tick, distance, plane.getDeltaMovement().length() * 20,
                            plane.jetSpool() * 100, -plane.getXRot());
                    return new Run(tick, distance);
                }
            }
            throw new AssertionError(phase + " timeout " + plane.position() + " spool " + plane.jetSpool());
        } finally {
            data.withAircraft(a);
            pilot.discard();
            plane.discard();
        }
    }

    private static void checkSeatHandover(ClientGameTestContext context, TestServerContext server) {
        context.waitTicks(50);
        var plane = server.computeOnServer(mc -> {
            var player = mc.getPlayerList().getPlayers().getFirst();
            var aircraft = (VehicleEntity) player.getVehicle();
            if (aircraft == null) throw new AssertionError("Lost aircraft during full-stick departure");
            if (aircraft.onGround() || aircraft.jetThrottle() < 0.9F) throw new AssertionError("No powered departure");
            // Start the transfer at cruise speed, clear of the runway after the full-stick rotation test.
            aircraft.setPos(aircraft.getX(), 100, aircraft.getZ());
            aircraft.setYRot(0);
            aircraft.setXRot(-3);
            aircraft.setDeltaMovement(0, 0, 3.4);
            aircraft.changeSeat(player);
            return aircraft;
        });
        context.waitTicks(80);
        server.runOnServer(mc -> {
            var player = mc.getPlayerList().getPlayers().getFirst();
            if (plane.getControllingPassenger() != null || plane.getSeatIndex(player) != 1
                    || plane.onGround() || plane.jetThrottle() < 0.9F || plane.jetSpool() < 0.8F
                    || plane.getDeltaMovement().length() < 1.55 || Math.abs(plane.roll()) > 5) {
                throw new AssertionError("Handover seat=" + plane.getSeatIndex(player) + " pilot=" + plane.getControllingPassenger()
                        + " ground=" + plane.onGround() + " throttle=" + plane.jetThrottle() + " spool=" + plane.jetSpool()
                        + " velocity=" + plane.getDeltaMovement() + " roll=" + plane.roll() + " energy=" + plane.vehicleEnergy());
            }
            plane.changeSeat(player);
        });
        context.waitTicks(10);
        server.runOnServer(mc -> {
            var player = mc.getPlayerList().getPlayers().getFirst();
            if (plane.getControllingPassenger() != player || plane.jetThrottle() < 0.9F) {
                throw new AssertionError("Pilot did not regain powered flight");
            }
            checkScenicEntry((Ac130Entity) plane, player);
        });
        context.waitTicks(40);
        server.runOnServer(mc -> {
            if (((Ac130Entity) plane).scenicCenter() == null || plane.getDeltaMovement().length() <= 1.8) {
                throw new AssertionError("Lost slow circle entry or failed to accelerate, velocity " + plane.getDeltaMovement());
            }
            mc.getPlayerList().getPlayers().getFirst().stopRiding();
        });
        context.waitTicks(5);
        server.runOnServer(mc -> {
            if (plane.jetThrottle() != 0 || plane.jetSpool() >= 0.99F) throw new AssertionError("Abandoned plane still powered");
        });
    }

    // Exercise the pilot's Jump edge on the server without a physics tick between boundary samples.
    private static void checkScenicEntry(Ac130Entity plane, ServerPlayer pilot) {
        var jump = new VehicleInput(false, false, false, false, false, true, false, false,
                false, false, false, false, -1, false, false, 0, 0);
        var steer = new VehicleInput(false, false, true, false, false, false, false, false,
                false, false, false, false, -1, false, false, 0, 0);
        plane.processInput(pilot, VehicleInput.EMPTY);
        plane.setDeltaMovement(0, 0, 1.79);
        plane.processInput(pilot, jump);
        if (plane.scenicCenter() != null) throw new AssertionError("Circle started below 36 m/s");
        plane.processInput(pilot, VehicleInput.EMPTY);
        plane.setDeltaMovement(0, 0, 1.8);
        plane.processInput(pilot, jump);
        if (!plane.blockPosition().equals(plane.scenicCenter())) throw new AssertionError("Circle rejected 36 m/s");
        plane.setDeltaMovement(0, 0, 1.7);
        plane.processInput(pilot, VehicleInput.EMPTY);
        if (plane.scenicCenter() == null) throw new AssertionError("Circle dropped at 34 m/s");
        plane.setDeltaMovement(0, 0, 1.69);
        plane.processInput(pilot, VehicleInput.EMPTY);
        if (plane.scenicCenter() != null) throw new AssertionError("Circle held below 34 m/s");
        plane.setDeltaMovement(0, 0, 1.8);
        plane.processInput(pilot, jump);
        if (plane.scenicCenter() == null) throw new AssertionError("Circle did not re-engage");
        plane.processInput(pilot, steer);
        if (plane.scenicCenter() != null) throw new AssertionError("Steering did not cancel circle");
        plane.setDeltaMovement(net.minecraft.world.phys.Vec3.directionFromRotation(0, plane.getYRot()).scale(1.8001));
        plane.processInput(pilot, jump);
    }

    private static void checkFullRotation(ClientGameTestContext context) {
        float peak = 0F;
        boolean pulling = false;
        Vec3 start = context.computeOnClient(mc -> mc.player.getVehicle().position());
        context.getInput().holdKey(options -> options.keyUp);
        try {
            for (int tick = 0; tick < 470; tick++) {
                var state = context.computeOnClient(mc -> {
                    var plane = (VehicleEntity) mc.player.getVehicle();
                    return new double[]{plane.getDeltaMovement().length(), -plane.getXRot(), plane.onGround() ? 1 : 0,
                            plane.position().subtract(start).horizontalDistance(), plane.jetSpool()};
                });
                if (state[0] >= 1.7 * .78) pulling = true;
                if (pulling) {
                    if (state[2] == 0) {
                        System.out.printf(Locale.ROOT, "AC130 takeoff %.2f blocks in %d client ticks, %.2f m/s, %.1f%% spool%n",
                                state[3], tick, state[0] * 20, state[4] * 100);
                        System.out.printf(Locale.ROOT, "AC130 full-input last grounded peak %.3f degrees, first airborne %.3f%n", peak, state[1]);
                        if (Math.max(peak, state[1]) > 8.1) throw new AssertionError("Excessive runway pitch");
                        if (peak == 0 && state[1] <= 0) throw new AssertionError("Left the runway before rotation");
                        return;
                    }
                    peak = Math.max(peak, (float) state[1]);
                    context.getInput().moveCursor(0, -200);
                }
                context.waitTick();
            }
            throw new AssertionError("Full-input rotation did not lift off");
        } finally {
            context.getInput().releaseKey(options -> options.keyUp);
        }
    }

    private static void checkStrikeContacts(VehicleEntity plane) {
        var level = (net.minecraft.server.level.ServerLevel) plane.level();
        var origin = plane.position();
        try {
            var field = VehicleEntity.class.getDeclaredField("jetFlight");
            field.setAccessible(true);
            var flight = field.get(plane);
            var check = flight.getClass().getDeclaredMethod("tickStructureStrikes", double.class);
            var cooldown = flight.getClass().getDeclaredField("strikeCooldown");
            cooldown.setAccessible(true);
            check.setAccessible(true);
            float health = plane.vehicleHealth();
            plane.setXRot(-9.5F);
            check.invoke(flight, 0.8D);
            if (plane.vehicleHealth() != health) throw new AssertionError("Clear rotation caused a strike at 9.5 degrees");
            for (int hundredths = 951; hundredths <= 1350; hundredths++) {
                plane.setXRot(-hundredths / 100F);
                check.invoke(flight, 0.8D);
                if (plane.vehicleHealth() < health) {
                    System.out.printf(Locale.ROOT, "AC130 first runway contact %.2f degrees (0.01 degree sweep)%n", hundredths / 100F);
                    if (hundredths < 1000 || hundredths > 1300) throw new AssertionError("Unexpected ramp clearance");
                    break;
                }
            }
            if (plane.vehicleHealth() >= health) throw new AssertionError("Grounded ramp missed the runway");
            plane.setXRot(0);
            plane.setPos(origin.add(0, 10, 0));
            for (double[] point : plane.vehicleData().aircraft().strikePoints()) {
                var pos = plane.localToWorld(1).transformPosition(new Vector3d(point[0], point[1], point[2]));
                var block = BlockPos.containing(pos.x, pos.y, pos.z);
                var previous = level.getBlockState(block);
                level.setBlockAndUpdate(block, Blocks.STONE.defaultBlockState());
                try {
                    cooldown.setInt(flight, 0);
                    check.invoke(flight, 0.8D);
                    if (cooldown.getInt(flight) == 0) throw new AssertionError("Missed isolated contact at " + block);
                } finally {
                    level.setBlockAndUpdate(block, previous);
                }
            }
        } catch (ReflectiveOperationException ex) {
            throw new AssertionError(ex);
        } finally {
            plane.setXRot(0);
            plane.setPos(origin);
        }
    }

    private static double walk(ClientGameTestContext context, TestServerContext server, double x, double y, double z, int ticks) {
        server.runCommand(String.format(Locale.ROOT, "tp @p %.2f %.2f %.2f 180 0", x, y, z));
        context.waitTicks(4);
        context.runOnClient(mc -> {
            mc.player.setYRot(180.0F);
            mc.player.setXRot(0.0F);
            mc.player.setDeltaMovement(Vec3.ZERO);
        });
        context.getInput().holdKey(options -> options.keyUp);
        context.waitTicks(ticks);
        context.getInput().releaseKey(options -> options.keyUp);
        context.waitTicks(6);
        return context.computeOnClient(mc -> mc.player.getZ());
    }
}
