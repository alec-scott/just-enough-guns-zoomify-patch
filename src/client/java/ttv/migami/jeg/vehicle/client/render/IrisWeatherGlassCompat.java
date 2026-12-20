package ttv.migami.jeg.vehicle.client.render;

import com.mojang.blaze3d.pipeline.RenderPipeline;
import net.irisshaders.iris.api.v0.IrisApi;
import net.irisshaders.iris.api.v0.IrisProgram;
import net.irisshaders.iris.api.v0.IrisShadowProgram;

final class IrisWeatherGlassCompat {
    private IrisWeatherGlassCompat() {
    }

    static void register(RenderPipeline pipeline) {
        IrisApi.getInstance().assignPipeline(pipeline, IrisProgram.ENTITIES_TRANSLUCENT);
        IrisApi.getInstance().assignPipelineShadow(pipeline, IrisShadowProgram.SHADOW_ENTITIES);
    }
}
