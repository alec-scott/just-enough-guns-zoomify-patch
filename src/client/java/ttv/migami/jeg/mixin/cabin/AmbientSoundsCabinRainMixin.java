package ttv.migami.jeg.mixin.cabin;

import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.resources.Identifier;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import ttv.migami.jeg.vehicle.cabin.CabinWeather;

@Pseudo
@Mixin(targets = "team.creative.ambientsounds.sound.AmbientSound$SoundStream", remap = false)
abstract class AmbientSoundsCabinRainMixin {
    @Inject(method = "getVolume", at = @At("RETURN"), cancellable = true, require = 0)
    private void jeg$attenuateRainLoop(CallbackInfoReturnable<Float> cir) {
        float transmission = CabinWeather.rainTransmission();
        if (transmission == 1.0F || !((Object) this instanceof SoundInstance instance)) {
            return;
        }
        Identifier sound = instance.getIdentifier();
        if (sound.getNamespace().equals("ambientsounds")
                && (sound.getPath().equals("weather.rain1") || sound.getPath().equals("weather.rain2"))) {
            cir.setReturnValue(cir.getReturnValueF() * transmission);
        }
    }
}
