package ttv.migami.jeg.vehicle;

public final class FlightTerrainPriority {
    private static final int MAX_COLUMNS = 800;
    private static final double COS_25 = Math.cos(Math.toRadians(25));
    private final long[] positions = new long[MAX_COLUMNS];
    private final long[] timestamps = new long[MAX_COLUMNS];
    private final byte[] tiers = new byte[MAX_COLUMNS];
    private int prioritized;

    public void reorder(int centerX, int centerZ, double vx, double vz, long[] columns, long[] times, int count) {
        if (count < 2 || count > MAX_COLUMNS || columns == null || times == null || columns == times
                || count > columns.length || count > times.length) return;
        double speed = Math.hypot(vx, vz);
        if (!Double.isFinite(speed) || speed < 0.35) return;

        // A fresh declaration can replace an undrained backlog. Give native order a turn.
        if (prioritized == 3) {
            prioritized = 0;
            return;
        }
        prioritized++;
        double headingX = vx / speed;
        double headingZ = vz / speed;
        int ahead = 0;
        int wide = 0;
        for (int i = 0; i < count; i++) {
            // LSS puts X in the high word, opposite to vanilla ChunkPos.
            double dx = (int) (columns[i] >>> 32) - (double) centerX;
            double dz = (int) columns[i] - (double) centerZ;
            double dot = dx * headingX + dz * headingZ;
            double distance = Math.sqrt(dx * dx + dz * dz);
            if (dot > 0 && dot >= COS_25 * distance) {
                tiers[i] = 0;
                ahead++;
            } else if (dot > 0 && dot >= 0.5 * distance) {
                tiers[i] = 1;
                wide++;
            } else {
                tiers[i] = 2;
            }
        }
        int front = 0;
        int flank = ahead;
        int rest = ahead + wide;
        for (int i = 0; i < count; i++) {
            int target = switch (tiers[i]) {
                case 0 -> front++;
                case 1 -> flank++;
                default -> rest++;
            };
            positions[target] = columns[i];
            timestamps[target] = times[i];
        }
        System.arraycopy(positions, 0, columns, 0, count);
        System.arraycopy(timestamps, 0, times, 0, count);
    }
}
