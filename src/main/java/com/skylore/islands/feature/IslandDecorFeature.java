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
        double[] plane = referenceGround(level, bx, bz, reach + 1);
        if (plane == null) {
            return false;
        }
        Tor tor = Tor.of(seed);
        BlockState[] palette = torPalette(nether);
        BlockState moss = nether ? null : Blocks.MOSS_CARPET.defaultBlockState();
        int maxY = level.getMaxBuildHeight() - 1;
        boolean placed = false;
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (int x = minX; x <= maxX; x++) {
            for (int z = minZ; z <= maxZ; z++) {
                int dx = x - bx;
                int dz = z - bz;
                int top = tor.topOffset(dx, dz);
                if (top == Integer.MIN_VALUE || IslandFeatures.isFeatureColumn(x, z)) {
                    continue;
                }
                // The tor follows the ground's slope: this column's ground on the plane fitted to the ring.
                int ground = (int) Math.round(plane[0] + plane[1] * dx + plane[2] * dz);
                int surface = groundBelow(level, x, z, pos);
                if (surface == Integer.MIN_VALUE || ground - surface > MAX_PILLAR) {
                    continue;
                }
                // A boulder resting on the ground is solid from the column's own ground up to the top of that first run
                // of rock, so a tor on a slope has no gaps under it. Rock higher up (a boulder stacked off-centre on
                // another) is placed as it is, so its overhang stays an overhang.
                int run = tor.groundRunTop(dx, dz);
                int topY = Math.min(ground + top, maxY);
                int last = Integer.MIN_VALUE;
                for (int y = surface; y <= topY; y++) {
                    int dy = y - ground;
                    boolean rock = run != Integer.MIN_VALUE && dy <= run || tor.contains(dx, dy, dz);
                    if (!rock) {
                        continue;
                    }
                    pos.set(x, y, z);
                    if (y > surface) {
                        BlockState at = level.getBlockState(pos);
                        if (!at.isAir() && !at.canBeReplaced()) {
                            continue;
                        }
                    }
                    level.setBlock(pos, palette[tor.blockIndex(dx, dy, dz, x, y, z, palette.length)], 2);
                    placed = true;
                    last = y;
                }
                // Mossy accents: a moss carpet on some exposed tops, more on mossier boulders.
                if (moss != null && last == topY && last < maxY && tor.mossOnTop(dx, top, dz, x, z)
                        && level.getBlockState(pos.set(x, last + 1, z)).isAir()) {
                    level.setBlock(pos, moss, 2);
                }
            }
        }
        return placed;
    }

    /** Ground under leaves, logs, plants and snow at a column: at most this many blocks under the heightmap. */
    private static final int MAX_GROUND_WALK = 40;

    /**
     * The y of the column's ground block: down from WORLD_SURFACE_WG through air, leaves, logs and replaceable plants
     * (trees decorated before the tor stand over it), or MIN_VALUE when it is fluid, void, or not found.
     */
    private static int groundBelow(WorldGenLevel level, int x, int z, BlockPos.MutableBlockPos pos) {
        int min = level.getMinBuildHeight();
        int y = level.getHeight(Heightmap.Types.WORLD_SURFACE_WG, x, z) - 1;
        for (int k = 0; k < MAX_GROUND_WALK && y > min; k++, y--) {
            BlockState at = level.getBlockState(pos.set(x, y, z));
            if (!at.getFluidState().isEmpty()) {
                return Integer.MIN_VALUE;
            }
            if (at.isAir() || at.is(BlockTags.LEAVES) || at.is(BlockTags.LOGS) || at.canBeReplaced()) {
                continue;
            }
            return y;
        }
        return Integer.MIN_VALUE;
    }

    /**
     * The ground plane a tor stands on, {y at the centre, slope x, slope z}: fitted to the ground blocks of a ring of
     * columns just outside its reach, or null when too few of them are ground (an island's edge, void). The ring is
     * clear of every tor and of the other features, so the plane is the same whichever chunk's pass asks and whatever
     * was written before.
     */
    private static double[] referenceGround(WorldGenLevel level, int bx, int bz, int ringRadius) {
        int[] heights = new int[RING_POINTS];
        boolean[] valid = new boolean[RING_POINTS];
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (int i = 0; i < RING_POINTS; i++) {
            double a = i * (Math.PI * 2.0 / RING_POINTS);
            int x = bx + (int) Math.round(Math.cos(a) * ringRadius);
            int z = bz + (int) Math.round(Math.sin(a) * ringRadius);
            int h = groundBelow(level, x, z, pos);
            if (h != Integer.MIN_VALUE) {
                heights[i] = h;
                valid[i] = true;
            }
        }
        return fitGround(heights, valid, ringRadius);
    }

    /** Steepest ground slope a tor follows, in blocks per block. */
    static final double MAX_GROUND_SLOPE = 1.0;

    /**
     * Least-squares plane through the valid ring heights (RING_POINTS evenly spaced at ringRadius): {y at the centre,
     * slope x, slope z}, the slope clamped to {@link #MAX_GROUND_SLOPE} and the centre held within 2 of the median (a
     * roof or a hole at one ring point doesn't tilt the tor much). Null with fewer than RING_MIN_VALID points.
     */
    public static double[] fitGround(int[] heights, boolean[] valid, int ringRadius) {
        double n = 0, sx = 0, sz = 0, sxx = 0, szz = 0, sxz = 0, sh = 0, sxh = 0, szh = 0;
        int[] sorted = new int[RING_POINTS];
        int count = 0;
        for (int i = 0; i < RING_POINTS; i++) {
            if (!valid[i]) {
                continue;
            }
            double a = i * (Math.PI * 2.0 / RING_POINTS);
            double x = Math.round(Math.cos(a) * ringRadius);
            double z = Math.round(Math.sin(a) * ringRadius);
            double h = heights[i];
            n++;
            sx += x;
            sz += z;
            sxx += x * x;
            szz += z * z;
            sxz += x * z;
            sh += h;
            sxh += x * h;
            szh += z * h;
            sorted[count++] = heights[i];
        }
        if (count < RING_MIN_VALID) {
            return null;
        }
        Arrays.sort(sorted, 0, count);
        double median = sorted[(count - 1) / 2];
        // Normal equations [n sx sz; sx sxx sxz; sz sxz szz] (c, gx, gz) = (sh, sxh, szh), by Cramer's rule.
        double det = n * (sxx * szz - sxz * sxz) - sx * (sx * szz - sxz * sz) + sz * (sx * sxz - sxx * sz);
        double c = median;
        double gx = 0.0;
        double gz = 0.0;
        if (Math.abs(det) > 1e-9) {
            c = (sh * (sxx * szz - sxz * sxz) - sx * (sxh * szz - sxz * szh) + sz * (sxh * sxz - sxx * szh)) / det;
            gx = (n * (sxh * szz - sxz * szh) - sh * (sx * szz - sxz * sz) + sz * (sx * szh - sxh * sz)) / det;
            gz = (n * (sxx * szh - sxh * sxz) - sx * (sx * szh - sxh * sz) + sh * (sx * sxz - sxx * sz)) / det;
        }
        double g = Math.hypot(gx, gz);
        if (g > MAX_GROUND_SLOPE) {
            gx *= MAX_GROUND_SLOPE / g;
            gz *= MAX_GROUND_SLOPE / g;
        }
        c = Math.max(median - 2.0, Math.min(median + 2.0, c));
        return new double[] {c, gx, gz};
    }

    /**
     * A tor (Task 11b): a low, wide cluster of 2 to 5 rounded boulders of different sizes. The first and largest sits
     * on the ground at the centre; the others are spread around it, each either resting on the ground beside it,
     * mostly with a gap between them, or stacked off-centre on an earlier boulder, and every boulder leans a little
     * (its horizontal centre drifts with height). Boulders are flattened ellipsoids with a roughened surface, each of
     * its own rock. Everything derives from the seed. Heights are relative to the ground plane under each column (dy
     * 0 is the ground block), so a tor's lowest block is dy -1.
     */
    public static final class Tor {
        public static final int MIN_BOULDERS = 2;
        public static final int MAX_BOULDERS = 5;
        /** The ground boulder's horizontal radius, and the others'. */
        public static final double BASE_MIN_RADIUS = 2.3;
        public static final double BASE_MAX_RADIUS = 3.0;
        public static final double MIN_RADIUS = 1.1;
        public static final double MAX_RADIUS = 2.1;
        /** Vertical semi-axis as a share of the horizontal radius: rounded but squat. */
        private static final double MIN_SQUASH = 0.6;
        private static final double MAX_SQUASH = 0.85;
        /** Chance that a boulder after the first is stacked on an earlier one rather than resting on the ground. */
        private static final double STACK_CHANCE = 0.3;
        /** Chance that a boulder resting on the ground stands clear of the first, with a gap of 1 to 2.5 blocks. */
        private static final double GAP_CHANCE = 0.7;
        /** Horizontal drift of a boulder's centre per block of height, either way: the lean. */
        private static final double MAX_LEAN = 0.35;
        /** How far a block's distance may stray from the ellipsoid's, as a fraction: roughens the surface. */
        private static final double FUZZ = 0.12;
        /** A boulder's footprint stays this far inside TOR_REACH. */
        private static final double REACH_MARGIN = 0.3;
        /** Highest dy any tor reaches: the scan limit. */
        static final int MAX_SCAN = 10;

        public final int seed;
        public final int count;
        public final double[] offsetX;
        public final double[] offsetZ;
        public final double[] radius;
        public final double[] semiY;
        public final double[] centreY;
        public final double[] leanX;
        public final double[] leanZ;
        /** Each boulder's chance of a moss carpet on an exposed top. */
        public final double[] moss;
        /** Each boulder's main rock and its second rock (palette indices): boulders differ from one another. */
        public final int[] rock;
        public final int[] second;
        public final boolean[] stacked;
        /** The tallest column's top over the ground block. */
        public final int height;

        private Tor(int seed) {
            this.seed = seed;
            SplittableRandom r = new SplittableRandom(seed * 0x9E3779B97F4A7C15L + 0x7043L);
            count = MIN_BOULDERS + r.nextInt(MAX_BOULDERS - MIN_BOULDERS + 1);
            offsetX = new double[count];
            offsetZ = new double[count];
            radius = new double[count];
            semiY = new double[count];
            centreY = new double[count];
            leanX = new double[count];
            leanZ = new double[count];
            moss = new double[count];
            rock = new int[count];
            second = new int[count];
            stacked = new boolean[count];
            double spin = r.nextDouble() * (Math.PI * 2.0);
            double limit = IslandFeatures.TOR_REACH - REACH_MARGIN;
            for (int i = 0; i < count; i++) {
                double rx = i == 0 ? BASE_MIN_RADIUS + r.nextDouble() * (BASE_MAX_RADIUS - BASE_MIN_RADIUS)
                        : MIN_RADIUS + r.nextDouble() * (MAX_RADIUS - MIN_RADIUS);
                double ry = rx * (MIN_SQUASH + r.nextDouble() * (MAX_SQUASH - MIN_SQUASH));
                // Spread around the first boulder rather than piled on one side.
                double a = spin + (i - 1) * (Math.PI * 2.0 / Math.max(1, count - 1)) + (r.nextDouble() - 0.5) * 1.2;
                boolean stack = i > 0 && r.nextDouble() < STACK_CHANCE;
                double u = r.nextDouble();
                boolean gap = r.nextDouble() < GAP_CHANCE;
                int on = i > 0 ? r.nextInt(i) : 0;
                double la = r.nextDouble() * (Math.PI * 2.0);
                double lean = r.nextDouble() * MAX_LEAN;
                moss[i] = 0.1 + 0.4 * r.nextDouble();
                double kind = r.nextDouble();
                rock[i] = kind < 0.55 ? 0 : kind < 0.8 ? 1 : 2;
                second[i] = (rock[i] + 1 + r.nextInt(2)) % 3;
                radius[i] = rx;
                semiY[i] = ry;
                leanX[i] = Math.cos(la) * lean;
                leanZ[i] = Math.sin(la) * lean;
                // Resting on the ground: the block centres at dy -1 lie just inside, those at dy -2 outside (fuzz too).
                double groundCentre = ry - 1.4;
                if (i == 0) {
                    centreY[i] = groundCentre;
                    continue;
                }
                double ox;
                double oz;
                double cy;
                if (stack) {
                    // Off-centre on boulder `on`, sunk a little into its top.
                    double off = (0.3 + 0.4 * u) * radius[on];
                    ox = offsetX[on] + Math.cos(a) * off;
                    oz = offsetZ[on] + Math.sin(a) * off;
                    double f = off / radius[on];
                    cy = centreY[on] + semiY[on] * Math.sqrt(Math.max(0.0, 1.0 - f * f)) + ry * 0.45;
                } else {
                    // Beside the first boulder: mostly 1 to 2.5 blocks clear of it, otherwise just touching or overlapping.
                    double d = radius[0] + rx + (gap ? 1.0 + 1.5 * u : -1.0 + 1.0 * u);
                    ox = Math.cos(a) * d;
                    oz = Math.sin(a) * d;
                    cy = groundCentre;
                }
                double far = Math.hypot(ox, oz) + rx;
                if (far > limit) {
                    double k = Math.max(0.0, limit - rx) / Math.max(1e-9, Math.hypot(ox, oz));
                    ox *= k;
                    oz *= k;
                }
                offsetX[i] = ox;
                offsetZ[i] = oz;
                centreY[i] = cy;
                stacked[i] = stack;
            }
            int h = Integer.MIN_VALUE;
            int reach = (int) Math.ceil(IslandFeatures.TOR_REACH);
            for (int dx = -reach; dx <= reach; dx++) {
                for (int dz = -reach; dz <= reach; dz++) {
                    h = Math.max(h, topOffset(dx, dz));
                }
            }
            height = h;
        }

        public static Tor of(int seed) {
            return new Tor(seed);
        }

        /** The boulder holding the block at this offset (dy over the ground block), or -1 when it is air. */
        public int boulderAt(int dx, int dy, int dz) {
            double fuzz = 1.0 + FUZZ * (unit(seed, dx, dy, dz) - 0.5);
            for (int i = 0; i < count; i++) {
                double up = dy - centreY[i];
                double ex = (dx - offsetX[i] - leanX[i] * up) / radius[i];
                double ez = (dz - offsetZ[i] - leanZ[i] * up) / radius[i];
                double ey = up / semiY[i];
                if (ex * ex + ez * ez + ey * ey <= fuzz) {
                    return i;
                }
            }
            return -1;
        }

        /** Whether the block at this offset from the centre column, dy over the ground block, is rock. */
        public boolean contains(int dx, int dy, int dz) {
            return dx * dx + dz * dz <= IslandFeatures.TOR_REACH * IslandFeatures.TOR_REACH && boulderAt(dx, dy, dz) >= 0;
        }

        /** The highest dy that is rock in the column at this offset, or MIN_VALUE when the column holds none. */
        public int topOffset(int dx, int dz) {
            for (int dy = MAX_SCAN; dy >= -1; dy--) {
                if (contains(dx, dy, dz)) {
                    return dy;
                }
            }
            return Integer.MIN_VALUE;
        }

        /**
         * The top of the column's run of rock that starts at the ground (its lowest rock at dy 1 or below), or MIN_VALUE
         * when the column's lowest rock stands higher (an overhang of a stacked boulder) or there is none.
         */
        public int groundRunTop(int dx, int dz) {
            int dy = -1;
            while (dy <= 1 && !contains(dx, dy, dz)) {
                dy++;
            }
            if (dy > 1) {
                return Integer.MIN_VALUE;
            }
            while (dy + 1 <= MAX_SCAN && contains(dx, dy + 1, dz)) {
                dy++;
            }
            return dy;
        }

        /**
         * Which palette entry the block at offset (dx, dy, dz), world (x, y, z), gets: its boulder's main rock 70%, its
         * second rock 20%, the third 10% (two-rock palettes: main 75%), hashed from the position and the seed, nothing
         * shared. Blocks filled under a boulder (no boulder holds them) take the first boulder's mix.
         */
        public int blockIndex(int dx, int dy, int dz, int x, int y, int z, int paletteLength) {
            int b = Math.max(0, boulderAt(dx, dy, dz));
            double u = (hash(seed ^ 0x51ED270B, x, y, z) >>> 11) * 0x1.0p-53;
            if (paletteLength < 3) {
                int main = rock[b] % 2;
                return u < 0.75 ? main : 1 - main;
            }
            return u < 0.7 ? rock[b] : u < 0.9 ? second[b] : 3 - rock[b] - second[b];
        }

        /** Whether the exposed top of the column at offset (dx, dz), its top rock at dy top, gets a moss carpet. */
        public boolean mossOnTop(int dx, int top, int dz, int x, int z) {
            int b = Math.max(0, boulderAt(dx, top, dz));
            return (hash(seed ^ 0x6D055C11, x, 0, z) >>> 11) * 0x1.0p-53 < moss[b];
        }

        @Override
        public String toString() {
            return "Tor" + seed + Arrays.toString(offsetX) + Arrays.toString(offsetZ) + Arrays.toString(radius)
                    + Arrays.toString(semiY) + Arrays.toString(centreY);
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
     * Tor rock: overworld smooth basalt (grey), calcite (pale) and dripstone block (tan), index 0, 1, 2, mixed per
     * boulder ({@link Tor#blockIndex}), with moss carpet accents on top; Nether blackstone and basalt. Built on first
     * use, so nothing touches the block registry at class load.
     *
     * <p>Natural-looking rock that nothing in the pack's decoration targets. A neighbouring chunk's decoration can run
     * after a tor's own chunk and still write into it (the 3x3 write region), and the pack's Geophilic disks there
     * target {@code #minecraft:base_stone_overworld} (stone, granite, diorite, andesite, tuff, deepslate),
     * {@code #minecraft:moss_replaceable} (that plus dirt) and {@code #minecraft:dirt} (which holds moss blocks): its
     * forest coarse-dirt patches turned a stone tor's top into coarse dirt in the Task 9 shots, and ores target the same
     * stone. Calcite, smooth basalt and dripstone are in none of those tags (checked against the pack's tag files and
     * configured features); the only feature that targets any of them is Biomes O' Plenty's volcano disks (smooth
     * basalt, besides stone and most ground blocks), whose basalt and black sand would suit a tor there anyway.
     * Cobblestone read as a man-made pile in game.
     */
    public static BlockState[] torPalette(boolean nether) {
        if (nether) {
            BlockState[] p = netherPalette;
            if (p == null) {
                netherPalette = p = new BlockState[] {Blocks.BLACKSTONE.defaultBlockState(), Blocks.BASALT.defaultBlockState()};
            }
            return p;
        }
        BlockState[] p = overworldPalette;
        if (p == null) {
            overworldPalette = p = new BlockState[] {Blocks.SMOOTH_BASALT.defaultBlockState(),
                    Blocks.CALCITE.defaultBlockState(), Blocks.DRIPSTONE_BLOCK.defaultBlockState()};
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
