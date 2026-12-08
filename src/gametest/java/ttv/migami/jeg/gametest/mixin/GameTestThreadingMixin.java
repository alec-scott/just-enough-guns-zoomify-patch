package ttv.migami.jeg.gametest.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import ttv.migami.jeg.gametest.GameTestWatchdog;

@Mixin(targets = "net.fabricmc.fabric.impl.client.gametest.threading.ThreadingImpl", remap = false)
abstract class GameTestThreadingMixin {
    @Inject(method = "runTick", at = @At("RETURN"))
    private static void jeg$tickCompleted(CallbackInfo ci) {
        GameTestWatchdog.tickCompleted();
    }
}
