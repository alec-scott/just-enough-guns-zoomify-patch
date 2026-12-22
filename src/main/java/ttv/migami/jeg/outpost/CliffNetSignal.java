package ttv.migami.jeg.outpost;

import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Rotation;
import ttv.migami.jeg.Reference;

public final class CliffNetSignal implements ModInitializer {
    record Site(BlockPos origin, Rotation rotation) implements CustomPacketPayload {
        static final Type<Site> TYPE = new Type<>(Reference.id("cliff_net"));
        static final StreamCodec<RegistryFriendlyByteBuf, Site> CODEC = StreamCodec.of(
                (buf, site) -> {
                    buf.writeBlockPos(site.origin);
                    buf.writeEnum(site.rotation);
                }, buf -> new Site(buf.readBlockPos(), buf.readEnum(Rotation.class)));

        public Type<Site> type() {
            return TYPE;
        }
    }

    @Override
    public void onInitialize() {
        PayloadTypeRegistry.clientboundPlay().register(Site.TYPE, Site.CODEC);
        ServerTickEvents.END_LEVEL_TICK.register(level -> {
            if (level.dimension() != Level.OVERWORLD || level.getGameTime() % 40 != 0 || level.players().isEmpty()) return;
            for (var site : OutpostSites.get(level).centers) {
                if (site.variant != Outposts.CLIFF) continue;
                for (var player : level.players()) {
                    if (site.center.closerToCenterThan(player.position(), 320)
                            && ServerPlayNetworking.canSend(player, Site.TYPE)) {
                        ServerPlayNetworking.send(player, new Site(site.origin, site.rotation));
                    }
                }
            }
        });
    }
}
