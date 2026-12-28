package ttv.migami.jeg.gametest;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.util.Mth;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import ttv.migami.jeg.client.KeyBindings;
import ttv.migami.jeg.network.NetworkHandler;
import ttv.migami.jeg.vehicle.cabin.CabinNetwork;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;

/**
 * A helicopter flown fast with the mouse aimed down, the pilot gets up (into the CH-47's cabin, or to the other seat of
 * the AH-6 and Mi-28) and sits back down (the user, 2026-11-28, yftm.29: "The chinook points downwards and rubber-bands
 * all over the place glitching ... flying fast in one direction then getting out of the pilot's seat to walk around in
 * the cabin then getting back into the pilot seat again").
 * <ul>
 *     <li>Without a pilot the hover levels the nose: the pilot's mouse aim goes with the pilot (it used to stay, nose down).</li>
 *     <li>Back in the pilot's seat the server and the pilot's client fly the same aircraft. Recorded from the tick the
 *     re-boarding is ordered, hands off: at most one correction, the client's pitch within 3 degrees and its position within
 *     half a block of the server's at the same game time, no pitch step over 2 degrees a tick, and no lurch (the speed
 *     within 1 m/s of what it was, through the first second).</li>
 *     <li>A correction taken while banking in a strafe carries the roll too: the client's pitch, roll and position agree
 *     with the server's afterwards (its thrust bank was left where it had been, so the correction was undone and came
 *     again).</li>
 * </ul>
 * The aim is set with the real mouse ({@code moveCursor}); the numbers are logged tick by tick. A setup that did not
 * come out as described is reported as a setup failure, apart from the behaviour under test.
 */
public class HelicopterReboardClientGameTest implements FabricClientGameTest {
    private static final Logger LOG = LoggerFactory.getLogger("jeg-gametest");
    /** Flight is along +Z from the origin: the strip is kept loaded for the server's own ticking. */
    private static final String FORCELOAD = "forceload add -16 -16 16 1000";
    private static final int PITCH = 0, X = 1, Y = 2, Z = 3, AIM = 6, SHOWN_AIM = 7, SPEED = 9, SERVER_TIME = 10, PREDICTING = 11, TIME = 12, ROLL = 13, YAW = 14, BANK = 15;
    /** Ticks of the first second the speed's change is compared over with the reference flight. */
    private static final int REFERENCE_TICKS = 20;

    /** How the pilot gets up: into the cabin (dismount key) or to the other seat (change-seat). */
    private enum GetUp { CABIN, SEAT }

    /** Mouse movement per tick of a turning scenario (the motion's drift at the re-board grows with it: 12 -> 0.08, 36 -> 0.23 degrees a tick; the check wants 0.3). */
    private static final double TURN_PIXELS = 64.0D;

    /**
     * {@code turn}: the pilot turns (the mouse moved sideways) until they get up, so the heading and the motion are still
     * changing at the re-board. {@code reference}: the same flight is first run without re-boarding (the pilot stays in the
     * cabin, the helicopter flying on hands off with no change of pilot), and the re-boarded flight's speed is held to it.
     */
    private record Scenario(String label, String id, GetUp getUp, int delayTicks, boolean hoverOnly, int serverTickRate, boolean turn, boolean reference) {
    }

    /** The speed's change from the moment of the re-board order, per tick, on the server and on the client. */
    private record Trajectory(double[] server, double[] client) {
    }

    @Override
    public void runTest(ClientGameTestContext context) {
        try (TestSingleplayerContext world = context.worldBuilder().create()) {
            world.getClientLevel().waitForChunksRender();
            TestServerContext server = world.getServer();
            server.runCommand("gamemode creative @a");
            server.runCommand("time set noon");
            server.runCommand(FORCELOAD);
            context.waitTicks(20);
            StringBuilder failures = new StringBuilder();
            Scenario[] scenarios = {
                    new Scenario("ch47-hover", "ch47", GetUp.CABIN, 0, true, 20, false, false),
                    new Scenario("ch47-3s", "ch47", GetUp.CABIN, 60, false, 20, false, true),
                    new Scenario("ch47-half-second", "ch47", GetUp.CABIN, 10, false, 20, false, true),
                    // The pilot gets up in a turn and sits back down with the heading and the motion still changing.
                    new Scenario("ch47-turn-half-second", "ch47", GetUp.CABIN, 10, false, 20, true, true),
                    new Scenario("ch47-turn-3s", "ch47", GetUp.CABIN, 60, false, 20, true, false),
                    new Scenario("ah6-seat", "ah6", GetUp.SEAT, 40, false, 20, false, false),
                    new Scenario("mi28-seat", "mi28", GetUp.SEAT, 40, false, 20, false, false),
                    // The server runs behind on ticks (the user's server, 2026-11-28): the same re-boarding at 12 ticks a second.
                    new Scenario("ch47-3s-slow-server", "ch47", GetUp.CABIN, 60, false, 12, false, false),
            };
            for (Scenario scenario : scenarios) {
                Trajectory reference = scenario.reference() ? this.run(context, server, scenario, false, null, failures) : null;
                this.run(context, server, scenario, true, reference, failures);
            }
            // The play-test's AH-6 (2026-12-02): flown fast, the change-seat key round to the pilot's seat, the nose must stay put.
            // At speed: the key pressed round straight away, a second per seat, as the play-test did (the drift needed speed).
            this.seatRoundTrip(context, server, "ah6", true, failures);
            this.seatRoundTrip(context, server, "mi28", true, failures);
            // From a settled hover: the play-test saw no drift this way.
            this.seatRoundTrip(context, server, "ah6", false, failures);
            this.seatRoundTrip(context, server, "mi28", false, failures);
            this.sendOncePerPlayer(context, server, failures);
            this.bankedCorrection(context, server, false, failures);
            // The check on the accepted correction must fail with the roll left out of the carry: otherwise it guards nothing.
            VehicleEntity.rollCarryDisabledForTest = true;
            try {
                this.bankedCorrection(context, server, true, failures);
            } finally {
                VehicleEntity.rollCarryDisabledForTest = false;
            }
            server.runCommand("tick rate 20");
            if (!failures.isEmpty()) {
                throw new AssertionError("Helicopter re-boarded mid-flight:\n" + failures);
            }
        }
    }

    /** Summons {@code id}, boards it and lets it hover for four seconds; returns its entity id. */
    private int board(ClientGameTestContext context, TestServerContext server, String id) {
        server.runCommand("tick rate 20");
        server.runCommand("gamemode creative @a");
        server.runCommand("tp @p 0.5 -45 0.5 0 0");
        server.runCommand("summon jeg:" + id + " 0.5 -45 0.5");
        context.waitTicks(5);
        server.runCommand("ride @p mount @e[type=jeg:" + id + ",limit=1,sort=nearest]");
        context.waitFor(mc -> mc.player.getVehicle() instanceof VehicleEntity);
        int entityId = server.computeOnServer(s -> s.getPlayerList().getPlayers().get(0).getVehicle().getId());
        context.waitTicks(80);
        return entityId;
    }

    private Trajectory run(ClientGameTestContext context, TestServerContext server, Scenario sc, boolean reboard, Trajectory reference, StringBuilder failures) {
        String tag = "[reboard " + sc.label() + (reboard ? "" : " reference") + "]";
        int id = this.board(context, server, sc.id());
        // The level hover's pitch, measured before anything is flown: the nose is judged against it.
        double level = server.computeOnServer(s -> sample((VehicleEntity) s.overworld().getEntity(id)))[PITCH];

        // The mouse pushed down in the hover until the aim is 30 degrees, then flown fast with W held.
        float aim = 0.0F;
        for (int i = 0; i < 200 && aim < 30.0F; i++) {
            context.getInput().moveCursor(0.0D, 30.0D);
            context.waitTick();
            aim = context.computeOnClient(mc -> ((VehicleEntity) mc.level.getEntity(id)).helicopterAimDebug()[0]);
        }
        context.getInput().holdKey(options -> options.keyUp);
        context.waitTicks(100);
        double[] flying = server.computeOnServer(s -> sample((VehicleEntity) s.overworld().getEntity(id)));
        LOG.info("{} flying: speed {} m/s, pitch {} (level hover {}), aim client {} server {}, z {}", tag, flying[SPEED], flying[PITCH], level, aim, flying[AIM], flying[Z]);
        if (aim < 29.0F || flying[AIM] < 25.0F) {
            failures.append(tag).append(" SETUP: the mouse aim should be 30 degrees (client ").append(aim)
                    .append(", server ").append(flying[AIM]).append(")\n");
        }
        if (flying[SPEED] < 10.0D) {
            failures.append(tag).append(" SETUP: it should be flying fast: ").append(flying[SPEED]).append(" m/s\n");
        }
        server.runCommand("tick rate " + sc.serverTickRate());
        if (sc.turn()) {
            // Turning: the mouse moved sideways every tick (the same turn each run), through the calibration to the get-up.
            for (int i = 0; i < 40; i++) {
                context.getInput().moveCursor(TURN_PIXELS, 0.0D);
                context.waitTick();
            }
        }
        int skew = this.calibrate(context, server, id, tag, sc.turn(), failures);

        // The pilot gets up.
        context.getInput().releaseKey(options -> options.keyUp);
        if (sc.getUp() == GetUp.CABIN) {
            context.getInput().pressKey(KeyBindings.VEHICLE_DISMOUNT);
        } else {
            server.runOnServer(s -> {
                var player = s.getPlayerList().getPlayers().get(0);
                ((VehicleEntity) player.getVehicle()).changeSeat(player);
            });
        }
        context.waitTicks(2);
        boolean up = server.computeOnServer(s -> {
            var player = s.getPlayerList().getPlayers().get(0);
            VehicleEntity v = (VehicleEntity) s.overworld().getEntity(id);
            return v.getControllingPassenger() != player && (sc.getUp() == GetUp.SEAT ? player.getVehicle() == v : CabinNetwork.isAboard(player) || player.getVehicle() == null);
        });
        if (!up) {
            // A required way of getting up that cannot be done is a failure, not a skip.
            failures.append(tag).append(" SETUP: the pilot could not get up (").append(sc.getUp()).append(")\n");
            this.cleanUp(context, server, sc);
            return null;
        }

        if (sc.hoverOnly()) {
            this.hover(context, server, id, tag, level, failures);
            this.cleanUp(context, server, sc);
            return null;
        }

        // In the cabin (or in the other seat) for a while, hands off.
        double previousSpeed = flying[SPEED];
        double preMaxStep = 0.0D;
        double yawRateAtReboard = 0.0D, previousYaw = Double.NaN, driftRateAtReboard = 0.0D, previousDrift = Double.NaN;
        for (int i = 2; i < sc.delayTicks(); i++) {
            context.waitTick();
            double[] s = server.computeOnServer(sv -> sample((VehicleEntity) sv.overworld().getEntity(id)));
            if (i > 3) {
                preMaxStep = Math.max(preMaxStep, Math.abs(s[SPEED] - previousSpeed));
            }
            if (!Double.isNaN(previousYaw)) {
                yawRateAtReboard = Mth.wrapDegrees((float) (s[YAW] - previousYaw));
            }
            // Hands off the heading is held at once, but the motion swings round after it: its direction's rate.
            double drift = Math.toDegrees(Math.atan2(s[4], s[5]));
            if (!Double.isNaN(previousDrift)) {
                driftRateAtReboard = Mth.wrapDegrees((float) (drift - previousDrift));
            }
            previousDrift = drift;
            previousSpeed = s[SPEED];
            previousYaw = s[YAW];
        }
        if (sc.turn() && sc.delayTicks() <= 20 && Math.max(Math.abs(yawRateAtReboard), Math.abs(driftRateAtReboard)) < 0.3D) {
            failures.append(tag).append(" SETUP: the heading or the motion should still be turning when the pilot sits down again: heading ")
                    .append(yawRateAtReboard).append(", motion ").append(driftRateAtReboard).append(" degrees a tick\n");
        }
        double[] atReboard = server.computeOnServer(s -> sample((VehicleEntity) s.overworld().getEntity(id)));
        double[] before = context.computeOnClient(mc -> clientSample((VehicleEntity) mc.level.getEntity(id)));

        // Recording starts here, before the re-boarding is ordered, and covers the hand-over itself. (The reference flight
        // orders nothing: the helicopter flies on hands off with no change of pilot.)
        int takeovers0 = server.computeOnServer(s -> NetworkHandler.takeoverPacketsSent());
        if (!reboard) {
            // Nothing.
        } else if (sc.getUp() == GetUp.CABIN) {
            server.runCommand("ride @p mount @e[type=jeg:" + sc.id() + ",limit=1,sort=nearest]");
        } else {
            // The change-seat key cycles on to the next free seat (the AH-6 has four): round to the pilot's again.
            server.runOnServer(s -> {
                var player = s.getPlayerList().getPlayers().get(0);
                VehicleEntity v = (VehicleEntity) player.getVehicle();
                for (int i = 0; i < 8 && v.getControllingPassenger() != player; i++) {
                    v.changeSeat(player);
                }
            });
        }
        LOG.info("{} re-boarding after {} ticks: server speed {} m/s, pitch {}, aim {} (shown {}), heading turning {} degrees a tick, motion turning {}", tag, sc.delayTicks(),
                atReboard[SPEED], atReboard[PITCH], atReboard[AIM], atReboard[SHOWN_AIM], yawRateAtReboard, driftRateAtReboard);

        int corrections0 = (int) before[SERVER_TIME];
        double[] serverDelta = new double[REFERENCE_TICKS], clientDelta = new double[REFERENCE_TICKS];
        double maxYawGap = 0.0D;
        double maxPitchGap = 0.0D, maxEarlyPitchGap = 0.0D, maxPosGap = 0.0D, maxPosPrevTick = 0.0D, maxPitchStep = 0.0D, firstPitchStep = 0.0D, postMaxStep = 0.0D;
        double speed0 = atReboard[SPEED], maxSpeedChange = 0.0D, serverMaxSpeedChange = 0.0D, maxSpeedDeviation = 0.0D;
        int predictingTicks = 0, compared = 0, firstPredicting = -1, corrections = 0;
        boolean piloting = false;
        Map<Long, double[]> serverByTime = new HashMap<>();
        double lastClientPitch = before[PITCH], lastClientSpeed = before[SPEED];
        StringBuilder timeline = new StringBuilder();
        int ticks = 100;
        for (int i = 0; i < ticks; i++) {
            context.waitTick();
            double[] sv = server.computeOnServer(s -> sample((VehicleEntity) s.overworld().getEntity(id)));
            double[] cl = context.computeOnClient(mc -> clientSample((VehicleEntity) mc.level.getEntity(id)));
            if (i == 0) {
                piloting = server.computeOnServer(s -> ((VehicleEntity) s.overworld().getEntity(id)).getControllingPassenger() == s.getPlayerList().getPlayers().get(0));
            }
            serverByTime.put((long) sv[SERVER_TIME], sv);
            if (i < REFERENCE_TICKS) {
                serverDelta[i] = sv[SPEED] - atReboard[SPEED];
                clientDelta[i] = cl[SPEED] - before[SPEED];
            }
            if (cl[PREDICTING] > 0.0D) {
                predictingTicks++;
                if (firstPredicting < 0) firstPredicting = i;
            }
            // Client and server compared at the same moment of the flight: the server sample the calibration found matching.
            double[] same = serverByTime.get((long) cl[TIME] + skew);
            double[] prev = serverByTime.get((long) cl[TIME] + skew - 1L);
            double gap = Double.NaN;
            if (same != null) {
                compared++;
                gap = dist(cl, same);
                // The first ticks still show the hull as this client watched it, three ticks late: a nose that is still falling
                // 2.5 degrees a tick (the aim easing out) is 4 degrees off the server's until the shown hull has eased over.
                if (i >= 5) {
                    maxPitchGap = Math.max(maxPitchGap, Math.abs(cl[PITCH] - same[PITCH]));
                }
                maxEarlyPitchGap = Math.max(maxEarlyPitchGap, Math.abs(cl[PITCH] - same[PITCH]));
                maxPosGap = Math.max(maxPosGap, gap);
                if (i >= 5) {
                    maxYawGap = Math.max(maxYawGap, Math.abs(Mth.wrapDegrees((float) (cl[YAW] - same[YAW]))));
                }
            }
            if (prev != null) {
                maxPosPrevTick = Math.max(maxPosPrevTick, dist(cl, prev));
            }
            if (i == 0) {
                firstPitchStep = Math.abs(cl[PITCH] - lastClientPitch);
            } else {
                maxPitchStep = Math.max(maxPitchStep, Math.abs(cl[PITCH] - lastClientPitch));
            }
            if (i < 20) {
                if (same != null) {
                    maxSpeedDeviation = Math.max(maxSpeedDeviation, Math.abs(cl[SPEED] - same[SPEED]));
                }
                postMaxStep = Math.max(postMaxStep, Math.abs(cl[SPEED] - lastClientSpeed));
                maxSpeedChange = Math.max(maxSpeedChange, Math.abs(cl[SPEED] - speed0));
                serverMaxSpeedChange = Math.max(serverMaxSpeedChange, Math.abs(sv[SPEED] - speed0));
            }
            lastClientPitch = cl[PITCH];
            lastClientSpeed = cl[SPEED];
            corrections = (int) cl[SERVER_TIME] - corrections0;
            if (i < 30 || i % 10 == 0) {
                timeline.append(String.format(Locale.ROOT, " %d:p%.1f/%.1f v%.1f/%.1f gap%.2f c%d%s", i, cl[PITCH], sv[PITCH], cl[SPEED], sv[SPEED], gap, corrections,
                        cl[PREDICTING] > 0.0D ? "" : "(not predicting)"));
            }
        }
        context.takeScreenshot("heli_reboard_" + sc.label() + (reboard ? "" : "_reference"));
        int takeovers = server.computeOnServer(s -> NetworkHandler.takeoverPacketsSent()) - takeovers0;
        LOG.info("{} first second's speed change, tick by tick, client {} server {}", tag, fmt(clientDelta), fmt(serverDelta));
        if (!reboard) {
            LOG.info("{} (the reference flight: no change of pilot) takeover packets {}", tag, takeovers);
            if (takeovers != 0) {
                failures.append(tag).append(" nobody sat down, but ").append(takeovers).append(" takeover packets were sent\n");
            }
            this.cleanUp(context, server, sc);
            return new Trajectory(serverDelta, clientDelta);
        }
        LOG.info("{} after re-boarding, hands off {} ticks: predicting {} ticks (from {}), corrections {}, same-tick: max pitch gap {} (from tick 5; over all {}), max position gap {} "
                        + "({} ticks compared, server sample offset {}; against the one before {}), max pitch step {} (the first tick's {}), speed {} m/s at re-boarding: the client's moved up to {} "
                        + "in 1 s (server's {}; the client's from the server's {}), max speed step {} m/s a tick (before: {}); tick:pitch client/server v client/server gap corrections{}",
                tag, ticks, predictingTicks, firstPredicting, corrections, maxPitchGap, maxEarlyPitchGap, maxPosGap, compared, skew, maxPosPrevTick, maxPitchStep, firstPitchStep,
                speed0, maxSpeedChange, serverMaxSpeedChange, maxSpeedDeviation, postMaxStep, preMaxStep, timeline);

        if (!piloting) {
            failures.append(tag).append(" SETUP: the player should be the pilot again after re-boarding\n");
        }
        if (firstPredicting < 0 || firstPredicting > 5 || predictingTicks < ticks - 6) {
            failures.append(tag).append(" the pilot's client should be predicting the flight from the first ticks (from tick ").append(firstPredicting)
                    .append(", ").append(predictingTicks).append(" of ").append(ticks).append(" ticks)\n");
        }
        if (compared < ticks / 2) {
            failures.append(tag).append(" SETUP: too few same-tick samples to compare: ").append(compared).append('\n');
        }
        if (corrections > 1) {
            failures.append(tag).append(" the pilot's client should be corrected at most once, it was ").append(corrections).append(" times\n");
        }
        if (maxPitchGap > 3.0D) {
            failures.append(tag).append(" client and server pitch should stay within 3 degrees, they were ").append(maxPitchGap).append(" apart\n");
        }
        if (maxYawGap > 3.0D) {
            failures.append(tag).append(" client and server heading should stay within 3 degrees, they were ").append(maxYawGap).append(" apart\n");
        }
        if (takeovers != 1) {
            failures.append(tag).append(" the new pilot should be sent exactly one takeover, it was sent ").append(takeovers).append('\n');
        }
        if (reference != null) {
            // The first second after the re-board, the speed changes as it does in the same flight with no change of pilot.
            double serverExcess = 0.0D, clientExcess = 0.0D;
            for (int i = 0; i < REFERENCE_TICKS; i++) {
                serverExcess = Math.max(serverExcess, Math.abs(serverDelta[i] - reference.server()[i]));
                clientExcess = Math.max(clientExcess, Math.abs(clientDelta[i] - reference.client()[i]));
            }
            LOG.info("{} against the reference flight: the speed's change differs by up to {} m/s on the server, {} on the client", tag, serverExcess, clientExcess);
            if (serverExcess > 0.5D || clientExcess > 0.5D) {
                failures.append(tag).append(" re-boarding should change the speed no differently from the same flight with no change of pilot (within 0.5 m/s): server ")
                        .append(serverExcess).append(", client ").append(clientExcess).append('\n');
            }
        }
        if (maxPosGap > 0.5D) {
            failures.append(tag).append(" client and server position should stay within 0.5 block, they were ").append(maxPosGap).append(" apart\n");
        }
        if (maxPitchStep > 2.0D || firstPitchStep > 3.0D) {
            failures.append(tag).append(" the pitch should not step over 2 degrees a tick (3 on the first, with the nose's own motion), it stepped ")
                    .append(maxPitchStep).append(" (the first ").append(firstPitchStep).append(")\n");
        }
        // A speed step of half a metre a second in one tick over the autopilot's own is a lurch.
        if (postMaxStep > preMaxStep + 0.5D) {
            failures.append(tag).append(" re-boarding should not lurch: the speed changed ").append(postMaxStep)
                    .append(" m/s in a tick (the autopilot's own ").append(preMaxStep).append(")\n");
        }
        // At any speed: through the first second the speed the pilot sees stays within 1 m/s of the server's own. (Hands off
        // the helicopter bleeds its speed off by itself, a few m/s a second from a few m/s; that is the server's flight, not a lurch.)
        if (maxSpeedDeviation > 1.0D) {
            failures.append(tag).append(" re-boarding should not lurch: the speed the pilot sees moved ").append(maxSpeedDeviation)
                    .append(" m/s from the server's in the first second (from ").append(speed0).append(" m/s; the server's own change ")
                    .append(serverMaxSpeedChange).append(")\n");
        }
        this.cleanUp(context, server, sc);
        return new Trajectory(serverDelta, clientDelta);
    }

    /**
     * The play-test's AH-6 (TEST.md, 2026-12-02): flown at about 20 m/s with the mouse aim down, W released, the change-seat KEY
     * pressed (as a player does, not the server's changeSeat) and the pilot left in the other seats for a second each, then back
     * in the pilot's seat, hands off: the hull's pitch stayed where it settled. The play-test saw it climb nose-up from 0 to -31
     * degrees in 20 s with the mouse still. The existing {@code ah6-seat} scenario cycled the seats in one tick and watched 5 s,
     * and compared the client with the server (both drift together); this one takes the pitch against its own settled value.
     */
    private void seatRoundTrip(ClientGameTestContext context, TestServerContext server, String vehicle, boolean atSpeed, StringBuilder failures) {
        String tag = "[reboard " + vehicle + "-seat-round-trip" + (atSpeed ? "-at-speed" : "-from-hover") + "]";
        int id = this.board(context, server, vehicle);
        // Flown as the play-test did: the mouse pushed down for 40 ticks, then W for 90.
        for (int i = 0; i < 40; i++) {
            context.getInput().moveCursor(0.0D, 20.0D);
            context.waitTick();
        }
        context.getInput().holdKey(options -> options.keyUp);
        context.waitTicks(90);
        context.getInput().releaseKey(options -> options.keyUp);
        double[] flying = server.computeOnServer(s -> sample((VehicleEntity) s.overworld().getEntity(id)));
        LOG.info("{} flying: speed {} m/s, pitch {}, aim {}", tag, flying[SPEED], flying[PITCH], flying[AIM]);
        if (flying[SPEED] < 5.0D) {
            failures.append(tag).append(" SETUP: it should have been flying: ").append(flying[SPEED]).append(" m/s\n");
        }

        double[] settled;
        if (atSpeed) {
            // Straight round the seats while it is still moving: the level it ends at is a hover, pitch 0.
            settled = new double[flying.length];
        } else {
            // The first change of seat: the crew-off hover brakes and levels (the Mi-28 takes longer than 5 s).
            this.pressChangeSeat(context);
            int waited = 0;
            do {
                context.waitTicks(20);
                waited += 20;
                settled = server.computeOnServer(s -> sample((VehicleEntity) s.overworld().getEntity(id)));
            } while (waited < 400 && (settled[SPEED] > 1.0D || Math.abs(settled[PITCH]) > 3.0D));
            LOG.info("{} pilot in the next seat for {} ticks: speed {} m/s, pitch {}, aim {}", tag, waited, settled[SPEED], settled[PITCH], settled[AIM]);
            if (settled[SPEED] > 1.0D || Math.abs(settled[PITCH]) > 3.0D) {
                failures.append(tag).append(" SETUP: the hover should have settled level: speed ").append(settled[SPEED]).append(", pitch ").append(settled[PITCH]).append('\n');
            }
        }

        // On round to the pilot's seat, a second in each (the AH-6 has four seats, the Mi-28 two).
        for (int presses = 0; presses < 8; presses++) {
            if (atSpeed && presses == 0) {
                this.pressChangeSeat(context);
                context.waitTicks(20);
                continue;
            }
            boolean piloting = server.computeOnServer(s -> ((VehicleEntity) s.overworld().getEntity(id)).getControllingPassenger() == s.getPlayerList().getPlayers().get(0));
            if (piloting) {
                break;
            }
            this.pressChangeSeat(context);
            context.waitTicks(20);
        }
        boolean piloting = server.computeOnServer(s -> ((VehicleEntity) s.overworld().getEntity(id)).getControllingPassenger() == s.getPlayerList().getPlayers().get(0));
        if (!piloting) {
            failures.append(tag).append(" SETUP: the change-seat key should have brought the player round to the pilot's seat\n");
            this.cleanUp(context, server, new Scenario("round-trip", vehicle, GetUp.SEAT, 0, false, 20, false, false));
            return;
        }

        // Hands off for 20 s: the pitch against the settled value, and where the aim, the shown aim and the thrust tilt are (what runs away).
        double level = settled[PITCH];
        double maxDrift = 0.0D, maxAim = 0.0D;
        StringBuilder timeline = new StringBuilder();
        for (int i = 0; i < 400; i++) {
            context.waitTick();
            double[] sv = server.computeOnServer(s -> sample((VehicleEntity) s.overworld().getEntity(id)));
            // At speed the first 10 s are the brake to a hover (the nose rises and falls back); the drift is judged after it.
            if (!atSpeed || i >= 200) {
                maxDrift = Math.max(maxDrift, Math.abs(sv[PITCH] - level));
            }
            maxAim = Math.max(maxAim, Math.abs(sv[AIM]));
            if (i % 20 == 0) {
                double[] cl = context.computeOnClient(mc -> clientSample((VehicleEntity) mc.level.getEntity(id)));
                // What the pilot's client sends as the mouse: the smoothed value, the delta it is made from, and the cursor row.
                double[] mouse = context.computeOnClient(mc -> new double[]{ttv.migami.jeg.vehicle.client.VehicleClientState.mouseLerpY(),
                        ttv.migami.jeg.vehicle.client.VehicleClientState.mouseDeltaY(), mc.mouseHandler.ypos()});
                timeline.append(String.format(Locale.ROOT, " %d:p%.1f/%.1f aim%.2f/%.2f shown%.2f tilt%.2f v%.1f mouseY%.3f dY%.2f row%.0f", i, cl[PITCH], sv[PITCH], cl[AIM], sv[AIM], sv[SHOWN_AIM], sv[8], sv[SPEED], mouse[0], mouse[1], mouse[2]));
            }
        }
        context.takeScreenshot("heli_reboard_" + vehicle + "_seat_round_trip" + (atSpeed ? "_at_speed" : "_from_hover"));
        LOG.info("{} 20 s hands off after the round trip: pitch within {} degrees of the settled {}, server aim up to {}; tick:pitch client/server aim client/server shown tilt v mouseY(lerp) dY cursor-row{}",
                tag, maxDrift, level, maxAim, timeline);
        if (maxDrift > 3.0D) {
            failures.append(tag).append(" back in the pilot's seat, hands off, the pitch should stay within 3 degrees of what it settled at (").append(level)
                    .append("): it moved ").append(maxDrift).append(" degrees (server aim up to ").append(maxAim).append(")\n");
        }
        this.cleanUp(context, server, new Scenario("round-trip", vehicle, GetUp.SEAT, 0, false, 20, false, false));
    }

    /** The change-seat key, as a player presses it. */
    private void pressChangeSeat(ClientGameTestContext context) {
        context.getInput().pressKey(KeyBindings.VEHICLE_CHANGE_SEAT);
        context.waitTick();
    }

    private static String fmt(double[] values) {
        StringBuilder out = new StringBuilder("[");
        for (int i = 0; i < values.length; i++) {
            out.append(i == 0 ? "" : " ").append(String.format(Locale.ROOT, "%.2f", values[i]));
        }
        return out.append(']').toString();
    }

    /** One state broadcast reaches a player who is both tracking the helicopter and near it once, not twice. */
    private void sendOncePerPlayer(ClientGameTestContext context, TestServerContext server, StringBuilder failures) {
        String tag = "[reboard send-once]";
        int id = this.board(context, server, "ch47");
        int sent = server.computeOnServer(s -> {
            VehicleEntity v = (VehicleEntity) s.overworld().getEntity(id);
            int before = NetworkHandler.statePacketsSent();
            NetworkHandler.broadcastForcedVehicleState(v);
            return NetworkHandler.statePacketsSent() - before;
        });
        int players = server.computeOnServer(s -> s.getPlayerList().getPlayers().size());
        LOG.info("{} one forced state broadcast sent {} packets to {} player(s) that are tracking it and within 64 blocks", tag, sent, players);
        if (sent != players) {
            failures.append(tag).append(" a forced state should reach each player once: ").append(sent).append(" packets for ").append(players).append(" player(s)\n");
        }
        this.cleanUp(context, server, new Scenario("send-once", "ch47", GetUp.CABIN, 0, false, 20, false, false));
    }

    /**
     * A correction taken while banking in a strafe: the client's flight state is knocked off (nose up, rolled, four
     * blocks sideways), the server's states correct it, and afterwards pitch, roll and position agree.
     */
    private void bankedCorrection(ClientGameTestContext context, TestServerContext server, boolean rollCarryRemoved, StringBuilder realFailures) {
        // With the roll carry removed only the check on the accepted correction counts (it must fail); the rest is not judged.
        StringBuilder failures = rollCarryRemoved ? new StringBuilder() : realFailures;
        String tag = rollCarryRemoved ? "[reboard banked-correction, roll carry removed]" : "[reboard banked-correction]";
        int id = this.board(context, server, "ch47");
        context.getInput().holdKey(options -> options.keyLeft);
        context.waitTicks(40);
        int corrections0;
        double[] banked = server.computeOnServer(s -> sample((VehicleEntity) s.overworld().getEntity(id)));
        LOG.info("{} strafing: server roll {} speed {} m/s", tag, banked[ROLL], banked[SPEED]);
        if (Math.abs(banked[ROLL]) < 2.0D) {
            failures.append(tag).append(" SETUP: it should be banked in the strafe: roll ").append(banked[ROLL]).append('\n');
        }
        int skew = this.calibrate(context, server, id, tag, failures);
        corrections0 = context.computeOnClient(mc -> ((VehicleEntity) mc.level.getEntity(id)).predictionCorrections());
        // Past the 12 degrees of pitch a correction is taken at; the roll goes with it.
        context.runOnClient(mc -> ((VehicleEntity) mc.level.getEntity(id)).perturbPredictionForTest(14.0F, 18.0F, 0.0D));
        Map<Long, double[]> serverByTime = new HashMap<>();
        double lateRollGap = 0.0D, latePitchGap = 0.0D, latePosGap = 0.0D;
        int corrections = 0, seenCorrections = 0;
        double acceptRollGap = Double.NaN, acceptBankGap = Double.NaN;
        boolean accepted = false;
        StringBuilder timeline = new StringBuilder();
        for (int i = 0; i < 80; i++) {
            context.waitTick();
            double[] sv = server.computeOnServer(s -> sample((VehicleEntity) s.overworld().getEntity(id)));
            double[] cl = context.computeOnClient(mc -> clientSample((VehicleEntity) mc.level.getEntity(id)));
            serverByTime.put((long) sv[SERVER_TIME], sv);
            double[] same = serverByTime.get((long) cl[TIME] + skew);
            corrections = (int) cl[SERVER_TIME] - corrections0;
            if (same == null) {
                continue;
            }
            double rollGap = Math.abs(Mth.wrapDegrees((float) (cl[ROLL] - same[ROLL])));
            if (corrections > seenCorrections && !accepted) {
                // The tick the client accepted a correction: its roll and thrust bank are the server's now, not the knocked ones.
                accepted = true;
                acceptRollGap = rollGap;
                acceptBankGap = Math.abs(Mth.wrapDegrees((float) (cl[BANK] - same[ROLL])));
            }
            seenCorrections = corrections;
            double pitchGap = Math.abs(cl[PITCH] - same[PITCH]);
            double posGap = dist(cl, same);
            if (i >= 40) {
                lateRollGap = Math.max(lateRollGap, rollGap);
                latePitchGap = Math.max(latePitchGap, pitchGap);
                latePosGap = Math.max(latePosGap, posGap);
            }
            if (i < 40 && i % 2 == 0 || i % 10 == 0) {
                timeline.append(String.format(Locale.ROOT, " %d:roll%.1f/%.1f p%.1f/%.1f gap%.2f dx%+.2f c%d", i, cl[ROLL], same[ROLL], cl[PITCH], same[PITCH], posGap, cl[X] - same[X], corrections));
            }
        }
        context.getInput().releaseKey(options -> options.keyLeft);
        context.takeScreenshot("heli_reboard_banked_correction");
        boolean acceptOk = accepted && acceptRollGap <= 1.0D && acceptBankGap <= 1.0D;
        LOG.info("{} on the tick the correction was accepted: roll gap {} degrees, thrust bank gap {} (accepted {}) -> {}", tag, acceptRollGap, acceptBankGap, accepted,
                acceptOk ? "carried" : "not carried");
        if (rollCarryRemoved) {
            if (acceptOk) {
                realFailures.append(tag).append(" the check on the accepted correction should fail without the roll carry, it passed (roll gap ")
                        .append(acceptRollGap).append(", bank gap ").append(acceptBankGap).append(")\n");
            }
            this.cleanUp(context, server, new Scenario("banked", "ch47", GetUp.CABIN, 0, false, 20, false, false));
            return;
        }
        if (!acceptOk) {
            failures.append(tag).append(" the correction's roll and thrust bank should be the server's within 1 degree on the tick it is accepted: roll gap ")
                    .append(acceptRollGap).append(", bank gap ").append(acceptBankGap).append(" (accepted ").append(accepted).append(")\n");
        }
        LOG.info("{} after the knock: corrections {}, ticks 40-80: roll gap {}, pitch gap {}, position gap {}; tick:roll client/server pitch client/server gap corrections{}",
                tag, corrections, lateRollGap, latePitchGap, latePosGap, timeline);
        if (corrections > 2) {
            failures.append(tag).append(" the knock should take at most 2 corrections, it took ").append(corrections).append('\n');
        }
        if (lateRollGap > 3.0D || latePitchGap > 3.0D) {
            failures.append(tag).append(" after the correction roll and pitch should agree within 3 degrees (roll ").append(lateRollGap)
                    .append(", pitch ").append(latePitchGap).append(")\n");
        }
        if (latePosGap > 0.5D) {
            failures.append(tag).append(" after the correction the position should agree within 0.5 block: ").append(latePosGap).append('\n');
        }
        this.cleanUp(context, server, new Scenario("banked", "ch47", GetUp.CABIN, 0, false, 20, false, false));
    }

    /**
     * Which server sample the client's belongs with. Both are read between ticks, and the client's game time runs a tick
     * from the server's, so the same game time is not the same moment of the flight: in steady flight, before anything
     * is changed, the offset (in ticks) at which the two positions best agree is found. Returns it, and fails the setup
     * if even the best agrees worse than 0.15 block.
     */
    private int calibrate(ClientGameTestContext context, TestServerContext server, int id, String tag, StringBuilder failures) {
        return this.calibrate(context, server, id, tag, false, failures);
    }

    private int calibrate(ClientGameTestContext context, TestServerContext server, int id, String tag, boolean turning, StringBuilder failures) {
        Map<Long, double[]> serverByTime = new HashMap<>();
        java.util.List<double[]> clientSamples = new java.util.ArrayList<>();
        for (int i = 0; i < 14; i++) {
            if (turning) {
                context.getInput().moveCursor(TURN_PIXELS, 0.0D);
            }
            context.waitTick();
            double[] sv = server.computeOnServer(s -> sample((VehicleEntity) s.overworld().getEntity(id)));
            serverByTime.put((long) sv[SERVER_TIME], sv);
            clientSamples.add(context.computeOnClient(mc -> clientSample((VehicleEntity) mc.level.getEntity(id))));
        }
        int best = 0;
        double bestMean = Double.MAX_VALUE;
        double secondMean = Double.MAX_VALUE;
        StringBuilder log = new StringBuilder();
        for (int offset = -2; offset <= 3; offset++) {
            double sum = 0.0D;
            int n = 0;
            for (double[] cl : clientSamples) {
                double[] sv = serverByTime.get((long) cl[TIME] + offset);
                if (sv != null) {
                    sum += dist(cl, sv);
                    n++;
                }
            }
            double mean = n == 0 ? Double.MAX_VALUE : sum / n;
            log.append(String.format(Locale.ROOT, " %+d:%.3f", offset, mean));
            if (mean < bestMean) {
                secondMean = bestMean;
                bestMean = mean;
                best = offset;
            } else if (mean < secondMean) {
                secondMean = mean;
            }
        }
        LOG.info("{} calibration: mean client-server position gap by server sample offset{} -> offset {}", tag, log, best);
        // A turning helicopter is a little less exact (run 3: 0.157 once, 0.000 in the others): the offset is what is wanted here.
        // A gap over the limit still fails only if the offset is in doubt (round 4 run 2, mi28: 0.174 at +1 against 1.027 next).
        if (bestMean > (turning ? 0.3D : 0.15D) && bestMean * 3.0D > secondMean) {
            failures.append(tag).append(" SETUP: client and server never agree in steady flight (best offset ").append(best)
                    .append(", mean gap ").append(bestMean).append(")\n");
        }
        return best;
    }

    /** The pilot is up and stays up: the nose levels within 3 s and the helicopter hovers (height within a block over 5 s). */
    private void hover(ClientGameTestContext context, TestServerContext server, int id, String tag, double level, StringBuilder failures) {
        StringBuilder timeline = new StringBuilder();
        double minY = Double.MAX_VALUE, maxY = -Double.MAX_VALUE;
        double[] at3s = null, atEnd = null;
        for (int i = 2; i < 160; i++) {
            context.waitTick();
            double[] s = server.computeOnServer(sv -> sample((VehicleEntity) sv.overworld().getEntity(id)));
            if (i == 60) {
                at3s = s;
            }
            atEnd = s;
            if (i >= 60) {
                minY = Math.min(minY, s[Y]);
                maxY = Math.max(maxY, s[Y]);
            }
            if (i % 10 == 0) {
                timeline.append(String.format(Locale.ROOT, " %d:p%.1f aim%.1f/%.1f v%.1f y%.2f", i, s[PITCH], s[AIM], s[SHOWN_AIM], s[SPEED], s[Y]));
            }
        }
        context.takeScreenshot("heli_reboard_hover");
        LOG.info("{} pilot up: at 3 s pitch {} (level hover {}) aim {} (shown {}); height range over the next 5 s {}; tick:pitch aim/shown v y{}",
                tag, at3s[PITCH], level, at3s[AIM], at3s[SHOWN_AIM], maxY - minY, timeline);
        // 3 s on, the speed is still being worked off (8 m/s): hands off, the hull flares its nose up against it, by up to 6 degrees;
        // what must be gone is the pilot's aim (nose down), and once it has stopped the nose is level, either way.
        if (at3s[PITCH] - level > 3.0D || level - at3s[PITCH] > 8.0D) {
            failures.append(tag).append(" 3 s after the pilot got up the nose should be level (at most 3 degrees down, at most 8 up in the flare), level hover ")
                    .append(level).append(", it is ").append(at3s[PITCH]).append(" (aim ").append(at3s[AIM]).append(", shown ").append(at3s[SHOWN_AIM]).append(")\n");
        }
        if (Math.abs(atEnd[PITCH] - level) > 3.0D || atEnd[SPEED] > 1.0D) {
            failures.append(tag).append(" 8 s after the pilot got up it should hover, nose within 3 degrees of the level hover (").append(level)
                    .append("): pitch ").append(atEnd[PITCH]).append(", speed ").append(atEnd[SPEED]).append(" m/s\n");
        }
        if (maxY - minY > 1.0D) {
            failures.append(tag).append(" the helicopter should hover (height within 1 block over 5 s), it moved ").append(maxY - minY).append(" blocks\n");
        }
    }

    private void cleanUp(ClientGameTestContext context, TestServerContext server, Scenario sc) {
        server.runCommand("tick rate 20");
        context.getInput().releaseKey(options -> options.keyUp);
        context.getInput().releaseKey(options -> options.keyLeft);
        server.runCommand("kill @e[type=jeg:" + sc.id() + "]");
        context.waitTicks(10);
        server.runCommand("tp @p 0.5 -45 0.5 0 0");
        context.waitTicks(5);
    }

    /** {pitch, x, y, z, motion x, motion z, aim, shown aim, thrust tilt, horizontal speed m/s, game time, 0, game time, roll}. */
    private static double[] sample(VehicleEntity v) {
        var motion = v.getDeltaMovement();
        float[] aim = v.helicopterAimDebug();
        return new double[]{v.getXRot(), v.getX(), v.getY(), v.getZ(), motion.x, motion.z, aim[0], aim[1], aim[2],
                Math.hypot(motion.x, motion.z) * 20.0D, v.level().getGameTime(), 0.0D, v.level().getGameTime(), v.roll(), v.getYRot(), v.helicopterBankDebug()};
    }

    /** {@link #sample} on the client, with the corrections taken so far in the game-time slot and whether it is predicting. */
    private static double[] clientSample(VehicleEntity v) {
        double[] a = sample(v);
        a[SERVER_TIME] = v.predictionCorrections();
        a[PREDICTING] = v.isClientPredicting() ? 1.0D : 0.0D;
        return a;
    }

    private static double dist(double[] a, double[] b) {
        return Math.sqrt((a[X] - b[X]) * (a[X] - b[X]) + (a[Y] - b[Y]) * (a[Y] - b[Y]) + (a[Z] - b[Z]) * (a[Z] - b[Z]));
    }
}
