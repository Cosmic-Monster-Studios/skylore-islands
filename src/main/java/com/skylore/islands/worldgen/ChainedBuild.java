package com.skylore.islands.worldgen;

import com.skylore.islands.worldgen.density.CellularIslandDensityFunction.FastNoise;
import com.skylore.islands.worldgen.density.CellularIslandDensityFunction.IslandLayout;
import net.minecraft.core.BlockPos;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;

/**
 * Works out, once per chained island while its {@link ChainedIsland.Shape} is built, where its anchors hang and where
 * its chains run, fitted to the island in blocks: the warp stretches warped distance up to about three times, so the
 * layout {@link ChainedIsland#planned} gives is only a start. Then each anchor's top as the terrain lays it, the
 * lantern posts, the cache's plate and the bounds decoration sweeps. Everything here is dropped once the shape is
 * built.
 *
 * <p>An anchor stands when every column within its radius and ANCHOR_MARGIN more is the island's own body (no other
 * island, satellite or islet over or under it) at least ANCHOR_IN in from its edge; and its chain stands when it comes
 * out on the surface at least EXIT_DEEP in from the edge (EXIT_GOOD with the shallowest top), its slot's whole width
 * and every column of its walk, lights and bolt on the body. The top is the deepest that stands, between the band's
 * depth and the shallowest that leaves BELLY_AIR open blocks under the belly. Where the anchors as laid out do not all
 * stand, the whole set is turned about the centre TURN at a time; failing that each anchor that does not stand is
 * pulled in PULL blocks at a time down to PULL_TO, then tried with its shallowest top and a nearer exit, and left out
 * if nothing stands. Anchors stay HEADINGS_APART round the centre and ANCHORS_APART apart, chains CHAINS_APART apart,
 * and no chain passes over another's slot or through another's anchor.
 */
final class ChainedBuild {
    private static final double TURN = Math.toRadians(15.0);
    /** Turns tried: TURN, -TURN, 2 TURN, ... up to half a turn. */
    private static final int TURNS = 23;
    private static final double PULL = 2.0;
    private static final double PULL_TO = 12.0;
    private static final double ANCHOR_IN = 4.0;
    private static final int ANCHOR_MARGIN = 2;
    private static final double EXIT_DEEP = ChainedIsland.EXIT_INSET;
    private static final double EXIT_GOOD = 8.0;
    /**
     * Every column of the walk, its lights and bolt stands CHAIN_IN in; the slot's whole width SLOT_IN in, so its cut,
     * reaching a few blocks past its walls between the density corners, leaves the body by the edge whole.
     */
    private static final double CHAIN_IN = 1.0;
    private static final double SLOT_IN = 6.0;
    /** Designed open blocks between an anchor's top and the belly's lowest reach over it. */
    private static final int BELLY_AIR = 10;
    private static final double HEADINGS_APART = Math.toRadians(79.0);
    private static final int ANCHORS_APART = 4;
    /** Blocks of two chains stay this far apart along some axis, so the lower walk keeps its headroom. */
    private static final int CHAINS_APART = 4;
    /** Each anchor's top stands this much under the last one's where that stands. */
    private static final int STAGGER = 4;
    /**
     * The last tread stands EXIT_SINK under the designed ground beside the bolt: the slot's cut draws the ground there
     * down about a block between the density corners.
     */
    private static final int EXIT_SINK = 1;
    /** The slot opens SLOT_ROOM blocks before the walk's headroom would meet the belly. */
    private static final int SLOT_ROOM = 2;
    /** The longest walk looked for. */
    private static final int MAX_RUN = 200;
    /**
     * An anchor's top as designed stands TOP_SPARE under the shallowest top and no deeper than TOP_DEEPEST: its rock
     * comes out a block or two over where it is designed.
     */
    private static final int TOP_SPARE = 2;
    private static final int TOP_DEEPEST = 58;
    /** The anchor's lowest block stays this far over the band's floor, for its noise. */
    private static final int BAND_SPARE = 2;
    /**
     * Anchors: radius RADIUS, top TOP_MIN to TOP_MIN + TOP_SPREAD - 1, bottom BOT_MIN to BOT_MIN + 6. The terrain
     * rounds an anchor off between its density corners, so it comes out 16 to 22 across, and its rim's top sinks
     * towards where its top meets its bottom: a low top keeps the rim within reach of the lanterns' light.
     */
    private static final int RADIUS = 11;
    private static final int TOP_MIN = 2;
    private static final int TOP_SPREAD = 2;
    private static final int BOT_MIN = 14;
    /**
     * MIN_LANTERNS to MAX_LANTERNS lanterns per anchor, their posts at least POSTS_APART apart, each standing no more
     * than POST_DROP under the anchor's top; a lantern's light is counted LIGHT_REACH far, to where it fades to 1.
     */
    private static final int MIN_LANTERNS = 2;
    private static final int MAX_LANTERNS = 4;
    private static final int POSTS_APART = 3;
    private static final int POST_DROP = 9;
    private static final int LIGHT_REACH = 14;
    /** Rounds of swapping one lantern's post for another while that lights more. */
    private static final int SWAP_PASSES = 8;
    /** A post keeps this far from a chain's walk where the walk is within POST_UNDER over the anchor's top. */
    private static final int POST_CLEAR = 3;
    private static final int POST_UNDER = 8;
    /** The plate's middle stands PLATE_BACK behind the chain's foot. */
    private static final int PLATE_BACK = 3;
    /** An anchor's rock is looked for from this far over its designed top block down (under the belly's reach). */
    private static final int ANCHOR_RISE = 4;
    private static final int CELL_BOTTOM = -64;
    private static final int CELL_H = 4;
    private static final int CELL_V = 8;

    /** The results. */
    final int belly;
    final int planned;
    int fit;
    ChainedIsland.Anchor[] anchors = new ChainedIsland.Anchor[0];
    ChainedIsland.Chain[] chains = new ChainedIsland.Chain[0];
    int[][] boxes = new int[0][];
    int[] plate = new int[0];
    int[] fixtures = new int[0];
    int[] lanterns = new int[0];
    int[] cache = new int[0];

    private final IslandLayout l;
    private final int altitude;
    private final int cx;
    private final int cz;
    private final OutlineGrid grid;
    private final double[] laid;
    private final int[] tops;
    private final int[] bots;
    private final int[] phases;
    /** Per column: the thin top and smoothHoriz, as the terrain works them out. */
    private final HashMap<Long, double[]> columns = new HashMap<>();
    /** The anchors kept, which the posts were placed over; empty where none were. */
    private List<Placed> keptAnchors = List.of();
    /** The terrain model over the kept anchors, made when {@link #fittedSolid} is first asked. */
    private Terrain fitted;

    /** One anchor and its chain as tried. */
    private static final class Placed {
        final int index;
        final double ax;
        final double az;
        final double heading;
        final double x;
        final double z;
        final int r;
        final int topDy;
        final int shallowest;
        final ChainedIsland.Chain chain;
        /**
         * Each column the chain's blocks stand in, packed, with their lowest and highest y: one run in every column.
         */
        final HashMap<Long, int[]> columns = new HashMap<>();
        final int[] box = {Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MIN_VALUE,
                Integer.MIN_VALUE, Integer.MIN_VALUE};

        Placed(int index, double ax, double az, double heading, double x, double z, int r, int topDy, int shallowest,
                ChainedIsland.Chain chain) {
            this.index = index;
            this.ax = ax;
            this.az = az;
            this.heading = heading;
            this.x = x;
            this.z = z;
            this.r = r;
            this.topDy = topDy;
            this.shallowest = shallowest;
            this.chain = chain;
            ChainedIsland.Chain c = chain;
            for (int k = 0; k <= c.kExit + ChainedIsland.BOLT_LONG; k++) {
                int v = c.v(Math.min(k, c.kExit));
                int ky = c.y(Math.min(k, c.kExit));
                for (int n = v - 1; n <= v + 1; n++) {
                    int[] col = c.column(k, n);
                    for (int y = ky - 1 - ChainedIsland.CARRY; y <= ky + ChainedIsland.HEADROOM + 1; y++) {
                        if (ChainedIsland.linkAt(c, col[0], y, col[1]) == null) {
                            continue;
                        }
                        int[] run = columns.computeIfAbsent(
                                com.skylore.islands.worldgen.IslandLayout.packedXZ(col[0], col[1]),
                                q -> new int[] {Integer.MAX_VALUE, Integer.MIN_VALUE});
                        run[0] = Math.min(run[0], y);
                        run[1] = Math.max(run[1], y);
                        box[0] = Math.min(box[0], col[0]);
                        box[1] = Math.min(box[1], y);
                        box[2] = Math.min(box[2], col[1]);
                        box[3] = Math.max(box[3], col[0]);
                        box[4] = Math.max(box[4], y);
                        box[5] = Math.max(box[5], col[1]);
                    }
                }
            }
        }
    }

    ChainedBuild(IslandLayout l) {
        this.l = l;
        altitude = l.altitude;
        long[] c = com.skylore.islands.worldgen.IslandLayout.unwarp(l.centerX, l.centerZ);
        cx = (int) c[0];
        cz = (int) c[1];
        belly = ChainedIsland.bellyDepth(l);
        laid = ChainedIsland.planned(l);
        planned = laid.length / ChainedIsland.ANCHOR_STRIDE;
        grid = new OutlineGrid.Trace(l, cx, cz, OutlineGrid.others(l)).grid();
        long h = l.cellHash ^ 0x2F6A9C1E83D5B047L;
        h *= 0xC2B2AE3D27D4EB4FL;
        h ^= h >>> 29;
        h *= 0xFF51AFD7ED558CCDL;
        h ^= h >>> 33;
        tops = new int[planned];
        bots = new int[planned];
        phases = new int[planned];
        for (int i = 0; i < planned; i++) {
            tops[i] = TOP_MIN + (int) Math.floorMod(h >>> (12 + 4 * i), (long) TOP_SPREAD);
            bots[i] = BOT_MIN + (int) Math.floorMod(h >>> (24 + 4 * i), 7L);
            phases[i] = (int) Math.floorMod(h >>> (36 + 4 * i), 6L);
        }
        List<Placed> placed = fitAnchors();
        if (placed.size() < 2) {
            fit = ChainedIsland.FIT_NONE;
            return;
        }
        finish(placed);
    }

    // ---- the fit ---------------------------------------------------------------------------------------------

    private List<Placed> fitAnchors() {
        Placed[] first = trySet(0.0);
        if (count(first) == planned) {
            fit = ChainedIsland.FIT_PLANNED;
            return list(first);
        }
        for (int t = 1; t <= TURNS; t++) {
            double turn = (t + 1) / 2 * TURN * (t % 2 == 1 ? 1.0 : -1.0);
            Placed[] set = trySet(turn);
            if (count(set) == planned) {
                fit = ChainedIsland.FIT_TURNED;
                return list(set);
            }
        }
        fit = ChainedIsland.FIT_PLANNED;
        List<Placed> accepted = list(first);
        for (int i = 0; i < planned; i++) {
            if (first[i] != null) {
                continue;
            }
            double ax = laid[i * ChainedIsland.ANCHOR_STRIDE];
            double az = laid[i * ChainedIsland.ANCHOR_STRIDE + 1];
            double reach = Math.hypot(ax, az);
            for (double r = reach - PULL; r >= PULL_TO - 1e-9; r -= PULL) {
                Placed p = place(i, ax * r / reach, az * r / reach, heading(i, 0.0), false);
                if (p != null && compatible(p, accepted)) {
                    accepted.add(p);
                    first[i] = p;
                    fit = Math.max(fit, ChainedIsland.FIT_PULLED);
                    break;
                }
            }
        }
        for (int i = 0; i < planned; i++) {
            if (first[i] != null) {
                continue;
            }
            double ax = laid[i * ChainedIsland.ANCHOR_STRIDE];
            double az = laid[i * ChainedIsland.ANCHOR_STRIDE + 1];
            double reach = Math.hypot(ax, az);
            for (double r = reach; r >= PULL_TO - 1e-9; r -= PULL) {
                Placed p = place(i, ax * r / reach, az * r / reach, heading(i, 0.0), true);
                if (p != null && compatible(p, accepted)) {
                    accepted.add(p);
                    first[i] = p;
                    fit = Math.max(fit, ChainedIsland.FIT_SHALLOWER);
                    break;
                }
            }
        }
        if (count(first) < planned) {
            fit = ChainedIsland.FIT_DROPPED;
        }
        return list(first);
    }

    /** Every anchor laid out turned by {@code turn}, each kept only where it stands with those before it. */
    private Placed[] trySet(double turn) {
        Placed[] out = new Placed[planned];
        List<Placed> so = new ArrayList<>();
        double cos = Math.cos(turn);
        double sin = Math.sin(turn);
        for (int i = 0; i < planned; i++) {
            double ax = laid[i * ChainedIsland.ANCHOR_STRIDE];
            double az = laid[i * ChainedIsland.ANCHOR_STRIDE + 1];
            Placed p = place(i, ax * cos - az * sin, ax * sin + az * cos, heading(i, turn), false);
            if (p != null && compatible(p, so)) {
                out[i] = p;
                so.add(p);
            }
        }
        return out;
    }

    private double heading(int i, double turn) {
        double h = laid[i * ChainedIsland.ANCHOR_STRIDE + 2] + turn;
        return Math.atan2(Math.sin(h), Math.cos(h));
    }

    private static int count(Placed[] set) {
        int n = 0;
        for (Placed p : set) {
            n += p != null ? 1 : 0;
        }
        return n;
    }

    private static List<Placed> list(Placed[] set) {
        List<Placed> out = new ArrayList<>();
        for (Placed p : set) {
            if (p != null) {
                out.add(p);
            }
        }
        return out;
    }

    /**
     * Anchor {@code i} centred (ax, az) blocks from the centre column with its chain heading {@code heading}, with the
     * deepest top that stands with its chain out EXIT_DEEP in, else the deepest with it out EXIT_GOOD in; or with its
     * shallowest top and its chain out EXIT_GOOD in when {@code shallowest}; null when it does not stand.
     */
    private Placed place(int i, double ax, double az, double heading, boolean shallowest) {
        double x = cx + ax;
        double z = cz + az;
        int r = RADIUS;
        double low = 0.0;
        int reach = r + ANCHOR_MARGIN;
        for (int bx = (int) Math.floor(x) - reach; bx <= (int) Math.ceil(x) + reach; bx++) {
            for (int bz = (int) Math.floor(z) - reach; bz <= (int) Math.ceil(z) + reach; bz++) {
                double d = Math.hypot(bx - x, bz - z);
                if (d > reach) {
                    continue;
                }
                if (grid.inDist(bx, bz) < ANCHOR_IN) {
                    return null;
                }
                if (d <= r) {
                    low = Math.max(low, ChainedIsland.bellyLow(info(bx, bz)[2], info(bx, bz)[1]));
                }
            }
        }
        int shallow = Math.min(-ChainedIsland.SHALLOWEST_ANCHOR_TOP - TOP_SPARE, -(int) Math.ceil(low) - BELLY_AIR);
        int deep = Math.max(-TOP_DEEPEST, Math.max(-ChainedIsland.ANCHOR_DEEPEST, ChainedIsland.FLOOR_Y - altitude)
                + tops[i] + bots[i] + 1 + BAND_SPARE);
        if (deep > shallow) {
            return null;
        }
        Line line = new Line(x, z, heading);
        if (shallowest) {
            return placeAt(i, ax, az, heading, shallow, shallow, EXIT_GOOD, altitude + shallow - 1, line);
        }
        // The deepest top whose chain comes out EXIT_DEEP in, else the deepest whose chain comes out EXIT_GOOD in.
        for (double exitIn : new double[] {EXIT_DEEP, EXIT_GOOD}) {
            for (int topDy = deep; topDy <= shallow; topDy++) {
                Placed p = placeAt(i, ax, az, heading, topDy, shallow, exitIn, altitude + topDy - 1, line);
                if (p != null) {
                    return p;
                }
            }
        }
        return null;
    }

    /**
     * Anchor {@code i} with its top at {@code topDy} and its foot tread at {@code y0}, when its chain comes out at
     * least {@code exitIn} in from the edge with every column of it on the body; else null.
     */
    private Placed placeAt(int i, double ax, double az, double heading, int topDy, int shallow, double exitIn, int y0) {
        return placeAt(i, ax, az, heading, topDy, shallow, exitIn, y0, new Line(cx + ax, cz + az, heading));
    }

    /** {@link #placeAt} along {@code line}, the chain's line already worked out. */
    private Placed placeAt(int i, double ax, double az, double heading, int topDy, int shallow, double exitIn, int y0,
            Line line) {
        double x = cx + ax;
        double z = cz + az;
        ChainedIsland.Chain c = line.chain(y0, phases[i]);
        if (c == null) {
            return null;
        }
        int[] exit = c.column(c.kExit, c.v(c.kExit));
        if (grid.inDist(exit[0], exit[1]) < exitIn || !onBody(c)) {
            return null;
        }
        return new Placed(i, ax, az, heading, x, z, RADIUS, topDy, shallow, c);
    }

    /**
     * A chain's line seen from above, from the column under (x, z), heading {@code heading}, with what decides its slot
     * and its last tread worked out once per tread and kept, whatever the foot's height: the belly's lowest reach over
     * the walk and the ground beside the bolt.
     */
    private final class Line {
        private final boolean alongX;
        private final int sign;
        private final int fm;
        private final int fn;
        private final double slope;
        private final ChainedIsland.Chain probe;
        private final double[] low = new double[MAX_RUN + 1];
        private final double[] bolt = new double[MAX_RUN + 1];

        Line(double x, double z, double heading) {
            double cos = Math.cos(heading);
            double sin = Math.sin(heading);
            alongX = Math.abs(cos) >= Math.abs(sin);
            sign = (alongX ? cos : sin) >= 0.0 ? 1 : -1;
            slope = alongX ? sin / Math.abs(cos) : cos / Math.abs(sin);
            int fx = (int) Math.round(x);
            int fz = (int) Math.round(z);
            fm = alongX ? fx : fz;
            fn = alongX ? fz : fx;
            probe = new ChainedIsland.Chain(alongX, sign, fm, fn, slope, 0, 0, 0, 0);
            java.util.Arrays.fill(low, Double.NaN);
            java.util.Arrays.fill(bolt, Double.NaN);
        }

        /** The belly's lowest reach over the walk's width and two columns either side at tread k. */
        private double low(int k) {
            if (Double.isNaN(low[k])) {
                int v = probe.v(k);
                double most = 0.0;
                for (int n = v - 2; n <= v + 2; n++) {
                    int[] col = probe.column(k, n);
                    most = Math.max(most, ChainedIsland.bellyLow(info(col[0], col[1])[2], info(col[0], col[1])[1]));
                }
                low[k] = most;
            }
            return low[k];
        }

        private double bolt(int k) {
            if (Double.isNaN(bolt[k])) {
                bolt[k] = Math.floor(boltGround(probe, k));
            }
            return bolt[k];
        }

        /**
         * The chain with its foot tread at {@code y0}: its slot opens at the first tread whose headroom comes within
         * SLOT_ROOM of the belly's lowest reach, and its last tread is the first in the slot standing within EXIT_SINK
         * of the ground beside its bolt ({@link #boltGround}). Null when it never comes out.
         */
        ChainedIsland.Chain chain(int y0, int phase) {
            int kSlot = -1;
            for (int k = 1; k <= MAX_RUN; k++) {
                int yk = y0 + k;
                if (kSlot < 0) {
                    if (yk + ChainedIsland.HEADROOM + SLOT_ROOM < altitude - low(k)) {
                        continue;
                    }
                    kSlot = k;
                }
                if (yk >= altitude + bolt(k) - EXIT_SINK) {
                    return new ChainedIsland.Chain(alongX, sign, fm, fn, slope, y0, kSlot, k, phase);
                }
            }
            return null;
        }
    }

    /**
     * The ground's top thickness beside the bolt chain {@code c} would have past tread k, as designed: the mean over
     * the columns two across from its plate, either side.
     */
    private double boltGround(ChainedIsland.Chain c, int k) {
        double sum = 0.0;
        for (int j = 1; j <= ChainedIsland.BOLT_LONG; j++) {
            for (int side = -1; side <= 1; side += 2) {
                int[] col = c.column(k + j, c.v(k) + 2 * side);
                sum += groundAt(col[0], col[1]);
            }
        }
        return sum / (2 * ChainedIsland.BOLT_LONG);
    }

    /**
     * True when every column of chain {@code c}'s walk, lights and bolt, and its slot's whole width, is on the body.
     */
    private boolean onBody(ChainedIsland.Chain c) {
        for (int k = 0; k <= c.kExit + ChainedIsland.BOLT_LONG; k++) {
            int v = c.v(Math.min(k, c.kExit));
            int out = k <= c.kExit ? ChainedIsland.LIGHT_OUT : 1;
            for (int n = v - out; n <= v + out; n++) {
                int[] col = c.column(k, n);
                if (grid.inDist(col[0], col[1]) < CHAIN_IN) {
                    return false;
                }
            }
        }
        int wide = (int) Math.ceil(ChainedIsland.SLOT_HALF / c.perp) + 1;
        for (int k = c.kSlot; k <= c.kExit; k++) {
            int v = c.v(k);
            for (int n = v - wide; n <= v + wide; n++) {
                int[] col = c.column(k, n);
                if (Math.abs(c.across(col[0], col[1])) <= ChainedIsland.SLOT_HALF
                        && grid.inDist(col[0], col[1]) < SLOT_IN) {
                    return false;
                }
            }
        }
        return true;
    }

    /** True when {@code p} keeps clear of every one of {@code others} and they of it. */
    private boolean compatible(Placed p, List<Placed> others) {
        for (Placed o : others) {
            if (o.index == p.index) {
                continue;
            }
            if (Math.hypot(p.x - o.x, p.z - o.z) < p.r + o.r + ANCHORS_APART) {
                return false;
            }
            double turn = Math.IEEEremainder(Math.atan2(p.az, p.ax) - Math.atan2(o.az, o.ax), 2.0 * Math.PI);
            if (Math.abs(turn) < HEADINGS_APART || !apart(p, o) || !apart(o, p)) {
                return false;
            }
        }
        return true;
    }

    /**
     * True when no block of {@code a}'s chain comes within CHAINS_APART of {@code b}'s, no block of {@code b}'s stands
     * over one of {@code a}'s treads in its slot, and {@code a}'s chain passes over {@code b}'s anchor with room to
     * walk.
     */
    private boolean apart(Placed a, Placed b) {
        int g = CHAINS_APART - 1;
        boolean near = a.box[0] - g <= b.box[3] && a.box[3] + g >= b.box[0] && a.box[1] - g <= b.box[4]
                && a.box[4] + g >= b.box[1] && a.box[2] - g <= b.box[5] && a.box[5] + g >= b.box[2];
        if (near) {
            for (java.util.Map.Entry<Long, int[]> e : a.columns.entrySet()) {
                int x = (int) (e.getKey() >> 32);
                int z = (int) (long) e.getKey();
                int[] run = e.getValue();
                if (x < b.box[0] - g || x > b.box[3] + g || z < b.box[2] - g || z > b.box[5] + g) {
                    continue;
                }
                for (int dx = -g; dx <= g; dx++) {
                    for (int dz = -g; dz <= g; dz++) {
                        int[] o = b.columns.get(com.skylore.islands.worldgen.IslandLayout.packedXZ(x + dx, z + dz));
                        if (o != null && run[0] - g <= o[1] && o[0] <= run[1] + g) {
                            return false;
                        }
                    }
                }
            }
        }
        ChainedIsland.Chain c = a.chain;
        for (int k = c.kSlot; k <= c.kExit; k++) {
            int v = c.v(k);
            for (int n = v - 1; n <= v + 1; n++) {
                int[] col = c.column(k, n);
                int[] over = b.columns.get(com.skylore.islands.worldgen.IslandLayout.packedXZ(col[0], col[1]));
                if (over != null && over[1] > c.y(k)) {
                    return false;
                }
            }
        }
        int floor = altitude + b.topDy + ChainedIsland.HEADROOM + 2;
        double reach = b.r + ANCHOR_MARGIN;
        for (java.util.Map.Entry<Long, int[]> e : a.columns.entrySet()) {
            if (e.getValue()[0] <= floor
                    && Math.hypot((int) (e.getKey() >> 32) - b.x, (int) (long) e.getKey() - b.z) <= reach) {
                return false;
            }
        }
        return true;
    }

    // ---- the terrain as designed -------------------------------------------------------------------------------

    /** The thin top, smoothHoriz and belly at column (x, z), as the terrain works them out. */
    private double[] info(int x, int z) {
        long key = com.skylore.islands.worldgen.IslandLayout.packedXZ(x, z);
        double[] v = columns.get(key);
        if (v == null) {
            double n = OutlineGrid.normAt(l, x, z);
            double smooth = n >= 1.0 ? 0.0 : Math.cos(n * (Math.PI / 2.0));
            double top = n >= 1.0 ? 0.0 : ChainedIsland.thinTop(l, smooth, IslandVolume.surfaceNoise2D(x, z),
                    IslandSurface.topSurfaceNoise(x, z), x, z);
            v = new double[] {top, smooth, ChainedIsland.belly(l, belly, smooth, IslandVolume.surfaceNoise2D(x, z))};
            columns.put(key, v);
        }
        return v;
    }

    /** The ground's top thickness at column (x, z) as the terrain lays it: the top at the corners round it, between. */
    private double groundAt(int x, int z) {
        int x0 = Math.floorDiv(x, CELL_H) * CELL_H;
        int z0 = Math.floorDiv(z, CELL_H) * CELL_H;
        double tx = (x - x0) / (double) CELL_H;
        double tz = (z - z0) / (double) CELL_H;
        double t00 = info(x0, z0)[0];
        double t01 = info(x0, z0 + CELL_H)[0];
        double near = t00 + tx * (info(x0 + CELL_H, z0)[0] - t00);
        double far = t01 + tx * (info(x0 + CELL_H, z0 + CELL_H)[0] - t01);
        return near + tz * (far - near);
    }

    // ---- the anchors' tops, the walk's foot, the fixtures ------------------------------------------------------

    private void finish(List<Placed> placed) {
        // Each anchor's top this much under the last one's, where the earlier one may be raised and still stand.
        for (int i = placed.size() - 1; i >= 1; i--) {
            Placed a = placed.get(i - 1);
            Placed b = placed.get(i);
            int want = Math.min(a.shallowest, b.topDy + STAGGER);
            if (a.topDy < want) {
                Placed raised = placeAt(a.index, a.ax, a.az, a.heading, want, a.shallowest, EXIT_GOOD,
                        altitude + want - 1);
                if (raised != null && compatible(raised, placed)) {
                    placed.set(i - 1, raised);
                }
            }
        }
        // The foot as the terrain lays each anchor's top: every tread over the anchor stands at or over the rock in
        // its columns.
        Terrain t = new Terrain(placed);
        List<Placed> kept = new ArrayList<>();
        List<Integer> topYs = new ArrayList<>();
        for (Placed p : placed) {
            ChainedIsland.Chain c = p.chain;
            int ax = (int) Math.round(p.x);
            int az = (int) Math.round(p.z);
            int design = altitude + p.topDy - 1;
            int top = t.top(ax, az, design + ANCHOR_RISE, design - 8);
            if (top == Integer.MIN_VALUE) {
                continue;
            }
            int y0 = top;
            for (int k = 0; k <= p.r + 1; k++) {
                int v = c.v(k);
                for (int n = v - 1; n <= v + 1; n++) {
                    int[] col = c.column(k, n);
                    int rock = t.top(col[0], col[1], design + ANCHOR_RISE, design - 8);
                    if (rock != Integer.MIN_VALUE) {
                        y0 = Math.max(y0, rock - k);
                    }
                }
            }
            Placed exact = y0 == c.y0 ? p
                    : placeAt(p.index, p.ax, p.az, p.heading, p.topDy, p.shallowest, EXIT_GOOD, y0);
            if (exact == null || !compatible(exact, kept)) {
                continue;
            }
            kept.add(exact);
            topYs.add(top);
        }
        if (kept.size() < 2) {
            fit = ChainedIsland.FIT_NONE;
            return;
        }
        if (kept.size() < placed.size()) {
            fit = ChainedIsland.FIT_DROPPED;
        }
        anchors = new ChainedIsland.Anchor[kept.size()];
        chains = new ChainedIsland.Chain[kept.size()];
        for (int i = 0; i < kept.size(); i++) {
            Placed p = kept.get(i);
            anchors[i] = new ChainedIsland.Anchor(p.x, p.z, p.r, tops[p.index], bots[p.index], p.topDy, topYs.get(i),
                    altitude);
            chains[i] = p.chain;
        }
        // The lantern posts are chosen over the anchors kept: a left-out anchor's rock is no longer there.
        keptAnchors = kept;
        fixtures(new Terrain(kept), kept);
        boxes = new int[chains.length][];
        for (int i = 0; i < chains.length; i++) {
            boxes[i] = box(chains[i]);
        }
    }

    /** The plate and cache on the lowest anchor, behind its chain's foot; then 2 to 4 lantern posts on every anchor. */
    private void fixtures(Terrain t, List<Placed> kept) {
        int lowest = 0;
        for (int i = 1; i < anchors.length; i++) {
            if (anchors[i].topY < anchors[lowest].topY) {
                lowest = i;
            }
        }
        ChainedIsland.Anchor a = anchors[lowest];
        double back = kept.get(lowest).heading + Math.PI;
        int px = (int) Math.round(a.x + PLATE_BACK * Math.cos(back));
        int pz = (int) Math.round(a.z + PLATE_BACK * Math.sin(back));
        int py = Integer.MIN_VALUE;
        for (int dx = -2; dx <= 2; dx++) {
            for (int dz = -2; dz <= 2; dz++) {
                py = Math.max(py, t.top(px + dx, pz + dz, a.topY + 4, a.topY - 8));
            }
        }
        if (py == Integer.MIN_VALUE) {
            py = a.topY;
        }
        plate = new int[] {px, py, pz};
        cache = new int[] {px, py, pz};
        int[] box = {px - 2, py - ChainedIsland.CARRY, pz - 2, px + 2, py, pz + 2};
        List<Integer> sites = new ArrayList<>();
        for (int i = 0; i < anchors.length; i++) {
            for (int[] site : posts(t, kept, i, i == lowest ? plate : null)) {
                sites.add(site[0]);
                sites.add(site[1]);
                sites.add(site[2]);
                box[0] = Math.min(box[0], site[0]);
                box[1] = Math.min(box[1], site[1] - ChainedIsland.POST_TALL - ChainedIsland.CARRY);
                box[2] = Math.min(box[2], site[2]);
                box[3] = Math.max(box[3], site[0]);
                box[4] = Math.max(box[4], site[1] - 1);
                box[5] = Math.max(box[5], site[2]);
            }
        }
        lanterns = new int[sites.size()];
        for (int i = 0; i < lanterns.length; i++) {
            lanterns[i] = sites.get(i);
        }
        fixtures = box;
    }

    /**
     * The lanterns on anchor {@code i}, {x, y, z} each, MIN_LANTERNS to MAX_LANTERNS of them: each on a post standing
     * on the anchor's rock, its rim's included, picked one at a time where its light reaches the most open blocks over
     * the anchor's rock not yet reached, until every one is, then swapped one for another while that reaches more.
     * Where the lanterns alone leave some dark, a choice counting the walk's lights over the anchor is tried too, and
     * the one leaving fewer dark kept. Light spreads through open blocks only (the chains and the plate are solid), to
     * LIGHT_REACH blocks from its source.
     */
    private List<int[]> posts(Terrain t, List<Placed> kept, int i, int[] plate) {
        ChainedIsland.Anchor a = anchors[i];
        int reach = a.r + ANCHOR_MARGIN + 2;
        int x0 = (int) Math.floor(a.x) - reach - 2;
        int z0 = (int) Math.floor(a.z) - reach - 2;
        int y0 = a.topY - a.top - a.bot - 2;
        int nx = 2 * reach + 6;
        int nz = 2 * reach + 6;
        int ny = a.topY + LIGHT_REACH - y0;
        boolean[] rock = t.solidBox(x0, y0, z0, nx, ny, nz);
        // The open blocks over the anchor's rock to light, and the spots a lantern's post may stand on.
        List<int[]> cells = new ArrayList<>();
        List<int[]> spots = new ArrayList<>();
        int from = a.topY + ANCHOR_RISE - y0;
        for (int x = (int) Math.floor(a.x) - reach; x <= (int) Math.ceil(a.x) + reach; x++) {
            for (int z = (int) Math.floor(a.z) - reach; z <= (int) Math.ceil(a.z) + reach; z++) {
                double d = Math.hypot(x - a.x, z - a.z);
                if (d > reach || nearer(x, z, i)) {
                    continue;
                }
                int col = ((x - x0) * nz + z - z0) * ny;
                int top = -1;
                for (int iy = from; iy >= 1; iy--) {
                    if (rock[col + iy]) {
                        top = iy;
                        break;
                    }
                }
                if (top >= 0) {
                    cells.add(new int[] {x, top + 1 + y0, z});
                    if (d <= a.r + 2 && top + y0 >= a.topY - POST_DROP) {
                        spots.add(new int[] {x, top + y0 + ChainedIsland.POST_TALL + 1, z});
                    }
                }
            }
        }
        // A path of light no longer than LIGHT_REACH between two blocks keeps within half that of one of them along
        // each axis, so the box shrinks to that round the blocks, spots and walk lights without changing what is
        // reached.
        List<int[]> sites = new ArrayList<>();
        for (ChainedIsland.Chain c : chains) {
            int[] at = ChainedIsland.lights(c);
            for (int o = 0; o < at.length; o += 3) {
                if (at[o] >= x0 && at[o + 1] >= y0 && at[o + 2] >= z0 && at[o] < x0 + nx && at[o + 1] < y0 + ny
                        && at[o + 2] < z0 + nz) {
                    sites.add(new int[] {at[o], at[o + 1], at[o + 2]});
                }
            }
        }
        int[] lo = {Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MAX_VALUE};
        int[] hi = {Integer.MIN_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE};
        for (List<int[]> set : List.of(cells, spots, sites)) {
            for (int[] c : set) {
                for (int d = 0; d < 3; d++) {
                    lo[d] = Math.min(lo[d], c[d]);
                    hi[d] = Math.max(hi[d], c[d]);
                }
            }
        }
        int half = LIGHT_REACH / 2;
        int bx = Math.max(x0, lo[0] - half);
        int by = Math.max(y0, lo[1] - half);
        int bz = Math.max(z0, lo[2] - half);
        int mx = Math.min(x0 + nx - 1, hi[0] + half);
        int my = Math.min(y0 + ny - 1, hi[1] + half);
        int mz = Math.min(z0 + nz - 1, hi[2] + half);
        Flood flood = new Flood(bx, by, bz, mx - bx + 1, my - by + 1, mz - bz + 1);
        for (int x = bx; x <= mx; x++) {
            for (int z = bz; z <= mz; z++) {
                for (int y = by; y <= my; y++) {
                    if (rock[((x - x0) * nz + z - z0) * ny + y - y0] || plate != null && Math.abs(x - plate[0]) <= 2
                            && Math.abs(z - plate[2]) <= 2 && y <= plate[1] && y >= plate[1] - ChainedIsland.CARRY) {
                        flood.wall(x, y, z);
                    }
                }
            }
        }
        for (Placed c : kept) {
            for (java.util.Map.Entry<Long, int[]> e : c.columns.entrySet()) {
                for (int y = e.getValue()[0]; y <= e.getValue()[1]; y++) {
                    flood.wall((int) (e.getKey() >> 32), y, (int) (long) e.getKey());
                }
            }
        }
        // Blocks already solid (the chains) are not lit; spots whose post would stand in a solid block are not taken.
        List<Integer> open = new ArrayList<>();
        for (int c = 0; c < cells.size(); c++) {
            if (flood.open(cells.get(c))) {
                open.add(c);
            }
        }
        int[] cellAt = new int[open.size()];
        int[][] cellPos = new int[open.size()][];
        for (int c = 0; c < open.size(); c++) {
            cellPos[c] = cells.get(open.get(c));
            cellAt[c] = flood.index(cellPos[c]);
        }
        List<int[]> usable = new ArrayList<>();
        for (int[] sp : spots) {
            if (flood.open(new int[] {sp[0], sp[1] - ChainedIsland.POST_TALL, sp[2]})
                    && flood.open(new int[] {sp[0], sp[1] - 1, sp[2]}) && flood.open(sp)) {
                usable.add(sp);
            }
        }
        Lights lights = new Lights(flood, usable, cellPos, cellAt);
        // The lanterns alone first; where they leave blocks dark, a choice counting the walk's lights too, whichever
        // leaves fewer dark.
        java.util.BitSet walk = new java.util.BitSet(cellAt.length);
        for (int[] site : sites) {
            walk.or(lights.from(site));
        }
        List<int[]> spotsUsed = usable;
        List<Integer> chosen = choose(lights, spotsUsed, cellAt.length, new java.util.BitSet(cellAt.length), a, plate);
        int dark = darkWith(chosen, lights, walk, cellAt.length);
        if (dark > 0) {
            List<Integer> helped = choose(lights, spotsUsed, cellAt.length, walk, a, plate);
            if (darkWith(helped, lights, walk, cellAt.length) < dark) {
                chosen = helped;
            }
        }
        List<int[]> out = new ArrayList<>();
        for (int k : chosen) {
            out.add(spotsUsed.get(k));
        }
        return out;
    }

    /**
     * The spots chosen for the lanterns, where each spot's lantern lights {@code lights[k]} of {@code count} blocks and
     * {@code start} are lit already: the most new blocks lit first, then swapped one for another while that lights
     * more, and at least MIN_LANTERNS.
     */
    private List<Integer> choose(Lights lights, List<int[]> spots, int count, java.util.BitSet start,
            ChainedIsland.Anchor a, int[] plate) {
        List<Integer> chosen = new ArrayList<>();
        java.util.BitSet lit = (java.util.BitSet) start.clone();
        while (chosen.size() < MAX_LANTERNS && lit.cardinality() < count) {
            int best = -1;
            int most = 0;
            for (int k = 0; k < spots.size(); k++) {
                // A spot whose light could not reach more new blocks than the best so far is passed without flooding.
                if (lights.bound(k, lit) <= most || !fits(spots, chosen, -1, k, a, plate)) {
                    continue;
                }
                java.util.BitSet n = (java.util.BitSet) lights.of(k).clone();
                n.andNot(lit);
                if (n.cardinality() > most) {
                    most = n.cardinality();
                    best = k;
                }
            }
            if (best < 0) {
                break;
            }
            chosen.add(best);
            lit.or(lights.of(best));
        }
        for (int pass = 0; pass < SWAP_PASSES && lit.cardinality() < count; pass++) {
            boolean better = false;
            for (int j = 0; j < chosen.size(); j++) {
                java.util.BitSet rest = (java.util.BitSet) start.clone();
                for (int o = 0; o < chosen.size(); o++) {
                    if (o != j) {
                        rest.or(lights.of(chosen.get(o)));
                    }
                }
                for (int k = 0; k < spots.size(); k++) {
                    if (chosen.contains(k) || rest.cardinality() + lights.bound(k, rest) <= lit.cardinality()
                            || !fits(spots, chosen, j, k, a, plate)) {
                        continue;
                    }
                    java.util.BitSet n = (java.util.BitSet) lights.of(k).clone();
                    n.or(rest);
                    if (n.cardinality() > lit.cardinality()) {
                        chosen.set(j, k);
                        lit = n;
                        better = true;
                        rest = (java.util.BitSet) start.clone();
                        for (int o = 0; o < chosen.size(); o++) {
                            if (o != j) {
                                rest.or(lights.of(chosen.get(o)));
                            }
                        }
                    }
                }
            }
            if (!better) {
                break;
            }
        }
        for (int k = 0; k < spots.size() && chosen.size() < MIN_LANTERNS; k++) {
            if (!chosen.contains(k) && fits(spots, chosen, -1, k, a, plate)) {
                chosen.add(k);
            }
        }
        return chosen;
    }

    /** How many of {@code count} blocks stay dark with the lanterns at {@code chosen} and the walk's lights. */
    private static int darkWith(List<Integer> chosen, Lights lights, java.util.BitSet walk, int count) {
        java.util.BitSet lit = (java.util.BitSet) walk.clone();
        for (int k : chosen) {
            lit.or(lights.of(k));
        }
        return count - lit.cardinality();
    }

    /**
     * True when spot {@code k} may take its post with the spots {@code chosen} (but the {@code skip}-th, being swapped
     * out): see {@link #postFree}.
     */
    private boolean fits(List<int[]> spots, List<Integer> chosen, int skip, int k, ChainedIsland.Anchor a,
            int[] plate) {
        List<int[]> others = new ArrayList<>();
        for (int o = 0; o < chosen.size(); o++) {
            if (o != skip) {
                others.add(spots.get(chosen.get(o)));
            }
        }
        int[] sp = spots.get(k);
        return postFree(sp[0], sp[2], a, others, plate);
    }

    /**
     * Light through a box of blocks: a light's level falls by one a block through open blocks, out to LIGHT_REACH. The
     * box is padded with a wall all round, its arrays kept between floods.
     */
    private static final class Flood {
        private final int x0;
        private final int y0;
        private final int z0;
        private final int px;
        private final int py;
        private final int pz;
        private final boolean[] solid;
        private final int[] stamp;
        private final int[] queue;
        private final int[] steps;
        private int run;

        Flood(int x0, int y0, int z0, int nx, int ny, int nz) {
            this.x0 = x0 - 1;
            this.y0 = y0 - 1;
            this.z0 = z0 - 1;
            px = nx + 2;
            py = ny + 2;
            pz = nz + 2;
            solid = new boolean[px * pz * py];
            stamp = new int[solid.length];
            queue = new int[solid.length];
            steps = new int[] {1, -1, py, -py, py * pz, -py * pz};
            for (int i = 0; i < px; i++) {
                for (int k = 0; k < pz; k++) {
                    for (int j = 0; j < py; j++) {
                        if (i == 0 || k == 0 || j == 0 || i == px - 1 || k == pz - 1 || j == py - 1) {
                            solid[(i * pz + k) * py + j] = true;
                        }
                    }
                }
            }
        }

        /** The padded index of block {@code b}, or -1 outside the box. */
        int index(int[] b) {
            int i = b[0] - x0;
            int j = b[1] - y0;
            int k = b[2] - z0;
            if (i < 1 || j < 1 || k < 1 || i >= px - 1 || j >= py - 1 || k >= pz - 1) {
                return -1;
            }
            return (i * pz + k) * py + j;
        }

        void wall(int x, int y, int z) {
            int at = index(new int[] {x, y, z});
            if (at >= 0) {
                solid[at] = true;
            }
        }

        boolean open(int[] b) {
            int at = index(b);
            return at >= 0 && !solid[at];
        }

        /** Floods light out from block {@code b}; {@link #reached} then answers for it. */
        void from(int[] b) {
            run++;
            int at = index(b);
            if (at < 0 || solid[at]) {
                return;
            }
            int head = 0;
            int tail = 0;
            stamp[at] = run;
            queue[tail++] = at;
            for (int level = 0; level < LIGHT_REACH && head < tail; level++) {
                int end = tail;
                while (head < end) {
                    int p = queue[head++];
                    for (int step : steps) {
                        int to = p + step;
                        if (stamp[to] != run && !solid[to]) {
                            stamp[to] = run;
                            queue[tail++] = to;
                        }
                    }
                }
            }
        }

        boolean reached(int at) {
            return at >= 0 && stamp[at] == run;
        }
    }

    /**
     * What the lantern on each usable spot lights of the open blocks over an anchor's rock, flooded only when asked and
     * kept; and a cheap bound on it: the blocks within LIGHT_REACH of the spot along the three axes.
     */
    private static final class Lights {
        private final Flood flood;
        private final List<int[]> spots;
        private final int[][] cells;
        private final int[] cellAt;
        private final java.util.BitSet[] lit;
        private final java.util.BitSet[] near;

        Lights(Flood flood, List<int[]> spots, int[][] cells, int[] cellAt) {
            this.flood = flood;
            this.spots = spots;
            this.cells = cells;
            this.cellAt = cellAt;
            lit = new java.util.BitSet[spots.size()];
            near = new java.util.BitSet[spots.size()];
        }

        /** The blocks lit from block {@code b}. */
        java.util.BitSet from(int[] b) {
            flood.from(b);
            java.util.BitSet out = new java.util.BitSet(cellAt.length);
            for (int c = 0; c < cellAt.length; c++) {
                if (flood.reached(cellAt[c])) {
                    out.set(c);
                }
            }
            return out;
        }

        /** The blocks spot {@code k}'s lantern lights. */
        java.util.BitSet of(int k) {
            if (lit[k] == null) {
                lit[k] = from(spots.get(k));
            }
            return lit[k];
        }

        /** At most how many blocks not in {@code done} spot {@code k}'s lantern can light. */
        int bound(int k, java.util.BitSet done) {
            if (near[k] == null) {
                int[] s = spots.get(k);
                near[k] = new java.util.BitSet(cells.length);
                for (int c = 0; c < cells.length; c++) {
                    int[] b = cells[c];
                    if (Math.abs(s[0] - b[0]) + Math.abs(s[1] - b[1]) + Math.abs(s[2] - b[2]) <= LIGHT_REACH) {
                        near[k].set(c);
                    }
                }
            }
            java.util.BitSet n = (java.util.BitSet) near[k].clone();
            n.andNot(done);
            return n.cardinality();
        }
    }

    /** True when column (x, z) lies nearer another anchor than anchor {@code i}, for their rims' sake. */
    private boolean nearer(int x, int z, int i) {
        double own = Math.hypot(x - anchors[i].x, z - anchors[i].z) - anchors[i].r;
        for (int j = 0; j < anchors.length; j++) {
            if (j != i && Math.hypot(x - anchors[j].x, z - anchors[j].z) - anchors[j].r < own) {
                return true;
            }
        }
        return false;
    }

    /**
     * True when a post at column (x, z) on anchor {@code a} keeps POST_CLEAR from every chain's walk low over the
     * anchor, POSTS_APART from the anchor's other posts and clear of the plate (when given) by two columns.
     */
    private boolean postFree(int x, int z, ChainedIsland.Anchor a, List<int[]> mine, int[] plate) {
        if (plate != null && Math.abs(x - plate[0]) <= 4 && Math.abs(z - plate[2]) <= 4) {
            return false;
        }
        for (int[] o : mine) {
            if (Math.max(Math.abs(x - o[0]), Math.abs(z - o[2])) < POSTS_APART) {
                return false;
            }
        }
        for (ChainedIsland.Chain c : chains) {
            for (int k = 0; k <= c.kExit && c.y(k) <= a.topY + POST_UNDER; k++) {
                int[] col = c.column(k, c.v(k));
                if (Math.max(Math.abs(x - col[0]), Math.abs(z - col[1])) < POST_CLEAR) {
                    return false;
                }
            }
        }
        return true;
    }

    /** Chain {@code c}'s bounds: every block, light and cleared block of its walk and bolt. */
    private static int[] box(ChainedIsland.Chain c) {
        int[] b = {Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE,
                Integer.MIN_VALUE};
        for (int k = 0; k <= c.kExit + ChainedIsland.BOLT_LONG; k++) {
            int at = Math.min(k, c.kExit);
            int out = k <= c.kExit ? ChainedIsland.LIGHT_OUT : 1;
            for (int n = c.v(at) - out; n <= c.v(at) + out; n++) {
                int[] col = c.column(k, n);
                b[0] = Math.min(b[0], col[0]);
                b[2] = Math.min(b[2], col[1]);
                b[3] = Math.max(b[3], col[0]);
                b[5] = Math.max(b[5], col[1]);
            }
        }
        b[1] = c.y0 - 1 - ChainedIsland.CARRY;
        b[4] = c.y(c.kExit) + Math.max(ChainedIsland.HEADROOM, 4);
        return b;
    }

    /**
     * The terrain model the anchors' tops and the lantern posts were fitted against, over the anchors kept, at block
     * (x, y, z): so a test can hold it against the terrain the density corners give.
     */
    boolean fittedSolid(int x, int y, int z) {
        if (fitted == null) {
            fitted = new Terrain(keptAnchors);
        }
        return fitted.solid(x, y, z);
    }

    /**
     * The anchors and the belly over them at block level as the density corners lay them, read while the shape is built
     * (the terrain itself cannot be asked then): each anchor's density as {@link IslandVolume} works a body's satellite
     * out, and under the belly its fade, the higher of them at every corner.
     */
    private final class Terrain {
        private final List<Placed> anchors;
        private final HashMap<Long, Double> seen = new HashMap<>();

        Terrain(List<Placed> anchors) {
            this.anchors = anchors;
        }

        private double corner(int x, int y, int z) {
            long key = BlockPos.asLong(x, y, z);
            Double cached = seen.get(key);
            if (cached != null) {
                return cached;
            }
            double best = -1.0;
            double dy = y - altitude;
            double fade = IslandVolume.FADE_BLOCKS;
            for (Placed p : anchors) {
                double d = Math.hypot(x - p.x, z - p.z);
                if (d >= p.r) {
                    continue;
                }
                IslandVolume.ColumnSat sat = ChainedIsland.anchorSat(p.r, tops[p.index], bots[p.index], p.topDy, d);
                double sdy = dy - sat.yOffset;
                if (sdy < -sat.bot - fade || sdy > sat.top + fade) {
                    continue;
                }
                double noise = FastNoise.noise3D(x * 0.05, y * 0.05, z * 0.05, 521) * 0.10;
                double v;
                if (sdy > sat.top) {
                    v = noise - (sdy - sat.top) * (1.0 / fade);
                } else if (sdy < -sat.bot) {
                    v = noise - (-sdy - sat.bot) * (1.0 / fade);
                } else {
                    double vert = sdy > 0.0 ? 1.0 - sdy / Math.max(1.0, sat.top)
                            : 1.0 - (-sdy) / Math.max(1.0, sat.bot);
                    double inner = sat.smooth * vert + noise;
                    double edge = Math.min(sat.top - sdy, sdy + sat.bot);
                    v = edge < fade ? Math.max(inner, noise + edge * (1.0 / fade)) : inner;
                }
                best = Math.max(best, v);
            }
            double smooth = info(x, z)[1];
            if (smooth > 0.0) {
                double base = info(x, z)[2];
                if (dy >= -base - fade) {
                    double bodyAmp = IslandVolume.BODY_NOISE * ChainedIsland.noiseShare(smooth);
                    double detailAmp = IslandVolume.DETAIL_NOISE * ChainedIsland.noiseShare(smooth);
                    double bodyNoise = FastNoise.noise3D(x * 0.04, y * 0.04, z * 0.04, 501) * bodyAmp;
                    double detail = FastNoise.noise3D(x * 0.06, y * 0.06, z * 0.06, 301) * detailAmp;
                    double bottom = base + detail * smooth;
                    best = Math.max(best, dy >= -bottom ? 1.0 : bodyNoise - (-dy - bottom) * (1.0 / fade));
                }
            }
            seen.put(key, best);
            return best;
        }

        /** True where the interpolated density is positive. */
        boolean solid(int x, int y, int z) {
            int x0 = Math.floorDiv(x, CELL_H) * CELL_H;
            int z0 = Math.floorDiv(z, CELL_H) * CELL_H;
            int y0 = CELL_BOTTOM + Math.floorDiv(y - CELL_BOTTOM, CELL_V) * CELL_V;
            double tx = (x - x0) / (double) CELL_H;
            double ty = (y - y0) / (double) CELL_V;
            double tz = (z - z0) / (double) CELL_H;
            double b = lerp(tz, lerp(tx, corner(x0, y0, z0), corner(x0 + CELL_H, y0, z0)),
                    lerp(tx, corner(x0, y0, z0 + CELL_H), corner(x0 + CELL_H, y0, z0 + CELL_H)));
            double u = lerp(tz, lerp(tx, corner(x0, y0 + CELL_V, z0), corner(x0 + CELL_H, y0 + CELL_V, z0)),
                    lerp(tx, corner(x0, y0 + CELL_V, z0 + CELL_H), corner(x0 + CELL_H, y0 + CELL_V, z0 + CELL_H)));
            return lerp(ty, b, u) > 0.0;
        }

        /**
         * {@link #solid} over the box of nx by ny by nz blocks from (x0, y0, z0), indexed (x * nz + z) * ny + y, its
         * corners read once each.
         */
        boolean[] solidBox(int x0, int y0, int z0, int nx, int ny, int nz) {
            int cx0 = Math.floorDiv(x0, CELL_H) * CELL_H;
            int cz0 = Math.floorDiv(z0, CELL_H) * CELL_H;
            int cy0 = CELL_BOTTOM + Math.floorDiv(y0 - CELL_BOTTOM, CELL_V) * CELL_V;
            int cnx = (x0 + nx - 1 - cx0) / CELL_H + 2;
            int cnz = (z0 + nz - 1 - cz0) / CELL_H + 2;
            int cny = (y0 + ny - 1 - cy0) / CELL_V + 2;
            double[] c = new double[cnx * cnz * cny];
            for (int i = 0; i < cnx; i++) {
                for (int k = 0; k < cnz; k++) {
                    for (int j = 0; j < cny; j++) {
                        c[(i * cnz + k) * cny + j] = corner(cx0 + i * CELL_H, cy0 + j * CELL_V, cz0 + k * CELL_H);
                    }
                }
            }
            boolean[] out = new boolean[nx * ny * nz];
            for (int ix = 0; ix < nx; ix++) {
                int x = x0 + ix;
                int xb = Math.floorDiv(x, CELL_H) * CELL_H;
                int i = (xb - cx0) / CELL_H;
                double tx = (x - xb) / (double) CELL_H;
                for (int iz = 0; iz < nz; iz++) {
                    int z = z0 + iz;
                    int zb = Math.floorDiv(z, CELL_H) * CELL_H;
                    int k = (zb - cz0) / CELL_H;
                    double tz = (z - zb) / (double) CELL_H;
                    for (int iy = 0; iy < ny; iy++) {
                        int y = y0 + iy;
                        int yb = CELL_BOTTOM + Math.floorDiv(y - CELL_BOTTOM, CELL_V) * CELL_V;
                        int j = (yb - cy0) / CELL_V;
                        double ty = (y - yb) / (double) CELL_V;
                        int a = (i * cnz + k) * cny + j;
                        int bx = ((i + 1) * cnz + k) * cny + j;
                        int cz = (i * cnz + k + 1) * cny + j;
                        int d = ((i + 1) * cnz + k + 1) * cny + j;
                        double lower = lerp(tz, lerp(tx, c[a], c[bx]), lerp(tx, c[cz], c[d]));
                        double upper = lerp(tz, lerp(tx, c[a + 1], c[bx + 1]), lerp(tx, c[cz + 1], c[d + 1]));
                        out[(ix * nz + iz) * ny + iy] = lerp(ty, lower, upper) > 0.0;
                    }
                }
            }
            return out;
        }

        /** The highest solid y of column (x, z) from {@code from} down to {@code to}, or Integer.MIN_VALUE. */
        int top(int x, int z, int from, int to) {
            for (int y = from; y >= to; y--) {
                if (solid(x, y, z)) {
                    return y;
                }
            }
            return Integer.MIN_VALUE;
        }

        private static double lerp(double t, double a, double b) {
            return a + t * (b - a);
        }
    }
}
