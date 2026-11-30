package com.skylore.islands.worldgen;

import com.skylore.islands.config.SkyloreConfig;
import com.skylore.islands.worldgen.density.CellularIslandDensityFunction.IslandLayout;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Capsized islands: the whole island tilted 20 to 30 degrees, its top a long slope rising to a sheer cliff on the high
 * side.
 *
 * <p>The top is a flat slab {@link #faceHeight} thick, tilted as a plane in block space about the block column under
 * the island's centre (see {@link #riseAt}); the belly moves with it, so the island keeps its thickness. Facing the rise
 * heading the slab keeps its full thickness out to the outline and ends in a sheer face, cut {@link #FACE_INSET} blocks
 * inside the outline so every block of it stands on the island's own columns. Elsewhere it thins to the rim like the
 * plain top. The face shows tilted rock bands and one ore seam.
 *
 * <p>Everything here is a pure function of the layout and the block position. The terrain reads the top from
 * {@link #top} (through {@link IslandSurface#baseTop}) and the belly and face from {@link #shapeColumn}; the surface paint
 * reads the bands and the seam from {@link #cliffColumn}.
 */
public final class CapsizedIsland {
    /** Highest block a capsized island may reach. */
    private static final int CEILING = 304;
    /** Headroom for surface noise over the designed high side. */
    private static final int NOISE_MARGIN = 8;
    /** The high side stays this far under the top of the band the terrain fills over the altitude. */
    private static final int BAND_MARGIN = 10;
    /** The interpolated top stands up to about 1.2 blocks over the designed one. */
    private static final int TOP_MARGIN = 2;
    /**
     * Cliff face height: FACE_MIN at radius FACE_FROM_RADIUS, growing to FACE_MIN + FACE_SPREAD over the next
     * FACE_FULL_SPAN blocks of radius.
     */
    private static final double FACE_MIN = 20.0;
    private static final double FACE_SPREAD = 20.0;
    private static final int FACE_FROM_RADIUS = 45;
    private static final double FACE_FULL_SPAN = 65.0;
    /** Tilt in degrees: TILT_MIN to just under TILT_MIN + TILT_SPREAD. */
    private static final double TILT_MIN = 20.0;
    private static final double TILT_SPREAD = 10.0;
    /** Angles sampled round the outline for {@link #maxReach} and the rise heading. */
    private static final int REACH_SAMPLES = 64;

    /** Rise headings tried, evenly spaced, nearest the hash's own heading first. */
    private static final int HEADINGS = 16;
    /**
     * A heading is taken when the island reaches no further than {@link #maxReach} less this along it in block space, so
     * the high side stays under what {@link #fits} allowed for: the warp stretches some sides of an island by half.
     */
    private static final double REACH_SLACK = 3.0;

    /** Away from the cliff the slab thins to the rim over normDist TAPER_FROM to 1. */
    private static final double TAPER_FROM = 0.85;
    /**
     * Away from the face the belly reaches at least RIM_BELLY times the warped blocks to the outline under the moved
     * altitude, up to RIM_BELLY_MAX: the plain belly thins to nothing over the rim's last blocks, so on a tilted rim
     * its foot would climb inward with the slope, and the thin edge, crossing the 8-block rows of density corners,
     * would break into loose chips.
     */
    private static final double RIM_BELLY = 1.5;
    private static final double RIM_BELLY_MAX = 8.0;
    /** The slab carries this share of the plain top's surface noise. */
    private static final double NOISE_SHARE = 0.3;
    /** Within SECTOR_FULL of the high side's direction the slab keeps its full thickness; past SECTOR_EDGE it tapers. */
    private static final double SECTOR_FULL = StrictMath.toRadians(60.0);
    private static final double SECTOR_EDGE = StrictMath.toRadians(75.0);

    /**
     * The face stands this many blocks inside the outline. Density corners are 4 blocks apart, and the face falls
     * between the last corner inside it and the first outside; that one must still be on the body, where the face's cut
     * shapes it (see {@link Face}), not off it at a flat -1, or the face's top and foot round back by a corner's width.
     * Inside the outline the face's rock also stays on the island's own columns.
     */
    private static final double FACE_INSET = 7.0;
    /** Cliff columns: high side columns within this many blocks in from the face (or out past it). */
    private static final double CLIFF_DEPTH = 6.0;
    /** The face's cut scales the body over this many blocks either side of it. */
    private static final double FACE_SOFT = 4.0;
    /**
     * Columns within this many blocks in from the face (two rows of density corners) carry no body or surface noise;
     * the top's noise fades in over NOISE_FADE blocks further in.
     */
    private static final double QUIET_DEPTH = 2.0 * FACE_SOFT;
    private static final double NOISE_FADE = 8.0;
    /**
     * Under the face the belly reaches this far below the moved altitude, and the slab stands {@link #faceHeight} less
     * this, plus FOOT_ROUNDING, over it, never more than 40 blocks in all. The density corners round the face's foot
     * inward over its last couple of blocks, so the face stands sheer for faceHeight and shows at most 40 from top to
     * foot.
     */
    private static final double FACE_FOOT = 8.0;
    private static final double FOOT_ROUNDING = 2.0;
    /** Past the cliff columns the belly eases from FACE_FOOT back to the plain one over this many blocks. */
    private static final double FOOT_BLEND = 8.0;
    /**
     * High side columns within this many blocks in from the face carry full density through their middle, the cliff
     * columns and the next row of density corners in: the face is interpolated between them, and an inland corner thin
     * in its middle and full near its top would lean the face's top out over its foot.
     */
    private static final double RAMP_DEPTH = 10.0;
    /**
     * The warp stretches or squeezes distances to the outline at most this many times: no column further out is
     * measured, and a measure past either bound is held to it.
     */
    private static final double MAX_STRETCH = 3.0;
    /** The belly stays this far inside the column band's lower pad, as a shattered island's does. */
    private static final double BAND_SPARE = 12.0;

    /** The cliff's rock bands, a band BAND_MIN to BAND_MIN + BAND_SPREAD - 1 blocks tall. */
    private static final BlockState[] BANDS = {Blocks.STONE.defaultBlockState(), Blocks.TUFF.defaultBlockState(),
            Blocks.ANDESITE.defaultBlockState(), Blocks.GRANITE.defaultBlockState(), Blocks.CALCITE.defaultBlockState()};
    private static final int BAND_MIN = 3;
    private static final int BAND_SPREAD = 3;
    /** The seam runs through the outer SEAM_REACH blocks of the face's rock. */
    private static final double SEAM_REACH = 3.0;
    /** One seam block in this many is ore. */
    private static final int SEAM_ONE_IN = 12;
    /** Shallow seams lie SHALLOW_MIN to SHALLOW_MIN + 5 blocks under the column's real top. */
    private static final int SHALLOW_MIN = 4;
    /** Deep seams lie DEEP_MIN to faceHeight - DEEP_FACE_SPARE under it, and only on faces DEEP_FACE_MIN or taller. */
    private static final int DEEP_MIN = WallOres.REDSTONE_FROM;
    private static final int DEEP_FACE_SPARE = 5;
    private static final double DEEP_FACE_MIN = 30.0;
    /** Paint leaves this many layers of the cliff's top as the surface laid them. */
    static final int KEPT_TOP_LAYERS = 3;

    private static final double TAU = Math.PI * 2.0;

    private CapsizedIsland() {
    }

    // ---- picking ---------------------------------------------------------------------------------------------

    /**
     * True when the island sits low enough for its high side, cliff face included, to stay under the world top and
     * inside the band the terrain fills over the altitude.
     */
    public static boolean fits(IslandLayout l) {
        double rise = faceHeight(l) + StrictMath.tan(tiltRadians(l)) * maxReach(l);
        return l.altitude + rise + NOISE_MARGIN <= CEILING
                && rise <= com.skylore.islands.worldgen.IslandLayout.Y_PAD_ABOVE - BAND_MARGIN;
    }

    /** Height of the sheer face on the high side: 20 blocks on the smallest islands, 40 on the largest. */
    static double faceHeight(IslandLayout l) {
        double t = Math.max(0.0, Math.min(1.0, (l.baseRadius - FACE_FROM_RADIUS) / FACE_FULL_SPAN));
        return FACE_MIN + FACE_SPREAD * t;
    }

    /** The island's tilt in radians, from 20 to 30 degrees by hash. */
    static double tiltRadians(IslandLayout l) {
        long h = (l.cellHash ^ 0x5851F42D4C957F2DL) * 0xC2B2AE3D27D4EB4FL;
        h ^= h >>> 33;
        double fraction = ((h >>> 40) & 1023) / 1024.0;
        return StrictMath.toRadians(TILT_MIN + TILT_SPREAD * fraction);
    }

    /** The farthest the island's outline reaches from its centre, over {@link #REACH_SAMPLES} angles. */
    static double maxReach(IslandLayout l) {
        double reach = 0.0;
        for (int i = 0; i < REACH_SAMPLES; i++) {
            reach = Math.max(reach, Volcano.effectiveRadius(l, i * 2.0 * Math.PI / REACH_SAMPLES));
        }
        return reach;
    }

    // ---- shape -----------------------------------------------------------------------------------------------

    /** What the island's tilt, cliff, bands and seam depend on, worked out once per island. Never written after. */
    private static final class Shape {
        /** The block column under the island's centre, which the tilt pivots round. */
        final double cx;
        final double cz;
        /** The rise heading, a unit vector in block space, and blocks of rise per block along it. */
        final double hx;
        final double hz;
        final double tan;
        /** The offset along the heading is held within plus or minus this ({@link #maxReach}). */
        final double reach;
        final double face;
        /** The warped angle, from the centre, of the outline's highest point: the middle of the cliff. */
        final double sectorAngle;
        final int bandHeight;
        final int bandStride;
        final int bandOffset;
        final long bandSeed;
        final boolean seamDeep;
        final int seamDepth;
        final int seamThickness;
        final long seamSeed;

        Shape(IslandLayout l) {
            long[] c = com.skylore.islands.worldgen.IslandLayout.unwarp(l.centerX, l.centerZ);
            cx = c[0];
            cz = c[1];
            tan = StrictMath.tan(tiltRadians(l));
            reach = maxReach(l);
            face = faceHeight(l);

            // The outline's points in block space, from the centre.
            double[] ox = new double[REACH_SAMPLES];
            double[] oz = new double[REACH_SAMPLES];
            for (int i = 0; i < REACH_SAMPLES; i++) {
                double a = i * TAU / REACH_SAMPLES;
                double r = Volcano.effectiveRadius(l, a);
                long[] b = com.skylore.islands.worldgen.IslandLayout.unwarp(l.centerX + r * StrictMath.cos(a),
                        l.centerZ + r * StrictMath.sin(a));
                ox[i] = b[0] - cx;
                oz[i] = b[1] - cz;
            }
            long h = mix(l.cellHash ^ 0x3C6EF372FE94F82BL);
            double start = ((h >>> 8) & 0xFFFF) * (TAU / 65536.0);
            // The heading nearest the hash's whose real reach fits; failing that, the one reaching least.
            double bestAngle = start;
            double bestReach = Double.POSITIVE_INFINITY;
            for (int k = 0; k < HEADINGS; k++) {
                int turn = (k + 1) / 2 * (k % 2 == 1 ? 1 : -1);
                double a = start + turn * (TAU / HEADINGS);
                double r = farthest(ox, oz, StrictMath.cos(a), StrictMath.sin(a));
                if (r + REACH_SLACK <= reach) {
                    bestAngle = a;
                    break;
                }
                if (r < bestReach) {
                    bestReach = r;
                    bestAngle = a;
                }
            }
            hx = StrictMath.cos(bestAngle);
            hz = StrictMath.sin(bestAngle);
            int high = 0;
            for (int i = 1; i < REACH_SAMPLES; i++) {
                if (ox[i] * hx + oz[i] * hz > ox[high] * hx + oz[high] * hz) {
                    high = i;
                }
            }
            sectorAngle = high * TAU / REACH_SAMPLES;

            long b = mix(h ^ 0x6A09E667F3BCC908L);
            bandHeight = BAND_MIN + (int) Math.floorMod(b, (long) BAND_SPREAD);
            // A stride of 2 or 3, give or take the band's own bit, never lands on the band below's block.
            bandStride = 2 + (int) ((b >>> 8) & 1);
            bandOffset = (int) Math.floorMod(b >>> 16, (long) BANDS.length);
            bandSeed = mix(b ^ 0xBB67AE8584CAA73BL);
            seamDeep = face >= DEEP_FACE_MIN && ((b >>> 24) & 1) == 0;
            seamThickness = 2 + (int) ((b >>> 25) & 1);
            int deepest = (int) Math.floor(face) - DEEP_FACE_SPARE;
            seamDepth = seamDeep ? DEEP_MIN + (int) Math.floorMod(b >>> 32, (long) (deepest - DEEP_MIN + 1))
                    : SHALLOW_MIN + (int) Math.floorMod(b >>> 32, 6L);
            seamSeed = mix(b ^ 0x3C6EF372FE94F82AL);
        }
    }

    /** The farthest of the points (ox, oz) along unit vector (hx, hz). */
    private static double farthest(double[] ox, double[] oz, double hx, double hz) {
        double r = Double.NEGATIVE_INFINITY;
        for (int i = 0; i < ox.length; i++) {
            r = Math.max(r, ox[i] * hx + oz[i] * hz);
        }
        return r;
    }

    private static long mix(long h) {
        h *= 0xC2B2AE3D27D4EB4FL;
        h ^= h >>> 33;
        h *= 0xFF51AFD7ED558CCDL;
        return h ^ h >>> 33;
    }

    private static final SharedIslandBuilds<Shape> SHARED = new SharedIslandBuilds<>(Shape::new);

    /** The island's shape, worked out once for every thread (each outline point is unwarped) and kept on the layout. */
    private static Shape shape(IslandLayout l) {
        if (l.typeShape instanceof Shape s) {
            return s;
        }
        Shape s = SHARED.get(l);
        l.typeShape = s;
        return s;
    }

    /** The rise heading, a unit vector {x, z} in block space. */
    static double[] heading(IslandLayout l) {
        Shape s = shape(l);
        return new double[] {s.hx, s.hz};
    }

    /** Height of each rock band on the cliff, 3 to 5 blocks. */
    static int bandHeight(IslandLayout l) {
        return shape(l).bandHeight;
    }

    /** Blocks under the column's real top (see {@link Column#blockAt}) of the seam's highest row. */
    static int seamDepth(IslandLayout l) {
        return shape(l).seamDepth;
    }

    /** Rows in the seam's stripe, 2 or 3. */
    static int seamThickness(IslandLayout l) {
        return shape(l).seamThickness;
    }

    /** True for a deep seam (gold, redstone, lapis), false for a shallow one (coal, iron, copper). */
    static boolean seamDeep(IslandLayout l) {
        return shape(l).seamDeep;
    }

    /**
     * How far the tilt lifts block column (x, z) (lowers it when negative): the tilt's slope times the column's offset
     * from the block column under the centre along the rise heading, the offset held within {@link #maxReach} so the
     * high side never passes what {@link #fits} allowed for.
     */
    public static double riseAt(IslandLayout l, int x, int z) {
        Shape s = shape(l);
        double off = (x - s.cx) * s.hx + (z - s.cz) * s.hz;
        return s.tan * Math.max(-s.reach, Math.min(s.reach, off));
    }

    /** 1 for columns facing the high side, 0 for the rest, eased between the two sector edges. */
    private static double highSide(Shape s, double angle) {
        double d = angle - s.sectorAngle;
        d = Math.abs(d - TAU * Math.floor((d + Math.PI) / TAU));
        if (d <= SECTOR_FULL) {
            return 1.0;
        }
        if (d >= SECTOR_EDGE) {
            return 0.0;
        }
        double t = (SECTOR_EDGE - d) / (SECTOR_EDGE - SECTOR_FULL);
        return t * t * (3.0 - 2.0 * t);
    }

    /** Top thickness of the island's highest point and its rim: the band's top less the slack the terrain needs. */
    private static double topCap(IslandLayout l) {
        return Math.min(CEILING - TOP_MARGIN - l.altitude,
                com.skylore.islands.worldgen.IslandLayout.Y_PAD_ABOVE - BAND_MARGIN);
    }

    /**
     * Top thickness of a capsized island at block column (x, z): the slab, {@link #faceHeight} thick with a share of the
     * surface noise and no steps, thinning to the rim away from the high side, then lifted by {@link #riseAt}. Kept
     * under the world top and the band's top, which only a column the warp stretches far out could pass.
     */
    static double top(IslandLayout l, double normDist, double angle, double smoothHoriz, double macroNoise,
            double topSurfaceNoise, int x, int z) {
        Shape s = shape(l);
        double w = highSide(s, angle);
        double k = 1.0;
        if (normDist > TAPER_FROM) {
            double t = Math.min(1.0, (normDist - TAPER_FROM) / (1.0 - TAPER_FROM));
            double taper = 1.0 - t * t;
            k = taper + (1.0 - taper) * w;
        }
        double noise = NOISE_SHARE * (topSurfaceNoise + 0.5 * macroNoise);
        if (w > 0.0) {
            double depth = rim(l, s, x, z, normDist, angle);
            if (depth < QUIET_DEPTH + NOISE_FADE) {
                // The noise dies out towards the face, so the face keeps its height and falls at one place between
                // its density corners at every height.
                double q = Math.min(1.0, (QUIET_DEPTH + NOISE_FADE - depth) / NOISE_FADE);
                noise *= 1.0 - w * q * q * (3.0 - 2.0 * q);
            }
        }
        double top = k * (Math.min(s.face + FOOT_ROUNDING, FACE_MIN + FACE_SPREAD) - FACE_FOOT + noise) + riseAt(l, x, z);
        return Math.min(top, topCap(l));
    }

    /** normDist of block column (x, z) of {@code l}, as the terrain works it out. */
    private static double normAt(IslandLayout l, int x, int z) {
        double dx = x + com.skylore.islands.worldgen.IslandLayout.warpOffsetX(x, z) - l.centerX;
        double dz = z + com.skylore.islands.worldgen.IslandLayout.warpOffsetZ(x, z) - l.centerZ;
        return Math.sqrt(dx * dx + dz * dz) / Volcano.effectiveRadius(l, Math.atan2(dz, dx));
    }

    /** A column's place against the face: worked out once per column and thread, for the top and the body. */
    private static final class Rim {
        IslandLayout l;
        long key;
        int generation;
        /** Blocks in from the face (negative out past it), +infinity away from the high rim. */
        double depth;
    }

    private static final ThreadLocal<Rim> LAST_RIM = ThreadLocal.withInitial(Rim::new);

    /**
     * Blocks in from the face to body column (x, z), at normDist {@code n} and warped angle {@code angle}: negative out
     * past it, +infinity away from the high rim. Only
     * columns facing the high side within about RAMP_DEPTH blocks of the face are measured, out to the outline along
     * normDist's gradient in blocks; the face is FACE_INSET in from the outline, coming out to it over the sector's eased
     * sides.
     */
    private static double rim(IslandLayout l, Shape s, int x, int z, double n, double angle) {
        Rim r = LAST_RIM.get();
        long key = com.skylore.islands.worldgen.IslandLayout.packedXZ(x, z);
        int generation = SkyloreConfig.generation();
        if (r.l == l && r.key == key && r.generation == generation) {
            return r.depth;
        }
        r.l = l;
        r.key = key;
        r.generation = generation;
        r.depth = Double.POSITIVE_INFINITY;
        double warped = (1.0 - n) * Volcano.effectiveRadius(l, angle);
        double w = highSide(s, angle);
        if (w > 0.0 && warped < MAX_STRETCH * (FACE_INSET + RAMP_DEPTH)) {
            double gx = 0.5 * (normAt(l, x + 1, z) - normAt(l, x - 1, z));
            double gz = 0.5 * (normAt(l, x, z + 1) - normAt(l, x, z - 1));
            double g = Math.max(1e-6, Math.sqrt(gx * gx + gz * gz));
            double ux = gx / g;
            double uz = gz / g;
            // Out along the gradient a block at a time to the outline: normDist bends too much with the warp for its
            // gradient alone to say how far that is.
            double blocks = Double.POSITIVE_INFINITY;
            double before = n;
            for (int k = 1; k <= FACE_INSET + RAMP_DEPTH; k++) {
                double at = normAt(l, x + (int) Math.round(k * ux), z + (int) Math.round(k * uz));
                if (at >= 1.0) {
                    blocks = k - 1 + (1.0 - before) / Math.max(1e-6, at - before);
                    break;
                }
                before = at;
            }
            // Where the warp folds the gradient can point anywhere; the warp's stretch bounds the answer either way.
            // Towards the sides of the high side the face comes out to the outline, so it meets the plain rim there.
            r.depth = Math.max(warped / MAX_STRETCH, Math.min(warped * MAX_STRETCH, blocks)) - FACE_INSET * w;
        }
        return r.depth;
    }

    /**
     * The belly of a column {@code depth} blocks in from the face, where the plain belly is {@code belly} deep and the
     * column faces the high side by {@code w}: FACE_FOOT under the face's columns, so the face is as tall as designed
     * whatever the island's thickness there, easing back to the plain belly over FOOT_BLEND blocks further in.
     */
    private static double faceBelly(double belly, double depth, double w) {
        if (depth >= CLIFF_DEPTH + FOOT_BLEND) {
            return belly;
        }
        double t = Math.max(0.0, Math.min(1.0, (CLIFF_DEPTH + FOOT_BLEND - depth) / FOOT_BLEND));
        return belly + (FACE_FOOT - belly) * w * t * t * (3.0 - 2.0 * t);
    }

    /** Depth under the layout's altitude of a belly {@code belly} deep, moved up by {@code rise}, kept inside the band. */
    private static double movedBelly(double belly, double rise) {
        return Math.min(belly - rise, com.skylore.islands.worldgen.IslandLayout.Y_PAD_BELOW - BAND_SPARE);
    }

    /**
     * Moves body column (x, z)'s belly with the tilt (the top already carries it, see {@link #top}) and cuts the high
     * side's face. The column's profile is moved by whole blocks of the rise too, so the body's vertical shape stays
     * the plain one about a moved altitude: anchored at the layout's own altitude, a column lifted by 80 blocks would
     * thin to almost nothing under its top and one sunk by 80 would stand nearly full up to it.
     */
    static void shapeColumn(IslandVolume.ColumnContrib c, IslandLayout l, int x, int z) {
        Shape s = shape(l);
        double rise = riseAt(l, x, z);
        com.skylore.islands.worldgen.IslandLayout.WarpedPoint p =
                com.skylore.islands.worldgen.IslandLayout.warpedPoint(x, z, SkyloreConfig.cellSize());
        double angle = Math.atan2(p.wz - l.centerZ, p.wx - l.centerX);
        double depth = rim(l, s, x, z, c.normDist, angle);
        double belly = Math.max(c.bottomBase, Math.min(RIM_BELLY_MAX,
                RIM_BELLY * (1.0 - c.normDist) * Volcano.effectiveRadius(l, angle)));
        belly = faceBelly(belly, depth, highSide(s, angle));
        int lift = (int) Math.floor(rise);
        c.altitude += lift;
        c.topThickness -= lift;
        c.bottomBase = movedBelly(belly, rise) + lift;
        c.maxBottom = c.bottomBase + IslandVolume.DETAIL_NOISE * c.smoothHoriz;
        for (int i = 0; i < c.satCount; i++) {
            c.sats[i].yOffset -= lift;
        }
        if (depth < RAMP_DEPTH) {
            // Full density through the middle of the column, as at the rim, so the face stands plumb.
            c.deepRamp = 1.0;
        }
        if (depth < QUIET_DEPTH) {
            // Without the body's noise on the corners round it, the face falls at one place between them at every
            // height; with it, the column at the face would be rock at some heights and air at others.
            c.setNoiseScale(0.0);
            c.maxBottom = c.bottomBase;
        }
        if (depth < FACE_SOFT) {
            c.chamber = new Face(depth, c.topThickness);
        }
    }

    /**
     * The face's cut in one column, {@code depth} blocks in from the face. A level cut, as a crack's side is, would
     * round the face's top back by a corner's width wherever the face falls between two density corners: the body's
     * density thins to nothing over the 8 blocks under the slab's top, so there the cut would win further in than
     * through the middle. So inside the face the body is scaled, and outside it the cut thins under the top just as the
     * body does: the face then falls at the same place between two corners at every height but the foot. An islet over
     * the column is left whole: cut on the body's columns and not past the outline, it would leave its outer part
     * floating.
     */
    static final class Face extends GeodeIsland.Chamber {
        /** 1 from FACE_SOFT blocks in, falling to 0 at the face and -1 FACE_SOFT blocks out. */
        private final double scale;
        /** The column's top dy, about its moved altitude. */
        private final double top;

        Face(double depth, double top) {
            scale = Math.max(-1.0, depth / FACE_SOFT);
            this.top = top;
            carveHoriz = Double.POSITIVE_INFINITY;
            crackHoriz = Double.POSITIVE_INFINITY;
            crackFloorDy = Double.NEGATIVE_INFINITY;
            reachTopDy = Double.POSITIVE_INFINITY;
            reachBottomDy = Double.NEGATIVE_INFINITY;
        }

        /** The face leaves a satellite or islet over the column whole. */
        @Override
        public double carveAt(double dy) {
            return Double.POSITIVE_INFINITY;
        }

        /** The body's density {@code body} at {@code dy} with the face cut into it: never positive outside the face. */
        @Override
        public double cut(double body, double dy) {
            if (scale >= 0.0) {
                return body * scale;
            }
            double underTop = Math.max(0.0, Math.min(1.0, (top - dy) / IslandVolume.FADE_BLOCKS));
            return Math.min(body, scale * underTop);
        }
    }

    // ---- cliff -----------------------------------------------------------------------------------------------

    /**
     * One cliff column of a capsized island, with what its blocks depend on worked out once: tilted rock bands from the
     * top to the belly, and the seam's stripe through the face's outer rock.
     */
    public static final class Column {
        private final Shape s;
        /** The tilt's rise here. */
        private double rise;
        /**
         * The column's highest rock as the terrain draws it, which the seam is measured down from; Integer.MIN_VALUE
         * where the column holds no rock (out past the face).
         */
        private int seamTop;
        /** Blocks in from the face (negative outside it). */
        private double faceDepth;
        private int topY;
        private int bottomY;
        private long key;
        private int generation;
        private boolean cliff;

        private Column(Shape s) {
            this.s = s;
        }

        /** The highest y the island's rock can reach in the column. */
        public int topY() {
            return topY;
        }

        /** The lowest y the island's rock can reach in the column. */
        public int bottomY() {
            return bottomY;
        }

        /**
         * The block at (x, y, z) of the column: the seam's ore about one stripe block in {@link #SEAM_ONE_IN} in the
         * face's outer rock, otherwise the rock band at its height over the tilted plane. The seam lies its depth under
         * the column's real top, so a deep seam's redstone and lapis are always 25 blocks or more under the ground over
         * them, also on the sides of the high side where the slab thins.
         */
        public BlockState blockAt(int x, int y, int z) {
            long under = (long) seamTop - y;
            if (faceDepth < SEAM_REACH && under >= s.seamDepth && under < s.seamDepth + s.seamThickness) {
                BlockState ore = seamOre(s, x, y, z);
                if (ore != null) {
                    return ore;
                }
            }
            return band(s, y - rise);
        }
    }

    /** The rock band at {@code v} blocks over the tilted plane through the altitude. */
    private static BlockState band(Shape s, double v) {
        long k = (long) Math.floor(v / s.bandHeight);
        int jitter = (int) (mix(s.bandSeed ^ k * 0x9E3779B97F4A7C15L) & 1);
        return BANDS[(int) Math.floorMod(k * s.bandStride + s.bandOffset + jitter, (long) BANDS.length)];
    }

    /** The seam's ore at (x, y, z), or null for plain rock: coal, iron and copper when shallow, gold, redstone and lapis deep. */
    private static BlockState seamOre(Shape s, int x, int y, int z) {
        long h = WallOres.hash(s.seamSeed, x, y, z);
        if (Math.floorMod(h, (long) SEAM_ONE_IN) != 0) {
            return null;
        }
        int pick = (int) Math.floorMod(h >>> 20, 100L);
        if (s.seamDeep) {
            return pick < 40 ? Blocks.GOLD_ORE.defaultBlockState()
                    : pick < 70 ? Blocks.REDSTONE_ORE.defaultBlockState() : Blocks.LAPIS_ORE.defaultBlockState();
        }
        return pick < 45 ? Blocks.COAL_ORE.defaultBlockState()
                : pick < 75 ? Blocks.IRON_ORE.defaultBlockState() : Blocks.COPPER_ORE.defaultBlockState();
    }

    private static final ThreadLocal<Object[]> LAST_COLUMN = ThreadLocal.withInitial(() -> new Object[2]);

    /**
     * The cliff column (x, z) of {@code l}: a body column facing the high side within CLIFF_DEPTH blocks in from the face,
     * or between the face and the outline.
     */
    public static Column cliffColumn(IslandLayout l, int x, int z) {
        Object[] last = LAST_COLUMN.get();
        long key = com.skylore.islands.worldgen.IslandLayout.packedXZ(x, z);
        int generation = SkyloreConfig.generation();
        if (last[0] == l && last[1] instanceof Column c && c.key == key && c.generation == generation) {
            return c.cliff ? c : null;
        }
        Column c = buildColumn(l, x, z);
        c.key = key;
        c.generation = generation;
        last[0] = l;
        last[1] = c;
        return c.cliff ? c : null;
    }

    private static Column buildColumn(IslandLayout l, int x, int z) {
        Shape s = shape(l);
        Column c = new Column(s);
        com.skylore.islands.worldgen.IslandLayout.WarpedPoint p =
                com.skylore.islands.worldgen.IslandLayout.warpedPoint(x, z, SkyloreConfig.cellSize());
        double dx = p.wx - l.centerX;
        double dz = p.wz - l.centerZ;
        double angle = Math.atan2(dz, dx);
        double n = Math.sqrt(dx * dx + dz * dz) / Volcano.effectiveRadius(l, angle);
        if (n >= 1.0) {
            return c;
        }
        double depth = rim(l, s, x, z, n, angle);
        if (depth >= CLIFF_DEPTH) {
            return c;
        }
        c.cliff = true;
        c.rise = riseAt(l, x, z);
        c.faceDepth = depth;
        double smoothHoriz = Math.cos(n * (Math.PI / 2.0));
        double macro = IslandVolume.surfaceNoise2D(x, z);
        c.topY = l.altitude + (int) Math.ceil(top(l, n, angle, smoothHoriz, macro, IslandSurface.topSurfaceNoise(x, z), x, z))
                + TOP_MARGIN;
        double belly = IslandVolume.bottomBase(l, smoothHoriz, macro);
        if (com.skylore.islands.worldgen.IslandLayout.isLargeLand(l)) {
            belly += IslandVolume.spireDepth(x, z, smoothHoriz, belly);
        }
        belly = Math.max(belly, Math.min(RIM_BELLY_MAX, RIM_BELLY * (1.0 - n) * Volcano.effectiveRadius(l, angle)));
        double under = movedBelly(faceBelly(belly, depth, highSide(s, angle)), c.rise);
        c.bottomY = l.altitude - (int) Math.ceil(under + IslandVolume.DETAIL_NOISE * smoothHoriz) - TOP_MARGIN;
        c.seamTop = Integer.MIN_VALUE;
        if (depth >= SEAM_REACH) {
            return c;
        }
        ShatteredIsland.ColumnTerrain terrain = new ShatteredIsland.ColumnTerrain(x, z, c.bottomY, c.topY);
        for (int y = c.topY; y >= c.bottomY; y--) {
            if (terrain.density(y) > 0.0) {
                c.seamTop = y;
                break;
            }
        }
        return c;
    }
}
