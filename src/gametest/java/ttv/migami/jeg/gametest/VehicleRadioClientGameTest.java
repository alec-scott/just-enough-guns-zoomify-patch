package ttv.migami.jeg.gametest;

import java.lang.reflect.Field;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.sounds.ChannelAccess;
import net.minecraft.client.sounds.SoundEngine;
import net.minecraft.client.sounds.SoundManager;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.lwjgl.openal.AL10;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import ttv.migami.jeg.vehicle.cabin.CabinClient;
import ttv.migami.jeg.vehicle.client.audio.SpotifyAudioRouter;
import ttv.migami.jeg.vehicle.client.audio.SpotifyClientStreamer;
import ttv.migami.jeg.vehicle.client.audio.SpotifyWasapiCapture;
import ttv.migami.jeg.vehicle.client.audio.VehicleRadioAudio;
import ttv.migami.jeg.vehicle.client.screen.VehicleRadioScreen;
import ttv.migami.jeg.vehicle.entity.ChinookEntity;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;
import ttv.migami.jeg.vehicle.radio.RadioActionPayload;
import ttv.migami.jeg.vehicle.radio.RadioClientAudioPayload;
import ttv.migami.jeg.vehicle.radio.RadioStatePayload;
import ttv.migami.jeg.vehicle.radio.VehicleRadioManager;

/**
 * End-to-end verification of the vehicle radio pipeline:
 * <ul>
 *     <li>server-side Opus streaming -> client Concentus decode -> OpenAL {@code SoundEngine} channel (pitch locked at 1.0);</li>
 *     <li>pilot/driver seat boosted loudness and wide-open first-person stereo vs third-person continuity;</li>
 *     <li>playlist shuffle and skip while aboard;</li>
 *     <li>external PA horn coloration (high-pass, midrange presence peak, horn top-end, >192m far continuity);</li>
 *     <li>world wall/building occlusion and indoor room reverb when behind stone walls inside a room;</li>
 *     <li>single-source delay-line Doppler pitch shift (approaching > 1.0, receding < 1.0, zero underrun);</li>
 *     <li>CH-47 Chinook pilot cockpit headset vs walk-in cargo bay metallic cabin acoustics;</li>
 *     <li>screenshots of the redesigned {@link VehicleRadioScreen} for visual review.</li>
 * </ul>
 */
public class VehicleRadioClientGameTest implements FabricClientGameTest {
    private static final Logger LOG = LoggerFactory.getLogger("jeg-gametest");

    @Override
    public void runTest(ClientGameTestContext context) {
        int previousDistance = context.computeOnClient(mc -> mc.options.renderDistance().get());
        context.runOnClient(mc -> mc.options.renderDistance().set(12));
        try (var world = context.worldBuilder().create()) {
            world.getClientLevel().waitForChunksRender(false, 2400);
            var server = world.getServer();
            server.runCommand("gamerule show_advancement_messages false");
            server.runCommand("gamemode survival @a");
            server.runCommand("time set noon");
            server.runCommand("forceload add -16 -16 16 16");
            server.runCommand("tp @a 0 -60 0 0 0");
            server.runCommand("summon jeg:pickup 0 -60 4 {Rotation:[0f,0f]}");
            context.waitTicks(5);

            int vehicleId = server.computeOnServer(s -> {
                var player = s.getPlayerList().getPlayers().getFirst();
                var v = s.overworld().getEntitiesOfClass(VehicleEntity.class, new AABB(-8, -64, -8, 8, -50, 14)).getFirst();
                v.addEnergy(v.maxVehicleEnergy());
                player.startRiding(v, true, true);
                return v.getId();
            });
            context.waitTicks(5);

            // 1. Load offline deterministic 4-track test playlist via normal C2S packet.
            context.runOnClient(mc -> ClientPlayNetworking.send(RadioActionPayload.loadUrl(vehicleId, "jeg:test_playlist")));
            context.waitTicks(25);

            // Open the redesigned Vehicle Radio UI and screenshot it in Inside mode.
            context.runOnClient(mc -> VehicleRadioScreen.open(vehicleId));
            context.waitTicks(8);
            context.takeScreenshot("vehicle_radio_screen");

            // Verify decoded Opus audio is actually playing in OpenAL.
            long frames = context.computeOnClient(mc -> VehicleRadioAudio.decodedFrames(vehicleId));
            float rms = context.computeOnClient(mc -> VehicleRadioAudio.lastRms(vehicleId));
            RadioStatePayload state1 = context.computeOnClient(mc -> VehicleRadioAudio.stateFor(vehicleId));
            LOG.info("[radio-test] initial state={} frames={} rms={}", state1 == null ? "null" : state1.currentTitle(), frames, rms);
            check(state1 != null && state1.active() && state1.playing() && state1.queueSize() == 4, "radio did not start playlist");
            check(frames >= 20, "expected >= 20 decoded Opus frames, got " + frames);
            check(rms > 0.05F, "decoded PCM RMS too quiet in pilot/driver seat: " + rms);

            // Verify closing the Vehicle Radio UI keeps playback running cleanly.
            context.runOnClient(mc -> {
                if (mc.screen != null) mc.screen.onClose();
            });
            context.waitTicks(8);
            RadioStatePayload stateAfterClose = context.computeOnClient(mc -> VehicleRadioAudio.stateFor(vehicleId));
            long framesAfterClose = context.computeOnClient(mc -> VehicleRadioAudio.decodedFrames(vehicleId));
            check(context.computeOnClient(mc -> mc.screen == null), "VehicleRadioScreen did not close");
            check(stateAfterClose != null && stateAfterClose.active() && stateAfterClose.playing(),
                    "closing VehicleRadioScreen stopped playback!");
            check(framesAfterClose > frames, "audio stopped advancing after closing VehicleRadioScreen");

            // 2. First person in driver/pilot seat: listener-relative, boosted gain, full bandwidth, OpenAL pitch = 1.0.
            context.runOnClient(mc -> mc.options.setCameraType(CameraType.FIRST_PERSON));
            context.waitTicks(14);
            Sample fp = context.computeOnClient(mc -> sample(mc, vehicleId));
            // OpenAL's gain includes the player's master and Records volume (pack runs play at the player's own settings,
            // master 56 %), so absolute floors are scaled by it.
            float mixer = context.computeOnClient(mc -> mc.options.getSoundSourceVolume(net.minecraft.sounds.SoundSource.MASTER)
                    * mc.options.getSoundSourceVolume(net.minecraft.sounds.SoundSource.RECORDS));
            float cutoffFp = context.computeOnClient(mc -> VehicleRadioAudio.cutoffHz(vehicleId));
            float hpFp = context.computeOnClient(mc -> VehicleRadioAudio.highPassHz(vehicleId));
            float dopplerFp = context.computeOnClient(mc -> VehicleRadioAudio.dopplerRate(vehicleId));
            LOG.info("[radio-test] first-person driver: {} cutoff={}Hz hp={}Hz doppler={}", fp, cutoffFp, hpFp, dopplerFp);
            check(fp.playing(), "radio OpenAL source not playing in first person");
            check(fp.relative(), "radio should be listener-relative in first person: " + fp);
            check(fp.position().length() < 0.05D, "relative radio drifted from origin: " + fp);
            check(fp.gain() >= 0.78F * mixer, "driver/pilot seat gain too quiet: " + fp.gain() + " (mixer " + mixer + ")");
            check(Math.abs(fp.pitch() - 1.0F) < 0.01F, "OpenAL pitch must stay locked at 1.0, got " + fp.pitch());
            check(Math.abs(dopplerFp - 1.0F) < 0.005F, "Doppler must stay locked at 1.0 inside vehicle, got " + dopplerFp);
            check(cutoffFp > 14_000.0F, "aboard cutoff should be bright (>14 kHz), got " + cutoffFp);
            check(hpFp < 40.0F, "aboard high-pass should be wide open (<40 Hz), got " + hpFp);

            // 3. Switch to third person: same OpenAL source ID survives, switches to world coordinates.
            context.runOnClient(mc -> mc.options.setCameraType(CameraType.THIRD_PERSON_BACK));
            context.waitTicks(12);
            Sample tp = context.computeOnClient(mc -> sample(mc, vehicleId));
            LOG.info("[radio-test] third-person: {}", tp);
            check(tp.playing(), "radio stopped on F5 view switch");
            check(tp.source() == fp.source(), "OpenAL channel restarted across F5 switch (" + fp.source() + " -> " + tp.source() + ")");
            check(!tp.relative(), "radio should be world-positioned in third person: " + tp);

            // 4. Shuffle & Skip while aboard.
            String titleBefore = state1.currentTitle();
            context.runOnClient(mc -> ClientPlayNetworking.send(RadioActionPayload.simple(vehicleId, RadioActionPayload.Action.TOGGLE_SHUFFLE)));
            context.waitTicks(5);
            context.runOnClient(mc -> ClientPlayNetworking.send(RadioActionPayload.simple(vehicleId, RadioActionPayload.Action.SKIP_NEXT)));
            context.waitTicks(15);
            RadioStatePayload stateAfterSkip = context.computeOnClient(mc -> VehicleRadioAudio.stateFor(vehicleId));
            Sample afterSkip = context.computeOnClient(mc -> sample(mc, vehicleId));
            LOG.info("[radio-test] after shuffle+skip: title={} shuffle={} sample={}",
                    stateAfterSkip == null ? "null" : stateAfterSkip.currentTitle(),
                    stateAfterSkip != null && stateAfterSkip.shuffle(), afterSkip);
            check(stateAfterSkip != null && stateAfterSkip.shuffle(), "shuffle flag did not toggle");
            check(!stateAfterSkip.currentTitle().equals(titleBefore), "skip did not advance track from " + titleBefore);
            check(afterSkip.playing(), "OpenAL source stopped after skip");

            // 5. Switch to external PA mode (and screenshot UI in PA mode), dismount, verify PA horn timbre.
            context.runOnClient(mc -> ClientPlayNetworking.send(RadioActionPayload.simple(vehicleId, RadioActionPayload.Action.TOGGLE_PA)));
            context.waitTicks(6);
            context.runOnClient(mc -> VehicleRadioScreen.open(vehicleId));
            context.waitTicks(6);
            context.takeScreenshot("vehicle_radio_screen_pa");
            context.runOnClient(mc -> mc.setScreen(null));
            context.waitTicks(4);

            server.runOnServer(s -> s.getPlayerList().getPlayers().getFirst().stopRiding());
            context.runOnClient(mc -> mc.options.setCameraType(CameraType.FIRST_PERSON));
            context.waitTicks(5);

            // 25 blocks east in open air: external PA horn should be active.
            server.runCommand("tp @a 25 -60 4 90 0");
            context.waitTicks(24);
            Sample s25 = context.computeOnClient(mc -> sample(mc, vehicleId));
            float cut25 = context.computeOnClient(mc -> VehicleRadioAudio.cutoffHz(vehicleId));
            float hp25 = context.computeOnClient(mc -> VehicleRadioAudio.highPassHz(vehicleId));
            float pa25 = context.computeOnClient(mc -> VehicleRadioAudio.paPresenceDb(vehicleId));
            float doppler25 = context.computeOnClient(mc -> VehicleRadioAudio.dopplerRate(vehicleId));
            Vec3 expectedOrigin = new Vec3(0.0D, -58.2D, 4.0D);
            LOG.info("[radio-test] 25m open PA: {} cutoff={}Hz hp={}Hz paPeak={}dB doppler={}", s25, cut25, hp25, pa25, doppler25);
            check(s25.playing() && !s25.relative(), "25m radio must be world-positioned and playing: " + s25);
            check(s25.position().distanceTo(expectedOrigin) < 1.5D, "25m OpenAL origin mismatch: " + s25.position());
            check(Math.abs(doppler25 - 1.0F) < 0.005F, "Doppler must stay locked at 1.0 when standing still, got " + doppler25);
            check(hp25 > 160.0F, "external PA should roll off sub-bass (>160 Hz HP), got " + hp25);
            check(pa25 > 3.5F, "external PA should boost horn midrange (>3.5 dB), got " + pa25);
            check(cut25 > 3_500.0F && cut25 < 7_000.0F, "external PA near cutoff should be ~5.4 kHz, got " + cut25);

            // 6. Wall & building occlusion test: build a closed stone room around the listener at (25, -60, 4).
            server.runCommand("fill 22 -60 1 28 -55 7 minecraft:stone hollow");
            context.waitTicks(26);
            Sample sIndoors = context.computeOnClient(mc -> sample(mc, vehicleId));
            float occIndoors = context.computeOnClient(mc -> VehicleRadioAudio.wallOcclusion(vehicleId));
            float encIndoors = context.computeOnClient(mc -> VehicleRadioAudio.roomEnclosure(vehicleId));
            float cutIndoors = context.computeOnClient(mc -> VehicleRadioAudio.cutoffHz(vehicleId));
            float roomIndoors = context.computeOnClient(mc -> VehicleRadioAudio.roomReverbMix(vehicleId));
            LOG.info("[radio-test] 25m indoors behind stone walls: {} occ={} enc={} cutoff={}Hz roomMix={}",
                    sIndoors, occIndoors, encIndoors, cutIndoors, roomIndoors);
            check(sIndoors.playing(), "radio stopped while indoors");
            check(occIndoors > 0.35F, "wall occlusion did not trigger behind stone room walls: " + occIndoors);
            check(encIndoors > 0.50F, "building room enclosure did not trigger inside stone room: " + encIndoors);
            check(cutIndoors < cut25 * 0.45F, "indoor wall low-pass (" + cutIndoors + "Hz) did not muffle vs open air (" + cut25 + "Hz)");
            check(roomIndoors > 0.12F, "indoor room reverb did not engage: " + roomIndoors);
            check(sIndoors.gain() < s25.gain() * 0.85F, "indoor wall gain (" + sIndoors.gain() + ") did not attenuate vs open air (" + s25.gain() + ")");
            // Tear down the stone room cleanly.
            server.runCommand("fill 22 -60 1 28 -55 7 minecraft:air");
            context.waitTicks(12);

            // 7. Entity-velocity Doppler test:
            //    a) Moving at 10 m/s (sprint/creative-flight speed) near a parked vehicle must keep Doppler at 1.0.
            //    b) Fast flyby at 40 m/s (2 blocks/tick) raises pitch on approach and lowers pitch on recede.
            server.runCommand("tp @a 80 -60 4 90 0");
            context.waitTicks(16);
            float maxWalkDoppler = 1.0F;
            for (int step = 1; step <= 10; step++) {
                context.runOnClient(mc -> {
                    if (mc.player != null) mc.player.setDeltaMovement(-0.5D, 0.0D, 0.0D); // 10 m/s toward parked vehicle
                });
                context.waitTicks(1);
                float rate = context.computeOnClient(mc -> VehicleRadioAudio.dopplerRate(vehicleId));
                if (Math.abs(rate - 1.0F) > Math.abs(maxWalkDoppler - 1.0F)) maxWalkDoppler = rate;
            }
            check(Math.abs(maxWalkDoppler - 1.0F) < 0.005F,
                    "moving at 10 m/s near parked vehicle should NOT trigger Doppler, got " + maxWalkDoppler);

            float maxApproachDoppler = 1.0F;
            for (int step = 1; step <= 16; step++) {
                context.runOnClient(mc -> {
                    if (mc.player != null) mc.player.setDeltaMovement(-2.0D, 0.0D, 0.0D); // 40 m/s approaching
                });
                context.waitTicks(1);
                float rate = context.computeOnClient(mc -> VehicleRadioAudio.dopplerRate(vehicleId));
                if (rate > maxApproachDoppler) maxApproachDoppler = rate;
            }
            Sample afterApproach = context.computeOnClient(mc -> sample(mc, vehicleId));
            float approachRms = context.computeOnClient(mc -> VehicleRadioAudio.lastRms(vehicleId));
            float minRecedeDoppler = 1.0F;
            for (int step = 1; step <= 16; step++) {
                context.runOnClient(mc -> {
                    if (mc.player != null) mc.player.setDeltaMovement(2.0D, 0.0D, 0.0D); // 40 m/s receding
                });
                context.waitTicks(1);
                float rate = context.computeOnClient(mc -> VehicleRadioAudio.dopplerRate(vehicleId));
                if (rate < minRecedeDoppler) minRecedeDoppler = rate;
            }
            context.runOnClient(mc -> {
                if (mc.player != null) mc.player.setDeltaMovement(Vec3.ZERO);
            });
            Sample afterRecede = context.computeOnClient(mc -> sample(mc, vehicleId));
            LOG.info("[radio-test] Doppler: parked10ms={} approachMax={} recedeMin={} openAlPitch={} rms={}",
                    maxWalkDoppler, maxApproachDoppler, minRecedeDoppler, afterRecede.pitch(), approachRms);
            check(maxApproachDoppler > 1.03F, "approaching Doppler rate did not rise above 1.03: " + maxApproachDoppler);
            check(minRecedeDoppler < 0.97F, "receding Doppler rate did not drop below 0.97: " + minRecedeDoppler);
            check(Math.abs(afterApproach.pitch() - 1.0F) < 0.01F && Math.abs(afterRecede.pitch() - 1.0F) < 0.01F,
                    "OpenAL channel pitch drifted from 1.0 during Doppler");
            check(afterApproach.playing() && afterRecede.playing() && approachRms > 0.01F,
                    "stream underran or stopped during fast Doppler flyby");

            // 8. Distant PA falloff (140m and 240m beyond 192m entity tracking range).
            server.runCommand("tp @a 140 -60 4 90 0");
            context.waitTicks(30);
            Sample s140 = context.computeOnClient(mc -> sample(mc, vehicleId));
            float cut140 = context.computeOnClient(mc -> VehicleRadioAudio.cutoffHz(vehicleId));
            LOG.info("[radio-test] 140m: {} cutoff={}Hz", s140, cut140);
            check(s140.playing(), "140m radio stopped");
            check(s140.gain() < s25.gain() * 0.75F, "140m gain (" + s140.gain() + ") did not drop vs 25m (" + s25.gain() + ")");
            check(cut140 < cut25 * 0.5F, "140m low-pass cutoff (" + cut140 + "Hz) did not muffle vs 25m (" + cut25 + "Hz)");

            server.runCommand("tp @a 240 -60 4 90 0");
            context.waitTicks(35);
            Sample s240 = context.computeOnClient(mc -> sample(mc, vehicleId));
            float cut240 = context.computeOnClient(mc -> VehicleRadioAudio.cutoffHz(vehicleId));
            LOG.info("[radio-test] 240m (far): {} cutoff={}Hz", s240, cut240);
            check(s240.playing(), "240m far radio stopped beyond entity tracking range");
            check(s240.gain() < s140.gain(), "240m gain (" + s240.gain() + ") did not drop below 140m (" + s140.gain() + ")");
            check(s240.gain() > 0.01F * mixer, "240m PA radio too quiet: " + s240.gain());
            check(cut240 < 2500.0F, "240m distant cutoff should be muffled (<2500 Hz), got " + cut240);

            // Stop pickup radio cleanly.
            server.runCommand("tp @a 0 -60 2 0 0");
            context.waitTicks(10);
            context.runOnClient(mc -> ClientPlayNetworking.send(RadioActionPayload.simple(vehicleId, RadioActionPayload.Action.STOP)));
            context.waitTicks(15);
            check(context.computeOnClient(mc -> VehicleRadioAudio.activeSound(vehicleId) == null), "radio did not stop cleanly");

            // 9. CH-47 Chinook test: pilot seat (loud crisp headset) vs back of the Chinook (metallic cargo-bay acoustics).
            server.runCommand("summon jeg:ch47 0 -60 24 {Rotation:[0f,0f]}");
            context.waitTicks(6);
            int ch47Id = server.computeOnServer(s -> {
                var player = s.getPlayerList().getPlayers().getFirst();
                var ch = s.overworld().getEntitiesOfClass(ChinookEntity.class, new AABB(-10, -64, 14, 10, -48, 34)).getFirst();
                ch.addEnergy(ch.maxVehicleEnergy());
                player.startRiding(ch, true, true);
                return ch.getId();
            });
            context.waitTicks(6);
            context.runOnClient(mc -> ClientPlayNetworking.send(RadioActionPayload.loadUrl(ch47Id, "jeg:test_playlist")));
            context.waitTicks(24);

            Sample chPilot = context.computeOnClient(mc -> sample(mc, ch47Id));
            float cutPilot = context.computeOnClient(mc -> VehicleRadioAudio.cutoffHz(ch47Id));
            float roomPilot = context.computeOnClient(mc -> VehicleRadioAudio.roomReverbMix(ch47Id));
            LOG.info("[radio-test] CH-47 pilot seat: {} cutoff={}Hz roomMix={}", chPilot, cutPilot, roomPilot);
            check(chPilot.playing() && chPilot.relative(), "CH-47 pilot radio must be playing and relative: " + chPilot);
            check(chPilot.gain() >= 0.78F * mixer, "CH-47 pilot radio too quiet: " + chPilot.gain() + " (mixer " + mixer + ")");
            check(cutPilot > 14_000.0F, "CH-47 pilot cutoff should be bright (>14 kHz), got " + cutPilot);
            check(roomPilot < 0.05F, "CH-47 pilot headset should be dry (<0.05), got " + roomPilot);

            // Dismount into the back of the Chinook walk-in cargo bay (local z = -1.5, y = 1.0 -> world (0, -59, 22.5)).
            server.runOnServer(s -> s.getPlayerList().getPlayers().getFirst().stopRiding());
            context.waitTicks(2);
            server.runCommand("tp @a 0 -59 22 0 0");
            context.waitTicks(26);
            int aboardCabin = context.computeOnClient(mc -> CabinClient.aboardVehicle());
            Sample chCargo = context.computeOnClient(mc -> sample(mc, ch47Id));
            float cutCargo = context.computeOnClient(mc -> VehicleRadioAudio.cutoffHz(ch47Id));
            float roomCargo = context.computeOnClient(mc -> VehicleRadioAudio.roomReverbMix(ch47Id));
            float hpCargo = context.computeOnClient(mc -> VehicleRadioAudio.highPassHz(ch47Id));
            LOG.info("[radio-test] CH-47 cargo bay (cabinId={}): {} cutoff={}Hz hp={}Hz roomMix={}",
                    aboardCabin, chCargo, cutCargo, hpCargo, roomCargo);
            check(aboardCabin == ch47Id, "player did not enter CH-47 walk-in cabin (got " + aboardCabin + ", expected " + ch47Id + ")");
            check(chCargo.playing() && !chCargo.relative(), "CH-47 cargo bay radio should be 3D bulkhead-positioned: " + chCargo);
            check(cutCargo < 6_000.0F, "CH-47 cargo bay should sound distinct/warmer than pilot headset (<6 kHz), got " + cutCargo);
            check(roomCargo > 0.16F, "CH-47 cargo bay should have metallic cabin reverb (>0.16), got " + roomCargo);
            check(hpCargo > 75.0F, "CH-47 cargo bay speaker should have cabin high-pass (>75 Hz), got " + hpCargo);

            context.runOnClient(mc -> ClientPlayNetworking.send(RadioActionPayload.simple(ch47Id, RadioActionPayload.Action.STOP)));
            context.waitTicks(12);

            // 10. Live client-app Spotify relay + sanitization + PLAY_PAUSE safety + rate limit + zero double-audio.
            java.util.UUID ch47Uuid = server.computeOnServer(s -> s.overworld().getEntity(ch47Id).getUUID());
            byte[] dummyOpus = new byte[]{0x01, 0x02, 0x03, 0x04, 0x05, 0x06, 0x07, 0x08};
            for (int b = 0; b < 3; b++) {
                context.runOnClient(mc -> ClientPlayNetworking.send(new RadioClientAudioPayload(
                        ch47Id, 1, true, true, "\u00A7c\u00A7lLive Spotify \u00A7kTest", "\u00A76Desktop   Artist\u0007",
                        12_000L, 180_000L, java.util.List.of(dummyOpus, dummyOpus))));
                context.waitTicks(2);
            }
            boolean liveActive = server.computeOnServer(s -> VehicleRadioManager.isLiveClientStream(ch47Uuid));
            long relayed = server.computeOnServer(s -> VehicleRadioManager.liveRelayedFrames(ch47Uuid));
            RadioStatePayload liveState = context.computeOnClient(mc -> VehicleRadioAudio.stateFor(ch47Id));
            SoundInstance echoSound = context.computeOnClient(mc -> VehicleRadioAudio.activeSound(ch47Id));
            LOG.info("[radio-test] live client relay: active={} relayedFrames={} title='{}' artist='{}' source='{}' echoSound={}",
                    liveActive, relayed,
                    liveState == null ? "null" : liveState.currentTitle(),
                    liveState == null ? "null" : liveState.currentArtist(),
                    liveState == null ? "null" : liveState.sourceUrl(), echoSound);
            check(liveActive, "server did not activate live client-app radio session");
            check(relayed >= 6L, "server did not accept client Opus frames: " + relayed);
            check(liveState != null && liveState.active() && liveState.playing()
                    && VehicleRadioManager.isLiveSpotifySource(liveState.sourceUrl())
                    && "Live Spotify Test".equals(liveState.currentTitle())
                    && "Desktop Artist".equals(liveState.currentArtist()),
                    "live Spotify metadata/sanitization did not sync cleanly: " + liveState);
            check(echoSound == null, "ZERO DOUBLE AUDIO VIOLATED: broadcaster received their own RadioSound!");

            // Pressing PLAY_PAUSE on a live broadcast must NOT kill the live broadcast or reload old URL.
            context.runOnClient(mc -> ClientPlayNetworking.send(RadioActionPayload.simple(ch47Id, RadioActionPayload.Action.PLAY_PAUSE)));
            context.waitTicks(4);
            check(server.computeOnServer(s -> VehicleRadioManager.isLiveClientStream(ch47Uuid)),
                    "PLAY_PAUSE killed an active live client broadcast!");

            // Server upload rate limit: a sudden burst of 36 frames in 1 tick must be capped by the token bucket.
            long beforeBurst = server.computeOnServer(s -> VehicleRadioManager.liveRelayedFrames(ch47Uuid));
            context.runOnClient(mc -> {
                var sixFrames = java.util.List.of(dummyOpus, dummyOpus, dummyOpus, dummyOpus, dummyOpus, dummyOpus);
                for (int i = 0; i < 6; i++) {
                    ClientPlayNetworking.send(new RadioClientAudioPayload(
                            ch47Id, 1, true, true, "Live Spotify Test", "Desktop Artist", 13_000L, 180_000L, sixFrames));
                }
            });
            context.waitTicks(2);
            long burstAccepted = server.computeOnServer(s -> VehicleRadioManager.liveRelayedFrames(ch47Uuid)) - beforeBurst;
            LOG.info("[radio-test] live rate-limit burst: sent=36 accepted={}", burstAccepted);
            check(burstAccepted <= 16L, "upload rate limiter did not cap burst (accepted " + burstAccepted + " / 36)");

            // Stop synthetic client relay cleanly.
            context.runOnClient(mc -> ClientPlayNetworking.send(RadioClientAudioPayload.stop(ch47Id, 1)));
            context.waitTicks(6);
            check(!server.computeOnServer(s -> VehicleRadioManager.isLiveClientStream(ch47Uuid)),
                    "live client stream did not stop cleanly");

            // If desktop Spotify.exe is open on this host, exercise real WASAPI + pure-FFM GSMTC + silent-sink routing & restore.
            if (SpotifyWasapiCapture.findSpotifyRootPid() >= 0L) {
                long startNs = System.nanoTime();
                boolean started = context.computeOnClient(mc -> SpotifyClientStreamer.start(ch47Id));
                long startMs = (System.nanoTime() - startNs) / 1_000_000L;
                check(started, "SpotifyClientStreamer failed to attach to running Spotify.exe");
                SpotifyClientStreamer.awaitLifecycleIdle();
                context.waitTicks(35);
                context.runOnClient(mc -> VehicleRadioScreen.open(ch47Id));
                context.waitTicks(8);
                context.takeScreenshot("vehicle_radio_screen_spotify");
                boolean stillLive = context.computeOnClient(mc -> SpotifyClientStreamer.isBroadcastingVehicle(ch47Id));
                boolean inGame3d = context.computeOnClient(mc -> SpotifyClientStreamer.isInGameAudioActive());
                String sink = context.computeOnClient(mc -> SpotifyClientStreamer.isolatedSinkName());
                var snap = context.computeOnClient(mc -> SpotifyClientStreamer.liveSnapshot());
                LOG.info("[radio-test] real Spotify.exe attach: startMs={} live={} inGame3d={} sink='{}' gsmtcFound={} title='{}' artist='{}'",
                        startMs, stillLive, inGame3d, sink, snap.found(), snap.title(), snap.artist());
                check(stillLive, "SpotifyClientStreamer stopped unexpectedly: " + SpotifyClientStreamer.lastNotice());
                check(snap.found(), "pure-FFM WinRT GSMTC did not find running Spotify session");
                if (!inGame3d) {
                    SoundInstance spotifyEcho = context.computeOnClient(mc -> VehicleRadioAudio.activeSound(ch47Id));
                    check(spotifyEcho == null, "ZERO DOUBLE AUDIO VIOLATED when fallback no-echo mode is active!");
                }
                long stopMs = context.computeOnClient(mc -> {
                    mc.setScreen(null);
                    long t0 = System.nanoTime();
                    SpotifyClientStreamer.stop(true);
                    return (System.nanoTime() - t0) / 1_000_000L;
                });
                LOG.info("[radio-test] real Spotify.exe stop main-thread time: {}ms", stopMs);
                check(stopMs < 150L, "SpotifyClientStreamer.stop() blocked main thread for " + stopMs + "ms!");
                SpotifyClientStreamer.awaitLifecycleIdle();
                context.waitTicks(6);
                check(!SpotifyAudioRouter.isSpotifyIsolated(), "SpotifyAudioRouter did not restore Spotify output on stop!");
            }
            LOG.info("[radio-test] COMPLETE");
        } finally {
            context.runOnClient(mc -> mc.options.renderDistance().set(previousDistance));
        }
    }

    private record Sample(int source, boolean playing, boolean relative, Vec3 position, float gain, float pitch) {}

    private static Sample sample(Minecraft mc, int vehicleId) {
        try {
            SoundInstance sound = VehicleRadioAudio.activeSound(vehicleId);
            check(sound != null, "no active VehicleRadioAudio sound for vehicle " + vehicleId);
            Field engineField = SoundManager.class.getDeclaredField("soundEngine");
            engineField.setAccessible(true);
            SoundEngine engine = (SoundEngine) engineField.get(mc.getSoundManager());
            Field mapField = SoundEngine.class.getDeclaredField("instanceToChannel");
            mapField.setAccessible(true);
            Map<?, ?> channels = (Map<?, ?>) mapField.get(engine);
            ChannelAccess.ChannelHandle handle = (ChannelAccess.ChannelHandle) channels.get(sound);
            check(handle != null && !handle.isStopped(), "radio sound has no OpenAL channel");
            CompletableFuture<Sample> result = new CompletableFuture<>();
            handle.execute(channel -> {
                try {
                    Field f = channel.getClass().getDeclaredField("source");
                    f.setAccessible(true);
                    int src = f.getInt(channel);
                    float[] pos = new float[3];
                    AL10.alGetSourcefv(src, AL10.AL_POSITION, pos);
                    result.complete(new Sample(
                            src,
                            AL10.alGetSourcei(src, AL10.AL_SOURCE_STATE) == AL10.AL_PLAYING,
                            AL10.alGetSourcei(src, AL10.AL_SOURCE_RELATIVE) != 0,
                            new Vec3(pos[0], pos[1], pos[2]),
                            AL10.alGetSourcef(src, AL10.AL_GAIN),
                            AL10.alGetSourcef(src, AL10.AL_PITCH)
                    ));
                } catch (Throwable t) {
                    result.completeExceptionally(t);
                }
            });
            return result.get(5, TimeUnit.SECONDS);
        } catch (Exception e) {
            throw new AssertionError("Cannot read radio OpenAL channel", e);
        }
    }

    private static void check(boolean passed, String message) {
        if (!passed) {
            LOG.error("[radio-test] FAILED: {}", message);
            throw new AssertionError(message);
        }
    }
}
