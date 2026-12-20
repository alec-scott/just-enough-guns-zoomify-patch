package ttv.migami.jeg.vehicle.client.audio;

final class Ac130PropTone {
    private float turbine;
    private float offset;

    Ac130PropTone(boolean ground) {
        turbine = ground ? 1F : 0F;
    }

    void tick(boolean ground, float vertical, float groundGain) {
        turbine = Math.clamp(turbine + (ground ? .05F : -.10F), 0F, ground ? groundGain : 1F);
        float amount = ground ? 0F : Math.clamp((Math.abs(vertical) - .02F) / .23F, 0F, 1F);
        offset += .12F * (-Math.copySign(.08F * amount, vertical) - offset);
    }

    float turbineGain() {
        return turbine * turbine * (3F - 2F * turbine);
    }

    float shift() {
        return 1F + offset;
    }

    float level(float power) {
        return (.84F + .09F * power) * shift();
    }

    // Match the blade rate across recordings as the takeoff and descent beds replace the level bed.
    float blend(float nativePitch, float power, float recordedHz) {
        float ground = turbineGain();
        return ground * nativePitch + (1F - ground) * level(power) * (80.3F / recordedHz);
    }
}
