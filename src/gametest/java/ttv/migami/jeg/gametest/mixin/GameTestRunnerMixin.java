package ttv.migami.jeg.gametest.mixin;

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.loader.api.entrypoint.EntrypointContainer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import ttv.migami.jeg.gametest.GameTestWatchdog;

@Mixin(targets = "net.fabricmc.fabric.impl.client.gametest.FabricClientGameTestRunner", remap = false)
abstract class GameTestRunnerMixin {
    @Shadow
    public static EntrypointContainer<FabricClientGameTest> currentlyRunningGameTest;

    @Inject(method = "setupInitialGameTestState", at = @At("HEAD"))
    private static void jeg$startClass(CallbackInfo ci) {
        GameTestWatchdog.startClass(currentlyRunningGameTest.getDefinition());
    }

    @Inject(method = "setupAndCheckFinalGameTestState", at = @At("HEAD"))
    private static void jeg$startTeardown(CallbackInfo ci) {
        GameTestWatchdog.step("test teardown");
    }

    @Inject(method = "setupAndCheckFinalGameTestState", at = @At("RETURN"))
    private static void jeg$completeClass(CallbackInfo ci) {
        GameTestWatchdog.completeClass();
    }

}
