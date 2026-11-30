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
     * blocks and held within DIST_BAND blocks either side: nothing reads them further from the outline. A grid from
     * {@link Trace#deepGrid} keeps the distance on the body however deep, for a part laid out over the whole top.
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

    /** The greatest distance in on any corner column. */
    double deepest() {
        int most = Short.MIN_VALUE;
        for (short v : dist) {
            most = Math.max(most, v);
        }
        return most / DIST_SCALE;
    }

    /**
     * The block columns that may lie at least {@code atLeast} in, as {minX, minZ, maxX, maxZ}: the corners there and
     * a corner either way round them, since {@link #inDist} is never over the greatest of a cell's corners. Null for
     * none.
     */
    int[] boxWhere(double atLeast) {
        int least = (int) Math.ceil(atLeast * DIST_SCALE);
        int i0 = Integer.MAX_VALUE;
        int k0 = Integer.MAX_VALUE;
        int i1 = Integer.MIN_VALUE;
        int k1 = Integer.MIN_VALUE;
        for (int i = 0; i < gnx; i++) {
            for (int k = 0; k < gnz; k++) {
                if (dist[i * gnz + k] >= least) {
                    i0 = Math.min(i0, i);
                    k0 = Math.min(k0, k);
                    i1 = Math.max(i1, i);
                    k1 = Math.max(k1, k);
                }
            }
        }
        if (i1 < 0) {
            return null;
        }
        return new int[] {gx + GRID * (i0 - 1), gz + GRID * (k0 - 1), gx + GRID * (i1 + 1), gz + GRID * (k1 + 1)};
    }

    /** True when {@code o} covers the same corners with the same distances (test hook). */
    boolean sameAs(OutlineGrid o) {
        return gx == o.gx && gz == o.gz && gnx == o.gnx && gnz == o.gnz && java.util.Arrays.equals(dist, o.dist);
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
     * The least and greatest {@link IslandVolume#getShapeMod} can be for an archetype: its constant less and plus the
     * sum of its terms' amplitudes (the absolute sine term of archetype 2 is never under 0).
     */
    static double[] shapeBounds(int archetype) {
        return switch (archetype) {
            case 0 -> new double[] {1.0 - 0.30 - 0.18 - 0.10, 1.0 + 0.30 + 0.18 + 0.10};
            case 1 -> new double[] {1.0 - 0.18 - 0.12, 1.0 + 0.18 + 0.12};
            case 2 -> new double[] {0.92 - 0.20, 0.92 + 0.35 + 0.20};
            case 3 -> new double[] {1.0 - 0.22 - 0.15, 1.0 + 0.22 + 0.15};
            case 5 -> new double[] {1.0 - 0.25 - 0.20, 1.0 + 0.25 + 0.20};
            default -> new double[] {1.02 - 0.12 - 0.08, 1.02 + 0.12 + 0.08};
        };
    }

    /**
     * The warp's greatest offset as a vector: each axis is a broad and a fine noise times its amplitude, and the noise
     * never leaves -1..1. (It blends four corners' terms of the form +-dx +-dy; summed over the blend, the dx parts
     * come to (1 - u) x + u (1 - x) = 1/2 + (x - 1/2)(1 - 2 fade(x)), never over 1/2 since fade(x) is at most 1/2 just
     * where x is, and the dy parts likewise.)
     */
    private static final double WARP_MOST = Math.sqrt(2.0) * (com.skylore.islands.worldgen.IslandLayout.BROAD_WARP
            + com.skylore.islands.worldgen.IslandLayout.FINE_WARP);

    /** The shape bounds are widened by this share, far past rounding, so a column judged without its angle is sure. */
    private static final double SURE = 1e-9;

    /**
     * The islands whose rock may stand over this one's columns: those of the eight cells round it and any further one
     * that reaches its cell. Read from the layouts alone, since the shape may be built part way through a column.
     */
    static IslandLayout[] others(IslandLayout l) {
        int cell = com.skylore.islands.config.SkyloreConfig.cellSize();
        int minAlt = com.skylore.islands.config.SkyloreConfig.minIslandAltitude();
        int maxAlt = com.skylore.islands.config.SkyloreConfig.maxIslandAltitude();
        int minRad = com.skylore.islands.config.SkyloreConfig.minIslandRadius();
        int maxRad = com.skylore.islands.config.SkyloreConfig.maxIslandRadius();
        java.util.List<IslandLayout> out = new java.util.ArrayList<>();
        for (int i = -1; i <= 1; i++) {
            for (int k = -1; k <= 1; k++) {
                if (i == 0 && k == 0) {
                    continue;
                }
                IslandLayout o = com.skylore.islands.worldgen.IslandLayout.layoutForCell(l.cellX + i, l.cellZ + k, cell,
                        minAlt, maxAlt, minRad, maxRad);
                if (o != null && o.archetype >= 0) {
                    out.add(o);
                }
            }
        }
        IslandLayout[] far = com.skylore.islands.worldgen.IslandLayout.farLayoutsForCell(l.cellX, l.cellZ, cell, minAlt,
                maxAlt, minRad, maxRad);
        for (IslandLayout o : far) {
            if (o.archetype >= 0 && (o.cellX != l.cellX || o.cellZ != l.cellZ)) {
                out.add(o);
            }
        }
        return out.toArray(new IslandLayout[0]);
    }

    /** The block columns the grid's corners span, as {min x, min z, max x, max z} (test hook). */
    int[] box() {
        return new int[] {gx, gz, gx + GRID * (gnx - 1), gz + GRID * (gnz - 1)};
    }

    /** True keeps a grid's whole square, unclipped, for comparing against (test hook). */
    static volatile boolean keepWhole;

    /** True scans every column of the trace's square with {@link #normAt}, for comparing against (test hook). */
    static volatile boolean fullScan;

    /** The warp moves points at most this many times further apart than their columns, for the look-ahead below. */
    private static final double WARP_STRETCH = 3.0;

    /**
     * True when nothing but island {@code l}'s own body stands on or near column (x, z): no other island's body, no
     * satellite, islet or rim ledge (its own included) and no land bridge, on the columns up to {@code reach} blocks
     * round it, every {@code stride} blocks. The terrain interpolates every block from the density corners up to a
     * corner's width round it, so a shell past the outline on a corner next to another's rock would lift that rock's
     * edge, raised from -1 towards 0.
     */
    static boolean clearOfOthers(IslandLayout l, int x, int z, IslandLayout[] nearby, int nearbyCount,
            int reach, int stride) {
        return clearOfOthers(l, x, z, nearby, nearbyCount, reach, stride, true);
    }

    /**
     * {@link #clearOfOthers}, with island {@code l}'s own satellites, islets and rim ledges counted as standing near
     * or, when {@code ownExtras} is false, left out: for a change that only cuts the island's own rock away.
     */
    static boolean clearOfOthers(IslandLayout l, int x, int z, IslandLayout[] nearby, int nearbyCount,
            int reach, int stride, boolean ownExtras) {
        // Only the islands and bridges that could reach so far round the column are looked at, point by point.
        double cwx = x + com.skylore.islands.worldgen.IslandLayout.warpOffsetX(x, z);
        double cwz = z + com.skylore.islands.worldgen.IslandLayout.warpOffsetZ(x, z);
        double slack = reach * WARP_STRETCH + 1.0;
        IslandLayout[] near = new IslandLayout[nearbyCount];
        int n = 0;
        int[] bridges = new int[0];
        for (int i = 0; i < nearbyCount; i++) {
            IslandLayout o = nearby[i];
            double far = com.skylore.islands.worldgen.IslandLayout.layoutSkipRadius(o) + slack;
            if (Math.hypot(cwx - o.centerX, cwz - o.centerZ) < far) {
                near[n++] = o;
            }
            for (int j = i + 1; j < nearbyCount; j++) {
                if (com.skylore.islands.worldgen.IslandLayout.isLandBridge(o, nearby[j])
                        && com.skylore.islands.worldgen.IslandLayout.distanceToSegment(cwx, cwz, o.centerX, o.centerZ,
                        nearby[j].centerX, nearby[j].centerZ)
                        < com.skylore.islands.worldgen.IslandLayout.LAND_BRIDGE_HALF_WIDTH + slack) {
                    bridges = java.util.Arrays.copyOf(bridges, bridges.length + 2);
                    bridges[bridges.length - 2] = i;
                    bridges[bridges.length - 1] = j;
                }
            }
        }
        for (int dx = -reach; dx <= reach; dx += stride) {
            for (int dz = -reach; dz <= reach; dz += stride) {
                int px = x + dx;
                int pz = z + dz;
                double wx = px + com.skylore.islands.worldgen.IslandLayout.warpOffsetX(px, pz);
                double wz = pz + com.skylore.islands.worldgen.IslandLayout.warpOffsetZ(px, pz);
                for (int i = 0; i < n; i++) {
                    IslandLayout o = near[i];
                    boolean own = o.cellX == l.cellX && o.cellZ == l.cellZ;
                    if (own ? ownExtras && onOwnExtra(l, px, pz, wx, wz)
                            : com.skylore.islands.worldgen.IslandLayout.columnOnIslandOrExtra(o, px, pz, wx, wz)) {
                        return false;
                    }
                }
                for (int b = 0; b < bridges.length; b += 2) {
                    if (com.skylore.islands.worldgen.IslandLayout.onLandBridge(wx, wz, nearby[bridges[b]],
                            nearby[bridges[b + 1]])) {
                        return false;
                    }
                }
            }
        }
        return true;
    }

    /** True on island {@code l}'s own satellites, islets or rim ledges at column (x, z), warped (wx, wz). */
    private static boolean onOwnExtra(IslandLayout l, int x, int z, double wx, double wz) {
        if (com.skylore.islands.worldgen.IslandLayout.onIslet(l, wx, wz)) {
            return true;
        }
        double dx = wx - l.centerX;
        double dz = wz - l.centerZ;
        if (IslandFeatures.onWaterfallLedge(l, x, z, dx * dx + dz * dz)) {
            return true;
        }
        if (!com.skylore.islands.worldgen.IslandLayout.hasSatellites(l)) {
            return false;
        }
        double[] sats = l.satellites;
        for (int o = 0; o < sats.length; o += com.skylore.islands.worldgen.IslandLayout.SATELLITE_STRIDE) {
            double sx = wx - sats[o];
            double sz = wz - sats[o + 1];
            if (sx * sx + sz * sz < sats[o + 2] * sats[o + 2]) {
                return true;
            }
        }
        return false;
    }

    /**
     * The island's outline in block space, worked out while its shape is built and dropped after: the midpoints between
     * every body column and each of its neighbours off the body. Every edge of the body counts, not only the longest
     * one: the warp can leave a piece of the body apart from the rest, or a pocket of open air inside it, and a corner
     * near such an edge, never reached by the outer outline's midpoints, would otherwise take the side of a corner
     * across it. The outer outline, followed round from the outside, is kept apart for {@link #nearest}.
     */
    static final class Trace {
        /** The eight neighbours, each a step round from the last. */
        private static final int[][] RING = {{1, 0}, {1, 1}, {0, 1}, {-1, 1}, {-1, 0}, {-1, -1}, {0, -1}, {1, -1}};
        /** A deep grid keeps this many corners round the edges' bounding box. */
        private static final int KEEP_MARGIN = 2;
        /** A grid keeps this many corners round the edges' bounding box: DIST_BAND's worth. */
        private static final int BAND_MARGIN = (int) Math.ceil(DIST_BAND / GRID);
        /** Midpoints reach corner columns this far round them; further out the distance is held at DIST_BAND. */
        private static final double REACH = 28.0;
        private static final int MAX_STEPS = 1 << 16;

        private final int cx;
        private final int cz;
        /** Body columns in the square of side {@code side} from (x0, z0); none outside it. */
        private final int x0;
        private final int z0;
        private final int side;
        private final boolean[] body;
        /** Every edge's midpoints, x and z pairs. */
        private double[] points = new double[0];
        private int count;
        /** The outer outline's midpoints. */
        private double[] outer = new double[0];
        private int outerCount;
        /** The farthest midpoint from the centre column. */
        double reach;

        /** Traces the outline of {@code l} round the block column (cx, cz) under its centre. */
        Trace(IslandLayout l, int cx, int cz) {
            this(l, cx, cz, null);
        }

        /**
         * Traces the outline of {@code l} round the block column (cx, cz) under its centre, with every column on one of
         * {@code others} (their bodies, satellites and islets) or on {@code l}'s own satellites and islets, where the
         * terrain draws them, taken off the body: the body is then only the columns {@code l}'s plain rock holds alone.
         * Null {@code others} traces the body as normDist draws it.
         */
        Trace(IslandLayout l, int cx, int cz, IslandLayout[] others) {
            this.cx = cx;
            this.cz = cz;
            int far = (int) Math.ceil(l.baseRadius * com.skylore.islands.worldgen.IslandLayout.MAX_SHAPE_SCALE
                    + com.skylore.islands.worldgen.IslandLayout.WARP_SLACK);
            x0 = cx - far;
            z0 = cz - far;
            side = 2 * far + 1;
            body = new boolean[side * side];
            // A column further from the warped centre than the greatest shape factor's reach plus the warp's greatest
            // offset cannot be on the body, so it is left off unread; and a column whose warped distance is surely
            // inside the least shape factor or outside the greatest needs no angle.
            double[] bounds = shapeBounds(l.archetype);
            double least = l.baseRadius * bounds[0] * (1.0 - SURE);
            double most = l.baseRadius * bounds[1] * (1.0 + SURE);
            double least2 = least * least;
            double most2 = most * most;
            double empty = (l.baseRadius * bounds[1] + WARP_MOST) * (1.0 + SURE);
            double empty2 = empty * empty;
            boolean every = fullScan;
            Others off = others == null ? null : new Others(l, others);
            for (int i = 0; i < side; i++) {
                double ex = x0 + i - l.centerX;
                for (int k = 0; k < side; k++) {
                    double ez = z0 + k - l.centerZ;
                    int x = x0 + i;
                    int z = z0 + k;
                    if (every) {
                        body[i * side + k] = normAt(l, x, z) < 1.0 && (off == null || !off.on(x, z));
                    } else if (ex * ex + ez * ez <= empty2) {
                        double wx = x + com.skylore.islands.worldgen.IslandLayout.warpOffsetX(x, z);
                        double wz = z + com.skylore.islands.worldgen.IslandLayout.warpOffsetZ(x, z);
                        body[i * side + k] = onBody(l, wx, wz, least2, most2) && (off == null || !off.on(wx, wz));
                    }
                }
            }
            for (int i = 0; i < side; i++) {
                for (int k = 0; k < side; k++) {
                    if (!body[i * side + k]) {
                        continue;
                    }
                    for (int d = 0; d < 8; d += 2) {
                        int ox = RING[d][0];
                        int oz = RING[d][1];
                        if (!on(x0 + i + ox, z0 + k + oz)) {
                            double px = x0 + i + 0.5 * ox;
                            double pz = z0 + k + 0.5 * oz;
                            points = add(points, count++, px, pz);
                            reach = Math.max(reach, Math.hypot(px - cx, pz - cz));
                        }
                    }
                }
            }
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
                        outer = add(outer, outerCount++, x + 0.5 * ox, z + 0.5 * oz);
                    }
                }
            }
        }

        /**
         * What else stands on an island's columns, where the terrain draws it: other islands (their bodies, satellites
         * and islets) and the island's own islets (past half its radius) and satellites (past 1.1 of it), as
         * {@link IslandVolume#buildColumnDensity} draws them. Each other island is only asked where its reach comes
         * within the point.
         */
        private static final class Others {
            private final IslandLayout l;
            private final IslandLayout[] others;
            private final double[] reach2;
            private final double islet2;
            private final double sat2;
            private final boolean sats;

            Others(IslandLayout l, IslandLayout[] all) {
                this.l = l;
                // Only those whose reach comes within the outline's greatest reach of the centre can stand on a body
                // column, whose warped point lies inside that reach.
                double most = l.baseRadius * shapeBounds(l.archetype)[1] * (1.0 + SURE);
                IslandLayout[] near = new IslandLayout[all.length];
                double[] r2 = new double[all.length];
                int n = 0;
                for (IslandLayout o : all) {
                    double r = com.skylore.islands.worldgen.IslandLayout.layoutSkipRadius(o);
                    if (Math.hypot(o.centerX - l.centerX, o.centerZ - l.centerZ) < r + most) {
                        near[n] = o;
                        r2[n++] = r * r;
                    }
                }
                others = java.util.Arrays.copyOf(near, n);
                reach2 = java.util.Arrays.copyOf(r2, n);
                islet2 = 0.25 * l.baseRadius * l.baseRadius;
                sat2 = 1.21 * l.baseRadius * l.baseRadius;
                sats = com.skylore.islands.worldgen.IslandLayout.hasSatellites(l);
            }

            boolean on(int x, int z) {
                return on(x + com.skylore.islands.worldgen.IslandLayout.warpOffsetX(x, z),
                        z + com.skylore.islands.worldgen.IslandLayout.warpOffsetZ(x, z));
            }

            /** True when something else stands at warped point (wx, wz). */
            boolean on(double wx, double wz) {
                double dx = wx - l.centerX;
                double dz = wz - l.centerZ;
                double d2 = dx * dx + dz * dz;
                if (d2 >= islet2 && com.skylore.islands.worldgen.IslandLayout.onIslet(l, wx, wz)
                        || sats && d2 >= sat2 && onSatellite(l, wx, wz)) {
                    return true;
                }
                for (int o = 0; o < others.length; o++) {
                    IslandLayout n = others[o];
                    double ox = wx - n.centerX;
                    double oz = wz - n.centerZ;
                    if (ox * ox + oz * oz < reach2[o]
                            && com.skylore.islands.worldgen.IslandLayout.columnOnIslandOrExtra(n, wx, wz)) {
                        return true;
                    }
                }
                return false;
            }
        }

        private static boolean onSatellite(IslandLayout l, double wx, double wz) {
            double[] s = l.satellites;
            for (int o = 0; o < s.length; o += com.skylore.islands.worldgen.IslandLayout.SATELLITE_STRIDE) {
                double dx = wx - s[o];
                double dz = wz - s[o + 1];
                if (dx * dx + dz * dz < s[o + 2] * s[o + 2]) {
                    return true;
                }
            }
            return false;
        }

        /**
         * {@code normAt(l, x, z) < 1} for the column whose warped point is (wx, wz), the same sums, but without the
         * angle and the shape factor where the warped distance squared is under {@code least2} or over {@code most2},
         * the least and greatest the outline can stand.
         */
        private static boolean onBody(IslandLayout l, double wx, double wz, double least2, double most2) {
            double dx = wx - l.centerX;
            double dz = wz - l.centerZ;
            double d2 = dx * dx + dz * dz;
            if (d2 < least2) {
                return true;
            }
            if (d2 > most2) {
                return false;
            }
            return Math.sqrt(d2) / Volcano.effectiveRadius(l, Math.atan2(dz, dx)) < 1.0;
        }

        private boolean on(int x, int z) {
            int i = x - x0;
            int k = z - z0;
            return i >= 0 && k >= 0 && i < side && k < side && body[i * side + k];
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

        /** {@code to} with point {@code at} set to (x, z), grown if need be. */
        private static double[] add(double[] to, int at, double x, double z) {
            if (2 * at + 2 > to.length) {
                to = java.util.Arrays.copyOf(to, Math.max(64, to.length * 2));
            }
            to[2 * at] = x;
            to[2 * at + 1] = z;
            return to;
        }

        /**
         * The distance grid over the whole outline and DIST_BAND past it. It is worked out over the square round the
         * greatest reach and kept only over the edges' own bounding box and {@link #BAND_MARGIN} corners round it:
         * every corner dropped lies DIST_BAND or more from every edge, so it read -DIST_BAND, as {@link #inDist} reads
         * off the grid, and the grid answers as the whole square would everywhere.
         */
        OutlineGrid grid() {
            int span = (int) Math.ceil(reach + DIST_BAND) + GRID;
            int gx = Math.floorDiv(cx - span, GRID) * GRID;
            int gz = Math.floorDiv(cz - span, GRID) * GRID;
            int gnx = (cx + span - gx) / GRID + 2;
            int gnz = (cz + span - gz) / GRID + 2;
            short[] whole = distances(gx, gz, gnx, gnz);
            int[] keep = kept(gx, gz, gnx, gnz, BAND_MARGIN);
            int kx = keep[2] - keep[0] + 1;
            int kz = keep[3] - keep[1] + 1;
            short[] out = new short[kx * kz];
            for (int i = keep[0]; i <= keep[2]; i++) {
                System.arraycopy(whole, i * gnz + keep[1], out, (i - keep[0]) * kz, kz);
            }
            return new OutlineGrid(gx + GRID * keep[0], gz + GRID * keep[1], kx, kz, out);
        }

        /**
         * The corners a grid from (gx, gz), gnx by gnz, keeps: the edges' bounding box and {@code margin} corners round
         * it, as {i0, k0, i1, k1}; the whole grid while {@link #keepWhole} is set.
         */
        private int[] kept(int gx, int gz, int gnx, int gnz, int margin) {
            if (keepWhole) {
                return new int[] {0, 0, gnx - 1, gnz - 1};
            }
            double minX = cx;
            double minZ = cz;
            double maxX = cx;
            double maxZ = cz;
            for (int p = 0; p < count; p++) {
                minX = Math.min(minX, points[2 * p]);
                maxX = Math.max(maxX, points[2 * p]);
                minZ = Math.min(minZ, points[2 * p + 1]);
                maxZ = Math.max(maxZ, points[2 * p + 1]);
            }
            return new int[] {Math.max(0, (int) Math.floor((minX - gx) / GRID) - margin),
                    Math.max(0, (int) Math.floor((minZ - gz) / GRID) - margin),
                    Math.min(gnx - 1, (int) Math.ceil((maxX - gx) / GRID) + margin),
                    Math.min(gnz - 1, (int) Math.ceil((maxZ - gz) / GRID) + margin)};
        }

        /**
         * The signed distances on the grid of corner columns from (gx, gz), GRID apart, gnx by gnz, in 1/DIST_SCALE
         * blocks: each midpoint lowers the distance of the corners within REACH of it, the corners so reached take
         * their side from the body, and the rest, all further from the outline, take the side of the reached ones they
         * adjoin.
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
            byte[] sign = new byte[near.length];
            java.util.ArrayDeque<Integer> queue = new java.util.ArrayDeque<>();
            for (int i = 0; i < gnx; i++) {
                for (int k = 0; k < gnz; k++) {
                    int at = i * gnz + k;
                    if (near[at] <= REACH) {
                        sign[at] = (byte) (on(gx + GRID * i, gz + GRID * k) ? 1 : -1);
                        queue.add(at);
                    }
                }
            }
            if (queue.isEmpty()) {
                sign[0] = -1;
                queue.add(0);
            }
            while (!queue.isEmpty()) {
                int at = queue.poll();
                int i = at / gnz;
                int k = at % gnz;
                int[] next = {i > 0 ? at - gnz : -1, i < gnx - 1 ? at + gnz : -1, k > 0 ? at - 1 : -1,
                        k < gnz - 1 ? at + 1 : -1};
                for (int n : next) {
                    if (n >= 0 && sign[n] == 0) {
                        sign[n] = sign[at];
                        queue.add(n);
                    }
                }
            }
            short[] out = new short[near.length];
            for (int at = 0; at < near.length; at++) {
                out[at] = (short) Math.round(sign[at] * Math.min(DIST_BAND, near[at]) * DIST_SCALE);
            }
            return out;
        }

        /**
         * The distance grid over the outline and a corner past it, with the distance on the body kept however deep:
         * each corner within REACH of an edge midpoint takes its nearest one, and two sweeps across the grid (each
         * corner taking a neighbour's nearest midpoint where that one is nearer) carry them inward to the rest.
         * Past the outline the distance is held at DIST_BAND, as in {@link #grid}. The grid is worked out over the
         * square round the greatest reach and then kept only over the edges' own bounding box and KEEP_MARGIN corners
         * round it, every corner there as it was worked out, so what it keeps follows the island's real extent and not
         * the farthest the warp could stretch it: every body column and its corners lie inside, and further out
         * {@link #inDist} reads -DIST_BAND, past the outline as before.
         */
        OutlineGrid deepGrid() {
            int span = (int) Math.ceil(reach) + 2 * GRID;
            int gx = Math.floorDiv(cx - span, GRID) * GRID;
            int gz = Math.floorDiv(cz - span, GRID) * GRID;
            int gnx = (cx + span - gx) / GRID + 2;
            int gnz = (cz + span - gz) / GRID + 2;
            int n = gnx * gnz;
            float[] near = new float[n];
            int[] from = new int[n];
            java.util.Arrays.fill(near, Float.POSITIVE_INFINITY);
            java.util.Arrays.fill(from, -1);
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
                            from[i * gnz + k] = p;
                        }
                    }
                }
            }
            for (int pass = 0; pass < 2; pass++) {
                for (int i = 0; i < gnx; i++) {
                    for (int k = 0; k < gnz; k++) {
                        carry(near, from, gx, gz, gnx, gnz, i, k, -1);
                    }
                }
                for (int i = gnx - 1; i >= 0; i--) {
                    for (int k = gnz - 1; k >= 0; k--) {
                        carry(near, from, gx, gz, gnx, gnz, i, k, 1);
                    }
                }
            }
            int[] keep = kept(gx, gz, gnx, gnz, KEEP_MARGIN);
            int i0 = keep[0];
            int k0 = keep[1];
            int i1 = keep[2];
            int k1 = keep[3];
            int kx = i1 - i0 + 1;
            int kz = k1 - k0 + 1;
            short[] out = new short[kx * kz];
            for (int i = i0; i <= i1; i++) {
                for (int k = k0; k <= k1; k++) {
                    int at = i * gnz + k;
                    double d = on(gx + GRID * i, gz + GRID * k) ? near[at] : -Math.min(DIST_BAND, near[at]);
                    out[(i - i0) * kz + (k - k0)] = (short) Math.round(d * DIST_SCALE);
                }
            }
            return new OutlineGrid(gx + GRID * i0, gz + GRID * k0, kx, kz, out);
        }

        /**
         * Corner (i, k) takes the nearest midpoint of whichever of its four neighbours already swept ({@code way} -1
         * looks back along the sweep, 1 forward) is nearer to it than its own.
         */
        private void carry(float[] near, int[] from, int gx, int gz, int gnx, int gnz, int i, int k, int way) {
            int at = i * gnz + k;
            double x = gx + GRID * i;
            double z = gz + GRID * k;
            for (int q = 0; q < 4; q++) {
                int ni = i + way * (q == 3 ? 0 : 1);
                int nk = k + way * (q == 3 ? 1 : q - 1);
                if (ni < 0 || nk < 0 || ni >= gnx || nk >= gnz) {
                    continue;
                }
                int p = from[ni * gnz + nk];
                if (p < 0) {
                    continue;
                }
                double dx = points[2 * p] - x;
                double dz = points[2 * p + 1] - z;
                float d = (float) Math.sqrt(dx * dx + dz * dz);
                if (d < near[at]) {
                    near[at] = d;
                    from[at] = p;
                }
            }
        }

        /** The outer outline's midpoints, x and z pairs, in the order followed (test hook). */
        double[] outerPoints() {
            return java.util.Arrays.copyOf(outer, 2 * outerCount);
        }

        /** Block distance from (x, z) to the nearest midpoint of any edge of the body. */
        double clearance(double x, double z) {
            double most = Double.POSITIVE_INFINITY;
            for (int i = 0; i < count; i++) {
                double dx = points[2 * i] - x;
                double dz = points[2 * i + 1] - z;
                most = Math.min(most, dx * dx + dz * dz);
            }
            return Math.sqrt(most);
        }

        /** The outer outline's point nearest (x, z), searched over its every midpoint. */
        double[] nearest(double x, double z) {
            double[] best = {x, z};
            double most = Double.POSITIVE_INFINITY;
            for (int i = 0; i < outerCount; i++) {
                double d = Math.hypot(outer[2 * i] - x, outer[2 * i + 1] - z);
                if (d < most) {
                    most = d;
                    best = new double[] {outer[2 * i], outer[2 * i + 1]};
                }
            }
            return best;
        }
    }
}
