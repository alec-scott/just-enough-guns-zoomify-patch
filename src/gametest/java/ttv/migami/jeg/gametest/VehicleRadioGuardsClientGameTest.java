package ttv.migami.jeg.gametest;

import com.sun.net.httpserver.HttpServer;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.phys.AABB;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import ttv.migami.jeg.vehicle.client.audio.SpotifyAudioRouter;
import ttv.migami.jeg.vehicle.client.audio.VehicleRadioAudio;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;
import ttv.migami.jeg.vehicle.radio.PublicAddressGuard;
import ttv.migami.jeg.vehicle.radio.RadioActionPayload;
import ttv.migami.jeg.vehicle.radio.RadioStatePayload;
import ttv.migami.jeg.vehicle.radio.VehicleRadioManager;

/**
 * Guards around the vehicle radio (review of 2026-12-01), all offline:
 * <ul>
 *     <li>settings changed on a silent radio take no server slot and survive a save and load;</li>
 *     <li>a link to a private address is refused, both by the pre-check and at the connection itself (a local web
 *     server that must never be called);</li>
 *     <li>a playlist where nothing plays stops instead of retrying forever, and gives its slot back;</li>
 *     <li>a radio that finishes its playlist gives its slot back;</li>
 *     <li>at 10 TPS the stream still arrives in real time (50 frames a second);</li>
 *     <li>the track timer runs between state updates;</li>
 *     <li>a radio whose sound the engine drops starts again.</li>
 * </ul>
 */
public class VehicleRadioGuardsClientGameTest implements FabricClientGameTest {
    private static final Logger LOG = LoggerFactory.getLogger("jeg-gametest");
    /** Loads from one player are at least 2 s apart on the server. */
    private static final int LOAD_GAP_TICKS = 45;

    @Override
    public void runTest(ClientGameTestContext context) {
        try (var world = context.worldBuilder().create()) {
            world.getClientLevel().waitForChunksRender(false, 2400);
            var server = world.getServer();
            server.runCommand("gamerule show_advancement_messages false");
            server.runCommand("time set noon");
            server.runCommand("forceload add -16 -16 16 16");
            server.runCommand("tp @a 0 -60 0 0 0");
            server.runCommand("summon jeg:pickup 0 -60 4 {Rotation:[0f,0f]}");
            context.waitTicks(5);
            int vehicleId = server.computeOnServer(s -> {
                var player = s.getPlayerList().getPlayers().getFirst();
                VehicleEntity v = pickup(s);
                v.addEnergy(v.maxVehicleEnergy());
                player.startRiding(v, true, true);
                return v.getId();
            });
            context.waitTicks(5);

            // 1. Settings on a silent radio: no slot taken, kept on the vehicle through a save and load.
            send(context, RadioActionPayload.volume(vehicleId, 0.4F));
            context.waitTicks(3);
            send(context, RadioActionPayload.simple(vehicleId, RadioActionPayload.Action.TOGGLE_PA));
            context.waitTicks(3);
            String saved = server.computeOnServer(s -> {
                VehicleEntity original = pickup(s);
                var out = net.minecraft.world.level.storage.TagValueOutput.createWithContext(
                        net.minecraft.util.ProblemReporter.DISCARDING, s.registryAccess());
                original.saveWithoutId(out);
                VehicleEntity copy = (VehicleEntity) original.getType().create(s.overworld(), net.minecraft.world.entity.EntitySpawnReason.LOAD);
                copy.load(net.minecraft.world.level.storage.TagValueInput.create(
                        net.minecraft.util.ProblemReporter.DISCARDING, s.registryAccess(), out.buildResult()));
                return VehicleRadioManager.activeSessionCount() + " " + copy.radioVolume() + " " + copy.radioPaMode();
            });
            LOG.info("[radio-guards] silent settings: sessions/volume/pa = {}", saved);
            String[] parts = saved.split(" ");
            check(parts[0].equals("0"), "changing settings on a silent radio took a slot: " + saved);
            check(Math.abs(Float.parseFloat(parts[1]) - 0.4F) < 0.01F, "volume not kept through save/load: " + saved);
            check(parts[2].equals("true"), "PA mode not kept through save/load: " + saved);
            send(context, RadioActionPayload.simple(vehicleId, RadioActionPayload.Action.TOGGLE_PA));
            context.waitTicks(3);

            // 2a. Private address, pre-check: refused before anything is fetched, slot given back.
            send(context, RadioActionPayload.loadUrl(vehicleId, "http://127.0.0.1:9/radio.mp3"));
            context.waitTicks(30);
            RadioStatePayload blocked = context.computeOnClient(mc -> VehicleRadioAudio.stateFor(vehicleId));
            LOG.info("[radio-guards] private link: active={} status='{}'", blocked == null ? null : blocked.active(),
                    blocked == null ? null : blocked.statusText());
            check(blocked != null && !blocked.active() && blocked.statusText().equals(PublicAddressGuard.BLOCKED_MESSAGE),
                    "private link was not refused: " + (blocked == null ? "no state" : blocked.statusText()));
            check(server.computeOnServer(s -> VehicleRadioManager.activeSessionCount()) == 0, "refused link kept its slot");

            // 2b. Private address at the connection itself: a local web server that must never see a request.
            AtomicInteger hits = new AtomicInteger();
            HttpServer web;
            try {
                web = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
            } catch (Exception e) {
                throw new AssertionError("cannot start local web server", e);
            }
            web.createContext("/", exchange -> {
                hits.incrementAndGet();
                exchange.sendResponseHeaders(404, -1);
                exchange.close();
            });
            web.start();
            try {
                String url = "http://127.0.0.1:" + web.getAddress().getPort() + "/song.mp3";
                String outcome = VehicleRadioManager.probeDirectLinkForTest(url);
                LOG.info("[radio-guards] direct probe of {}: {} (requests seen: {})", url, outcome, hits.get());
                check(hits.get() == 0, "the radio's HTTP source reached a private web server (" + hits.get() + " requests)");
                check(outcome.contains(PublicAddressGuard.BLOCKED_MESSAGE), "connection guard did not refuse: " + outcome);
            } catch (AssertionError e) {
                throw e;
            } catch (Exception e) {
                throw new AssertionError("direct probe failed to run", e);
            } finally {
                web.stop(0);
            }

            // 3. A playlist where nothing plays stops (no endless retry loop) and gives its slot back.
            context.waitTicks(LOAD_GAP_TICKS);
            send(context, RadioActionPayload.loadUrl(vehicleId, "jeg:test_broken_playlist"));
            context.waitTicks(40);
            RadioStatePayload broken = context.computeOnClient(mc -> VehicleRadioAudio.stateFor(vehicleId));
            LOG.info("[radio-guards] broken playlist: active={} status='{}'", broken == null ? null : broken.active(),
                    broken == null ? null : broken.statusText());
            check(broken != null && !broken.active() && broken.statusText().startsWith("Stopped: nothing playable"),
                    "unplayable playlist did not stop: " + (broken == null ? "no state" : broken.statusText()));
            check(server.computeOnServer(s -> VehicleRadioManager.activeSessionCount()) == 0, "stopped playlist kept its slot");

            // 4. Repeat off + a one-second tone: the playlist finishes and the slot comes back.
            send(context, RadioActionPayload.simple(vehicleId, RadioActionPayload.Action.CYCLE_REPEAT)); // queue -> track
            context.waitTicks(3);
            send(context, RadioActionPayload.simple(vehicleId, RadioActionPayload.Action.CYCLE_REPEAT)); // track -> off
            context.waitTicks(3);
            context.waitTicks(LOAD_GAP_TICKS);
            send(context, RadioActionPayload.loadUrl(vehicleId, "jeg:test_short_tone"));
            context.waitTicks(10);
            check(server.computeOnServer(s -> VehicleRadioManager.activeSessionCount()) == 1, "short tone did not start");
            context.waitTicks(50);
            RadioStatePayload finished = context.computeOnClient(mc -> VehicleRadioAudio.stateFor(vehicleId));
            LOG.info("[radio-guards] short tone: active={} status='{}'", finished == null ? null : finished.active(),
                    finished == null ? null : finished.statusText());
            check(finished != null && !finished.active() && finished.statusText().equals("Playlist finished"),
                    "finished playlist not reported: " + (finished == null ? "no state" : finished.statusText()));
            check(server.computeOnServer(s -> VehicleRadioManager.activeSessionCount()) == 0, "finished radio kept its slot");

            // 5. Real time on a lagging server: 10 TPS must still deliver ~50 frames a second.
            send(context, RadioActionPayload.simple(vehicleId, RadioActionPayload.Action.CYCLE_REPEAT)); // off -> queue
            context.waitTicks(3);
            context.waitTicks(LOAD_GAP_TICKS);
            send(context, RadioActionPayload.loadUrl(vehicleId, "jeg:test_playlist"));
            context.waitTicks(30);
            server.runCommand("tick rate 10");
            context.waitTicks(10);
            long frames0 = context.computeOnClient(mc -> VehicleRadioAudio.decodedFrames(vehicleId));
            long t0 = System.nanoTime();
            context.waitTicks(60);
            long frames1 = context.computeOnClient(mc -> VehicleRadioAudio.decodedFrames(vehicleId));
            double seconds = (System.nanoTime() - t0) / 1.0E9D;
            server.runCommand("tick rate 20");
            double rate = (frames1 - frames0) / seconds;
            LOG.info("[radio-guards] 10 TPS: {} frames in {}s = {}/s", frames1 - frames0, String.format("%.2f", seconds), String.format("%.1f", rate));
            check(rate >= 45.0D, "stream fell behind real time at 10 TPS: " + rate + " frames/s (needs 50)");
            context.waitTicks(10);

            // 6. The track timer runs between state updates.
            long pos0 = context.computeOnClient(mc -> VehicleRadioAudio.positionMs(vehicleId));
            long w0 = System.nanoTime();
            context.waitTicks(40);
            long pos1 = context.computeOnClient(mc -> VehicleRadioAudio.positionMs(vehicleId));
            long wallMs = (System.nanoTime() - w0) / 1_000_000L;
            LOG.info("[radio-guards] timer: {} -> {} ms over {} ms", pos0, pos1, wallMs);
            check(pos1 - pos0 >= wallMs * 0.8D, "track timer did not advance: " + pos0 + " -> " + pos1 + " over " + wallMs + " ms");

            // 7. The sound engine drops the radio's sound: it starts again on its own.
            SoundInstance before = context.computeOnClient(mc -> VehicleRadioAudio.activeSound(vehicleId));
            check(before != null, "radio not playing before the drop");
            context.runOnClient(mc -> mc.getSoundManager().stop(before));
            context.waitTicks(30);
            long framesAfterDrop0 = context.computeOnClient(mc -> VehicleRadioAudio.decodedFrames(vehicleId));
            context.waitTicks(20);
            boolean restarted = context.computeOnClient(mc -> {
                SoundInstance now = VehicleRadioAudio.activeSound(vehicleId);
                return now != null && now != before && mc.getSoundManager().isActive(now);
            });
            long framesAfterDrop1 = context.computeOnClient(mc -> VehicleRadioAudio.decodedFrames(vehicleId));
            LOG.info("[radio-guards] after engine drop: restarted={} frames {} -> {}", restarted, framesAfterDrop0, framesAfterDrop1);
            check(restarted, "radio did not restart after its sound was dropped");
            check(framesAfterDrop1 > framesAfterDrop0, "no audio decoded after the restart");

            send(context, RadioActionPayload.simple(vehicleId, RadioActionPayload.Action.STOP));
            context.waitTicks(10);
            check(server.computeOnServer(s -> VehicleRadioManager.activeSessionCount()) == 0, "stop kept the slot");

            // 8. Spotify isolation evaluator: local 3D replay only when all active target sessions are on a silent virtual cable distinct from MC & defaults.
            var epSpeakers = new SpotifyAudioRouter.RenderEndpoint("ep-speakers", "Speakers (Realtek)", true, true);
            var epCable = new SpotifyAudioRouter.RenderEndpoint("ep-cable", "CABLE Input (VB-Audio Virtual Cable)", false, false);
            var epHdmi = new SpotifyAudioRouter.RenderEndpoint("ep-hdmi", "Digital Audio (S/PDIF)", false, false);
            var epVm = new SpotifyAudioRouter.RenderEndpoint("ep-vm", "VoiceMeeter Input (VB-Audio VoiceMeeter VAIO)", false, false);
            var allEps = List.of(epSpeakers, epCable, epHdmi, epVm);
            long mcPid = 1000L;
            Set<Integer> targetPids = Set.of(2001, 2002);

            var onDefault = SpotifyAudioRouter.evaluateIsolation(targetPids, mcPid, allEps, List.of(
                    new SpotifyAudioRouter.RenderSession("ep-speakers", 1000, true, false),
                    new SpotifyAudioRouter.RenderSession("ep-speakers", 2001, true, false)
            ), false);
            check(!onDefault.isolated() && onDefault.status() == SpotifyAudioRouter.IsolationStatus.NOT_ISOLATED_ON_DEFAULT
                    && onDefault.silentSinkAvailable() && onDefault.suggestedSinkName().contains("CABLE Input"),
                    "default-endpoint target should stay no-echo with cable hint: " + onDefault);

            var isolatedOk = SpotifyAudioRouter.evaluateIsolation(targetPids, mcPid, allEps, List.of(
                    new SpotifyAudioRouter.RenderSession("ep-speakers", 1000, true, false),
                    new SpotifyAudioRouter.RenderSession("ep-cable", 2001, true, false)
            ), false);
            check(isolatedOk.isolated() && isolatedOk.status() == SpotifyAudioRouter.IsolationStatus.ISOLATED
                    && isolatedOk.sinkName().contains("CABLE Input"),
                    "verified cable-only target should allow local 3D replay: " + isolatedOk);

            var sameAsMc = SpotifyAudioRouter.evaluateIsolation(targetPids, mcPid, allEps, List.of(
                    new SpotifyAudioRouter.RenderSession("ep-cable", 1000, true, false),
                    new SpotifyAudioRouter.RenderSession("ep-cable", 2001, true, false)
            ), false);
            check(!sameAsMc.isolated() && sameAsMc.status() == SpotifyAudioRouter.IsolationStatus.SAME_AS_MINECRAFT_OUTPUT,
                    "target sharing Minecraft output must not enable local 3D replay: " + sameAsMc);

            var mixed = SpotifyAudioRouter.evaluateIsolation(targetPids, mcPid, allEps, List.of(
                    new SpotifyAudioRouter.RenderSession("ep-speakers", 1000, true, false),
                    new SpotifyAudioRouter.RenderSession("ep-cable", 2001, true, false),
                    new SpotifyAudioRouter.RenderSession("ep-speakers", 2002, true, false)
            ), false);
            check(!mixed.isolated() && mixed.status() == SpotifyAudioRouter.IsolationStatus.MIXED_ENDPOINTS,
                    "mixed-endpoint target PIDs must not enable local 3D replay: " + mixed);

            var monitoredVm = SpotifyAudioRouter.evaluateIsolation(targetPids, mcPid, allEps, List.of(
                    new SpotifyAudioRouter.RenderSession("ep-speakers", 1000, true, false),
                    new SpotifyAudioRouter.RenderSession("ep-vm", 2001, true, false)
            ), true);
            check(!monitoredVm.isolated() && monitoredVm.status() == SpotifyAudioRouter.IsolationStatus.MONITORED_SINK,
                    "monitored VoiceMeeter sink must not enable local 3D replay: " + monitoredVm);

            var cableIsDefault = SpotifyAudioRouter.evaluateIsolation(targetPids, mcPid, List.of(
                    new SpotifyAudioRouter.RenderEndpoint("ep-cable", "CABLE Input (VB-Audio Virtual Cable)", true, false)
            ), List.of(
                    new SpotifyAudioRouter.RenderSession("ep-cable", 2001, true, false)
            ), false);
            check(!cableIsDefault.isolated(), "cable set as Windows default must not count as isolated: " + cableIsDefault);

            var inactiveOnly = SpotifyAudioRouter.evaluateIsolation(targetPids, mcPid, allEps, List.of(
                    new SpotifyAudioRouter.RenderSession("ep-speakers", 1000, true, false),
                    new SpotifyAudioRouter.RenderSession("ep-cable", 2001, false, false)
            ), false);
            check(!inactiveOnly.isolated() && inactiveOnly.status() == SpotifyAudioRouter.IsolationStatus.NO_ACTIVE_AUDIO_SESSION,
                    "inactive session must not claim active isolation: " + inactiveOnly);

            var nonCableSecondary = SpotifyAudioRouter.evaluateIsolation(targetPids, mcPid, allEps, List.of(
                    new SpotifyAudioRouter.RenderSession("ep-speakers", 1000, true, false),
                    new SpotifyAudioRouter.RenderSession("ep-hdmi", 2001, true, false)
            ), false);
            check(!nonCableSecondary.isolated(), "non-cable secondary output must not count as silent cable: " + nonCableSecondary);

            SpotifyAudioRouter.restoreSpotifyOutput();
            check(!SpotifyAudioRouter.isSpotifyIsolated(), "restoreSpotifyOutput must leave isolated=false");
            LOG.info("[radio-guards] COMPLETE");
        }
    }

    private static VehicleEntity pickup(MinecraftServer s) {
        return s.overworld().getEntitiesOfClass(VehicleEntity.class, new AABB(-8, -64, -8, 8, -50, 14)).getFirst();
    }

    private static void send(ClientGameTestContext context, RadioActionPayload payload) {
        context.runOnClient(mc -> ClientPlayNetworking.send(payload));
    }

    private static void check(boolean passed, String message) {
        if (!passed) {
            LOG.error("[radio-guards] FAILED: {}", message);
            throw new AssertionError(message);
        }
    }
}
