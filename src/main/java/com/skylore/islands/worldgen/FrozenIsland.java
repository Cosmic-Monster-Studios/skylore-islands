package com.skylore.islands.worldgen;

import com.skylore.islands.config.SkyloreConfig;
import com.skylore.islands.worldgen.density.CellularIslandDensityFunction.IslandLayout;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Frozen islands: the usual body under a cap of snow block, packed ice on the steep ground and a few pockets of blue ice,
 * with packed and blue ice icicles under the hanging spires. Every answer is a pure function of layout, column and
 * depths (the neighbour tops it compares come from the island's surface function, never from placed blocks), so
 * chunks agree along their borders.
 */
public final class FrozenIsland {
    /** The biome over a frozen island's main body. */
    public static final ResourceKey<Biome> BIOME =
            ResourceKey.create(Registries.BIOME, ResourceLocation.parse("minecraft:ice_spikes"));

    /** Layers painted down from the top block; the one under the top block and the next are snow block. */
    static final int TOP_LAYERS = 3;
    /** Underside blocks painted up from the lowest one of a hanging spire: blue ice for the lowest, packed ice above. */
    static final int ICICLE_HEIGHT = 6;
    static final int BLUE_ICICLE_HEIGHT = 2;
    /** A top this much higher than a neighbour column's is packed ice. */
    private static final double SLOPE_DROP = 3.0;
    /** Blue ice pockets per island: POCKET_MIN to POCKET_MIN + POCKET_SPREAD - 1, each of radius 2 or 3. */
    private static final int POCKET_MIN = 2;
    private static final int POCKET_SPREAD = 3;
    /** Layers of blue ice in a pocket, from the top block down. */
    private static final int POCKET_DEPTH = 2;
    /** Pockets sit between these multiples of the body's radius from the centre. */
    private static final double POCKET_INNER = 0.1;
    private static final double POCKET_OUTER = 0.6;
    /** Pocket centres are at least this far apart on one axis, so pockets never overlap. */
    private static final int POCKET_SPACING = 8;
    private static final int POCKET_TRIES = 60;
    private static final int[] NO_POCKETS = new int[0];
    /** How far a vanilla ice spike's cone reaches out from its origin, and the ground it needs under it. */
    private static final int SPIKE_REACH = 3;
    private static final double SPIKE_GROUND = 12.0;

    private static final int[][] NEIGHBOURS = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};

    private FrozenIsland() {
    }

    /**
     * The block that replaces the natural block of a column of {@code l}'s main body, or null to leave it as it is.
     * {@code depthBelowTop} is 0 for the top block (negative when the caller asks about the underside), and
     * {@code heightAboveBottom} is 0 for the lowest block of the column (negative when the caller asks about the top).
     * Columns off the main body, islets and satellites included, are never painted.
     */
    public static BlockState blockFor(IslandLayout l, int x, int z, int depthBelowTop, int heightAboveBottom) {
        if (depthBelowTop >= 0) {
            if (depthBelowTop >= TOP_LAYERS) {
                return null;
            }
            if (depthBelowTop > 0) {
                if (!onBody(l, x, z)) {
                    return null;
                }
                return depthBelowTop < POCKET_DEPTH && inPocket(l, x, z)
                        ? Blocks.BLUE_ICE.defaultBlockState() : Blocks.SNOW_BLOCK.defaultBlockState();
            }
            return topBlock(l, x, z);
        }
        if (heightAboveBottom >= 0 && heightAboveBottom < ICICLE_HEIGHT && hangingSpire(l, x, z)) {
            return heightAboveBottom < BLUE_ICICLE_HEIGHT
                    ? Blocks.BLUE_ICE.defaultBlockState() : Blocks.PACKED_ICE.defaultBlockState();
        }
        return null;
    }

    /** True when block column (x, z) lies on the main body of {@code l}, whatever its type. */
    static boolean onBody(IslandLayout l, int x, int z) {
        com.skylore.islands.worldgen.IslandLayout.WarpedPoint w = com.skylore.islands.worldgen.IslandLayout.warpedPoint(x, z, SkyloreConfig.cellSize());
        double dx = w.wx - l.centerX;
        double dz = w.wz - l.centerZ;
        return Volcano.bodyNorm(l, dx, dz, Math.atan2(dz, dx)) >= 0.0;
    }

    private static BlockState topBlock(IslandLayout l, int x, int z) {
        double here = topAt(l, x, z);
        if (Double.isNaN(here)) {
            return null;
        }
        if (inPocket(l, x, z)) {
            return Blocks.BLUE_ICE.defaultBlockState();
        }
        for (int[] o : NEIGHBOURS) {
            double there = topAt(l, x + o[0], z + o[1]);
            if (!Double.isNaN(there) && here - there >= SLOPE_DROP) {
                return Blocks.PACKED_ICE.defaultBlockState();
            }
        }
        return Blocks.SNOW_BLOCK.defaultBlockState();
    }

    /** True when the column lies in one of the island's blue ice pockets. */
    static boolean inPocket(IslandLayout l, int x, int z) {
        int[] p = pockets(l);
        for (int i = 0; i < p.length; i += 3) {
            int dx = x - p[i];
            int dz = z - p[i + 1];
            if (dx * dx + dz * dz <= p[i + 2] * p[i + 2]) {
                return true;
            }
        }
        return false;
    }

    /**
     * The island's blue ice pockets as (x, z, radius) block triples: two to four round patches of radius 2 or 3 that sit
     * wholly on the main body, inset from the rim and clear of each other. Chosen from the layout's own hash and cached
     * on it.
     */
    static int[] pockets(IslandLayout l) {
        int[] cached = l.frozenPockets;
        if (cached == null) {
            cached = computePockets(l);
            l.frozenPockets = cached;
        }
        return cached;
    }

    private static int[] computePockets(IslandLayout l) {
        long h = l.cellHash * 0x9E3779B97F4A7C15L + 0x7F4A7C159E3779B9L;
        h ^= h >>> 31;
        int want = POCKET_MIN + (int) Math.floorMod(h, (long) POCKET_SPREAD);
        int[] found = new int[want * 3];
        int count = 0;
        for (int t = 0; t < POCKET_TRIES && count < want; t++) {
            h = h * 6364136223846793005L + 1442695040888963407L;
            double angle = ((h >>> 20) & 0xFFFF) / 65536.0 * 2.0 * Math.PI;
            double n = POCKET_INNER + ((h >>> 40) & 0xFFFF) / 65536.0 * (POCKET_OUTER - POCKET_INNER);
            int radius = 2 + (int) ((h >>> 12) & 1L);
            double r = n * Volcano.effectiveRadius(l, angle);
            long[] col = com.skylore.islands.worldgen.IslandLayout.unwarp(l.centerX + r * Math.cos(angle), l.centerZ + r * Math.sin(angle));
            int x = (int) col[0];
            int z = (int) col[1];
            if (pocketFits(l, x, z, radius, found, count)) {
                found[count * 3] = x;
                found[count * 3 + 1] = z;
                found[count * 3 + 2] = radius;
                count++;
            }
        }
        return count == 0 ? NO_POCKETS : count == want ? found : java.util.Arrays.copyOf(found, count * 3);
    }

    private static boolean pocketFits(IslandLayout l, int x, int z, int radius, int[] found, int count) {
        for (int i = 0; i < count; i++) {
            if (Math.abs(found[i * 3] - x) < POCKET_SPACING && Math.abs(found[i * 3 + 1] - z) < POCKET_SPACING) {
                return false;
            }
        }
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dz = -radius; dz <= radius; dz++) {
                if (dx * dx + dz * dz <= radius * radius) {
                    if (!onBody(l, x + dx, z + dz)) {
                        return false;
                    }
                }
            }
        }
        return true;
    }

    /** The island's surface function at a column of its main body, NaN where the column is off the body. */
    private static double topAt(IslandLayout l, int x, int z) {
        com.skylore.islands.worldgen.IslandLayout.WarpedPoint w = com.skylore.islands.worldgen.IslandLayout.warpedPoint(x, z, SkyloreConfig.cellSize());
        double dx = w.wx - l.centerX;
        double dz = w.wz - l.centerZ;
        double angle = Math.atan2(dz, dx);
        double n = Volcano.bodyNorm(l, dx, dz, angle);
        if (n < 0.0) {
            return Double.NaN;
        }
        return IslandSurface.top(l, x, z, w.wx, w.wz, n, angle, Math.cos(n * (Math.PI / 2.0)));
    }

    /**
     * True when a vanilla ice spike rooted at column (x, z) could hang off the island. The spike's cone reaches
     * SPIKE_REACH blocks out from its origin, and its stalk runs packed ice straight down the 3x3 round the origin
     * through air, snow, ice and dirt until other rock stops it or it gets to y 50, so near the rim it hangs under the
     * island as a long column. A spike is kept only where the origin and the eight columns SPIKE_REACH away all sit on
     * the main body with at least SPIKE_GROUND blocks between its top and its underside (the 3 painted layers and the
     * surface rules' dirt, with rock left under them to stop the stalk).
     */
    static boolean spikeHangs(IslandLayout l, int x, int z) {
        for (int dx = -SPIKE_REACH; dx <= SPIKE_REACH; dx += SPIKE_REACH) {
            for (int dz = -SPIKE_REACH; dz <= SPIKE_REACH; dz += SPIKE_REACH) {
                if (!(thicknessAt(l, x + dx, z + dz) >= SPIKE_GROUND)) {
                    return true;
                }
            }
        }
        return false;
    }

    /** Blocks from the island's underside to its top at a column of the main body, NaN off the body. */
    private static double thicknessAt(IslandLayout l, int x, int z) {
        com.skylore.islands.worldgen.IslandLayout.WarpedPoint w = com.skylore.islands.worldgen.IslandLayout.warpedPoint(x, z, SkyloreConfig.cellSize());
        double dx = w.wx - l.centerX;
        double dz = w.wz - l.centerZ;
        double angle = Math.atan2(dz, dx);
        double n = Volcano.bodyNorm(l, dx, dz, angle);
        if (n < 0.0) {
            return Double.NaN;
        }
        double smooth = Math.cos(n * (Math.PI / 2.0));
        return IslandSurface.top(l, x, z, w.wx, w.wz, n, angle, smooth)
                + IslandVolume.bottomBase(l, smooth, IslandVolume.surfaceNoise2D(x, z));
    }

    /** True where the column of the island's main body has a stalactite hanging under it. */
    static boolean hangingSpire(IslandLayout l, int x, int z) {
        if (!com.skylore.islands.worldgen.IslandLayout.isLargeLand(l)) {
            return false;
        }
        com.skylore.islands.worldgen.IslandLayout.WarpedPoint w = com.skylore.islands.worldgen.IslandLayout.warpedPoint(x, z, SkyloreConfig.cellSize());
        double dx = w.wx - l.centerX;
        double dz = w.wz - l.centerZ;
        double n = Volcano.bodyNorm(l, dx, dz, Math.atan2(dz, dx));
        if (n < 0.0) {
            return false;
        }
        double smooth = Math.cos(n * (Math.PI / 2.0));
        double bottom = IslandVolume.bottomBase(l, smooth, IslandVolume.surfaceNoise2D(x, z));
        return IslandVolume.spireDepth(x, z, smooth, bottom) > 0.0;
    }

    /**
     * Fills {@code out[0]} (when given) with a 4x4 mask of the chunk's biome quart columns that sit on a frozen island's
     * main body, bit {@code (qz & 3) * 4 + (qx & 3)} for quart column (qx, qz), judged at the quart's centre block.
     * Returns whether any bit is set. Chunks away from every frozen island cost one cached layout lookup per quart column.
     */
    public static boolean biomeMask(int chunkX, int chunkZ, long[] out) {
        long mask = 0L;
        for (int j = 0; j < 4; j++) {
            for (int i = 0; i < 4; i++) {
                int x = (chunkX * 4 + i) * 4 + 2;
                int z = (chunkZ * 4 + j) * 4 + 2;
                IslandLayout l = com.skylore.islands.worldgen.IslandLayout.layoutContaining(x, z);
                if (l != null && IslandType.isFrozen(l) && onBody(l, x, z)) {
                    mask |= 1L << (j * 4 + i);
                }
            }
        }
        if (out != null) {
            out[0] = mask;
        }
        return mask != 0L;
    }
}
