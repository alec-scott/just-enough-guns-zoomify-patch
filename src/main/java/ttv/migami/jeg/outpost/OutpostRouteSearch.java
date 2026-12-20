package ttv.migami.jeg.outpost;

/**
 * The route search behind {@link OutpostPursuit#route}, with its working arrays kept between searches. One instance per
 * driver; server thread only.
 *
 * <p>It returns the same cells as the original search. The queue is a binary heap of packed (cost, state) longs
 * that orders equal costs exactly as {@link java.util.PriorityQueue} did, so ties resolve the same way. Generation
 * stamps replace the per-search fills of the cost and parent tables. The search stops once the cheapest queued cost
 * reaches the best score found so far. Scores are never below costs, so nothing found later could win.
 */
final class OutpostRouteSearch {
    private static final int RUN = 3;

    private int[] cost = new int[0], parent = new int[0], stamp = new int[0];
    private boolean[] roomy = new boolean[0];
    private long[] heap = new long[256];
    private int size, generation;
    /** States taken off the queue by the last search, for cost reports. */
    int lastPolled;

    int[] route(boolean[] free, int width, int depth, int sx, int sz, int startDir, boolean pivot, double px, double pz,
                double gap) {
        int cells = width * depth, states = cells * 8 * RUN;
        if (cost.length < states) {
            cost = new int[states];
            parent = new int[states];
            stamp = new int[states];
            generation = 0;
        }
        if (roomy.length < cells) roomy = new boolean[cells];
        if (++generation == 0) {
            java.util.Arrays.fill(stamp, 0);
            generation = 1;
        }
        int gen = generation;
        for (int i = 0; i < cells; i++) roomy[i] = false;
        for (int x = 1; x < width - 1; x++)
            for (int z = 1; z < depth - 1; z++) {
                boolean all = true;
                for (int dx = -1; dx <= 1 && all; dx++)
                    for (int dz = -1; dz <= 1 && all; dz++) all = free[x + dx + (z + dz) * width];
                roomy[x + z * width] = all;
            }
        size = 0;
        lastPolled = 0;
        int start = ((sx + sz * width) * 8 + startDir) * RUN + RUN - 1;
        set(start, 0, -1, gen);
        push(0, start);
        for (int d = 0; pivot && d < 8; d++) {
            int turned = Math.min(Math.floorMod(d - startDir, 8), Math.floorMod(startDir - d, 8));
            int state = ((sx + sz * width) * 8 + d) * RUN + RUN - 1;
            if (turned == 0) continue;
            set(state, 6 * turned, -1, gen);
            push(6 * turned, state);
        }
        int best = start;
        double bestScore = OutpostPursuit.score(0, sx, sz, px, pz, gap);
        while (size > 0) {
            long top = poll();
            int key = (int) (top >>> 32), state = (int) top;
            if (key >= bestScore) break;
            lastPolled++;
            int c0 = cost(state, gen);
            if (key != c0) continue;
            int run = state % RUN, dir = state / RUN % 8, cell = state / RUN / 8, x = cell % width, z = cell / width;
            double s = OutpostPursuit.score(c0, x, z, px, pz, gap);
            if (s < bestScore) {
                bestScore = s;
                best = state;
            }
            for (int turn = -1; turn <= 1; turn++) {
                if (turn != 0 && run < RUN - 1 && !pivot) continue;
                int nd = (dir + turn + 8) % 8;
                int nx = x + OutpostPursuit.DX[nd], nz = z + OutpostPursuit.DZ[nd];
                if (nx < 0 || nz < 0 || nx >= width || nz >= depth || !free[nx + nz * width]) continue;
                boolean diagonal = OutpostPursuit.DX[nd] != 0 && OutpostPursuit.DZ[nd] != 0;
                if (diagonal && (!free[nx + z * width] || !free[x + nz * width])) continue;
                int next = ((nx + nz * width) * 8 + nd) * RUN + (turn != 0 ? 0 : Math.min(run + 1, RUN - 1));
                int c = c0 + (diagonal ? 14 : 10) + (turn != 0 ? 8 : 0) + (roomy[nx + nz * width] ? 0 : 12);
                if (c < cost(next, gen)) {
                    set(next, c, state, gen);
                    push(c, next);
                }
            }
        }
        int length = 0;
        for (int s = best; s >= 0; s = parent[s]) length++;
        int[] out = new int[length];
        int i = length;
        for (int s = best; s >= 0; s = parent[s]) out[--i] = s / RUN / 8;
        return out;
    }

    private int cost(int state, int gen) {
        return stamp[state] == gen ? cost[state] : Integer.MAX_VALUE;
    }

    private void set(int state, int c, int from, int gen) {
        stamp[state] = gen;
        cost[state] = c;
        parent[state] = from;
    }

    // java.util.PriorityQueue's siftUp and siftDown, comparing the cost half only, so equal costs come out in the same order.

    private void push(int c, int state) {
        if (size == heap.length) heap = java.util.Arrays.copyOf(heap, size * 2);
        long x = (long) c << 32 | state & 0xFFFFFFFFL;
        int k = size++;
        while (k > 0) {
            int up = (k - 1) >>> 1;
            long e = heap[up];
            if ((int) (x >>> 32) >= (int) (e >>> 32)) break;
            heap[k] = e;
            k = up;
        }
        heap[k] = x;
    }

    private long poll() {
        long result = heap[0];
        int n = --size;
        long x = heap[n];
        if (n > 0) {
            int k = 0, half = n >>> 1;
            while (k < half) {
                int child = (k << 1) + 1;
                long c = heap[child];
                int right = child + 1;
                if (right < n && (int) (c >>> 32) > (int) (heap[right] >>> 32)) c = heap[child = right];
                if ((int) (x >>> 32) <= (int) (c >>> 32)) break;
                heap[k] = c;
                k = child;
            }
            heap[k] = x;
        }
        return result;
    }
}
