package ttv.migami.jeg.client.render.entity;

import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import ttv.migami.jeg.faction.raid.RaidEntity;

/** Draws nothing: the raid entity is only the server's raid controller. */
public final class RaidEntityRenderer extends EntityRenderer<RaidEntity, EntityRenderState> {
    public RaidEntityRenderer(EntityRendererProvider.Context context) {
        super(context);
    }

    @Override
    public EntityRenderState createRenderState() {
        return new EntityRenderState();
    }
}
