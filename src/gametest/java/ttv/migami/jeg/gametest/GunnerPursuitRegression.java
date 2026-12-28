package ttv.migami.jeg.gametest;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.navigation.GroundPathNavigation;
import net.minecraft.world.entity.ai.navigation.PathNavigation;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.PathNavigationRegion;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.level.pathfinder.PathFinder;
import net.minecraft.world.level.pathfinder.WalkNodeEvaluator;
import net.minecraft.world.phys.Vec3;
import ttv.migami.jeg.Config;
import ttv.migami.jeg.entity.ai.AIType;
import ttv.migami.jeg.entity.ai.GunAttackGoal;
import ttv.migami.jeg.init.ModDataComponents;
import ttv.migami.jeg.init.ModItems;

public final class GunnerPursuitRegression {
    private static final class Gunner extends Zombie {
        int searches;
        boolean exhausted;

        Gunner(ServerLevel level) {
            super(level);
            ItemStack gun = new ItemStack(ModItems.GUNS.values().iterator().next().get());
            gun.set(ModDataComponents.GUN_AMMO.get(), 10);
            setItemInHand(InteractionHand.MAIN_HAND, gun);
        }

        @Override
        protected PathNavigation createNavigation(Level level) {
            return new GroundPathNavigation(this, level) {
                @Override
                public Path createPath(Entity target, int reachRange) {
                    searches++;
                    return exhausted ? new Path(List.of(), target.blockPosition(), false) : null;
                }
            };
        }
    }

    /** Vanilla ground navigation. Counts real path searches, not requests answered with the route already being walked. */
    private static final class Walker extends Zombie {
        int searches;

        Walker(ServerLevel level, BlockPos pos) {
            super(level);
            ItemStack gun = new ItemStack(ModItems.GUNS.values().iterator().next().get());
            gun.set(ModDataComponents.GUN_AMMO.get(), 10);
            setItemInHand(InteractionHand.MAIN_HAND, gun);
            stand(pos);
        }

        void stand(BlockPos pos) {
            setPos(Vec3.atBottomCenterOf(pos));
            setOnGround(true);
        }

        @Override
        protected PathNavigation createNavigation(Level level) {
            return new GroundPathNavigation(this, level) {
                @Override
                protected PathFinder createPathFinder(int maxVisitedNodes) {
                    this.nodeEvaluator = new WalkNodeEvaluator();
                    return new PathFinder(this.nodeEvaluator, maxVisitedNodes) {
                        @Override
                        public Path findPath(PathNavigationRegion region, Mob mob, Set<BlockPos> targets, float maxLength,
                                             int reachRange, float visitedMultiplier) {
                            Walker.this.searches++;
                            return super.findPath(region, mob, targets, maxLength, reachRange, visitedMultiplier);
                        }
                    };
                }
            };
        }
    }

    // Goal ticks per stall check. Below the ten sighted ticks after which the goal starts to shoot.
    private static final int STALL_TICKS = 9;
    private static final int STALL_MAX_SEARCHES = 3;

    // Invoke on the server thread on a clear, flat disposable probe floor with default terrain permissions.
    public static void run(ServerLevel level, BlockPos origin) {
        Gunner mob = new Gunner(level);
        mob.setPos(Vec3.atBottomCenterOf(origin));
        Zombie target = new Zombie(level);
        target.setPos(Vec3.atBottomCenterOf(origin.east(12)));
        mob.setTarget(target);
        var goal = new GunAttackGoal<>(mob, 2, 1, AIType.RECKLESS, 1);
        BlockPos front = origin.east();
        BlockPos wall = origin.east(2);
        var floor = level.getBlockState(front.below());
        if (!level.isEmptyBlock(front) || !level.isEmptyBlock(wall) || !level.isEmptyBlock(wall.above())
                || floor.hasBlockEntity()) throw new AssertionError("Expected an empty probe lane");
        try {
            goal.tick();
            goal.tick();
            check(mob.searches == 1, "duplicate failed search");
            target.setPos(Vec3.atBottomCenterOf(origin.east(13)));
            goal.tick();
            check(mob.searches == 2, "target movement did not invalidate failure");
            mob.exhausted = true;
            Zombie replacement = new Zombie(level);
            replacement.setPos(target.position());
            mob.setTarget(replacement);
            goal.tick();
            goal.tick();
            check(mob.searches == 3, "replacement target or exhausted route retry");
            mob.getNavigation().stop();
            goal.tick();
            check(mob.searches == 4, "path removal did not invalidate failure");
            level.setBlockAndUpdate(front, Blocks.BEDROCK.defaultBlockState());
            goal.tick();
            check(mob.searches == 5, "front block change did not invalidate failure");
            level.setBlockAndUpdate(front, Blocks.AIR.defaultBlockState());
            level.setBlockAndUpdate(wall, Blocks.OBSIDIAN.defaultBlockState());
            level.setBlockAndUpdate(wall.above(), Blocks.OBSIDIAN.defaultBlockState());
            goal.tick();
            check(level.getBlockState(front) == Config.gunnerTerrainSupportBlockState(), "missing forward step");
            level.setBlockAndUpdate(front, Blocks.AIR.defaultBlockState());
            for (int i = 1; i < 8; i++) {
                goal.tick();
                check(level.isEmptyBlock(front), "step cooldown ended early");
            }
            goal.tick();
            check(level.getBlockState(front) == Config.gunnerTerrainSupportBlockState(), "step cooldown did not expire");
            goal.stop();
            level.setBlockAndUpdate(front, Blocks.AIR.defaultBlockState());
            level.setBlockAndUpdate(front.below(), Blocks.AIR.defaultBlockState());
            level.setBlockAndUpdate(wall.above(), Blocks.AIR.defaultBlockState());
            goal.start();
            goal.tick();
            check(level.getBlockState(front.below()) == Config.gunnerTerrainSupportBlockState(), "missing short bridge");
            check(level.getBlockState(wall).is(Blocks.OBSIDIAN), "wall was replaced");
        } finally {
            goal.stop();
            level.setBlockAndUpdate(front.below(), floor);
            level.setBlockAndUpdate(front, Blocks.AIR.defaultBlockState());
            level.setBlockAndUpdate(wall, Blocks.AIR.defaultBlockState());
            level.setBlockAndUpdate(wall.above(), Blocks.AIR.defaultBlockState());
        }
        routes(level, origin);
    }

    /**
     * Real routes on the same lane. Game time stands still, so no retry deadline can pass here.
     * Mob griefing is off, so the goal cannot edit terrain and invalidate its own result.
     */
    private static void routes(ServerLevel level, BlockPos origin) {
        Map<BlockPos, BlockState> before = new LinkedHashMap<>();
        for (BlockPos pos : BlockPos.betweenClosed(origin.offset(-1, 0, -1), origin.offset(13, 3, 1))) {
            if (!level.isEmptyBlock(pos)) throw new AssertionError("Expected an empty probe lane at " + pos.toShortString());
            before.put(pos.immutable(), level.getBlockState(pos));
        }
        boolean griefing = level.getGameRules().get(GameRules.MOB_GRIEFING);
        level.getGameRules().set(GameRules.MOB_GRIEFING, false, level.getServer());
        try {
            closeTarget(level, origin);
            BlockPos foot = partialRoute(level, origin);
            stalledAtRouteEnd(level, origin, foot);
            before.forEach(level::setBlockAndUpdate);
            stalledInCell(level, origin);
            turnInsideBlock(level, origin);
            before.forEach(level::setBlockAndUpdate);
            unchangedFailure(level, origin);
            landInsideBlock(level, origin);
        } finally {
            before.forEach(level::setBlockAndUpdate);
            level.getGameRules().set(GameRules.MOB_GRIEFING, griefing, level.getServer());
        }
    }

    /** A short route that does reach the target must never be held back. */
    private static void closeTarget(ServerLevel level, BlockPos origin) {
        Walker mob = new Walker(level, origin);
        var goal = pursue(mob, target(level, origin.east(2)));
        for (int i = 1; i <= 4; i++) {
            tick(mob, goal);
            Path path = mob.getNavigation().getPath();
            check(mob.searches == i && path != null && !path.isDone() && path.canReach() && path.getNodeCount() == 2,
                    "close reachable target not pursued at once, " + describe(mob));
            mob.getNavigation().stop();
        }
        goal.stop();
    }

    /** The target stands on a pillar: the route cannot reach it, but leads to its foot. Returns where it ends. */
    private static BlockPos partialRoute(ServerLevel level, BlockPos origin) {
        for (int y = 0; y < 3; y++) level.setBlockAndUpdate(origin.east(12).above(y), Blocks.BEDROCK.defaultBlockState());
        Walker mob = new Walker(level, origin);
        var goal = pursue(mob, target(level, origin.east(12).above(3)));
        tick(mob, goal);
        checkPartial(mob, 1, 8, "partial route not started");
        // Another controller drops the unfinished route, first where it began, then after real progress.
        mob.getNavigation().stop();
        tick(mob, goal);
        checkPartial(mob, 2, 8, "dropped partial route not resumed");
        mob.getNavigation().stop();
        mob.stand(origin.east(4));
        tick(mob, goal);
        checkPartial(mob, 3, 4, "partial route not resumed after progress");
        Path path = mob.getNavigation().getPath();
        for (int i = 0; i < path.getNodeCount(); i++) {
            mob.stand(path.getNodePos(i));
            mob.getNavigation().tick();
            check(path.getNextNodeIndex() == i + 1, "walker did not advance along its route");
            if (i % 3 == 0 && !path.isDone()) {
                tick(mob, goal);
                check(mob.searches == 3 && mob.getNavigation().getPath() == path, "advancing partial route was replaced");
            }
        }
        check(path.isDone(), "partial route not finished");
        goal.stop();
        return path.getEndNode().asBlockPos();
    }

    private static void checkPartial(Walker mob, int searches, int minNodes, String message) {
        Path path = mob.getNavigation().getPath();
        check(mob.searches == searches && path != null && !path.isDone() && !path.canReach()
                && path.getNodeCount() >= minNodes, message + ", " + describe(mob));
    }

    /** The useful part of the route is used up: from its end the same request leads nowhere. */
    private static void stalledAtRouteEnd(ServerLevel level, BlockPos origin, BlockPos foot) {
        Walker mob = new Walker(level, foot);
        var goal = pursue(mob, target(level, origin.east(12).above(3)));
        checkStall(mob, goal, "at the end of a partial route");
        goal.stop();
    }

    private static void stalledInCell(ServerLevel level, BlockPos origin) {
        for (BlockPos pos : BlockPos.betweenClosed(origin.offset(-1, 0, -1), origin.offset(1, 2, 1))) {
            if (pos.getX() != origin.getX() || pos.getZ() != origin.getZ() || pos.getY() == origin.getY() + 2) {
                level.setBlockAndUpdate(pos, Blocks.BEDROCK.defaultBlockState());
            }
        }
        Walker mob = new Walker(level, origin);
        Zombie target = target(level, origin.east(12));
        var goal = pursue(mob, target);
        checkStall(mob, goal, "in a closed cell");

        int searches = mob.searches;
        target.setPos(Vec3.atBottomCenterOf(origin.east(13)));
        tick(mob, goal);
        check(mob.searches == searches + 1, "target movement did not end the stall");
        mob.getNavigation().tick();
        mob.getNavigation().stop();

        searches = mob.searches;
        level.setBlockAndUpdate(origin.east(), Blocks.AIR.defaultBlockState());
        level.setBlockAndUpdate(origin.east().above(), Blocks.AIR.defaultBlockState());
        tick(mob, goal);
        Path path = mob.getNavigation().getPath();
        check(mob.searches == searches + 1 && path != null && !path.isDone() && path.canReach() && path.getNodeCount() > 8,
                "opened obstacle did not end the stall, " + describe(mob));
        goal.stop();
    }

    /**
     * The cell is closed again. The target crosses the diagonal inside its block, so the way forward turns from east
     * to south while both block positions and the old front stay the same. The south side is open for that tick only.
     */
    private static void turnInsideBlock(ServerLevel level, BlockPos origin) {
        BlockPos east = origin.east();
        BlockPos south = origin.south();
        level.setBlockAndUpdate(east, Blocks.BEDROCK.defaultBlockState());
        level.setBlockAndUpdate(east.above(), Blocks.BEDROCK.defaultBlockState());
        Walker mob = new Walker(level, origin);
        BlockPos targetBlock = origin.offset(8, 0, 8);
        Zombie target = target(level, targetBlock);
        target.setPos(offset(origin, 8.75D, 8.5D));
        var goal = pursue(mob, target);
        checkStall(mob, goal, "before a turn inside the target block");
        int searches = mob.searches;

        // Control: movement inside the block that keeps the front must not end the stall.
        for (double x : new double[] {8.625D, 8.75D}) {
            target.setPos(offset(origin, x, 8.5D));
            tick(mob, goal);
            check(target.blockPosition().equals(targetBlock) && mob.blockPosition().equals(origin),
                    "stable front control changed a block position");
            check(mob.searches == searches, "movement with a stable front ended the stall, " + describe(mob));
        }

        BlockState eastFloor = level.getBlockState(east.below());
        target.setPos(offset(origin, 8.25D, 8.5D));
        level.setBlockAndUpdate(south, Blocks.AIR.defaultBlockState());
        level.setBlockAndUpdate(south.above(), Blocks.AIR.defaultBlockState());
        tick(mob, goal);
        level.setBlockAndUpdate(south, Blocks.BEDROCK.defaultBlockState());
        level.setBlockAndUpdate(south.above(), Blocks.BEDROCK.defaultBlockState());
        check(target.blockPosition().equals(targetBlock) && mob.blockPosition().equals(origin)
                && level.getBlockState(east.below()) == eastFloor && level.getBlockState(east).is(Blocks.BEDROCK)
                && level.getBlockState(east.above()).is(Blocks.BEDROCK), "diagonal turn changed a block position or the old front");
        check(mob.searches == searches + 1, "diagonal turn inside the target block did not end the stall, " + describe(mob));
        Path path = mob.getNavigation().getPath();
        check(path != null && !path.isDone() && path.getNodeCount() > 1 && path.getNodePos(1).equals(south),
                "transient opening after a diagonal turn was not used, " + describe(mob));
        goal.stop();
    }

    /**
     * A failure is held while nothing changes: on the ground, where it was a real search, and off the ground, where the
     * mob still cannot search. The mock counts every request, also those vanilla would refuse.
     */
    private static void unchangedFailure(ServerLevel level, BlockPos origin) {
        for (boolean grounded : new boolean[] {true, false}) {
            for (boolean exhausted : new boolean[] {false, true}) {
                Gunner mob = new Gunner(level);
                mob.setPos(Vec3.atBottomCenterOf(origin));
                mob.setOnGround(grounded);
                mob.exhausted = exhausted;
                mob.setTarget(target(level, origin.east(12)));
                var goal = new GunAttackGoal<>(mob, 2, 1, AIType.RECKLESS, 1);
                for (int i = 0; i < 3; i++) {
                    goal.tick();
                    check(mob.searches == 1 && mob.onGround() == grounded, "unchanged failure not held, grounded " + grounded
                            + ", exhausted " + exhausted + ", requests " + mob.searches);
                }
                goal.stop();
            }
        }
    }

    /**
     * Ground navigation refuses an airborne mob without searching. That says nothing about the route, so the first
     * goal tick after landing must search, even though both block positions, the front and the game time are the same.
     */
    private static void landInsideBlock(ServerLevel level, BlockPos origin) {
        Walker mob = new Walker(level, origin);
        BlockPos targetBlock = origin.east(12);
        Zombie target = target(level, targetBlock);
        var goal = pursue(mob, target);
        long time = level.getGameTime();
        mob.setPos(mob.position().add(0.0D, 0.4D, 0.0D));
        mob.setOnGround(false);
        check(!mob.onGround() && !mob.isInLiquid() && !mob.isPassenger() && mob.blockPosition().equals(origin),
                "expected an airborne walker inside its block");
        tick(mob, goal);
        check(mob.searches == 0 && mob.getNavigation().getPath() == null,
                "airborne request was not refused without a search, " + describe(mob));

        mob.stand(origin);
        check(mob.onGround() && mob.blockPosition().equals(origin) && target.blockPosition().equals(targetBlock)
                && level.getGameTime() == time, "landing changed more than ground contact");
        tick(mob, goal);
        Path path = mob.getNavigation().getPath();
        check(mob.searches == 1 && path != null && !path.isDone() && path.canReach() && path.getNodeCount() > 8,
                "first grounded tick after an airborne refusal did not start a route, " + describe(mob));
        tick(mob, goal);
        check(mob.searches == 1 && mob.getNavigation().getPath() == path, "route started after landing was replaced, "
                + describe(mob));
        goal.stop();
    }

    private static Vec3 offset(BlockPos origin, double x, double z) {
        return new Vec3(origin.getX() + x, origin.getY(), origin.getZ() + z);
    }

    /**
     * Navigation accepts a route that ends where the mob stands, finishes it on its next tick, and another controller
     * then clears it, as vanilla MoveToTargetSink.stop does for piglins. The next goal tick must not search every time.
     */
    private static void checkStall(Walker mob, GunAttackGoal<?> goal, String where) {
        for (int i = 0; i < STALL_TICKS; i++) {
            tick(mob, goal);
            Path path = mob.getNavigation().getPath();
            if (i == 0) {
                check(mob.searches == 1 && path != null && !path.isDone() && !path.canReach() && path.getNodeCount() == 1
                        && path.getEndNode().asBlockPos().equals(mob.blockPosition()), "expected a stalled route " + where
                        + ", " + describe(mob));
            }
            mob.getNavigation().tick();
            check(mob.getNavigation().isDone(), "stalled route " + where + " did not finish");
            mob.getNavigation().stop();
        }
        check(mob.searches <= STALL_MAX_SEARCHES, "stalled " + where + ": " + mob.searches + " searches in " + STALL_TICKS
                + " goal ticks, at most " + STALL_MAX_SEARCHES + " expected");
    }

    private static Zombie target(ServerLevel level, BlockPos pos) {
        Zombie target = new Zombie(level);
        target.setPos(Vec3.atBottomCenterOf(pos));
        return target;
    }

    private static GunAttackGoal<Walker> pursue(Walker mob, Zombie target) {
        mob.setTarget(target);
        return new GunAttackGoal<>(mob, 2, 1, AIType.RECKLESS, 1);
    }

    private static void tick(Walker mob, GunAttackGoal<?> goal) {
        mob.getSensing().tick();
        goal.tick();
    }

    private static String describe(Walker mob) {
        Path path = mob.getNavigation().getPath();
        return "searches " + mob.searches + " path " + (path == null ? "none" : path.getNodeCount() + " nodes, next "
                + path.getNextNodeIndex() + ", reaches " + path.canReach());
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
