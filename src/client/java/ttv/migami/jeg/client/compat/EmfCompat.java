package ttv.migami.jeg.client.compat;

import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.model.AnimationUtils;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.LivingEntity;
import org.slf4j.LoggerFactory;
import traben.entity_model_features.EMFAnimationApi;
import traben.entity_model_features.EMFAnimationApi.EMFAnimationHook;
import ttv.migami.jeg.client.render.DualMinigunPose;
import ttv.migami.jeg.gun.MinigunSpin;
import ttv.migami.jeg.item.GunItem;
import ttv.migami.jeg.vehicle.client.TechnicalGunnerPose;

public final class EmfCompat {
    private static boolean done;

    private EmfCompat() {}

    public static void registerOnce() {
        if (done) {
            return;
        }
        done = true;
        if (!FabricLoader.getInstance().isModLoaded("entity_model_features")) {
            return;
        }
        try {
            if (!GunPoseHook.register()) {
                LoggerFactory.getLogger("jeg").warn("Entity Model Features rejected the gun pose animation hook");
            }
        } catch (Exception | LinkageError e) {
            LoggerFactory.getLogger("jeg").warn("Could not register the dual-minigun animation hook with Entity Model Features", e);
        }
    }

    private static final class GunPoseHook extends EMFAnimationHook {
        private static boolean register() throws Exception {
            return EMFAnimationApi.registerAnimationHook(new GunPoseHook());
        }

        @Override
        public void onAnimationEnd(AnimationContext context, boolean wasPaused) {
            var root = context.animatingModelRoot();
            var state = context.activeState();
            if (!root.isMainModel || state == null || state.isFirstPersonHand()
                    || !(state.emfEntity() instanceof LivingEntity living)) {
                return;
            }
            var station = TechnicalGunnerPose.station(living);
            if (station != null) {
                var parts = root.getAllVanillaPartsByNameEMF();
                ModelPart body = parts.get("body");
                ModelPart rightLeg = parts.get("right_leg");
                ModelPart leftLeg = parts.get("left_leg");
                ModelPart rightArm = parts.get("right_arm");
                ModelPart leftArm = parts.get("left_arm");
                if (body != null && rightLeg != null && leftLeg != null && rightArm != null && leftArm != null) {
                    TechnicalGunnerPose.apply(station, body, rightLeg, leftLeg, rightArm, leftArm);
                    copyPose(parts.get("right_sleeve"), rightArm);
                    copyPose(parts.get("left_sleeve"), leftArm);
                    copyPose(parts.get("right_pants"), rightLeg);
                    copyPose(parts.get("left_pants"), leftLeg);
                    copyPose(parts.get("jacket"), body);
                }
                return;
            }
            boolean mainGun = living.getMainHandItem().getItem() instanceof GunItem;
            boolean offGun = living.getOffhandItem().getItem() instanceof GunItem;
            if (!mainGun && !offGun) {
                return;
            }
            var parts = root.getAllVanillaPartsByNameEMF();
            ModelPart head = parts.get("head");
            ModelPart rightArm = parts.get("right_arm");
            ModelPart leftArm = parts.get("left_arm");
            if (head == null || rightArm == null || leftArm == null) {
                return;
            }
            if (MinigunSpin.isDualWielding(living)) {
                DualMinigunPose.poseArm(head, rightArm, false);
                DualMinigunPose.poseArm(head, leftArm, true);
            } else {
                boolean rightHanded = mainGun == (living.getMainArm() == HumanoidArm.RIGHT);
                rightArm.zRot = 0.0F;
                leftArm.zRot = 0.0F;
                AnimationUtils.animateCrossbowHold(rightArm, leftArm, head, rightHanded);
            }
        }

        private static void copyPose(ModelPart layer, ModelPart part) {
            if (layer != null && !part.getAllParts().contains(layer)) {
                layer.loadPose(part.storePose());
            }
        }
    }
}
