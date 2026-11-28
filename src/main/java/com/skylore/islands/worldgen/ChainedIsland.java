package com.skylore.islands.worldgen;

import com.skylore.islands.worldgen.density.CellularIslandDensityFunction.IslandLayout;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Chained islands: a thin island tethered to anchor rocks that hang under it, inside its own outline. A chain climbs
 * from each anchor at 45 degrees and comes out on the surface.
 *
 * <p>The body is a thin slab: its top {@link #SURFACE_SHARE} of the plain top, its belly no deeper than 22 to 30, its
 * rim the ordinary rim. Each anchor is a boulder hung as one more body on its columns ({@link #shapeColumn}). Each
 * chain is a stair of whole blocks rising one block per column along the axis it runs most along, from its anchor's top
 * up through a slot cut in the slab, open to the sky, to a ring bolted on the surface. The anchors and chains are
 * fitted to the island in blocks once ({@link Shape}, worked out by {@link ChainedBuild}); decoration places {@link
 * #chainBlock} over each {@link #chainBox}, the plate and posts ({@link #fixtureBlock}), the lanterns, the walk's
 * lights and the cache.
 *
 * <p>Everything here is a pure function of the layout.
 */
public final class ChainedIsland {
    /** The deepest an anchor's lowest block hangs under the altitude. */
    public static final int ANCHOR_DEEPEST = 82;
    /** The anchors' lowest blocks stay at or over this Y, a few blocks over the world's floor. */
    static final int FLOOR_Y = -60;
    /** Islands this wide or wider hold 3 anchors, smaller ones 2. */
    private static final int THREE_ANCHOR_RADIUS = 70;
    /**
     * Each anchor's centre lies ANCHOR_OUT_MIN to ANCHOR_OUT_MIN + ANCHOR_OUT_SPREAD blocks from the island's centre.
     */
    private static final double ANCHOR_OUT_MIN = 18.0;
    private static final double ANCHOR_OUT_SPREAD = 4.0;
    /** Each anchor's heading strays this far, either way, from an even spacing round the centre. */
    private static final double ANCHOR_STRAY = Math.toRadians(20.0);
    /** A chain heads toward the island's centre, turned this far aside. */
    private static final double CHAIN_ASIDE = Math.toRadians(25.0);
    /** The shallowest anchor top, under the altitude, that {@link #planned} lays the chains out for. */
    static final int SHALLOWEST_ANCHOR_TOP = 40;
    /** The surface where a chain comes out stands at most this share of an ordinary island's height. */
    static final double SURFACE_SHARE = 0.35;
    /** A chain comes out at least this far inside the outline. */
    static final double EXIT_INSET = 10.0;
    /** The widest anchor's radius, and the points sampled round that circle to check it lies on the island. */
    private static final double ANCHOR_RIM = 11.0;
    private static final int RIM_SAMPLES = 8;
    /** Every point of an anchor's rim lies within this share of the outline's reach at its heading. */
    private static final double RIM_SHARE = 0.85;
    /** Values per anchor in {@link #planned}. */
    public static final int ANCHOR_STRIDE = 5;

    /**
     * How the anchors were fitted: all where {@link #planned} lays them, the whole set turned, some pulled in towards
     * the centre, some with the shallowest top, some left out, or none (fewer than 2 placed: the slab alone).
     */
    static final int FIT_PLANNED = 0;
    static final int FIT_TURNED = 1;
    static final int FIT_PULLED = 2;
    static final int FIT_SHALLOWER = 3;
    static final int FIT_DROPPED = 4;
    static final int FIT_NONE = 5;

    /** The slab's top stands at least this thick, where the plain top does. */
    private static final double RIM_TOP = 3.0;
    /**
     * Share of the body's noise the slab keeps inland, so its belly stays in its band and its slot walls stay clean.
     */
    static final double NOISE_SHARE = 0.5;

    /** The slot is SLOT_HALF blocks either side of the chain's line, square across it. */
    static final double SLOT_HALF = 4.5;
    /** The slot's walls and floor are soft by this many blocks per unit of density, as a crack's. */
    private static final double WALL_SOFT = 4.0;
    private static final double FLOOR_SOFT = 4.0;
    /** The slot's cut is lower than the body only this close to its walls. */
    private static final double CARVE_REACH = 4.8;
    /** The slot's floor lies this far under the walk. */
    static final int FLOOR_UNDER = 2;
    /** Under a slot's floor, body thinner than this over the belly is left out, so no sliver of it hangs there. */
    private static final double THIN_SLAB = 8.0;

    /** Open blocks kept over the walk. */
    public static final int HEADROOM = 3;
    /**
     * The chain's links repeat every PERIOD treads: a flat link FLAT_LONG long, then an upright one hanging under it.
     */
    private static final int PERIOD = 6;
    private static final int FLAT_LONG = 5;
    /** The upright link's bottom hangs this far under the walk. */
    private static final int UPRIGHT_DROP = 2;
    /** The chain's foot, the plate and the posts are carried this far down, into open blocks only. */
    static final int CARRY = 4;
    /** The foot is the chain's first FOOT_TREADS treads. */
    private static final int FOOT_TREADS = 2;
    /** The ring bolt: a plate BOLT_LONG long and 3 wide past the last tread, a ring RING_TALL tall standing on it. */
    static final int BOLT_LONG = 3;
    private static final int RING_TALL = 4;
    /** Trees stay off the columns this far round each bolt's plate. */
    private static final int BOLT_CLEAR = 3;
    /** Light level of the walk's lights. */
    public static final int LIGHT_LEVEL = 15;
    /**
     * The walk's lights stand either side of every LIGHT_EVERY-th tread from LIGHT_FIRST up to LIGHT_PAST_SLOT past the
     * slot's first tread, LIGHT_OUT blocks across from the walk and LIGHT_UP over it.
     */
    private static final int LIGHT_EVERY = 5;
    private static final int LIGHT_FIRST = 2;
    private static final int LIGHT_PAST_SLOT = 2;
    static final int LIGHT_OUT = 2;
    private static final int LIGHT_UP = 2;
    /**
     * An anchor's top is level over its inner LEVEL blocks. Its bottom thins towards its rim as smoothHoriz to the
     * BOTTOM_ROUND, so the rim's rock keeps near the top and the lanterns' light reaches over it.
     */
    static final int LEVEL = 5;
    private static final double BOTTOM_ROUND = 2.2;
    /** Carvers stay out of an anchor's columns from CARVER_PAD over its top to CARVER_PAD under its lowest block. */
    private static final int CARVER_PAD = 4;
    private static final int CARVER_REACH = 4;
    private static final int CARVER_DROP = 8;
    private static final int CARVER_RISE = 2;

    private static final BlockState LINK = Blocks.BLACKSTONE.defaultBlockState();
    private static final BlockState UPRIGHT = Blocks.DEEPSLATE.defaultBlockState();
    private static final BlockState PLATE = Blocks.DEEPSLATE.defaultBlockState();
    private static final BlockState PIN = Blocks.CHAIN.defaultBlockState();
    private static final BlockState POST = Blocks.COBBLED_DEEPSLATE_WALL.defaultBlockState();
    /** The lantern on each post. */
    public static final BlockState LANTERN = Blocks.LANTERN.defaultBlockState();

    private ChainedIsland() {
    }

    // ---- picking ---------------------------------------------------------------------------------------------

    /**
     * Each anchor and its chain, laid out for the shallowest anchor top (40 under the altitude) and the highest surface
     * where the chain comes out ({@link #SURFACE_SHARE} of an ordinary island's height): {@link #ANCHOR_STRIDE} values
     * per anchor, in warped blocks from the island's centre: the anchor's centre (x, z), its chain's heading (radians,
     * measured as {@code atan2(dz, dx)} but not wrapped), and the point (x, z) where the chain comes out on the
     * surface. 2 anchors, 3 from radius 70, spaced evenly round the centre from a heading by hash, each straying up to
     * 20 degrees and lying 18 to 22 blocks out. Each chain heads toward the centre turned 25 degrees aside and rises
     * one block per block of run.
     */
    public static double[] planned(IslandLayout l) {
        long h = l.cellHash ^ 0x7C3E1A9F25B6D84DL;
        h *= 0xC2B2AE3D27D4EB4FL;
        h ^= h >>> 33;
        int anchors = l.baseRadius >= THREE_ANCHOR_RADIUS ? 3 : 2;
        double first = ((h >>> 40) & 255) * (Math.PI * 2.0 / 256.0);
        double run = SHALLOWEST_ANCHOR_TOP + SURFACE_SHARE * IslandSurface.plainIslandHeight(l);
        double[] out = new double[anchors * ANCHOR_STRIDE];
        for (int i = 0; i < anchors; i++) {
            double stray = (((h >>> (8 * i)) & 255) / 255.0 * 2.0 - 1.0) * ANCHOR_STRAY;
            double reach = ANCHOR_OUT_MIN + ((h >>> (24 + 4 * i)) & 15) / 15.0 * ANCHOR_OUT_SPREAD;
            double a = first + i * Math.PI * 2.0 / anchors + stray;
            double ax = reach * Math.cos(a);
            double az = reach * Math.sin(a);
            double heading = a + Math.PI + CHAIN_ASIDE;
            int o = i * ANCHOR_STRIDE;
            out[o] = ax;
            out[o + 1] = az;
            out[o + 2] = heading;
            out[o + 3] = ax + run * Math.cos(heading);
            out[o + 4] = az + run * Math.sin(heading);
        }
        return out;
    }

    /**
     * True when every chain comes out at least 10 blocks inside the outline, every anchor's widest rim lies well inside
     * it (an anchor spans a wide arc of a lobed outline, so its centre's heading alone does not vouch for it), and the
     * deepest anchor stays a few blocks over the world's floor.
     */
    public static boolean fits(IslandLayout l) {
        if (l.altitude - ANCHOR_DEEPEST < FLOOR_Y) {
            return false;
        }
        double[] p = planned(l);
        for (int o = 0; o < p.length; o += ANCHOR_STRIDE) {
            double ex = p[o + 3];
            double ez = p[o + 4];
            if (Math.hypot(ex, ez) + EXIT_INSET > Volcano.effectiveRadius(l, Math.atan2(ez, ex))) {
                return false;
            }
            for (int k = 0; k < RIM_SAMPLES; k++) {
                double t = k * Math.PI * 2.0 / RIM_SAMPLES;
                double rx = p[o] + ANCHOR_RIM * Math.cos(t);
                double rz = p[o + 1] + ANCHOR_RIM * Math.sin(t);
                if (Math.hypot(rx, rz) > RIM_SHARE * Volcano.effectiveRadius(l, Math.atan2(rz, rx))) {
                    return false;
                }
            }
        }
        return true;
    }

    // ---- shape -----------------------------------------------------------------------------------------------

    /** One anchor as fitted: a boulder hung under the island, never written after. */
    static final class Anchor {
        /** Its centre, in blocks; its radius; its top and bottom, in blocks over and under where they meet. */
        final double x;
        final double z;
        final int r;
        final int top;
        final int bot;
        /** Where its top stands as designed, over the altitude (negative: under it). */
        final int topDy;
        /** Its top block at its centre column as the terrain lays it, and its lowest block as designed. */
        final int topX;
        final int topY;
        final int topZ;
        final int bottomY;

        Anchor(double x, double z, int r, int top, int bot, int topDy, int topY, int altitude) {
            this.x = x;
            this.z = z;
            this.r = r;
            this.top = top;
            this.bot = bot;
            this.topDy = topDy;
            this.topX = (int) Math.round(x);
            this.topZ = (int) Math.round(z);
            this.topY = topY;
            this.bottomY = altitude + topDy - top - bot - 1;
        }

        /** True on the anchor's columns. */
        boolean covers(int x, int z) {
            double dx = x - this.x;
            double dz = z - this.z;
            return dx * dx + dz * dz < r * r;
        }
    }

    /**
     * One chain as fitted, never written after. Its treads go by k, whole columns from the foot along the axis it runs
     * most along (x when {@code alongX}, towards {@code sign}); tread k stands at y0 + k, on the column whose other
     * coordinate is the line's, rounded ({@link #v}).
     */
    static final class Chain {
        final boolean alongX;
        final int sign;
        /** The foot's coordinate along the axis and across it. */
        final int fm;
        final int fn;
        /** Blocks across per column along; and the true distance across per block across. */
        final double slope;
        final double perp;
        /** The foot tread's y; the first tread in the slot; the last tread, on the surface. */
        final int y0;
        final int kSlot;
        final int kExit;
        /** Where the links' pattern starts. */
        final int phase;

        Chain(boolean alongX, int sign, int fm, int fn, double slope, int y0, int kSlot, int kExit, int phase) {
            this.alongX = alongX;
            this.sign = sign;
            this.fm = fm;
            this.fn = fn;
            this.slope = slope;
            this.perp = 1.0 / Math.sqrt(1.0 + slope * slope);
            this.y0 = y0;
            this.kSlot = kSlot;
            this.kExit = kExit;
            this.phase = phase;
        }

        /** Columns from the foot along the axis to column (x, z). */
        int k(int x, int z) {
            return sign * ((alongX ? x : z) - fm);
        }

        /** The coordinate across of column (x, z). */
        int minor(int x, int z) {
            return alongX ? z : x;
        }

        /** The coordinate across of tread k. */
        int v(int k) {
            return fn + (int) Math.floor(slope * k + 0.5);
        }

        /** Tread k's y. */
        int y(int k) {
            return y0 + k;
        }

        /** The column k along from the foot at coordinate across {@code n}, as {x, z}. */
        int[] column(int k, int n) {
            int m = fm + sign * k;
            return alongX ? new int[] {m, n} : new int[] {n, m};
        }

        /** Signed true blocks across from the chain's line to column (x, z). */
        double across(int x, int z) {
            return (minor(x, z) - fn - slope * k(x, z)) * perp;
        }
    }

    /** What the island's anchors and chains depend on, worked out once per island by {@link ChainedBuild}. */
    static final class Shape {
        final int altitude;
        /** The belly's cap. */
        final int belly;
        /** How the anchors were fitted (FIT_*), and how many were laid out. */
        final int fit;
        final int planned;
        /** The anchors and their chains, index for index: none, 2 or 3. */
        final Anchor[] anchors;
        final Chain[] chains;
        /** Each chain's bounds, every block it places, lights and clears included: min x, y, z, then max x, y, z. */
        final int[][] boxes;
        /** The plate's centre {x, top y, z} on the lowest anchor, or empty; the plate's and posts' bounds, or empty. */
        final int[] plate;
        final int[] fixtures;
        /** The lanterns, x, y, z each, every one standing on a post. */
        final int[] lanterns;
        /** The cache's floor {x, y, z}, on the plate, or empty. */
        final int[] cache;

        Shape(IslandLayout l) {
            ChainedBuild b = new ChainedBuild(l);
            altitude = l.altitude;
            belly = b.belly;
            fit = b.fit;
            planned = b.planned;
            anchors = b.anchors;
            chains = b.chains;
            boxes = b.boxes;
            plate = b.plate;
            fixtures = b.fixtures;
            lanterns = b.lanterns;
            cache = b.cache;
        }

        /** About how many bytes the shape holds: its fields and its parts. */
        long retainedBytes() {
            long parts = anchors.length * (16 + 8L * 2 + 4 * 9) + chains.length * (16 + 4L * 9 + 8 * 2)
                    + boxes.length * (16 + 4L * 6);
            return 16 + 4L * 4 + 6 * 16 + parts + 4L * (plate.length + fixtures.length + lanterns.length
                    + cache.length) + 4 * 16;
        }
    }

    /** The shapes, shared by every thread. A shape depends on the layout alone, so it is kept across config changes. */
    private static final SharedIslandBuilds<Shape> SHARED = new SharedIslandBuilds<>(Shape::new, false);

    /** The island's shape, worked out once for every thread and kept on the layout. */
    static Shape shape(IslandLayout l) {
        if (l.typeShape instanceof Shape s) {
            return s;
        }
        Shape s = SHARED.get(l);
        l.typeShape = s;
        return s;
    }

    /** Drops the shared shapes, so the next ask works them out again (test hook). */
    static void forgetShapes() {
        SHARED.forget();
    }

    /** About how many bytes the island's kept shape holds. */
    static long retainedBytes(IslandLayout l) {
        return shape(l).retainedBytes();
    }

    /** How many anchors (and chains) the island holds: none, 2 or 3. */
    public static int anchorCount(IslandLayout l) {
        return shape(l).anchors.length;
    }

    // ---- terrain ---------------------------------------------------------------------------------------------

    /**
     * The slab's top thickness over the altitude: the plain top, its ledges and all, cut down to its
     * {@link #SURFACE_SHARE} but never under RIM_TOP, and back up to the plain top over the rim as the rim's own deep
     * density rises, so the last blocks by the edge keep the ordinary rim's ground.
     */
    static double thinTop(IslandLayout l, double smoothHoriz, double macroNoise, double topSurfaceNoise, int x, int z) {
        double plain = SpireIsland.plainTop(l, smoothHoriz, macroNoise, topSurfaceNoise, x, z);
        double thin = Math.min(plain, Math.max(SURFACE_SHARE * plain, RIM_TOP));
        return thin + (plain - thin) * IslandVolume.rimDeepRamp(normOf(smoothHoriz));
    }

    /** normDist for smoothHoriz {@code smooth}, which is cos(normDist * pi / 2) on the body. */
    private static double normOf(double smooth) {
        return Math.acos(Math.max(-1.0, Math.min(1.0, smooth))) * (2.0 / Math.PI);
    }

    /** The belly's cap: 22 to 30 by hash. The plain belly is kept where it is shallower, as by the rim. */
    static int bellyDepth(IslandLayout l) {
        long h = l.cellHash ^ 0x4B1D2C3E5F607182L;
        h *= 0xC2B2AE3D27D4EB4FL;
        h ^= h >>> 31;
        return 22 + (int) Math.floorMod(h, 9L);
    }

    /** The belly's depth at a column: the plain island's there, never under the cap {@code cap}. */
    static double belly(IslandLayout l, int cap, double smooth, double macroNoise) {
        return Math.min(IslandVolume.bottomBase(l, smooth, macroNoise), cap);
    }

    /** The lowest a belly of depth {@code belly} can reach at smoothHoriz {@code smooth}: its noise and a block. */
    static double bellyLow(double belly, double smooth) {
        return belly + IslandVolume.DETAIL_NOISE * noiseShare(smooth) * smooth + 1.0;
    }

    /**
     * The share of the body's noise the slab keeps at smoothHoriz {@code smooth}: NOISE_SHARE inland, rising to all of
     * it over the rim as the rim's own deep density does, so the rim keeps the ordinary island's ragged edge.
     */
    static double noiseShare(double smooth) {
        return NOISE_SHARE + (1.0 - NOISE_SHARE) * IslandVolume.rimDeepRamp(normOf(smooth));
    }

    /**
     * Top thickness of a chained island at block column (x, z): {@link #thinTop}; on a slot column the lower of that
     * and the slot's floor, two under the walk, and no body at all where the floor is under the belly or leaves less
     * than THIN_SLAB over it.
     */
    static double top(IslandLayout l, double smoothHoriz, double macroNoise, double topSurfaceNoise, int x, int z) {
        double thin = thinTop(l, smoothHoriz, macroNoise, topSurfaceNoise, x, z);
        Shape s = shape(l);
        if (s.chains.length == 0) {
            return thin;
        }
        double[] cut = slotCut(s, x, z);
        if (cut == null || cut[0] > 0.0) {
            return thin;
        }
        double top = Math.min(thin, cut[1]);
        double belly = belly(l, s.belly, smoothHoriz, macroNoise);
        if (top < THIN_SLAB - bellyLow(belly, smoothHoriz)) {
            return -(belly + 2.0 * IslandVolume.FADE_BLOCKS + 1.0);
        }
        return top;
    }

    /**
     * The slot reaching column (x, z), as {signed blocks out of it (negative inside), its floor over the altitude}, or
     * null where no slot comes within the cut's reach: the nearest of the chains' slots, each the columns within
     * SLOT_HALF of its line from its first slot tread to its last, its floor FLOOR_UNDER under the tread there; where
     * two reach a column, the lower floor.
     */
    private static double[] slotCut(Shape s, int x, int z) {
        double[] out = null;
        for (Chain c : s.chains) {
            int k = c.k(x, z);
            if (k < c.kSlot - CARVE_REACH || k > c.kExit + CARVE_REACH) {
                continue;
            }
            double edge = Math.max(Math.abs(c.across(x, z)) - SLOT_HALF,
                    Math.max(c.kSlot - 0.5 - k, k - c.kExit - 0.5));
            if (edge >= CARVE_REACH) {
                continue;
            }
            int at = Math.max(c.kSlot, Math.min(c.kExit, k));
            double floor = c.y(at) - s.altitude - FLOOR_UNDER;
            if (out == null) {
                out = new double[] {edge, floor};
            } else {
                out[0] = Math.min(out[0], edge);
                out[1] = Math.min(out[1], floor);
            }
        }
        return out;
    }

    /** True on the slot's columns of chained island {@code l}. */
    public static boolean slotAt(IslandLayout l, int x, int z) {
        Shape s = shape(l);
        if (s.chains.length == 0) {
            return false;
        }
        double[] cut = slotCut(s, x, z);
        return cut != null && cut[0] <= 0.0;
    }

    /**
     * The slab, the slot and the anchors at body column (x, z) of {@code l}. The slab keeps NOISE_SHARE of the noise
     * and its belly is set as its underside, so no hanging spire grows under it. Near the slot the column carries its
     * cut (sheer walls and a floor under the walk, through the island's own rock over it too) and full density through
     * its middle; each anchor reaching the column is one more body on it.
     */
    static void shapeColumn(IslandVolume.ColumnContrib c, IslandLayout l, int x, int z) {
        Shape s = shape(l);
        c.setNoiseScale(Math.min(c.noiseScale, noiseShare(c.smoothHoriz)));
        c.bottomBase = Math.min(c.bottomBase, s.belly);
        c.maxBottom = c.bottomBase;
        if (s.chains.length == 0) {
            return;
        }
        double[] cut = slotCut(s, x, z);
        if (cut != null) {
            c.chamber = new Slot(cut[0], cut[1]);
            c.deepRamp = 1.0;
        }
        for (Anchor a : s.anchors) {
            if (a.covers(x, z) && c.satCount < c.sats.length) {
                c.sats[c.satCount++] = anchorSat(a, Math.hypot(x - a.x, z - a.z));
            }
        }
    }

    /**
     * Anchor {@code a} on a column {@code d} blocks from its centre: level over its inner LEVEL blocks, then rounding
     * off to nothing at its radius, its top {@code a.top} over and its bottom {@code a.bot} under where they meet.
     */
    static IslandVolume.ColumnSat anchorSat(Anchor a, double d) {
        return anchorSat(a.r, a.top, a.bot, a.topDy, d);
    }

    /** {@link #anchorSat} for an anchor of radius {@code r}, top {@code top}, bottom {@code bot} at {@code topDy}. */
    static IslandVolume.ColumnSat anchorSat(int r, int top, int bot, int topDy, double d) {
        IslandVolume.ColumnSat sat = new IslandVolume.ColumnSat();
        double smooth = d <= LEVEL ? 1.0 : Math.cos(Math.min(1.0, (d - LEVEL) / (r - LEVEL)) * (Math.PI / 2.0));
        sat.smooth = smooth;
        sat.top = top * Math.pow(smooth, 0.7);
        sat.bot = bot * Math.pow(smooth, BOTTOM_ROUND);
        sat.yOffset = topDy - top;
        return sat;
    }

    /**
     * The slot's cut on one column: the lower of the walls' (signed blocks out over WALL_SOFT) and the floor's (blocks
     * under it over FLOOR_SOFT), never under -1. Taken with the body and with any of the island's own rock over it.
     */
    static final class Slot extends GeodeIsland.Chamber {
        private final double edge;
        private final double floorDy;

        Slot(double edge, double floorDy) {
            this.edge = edge;
            this.floorDy = floorDy;
            reachTopDy = Double.POSITIVE_INFINITY;
            reachBottomDy = floorDy - FLOOR_SOFT - 1.0;
        }

        @Override
        public double carveAt(double dy) {
            return Math.max(-1.0, Math.max(edge / WALL_SOFT, (floorDy + 0.5 - dy) / FLOOR_SOFT));
        }
    }

    /**
     * True where no carver may cut on chained island {@code l}: an anchor's columns and a corner's width round them
     * (the terrain draws its rock out between the density corners), from CARVER_PAD over its top (and CARVER_RISE more,
     * for rock standing over its centre's top) to CARVER_PAD under its lowest block, and a corner's height more under
     * it.
     */
    static boolean keepsCarversOut(IslandLayout l, int x, int y, int z) {
        for (Anchor a : shape(l).anchors) {
            double dx = x - a.x;
            double dz = z - a.z;
            double reach = a.r + CARVER_REACH;
            if (dx * dx + dz * dz <= reach * reach && y <= a.topY + CARVER_RISE + CARVER_PAD
                    && y >= a.bottomY - CARVER_PAD - CARVER_DROP) {
                return true;
            }
        }
        return false;
    }

    /**
     * True where trees are kept off: the slots and the columns within BOLT_CLEAR of each bolt's plate. Trees grow
     * before decoration, and a log left in a slot or on a bolt would stay.
     */
    public static boolean treeless(IslandLayout l, int x, int z) {
        Shape s = shape(l);
        for (Chain c : s.chains) {
            int k = c.k(x, z);
            if (k >= c.kExit + 1 - BOLT_CLEAR && k <= c.kExit + BOLT_LONG + BOLT_CLEAR
                    && Math.abs(c.minor(x, z) - c.v(c.kExit)) <= 1 + BOLT_CLEAR) {
                return true;
            }
        }
        return slotAt(l, x, z);
    }

    // ---- the chains ------------------------------------------------------------------------------------------

    /** Chain {@code i}'s bounds: min x, y, z, then max x, y, z, every block, light and cleared block included. */
    public static int[] chainBox(IslandLayout l, int i) {
        return shape(l).boxes[i].clone();
    }

    /** Chain {@code i}'s treads, x, y, z each, from the surface down to the foot. */
    public static int[] chainWalk(IslandLayout l, int i) {
        Chain c = shape(l).chains[i];
        int[] out = new int[3 * (c.kExit + 1)];
        for (int k = c.kExit; k >= 0; k--) {
            int[] col = c.column(k, c.v(k));
            int o = 3 * (c.kExit - k);
            out[o] = col[0];
            out[o + 1] = c.y(k);
            out[o + 2] = col[1];
        }
        return out;
    }

    /**
     * Where the debug command lands on chained island {@code l}: the first chain's ring bolt's plate, beside the ring,
     * as {x, its top y, z}, looking down the chain; null when the island has no chains (its centre then serves).
     */
    public static int[] boltTop(IslandLayout l) {
        Shape s = shape(l);
        if (s.chains.length == 0) {
            return null;
        }
        Chain c = s.chains[0];
        int[] col = c.column(c.kExit + 2, c.v(c.kExit) + 1);
        return new int[] {col[0], c.y(c.kExit), col[1]};
    }

    /** Anchor {@code i}'s top block at its centre column, as the terrain lays it: {x, y, z}. */
    public static int[] anchorTop(IslandLayout l, int i) {
        Anchor a = shape(l).anchors[i];
        return new int[] {a.topX, a.topY, a.topZ};
    }

    /** The block any chain of {@code l} places at (x, y, z), its ring bolt included, or null. */
    public static BlockState chainBlock(IslandLayout l, int x, int y, int z) {
        for (Chain c : shape(l).chains) {
            BlockState b = linkAt(c, x, y, z);
            if (b != null) {
                return b;
            }
        }
        return null;
    }

    /** The block chain {@code i} of {@code l} places at (x, y, z), its ring bolt included, or null. */
    static BlockState chainBlockOf(IslandLayout l, int i, int x, int y, int z) {
        return linkAt(shape(l).chains[i], x, y, z);
    }

    /**
     * Chain {@code c}'s block at (x, y, z), or null. Each tread k: the spine, two blocks tall under the walk, on the
     * tread's column and, where the line moves across a column, the column it moves from too, so every tread is reached
     * by a move to the side from the last; a flat link, 3 wide, over FLAT_LONG of every PERIOD treads; an upright
     * link's bottom UPRIGHT_DROP under the walk over the 3 treads round the flat links' joins. The foot's spine is
     * carried CARRY further down. Past the last tread the ring bolt ({@link #boltAt}).
     */
    static BlockState linkAt(Chain c, int x, int y, int z) {
        int k = c.k(x, z);
        if (k < 0 || k > c.kExit + BOLT_LONG) {
            return null;
        }
        int n = c.minor(x, z);
        if (k > c.kExit) {
            return boltAt(k - c.kExit, n - c.v(c.kExit), y - c.y(c.kExit));
        }
        int v = c.v(k);
        int dy = y - c.y(k);
        if (dy > 0 || dy < -1 - CARRY) {
            return null;
        }
        boolean spine = n == v || k > 0 && n == c.v(k - 1);
        if (spine && dy >= -1) {
            return LINK;
        }
        if (spine && k < FOOT_TREADS) {
            return LINK;
        }
        int p = Math.floorMod(k + c.phase, PERIOD);
        if (dy == 0 && Math.abs(n - v) == 1 && p < FLAT_LONG) {
            return LINK;
        }
        if (n == v && dy == -UPRIGHT_DROP && (p == FLAT_LONG - 1 || p == FLAT_LONG || p == 0)) {
            return UPRIGHT;
        }
        return null;
    }

    /**
     * The ring bolt's block at {@code j} treads past the last, {@code dn} across from it and {@code dy} over it, or
     * null: a deepslate plate level with the last tread, 3 wide, carried CARRY down; on its middle row a blackstone
     * ring RING_TALL tall, with a chain hanging in it from its top.
     */
    private static BlockState boltAt(int j, int dn, int dy) {
        if (Math.abs(dn) > 1) {
            return null;
        }
        if (dy <= 0) {
            return dy >= -CARRY ? PLATE : null;
        }
        if (dn != 0 || dy > RING_TALL) {
            return null;
        }
        if (j == 1 || j == BOLT_LONG || dy == 1 || dy == RING_TALL) {
            return LINK;
        }
        return PIN;
    }

    /**
     * True for a block of {@code l}'s chains, plate or posts that is only placed into an open block with the same block
     * over it: the foot's spine under its first FOOT_TREADS treads, the bolt's plate, the cache's plate and the posts
     * carried down, so each reaches down to its rock as the terrain lays it and no further.
     */
    public static boolean carriedAt(IslandLayout l, int x, int y, int z) {
        Shape s = shape(l);
        for (Chain c : s.chains) {
            if (linkAt(c, x, y, z) == null) {
                continue;
            }
            // The chain whose block chainBlock gives decides.
            int k = c.k(x, z);
            if (k < FOOT_TREADS) {
                return y - c.y(k) < -1;
            }
            return k > c.kExit && y < c.y(c.kExit);
        }
        if (s.plate.length == 3 && Math.abs(x - s.plate[0]) <= 2 && Math.abs(z - s.plate[2]) <= 2) {
            int dy = y - s.plate[1];
            if (dy < 0 && dy >= -CARRY) {
                return true;
            }
        }
        for (int i = 0; i < s.lanterns.length; i += 3) {
            if (x == s.lanterns[i] && z == s.lanterns[i + 2]) {
                int dy = y - s.lanterns[i + 1];
                if (dy < -POST_TALL && dy >= -POST_TALL - CARRY) {
                    return true;
                }
            }
        }
        return false;
    }

    /** A lantern's post is POST_TALL walls tall under it. */
    private static final int POST_TALL = 2;

    /**
     * True for the HEADROOM blocks over the walk where it passes through the slot, and over the ring bolt's plate:
     * decoration clears leaves and plants from them ({@link #clears}), so a tree grown there leaves the walk open.
     */
    public static boolean clearedAt(IslandLayout l, int x, int y, int z) {
        for (Chain c : shape(l).chains) {
            int k = c.k(x, z);
            int n = c.minor(x, z);
            if (k >= c.kSlot && k <= c.kExit) {
                int v = c.v(k);
                int over = y - c.y(k);
                boolean walk = n == v || n == c.v(k - 1)
                        || Math.abs(n - v) == 1 && Math.floorMod(k + c.phase, PERIOD) < FLAT_LONG;
                if (walk && over >= 1 && over <= HEADROOM) {
                    return true;
                }
            } else if (k > c.kExit && k <= c.kExit + BOLT_LONG && Math.abs(n - c.v(c.kExit)) <= 1) {
                int over = y - c.y(c.kExit);
                if (over >= 1 && over <= HEADROOM && boltAt(k - c.kExit, n - c.v(c.kExit), over) == null) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * True for what is cleared over the walk: leaves, vines, plants and snow layers. Never air, a log, fluid or rock.
     */
    public static boolean clears(BlockState there) {
        return ArchwayIsland.clears(there);
    }

    /**
     * True where a chain's block may take a block holding {@code there}: air, a snow layer, a plant or leaves, or
     * island ground or rock. Never fluid or a block holding contents.
     */
    public static boolean replaces(BlockState there) {
        return StormcapIsland.replaces(there);
    }

    /**
     * True where one of the walk's lights stands: either side of every LIGHT_EVERY-th tread from LIGHT_FIRST to
     * LIGHT_PAST_SLOT into the slot, LIGHT_OUT across and LIGHT_UP over the walk. Under the belly no sky light reaches
     * the walk; each light is within 7 blocks of every open block over the treads round it.
     */
    /** Chain {@code c}'s lights as {@link #lightAt} places them, x, y, z each. */
    static int[] lights(Chain c) {
        int last = c.kSlot + LIGHT_PAST_SLOT;
        int n = last < LIGHT_FIRST ? 0 : (last - LIGHT_FIRST) / LIGHT_EVERY + 1;
        int[] out = new int[6 * n];
        int o = 0;
        for (int k = LIGHT_FIRST; k <= last; k += LIGHT_EVERY) {
            for (int side = -1; side <= 1; side += 2) {
                int[] col = c.column(k, c.v(k) + side * LIGHT_OUT);
                out[o++] = col[0];
                out[o++] = c.y(k) + LIGHT_UP;
                out[o++] = col[1];
            }
        }
        return out;
    }

    public static boolean lightAt(IslandLayout l, int x, int y, int z) {
        for (Chain c : shape(l).chains) {
            int k = c.k(x, z);
            if (k < LIGHT_FIRST || k > c.kSlot + LIGHT_PAST_SLOT || (k - LIGHT_FIRST) % LIGHT_EVERY != 0) {
                continue;
            }
            if (y == c.y(k) + LIGHT_UP && Math.abs(c.minor(x, z) - c.v(k)) == LIGHT_OUT) {
                return true;
            }
        }
        return false;
    }

    // ---- the anchors' fixtures -------------------------------------------------------------------------------

    /** The plate's and posts' bounds: min x, y, z, then max x, y, z; empty when the island has no anchors. */
    public static int[] fixtureBox(IslandLayout l) {
        return shape(l).fixtures.clone();
    }

    /**
     * The block of the cache's plate or a lantern's post at (x, y, z), or null: the plate 5 by 5 of deepslate, carried
     * CARRY down; each post POST_TALL walls tall under its lantern, carried CARRY further down.
     */
    public static BlockState fixtureBlock(IslandLayout l, int x, int y, int z) {
        Shape s = shape(l);
        if (s.plate.length == 3 && Math.abs(x - s.plate[0]) <= 2 && Math.abs(z - s.plate[2]) <= 2) {
            int dy = y - s.plate[1];
            if (dy <= 0 && dy >= -CARRY) {
                return PLATE;
            }
        }
        for (int i = 0; i < s.lanterns.length; i += 3) {
            if (x == s.lanterns[i] && z == s.lanterns[i + 2]) {
                int dy = y - s.lanterns[i + 1];
                if (dy < 0 && dy >= -POST_TALL - CARRY) {
                    return POST;
                }
            }
        }
        return null;
    }

    /** The lanterns, x, y, z each, every one on a post standing on an anchor. */
    public static int[] lanternSites(IslandLayout l) {
        return shape(l).lanterns.clone();
    }

    /** The cache's floor {x, y, z}: the middle of the plate on the lowest anchor; empty when there are no anchors. */
    public static int[] cacheSite(IslandLayout l) {
        return shape(l).cache.clone();
    }
}
