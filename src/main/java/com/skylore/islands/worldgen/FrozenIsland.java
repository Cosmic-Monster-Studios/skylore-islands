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
 * Frozen islands: the usual body under a cap of snow block, packed ice on the steep ground and blue ice in the hollows,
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
    /** A top this much lower than its four neighbours' average is blue ice. */
    private static final double HOLLOW_DEPTH = 3.0;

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
                return onBody(l, x, z) ? Blocks.SNOW_BLOCK.defaultBlockState() : null;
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
        double sum = 0.0;
        int count = 0;
        boolean steep = false;
        for (int[] o : NEIGHBOURS) {
            double there = topAt(l, x + o[0], z + o[1]);
            if (!Double.isNaN(there)) {
                sum += there;
                count++;
                steep |= here - there >= SLOPE_DROP;
            }
        }
        if (count > 0 && here <= sum / count - HOLLOW_DEPTH) {
            return Blocks.BLUE_ICE.defaultBlockState();
        }
        return steep ? Blocks.PACKED_ICE.defaultBlockState() : Blocks.SNOW_BLOCK.defaultBlockState();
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
