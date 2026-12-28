package ttv.migami.jeg.mixin;

import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import ttv.migami.jeg.client.ClientHudRenderer;
import ttv.migami.jeg.client.CrosshairHandler;
import ttv.migami.jeg.client.FabricClientBootstrap;
import ttv.migami.jeg.client.HappyGhastArmorHud;
import ttv.migami.jeg.client.medal.MedalManager;
import ttv.migami.jeg.client.ScopeOverlayRenderer;
import ttv.migami.jeg.item.GunItem;
import ttv.migami.jeg.vehicle.client.overlay.VehicleHudOverlay;
import ttv.migami.jeg.vehicle.entity.BulldozerEntity;

@Mixin(Gui.class)
public final class GuiMixin {
    @Inject(method = "extractCrosshair", at = @At("HEAD"), cancellable = true)
    private void jeg$hideCrosshairWhenHoldingGun(GuiGraphicsExtractor guiGraphics, DeltaTracker deltaTracker, CallbackInfo ci) {
        Minecraft minecraft = Minecraft.getInstance();
        // Construction uses the blade's contact area, so the bulldozer has no aiming crosshair.
        // Armed vehicles draw their own reticle; a passenger with their own gun keeps theirs.
        if ((minecraft.player != null && minecraft.player.getVehicle() instanceof BulldozerEntity)
                || jeg$isVehicleHudActive()) {
            ci.cancel();
            return;
        }
        if (minecraft.player != null && (minecraft.player.getMainHandItem().getItem() instanceof GunItem || minecraft.player.getOffhandItem().getItem() instanceof GunItem)) {
            ScopeOverlayRenderer.render(guiGraphics, deltaTracker.getGameTimeDeltaPartialTick(false));
            CrosshairHandler.render(guiGraphics, deltaTracker.getGameTimeDeltaPartialTick(false));
            ci.cancel();
        }
    }

    @org.spongepowered.asm.mixin.Unique private boolean jeg$liftedOverlayMessage;

    // The action bar (boarding line, prompts, other mods' messages) sits where the vehicle info panel is drawn at the
    // bottom middle and wrote over its hull line; lift it above the panel while that panel is there.
    @Inject(method = "extractOverlayMessage", at = @At("HEAD"))
    private void jeg$liftOverlayMessageAboveVehicleInfo(GuiGraphicsExtractor guiGraphics, DeltaTracker deltaTracker, CallbackInfo ci) {
        int lift = VehicleHudOverlay.overlayMessageLift();
        this.jeg$liftedOverlayMessage = lift > 0;
        if (lift > 0) {
            guiGraphics.pose().pushMatrix();
            guiGraphics.pose().translate(0, -lift);
        }
    }

    @Inject(method = "extractOverlayMessage", at = @At("RETURN"))
    private void jeg$restoreOverlayMessage(GuiGraphicsExtractor guiGraphics, DeltaTracker deltaTracker, CallbackInfo ci) {
        if (this.jeg$liftedOverlayMessage) {
            guiGraphics.pose().popMatrix();
            this.jeg$liftedOverlayMessage = false;
        }
    }

    @Inject(method = "extractItemHotbar", at = @At("HEAD"), cancellable = true)
    private void jeg$hideVehicleHotbar(GuiGraphicsExtractor guiGraphics, DeltaTracker deltaTracker, CallbackInfo ci) {
        if (VehicleHudOverlay.shouldReplaceHotbar()) {
            ci.cancel();
        }
    }

    @Inject(method = "extractRenderState", at = @At("TAIL"))
    private void jeg$renderOverheatBar(GuiGraphicsExtractor guiGraphics, DeltaTracker deltaTracker, CallbackInfo ci) {
        if (Minecraft.getInstance().player != null) {
            ttv.migami.jeg.client.render.MissileBlastRenderer.renderScreenFlash(guiGraphics);
            if (VehicleHudOverlay.isVehicleHudActive()) {
                VehicleHudOverlay.renderVehicleHud(guiGraphics);
            }
            FabricClientBootstrap.renderThrowableEffectOverlay(guiGraphics);
            FabricClientBootstrap.renderOverheatBar(guiGraphics);
            MedalManager.render(guiGraphics);
            ClientHudRenderer.render(guiGraphics);
            HappyGhastArmorHud.render(guiGraphics);
        }
    }

    @Inject(method = "extractPlayerHealth", at = @At("HEAD"), cancellable = true)
    private void jeg$hidePlayerHealthInVehicle(GuiGraphicsExtractor guiGraphics, CallbackInfo ci) {
        if (jeg$isVehicleHudActive()) {
            ci.cancel();
        }
    }

    @Inject(method = "extractArmor", at = @At("HEAD"), cancellable = true)
    private static void jeg$hidePlayerArmorInVehicle(GuiGraphicsExtractor guiGraphics, Player player, int y, int heartRows, int height, int x, CallbackInfo ci) {
        if (jeg$isVehicleHudActive()) {
            ci.cancel();
        }
    }

    @Inject(method = "extractFood", at = @At("HEAD"), cancellable = true)
    private void jeg$hidePlayerFoodInVehicle(GuiGraphicsExtractor guiGraphics, Player player, int y, int rightX, CallbackInfo ci) {
        if (jeg$isVehicleHudActive()) {
            ci.cancel();
        }
    }

    @Inject(method = "nextContextualInfoState", at = @At("HEAD"), cancellable = true)
    private void jeg$hideExperienceInfoInVehicle(CallbackInfoReturnable<Object> ci) {
        if (jeg$isVehicleHudActive()) {
            ci.setReturnValue(jeg$emptyContextualInfo());
        }
    }

    /**
     * Whether the vehicle HUD stands in for the player's own status bars: for whoever is at the vehicle's controls
     * (pilot, gunner, weapon seat). A passenger who keeps their own hotbar and hands keeps their health, armor, food and
     * experience bars too.
     */
    private static boolean jeg$isVehicleHudActive() {
        return VehicleHudOverlay.shouldReplaceHotbar();
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private static Object jeg$emptyContextualInfo() {
        try {
            Class<? extends Enum> enumClass = Class.forName("net.minecraft.client.gui.Gui$ContextualInfo").asSubclass(Enum.class);
            return Enum.valueOf(enumClass, "EMPTY");
        } catch (ClassNotFoundException e) {
            throw new IllegalStateException("Missing Gui.ContextualInfo", e);
        }
    }
}
