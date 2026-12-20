package ttv.migami.jeg.gametest;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Objects;
import java.util.Properties;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;

record FlareServerSettings(int view, int simulation, int broadcast) {
    static FlareServerSettings load() {
        var values = new Properties();
        try (var input = FlareServerSettings.class.getResourceAsStream("/pack-config/server/server.properties")) {
            values.load(Objects.requireNonNull(input, "Missing pack server properties"));
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
        return new FlareServerSettings(Integer.parseInt(values.getProperty("view-distance")),
                Integer.parseInt(values.getProperty("simulation-distance")),
                Integer.parseInt(values.getProperty("entity-broadcast-range-percentage")));
    }

    void verify(TestServerContext server) {
        server.runOnServer(s -> {
            int actualView = s.getPlayerList().getViewDistance();
            int actualSimulation = s.getPlayerList().getSimulationDistance();
            int actualBroadcast = s.getScaledTrackingDistance(100);
            if (actualView != view || actualSimulation != simulation || actualBroadcast != broadcast) {
                throw new AssertionError("Expected " + this + ", observed view=" + actualView
                        + " simulation=" + actualSimulation + " broadcast=" + actualBroadcast);
            }
        });
    }
}
