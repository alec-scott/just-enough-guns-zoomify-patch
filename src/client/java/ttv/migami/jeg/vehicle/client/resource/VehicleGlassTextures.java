package ttv.migami.jeg.vehicle.client.resource;

import com.mojang.blaze3d.platform.NativeImage;
import java.io.InputStream;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.Identifier;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jetbrains.annotations.Nullable;
import ttv.migami.jeg.Reference;

/**
 * Vehicles are drawn opaque (cutout), so shader packs light and shadow them as they do mobs: drawn translucent, Photon
 * gave them a flat, washed-out look. Glass is the one thing that needs blending, so a texture with partly transparent
 * pixels (the FSV-6's windows, the A-10's canopy) is split once into a solid copy, without those pixels, for the main
 * pass, and a glass copy, with only them, drawn translucent by VehicleGlassLayer. Textures with no such pixels are used
 * as they are, with no glass pass.
 */
public final class VehicleGlassTextures {
    private static final Logger LOGGER = LogManager.getLogger(Reference.MOD_ID + ".VehicleGlass");
    private static final Map<Identifier, Split> SPLITS = new ConcurrentHashMap<>();

    /** The solid texture for the main pass, and the glass texture (null when there is no glass). */
    public record Split(Identifier solid, @Nullable Identifier glass) {}

    private VehicleGlassTextures() {}

    public static Split split(Identifier texture) {
        return SPLITS.computeIfAbsent(texture, VehicleGlassTextures::create);
    }

    private static Split create(Identifier texture) {
        NativeImage image = read(texture);
        if (image == null) {
            return new Split(texture, null);
        }
        try (image) {
            int width = image.getWidth();
            int height = image.getHeight();
            boolean anyGlass = false;
            for (int y = 0; y < height && !anyGlass; y++) {
                for (int x = 0; x < width; x++) {
                    int alpha = image.getPixel(x, y) >>> 24;
                    if (alpha > 0 && alpha < 255) {
                        anyGlass = true;
                        break;
                    }
                }
            }
            if (!anyGlass) {
                return new Split(texture, null);
            }
            NativeImage solid = new NativeImage(width, height, false);
            NativeImage glass = new NativeImage(width, height, false);
            for (int y = 0; y < height; y++) {
                for (int x = 0; x < width; x++) {
                    int argb = image.getPixel(x, y);
                    int alpha = argb >>> 24;
                    boolean isGlass = alpha > 0 && alpha < 255;
                    solid.setPixel(x, y, isGlass ? 0 : argb);
                    glass.setPixel(x, y, isGlass ? argb : 0);
                }
            }
            String key = texture.getNamespace() + "_" + texture.getPath().replace('/', '_').replace(".png", "");
            Identifier solidId = Reference.id("dynamic/vehicle_solid/" + key);
            Identifier glassId = Reference.id("dynamic/vehicle_glass/" + key);
            Minecraft minecraft = Minecraft.getInstance();
            minecraft.getTextureManager().register(solidId, new DynamicTexture(solidId::toString, solid));
            minecraft.getTextureManager().register(glassId, new DynamicTexture(glassId::toString, glass));
            return new Split(solidId, glassId);
        } catch (Exception e) {
            LOGGER.warn("Could not split the glass out of {}", texture, e);
            return new Split(texture, null);
        }
    }

    /**
     * How a vehicle's glass looks, whatever its texture paints it (2026-12-03, the user: "make the glass clear for the
     * chinook and dark tinted for the FSV"). The CH-47's skin painted its windows near-black and its cabin boxes a
     * grey-blue; the FSV-6's were a pale, milky white-green that read as frosted, worse under a shader pack.
     */
    public enum GlassStyle {
        /** As the texture paints it. */
        AS_PAINTED,
        /** Clear: a faint cool sheen, most of what is behind it showing; the painted streaks a little brighter. */
        CLEAR,
        /** Dark tinted: one even smoked grey, see-through, with no streaks (the user, 2026-12-03). */
        TINTED
    }

    /** The glass each vehicle has, by its data id. */
    public static GlassStyle style(String vehicleId) {
        return switch (vehicleId) {
            case "ch47" -> GlassStyle.CLEAR;
            case "truck" -> GlassStyle.TINTED;
            default -> GlassStyle.AS_PAINTED;
        };
    }

    private static final Map<String, Identifier> STYLED = new ConcurrentHashMap<>();
    /** The restyled glass is kept at most this many texels across. */
    private static final int MAX_SIZE = 2048;

    /**
     * The texture's glass (its partly transparent pixels) restyled, and nothing else (to draw only glass with): from
     * the glass copy {@link #split} gives for a vehicle's box glass, or from a whole skin for a mesh's glass parts. The
     * texture itself for {@link GlassStyle#AS_PAINTED}, or when it can't be read.
     */
    public static Identifier styled(Identifier texture, GlassStyle style) {
        if (style == GlassStyle.AS_PAINTED) {
            return texture;
        }
        return STYLED.computeIfAbsent(texture + "#" + style, key -> restyle(texture, style));
    }

    private static Identifier restyle(Identifier texture, GlassStyle style) {
        NativeImage image = read(texture);
        if (image == null) {
            return texture;
        }
        try (image) {
            int width = image.getWidth();
            int height = image.getHeight();
            // The streaks are told apart by how bright they are against the rest of the glass.
            int dimmest = 255;
            int brightest = 0;
            for (int y = 0; y < height; y++) {
                for (int x = 0; x < width; x++) {
                    int argb = image.getPixel(x, y);
                    int alpha = argb >>> 24;
                    if (alpha > 0 && alpha < 255) {
                        int lum = luminance(argb);
                        dimmest = Math.min(dimmest, lum);
                        brightest = Math.max(brightest, lum);
                    }
                }
            }
            if (brightest < dimmest) {
                return texture;
            }
            // Only the glass is kept (it is all that is drawn with this texture), at most MAX_SIZE across: the CH-47's
            // skin is 4096 square, and a full copy of it for its windows would be 64 MiB. A texel of the copy is glass
            // if any pixel it stands for is, coloured by the brightest of them.
            int step = 1;
            while (Math.max(width, height) / step > MAX_SIZE) {
                step *= 2;
            }
            float range = Math.max(1, brightest - dimmest);
            NativeImage out = new NativeImage(width / step, height / step, true);
            for (int y = 0; y < height / step; y++) {
                for (int x = 0; x < width / step; x++) {
                    float streak = -1.0F;
                    for (int dy = 0; dy < step; dy++) {
                        for (int dx = 0; dx < step; dx++) {
                            int argb = image.getPixel(x * step + dx, y * step + dy);
                            int alpha = argb >>> 24;
                            if (alpha > 0 && alpha < 255) {
                                streak = Math.max(streak, (luminance(argb) - dimmest) / range);
                            }
                        }
                    }
                    out.setPixel(x, y, streak < 0.0F ? 0 : style == GlassStyle.CLEAR ? clear(streak) : tinted(streak));
                }
            }
            String key = texture.getNamespace() + "_" + texture.getPath().replace('/', '_').replace(".png", "")
                    + "_" + style.name().toLowerCase(java.util.Locale.ROOT);
            Identifier id = Reference.id("dynamic/vehicle_glass_style/" + key);
            Minecraft.getInstance().getTextureManager().register(id, new DynamicTexture(id::toString, out));
            return id;
        } catch (Exception e) {
            LOGGER.warn("Could not restyle the glass of {}", texture, e);
            return texture;
        }
    }

    /**
     * Clear glass: about a tenth opaque, a cool grey; the streaks to about a quarter, nearly white. (A sixth of a pale
     * grey read milky on the CH-47's cockpit by day under Photon.)
     */
    private static int clear(float streak) {
        return argb(Math.round(26 + 40 * streak), mix(170, 236, streak), mix(186, 244, streak), mix(196, 248, streak));
    }

    /**
     * Smoked glass: about three fifths opaque, near-black grey-green, the same all over. (The painted streak was kept as a
     * lighter stripe at first; the user wanted it gone, "just keep it clear dark tinted", 2026-12-03.)
     */
    private static int tinted(float streak) {
        return argb(150, 14, 19, 22);
    }

    private static int mix(int a, int b, float t) {
        return Math.round(a + (b - a) * t);
    }

    private static int argb(int a, int r, int g, int b) {
        return a << 24 | r << 16 | g << 8 | b;
    }

    private static int luminance(int argb) {
        return (((argb >> 16) & 0xFF) * 3 + ((argb >> 8) & 0xFF) * 6 + (argb & 0xFF)) / 10;
    }

    /** A copy of the texture's pixels: from the resource pack, or from a texture made at runtime (a paint job). */
    @Nullable
    static NativeImage read(Identifier texture) {
        Minecraft minecraft = Minecraft.getInstance();
        var resource = minecraft.getResourceManager().getResource(texture);
        if (resource.isPresent()) {
            try (InputStream in = resource.get().open()) {
                return NativeImage.read(in);
            } catch (Exception e) {
                LOGGER.warn("Could not read {}", texture, e);
                return null;
            }
        }
        if (minecraft.getTextureManager().getTexture(texture) instanceof DynamicTexture dynamic && dynamic.getPixels() != null) {
            NativeImage pixels = dynamic.getPixels();
            NativeImage copy = new NativeImage(pixels.getWidth(), pixels.getHeight(), false);
            copy.copyFrom(pixels);
            return copy;
        }
        return null;
    }
}
