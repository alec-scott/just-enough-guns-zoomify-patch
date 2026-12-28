package ttv.migami.jeg.vehicle.client.render;

import com.geckolib.renderer.base.RenderPassInfo;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.pipeline.DepthStencilState;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.platform.CompareOp;
import com.mojang.blaze3d.pipeline.ColorTargetState;
import com.mojang.blaze3d.pipeline.BlendFunction;
import com.mojang.blaze3d.shaders.UniformType;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.blaze3d.vertex.VertexFormatElement;
import java.util.function.Function;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import net.irisshaders.iris.uniforms.CapturedRenderingState;
import net.irisshaders.iris.vertices.views.QuadView;
import com.mojang.blaze3d.vertex.BufferBuilder;
import java.lang.invoke.VarHandle;
import net.irisshaders.iris.vertices.NormI8;
import net.irisshaders.iris.vertices.ImmediateState;
import net.irisshaders.iris.vertices.IrisVertexFormats;
import net.irisshaders.iris.vertices.NormalHelper;
import org.joml.Vector3f;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.renderer.rendertype.RenderSetup;
import net.minecraft.util.Util;
import ttv.migami.jeg.mixin.cabin.CabinGlassRenderTypeInvoker;
import ttv.migami.jeg.vehicle.cabin.CabinMath;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.Identifier;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import ttv.migami.jeg.Reference;

/**
 * A vehicle's curved skin, drawn as smooth-shaded quads on its GeckoLib bones. GeckoLib draws only boxes (it reads a
 * model's {@code poly_mesh} but never draws it), so a vehicle that must look curved (the Chinook, the user's request of
 * 2026-11-21) keeps its boxes for the parts that are boxes and has the rest drawn from a mesh here.
 * <p>
 * The mesh file ({@code assets/<ns>/models/mesh/<id>.bin}, written by the vehicle's generator, e.g.
 * design/chinook/mesh.py) holds parts, each riding one bone: its vertices are in the model's space (blocks, the frame
 * GeckoLib draws the bone's boxes in), so the bone's own transform moves them exactly as it moves its boxes (rotors
 * turn, the ramp swings, the door slides). Little-endian: "JMSH", version 1, the part count, then per part the bone's
 * name (u16 length, UTF-8), a kind (0 opaque, 1 glass, 2 opaque but only seen from inside or close by: linings), the
 * quad count, and per quad four vertices of x, y, z, u, v,
 * nx, ny, nz (floats).
 */
public final class VehicleMesh {
    private static final Logger LOGGER = LogManager.getLogger(Reference.MOD_ID + ".VehicleMesh");
    private static final Map<Identifier, VehicleMesh> CACHE = new ConcurrentHashMap<>();
    private static final int FLOATS_PER_VERTEX = 8;
    private static final VehicleMesh EMPTY = new VehicleMesh(List.of());

    // Seen from inside, the panes must leave the scene depth intact for the later weather pass.
    private static final RenderPipeline WEATHER_GLASS = weatherGlassPipeline();
    private static final Function<Identifier, RenderType> WEATHER_GLASS_TYPE = Util.memoize(texture ->
            CabinGlassRenderTypeInvoker.jeg$create("vehicle_weather_glass", RenderSetup.builder(WEATHER_GLASS)
                    .withTexture("Sampler0", texture).useLightmap().useOverlay().sortOnUpload().createRenderSetup()));

    private static RenderPipeline weatherGlassPipeline() {
        // Iris rewrites live pipeline formats when shaders change. Start from vanilla's entity definition.
        var pipeline = RenderPipeline.builder()
                .withLocation(Reference.id("pipeline/vehicle_weather_glass"))
                .withVertexShader("core/entity").withFragmentShader("core/entity")
                .withUniform("DynamicTransforms", UniformType.UNIFORM_BUFFER)
                .withUniform("Projection", UniformType.UNIFORM_BUFFER)
                .withUniform("Fog", UniformType.UNIFORM_BUFFER)
                .withUniform("Lighting", UniformType.UNIFORM_BUFFER)
                .withSampler("Sampler0").withSampler("Sampler2").withSampler("Sampler1")
                .withVertexFormat(DefaultVertexFormat.ENTITY, VertexFormat.Mode.QUADS)
                .withShaderDefine("ALPHA_CUTOUT", 0.1F).withShaderDefine("PER_FACE_LIGHTING")
                .withColorTargetState(new ColorTargetState(BlendFunction.TRANSLUCENT)).withCull(false)
                .withDepthStencilState(new DepthStencilState(CompareOp.LESS_THAN_OR_EQUAL, false))
                .build();
        if (FabricLoader.getInstance().isModLoaded("iris")) {
            IrisWeatherGlassCompat.register(pipeline);
        }
        return pipeline;
    }

    private record Part(String bone, boolean glass, boolean inside, float[] data) {}

    private final List<Part> parts;

    private VehicleMesh(List<Part> parts) {
        this.parts = parts;
    }

    /** The mesh at {@code id} (read once; an empty mesh if it is missing or broken, with a warning). */
    public static VehicleMesh get(Identifier id) {
        return CACHE.computeIfAbsent(id, VehicleMesh::read);
    }

    /**
     * Draws every part on its bone in this render pass, with {@code texture}: opaque parts in the cutout pass (lit and
     * shadowed by shader packs as the boxes are), glass in the translucent one. Linings are drawn only when {@code near}
     * (the camera close enough to see inside), which halves the cost of a vehicle seen from afar. The glass parts are
     * drawn with {@code glassTexture}.
     */
    public void attach(RenderPassInfo<?> pass, Identifier texture, Identifier glassTexture, boolean near) {
        this.attach(pass, texture, glassType(pass, glassTexture, near), near);
    }

    static RenderType glassType(RenderPassInfo<?> pass, Identifier texture, boolean near) {
        if (near && pass.renderState() instanceof VehicleRenderState state && state.vehicle != null) {
            var vehicle = state.vehicle;
            float tick = net.minecraft.util.Mth.clamp(state.ageInTicks - vehicle.tickCount, 0.0F, 1.0F);
            if (vehicle.level().getRainLevel(tick) > 0) {
                var local = CabinMath.toLocal(vehicle.localToWorld(tick), pass.cameraState().pos);
                if (ttv.migami.jeg.vehicle.cabin.CabinWeather.volumes(vehicle).stream().anyMatch(box -> box.contains(local))) {
                    return WEATHER_GLASS_TYPE.apply(texture);
                }
            }
        }
        return RenderTypes.entityTranslucent(texture);
    }

    public void attach(RenderPassInfo<?> pass, Identifier texture, RenderType glass, boolean near) {
        RenderType opaque = RenderTypes.entityCutout(texture);
        int light = pass.packedLight();
        int colour = pass.renderColor();
        for (Part part : this.parts) {
            if (part.inside() && !near) {
                continue;
            }
            pass.model().getBone(part.bone()).ifPresent(bone -> addPart(pass, bone, part, part.glass() ? glass : opaque, light, colour));
        }
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private static void addPart(RenderPassInfo pass, com.geckolib.cache.model.GeoBone bone, Part part, RenderType type, int light, int colour) {
        pass.addPerBoneRender(bone, (info, drawn, out) -> out.submitCustomGeometry(((RenderPassInfo<?>) info).poseStack(), type,
                (pose, buffer) -> emit(pose, buffer, part.data(), light, colour, pass.renderState() instanceof VehicleRenderState state
                        && state.vehicle instanceof ttv.migami.jeg.vehicle.entity.Ac130Entity && !part.glass())));
    }

    private static void emit(PoseStack.Pose pose, VertexConsumer buffer, float[] data, int light, int colour, boolean batch) {
        VertexConsumer target = batch ? batchAc130(buffer) : buffer;
        if (target != buffer) {
            try {
                ((EntityBatch) target).mesh(pose.pose(), data, light, colour);
            } finally {
                flushAc130(target);
            }
            return;
        }
        for (int i = 0; i < data.length; i += FLOATS_PER_VERTEX) {
            buffer.addVertex(pose, data[i], data[i + 1], data[i + 2])
                    .setColor(colour)
                    .setUv(data[i + 3], data[i + 4])
                    .setOverlay(OverlayTexture.NO_OVERLAY)
                    .setLight(light)
                    .setNormal(pose, data[i + 5], data[i + 6], data[i + 7]);
        }
    }

    private static boolean batchAvailable = matches("iris", "1.11.4+mc26.1.2")
            && matches("sodium", "0.9.1+mc26.1.2") && ByteOrder.nativeOrder() == ByteOrder.LITTLE_ENDIAN;

    private static boolean matches(String mod, String version) {
        return FabricLoader.getInstance().getModContainer(mod)
                .map(container -> version.equals(container.getMetadata().getVersion().getFriendlyString())).orElse(false);
    }

    static VertexConsumer batchAc130(VertexConsumer buffer) {
        if (!batchAvailable) return buffer;
        try {
            return EntityBatch.begin(buffer);
        } catch (LinkageError | SecurityException error) {
            batchAvailable = false;
            LOGGER.warn("AC-130 bulk vertex writer unavailable", error);
            return buffer;
        }
    }

    static void flushAc130(VertexConsumer buffer) {
        if (buffer instanceof EntityBatch batch) batch.finish();
    }

    // Sodium is runtime-only. Use its public bulk writer only for an exact Iris entity layout,
    // never through wrappers (outlines, glint, etc.) or with a pending partially written quad.
    private static final class EntityBatch implements VertexConsumer {
        private static final int STRIDE = 56;
        private static final VertexFormat FORMAT = IrisVertexFormats.ENTITY;
        private static final VarHandle LAYOUT = field("format", VertexFormat.class);
        private static final VarHandle MODE = field("mode", VertexFormat.Mode.class);
        private static final VarHandle PENDING = field("iris$vertexCount", int.class);
        private static final MethodHandle PUSH = writer();

        private static VarHandle field(String name, Class<?> type) {
            try {
                return MethodHandles.privateLookupIn(BufferBuilder.class, MethodHandles.lookup())
                        .findVarHandle(BufferBuilder.class, name, type);
            } catch (ReflectiveOperationException e) {
                return null;
            }
        }
        private static final EntityBatch BATCH = new EntityBatch();
        private final ByteBuffer bytes = ByteBuffer.allocateDirect(1024 * STRIDE).order(ByteOrder.nativeOrder());
        private final long base = MemoryUtil.memAddress(bytes);
        private static final int WORDS = STRIDE / Integer.BYTES;
        private final java.nio.IntBuffer upload = bytes.asIntBuffer();
        private final int[] vertices = new int[upload.capacity()];
        private final Quad quad = new Quad();
        private final Map<float[], Basis> bases = new java.util.WeakHashMap<>();

        private final class Quad implements QuadView {
            int start;
            public float x(int i) { return Float.intBitsToFloat(vertices[start + i * WORDS]); }
            public float y(int i) { return Float.intBitsToFloat(vertices[start + i * WORDS + 1]); }
            public float z(int i) { return Float.intBitsToFloat(vertices[start + i * WORDS + 2]); }
            public float u(int i) { return Float.intBitsToFloat(vertices[start + i * WORDS + 4]); }
            public float v(int i) { return Float.intBitsToFloat(vertices[start + i * WORDS + 5]); }
        }

        private record Basis(org.joml.Matrix3f transform, int[] attributes) {}
        private final org.joml.Matrix3f linear = new org.joml.Matrix3f();

        // Translation changes vertex positions but cancels out of face edges and UV derivatives.
        private void mesh(org.joml.Matrix4f matrix, float[] data, int light, int colour) {
            Basis basis = bases.computeIfAbsent(data, key -> new Basis(new org.joml.Matrix3f().zero(),
                    new int[key.length / FLOATS_PER_VERTEX]));
            matrix.get3x3(linear);
            boolean reuse = linear.equals(basis.transform);
            Vector3f xyz = new Vector3f();
            for (int i = 0; i < data.length; i += FLOATS_PER_VERTEX) {
                matrix.transformPosition(data[i], data[i + 1], data[i + 2], xyz);
                write(xyz.x, xyz.y, xyz.z, colour, data[i + 3], data[i + 4], OverlayTexture.NO_OVERLAY, light);
                if ((count & 3) != 0) continue;
                int index = i / FLOATS_PER_VERTEX - 3;
                if (reuse) {
                    complete(basis.attributes, index);
                } else {
                    calculate(basis.attributes, index);
                }
            }
            basis.transform.set(linear);
        }

        private final Vector3f normal = new Vector3f();
        private VertexConsumer buffer;
        private int count;
        private long ids;
        private boolean logged;

        private static MethodHandle writer() {
            try {
                Class<?> api = Class.forName("net.caffeinemc.mods.sodium.api.vertex.buffer.VertexBufferWriter");
                if (!api.isAssignableFrom(com.mojang.blaze3d.vertex.BufferBuilder.class)) return null;
                return MethodHandles.publicLookup().findVirtual(api, "push",
                        MethodType.methodType(void.class, MemoryStack.class, long.class, int.class, VertexFormat.class));
            } catch (ReflectiveOperationException e) {
                return null;
            }
        }

        static VertexConsumer begin(VertexConsumer buffer) {
            if (PUSH == null || LAYOUT == null || MODE == null || PENDING == null || BATCH.buffer != null
                    || !(buffer instanceof BufferBuilder) || !ImmediateState.isRenderingLevel
                    || MODE.get(buffer) != VertexFormat.Mode.QUADS || (int) PENDING.get(buffer) != 0
                    || LAYOUT.get(buffer) != FORMAT || FORMAT.getVertexSize() != STRIDE
                    || FORMAT.getOffset(VertexFormatElement.POSITION) != 0
                    || FORMAT.getOffset(VertexFormatElement.COLOR) != 12
                    || FORMAT.getOffset(VertexFormatElement.UV0) != 16
                    || FORMAT.getOffset(VertexFormatElement.UV1) != 24
                    || FORMAT.getOffset(VertexFormatElement.UV2) != 28
                    || FORMAT.getOffset(VertexFormatElement.NORMAL) != 32
                    || FORMAT.getOffset(IrisVertexFormats.ENTITY_ID_ELEMENT) != 36
                    || FORMAT.getOffset(IrisVertexFormats.MID_TEXTURE_ELEMENT) != 44
                    || FORMAT.getOffset(IrisVertexFormats.TANGENT_ELEMENT) != 52) return buffer;
            var state = CapturedRenderingState.INSTANCE;
            BATCH.ids = (state.getCurrentRenderedEntity() & 65535L)
                    | ((state.getCurrentRenderedBlockEntity() & 65535L) << 16)
                    | ((state.getCurrentRenderedItem() & 65535L) << 32);
            BATCH.buffer = buffer;
            return BATCH;
        }

        private void finish() {
            try {
                flush();
            } finally {
                buffer = null;
                count = 0;
            }
        }

        private void flush() {
            if (count == 0) return;
            try (MemoryStack stack = MemoryStack.stackPush()) {
                upload.put(0, vertices, 0, count * WORDS);
                PUSH.invoke(buffer, stack, base, count, FORMAT);
                if (!logged) {
                    logged = true;
                    LOGGER.info("AC-130 Iris entity batch active ({} vertices)", count);
                }
                count = 0;
            } catch (Throwable error) {
                throw new IllegalStateException("Could not submit entity quads", error);
            }
        }

        @Override
        public void addVertex(float x, float y, float z, int colour, float u, float v, int overlay, int light,
                              float nx, float ny, float nz) {
            write(x, y, z, colour, u, v, overlay, light);
            if ((count & 3) == 0) calculate(scratch, 0);
        }

        private void write(float x, float y, float z, int colour, float u, float v, int overlay, int light) {
            int pos = count++ * WORDS;
            vertices[pos] = Float.floatToRawIntBits(x);
            vertices[pos + 1] = Float.floatToRawIntBits(y);
            vertices[pos + 2] = Float.floatToRawIntBits(z);
            vertices[pos + 3] = net.minecraft.util.ARGB.toABGR(colour);
            vertices[pos + 4] = Float.floatToRawIntBits(u);
            vertices[pos + 5] = Float.floatToRawIntBits(v);
            vertices[pos + 6] = overlay;
            vertices[pos + 7] = light;
            vertices[pos + 9] = (int) ids;
            vertices[pos + 10] = (int) (ids >>> 32);
        }

        private final int[] scratch = new int[4];

        private void calculate(int[] attributes, int index) {
            quad.start = (count - 4) * WORDS;
            NormalHelper.computeFaceNormal(normal, quad);
            attributes[index] = NormI8.pack(normal, 0F);
            attributes[index + 1] = Float.floatToRawIntBits((quad.u(0) + quad.u(1) + quad.u(2) + quad.u(3)) * .25F);
            attributes[index + 2] = Float.floatToRawIntBits((quad.v(0) + quad.v(1) + quad.v(2) + quad.v(3)) * .25F);
            attributes[index + 3] = NormalHelper.computeTangent(normal.x, normal.y, normal.z, quad);
            complete(attributes, index);
        }

        private void complete(int[] attributes, int index) {
            for (int i = (count - 4) * WORDS; i < count * WORDS; i += WORDS) {
                vertices[i + 8] = attributes[index];
                vertices[i + 11] = attributes[index + 1];
                vertices[i + 12] = attributes[index + 2];
                vertices[i + 13] = attributes[index + 3];
            }
            if (count * WORDS == vertices.length) flush();
        }

        public VertexConsumer addVertex(float x, float y, float z) { flush(); return buffer.addVertex(x, y, z); }
        public VertexConsumer setColor(int colour) { return buffer.setColor(colour); }
        public VertexConsumer setColor(int r, int g, int b, int a) { return buffer.setColor(r, g, b, a); }
        public VertexConsumer setUv(float u, float v) { return buffer.setUv(u, v); }
        public VertexConsumer setUv1(int u, int v) { return buffer.setUv1(u, v); }
        public VertexConsumer setUv2(int u, int v) { return buffer.setUv2(u, v); }
        public VertexConsumer setNormal(float x, float y, float z) { return buffer.setNormal(x, y, z); }
        public VertexConsumer setLineWidth(float width) { return buffer.setLineWidth(width); }
    }

    private static VehicleMesh read(Identifier id) {
        var resource = Minecraft.getInstance().getResourceManager().getResource(id);
        if (resource.isEmpty()) {
            LOGGER.warn("No vehicle mesh at {}", id);
            return EMPTY;
        }
        try (InputStream in = resource.get().open()) {
            ByteBuffer buffer = ByteBuffer.wrap(new DataInputStream(in).readAllBytes()).order(ByteOrder.LITTLE_ENDIAN);
            byte[] magic = new byte[4];
            buffer.get(magic);
            if (!"JMSH".equals(new String(magic, StandardCharsets.US_ASCII)) || buffer.getInt() != 1) {
                LOGGER.warn("{} is not a version 1 vehicle mesh", id);
                return EMPTY;
            }
            int count = buffer.getInt();
            List<Part> parts = new ArrayList<>(count);
            for (int p = 0; p < count; p++) {
                byte[] name = new byte[Short.toUnsignedInt(buffer.getShort())];
                buffer.get(name);
                byte kind = buffer.get();
                int quads = buffer.getInt();
                float[] data = new float[quads * 4 * FLOATS_PER_VERTEX];
                buffer.asFloatBuffer().get(data);
                buffer.position(buffer.position() + data.length * Float.BYTES);
                parts.add(new Part(new String(name, StandardCharsets.UTF_8), kind == 1, kind == 2, data));
            }
            return new VehicleMesh(List.copyOf(parts));
        } catch (IOException | RuntimeException e) {
            LOGGER.warn("Could not read the vehicle mesh {}", id, e);
            return EMPTY;
        }
    }
}
