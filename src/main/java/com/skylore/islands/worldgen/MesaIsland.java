package com.skylore.islands.worldgen;

import com.skylore.islands.worldgen.density.CellularIslandDensityFunction.IslandLayout;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Mesa islands: a flat-topped table of banded rock over a ledge at the ordinary rim, climbed by one slot canyon that
 * runs in from the ledge along {@link #heading}.
 *
 * <p>The top is level at {@link #plateau} out to the outline. A rock cap {@link #CAP} thick overhangs the wall by
 * {@link #OVERHANG} all round; under it the ledge's ground stands just under {@link #LEDGE_DY}. The canyon climbs from the
 * ledge to the top, open to the sky, with a round bay halfway up holding the cache.
 *
 * <p>Distances in from the outline are block distances, not warped ones (the warp stretches those by up to about three
 * times): the outline is traced once per island in block space ({@link Outline}) and its distance kept on a grid of the
 * terrain's corner columns ({@link Shape}), which a column reads at its own place. The terrain reads the top from
 * {@link #top} (through {@link IslandSurface#baseTop}) and the cap, wall, ledge, canyon and bay from {@link #shapeColumn}
 * and {@link #shellColumn}; the surface paint reads the bands from {@link #wallColumn}.
 *
 * <p>Everything here is a pure function of the layout and the block position.
 */
public final class MesaIsland {
    /** Highest block a mesa may reach. */
    private static final int CEILING = 304;
    /** Headroom for surface noise over the designed top. */
    private static final int NOISE_MARGIN = 8;
    /** The table stands PLATEAU_MIN over the altitude at radius PLATEAU_FROM_RADIUS, up to PLATEAU_MIN + PLATEAU_SPREAD. */
    private static final int PLATEAU_MIN = 30;
    private static final int PLATEAU_SPREAD = 22;
    private static final int PLATEAU_FROM_RADIUS = 55;
    private static final double PLATEAU_FULL_SPAN = 65.0;
    /**
     * The canyon runs over this share of the island's reach along its heading at least, and further where the floor
     * needs it to climb at RUN_PER_RISE.
     */
    private static final double CANYON_SHARE = 0.8;
    /** Blocks of canyon floor per block of climb, so the floor rises in single-block stairs with flat runs between. */
    private static final double RUN_PER_RISE = 1.25;
    /** The canyon's mouth opens this far over the altitude, onto the ledge. */
    private static final int MOUTH_RISE = 2;

    /** The cap's thickness. */
    public static final int CAP = 10;
    /** How far the cap juts out past the wall under it: the wall stands this many blocks in from the outline. */
    public static final int OVERHANG = 6;
    /** The open space under the cap starts this far over the altitude; the ledge's ground is the block under it. */
    public static final int LEDGE_DY = 3;
    /** The canyon is twice this wide: the narrowest whose floor keeps five columns clear between the corners' fillets. */
    static final double CANYON_HALF = 4.0;
    /** The bay's radius, BAY_R_MIN or one more. */
    private static final int BAY_R_MIN = 6;
    /** The bay reaches this many blocks into the canyon past its edge, so it opens onto it over most of its width. */
    private static final double BAY_INTO = 3.0;
    /** Ways in the canyon may take turn from square on to the outline by steps of WAY_TURN, up to WAY_TURNS each side. */
    private static final double WAY_TURN = Math.toRadians(15.0);
    private static final int WAY_TURNS = 5;
    /** The canyon's way in must get clear of the wall's cut this soon past the wall line. */
    private static final double CLEAR_WITHIN = 12.0;
    /** Bend of the canyon's line: a sine of at most MAX_BEND blocks, and at most BEND_SHARE of its length. */
    private static final double MAX_BEND = 8.0;
    private static final double BEND_SHARE = 0.1;

    /**
     * A wall's cut is linear in the distance to it over SOFT blocks either side, one corner spacing, so both corners
     * that straddle it are on its slope and the interpolated wall stands on its plane.
     */
    private static final double SOFT = 4.0;
    /** The belly reaches at least this far under the altitude near the rim, so the ledge is a slab the grid keeps. */
    private static final double LEDGE_BELLY = 16.0;
    /** Columns up to this many blocks in from the outline get the ledge's belly; past them the plain belly is deeper. */
    private static final double BELLY_REACH = 24.0;
    /**
     * The top carries NOISE_SHARE of the plain top's fine surface noise (not its broad one, which would tilt the table),
     * none within QUIET blocks of the wall line, the canyon or the bay, fading in over NOISE_FADE blocks further off, so
     * the cap is CAP thick and the canyon's inner end meets the top.
     */
    private static final double NOISE_SHARE = 0.3;
    private static final double QUIET = 6.0;
    private static final double NOISE_FADE = 8.0;
    /**
     * The top, the ledge and the floors are planes this far over their top block, nearly a block: where they meet the
     * outline, rounding off between the last corner on the body and the first past it, they still keep that block.
     */
    private static final double PLANE = 0.9;
    /** The cap's underside moves from nearly a block under its lowest block to half a block over this span in. */
    private static final double ROOF_FROM = 3.5;
    private static final double ROOF_TO = 4.0;
    private static final double ROOF_LIFT = 0.9;
    /**
     * Beside the canyon and the bay, over their floors, the rock's density is at least this times its wall's side: low
     * enough that the corners over the floor still put the wall on its plane a couple of blocks up, so the floor keeps
     * five columns clear.
     */
    private static final double BESIDE = 0.5;
    /**
     * The shell stays off a column with anything but the mesa's own body this far round it: a block takes its density
     * from the corners up to a corner's width away, less a block for the nearest column on either side.
     */
    private static final int SHELL_CLEAR = 3;
    /** The warp moves points at most this many times further apart than their columns, for the look-ahead above. */
    private static final double WARP_STRETCH = 3.0;
    /** The interpolated top stands up to a block or so over the designed one. */
    private static final int TOP_MARGIN = 2;
    /** Paint leaves this many layers of the top as the surface laid them. */
    static final int KEPT_TOP_LAYERS = 3;
    /** The paint bands the outer this-many blocks of a wall's rock. */
    private static final double PAINT_DEPTH = 3.0;
    /** Bands are BAND_MIN to BAND_MIN + BAND_SPREAD - 1 blocks thick. */
    private static final int BAND_MIN = 2;
    private static final int BAND_SPREAD = 3;
    private static final BlockState[] BANDS = {Blocks.TERRACOTTA.defaultBlockState(),
            Blocks.ORANGE_TERRACOTTA.defaultBlockState(), Blocks.RED_TERRACOTTA.defaultBlockState(),
            Blocks.YELLOW_TERRACOTTA.defaultBlockState(), Blocks.WHITE_TERRACOTTA.defaultBlockState(),
            Blocks.BROWN_TERRACOTTA.defaultBlockState(), Blocks.LIGHT_GRAY_TERRACOTTA.defaultBlockState()};

    /**
     * Distances to the outline are kept on a grid of the terrain's corner columns, GRID blocks apart, in 1/DIST_SCALE
     * blocks and held within DIST_BAND blocks either side: nothing reads them further from the outline.
     */
    private static final int GRID = 4;
    private static final double DIST_SCALE = 64.0;
    private static final double DIST_BAND = 40.0;

    private MesaIsland() {
    }

    // ---- picking ---------------------------------------------------------------------------------------------

    /** Height of the table's top over the altitude: 30 blocks on the smallest islands, 52 on the largest. */
    public static int plateau(IslandLayout l) {
        double t = Math.max(0.0, Math.min(1.0, (l.baseRadius - PLATEAU_FROM_RADIUS) / PLATEAU_FULL_SPAN));
        return PLATEAU_MIN + (int) Math.round(PLATEAU_SPREAD * t);
    }

    /** The warped angle, from the centre, along which the canyon runs in from the ledge. */
    public static double heading(IslandLayout l) {
        long h = l.cellHash ^ 0x8EBC6AF09C88C6E3L;
        h *= 0xC2B2AE3D27D4EB4FL;
        h ^= h >>> 33;
        return ((h >>> 40) & 255) * (Math.PI * 2.0 / 256.0);
    }

    /**
     * True when the table's top stays under the world top and the canyon, along its heading, is long enough to climb
     * from the ledge to the top at {@link #RUN_PER_RISE} blocks of floor per block of climb.
     */
    public static boolean fits(IslandLayout l) {
        int plateau = plateau(l);
        return l.altitude + plateau + NOISE_MARGIN <= CEILING
                && CANYON_SHARE * Volcano.effectiveRadius(l, heading(l)) >= RUN_PER_RISE * (plateau - MOUTH_RISE);
    }

    // ---- shape -----------------------------------------------------------------------------------------------

    /** What the island's rim, canyon, bay and bands depend on, worked out once per island. Never written after. */
    static final class Shape {
        final int altitude;
        final int plateau;
        /** The block column under the centre. */
        final int cx;
        final int cz;
        /**
         * Signed block distance to the outline (positive on the body) at the corner columns from (gx, gz), GRID apart,
         * gnx by gnz of them, in 1/DIST_SCALE blocks.
         */
        final int gx;
        final int gz;
        final int gnx;
        final int gnz;
        final short[] dist;
        /** The canyon's mouth on the outline, its inward axis (ux, uz), its left (vx, vz) and its length along the axis. */
        final double mx;
        final double mz;
        final double ux;
        final double uz;
        final double vx;
        final double vz;
        final double length;
        /** The sine's amplitude (signed) and where along the axis the floor starts to climb: the wall line. */
        final double bend;
        final double climbFrom;
        /** The bay's middle, radius and floor block over the altitude. */
        final double bx;
        final double bz;
        final int bayR;
        final int bayFloorDy;
        /** Absolute y of each band's highest block, from the lowest band up, and the band's palette entry. */
        final int[] bandTop;
        final byte[] bandColour;

        Shape(IslandLayout l) {
            altitude = l.altitude;
            plateau = plateau(l);
            long[] c = com.skylore.islands.worldgen.IslandLayout.unwarp(l.centerX, l.centerZ);
            cx = (int) c[0];
            cz = (int) c[1];
            Outline o = new Outline(l, cx, cz);
            int span = (int) Math.ceil(o.reach + DIST_BAND) + GRID;
            gx = Math.floorDiv(cx - span, GRID) * GRID;
            gz = Math.floorDiv(cz - span, GRID) * GRID;
            gnx = (cx + span - gx) / GRID + 2;
            gnz = (cz + span - gz) / GRID + 2;
            dist = o.distances(gx, gz, gnx, gnz);

            // The mouth: the outline's point nearest the heading's outline point.
            double h = heading(l);
            double eff = Volcano.effectiveRadius(l, h);
            long[] m = com.skylore.islands.worldgen.IslandLayout.unwarp(l.centerX + eff * Math.cos(h),
                    l.centerZ + eff * Math.sin(h));
            double[] mouth = o.nearest(m[0], m[1]);
            mx = mouth[0];
            mz = mouth[1];
            double reach = Math.max(1.0, Math.hypot(mx - cx, mz - cz));
            // The way in: halfway between square on to the outline and straight to the centre, straight to the centre,
            // square on, or turned further and further either side of it, the first along which the floor can climb at
            // RUN_PER_RISE (the warp can make the block reach shorter than the warped one fits() judged), else whichever
            // climbs furthest.
            int ix = (int) Math.round(mx);
            int iz = (int) Math.round(mz);
            double nx = inDist(this, ix + 2, iz) - inDist(this, ix - 2, iz);
            double nz = inDist(this, ix, iz + 2) - inDist(this, ix, iz - 2);
            double nl = Math.max(1e-9, Math.hypot(nx, nz));
            double ca = Math.atan2(cz - mz, cx - mx);
            double na = Math.atan2(nz, nx);
            double half = na + 0.5 * Math.atan2(Math.sin(ca - na), Math.cos(ca - na));
            double[] best = null;
            for (int i = 0; i < 2 + 2 * WAY_TURNS + 1; i++) {
                double a = i == 0 ? half : i == 1 ? ca : na + (i - 1) / 2 * WAY_TURN * (i % 2 == 0 ? 1 : -1);
                double[] run = run(Math.cos(a), Math.sin(a), reach);
                // Only a way that leaves the cap behind soon counts; of those the one climbing furthest.
                boolean soon = run[0] <= OVERHANG + CLEAR_WITHIN;
                if (best == null || soon && (best[0] > OVERHANG + CLEAR_WITHIN || run[1] - run[0] > best[1] - best[0])) {
                    best = run;
                }
                if (soon && run[1] >= run[2]) {
                    break;
                }
            }
            ux = best[3];
            uz = best[4];
            vx = -uz;
            vz = ux;
            climbFrom = best[0];
            length = best[1];
            long k = mix(l.cellHash ^ 0x2B992DDFA23249D6L);
            double side = (k & 1) == 0 ? 1.0 : -1.0;
            bend = side * Math.min(MAX_BEND, BEND_SHARE * length) * (0.6 + 0.4 * ((k >>> 8) & 255) / 255.0);

            // The bay halfway up the climb, on whichever side leaves it more room to the outline.
            double tb = 0.5 * (climbFrom + length);
            bayR = BAY_R_MIN + (int) ((k >>> 16) & 1);
            double off = CANYON_HALF + bayR - BAY_INTO;
            double[] p = point(tb);
            double[] n = normal(tb);
            double lx = p[0] + n[0] * off;
            double lz = p[1] + n[1] * off;
            double rx = p[0] - n[0] * off;
            double rz = p[1] - n[1] * off;
            boolean left = inDist(this, (int) Math.round(lx), (int) Math.round(lz))
                    >= inDist(this, (int) Math.round(rx), (int) Math.round(rz));
            bx = left ? lx : rx;
            bz = left ? lz : rz;
            bayFloorDy = (int) Math.round(floorDy(tb));

            // Bands from under the ledge to over the top, the palette in an order of the island's own.
            long b = mix(k ^ 0x9E3779B97F4A7C15L);
            int[] order = {0, 1, 2, 3, 4, 5, 6};
            for (int i = order.length - 1; i > 0; i--) {
                b = mix(b + i);
                int j = (int) Math.floorMod(b, (long) (i + 1));
                int t = order[i];
                order[i] = order[j];
                order[j] = t;
            }
            int from = altitude - (int) LEDGE_BELLY;
            int to = altitude + plateau + TOP_MARGIN;
            int[] tops = new int[(to - from) / BAND_MIN + 2];
            byte[] colours = new byte[tops.length];
            int y = from - 1;
            int count = 0;
            while (y < to) {
                b = mix(b + 0x632BE59BD9B4E019L);
                y += BAND_MIN + (int) Math.floorMod(b, (long) BAND_SPREAD);
                tops[count] = y;
                colours[count] = (byte) order[count % order.length];
                count++;
            }
            bandTop = java.util.Arrays.copyOf(tops, count);
            bandColour = java.util.Arrays.copyOf(colours, count);
        }

        /**
         * A straight way in from the mouth along (ux, uz) as {wall line, length, wanted length, ux, uz}: the floor climbs
         * from where the canyon, both its sides, has passed out from under the cap, over at least RUN_PER_RISE blocks per
         * block of climb and at least CANYON_SHARE of the reach, but stops where the canyon comes back within the wall's
         * cut of the outline after getting clear of it (another stretch of rim), or does not get clear within
         * CLEAR_WITHIN blocks of the wall line (running along the rim, the slot under the cap would cut its floor away).
         */
        private double[] run(double ux, double uz, double reach) {
            double wall = 0.0;
            while (wall < reach && edge(ux, uz, wall) < OVERHANG) {
                wall += 0.5;
            }
            double want = Math.max(CANYON_SHARE * reach, wall + RUN_PER_RISE * (plateau - MOUTH_RISE));
            double room = wall;
            boolean clear = false;
            while (room < want) {
                double in = edge(ux, uz, room);
                clear |= in >= OVERHANG + SOFT;
                if (clear ? in < OVERHANG + SOFT : room > wall + CLEAR_WITHIN) {
                    break;
                }
                room += 0.5;
            }
            return new double[] {wall, Math.min(want, room), want, ux, uz};
        }

        /** The least distance in from the outline across a straight canyon along (ux, uz) at {@code t} from the mouth. */
        private double edge(double ux, double uz, double t) {
            double px = mx + ux * t;
            double pz = mz + uz * t;
            double in = inDist(this, (int) Math.round(px), (int) Math.round(pz));
            for (int side = -1; side <= 1; side += 2) {
                in = Math.min(in, inDist(this, (int) Math.round(px - uz * CANYON_HALF * side),
                        (int) Math.round(pz + ux * CANYON_HALF * side)));
            }
            return in;
        }

        /** The sine's offset at {@code t} along the axis, 0 off the canyon's length. */
        double bendAt(double t) {
            return t > 0.0 && t < length ? bend * Math.sin(Math.PI * t / length) : 0.0;
        }

        /** The sine's slope at {@code t} along the axis. */
        double bendSlope(double t) {
            return t > 0.0 && t < length ? bend * Math.PI / length * Math.cos(Math.PI * t / length) : 0.0;
        }

        /** The centreline's point at {@code t} along the axis. */
        double[] point(double t) {
            double o = bendAt(t);
            return new double[] {mx + ux * t + vx * o, mz + uz * t + vz * o};
        }

        /** The centreline's unit normal, to its left, at {@code t}. */
        double[] normal(double t) {
            double s = bendSlope(t);
            double len = Math.sqrt(1.0 + s * s);
            return new double[] {(vx - ux * s) / len, (vz - uz * s) / len};
        }

        /** The floor's height over the altitude at {@code t}: the ledge's to the wall line, then rising evenly to the top. */
        double floorDy(double t) {
            if (t <= climbFrom) {
                return MOUTH_RISE;
            }
            if (t >= length) {
                return plateau;
            }
            return MOUTH_RISE + (plateau - MOUTH_RISE) * (t - climbFrom) / (length - climbFrom);
        }

        /**
         * The floor's plane at {@code t}: PLANE over its height where it is the ledge's, at the mouth, to round off at
         * the outline as the ledge does; half a block over it once it climbs, where its height is not whole.
         */
        double floorPlane(double t) {
            double climb = Math.max(0.0, Math.min(1.0, (t - climbFrom) / SOFT));
            return floorDy(t) + PLANE - (PLANE - 0.5) * climb;
        }

        /** About how many bytes the shape holds: its fields, the distance grid and the bands. */
        long retainedBytes() {
            return 16 + 4L * 12 + 8L * 12 + 4L * 5 + 16 + 2L * dist.length + 16 + 4L * bandTop.length + 16
                    + bandColour.length;
        }
    }

    /**
     * The island's outline in block space, worked out while its shape is built and dropped after: the boundary of its
     * body's columns, followed round from the outside (so a peninsula curving away from the centre is followed too, and
     * a pocket inside is not), as the midpoints between each boundary column and its neighbours off the body.
     */
    private static final class Outline {
        /** The eight neighbours, each a step round from the last. */
        private static final int[][] RING = {{1, 0}, {1, 1}, {0, 1}, {-1, 1}, {-1, 0}, {-1, -1}, {0, -1}, {1, -1}};
        /** Midpoints reach corner columns this far round them; further out the distance is held at DIST_BAND. */
        private static final double REACH = 28.0;
        private static final int MAX_STEPS = 1 << 16;

        private final IslandLayout l;
        private final java.util.HashMap<Long, Boolean> on = new java.util.HashMap<>();
        private double[] points = new double[0];
        private int count;
        /** The farthest midpoint from the centre column. */
        double reach;

        Outline(IslandLayout l, int cx, int cz) {
            this.l = l;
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

        /**
         * The signed distances on the grid of corner columns from (gx, gz), GRID apart, gnx by gnz, in 1/DIST_SCALE
         * blocks: each midpoint lowers the distance of the corners within REACH of it, the corners so reached take their
         * side from the body, and the rest, all further from the outline, take the side of the reached ones they adjoin.
         */
        short[] distances(int gx, int gz, int gnx, int gnz) {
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

    /** normDist of block column (x, z) of {@code l}, as the terrain works it out. */
    private static double normAt(IslandLayout l, int x, int z) {
        double dx = x + com.skylore.islands.worldgen.IslandLayout.warpOffsetX(x, z) - l.centerX;
        double dz = z + com.skylore.islands.worldgen.IslandLayout.warpOffsetZ(x, z) - l.centerZ;
        return Math.sqrt(dx * dx + dz * dz) / Volcano.effectiveRadius(l, Math.atan2(dz, dx));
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

    /** True leaves every mesa without its rim shell, for comparing the terrain without it (test hook). */
    static volatile boolean shellsOff;

    /** Drops the shared shapes, so the next ask works them out again (test hook). */
    static void forgetShapes() {
        SHARED.forget();
    }

    /** About how many bytes the island's kept shape holds. */
    static long retainedBytes(IslandLayout l) {
        return shape(l).retainedBytes();
    }

    /**
     * Block distance in from the outline to column (x, z), negative past it: the grid's value on a corner column,
     * linear between them elsewhere, -DIST_BAND off the grid.
     */
    private static double inDist(Shape s, int x, int z) {
        int i = Math.floorDiv(x - s.gx, GRID);
        int k = Math.floorDiv(z - s.gz, GRID);
        if (i < 0 || k < 0 || i >= s.gnx - 1 || k >= s.gnz - 1) {
            return -DIST_BAND;
        }
        double tx = (x - s.gx - GRID * i) / (double) GRID;
        double tz = (z - s.gz - GRID * k) / (double) GRID;
        short[] d = s.dist;
        int at = i * s.gnz + k;
        double near = d[at] + (d[at + s.gnz] - d[at]) * tx;
        double far = d[at + 1] + (d[at + s.gnz + 1] - d[at + 1]) * tx;
        return (near + (far - near) * tz) / DIST_SCALE;
    }

    /** Block distance in from the outline to column (x, z) of {@code l}. */
    static double inDist(IslandLayout l, int x, int z) {
        return inDist(shape(l), x, z);
    }

    /** Where a column lies against the rim, the canyon and the bay. */
    private static final class Place {
        /** Blocks in from the outline. */
        final double in;
        /** Blocks along the canyon from the mouth, and signed blocks across from its centreline. */
        final double along;
        final double across;
        /** Blocks from the bay's middle. */
        final double bay;

        Place(Shape s, int x, int z) {
            in = inDist(s, x, z);
            double rx = x - s.mx;
            double rz = z - s.mz;
            double side = rx * s.vx + rz * s.vz;
            double t = rx * s.ux + rz * s.uz;
            double slope = s.bendSlope(t);
            double off = side - s.bendAt(t);
            across = off / Math.sqrt(1.0 + slope * slope);
            // Along the bent centreline to the column's nearest point on it, so the floor is level across the path.
            along = t + off * slope / (1.0 + slope * slope);
            bay = Math.hypot(x - s.bx, z - s.bz);
        }

        /**
         * Signed blocks out of the canyon's sides (negative inside it), round its inner end. At either end it runs on
         * SOFT blocks: out past the outline at the mouth, so its sides reach the outline whole, and level with the top
         * past its length, so its sides do not close in on the last stair.
         */
        double canyonEdge(Shape s) {
            double out = Math.abs(across) - CANYON_HALF;
            if (along < -SOFT) {
                return Math.hypot(-SOFT - along, Math.max(0.0, out));
            }
            if (along > s.length + SOFT) {
                return Math.hypot(along - s.length - SOFT, Math.max(0.0, out));
            }
            return out;
        }

        boolean inCanyon(Shape s) {
            return along >= -SOFT && along <= s.length + SOFT && Math.abs(across) < CANYON_HALF;
        }

        boolean inBay(Shape s) {
            return bay < s.bayR;
        }
    }

    // ---- terrain ---------------------------------------------------------------------------------------------

    /**
     * Top thickness of a mesa at block column (x, z): {@link #plateau} out to the outline, with a share of the plain
     * top's fine surface noise away from the wall line, the canyon and the bay and no steps; the canyon's floor in the
     * canyon and the bay's in the bay. Each is a plane over its top block (PLANE, or half a block where the canyon's
     * floor climbs), so the top block is its own at block level.
     */
    static double top(IslandLayout l, double normDist, double angle, double smoothHoriz, double macroNoise,
            double topSurfaceNoise, int x, int z) {
        Shape s = shape(l);
        Place p = new Place(s, x, z);
        if (p.inCanyon(s)) {
            return s.floorPlane(p.along);
        }
        if (p.inBay(s)) {
            return s.bayFloorDy + PLANE;
        }
        double near = Math.min(p.in - OVERHANG, Math.min(p.canyonEdge(s), p.bay - s.bayR)) - QUIET;
        double fade = Math.max(0.0, Math.min(1.0, near / NOISE_FADE));
        double noise = NOISE_SHARE * topSurfaceNoise * fade * fade * (3.0 - 2.0 * fade);
        return Math.min(s.plateau + PLANE + noise, CEILING - TOP_MARGIN - l.altitude);
    }

    /**
     * The cap, wall and ledge round the rim, the canyon and the bay at body column (x, z) of {@code l}. Every column
     * carries full density through its middle, so the tall table never holes under its top; near the rim the belly
     * reaches at least LEDGE_BELLY down, so the ledge is a slab. Columns near the walls carry no noise, and those the
     * walls' cuts reach carry {@link Notches}, the top taken at the plateau so the cut is asked all the way up.
     */
    static void shapeColumn(IslandVolume.ColumnContrib c, IslandLayout l, int x, int z, IslandLayout[] nearby,
            int nearbyCount) {
        Shape s = shape(l);
        Place p = new Place(s, x, z);
        c.deepRamp = 1.0;
        if (p.in < BELLY_REACH) {
            c.bottomBase = Math.max(c.bottomBase, LEDGE_BELLY);
        }
        if (p.in < OVERHANG + QUIET || p.canyonEdge(s) < QUIET || p.bay - s.bayR < QUIET) {
            c.setNoiseScale(0.0);
            c.maxBottom = c.bottomBase;
        } else {
            c.maxBottom = Math.max(c.maxBottom, c.bottomBase + IslandVolume.DETAIL_NOISE * c.smoothHoriz);
        }
        // The outline's factor only pairs with a shell: where something else stands too near for one past the outline,
        // the column keeps the plain edge against what is there.
        boolean shaped = p.in < SOFT && clearOfOthers(l, x, z, nearby, nearbyCount, SHELL_CLEAR + (int) SOFT, 2);
        notches(c, s, p, false, shaped);
    }

    /**
     * The rim's shell: a column off the body within SOFT blocks of mesa {@code l}'s outline holds no rock, but carries
     * the shape it would have on the body times its distance out (see {@link Notches}), never over 0, where it would
     * otherwise be a flat -1. Interpolated against it, the cap's edge and the ledge's stand at the outline instead of
     * rounding back by up to a corner's width. Returns false, leaving the contribution as it was, for columns further
     * out, and where anything else stands near enough for the shell to reach its blocks (see {@link #clearOfOthers}).
     */
    static boolean shellColumn(IslandVolume.ColumnContrib c, IslandLayout l, int x, int z, IslandLayout[] nearby,
            int nearbyCount) {
        if (shellsOff) {
            return false;
        }
        Shape s = shape(l);
        Place p = new Place(s, x, z);
        if (p.in <= -SOFT || !clearOfOthers(l, x, z, nearby, nearbyCount, SHELL_CLEAR, 1)) {
            return false;
        }
        c.onBody = true;
        c.normDist = 1.0;
        c.smoothHoriz = 0.0;
        c.bottomBase = LEDGE_BELLY;
        c.maxBottom = LEDGE_BELLY;
        c.deepRamp = 1.0;
        c.setNoiseScale(0.0);
        notches(c, s, p, true, true);
        return true;
    }

    /**
     * True when nothing but mesa {@code l}'s own body stands on or near column (x, z): no other island's body, no
     * satellite, islet or rim ledge (the mesa's own included) and no land bridge, on the columns up to {@code reach}
     * blocks round it, every {@code stride} blocks. The terrain interpolates every block from the density corners up to
     * a corner's width round it, so a shell on a corner next to another's rock would lift that rock's edge, raised from
     * -1 towards 0.
     */
    private static boolean clearOfOthers(IslandLayout l, int x, int z, IslandLayout[] nearby, int nearbyCount,
            int reach, int stride) {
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
                    if (own ? onOwnExtra(l, px, pz, wx, wz)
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

    /** True on mesa {@code l}'s own satellites, islets or rim ledges at column (x, z), warped (wx, wz). */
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
     * Gives column {@code p} its {@link Notches} when a wall's cut or the outline reaches it; {@code off} past it, and
     * {@code shaped} where it takes the outline's factor.
     */
    private static void notches(IslandVolume.ColumnContrib c, Shape s, Place p, boolean off, boolean shaped) {
        double canyonEdge = p.canyonEdge(s);
        double bayEdge = p.bay - s.bayR;
        boolean ring = p.in < OVERHANG + SOFT;
        boolean canyon = canyonEdge < SOFT;
        boolean bay = bayEdge < SOFT;
        if (!ring && !canyon && !bay) {
            return;
        }
        double top = Math.min(s.plateau + PLANE, CEILING - TOP_MARGIN - s.altitude);
        c.topThickness = top;
        double t = Math.max(0.0, Math.min(s.length, p.along));
        // The canyon and the bay are one opening: its side the nearer of theirs, its floor that of the one the column
        // is further into, so neither's floor reaches beside the other's.
        double sideC = canyon ? side(Math.abs(p.across) - CANYON_HALF) : Double.POSITIVE_INFINITY;
        double sideB = bay ? side(bayEdge) : Double.POSITIVE_INFINITY;
        boolean intoBay = sideB < sideC;
        double open = canyon || bay ? Math.min(sideC, sideB) : Double.NaN;
        double floor = intoBay ? s.bayFloorDy + PLANE : s.floorPlane(t);
        // Past the outline the shell's factor is never over 0, on the body never under it, whatever the trace says.
        double rim = p.in >= SOFT || !shaped ? Double.NaN
                : off ? Math.max(-SOFT, Math.min(0.0, p.in)) / SOFT : Math.max(0.0, p.in) / SOFT;
        c.chamber = new Notches(top, rim,
                ring ? side(p.in - OVERHANG) : Double.NaN, LEDGE_DY - 1 + PLANE, capUnder(s, p.in), open, floor);
    }

    /**
     * The cap's underside, as a plane under its lowest block: nearly a block down near the outline, so the lowest block
     * stays where the cap's outer edge rounds off, and half a block down further in, so the open block under it stays
     * open where the wall's corner fills in.
     */
    private static double capUnder(Shape s, double in) {
        double t = Math.max(0.0, Math.min(1.0, (in - ROOF_FROM) / (ROOF_TO - ROOF_FROM)));
        return s.plateau - CAP + 1.0 - PLANE + (ROOF_LIFT - 1.0 + PLANE) * t;
    }

    /** A wall's side at {@code out} blocks past it: -1 to 1 over SOFT blocks either side, negative on its open side. */
    private static double side(double out) {
        return Math.max(-1.0, Math.min(1.0, out / SOFT));
    }

    /**
     * The shape of one column near the walls or the outline: under the top, the slot under the cap (between the ledge
     * and the cap's underside, open out past the wall) cut away, and the canyon and the bay (each open from its floor
     * up, inside its sides).
     *
     * <p>Each face's density is its signed distance at the terrain's fade, one per FADE_BLOCKS up and one per SOFT
     * across, so the corners either side of it are on its slope and the interpolated face stands on its plane. The
     * slot is the highest of its three faces'. The canyon and the bay, one opening, are its floor's height times its
     * side's ({@link #open}): interpolated over the corners, a product of a term linear in height and one linear across
     * puts the floor and the wall each on its plane and the corner between them nearly so, where the highest of the two
     * would fill a narrow floor with fillets a corner wide. Under the lowest floor's corner reach the plain body takes
     * over again.
     *
     * <p>Within SOFT blocks of the outline, inside and out, the whole column is multiplied by its distance in over SOFT
     * (the shell's, past the outline, is negative), and where both are negative the product is turned: the cap's and the
     * ledge's outer edges stand at the outline, where the corner past it would otherwise round them off by a corner's
     * width, and no rock reaches past it.
     */
    static final class Notches extends GeodeIsland.Chamber {
        private final double top;
        private final double rim;
        private final double ring;
        private final double ledge;
        private final double capUnder;
        private final double side;
        private final double floor;
        /** The lowest floor's corner reach: under it the plain body takes over again. */
        private final double from;

        Notches(double top, double rim, double ring, double ledge, double capUnder, double side, double floor) {
            this.top = top;
            this.rim = rim;
            this.ring = ring;
            this.ledge = ledge;
            this.capUnder = capUnder;
            this.side = side;
            this.floor = floor;
            double lowest = Math.min(Double.isNaN(ring) ? top : ledge, Double.isNaN(side) ? top : floor);
            from = lowest - IslandVolume.FADE_BLOCKS;
            carveHoriz = Double.POSITIVE_INFINITY;
            crackHoriz = Double.POSITIVE_INFINITY;
            crackFloorDy = Double.NEGATIVE_INFINITY;
            reachTopDy = Double.POSITIVE_INFINITY;
            reachBottomDy = Double.isNaN(rim) ? from : Double.NEGATIVE_INFINITY;
        }

        /**
         * A satellite or islet over the column is cut only by the slot under the cap, so none fills the ledge's headroom
         * where one runs into the rim; the canyon, the bay and the top leave it whole.
         */
        @Override
        public double carveAt(double dy) {
            return Double.isNaN(ring) ? Double.POSITIVE_INFINITY : slot(dy);
        }

        /** The slot under the cap: negative between the ledge and the cap's underside, past the wall. */
        private double slot(double dy) {
            double fade = IslandVolume.FADE_BLOCKS;
            return Math.max(ring, Math.max((ledge - dy) / fade, (dy - capUnder) / fade));
        }

        /** The column's density at {@code dy}, in place of the body's from the lowest floor's corner reach up. */
        @Override
        public double cut(double body, double dy) {
            double v = dy < from ? body : shaped(dy);
            if (Double.isNaN(rim)) {
                return v;
            }
            v = Math.max(-1.0, Math.min(1.0, v));
            return v < 0.0 && rim < 0.0 ? -v * rim : v * rim;
        }

        private double shaped(double dy) {
            double fade = IslandVolume.FADE_BLOCKS;
            double v = (top - dy) / fade;
            if (!Double.isNaN(ring)) {
                v = Math.min(v, slot(dy));
            }
            if (!Double.isNaN(side)) {
                v = Math.min(v, open(into(dy - floor), side));
            }
            return v;
        }

        /**
         * {@code blocks} into an opening's height (negative under its floor) at the terrain's fade, one per FADE_BLOCKS
         * as the top's: linear over the corners either side of the floor, held at 1 further up, so nothing open falls
         * under -1, which the terrain holds every density over.
         */
        private static double into(double blocks) {
            return Math.min(blocks, IslandVolume.FADE_BLOCKS) / IslandVolume.FADE_BLOCKS;
        }

        /**
         * An opening's density {@code into} its height and on its wall's {@code side}: negative only inside both. Beside
         * the opening, over its floor, the rock is at least BESIDE times its side, so a floor or top next to the opening
         * keeps its own shape: the plain product falls to nothing at the opening's floor all the way out.
         */
        private static double open(double into, double side) {
            if (into > 0.0 && side > 0.0) {
                return Math.max(into, BESIDE) * side;
            }
            return into > 0.0 || side < 0.0 ? into * side : -into * side;
        }
    }

    // ---- canyon ----------------------------------------------------------------------------------------------

    /** The canyon's centreline as x, z pairs, one per block along its axis, from the mouth on the outline inward. */
    public static double[] canyonPath(IslandLayout l) {
        Shape s = shape(l);
        int n = (int) Math.floor(s.length) + 1;
        double[] out = new double[2 * n];
        for (int i = 0; i < n; i++) {
            double[] p = s.point(i);
            out[2 * i] = p[0];
            out[2 * i + 1] = p[1];
        }
        return out;
    }

    /** The canyon floor's height over the altitude at column (x, z), its top block rounded down; NaN off the canyon. */
    public static double canyonFloorDy(IslandLayout l, int x, int z) {
        Shape s = shape(l);
        Place p = new Place(s, x, z);
        return p.inCanyon(s) ? s.floorDy(p.along) : Double.NaN;
    }

    /** True on the canyon's and the bay's columns. */
    public static boolean inCanyon(IslandLayout l, int x, int z) {
        Shape s = shape(l);
        Place p = new Place(s, x, z);
        return p.inCanyon(s) || p.inBay(s);
    }

    /** Where the cache goes: x, the bay's floor block, z, at the bay's middle. */
    public static int[] bayFloor(IslandLayout l) {
        Shape s = shape(l);
        return new int[] {(int) Math.round(s.bx), s.altitude + s.bayFloorDy, (int) Math.round(s.bz)};
    }

    /** The bay's radius. */
    static double bayRadius(IslandLayout l) {
        return shape(l).bayR;
    }

    /**
     * True where no carver may cut on mesa {@code l}: the ring's outer columns, from under the ledge's belly to the top,
     * so no cave holes the cap, the wall's face or the ledge.
     */
    static boolean keepsCarversOut(IslandLayout l, int x, int y, int z) {
        Shape s = shape(l);
        return y >= s.altitude - LEDGE_BELLY - SOFT && y <= s.altitude + s.plateau + SOFT
                && inDist(s, x, z) < OVERHANG + PAINT_DEPTH;
    }

    // ---- paint -----------------------------------------------------------------------------------------------

    /** One wall column of a mesa: the cap's and the wall's outer rock, or a canyon's or the bay's wall. */
    public static final class Column {
        private final Shape s;
        private final int bottomY;

        private Column(Shape s, int bottomY) {
            this.s = s;
            this.bottomY = bottomY;
        }

        /** The lowest y the paint may change in the column: the first block over the ledge or the floor beside it. */
        public int bottomY() {
            return bottomY;
        }

        /** The highest y the paint may change in the column: the top's block. */
        public int topY() {
            return s.altitude + s.plateau;
        }

        /** The band at height y: the same block at the same height all round the island. */
        public BlockState blockAt(int x, int y, int z) {
            int[] tops = s.bandTop;
            int lo = 0;
            int hi = tops.length - 1;
            while (lo < hi) {
                int mid = (lo + hi) >>> 1;
                if (tops[mid] < y) {
                    lo = mid + 1;
                } else {
                    hi = mid;
                }
            }
            return BANDS[s.bandColour[lo]];
        }
    }

    /**
     * The wall column (x, z) of {@code l}, or null: a body column of the cap or within PAINT_DEPTH in from the wall line,
     * or from a block inside to PAINT_DEPTH outside the canyon's or the bay's sides.
     */
    public static Column wallColumn(IslandLayout l, int x, int z) {
        Shape s = shape(l);
        if (normAt(l, x, z) >= 1.0) {
            return null;
        }
        Place p = new Place(s, x, z);
        int bottom = Integer.MAX_VALUE;
        if (p.in < OVERHANG + PAINT_DEPTH) {
            bottom = s.altitude + LEDGE_DY;
        }
        double out = Math.abs(p.across) - CANYON_HALF;
        if (p.along >= -SOFT && p.along <= s.length && out >= -1.0 && out < PAINT_DEPTH) {
            bottom = Math.min(bottom, s.altitude + (int) Math.ceil(s.floorPlane(p.along)));
        }
        double bay = p.bay - s.bayR;
        if (bay >= -1.0 && bay < PAINT_DEPTH) {
            bottom = Math.min(bottom, s.altitude + s.bayFloorDy + 1);
        }
        return bottom <= s.altitude + s.plateau ? new Column(s, bottom) : null;
    }
}
