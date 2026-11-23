package com.skylore.islands.worldgen;

import com.skylore.islands.worldgen.density.CellularIslandDensityFunction.IslandLayout;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.Heightmap;

/**
 * Paints the blocks of the typed islands (see {@link IslandType}) over a freshly surfaced chunk: the top layers from
 * the top block down and the lowest blocks of each column. Which blocks a type wants is that type's own pure
 * {@code blockFor}, dispatched in {@link #blockFor}; this class only finds the columns and the blocks to replace.
 */
public final class IslandTypeSurface {
    /** Layers painted down from the top block, the most any type asks for. */
    private static final int DEPTHS = FrozenIsland.TOP_LAYERS;
    /** Blocks painted up from the lowest block of a column, the most any type asks for. */
    private static final int UNDERSIDE = FrozenIsland.ICICLE_HEIGHT;

    private IslandTypeSurface() {
    }

    /** The type's block for a column of {@code l}: top layers by {@code depth}, underside by {@code height}; null leaves the block. */
    private static BlockState blockFor(int type, IslandLayout l, int x, int z, int depth, int height) {
        return switch (type) {
            case IslandType.FROZEN -> FrozenIsland.blockFor(l, x, z, depth, height);
            default -> null;
        };
    }

    /** Paints every typed-island column of a freshly surfaced chunk. Returns at once for chunks nowhere near a typed island. */
    public static void paint(ChunkAccess chunk) {
        int x0 = chunk.getPos().getMinBlockX();
        int z0 = chunk.getPos().getMinBlockZ();
        if (!isTypedAt(x0, z0) && !isTypedAt(x0 + 15, z0) && !isTypedAt(x0, z0 + 15)
                && !isTypedAt(x0 + 15, z0 + 15) && !isTypedAt(x0 + 8, z0 + 8)) {
            return;
        }
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        int minY = chunk.getMinBuildHeight();
        for (int dx = 0; dx < 16; dx++) {
            for (int dz = 0; dz < 16; dz++) {
                int x = x0 + dx;
                int z = z0 + dz;
                IslandLayout l = com.skylore.islands.worldgen.IslandLayout.layoutContaining(x, z);
                if (l == null) {
                    continue;
                }
                int type = IslandType.of(l);
                if (type == IslandType.NONE) {
                    continue;
                }
                int top = chunk.getHeight(Heightmap.Types.WORLD_SURFACE_WG, x, z);
                if (top < minY) {
                    continue;
                }
                paintTop(chunk, pos, type, l, x, z, top, minY);
                paintUnderside(chunk, pos, type, l, x, z, top, minY);
            }
        }
    }

    private static void paintTop(ChunkAccess chunk, BlockPos.MutableBlockPos pos, int type, IslandLayout l, int x, int z,
            int top, int minY) {
        for (int depth = 0; depth < DEPTHS && top - depth >= minY; depth++) {
            pos.set(x, top - depth, z);
            if (!isNaturalGround(chunk.getBlockState(pos))) {
                // Fluid or anything else on top leaves the column alone.
                if (depth == 0) {
                    return;
                }
                continue;
            }
            BlockState paint = blockFor(type, l, x, z, depth, -1);
            if (paint != null) {
                chunk.setBlockState(pos, paint, false);
            }
        }
    }

    private static void paintUnderside(ChunkAccess chunk, BlockPos.MutableBlockPos pos, int type, IslandLayout l, int x, int z,
            int top, int minY) {
        // Most columns of a type have nothing under them, so ask before looking for the bottom.
        if (blockFor(type, l, x, z, -1, 0) == null) {
            return;
        }
        int y = top;
        while (y >= minY && !chunk.getBlockState(pos.set(x, y, z)).isAir()) {
            y--;
        }
        int bottom = y + 1;
        for (int height = 0; height < UNDERSIDE && bottom + height <= top; height++) {
            pos.set(x, bottom + height, z);
            if (!isNaturalGround(chunk.getBlockState(pos))) {
                continue;
            }
            BlockState paint = blockFor(type, l, x, z, -1, height);
            if (paint != null) {
                chunk.setBlockState(pos, paint, false);
            }
        }
    }

    private static boolean isTypedAt(int x, int z) {
        IslandLayout l = com.skylore.islands.worldgen.IslandLayout.layoutContaining(x, z);
        return l != null && IslandType.of(l) != IslandType.NONE;
    }

    private static boolean isNaturalGround(BlockState state) {
        return state.is(BlockTags.DIRT) || state.is(BlockTags.BASE_STONE_OVERWORLD)
                || state.is(Blocks.GRAVEL) || state.is(Blocks.SAND);
    }
}
