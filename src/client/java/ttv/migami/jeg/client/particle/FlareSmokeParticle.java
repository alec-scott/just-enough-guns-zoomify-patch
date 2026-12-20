package ttv.migami.jeg.client.particle;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.ExplodeParticle;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.particle.ParticleProvider;
import net.minecraft.client.particle.SingleQuadParticle;
import net.minecraft.client.particle.SpriteSet;
import net.minecraft.core.particles.SimpleParticleType;
import net.minecraft.util.RandomSource;
import ttv.migami.jeg.particle.ColoredFlareOption;

public final class FlareSmokeParticle extends ExplodeParticle {
    /** Flares glow (full bright); a smoke screen is lit by the world, or shaders tint it as block light and it glows at night. */
    private boolean glows = true;
    /**
     * Soft smoke (a flak puff, an impact's smoke): drawn translucent, the smoke sprite's soft edge rather than a hard
     * square, and thinning out from {@link #softAlpha} as it ages.
     */
    private boolean soft;
    private float softAlpha = 0.9F;

    private FlareSmokeParticle(
            ClientLevel level,
            double x,
            double y,
            double z,
            double xSpeed,
            double ySpeed,
            double zSpeed,
            SpriteSet sprites,
            float red,
            float green,
            float blue,
            float sizeMultiplier,
            int minLifetime,
            int randomLifetime
    ) {
        super(level, x, y, z, xSpeed, ySpeed, zSpeed, sprites);
        this.setColor(red, green, blue);
        this.quadSize *= sizeMultiplier;
        this.lifetime = minLifetime + this.random.nextInt(Math.max(1, randomLifetime));
    }

    @Override
    protected int getLightCoords(float partialTick) {
        return this.glows ? 240 : super.getLightCoords(partialTick);
    }

    @Override
    public SingleQuadParticle.Layer getLayer() {
        return this.soft ? SingleQuadParticle.Layer.TRANSLUCENT : super.getLayer();
    }

    @Override
    public void tick() {
        super.tick();
        if (this.soft) {
            this.alpha = Math.min(this.softAlpha, 1.6F * this.softAlpha * (1.0F - (float) this.age / (float) this.lifetime));
        }
    }

    /** A smoke shell's screen (SmokeGrenadeEntity#smokeScreen): big grey puffs that hang 10 to 16 seconds. */
    public static final class ScreenProvider implements ParticleProvider<SimpleParticleType> {
        private final SpriteSet sprites;

        public ScreenProvider(SpriteSet sprites) {
            this.sprites = sprites;
        }

        @Override
        public Particle createParticle(SimpleParticleType type, ClientLevel level, double x, double y, double z,
                                       double xSpeed, double ySpeed, double zSpeed, RandomSource random) {
            FlareSmokeParticle particle = new FlareSmokeParticle(level, x, y, z, xSpeed, ySpeed, zSpeed, this.sprites,
                    0.82F, 0.82F, 0.8F, 7.0F, 200, 121);
            particle.glows = false;
            return particle;
        }
    }

    /** A flak burst (BulletEntity.burstPuff): a near-black puff that hangs three to five seconds, lit by the world. */
    public static final class FlakProvider implements ParticleProvider<SimpleParticleType> {
        private final SpriteSet sprites;

        public FlakProvider(SpriteSet sprites) {
            this.sprites = sprites;
        }

        @Override
        public Particle createParticle(SimpleParticleType type, ClientLevel level, double x, double y, double z,
                                       double xSpeed, double ySpeed, double zSpeed, RandomSource random) {
            float shade = 0.12F + random.nextFloat() * 0.08F;
            FlareSmokeParticle particle = new FlareSmokeParticle(level, x, y, z, xSpeed, ySpeed, zSpeed, this.sprites,
                    shade, shade * 0.96F, shade * 0.92F, 4.5F, 60, 41);
            particle.glows = false;
            particle.soft = true;
            particle.alpha = 0.9F;
            return particle;
        }
    }

    /**
     * An impact's smoke (ModParticleTypes.SMOKE: rocket, shell and cannon hits, BulletEntity): grey puffs lit by the world
     * that rise and thin out over two to three seconds. It drew as hard white squares through vanilla's opaque smoke
     * (the user's go-ahead for the soft fix on every impact, 2026-12-15).
     */
    public static final class ImpactProvider implements ParticleProvider<SimpleParticleType> {
        private final SpriteSet sprites;

        public ImpactProvider(SpriteSet sprites) {
            this.sprites = sprites;
        }

        @Override
        public Particle createParticle(SimpleParticleType type, ClientLevel level, double x, double y, double z,
                                       double xSpeed, double ySpeed, double zSpeed, RandomSource random) {
            float shade = 0.34F + random.nextFloat() * 0.2F;
            FlareSmokeParticle particle = new FlareSmokeParticle(level, x, y, z, xSpeed, ySpeed, zSpeed, this.sprites,
                    shade, shade * 0.97F, shade * 0.94F, 2.2F, 40, 21);
            particle.glows = false;
            particle.soft = true;
            particle.softAlpha = 0.75F;
            particle.alpha = 0.75F;
            return particle;
        }
    }

    public static final class SmokeProvider implements ParticleProvider<SimpleParticleType> {
        private final SpriteSet sprites;

        public SmokeProvider(SpriteSet sprites) {
            this.sprites = sprites;
        }

        @Override
        public Particle createParticle(
                SimpleParticleType type,
                ClientLevel level,
                double x,
                double y,
                double z,
                double xSpeed,
                double ySpeed,
                double zSpeed,
                RandomSource random
        ) {
            return new FlareSmokeParticle(level, x, y, z, xSpeed, ySpeed, zSpeed, this.sprites,
                    1.0F, 0.2F, 0.2F, 6.0F, 120, 121);
        }
    }

    public static final class RedProvider implements ParticleProvider<SimpleParticleType> {
        private final SpriteSet sprites;

        public RedProvider(SpriteSet sprites) {
            this.sprites = sprites;
        }

        @Override
        public Particle createParticle(
                SimpleParticleType type,
                ClientLevel level,
                double x,
                double y,
                double z,
                double xSpeed,
                double ySpeed,
                double zSpeed,
                RandomSource random
        ) {
            return new FlareSmokeParticle(level, x, y, z, xSpeed, ySpeed, zSpeed, this.sprites,
                    1.0F, 0.2F, 0.2F, 5.0F, 80, 81);
        }
    }

    public static final class BlueProvider implements ParticleProvider<SimpleParticleType> {
        private final SpriteSet sprites;

        public BlueProvider(SpriteSet sprites) {
            this.sprites = sprites;
        }

        @Override
        public Particle createParticle(
                SimpleParticleType type,
                ClientLevel level,
                double x,
                double y,
                double z,
                double xSpeed,
                double ySpeed,
                double zSpeed,
                RandomSource random
        ) {
            return new FlareSmokeParticle(level, x, y, z, xSpeed, ySpeed, zSpeed, this.sprites,
                    0.0F, 0.6F, 0.8F, 5.0F, 80, 81);
        }
    }

    public static final class ColoredProvider implements ParticleProvider<ColoredFlareOption> {
        private final SpriteSet sprites;

        public ColoredProvider(SpriteSet sprites) {
            this.sprites = sprites;
        }

        @Override
        public Particle createParticle(
                ColoredFlareOption option,
                ClientLevel level,
                double x,
                double y,
                double z,
                double xSpeed,
                double ySpeed,
                double zSpeed,
                RandomSource random
        ) {
            return new FlareSmokeParticle(level, x, y, z, xSpeed, ySpeed, zSpeed, this.sprites,
                    option.red(), option.green(), option.blue(), 6.0F, 120, 121);
        }
    }
}
