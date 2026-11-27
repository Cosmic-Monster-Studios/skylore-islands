package com.skylore.islands.worldgen;

import com.skylore.islands.worldgen.density.CellularIslandDensityFunction.IslandLayout;

/**
 * Block distance in from an island's outline, kept on a grid of the terrain's corner columns: the warp stretches warped
 * distances by up to about three times in blocks, so a part sized in blocks from the outline (a rim, a lip) reads this
 * instead of normDist. The outline is traced once per island in block space ({@link Trace}) and dropped once the grid
 * is built; the grid holds no more than a short per corner column.
 *
 * <p>Everything here is a pure function of the layout.
 */
final class OutlineGrid {
    /**
     * Distances to the outline are kept on a grid of the terrain's corner columns, GRID blocks apart, in 1/DIST_SCALE
     * blocks and held within DIST_BAND blocks either side: nothing reads them further from the outline.
     */
    static final int GRID = 4;
    private static final double DIST_SCALE = 64.0;
    static final double DIST_BAND = 40.0;

    /**
     * Signed block distance to the outline (positive on the body) at the corner columns from (gx, gz), GRID apart, gnx
     * by gnz of them, in 1/DIST_SCALE blocks.
     */
    private final int gx;
    private final int gz;
    private final int gnx;
    private final int gnz;
    private final short[] dist;

    private OutlineGrid(int gx, int gz, int gnx, int gnz, short[] dist) {
        this.gx = gx;
        this.gz = gz;
        this.gnx = gnx;
        this.gnz = gnz;
        this.dist = dist;
    }

    /**
     * Block distance in from the outline to column (x, z), negative past it: the grid's value on a corner column,
     * linear between them elsewhere, -DIST_BAND off the grid.
     */
    double inDist(int x, int z) {
        int i = Math.floorDiv(x - gx, GRID);
        int k = Math.floorDiv(z - gz, GRID);
        if (i < 0 || k < 0 || i >= gnx - 1 || k >= gnz - 1) {
            return -DIST_BAND;
        }
        double tx = (x - gx - GRID * i) / (double) GRID;
        double tz = (z - gz - GRID * k) / (double) GRID;
        short[] d = dist;
        int at = i * gnz + k;
        double near = d[at] + (d[at + gnz] - d[at]) * tx;
        double far = d[at + 1] + (d[at + gnz + 1] - d[at + 1]) * tx;
        return (near + (far - near) * tz) / DIST_SCALE;
    }

    /** About how many bytes the grid holds: its fields and the distances. */
    long retainedBytes() {
        return 16 + 4L * 4 + 16 + 2L * dist.length;
    }

    /** normDist of block column (x, z) of {@code l}, as the terrain works it out. */
    static double normAt(IslandLayout l, int x, int z) {
        double dx = x + com.skylore.islands.worldgen.IslandLayout.warpOffsetX(x, z) - l.centerX;
        double dz = z + com.skylore.islands.worldgen.IslandLayout.warpOffsetZ(x, z) - l.centerZ;
        return Math.sqrt(dx * dx + dz * dz) / Volcano.effectiveRadius(l, Math.atan2(dz, dx));
    }

    /**
     * The island's outline in block space, worked out while its shape is built and dropped after: the boundary of its
     * body's columns, followed round from the outside (so a peninsula curving away from the centre is followed too, and
     * a pocket inside is not), as the midpoints between each boundary column and its neighbours off the body.
     */
    static final class Trace {
        /** The eight neighbours, each a step round from the last. */
        private static final int[][] RING = {{1, 0}, {1, 1}, {0, 1}, {-1, 1}, {-1, 0}, {-1, -1}, {0, -1}, {1, -1}};
        /** Midpoints reach corner columns this far round them; further out the distance is held at DIST_BAND. */
        private static final double REACH = 28.0;
        private static final int MAX_STEPS = 1 << 16;

        private final IslandLayout l;
        private final int cx;
        private final int cz;
        private final java.util.HashMap<Long, Boolean> on = new java.util.HashMap<>();
        private double[] points = new double[0];
        private int count;
        /** The farthest midpoint from the centre column. */
        double reach;

        /** Traces the outline of {@code l} round the block column (cx, cz) under its centre. */
        Trace(IslandLayout l, int cx, int cz) {
            this.l = l;
            this.cx = cx;
            this.cz = cz;
            int far = (int) Math.ceil(l.baseRadius * com.skylore.islands.worldgen.IslandLayout.MAX_SHAPE_SCALE
                    + com.skylore.islands.worldgen.IslandLayout.WARP_SLACK);
            // From the four sides, the longest boundary is the body's own, not a scrap the warp left off it.
            long[] best = new long[0];
            java.util.HashSet<Long> traced = new java.util.HashSet<>();
            for (int d = 0; d < 8; d += 2) {
                int sx = cx + RING[d][0] * far;
                int sz = cz + RING[d][1] * far;
                while ((sx != cx || sz != cz) && !on(sx, sz)) {
                    sx -= RING[d][0];
                    sz -= RING[d][1];
                }
                if (traced.contains((long) sx << 32 | (sz & 0xFFFFFFFFL))) {
                    continue;
                }
                long[] found = follow(sx, sz, d);
                for (long p : found) {
                    traced.add(p);
                }
                if (found.length > best.length) {
                    best = found;
                }
            }
            java.util.HashSet<Long> seen = new java.util.HashSet<>();
            for (long p : best) {
                int x = (int) (p >> 32);
                int z = (int) p;
                for (int d = 0; d < 8; d += 2) {
                    int ox = RING[d][0];
                    int oz = RING[d][1];
                    long key = com.skylore.islands.worldgen.IslandLayout.packedXZ(2 * x + ox, 2 * z + oz);
                    if (!on(x + ox, z + oz) && seen.add(key)) {
                        add(x + 0.5 * ox, z + 0.5 * oz);
                        reach = Math.max(reach, Math.hypot(x + 0.5 * ox - cx, z + 0.5 * oz - cz));
                    }
                }
            }
        }

        private boolean on(int x, int z) {
            return on.computeIfAbsent(com.skylore.islands.worldgen.IslandLayout.packedXZ(x, z), k -> normAt(l, x, z) < 1.0);
        }

        /**
         * The boundary columns met going round from body column (sx, sz), whose neighbour {@code back} is off the body:
         * each next one the first body column met turning round the last from the neighbour off the body it was entered
         * past, until the start comes round again the same way.
         */
        private long[] follow(int sx, int sz, int back) {
            long[] out = new long[64];
            int n = 0;
            int x = sx;
            int z = sz;
            int b = back;
            for (int step = 0; step < MAX_STEPS; step++) {
                if (n == out.length) {
                    out = java.util.Arrays.copyOf(out, n * 2);
                }
                out[n++] = (long) x << 32 | (z & 0xFFFFFFFFL);
                int found = -1;
                for (int i = 1; i <= 8 && found < 0; i++) {
                    int d = (b + i) & 7;
                    if (on(x + RING[d][0], z + RING[d][1])) {
                        found = d;
                    }
                }
                if (found < 0) {
                    break;
                }
                int prev = (found + 7) & 7;
                int bx = RING[prev][0] - RING[found][0];
                int bz = RING[prev][1] - RING[found][1];
                x += RING[found][0];
                z += RING[found][1];
                b = 0;
                while (RING[b][0] != bx || RING[b][1] != bz) {
                    b++;
                }
                if (x == sx && z == sz && b == back) {
                    break;
                }
            }
            return java.util.Arrays.copyOf(out, n);
        }

        private void add(double x, double z) {
            if (2 * count + 2 > points.length) {
                points = java.util.Arrays.copyOf(points, Math.max(64, points.length * 2));
            }
            points[2 * count] = x;
            points[2 * count + 1] = z;
            count++;
        }

        /** The distance grid over the whole outline and DIST_BAND past it. */
        OutlineGrid grid() {
            int span = (int) Math.ceil(reach + DIST_BAND) + GRID;
            int gx = Math.floorDiv(cx - span, GRID) * GRID;
            int gz = Math.floorDiv(cz - span, GRID) * GRID;
            int gnx = (cx + span - gx) / GRID + 2;
            int gnz = (cz + span - gz) / GRID + 2;
            return new OutlineGrid(gx, gz, gnx, gnz, distances(gx, gz, gnx, gnz));
        }

        /**
         * The signed distances on the grid of corner columns from (gx, gz), GRID apart, gnx by gnz, in 1/DIST_SCALE
         * blocks: each midpoint lowers the distance of the corners within REACH of it, the corners so reached take their
         * side from the body, and the rest, all further from the outline, take the side of the reached ones they adjoin.
         */
        private short[] distances(int gx, int gz, int gnx, int gnz) {
            float[] near = new float[gnx * gnz];
            java.util.Arrays.fill(near, Float.POSITIVE_INFINITY);
            for (int p = 0; p < count; p++) {
                double px = points[2 * p];
                double pz = points[2 * p + 1];
                int i0 = Math.max(0, (int) Math.ceil((px - REACH - gx) / GRID));
                int i1 = Math.min(gnx - 1, (int) Math.floor((px + REACH - gx) / GRID));
                int k0 = Math.max(0, (int) Math.ceil((pz - REACH - gz) / GRID));
                int k1 = Math.min(gnz - 1, (int) Math.floor((pz + REACH - gz) / GRID));
                for (int i = i0; i <= i1; i++) {
                    double dx = gx + GRID * i - px;
                    for (int k = k0; k <= k1; k++) {
                        double dz = gz + GRID * k - pz;
                        float d = (float) Math.sqrt(dx * dx + dz * dz);
                        if (d < near[i * gnz + k]) {
                            near[i * gnz + k] = d;
                        }
                    }
                }
            }
            // 1 on the body, -1 off it, 0 not known yet.
            byte[] side = new byte[near.length];
            java.util.ArrayDeque<Integer> queue = new java.util.ArrayDeque<>();
            for (int i = 0; i < gnx; i++) {
                for (int k = 0; k < gnz; k++) {
                    int at = i * gnz + k;
                    if (near[at] <= REACH) {
                        side[at] = (byte) (normAt(l, gx + GRID * i, gz + GRID * k) < 1.0 ? 1 : -1);
                        queue.add(at);
                    }
                }
            }
            if (queue.isEmpty()) {
                side[0] = -1;
                queue.add(0);
            }
            while (!queue.isEmpty()) {
                int at = queue.poll();
                int i = at / gnz;
                int k = at % gnz;
                int[] next = {i > 0 ? at - gnz : -1, i < gnx - 1 ? at + gnz : -1, k > 0 ? at - 1 : -1,
                        k < gnz - 1 ? at + 1 : -1};
                for (int n : next) {
                    if (n >= 0 && side[n] == 0) {
                        side[n] = side[at];
                        queue.add(n);
                    }
                }
            }
            short[] out = new short[near.length];
            for (int at = 0; at < near.length; at++) {
                out[at] = (short) Math.round(side[at] * Math.min(DIST_BAND, near[at]) * DIST_SCALE);
            }
            return out;
        }

        /** Block distance from (x, z) to the outline's nearest midpoint. */
        double clearance(double x, double z) {
            double most = Double.POSITIVE_INFINITY;
            for (int i = 0; i < count; i++) {
                double dx = points[2 * i] - x;
                double dz = points[2 * i + 1] - z;
                most = Math.min(most, dx * dx + dz * dz);
            }
            return Math.sqrt(most);
        }

        /** The outline's point nearest (x, z), searched over every midpoint. */
        double[] nearest(double x, double z) {
            double[] best = {x, z};
            double most = Double.POSITIVE_INFINITY;
            for (int i = 0; i < count; i++) {
                double d = Math.hypot(points[2 * i] - x, points[2 * i + 1] - z);
                if (d < most) {
                    most = d;
                    best = new double[] {points[2 * i], points[2 * i + 1]};
                }
            }
            return best;
        }
    }
}
