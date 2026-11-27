package com.skylore.islands.worldgen;

import com.skylore.islands.worldgen.density.CellularIslandDensityFunction.IslandLayout;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.VineBlock;
import net.minecraft.world.level.block.state.BlockState;

import java.util.SplittableRandom;

/**
 * Archway islands: a gap cut straight through the island along {@link #heading} splits it into two low lobes, and one
 * stone arch spans the gap from lobe to lobe.
 *
 * <p>The gap is a band of blocks either side of a straight line through the centre column, open from the top to the
 * belly. The top is the plain top with plain steps, never over {@link #lobeTop}, so both lobes share one low table
 * under the arch. The arch rises a quarter of its span over the table as a parabola whose top is a stair of whole
 * blocks; past its span each end follows the same curve down into the lobe, its foot buried under the ground there.
 * Vines hang beside it under the crown and a cache stands on the crown.
 *
 * <p>The warp stretches warped distances by up to about three times in blocks, so the arch is fitted to the island in
 * blocks once ({@link Shape}): its feet must stand on ground well in from the outline and back from the gap, which may
 * slide the arch along the gap, shorten it or turn the gap. The terrain reads the top from {@link #top} (through
 * {@link IslandSurface#baseTop}) and the gap from {@link #shapeColumn}; decoration places {@link #archBlock} over
 * {@link #archBox}, the {@link #vineSites} and the cache on {@link #crownTop}.
 *
 * <p>Everything here is a pure function of the layout and the block position.
 */
public final class ArchwayIsland {
    /** Highest block an archway may reach. */
    private static final int CEILING = 304;
    /** Headroom for surface noise over the designed crown. */
    private static final int NOISE_MARGIN = 8;
    /** Each foot of the arch stands this far inside the shorter lobe's reach. */
    private static final int FOOT_INSET = 14;
    /** The arch's span, from foot to foot, stays within these. */
    private static final int MIN_SPAN = 56;
    private static final int MAX_SPAN = 96;
    /** The shorter lobe reaches at least this far from the centre, so the shortest arch's feet fit on both. */
    private static final double MIN_LOBE_REACH = 42.0;
    /** The lobes' tops are levelled to this share of an ordinary island's height. */
    private static final double LOBE_SHARE = 0.6;

    /** The gap's half width is GAP_HALF_MIN plus up to GAP_HALF_SPREAD by hash: 17 to 23 blocks wide. */
    private static final double GAP_HALF_MIN = 8.5;
    private static final double GAP_HALF_SPREAD = 3.0;
    /** The gap's cut (soft by 4 blocks per unit of density) is lower than the body only this close to its wall. */
    private static final double CARVE_REACH = 4.8;
    /** The lobes' table is a plane this far over its top block. */
    private static final double PLANE = 0.5;

    /** The arch's half width is ARCH_HALF_MIN plus 0, a half or a whole block by hash: 7 to 9 blocks wide. */
    private static final double ARCH_HALF_MIN = 3.5;
    /** The arch is CROWN_THICK or one more blocks thick at the crown, END_THICK or one more at u = ± span / 2. */
    private static final int CROWN_THICK = 5;
    private static final int END_THICK = 8;
    /** A foot reaches FOOT_IN blocks in from the span's end and FOOT_OUT past it, its underside FOOT_SINK underground. */
    static final int FOOT_IN = 4;
    static final int FOOT_OUT = 4;
    private static final int FOOT_SINK = 4;
    /** A foot's columns stand at least FOOT_RIM blocks in from the outline and FOOT_BACK back from the gap's edge. */
    private static final double FOOT_RIM = 6.0;
    private static final double FOOT_BACK = 14.0;
    /** Every column of the arch stands at least ARCH_RIM blocks in from the outline. */
    private static final double ARCH_RIM = 1.0;
    /** Each lobe holds at least this share of the body's columns. */
    private static final double LOBE_SHARE_MIN = 0.3;
    /**
     * When the first placement does not stand, the arch slides along the gap SLIDE blocks at a time, up to MAX_SLIDES
     * either way; then its span shortens SPAN_CUT blocks at a time; then the gap turns TURN at a time, up to TURNS
     * either way (a turn of TURNS * TURN is the same line both ways).
     */
    private static final int SLIDE = 4;
    private static final int MAX_SLIDES = 12;
    private static final int SPAN_CUT = 4;
    private static final double TURN = Math.toRadians(15.0);
    private static final int TURNS = 6;
    /** How a placement was found: as first laid out, slid, shortened, with the gap turned, or none stood. */
    static final int FIT_FIRST = 0;
    static final int FIT_SLIDE = 1;
    static final int FIT_SHORTER = 2;
    static final int FIT_TURNED = 3;
    static final int FIT_NONE = 4;

    /**
     * Carvers stay out of the ground GUARD_REACH columns round each foot, from GUARD_DEPTH under its lowest ground up,
     * and GUARD_SLACK more, since the terrain's ground can lie a couple of blocks under the designed top.
     */
    private static final int GUARD_REACH = 6;
    private static final int GUARD_DEPTH = 12;
    private static final int GUARD_SLACK = 4;
    /** Trees stay off the arch's columns and TREE_CLEAR columns round each foot. */
    private static final int TREE_CLEAR = 3;

    /** VINE_MIN to VINE_MIN + VINE_SPREAD - 1 runs, each VINE_LEN_MIN to VINE_LEN_MIN + VINE_LEN_SPREAD - 1 long. */
    private static final int VINE_MIN = 6;
    private static final int VINE_SPREAD = 9;
    private static final int VINE_LEN_MIN = 3;
    private static final int VINE_LEN_SPREAD = 8;
    /** Runs hang within the gap, this far in from its edges. */
    private static final double VINE_IN = 2.0;
    /** Tries at a column for each run. */
    private static final int VINE_TRIES = 200;
    /** {@link #vineSites} packing: x, top y, z, the face (as Direction 2D data) and the run's length. */
    public static final int VINE_STRIDE = 5;

    private static final BlockState MOSS = Blocks.MOSS_BLOCK.defaultBlockState();
    private static final BlockState GRASS = Blocks.GRASS_BLOCK.defaultBlockState();
    /** Share of the arch's top blocks, in hundredths, that are moss; the rest grass. */
    private static final int MOSS_SHARE = 70;

    private ArchwayIsland() {
    }

    // ---- picking ---------------------------------------------------------------------------------------------

    /** The warped angle, from the centre, of the gap's axis. */
    public static double heading(IslandLayout l) {
        long h = l.cellHash ^ 0x2D358DCCAA6C78A5L;
        h *= 0xC2B2AE3D27D4EB4FL;
        h ^= h >>> 33;
        return ((h >>> 40) & 255) * (Math.PI * 2.0 / 256.0);
    }

    /** How far the shorter lobe reaches from the centre, square to the gap: the lesser of the two outline reaches. */
    public static double lobeReach(IslandLayout l) {
        double a = heading(l);
        return Math.min(Volcano.effectiveRadius(l, a + Math.PI / 2.0), Volcano.effectiveRadius(l, a - Math.PI / 2.0));
    }

    /** The arch's span from foot to foot, as long as the shorter lobe allows: 56 to 96 blocks. */
    public static int span(IslandLayout l) {
        return Math.max(MIN_SPAN, Math.min(MAX_SPAN, 2 * (int) (lobeReach(l) - FOOT_INSET)));
    }

    /** How far the crown rises over the lobes' tops: a quarter of the span. */
    public static int rise(IslandLayout l) {
        return span(l) / 4;
    }

    /** Height of the lobes' levelled tops over the altitude. */
    public static int lobeTop(IslandLayout l) {
        return (int) Math.round(LOBE_SHARE * IslandSurface.plainIslandHeight(l));
    }

    /** True when the shorter lobe holds the shortest arch's foot and the crown stays under the world top. */
    public static boolean fits(IslandLayout l) {
        return lobeReach(l) >= MIN_LOBE_REACH && l.altitude + lobeTop(l) + rise(l) + NOISE_MARGIN <= CEILING;
    }

    // ---- shape -----------------------------------------------------------------------------------------------

    /**
     * What the island's gap, arch and vines depend on, worked out once per island. Never written after. Positions go by
     * u, signed blocks across the gap from its axis (along the arch), and w, signed blocks along the gap from the arch's
     * middle.
     */
    static final class Shape {
        final int altitude;
        final int lobeTop;
        /** The block column under the centre, on the gap's axis. */
        final int cx;
        final int cz;
        /** Block distance in from the outline. */
        final OutlineGrid outline;
        /** The gap's axis (ax, az) and the arch's line (px, pz), unit vectors in block space. */
        final double ax;
        final double az;
        final double px;
        final double pz;
        /** The gap's half width; how far along the gap the arch's middle stands from the centre column. */
        final double gapHalf;
        final double offset;
        /** The arch: span, rise, half width, thickness at the crown and at the span's ends. */
        final int span;
        final int rise;
        final double archHalf;
        final int crownThick;
        final int endThick;
        /** The lowest designed ground under each foot (u negative, then positive), over the altitude. */
        final int[] footLow = new int[2];
        /** The lowest designed ground round each foot, out to GUARD_REACH, over the altitude. */
        final int[] guardLow = new int[2];
        /** The arch's bounds: min x, y, z, then max x, y, z. */
        final int[] box;
        /** The crown's top block. */
        final int crownX;
        final int crownY;
        final int crownZ;
        /** The vine runs, VINE_STRIDE ints each. */
        final int[] vines;
        /** How the placement was found (FIT_*), and the smaller lobe's share of the body's columns. */
        final int fit;
        final double lobeShare;

        Shape(IslandLayout l) {
            altitude = l.altitude;
            lobeTop = lobeTop(l);
            long[] c = com.skylore.islands.worldgen.IslandLayout.unwarp(l.centerX, l.centerZ);
            cx = (int) c[0];
            cz = (int) c[1];
            OutlineGrid.Trace trace = new OutlineGrid.Trace(l, cx, cz);
            outline = trace.grid();
            long k = mix(l.cellHash ^ 0x3C6EF372FE94F82BL);
            double hashHalf = GAP_HALF_MIN + GAP_HALF_SPREAD * ((k & 0xFFFF) / 65535.0);
            archHalf = ARCH_HALF_MIN + 0.5 * Math.floorMod(k >>> 16, 3L);
            crownThick = CROWN_THICK + (int) ((k >>> 20) & 1);
            endThick = END_THICK + (int) ((k >>> 21) & 1);

            // The placement: as first laid out, else slid, else shorter, else with the gap turned; the first that
            // stands, else the one with the most foot columns standing, of those whose arch stays on the body if any.
            Corners corners = new Corners(l, this, trace.reach);
            int start = span(l);
            double base = heading(l);
            double[] best = null;
            int bestScore = -1;
            boolean bestInside = false;
            int found = FIT_NONE;
            search:
            for (int t = 0; t < 2 * TURNS; t++) {
                int turn = (t + 1) / 2 * (t % 2 == 1 ? 1 : -1);
                double h = base + turn * TURN;
                double share = lobeShare(Math.cos(h), Math.sin(h), hashHalf, trace.reach);
                for (int sp = start; sp >= MIN_SPAN; sp -= SPAN_CUT) {
                    // A wider gap would leave the shortest arch's inner foot columns within FOOT_BACK of its edge.
                    double half = Math.min(hashHalf, sp / 2.0 - FOOT_IN - FOOT_BACK);
                    for (int i = 0; i <= 2 * MAX_SLIDES; i++) {
                        int slide = (i + 1) / 2 * (i % 2 == 1 ? 1 : -1);
                        double[] p = {h, slide * SLIDE, sp, half, share};
                        int score = standing(corners, p);
                        if (score == footColumns() && share >= LOBE_SHARE_MIN && inside(p)) {
                            best = p;
                            found = turn != 0 ? FIT_TURNED : sp != start ? FIT_SHORTER : slide != 0 ? FIT_SLIDE
                                    : FIT_FIRST;
                            break search;
                        }
                        if (score > bestScore || !bestInside) {
                            boolean in = inside(p);
                            if (betterFallback(score, in, bestScore, bestInside)) {
                                bestScore = score;
                                bestInside = in;
                                best = p;
                            }
                        }
                    }
                }
            }
            fit = found;
            ax = Math.cos(best[0]);
            az = Math.sin(best[0]);
            px = -az;
            pz = ax;
            offset = best[1];
            span = (int) best[2];
            rise = span / 4;
            gapHalf = best[3];
            lobeShare = best[4];

            // The ground under each foot and round it, as the terrain lays it.
            for (int side = 0; side < 2; side++) {
                int sign = side == 0 ? -1 : 1;
                double foot = Double.POSITIVE_INFINITY;
                double guard = Double.POSITIVE_INFINITY;
                for (int du = -FOOT_IN - GUARD_REACH; du <= FOOT_OUT + GUARD_REACH; du++) {
                    for (int dw = -(int) archHalf - GUARD_REACH; dw <= (int) archHalf + GUARD_REACH; dw++) {
                        int[] col = column(this, sign * (span / 2.0 + du), dw);
                        if (outline.inDist(col[0], col[1]) <= 0.0) {
                            continue;
                        }
                        double g = groundAt(corners, col[0], col[1]);
                        guard = Math.min(guard, g);
                        if (du >= -FOOT_IN && du <= FOOT_OUT && Math.abs(dw) <= archHalf) {
                            foot = Math.min(foot, g);
                        }
                    }
                }
                footLow[side] = foot == Double.POSITIVE_INFINITY ? lobeTop : (int) Math.floor(foot);
                guardLow[side] = guard == Double.POSITIVE_INFINITY ? lobeTop : (int) Math.floor(guard);
            }

            int minX = Integer.MAX_VALUE;
            int minZ = Integer.MAX_VALUE;
            int maxX = Integer.MIN_VALUE;
            int maxZ = Integer.MIN_VALUE;
            double reach = span / 2.0 + FOOT_OUT;
            for (int su = -1; su <= 1; su += 2) {
                for (int sw = -1; sw <= 1; sw += 2) {
                    double x = cx + px * su * reach + ax * (offset + sw * archHalf);
                    double z = cz + pz * su * reach + az * (offset + sw * archHalf);
                    minX = Math.min(minX, (int) Math.floor(x) - 1);
                    minZ = Math.min(minZ, (int) Math.floor(z) - 1);
                    maxX = Math.max(maxX, (int) Math.ceil(x) + 1);
                    maxZ = Math.max(maxZ, (int) Math.ceil(z) + 1);
                }
            }
            // The lowest block: the underside falls as |u| grows (the top falls and the arch thickens), so it is lowest
            // just inside each foot's inner end, or at the outer end, where a foot is sunk under its ground.
            int lowest = Integer.MAX_VALUE;
            for (int sign = -1; sign <= 1; sign += 2) {
                lowest = Math.min(lowest, bottomDy(this, sign * (span / 2.0 - FOOT_IN - 1e-9)));
                lowest = Math.min(lowest, bottomDy(this, sign * (span / 2.0 + FOOT_OUT)));
            }
            box = new int[] {minX, altitude + lowest, minZ, maxX, altitude + lobeTop + rise, maxZ};

            // The crown: the arch's highest top block, on the column nearest the arch's middle that reaches it. The
            // top is highest where |u| is least, and every column within a block of u = 0 lies in this square.
            int mx = (int) Math.round(cx + ax * offset);
            int mz = (int) Math.round(cz + az * offset);
            int square = (int) Math.ceil(archHalf) + 2;
            int topX = mx;
            int topZ = mz;
            int topY = Integer.MIN_VALUE;
            double near = Double.MAX_VALUE;
            for (int x = mx - square; x <= mx + square; x++) {
                for (int z = mz - square; z <= mz + square; z++) {
                    double w = along(this, x, z);
                    double u = across(this, x, z);
                    if (Math.abs(w) > archHalf || Math.abs(u) > 1.0) {
                        continue;
                    }
                    int y = topDy(this, u);
                    double d = Math.hypot(w, u);
                    if (y > topY || y == topY && d < near) {
                        topX = x;
                        topZ = z;
                        topY = y;
                        near = d;
                    }
                }
            }
            crownX = topX;
            crownZ = topZ;
            crownY = altitude + topY;

            // Vine runs beside the arch over the gap, each against a column of the arch's side.
            SplittableRandom r = new SplittableRandom(l.cellHash ^ 0x510E527FADE682D1L);
            int want = VINE_MIN + r.nextInt(VINE_SPREAD);
            int[] out = new int[want * VINE_STRIDE];
            int n = 0;
            for (int tr = 0; tr < VINE_TRIES && n < want; tr++) {
                double u = (r.nextDouble() * 2.0 - 1.0) * (gapHalf - VINE_IN);
                double side = r.nextBoolean() ? 1.0 : -1.0;
                int[] v = column(this, u, side * (archHalf + 1.0));
                int length = VINE_LEN_MIN + r.nextInt(VINE_LEN_SPREAD);
                if (vineRun(this, v[0], v[1], length, out, n)) {
                    n++;
                }
            }
            vines = java.util.Arrays.copyOf(out, n * VINE_STRIDE);
        }

        /** About how many bytes the shape holds: its fields, the distance grid and the arrays. */
        long retainedBytes() {
            return 16 + 4L * 12 + 8L * 8 + outline.retainedBytes() + 4 * 16 + 4L * (2 + 2 + box.length + vines.length);
        }

        /** Columns in both feet. */
        private int footColumns() {
            return 2 * (FOOT_IN + FOOT_OUT + 1) * (2 * (int) archHalf + 1);
        }

        /**
         * How many columns of both feet stand for placement {@code p} (heading, offset, span, gap half width): at least
         * FOOT_RIM in from the outline, FOOT_BACK back from the gap's edge, and with designed ground reaching the arch's
         * lowest block there as the curve lays it before the foot is buried.
         */
        private int standing(Corners corners, double[] p) {
            double ux = -Math.sin(p[0]);
            double uz = Math.cos(p[0]);
            double wx = Math.cos(p[0]);
            double wz = Math.sin(p[0]);
            int sp = (int) p[2];
            int count = 0;
            for (int sign = -1; sign <= 1; sign += 2) {
                for (int du = -FOOT_IN; du <= FOOT_OUT; du++) {
                    double u = sign * (sp / 2.0 + du);
                    for (int dw = -(int) archHalf; dw <= (int) archHalf; dw++) {
                        int x = (int) Math.round(cx + ux * u + wx * (p[1] + dw));
                        int z = (int) Math.round(cz + uz * u + wz * (p[1] + dw));
                        double across = (x - cx) * ux + (z - cz) * uz;
                        if (outline.inDist(x, z) < FOOT_RIM || Math.abs(across) - p[3] < FOOT_BACK) {
                            continue;
                        }
                        int top = (int) Math.floor(archTop(lobeTop, sp, across));
                        if (groundAt(corners, x, z) >= top - thickness(this, sp, across) + 1) {
                            count++;
                        }
                    }
                }
            }
            return count;
        }

        /** True when every column of placement {@code p}'s arch, along its sides and middle, stands on the body. */
        private boolean inside(double[] p) {
            double ux = -Math.sin(p[0]);
            double uz = Math.cos(p[0]);
            double wx = Math.cos(p[0]);
            double wz = Math.sin(p[0]);
            double reach = p[2] / 2.0 + FOOT_OUT;
            for (double u = -reach; u <= reach; u += 1.0) {
                for (int sw = -1; sw <= 1; sw++) {
                    double w = p[1] + sw * archHalf;
                    int x = (int) Math.round(cx + ux * u + wx * w);
                    int z = (int) Math.round(cz + uz * u + wz * w);
                    if (outline.inDist(x, z) < ARCH_RIM) {
                        return false;
                    }
                }
            }
            return true;
        }

        /**
         * The smaller lobe's share of the body's columns, for a gap along (ax, az) with half width {@code half}: the
         * corner columns on the body either side of the gap, counted out to the outline's {@code reach}.
         */
        private double lobeShare(double ax, double az, double half, double reach) {
            int g = OutlineGrid.GRID;
            int far = (int) Math.ceil(reach) + g;
            int x0 = Math.floorDiv(cx - far, g) * g;
            int z0 = Math.floorDiv(cz - far, g) * g;
            int[] count = new int[2];
            for (int x = x0; x <= cx + far; x += g) {
                for (int z = z0; z <= cz + far; z += g) {
                    if (outline.inDist(x, z) <= 0.0) {
                        continue;
                    }
                    double u = -(x - cx) * az + (z - cz) * ax;
                    if (Math.abs(u) > half) {
                        count[u < 0 ? 0 : 1]++;
                    }
                }
            }
            return Math.min(count[0], count[1]) / (double) Math.max(1, count[0] + count[1]);
        }
    }

    /**
     * True when a placement that does not stand, with {@code score} foot columns standing and its arch on the body or
     * not ({@code inside}), is a better fallback than the best so far: one whose arch stays on the body beats one whose
     * does not, then the most foot columns standing.
     */
    static boolean betterFallback(int score, boolean inside, int bestScore, boolean bestInside) {
        return inside != bestInside ? inside : score > bestScore;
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

    /** The column at u blocks across the gap from its axis and w along it from the arch's middle. */
    private static int[] column(Shape s, double u, double w) {
        double along = s.offset + w;
        return new int[] {(int) Math.round(s.cx + s.px * u + s.ax * along),
                (int) Math.round(s.cz + s.pz * u + s.az * along)};
    }

    /** Signed blocks across the gap from its axis at column (x, z): along the arch's line. */
    private static double across(Shape s, int x, int z) {
        return (x - s.cx) * s.px + (z - s.cz) * s.pz;
    }

    /** Signed blocks along the gap from the arch's middle at column (x, z). */
    private static double along(Shape s, int x, int z) {
        return (x - s.cx) * s.ax + (z - s.cz) * s.az - s.offset;
    }

    /** The fitted arch's span from foot to foot, 56 to 96 blocks. */
    public static int archSpan(IslandLayout l) {
        return shape(l).span;
    }

    // ---- terrain ---------------------------------------------------------------------------------------------

    /**
     * Top thickness of an archway at block column (x, z): the plain top with plain steps, never over the lobes' table
     * (a plane PLANE over {@link #lobeTop}). In the gap the top is cut away by {@link #shapeColumn}.
     */
    static double top(IslandLayout l, double smoothHoriz, double macroNoise, double topSurfaceNoise, int x, int z) {
        return Math.min(SpireIsland.plainTop(l, smoothHoriz, macroNoise, topSurfaceNoise, x, z), lobeTop(l) + PLANE);
    }

    /** {@link #top} at block column (x, z), reading the warp and the noise itself. */
    private static double designedTop(IslandLayout l, Shape s, int x, int z) {
        double n = OutlineGrid.normAt(l, x, z);
        double plain = SpireIsland.plainTop(l, Math.cos(Math.min(1.0, n) * (Math.PI / 2.0)),
                IslandVolume.surfaceNoise2D(x, z), IslandSurface.topSurfaceNoise(x, z), x, z);
        return Math.min(plain, s.lobeTop + PLANE);
    }

    /**
     * {@link #designedTop} at the terrain's corner columns round a shape's centre, each worked out once while the shape
     * is built: the fit asks the same corners for thousands of placements. Dropped with the constructor.
     */
    private static final class Corners {
        private final IslandLayout l;
        private final Shape s;
        private final int x0;
        private final int z0;
        private final int n;
        private final double[] top;

        Corners(IslandLayout l, Shape s, double reach) {
            this.l = l;
            this.s = s;
            int g = OutlineGrid.GRID;
            int far = (int) Math.ceil(reach) + 2 * g;
            x0 = Math.floorDiv(s.cx - far, g) * g;
            z0 = Math.floorDiv(s.cz - far, g) * g;
            n = 2 * far / g + 3;
            top = new double[n * n];
            java.util.Arrays.fill(top, Double.NaN);
        }

        /** The designed top at corner column (x, z), on the GRID. */
        double at(int x, int z) {
            int i = (x - x0) / OutlineGrid.GRID;
            int k = (z - z0) / OutlineGrid.GRID;
            if (x < x0 || z < z0 || i >= n || k >= n) {
                return designedTop(l, s, x, z);
            }
            double v = top[i * n + k];
            if (Double.isNaN(v)) {
                v = designedTop(l, s, x, z);
                top[i * n + k] = v;
            }
            return v;
        }
    }

    /**
     * The ground's top thickness at block column (x, z) as the terrain lays it: the top at the four density corners
     * round the column, interpolated across.
     */
    private static double groundAt(Corners c, int x, int z) {
        int g = OutlineGrid.GRID;
        int x0 = Math.floorDiv(x, g) * g;
        int z0 = Math.floorDiv(z, g) * g;
        double tx = (x - x0) / (double) g;
        double tz = (z - z0) / (double) g;
        double t00 = c.at(x0, z0);
        double t01 = c.at(x0, z0 + g);
        double near = t00 + tx * (c.at(x0 + g, z0) - t00);
        double far = t01 + tx * (c.at(x0 + g, z0 + g) - t01);
        return near + tz * (far - near);
    }

    /** Signed blocks out of the gap at block column (x, z) of {@code l}: negative inside it. */
    public static double gapEdge(IslandLayout l, int x, int z) {
        Shape s = shape(l);
        return Math.abs(across(s, x, z)) - s.gapHalf;
    }

    /**
     * The gap at body column (x, z) of {@code l}: within the cut's reach of its walls the column carries the cut through
     * every height, which also cuts the island's own satellites, islets and hanging spires over or under it, and full
     * density through its middle so the walls stand sheer.
     */
    static void shapeColumn(IslandVolume.ColumnContrib c, IslandLayout l, int x, int z) {
        double edge = gapEdge(l, x, z);
        if (edge < CARVE_REACH) {
            c.chamber = GeodeIsland.crackOnly(edge);
            c.deepRamp = 1.0;
        }
    }

    /**
     * True where no carver may cut on archway {@code l}: the ground under and round each foot, GUARD_REACH columns
     * round it, from GUARD_DEPTH and GUARD_SLACK under the lowest ground there to over the lobes' table.
     */
    static boolean keepsCarversOut(IslandLayout l, int x, int y, int z) {
        Shape s = shape(l);
        double u = across(s, x, z);
        double out = Math.abs(u) - s.span / 2.0;
        if (out < -FOOT_IN - GUARD_REACH || out > FOOT_OUT + GUARD_REACH
                || Math.abs(along(s, x, z)) > s.archHalf + GUARD_REACH) {
            return false;
        }
        return y > s.altitude + s.guardLow[u < 0 ? 0 : 1] - GUARD_DEPTH - GUARD_SLACK
                && y <= s.altitude + s.lobeTop + 1;
    }

    // ---- the arch --------------------------------------------------------------------------------------------

    /** The arch's walk surface over the altitude at u blocks across the gap: lobeTop + rise * (1 - (2u / span)^2). */
    public static double archTopDy(IslandLayout l, double u) {
        Shape s = shape(l);
        return archTop(s.lobeTop, s.span, u);
    }

    private static double archTop(int lobeTop, int span, double u) {
        double t = 2.0 * u / span;
        return lobeTop + span / 4 * (1.0 - t * t);
    }

    /** The arch's thickness at u for span {@code span}: its crown's, growing as (2u / span)^2 to its ends'. */
    private static int thickness(Shape s, int span, double u) {
        double t = 2.0 * u / span;
        return s.crownThick + (int) Math.round((s.endThick - s.crownThick) * Math.min(1.0, t * t));
    }

    /** The arch's top block over the altitude at u: the walk surface stepped to whole blocks. */
    private static int topDy(Shape s, double u) {
        return (int) Math.floor(archTop(s.lobeTop, s.span, u));
    }

    /** The arch's lowest block over the altitude at u: its thickness under the top, in a foot FOOT_SINK underground. */
    private static int bottomDy(Shape s, double u) {
        int bottom = topDy(s, u) - thickness(s, s.span, u) + 1;
        if (Math.abs(u) >= s.span / 2.0 - FOOT_IN) {
            bottom = Math.min(bottom, s.footLow[u < 0 ? 0 : 1] - FOOT_SINK);
        }
        return bottom;
    }

    /** The arch's bounds: min x, y, z, then max x, y, z, every block included. */
    public static int[] archBox(IslandLayout l) {
        return shape(l).box.clone();
    }

    /**
     * The arch's block at (x, y, z), or null: within its half width of its line and FOOT_OUT past its span's ends, from
     * its lowest block to its top block; the top block moss or grass, the rest the cliff rock of a waterfall's face.
     */
    public static BlockState archBlock(IslandLayout l, int x, int y, int z) {
        Shape s = shape(l);
        if (Math.abs(along(s, x, z)) > s.archHalf) {
            return null;
        }
        double u = across(s, x, z);
        if (Math.abs(u) > s.span / 2.0 + FOOT_OUT) {
            return null;
        }
        int dy = y - s.altitude;
        int top = topDy(s, u);
        if (dy > top || dy < bottomDy(s, u)) {
            return null;
        }
        if (dy == top) {
            long roll = Math.floorMod(WallOres.hash(l.cellHash ^ 0x7A3C9E1DL, x, y, z), 100L);
            return roll < MOSS_SHARE ? MOSS : GRASS;
        }
        return com.skylore.islands.feature.IslandDecorFeature.cliffRock(x, y, z);
    }

    /**
     * True where the arch may take a block holding {@code there}: air, a snow layer, a plant or leaves, or island ground
     * or rock (as a stormcap's spire takes). Never fluid or a block holding contents.
     */
    public static boolean replaces(BlockState there) {
        return StormcapIsland.replaces(there);
    }

    /** True on the arch's columns and TREE_CLEAR columns round each foot, where trees are kept off. */
    public static boolean onArch(IslandLayout l, int x, int z) {
        Shape s = shape(l);
        double w = Math.abs(along(s, x, z));
        double out = Math.abs(across(s, x, z)) - s.span / 2.0;
        if (w <= s.archHalf && out <= FOOT_OUT) {
            return true;
        }
        return w <= s.archHalf + TREE_CLEAR && out >= -FOOT_IN - TREE_CLEAR && out <= FOOT_OUT + TREE_CLEAR;
    }

    /** The crown's top block, as {x, y, z}: the arch's highest block, at mid-span. The cache stands on it. */
    public static int[] crownTop(IslandLayout l) {
        Shape s = shape(l);
        return new int[] {s.crownX, s.crownY, s.crownZ};
    }

    // ---- vines -----------------------------------------------------------------------------------------------

    /**
     * Puts the run at column (x, z) into {@code out} as run {@code n}, when the column lies over the gap beside one of
     * the arch's columns and is not taken yet: the run's face is towards that column, its top vine on the arch's second
     * lowest row there, so the top two vines are held by rock and each one under them by the vine over it. Returns
     * whether it did.
     */
    private static boolean vineRun(Shape s, int x, int z, int length, int[] out, int n) {
        if (Math.abs(along(s, x, z)) <= s.archHalf || Math.abs(across(s, x, z)) > s.gapHalf - VINE_IN) {
            return false;
        }
        for (int i = 0; i < n; i++) {
            if (out[i * VINE_STRIDE] == x && out[i * VINE_STRIDE + 2] == z) {
                return false;
            }
        }
        Direction face = null;
        double nearest = Double.MAX_VALUE;
        for (Direction d : Direction.Plane.HORIZONTAL) {
            double w = Math.abs(along(s, x + d.getStepX(), z + d.getStepZ()));
            if (w <= s.archHalf && w < nearest) {
                nearest = w;
                face = d;
            }
        }
        if (face == null) {
            return false;
        }
        double u = across(s, x + face.getStepX(), z + face.getStepZ());
        int o = n * VINE_STRIDE;
        out[o] = x;
        out[o + 1] = s.altitude + Math.min(topDy(s, u), bottomDy(s, u) + 1);
        out[o + 2] = z;
        out[o + 3] = face.get2DDataValue();
        out[o + 4] = length;
        return true;
    }

    /** The vine runs as x, top y, z, face (Direction 2D data) and length, VINE_STRIDE ints each, hanging down. */
    public static int[] vineSites(IslandLayout l) {
        return shape(l).vines.clone();
    }

    /** A vine held on its {@code face} side only (Direction 2D data), hanging against that side's block. */
    public static BlockState vine(int face) {
        return Blocks.VINE.defaultBlockState().setValue(VineBlock.getPropertyForFace(Direction.from2DDataValue(face)),
                true);
    }
}
