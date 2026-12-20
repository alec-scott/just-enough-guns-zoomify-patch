package ttv.migami.jeg.vehicle.client.audio;

import java.util.HashMap;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.AbstractTickableSoundInstance;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.sounds.SoundEngine;
import net.minecraft.client.sounds.WeighedSoundEvents;
import net.minecraft.util.RandomSource;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import ttv.migami.jeg.Reference;
import ttv.migami.jeg.vehicle.client.render.Ac130Props;
import ttv.migami.jeg.vehicle.client.render.Ac130Renderer;
import ttv.migami.jeg.vehicle.entity.Ac130Entity;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;
import ttv.migami.jeg.vehicle.util.VehicleSoundHelper;

final class Ac130Audio {
    private static final Map<VehicleEntity, Ac130Audio> ACTIVE = new HashMap<>();
    private final Map<String, JetAudio.Layer> loops = new HashMap<>();
    private final VehicleEntity jet;
    private boolean inside;
    private SoundEvent rollStart;
    private SoundEvent rise;
    private SoundEvent fall;
    private WeighedSoundEvents rollDefinition;
    private Ac130PowerMix powerMix;
    private RollStart intro;
    private RollStart starter;
    private RollStart transition;
    private final Ac130GroundMix groundMix = new Ac130GroundMix();
    private SoundEvent groundRun;
    private boolean singleGround;
    private float descentHz = 80.3F;
    private Ac130Renderer.SurfaceAngles angles;
    private float flap;
    private float strut;
    private float spool;
    private float mixPower;
    private float taxiTrim = 1F;
    private float throttle;
    private int nextBrake;
    private boolean damaged;
    private int airborneTicks;
    private int rolloutTicks;
    private float departure;
    private float approach;
    private int nextStrut;
    private int nextSurface;
    private int nextFlap;
    private final Ac130PropTone tone;
    private final float[] lastEngagement = new float[Ac130Props.COUNT];
    private final boolean[] wasBroken = new boolean[Ac130Props.COUNT];
    private boolean propsKnown;

    private Ac130Audio(VehicleEntity jet) {
        this.jet = jet;
        selectView();
        angles = Ac130Renderer.surfaceAngles(jet, 1F);
        flap = Ac130Renderer.flapTravel(jet);
        strut = Ac130Renderer.noseStrutOffset(jet, 1F);
        damaged = jet.isEngineDamaged();
        spool = jet.jetSpool();
        mixPower = spool;
        tone = new Ac130PropTone(jet.onGround());
        throttle = jet.jetThrottle();
    }

    private void selectView() {
        inside = JetAudio.inCockpit(jet);
        groundRun = optional("ground_run");
        rollStart = optional("roll_start");
        rise = optional("power_rise");
        fall = optional("power_fall");
    }

    static void transition(Minecraft mc, VehicleEntity jet, String clip) {
        var state = ACTIVE.computeIfAbsent(jet, Ac130Audio::new);
        if (state.transition != null) state.transition.stop(mc);
        state.transition = clip == null ? null : state.new RollStart(clip, true, true);
        if (state.transition != null) state.transition.play(mc);
    }

    static boolean hasGroundPair(Minecraft mc) {
        var manager = mc.getSoundManager();
        var outside = manager.getSoundEvent(Reference.id("vehicle.ac130.ground_run"));
        if (outside == null || outside.getWeight() == 0) return false;
        var cockpit = manager.getSoundEvent(Reference.id("vehicle.ac130.ground_run_cockpit"));
        return cockpit != null && cockpit.getWeight() > 0;
    }

    static boolean matches(VehicleEntity jet) {
        return "ac130".equals(jet.vehicleDataId().getPath());
    }

    static void tick(Minecraft mc, VehicleEntity jet) {
        if (jet instanceof Ac130Entity aircraft) {
            SoundEvent cue;
            while ((cue = aircraft.consumeCrewFlareSound()) != null) {
                mc.getSoundManager().play(SimpleSoundInstance.forUI(cue, 1F, .68F));
            }
        }
        ACTIVE.computeIfAbsent(jet, Ac130Audio::new).mix(mc);
    }

    static void prune(Minecraft mc) {
        ACTIVE.entrySet().removeIf(entry -> {
            Ac130Audio state = entry.getValue();
            if (state.jet.level() == mc.level && JetAudio.inRange(mc, state.jet)) {
                if (state.intro != null && state.intro.aboard && state.intro.full
                        && (mc.player == null || mc.player.getRootVehicle() != state.jet)) state.powerMix.abort();
                if (state.inside != JetAudio.inCockpit(state.jet)) {
                    var manager = mc.getSoundManager();
                    boolean samePack = state.rollDefinition == manager.getSoundEvent(state.rollStart.location());
                    state.loops.values().forEach(manager::stop);
                    state.loops.clear();
                    state.selectView();
                    if (samePack) state.rollDefinition = manager.getSoundEvent(state.rollStart.location());
                }
                return false;
            }
            state.stop(mc);
            return true;
        });
    }

    static void clear(Minecraft mc) {
        ACTIVE.values().forEach(state -> state.stop(mc));
        ACTIVE.clear();
    }

    private void stop(Minecraft mc) {
        loops.values().forEach(mc.getSoundManager()::stop);
        if (starter != null) starter.stop(mc);
        if (intro != null) intro.stop(mc);
        if (transition != null) transition.stop(mc);
    }

    private void mix(Minecraft mc) {
        if (transition != null && !transition.active(mc)) transition = null;
        loops.values().removeIf(JetAudio.Layer::isStopped);
        loops.values().forEach(layer -> layer.airframeGain = 0F);
        int tick = jet.tickCount;
        float power = Mth.clamp(jet.jetSpool(), 0F, 1F);
        var velocity = JetAudio.velocity(jet);
        float speed = (float) (velocity.horizontalDistance() / jet.jetTopSpeed());
        float vertical = Mth.clamp((float) velocity.y * 4F, -1F, 1F);
        boolean ground = jet.onGround();
        boolean landed = ground && airborneTicks >= 12 && jet.jetGear() > .95F && speed > .09F;
        airborneTicks = ground ? 0 : Math.min(airborneTicks + 1, 100);
        if (landed) {
            rolloutTicks = 80;
            float intensity = Mth.clamp((speed - .09F) * 4F, 0F, 1F);
            shot(mc, "tyre", .48F + .52F * intensity, .82F + .24F * intensity);
            nextBrake = tick + rolloutTicks;
        }
        if (!ground || speed < .01F) rolloutTicks = 0;
        if (rolloutTicks > 0) rolloutTicks--;
        mixPower = Mth.lerp(.28F, mixPower, power);
        // The renderer's own per-propeller numbers drive the propeller sound.
        var props = new Ac130Props.Snapshot[Ac130Props.COUNT];
        float live = 0F;
        for (int i = 0; i < props.length; i++) {
            props[i] = Ac130Renderer.propSnapshot(jet, i);
            live += propLive(props[i]);
        }
        live /= props.length;
        // The extended pack supplies individual prop layers and the idle trim.
        boolean extended = extended(mc);
        taxiTrim = ground && inside && extended ? 1F - .055F * (1F - smooth(power, .12F, .3F)) : 1F;
        if (!extended) live = 1F;
        startCatches(mc, props, ground, power);
        float load = Mth.clamp((mixPower - .08F) / .92F, 0F, 1F);
        float rolling = Mth.clamp((speed - .045F) * 4F, 0F, 1F);
        float climb = Mth.clamp(vertical * 1.6F, 0F, 1F);
        float descent = Mth.clamp(-vertical * 2F, 0F, 1F);
        boolean wasSingleGround = singleGround;
        boolean paired = hasGroundPair(mc);
        singleGround = (ground || starter != null && speed < .10F) && paired;
        groundMix.flightTick(ground || singleGround, paired, power, speed, (float) velocity.y);
        tone.tick(ground, (float) velocity.y, groundMix.groundGain());
        // Keep the arriving propeller blend through contact instead of switching to runup.
        if (!ground || groundMix.arrival() == 0F) {
            departure = Mth.lerp(.09F, departure, load * (ground ? rolling : climb));
            approach = Mth.lerp(.1F, approach, ground ? 0F : Math.max(descent, jet.jetGear() * (1F - load)));
        }
        RollStart previousIntro = intro;
        updatePower(mc, ground, speed, power, jet.jetThrottle());
        boolean groundBed = singleGround || paired && groundMix.flight() < 1F;
        if (groundBed || wasSingleGround || starter != null) {
            boolean start = groundMix.tick(groundBed, spool, power, jet.jetThrottle(), speed,
                    intro != null && intro != previousIntro, intro == null ? 0F : intro.gain);
            if (start) {
                starter = new RollStart("engine_start", true, false);
                starter.gain = groundMix.starter();
                starter.play(mc);
            }
            if (starter != null) {
                starter.gain = groundMix.starter();
                if (starter.gain == 0F) {
                    starter.stop(mc);
                    starter = null;
                }
            }
            loop(mc, "ground_run", groundMix.run() * taxiTrim, groundMix.pitch(), groundRun);
        }
        if (ground && speed > .001F) {
            float tread = Mth.clamp(speed * 90F, 0F, 1F);
            loop(mc, "tread", (singleGround ? .055F : .12F) * tread * (1F - rolling), .65F + .51F * Mth.clamp(speed * 9F, 0F, 1F));
            if (tick >= nextBrake && throttle > .001F && jet.jetThrottle() <= .001F && speed > .005F && speed < .12F) {
                shot(mc, "brake", .23F + speed, .84F + speed);
                nextBrake = tick + 100;
            }
        }
        throttle = jet.jetThrottle();
        if (groundMix.flight() > 0F && power > .003F) {
            float propGain = (mc.player.getVehicle() == jet && jet.seatOf(mc.player) == Ac130Entity.GUNNER_SEAT
                    ? 1.29F : 1F) * live;
            if (ground && !singleGround) {
                float lit = Math.min(1F, mixPower / .08F) * groundMix.groundGain();
                loop(mc, "apu", .08F * lit * (1F - rolling) * (1F - power), 1F);
                float taxi = (.08F + .04F * Math.min(1F, speed * 20F)) * lit * (1F - rolling);
                loop(mc, "taxi", taxi, .67F + .46F * mixPower);
                float runup = (.46F + .3F * load) * lit * (1F - departure) * (1F - .75F * rolling * (1F - load));
                loop(mc, "runup", propGain * runup, .74F + .35F * mixPower);
            }
            // Without ground_run the runway and flight clips share JetAudio's gain.
            float flightGain = ground && !paired ? propGain * groundMix.arrival() : propGain;
            float takeoffPitch = .88F + .16F * mixPower + .07F * rolling;
            loop(mc, "takeoff", propGain * .76F * departure * (1F - approach),
                    extended ? tone.blend(takeoffPitch, power, 80.5F) : takeoffPitch);
            loop(mc, "climb", flightGain * .73F * (1F - departure) * (1F - approach), extended ? tone.level(power) : .84F + .09F * power);
            loop(mc, "descent", flightGain * .77F * approach,
                    extended ? tone.blend(groundMix.descentPitch(speed), power, descentHz) : groundMix.descentPitch(speed));
            if (powerMix != null && (!powerMix.full() || intro == null)) blendPower(mc, extended ? tone.shift() : 1F);
            if (inside) {
                float cabin = switch (jet.seatOf(mc.player)) {
                    case 1 -> .34F;
                    case 2 -> .55F;
                    case 3 -> .62F;
                    case 5 -> .19F;
                    default -> .12F;
                };
                loop(mc, "cabin", cabin * (.08F + .12F * power), 1F);
            }
        }
        propLayers(mc, props, power);
        if (LOG && tick % 5 == 0) log(tick, props, tone.turbineGain(), live);
        boolean lost = false;
        for (int i = 0; i < props.length; i++) {
            lost |= propsKnown && props[i].broken() && !wasBroken[i];
            wasBroken[i] = props[i].broken();
        }
        propsKnown = true;
        if (lost || jet.isEngineDamaged() && !damaged || !ground && spool > .003F && power <= .003F && !damaged) {
            shot(mc, "feather", .75F, 1F);
        }
        damaged = jet.isEngineDamaged();
        spool = power;
        // JetFlight sends gear and touchdown to everyone except the pilot.
        boolean pilot = jet.getControllingPassenger() == mc.player;
        if (pilot && Ac130Renderer.lastGearMotorStartTick(jet) == tick) {
            shot(mc, "gear", .85F, jet.jetGear() < .5F ? .88F : 1F);
        }
        if (Ac130Renderer.lastGearLockTick(jet) == tick) shot(mc, "lock", .87F, 1F);
        if (pilot && landed) shot(mc, "touchdown", .83F, .92F + .18F * speed);
        float nose = Ac130Renderer.noseStrutOffset(jet, 1F);
        if (ground && tick >= nextStrut && (Math.abs(nose - strut) > .025F
                || Ac130Renderer.tireCompression(jet, 1F) > .15F)) {
            shot(mc, "strut", .66F, .89F);
            nextStrut = tick + 12;
        }
        strut = nose;
        float travel = Ac130Renderer.flapTravel(jet);
        if (Math.abs(travel - flap) > .001F) nextFlap = tick + 4;
        if (tick < nextFlap) loop(mc, "flaps", .135F, .92F);
        flap = travel;
        var current = Ac130Renderer.surfaceAngles(jet, 1F);
        float delta = Math.abs(current.aileron() - angles.aileron()) + Math.abs(current.elevator() - angles.elevator())
                + Math.abs(current.rudder() - angles.rudder());
        if (!ground && delta > .8F) nextSurface = tick + 4;
        if (tick < nextSurface) loop(mc, "surface", .24F + Math.min(.18F, delta * .01F), 1.12F);
        angles = current;
    }

    static float exteriorGroundGain(VehicleEntity jet, float gain) {
        var player = Minecraft.getInstance().player;
        return Ac130GroundMix.exteriorGain(gain, player != null && player.getRootVehicle() == jet
                && !JetAudio.inCockpit(jet));
    }

    static float flight(VehicleEntity jet) {
        Ac130Audio state = ACTIVE.get(jet);
        return state == null ? (jet.onGround() ? 0F : 1F) : state.groundMix.flight();
    }

    static float airflow(VehicleEntity jet) {
        Ac130Audio state = ACTIVE.get(jet);
        return state == null ? .10F : state.groundMix.airflow();
    }

    static float rollout(VehicleEntity jet) {
        Ac130Audio state = ACTIVE.get(jet);
        return state == null ? 0F : Math.min(1F, state.rolloutTicks / 40F);
    }

    static float background(VehicleEntity jet) {
        Ac130Audio state = ACTIVE.get(jet);
        if (state == null) return 1F;
        if (!state.singleGround && state.powerMix != null) return state.taxiTrim * state.powerMix.runningBed(state.inside);
        return state.backgroundGain();
    }

    private float backgroundGain() {
        return taxiTrim * (powerMix == null ? 1F : powerMix.background());
    }

    private void loop(Minecraft mc, String name, float gain, float pitch) {
        loop(mc, name, gain, pitch, null);
    }

    /** -Djeg.ac130.audiolog=true prints the propeller state and every layer's gain and pitch four times a second. */
    private static final boolean LOG = Boolean.getBoolean("jeg.ac130.audiolog");

    private void log(int tick, Ac130Props.Snapshot[] props, float phase, float live) {
        var line = new StringBuilder(String.format(java.util.Locale.ROOT, "AC130AUDIO t=%d inside=%b turbineGain=%.4f live=%.2f props=", tick,
                inside, phase, live));
        for (var prop : props) {
            line.append(String.format(java.util.Locale.ROOT, "[%.1f/%.2f/%.2f%s]", prop.rate(), prop.engagement(), prop.blur(),
                    prop.broken() ? "X" : ""));
        }
        line.append(" layers=");
        loops.forEach((name, layer) -> line.append(String.format(java.util.Locale.ROOT, "%s:%.2f/%.3f ", name, layer.airframeGain,
                layer.airframePitch)));
        System.out.println(line);
    }

    private static float smooth(float value, float low, float high) {
        float t = Mth.clamp((value - low) / (high - low), 0F, 1F);
        return t * t * (3F - 2F * t);
    }

    /** How much of its sound one propeller makes: none when broken or stopped, all once it is up to idle. */
    private static float propLive(Ac130Props.Snapshot prop) {
        return prop.broken() ? 0F : smooth(prop.rate(), .4F, Ac130Props.IDLE_RATE);
    }

    /** Check both perspectives before using the extended propeller mix. */
    private static boolean extended(Minecraft mc) {
        return available(mc, "prop_chop", false) && available(mc, "prop_chop", true);
    }

    private static boolean available(Minecraft mc, String name, boolean cockpit) {
        var event = mc.getSoundManager().getSoundEvent(Reference.id("vehicle.ac130." + name + (cockpit ? "_cockpit" : "")));
        return event != null && event.getWeight() > 0;
    }

    /** A loop that sounds from one engine's position outside and is panned to it inside. */
    private void engineLoop(Minecraft mc, String name, int prop, float gain, float pitch) {
        if (gain <= .01F || !available(mc, name, inside)) return;
        String key = name + prop;
        loop(mc, key, gain, pitch, optional(name));
        var layer = loops.get(key);
        if (layer != null) {
            layer.engine = prop;
            layer.departureBed = false;
        }
    }

    // Per-propeller layers: blade chop that follows the visible rotation, the turbine, or a windmill whoosh.
    private void propLayers(Minecraft mc, Ac130Props.Snapshot[] props, float power) {
        // The recorded takeoff roll already holds the propellers: step back while it plays.
        float background = backgroundGain();
        for (int i = 0; i < props.length; i++) {
            var prop = props[i];
            float rate = prop.rate();
            if (prop.broken()) {
                float wind = Mth.clamp(rate / 6F, 0F, 1F);
                engineLoop(mc, "windmill", i, .32F * wind * wind * background, .8F + .4F * wind);
                continue;
            }
            float spin = smooth(rate, .4F, 3F);
            // The blades blur into a disc at about 20 degrees a tick: the chop gives way to the tone.
            float blades = 1F - Mth.clamp(prop.blur(), 0F, 1F);
            // Pitch only reaches half to double speed, so two recordings cover a blade rate from 0.5 to 4.4 Hz.
            float hz = Ac130Props.bladeHz(rate);
            float quick = smooth(rate, 4.5F, 7.5F);
            float chop = CHOP_GAIN * spin * blades * blades * background;
            engineLoop(mc, "prop_chop", i, chop * quick, Mth.clamp(hz / CHOP_HZ, .5F, 2F));
            engineLoop(mc, "prop_chop_slow", i, chop * (1F - quick), Mth.clamp(hz / CHOP_SLOW_HZ, .5F, 2F));
            float lit = smooth(rate, 2F, Ac130Props.IDLE_RATE) * prop.engagement();
            engineLoop(mc, "turbine", i, TURBINE_GAIN * tone.turbineGain() * lit * (.55F + .45F * power) * background,
                    .72F + .5F * Mth.clamp(rate / Ac130Props.FULL_RATE, 0F, 1F));
        }
    }

    /** Recorded blade-pass rate of the prop_chop loop, in hertz. Played faster or slower to follow the blades. */
    static final float CHOP_HZ = 2.2F;
    /** The same for prop_chop_slow, for propellers turning slower than about five degrees a tick. */
    static final float CHOP_SLOW_HZ = 1F;
    private static final float CHOP_GAIN = .34F;
    private static final float TURBINE_GAIN = .16F;

    /** One catch as each engine takes up its propeller, at the moment the renderer starts turning that blade. */
    private void startCatches(Minecraft mc, Ac130Props.Snapshot[] props, boolean ground, float power) {
        for (int i = 0; i < props.length; i++) {
            float engagement = props[i].engagement();
            if (propsKnown && ground && power < .3F && !props[i].broken() && lastEngagement[i] < .05F
                    && engagement >= .05F && available(mc, "start_catch", inside)) {
                catchAt(mc, i);
            }
            lastEngagement[i] = engagement;
        }
    }

    private void catchAt(Minecraft mc, int prop) {
        if (LOG) System.out.println("AC130AUDIO catch prop=" + prop + " tick=" + jet.tickCount + " inside=" + inside);
        var event = optional("start_catch");
        float gain = .62F;
        double x;
        double y = 0D;
        double z;
        if (inside) {
            var pan = JetAudio.Layer.cabinPan(jet, mc.getCameraEntity(), prop);
            x = pan[0];
            z = pan[1];
        } else {
            var at = JetAudio.Layer.engineWorld(jet, prop);
            x = at.x;
            y = at.y;
            z = at.z;
            var listener = mc.getCameraEntity();
            double distance = listener == null ? 0D : listener.position().distanceTo(at);
            gain *= AircraftSoundRange.volume(distance, VehicleSoundHelper.aircraftEngineLoudness(jet))
                    * AircraftSoundRange.nearShare(distance);
        }
        if (gain <= .005F) return;
        mc.getSoundManager().play(new SimpleSoundInstance(event.location(), SoundSource.AMBIENT, gain,
                .97F + .06F * prop, RandomSource.create(), false, 0, SoundInstance.Attenuation.NONE, x, y, z, inside));
    }

    private void loop(Minecraft mc, String name, float gain, float pitch, SoundEvent optional) {
        if (gain <= .01F || optional != groundRun && !inside && mc.player.distanceToSqr(jet) >= 240D * 240D) return;
        JetAudio.Layer layer = loops.get(name);
        if (layer == null) {
            String clip = inside && !name.equals("cabin") ? name + "_cockpit" : name;
            var event = optional != null ? optional : VehicleSoundHelper.jetOwnSound(jet, clip);
            if (event == null) return;
            layer = new JetAudio.Layer(jet, event, JetAudio.Kind.AIRFRAME,
                    vehicle -> loops.containsKey(name) && loops.get(name).airframeGain > 0F);
            layer.groundRun = name.equals("ground_run");
            layer.tread = name.equals("tread");
            layer.departureBed = !layer.groundRun && !name.equals("flaps") && !name.equals("surface");
            loops.put(name, layer);
            mc.getSoundManager().play(layer);
        }
        layer.airframeGain = gain;
        layer.airframePitch = pitch;
    }

    private SoundEvent optional(String name) {
        return SoundEvent.createVariableRangeEvent(Reference.id("vehicle.ac130." + name + (inside ? "_cockpit" : "")));
    }

    private void updatePower(Minecraft mc, boolean ground, float speed, float power, float throttle) {
        var manager = mc.getSoundManager();
        var definition = manager.getSoundEvent(rollStart.location());
        // A resource reload replaces the definitions and stops the old instances.
        if (definition != rollDefinition) {
            rollDefinition = definition;
            // B7 retuned descent to the level loop. B8 restores the original recording.
            descentHz = mc.getResourceManager().getResource(Reference.id("ac130/descent_60hz.json")).isPresent()
                    ? 60.1F : 80.3F;
            if (starter != null) starter.stop(mc);
            starter = null;
            powerMix = null;
            if (intro != null) intro.stop(mc);
            intro = null;
            loops.values().forEach(manager::stop);
            loops.clear();
        }
        if (definition == null || !inside && mc.player.distanceToSqr(jet) >= 240D * 240D) {
            powerMix = null;
            if (intro != null) intro.stop(mc);
            intro = null;
            return;
        }
        if (powerMix == null) {
            var up = manager.getSoundEvent(rise.location());
            var down = manager.getSoundEvent(fall.location());
            if (up == null || down == null || definition.getWeight() == 0 || up.getWeight() == 0 || down.getWeight() == 0) return;
            var exterior = manager.getSoundEvent(Reference.id("vehicle.ac130.roll_full"));
            var cockpit = manager.getSoundEvent(Reference.id("vehicle.ac130.roll_full_cockpit"));
            powerMix = new Ac130PowerMix(power, throttle, exterior != null && exterior.getWeight() > 0
                    && cockpit != null && cockpit.getWeight() > 0);
        }
        if (intro != null && intro.full && !intro.active(mc)) powerMix.abort();
        if (powerMix.tick(ground, speed, power, throttle, approach)) {
            intro = new RollStart(powerMix.full() ? "roll_full" : "roll_start", powerMix.full(), false);
            if (!intro.play(mc) && intro.full) powerMix.abort();
        }
        if (intro != null && powerMix.full()) intro.gain = powerMix.intro();
        if (intro != null && (powerMix.intro() <= 0F || !powerMix.full() && power <= .003F)) {
            intro.stop(mc);
            intro = null;
        }
    }

    private static final String[] PROPS = {"runup", "takeoff", "climb", "descent"};

    private void blendPower(Minecraft mc, float pitch) {
        float transition = powerMix.transition();
        float start = intro == null ? 0F : powerMix.intro();
        if (start == 0F && Math.abs(transition) < .01F) return;
        // Borrow only from the running propellers, including any gunner boost.
        float total = 0F;
        for (String name : PROPS) {
            var layer = loops.get(name);
            if (layer != null) total += layer.airframeGain;
        }
        float base = 1F - start - Math.abs(transition);
        float budget = Ac130PowerMix.budget(total, base, start, transition);
        float keep = total > 0F ? budget / total * base : 0F;
        for (String name : PROPS) {
            var layer = loops.get(name);
            if (layer != null) layer.airframeGain *= keep;
        }
        if (intro != null) intro.gain = budget * start;
        if (transition > 0F) loop(mc, "power_rise", budget * transition, pitch, rise);
        else loop(mc, "power_fall", -budget * transition, pitch, fall);
    }

    // Start both perspectives on the same tick. A muted track follows the recording without seeking.
    private final class RollStart {
        private final boolean full;
        private final boolean aboard;
        private final boolean engine;
        private final String name;
        private Track primary;
        private Track alternate;
        private float gain;

        RollStart(String name, boolean full, boolean engine) {
            this.name = name;
            this.full = full;
            this.engine = engine;
            var player = Minecraft.getInstance().player;
            aboard = player != null && player.getRootVehicle() == jet;
            gain = full ? 1F : 0F;
        }

        boolean play(Minecraft mc) {
            primary = new Track(inside);
            if (mc.getSoundManager().play(primary) == SoundEngine.PlayResult.NOT_STARTED) return false;
            if (aboard && available(mc, name, !inside)) {
                alternate = new Track(!inside);
                if (mc.getSoundManager().play(alternate) == SoundEngine.PlayResult.NOT_STARTED) alternate = null;
            }
            return true;
        }

        boolean active(Minecraft mc) {
            return mc.getSoundManager().isActive(primary);
        }

        void stop(Minecraft mc) {
            mc.getSoundManager().stop(primary);
            if (alternate != null) mc.getSoundManager().stop(alternate);
        }

        private final class Track extends AbstractTickableSoundInstance {
            private float level = .001F;

            Track(boolean cockpit) {
                super(SoundEvent.createVariableRangeEvent(Reference.id("vehicle.ac130." + name + (cockpit ? "_cockpit" : ""))),
                        engine && cockpit ? SoundSource.MASTER : SoundSource.AMBIENT, SoundInstance.createUnseededRandom());
                relative = cockpit;
                attenuation = engine && !cockpit ? Attenuation.LINEAR : Attenuation.NONE;
                pitch = 1F;
                tick();
            }

            @Override
            public boolean canStartSilent() {
                return true;
            }

            @Override
            public void tick() {
                if (jet.isRemoved()) {
                    stop();
                    return;
                }
                float target = gain;
                if (!relative) {
                    x = jet.getX();
                    y = jet.getY() + 2.5D;
                    z = jet.getZ();
                    if (!engine) {
                        var listener = Minecraft.getInstance().getCameraEntity();
                        double distance = listener == null ? 0D : listener.distanceTo(jet);
                        float loudness = VehicleSoundHelper.aircraftEngineLoudness(jet);
                        if (RollStart.this == starter) loudness = Ac130GroundMix.exteriorLoudness(loudness);
                        target *= AircraftSoundRange.volume(distance, loudness)
                                * (singleGround && full ? 1F : AircraftSoundRange.nearShare(distance));
                        if (RollStart.this == starter) target = exteriorGroundGain(jet, target);
                    }
                }
                if (engine) target = relative ? .85F : 2.5F;
                level = full ? target : Mth.lerp(.3F, level, target);
                volume = relative == JetAudio.inCockpit(jet) || alternate == null && this == primary
                        ? Math.max(.001F, level) : 0F;
            }
        }
    }

    private void shot(Minecraft mc, String name, float gain, float pitch) {
        var sound = VehicleSoundHelper.jetOwnSound(jet, inside ? name + "_cockpit" : name);
        JetAudio.playAt(mc, jet, sound, inside ? gain : gain * 2.3F, pitch);
    }
}
