package ttv.migami.jeg.gametest.mixin;

import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import ttv.migami.jeg.gametest.GameTestWatchdog;

import java.util.function.Predicate;

@Mixin(targets = "net.fabricmc.fabric.impl.client.gametest.context.ClientGameTestContextImpl", remap = false)
abstract class GameTestContextMixin {
    @Inject(method = "waitTicks", at = @At("HEAD"))
    private void jeg$startWaitTicks(int ticks, CallbackInfo ci) {
        GameTestWatchdog.step("waitTicks(" + ticks + ")");
    }

    @Inject(method = "waitTicks", at = @At("RETURN"))
    private void jeg$finishedWaitTicks(int ticks, CallbackInfo ci) {
        GameTestWatchdog.step("after waitTicks(" + ticks + ")");
    }

    @Inject(method = "waitFor(Ljava/util/function/Predicate;I)I", at = @At("HEAD"))
    private void jeg$startWaitFor(Predicate<Minecraft> predicate, int timeout, CallbackInfoReturnable<Integer> cir) {
        GameTestWatchdog.step("waitFor (tick limit " + timeout + ")");
    }

    @Inject(method = "waitFor(Ljava/util/function/Predicate;I)I", at = @At("RETURN"))
    private void jeg$finishedWaitFor(CallbackInfoReturnable<Integer> cir) {
        GameTestWatchdog.step("after waitFor");
    }
}
