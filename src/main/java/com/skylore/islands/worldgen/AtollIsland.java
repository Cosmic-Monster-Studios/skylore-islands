package com.skylore.islands.worldgen;

import com.skylore.islands.worldgen.density.CellularIslandDensityFunction.IslandLayout;
import com.skylore.islands.worldgen.density.CellularIslandDensityFunction.WaterColumn;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SeaPickleBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

/**
 * Atoll islands: a low ring round a round hole straight through the island, a lagoon running round the ring's crest.
 *
 * <p>Everything here is a pure function of the layout and the block position. The hole, the ring and the lagoon are
 * fitted to the island once, in blocks ({@link Shape}), from the block distance in from the outline that a grid on
 * the corner columns keeps ({@link OutlineGrid.Trace#deepGrid}), since the warp stretches normDist up to about three
 * times in blocks. The hole is a circle round the column near the centre that lies deepest in, as wide as leaves the
 * ring {@link #MIN_RING} wide at its narrowest; across the ring, {@link #ringHoriz} runs from the hole's wall and the
 * outline to 1 on the crest, where the two distances meet. The crest is traced once along every heading from the
 * hole's centre and kept as a radius per heading, so the lagoon is a band of one block width round it at one level,
 * with a bank on both sides. One or two notches ({@link FallWorks}, on the four axes) let it spill down the hole's
 * wall into a catch pool on a rock ledge jutting into the hole.
 *
 * <p>Terrain shapes the ring ({@link #top}, {@link #shapeColumn}: no body over the hole, whose wall is a cut through
 * every height, so the island's own islets and hanging rock over it go too). The water columns ({@link #waterColumn})
 * lay the lagoon, its banks, the notches, falls and pools to the block, as every column of a paddy's terraces does.
 */
public final class AtollIsland {
    /** The hole's radius stays within these, in warped blocks. */
    public static final double MIN_HOLE = 24.0;
    public static final double MAX_HOLE = 44.0;
    /** The hole's radius is this share of the outline's least reach, within the bounds above. */
    private static final double HOLE_SHARE = 0.4;
    /** The ring is at least this wide at its narrowest, in warped blocks. */
    public static final double MIN_RING = 36.0;

    /** The fitted hole's radius in blocks: FULL_MIN to FULL_MAX, or SMALL_MIN to SMALL_MAX on a smaller atoll. */
    static final int FULL_MIN = 24;
    static final int FULL_MAX = 44;
    static final int SMALL_MIN = 18;
    static final int SMALL_MAX = 23;
    /** A smaller atoll's ring is at least this wide at its narrowest, in blocks. */
    static final int SMALL_RING = 28;
    /** The hole's centre lies at most this many blocks from the column under the island's centre. */
    static final int MOVE = 24;
    /** How the hole was fitted. */
    static final int FIT_FULL = 0;
    static final int FIT_SMALL = 1;
    static final int FIT_NONE = 2;

    /** The crest stands this share of the plain island's height over the altitude. */
    private static final double CREST_SHARE = 0.6;
    private static final double TOP_POW = 0.7;
    /** The ring's inner side rises to the crest as 1 - (1 - t)^INNER_POW, steep at the wall and flat at the crest. */
    private static final double INNER_POW = 2.5;
    /**
     * The inner side's profile starts this many blocks inside the hole, so the hole's wall cuts it where it already
     * stands high: the wall is a cliff, not a slope down to a lip.
     */
    static final double WALL_SHIFT = 24.0;
    /** The belly is this share of the plain island's depth over {@link #ringHoriz}. */
    private static final double BELLY_SHARE = 0.55;
    private static final double BELLY_POW = 1.35;

    /**
     * The lagoon's half-width in half blocks: HALF2_MIN to HALF2_MIN + HALF2_SPREAD - 1 (5.5 to 7.5 blocks, the lagoon
     * 11 to 15 columns across), never under HALF2_LEAST (10 across) where it is narrowed.
     */
    static final int HALF2_MIN = 11;
    private static final int HALF2_SPREAD = 5;
    static final int HALF2_LEAST = 10;
    /** The banks are this many columns wide; past them at least OUTSIDE_MIN blocks of ring before the outline. */
    static final int BANK_W = 3;
    static final int OUTSIDE_MIN = 4;
    /** The lagoon's water is DEPTH_MIN or one more deep. */
    static final int DEPTH_MIN = 2;
    /** Air over the lagoon's water, so no bank ground roofs its edges. */
    private static final int LAGOON_AIR = 2;
    /** Past the banks the ground falls at most BANK_FALL a block; it rises at most EDGE_RISE a block from the edge. */
    private static final double BANK_FALL = 2.0;
    private static final double EDGE_RISE = 2.5;
    /** The body's noise fades out over this many blocks in to the banks and the notch's ridge. */
    private static final double NOISE_FADE = 4.0;
    /** The body carries full density through its middle within RAMP_NEAR of either edge, none past RAMP_FAR. */
    private static final double RAMP_NEAR = 4.0;
    private static final double RAMP_FAR = 12.0;

    /** Each fall drops DROP_MIN to DROP_MIN + DROP_SPREAD - 1 blocks. */
    static final int DROP_MIN = 14;
    static final int DROP_SPREAD = 11;
    /** Pool radius: POOL_R_MIN or one more. */
    static final int POOL_R_MIN = 5;
    /** The ledge reaches this far past the pool's rim. */
    static final double LEDGE_MARGIN = 4.0;
    /** Under the pool the ledge's belly reaches this far under the pool's bed, thinning away from it. */
    static final int BELLY_UNDER_POOL = 16;
    static final int LEDGE_MIN_THICK = 10;
    private static final double LEDGE_TAPER = 6.0;
    /** The ring behind a ledge carries its belly back this many blocks. */
    private static final int LEDGE_BACK = 12;
    /** The hole's wall is flat across a fall's ledge, behind its face, up to this far in. */
    private static final int FLAT_BACK = 8;
    /** The notch runs on a ridge, its sides falling CORRIDOR_SLOPE a block out to CORRIDOR columns from its middle. */
    static final int CORRIDOR = 6;
    private static final double CORRIDOR_SLOPE = 1.5;
    /** The hole's cut reaches this far into the ring past its wall. */
    private static final double CARVE_REACH = 4.8;
    /** Islands this big or bigger get two falls, opposite each other, where two fit. */
    static final int TWO_FALLS_RADIUS = 130;
    /** Trees are kept off within this many columns of a notch. */
    private static final int TREE_CLEAR = 2;

    /** Water column parts: these two, and the notch's, the fall's and the pool's from {@link FallWorks}. */
    public static final int NONE = FallWorks.NONE;
    public static final int LAGOON = 1;
    public static final int BANK = 2;

    /** Life on the lagoon's bed, SITE_STRIDE ints a site: x, y, z, kind and how many (sea pickles in the block). */
    public static final int SEA_PICKLE = 0;
    public static final int CORAL_BLOCK = 1;
    public static final int CORAL_FAN = 2;
    public static final int SITE_STRIDE = 5;

    private static final BlockState SAND = Blocks.SAND.defaultBlockState();
    private static final BlockState[] CORAL_BLOCKS = {Blocks.TUBE_CORAL_BLOCK.defaultBlockState(),
            Blocks.BRAIN_CORAL_BLOCK.defaultBlockState(), Blocks.BUBBLE_CORAL_BLOCK.defaultBlockState(),
            Blocks.FIRE_CORAL_BLOCK.defaultBlockState(), Blocks.HORN_CORAL_BLOCK.defaultBlockState()};
    private static final BlockState[] CORAL_FANS = {Blocks.TUBE_CORAL_FAN.defaultBlockState(),
            Blocks.BRAIN_CORAL_FAN.defaultBlockState(), Blocks.BUBBLE_CORAL_FAN.defaultBlockState(),
            Blocks.FIRE_CORAL_FAN.defaultBlockState(), Blocks.HORN_CORAL_FAN.defaultBlockState()};
    private static final long SHAPE_SALT = 0x3C6EF372A54FF53AL;
    private static final long LIFE_SALT = 0x510E527F9B05688CL;

    private AtollIsland() {
    }

    /** The hole's radius: 0.4 of the outline's least reach, 24 to 44 blocks. */
    public static double holeRadius(IslandLayout l) {
        return Math.max(MIN_HOLE, Math.min(MAX_HOLE, HOLE_SHARE * IslandType.minReach(l)));
    }

    /** True when the ring round the hole is at least {@link #MIN_RING} wide at every heading. */
    public static boolean fits(IslandLayout l) {
        return IslandType.minReach(l) >= holeRadius(l) + MIN_RING;
    }

    // ---- shape -----------------------------------------------------------------------------------------------

    /** What the island's hole, ring, lagoon and falls depend on, worked out once per island. Never written after. */
    static final class Shape {
        final int altitude;
        /** How the hole was fitted (FIT_*); FIT_NONE keeps the plain shape. */
        final int fit;
        /** The distance in from the edge of the body the island's plain rock holds alone. */
        final OutlineGrid grid;
        /** The greatest distance in within MOVE of the centre, at the hole's centre column (hx, hz). */
        final double deepest;
        final int hx;
        final int hz;
        /** The hole's radius in blocks. */
        final int radius;
        /** The crest's (and the banks' top block's) height over the altitude, the lagoon's level and its depth. */
        final int crestDy;
        final int lagoonY;
        final int depth;
        /** The ring's top on its crest, over the altitude, and the plain island's depth. */
        final double crestTop;
        final double islandDepth;
        /**
         * The crest's distance from the hole's centre and the lagoon's half-width in half blocks, per heading (HEADINGS
         * of them).
         */
        final float[] crest;
        final byte[] half;
        /** Headings where the lagoon was narrowed to leave ground outside its banks. */
        final int narrowed;
        /** One or two falls, each heading into the hole; the radius of each one's ledge round its pool's middle. */
        final FallWorks[] falls;
        final double ledgeR;
        /** Life sites, SITE_STRIDE ints each; the cache's ledge floor {x, y, z}; where the debug command lands. */
        final int[] life;
        final int[] cache;
        final int[] ringTop;

        Shape(IslandLayout l) {
            altitude = l.altitude;
            long[] c = com.skylore.islands.worldgen.IslandLayout.unwarp(l.centerX, l.centerZ);
            int cx = (int) c[0];
            int cz = (int) c[1];
            grid = new OutlineGrid.Trace(l, cx, cz, OutlineGrid.others(l)).deepGrid();
            double best = Double.NEGATIVE_INFINITY;
            int bx = cx;
            int bz = cz;
            for (int x = cx - MOVE; x <= cx + MOVE; x++) {
                for (int z = cz - MOVE; z <= cz + MOVE; z++) {
                    int dx = x - cx;
                    int dz = z - cz;
                    if (dx * dx + dz * dz > MOVE * MOVE) {
                        continue;
                    }
                    double d = grid.inDist(x, z);
                    if (d > best) {
                        best = d;
                        bx = x;
                        bz = z;
                    }
                }
            }
            deepest = best;
            hx = bx;
            hz = bz;
            if (best >= FULL_MIN + MIN_RING) {
                fit = FIT_FULL;
                radius = Math.min(FULL_MAX, Math.min(Math.max(FULL_MIN, (int) Math.floor(HOLE_SHARE * best)),
                        (int) Math.floor(best - MIN_RING)));
            } else if (best >= SMALL_MIN + SMALL_RING) {
                fit = FIT_SMALL;
                radius = Math.min(SMALL_MAX, (int) Math.floor(best - SMALL_RING));
            } else {
                fit = FIT_NONE;
                radius = 0;
            }
            long h = mix(l.cellHash ^ SHAPE_SALT);
            crestDy = (int) Math.round(CREST_SHARE * IslandSurface.plainIslandHeight(l));
            lagoonY = altitude + crestDy - 1;
            depth = DEPTH_MIN + (int) ((h >>> 4) & 1);
            crestTop = CREST_SHARE * IslandSurface.plainIslandHeight(l);
            islandDepth = 95.0 + ((l.cellHash >> 7) & 31);
            ledgeR = POOL_R_MIN + 1 + 0.5 + FallWorks.RIM + LEDGE_MARGIN;
            if (fit == FIT_NONE) {
                crest = new float[0];
                half = new byte[0];
                narrowed = 0;
                falls = new FallWorks[0];
                life = new int[0];
                cache = new int[0];
                int top = altitude + (int) Math.ceil(SpireIsland.plainTopAt(l, cx, cz)) - 1;
                ringTop = new int[] {cx, top, cz};
                return;
            }
            AtollBuild b = new AtollBuild(l, this, h);
            crest = b.crest();
            half = b.half(HALF2_MIN + (int) Math.floorMod(h >>> 8, (long) HALF2_SPREAD));
            narrowed = b.narrowed();
            falls = b.falls();
            life = b.life(this);
            cache = b.cache(this);
            ringTop = b.ringTop(this);
        }

        /** About how many bytes the shape holds: its fields, the grid and the arrays. */
        long retainedBytes() {
            return 16 + 4L * 12 + 8L * 4 + grid.retainedBytes() + 16 + 4L * crest.length + 16 + half.length
                    + 16 + 4L * falls.length + falls.length * (16 + 4L * 11) + 16 + 4L * life.length
                    + 16 + 4L * cache.length + 16 + 4L * ringTop.length;
        }

        /** Block column (x, z)'s distance from the hole's centre. */
        double rho(int x, int z) {
            return Math.hypot(x - hx, z - hz);
        }

        /** The heading of column (x, z) from the hole's centre, as a fractional index into the per-heading arrays. */
        double headingAt(int x, int z) {
            double f = Math.atan2(z - hz, x - hx) * (AtollBuild.HEADINGS / (2.0 * Math.PI));
            return f < 0.0 ? f + AtollBuild.HEADINGS : f;
        }

        /** The crest's distance from the hole's centre at fractional heading {@code f}, linear between headings. */
        double crestAt(double f) {
            int i = (int) f;
            double t = f - i;
            int n = crest.length;
            return crest[i % n] + (crest[(i + 1) % n] - crest[i % n]) * t;
        }

        /** The lagoon's half-width in blocks at fractional heading {@code f}: the narrower of the two round it. */
        double halfAt(double f) {
            int i = (int) f;
            int n = half.length;
            return Math.min(half[i % n], half[(i + 1) % n]) * 0.5;
        }

        /** Signed blocks out of the hole at column (x, z), {@code r} from its centre: flat across each fall's ledge. */
        double holeEdge(int x, int z, double r) {
            int flat = (int) Math.ceil(ledgeR) + 1;
            for (FallWorks f : falls) {
                int c = f.across(x, z);
                if (Math.abs(c) <= flat) {
                    int a = f.along(x, z);
                    if (a > f.face - FLAT_BACK && a <= f.poolA + flat) {
                        return f.face + 0.5 - a;
                    }
                }
            }
            return r - radius;
        }

        /** The fall whose ledge holds column (x, z), or null. */
        FallWorks ledgeAt(int x, int z) {
            for (FallWorks f : falls) {
                int a = f.along(x, z);
                if (a > f.face) {
                    int c = f.across(x, z);
                    double da = a - f.poolA;
                    if (da * da + c * c < ledgeR * ledgeR) {
                        return f;
                    }
                }
            }
            return null;
        }
    }

    static long mix(long h) {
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

    // ---- the ring --------------------------------------------------------------------------------------------

    /**
     * How far across the ring a column lies, {@code dHole} blocks from the hole's wall and {@code dOut} in from the
     * outline: 1 on the crest, where they meet, falling to 0 at both edges. Outward the share dHole / (dHole + dOut)
     * falls linearly to the outline; inward, measured from WALL_SHIFT blocks inside the wall, it rises as
     * 1 - (1 - t)^INNER_POW, steep near the wall and flat near the crest.
     */
    static double ringHoriz(double dHole, double dOut) {
        if (dOut <= 0.0) {
            return 0.0;
        }
        if (dHole >= dOut) {
            return 2.0 * dOut / (dHole + dOut);
        }
        double t = 2.0 * (dHole + WALL_SHIFT) / (dHole + dOut + 2.0 * WALL_SHIFT);
        return 1.0 - Math.pow(1.0 - t, INNER_POW);
    }

    /**
     * The part of column (x, z): the lagoon, then the notches, falls, pools and their dry rims, then the banks;
     * {@link #NONE} elsewhere.
     */
    static int part(Shape s, int x, int z) {
        double f = s.headingAt(x, z);
        return part(s, x, z, Math.abs(s.rho(x, z) - s.crestAt(f)), s.halfAt(f));
    }

    /** {@link #part} at column (x, z), {@code d} blocks from the crest where the lagoon's half-width is {@code h}. */
    private static int part(Shape s, int x, int z, double d, double h) {
        if (d < h) {
            return LAGOON;
        }
        for (FallWorks w : s.falls) {
            int p = w.part(w.along(x, z), w.across(x, z));
            if (p != NONE) {
                return p;
            }
        }
        return d < h + BANK_W ? BANK : NONE;
    }

    /** The part of column (x, z) of {@code l}: LAGOON, BANK, a FallWorks part or NONE (no hole fitted, or off them). */
    public static int part(IslandLayout l, int x, int z) {
        Shape s = shape(l);
        return s.fit == FIT_NONE ? NONE : part(s, x, z);
    }

    /** True on the hole's columns of {@code l} the ledges leave open, through every height. */
    public static boolean inHole(IslandLayout l, int x, int z) {
        Shape s = shape(l);
        return s.fit != FIT_NONE && s.holeEdge(x, z, s.rho(x, z)) < 0.0 && s.ledgeAt(x, z) == null;
    }

    /** True on a ledge's columns of {@code l}. */
    static boolean onLedge(IslandLayout l, int x, int z) {
        Shape s = shape(l);
        return s.fit != FIT_NONE && s.ledgeAt(x, z) != null;
    }

    // ---- terrain ---------------------------------------------------------------------------------------------

    /**
     * Top thickness of an atoll at block column (x, z): the plain island's top where no hole fits; on a ledge,
     * its slab half a block over its floor block (a block over its pool's water); the lagoon sunk to its bed, the
     * notch to its own, the banks and the notch's dry sides half a block over their top block (a block over the
     * lagoon's water); elsewhere the ring, CREST_SHARE of the plain island's height times {@link #ringHoriz} to the
     * TOP_POW, never under the banks falling BANK_FALL a block nor the notch's ridge, and on the outer side never over
     * EDGE_RISE a block in from the outline. The hole itself is cut by {@link #shapeColumn}.
     */
    static double top(IslandLayout l, double smoothHoriz, double macroNoise, double topSurfaceNoise, int x, int z) {
        Shape s = shape(l);
        if (s.fit == FIT_NONE) {
            return SpireIsland.plainTop(l, smoothHoriz, macroNoise, topSurfaceNoise, x, z);
        }
        FallWorks ledge = s.ledgeAt(x, z);
        if (ledge != null) {
            return ledge.poolY + 1.5 - s.altitude;
        }
        double r = s.rho(x, z);
        double f = s.headingAt(x, z);
        double d = Math.abs(r - s.crestAt(f));
        double h = s.halfAt(f);
        double bank = s.lagoonY + 1.5 - s.altitude;
        if (d < h) {
            return s.lagoonY - s.depth - s.altitude;
        }
        double ridge = Double.NEGATIVE_INFINITY;
        for (FallWorks w : s.falls) {
            int a = w.along(x, z);
            int c = w.across(x, z);
            int p = w.notch(a, c);
            if (p == FallWorks.NOTCH) {
                return s.lagoonY - FallWorks.NOTCH_DEPTH - s.altitude;
            }
            if (p == FallWorks.NOTCH_SIDE) {
                return bank;
            }
            if (a > w.notchFrom - 2 && a <= w.face && Math.abs(c) <= CORRIDOR) {
                ridge = Math.max(ridge, bank - CORRIDOR_SLOPE * (Math.abs(c) - FallWorks.NOTCH_HALF - 1));
            }
        }
        if (d < h + BANK_W) {
            return bank;
        }
        double dHole = Math.max(0.0, r - s.radius);
        double dOut = s.grid.inDist(x, z);
        double ring = s.crestTop * Math.pow(ringHoriz(dHole, dOut), TOP_POW);
        ring = Math.max(ring, bank - BANK_FALL * (d - h - BANK_W));
        if (dHole >= dOut) {
            ring = Math.min(ring, EDGE_RISE * Math.max(0.0, dOut));
        }
        return Math.max(ring, ridge);
    }

    /**
     * The ring at body column (x, z) of {@code l}: over the hole, a cut through every height (the island's own islets
     * and hanging rock over it too); on a ledge, a slab with no noise and full density through the middle, its belly
     * at least BELLY_UNDER_POOL under its pool's bed, and anything else over the column cut away; elsewhere the belly
     * BELLY_SHARE of the plain island's over {@link #ringHoriz}, carried back from each ledge into the ring behind it,
     * no noise on the lagoon, banks and the notch's ridge, full density through the middle near either edge and on the
     * water, and the hole's cut within CARVE_REACH of its wall.
     */
    static void shapeColumn(IslandVolume.ColumnContrib c, IslandLayout l, int x, int z) {
        Shape s = shape(l);
        if (s.fit == FIT_NONE) {
            return;
        }
        FallWorks ledge = s.ledgeAt(x, z);
        if (ledge != null) {
            c.deepRamp = 1.0;
            c.smoothHoriz = 0.0;
            c.setNoiseScale(0.0);
            c.bottomBase = ledgeBelly(s, ledge, ledge.along(x, z), ledge.across(x, z));
            c.maxBottom = c.bottomBase;
            c.chamber = LEDGE_CUT;
            return;
        }
        double r = s.rho(x, z);
        double edge = s.holeEdge(x, z, r);
        c.deepRamp = 1.0;
        if (edge < 0.0) {
            c.chamber = GeodeIsland.crackOnly(edge);
            return;
        }
        double dHole = Math.max(0.0, r - s.radius);
        double dOut = s.grid.inDist(x, z);
        double rh = ringHoriz(dHole, dOut);
        c.smoothHoriz = rh;
        double belly = BELLY_SHARE * s.islandDepth * Math.pow(rh, BELLY_POW);
        double quiet = Double.POSITIVE_INFINITY;
        int flat = (int) Math.ceil(s.ledgeR) + 1;
        for (FallWorks w : s.falls) {
            int a = w.along(x, z);
            int cc = Math.abs(w.across(x, z));
            if (cc <= flat && a <= w.face && a >= w.face - LEDGE_BACK) {
                double deep = s.altitude - (w.poolY - FallWorks.POOL_DEPTH - BELLY_UNDER_POOL);
                belly = Math.max(belly, deep * (1.0 - (w.face - a) / (double) LEDGE_BACK));
            }
            if (a > w.notchFrom - 2 && a <= w.face) {
                quiet = Math.min(quiet, cc - CORRIDOR);
            }
        }
        c.bottomBase = belly;
        c.maxBottom = belly + IslandVolume.DETAIL_NOISE * rh;
        double f = s.headingAt(x, z);
        quiet = Math.min(quiet, Math.abs(r - s.crestAt(f)) - s.halfAt(f) - BANK_W);
        if (quiet < NOISE_FADE) {
            c.setNoiseScale(Math.min(c.noiseScale, Math.max(0.0, quiet / NOISE_FADE)));
        }
        double near = Math.min(dHole, dOut);
        if (quiet > 0.0 && near > RAMP_NEAR) {
            double t = Math.min(1.0, (RAMP_FAR - near) / (RAMP_FAR - RAMP_NEAR));
            c.deepRamp = t <= 0.0 ? 0.0 : t * t * (3.0 - 2.0 * t);
        }
        if (edge < CARVE_REACH) {
            c.deepRamp = 1.0;
            c.chamber = GeodeIsland.crackOnly(edge);
        }
    }

    /** Depth under the altitude a ledge's belly reaches at (along, across) of its fall's frame. */
    private static double ledgeBelly(Shape s, FallWorks f, int along, int across) {
        double fromPool = Math.hypot(along - f.poolA, across) - (f.poolR + 0.5 + FallWorks.RIM);
        double t = Math.max(0.0, Math.min(1.0, fromPool / LEDGE_TAPER));
        double under = f.poolY - FallWorks.POOL_DEPTH - BELLY_UNDER_POOL;
        double thin = f.poolY + 1 - LEDGE_MIN_THICK;
        return s.altitude - (under + (thin - under) * t * t * (3.0 - 2.0 * t));
    }

    /** The one ledge cut every ledge column shares: it holds nothing of its column's own. */
    private static final LedgeCut LEDGE_CUT = new LedgeCut();

    /**
     * A ledge column's cut: its slab is the body as it stands; an islet or satellite over or under it is cut away,
     * since the column is in the hole.
     */
    static final class LedgeCut extends GeodeIsland.Chamber {
        LedgeCut() {
            carveHoriz = Double.POSITIVE_INFINITY;
            crackHoriz = Double.POSITIVE_INFINITY;
            crackFloorDy = Double.NEGATIVE_INFINITY;
            reachTopDy = Double.POSITIVE_INFINITY;
            reachBottomDy = Double.NEGATIVE_INFINITY;
        }

        @Override
        public double carveAt(double dy) {
            return -1.0;
        }

        @Override
        public double cut(double body, double dy) {
            return body;
        }
    }

    // ---- water -----------------------------------------------------------------------------------------------

    /**
     * The water column at block column (x, z) of {@code l}, or null: the lagoon's water {@link Shape#depth} deep, air
     * kept over it; the banks a block over its water, their floor patch reaching under its bed; the notches, falls
     * and pools with their dry rims ({@link FallWorks#column}).
     */
    public static WaterColumn waterColumn(IslandLayout l, int x, int z) {
        Shape s = shape(l);
        if (s.fit == FIT_NONE) {
            return null;
        }
        double f = s.headingAt(x, z);
        double d = Math.abs(s.rho(x, z) - s.crestAt(f));
        double h = s.halfAt(f);
        int bed = s.lagoonY - s.depth;
        if (d < h) {
            return new WaterColumn(bed, s.lagoonY, false, bed - WaterColumn.FLOOR_PATCH_DEPTH, WaterColumn.NO_SPILL,
                    s.lagoonY + LAGOON_AIR);
        }
        for (FallWorks w : s.falls) {
            int p = w.part(w.along(x, z), w.across(x, z));
            if (p != NONE) {
                return w.column(p);
            }
        }
        if (d < h + BANK_W) {
            return new WaterColumn(s.lagoonY + 1, s.lagoonY, false, bed - WaterColumn.FLOOR_PATCH_DEPTH,
                    WaterColumn.NO_SPILL, WaterColumn.NO_SPILL);
        }
        return null;
    }

    /** True for a block of one of {@code l}'s falls over its pool, up to the spill. */
    static boolean isFall(IslandLayout l, int x, int y, int z) {
        Shape s = shape(l);
        for (FallWorks f : s.falls) {
            if (f.isFall(x, y, z)) {
                return true;
            }
        }
        return false;
    }

    /** True on {@code l}'s lagoon, notch, fall and pool columns, whose water stays open in a cold biome. */
    static boolean keepsOpen(IslandLayout l, int x, int z) {
        Shape s = shape(l);
        if (s.fit == FIT_NONE) {
            return false;
        }
        int p = part(s, x, z);
        return p == LAGOON || p == FallWorks.NOTCH || p == FallWorks.FALL || p == FallWorks.POOL;
    }

    /**
     * True where no carver may cut on atoll {@code l}, besides the water columns' own shell: each ledge, from its belly
     * up over its pool; the rock behind each fall, from under its pool up to the lagoon; and under each notch.
     */
    static boolean keepsCarversOut(IslandLayout l, int x, int y, int z) {
        Shape s = shape(l);
        if (s.fit == FIT_NONE) {
            return false;
        }
        int flat = (int) Math.ceil(s.ledgeR) + 1;
        for (FallWorks f : s.falls) {
            if (y > s.lagoonY + 1 || y < f.poolY - FallWorks.POOL_DEPTH - BELLY_UNDER_POOL - 2) {
                continue;
            }
            int a = f.along(x, z);
            int c = Math.abs(f.across(x, z));
            if (a > f.face) {
                double da = a - f.poolA;
                if (da * da + c * c < s.ledgeR * s.ledgeR && y <= f.poolY + 2) {
                    return true;
                }
                continue;
            }
            if (a >= f.face - 3 && c <= flat && y >= f.poolY - FallWorks.POOL_DEPTH - WaterColumn.FLOOR_PATCH_DEPTH) {
                return true;
            }
            if (a > f.notchFrom - 2 && c <= FallWorks.NOTCH_HALF + 2
                    && y >= s.lagoonY - FallWorks.NOTCH_DEPTH - WaterColumn.FLOOR_PATCH_DEPTH - 2) {
                return true;
            }
        }
        return false;
    }

    /**
     * True on the columns of atoll {@code l} trees are kept off: the lagoon, its banks, the notches, the falls, the
     * pools and the ledges, each with TREE_CLEAR columns round it, where a tree would stand in the water or block it.
     */
    static boolean treeless(IslandLayout l, int x, int z) {
        Shape s = shape(l);
        if (s.fit == FIT_NONE) {
            return false;
        }
        if (part(s, x, z) != NONE) {
            return true;
        }
        double ledge = s.ledgeR + TREE_CLEAR;
        for (FallWorks f : s.falls) {
            int a = f.along(x, z);
            int c = Math.abs(f.across(x, z));
            if (a > f.notchFrom - 2 - TREE_CLEAR && a <= f.face && c <= FallWorks.NOTCH_HALF + 1 + TREE_CLEAR) {
                return true;
            }
            double da = a - f.poolA;
            if (a > f.face && da * da + c * c < ledge * ledge) {
                return true;
            }
        }
        return false;
    }

    // ---- paint -----------------------------------------------------------------------------------------------

    /** One column of the lagoon or a bank: sand on the lagoon's bed, two deep, and on the bank's top two blocks. */
    public static final class Column {
        private final int bottom;
        private final int top;

        private Column(int bottom, int top) {
            this.bottom = bottom;
            this.top = top;
        }

        /** The lowest y the paint may change in the column. */
        public int bottomY() {
            return bottom;
        }

        /** The highest y the paint may change in the column. */
        public int topY() {
            return top;
        }

        /** The block at height y: sand within the column's two heights, null to leave it. */
        public BlockState blockAt(int x, int y, int z) {
            return y >= bottom && y <= top ? SAND : null;
        }
    }

    /** The lagoon's or a bank's column (x, z) of {@code l}, or null. */
    public static Column paintColumn(IslandLayout l, int x, int z) {
        Shape s = shape(l);
        if (s.fit == FIT_NONE) {
            return null;
        }
        double f = s.headingAt(x, z);
        double d = Math.abs(s.rho(x, z) - s.crestAt(f));
        double h = s.halfAt(f);
        if (d >= h + BANK_W) {
            return null;
        }
        int p = part(s, x, z, d, h);
        if (p == LAGOON) {
            int bed = s.lagoonY - s.depth;
            return new Column(bed - 1, bed);
        }
        return p == BANK ? new Column(s.lagoonY, s.lagoonY + 1) : null;
    }

    // ---- life, the cache and the landing ---------------------------------------------------------------------

    /**
     * The lagoon's life, SITE_STRIDE ints each: x, y (the block it takes, over the lagoon's sand bed), z, kind and how
     * many: 6 to 12 sea pickles in all, shared out over a few blocks, and 8 to 16 corals.
     */
    public static int[] lifeSites(IslandLayout l) {
        return shape(l).life.clone();
    }

    /**
     * The block a life site of {@code kind} at (x, y, z) is, waterlogged where it takes it: {@code count} sea pickles,
     * or one of the five living corals as a block or a fan, by a hash of the position.
     */
    public static BlockState lifeBlock(IslandLayout l, int x, int y, int z, int kind, int count) {
        long roll = WallOres.hash(l.cellHash ^ LIFE_SALT, x, y, z);
        int pick = (int) Math.floorMod(roll, (long) CORAL_BLOCKS.length);
        return switch (kind) {
            case SEA_PICKLE -> Blocks.SEA_PICKLE.defaultBlockState()
                    .setValue(SeaPickleBlock.PICKLES, count)
                    .setValue(BlockStateProperties.WATERLOGGED, true);
            case CORAL_BLOCK -> CORAL_BLOCKS[pick];
            default -> CORAL_FANS[pick].setValue(BlockStateProperties.WATERLOGGED, true);
        };
    }

    /** The cache's spot {x, floorY, z}: the floor of the lowest ledge beside its pool; empty when no hole fits. */
    public static int[] ledgeFloor(IslandLayout l) {
        return shape(l).cache.clone();
    }

    /** Where the debug command lands {x, y, z}: the top block of the ring's outer bank (with no hole, the centre's). */
    public static int[] ringTop(IslandLayout l) {
        return shape(l).ringTop.clone();
    }
}
