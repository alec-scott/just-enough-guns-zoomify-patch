package ttv.migami.jeg.gametest;

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.TagValueOutput;
import net.minecraft.world.phys.Vec3;
import org.slf4j.LoggerFactory;
import ttv.migami.jeg.Reference;
import ttv.migami.jeg.init.ModItems;
import ttv.migami.jeg.vehicle.data.subdata.OBBInfo;
import ttv.migami.jeg.vehicle.data.subdata.OBBInfo.Effect;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;

import java.util.EnumSet;
import java.util.List;
import java.util.Set;

/**
 * Part damage for one family of vehicles, from their data: every profile is reachable by a shot at one of its boxes,
 * holds until its durability and breaks then, takes away what it says (ground and gun effects never below the floor,
 * a dragging side pulls toward itself), handling parts outlast guns, and a kit and a reload behave.
 */
public abstract class PartDamageFamilyTest implements FabricClientGameTest {
    private static final Set<Effect> FLOORED = EnumSet.of(Effect.SPEED, Effect.STEER, Effect.PULL, Effect.TRAVERSE, Effect.FIRE_RATE);
    private static final float FLOOR = 0.3F;

    protected abstract String family();

    protected abstract List<String> vehicles();

    @Override
    public void runTest(ClientGameTestContext context) {
        try (var world = context.worldBuilder().create()) {
            world.getServer().runCommand("gamemode survival @a");
            world.getServer().runOnServer(server -> {
                var level = server.overworld();
                var player = server.getPlayerList().getPlayers().getFirst();
                StringBuilder summary = new StringBuilder();
                int x = 0;
                for (String id : this.vehicles()) {
                    summary.append(' ').append(id).append('=').append(this.checkVehicle(level, player, id, x += 40));
                }
                LoggerFactory.getLogger("jeg-gametest").info("PART DAMAGE {} PASS{}", this.family(), summary);
            });
        }
    }

    private int checkVehicle(ServerLevel level, ServerPlayer player, String id, int x) {
        VehicleEntity vehicle = spawn(level, id, x);
        var parts = vehicle.vehicleData().defaults().obb().breakableParts();
        check(!parts.isEmpty(), id + ": no breakable parts");
        float weakestHandling = Float.MAX_VALUE;
        float strongestGun = 0F;
        for (var part : parts) {
            if (part.effect() == Effect.FIRE_RATE) strongestGun = Math.max(strongestGun, part.durability());
            else weakestHandling = Math.min(weakestHandling, part.durability());
            check(part.durability() < vehicle.maxVehicleHealth() * 0.6F, id + "/" + part.id() + ": outlasts most of the hull");
        }
        check(strongestGun <= weakestHandling, id + ": a gun part is tougher than a handling part");
        for (int slot = 0; slot < parts.size(); slot++) {
            var part = parts.get(slot);
            Vec3 point = at(vehicle, aimPoint(vehicle, id, slot));
            String name = id + "/" + part.id();
            boolean exactTrack = name.equals("yx100/track_left");
            if (exactTrack) check(part.durability() == 180F, name + ": expected 180 HP");
            float dealt = 0F;
            int hits = 0;
            while ((vehicle.brokenPartMask() & (1 << slot)) == 0) {
                check(++hits <= (exactTrack ? 60 : 12), name + ": never broke");
                float before = vehicle.vehicleHealth();
                hit(level, vehicle, point, exactTrack ? 3F : part.durability() * 0.3F, name);
                float drop = before - vehicle.vehicleHealth();
                if (exactTrack) {
                    check(drop == 3F, name + ": expected 3 HP per hit, got " + drop);
                    check(vehicle.damagedPartMask() == (hits >= 30 ? 1 << slot : 0), name + ": damage stage on hit " + hits);
                    check(vehicle.brokenPartMask() == (hits == 60 ? 1 << slot : 0), name + ": break stage on hit " + hits);
                }
                check(drop > 0F, name + ": hit did no hull damage");
                check(vehicle.brokenPartMask() == 0 || (vehicle.brokenPartMask() & ~(1 << slot)) == 0, name + ": hit broke another part");
                if ((vehicle.brokenPartMask() & (1 << slot)) == 0) {
                    check(dealt + drop < part.durability() + 0.01F, name + ": held past its durability");
                }
                dealt += drop;
                if (dealt >= part.durability() * 0.5F + 0.001F) {
                    check((vehicle.damagedPartMask() & (1 << slot)) != 0, name + ": HUD missing damage");
                }
                vehicle.repairWithTool(10000F, 0F);
            }
            check(dealt >= part.durability() - 0.01F, name + ": broke early at " + dealt);
            check(hits > 1, name + ": a single hit broke it");
            float expected = FLOORED.contains(part.effect()) ? Math.max(FLOOR, part.remaining()) : part.remaining();
            check(Math.abs(vehicle.partAuthority(part.effect()) - expected) < 1.0E-4F,
                    name + ": authority " + vehicle.partAuthority(part.effect()) + " not " + expected);
            if (part.effect() == Effect.FIRE_RATE) {
                int count = Math.max(1, vehicle.vehicleData().defaults().weapons().size());
                for (int i = 0; i < count; i++) {
                    boolean covered = "lavad".equals(id) ? i == ("launcher".equals(part.id()) ? 1 : 0) : part.coversSlot(i);
                    check(Math.abs(vehicle.partFireRate(i) - (covered ? expected : 1F)) < 1.0E-4F,
                            name + ": wrong cooldown factor for weapon slot " + i);
                }
            }
            if (part.effect() == Effect.PULL) {
                float pull = vehicle.partPull();
                float want = part.x() > 0 ? -(1F - part.remaining()) : part.x() < 0 ? 1F - part.remaining() : 0F;
                want = Math.max(-0.45F, Math.min(0.45F, want));
                check(Math.abs(pull - want) < 1.0E-4F, name + ": pull " + pull + " not " + want);
            }
            check(vehicle.repairWithTool(1F, 1F), name + ": tool did nothing");
            check(vehicle.repairWithTool(1F, 50F) && vehicle.brokenPartMask() == 0 && vehicle.damagedPartMask() == 0
                    && vehicle.partAuthority(part.effect()) == 1F && vehicle.partPull() == 0F, name + ": not repaired");
        }
        // Everything at once: the floors hold, both sides' pulls cancel, and a reload and a kit bring it all back.
        for (int slot = 0; slot < parts.size(); slot++) {
            Vec3 point = at(vehicle, aimPoint(vehicle, id, slot));
            for (int n = 0; n < 12 && (vehicle.brokenPartMask() & (1 << slot)) == 0; n++) {
                hit(level, vehicle, point, parts.get(slot).durability() * 0.3F, id);
                vehicle.repairWithTool(10000F, 0F);
            }
        }
        int all = (1 << parts.size()) - 1;
        check(vehicle.brokenPartMask() == all, id + ": not every part broke");
        for (Effect effect : FLOORED) {
            check(vehicle.partAuthority(effect) >= FLOOR - 1.0E-4F, id + ": " + effect + " under the floor");
        }
        check(Math.abs(vehicle.partPull()) <= 0.45F + 1.0E-4F, id + ": pull over its limit");
        var out = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, level.registryAccess());
        vehicle.saveWithoutId(out);
        VehicleEntity restored = spawn(level, id, x + 20);
        restored.load(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), out.buildResult()));
        check(restored.brokenPartMask() == all, id + ": broken parts lost on reload");
        var kits = new ItemStack(ModItems.REPAIR_KIT.get(), 2);
        player.setItemInHand(InteractionHand.MAIN_HAND, kits);
        restored.interact(player, InteractionHand.MAIN_HAND, Vec3.ZERO);
        check(kits.getCount() == 1 && restored.brokenPartMask() == 0 && restored.partPull() == 0F, id + ": kit");
        for (Effect effect : Effect.values()) {
            check(restored.partAuthority(effect) == 1F, id + ": " + effect + " not restored");
        }
        return parts.size();
    }

    /** A point in a box linked to the profile that a shot there resolves to (the first linked box containing it). */
    private static Vec3 aimPoint(VehicleEntity vehicle, String id, int slot) {
        var boxes = vehicle.vehicleData().defaults().obb().boxes();
        for (var box : boxes) {
            if (box.breakable() != slot) continue;
            // The centre first, then points toward its faces and corners (a barrel standing out of its mantlet).
            for (int i = 0; i < 27; i++) {
                int dx = i % 3, dy = i / 3 % 3, dz = i / 9;
                Vec3 point = new Vec3(box.x() + (dx == 2 ? -0.8 : dx * 0.8) * box.halfWidth(),
                        box.y() + (dy == 2 ? -0.8 : dy * 0.8) * box.halfHeight(),
                        box.z() + (dz == 2 ? -0.8 : dz * 0.8) * box.halfDepth());
                for (var other : boxes) {
                    if (other.breakable() >= 0 && contains(other, point)) {
                        if (other.breakable() == slot) return point;
                        break;
                    }
                }
            }
        }
        throw new AssertionError(id + "/" + vehicle.vehicleData().defaults().obb().breakableParts().get(slot).id()
                + ": every box is shadowed by another part");
    }

    private static boolean contains(OBBInfo.Box box, Vec3 p) {
        return Math.abs(p.x - box.x()) <= box.halfWidth() + 0.05001
                && Math.abs(p.y - box.y()) <= box.halfHeight() + 0.05001
                && Math.abs(p.z - box.z()) <= box.halfDepth() + 0.05001;
    }

    static void breakPart(ServerLevel level, VehicleEntity vehicle, String id, String name) {
        var parts = vehicle.vehicleData().defaults().obb().breakableParts();
        for (int slot = 0; slot < parts.size(); slot++) {
            var part = parts.get(slot);
            if (!part.id().equals(name)) continue;
            Vec3 point = at(vehicle, aimPoint(vehicle, id, slot));
            for (int i = 0; i < 12 && vehicle.brokenPartMask() == 0; i++) {
                hit(level, vehicle, point, part.durability() * 0.3F, name);
                vehicle.repairWithTool(10000F, 0F);
            }
            check(vehicle.brokenPartMask() == (1 << slot), id + ": expected only " + name + " broken");
            return;
        }
        throw new AssertionError(id + ": missing part " + name);
    }

    static VehicleEntity spawn(ServerLevel level, String id, int x) {
        var type = BuiltInRegistries.ENTITY_TYPE.getValue(Reference.id(id));
        if (!(type.create(level, EntitySpawnReason.COMMAND) instanceof VehicleEntity vehicle)) {
            throw new AssertionError(id + ": not a vehicle");
        }
        vehicle.snapTo(x, 120, 0, 0F, 0F);
        return vehicle;
    }

    private static Vec3 at(VehicleEntity vehicle, Vec3 local) {
        return vehicle.position().add(vehicle.vehiclePoseOffset(local.x, local.y, local.z, 1F));
    }

    private static void hit(ServerLevel level, VehicleEntity vehicle, Vec3 point, float amount, String name) {
        check(vehicle.hurtServer(level, new DamageSource(level.damageSources().generic().typeHolder(), point), amount),
                name + ": hit rejected at " + point);
    }

    private static void check(boolean passed, String message) {
        if (!passed) throw new AssertionError(message);
    }
}
