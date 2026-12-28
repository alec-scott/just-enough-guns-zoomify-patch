package ttv.migami.jeg.vehicle.client.audio;

/** Shares of the existing propeller mix, updated once per client tick. */
final class Ac130PowerMix {
    private int idleTicks;
    private boolean armed;
    private int remaining;
    private float filteredPower;
    private float change;
    private float intro;
    private final boolean full;
    private boolean aborting;
    private int leadIn;
    private int rollAge;
    private int stoppedTicks;

    Ac130PowerMix(float spool, float throttle, boolean full) {
        this.full = full;
        filteredPower = demand(spool, throttle);
    }

    private static float demand(float spool, float throttle) {
        return .8F * spool + .2F * throttle;
    }

    boolean tick(boolean ground, float speed, float spool, float throttle, float approach) {
        boolean start = full ? fullRoll(ground, speed, spool, throttle) : shortRoll(ground, speed, spool, throttle);
        updateChange(spool, throttle, approach);
        return start;
    }

    private boolean fullRoll(boolean ground, float speed, float spool, float throttle) {
        boolean cold = spool < .06F && speed < .003F;
        boolean taxi = speed < .13F && throttle < .45F && spool < .45F;
        if (remaining == 0 && ground && (cold || taxi)) {
            if (++idleTicks >= 8) armed = true;
        } else {
            idleTicks = 0;
        }
        if (!ground || speed > .22F) armed = false;
        boolean departure = armed && throttle >= .7F && spool >= .15F && speed >= .003F;
        leadIn = Math.clamp(leadIn + (departure ? 1 : -1), 0, 8);
        boolean start = leadIn == 8;
        if (start) {
            armed = false;
            remaining = 400;
            rollAge = 0;
            leadIn = 0;
            aborting = false;
        }
        stoppedTicks = remaining > 0 && ground && speed < .001F ? stoppedTicks + 1 : 0;
        if (throttle < .3F || spool < .09F || stoppedTicks >= 5) abort();
        if (aborting) remaining = Math.min(remaining, 30);
        else if (remaining > 0) rollAge++;
        // The recording already contains the rise. Only fade at the handoff or on abort.
        intro = (float) Math.sin(Math.min(1F, remaining / 30F) * Math.PI / 2);
        remaining = Math.max(0, remaining - (aborting ? 3 : 1));
        return start;
    }

    void abort() {
        aborting = true;
    }

    private boolean shortRoll(boolean ground, float speed, float spool, float throttle) {
        // Require an observed quiet interval. A new listener must never infer a start from high power.
        // Holding forward from cold raises the lever long before the six-second starter finishes.
        boolean cold = spool < .06F && speed < .003F;
        if (ground && (cold || speed < .04F && spool < .16F && throttle < .12F)) {
            if (++idleTicks >= 8) armed = true;
        } else {
            idleTicks = 0;
        }
        if (!ground || speed > .18F) armed = false;
        boolean start = armed && throttle >= .55F && spool >= .15F && speed >= .003F;
        if (start) {
            armed = false;
            remaining = 128;
        }
        if (throttle < .3F || spool < .09F) remaining = 0;
        // Keep the running bed under the quiet opening, then let the recorded rise lead.
        float progress = Math.min(1F, (128 - remaining) / 76F);
        float target = (.18F + .66F * progress * progress) * Math.min(1F, remaining / 13F);
        intro += Math.clamp(target - intro, -.105F, .105F);
        if (remaining > 0) remaining--;
        return start;
    }

    private void updateChange(float spool, float throttle, float approach) {
        // Compare against a lagged value to bridge sparse network updates. Ignore trim noise.
        float delta = demand(spool, throttle) - filteredPower;
        filteredPower += delta * .09F;
        float strength = Math.clamp((Math.abs(delta) - .018F) * 6F, 0F, 1F);
        float running = Math.clamp((spool - .1F) * 6F, 0F, 1F);
        float desired = Math.copySign(.68F * strength * running * (1F - .8F * approach), delta);
        change += .14F * (desired - change);
        if (spool <= .08F) change = 0F;
    }

    // Independent recordings add in power. Compensate the crossover up to the unity gain cap.
    static float budget(float total, float base, float start, float transition) {
        float norm = (float) Math.sqrt(base * base + start * start + transition * transition);
        return norm > 0F ? Math.min(1F, total / norm) : 0F;
    }

    float intro() { return intro; }
    boolean full() { return full; }
    float background() {
        if (leadIn > 0) return 1F - leadIn / 8F;
        return full ? (float) Math.sqrt(1F - intro * intro) : 1F;
    }
    float runningBed(boolean inside) {
        if (!full || intro == 0F) return 1F;
        // The exterior roll is quieter relative to the running engines. Start fading sooner and finish later.
        float phase = Math.min(1F, rollAge / 80F);
        float bed = inside ? (float) Math.cos(phase * phase * Math.PI / 2) : Math.max(0F, 1F - rollAge / 132F);
        return (float) Math.sqrt(1F - intro * intro * (1F - bed * bed));
    }

    float transition() { return change * (1F - intro); }
}
