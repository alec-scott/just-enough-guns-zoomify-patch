package ttv.migami.jeg.vehicle.client.audio;

public final class Ac130RolloutSoundTest {
    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    public static void verify() {
        verify(false);
        verify(true);
    }

    private static void verify(boolean paired) {
        Ac130GroundMix mix = new Ac130GroundMix();
        mix.flightTick(true, paired, 0F, 0F, 0F);
        for (int i = 0; i <= 45; i++) {
            mix.flightTick(true, paired, 1F, i / 100F, 0F);
            check(mix.arrival() == 0F, "Takeoff roll started flight audio");
        }
        for (int i = 0; i < 20; i++) mix.flightTick(false, paired, 1F, .45F, .1F);
        check(mix.arrival() == 1F, "Incomplete liftoff");
        for (int i = 0; i < 160; i++) {
            mix.flightTick(true, paired, .08F, .4F, 0F);
            check(mix.groundGain() < .01F && mix.arrival() > .99F, "Fast idle touchdown faded at " + i);
        }
        for (int i = 0; i < 4; i++) mix.flightTick(false, paired, .08F, .4F, .03F);
        check(mix.arrival() == 1F, "Bounce lost flight audio");
        for (int i = 40; i >= 18; i--) mix.flightTick(true, paired, .08F, i / 100F, 0F);
        check(mix.arrival() > .2F && mix.arrival() < .95F, "No crossover");
        for (int i = 0; i < 20; i++) mix.flightTick(false, paired, 1F, .36F, .2F);
        check(mix.arrival() == 1F, "Go-around stayed in taxi");
        for (int i = 80; i >= 0; i--) {
            float previous = mix.arrival();
            mix.flightTick(true, paired, .08F, i / 200F, 0F);
            check(mix.arrival() <= previous && previous - mix.arrival() < .08F, "Abrupt transition at " + i);
        }
        check(mix.arrival() == 0F, "Flight sound at rest");
        mix.flightTick(true, false, .08F, 0F, 0F);
        check(mix.flight() == 1F, "Missing ground pair muted engines");
    }
}
