package com.skylore.islands.feature;

import com.mojang.serialization.Codec;
import com.skylore.islands.worldgen.IslandFeatures;
import com.skylore.islands.worldgen.IslandLayoutBinder;
import com.skylore.islands.worldgen.IslandScope;
import com.skylore.islands.worldgen.density.CellularIslandDensityFunction;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.feature.Feature;
import net.minecraft.world.level.levelgen.feature.FeaturePlaceContext;
import net.minecraft.world.level.levelgen.feature.configurations.NoneFeatureConfiguration;

import java.util.Arrays;
import java.util.SplittableRandom;

/**
 * One lightweight decoration feature for the things that are placed block by block at chunk generation rather than
 * shaped by the density: rock tors, calcite spring rims, and waterfall water later. It runs once per chunk
 * ({@code top_layer_modification}, no placement modifiers), asks {@link IslandFeatures#sitesTouchingChunk} which
 * sites reach the chunk, and returns false at once when there are none, which is most chunks.
 *
 * <p>Rules every decoration kind follows:
 * <ul>
 * <li><b>Write only inside the chunk being decorated.</b> A site that spans chunks is finished by each chunk's own
 *     pass, so nothing relies on pass order or on the 3x3 write limit.</li>
 * <li><b>Be a pure function of the site and the block position</b> (hashes of the position and the site's seed,
 *     never the shared world random), so the halves in two chunks line up.</li>
 * <li><b>Read only what the passes can't change.</b> A neighbouring chunk's pass may already have written its half,
 *     so a site's reference height comes from ground outside its own footprint, never from its own columns.</li>
 * </ul>
 *
 * <p>To add a kind: give its generator in {@code IslandFeatures} a site type stored in block space (HEADING = x,
 * EXTRA_B = z of the centre column, EXTRA_A a seed), list the type in {@link IslandFeatures#isDecorType}, widen
 * {@link IslandFeatures#DECOR_PAD} or the reach used by {@code sitesTouchingChunk} if its footprint is larger, and add
 * a {@code case} in {@link #placeSite}.
 */
public class IslandDecorFeature extends Feature<NoneFeatureConfiguration> {

    public IslandDecorFeature(Codec<NoneFeatureConfiguration> codec) {
        super(codec);
    }

    @Override
    public boolean place(FeaturePlaceContext<NoneFeatureConfiguration> context) {
        WorldGenLevel level = context.level();
        if (!IslandScope.isIslandLevel(level)) {
            return false;
        }
        ServerLevel server = level.getLevel();
        // Decoration runs on a worker thread, whose layout binding is its own: bind for this level, put it back after.
        long saved = CellularIslandDensityFunction.layoutSalt();
        IslandLayoutBinder.bindFromLevel(server);
        try {
            BlockPos origin = context.origin();
            int chunkMinX = origin.getX() & ~15;
            int chunkMinZ = origin.getZ() & ~15;
            double[] sites = IslandFeatures.sitesTouchingChunk(chunkMinX >> 4, chunkMinZ >> 4);
            if (sites.length == 0) {
                return false;
            }
            boolean nether = Level.NETHER.equals(server.dimension());
            // Each site is placed by its own pass over its own columns; a column two records share (a rim between two
            // pools) gets the same block from both, so the order doesn't matter.
            boolean placed = false;
            for (int o = 0; o < sites.length; o += IslandFeatures.STRIDE) {
                placed |= placeSite(level, chunkMinX, chunkMinZ, sites, o, nether);
            }
            return placed;
        } finally {
            CellularIslandDensityFunction.setLayoutSalt(saved);
        }
    }

    /** Places the part of one site inside the chunk. The one place that knows every decoration kind. */
    private static boolean placeSite(WorldGenLevel level, int chunkMinX, int chunkMinZ, double[] s, int o, boolean nether) {
        return switch (IslandFeatures.Type.of(s[o + IslandFeatures.TYPE])) {
            case TOR -> placeTor(level, chunkMinX, chunkMinZ, (int) s[o + IslandFeatures.HEADING],
                    (int) s[o + IslandFeatures.EXTRA_B], (int) s[o + IslandFeatures.EXTRA_A], nether);
            case SPRING -> placeSpringRim(level, chunkMinX, chunkMinZ, s, o, nether);
            default -> false;
        };
    }

    // ---- tors ---------------------------------------------------------------------------------------------

    /** Ring of ground samples around a tor, just outside its reach: no tor block is ever written there. */
    private static final int RING_POINTS = 8;
    private static final int RING_MIN_VALID = 4;
    /** Columns whose ground is further under the tor's reference than this are left alone, not pillared. */
    private static final int MAX_PILLAR = 6;

    private static boolean placeTor(WorldGenLevel level, int chunkMinX, int chunkMinZ, int bx, int bz, int seed, boolean nether) {
        int reach = (int) Math.ceil(IslandFeatures.TOR_REACH);
        int minX = Math.max(chunkMinX, bx - reach);
        int maxX = Math.min(chunkMinX + 15, bx + reach);
        int minZ = Math.max(chunkMinZ, bz - reach);
        int maxZ = Math.min(chunkMinZ + 15, bz + reach);
        if (minX > maxX || minZ > maxZ) {
            return false;
        }
        int ground = referenceGround(level, bx, bz, reach + 1);
        if (ground == Integer.MIN_VALUE) {
            return false;
        }
        Tor tor = Tor.of(seed);
        BlockState[] palette = torPalette(nether);
        int maxY = level.getMaxBuildHeight() - 1;
        boolean placed = false;
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (int x = minX; x <= maxX; x++) {
            for (int z = minZ; z <= maxZ; z++) {
                int top = tor.topOffset(x - bx, z - bz);
                if (top == Integer.MIN_VALUE || IslandFeatures.isFeatureColumn(x, z)) {
                    continue;
                }
                // WORLD_SURFACE_WG: the first free block above the column's ground.
                int surface = level.getHeight(Heightmap.Types.WORLD_SURFACE_WG, x, z) - 1;
                if (surface <= level.getMinBuildHeight() || ground - surface > MAX_PILLAR) {
                    continue;
                }
                BlockState under = level.getBlockState(pos.set(x, surface, z));
                if (under.isAir() || !under.getFluidState().isEmpty() || under.is(BlockTags.LEAVES) || under.is(BlockTags.LOGS)) {
                    continue;
                }
                // One block into the ground (the surface block), then up through whatever is above to the tor's top in
                // this column. A column is solid from its own ground up, so a tor on a slope has no gaps under it.
                int topY = Math.min(ground + top, maxY);
                for (int y = surface; y <= topY; y++) {
                    pos.set(x, y, z);
                    if (y > surface) {
                        BlockState at = level.getBlockState(pos);
                        if (!at.isAir() && !at.canBeReplaced()) {
                            continue;
                        }
                    }
                    level.setBlock(pos, palette[torBlockIndex(seed, x, y, z, palette.length)], 2);
                    placed = true;
                }
            }
        }
        return placed;
    }

    /**
     * The y of the ground block a tor stands on: the median top-block height of the ring of columns just outside its
     * reach, or MIN_VALUE when too few of them are ground (an island's edge, void). The ring is clear of every tor and
     * of the other features, so the value is the same whichever chunk's pass asks and whatever was written before.
     */
    private static int referenceGround(WorldGenLevel level, int bx, int bz, int ringRadius) {
        int[] heights = new int[RING_POINTS];
        int n = 0;
        int min = level.getMinBuildHeight();
        for (int i = 0; i < RING_POINTS; i++) {
            double a = i * (Math.PI * 2.0 / RING_POINTS);
            int x = bx + (int) Math.round(Math.cos(a) * ringRadius);
            int z = bz + (int) Math.round(Math.sin(a) * ringRadius);
            int h = level.getHeight(Heightmap.Types.WORLD_SURFACE_WG, x, z);
            if (h > min) {
                heights[n++] = h - 1;
            }
        }
        if (n < RING_MIN_VALID) {
            return Integer.MIN_VALUE;
        }
        Arrays.sort(heights, 0, n);
        return heights[(n - 1) / 2];
    }

    /**
     * A tor: 2 to 4 overlapping ellipsoids, horizontal radius 2 to 3.5, standing 1 block into the ground and 3 to 8
     * blocks above it in total. Everything derives from the seed. Heights are relative to the ground block under the
     * centre (dy 0), so a tor's lowest block is dy -1.
     */
    public static final class Tor {
        public static final double MIN_RADIUS = 2.0;
        public static final double MAX_RADIUS = 3.5;
        public static final int MIN_HEIGHT = 3;
        public static final int MAX_HEIGHT = 8;
        /** How far a block's distance may stray from the ellipsoid's, as a fraction: roughens the surface. */
        private static final double FUZZ = 0.1;
        /** Furthest an ellipsoid's centre sits from the tor's, so the footprint stays inside TOR_REACH. */
        private static final double MAX_OFFSET = 2.5;

        public final int seed;
        public final int count;
        public final double[] offsetX;
        public final double[] offsetZ;
        public final double[] radius;
        /** Each ellipsoid's top over the ground block: the first one reaches {@link #height}. */
        public final int[] topAbove;
        /** The vertical semi-axes and centre heights that follow from topAbove. */
        private final double[] semiY;
        private final double[] centreY;
        public final int height;

        private Tor(int seed) {
            this.seed = seed;
            SplittableRandom r = new SplittableRandom(seed * 0x9E3779B97F4A7C15L + 0x7042L);
            count = 2 + r.nextInt(3);
            height = MIN_HEIGHT + r.nextInt(MAX_HEIGHT - MIN_HEIGHT + 1);
            offsetX = new double[count];
            offsetZ = new double[count];
            radius = new double[count];
            topAbove = new int[count];
            semiY = new double[count];
            centreY = new double[count];
            for (int i = 0; i < count; i++) {
                radius[i] = MIN_RADIUS + r.nextDouble() * (MAX_RADIUS - MIN_RADIUS);
                if (i > 0) {
                    double a = r.nextDouble() * (Math.PI * 2.0);
                    double d = (0.4 + 0.6 * r.nextDouble()) * MAX_OFFSET;
                    offsetX[i] = Math.cos(a) * d;
                    offsetZ[i] = Math.sin(a) * d;
                }
                topAbove[i] = i == 0 ? height : Math.max(2, (int) Math.round(height * (0.45 + 0.45 * r.nextDouble())));
                // The block centres at dy -1 and topAbove lie just inside, those at -2 and topAbove + 1 just outside.
                semiY[i] = (topAbove[i] + 2) * 0.5;
                centreY[i] = (topAbove[i] - 1) * 0.5;
            }
        }

        public static Tor of(int seed) {
            return new Tor(seed);
        }

        /** Whether the block at this offset from the centre column, dy over the ground block, is rock. */
        public boolean contains(int dx, int dy, int dz) {
            double fuzz = 1.0 + FUZZ * (unit(seed, dx, dy, dz) - 0.5);
            for (int i = 0; i < count; i++) {
                double ex = (dx - offsetX[i]) / radius[i];
                double ez = (dz - offsetZ[i]) / radius[i];
                double ey = (dy - centreY[i]) / semiY[i];
                if (ex * ex + ez * ez + ey * ey <= fuzz) {
                    return true;
                }
            }
            return false;
        }

        /** The highest dy that is rock in the column at this offset, or MIN_VALUE when the column holds none. */
        public int topOffset(int dx, int dz) {
            if (dx * dx + dz * dz > IslandFeatures.TOR_REACH * IslandFeatures.TOR_REACH) {
                return Integer.MIN_VALUE;
            }
            for (int dy = height; dy >= -1; dy--) {
                if (contains(dx, dy, dz)) {
                    return dy;
                }
            }
            return Integer.MIN_VALUE;
        }

        @Override
        public String toString() {
            return "Tor" + seed + Arrays.toString(offsetX) + Arrays.toString(offsetZ) + Arrays.toString(radius) + Arrays.toString(topAbove);
        }
    }

    // ---- spring rims --------------------------------------------------------------------------------------

    /** A rim's top block is replaced only within this far of its pool's level (the berm stands at level + 1). */
    private static final int RIM_BELOW = 2;
    private static final int RIM_ABOVE = 4;

    /**
     * Turns the top solid block of every rim column ({@link IslandFeatures#springRimAt}: the rim band and the saddles
     * between pools) near one pool (a per-pool record from sitesTouchingChunk) inside the chunk into calcite (smooth
     * basalt in the Nether), clearing plants that stood on it. Every rim column lies within
     * {@link IslandFeatures#SPRING_DECOR_REACH} of some pool's centre, inside the record padding. Reads and writes only
     * the column it is on, so nothing outside the chunk is read, and the result is the same whichever pass or record
     * runs first: the top solid block of a rim column is the same before and after the replacement.
     */
    private static boolean placeSpringRim(WorldGenLevel level, int chunkMinX, int chunkMinZ, double[] rec, int o, boolean nether) {
        int bx = (int) rec[o + IslandFeatures.HEADING];
        int bz = (int) rec[o + IslandFeatures.EXTRA_B];
        int poolLevel = (int) rec[o + IslandFeatures.LEVEL];
        int reach = (int) Math.ceil(IslandFeatures.SPRING_DECOR_REACH);
        int minX = Math.max(chunkMinX, bx - reach);
        int maxX = Math.min(chunkMinX + 15, bx + reach);
        int minZ = Math.max(chunkMinZ, bz - reach);
        int maxZ = Math.min(chunkMinZ + 15, bz + reach);
        if (minX > maxX || minZ > maxZ) {
            return false;
        }
        BlockState rim = rimBlock(nether);
        BlockState air = Blocks.AIR.defaultBlockState();
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        boolean placed = false;
        for (int x = minX; x <= maxX; x++) {
            for (int z = minZ; z <= maxZ; z++) {
                if (!IslandFeatures.springRimAt(x, z)) {
                    continue;
                }
                int surface = level.getHeight(Heightmap.Types.WORLD_SURFACE_WG, x, z) - 1;
                int y = surface;
                // Down through plants and snow to the top solid block.
                while (y > poolLevel - RIM_BELOW) {
                    BlockState at = level.getBlockState(pos.set(x, y, z));
                    if (!at.canBeReplaced() || !at.getFluidState().isEmpty()) {
                        break;
                    }
                    y--;
                }
                if (y <= poolLevel - RIM_BELOW || y > poolLevel + RIM_ABOVE) {
                    continue;
                }
                BlockState top = level.getBlockState(pos.set(x, y, z));
                if (top.isAir() || !top.getFluidState().isEmpty() || top.is(BlockTags.LEAVES) || top.is(BlockTags.LOGS)) {
                    continue;
                }
                level.setBlock(pos, rim, 2);
                for (int above = y + 1; above <= surface; above++) {
                    level.setBlock(pos.set(x, above, z), air, 2);
                }
                placed = true;
            }
        }
        return placed;
    }

    /** Spring rim stone: calcite in the overworld, smooth basalt in the Nether. */
    public static BlockState rimBlock(boolean nether) {
        return nether ? Blocks.SMOOTH_BASALT.defaultBlockState() : Blocks.CALCITE.defaultBlockState();
    }

    // ---- blocks -------------------------------------------------------------------------------------------

    private static volatile BlockState[] overworldPalette;
    private static volatile BlockState[] netherPalette;

    /**
     * Tor blocks, one entry per tenth: overworld stone 50%, andesite 30%, mossy cobblestone 20%; Nether blackstone
     * and basalt, half each. Built on first use, so nothing touches the block registry at class load.
     */
    public static BlockState[] torPalette(boolean nether) {
        if (nether) {
            BlockState[] p = netherPalette;
            if (p == null) {
                BlockState b = Blocks.BLACKSTONE.defaultBlockState();
                BlockState bas = Blocks.BASALT.defaultBlockState();
                netherPalette = p = new BlockState[] {b, bas};
            }
            return p;
        }
        BlockState[] p = overworldPalette;
        if (p == null) {
            BlockState stone = Blocks.STONE.defaultBlockState();
            BlockState andesite = Blocks.ANDESITE.defaultBlockState();
            BlockState mossy = Blocks.MOSSY_COBBLESTONE.defaultBlockState();
            overworldPalette = p = new BlockState[] {stone, stone, stone, stone, stone, andesite, andesite, andesite, mossy, mossy};
        }
        return p;
    }

    private static volatile BlockState[] cliffPalette;

    /**
     * Rock for a waterfall's cliff face (noise fill's rocky floor patch): stone 40%, andesite 30%, tuff 15%, mossy
     * cobblestone 15%, hashed from the position.
     */
    public static BlockState cliffRock(int x, int y, int z) {
        BlockState[] p = cliffPalette;
        if (p == null) {
            BlockState stone = Blocks.STONE.defaultBlockState();
            BlockState andesite = Blocks.ANDESITE.defaultBlockState();
            BlockState tuff = Blocks.TUFF.defaultBlockState();
            BlockState mossy = Blocks.MOSSY_COBBLESTONE.defaultBlockState();
            p = new BlockState[20];
            for (int i = 0; i < 20; i++) {
                p[i] = i < 8 ? stone : i < 14 ? andesite : i < 17 ? tuff : mossy;
            }
            cliffPalette = p;
        }
        return p[(int) ((hash(0x2C1B3C6D, x, y, z) >>> 33) % p.length)];
    }

    /** Which palette entry the block at (x, y, z) gets: a hash of the position and the tor's seed, nothing shared. */
    public static int torBlockIndex(int seed, int x, int y, int z, int paletteLength) {
        return (int) ((hash(seed ^ 0x51ED270B, x, y, z) >>> 33) % paletteLength);
    }

    private static double unit(int seed, int x, int y, int z) {
        return (hash(seed, x, y, z) >>> 11) * 0x1.0p-53;
    }

    private static long hash(int seed, int x, int y, int z) {
        long h = seed * 0x9E3779B97F4A7C15L ^ x * 0xC2B2AE3D27D4EB4FL ^ y * 0x165667B19E3779F9L ^ z * 0x27D4EB2F165667C5L;
        h ^= h >>> 32;
        h *= 0xD6E8FEB86659FD93L;
        h ^= h >>> 32;
        h *= 0xD6E8FEB86659FD93L;
        h ^= h >>> 32;
        return h;
    }
}
