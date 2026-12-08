package ttv.migami.jeg.gametest;

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;

import java.util.concurrent.CountDownLatch;

public final class WatchdogStallClientGameTest implements FabricClientGameTest {
    @Override
    public void runTest(ClientGameTestContext context) {
        CountDownLatch stalled = new CountDownLatch(1);
        context.waitTicks(2);
        context.waitFor(client -> {
            try {
                stalled.await();
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                throw new AssertionError(exception);
            }
            return false;
        });
    }
}
