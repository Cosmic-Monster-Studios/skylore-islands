package com.skylore.islands.worldgen;

import com.skylore.islands.worldgen.density.CellularIslandDensityFunction.FastNoise;
import com.skylore.islands.worldgen.density.CellularIslandDensityFunction.IslandLayout;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.state.BlockState;

import java.util.SplittableRandom;

/**
 * Stormcap islands: a steep scorched horn in the middle of the island with a copper spire on its peak, a lightning rod
 * on top.
 *
 * <p>How far out a column lies is its block share: its block distance from the centre column over the island's reach
 * along that heading, the block distance to the first column off the body, kept for {@link #HEADINGS} headings (see
 * {@link Shape#reach}). normDist would not do: the outline's warp stretches it unevenly, so half the radius in normDist
 * can be a fifth of the way to the edge on one side and nearly all of it on the other. The horn goes by a smoothed
 * reach ({@link Shape#hornReach}), so a bay or a notch bends its foot in gently rather than cutting a gash in it.
 *
 * <p>The top is the plain top with plain steps (as a spire's skirt keeps it), drawn up to the {@link #peak} inside
 * block share {@link #HORN_NORM}: level within {@link #LEVEL_R} blocks of the centre column, falling away as (1 - t)^1.5
 * to the plain top at HORN_NORM, t measured along the heading from the level top's edge. Out to about block share
 * {@link #SCORCH_NORM} the ground is scorched (basalt, blackstone, tuff, gravel and coarse dirt, painted over the
 * surface's top layers) and kept free of trees; charred dark oak trunks stand on its lower part. On the level top a tuff
 * brick collar carries the spire: unwaxed copper, oxidised at the foot and cleaner towards the tip, a plus three wide
 * over its lower rows and one wide above, with a lightning rod on top.
 *
 * <p>Sizes given in blocks (the level top, the spire, the trunks' distance from it, the rock kept from carvers) are block
 * distances from the centre column; the horn's profile, the scorch's edge and the trunks' ring go by block share.
 * Everything derived from the hash or the outline is worked out once per island ({@link Shape}). The terrain reads the
 * top from {@link #top} (through {@link IslandSurface#baseTop}) and the horn's columns from {@link #shapeColumn}; the
 * surface paint reads the scorch from {@link #scorchColumn}; decoration places {@link #spireBlock} and
 * {@link #trunkBlock} over their boxes.
 *
 * <p>Everything here is a pure function of the layout and the block position.
 */
public final class StormcapIsland {
    /** Highest block a stormcap may reach. */
    private static final int CEILING = 304;
    /** Headroom for surface noise over the designed peak. */
    private static final int NOISE_MARGIN = 8;
    /** The highest the peak stands over the altitude. */
    private static final int MAX_PEAK = 86;
    /** The horn rises HORN_MIN, plus up to HORN_SPREAD - 1 by hash, over an ordinary island's top. */
    private static final int HORN_MIN = 30;
    private static final int HORN_SPREAD = 16;
    /** The tuff brick collar the spire stands on, in blocks. */
    public static final int COLLAR = 2;
    /** The tallest copper spire, in blocks: peak, collar, spire and rod stay within 109 of the altitude. */
    public static final int SPIKE_MAX = 20;

    /** The horn rises inside this block share; past it the island keeps the plain top. */
    public static final double HORN_NORM = 0.5;
    /** The scorch reaches this block share, moved up to SCORCH_WOBBLE either way by noise. */
    public static final double SCORCH_NORM = 0.55;
    private static final double SCORCH_WOBBLE = 0.05;
    /** The scorch paints this many layers from the top block down; the horn HORN_LAYERS, so its steep faces stay dark. */
    public static final int TOP_LAYERS = 3;
    public static final int HORN_LAYERS = 12;

    /**
     * The top is level this many blocks round the centre column: a column of the spire's 5 by 5 foot takes its height
     * from the density corners up to 5 blocks away on each axis, about 7.1 on the diagonal, so all of those stand on
     * the level top.
     */
    static final double LEVEL_R = 7.5;
    /** The horn falls away as (1 - t)^HORN_POW from the level top's edge to HORN_NORM. */
    private static final double HORN_POW = 1.5;
    /** The level top is a plane this far over its top block. */
    private static final double PLANE = 0.5;
    /** The horn's flank is never under this many blocks from the level top's edge to its foot. */
    private static final double MIN_FLANK = 6.0;
    /** The island's reach is kept for this many headings round the centre column, evenly spaced. */
    static final int HEADINGS = 128;
    /**
     * Between two kept headings the reach is never over this many times the nearer one's: where a notch cuts one
     * short, the columns beside its line take the notch's reach rather than run the scorch out past it.
     */
    private static final double NOTCH_SLACK = 1.05;
    /** Neighbouring headings' reaches under the horn differ by at most this factor. */
    private static final double REACH_TURN = 1.05;
    /** Body noise on the level top and just round it is scaled by this, so its top block is the designed one. */
    private static final double SUMMIT_NOISE = 0.25;

    /** The spire is SPIKE_MIN to SPIKE_MAX copper blocks tall. */
    static final int SPIKE_MIN = 12;
    /** The collar's half width: it is 5 by 5. */
    static final int COLLAR_HALF = 2;
    /** The collar reaches this many blocks down into the summit, so it stands on rock where the summit is lower. */
    static final int COLLAR_SINK = 2;
    /** Carvers stay out of the rock this many blocks round the centre column (9 by 9) and this deep under the foot. */
    static final int GUARD_HALF = 4;
    static final int GUARD_DEPTH = 16;

    /** About TRUNK_MIN to TRUNK_MIN + TRUNK_SPREAD - 1 trunks stand on the lower scorch. */
    private static final int TRUNK_MIN = 8;
    private static final int TRUNK_SPREAD = 9;
    /**
     * Trunks stand between these block shares, on the scorch's lower ground, and at least TRUNK_CLEAR blocks from the
     * spire's axis (12 and a block for a stub).
     */
    private static final double TRUNK_FROM = 0.32;
    private static final double TRUNK_TO = 0.5;
    static final double TRUNK_CLEAR = 13.0;
    /** Trunks stand at least this many blocks apart, so no stub touches another trunk. */
    private static final double TRUNK_GAP = 5.0;
    /** A trunk rises TRUNK_H_MIN to TRUNK_H_MIN + TRUNK_H_SPREAD - 1 blocks over the ground ({@link #groundAt}). */
    private static final int TRUNK_H_MIN = 4;
    private static final int TRUNK_H_SPREAD = 3;
    /** Trunks stand only where the ground's top at the density corners round them spreads this many blocks or less. */
    private static final double TRUNK_SLOPE = 6.0;
    /** A trunk's logs reach this far under the ground, so it stands on rock where the ground lies a little lower. */
    private static final int TRUNK_SINK = 2;
    /** Candidate columns drawn for the trunk sites. */
    private static final int TRUNK_TRIES = 4000;
    /**
     * {@link Shape#sites} packing: x, z, height, base y, top y and two stubs, each direction * STUB_DIR + height over
     * the base, or -1.
     */
    private static final int SITE_STRIDE = 7;
    private static final int STUB_DIR = 1 << 8;

    private static final BlockState COLLAR_BLOCK = Blocks.TUFF_BRICKS.defaultBlockState();
    /** The spire's copper from the foot up: the foot weathered most. */
    private static final BlockState[] COPPER = {Blocks.OXIDIZED_COPPER.defaultBlockState(),
            Blocks.WEATHERED_COPPER.defaultBlockState(), Blocks.EXPOSED_COPPER.defaultBlockState(),
            Blocks.COPPER_BLOCK.defaultBlockState()};
    private static final BlockState ROD = Blocks.LIGHTNING_ROD.defaultBlockState();
    private static final BlockState LOG_Y = Blocks.DARK_OAK_LOG.defaultBlockState()
            .setValue(RotatedPillarBlock.AXIS, Direction.Axis.Y);
    private static final BlockState LOG_X = Blocks.DARK_OAK_LOG.defaultBlockState()
            .setValue(RotatedPillarBlock.AXIS, Direction.Axis.X);
    private static final BlockState LOG_Z = Blocks.DARK_OAK_LOG.defaultBlockState()
            .setValue(RotatedPillarBlock.AXIS, Direction.Axis.Z);
    private static final BlockState BASALT = Blocks.BASALT.defaultBlockState();
    private static final BlockState BLACKSTONE = Blocks.BLACKSTONE.defaultBlockState();
    private static final BlockState TUFF = Blocks.TUFF.defaultBlockState();
    private static final BlockState GRAVEL = Blocks.GRAVEL.defaultBlockState();
    private static final BlockState COARSE_DIRT = Blocks.COARSE_DIRT.defaultBlockState();
    /** The stubs' four directions, as x and z. */
    private static final int[][] SIDES = {{1, 0}, {0, 1}, {-1, 0}, {0, -1}};

    private StormcapIsland() {
    }

    // ---- picking ---------------------------------------------------------------------------------------------

    /** Height of the horn's peak over the altitude: 30 to 45 over the ordinary top, never over 86. */
    public static int peak(IslandLayout l) {
        long h = l.cellHash ^ 0x5851F42D4C957F2DL;
        h *= 0xC2B2AE3D27D4EB4FL;
        h ^= h >>> 33;
        int horn = HORN_MIN + (int) ((h >>> 44) & (HORN_SPREAD - 1));
        return Math.min(MAX_PEAK, IslandSurface.plainIslandHeight(l) + horn);
    }

    /** True when the tallest spire and its rod, on the collar on the peak, stay under the world top. */
    public static boolean fits(IslandLayout l) {
        return l.altitude + peak(l) + COLLAR + SPIKE_MAX + 1 + NOISE_MARGIN <= CEILING;
    }

    // ---- shape -----------------------------------------------------------------------------------------------

    /** What the island's horn, spire and trunks depend on, worked out once per island. Never written after. */
    static final class Shape {
        final int altitude;
        final long hash;
        /** The block column under the centre, the horn's middle and the spire's axis. */
        final int cx;
        final int cz;
        final int peak;
        /** The summit's top block, the collar's visible rows over it. */
        final int footY;
        /** Copper blocks in the spire, and how many of its lowest rows are the plus. */
        final int spireH;
        final int plusRows;
        /** The spire's bounds: min x, y, z, then max x, y, z. */
        final int[] box;
        /** The trunks, SITE_STRIDE ints each. */
        final int[] sites;
        /**
         * The island's reach along HEADINGS headings from the centre column, the first at +x and turning towards +z:
         * the block distance to the first column off the body (normDist 1 or more).
         */
        final float[] reach;
        /**
         * {@link #reach}, each brought down to within REACH_TURN of its neighbours' and never raised: the horn's foot
         * curves in round a bay or a notch, which cuts one heading's reach far short of the next.
         */
        final float[] hornReach;
        /** No heading's horn foot stands this far from the centre column or further. */
        final double hornOut;

        Shape(IslandLayout l) {
            altitude = l.altitude;
            hash = l.cellHash;
            long[] c = com.skylore.islands.worldgen.IslandLayout.unwarp(l.centerX, l.centerZ);
            cx = (int) c[0];
            cz = (int) c[1];
            peak = peak(l);
            footY = altitude + peak;
            reach = new float[HEADINGS];
            double most = l.baseRadius * com.skylore.islands.worldgen.IslandLayout.MAX_SHAPE_SCALE
                    + com.skylore.islands.worldgen.IslandLayout.WARP_SLACK;
            for (int i = 0; i < HEADINGS; i++) {
                double a = i * (Math.PI * 2.0 / HEADINGS);
                double ux = Math.cos(a);
                double uz = Math.sin(a);
                // Whole blocks out to the first column off the body, then the half block before it.
                double t = 1.0;
                while (t < most && onBody(l, ux, uz, t)) {
                    t += 1.0;
                }
                reach[i] = (float) (onBody(l, ux, uz, t - 0.5) ? t : t - 0.5);
            }
            // Round the circle twice each way, so every heading feels the shortest reach near it.
            hornReach = reach.clone();
            for (int i = 0; i < 2 * HEADINGS; i++) {
                int at = i % HEADINGS;
                int up = (at + 1) % HEADINGS;
                hornReach[up] = (float) Math.min(hornReach[up], hornReach[at] * REACH_TURN);
                int down = HEADINGS - 1 - at;
                int before = (down + 1) % HEADINGS;
                hornReach[down] = (float) Math.min(hornReach[down], hornReach[before] * REACH_TURN);
            }
            double longest = 0.0;
            for (float f : hornReach) {
                longest = Math.max(longest, f);
            }
            hornOut = Math.max(HORN_NORM * longest, LEVEL_R + MIN_FLANK);
            long k = mix(hash ^ 0x6A09E667F3BCC908L);
            spireH = SPIKE_MIN + (int) Math.floorMod(k, (long) (SPIKE_MAX - SPIKE_MIN + 1));
            plusRows = plusRows(spireH);
            box = new int[] {cx - COLLAR_HALF, footY - COLLAR_SINK, cz - COLLAR_HALF, cx + COLLAR_HALF,
                    footY + COLLAR + spireH + 1, cz + COLLAR_HALF};

            // Trunk sites: random columns of the lower scorch, clear of the spire and of each other.
            SplittableRandom r = new SplittableRandom(hash ^ 0xBB67AE8584CAA73BL);
            int want = TRUNK_MIN + r.nextInt(TRUNK_SPREAD);
            double widest = 0.0;
            for (float f : reach) {
                widest = Math.max(widest, f);
            }
            double far = widest * TRUNK_TO;
            int[] out = new int[want * SITE_STRIDE];
            int n = 0;
            for (int t = 0; t < TRUNK_TRIES && n < want; t++) {
                double a = r.nextDouble() * Math.PI * 2.0;
                double d = TRUNK_CLEAR + r.nextDouble() * Math.max(0.0, far - TRUNK_CLEAR);
                int x = (int) Math.floor(cx + 0.5 + Math.cos(a) * d);
                int z = (int) Math.floor(cz + 0.5 + Math.sin(a) * d);
                if (Math.hypot(x - cx, z - cz) < TRUNK_CLEAR) {
                    continue;
                }
                double share = blockShare(this, x, z);
                if (share < TRUNK_FROM || share > TRUNK_TO || OutlineGrid.normAt(l, x, z) >= 1.0) {
                    continue;
                }
                // Between the kept headings a notch can hide: the site's own line out from the centre must leave the
                // body no nearer than the kept reach puts it.
                double from = Math.hypot(x - cx, z - cz);
                double ux = (x - cx) / from;
                double uz = (z - cz) / from;
                double exit = from;
                while (exit < from / TRUNK_FROM && onBody(l, ux, uz, exit)) {
                    exit += 0.5;
                }
                if (from / exit > TRUNK_TO) {
                    continue;
                }
                boolean apart = true;
                for (int i = 0; i < n && apart; i++) {
                    apart = Math.hypot(x - out[i * SITE_STRIDE], z - out[i * SITE_STRIDE + 1]) >= TRUNK_GAP;
                }
                if (!apart) {
                    continue;
                }
                double laid = groundAt(l, this, x, z);
                if (Double.isNaN(laid)) {
                    continue;
                }
                int ground = (int) Math.floor(laid);
                int height = TRUNK_H_MIN + r.nextInt(TRUNK_H_SPREAD);
                int o = n * SITE_STRIDE;
                out[o] = x;
                out[o + 1] = z;
                out[o + 2] = height;
                out[o + 3] = altitude + ground - TRUNK_SINK;
                out[o + 4] = altitude + ground + height;
                // Up to two stubs, on different sides, from two blocks over the ground to under the top.
                int stubs = r.nextInt(3);
                int first = r.nextInt(4);
                for (int j = 0; j < 2; j++) {
                    if (j < stubs) {
                        int dir = j == 0 ? first : (first + 1 + r.nextInt(3)) & 3;
                        int over = TRUNK_SINK + 2 + r.nextInt(Math.max(1, height - 2));
                        out[o + 5 + j] = dir * STUB_DIR + over;
                    } else {
                        out[o + 5 + j] = -1;
                    }
                }
                n++;
            }
            sites = java.util.Arrays.copyOf(out, n * SITE_STRIDE);
        }

        /** True when the column {@code t} blocks from the centre column along (ux, uz) is on the body. */
        private boolean onBody(IslandLayout l, double ux, double uz, double t) {
            return OutlineGrid.normAt(l, (int) Math.floor(cx + 0.5 + ux * t), (int) Math.floor(cz + 0.5 + uz * t)) < 1.0;
        }

        /** About how many bytes the shape holds: its fields, the box, the sites and the reaches. */
        long retainedBytes() {
            return 16 + 4L * 7 + 8L * 2 + 16 + 4L * box.length + 16 + 4L * sites.length + 32 + 4L * reach.length
                    + 4L * hornReach.length;
        }
    }

    /** Rows of the spire that are the plus, three wide: half its height and two more, so every spire holds 40 to 80. */
    static int plusRows(int spireH) {
        return spireH / 2 + 2;
    }

    private static long mix(long h) {
        h *= 0xC2B2AE3D27D4EB4FL;
        h ^= h >>> 33;
        h *= 0xFF51AFD7ED558CCDL;
        return h ^ h >>> 33;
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

    /** True leaves every stormcap with the plain top, to compare the terrain without the horn (test hook). */
    static volatile boolean hornsOff;

    /** Drops the shared shapes, so the next ask works them out again (test hook). */
    static void forgetShapes() {
        SHARED.forget();
    }

    /** About how many bytes the island's kept shape holds. */
    static long retainedBytes(IslandLayout l) {
        return shape(l).retainedBytes();
    }

    // ---- terrain ---------------------------------------------------------------------------------------------

    /** Reach {@code reach} at column (x, z)'s heading from the centre column, between the two kept headings round it. */
    private static double reachAt(float[] reach, int dx, int dz) {
        double f = Math.atan2(dz, dx) * (HEADINGS / (Math.PI * 2.0));
        if (f < 0.0) {
            f += HEADINGS;
        }
        int i = (int) f;
        double w = f - i;
        float lo = reach[i % HEADINGS];
        float hi = reach[(i + 1) % HEADINGS];
        return Math.min(lo * (1.0 - w) + hi * w, NOTCH_SLACK * (w < 0.5 ? lo : hi));
    }

    /** Column (x, z)'s block share: its block distance from the centre column over the island's reach at its heading. */
    private static double blockShare(Shape s, int x, int z) {
        int dx = x - s.cx;
        int dz = z - s.cz;
        if (dx == 0 && dz == 0) {
            return 0.0;
        }
        return Math.hypot(dx, dz) / reachAt(s.reach, dx, dz);
    }

    /**
     * The horn's share at column (x, z): 1 on the level top (by block distance, so the spire's foot stands level
     * wherever the outline pulls in), falling as (1 - t)^HORN_POW to 0 at the horn's foot, block share HORN_NORM along
     * the column's heading and never under MIN_FLANK blocks past the level top. t runs from the level top's edge to the
     * foot.
     */
    private static double horn(Shape s, int x, int z) {
        int dx = x - s.cx;
        int dz = z - s.cz;
        double r = Math.hypot(dx, dz);
        if (r <= LEVEL_R) {
            return 1.0;
        }
        // Past every heading's foot, the outer half of the island, without reading the heading.
        if (r >= s.hornOut) {
            return 0.0;
        }
        return hornAlong(s, dx, dz, r);
    }

    /** {@link #horn} past the level top, column (dx, dz) from the centre column, r blocks from it, from its heading. */
    private static double hornAlong(Shape s, int dx, int dz, double r) {
        double foot = Math.max(HORN_NORM * reachAt(s.hornReach, dx, dz), LEVEL_R + MIN_FLANK);
        if (r >= foot) {
            return 0.0;
        }
        return Math.pow(1.0 - (r - LEVEL_R) / (foot - LEVEL_R), HORN_POW);
    }

    /** The horn's share at column (x, z) of {@code l} (see {@link #horn}). */
    static double hornShare(IslandLayout l, int x, int z) {
        return horn(shape(l), x, z);
    }

    /** {@link #hornShare} read from the heading on every column past the level top, for comparison (test hook). */
    static double hornShareAlong(IslandLayout l, int x, int z) {
        Shape s = shape(l);
        double r = Math.hypot(x - s.cx, z - s.cz);
        return r <= LEVEL_R ? 1.0 : hornAlong(s, x - s.cx, z - s.cz, r);
    }

    /** The top at column (x, z) over plain top {@code plain}: drawn up to the level top. */
    private static double raise(Shape s, int x, int z, double plain) {
        double f = horn(s, x, z);
        if (f <= 0.0) {
            return plain;
        }
        double summit = s.peak + PLANE;
        return Math.min(summit, plain + (summit - plain) * f);
    }

    /**
     * Top thickness of a stormcap at block column (x, z): the plain top with plain steps, drawn up inside HORN_NORM to the
     * level top a plane PLANE over the peak, never over it.
     */
    static double top(IslandLayout l, double smoothHoriz, double macroNoise, double topSurfaceNoise, int x, int z) {
        double plain = SpireIsland.plainTop(l, smoothHoriz, macroNoise, topSurfaceNoise, x, z);
        return hornsOff ? plain : raise(shape(l), x, z, plain);
    }

    /** {@link #top} at block column (x, z), reading the warp and the noise itself. */
    private static double designedTop(IslandLayout l, Shape s, int x, int z) {
        double n = OutlineGrid.normAt(l, x, z);
        double plain = SpireIsland.plainTop(l, Math.cos(Math.min(1.0, n) * (Math.PI / 2.0)),
                IslandVolume.surfaceNoise2D(x, z), IslandSurface.topSurfaceNoise(x, z), x, z);
        return raise(s, x, z, plain);
    }

    /**
     * The ground's top thickness at block column (x, z) as the terrain lays it: the top at the four density corners
     * round the column, interpolated across, since the density there is about the distance to the top. On the horn's
     * flank and at a plain step the designed top of the column itself can stand blocks off it. NaN where the corners'
     * tops spread more than TRUNK_SLOPE: on ground that steep the interpolated top is not the terrain's either.
     */
    private static double groundAt(IslandLayout l, Shape s, int x, int z) {
        int x0 = Math.floorDiv(x, OutlineGrid.GRID) * OutlineGrid.GRID;
        int z0 = Math.floorDiv(z, OutlineGrid.GRID) * OutlineGrid.GRID;
        double tx = (x - x0) / (double) OutlineGrid.GRID;
        double tz = (z - z0) / (double) OutlineGrid.GRID;
        int g = OutlineGrid.GRID;
        double t00 = designedTop(l, s, x0, z0);
        double t01 = designedTop(l, s, x0, z0 + g);
        double t10 = designedTop(l, s, x0 + g, z0);
        double t11 = designedTop(l, s, x0 + g, z0 + g);
        double spread = Math.max(Math.max(t00, t01), Math.max(t10, t11))
                - Math.min(Math.min(t00, t01), Math.min(t10, t11));
        if (spread > TRUNK_SLOPE) {
            return Double.NaN;
        }
        double near = t00 + tx * (t10 - t00);
        double far = t01 + tx * (t11 - t01);
        return near + tz * (far - near);
    }

    /**
     * The horn's columns of body column (x, z) of {@code l}: full density through their middle, since under a top this
     * tall the plain profile falls under the body noise a few blocks down; the level top and the ring round it calm,
     * so the summit's top block is the designed one.
     */
    static void shapeColumn(IslandVolume.ColumnContrib c, IslandLayout l, int x, int z) {
        if (hornsOff) {
            return;
        }
        Shape s = shape(l);
        double calm = LEVEL_R + 2.0;
        int dx = x - s.cx;
        int dz = z - s.cz;
        boolean summit = dx * dx + dz * dz < calm * calm;
        if (!summit && horn(s, x, z) <= 0.0) {
            return;
        }
        c.deepRamp = 1.0;
        if (summit) {
            c.setNoiseScale(Math.min(c.noiseScale, SUMMIT_NOISE));
        }
    }

    /**
     * True where no carver may cut on stormcap {@code l}: the rock under the spire, the 9 by 9 columns round the centre
     * from GUARD_DEPTH under the foot up, so no cave opens under the collar.
     */
    static boolean keepsCarversOut(IslandLayout l, int x, int y, int z) {
        Shape s = shape(l);
        return Math.abs(x - s.cx) <= GUARD_HALF && Math.abs(z - s.cz) <= GUARD_HALF && y > s.footY - GUARD_DEPTH
                && y <= s.footY + COLLAR;
    }

    // ---- the spire -------------------------------------------------------------------------------------------

    /** The spire's bounds: min x, y, z, then max x, y, z, every block included (the collar's sunk rows too). */
    public static int[] spireBox(IslandLayout l) {
        return shape(l).box.clone();
    }

    /** The summit's top block under the spire's axis, as {x, y, z}: the collar's visible rows stand on it. */
    public static int[] spireFoot(IslandLayout l) {
        Shape s = shape(l);
        return new int[] {s.cx, s.footY, s.cz};
    }

    /**
     * The spire's block at (x, y, z), or null: tuff bricks 5 by 5 from COLLAR_SINK under the foot to COLLAR over it;
     * over them the copper, a plus three wide for its lowest plusRows rows and one wide above, in four bands from
     * oxidised at the foot to plain at the tip; the lightning rod on top.
     */
    public static BlockState spireBlock(IslandLayout l, int x, int y, int z) {
        Shape s = shape(l);
        int dx = x - s.cx;
        int dz = z - s.cz;
        if (Math.abs(dx) > COLLAR_HALF || Math.abs(dz) > COLLAR_HALF) {
            return null;
        }
        int dy = y - s.footY;
        if (dy >= -COLLAR_SINK && dy <= COLLAR) {
            return COLLAR_BLOCK;
        }
        int row = dy - COLLAR - 1;
        if (row < 0 || row > s.spireH) {
            return null;
        }
        if (row == s.spireH) {
            return dx == 0 && dz == 0 ? ROD : null;
        }
        boolean axis = dx == 0 && dz == 0;
        boolean arm = Math.abs(dx) + Math.abs(dz) == 1 && row < s.plusRows;
        return axis || arm ? COPPER[row * COPPER.length / s.spireH] : null;
    }

    // ---- trunks ----------------------------------------------------------------------------------------------

    /** The trunk sites as x, z, height over the ground, three ints each. */
    public static int[] trunkSites(IslandLayout l) {
        int[] s = shape(l).sites;
        int n = s.length / SITE_STRIDE;
        int[] out = new int[n * 3];
        for (int i = 0; i < n; i++) {
            out[3 * i] = s[i * SITE_STRIDE];
            out[3 * i + 1] = s[i * SITE_STRIDE + 1];
            out[3 * i + 2] = s[i * SITE_STRIDE + 2];
        }
        return out;
    }

    /** Each trunk's bounds, its stubs included: min x, y, z, then max x, y, z, six ints each. */
    public static int[] trunkBoxes(IslandLayout l) {
        int[] s = shape(l).sites;
        int n = s.length / SITE_STRIDE;
        int[] out = new int[n * 6];
        for (int i = 0; i < n; i++) {
            int o = i * SITE_STRIDE;
            out[6 * i] = s[o] - 1;
            out[6 * i + 1] = s[o + 3];
            out[6 * i + 2] = s[o + 1] - 1;
            out[6 * i + 3] = s[o] + 1;
            out[6 * i + 4] = s[o + 4];
            out[6 * i + 5] = s[o + 1] + 1;
        }
        return out;
    }

    /**
     * A trunk's block at (x, y, z), or null: an upright dark oak log from under the ground to the trunk's top,
     * or a stub lying out from it. A trunk whose column another island holds is left out.
     */
    public static BlockState trunkBlock(IslandLayout l, int x, int y, int z) {
        int[] s = shape(l).sites;
        for (int o = 0; o < s.length; o += SITE_STRIDE) {
            int sx = s[o];
            int sz = s[o + 1];
            if (Math.abs(x - sx) > 1 || Math.abs(z - sz) > 1 || y < s[o + 3] || y > s[o + 4]) {
                continue;
            }
            BlockState found = null;
            if (x == sx && z == sz) {
                found = LOG_Y;
            } else {
                for (int k = 5; k <= 6 && found == null; k++) {
                    int stub = s[o + k];
                    if (stub < 0) {
                        continue;
                    }
                    int[] side = SIDES[stub / STUB_DIR];
                    if (x == sx + side[0] && z == sz + side[1] && y == s[o + 3] + stub % STUB_DIR) {
                        found = side[0] != 0 ? LOG_X : LOG_Z;
                    }
                }
            }
            if (found != null) {
                return HoneycombIsland.ownColumn(l, sx, sz) ? found : null;
            }
        }
        return null;
    }

    /**
     * True where the spire or a trunk may take a block holding {@code there}: air, a snow layer, a plant or leaves, or
     * island ground or rock (the scorch's own blocks included). Never fluid or a block holding contents.
     */
    public static boolean replaces(BlockState there) {
        if (there.isAir() || there.is(Blocks.SNOW)) {
            return true;
        }
        if (!there.getFluidState().isEmpty() || there.hasBlockEntity()) {
            return false;
        }
        return RootedIsland.treeReplaces(there) || there.is(BlockTags.BASE_STONE_OVERWORLD) || there.is(BlockTags.DIRT)
                || there.is(BlockTags.SAND) || there.is(BlockTags.TERRACOTTA) || there.is(Blocks.GRAVEL)
                || there.is(Blocks.BASALT) || there.is(Blocks.BLACKSTONE) || there.is(Blocks.SNOW_BLOCK)
                || there.is(Blocks.SANDSTONE) || there.is(Blocks.RED_SANDSTONE);
    }

    // ---- paint -----------------------------------------------------------------------------------------------

    /**
     * True on the scorched columns of stormcap {@code l}: block share under SCORCH_NORM, moved by noise, and every column
     * the horn raises (where a short reach holds the horn's foot out at LEVEL_R + MIN_FLANK, past the scorch's edge).
     */
    public static boolean scorchedAt(IslandLayout l, int x, int z) {
        Shape s = shape(l);
        return scorched(blockShare(s, x, z), x, z) || horn(s, x, z) > 0.0;
    }

    private static boolean scorched(double share, int x, int z) {
        return share < SCORCH_NORM + SCORCH_WOBBLE * FastNoise.noise2D(x * 0.03, z * 0.03, 1601);
    }

    /** One scorched column of a stormcap: on the horn or on the lower ground round it. */
    public static final class Column {
        private final long hash;
        private final boolean horn;

        private Column(long hash, boolean horn) {
            this.hash = hash;
            this.horn = horn;
        }

        /** Layers painted from the top block down. */
        public int layers() {
            return horn ? HORN_LAYERS : TOP_LAYERS;
        }

        /**
         * The block at height y, {@code depth} under the top block: on the horn basalt and blackstone with tuff in
         * patches, on the lower ground coarse dirt and blackstone with tuff in patches; gravel in patches on the top
         * block only, so a painted block is always under it. Null under the painted layers.
         */
        public BlockState blockAt(int x, int y, int z, int depth) {
            if (depth < 0 || depth >= layers()) {
                return null;
            }
            double patch = FastNoise.noise2D(x * 0.09, z * 0.09, 1603);
            if (depth == 0 && patch > (horn ? 0.45 : 0.3)) {
                return GRAVEL;
            }
            if (patch < -0.35) {
                return TUFF;
            }
            int roll = (int) Math.floorMod(WallOres.hash(hash ^ 0x3C6EF372FE94F82BL, x, y, z), 100L);
            if (horn) {
                return roll < 45 ? BASALT : BLACKSTONE;
            }
            return roll < 60 ? COARSE_DIRT : BLACKSTONE;
        }

        /** {@link #blockAt}, with blackstone for gravel where the block under it is not ground the paint makes solid. */
        public BlockState onGround(int x, int y, int z, int depth, boolean groundUnder) {
            BlockState b = blockAt(x, y, z, depth);
            return b == GRAVEL && !groundUnder ? BLACKSTONE : b;
        }
    }

    /** The scorched column (x, z) of {@code l}, or null where it is not scorched. */
    public static Column scorchColumn(IslandLayout l, int x, int z) {
        Shape s = shape(l);
        double share = blockShare(s, x, z);
        boolean horn = share < HORN_NORM || horn(s, x, z) > 0.0;
        if (!horn && !scorched(share, x, z)) {
            return null;
        }
        return new Column(l.cellHash, horn);
    }

    /** The scorch's block at (x, y, z), {@code depth} under the top block, or null to leave it. */
    public static BlockState blockFor(IslandLayout l, int x, int y, int z, int depth) {
        Column c = scorchColumn(l, x, z);
        return c == null ? null : c.blockAt(x, y, z, depth);
    }
}
