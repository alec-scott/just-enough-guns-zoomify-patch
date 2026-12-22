package ttv.migami.jeg.outpost;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import java.util.HashMap;
import java.util.Map;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.util.LightCoordsUtil;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import ttv.migami.jeg.Reference;

public final class CliffNets implements ClientModInitializer {
    private static final Map<BlockPos, Mesh> nets = new HashMap<>();
    private static ClientLevel world;
    private static final int SIGNAL_GRACE_TICKS = 600;
    private static int tick;

    @Override
    public void onInitializeClient() {
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> reset(null));
        ClientPlayNetworking.registerGlobalReceiver(CliffNetSignal.Site.TYPE,
                (site, context) -> receive(context.client().level, site));
        ClientTickEvents.END_CLIENT_TICK.register(mc -> maintain(mc.level));
        LevelRenderEvents.COLLECT_SUBMITS.register(context -> {
            if (nets.isEmpty() || Minecraft.getInstance().level != world) return;
            var view = context.levelState().cameraRenderState.pos;
            var type = RenderTypes.entityCutout(Reference.id("textures/outpost/net.png"));
            var stack = new PoseStack();
            for (var mesh : nets.values()) {
                var center = mesh.low.offset(mesh.w / 2, 0, mesh.d / 2).atY((int) mesh.h[mesh.w / 2][mesh.d / 2]);
                if (!center.closerToCenterThan(view, 256)) continue;
                int light = LightCoordsUtil.pack(world.getBrightness(LightLayer.BLOCK, center),
                        world.getBrightness(LightLayer.SKY, center));
                context.submitNodeCollector().submitCustomGeometry(stack, type,
                        (pose, buffer) -> mesh.draw(pose.pose(), buffer, view, light));
            }
        });
    }

    static void receive(ClientLevel level, CliffNetSignal.Site site) {
        if (level == null || level.dimension() != Level.OVERWORLD) return;
        reset(level);
        fit(site, 6, 12, 31, 26);
        fit(site, 65, 4, 87, 30);
    }

    static void maintain(ClientLevel level) {
        reset(level);
        tick++;
        nets.values().removeIf(mesh -> tick - mesh.updated > SIGNAL_GRACE_TICKS || !mesh.loaded());
    }

    static int count() {
        return nets.size();
    }

    private static void reset(ClientLevel level) {
        if (level != world) {
            world = level;
            nets.clear();
        }
    }

    private static void fit(CliffNetSignal.Site site, int x, int z, int endX, int endZ) {
        var a = site.origin().offset(new BlockPos(x, 0, z).rotate(site.rotation()));
        var b = site.origin().offset(new BlockPos(endX, 0, endZ).rotate(site.rotation()));
        var low = new BlockPos(Math.min(a.getX(), b.getX()), a.getY(), Math.min(a.getZ(), b.getZ()));
        int w = Math.abs(a.getX() - b.getX()) + 1;
        int d = Math.abs(a.getZ() - b.getZ()) + 1;
        var mesh = new Mesh(low, w, d, new float[w + 1][d + 1], tick);
        if (mesh.loaded() && mesh.anchor()) nets.put(low, mesh);
        else nets.remove(low);
    }

    private record Mesh(BlockPos low, int w, int d, float[][] h, int updated) {
        boolean loaded() {
            // ClientLevel.hasChunk always returns true. Query the cache without loading.
            var chunks = world.getChunkSource();
            int endX = (low.getX() + w) >> 4;
            int endZ = (low.getZ() + d) >> 4;
            for (int x = (low.getX() - 1) >> 4; x <= endX; x++) {
                for (int z = (low.getZ() - 1) >> 4; z <= endZ; z++) {
                    if (!chunks.hasChunk(x, z)) return false;
                }
            }
            return true;
        }

        boolean anchor() {
            int lamps = 0;
            float sum = 0;
            for (int x = 0; x <= w; x++) {
                for (int z = 0; z <= d; z++) {
                    if (x > 0 && x < w && z > 0 && z < d) continue;
                    var p = low.offset(x == 0 ? -1 : x, 0, z == 0 ? -1 : z);
                    if (world.getBlockState(p.above(8)).is(Blocks.SEA_LANTERN)) lamps++;
                    int top = world.getHeight(Heightmap.Types.WORLD_SURFACE, p.getX(), p.getZ());
                    int y = Math.min(top - 1, p.getY() + 55);
                    while (y > p.getY() && !world.getBlockState(p.atY(y)).isSolidRender()) y--;
                    if (y <= p.getY()) return false;
                    h[x][z] = y + .92f;
                    sum += h[x][z];
                }
            }
            if (lamps < 2) return false;
            float mean = sum / (2 * (w + d));
            for (int x = 1; x < w; x++) java.util.Arrays.fill(h[x], 1, d, mean);
            // Relax the cloth between fixed rim anchors, then bow it under its own weight.
            for (int pass = 0; pass < 80; pass++) {
                for (int x = 1; x < w; x++) {
                    for (int z = 1; z < d; z++) {
                        h[x][z] = (h[x-1][z] + h[x+1][z] + h[x][z-1] + h[x][z+1]) * .25f;
                    }
                }
            }
            for (int x = 1; x < w; x++) {
                for (int z = 1; z < d; z++) {
                    h[x][z] -= (float) (Math.sin(Math.PI * x / w) * Math.sin(Math.PI * z / d)
                            * (1.8 + .16 * Math.sin(x * 1.6 + z * .6)));
                }
            }
            return true;
        }

        void draw(Matrix4f matrix, VertexConsumer buffer, Vec3 view, int light) {
            for (int x = 0; x < w; x++) {
                for (int z = 0; z < d; z++) {
                    vertex(matrix, buffer, view, light, x, z);
                    vertex(matrix, buffer, view, light, x, z+1);
                    vertex(matrix, buffer, view, light, x+1, z+1);
                    vertex(matrix, buffer, view, light, x+1, z);
                }
            }
        }

        void vertex(Matrix4f matrix, VertexConsumer buffer, Vec3 view, int light, int x, int z) {
            float u = x == 0 ? -.15f : x == w ? w + .15f : x;
            float v = z == 0 ? -.15f : z == d ? d + .15f : z;
            buffer.addVertex(matrix, (float) (low.getX() - view.x) + u, (float) (h[x][z] - view.y),
                            (float) (low.getZ() - view.z) + v)
                    .setColor(-1).setUv(x / 8f, z / 8f).setOverlay(OverlayTexture.NO_OVERLAY)
                    .setLight(light).setNormal(0, 1, 0);
        }
    }
}
