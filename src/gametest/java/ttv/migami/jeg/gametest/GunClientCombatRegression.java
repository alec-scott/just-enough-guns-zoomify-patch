package ttv.migami.jeg.gametest;

import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import ttv.migami.jeg.Reference;
import ttv.migami.jeg.gun.CrosshairDot;
import ttv.migami.jeg.gun.GunCategory;
import ttv.migami.jeg.gun.GunDefinitions;
import ttv.migami.jeg.gun.GunStats;
import ttv.migami.jeg.gun.RecoilProfiles;
import ttv.migami.jeg.init.ModItems;
import ttv.migami.jeg.item.AnimatedGunItem;
import ttv.migami.jeg.item.GunClientAccess;
import ttv.migami.jeg.item.GunItem;

/** Headless server-safe assertions for Section 5 (Gameplay 8, 17, 18, 20 and Deferred 4). */
public final class GunClientCombatRegression {
    private GunClientCombatRegression() {}

    public static void run(@org.jetbrains.annotations.Nullable Player samplePlayer) {
        checkCrosshairDotModes();
        checkCategorySpreadFactors();
        checkRecoilProfileParameters();
        checkServerSafeClientAccess(samplePlayer);
    }

    private static void checkCrosshairDotModes() {
        require(!CrosshairDot.isShown("never", 0.0D, 0.0D, 1.0D), "never mode must hide dot");
        require(CrosshairDot.isShown("ALWAYS", 25.0D, 0.0D, 0.5D), "always mode must show dot");
        require(CrosshairDot.isShown("threshold", 0.8D, 0.0D, 0.8D), "threshold at limit must show dot");
        require(!CrosshairDot.isShown("threshold", 0.81D, 0.0D, 0.8D), "threshold above limit must hide dot");
        require(CrosshairDot.isShown("at_min_spread", 0.3905D, 0.39D, 0.1D), "at_min_spread within epsilon must show dot");
        require(!CrosshairDot.isShown("at_min_spread", 0.41D, 0.39D, 5.0D), "at_min_spread above min must hide dot");
        require(CrosshairDot.isShown(null, 0.0D, 0.0D, 0.0D), "null mode must default to at_min_spread");
        require(CrosshairDot.isShown("unknown_mode", 0.0D, 0.0D, 0.0D), "unknown mode must default to at_min_spread");
    }

    private static void checkCategorySpreadFactors() {
        GunStats rifle = GunDefinitions.ALL.get(Reference.id("assault_rifle"));
        GunStats smg = GunDefinitions.ALL.get(Reference.id("custom_smg"));
        GunStats shotgun = GunDefinitions.ALL.get(Reference.id("pump_shotgun"));
        GunStats sniper = GunDefinitions.ALL.get(Reference.id("bolt_action_rifle"));
        require(rifle != null && smg != null && shotgun != null && sniper != null, "missing built-in gun stats");

        requireNear(GunItem.playerSpreadDegrees(rifle, 2.0F, 0.0F, 0.0F, false, false), 0.0F, "rifle settled spread");
        requireNear(GunItem.playerSpreadDegrees(rifle, 2.0F, 1.0F, 0.0F, false, false),
                2.0F * GunCategory.RIFLE.hipMultiplier() * 0.40F, "rifle hip spread");
        requireNear(GunItem.playerSpreadDegrees(rifle, 2.0F, 1.0F, 0.0F, true, false),
                2.0F * 0.5F * 0.40F, "rifle aimed spread");
        requireNear(GunItem.playerSpreadDegrees(rifle, 2.0F, 1.0F, 0.0F, false, true),
                2.0F * GunCategory.RIFLE.hipMultiplier() * GunCategory.RIFLE.crouchMultiplier() * 0.40F,
                "rifle crouched hip spread");
        requireNear(GunItem.playerSpreadDegrees(smg, 2.0F, 1.0F, 0.0F, false, false),
                2.0F * GunCategory.SMG.hipMultiplier() * 0.40F, "smg hip spread");

        // Shotgun floor (0.60 hip, 0.35 ADS) must not be inflated by hipMultiplier at rest; crouch applies once.
        requireNear(GunItem.playerSpreadDegrees(shotgun, 5.0F, 0.0F, 0.0F, false, false),
                5.0F * 0.60F * 0.65F, "shotgun stationary hip floor");
        requireNear(GunItem.playerSpreadDegrees(shotgun, 5.0F, 0.0F, 0.0F, false, true),
                5.0F * 0.60F * GunCategory.SHOTGUN.crouchMultiplier() * 0.65F, "shotgun crouched hip floor");

        // Bolt-action hip floor (8.0 deg * 0.40) tightens once when crouching.
        requireNear(GunItem.playerSpreadDegrees(sniper, 1.0F, 0.0F, 0.0F, false, false),
                8.0F * 0.40F, "bolt-action stationary hip floor");
        requireNear(GunItem.playerSpreadDegrees(sniper, 1.0F, 0.0F, 0.0F, false, true),
                8.0F * GunCategory.SNIPER.crouchMultiplier() * 0.40F, "bolt-action crouched hip floor");
    }

    private static void checkRecoilProfileParameters() {
        RecoilProfiles.Parameters rifle = RecoilProfiles.parameters(Reference.id("assault_rifle"));
        requireNear(rifle.durationOffset(), 0.0F, "built-in assault_rifle durationOffset");
        RecoilProfiles.Parameters custom = new RecoilProfiles.Parameters(2.0F, 0.2F, 0.5F, 0.2F);
        requireNear(custom.durationOffset(), 0.5F, "custom Parameters durationOffset");
    }

    private static void checkServerSafeClientAccess(@org.jetbrains.annotations.Nullable Player samplePlayer) {
        AnimatedGunItem.setClientAccess(GunClientAccess.NONE);
        AnimatedGunItem.triggerClientShoot(samplePlayer, false);
        AnimatedGunItem.triggerClientMelee(samplePlayer);
        AnimatedGunItem.triggerClientInspect(samplePlayer);

        boolean threw = false;
        try {
            GunClientAccess.NONE.createRenderer();
        } catch (IllegalStateException expected) {
            threw = true;
        }
        require(threw, "GunClientAccess.NONE.createRenderer must reject server calls");

        if (samplePlayer != null) {
            ItemStack oldMain = samplePlayer.getMainHandItem().copy();
            int[] shots = {0};
            try {
                var holder = ModItems.GUNS.get(Reference.id("assault_rifle"));
                require(holder != null, "missing assault_rifle item");
                samplePlayer.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND, new ItemStack(holder.get()));
                AnimatedGunItem.setClientAccess(new GunClientAccess() {
                    @Override
                    public Player player() {
                        return samplePlayer;
                    }

                    @Override
                    public void onClientShot() {
                        shots[0]++;
                    }
                });
                AnimatedGunItem.triggerClientShoot(samplePlayer, false);
                AnimatedGunItem.triggerClientMelee(samplePlayer);
                require(shots[0] == 1, "triggerClientShoot must notify GunClientAccess.onClientShot once");
            } finally {
                AnimatedGunItem.setClientAccess(GunClientAccess.NONE);
                samplePlayer.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND, oldMain);
            }
        }
    }

    private static void require(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError("GunClientCombatRegression failed: " + message);
        }
    }

    private static void requireNear(float actual, float expected, String label) {
        if (Math.abs(actual - expected) > 1.0E-4F) {
            throw new AssertionError("GunClientCombatRegression failed (" + label + "): expected " + expected + ", got " + actual);
        }
    }
}
