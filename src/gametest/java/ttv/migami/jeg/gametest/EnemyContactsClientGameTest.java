package ttv.migami.jeg.gametest;

import java.util.List;
import java.util.Locale;
import java.util.UUID;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.CameraType;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import ttv.migami.jeg.Reference;
import ttv.migami.jeg.client.KeyBindings;
import ttv.migami.jeg.init.ModEntities;
import ttv.migami.jeg.item.EnemyVehicleSpawnItem;
import ttv.migami.jeg.vehicle.ai.EnemyContacts;
import ttv.migami.jeg.vehicle.client.EnemyContactsClient;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;
import ttv.migami.jeg.vehicle.projectile.VehicleMissileEntity;

/**
 * Long-range enemy contacts (EnemyContacts, EnemyContactsClient). On a flat world three enemy raid vehicles are spawned
 * 300-340 blocks out (their chunks forced just long enough to spawn them and let them tick once, then let go so they unload):
 * <ul>
 * <li>a player on the ground is sent no contacts;</li>
 * <li>in an A-10 the client gets all three within a second or two, at the right places, with no real entity for them, and
 *     no chunk round them is loaded by it;</li>
 * <li>a contact behind a wall (in loaded chunks) is not locked: the hold-fire lock stays off it;</li>
 * <li>the seek key locks the LAV-150 contact (the HUD's locked marker);</li>
 * <li>a Maverick held on the LAV-150 contact launches at its point, homes on the real vehicle once its own chunk ticket has
 *     brought it in, and kills it (the contact goes).</li>
 * </ul>
 * Logs the server's cost (tracking per enemy tick, the once-a-second send) and the client's stand-in cost per frame.
 */
public class EnemyContactsClientGameTest implements FabricClientGameTest {
    private static final Logger LOG = LoggerFactory.getLogger("jeg-gametest");
    private static final int G = -60;
    private static final Vec3 LAV = new Vec3(0.5D, G, 300.5D);
    private static final Vec3 BMP = new Vec3(40.5D, G, 330.5D);
    private static final Vec3 HELI = new Vec3(-40.5D, G + 30, 320.5D);

    @Override
    public void runTest(ClientGameTestContext context) {
        StringBuilder failures = new StringBuilder();
        StringBuilder report = new StringBuilder("enemy contacts report\n");
        int[] prevDistances = context.computeOnClient(mc -> new int[] {
                mc.options.renderDistance().get(),
                mc.options.simulationDistance().get()
        });
        context.runOnClient(mc -> {
            mc.options.renderDistance().set(8);
            mc.options.simulationDistance().set(8);
        });
        try (TestSingleplayerContext world = context.worldBuilder().create()) {
            context.waitTicks(60);
            TestServerContext server = world.getServer();
            server.runOnServer(s -> {
                s.getPlayerList().setViewDistance(8);
                s.getPlayerList().setSimulationDistance(8);
            });
            String distances = server.computeOnServer(s -> String.format(Locale.ROOT,
                    "server view=%d sim=%d", s.getPlayerList().getViewDistance(), s.getPlayerList().getSimulationDistance()));
            report.append(distances).append('\n');
            server.runCommand("gamerule show_advancement_messages false");
            server.runCommand("gamemode creative @a");
            server.runCommand("time set noon");
            server.runCommand("tp @a 0.5 -60 0.5 0 0");
            context.waitTicks(40);
            server.runOnServer(s -> EnemyContacts.measure = true);

            // 1. Three enemies, out beyond the loaded world, registered as they tick once, then left to unload.
            UUID[] ids = server.computeOnServer(s -> {
                ServerLevel level = s.overworld();
                UUID[] out = new UUID[3];
                Vec3[] at = {LAV, BMP, HELI};
                String[] kind = {"lav150", "bmp2", "ah6"};
                for (int i = 0; i < 3; i++) {
                    int cx = ((int) Math.floor(at[i].x)) >> 4, cz = ((int) Math.floor(at[i].z)) >> 4;
                    level.setChunkForced(cx, cz, true);
                    var type = switch (kind[i]) {
                        case "bmp2" -> ModEntities.BMP2.get();
                        case "ah6" -> ModEntities.AH6.get();
                        default -> ModEntities.LAV150.get();
                    };
                    VehicleEntity vehicle = EnemyVehicleSpawnItem.spawnVehicle(level, BlockPos.containing(at[i]), type, Reference.id(kind[i]), null, null, false);
                    vehicle.setYRot(180.0F);
                    if ("ah6".equals(kind[i])) {
                        vehicle.setNoGravity(true);
                    }
                    out[i] = vehicle.getUUID();
                }
                return out;
            });
            context.waitTicks(20);
            int[][] targetChunks = server.computeOnServer(s -> {
                ServerLevel level = s.overworld();
                int[][] chunks = new int[3][2];
                Vec3[] at = {LAV, BMP, HELI};
                for (int i = 0; i < 3; i++) {
                    Vec3 pos = at[i];
                    if (level.getEntity(ids[i]) instanceof VehicleEntity v) {
                        pos = v.position();
                    } else {
                        EnemyContacts.Contact c = EnemyContacts.get(level, ids[i]);
                        if (c != null) {
                            pos = c.centre();
                        }
                    }
                    chunks[i][0] = ((int) Math.floor(pos.x)) >> 4;
                    chunks[i][1] = ((int) Math.floor(pos.z)) >> 4;
                }
                return chunks;
            });
            String registered = server.computeOnServer(s -> describe(EnemyContacts.all(s.overworld())));
            report.append("registered: ").append(registered).append('\n');
            server.runOnServer(s -> {
                ServerLevel level = s.overworld();
                for (Vec3 at : new Vec3[] {LAV, BMP, HELI}) {
                    level.setChunkForced(((int) Math.floor(at.x)) >> 4, ((int) Math.floor(at.z)) >> 4, false);
                }
                for (int[] chunk : targetChunks) {
                    level.setChunkForced(chunk[0], chunk[1], false);
                }
            });
            boolean unloaded = false;
            int waited = 0;
            for (; waited < 600 && !unloaded; waited += 20) {
                context.waitTicks(20);
                unloaded = server.computeOnServer(s -> allTargetsAbsent(s.overworld(), ids, targetChunks));
            }
            report.append("baseline before boarding unloaded=").append(unloaded).append(" after ").append(waited).append(" ticks\n");
            if (!unloaded) {
                String diag = server.computeOnServer(s -> diagnoseTargets(s, ids, targetChunks));
                report.append(diag).append('\n');
            }
            check(unloaded, "all 3 far target UUIDs and chunks must be absent before boarding", failures);
            int contacts = server.computeOnServer(s -> EnemyContacts.all(s.overworld()).size());
            check(contacts == 3, "the server should keep 3 contacts after they unloaded, has " + contacts, failures);

            // 2. On the ground: nothing is sent.
            context.waitTicks(60);
            int groundContacts = context.computeOnClient(mc -> EnemyContactsClient.contacts().size());
            report.append("ground player contacts: ").append(groundContacts).append('\n');
            check(groundContacts == 0, "a player on the ground was sent contacts", failures);

            // 3. In an A-10: all three arrive.
            server.runCommand("summon jeg:a10 0.5 -60 0.5 {Rotation:[0f,0f]}");
            context.waitTicks(5);
            server.runCommand("ride @p mount @e[type=jeg:a10,limit=1,sort=nearest]");
            context.waitFor(mc -> mc.player != null && mc.player.getVehicle() instanceof VehicleEntity);
            context.runOnClient(mc -> mc.options.setCameraType(CameraType.FIRST_PERSON));
            server.runOnServer(s -> {
                if (s.getPlayerList().getPlayers().getFirst().getVehicle() instanceof VehicleEntity jet) {
                    jet.addAmmoForAi(Reference.id("medium_anti_ground_missile"), 8);
                    jet.reloadAiVehicleWeapons();
                }
            });
            context.waitTicks(50);
            String clientSaw = context.computeOnClient(mc -> EnemyContactsClient.describe());
            List<EnemyContactsClient.Contact> got = context.computeOnClient(mc -> EnemyContactsClient.contacts());
            report.append("pilot contacts: ").append(clientSaw).append('\n');
            check(got.size() == 3, "the pilot should have 3 contacts, has " + got.size(), failures);
            for (Vec3 at : new Vec3[] {LAV, BMP, HELI}) {
                boolean found = got.stream().anyMatch(c -> c.position.distanceTo(at) < 8.0D);
                check(found, "no contact at " + at, failures);
            }
            boolean anyReal = context.computeOnClient(mc -> {
                for (UUID id : ids) {
                    for (var e : mc.level.entitiesForRendering()) {
                        if (e.getUUID().equals(id)) {
                            return true;
                        }
                    }
                }
                return false;
            });
            check(!anyReal, "the client had a real entity for a far contact (they must be beyond the loaded world)", failures);
            boolean absentAfterDelivery = server.computeOnServer(s -> allTargetsAbsent(s.overworld(), ids, targetChunks));
            report.append("baseline after contact delivery absent=").append(absentAfterDelivery).append('\n');
            if (!absentAfterDelivery) {
                String diag = server.computeOnServer(s -> diagnoseTargets(s, ids, targetChunks));
                report.append(diag).append('\n');
            }
            check(absentAfterDelivery, "all 3 far target UUIDs and chunks must remain absent after contact delivery", failures);
            this.lookAt(context, LAV.add(0.0D, 1.5D, 0.0D));
            context.waitTicks(10);
            context.takeScreenshot("enemy_contacts_lav150_standin");
            this.lookAt(context, HELI.add(0.0D, 1.5D, 0.0D));
            context.waitTicks(5);
            context.takeScreenshot("enemy_contacts_ah6_standin");
            long frames = context.computeOnClient(mc -> EnemyContactsClient.frames);
            long extract = context.computeOnClient(mc -> EnemyContactsClient.extractNanos);
            long submit = context.computeOnClient(mc -> EnemyContactsClient.submitNanos);
            long drawn = context.computeOnClient(mc -> EnemyContactsClient.drawnTotal);
            report.append(String.format(Locale.ROOT, "client stand-ins: %d frames, %.1f drawn a frame, extract %.1f us + submit %.1f us a frame%n",
                    frames, frames == 0 ? 0.0D : (double) drawn / frames, frames == 0 ? 0.0D : extract / 1000.0D / frames,
                    frames == 0 ? 0.0D : submit / 1000.0D / frames));
            check(drawn > 0, "no stand-in was drawn", failures);

            // 4. A wall in the loaded world between the jet and the BMP-2: no lock on it.
            server.runCommand("fill 6 -60 100 20 -20 101 minecraft:stone");
            context.waitTicks(5);
            context.getInput().pressKey(KeyBindings.VEHICLE_SWITCH_WEAPON);
            context.waitTicks(5);
            this.lookAt(context, BMP.add(0.0D, 1.2D, 0.0D));
            context.waitTicks(2);
            context.getInput().holdKey(options -> options.keyAttack);
            double closest = Double.MAX_VALUE;
            for (int tick = 0; tick < 12; tick++) {
                context.waitTick();
                Vec3 point = server.computeOnServer(s -> s.getPlayerList().getPlayers().getFirst().getVehicle() instanceof VehicleEntity jet ? jet.holdLockPoint() : null);
                if (point != null) {
                    closest = Math.min(closest, point.distanceTo(BMP));
                }
            }
            context.getInput().releaseKey(options -> options.keyAttack);
            report.append(String.format(Locale.ROOT, "behind the wall: the lock came no nearer the BMP-2 than %.0f blocks%n", closest));
            check(closest > 20.0D, "the hold-fire lock went through a wall onto the BMP-2 contact", failures);
            context.waitTicks(30);

            // 5. The seek key on the LAV-150 contact.
            this.lookAt(context, LAV.add(0.0D, 1.2D, 0.0D));
            context.getInput().holdKey(options -> KeyBindings.VEHICLE_SEEK);
            int seekLock = -1;
            for (int tick = 0; tick < 20 && seekLock < 0; tick++) {
                context.waitTick();
                seekLock = server.computeOnServer(s -> s.getPlayerList().getPlayers().getFirst().getVehicle() instanceof VehicleEntity jet ? jet.missileLockContactId() : -1);
            }
            context.waitTicks(3);
            context.takeScreenshot("enemy_contacts_seek_locked");
            context.getInput().releaseKey(options -> KeyBindings.VEHICLE_SEEK);
            int lavContact = server.computeOnServer(s -> {
                EnemyContacts.Contact c = EnemyContacts.get(s.overworld(), ids[0]);
                return c == null ? -2 : c.id;
            });
            report.append("seek lock contact ").append(seekLock).append(" (LAV-150 is ").append(lavContact).append(")\n");
            check(seekLock >= 0 && seekLock == lavContact, "the seek key did not lock the LAV-150 contact", failures);
            context.waitTicks(10);

            // 6. Hold fire on the LAV-150 contact: the Maverick leaves, homes on the real vehicle and kills it.
            boolean lavAbsentBeforeShot = server.computeOnServer(s ->
                    s.overworld().getEntity(ids[0]) == null
                            && s.overworld().getChunkSource().getChunkNow(targetChunks[0][0], targetChunks[0][1]) == null
                            && EnemyContacts.get(s.overworld(), ids[0]) != null);
            report.append("LAV-150 absent immediately before shot: ").append(lavAbsentBeforeShot).append('\n');
            if (!lavAbsentBeforeShot) {
                String diag = server.computeOnServer(s -> diagnoseTargets(s, ids, targetChunks));
                report.append(diag).append('\n');
            }
            check(lavAbsentBeforeShot, "LAV-150 UUID and chunk must be absent immediately before firing", failures);
            this.lookAt(context, LAV.add(0.0D, 1.2D, 0.0D));
            context.getInput().holdKey(options -> options.keyAttack);
            int launch = -1;
            for (int tick = 0; tick < 80 && launch < 0; tick++) {
                context.waitTick();
                boolean flying = server.computeOnServer(s -> !s.overworld().getEntitiesOfClass(VehicleMissileEntity.class,
                        s.getPlayerList().getPlayers().getFirst().getBoundingBox().inflate(40.0D)).isEmpty());
                if (flying) {
                    launch = tick;
                }
            }
            context.getInput().releaseKey(options -> options.keyAttack);
            report.append("maverick left at tick ").append(launch).append('\n');
            check(launch >= 0, "no Maverick left on the contact lock", failures);
            boolean killed = false;
            float lowest = Float.MAX_VALUE;
            boolean loadedSeen = false;
            for (int tick = 0; tick < 200 && !killed; tick++) {
                context.waitTick();
                float health = server.computeOnServer(s -> s.overworld().getEntity(ids[0]) instanceof VehicleEntity v ? v.vehicleHealth() : -1.0F);
                if (health >= 0.0F) {
                    loadedSeen = true;
                    lowest = Math.min(lowest, health);
                }
                killed = server.computeOnServer(s -> EnemyContacts.get(s.overworld(), ids[0]) == null
                        && !(s.overworld().getEntity(ids[0]) instanceof VehicleEntity v && !v.isWrecked() && v.isAlive()));
            }
            report.append(String.format(Locale.ROOT, "LAV-150: loaded on arrival %s, lowest health %.0f, killed %s%n", loadedSeen, lowest == Float.MAX_VALUE ? -1.0F : lowest, killed));
            check(loadedSeen, "LAV-150 UUID never reappeared on server after launch", failures);
            check(killed, "the far Maverick did not kill the LAV-150", failures);

            server.runOnServer(s -> EnemyContacts.measure = false);
            String cost = server.computeOnServer(s -> String.format(Locale.ROOT,
                    "server: track %.3f us a call over %d calls; send %.1f us a second over %d sends; %d packets",
                    EnemyContacts.trackCalls == 0 ? 0.0D : EnemyContacts.trackNanos / 1000.0D / EnemyContacts.trackCalls, EnemyContacts.trackCalls,
                    EnemyContacts.sendCalls == 0 ? 0.0D : EnemyContacts.sendNanos / 1000.0D / EnemyContacts.sendCalls, EnemyContacts.sendCalls,
                    EnemyContacts.sentPackets));
            report.append(cost).append('\n');
        } finally {
            context.runOnClient(mc -> {
                mc.options.renderDistance().set(prevDistances[0]);
                mc.options.simulationDistance().set(prevDistances[1]);
            });
            LOG.info("{}", report);
        }
        if (failures.length() > 0) {
            throw new AssertionError(failures.toString() + report);
        }
        LOG.info("[enemy-contacts] COMPLETE");
    }

    private static boolean allTargetsAbsent(ServerLevel level, UUID[] ids, int[][] chunks) {
        for (int i = 0; i < ids.length; i++) {
            if (level.getEntity(ids[i]) != null) {
                return false;
            }
            if (level.getChunkSource().getChunkNow(chunks[i][0], chunks[i][1]) != null) {
                return false;
            }
            if (EnemyContacts.get(level, ids[i]) == null) {
                return false;
            }
        }
        return true;
    }

    private static String diagnoseTargets(net.minecraft.server.MinecraftServer server, UUID[] ids, int[][] chunks) {
        ServerLevel level = server.overworld();
        var player = server.getPlayerList().getPlayers().getFirst();
        var spawn = level.getRespawnData().pos();
        StringBuilder out = new StringBuilder();
        var tickets = level.getDataStorage().computeIfAbsent(net.minecraft.world.level.TicketStorage.TYPE);
        out.append(String.format(Locale.ROOT, "diag view=%d sim=%d playerChunk=(%d,%d) spawnChunk=(%d,%d) forcedCount=%d | ",
                server.getPlayerList().getViewDistance(), server.getPlayerList().getSimulationDistance(),
                player.chunkPosition().x(), player.chunkPosition().z(),
                spawn.getX() >> 4, spawn.getZ() >> 4, level.getForceLoadedChunks().size()));
        long origLav = new net.minecraft.world.level.ChunkPos(((int) Math.floor(LAV.x)) >> 4, ((int) Math.floor(LAV.z)) >> 4).pack();
        out.append(String.format(Locale.ROOT, "[origLav=(0,18) chunkPresent=%s t=%s] ",
                level.getChunkSource().getChunkNow(((int) Math.floor(LAV.x)) >> 4, ((int) Math.floor(LAV.z)) >> 4) != null,
                tickets.getTicketDebugString(origLav, false)));
        for (int i = 0; i < ids.length; i++) {
            long packed = new net.minecraft.world.level.ChunkPos(chunks[i][0], chunks[i][1]).pack();
            boolean forced = level.getForceLoadedChunks().contains(packed);
            boolean chunkPresent = level.getChunkSource().getChunkNow(chunks[i][0], chunks[i][1]) != null;
            var e = level.getEntity(ids[i]);
            boolean ticking = e != null && level.isPositionEntityTicking(e.blockPosition());
            boolean hasContact = EnemyContacts.get(level, ids[i]) != null;
            out.append(String.format(Locale.ROOT, "[%d] chunk=(%d,%d) forced=%s chunkPresent=%s entity=%s ticking=%s contact=%s tickets=%s/%s; ",
                    i, chunks[i][0], chunks[i][1], forced, chunkPresent, e == null ? "null" : e.getType().toShortString(), ticking, hasContact,
                    tickets.getTicketDebugString(packed, false), tickets.getTicketDebugString(packed, true)));
        }
        return out.toString();
    }

    private static String describe(List<EnemyContacts.Contact> contacts) {
        StringBuilder out = new StringBuilder();
        for (EnemyContacts.Contact c : contacts) {
            Vec3 at = c.centre();
            out.append(String.format(Locale.ROOT, "%s at %.1f %.1f %.1f; ", c.kind().getPath(), at.x, at.y, at.z));
        }
        return out.toString();
    }

    private void lookAt(ClientGameTestContext context, Vec3 point) {
        context.runOnClient(mc -> {
            Vec3 eye = mc.gameRenderer.getMainCamera().position();
            Vec3 to = point.subtract(eye);
            float yaw = (float) Math.toDegrees(Math.atan2(-to.x, to.z));
            float pitch = (float) -Math.toDegrees(Math.atan2(to.y, to.horizontalDistance()));
            mc.player.setYRot(yaw);
            mc.player.setXRot(pitch);
            mc.player.yRotO = yaw;
            mc.player.xRotO = pitch;
        });
    }

    private static void check(boolean condition, String message, StringBuilder failures) {
        if (!condition) {
            failures.append(message).append(System.lineSeparator());
        }
    }
}
