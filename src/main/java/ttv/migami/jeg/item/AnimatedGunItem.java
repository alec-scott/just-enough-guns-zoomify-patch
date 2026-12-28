package ttv.migami.jeg.item;

import java.util.function.Consumer;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.core.registries.BuiltInRegistries;
import com.geckolib.animatable.GeoItem;
import com.geckolib.animatable.client.GeoRenderProvider;
import com.geckolib.animatable.instance.AnimatableInstanceCache;
import com.geckolib.animatable.manager.AnimatableManager;
import com.geckolib.renderer.GeoItemRenderer;
import com.geckolib.animation.AnimationController;
import com.geckolib.animation.state.AnimationTest;
import com.geckolib.animation.state.KeyFrameEvent;
import com.geckolib.animation.object.PlayState;
import com.geckolib.animation.object.LoopType;
import com.geckolib.animation.RawAnimation;
import com.geckolib.cache.animation.keyframeevent.SoundKeyframeData;
import com.geckolib.constant.DataTickets;
import com.geckolib.util.GeckoLibUtil;
import ttv.migami.jeg.Reference;
import ttv.migami.jeg.gun.GunStats;
import ttv.migami.jeg.init.ModDataComponents;
import ttv.migami.jeg.init.ModSounds;
import ttv.migami.jeg.item.attachment.AttachmentType;
import ttv.migami.jeg.item.attachment.GunAttachments;

public final class AnimatedGunItem extends GunItem implements GeoItem {
    /**
     * Always holds the idle pose underneath everything else. Whenever another controller is between animations it has no
     * pose for that frame, and without this layer the bones fell back to the model's bind pose: the arms flashed huge in the
     * middle of the screen on every weapon swap.
     */
    public static final String BASE_CONTROLLER = "base_pose";
    public static final String CONTROLLER = "controller";
    /**
     * Shots play on their own controller, layered over the main one. Switching a controller to a new animation leaves
     * it without a pose for that frame; on the main controller that drew the model's bind pose and threw the arms into
     * the middle of the screen on every burst. On this layer an empty frame just shows the main controller's idle pose.
     */
    public static final String SHOOT_CONTROLLER = "shoot_controller";
    public static final String ANIM_SHOOT = "shoot";
    public static final String ANIM_RELOAD = "reload";
    public static final String ANIM_RELOAD_START = "reload_start";
    public static final String ANIM_RELOAD_LOOP = "reload_loop";
    public static final String ANIM_RELOAD_STOP = "reload_stop";
    public static final String ANIM_RELOAD_ALT = "reload_alt";
    public static final String ANIM_AIM_SHOOT = "aim_shoot";
    public static final String ANIM_SPRINT = "sprint";
    public static final String ANIM_DRAW = "draw";
    public static final String ANIM_MELEE = "melee";
    public static final String ANIM_BAYONET = "bayonet";
    public static final String ANIM_INSPECT = "inspect";

    private static final RawAnimation IDLE = RawAnimation.begin().thenLoop("idle");
    private static final RawAnimation SHOOT = RawAnimation.begin().then(ANIM_SHOOT, LoopType.PLAY_ONCE).thenLoop("idle");
    private static final RawAnimation SHOT_ONLY = RawAnimation.begin().then(ANIM_SHOOT, LoopType.PLAY_ONCE);
    private static final RawAnimation AIM_SHOT_ONLY = RawAnimation.begin().then(ANIM_AIM_SHOOT, LoopType.PLAY_ONCE);
    private static final RawAnimation AIM_SHOOT = RawAnimation.begin().then(ANIM_AIM_SHOOT, LoopType.PLAY_ONCE).thenLoop("idle");
    private static final RawAnimation DRAW = RawAnimation.begin().then(ANIM_DRAW, LoopType.PLAY_ONCE).thenLoop("idle");
    private static final RawAnimation RELOAD = RawAnimation.begin().then(ANIM_RELOAD, LoopType.PLAY_ONCE).thenLoop("idle");
    private static final RawAnimation RELOAD_ALT = RawAnimation.begin().then(ANIM_RELOAD_ALT, LoopType.PLAY_ONCE).thenLoop("idle");
    private static final RawAnimation RELOAD_START = RawAnimation.begin().then(ANIM_RELOAD_START, LoopType.PLAY_ONCE).thenLoop(ANIM_RELOAD_LOOP);
    private static final RawAnimation RELOAD_LOOP = RawAnimation.begin().thenLoop(ANIM_RELOAD_LOOP);
    private static final RawAnimation RELOAD_STOP = RawAnimation.begin().then(ANIM_RELOAD_STOP, LoopType.PLAY_ONCE).thenLoop("idle");
    private static final RawAnimation SPRINT = RawAnimation.begin().then(ANIM_SPRINT, LoopType.HOLD_ON_LAST_FRAME);
    private static final RawAnimation MELEE = RawAnimation.begin().then(ANIM_MELEE, LoopType.PLAY_ONCE).thenLoop("idle");
    private static final RawAnimation BAYONET = RawAnimation.begin().then(ANIM_BAYONET, LoopType.PLAY_ONCE).thenLoop("idle");
    private static final RawAnimation INSPECT = RawAnimation.begin().then(ANIM_INSPECT, LoopType.PLAY_ONCE).thenLoop("idle");
    private static final long CLIENT_SHOOT_TRIGGER_WINDOW_NANOS = 250_000_000L;
    private static final long CLIENT_MELEE_RELOAD_SYNC_NANOS = 500_000_000L;
    private static final long CLIENT_DRAW_VISUAL_NANOS = 3_000_000_000L;
    private static final Identifier GUN_RUSTLE_SOUND = Reference.id("item.gun_rustle");
    private static final Identifier GUN_SCREW_SOUND = Reference.id("item.gun_screw");

    private static final int RELOAD_STAGE_NONE = 0;
    private static final int RELOAD_STAGE_START = 1;
    private static final int RELOAD_STAGE_LOOP = 2;
    private static final int RELOAD_STAGE_STOP = 3;

    private final AnimatableInstanceCache cache = GeckoLibUtil.createInstanceCache(this);
    private static GunClientAccess clientAccess = GunClientAccess.NONE;
    private static ItemStack clientShootStack = ItemStack.EMPTY;
    private static boolean clientShootAiming;
    private static long clientShootTriggerDeadlineNanos;
    private static ItemStack clientMeleeStack = ItemStack.EMPTY;
    private static boolean clientMeleeBayonet;
    private static long clientMeleeTriggerDeadlineNanos;
    private static long clientMeleeReloadSyncDeadlineNanos;
    private static ItemStack clientInspectStack = ItemStack.EMPTY;
    private static long clientInspectTriggerDeadlineNanos;
    private static ItemStack clientDrawTriggerStack = ItemStack.EMPTY;
    private static long clientDrawTriggerDeadlineNanos;
    private static ItemStack clientDrawStack = ItemStack.EMPTY;
    private static long clientDrawAnimationDeadlineNanos;
    private static ItemStack clientDrawResetStack = ItemStack.EMPTY;
    private static long clientDrawResetDeadlineNanos;
    private static boolean clientDrawFinished;
    private static final int STATE_BLEND_TICKS = 6;
    private static final long SHOT_NO_BLEND_WINDOW_NANOS = 400_000_000L;
    private static long clientLastShotNanos;
    private static String lastFirstPersonGunId = "";

    public AnimatedGunItem(Properties properties, GunStats stats) {
        super(properties, stats);
        GeoItem.registerSyncedAnimatable(this);
    }

    @Override
    public void registerControllers(AnimatableManager.ControllerRegistrar controllers) {
        controllers.add(new AnimationController<>(BASE_CONTROLLER, 0, this::basePosePredicate));
        controllers.add(new AnimationController<>(
                CONTROLLER,
                0,
                this::animationPredicate
        ).setSoundKeyframeHandler(this::soundListener)
                .receiveTriggeredAnimations()
                .triggerableAnim(ANIM_SHOOT, SHOOT)
                .triggerableAnim(ANIM_AIM_SHOOT, AIM_SHOOT)
                .triggerableAnim(ANIM_DRAW, DRAW)
                .triggerableAnim(ANIM_RELOAD, RELOAD)
                .triggerableAnim(ANIM_RELOAD_ALT, RELOAD_ALT)
                .triggerableAnim(ANIM_RELOAD_START, RELOAD_START)
                .triggerableAnim(ANIM_RELOAD_LOOP, RELOAD_LOOP)
                .triggerableAnim(ANIM_RELOAD_STOP, RELOAD_STOP)
                .triggerableAnim(ANIM_SPRINT, SPRINT)
                .triggerableAnim(ANIM_MELEE, MELEE)
                .triggerableAnim(ANIM_BAYONET, BAYONET)
                .triggerableAnim(ANIM_INSPECT, INSPECT));
        controllers.add(new AnimationController<>(SHOOT_CONTROLLER, 0, this::shootPredicate));
    }

    private PlayState basePosePredicate(AnimationTest<AnimatedGunItem> test) {
        return isNonFirstPersonPerspective(test) ? PlayState.STOP : test.setAndContinue(IDLE);
    }

    private PlayState shootPredicate(AnimationTest<AnimatedGunItem> test) {
        if (isNonFirstPersonPerspective(test)) {
            return PlayState.STOP;
        }
        ItemStack stack = animationStateStack(test, clientAccess.renderedStack(test));
        PlayState shot = startPendingClientShoot(test, stack);
        if (shot != null) {
            return shot;
        }
        return shouldContinueShootAnimation(test.controller()) ? PlayState.CONTINUE : PlayState.STOP;
    }

    private PlayState animationPredicate(AnimationTest<AnimatedGunItem> test) {
        PlayState state = this.chooseAnimation(test);
        // A blend needs a pose to blend from. Straight after a reset there is none, and GeckoLib would blend in from the
        // model's bind pose instead: the hands swept in from the middle of the screen every time a gun was drawn.
        if (test.controller().getCurrentTimelineTime() <= 0.0D) {
            test.controller().setTransitionTicks(0);
        }
        return state;
    }

    private PlayState chooseAnimation(AnimationTest<AnimatedGunItem> test) {
        if (isNonFirstPersonPerspective(test)) {
            return PlayState.STOP;
        }
        // Blend between idle, reload, sprint and inspect instead of snapping. Not while firing: each shot animation
        // blending back toward idle between rounds kept the hands drifting mid-pose during automatic fire.
        boolean firing = isRecentlyShot();
        test.controller().setTransitionTicks(firing ? 0 : STATE_BLEND_TICKS);
        ItemStack renderStack = clientAccess.renderedStack(test);
        ItemStack stack = animationStateStack(test, renderStack);
        clearStaleRenderReloadVisualState(renderStack, stack);
        resetControllerOnGunChange(test.controller(), stack);

        RawAnimation drawAnimation = drawAnimationFor(stack);
        if (drawAnimation != null && resetDrawAnimationIfRequested(test.controller(), stack)) {
            return test.setAndContinue(drawAnimation);
        }
        if (shouldContinueDrawAnimation(test.controller(), stack)) {
            return PlayState.CONTINUE;
        }
        RawAnimation pendingDrawAnimation = pendingClientDrawAnimationFor(test, stack);
        if (pendingDrawAnimation != null) {
            return test.setAndContinue(pendingDrawAnimation);
        }
        drawAnimation = drawAnimationFor(stack);
        if (drawAnimation != null) {
            return test.setAndContinue(drawAnimation);
        }

        // The server keeps sending the reload this melee cancelled until it hears of it; that must not replace the swing.
        if (System.nanoTime() < clientMeleeReloadSyncDeadlineNanos) {
            if (triggerPendingClientMelee(test, stack) || shouldContinueMeleeAnimation(test.controller())) {
                return PlayState.CONTINUE;
            }
        }

        clearInterruptedReloadAnimation(test.controller(), stack);

        if (shouldContinueReloadAnimation(test.controller(), stack)) {
            return PlayState.CONTINUE;
        }

        RawAnimation reloadAnimation = reloadAnimationFor(stack);
        if (reloadAnimation != null) {
            return test.setAndContinue(reloadAnimation);
        }

        if (shouldBayonetSprintInterruptInspect(test, stack)) {
            clearPendingClientInspect();
            test.controller().reset();
            return test.setAndContinue(IDLE);
        }

        if (triggerPendingClientInspect(test, stack)) {
            return PlayState.CONTINUE;
        }
        if (!isPlayingStage(test.controller(), ANIM_INSPECT) && triggerPendingClientMelee(test, stack)) {
            return PlayState.CONTINUE;
        }
        if (shouldContinueInspectAnimation(test.controller())) {
            return PlayState.CONTINUE;
        }

        if (shouldContinueMeleeAnimation(test.controller())) {
            return PlayState.CONTINUE;
        }

        if (finishTriggeredAnimation(test.controller(), ANIM_SHOOT, ANIM_AIM_SHOOT, ANIM_INSPECT, ANIM_MELEE, ANIM_BAYONET)) {
            return test.setAndContinue(IDLE);
        }

        if (test.controller().isPlayingTriggeredAnimation()) {
            return PlayState.CONTINUE;
        }

        // Sprinting needs no animation: the low carry is eased in and out in the hand transform for every gun, whereas the
        // authored sprint animations carried the gun right off the screen and snapped back when the sprint ended.
        return test.setAndContinue(IDLE);
    }

    private static RawAnimation reloadAnimationFor(ItemStack stack) {
        if (stack.isEmpty()) {
            return null;
        }

        int remainingTicks = stack.getOrDefault(ModDataComponents.GUN_RELOAD_TICKS_REMAINING.get(), 0);
        if (remainingTicks <= 0) {
            return null;
        }
        int stage = stack.getOrDefault(ModDataComponents.GUN_RELOAD_STAGE.get(), RELOAD_STAGE_NONE);
        return switch (stage) {
            case RELOAD_STAGE_START -> RELOAD_START;
            case RELOAD_STAGE_LOOP -> RELOAD_LOOP;
            case RELOAD_STAGE_STOP -> RELOAD_STOP;
            default -> RELOAD;
        };
    }

    private static RawAnimation drawAnimationFor(ItemStack stack) {
        if (stack.isEmpty()) {
            return null;
        }
        if (hasRecentDrawAnimation(stack)) {
            return DRAW;
        }
        if (stack.getOrDefault(ModDataComponents.GUN_DRAW_TICKS_REMAINING.get(), 0) <= 0) {
            clientDrawFinished = false;
            return null;
        }
        // The draw lock can outlast the animation by a tick or two; do not start the animation over for those.
        if (clientDrawFinished) {
            return null;
        }
        rememberDrawAnimation(stack);
        return DRAW;
    }

    private static void resetControllerOnGunChange(AnimationController<AnimatedGunItem> controller, ItemStack stack) {
        if (stack.isEmpty() || !(stack.getItem() instanceof AnimatedGunItem gun)) {
            lastFirstPersonGunId = "";
            return;
        }
        String currentId = gun.getStats().id().toString();
        if (!lastFirstPersonGunId.isEmpty() && !currentId.equals(lastFirstPersonGunId)) {
            controller.stopTriggeredAnimation();
            controller.reset();
        }
        lastFirstPersonGunId = currentId;
    }

    private static ItemStack animationStateStack(AnimationTest<AnimatedGunItem> test, ItemStack renderStack) {
        ItemStack liveStack = matchingLiveHeldStack(test, renderStack);
        if (!liveStack.isEmpty()) {
            return liveStack;
        }
        if (!renderStack.isEmpty()) {
            return renderStack;
        }
        return resolveRenderStack(test);
    }

    private static void clearStaleRenderReloadVisualState(ItemStack renderStack, ItemStack liveStack) {
        if (renderStack.isEmpty() || liveStack.isEmpty() || renderStack == liveStack) {
            return;
        }
        if (liveStack.getOrDefault(ModDataComponents.GUN_RELOAD_TICKS_REMAINING.get(), 0) <= 0
                && renderStack.getOrDefault(ModDataComponents.GUN_RELOAD_TICKS_REMAINING.get(), 0) > 0) {
            clearReloadVisualState(renderStack);
        }
    }

    private static ItemStack matchingLiveHeldStack(AnimationTest<AnimatedGunItem> test, ItemStack renderStack) {
        Player player = clientAccess.player();
        if (player == null) {
            return ItemStack.EMPTY;
        }

        ItemStack perspectiveStack = heldStackForPerspective(player, test.getData(DataTickets.ITEM_RENDER_PERSPECTIVE));
        if (matchesHeldStack(renderStack, perspectiveStack) || isStaleRenderCopyOf(renderStack, perspectiveStack)) {
            return perspectiveStack;
        }

        ItemStack mainHand = player.getMainHandItem();
        if (matchesHeldStack(renderStack, mainHand) || isStaleRenderCopyOf(renderStack, mainHand)) {
            return mainHand;
        }

        ItemStack offHand = player.getOffhandItem();
        if (matchesHeldStack(renderStack, offHand) || isStaleRenderCopyOf(renderStack, offHand)) {
            return offHand;
        }

        return ItemStack.EMPTY;
    }

    private static boolean isStaleRenderCopyOf(ItemStack renderStack, ItemStack heldStack) {
        if (renderStack.isEmpty() || heldStack.isEmpty()) {
            return false;
        }
        return ItemStack.isSameItem(renderStack, heldStack)
                && renderStack.getOrDefault(ModDataComponents.GUN_RELOAD_TICKS_REMAINING.get(), 0) > 0
                && heldStack.getOrDefault(ModDataComponents.GUN_RELOAD_TICKS_REMAINING.get(), 0) <= 0;
    }

    private static ItemStack heldStackForPerspective(Player player, ItemDisplayContext perspective) {
        if (perspective == ItemDisplayContext.FIRST_PERSON_RIGHT_HAND) {
            return player.getMainArm() == HumanoidArm.RIGHT ? player.getMainHandItem() : player.getOffhandItem();
        }
        if (perspective == ItemDisplayContext.FIRST_PERSON_LEFT_HAND) {
            return player.getMainArm() == HumanoidArm.LEFT ? player.getMainHandItem() : player.getOffhandItem();
        }
        return ItemStack.EMPTY;
    }

    private static boolean shouldContinueReloadAnimation(AnimationController<AnimatedGunItem> controller, ItemStack stack) {
        RawAnimation current = controller.getCurrentRawAnimation();
        if (!isReloadAnimation(current) || stack.isEmpty()) {
            return false;
        }

        int remainingTicks = stack.getOrDefault(ModDataComponents.GUN_RELOAD_TICKS_REMAINING.get(), 0);
        if (remainingTicks <= 0) {
            controller.reset();
            return false;
        }

        int stage = stack.getOrDefault(ModDataComponents.GUN_RELOAD_STAGE.get(), RELOAD_STAGE_NONE);
        return switch (stage) {
            case RELOAD_STAGE_START -> hasAnimation(current, ANIM_RELOAD_START);
            case RELOAD_STAGE_LOOP -> hasAnimation(current, ANIM_RELOAD_LOOP);
            case RELOAD_STAGE_STOP -> hasAnimation(current, ANIM_RELOAD_STOP);
            default -> hasAnimation(current, ANIM_RELOAD);
        };
    }

    private static void clearInterruptedReloadAnimation(AnimationController<AnimatedGunItem> controller, ItemStack stack) {
        if (!isReloadAnimation(controller.getCurrentRawAnimation())) {
            return;
        }
        if (!stack.isEmpty()
                && stack.getOrDefault(ModDataComponents.GUN_RELOAD_TICKS_REMAINING.get(), 0) > 0) {
            return;
        }
        controller.reset();
    }

    private static boolean finishTriggeredAnimation(AnimationController<AnimatedGunItem> controller, String... names) {
        boolean triggered = false;
        for (String name : names) {
            triggered |= controller.isTriggeredAnimation(name);
        }
        if (!triggered) {
            return false;
        }

        var point = controller.getCurrentAnimationPoint();
        if (point == null || point.animation() == null || !"idle".equals(point.animation().name())) {
            return false;
        }

        controller.stopTriggeredAnimation();
        return true;
    }

    private static boolean isRecentlyShot() {
        return System.nanoTime() - clientLastShotNanos < SHOT_NO_BLEND_WINDOW_NANOS;
    }

    /**
     * Starts the shot animation on the shot layer for a round the client just fired, or null when there is none.
     * A round fired while the last one's shot is still playing rewinds it instead of starting it again.
     */
    private static PlayState startPendingClientShoot(AnimationTest<AnimatedGunItem> test, ItemStack renderStack) {
        if (clientShootStack.isEmpty()) {
            return null;
        }
        if (System.nanoTime() > clientShootTriggerDeadlineNanos) {
            clearPendingClientShoot();
            return null;
        }
        if (!matchesHeldStack(renderStack, clientShootStack)) {
            return null;
        }
        if (shouldDiscardReleasedAutomaticShot(renderStack)) {
            clearPendingClientShoot();
            return null;
        }

        String name = clientShootAiming ? ANIM_AIM_SHOOT : ANIM_SHOOT;
        RawAnimation animation = clientShootAiming ? AIM_SHOT_ONLY : SHOT_ONLY;
        clearPendingClientShoot();
        test.controller().setTransitionTicks(0);
        if (isPlayingStage(test.controller(), name)) {
            test.controller().setAnimationTime(0.0D);
            return PlayState.CONTINUE;
        }
        return test.setAndContinue(animation);
    }

    /** True while the controller is still inside this animation itself (not yet the idle loop that follows it). */
    private static boolean isPlayingStage(AnimationController<AnimatedGunItem> controller, String name) {
        if (!hasAnimation(controller.getCurrentRawAnimation(), name)) {
            return false;
        }
        var point = controller.getCurrentAnimationPoint();
        return point != null && point.animation() != null && name.equals(point.animation().name());
    }

    private static boolean shouldContinueShootAnimation(AnimationController<AnimatedGunItem> controller) {
        return isPlayingStage(controller, ANIM_SHOOT) || isPlayingStage(controller, ANIM_AIM_SHOOT);
    }

    private static boolean triggerPendingClientMelee(AnimationTest<AnimatedGunItem> test, ItemStack renderStack) {
        if (clientMeleeStack.isEmpty()) {
            return false;
        }
        if (System.nanoTime() > clientMeleeTriggerDeadlineNanos) {
            clearPendingClientMelee();
            return false;
        }
        if (!matchesHeldStack(renderStack, clientMeleeStack)) {
            return false;
        }

        test.controller().reset();
        if (!test.controller().triggerAnimation(clientMeleeBayonet ? ANIM_BAYONET : ANIM_MELEE)) {
            clearPendingClientMelee();
            return false;
        }
        clearPendingClientMelee();
        return true;
    }

    private static boolean triggerPendingClientInspect(AnimationTest<AnimatedGunItem> test, ItemStack renderStack) {
        if (clientInspectStack.isEmpty()) {
            return false;
        }
        if (System.nanoTime() > clientInspectTriggerDeadlineNanos) {
            clearPendingClientInspect();
            return false;
        }
        if (!matchesHeldStack(renderStack, clientInspectStack)) {
            return false;
        }

        test.controller().reset();
        if (!test.controller().triggerAnimation(ANIM_INSPECT)) {
            clearPendingClientInspect();
            return false;
        }
        clearPendingClientInspect();
        return true;
    }

    private static void clearPendingClientShoot() {
        clientShootStack = ItemStack.EMPTY;
        clientShootAiming = false;
        clientShootTriggerDeadlineNanos = 0L;
    }

    private static void clearPendingClientMelee() {
        clientMeleeStack = ItemStack.EMPTY;
        clientMeleeBayonet = false;
        clientMeleeTriggerDeadlineNanos = 0L;
    }

    private static void clearPendingClientInspect() {
        clientInspectStack = ItemStack.EMPTY;
        clientInspectTriggerDeadlineNanos = 0L;
    }

    private static boolean isNonFirstPersonPerspective(AnimationTest<AnimatedGunItem> test) {
        ItemDisplayContext perspective = test.getData(DataTickets.ITEM_RENDER_PERSPECTIVE);
        return perspective != null && !perspective.firstPerson();
    }

    private static void clearReloadVisualState(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return;
        }
        stack.remove(ModDataComponents.GUN_RELOAD_TICKS_TOTAL.get());
        stack.remove(ModDataComponents.GUN_RELOAD_TICKS_REMAINING.get());
        stack.remove(ModDataComponents.GUN_RELOAD_STAGE.get());
    }

    private static void rememberDrawAnimation(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            clearRecentDrawAnimation();
            return;
        }
        clientDrawStack = stack.copy();
        clientDrawAnimationDeadlineNanos = System.nanoTime() + CLIENT_DRAW_VISUAL_NANOS;
        requestDrawAnimationReset(stack);
        queuePendingClientDraw(stack);
    }

    static void clearRecentDrawAnimation() {
        clientDrawStack = ItemStack.EMPTY;
        clientDrawAnimationDeadlineNanos = 0L;
    }

    private static boolean hasRecentDrawAnimation(ItemStack stack) {
        if (clientDrawStack.isEmpty()) {
            return false;
        }
        if (System.nanoTime() > clientDrawAnimationDeadlineNanos) {
            clearRecentDrawAnimation();
            return false;
        }
        return matchesHeldStack(stack, clientDrawStack);
    }

    private static void requestDrawAnimationReset(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            clearDrawAnimationReset();
            return;
        }
        clientDrawResetStack = stack.copy();
        clientDrawResetDeadlineNanos = System.nanoTime() + CLIENT_DRAW_VISUAL_NANOS;
    }

    private static boolean resetDrawAnimationIfRequested(AnimationController<AnimatedGunItem> controller, ItemStack stack) {
        if (clientDrawResetStack.isEmpty()) {
            return false;
        }
        if (System.nanoTime() > clientDrawResetDeadlineNanos) {
            clearDrawAnimationReset();
            return false;
        }
        if (!matchesHeldStack(stack, clientDrawResetStack)) {
            return false;
        }
        controller.reset();
        clearDrawAnimationReset();
        // This is the start the pending draw was queued for; playing that too would run the draw again from the top.
        clearPendingClientDraw();
        return true;
    }

    private static void clearDrawAnimationReset() {
        clientDrawResetStack = ItemStack.EMPTY;
        clientDrawResetDeadlineNanos = 0L;
    }

    private static void queuePendingClientDraw(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            clearPendingClientDraw();
            return;
        }
        clearPendingClientMelee();
        clientDrawTriggerStack = stack.copy();
        clientDrawTriggerDeadlineNanos = System.nanoTime() + CLIENT_DRAW_VISUAL_NANOS;
    }

    private static RawAnimation pendingClientDrawAnimationFor(AnimationTest<AnimatedGunItem> test, ItemStack renderStack) {
        if (clientDrawTriggerStack.isEmpty()) {
            return null;
        }
        if (System.nanoTime() > clientDrawTriggerDeadlineNanos) {
            clearPendingClientDraw();
            return null;
        }
        if (!matchesHeldStack(renderStack, clientDrawTriggerStack)) {
            return null;
        }
        if (renderStack != null && !renderStack.isEmpty()
                && renderStack.getOrDefault(ModDataComponents.GUN_RELOAD_TICKS_REMAINING.get(), 0) > 0) {
            return null;
        }
        test.controller().reset();
        clearDrawAnimationReset();
        clearPendingClientDraw();
        return DRAW;
    }

    private static void clearPendingClientDraw() {
        clientDrawTriggerStack = ItemStack.EMPTY;
        clientDrawTriggerDeadlineNanos = 0L;
    }

    private static boolean shouldContinueDrawAnimation(AnimationController<AnimatedGunItem> controller, ItemStack stack) {
        if (!hasAnimation(controller.getCurrentRawAnimation(), ANIM_DRAW) || stack == null || stack.isEmpty()) {
            return false;
        }
        boolean drawActive = stack.getOrDefault(ModDataComponents.GUN_DRAW_TICKS_REMAINING.get(), 0) > 0
                || hasRecentDrawAnimation(stack);
        if (drawActive && !controller.hasAnimationFinished()) {
            return true;
        }
        clearRecentDrawAnimation();
        clientDrawFinished = true;
        return false;
    }

    private static boolean shouldDiscardReleasedAutomaticShot(ItemStack renderStack) {
        if (!(renderStack.getItem() instanceof GunItem gun) || !gun.isAutomatic()) {
            return false;
        }

        Player player = clientAccess.player();
        if (player == null || clientAccess.isAttackKeyDown()) {
            return false;
        }

        return matchesHeldStack(renderStack, player.getMainHandItem())
                || matchesHeldStack(renderStack, player.getOffhandItem());
    }

    private static boolean isReloadAnimation(RawAnimation animation) {
        return hasAnyAnimation(animation, ANIM_RELOAD, ANIM_RELOAD_START, ANIM_RELOAD_LOOP, ANIM_RELOAD_STOP);
    }

    private static boolean isMeleeAnimation(RawAnimation animation) {
        return hasAnyAnimation(animation, ANIM_MELEE, ANIM_BAYONET);
    }

    private static boolean hasAnimation(RawAnimation animation, String animationName) {
        return hasAnyAnimation(animation, animationName);
    }

    private static boolean hasAnyAnimation(RawAnimation animation, String... animationNames) {
        if (animation == null) {
            return false;
        }
        return animation.getAnimationStages().stream()
                .map(RawAnimation.Stage::animationName)
                .anyMatch(name -> {
                    for (String animationName : animationNames) {
                        if (animationName.equals(name)) {
                            return true;
                        }
                    }
                    return false;
                });
    }

    private static boolean shouldContinueMeleeAnimation(AnimationController<AnimatedGunItem> controller) {
        return isMeleeAnimation(controller.getCurrentRawAnimation()) && !hasReachedIdle(controller);
    }

    private static boolean shouldContinueInspectAnimation(AnimationController<AnimatedGunItem> controller) {
        return hasAnimation(controller.getCurrentRawAnimation(), ANIM_INSPECT) && !hasReachedIdle(controller);
    }

    /**
     * True once a one-off animation has blended into the idle loop after it. A looping idle never counts as finished, so
     * asking the controller for that kept guns with an animated idle in their melee or inspect for good.
     */
    private static boolean hasReachedIdle(AnimationController<AnimatedGunItem> controller) {
        var point = controller.getCurrentAnimationPoint();
        return point != null && point.animation() != null && "idle".equals(point.animation().name())
                && !controller.isTransitioning();
    }

    private static boolean shouldBayonetSprintInterruptInspect(AnimationTest<AnimatedGunItem> test, ItemStack stack) {
        if (!hasBayonet(stack) || !shouldContinueInspectAnimation(test.controller()) || !isFirstPersonRender(test, stack)) {
            return false;
        }
        Player player = clientAccess.player();
        return player != null && player.isSprinting() && !clientAccess.isAiming()
                && !clientAccess.isAttackKeyDown() && !isRecentlyShot();
    }

    private static boolean isFirstPersonRender(AnimationTest<AnimatedGunItem> test, ItemStack stack) {
        var perspective = test.getData(DataTickets.ITEM_RENDER_PERSPECTIVE);
        if (perspective != null && perspective.firstPerson()) {
            return true;
        }

        Player player = clientAccess.player();
        if (player == null || !clientAccess.isFirstPersonCamera()) {
            return false;
        }

        if (stack == null || stack.isEmpty()) {
            return false;
        }

        return matchesHeldStack(stack, player.getMainHandItem())
                || matchesHeldStack(stack, player.getOffhandItem());
    }

    public static void triggerClientShoot(Entity entity, boolean aiming) {
        Player player = clientAccess.player();
        if (player == null || player != entity) {
            return;
        }

        ItemStack mainHand = player.getMainHandItem();
        ItemStack offHand = player.getOffhandItem();
        ItemStack stack = mainHand.getItem() instanceof AnimatedGunItem ? mainHand : offHand;
        if (!(stack.getItem() instanceof AnimatedGunItem)) {
            clearPendingClientShoot();
            return;
        }

        clearReloadVisualState(stack);
        clearRecentDrawAnimation();
        clientShootStack = stack;
        clientShootAiming = aiming;
        clientShootTriggerDeadlineNanos = System.nanoTime() + CLIENT_SHOOT_TRIGGER_WINDOW_NANOS;
        clientLastShotNanos = System.nanoTime();
        clientAccess.onClientShot();
    }

    public static void triggerClientMelee(Entity entity) {
        Player player = clientAccess.player();
        if (player == null || player != entity) {
            return;
        }
        ItemStack stack = player.getMainHandItem();
        if (!(stack.getItem() instanceof AnimatedGunItem)) {
            clearPendingClientMelee();
            return;
        }

        clientMeleeReloadSyncDeadlineNanos = stack.getOrDefault(ModDataComponents.GUN_RELOAD_TICKS_REMAINING.get(), 0) > 0
                ? System.nanoTime() + CLIENT_MELEE_RELOAD_SYNC_NANOS
                : 0L;
        clearReloadVisualState(stack);
        clearRecentDrawAnimation();
        clientMeleeStack = stack.copy();
        clientMeleeBayonet = hasBayonet(stack);
        clientMeleeTriggerDeadlineNanos = System.nanoTime() + CLIENT_SHOOT_TRIGGER_WINDOW_NANOS;
    }

    public static void triggerClientInspect(Entity entity) {
        Player player = clientAccess.player();
        if (player == null || player != entity) {
            return;
        }

        ItemStack stack = player.getMainHandItem();
        if (!(stack.getItem() instanceof AnimatedGunItem)) {
            clearPendingClientInspect();
            return;
        }

        clientInspectStack = stack.copy();
        clientInspectTriggerDeadlineNanos = System.nanoTime() + CLIENT_SHOOT_TRIGGER_WINDOW_NANOS;
    }

    private static ItemStack resolveRenderStack(AnimationTest<AnimatedGunItem> test) {
        ItemStack stack = clientAccess.renderedStack(test);
        if (!stack.isEmpty()) {
            return stack;
        }

        Player player = clientAccess.player();
        if (player == null) {
            return ItemStack.EMPTY;
        }

        ItemStack mainHand = player.getMainHandItem();
        if (matchesAnimatedGun(test.animatable(), mainHand)) {
            return mainHand;
        }

        ItemStack offHand = player.getOffhandItem();
        if (matchesAnimatedGun(test.animatable(), offHand)) {
            return offHand;
        }

        return ItemStack.EMPTY;
    }

    private static boolean matchesAnimatedGun(AnimatedGunItem item, ItemStack stack) {
        return !stack.isEmpty() && stack.getItem() == item;
    }

    private static boolean matchesHeldStack(ItemStack renderStack, ItemStack heldStack) {
        if (renderStack == heldStack) {
            return true;
        }
        if (renderStack == null || renderStack.isEmpty() || heldStack == null || heldStack.isEmpty()) {
            return false;
        }
        if (ItemStack.isSameItemSameComponents(renderStack, heldStack)) {
            return true;
        }
        if (!ItemStack.isSameItem(renderStack, heldStack)) {
            return false;
        }
        ItemStack renderCopy = renderStack.copy();
        ItemStack heldCopy = heldStack.copy();
        clearAnimationMatchState(renderCopy);
        clearAnimationMatchState(heldCopy);
        return ItemStack.isSameItemSameComponents(renderCopy, heldCopy);
    }

    private static void clearAnimationMatchState(ItemStack stack) {
        clearReloadVisualState(stack);
        stack.remove(ModDataComponents.GUN_DRAW_TICKS_REMAINING.get());
        stack.remove(ModDataComponents.GUN_SCOPE_ATTACHMENT_DAMAGE.get());
        stack.remove(ModDataComponents.GUN_BARREL_ATTACHMENT_DAMAGE.get());
        stack.remove(ModDataComponents.GUN_STOCK_ATTACHMENT_DAMAGE.get());
        stack.remove(ModDataComponents.GUN_UNDER_BARREL_ATTACHMENT_DAMAGE.get());
    }

    @Override
    public AnimatableInstanceCache getAnimatableInstanceCache() {
        return cache;
    }

    @Override
    public void inventoryTick(ItemStack stack, ServerLevel level, Entity entity, EquipmentSlot slot) {
        super.inventoryTick(stack, level, entity, slot);
        GeoItem.getOrAssignId(stack, level);
    }

    @Override
    public boolean isPerspectiveAware() {
        return true;
    }

    @Override
    public void createGeoRenderer(Consumer<GeoRenderProvider> consumer) {
        consumer.accept(new GeoRenderProvider() {
            private GeoItemRenderer<?> renderer;

            @Override
            public GeoItemRenderer<?> getGeoItemRenderer() {
                if (renderer == null) {
                    renderer = clientAccess.createRenderer();
                }
                return renderer;
            }
        });
    }

    private void trigger(Level level, Entity triggerEntity, ItemStack stack, String animation) {
        if (!(level instanceof ServerLevel serverLevel)) {
            return;
        }
        long id = GeoItem.getOrAssignId(stack, serverLevel);
        triggerAnim(triggerEntity, id, CONTROLLER, animation);
    }

    public void triggerShoot(Level level, Entity triggerEntity, ItemStack stack) {
        if (triggerEntity instanceof net.minecraft.world.entity.player.Player) {
            // The shooter's client already starts the shot animation the moment it fires (triggerClientShoot), and gun
            // animations only play in that player's first-person view. A second, synced trigger arriving a tick later
            // restarted the shot before the first had posed the model, so the frame drew the bind pose and the arms
            // jumped to the middle of the screen on every round.
            return;
        }
        trigger(level, triggerEntity, stack, ANIM_SHOOT);
    }

    public void triggerReload(Level level, Entity triggerEntity, ItemStack stack) {
        trigger(level, triggerEntity, stack, ANIM_RELOAD);
    }

    public void triggerReloadStart(Level level, Entity triggerEntity, ItemStack stack) {
        trigger(level, triggerEntity, stack, ANIM_RELOAD_START);
    }

    public void triggerReloadLoop(Level level, Entity triggerEntity, ItemStack stack) {
        trigger(level, triggerEntity, stack, ANIM_RELOAD_LOOP);
    }

    public void triggerReloadStop(Level level, Entity triggerEntity, ItemStack stack) {
        trigger(level, triggerEntity, stack, ANIM_RELOAD_STOP);
    }

    public void triggerMelee(Level level, Entity triggerEntity, ItemStack stack) {
        if (triggerEntity instanceof Player) {
            return;
        }
        trigger(level, triggerEntity, stack, hasBayonet(stack) ? ANIM_BAYONET : ANIM_MELEE);
    }

    public void triggerInspect(Level level, Entity triggerEntity, ItemStack stack) {
        trigger(level, triggerEntity, stack, ANIM_INSPECT);
    }

    /** Called once by the client while it starts. */
    public static void setClientAccess(GunClientAccess access) {
        clientAccess = access != null ? access : GunClientAccess.NONE;
    }

    private static boolean hasBayonet(ItemStack stack) {
        return GunAttachments.stack(stack, AttachmentType.BARREL)
                .filter(GunAttachments::isBayonet)
                .isPresent();
    }

    private void soundListener(KeyFrameEvent<AnimatedGunItem, SoundKeyframeData> event) {
        Player player = clientAccess.player();
        if (player == null) {
            return;
        }

        ItemStack stack = player.getMainHandItem();
        GunItem gun = stack.getItem() instanceof GunItem mainHandGun ? mainHandGun : null;
        if (gun == null) {
            stack = player.getOffhandItem();
            gun = stack.getItem() instanceof GunItem offHandGun ? offHandGun : null;
        }
        if (gun == null) {
            return;
        }

        SoundEvent sound = soundForKeyframe(event.keyframeData().getSound(), gun.getStats());
        if (sound != null) {
            player.playSound(sound, 1.0F, 1.0F);
        }
    }

    private static SoundEvent soundForKeyframe(String key, GunStats stats) {
        return switch (key) {
            case "rustle" -> resolveSound(GUN_RUSTLE_SOUND);
            case "screw" -> resolveSound(GUN_SCREW_SOUND);
            case "reload_mag_out" -> stats.reloadStartSoundEvent().orElse(null);
            case "reload_mag_in" -> stats.reloadLoadSoundEvent().orElse(null);
            case "reload_end" -> stats.reloadEndSoundEvent().orElse(null);
            case "ejector_pull" -> resolveSound(stats.ejectorPullSound());
            case "ejector_release" -> resolveSound(stats.ejectorReleaseSound());
            case "jammed" -> SoundEvents.ANVIL_LAND;
            default -> null;
        };
    }

    private static SoundEvent resolveSound(Identifier id) {
        if (id == null) {
            return null;
        }
        var holder = ModSounds.ALL.get(id);
        if (holder != null) {
            return holder.get();
        }
        return BuiltInRegistries.SOUND_EVENT.getOptional(id).orElse(null);
    }
}
