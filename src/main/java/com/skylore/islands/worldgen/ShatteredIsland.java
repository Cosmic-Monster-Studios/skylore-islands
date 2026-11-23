package com.skylore.islands.worldgen;

import com.skylore.islands.config.SkyloreConfig;
import com.skylore.islands.worldgen.density.CellularIslandDensityFunction.FastNoise;
import com.skylore.islands.worldgen.density.CellularIslandDensityFunction.IslandLayout;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Shattered islands: the body broken into 5 to 12 pieces split by cracks that run from the top right through the belly,
 * each piece lifted or sunk a little and tilted, with ore in the rock of the crack walls.
 *
 * <p>The pieces are the Voronoi cells of seeds placed from the island's hash in the island's broadly warped space (the
 * slow part of the warp only, see {@link #piecePointX}), so the cracks follow the island's shape: a column is in a crack
 * when the difference of its distances to the nearest seeds of two pieces is small. The warp's fine part folds the
 * plane in places, which would scatter bits of one piece inside another; the broad part hardly ever does. The crack's
 * width is measured in blocks, though: the warp squeezes and stretches block distance, and terrain is interpolated from
 * density corners 4 blocks apart, so the difference is turned into blocks from the boundary through its local gradient,
 * and the crack is open within {@link #HALF_MIN} to {@link #HALF_MAX} blocks of it. Under 2 blocks either side a crack
 * could fall between two density corners and close.
 *
 * <p>Everything here is a pure function of the layout and the block position. The terrain reads a piece's top from
 * {@link #top} (through {@link IslandSurface#baseTop}) and its belly and crack from {@link #shapeColumn}; the surface paint
 * reads the ore walls from {@link #blockFor}.
 */
public final class ShatteredIsland {
    /** Highest block a shattered island may reach. */
    static final int CEILING = 304;
    /** The interpolated top stands up to about 1.2 blocks over the designed one. */
    private static final int TOP_MARGIN = 2;

    /** Seeds per island: MIN_PIECES to MIN_PIECES + PIECE_SPREAD - 1, each a piece unless a sliver merges away. */
    static final int MIN_PIECES = 5;
    private static final int PIECE_SPREAD = 8;
    /**
     * Seeds keep at least this far apart in piece space, and each keeps a disc of half that (at most DISC_MAX) inside
     * the island, so every piece has room for a sizeable core whatever the warp does to it.
     */
    private static final double MIN_SPACING = 30.0;
    private static final double DISC_MAX = 20.0;
    private static final int DISC_DIRECTIONS = 12;
    private static final int SEED_TRIES = 240;
    private static final double SPACING_SHRINK = 0.85;
    /** Every piece covers at least this many block columns. */
    static final double MIN_PIECE_COLUMNS = Math.PI * 36.0;
    /** A piece estimated under this many columns (twice the floor, for the estimate's coarseness) merges into a neighbour. */
    private static final double MERGE_BELOW = 2.0 * MIN_PIECE_COLUMNS;
    /** Grid step of the area estimate, in blocks. */
    private static final int AREA_STEP = 3;

    /** Half width of a crack in blocks, varying along it with a slow noise. */
    static final double HALF_MIN = 2.25;
    static final double HALF_MAX = 4.0;
    private static final double WIDTH_FREQ = 0.03;
    /** The noise mostly stays within about -0.6..0.6, so it is stretched to reach both ends of the width range. */
    private static final double WIDTH_STRETCH = 0.8;
    /**
     * Past this distance difference no column is near a crack: the difference grows at most 2 blocks per block of piece
     * space and the broad warp stretches at most about 2.5 times, so the column is 10 blocks or more from the boundary.
     */
    private static final double FAR = 50.0;
    /** The crack's carve (soft by 4 blocks per unit of density) is lower than the body only this close to it. */
    private static final double CARVE_REACH = 4.8;
    /** Rock within this many blocks of a crack is its wall and may carry ore; interpolation moves the wall a block or so. */
    static final double WALL_BAND = 2.5;

    /** Piece lift from the hash in -LIFT_MAX..LIFT_MAX, spread to at least MIN_LIFT_SPAN across the island. */
    static final double LIFT_MAX = 9.0;
    static final double MIN_LIFT_SPAN = 6.0;
    /** Tilt per block along x and along z, each within -TILT_MAX..TILT_MAX. */
    static final double TILT_MAX = 0.05;
    /** Lift plus tilt never moves a column more than this. */
    static final double MAX_OFFSET = 15.0;
    /** The belly stays this far inside the column band's lower pad, as the hanging spires do. */
    private static final double BAND_SPARE = 12.0;

    /** {@link #pieces} packing: seed count, piece count, then SEED_STRIDE doubles per seed. */
    private static final int P_SEEDS = 0;
    private static final int P_PIECES = 1;
    private static final int P_HEADER = 2;
    private static final int SEED_STRIDE = 8;
    private static final int S_WX = 0;
    private static final int S_WZ = 1;
    private static final int S_PIECE = 2;
    private static final int S_LIFT = 3;
    private static final int S_TILT_X = 4;
    private static final int S_TILT_Z = 5;
    /** The block column the tilt pivots round: the piece's first seed, back in block space. */
    private static final int S_BX = 6;
    private static final int S_BZ = 7;

    private static final double TAU = Math.PI * 2.0;

    private ShatteredIsland() {
    }

    // ---- pieces ----------------------------------------------------------------------------------------------

    /** Number of pieces the island is broken into. */
    public static int pieceCount(IslandLayout l) {
        return (int) pieces(l)[P_PIECES];
    }

    /** The piece holding block column (x, z) of {@code l}, from 0, or -1 in a crack. Off the body the cells go on. */
    public static int pieceAt(IslandLayout l, int x, int z) {
        int s = slot(l, x, z);
        Cache c = CACHE.get();
        return c.edges[s] < 0.0 ? -1 : (int) pieces(l)[P_HEADER + c.seeds[s] * SEED_STRIDE + S_PIECE];
    }

    /** True when block column (x, z) of {@code l} is open: a crack right through the island. */
    public static boolean isCrack(IslandLayout l, int x, int z) {
        return crackEdge(l, x, z) < 0.0;
    }

    /** Signed blocks from the nearest crack's side at block column (x, z): negative in the crack. */
    static double crackEdge(IslandLayout l, int x, int z) {
        return CACHE.get().edges[slot(l, x, z)];
    }

    /**
     * How far block column (x, z) is moved up (down when negative): its piece's lift plus tilt, the same for its top and
     * its belly so the piece moves as one. In a crack it is the nearer piece's, so each wall keeps its own side's height.
     */
    public static double offsetAt(IslandLayout l, int x, int z) {
        int s = slot(l, x, z);
        double[] p = pieces(l);
        int o = P_HEADER + CACHE.get().seeds[s] * SEED_STRIDE;
        double off = p[o + S_LIFT] + p[o + S_TILT_X] * (x - p[o + S_BX]) + p[o + S_TILT_Z] * (z - p[o + S_BZ]);
        return Math.max(-MAX_OFFSET, Math.min(MAX_OFFSET, off));
    }

    /** The lift of piece {@code piece}. */
    static double lift(IslandLayout l, int piece) {
        return pieceField(l, piece, S_LIFT);
    }

    /** The tilt of piece {@code piece}: blocks of rise per block along x and along z. */
    static double[] tilt(IslandLayout l, int piece) {
        return new double[] {pieceField(l, piece, S_TILT_X), pieceField(l, piece, S_TILT_Z)};
    }

    private static double pieceField(IslandLayout l, int piece, int field) {
        double[] p = pieces(l);
        for (int o = P_HEADER; o < p.length; o += SEED_STRIDE) {
            if ((int) p[o + S_PIECE] == piece) {
                return p[o + field];
            }
        }
        throw new IllegalArgumentException("no piece " + piece);
    }

    /** The island's seeds and pieces (see the P_ and S_ packing), worked out once per layout and cached on it. */
    static double[] pieces(IslandLayout l) {
        double[] p = l.shatteredPieces;
        if (p != null) {
            return p;
        }
        long stamp = com.skylore.islands.worldgen.IslandLayout.columnStamp();
        int slot = sharedSlot(stamp, l.cellX, l.cellZ);
        SharedPieces e = SHARED.get(slot);
        if (e != null && e.matches(stamp, l)) {
            l.shatteredCrumbs = e.crumbs;
            l.shatteredPieces = e.pieces;
            return e.pieces;
        }
        p = computePieces(l);
        l.shatteredCrumbs = NO_CRUMBS;
        l.shatteredPieces = p;
        long[] crumbs = crumbs(l);
        forget(l);
        l.shatteredCrumbs = crumbs;
        SHARED.set(slot, new SharedPieces(stamp, l));
        return p;
    }

    /**
     * Built pieces shared by every thread, as {@link IslandFeatures} shares its sites: layouts live in each worker
     * thread's own cache, which a switch of dimension empties, and building an island's pieces takes 10 to 70 ms. A
     * build is deterministic in the layout and the layout stamp, so a thread whose layout matches an entry takes its
     * arrays, which are never written after publication. Direct-mapped: a collision overwrites the slot.
     */
    private static final int SHARED_SLOTS = 256;
    private static final java.util.concurrent.atomic.AtomicReferenceArray<SharedPieces> SHARED =
            new java.util.concurrent.atomic.AtomicReferenceArray<>(SHARED_SLOTS);

    private static int sharedSlot(long stamp, int cellX, int cellZ) {
        long h = (stamp ^ (((long) cellX << 32) ^ (cellZ & 0xFFFFFFFFL))) * 0x9E3779B97F4A7C15L;
        h ^= h >>> 29;
        return (int) h & (SHARED_SLOTS - 1);
    }

    /** One layout's published pieces and crumbs, with everything that identifies the layout they were built for. */
    private static final class SharedPieces {
        final long stamp;
        final int cellX;
        final int cellZ;
        final int centerX;
        final int centerZ;
        final int altitude;
        final int baseRadius;
        final int archetype;
        final long cellHash;
        final double[] pieces;
        final long[] crumbs;

        SharedPieces(long stamp, IslandLayout l) {
            this.stamp = stamp;
            cellX = l.cellX;
            cellZ = l.cellZ;
            centerX = l.centerX;
            centerZ = l.centerZ;
            altitude = l.altitude;
            baseRadius = l.baseRadius;
            archetype = l.archetype;
            cellHash = l.cellHash;
            pieces = l.shatteredPieces;
            crumbs = l.shatteredCrumbs;
        }

        boolean matches(long stamp, IslandLayout l) {
            return this.stamp == stamp && cellX == l.cellX && cellZ == l.cellZ && centerX == l.centerX
                    && centerZ == l.centerZ && altitude == l.altitude && baseRadius == l.baseRadius
                    && archetype == l.archetype && cellHash == l.cellHash;
        }
    }

    private static final long[] NO_CRUMBS = new long[0];

    /**
     * The block columns (packed x, z, sorted) of every part of a piece smaller than {@link #MIN_PIECE_COLUMNS}: bits the
     * cracks cut off a piece where its cell crosses a bend in the island's outline, or the odd column at a junction.
     * They are opened like the cracks, so nothing that small floats free. Labels the body's columns piece by piece, so
     * it reads the cracks as {@link #slot} draws them without these.
     */
    private static long[] crumbs(IslandLayout l) {
        long[] c = com.skylore.islands.worldgen.IslandLayout.unwarp(l.centerX, l.centerZ);
        int reach = (int) (l.baseRadius * com.skylore.islands.worldgen.IslandLayout.MAX_SHAPE_SCALE) + 64;
        int side = 2 * reach + 1;
        int x0 = (int) c[0] - reach;
        int z0 = (int) c[1] - reach;
        // Piece + 1 per column, 0 off the body and in the cracks; negated once a column is labelled.
        int[] grid = new int[side * side];
        for (int i = 0; i < side; i++) {
            for (int k = 0; k < side; k++) {
                int x = x0 + i;
                int z = z0 + k;
                if (insideOutline(l, x + com.skylore.islands.worldgen.IslandLayout.warpOffsetX(x, z),
                        z + com.skylore.islands.worldgen.IslandLayout.warpOffsetZ(x, z), 0.0)) {
                    grid[i * side + k] = pieceAt(l, x, z) + 1;
                }
            }
        }
        int[] queue = new int[side * side];
        long[] found = NO_CRUMBS;
        int count = 0;
        for (int start = 0; start < grid.length; start++) {
            int piece = grid[start];
            if (piece <= 0) {
                continue;
            }
            int head = 0;
            int tail = 0;
            queue[tail++] = start;
            grid[start] = -piece;
            while (head < tail) {
                int at = queue[head++];
                int i = at / side;
                int k = at % side;
                if (i > 0 && grid[at - side] == piece) {
                    grid[at - side] = -piece;
                    queue[tail++] = at - side;
                }
                if (i < side - 1 && grid[at + side] == piece) {
                    grid[at + side] = -piece;
                    queue[tail++] = at + side;
                }
                if (k > 0 && grid[at - 1] == piece) {
                    grid[at - 1] = -piece;
                    queue[tail++] = at - 1;
                }
                if (k < side - 1 && grid[at + 1] == piece) {
                    grid[at + 1] = -piece;
                    queue[tail++] = at + 1;
                }
            }
            if (tail < MIN_PIECE_COLUMNS) {
                if (count + tail > found.length) {
                    found = java.util.Arrays.copyOf(found, Math.max(2 * found.length, count + tail));
                }
                for (int q = 0; q < tail; q++) {
                    found[count++] = com.skylore.islands.worldgen.IslandLayout.packedXZ(x0 + queue[q] / side, z0 + queue[q] % side);
                }
            }
        }
        if (count == 0) {
            return NO_CRUMBS;
        }
        long[] out = java.util.Arrays.copyOf(found, count);
        java.util.Arrays.sort(out);
        return out;
    }

    private static long next(long h) {
        h = h * 6364136223846793005L + 1442695040888963407L;
        return h ^ (h >>> 29);
    }

    private static double unit(long h) {
        return ((h >>> 24) & 0xFFFFFF) / (double) 0x1000000;
    }

    private static double[] computePieces(IslandLayout l) {
        long h = next(l.cellHash * 0x94D049BB133111EBL + 0x2545F4914F6CDD1DL);
        int target = MIN_PIECES + (int) Math.floorMod(h, (long) PIECE_SPREAD);
        double[] seeds = new double[2 * target];
        int count = 0;
        double spacing = Math.max(MIN_SPACING, 0.9 * l.baseRadius / Math.sqrt(target));
        while (true) {
            for (int t = 0; t < SEED_TRIES && count < target; t++) {
                h = next(h);
                double angle = unit(h) * TAU;
                h = next(h);
                double r = Math.sqrt(unit(h)) * Volcano.effectiveRadius(l, angle);
                double sx = l.centerX + r * Math.cos(angle);
                double sz = l.centerZ + r * Math.sin(angle);
                if (discInside(l, sx, sz, Math.min(0.5 * spacing, DISC_MAX)) && apart(seeds, count, sx, sz, spacing)) {
                    seeds[2 * count] = sx;
                    seeds[2 * count + 1] = sz;
                    count++;
                }
            }
            if (count >= target || spacing <= MIN_SPACING) {
                break;
            }
            spacing = Math.max(MIN_SPACING, spacing * SPACING_SHRINK);
        }

        // Slivers at the rim join the piece of the nearest seed of another piece, never leaving fewer than MIN_PIECES.
        // Each seed's disc inside the outline makes this rare.
        int[] group = new int[count];
        for (int i = 0; i < count; i++) {
            group[i] = i;
        }
        while (true) {
            double[] area = pieceAreas(l, seeds, count, group);
            int small = -1;
            int groups = 0;
            for (int g = 0; g < count; g++) {
                if (area[g] < 0.0) {
                    continue;
                }
                groups++;
                if (area[g] < MERGE_BELOW && (small < 0 || area[g] < area[small])) {
                    small = g;
                }
            }
            if (small < 0 || groups <= MIN_PIECES) {
                break;
            }
            int into = -1;
            double best = Double.MAX_VALUE;
            for (int i = 0; i < count; i++) {
                if (group[i] != small) {
                    continue;
                }
                for (int j = 0; j < count; j++) {
                    if (group[j] == small) {
                        continue;
                    }
                    double d = Math.hypot(seeds[2 * j] - seeds[2 * i], seeds[2 * j + 1] - seeds[2 * i + 1]);
                    if (d < best) {
                        best = d;
                        into = group[j];
                    }
                }
            }
            for (int i = 0; i < count; i++) {
                if (group[i] == small) {
                    group[i] = into;
                }
            }
        }

        // Pieces numbered from 0 in order of their first seed, each with its lift, tilt and pivot.
        int[] piece = new int[count];
        java.util.Arrays.fill(piece, -1);
        int pieces = 0;
        double[] lift = new double[count];
        double[] tiltX = new double[count];
        double[] tiltZ = new double[count];
        double[][] pivot = new double[count][];
        for (int i = 0; i < count; i++) {
            int first = -1;
            for (int k = 0; k < i && first < 0; k++) {
                if (group[k] == group[i]) {
                    first = k;
                }
            }
            if (first >= 0) {
                piece[i] = piece[first];
                continue;
            }
            int n = pieces++;
            piece[i] = n;
            h = next(h);
            lift[n] = (unit(h) * 2.0 - 1.0) * LIFT_MAX;
            h = next(h);
            tiltX[n] = (unit(h) * 2.0 - 1.0) * TILT_MAX;
            h = next(h);
            tiltZ[n] = (unit(h) * 2.0 - 1.0) * TILT_MAX;
            pivot[n] = unwarpBroad(seeds[2 * i], seeds[2 * i + 1]);
        }
        spreadLifts(lift, pieces);

        double[] out = new double[P_HEADER + count * SEED_STRIDE];
        out[P_SEEDS] = count;
        out[P_PIECES] = pieces;
        for (int i = 0; i < count; i++) {
            int o = P_HEADER + i * SEED_STRIDE;
            int n = piece[i];
            out[o + S_WX] = seeds[2 * i];
            out[o + S_WZ] = seeds[2 * i + 1];
            out[o + S_PIECE] = n;
            out[o + S_LIFT] = lift[n];
            out[o + S_TILT_X] = tiltX[n];
            out[o + S_TILT_Z] = tiltZ[n];
            out[o + S_BX] = pivot[n][0];
            out[o + S_BZ] = pivot[n][1];
        }
        return out;
    }

    /** Pushes the lowest and highest lifts apart until they span at least MIN_LIFT_SPAN. */
    private static void spreadLifts(double[] lift, int n) {
        if (n < 2) {
            return;
        }
        int lo = 0;
        int hi = 0;
        for (int i = 1; i < n; i++) {
            lo = lift[i] < lift[lo] ? i : lo;
            hi = lift[i] > lift[hi] ? i : hi;
        }
        double gap = MIN_LIFT_SPAN - (lift[hi] - lift[lo]);
        if (gap > 0.0) {
            lift[lo] -= gap * 0.5 + 0.25;
            lift[hi] += gap * 0.5 + 0.25;
        }
    }

    /**
     * True when the disc of radius {@code r} round piece-space point (px, pz) lies inside the island's outline, which is
     * drawn in fully warped space: up to the fine warp's amplitude away, so the outline is taken that much smaller.
     */
    private static boolean discInside(IslandLayout l, double px, double pz, double r) {
        if (!insideOutline(l, px, pz, com.skylore.islands.worldgen.IslandLayout.FINE_WARP)) {
            return false;
        }
        for (int a = 0; a < DISC_DIRECTIONS; a++) {
            double t = a * (TAU / DISC_DIRECTIONS);
            if (!insideOutline(l, px + r * Math.cos(t), pz + r * Math.sin(t), com.skylore.islands.worldgen.IslandLayout.FINE_WARP)) {
                return false;
            }
        }
        return true;
    }

    /** True when warped point (wx, wz) lies more than {@code margin} blocks inside the island's outline. */
    private static boolean insideOutline(IslandLayout l, double wx, double wz, double margin) {
        double dx = wx - l.centerX;
        double dz = wz - l.centerZ;
        return Math.hypot(dx, dz) < Volcano.effectiveRadius(l, Math.atan2(dz, dx)) - margin;
    }

    /** The point of piece space over block column (x, z): the column moved by the warp's broad part. */
    private static double piecePointX(int x, int z) {
        return x + com.skylore.islands.worldgen.IslandLayout.broadWarpOffsetX(x, z);
    }

    private static double piecePointZ(int x, int z) {
        return z + com.skylore.islands.worldgen.IslandLayout.broadWarpOffsetZ(x, z);
    }

    /** About the block column whose piece-space point is (px, pz), by a few fixed-point steps. */
    private static double[] unwarpBroad(double px, double pz) {
        double x = px;
        double z = pz;
        for (int i = 0; i < 8; i++) {
            int bx = (int) Math.floor(x);
            int bz = (int) Math.floor(z);
            x = px - com.skylore.islands.worldgen.IslandLayout.broadWarpOffsetX(bx, bz);
            z = pz - com.skylore.islands.worldgen.IslandLayout.broadWarpOffsetZ(bx, bz);
        }
        return new double[] {Math.floor(x), Math.floor(z)};
    }

    private static boolean apart(double[] seeds, int count, double wx, double wz, double spacing) {
        for (int i = 0; i < count; i++) {
            double dx = seeds[2 * i] - wx;
            double dz = seeds[2 * i + 1] - wz;
            if (dx * dx + dz * dz < spacing * spacing) {
                return false;
            }
        }
        return true;
    }

    /**
     * Block columns per group (indexed by group id; -1 for ids no seed carries), estimated on an AREA_STEP grid over the
     * body, leaving out a crack's width (in blocks of piece space) along every boundary between groups.
     */
    private static double[] pieceAreas(IslandLayout l, double[] seeds, int count, int[] group) {
        double[] area = new double[count];
        java.util.Arrays.fill(area, -1.0);
        for (int i = 0; i < count; i++) {
            area[group[i]] = 0.0;
        }
        long[] c = com.skylore.islands.worldgen.IslandLayout.unwarp(l.centerX, l.centerZ);
        int reach = (int) (l.baseRadius * com.skylore.islands.worldgen.IslandLayout.MAX_SHAPE_SCALE) + 64;
        double cell = AREA_STEP * AREA_STEP;
        for (int x = (int) c[0] - reach; x <= c[0] + reach; x += AREA_STEP) {
            for (int z = (int) c[1] - reach; z <= c[1] + reach; z += AREA_STEP) {
                if (!insideOutline(l, x + com.skylore.islands.worldgen.IslandLayout.warpOffsetX(x, z),
                        z + com.skylore.islands.worldgen.IslandLayout.warpOffsetZ(x, z), 0.0)) {
                    continue;
                }
                double px = piecePointX(x, z);
                double pz = piecePointZ(x, z);
                int i = nearest(seeds, count, px, pz);
                double di = Math.sqrt(dist2(seeds, i, px, pz));
                boolean open = false;
                for (int j = 0; j < count && !open; j++) {
                    // Next to the boundary the difference grows about two blocks per block out.
                    open = group[j] != group[i] && Math.sqrt(dist2(seeds, j, px, pz)) - di < 2.0 * HALF_MAX;
                }
                if (!open) {
                    area[group[i]] += cell;
                }
            }
        }
        return area;
    }

    private static int nearest(double[] seeds, int count, double wx, double wz) {
        int best = 0;
        double bestD = Double.MAX_VALUE;
        for (int i = 0; i < count; i++) {
            double d = dist2(seeds, i, wx, wz);
            if (d < bestD) {
                bestD = d;
                best = i;
            }
        }
        return best;
    }

    private static double dist2(double[] seeds, int i, double wx, double wz) {
        double dx = seeds[2 * i] - wx;
        double dz = seeds[2 * i + 1] - wz;
        return dx * dx + dz * dz;
    }

    // ---- cracks ----------------------------------------------------------------------------------------------

    /** Recently asked columns per thread, direct-mapped: the nearest seed and the signed blocks from a crack's side. */
    private static final ThreadLocal<Cache> CACHE = ThreadLocal.withInitial(Cache::new);

    private static final class Cache {
        static final int SIZE = 256;
        final IslandLayout[] layouts = new IslandLayout[SIZE];
        final long[] keys = new long[SIZE];
        final int[] generations = new int[SIZE];
        final double[] edges = new double[SIZE];
        final int[] seeds = new int[SIZE];
        /** Scratch for {@link #slot}: per piece the nearest seed's squared distance and index, and the warp's derivatives. */
        final double[] near = new double[MIN_PIECES + PIECE_SPREAD];
        final int[] nearSeed = new int[MIN_PIECES + PIECE_SPREAD];
        final double[] jacobian = new double[4];
    }

    /** Drops this thread's cached columns of {@code l}. */
    private static void forget(IslandLayout l) {
        Cache c = CACHE.get();
        for (int s = 0; s < Cache.SIZE; s++) {
            if (c.layouts[s] == l) {
                c.layouts[s] = null;
            }
        }
    }

    /** The cache slot holding block column (x, z) of {@code l}, filled first if needed. */
    private static int slot(IslandLayout l, int x, int z) {
        Cache c = CACHE.get();
        long key = com.skylore.islands.worldgen.IslandLayout.packedXZ(x, z);
        int s = (int) ((key * 0x9E3779B97F4A7C15L) >>> 56);
        int generation = SkyloreConfig.generation();
        if (c.layouts[s] == l && c.keys[s] == key && c.generations[s] == generation) {
            return s;
        }
        double[] p = pieces(l);
        int count = (int) p[P_SEEDS];
        double px = piecePointX(x, z);
        double pz = piecePointZ(x, z);
        int i = 0;
        double di = Double.MAX_VALUE;
        for (int k = 0; k < count; k++) {
            double d = seedDist2(p, k, px, pz);
            if (d < di) {
                di = d;
                i = k;
            }
        }
        // The nearest seed of every other piece. The distance difference to it and to the nearest seed of this piece is
        // zero on the boundary between the two pieces, and continuous across the boundaries between seeds of one piece.
        int oi = P_HEADER + i * SEED_STRIDE;
        int own = (int) p[oi + S_PIECE];
        int pieces = (int) p[P_PIECES];
        double[] near = c.near;
        int[] nearSeed = c.nearSeed;
        java.util.Arrays.fill(near, 0, pieces, Double.POSITIVE_INFINITY);
        double closest = Double.POSITIVE_INFINITY;
        for (int j = 0; j < count; j++) {
            int q = (int) p[P_HEADER + j * SEED_STRIDE + S_PIECE];
            double d = seedDist2(p, j, px, pz);
            if (q != own && d < near[q]) {
                near[q] = d;
                nearSeed[q] = j;
                closest = Math.min(closest, d);
            }
        }
        double rootI = Math.sqrt(di);
        double edge = Math.sqrt(closest) - rootI;
        if (edge < FAR) {
            // In blocks from each boundary, through the broad warp's local stretch; at a junction the nearest crack wins.
            double[] jac = broadWarpJacobian(x, z, c.jacobian);
            double blocks = Double.POSITIVE_INFINITY;
            for (int q = 0; q < pieces; q++) {
                double diff = Math.sqrt(near[q]) - rootI;
                if (q != own && diff < FAR) {
                    blocks = Math.min(blocks, diff / perBlock(p, oi, P_HEADER + nearSeed[q] * SEED_STRIDE, px, pz, jac));
                }
            }
            edge = blocks - halfWidth(px, pz);
        }
        long[] crumbs = l.shatteredCrumbs;
        if (crumbs.length > 0 && java.util.Arrays.binarySearch(crumbs, key) >= 0) {
            edge = -1.0;
        }
        c.layouts[s] = l;
        c.keys[s] = key;
        c.generations[s] = generation;
        c.edges[s] = edge;
        c.seeds[s] = i;
        return s;
    }

    private static double seedDist2(double[] p, int k, double wx, double wz) {
        int o = P_HEADER + k * SEED_STRIDE;
        double dx = p[o + S_WX] - wx;
        double dz = p[o + S_WZ] - wz;
        return dx * dx + dz * dz;
    }

    /**
     * The derivatives of the piece-space point at block column (x, z), from its four neighbours, into {@code out}:
     * d px/dx, d pz/dx, d px/dz, d pz/dz.
     */
    private static double[] broadWarpJacobian(int x, int z, double[] out) {
        out[0] = 0.5 * (piecePointX(x + 1, z) - piecePointX(x - 1, z));
        out[1] = 0.5 * (piecePointZ(x + 1, z) - piecePointZ(x - 1, z));
        out[2] = 0.5 * (piecePointX(x, z + 1) - piecePointX(x, z - 1));
        out[3] = 0.5 * (piecePointZ(x, z + 1) - piecePointZ(x, z - 1));
        return out;
    }

    /**
     * How fast the distance difference to the seeds at {@code oj} and {@code oi} changes per block at piece-space point
     * (wx, wz): its gradient there (the difference of the unit vectors from the seeds) through the derivatives
     * {@code jac}. Dividing the difference by it gives blocks from the boundary.
     */
    private static double perBlock(double[] p, int oi, int oj, double wx, double wz, double[] jac) {
        double ix = wx - p[oi + S_WX];
        double iz = wz - p[oi + S_WZ];
        double jx = wx - p[oj + S_WX];
        double jz = wz - p[oj + S_WZ];
        double li = Math.max(1e-6, Math.hypot(ix, iz));
        double lj = Math.max(1e-6, Math.hypot(jx, jz));
        double nx = jx / lj - ix / li;
        double nz = jz / lj - iz / li;
        double gx = nx * jac[0] + nz * jac[1];
        double gz = nx * jac[2] + nz * jac[3];
        return Math.max(0.2, Math.hypot(gx, gz));
    }

    /** Half the crack's width in blocks at piece-space point (wx, wz), wandering slowly along it. */
    /** Half the crack's width in blocks where it passes block column (x, z). */
    static double halfWidthAt(int x, int z) {
        return halfWidth(piecePointX(x, z), piecePointZ(x, z));
    }

    private static double halfWidth(double wx, double wz) {
        double n = 0.5 + WIDTH_STRETCH * FastNoise.noise2D(wx * WIDTH_FREQ, wz * WIDTH_FREQ, 1409);
        return HALF_MIN + (HALF_MAX - HALF_MIN) * Math.max(0.0, Math.min(1.0, n));
    }

    // ---- shape -----------------------------------------------------------------------------------------------

    /**
     * Top thickness of a shattered island at block column (x, z): the plain top with plain steps (no ridge, twin peak or
     * terrace), moved by the piece's offset and kept under the ceiling.
     */
    static double top(IslandLayout l, double smoothHoriz, double macroNoise, double topSurfaceNoise, int x, int z) {
        double top = SpireIsland.plainTop(l, smoothHoriz, macroNoise, topSurfaceNoise, x, z) + offsetAt(l, x, z);
        return Math.min(top, CEILING - TOP_MARGIN - l.altitude);
    }

    /**
     * The belly depth under the altitude of a column whose unmoved belly is {@code bottomBase}, moved by the piece's
     * offset {@code off} and kept inside the column band's lower pad.
     */
    private static double movedBelly(double bottomBase, double off) {
        return Math.min(bottomBase, com.skylore.islands.worldgen.IslandLayout.Y_PAD_BELOW - BAND_SPARE + off) - off;
    }

    /**
     * Moves body column (x, z)'s belly with its piece (the top already carries the offset, see {@link #top}) and adds the
     * crack's carve near a crack.
     */
    static void shapeColumn(IslandVolume.ColumnContrib c, IslandLayout l, int x, int z) {
        c.bottomBase = movedBelly(c.bottomBase, offsetAt(l, x, z));
        c.maxBottom = c.bottomBase + IslandVolume.DETAIL_NOISE * c.smoothHoriz;
        double edge = crackEdge(l, x, z);
        if (edge < CARVE_REACH) {
            c.chamber = GeodeIsland.crackOnly(edge);
            // Full density through the middle of the column, as at the rim: in the middle of a tall piece the plain
            // profile is about 0.1, and interpolated against the crack it would eat into the wall.
            c.deepRamp = 1.0;
        }
    }

    // ---- ore walls -------------------------------------------------------------------------------------------

    /**
     * One wall column of a shattered island, with what its ores depend on worked out once. The crack's carve and the
     * interpolation round the crack bevel a wall's top and belly by up to a dozen blocks (more on a sliver between two
     * cracks), so the ores go by the column's rock as the terrain draws it, not by the designed top and belly.
     */
    public static final class Column {
        final IslandLayout l;
        /** Designed top dy over the altitude, offset included. */
        double top;
        /** The piece's offset here and the belly's depth under the moved altitude. */
        double offset;
        double belly;
        /** The column's highest and lowest rock as the terrain draws it, between {@link #bottomY} and {@link #topY}. */
        int rockTop;
        int rockBottom;
        long key;
        int generation;
        boolean wall;

        Column(IslandLayout l) {
            this.l = l;
        }

        /** The highest y the island's rock can reach in the column: the designed top plus the fade's slack. */
        public int topY() {
            return l.altitude + (int) Math.ceil(top) + TOP_MARGIN;
        }

        /** The lowest y the island's rock can reach in the column: the designed belly less its detail noise. */
        public int bottomY() {
            return l.altitude + (int) Math.floor(offset - belly - IslandVolume.DETAIL_NOISE) - TOP_MARGIN;
        }

        /** Diamonds only at or under this y: the lowest fifth of the island's belly under the piece's altitude here. */
        double lowestFifthY;

        /** The lowest and highest rock of the column as the terrain draws it; nothing is painted outside them. */
        public int lowestRock() {
            return rockBottom;
        }

        public int highestRock() {
            return rockTop;
        }

        /**
         * The ore at (x, y, z) of the wall, or null for plain rock: by depth under the column's real top, diamonds only
         * in the lowest fifth of the island's belly.
         */
        public BlockState blockAt(int x, int y, int z) {
            if (y > rockTop || y < rockBottom) {
                return null;
            }
            return WallOres.oreAt(l.cellHash, x, y, z, rockTop - y, y <= lowestFifthY);
        }
    }

    /** Diamonds keep to this share of the island's belly, from its lowest block up. */
    private static final double LOWEST_SHARE = 0.2;
    /** The lowest rock is looked for this far under {@link Column#bottomY}, for the belly's detail noise. */
    private static final int BOTTOM_SLACK = 4;

    private static final ThreadLocal<Object[]> LAST_COLUMN = ThreadLocal.withInitial(() -> new Object[2]);

    /** The wall column (x, z) of {@code l}: body rock within WALL_BAND blocks of a crack or in one. Null elsewhere. */
    public static Column wallColumn(IslandLayout l, int x, int z) {
        Object[] last = LAST_COLUMN.get();
        long key = com.skylore.islands.worldgen.IslandLayout.packedXZ(x, z);
        int generation = SkyloreConfig.generation();
        if (last[0] == l && last[1] instanceof Column c && c.key == key && c.generation == generation) {
            return c.wall ? c : null;
        }
        Column c = buildColumn(l, x, z);
        c.key = key;
        c.generation = generation;
        last[0] = l;
        last[1] = c;
        return c.wall ? c : null;
    }

    private static Column buildColumn(IslandLayout l, int x, int z) {
        Column c = new Column(l);
        if (crackEdge(l, x, z) >= WALL_BAND) {
            return c;
        }
        com.skylore.islands.worldgen.IslandLayout.WarpedPoint w =
                com.skylore.islands.worldgen.IslandLayout.warpedPoint(x, z, SkyloreConfig.cellSize());
        double dx = w.wx - l.centerX;
        double dz = w.wz - l.centerZ;
        double angle = Math.atan2(dz, dx);
        double n = Math.hypot(dx, dz) / Volcano.effectiveRadius(l, angle);
        if (n >= 1.0) {
            return c;
        }
        double smoothHoriz = Math.cos(n * (Math.PI / 2.0));
        double macro = IslandVolume.surfaceNoise2D(x, z);
        c.top = IslandSurface.baseTop(l, n, angle, smoothHoriz, macro, IslandSurface.topSurfaceNoise(x, z), x, z);
        double bottom = IslandVolume.bottomBase(l, smoothHoriz, macro);
        if (com.skylore.islands.worldgen.IslandLayout.isLargeLand(l)) {
            bottom += IslandVolume.spireDepth(x, z, smoothHoriz, bottom);
        }
        c.offset = offsetAt(l, x, z);
        c.belly = movedBelly(bottom, c.offset) + c.offset;
        c.lowestFifthY = lowestFifthY(l, c.offset);
        c.wall = true;
        // A sliver the interpolation takes away keeps rockTop at its minimum: no ore anywhere.
        c.rockTop = Integer.MIN_VALUE;
        ColumnTerrain terrain = new ColumnTerrain(x, z, c.bottomY() - BOTTOM_SLACK, c.topY());
        for (int y = c.topY(); y >= c.bottomY() && c.rockTop == Integer.MIN_VALUE; y--) {
            if (terrain.density(y) > 0.0) {
                c.rockTop = y;
            }
        }
        c.rockBottom = c.rockTop;
        for (int y = c.bottomY() - BOTTOM_SLACK; y < c.rockTop; y++) {
            if (terrain.density(y) > 0.0) {
                c.rockBottom = y;
                break;
            }
        }
        return c;
    }

    /**
     * The highest y of the lowest fifth of the island's belly, under a piece moved by {@code offset}: the belly measured
     * at the island's middle, before hanging spires. A wall's own belly will not do, since at the rim it is a few
     * blocks deep and its lowest fifth lies just under the top.
     */
    static double lowestFifthY(IslandLayout l, double offset) {
        return l.altitude + offset - (1.0 - LOWEST_SHARE) * IslandVolume.bottomBase(l, 1.0, 0.0);
    }

    /** Terrain corners: 4 blocks apart horizontally, 8 vertically (world heights start on a multiple of 8). */
    private static final int CELL_H = 4;
    private static final int CELL_V = 8;

    /**
     * The terrain's density down block column (x, z) between two heights, interpolated from its corners as the chunk
     * generator does. Each corner level is worked out once, as the four corners round the column blended to it.
     */
    private static final class ColumnTerrain {
        final int x0;
        final int z0;
        final double tx;
        final double tz;
        final int firstLevel;
        final double[] levels;

        ColumnTerrain(int x, int z, int lowY, int highY) {
            x0 = Math.floorDiv(x, CELL_H) * CELL_H;
            z0 = Math.floorDiv(z, CELL_H) * CELL_H;
            tx = (x - x0) / (double) CELL_H;
            tz = (z - z0) / (double) CELL_H;
            firstLevel = Math.floorDiv(lowY, CELL_V);
            levels = new double[Math.floorDiv(highY, CELL_V) - firstLevel + 2];
            java.util.Arrays.fill(levels, Double.NaN);
        }

        double density(int y) {
            int level = Math.floorDiv(y, CELL_V);
            double ty = (y - level * CELL_V) / (double) CELL_V;
            return lerp(ty, level(level), level(level + 1));
        }

        private double level(int level) {
            int i = level - firstLevel;
            double v = levels[i];
            if (Double.isNaN(v)) {
                int y = level * CELL_V;
                v = lerp(tz, lerp(tx, corner(x0, y, z0), corner(x0 + CELL_H, y, z0)),
                        lerp(tx, corner(x0, y, z0 + CELL_H), corner(x0 + CELL_H, y, z0 + CELL_H)));
                levels[i] = v;
            }
            return v;
        }
    }

    private static double corner(int x, int y, int z) {
        return IslandVolume.compute(x, y, z, SkyloreConfig.cellSize(), SkyloreConfig.minIslandAltitude(),
                SkyloreConfig.maxIslandAltitude(), SkyloreConfig.minIslandRadius(), SkyloreConfig.maxIslandRadius());
    }

    private static double lerp(double t, double a, double b) {
        return a + t * (b - a);
    }

    /**
     * The ore of the crack wall at (x, y, z), or null to leave the block. Rock within {@link #WALL_BAND} blocks of a
     * crack, through the whole height of the island, is ore about one block in {@link WallOres#ONE_IN}; which ores by
     * depth follows {@link WallOres}.
     */
    public static BlockState blockFor(IslandLayout l, int x, int y, int z) {
        Column c = wallColumn(l, x, z);
        return c == null ? null : c.blockAt(x, y, z);
    }
}
