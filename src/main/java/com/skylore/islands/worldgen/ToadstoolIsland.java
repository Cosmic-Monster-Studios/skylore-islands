package com.skylore.islands.worldgen;

import com.skylore.islands.worldgen.density.CellularIslandDensityFunction.IslandLayout;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.HugeMushroomBlock;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Toadstool islands: the island a wide mushroom cap on a narrow stalk, the cap's rim hanging down as a lip.
 *
 * <p>The top is a low dome from {@link #DOME_SHARE} of the plain island's height at the centre down to {@link #RIM_TOP}
 * at the rim, over a flat underside at {@link #GILL_DY}; the outer blocks of the cap hang {@link #LIP_DROP} lower as a
 * lip. Under it the stalk stands {@link #stalkDepth} deep, with a bulb round its foot. The underside is mushroom pores,
 * with paler gills running out from the stalk and shroomlight set along them.
 *
 * <p>Sizes are block distances, not warped ones (the warp stretches those by up to about three times): the stalk and
 * the gills are measured from the stalk's centre column, the lip in from the outline ({@link OutlineGrid}). Everything
 * derived from the outline is worked out once per island ({@link Shape}). The terrain reads the top from {@link #top}
 * (through {@link IslandSurface#baseTop}) and the cap, stalk and bulb from {@link #shapeColumn}; the surface paint
 * reads the blocks from {@link #capColumn}; the decoration stands invisible lights round the stalk and the bulb
 * ({@link #lightAt}), since no sky light reaches under the cap.
 *
 * <p>Everything here is a pure function of the layout and the block position.
 */
public final class ToadstoolIsland {
    /** The stalk's radius is this share of the island's radius, and never under MIN_STALK blocks. */
    private static final double STALK_SHARE = 0.24;
    private static final double MIN_STALK = 12.0;
    /** The cap overhangs the stalk by at least this many blocks at every heading. */
    private static final double MIN_OVERHANG = 24.0;

    /**
     * The stalk's lowest block stands STALK_DEPTH_MIN to STALK_DEPTH_MIN + STALK_DEPTH_SPREAD - 1 under the altitude.
     */
    private static final int STALK_DEPTH_MIN = 85;
    private static final int STALK_DEPTH_SPREAD = 31;
    /** The underside's lowest block between the stalk and the lip, over the altitude. */
    public static final int GILL_DY = -10;
    /** How much lower the lip's lowest block hangs than the underside's. */
    public static final int LIP_DROP = 6;
    /** The top's block at the rim, over the altitude. */
    static final int RIM_TOP = -6;
    /** The dome stands DOME_SHARE of the plain island's height at the centre, falling off as smoothHoriz^DOME_POW. */
    private static final double DOME_SHARE = 0.3;
    private static final double DOME_POW = 1.5;
    /** The top carries this share of the plain top's surface noise, so the cap stays thin halfway out. */
    private static final double NOISE_SHARE = 0.2;
    /** The plain top's surface noise reaches at most this far either way (6.5 fine, half of 20 broad). */
    private static final double NOISE_MOST = 16.5;
    /** The cap is never under this many blocks thick. */
    private static final int CAP_MIN = 11;
    /**
     * The top and the underside are planes this far past their outermost block, nearly a block: the interpolated face
     * keeps that block where the planes stand still and gives no extra one where they move.
     */
    private static final double PLANE = 0.9;
    /** The lip hangs its full drop out to LIP_FULL blocks in from the outline and eases back by LIP_IN. */
    static final double LIP_FULL = 7.0;
    static final double LIP_IN = 11.0;
    /**
     * Columns this far in from the outline paint the cap's brown face: between the density corners the lip's outer
     * edge stands up to about two blocks in from the outline.
     */
    static final double LIP_FACE = 3.0;
    /**
     * The stalk's wall and the outline's edge are linear in the distance over SOFT blocks, one corner spacing, so the
     * corners either side of them put the interpolated face on its line.
     */
    private static final double SOFT = 4.0;
    /** The bulb flares BULB_OUT blocks past the stalk's wall over the stalk's lowest BULB_HEIGHT blocks. */
    private static final double BULB_OUT = 4.0;
    private static final int BULB_HEIGHT = 14;
    /** The stalk's centre may move up to this share of its radius from the island's to stand clear of the outline. */
    private static final double SHIFT_SHARE = 0.5;
    /**
     * The edge the outline's factor puts the cap's face on stands this far in from the outline, the middle of the last
     * body column: rounding between the density corners moves the face by up to about half a block either way, and so
     * it stays on the island's own columns, which the paint reaches.
     */
    private static final double INSET = 0.5;
    /**
     * The shell stays off a column with anything but the toadstool's own body this far round it: a block takes its
     * density from the corners up to a corner's width away, less a block for the nearest column on either side.
     */
    private static final int SHELL_CLEAR = 3;
    /** Satellites over a cap column are cut away from the cap's underside down to this many blocks under it. */
    private static final double SAT_CUT = 40.0;

    /**
     * Gills run from GILL_FROM blocks past the stalk's wall out to where the lip starts: past where the wall's corner
     * with the underside can fill blocks under GILL_DY ({@link Shape#byWall}), SOFT blocks and a cell's diagonal out.
     */
    private static final double GILL_FROM = SOFT + OutlineGrid.GRID * Math.sqrt(2.0);
    /**
     * Neighbouring gills are at least GILL_GAP blocks apart where they meet the lip, GILL_GAP_START where they start.
     */
    private static final double GILL_GAP = 5.0;
    private static final double GILL_GAP_START = 3.0;
    /** A gill shorter than this is left out. */
    private static final double GILL_MIN_LENGTH = 4.0;
    /** Headings sampled round the stalk when laying the gills out. */
    private static final int GILL_SCAN = 1440;
    /** About this many shroomlight per island. */
    private static final double GLOW_TARGET = 100.0;

    /** The stalk's skin is painted from SKIN_IN blocks inside its wall to SKIN_OUT outside it (the bulb's included). */
    private static final double SKIN_IN = 2.5;
    private static final double SKIN_OUT = 3.0;
    /** The skin's paint reaches this many blocks under the stalk's foot and over the bulb's top. */
    private static final int FOOT_SLACK = 2;
    /** Paint leaves this many layers of the top as the surface laid them. */
    static final int KEPT_TOP_LAYERS = 3;

    /**
     * No sky light reaches under the cap, so invisible light blocks stand in the air round the stalk and the bulb:
     * rings LIGHT_RISE blocks apart up the stalk from the bulb's lowest block, each ring's lights about LIGHT_ARC
     * blocks apart round it and every other ring turned half a spacing, LIGHT_OUT blocks out from the stalk's wall, or
     * BULB_LIGHT_OUT out from the bulb's face at the ring's height. Under the cap one more ring stands LIGHT_UNDER
     * blocks under the underside at the wall, clear of its filled corner, and an eave ring EAVE_UNDER under it EAVE_OUT
     * out from the wall, past the corner, for the underside near the stalk; both under the deepest the underside can
     * stand over their column, so where the lip's slope comes near the stalk they go down with it.
     */
    private static final int LIGHT_RISE = 4;
    private static final double LIGHT_ARC = 5.0;
    /**
     * The rings at the foot and under the cap, where the bulb's rim and the wall's filled corner turn their faces away
     * from the rest, stand closer round, this far apart.
     */
    private static final double TIGHT_ARC = 3.0;
    private static final double LIGHT_OUT = 2.0;
    private static final double BULB_LIGHT_OUT = 1.5;
    private static final int LIGHT_UNDER = 3;
    private static final int EAVE_UNDER = 2;
    private static final double EAVE_OUT = 5.0;
    /**
     * The bulb's noise lets its foot hang this many blocks under the stalk's lowest block; the lowest ring stands
     * there.
     */
    private static final int FOOT_DROP = 1;
    /** The lowest ring stands this far out from the wall, past the noise of the bulb's foot. */
    private static final double FOOT_LIGHT_OUT = 2.5;
    /** The stalk's lights reach this far past the bulb's radius, and the box swept for them as far. */
    private static final int LIGHT_BOX_OUT = 2;
    /** The lights' level, the brightest. */
    public static final int LIGHT_LEVEL = 15;

    private static final BlockState STEM = Blocks.MUSHROOM_STEM.defaultBlockState();
    private static final BlockState CAP_FACE = Blocks.BROWN_MUSHROOM_BLOCK.defaultBlockState();
    private static final BlockState PORES = Blocks.BROWN_MUSHROOM_BLOCK.defaultBlockState()
            .setValue(HugeMushroomBlock.UP, false).setValue(HugeMushroomBlock.DOWN, false)
            .setValue(HugeMushroomBlock.NORTH, false).setValue(HugeMushroomBlock.SOUTH, false)
            .setValue(HugeMushroomBlock.EAST, false).setValue(HugeMushroomBlock.WEST, false);
    private static final BlockState GLOW = Blocks.SHROOMLIGHT.defaultBlockState();

    private ToadstoolIsland() {
    }

    // ---- picking ---------------------------------------------------------------------------------------------

    /**
     * The stalk's radius in blocks. {@link #fits} judges it against the warped reach; the stalk itself stands round its
     * centre column in block space, where the warp would stretch a warped circle out of shape.
     */
    public static double stalkRadius(IslandLayout l) {
        return Math.max(MIN_STALK, STALK_SHARE * l.baseRadius);
    }

    /** True when the cap, where the outline comes nearest the centre, still overhangs the stalk by MIN_OVERHANG. */
    public static boolean fits(IslandLayout l) {
        return IslandType.minReach(l) >= stalkRadius(l) + MIN_OVERHANG;
    }

    /** How far under the altitude the stalk's lowest block stands: 85 to 115, from the island's hash. */
    public static int stalkDepth(IslandLayout l) {
        return STALK_DEPTH_MIN + (int) Math.floorMod(mix(l.cellHash ^ 0x5DEECE66DL), (long) STALK_DEPTH_SPREAD);
    }

    // ---- shape -----------------------------------------------------------------------------------------------

    /** What the island's stalk, lip and gills depend on, worked out once per island. Never written after. */
    static final class Shape {
        final int altitude;
        /** The island's hash, which picks the lit gill columns. */
        final long hash;
        /** The block column at the stalk's centre. */
        final int cx;
        final int cz;
        final double stalkR;
        final double bulbR;
        final int stalkDepth;
        /** The dome's height over the altitude at the centre, before noise. */
        final double domeTop;
        /** The highest the top can stand over the altitude, noise and steps included. */
        final int topMost;
        /** Block distance in from the outline. */
        final OutlineGrid outline;
        /**
         * The gills' headings from the stalk's centre, ascending in [-pi, pi), and where each ends along its heading.
         */
        final float[] gillHeading;
        final float[] gillEnd;
        /** The share of gill columns lit with shroomlight. */
        final double glowRate;

        Shape(IslandLayout l) {
            altitude = l.altitude;
            hash = l.cellHash;
            stalkR = stalkRadius(l);
            bulbR = stalkR + BULB_OUT;
            stalkDepth = stalkDepth(l);
            domeTop = DOME_SHARE * IslandSurface.plainIslandHeight(l);
            topMost = (int) Math.ceil(domeTop + PLANE + NOISE_SHARE * NOISE_MOST) + 2;
            long[] c = com.skylore.islands.worldgen.IslandLayout.unwarp(l.centerX, l.centerZ);
            OutlineGrid.Trace o = new OutlineGrid.Trace(l, (int) c[0], (int) c[1]);
            outline = o.grid();

            // The stalk's centre: the island's own column unless the outline comes nearer it than the stalk plus its
            // overhang, then of the columns within SHIFT_SHARE of the stalk's radius the one standing clearest of the
            // outline (the nearest to the island's centre of those as clear).
            double want = stalkR + MIN_OVERHANG;
            int shift = (int) Math.floor(SHIFT_SHARE * stalkR);
            int bx = (int) c[0];
            int bz = (int) c[1];
            double best = Math.min(want, o.clearance(bx, bz));
            double bestOff = 0.0;
            if (best < want) {
                for (int dx = -shift; dx <= shift; dx++) {
                    for (int dz = -shift; dz <= shift; dz++) {
                        double off = Math.hypot(dx, dz);
                        if (off > shift) {
                            continue;
                        }
                        double clear = Math.min(want, o.clearance(c[0] + dx, c[1] + dz));
                        if (clear > best + 1e-9 || clear > best - 1e-9 && off < bestOff) {
                            best = clear;
                            bestOff = off;
                            bx = (int) c[0] + dx;
                            bz = (int) c[1] + dz;
                        }
                    }
                }
            }
            cx = bx;
            cz = bz;

            // The gills, laid round the stalk: walking the headings from one of the island's own, a gill wherever it
            // stands GILL_GAP_START from the last one where they start and GILL_GAP from it where they meet the lip
            // (and as far from the first, coming round), and is GILL_MIN_LENGTH long or more.
            double start = stalkR + GILL_FROM;
            double minTurn = GILL_GAP_START / start;
            double[] ends = new double[GILL_SCAN];
            for (int i = 0; i < GILL_SCAN; i++) {
                ends[i] = lipAlong(Math.cos(angleOf(i)), Math.sin(angleOf(i)), start, o.reach + 1.0);
            }
            int from = (int) Math.floorMod(mix(l.cellHash ^ 0x3C6EF372FE94F82AL), (long) GILL_SCAN);
            float[] heads = new float[GILL_SCAN];
            float[] lens = new float[GILL_SCAN];
            int n = 0;
            double firstA = 0.0;
            double firstX = 0.0;
            double firstZ = 0.0;
            double lastA = 0.0;
            double lastX = 0.0;
            double lastZ = 0.0;
            for (int k = 0; k < GILL_SCAN; k++) {
                int i = (from + k) % GILL_SCAN;
                if (ends[i] - start < GILL_MIN_LENGTH) {
                    continue;
                }
                double a = angleOf(from) + k * (2.0 * Math.PI / GILL_SCAN);
                double px = Math.cos(a) * ends[i];
                double pz = Math.sin(a) * ends[i];
                if (n > 0 && (a - lastA < minTurn || Math.hypot(px - lastX, pz - lastZ) < GILL_GAP
                        || firstA + 2.0 * Math.PI - a < minTurn || Math.hypot(px - firstX, pz - firstZ) < GILL_GAP)) {
                    continue;
                }
                if (n == 0) {
                    firstA = a;
                    firstX = px;
                    firstZ = pz;
                }
                lastA = a;
                lastX = px;
                lastZ = pz;
                heads[n] = (float) angleOf(i);
                lens[n] = (float) ends[i];
                n++;
            }
            Integer[] order = new Integer[n];
            for (int i = 0; i < n; i++) {
                order[i] = i;
            }
            java.util.Arrays.sort(order, (p, q) -> Float.compare(heads[p], heads[q]));
            gillHeading = new float[n];
            gillEnd = new float[n];
            for (int i = 0; i < n; i++) {
                gillHeading[i] = heads[order[i]];
                gillEnd[i] = lens[order[i]];
            }

            // Every gill column, counted once, for a rate that lights about GLOW_TARGET of them.
            long columns = 0;
            for (int g = 0; g < n; g++) {
                double ux = Math.cos(gillHeading[g]);
                double uz = Math.sin(gillHeading[g]);
                boolean alongX = Math.abs(ux) >= Math.abs(uz);
                double ratio = alongX ? uz / ux : ux / uz;
                double major = alongX ? ux : uz;
                int last = (int) Math.ceil(gillEnd[g] + 1.0);
                for (int m = 0; m <= last; m++) {
                    int a = major >= 0 ? m : -m;
                    int b = (int) Math.floor(a * ratio + 0.5);
                    int dx = alongX ? a : b;
                    int dz = alongX ? b : a;
                    if (gillOf(this, dx, dz) == g) {
                        columns++;
                    }
                }
            }
            glowRate = columns == 0 ? 0.0 : Math.min(1.0, GLOW_TARGET / columns);
        }

        /** The heading of scan index {@code i}, in [-pi, pi). */
        private static double angleOf(int i) {
            return -Math.PI + i * (2.0 * Math.PI / GILL_SCAN);
        }

        /**
         * How far from the stalk's centre along (ux, uz), from {@code start} out, the underside stays flat ({@link
         * #clearOfLip}): where a gill along it meets the lip.
         */
        private double lipAlong(double ux, double uz, double start, double most) {
            double t = start;
            while (t < most && clearOfLip((int) Math.floor(cx + 0.5 + ux * t), (int) Math.floor(cz + 0.5 + uz * t))) {
                t += 0.5;
            }
            return t - 0.5;
        }

        /**
         * True when every density corner column round column (x, z), the four of the cell holding it, stands LIP_IN or
         * more in from the outline: the interpolated underside there is flat at GILL_DY, none of it pulled down
         * towards the lip's slope.
         */
        boolean clearOfLip(int x, int z) {
            int x0 = Math.floorDiv(x, OutlineGrid.GRID) * OutlineGrid.GRID;
            int z0 = Math.floorDiv(z, OutlineGrid.GRID) * OutlineGrid.GRID;
            for (int i = 0; i <= OutlineGrid.GRID; i += OutlineGrid.GRID) {
                for (int k = 0; k <= OutlineGrid.GRID; k += OutlineGrid.GRID) {
                    if (outline.inDist(x0 + i, z0 + k) < LIP_IN) {
                        return false;
                    }
                }
            }
            return true;
        }

        /**
         * True when some density corner column round column (x, z) stands within SOFT blocks outside the stalk's wall
         * or inside it: under the cap such a corner carries the wall's side, which is higher there than the
         * underside's, so the interpolated corner between the wall and the underside can fill the column's blocks
         * under GILL_DY.
         */
        boolean byWall(int x, int z) {
            int x0 = Math.floorDiv(x, OutlineGrid.GRID) * OutlineGrid.GRID;
            int z0 = Math.floorDiv(z, OutlineGrid.GRID) * OutlineGrid.GRID;
            for (int i = 0; i <= OutlineGrid.GRID; i += OutlineGrid.GRID) {
                for (int k = 0; k <= OutlineGrid.GRID; k += OutlineGrid.GRID) {
                    if (Math.hypot(x0 + i - cx, z0 + k - cz) < stalkR + SOFT) {
                        return true;
                    }
                }
            }
            return false;
        }

        /**
         * The lowest the underside's lowest block can stand over column (x, z), over the altitude: the deepest of the
         * undersides at the four density corner columns of its cell, between which the terrain interpolates it.
         */
        int deepestUnder(int x, int z) {
            int x0 = Math.floorDiv(x, OutlineGrid.GRID) * OutlineGrid.GRID;
            int z0 = Math.floorDiv(z, OutlineGrid.GRID) * OutlineGrid.GRID;
            double most = 0.0;
            for (int i = 0; i <= OutlineGrid.GRID; i += OutlineGrid.GRID) {
                for (int k = 0; k <= OutlineGrid.GRID; k += OutlineGrid.GRID) {
                    most = Math.max(most, belly(outline.inDist(x0 + i, z0 + k)));
                }
            }
            return -(int) Math.ceil(most - PLANE);
        }

        /** The stalk bulb's highest block over the altitude. */
        int bulbTopDy() {
            return -stalkDepth + BULB_HEIGHT - 1;
        }

        /** About how many bytes the shape holds: its fields, the distance grid and the gills. */
        long retainedBytes() {
            return 16 + 4L * 5 + 8L * 5 + outline.retainedBytes() + 16 + 4L * gillHeading.length + 16
                    + 4L * gillEnd.length;
        }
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

    /** Drops the shared shapes, so the next ask works them out again (test hook). */
    static void forgetShapes() {
        SHARED.forget();
    }

    /** About how many bytes the island's kept shape holds. */
    static long retainedBytes(IslandLayout l) {
        return shape(l).retainedBytes();
    }

    /** The block column at the stalk's centre, as {x, z}. */
    static int[] stalkCentre(IslandLayout l) {
        Shape s = shape(l);
        return new int[] {s.cx, s.cz};
    }

    /** How far the bulb reaches from the stalk's centre, in blocks. */
    static double bulbRadius(IslandLayout l) {
        return shape(l).bulbR;
    }

    /** Block distance in from the outline to column (x, z), negative past it. */
    static double inDist(IslandLayout l, int x, int z) {
        return shape(l).outline.inDist(x, z);
    }

    /** How many gills the island has. */
    static int gillCount(IslandLayout l) {
        return shape(l).gillHeading.length;
    }

    /** The heading of gill {@code i} from the stalk's centre. */
    static double gillHeading(IslandLayout l, int i) {
        return shape(l).gillHeading[i];
    }

    /**
     * The gill block column (dx, dz) from the stalk's centre is on, or -1: of the two gills either side of its heading
     * the nearer, when the column is the nearest one to that gill's line across it (one column per step along the
     * line's longer axis), lies between the gill's start and its end, and has the flat underside there.
     */
    private static int gillOf(Shape s, int dx, int dz) {
        int n = s.gillHeading.length;
        if (n == 0 || dx == 0 && dz == 0) {
            return -1;
        }
        double a = Math.atan2(dz, dx);
        float[] h = s.gillHeading;
        int hi = java.util.Arrays.binarySearch(h, (float) a);
        hi = hi >= 0 ? hi : -hi - 1;
        int lo = (hi - 1 + n) % n;
        hi %= n;
        double toLo = Math.abs(Math.IEEEremainder(a - h[lo], 2.0 * Math.PI));
        double toHi = Math.abs(Math.IEEEremainder(a - h[hi], 2.0 * Math.PI));
        int g = toLo <= toHi ? lo : hi;
        double ux = Math.cos(h[g]);
        double uz = Math.sin(h[g]);
        double t = dx * ux + dz * uz;
        if (t < s.stalkR + GILL_FROM || t > s.gillEnd[g]) {
            return -1;
        }
        double v = Math.abs(ux) >= Math.abs(uz) ? dz - dx * uz / ux : dx - dz * ux / uz;
        if (v <= -0.5 || v > 0.5) {
            return -1;
        }
        return s.clearOfLip(s.cx + dx, s.cz + dz) ? g : -1;
    }

    /** True on a gill's columns, between the stalk and the lip. */
    public static boolean gillAt(IslandLayout l, int x, int z) {
        Shape s = shape(l);
        return gillOf(s, x - s.cx, z - s.cz) >= 0;
    }

    // ---- terrain ---------------------------------------------------------------------------------------------

    /**
     * The lip's share of its drop at {@code in} blocks in from the outline: all of it to LIP_FULL, none from LIP_IN.
     */
    private static double lip(double in) {
        return Math.max(0.0, Math.min(1.0, (LIP_IN - in) / (LIP_IN - LIP_FULL)));
    }

    /**
     * The cap's underside, as a plane PLANE under its lowest block, under the altitude at {@code in} from the outline.
     */
    private static double belly(double in) {
        return -GILL_DY + PLANE + LIP_DROP * lip(in);
    }

    /**
     * Top thickness of a toadstool at block column (x, z): a low dome from DOME_SHARE of the plain island's height at
     * the centre to RIM_TOP at the rim, with a share of the plain top's surface noise and plain steps, never under
     * CAP_MIN blocks over the underside.
     */
    static double top(IslandLayout l, double smoothHoriz, double macroNoise, double topSurfaceNoise, int x, int z) {
        Shape s = shape(l);
        double dome = RIM_TOP + PLANE + (s.domeTop - RIM_TOP) * Math.pow(smoothHoriz, DOME_POW)
                + NOISE_SHARE * (topSurfaceNoise + 0.5 * macroNoise) * smoothHoriz;
        dome = IslandSurface.applySteps(l, x, z, dome, smoothHoriz);
        return Math.max(dome, CAP_MIN - 1 + 2.0 * PLANE - belly(s.outline.inDist(x, z)));
    }

    /**
     * The cap, stalk and bulb at body column (x, z) of {@code l}. Every column carries full density through its middle
     * and no noise, so the thin cap never holes and its underside is flat; the cap's belly is its underside, the
     * stalk's its foot. The bulb is one more body on the column, and the stalk's wall, the cap's corner on it and the
     * outline's edge are cut by {@link Cap}.
     */
    static void shapeColumn(IslandVolume.ColumnContrib c, IslandLayout l, int x, int z, IslandLayout[] nearby,
            int nearbyCount) {
        Shape s = shape(l);
        double in = s.outline.inDist(x, z);
        double r = Math.hypot(x - s.cx, z - s.cz);
        double belly = belly(in);
        c.deepRamp = 1.0;
        c.setNoiseScale(0.0);
        boolean stalk = r < s.stalkR + SOFT;
        c.bottomBase = stalk ? s.stalkDepth + PLANE : belly;
        c.maxBottom = c.bottomBase;
        if (r < s.bulbR && c.satCount < c.sats.length) {
            // Full height inside the wall, rounding off to nothing BULB_OUT past it; its lowest block the stalk's.
            double out = Math.max(0.0, r - s.stalkR) / BULB_OUT;
            double half = 0.5 * BULB_HEIGHT * Math.sqrt(Math.cos(Math.min(1.0, out) * (Math.PI / 2.0)));
            IslandVolume.ColumnSat bulb = new IslandVolume.ColumnSat();
            bulb.smooth = 1.0;
            bulb.top = half;
            bulb.bot = half;
            bulb.yOffset = -s.stalkDepth + 0.5 * BULB_HEIGHT - 0.5;
            c.sats[c.satCount++] = bulb;
        }
        double side = stalk && r > s.stalkR - SOFT ? (s.stalkR - r) / SOFT : Double.NaN;
        // The outline's factor only pairs with the shell past it: where something else stands too near for one, the
        // column keeps the plain edge against what is there.
        boolean shaped = in < SOFT
                && OutlineGrid.clearOfOthers(l, x, z, nearby, nearbyCount, SHELL_CLEAR + (int) SOFT, 2);
        c.chamber = new Cap(belly, side, shaped ? Math.max(0.0, in - INSET) / SOFT : Double.NaN);
    }

    /**
     * The rim's shell: a column off the body within SOFT blocks of toadstool {@code l}'s outline holds no rock, but
     * carries the rim's shape (its top, its lip's underside) times its distance out over SOFT, never over 0, where it
     * would otherwise be a flat -1. The body's columns near the outline carry the same shape times their distance in,
     * so between the density corners the cap's edge stands on the outline itself, not on whichever row of corners is
     * the last on the body. Returns false, leaving the contribution as it was, further out, and where anything else
     * stands near enough for the shell to reach its blocks (see {@link OutlineGrid#clearOfOthers}).
     */
    static boolean shellColumn(IslandVolume.ColumnContrib c, IslandLayout l, int x, int z, IslandLayout[] nearby,
            int nearbyCount) {
        if (shellsOff) {
            return false;
        }
        Shape s = shape(l);
        double in = s.outline.inDist(x, z);
        if (in <= -SOFT || !OutlineGrid.clearOfOthers(l, x, z, nearby, nearbyCount, SHELL_CLEAR, 1)) {
            return false;
        }
        double belly = belly(in);
        c.onBody = true;
        c.normDist = 1.0;
        c.smoothHoriz = 0.0;
        c.topThickness = CAP_MIN - 1 + 2.0 * PLANE - belly;
        c.bottomBase = belly;
        c.maxBottom = belly;
        c.deepRamp = 1.0;
        c.setNoiseScale(0.0);
        c.chamber = new Cap(belly, Double.NaN, Math.max(-SOFT, Math.min(0.0, in - INSET)) / SOFT);
        return true;
    }

    /** True leaves every toadstool without its rim shell, for comparing the terrain without it (test hook). */
    static volatile boolean shellsOff;

    /**
     * One column's cut. Near the stalk's wall the body under the cap is the wall's side (linear in the distance to it,
     * one per SOFT blocks), the cap over it the underside's (one per FADE_BLOCKS), the higher of the two, so the wall
     * stands on its radius and meets the underside in a sharp corner. Within SOFT blocks of the outline, inside and
     * out, the whole column is multiplied by its distance in over SOFT (the shell's, past the outline, is negative),
     * and where both are negative the product is turned: the cap's edge stands on the outline, and no rock reaches past
     * it.
     *
     * <p>Satellites and islets over the column are cut away under the cap's underside, so none hangs under the lip.
     */
    static final class Cap extends GeodeIsland.Chamber {
        private final double belly;
        private final double side;
        private final double rim;

        Cap(double belly, double side, double rim) {
            this.belly = belly;
            this.side = side;
            this.rim = rim;
            carveHoriz = Double.POSITIVE_INFINITY;
            crackHoriz = Double.POSITIVE_INFINITY;
            crackFloorDy = Double.NEGATIVE_INFINITY;
            reachTopDy = Double.POSITIVE_INFINITY;
            reachBottomDy = Double.NEGATIVE_INFINITY;
        }

        /** Under the underside, down SAT_CUT blocks: the bulb, far under, is left whole. */
        @Override
        public double carveAt(double dy) {
            return dy >= -belly - SAT_CUT ? (dy + belly) / IslandVolume.FADE_BLOCKS : Double.POSITIVE_INFINITY;
        }

        @Override
        public double cut(double body, double dy) {
            double v = body;
            if (!Double.isNaN(side)) {
                v = Math.max(Math.min(body, (dy + belly) / IslandVolume.FADE_BLOCKS), Math.min(body, side));
            }
            if (Double.isNaN(rim)) {
                return v;
            }
            return v < 0.0 && rim < 0.0 ? -v * rim : v * rim;
        }
    }

    /**
     * True where no carver may cut on toadstool {@code l}: through the cap, from under the lip to over the top, outside
     * the stalk, so no cave holes the thin cap or its lip; and through the stalk's and the bulb's skin, as far as their
     * paint reaches, so no cave opens their unpainted core to the air. A cave may still cut the stalk's core.
     */
    static boolean keepsCarversOut(IslandLayout l, int x, int y, int z) {
        Shape s = shape(l);
        int dy = y - s.altitude;
        double r = Math.hypot(x - s.cx, z - s.cz);
        if (dy >= GILL_DY - LIP_DROP - SOFT && dy <= s.topMost + SOFT && r >= s.stalkR) {
            return true;
        }
        if (r < s.stalkR - SKIN_IN || dy < -s.stalkDepth - FOOT_SLACK) {
            return false;
        }
        return r <= s.stalkR + SKIN_OUT ? dy < GILL_DY : r <= s.bulbR + SKIN_OUT && dy <= s.bulbTopDy() + FOOT_SLACK;
    }

    // ---- lights ----------------------------------------------------------------------------------------------

    /** The box the stalk's lights stand in, as {min x, min y, min z, max x, max y, max z}. */
    public static int[] lightBox(IslandLayout l) {
        Shape s = shape(l);
        int out = (int) Math.ceil(s.bulbR) + LIGHT_BOX_OUT;
        return new int[] {s.cx - out, s.altitude - s.stalkDepth - FOOT_DROP, s.cz - out, s.cx + out,
                s.altitude + GILL_DY - 1, s.cz + out};
    }

    /**
     * True where one of the stalk's lights stands: block (x, y, z) is on a ring's height and is the column nearest a
     * light of that ring, on the island's own column, inside {@link #lightBox}. The rings over the bulb stand out from
     * it, the rest out from the stalk.
     */
    public static boolean lightAt(IslandLayout l, int x, int y, int z) {
        Shape s = shape(l);
        int up = y - (s.altitude - s.stalkDepth - FOOT_DROP);
        int dy = y - s.altitude;
        double ring;
        int index;
        double arc = LIGHT_ARC;
        int under = dy >= GILL_DY - LIP_DROP - LIGHT_UNDER - 1 && dy <= GILL_DY - EAVE_UNDER ? s.deepestUnder(x, z)
                : Integer.MIN_VALUE;
        if (dy == under - EAVE_UNDER) {
            ring = s.stalkR + EAVE_OUT;
            index = 1;
            arc = TIGHT_ARC;
        } else if (dy == under - LIGHT_UNDER) {
            ring = s.stalkR + LIGHT_OUT;
            index = 0;
            arc = TIGHT_ARC;
        } else if (up >= 0 && up % LIGHT_RISE == 0 && dy <= GILL_DY - LIGHT_UNDER - LIGHT_RISE / 2) {
            ring = up == 0 ? s.stalkR + FOOT_LIGHT_OUT
                    : dy <= s.bulbTopDy() ? bulbFace(s, dy) + BULB_LIGHT_OUT : s.stalkR + LIGHT_OUT;
            index = up / LIGHT_RISE;
            arc = dy <= s.bulbTopDy() ? TIGHT_ARC : LIGHT_ARC;
        } else {
            return false;
        }
        double r = Math.hypot(x - s.cx, z - s.cz);
        if (Math.abs(r - ring) > 1.0 || r > s.bulbR + LIGHT_BOX_OUT) {
            return false;
        }
        int n = (int) Math.ceil(2.0 * Math.PI * ring / arc);
        double turn = index % 2 == 0 ? 0.0 : 0.5;
        double a = Math.atan2(z - s.cz, x - s.cx) * n / (2.0 * Math.PI) - turn;
        double at = (Math.rint(a) + turn) * 2.0 * Math.PI / n;
        if (Math.floor(s.cx + 0.5 + ring * Math.cos(at)) != x || Math.floor(s.cz + 0.5 + ring * Math.sin(at)) != z) {
            return false;
        }
        IslandLayout own = com.skylore.islands.worldgen.IslandLayout.layoutContaining(x, z);
        return own != null && own.cellX == l.cellX && own.cellZ == l.cellZ;
    }

    /**
     * How far the bulb's face stands from the stalk's centre at {@code dy}: the stalk's wall over and under the bulb,
     * and between them where the bulb's half height, rounding off as the square root of a cosine over BULB_OUT blocks
     * past the wall (see {@link #shapeColumn}), comes to the height's distance from its middle.
     */
    private static double bulbFace(Shape s, int dy) {
        double half = 0.5 * BULB_HEIGHT;
        double off = Math.abs(dy - (-s.stalkDepth + half - 0.5)) / half;
        if (off >= 1.0) {
            return s.stalkR;
        }
        return s.stalkR + BULB_OUT * Math.acos(off * off) / (Math.PI / 2.0);
    }

    // ---- paint -----------------------------------------------------------------------------------------------

    /** One column of a toadstool: its underside, and the stalk's skin or the lip's face where it has them. */
    public static final class Column {
        private final Shape s;
        private final double r;
        private final boolean lipFace;
        private final boolean gill;
        /** True where the wall's corner with the underside may fill blocks under GILL_DY: they are the stalk's. */
        private final boolean byWall;

        private Column(Shape s, int x, int z) {
            this.s = s;
            r = Math.hypot(x - s.cx, z - s.cz);
            lipFace = s.outline.inDist(x, z) < LIP_FACE;
            gill = gillOf(s, x - s.cx, z - s.cz) >= 0;
            byWall = s.byWall(x, z);
        }

        /** True on the lip's outer columns, whose cap is the brown face from its lowest block up to the top layers. */
        public boolean lipFace() {
            return lipFace;
        }

        /** True on the stalk's and the bulb's skin columns, whose stalk is painted from {@link #skinBottomY} up. */
        public boolean skin() {
            return r >= s.stalkR - SKIN_IN && r <= s.bulbR + SKIN_OUT;
        }

        /** The lowest y the skin's paint reaches: a little under the stalk's foot. */
        public int skinBottomY() {
            return s.altitude - s.stalkDepth - FOOT_SLACK;
        }

        /** The highest y of the column's stalk, under the cap's underside or over the bulb; MIN_VALUE off it. */
        public int skinTopY() {
            int dy = stalkTopDy();
            return dy == Integer.MIN_VALUE ? dy : s.altitude + dy;
        }

        private int stalkTopDy() {
            if (r <= s.stalkR + SKIN_OUT || byWall) {
                return GILL_DY - 1;
            }
            return r <= s.bulbR + SKIN_OUT ? s.bulbTopDy() + FOOT_SLACK : Integer.MIN_VALUE;
        }

        /**
         * The block at height y: stem on the stalk and the bulb; the cap's brown face on the lip's outer columns; on a
         * gill stem, or shroomlight on the underside's own block on lit columns; pores elsewhere.
         */
        public BlockState blockAt(int x, int y, int z) {
            int dy = y - s.altitude;
            if (dy <= stalkTopDy()) {
                return STEM;
            }
            if (lipFace) {
                return CAP_FACE;
            }
            if (gill) {
                return dy == GILL_DY && lit(s, x, z) ? GLOW : STEM;
            }
            return PORES;
        }
    }

    /** True on the gill columns lit with shroomlight: a hash of the column against the island's rate. */
    private static boolean lit(Shape s, int x, int z) {
        long h = mix((long) x * 0x9E3779B97F4A7C15L ^ (long) z * 0xC2B2AE3D27D4EB4FL ^ s.hash);
        return (h >>> 11) * 0x1.0p-53 < s.glowRate;
    }

    /** Column (x, z) of {@code l}, or null off its body: every body column has an underside to paint. */
    public static Column capColumn(IslandLayout l, int x, int z) {
        if (OutlineGrid.normAt(l, x, z) >= 1.0) {
            return null;
        }
        return new Column(shape(l), x, z);
    }
}
