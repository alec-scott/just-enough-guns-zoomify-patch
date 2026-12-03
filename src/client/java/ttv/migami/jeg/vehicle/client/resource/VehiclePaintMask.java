package ttv.migami.jeg.vehicle.client.resource;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.ResourceManager;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jetbrains.annotations.Nullable;
import ttv.migami.jeg.Reference;

/**
 * Which pixels of a vehicle texture belong to parts that keep their own finish when the vehicle is dyed: rotors, glass,
 * guns, rocket pods, landing gear. A vehicle lists those parts (model bones, each with everything attached to it) in
 * {@code assets/<ns>/vehicle_paint/<vehicle>.json} as {@code "unpainted_parts"}; every texture pixel any of their faces
 * samples is masked off. Where a part is modelled inside a bone that is otherwise paintwork (a rocket pod hung from
 * a stub wing), {@code "unpainted_cubes"} masks just that bone's own cubes lying wholly below a height:
 * {@code {"bone": "bone19", "max_top": 40.9}} (model pixels). Without that file the whole texture may take paint.
 * <p>
 * A vehicle whose factory finish is itself a strong colour (the TOM-6's and the bulldozer's yellow, which the repaint
 * took for markings and left alone) names it: {@code "factory_paint": {"hue": 44, "range": 12}} (degrees), and texels of
 * that hue count as paint however saturated ({@link #factoryHue}).
 * <p>
 * A texture that is not laid out on GeckoLib boxes (the Chinook's curved skin, an atlas written by design/chinook/mesh.py)
 * gives its mask as an image instead: {@code assets/<ns>/vehicle_paint/<texture name>_mask.png}, white where the texture
 * takes paint and black where it keeps its finish (scaled to the texture if the sizes differ).
 */
public final class VehiclePaintMask {
    private static final Logger LOGGER = LogManager.getLogger(Reference.MOD_ID + ".VehiclePaint");

    private VehiclePaintMask() {}

    /**
     * Pixels (row-major, {@code width * height}) that must not take paint, or null when the vehicle masks nothing.
     *
     * @param texture the texture being painted, {@code textures/<path>.png}; its model is {@code geckolib/models/<path>.geo.json}
     */
    @Nullable
    public static boolean[] unpainted(ResourceManager resources, Identifier texture, String vehicle, int width, int height) {
        boolean[] image = imageMask(resources, texture, width, height);
        boolean[] parts = partsMask(resources, texture, vehicle, width, height);
        if (image == null || parts == null) {
            return image != null ? image : parts;
        }
        for (int i = 0; i < image.length; i++) {
            image[i] |= parts[i];
        }
        return image;
    }

    /**
     * The vehicle's factory paint hue and how far from it a texel may lie, both as fractions of the colour wheel, from
     * {@code "factory_paint"} in its {@code vehicle_paint/<vehicle>.json}; null when it names none.
     */
    public static float @Nullable [] factoryHue(ResourceManager resources, Identifier texture, String vehicle) {
        Identifier config = Identifier.fromNamespaceAndPath(texture.getNamespace(), "vehicle_paint/" + vehicle + ".json");
        try {
            JsonObject json = read(resources, config);
            if (json == null || !json.has("factory_paint")) {
                return null;
            }
            JsonObject paint = json.getAsJsonObject("factory_paint");
            return new float[] {paint.get("hue").getAsFloat() / 360.0F, paint.get("range").getAsFloat() / 360.0F};
        } catch (Exception e) {
            LOGGER.warn("Could not read the factory paint for {} from {}", vehicle, config, e);
            return null;
        }
    }

    /** The texture's own mask image ({@code vehicle_paint/<name>_mask.png}): true where it is dark. Null without one. */
    @Nullable
    private static boolean[] imageMask(ResourceManager resources, Identifier texture, int width, int height) {
        String path = texture.getPath();
        String name = path.substring(path.lastIndexOf('/') + 1).replace(".png", "");
        Identifier id = Identifier.fromNamespaceAndPath(texture.getNamespace(), "vehicle_paint/" + name + "_mask.png");
        var resource = resources.getResource(id);
        if (resource.isEmpty()) {
            return null;
        }
        try (var in = resource.get().open(); var image = com.mojang.blaze3d.platform.NativeImage.read(in)) {
            boolean[] mask = new boolean[width * height];
            int iw = image.getWidth();
            int ih = image.getHeight();
            for (int y = 0; y < height; y++) {
                int sy = Math.min(ih - 1, y * ih / height);
                for (int x = 0; x < width; x++) {
                    int sx = Math.min(iw - 1, x * iw / width);
                    // Any channel of the grey mask: under half is "keeps its finish".
                    mask[y * width + x] = (image.getPixel(sx, sy) & 0xFF) < 128;
                }
            }
            return mask;
        } catch (Exception e) {
            LOGGER.warn("Could not read the paint mask image {}", id, e);
            return null;
        }
    }

    @Nullable
    private static boolean[] partsMask(ResourceManager resources, Identifier texture, String vehicle, int width, int height) {
        Identifier config = Identifier.fromNamespaceAndPath(texture.getNamespace(), "vehicle_paint/" + vehicle + ".json");
        String path = texture.getPath();
        if (!path.startsWith("textures/") || !path.endsWith(".png")) {
            return null;
        }
        Identifier model = Identifier.fromNamespaceAndPath(texture.getNamespace(),
                "geckolib/models/" + path.substring("textures/".length(), path.length() - ".png".length()) + ".geo.json");
        try {
            JsonObject configJson = read(resources, config);
            JsonObject modelJson = read(resources, model);
            if (configJson == null || modelJson == null) {
                return null;
            }
            List<String> parts = new ArrayList<>();
            if (configJson.has("unpainted_parts")) {
                for (JsonElement part : configJson.getAsJsonArray("unpainted_parts")) {
                    parts.add(part.getAsString());
                }
            }
            Map<String, Double> below = new HashMap<>();
            if (configJson.has("unpainted_cubes")) {
                for (JsonElement entry : configJson.getAsJsonArray("unpainted_cubes")) {
                    JsonObject rule = entry.getAsJsonObject();
                    below.put(rule.get("bone").getAsString(), rule.get("max_top").getAsDouble());
                }
            }
            return mask(modelJson, parts, below, width, height);
        } catch (Exception e) {
            LOGGER.warn("Could not read the paint mask for {} from {} and {}", vehicle, config, model, e);
            return null;
        }
    }

    @Nullable
    private static JsonObject read(ResourceManager resources, Identifier id) throws Exception {
        var resource = resources.getResource(id);
        if (resource.isEmpty()) {
            return null;
        }
        try (Reader reader = new InputStreamReader(resource.get().open(), StandardCharsets.UTF_8)) {
            return JsonParser.parseReader(reader).getAsJsonObject();
        }
    }

    /** Masks every pixel the named bones (and the bones attached to them) sample. Exposed for checks. */
    public static boolean[] mask(JsonObject model, List<String> parts, int width, int height) {
        return mask(model, parts, Map.of(), width, height);
    }

    /**
     * As {@link #mask(JsonObject, List, int, int)}, and also the cubes of each bone in {@code below} whose top lies at or
     * under the given height.
     */
    public static boolean[] mask(JsonObject model, List<String> parts, Map<String, Double> below, int width, int height) {
        JsonObject geometry = model.getAsJsonArray("minecraft:geometry").get(0).getAsJsonObject();
        JsonObject description = geometry.getAsJsonObject("description");
        double scaleX = width / description.get("texture_width").getAsDouble();
        double scaleY = height / description.get("texture_height").getAsDouble();

        Map<String, JsonObject> bones = new HashMap<>();
        Map<String, List<String>> children = new HashMap<>();
        for (JsonElement element : geometry.getAsJsonArray("bones")) {
            JsonObject bone = element.getAsJsonObject();
            String name = bone.get("name").getAsString();
            bones.put(name, bone);
            if (bone.has("parent")) {
                children.computeIfAbsent(bone.get("parent").getAsString(), key -> new ArrayList<>()).add(name);
            }
        }

        Set<String> masked = new HashSet<>();
        ArrayDeque<String> queue = new ArrayDeque<>(parts);
        while (!queue.isEmpty()) {
            String name = queue.poll();
            if (masked.add(name)) {
                queue.addAll(children.getOrDefault(name, List.of()));
            }
        }

        boolean[] mask = new boolean[width * height];
        Set<String> touched = new HashSet<>(masked);
        touched.addAll(below.keySet());
        for (String name : touched) {
            JsonObject bone = bones.get(name);
            if (bone == null) {
                LOGGER.warn("Paint mask names a part the model does not have: {}", name);
                continue;
            }
            JsonArray cubes = bone.getAsJsonArray("cubes");
            if (cubes == null) {
                continue;
            }
            boolean whole = masked.contains(name);
            Double maxTop = below.get(name);
            for (JsonElement cubeElement : cubes) {
                JsonObject cube = cubeElement.getAsJsonObject();
                if (!whole) {
                    double top = cube.getAsJsonArray("origin").get(1).getAsDouble() + cube.getAsJsonArray("size").get(1).getAsDouble();
                    if (maxTop == null || top > maxTop) {
                        continue;
                    }
                }
                JsonElement uv = cube.get("uv");
                if (uv == null) {
                    continue;
                }
                if (uv.isJsonObject()) {
                    // Per-face UVs: each face samples its own rectangle (a negative size flips it).
                    for (var face : uv.getAsJsonObject().entrySet()) {
                        JsonObject faceUv = face.getValue().getAsJsonObject();
                        JsonArray at = faceUv.getAsJsonArray("uv");
                        JsonArray size = faceUv.getAsJsonArray("uv_size");
                        double u = at.get(0).getAsDouble();
                        double v = at.get(1).getAsDouble();
                        double w = size == null ? 0.0D : size.get(0).getAsDouble();
                        double h = size == null ? 0.0D : size.get(1).getAsDouble();
                        fill(mask, width, height, u, v, u + w, v + h, scaleX, scaleY);
                    }
                } else if (uv.isJsonArray()) {
                    // Box UV: the cube's six faces unfold into a (2d + 2w) by (d + h) block.
                    JsonArray size = cube.getAsJsonArray("size");
                    double w = Math.floor(size.get(0).getAsDouble());
                    double h = Math.floor(size.get(1).getAsDouble());
                    double d = Math.floor(size.get(2).getAsDouble());
                    double u = uv.getAsJsonArray().get(0).getAsDouble();
                    double v = uv.getAsJsonArray().get(1).getAsDouble();
                    fill(mask, width, height, u, v, u + 2.0D * (d + w), v + d + h, scaleX, scaleY);
                }
            }
        }
        return mask;
    }

    private static void fill(boolean[] mask, int width, int height, double u0, double v0, double u1, double v1, double scaleX, double scaleY) {
        int x0 = (int) Math.floor(Math.min(u0, u1) * scaleX);
        int y0 = (int) Math.floor(Math.min(v0, v1) * scaleY);
        // A zero-width face still samples one texel column or row.
        int x1 = Math.max(x0 + 1, (int) Math.ceil(Math.max(u0, u1) * scaleX));
        int y1 = Math.max(y0 + 1, (int) Math.ceil(Math.max(v0, v1) * scaleY));
        for (int y = Math.max(0, y0); y < Math.min(height, y1); y++) {
            for (int x = Math.max(0, x0); x < Math.min(width, x1); x++) {
                mask[y * width + x] = true;
            }
        }
    }
}
