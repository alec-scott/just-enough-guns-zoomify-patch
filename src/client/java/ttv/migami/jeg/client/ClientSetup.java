package ttv.migami.jeg.client;

import net.neoforged.neoforge.client.extensions.common.RegisterClientExtensionsEvent;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import ttv.migami.jeg.Reference;
import ttv.migami.jeg.init.ModItems;

public final class ClientSetup {
    private static final Logger LOGGER = LogManager.getLogger(Reference.MOD_ID + ".ClientSetup");

    private ClientSetup() {}

    public static void registerClientExtensions(RegisterClientExtensionsEvent event) {
        try {
            LOGGER.debug("Registering client extensions for gun items");

            int registeredCount = 0;
            for (var holder : ModItems.GUNS.values()) {
                event.registerItem(new GunItemClientExtensions(holder.get()), holder.get());
                registeredCount++;
            }

            LOGGER.debug("Successfully registered {} gun item client extensions", registeredCount);
        } catch (Exception e) {
            LOGGER.error("Failed to register client extensions", e);
            throw e;
        }
    }
}
