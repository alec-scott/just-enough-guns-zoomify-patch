package ttv.migami.jeg.mixin.cabin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import java.util.List;
import net.minecraft.client.Camera;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.WeatherEffectRenderer;
import net.minecraft.client.renderer.state.level.WeatherRenderState;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.server.level.ParticleStatus;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import ttv.migami.jeg.vehicle.cabin.CabinWeather;

@Mixin(WeatherEffectRenderer.class)
abstract class WeatherEffectRendererCabinMixin {
    @Unique
    private List<CabinWeather.Cover> jeg$rainCover = List.of();
    @Unique
    private boolean jeg$insideCabin;

    @Shadow
    protected abstract Biome.Precipitation getPrecipitationAt(Level level, BlockPos pos);

    @Inject(method = "extractRenderState", at = @At("RETURN"))
    private void jeg$coverColumns(Level level, int ticks, float partialTick, Vec3 camera, WeatherRenderState state, CallbackInfo ci) {
        if (state.intensity <= 0.0F || state.rainColumns.isEmpty() && state.snowColumns.isEmpty()) {
            return;
        }
        List<CabinWeather.Cover> covers = CabinWeather.near(level, camera, state.radius, partialTick);
        if (!covers.isEmpty()) {
            CabinWeather.trimColumns(state.rainColumns, covers);
            CabinWeather.trimColumns(state.snowColumns, covers);
        }
    }

    @Inject(method = "tickRainParticles", at = @At("HEAD"))
    private void jeg$coverSplashes(ClientLevel level, Camera camera, int ticks, ParticleStatus particles, int radius, CallbackInfo ci) {
        if (level.getRainLevel(1.0F) <= 0.0F) {
            CabinWeather.updateRainTransmission(false, false);
            return;
        }
        Vec3 listener = camera.position();
        this.jeg$rainCover = CabinWeather.near(level, listener, radius, 1.0F);
        for (CabinWeather.Cover cover : this.jeg$rainCover) {
            if (cover.contains(listener)) {
                this.jeg$insideCabin = true;
                if (ticks % 9 == 0) {
                    BlockPos roof = cover.roofAbove(listener);
                    boolean rain = this.getPrecipitationAt(level, roof) == Biome.Precipitation.RAIN;
                    boolean open = rain && cover.openToRain();
                    CabinWeather.updateRainTransmission(rain, open);
                    if (rain) {
                        float intensity = level.getRainLevel(1.0F);
                        level.playLocalSound(roof, SoundEvents.WEATHER_RAIN_ABOVE, SoundSource.WEATHER,
                                (open ? 0.18F : 0.10F) * intensity, open ? 0.85F : 0.50F, false);
                    }
                }
                return;
            }
        }
        CabinWeather.updateRainTransmission(false, false);
    }

    @WrapOperation(method = "tickRainParticles", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/multiplayer/ClientLevel;addParticle(Lnet/minecraft/core/particles/ParticleOptions;DDDDDD)V"))
    private void jeg$skipCoveredSplash(ClientLevel level, ParticleOptions particle, double x, double y, double z,
                                        double dx, double dy, double dz, Operation<Void> original) {
        if (!CabinWeather.blocksSplash(this.jeg$rainCover, x, y, z)) {
            original.call(level, particle, x, y, z, dx, dy, dz);
        }
    }

    @WrapOperation(method = "tickRainParticles", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/multiplayer/ClientLevel;playLocalSound(Lnet/minecraft/core/BlockPos;Lnet/minecraft/sounds/SoundEvent;Lnet/minecraft/sounds/SoundSource;FFZ)V"))
    private void jeg$skipOpenRainSound(ClientLevel level, BlockPos pos, SoundEvent sound, SoundSource source,
                                        float volume, float pitch, boolean delay, Operation<Void> original) {
        if (!this.jeg$insideCabin) {
            original.call(level, pos, sound, source, volume, pitch, delay);
        }
    }

    @Inject(method = "tickRainParticles", at = @At("RETURN"))
    private void jeg$clearRainCover(ClientLevel level, Camera camera, int ticks, ParticleStatus particles, int radius, CallbackInfo ci) {
        this.jeg$rainCover = List.of();
        this.jeg$insideCabin = false;
    }
}
