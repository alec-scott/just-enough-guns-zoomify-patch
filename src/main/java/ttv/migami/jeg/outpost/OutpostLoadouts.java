package ttv.migami.jeg.outpost;

import java.util.List;
import net.minecraft.core.BlockPos;
import ttv.migami.jeg.outpost.OutpostSites.Site;

final class OutpostLoadouts {
    private static final List<String> LEGACY = List.of("combat_pistol", "service_rifle", "custom_smg", "pump_shotgun");
    private static final String SMG = "custom_smg", PISTOL = "combat_pistol", PUMP = "pump_shotgun";
    private static final String SERVICE = "service_rifle", BURST = "burst_rifle", ASSAULT = "assault_rifle";
    private static final String INFANTRY = "infantry_rifle", SEMI = "semi_auto_rifle", QUIET = "subsonic_rifle";

    private OutpostLoadouts() {}

    static String weapon(Site site, BlockPos home, int slot, boolean responder) {
        var profile = site.profile;
        if (profile.version() == 0) return LEGACY.get((slot + site.variant - 1) % LEGACY.size());
        if (!responder && profile.battery().isPresent()
                && home.equals(profile.battery().get().at(5, 5, 4))) return profile.pick(0x50494552L, 3) == 0 ? PUMP : SMG;
        return regional(profile, site.variant, slot);
    }

    static String regional(OutpostProfile profile, int variant, int slot) {
        // Responders use a continuous ordinal. Repeat the post duties, never the specialist allowance.
        int roll = profile.pick(0x474541520000L + variant * 256L + slot, 100);
        int post = slot % (variant == Outposts.AIRFIELD ? 12 : variant == Outposts.CLIFF ? 7 : 8);
        boolean coast = profile.battery().isPresent();
        String line = switch (profile.region()) {
            case TAIGA, FOREST, JUNGLE -> roll < 70 ? QUIET : SMG;
            case SNOW, MOUNTAIN -> roll < 75 ? INFANTRY : SEMI;
            case DESERT, BADLANDS, SAVANNA -> roll < 70 ? ASSAULT : SERVICE;
            default -> roll < 65 ? SERVICE : BURST;
        };
        if (variant == Outposts.CLIFF) {
            return switch (post) {
                case 0 -> INFANTRY;
                case 1 -> roll < 70 ? SEMI : INFANTRY;
                case 2 -> PUMP;
                case 3 -> SMG;
                case 4, 5 -> roll < 60 ? SMG : PISTOL;
                default -> slot == 6 ? "bolt_action_rifle" : SEMI;
            };
        }
        if (coast && (post == 0 || post == 2)) return SEMI;
        if (post == 1) return roll < 65 ? SMG : PISTOL;
        if (variant == Outposts.AIRFIELD) {
            return switch (post) {
                case 0, 6 -> PUMP;
                case 3, 4, 5 -> roll < 65 ? PISTOL : SMG;
                case 7 -> SMG;
                case 8, 9 -> roll < 70 ? BURST : SERVICE;
                default -> line;
            };
        }
        if (post == 0) return PUMP;
        if (post == 3) return variant == Outposts.KASBAH ? SMG : PISTOL;
        return switch (variant) {
            case 2 -> switch (post) {
                case 4 -> slot == 4 && roll < 40 ? "light_machine_gun" : ASSAULT;
                case 5 -> ASSAULT;
                case 6 -> SERVICE;
                default -> line;
            };
            case 3 -> switch (post) {
                case 4 -> slot == 4 ? "bolt_action_rifle" : INFANTRY;
                case 5 -> SEMI;
                case 7 -> INFANTRY;
                default -> line;
            };
            case Outposts.POLAR -> switch (post) {
                case 5 -> slot == 5 ? "bolt_action_rifle" : INFANTRY;
                case 4, 6 -> INFANTRY;
                case 7 -> roll < 75 ? SMG : QUIET;
                default -> line;
            };
            case Outposts.KASBAH -> switch (post) {
                case 4 -> roll < 70 ? PUMP : SMG;
                case 5, 6 -> ASSAULT;
                case 7 -> SEMI;
                default -> line;
            };
            case Outposts.STOCKADE -> switch (post) {
                case 4 -> QUIET;
                case 5 -> SMG;
                case 6 -> roll < 65 ? PUMP : SERVICE;
                default -> line;
            };
            default -> switch (post) {
                case 4 -> switch (profile.region()) {
                    case SNOW, MOUNTAIN -> slot == 4 && roll < 45 ? "bolt_action_rifle" : INFANTRY;
                    case FOREST, TAIGA, JUNGLE -> QUIET;
                    case DESERT, BADLANDS, SAVANNA -> ASSAULT;
                    default -> BURST;
                };
                case 7 -> roll < 60 ? SMG : SERVICE;
                default -> line;
            };
        };
    }
}
