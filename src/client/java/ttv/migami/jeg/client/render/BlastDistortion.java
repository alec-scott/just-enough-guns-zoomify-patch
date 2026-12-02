package ttv.migami.jeg.client.render;

import com.mojang.blaze3d.buffers.GpuBuffer;
import com.mojang.blaze3d.buffers.Std140Builder;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.shaders.UniformType;
import com.mojang.blaze3d.systems.CommandEncoder;
import com.mojang.blaze3d.systems.RenderPass;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.FilterMode;
import java.util.OptionalInt;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MappableRingBuffer;
import net.minecraft.client.renderer.RenderPipelines;
import org.joml.Matrix4f;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import ttv.migami.jeg.Reference;

/**
 * The shock front of a big blast seen as it is in footage: the air it compresses bends the light, so the scene behind
 * the front is displaced in a thin, sharp ring that races out from the fireball and sweeps over the camera with the jolt
 * and the boom.
 * <p>
 * A screen-space pass on the finished frame, run after the level (shader packs' composites included) and before the GUI
 * (GameRendererBlastDistortionMixin), so it looks the same under Iris and Photon as with shaders off. Per pixel the
 * shader traces the view ray against each front's sphere and turns it by the gradient of the compressed layer's column
 * density there: strongest along the limb, a faint magnifying lens across the face. Over it lies the white of the
 * compressed air condensing just behind the front (a Wilson cloud), cloudy, thickest along the limb and near the ground,
 * and swept outward with the front until it thins away. The hand is left alone (the level's
 * depth is cleared before the hand is drawn, so anything in front of the far plane at this point is the hand); the
 * level's own depth is copied just before that clear, so a wall or hill nearer than the front hides it.
 * Costs nothing while no front is live; with one, a full-frame copy and one full-screen pass.
 */
public final class BlastDistortion {
    private static final Logger LOGGER = LoggerFactory.getLogger("jeg/BlastDistortion");
    private static final int MAX_FRONTS = 4;
    /** Two mat4, one vec4 of counts, six vec4 per front. */
    private static final int UBO_SIZE = 64 * 2 + 16 + MAX_FRONTS * 96;
    private static final RenderPipeline PIPELINE = RenderPipeline.builder(RenderPipelines.POST_PROCESSING_SNIPPET)
            .withLocation(Reference.id("pipeline/blast_distortion"))
            .withVertexShader("core/screenquad")
            .withFragmentShader(Reference.id("post/blast_distortion"))
            .withSampler("InSampler")
            .withSampler("DepthSampler")
            .withSampler("SceneDepthSampler")
            .withUniform("BlastInfo", UniformType.UNIFORM_BUFFER)
            .build();
    private static final float[] FRONTS = new float[MAX_FRONTS * 24];
    private static final Matrix4f VIEW_PROJ = new Matrix4f();
    private static final Matrix4f INV_VIEW_PROJ = new Matrix4f();
    private static TextureTarget scene;
    private static MappableRingBuffer ubo;
    /** Off after a failure (a shader that would not compile, a driver refusing the copy): the blast still draws without it. */
    private static boolean broken;
    /** The level's depth was kept this frame (keepLevelDepth); without it nothing hides the front behind nearer things. */
    private static boolean levelDepthKept;

    private BlastDistortion() {}

    /**
     * Keeps a copy of the level's depth just before renderLevel clears it for the hand, so the pass can leave out the front
     * and its mist wherever a nearer wall or hill stands in front of them. Only while a blast is live.
     */
    public static void keepLevelDepth() {
        levelDepthKept = false;
        if (broken || !MissileBlastRenderer.hasBlasts()) {
            return;
        }
        RenderTarget main = Minecraft.getInstance().getMainRenderTarget();
        if (main.getDepthTexture() == null) {
            return;
        }
        try {
            ensureTargets(main);
            RenderSystem.getDevice().createCommandEncoder().copyTextureToTexture(main.getDepthTexture(), scene.getDepthTexture(), 0, 0, 0, 0, 0,
                    main.width, main.height);
            levelDepthKept = true;
        } catch (RuntimeException e) {
            broken = true;
            LOGGER.error("Blast distortion could not keep the level's depth; shock fronts are drawn without it from now on", e);
        }
    }

    /** Bends the finished frame around every live shock front. Render thread, once a frame. */
    public static void run() {
        if (broken) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) {
            return;
        }
        Camera camera = mc.gameRenderer.getMainCamera();
        float partialTick = mc.getDeltaTracker().getGameTimeDeltaPartialTick(false);
        int count = MissileBlastRenderer.collectShockFronts(FRONTS, MAX_FRONTS, camera.position(), partialTick);
        if (count == 0) {
            return;
        }
        try {
            draw(mc.getMainRenderTarget(), camera, count);
        } catch (RuntimeException e) {
            broken = true;
            LOGGER.error("Blast distortion pass failed; shock fronts are drawn without it from now on", e);
        } finally {
            levelDepthKept = false;
        }
    }

    private static void ensureTargets(RenderTarget main) {
        if (scene == null) {
            scene = new TextureTarget("jeg blast distortion", main.width, main.height, true);
            ubo = new MappableRingBuffer(() -> "jeg blast distortion", GpuBuffer.USAGE_UNIFORM | GpuBuffer.USAGE_MAP_WRITE, UBO_SIZE);
        } else if (scene.width != main.width || scene.height != main.height) {
            scene.resize(main.width, main.height);
            levelDepthKept = false;
        }
    }

    private static void draw(RenderTarget main, Camera camera, int count) {
        if (main.getColorTexture() == null) {
            return;
        }
        ensureTargets(main);
        camera.getViewRotationProjectionMatrix(VIEW_PROJ);
        VIEW_PROJ.invert(INV_VIEW_PROJ);

        CommandEncoder encoder = RenderSystem.getDevice().createCommandEncoder();
        encoder.copyTextureToTexture(main.getColorTexture(), scene.getColorTexture(), 0, 0, 0, 0, 0, main.width, main.height);
        try (GpuBuffer.MappedView view = encoder.mapBuffer(ubo.currentBuffer(), false, true)) {
            Std140Builder builder = Std140Builder.intoBuffer(view.data());
            builder.putMat4f(INV_VIEW_PROJ);
            builder.putMat4f(VIEW_PROJ);
            builder.putVec4(count, levelDepthKept ? 1.0F : 0.0F, 0.0F, 0.0F);
            for (int part = 0; part < 6; part++) {
                for (int i = 0; i < MAX_FRONTS; i++) {
                    int k = i * 24 + part * 4;
                    builder.putVec4(FRONTS[k], FRONTS[k + 1], FRONTS[k + 2], FRONTS[k + 3]);
                }
            }
        }
        try (RenderPass pass = encoder.createRenderPass(() -> "jeg blast distortion", main.getColorTextureView(), OptionalInt.empty())) {
            pass.setPipeline(PIPELINE);
            pass.setUniform("BlastInfo", ubo.currentBuffer());
            pass.bindTexture("InSampler", scene.getColorTextureView(), RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR));
            pass.bindTexture("DepthSampler", main.getDepthTextureView(), RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST));
            pass.bindTexture("SceneDepthSampler", scene.getDepthTextureView(), RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST));
            pass.draw(0, 3);
        }
        ubo.rotate();
    }
}
