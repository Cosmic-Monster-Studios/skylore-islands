package com.skylore.islands.worldgen;

import com.skylore.islands.worldgen.density.CellularIslandDensityFunction.FastNoise;
import com.skylore.islands.worldgen.density.CellularIslandDensityFunction.IslandLayout;
import com.skylore.islands.worldgen.density.CellularIslandDensityFunction.WaterColumn;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Paddy islands: the whole top cut into flooded terraces that follow wobbling contours round a summit pond, each a
 * little lower than the one inside it.
 *
 * <p>The terraces are contours of block distance in from the island's edge, read from a distance grid on the corner
 * columns traced once per island ({@link OutlineGrid.Trace#deepGrid}), since the warp stretches normDist up to about
 * three times in blocks. From the outside in: a plain rim {@link #RIM_IN} blocks wide, the ordinary top tapering up to
 * the lowest dyke; then the terraces, each a band {@link Shape#width} blocks wide in distance in, moved by a slow
 * wobble ({@link #depth}); then the summit pond, everything deeper. Each band holds water 1 deep inside a dyke
 * {@link #DYKE_W} wide along its outer edge, a block over its water and {@link #drop} under the dyke inside it. Water
 * passes to the band below through 1 or 2 notches cut through the dyke a column wide and falls into it; the lowest
 * band has none, so nothing leaves the island.
 *
 * <p>The density corners stand 4 apart across and 8 up, too coarse for 2-wide dykes between levels 2 or 3 apart, so
 * every column inside the rim is a water column ({@link #waterColumn}): its floor patch lays the bed or the dyke to the
 * block, its water and spill the levels, and the air it keeps clears the terrain over them. The terrain under them
 * ({@link #top}) is a smooth cone just over the levels, without noise ({@link #shapeColumn}). Pieces of each band,
 * which notches and which dry ground they get, and the plant sites are worked out once ({@link PaddyBuild}).
 *
 * <p>Everything here is a pure function of the layout and the block position.
 */
public final class PaddyIsland {
    /** Highest block a paddy may reach. */
    private static final int CEILING = 304;
    /** Headroom for surface noise over the designed summit. */
    private static final int NOISE_MARGIN = 8;
    /** The outline comes no nearer the centre than this, in warped blocks, so at least the fewest terraces fit. */
    public static final double MIN_REACH = 60.0;
    /** The fewest and the most terraces. */
    public static final int MIN_TERRACES = 5;
    public static final int MAX_TERRACES = 13;
    /** The summit pond stands this much over the top terrace's drop. */
    private static final int SUMMIT_BASE = 4;

    /** The plain rim's width in from the edge, in blocks. */
    static final double RIM_IN = 9.0;
    /** The widest and narrowest bands in distance in, and the fewest terraces built at all. */
    static final int WIDEST = 14;
    static final int NARROWEST = 10;
    static final int FEWEST_BUILT = 3;
    /** The summit pond reaches at least this far in from its own dyke's outer edge. */
    static final double POND_MIN = 6.0;
    /**
     * Each dyke is this wide in distance in: the distance in changes by up to about 1.2 per block along x or z (the
     * wobble steepens it), so this keeps every dyke at least 2 columns across along either. A piece whose water would
     * be under MIN_WATER wide is dry ground.
     */
    static final double DYKE_W = 2.4;
    static final double MIN_WATER = 4.0;
    /** The wobble moves the bands by at most this share of their width, over about 1/WOBBLE_FREQ blocks. */
    static final double WOBBLE = 0.15;
    private static final double WOBBLE_FREQ = 1.0 / 40.0;
    /** The noise's spread, scaled so it reaches its bounds; it is held within them. */
    private static final double WOBBLE_GAIN = 1.4;
    private static final int WOBBLE_SEED = 7717;
    /** Air is kept this far over the terrain's cone, which stands up to a drop over each column's water. */
    private static final int AIR_OVER = 3;
    /** The cone stands this far over the level the bands' water would have at each distance in. */
    private static final double CONE_OVER = 1.5;
    /** The body's noise fades out over this many blocks in from the rim's inner edge. */
    private static final double NOISE_FADE = 4.0;

    /** Parts of a column, as {@link #part} gives them. */
    public static final int NONE = 0;
    public static final int WATER = 1;
    public static final int DYKE = 2;
    /** A notch through a dyke, holding the upper band's water. */
    public static final int NOTCH = 3;
    /** The lower band's column under a notch, whose water falls from the upper band's level. */
    public static final int FALL = 4;
    /** A piece too small to hold water, dry ground at its dyke's height. */
    public static final int DRY = 5;

    /** Plant kinds, as {@link #plantSites} gives them; x, y, z and kind each. */
    public static final int CANE = 0;
    public static final int LILY_PAD = 1;
    public static final int SITE_STRIDE = 4;
    /** {@link #notchSites} packing: the first notch column's x and z, the direction outward, the upper band. */
    public static final int NOTCH_STRIDE = 5;

    private static final BlockState CLAY = Blocks.CLAY.defaultBlockState();
    private static final BlockState MUD = Blocks.MUD.defaultBlockState();
    private static final BlockState DIRT = Blocks.DIRT.defaultBlockState();
    private static final BlockState GRASS = Blocks.GRASS_BLOCK.defaultBlockState();

    private PaddyIsland() {
    }

    /** How many terraces fall away from the summit: one per 10 blocks of the outline's least reach, less one, 5 to 13. */
    public static int terraces(IslandLayout l) {
        return Math.max(MIN_TERRACES, Math.min(MAX_TERRACES, (int) (IslandType.minReach(l) / 10) - 1));
    }

    /** How far each terrace sits under the one inside it: 2 or 3 blocks, by hash. */
    public static int drop(IslandLayout l) {
        long h = l.cellHash ^ 0x2B9D4C6E81F05A37L;
        h *= 0xC2B2AE3D27D4EB4FL;
        h ^= h >>> 33;
        return 2 + (int) ((h >>> 40) & 1);
    }

    /** Height of the summit over the altitude. */
    public static int summit(IslandLayout l) {
        return SUMMIT_BASE + terraces(l) * drop(l);
    }

    /** True when the fewest terraces fit inside the outline and the summit stays under the world top. */
    public static boolean fits(IslandLayout l) {
        return IslandType.minReach(l) >= MIN_REACH && l.altitude + summit(l) + NOISE_MARGIN <= CEILING;
    }

    // ---- shape -----------------------------------------------------------------------------------------------

    /** What the island's terraces depend on, worked out once per island. Never written after. */
    static final class Shape {
        final int altitude;
        final int drop;
        /** The distance in from the edge of the body the island's plain rock holds alone. */
        final OutlineGrid grid;
        /** The terraces built (0: none fit, the island keeps the plain shape), their width and the wobble's reach. */
        final int terraces;
        final int width;
        final double amp;
        /** Origin of the column keys below: a column's key is (x - keyX) * KEY_SPAN + z - keyZ. */
        final int keyX;
        final int keyZ;
        /** Notch and fall columns' keys, sorted, and each one's part. */
        final int[] notchKeys;
        final byte[] notchParts;
        /** Keys of the columns of dry pieces that would otherwise hold water, sorted. */
        final int[] dryKeys;
        /** NOTCH_STRIDE ints per notch; SITE_STRIDE ints per plant. */
        final int[] notches;
        final int[] plants;
        /** What the build found: wet pieces, bands in several of them, dry pieces, those dry for want of a notch. */
        final int wetPieces;
        final int splitBands;
        final int dryPieces;
        final int undrained;

        Shape(IslandLayout l) {
            altitude = l.altitude;
            drop = drop(l);
            long[] c = com.skylore.islands.worldgen.IslandLayout.unwarp(l.centerX, l.centerZ);
            grid = new OutlineGrid.Trace(l, (int) c[0], (int) c[1], OutlineGrid.others(l)).deepGrid();
            // As many terraces as the island asks for: the room from the rim to the summit pond (less the most the
            // wobble can move the pond's edge) shared among them, each 10 to 14 wide; as many as fit at that width.
            double room = grid.deepest() - RIM_IN - POND_MIN - WOBBLE * WIDEST;
            int asked = terraces(l);
            int w = Math.max(NARROWEST, Math.min(WIDEST, (int) Math.floor(room / asked)));
            int fit = (int) Math.floor(room / w);
            width = w;
            amp = WOBBLE * w;
            terraces = fit < FEWEST_BUILT ? 0 : Math.min(asked, fit);
            int[] box = grid.boxWhere(RIM_IN);
            keyX = box == null ? 0 : box[0];
            keyZ = box == null ? 0 : box[1];
            if (terraces == 0 || box == null) {
                notchKeys = dryKeys = notches = plants = new int[0];
                notchParts = new byte[0];
                wetPieces = splitBands = dryPieces = undrained = 0;
                return;
            }
            PaddyBuild b = new PaddyBuild(l, this, box);
            notches = b.notches();
            notchKeys = b.notchKeys();
            notchParts = b.notchParts();
            dryKeys = b.dryKeys();
            plants = b.plants();
            wetPieces = b.wetPieces();
            splitBands = b.splitBands();
            dryPieces = b.dryPieces();
            undrained = b.undrained();
        }

        /** About how many bytes the shape holds: its fields, the grid and the arrays. */
        long retainedBytes() {
            return 16 + 4L * 14 + 8L + grid.retainedBytes() + 16 + 4L * notchKeys.length + 16 + notchParts.length
                    + 16 + 4L * dryKeys.length + 16 + 4L * notches.length + 16 + 4L * plants.length;
        }

        /** Column (x, z)'s key, or -1 off the keys' span. */
        int key(int x, int z) {
            int dx = x - keyX;
            int dz = z - keyZ;
            return dx < 0 || dz < 0 || dx >= KEY_SPAN || dz >= KEY_SPAN ? -1 : dx * KEY_SPAN + dz;
        }
    }

    /** Columns keyed within this many blocks of the keys' origin, along each axis. */
    static final int KEY_SPAN = 4096;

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

    // ---- bands -----------------------------------------------------------------------------------------------

    /**
     * How far in past the rim column (x, z) lies, {@code d} its distance in from the edge, moved by the wobble: up to
     * {@link Shape#amp} either way from the first band's inner edge in, eased in across the first band, so the rim's
     * inner edge stays put. Every band but the first keeps its width; the first is within WOBBLE of it.
     */
    static double depth(Shape s, int x, int z, double d) {
        double e = d - RIM_IN;
        return e - wobble(s, x, z) * Math.min(1.0, e / s.width);
    }

    /** How far the wobble moves the bands' edges in at column (x, z), in blocks: up to {@link Shape#amp} either way. */
    static double wobble(Shape s, int x, int z) {
        double n = FastNoise.noise2D(x * WOBBLE_FREQ, z * WOBBLE_FREQ, WOBBLE_SEED) * WOBBLE_GAIN;
        return s.amp * Math.max(-1.0, Math.min(1.0, n));
    }

    /** The band at depth {@code ep}: 0 for the summit pond, 1 for the highest terrace, down to the lowest. */
    static int bandAt(Shape s, double ep) {
        int j = (int) Math.floor(ep / s.width);
        return j >= s.terraces ? 0 : s.terraces - j;
    }

    /** How far in from its band's outer edge depth {@code ep} lies. */
    static double into(Shape s, double ep) {
        int j = Math.min((int) Math.floor(ep / s.width), s.terraces);
        return ep - j * s.width;
    }

    /** The water level of band {@code band} of shape {@code s}. */
    static int level(Shape s, int band) {
        return s.altitude + SUMMIT_BASE + (s.terraces - band) * s.drop;
    }

    /** The water level of band {@code band}: the summit pond's for 0, the lowest terrace's 4 over the altitude. */
    public static int levelOf(IslandLayout l, int band) {
        return level(shape(l), band);
    }

    /** How many terraces the island was built with, 0 when none fit. */
    public static int builtTerraces(IslandLayout l) {
        return shape(l).terraces;
    }

    /** The band of column (x, z) of {@code l}: 0 the summit pond, 1 to the terraces built, -1 on the rim or off. */
    public static int band(IslandLayout l, int x, int z) {
        Shape s = shape(l);
        if (s.terraces == 0) {
            return -1;
        }
        double d = s.grid.inDist(x, z);
        return d < RIM_IN ? -1 : bandAt(s, depth(s, x, z, d));
    }

    /** The part of column (x, z) of {@code l}: NONE on the rim or off, else WATER, DYKE, NOTCH, FALL or DRY. */
    public static int part(IslandLayout l, int x, int z) {
        Shape s = shape(l);
        if (s.terraces == 0) {
            return NONE;
        }
        double d = s.grid.inDist(x, z);
        return d < RIM_IN ? NONE : partAt(s, x, z, depth(s, x, z, d));
    }

    /** The part of column (x, z), inside the rim at depth {@code ep}. */
    static int partAt(Shape s, int x, int z, double ep) {
        int key = s.key(x, z);
        if (s.notchKeys.length > 0) {
            int at = java.util.Arrays.binarySearch(s.notchKeys, key);
            if (at >= 0) {
                return s.notchParts[at];
            }
        }
        if (into(s, ep) < DYKE_W) {
            return DYKE;
        }
        return s.dryKeys.length > 0 && java.util.Arrays.binarySearch(s.dryKeys, key) >= 0 ? DRY : WATER;
    }

    /** True on every column inside the rim of a paddy that has terraces: water, dyke, notch, fall or dry ground. */
    static boolean onTerraces(IslandLayout l, int x, int z) {
        Shape s = shape(l);
        return s.terraces > 0 && s.grid.inDist(x, z) >= RIM_IN;
    }

    // ---- terrain ---------------------------------------------------------------------------------------------

    /**
     * Top thickness of a paddy at block column (x, z): the plain top with plain steps where no terraces fit or on the
     * columns other islands hold; on the rim, the plain top (no higher than the lowest dyke's top) rising to that top
     * at the rim's inner edge; inside it, a cone CONE_OVER over the level the water would have at the column's depth,
     * a drop per band's width, flat over the summit pond. The water columns cut the levels into it.
     */
    static double top(IslandLayout l, double smoothHoriz, double macroNoise, double topSurfaceNoise, int x, int z) {
        Shape s = shape(l);
        double d = s.terraces == 0 ? 0.0 : s.grid.inDist(x, z);
        if (d <= 0.0) {
            return SpireIsland.plainTop(l, smoothHoriz, macroNoise, topSurfaceNoise, x, z);
        }
        double low = SUMMIT_BASE + CONE_OVER;
        if (d < RIM_IN) {
            double f = d / RIM_IN;
            f = f * f * (3.0 - 2.0 * f);
            double base = Math.min(SpireIsland.plainTop(l, smoothHoriz, macroNoise, topSurfaceNoise, x, z), low);
            return base + (low - base) * f;
        }
        double ep = Math.min(depth(s, x, z, d), s.terraces * (double) s.width);
        return low + s.drop * ep / s.width;
    }

    /**
     * The terraces at body column (x, z) of {@code l}: no noise inside the rim, faded in over NOISE_FADE out from it,
     * so the cone stands where the water columns expect it, and full density through the middle of the column, as at
     * the rim, since the plain profile under the raised cone thins to about the noise's reach.
     */
    static void shapeColumn(IslandVolume.ColumnContrib c, IslandLayout l, int x, int z) {
        Shape s = shape(l);
        if (s.terraces == 0) {
            return;
        }
        double d = s.grid.inDist(x, z);
        if (d <= RIM_IN - NOISE_FADE) {
            return;
        }
        c.setNoiseScale(Math.min(c.noiseScale, Math.max(0.0, (RIM_IN - d) / NOISE_FADE)));
        if (d >= RIM_IN) {
            c.deepRamp = 1.0;
        }
    }

    // ---- water -----------------------------------------------------------------------------------------------

    /**
     * The water column at block column (x, z) of {@code l}, or null on the rim and off: water a block deep over its bed
     * (a notch's too); under a notch the lower band's water with the spill at the upper band's level and falling water
     * between; a dyke or dry ground a block over its band's water, its floor patch reaching under the band below's bed.
     * Each keeps air AIR_OVER over the highest the cone can stand on it.
     */
    public static WaterColumn waterColumn(IslandLayout l, int x, int z) {
        Shape s = shape(l);
        if (s.terraces == 0) {
            return null;
        }
        double d = s.grid.inDist(x, z);
        if (d < RIM_IN) {
            return null;
        }
        double ep = depth(s, x, z, d);
        int level = level(s, bandAt(s, ep));
        int air = level + s.drop + AIR_OVER;
        int bottom = level - 1 - WaterColumn.FLOOR_PATCH_DEPTH;
        return switch (partAt(s, x, z, ep)) {
            case WATER, NOTCH -> new WaterColumn(level - 1, level, false, bottom, WaterColumn.NO_SPILL, air);
            case FALL -> new WaterColumn(level - 1, level, false, bottom, level + s.drop, air);
            default -> new WaterColumn(level + 1, level, false, bottom - s.drop, WaterColumn.NO_SPILL, air);
        };
    }

    /** The notches, NOTCH_STRIDE ints each: the first notch column's x and z, the direction outward, the upper band. */
    public static int[] notchSites(IslandLayout l) {
        return shape(l).notches.clone();
    }

    // ---- paint -----------------------------------------------------------------------------------------------

    /** One column of the terraces: a bed of clay, mud or dirt under water, grass over dirt on a dyke or dry ground. */
    public static final class Column {
        private final long hash;
        private final int part;
        private final int level;

        private Column(long hash, int part, int level) {
            this.hash = hash;
            this.part = part;
            this.level = level;
        }

        /** The highest y the paint may change in the column. */
        public int topY() {
            return level + 1;
        }

        /** The lowest y the paint may change in the column. */
        public int bottomY() {
            return level - 1;
        }

        /**
         * The block at height y: under water the bed (a block under the level) clay half the time, else mud or dirt,
         * by a hash of the position; on a dyke or dry ground grass on top (a block over the level) and dirt under it.
         * Null to leave the block.
         */
        public BlockState blockAt(int x, int y, int z) {
            if (part == DYKE || part == DRY) {
                return y == level + 1 ? GRASS : y >= level - 1 && y <= level ? DIRT : null;
            }
            if (y != level - 1) {
                return null;
            }
            long roll = Math.floorMod(WallOres.hash(hash, x, y, z), 100L);
            return roll < 50 ? CLAY : roll < 80 ? MUD : DIRT;
        }
    }

    /** The terraces' column (x, z) of {@code l}, or null on the rim and off. */
    public static Column paintColumn(IslandLayout l, int x, int z) {
        Shape s = shape(l);
        if (s.terraces == 0) {
            return null;
        }
        double d = s.grid.inDist(x, z);
        if (d < RIM_IN) {
            return null;
        }
        double ep = depth(s, x, z, d);
        return new Column(l.cellHash ^ 0x5DEECE66DL, partAt(s, x, z, ep), level(s, bandAt(s, ep)));
    }

    // ---- plants ----------------------------------------------------------------------------------------------

    /**
     * The plant sites, SITE_STRIDE ints each: x, y, z and kind. Sugar cane takes the top block of a dyke column beside
     * its band's water, a block over the level, so it stands on the dirt under that top, which has the water beside
     * it; a lily pad the open block over a column's water.
     */
    public static int[] plantSites(IslandLayout l) {
        return shape(l).plants.clone();
    }

    /** How tall the sugar cane at column (x, z) grows: 1 to 3, by a hash of the position. */
    public static int caneHeight(IslandLayout l, int x, int z) {
        return 1 + (int) Math.floorMod(WallOres.hash(l.cellHash ^ 0x3C6EF372FE94F82BL, x, 0, z), 3L);
    }

    /** The block a plant of {@code kind} is. */
    public static BlockState plant(int kind) {
        return kind == CANE ? Blocks.SUGAR_CANE.defaultBlockState() : Blocks.LILY_PAD.defaultBlockState();
    }
}
