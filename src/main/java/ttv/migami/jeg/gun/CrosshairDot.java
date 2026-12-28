package ttv.migami.jeg.gun;

import java.util.Locale;

/** When the dynamic crosshair shows its centre dot (the dynamicCrosshairDotMode setting). */
public final class CrosshairDot {
    private static final double SPREAD_EPSILON = 1.0E-3D;

    private CrosshairDot() {}

    /** Spreads and threshold in degrees. An unknown mode counts as the default, at_min_spread. */
    public static boolean isShown(String mode, double spread, double minimumSpread, double threshold) {
        String normalized = mode == null ? "" : mode.trim().toLowerCase(Locale.ROOT);
        return switch (normalized) {
            case "never" -> false;
            case "always" -> true;
            case "threshold" -> spread <= threshold;
            default -> spread <= minimumSpread + SPREAD_EPSILON;
        };
    }
}
