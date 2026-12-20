package ttv.migami.jeg.vehicle.client.audio;

/** One 6 s ignition and a continuous low-power bed. All times are 20 Hz client ticks. */
final class Ac130GroundMix {
    private static final float IDLE_GAIN = .80F;
    private int ignition = -1;
    private int rollAge = -1;
    private float taxi;
    private float bed = 1F;
    private float starter;
    private float run;
    private float dive;
    private float phase;
    private boolean initialized;
    private boolean paired;

    void flightTick(boolean ground, boolean paired, float spool, float speed, float verticalSpeed) {
        float sink = ground ? 0F : Math.clamp((-verticalSpeed - .18F) / 1.42F, 0F, 1F);
        dive += .12F * (sink - dive);
        // A newly spawned aircraft can report airborne before settling at cold rest.
        boolean parkedCold = ground && spool <= .0005F && speed < .003F;
        this.paired = paired;
        if (!initialized || parkedCold) {
            phase = ground ? 0F : 1F;
        } else if (ground) {
            // Carry an existing approach from 24 to 6 blocks/s. Acceleration alone cannot start one.
            float motion = Math.clamp((speed - .067F) / .2F, 0F, 1F);
            phase = Math.clamp(motion, Math.max(0F, phase - .04F), phase);
        } else {
            phase = Math.min(1F, phase + .055F);
        }
        initialized = true;
    }

    float flight() { return paired ? arrival() : 1F; }
    float arrival() { return (float) Math.sin(phase * Math.PI / 2); }
    float groundGain() { return (float) Math.cos(phase * Math.PI / 2); }
    float descentPitch(float speed) { return .88F + .2F * speed + .22F * dive; }
    float airflow() { return .10F + .09F * dive; }

    boolean tick(boolean ground, float previous, float spool, float throttle, float speed,
                 boolean rollStarted, float rollGain) {
        boolean cold = ground && phase == 0F && previous <= .0005F && spool > .0005F && spool < .02F;
        if (cold) {
            ignition = 0;
            taxi = 0F;
        }
        if (!ground || spool <= .0005F || spool < previous || ignition >= 120) ignition = -1;
        // Follow the actual starter clock, not noisy remote spool packets or a held lever.
        float fade = ignition < 0 ? 1F : Math.clamp((ignition++ - 100) / 20F, 0F, 1F);
        starter = IDLE_GAIN * (float) Math.cos(fade * Math.PI / 2);
        if (fade == 1F) starter = 0F;
        float motion = Math.clamp(speed / .10F, 0F, 1F);
        float demand = .6F * Math.clamp(throttle, 0F, 1F) + .4F * motion;
        taxi += .065F * ((spool >= .076F && ignition < 0 ? demand : 0F) - taxi);

        // The native recording rises from -38 to -21 dBFS in four seconds. Keep the bed
        // through its quiet opening, then let the recording carry the rest of the rise.
        if (rollStarted) rollAge = 0;
        if (rollGain <= 0F) rollAge = -1;
        float phase = rollAge < 0 ? 0F : Math.min(1F, rollAge++ / 90F);
        float taper = (float) Math.cos(phase * phase * Math.PI / 2);
        float target = (float) Math.sqrt(Math.max(0F, 1F - rollGain * rollGain * (1F - taper * taper)));
        bed = ground ? bed + Math.clamp(target - bed, -.12F, .16F) : 0F;
        float lit = Math.clamp(spool / .076F, 0F, 1F);
        run = ground ? (IDLE_GAIN + .12F * taxi) * bed * (ignition < 0 ? lit
                : (float) Math.sin(fade * Math.PI / 2)) : 0F;
        return cold;
    }

    // Ignition and run already envelope the spool. Keep the range without a second fade.
    static float exteriorLoudness(float engineLoudness) {
        return Math.max(1F, engineLoudness);
    }

    static float exteriorGain(float positionalGain, boolean aboard) {
        return aboard ? Math.min(1F, positionalGain * 1.39F) : positionalGain;
    }

    static float landingRoll(float rolling, float rollout) {
        return (.40F + .12F * rolling) * rollout;
    }

    float starter() { return starter; }
    float run() { return run * groundGain(); }
    float pitch() { return 1F + .065F * taxi; }
}
