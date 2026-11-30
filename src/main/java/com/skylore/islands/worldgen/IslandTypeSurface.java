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
 * the top block down, a geode's chamber lining, a shattered island's crack walls, a capsized island's cliff, a honeycomb
 * island's tunnel lining and mouth patches, a fossil island's skull lining and bones, the moss and rooted dirt round a
 * rooted island's tree, a cascade island's cave, a mesa's banded walls, a toadstool's mushroom blocks, a stormcap's
 * scorched ground, a cenote's pit, a paddy's terraces, an atoll's lagoon and banks, and the lowest blocks of each
 * column. Which blocks a type wants is that type's own pure {@code blockFor} (or its column's {@code blockAt}),
 * dispatched in {@link #blockFor}; this class only finds the columns and the blocks to replace.
 */
public final class IslandTypeSurface {
    /** Blocks painted up from the lowest block of a column, the most any type asks for. */
    private static final int UNDERSIDE = FrozenIsland.ICICLE_HEIGHT;

    private IslandTypeSurface() {
    }

    /**
     * The type's block for block (x, y, z) of a column of {@code l}, or null to leave the block. Three kinds of ask:
     * a top layer ({@code depth} 0 for the top block, {@code height} -1), the underside ({@code height} 0 for the
     * lowest block, {@code depth} -1) and the body between them (both -1).
     */
    private static BlockState blockFor(int type, IslandLayout l, int x, int y, int z, int depth, int height) {
        return switch (type) {
            case IslandType.FROZEN -> FrozenIsland.blockFor(l, x, y, z, depth, height);
            case IslandType.GEODE -> height >= 0 ? null
                    : depth >= 0 ? GeodeIsland.surfaceBlock(l, x, y, z, depth) : GeodeIsland.blockFor(l, x, y, z);
            case IslandType.SHATTERED -> height < 0 && depth < 0 ? ShatteredIsland.blockFor(l, x, y, z) : null;
            case IslandType.ROOTED -> depth >= 0 ? RootedIsland.blockFor(l, x, y, z, depth) : null;
            default -> null;
        };
    }

    /** Layers the type paints down from the top block. */
    private static int topLayers(int type) {
        return switch (type) {
            case IslandType.FROZEN -> FrozenIsland.TOP_LAYERS;
            case IslandType.GEODE -> GeodeIsland.TOP_LAYERS;
            case IslandType.ROOTED -> RootedIsland.TOP_LAYERS;
            default -> 0;
        };
    }

    /** True when the type paints the underside of this column; most columns have nothing under them. */
    private static boolean hasUnderside(int type, IslandLayout l, int x, int z) {
        return type == IslandType.FROZEN && FrozenIsland.hangingSpire(l, x, z);
    }

    /** What the type lays on top of a painted top block (a carpet), or null. */
    private static BlockState coverFor(int type, IslandLayout l, int x, int z) {
        return type == IslandType.GEODE ? GeodeIsland.coverFor(l, x, z) : null;
    }

    /** Paints every typed-island column of a freshly surfaced chunk. Returns at once for chunks nowhere near a typed island. */
    public static void paint(ChunkAccess chunk) {
        int x0 = chunk.getPos().getMinBlockX();
        int z0 = chunk.getPos().getMinBlockZ();
        if (!TypedReach.mayHoldTypedColumn(chunk.getPos().x, chunk.getPos().z)) {
            return;
        }
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        int minY = chunk.getMinBuildHeight();
        // A mesa's fringe lies a column or two past its outline, well inside the mask's padded reach: chunks with no
        // mesa near pay nothing for it.
        boolean mesaNear = (IslandType.typesNearChunk(chunk.getPos().x, chunk.getPos().z) & 1 << IslandType.MESA) != 0;
        for (int dx = 0; dx < 16; dx++) {
            for (int dz = 0; dz < 16; dz++) {
                int x = x0 + dx;
                int z = z0 + dz;
                IslandLayout l = com.skylore.islands.worldgen.IslandLayout.layoutContaining(x, z);
                if (l == null) {
                    if (mesaNear) {
                        paintMesaFringe(chunk, pos, x, z, minY);
                    }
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
                if (type == IslandType.GEODE) {
                    paintChamber(chunk, pos, l, x, z, top, minY);
                } else if (type == IslandType.SHATTERED) {
                    paintCrackWall(chunk, pos, l, x, z, top, minY);
                } else if (type == IslandType.CAPSIZED) {
                    paintCliff(chunk, pos, l, x, z, top, minY);
                } else if (type == IslandType.HONEYCOMB) {
                    paintTubes(chunk, pos, l, x, z, minY);
                } else if (type == IslandType.FOSSIL) {
                    paintFossil(chunk, pos, l, x, z, minY);
                } else if (type == IslandType.CASCADE) {
                    paintCave(chunk, pos, l, x, z, minY);
                } else if (type == IslandType.MESA) {
                    paintMesaWall(chunk, pos, l, x, z, top, minY);
                } else if (type == IslandType.TOADSTOOL) {
                    paintToadstool(chunk, pos, l, x, z, top, minY);
                } else if (type == IslandType.STORMCAP) {
                    paintScorch(chunk, pos, l, x, z, top, minY);
                } else if (type == IslandType.CENOTE) {
                    paintPit(chunk, pos, l, x, z, minY);
                } else if (type == IslandType.PADDY) {
                    paintTerrace(chunk, pos, l, x, z, minY);
                } else if (type == IslandType.ATOLL) {
                    paintLagoon(chunk, pos, l, x, z, minY);
                }
                paintUnderside(chunk, pos, type, l, x, z, top, minY);
            }
        }
    }

    private static void paintTop(ChunkAccess chunk, BlockPos.MutableBlockPos pos, int type, IslandLayout l, int x, int z,
            int top, int minY) {
        int layers = topLayers(type);
        for (int depth = 0; depth < layers && top - depth >= minY; depth++) {
            pos.set(x, top - depth, z);
            if (!isGround(chunk.getBlockState(pos))) {
                // Fluid on top leaves the column alone.
                if (depth == 0) {
                    return;
                }
                continue;
            }
            BlockState paint = blockFor(type, l, x, top - depth, z, depth, -1);
            if (paint != null) {
                chunk.setBlockState(pos, paint, false);
            }
        }
        BlockState cover = coverFor(type, l, x, z);
        if (cover != null && top + 1 < chunk.getMaxBuildHeight() && chunk.getBlockState(pos.set(x, top + 1, z)).isAir()) {
            BlockState ground = chunk.getBlockState(pos.set(x, top, z));
            if (ground.is(Blocks.SMOOTH_BASALT) || ground.is(Blocks.TUFF)) {
                chunk.setBlockState(pos.set(x, top + 1, z), cover, false);
            }
        }
    }

    /**
     * A geode column's chamber lining, from under the chamber floor up to the top layers: every ground block gets the
     * shell's block for its position. Columns away from the chamber return after one check.
     */
    private static void paintChamber(ChunkAccess chunk, BlockPos.MutableBlockPos pos, IslandLayout l, int x, int z,
            int top, int minY) {
        GeodeIsland.Column column = GeodeIsland.column(l, x, z);
        if (column == null || !column.lined()) {
            return;
        }
        int highest = Math.min(top - GeodeIsland.TOP_LAYERS, column.topY());
        for (int y = Math.max(minY, column.liningBottomY()); y <= highest; y++) {
            pos.set(x, y, z);
            if (!isGround(chunk.getBlockState(pos))) {
                continue;
            }
            BlockState paint = column.blockAt(x, y, z);
            if (paint != null) {
                chunk.setBlockState(pos, paint, false);
            }
        }
    }

    /**
     * A shattered column's crack wall, through the whole height of its piece: stone gets the wall's block for its
     * position. Columns away from the cracks return after one check.
     */
    private static void paintCrackWall(ChunkAccess chunk, BlockPos.MutableBlockPos pos, IslandLayout l, int x, int z,
            int top, int minY) {
        ShatteredIsland.Column column = ShatteredIsland.wallColumn(l, x, z);
        if (column == null) {
            return;
        }
        int highest = Math.min(top, column.highestRock());
        for (int y = Math.max(minY, column.lowestRock()); y <= highest; y++) {
            pos.set(x, y, z);
            if (!chunk.getBlockState(pos).is(BlockTags.BASE_STONE_OVERWORLD)) {
                continue;
            }
            BlockState paint = blockFor(IslandType.SHATTERED, l, x, y, z, -1, -1);
            if (paint != null) {
                chunk.setBlockState(pos, paint, false);
            }
        }
    }

    /**
     * A capsized column's cliff, from under its top layers down through its rock: every ground block gets the cliff's
     * band or seam block for its position. Columns away from the high rim return after one check.
     */
    private static void paintCliff(ChunkAccess chunk, BlockPos.MutableBlockPos pos, IslandLayout l, int x, int z,
            int top, int minY) {
        CapsizedIsland.Column column = CapsizedIsland.cliffColumn(l, x, z);
        if (column == null) {
            return;
        }
        int lowest = Math.max(minY, column.bottomY());
        for (int y = Math.min(top - CapsizedIsland.KEPT_TOP_LAYERS, column.topY()); y >= lowest; y--) {
            pos.set(x, y, z);
            if (isGround(chunk.getBlockState(pos))) {
                chunk.setBlockState(pos, column.blockAt(x, y, z), false);
            }
        }
    }

    /**
     * A honeycomb column's tunnel lining and mouth patches, over every height a tunnel, the chamber or a patch reaches
     * in it (tunnels at several heights, so not from the top or the bottom down): every ground block gets its block for
     * its position. Columns away from them return after one check.
     */
    private static void paintTubes(ChunkAccess chunk, BlockPos.MutableBlockPos pos, IslandLayout l, int x, int z,
            int minY) {
        HoneycombIsland.Column column = HoneycombIsland.tubeColumn(l, x, z);
        if (column == null) {
            return;
        }
        int highest = Math.min(chunk.getMaxBuildHeight() - 1, column.topY());
        for (int y = Math.max(minY, column.bottomY()); y <= highest; y++) {
            pos.set(x, y, z);
            if (!isGround(chunk.getBlockState(pos))) {
                continue;
            }
            BlockState paint = column.blockAt(x, y, z);
            if (paint != null) {
                chunk.setBlockState(pos, paint, false);
            }
        }
    }

    /**
     * A fossil column's skull lining, floor gravel, bones in the rock and the calcite and dripstone round them, over
     * every height the skull or a bone reaches in it: every ground block gets its block for its position. Columns away
     * from them return after one check.
     */
    private static void paintFossil(ChunkAccess chunk, BlockPos.MutableBlockPos pos, IslandLayout l, int x, int z,
            int minY) {
        FossilIsland.Column column = FossilIsland.fossilColumn(l, x, z);
        if (column == null) {
            return;
        }
        int highest = Math.min(chunk.getMaxBuildHeight() - 1, column.topY());
        for (int y = Math.max(minY, column.bottomY()); y <= highest; y++) {
            pos.set(x, y, z);
            if (!isGround(chunk.getBlockState(pos))) {
                continue;
            }
            BlockState paint = column.blockAt(x, y, z);
            if (paint != null) {
                chunk.setBlockState(pos, paint, false);
            }
        }
    }

    /**
     * A cascade column's cave: a clay floor and moss on the walls and roof, over the heights the cave reaches. Columns
     * away from it return after one check.
     */
    private static void paintCave(ChunkAccess chunk, BlockPos.MutableBlockPos pos, IslandLayout l, int x, int z,
            int minY) {
        CascadeIsland.Column column = CascadeIsland.caveColumn(l, x, z);
        if (column == null) {
            return;
        }
        int highest = Math.min(chunk.getMaxBuildHeight() - 1, column.topY());
        for (int y = Math.max(minY, column.bottomY()); y <= highest; y++) {
            pos.set(x, y, z);
            if (!isGround(chunk.getBlockState(pos))) {
                continue;
            }
            BlockState paint = column.blockAt(x, y, z);
            if (paint != null) {
                chunk.setBlockState(pos, paint, false);
            }
        }
    }

    /**
     * A mesa column's bands, on the cap, the outer rock of its wall and the canyon's and the bay's walls, from over the
     * ledge or the floor beside it up to under the top layers: every ground block gets the band for its height. Columns
     * away from the walls return after one check.
     */
    private static void paintMesaWall(ChunkAccess chunk, BlockPos.MutableBlockPos pos, IslandLayout l, int x, int z,
            int top, int minY) {
        MesaIsland.Column column = MesaIsland.wallColumn(l, x, z);
        if (column == null) {
            return;
        }
        int highest = column.highestPainted(top);
        for (int y = Math.max(minY, column.bottomY()); y <= highest; y++) {
            pos.set(x, y, z);
            if (isGround(chunk.getBlockState(pos))) {
                chunk.setBlockState(pos, column.blockAt(x, y, z), false);
            }
        }
    }

    /**
     * A toadstool column's mushroom blocks, a walk of its own since the cap has open air under it: the lowest two blocks
     * of the run under the top (the cap's underside, or the stalk's foot), the whole cap on the lip's outer columns up to
     * under the top layers, and the stalk and the bulb on the skin columns. Each ground block gets the column's block
     * for its position.
     */
    private static void paintToadstool(ChunkAccess chunk, BlockPos.MutableBlockPos pos, IslandLayout l, int x, int z,
            int top, int minY) {
        ToadstoolIsland.Column column = ToadstoolIsland.capColumn(l, x, z);
        if (column == null) {
            return;
        }
        int highest = top - ToadstoolIsland.KEPT_TOP_LAYERS;
        int y = top;
        while (y >= minY && isGround(chunk.getBlockState(pos.set(x, y, z)))) {
            y--;
        }
        int bottom = y + 1;
        int upTo = column.lipFace() ? highest : Math.min(highest, bottom + 1);
        for (y = Math.max(minY, bottom); y <= upTo; y++) {
            paintGround(chunk, pos, column, x, y, z);
        }
        if (column.skin()) {
            for (y = Math.max(minY, column.skinBottomY()); y <= Math.min(highest, column.skinTopY()); y++) {
                paintGround(chunk, pos, column, x, y, z);
            }
        }
    }

    /**
     * A stormcap column's scorch, from the top block down its layers (deeper on the horn, so its steep faces stay
     * dark): every ground block gets the scorch's block for its position, gravel only over ground, which the paint
     * makes solid too. Fluid on top leaves the column alone. Columns off the scorch return after one check.
     */
    private static void paintScorch(ChunkAccess chunk, BlockPos.MutableBlockPos pos, IslandLayout l, int x, int z, int top,
            int minY) {
        StormcapIsland.Column column = StormcapIsland.scorchColumn(l, x, z);
        if (column == null) {
            return;
        }
        int layers = column.layers();
        for (int depth = 0; depth < layers && top - depth >= minY; depth++) {
            if (!isGround(chunk.getBlockState(pos.set(x, top - depth, z)))) {
                if (depth == 0) {
                    return;
                }
                continue;
            }
            boolean groundUnder = top - depth - 1 >= minY && isGround(chunk.getBlockState(pos.set(x, top - depth - 1, z)));
            BlockState paint = column.onGround(x, top - depth, z, depth, groundUnder);
            if (paint != null) {
                chunk.setBlockState(pos.set(x, top - depth, z), paint, false);
            }
        }
    }

    /**
     * A cenote column's pit: the floor's moss, the pool's clay bed and the wall's moss in patches, a walk down the heights
     * the pit reaches (the pool's columns have water on top, the overhang's columns air under rock), each ground block
     * told how deep it lies under the top of its run of ground. Columns away from the pit return after one check.
     */
    private static void paintPit(ChunkAccess chunk, BlockPos.MutableBlockPos pos, IslandLayout l, int x, int z, int minY) {
        CenoteIsland.Column column = CenoteIsland.pitColumn(l, x, z);
        if (column == null) {
            return;
        }
        int depth = -1;
        int lowest = Math.max(minY, column.bottomY());
        for (int y = Math.min(chunk.getMaxBuildHeight() - 1, column.topY()); y >= lowest; y--) {
            pos.set(x, y, z);
            if (!isGround(chunk.getBlockState(pos))) {
                depth = -1;
                continue;
            }
            depth++;
            BlockState paint = column.blockAt(x, y, z, depth);
            if (paint != null) {
                chunk.setBlockState(pos, paint, false);
            }
        }
    }

    /**
     * A paddy column's terrace: the bed under its water, or grass over dirt on a dyke or dry ground, over the few
     * heights the column's band fixes; only ground is painted, so the water stays. Columns off the terraces return
     * after one check.
     */
    private static void paintTerrace(ChunkAccess chunk, BlockPos.MutableBlockPos pos, IslandLayout l, int x, int z,
            int minY) {
        PaddyIsland.Column column = PaddyIsland.paintColumn(l, x, z);
        if (column == null) {
            return;
        }
        int highest = Math.min(chunk.getMaxBuildHeight() - 1, column.topY());
        for (int y = Math.max(minY, column.bottomY()); y <= highest; y++) {
            pos.set(x, y, z);
            if (!isGround(chunk.getBlockState(pos))) {
                continue;
            }
            BlockState paint = column.blockAt(x, y, z);
            if (paint != null) {
                chunk.setBlockState(pos, paint, false);
            }
        }
    }

    /**
     * An atoll's lagoon or bank column: sand on the lagoon's bed, two deep, and on a bank's top two blocks, over the
     * heights the column fixes; only ground is painted, so the water stays, and every one stands on its column's floor
     * patch. Columns off the lagoon and its banks return after one check.
     */
    private static void paintLagoon(ChunkAccess chunk, BlockPos.MutableBlockPos pos, IslandLayout l, int x, int z,
            int minY) {
        AtollIsland.Column column = AtollIsland.paintColumn(l, x, z);
        if (column == null) {
            return;
        }
        int highest = Math.min(chunk.getMaxBuildHeight() - 1, column.topY());
        for (int y = Math.max(minY, column.bottomY()); y <= highest; y++) {
            pos.set(x, y, z);
            if (!isGround(chunk.getBlockState(pos))) {
                continue;
            }
            BlockState paint = column.blockAt(x, y, z);
            if (paint != null) {
                chunk.setBlockState(pos, paint, false);
            }
        }
    }

    private static void paintGround(ChunkAccess chunk, BlockPos.MutableBlockPos pos, ToadstoolIsland.Column column, int x,
            int y, int z) {
        pos.set(x, y, z);
        if (isGround(chunk.getBlockState(pos))) {
            chunk.setBlockState(pos, column.blockAt(x, y, z), false);
        }
    }

    /**
     * The terrain draws a mesa cap's outside corner up to this many columns past the last body column, between the
     * cap's density corners and the void's.
     */
    private static final int FRINGE = 2;

    /**
     * A column no island owns, beside a mesa's body: where the terrain draws the cap's edge a block past the outline,
     * the cap's band for each ground block, as on the cap's own outer columns. Columns with no rock return after a
     * heightmap read; the rest look at the columns within FRINGE blocks, and paint only when every owned one is the
     * same mesa's main body, so rock another island, a satellite, an islet or a bridge draws there is left alone.
     */
    private static void paintMesaFringe(ChunkAccess chunk, BlockPos.MutableBlockPos pos, int x, int z, int minY) {
        int top = chunk.getHeight(Heightmap.Types.WORLD_SURFACE_WG, x, z);
        if (top < minY) {
            return;
        }
        MesaIsland.Column column = mesaFringe(x, z);
        if (column == null) {
            return;
        }
        int highest = column.highestPainted(top);
        for (int y = Math.max(minY, column.bottomY()); y <= highest; y++) {
            pos.set(x, y, z);
            if (isGround(chunk.getBlockState(pos))) {
                chunk.setBlockState(pos, column.blockAt(x, y, z), false);
            }
        }
    }

    /**
     * The mesa fringe column at (x, z), a column no island owns, or null: some column within FRINGE blocks is a mesa's
     * main body and every owned one is that mesa's main body (not its satellite or islet, a bridge or another island).
     */
    static MesaIsland.Column mesaFringe(int x, int z) {
        IslandLayout mesa = null;
        for (int dx = -FRINGE; dx <= FRINGE; dx++) {
            for (int dz = -FRINGE; dz <= FRINGE; dz++) {
                if (dx == 0 && dz == 0) {
                    continue;
                }
                IslandLayout n = com.skylore.islands.worldgen.IslandLayout.layoutContaining(x + dx, z + dz);
                if (n == null) {
                    continue;
                }
                if (IslandType.of(n) != IslandType.MESA || OutlineGrid.normAt(n, x + dx, z + dz) >= 1.0
                        || mesa != null && (mesa.cellX != n.cellX || mesa.cellZ != n.cellZ)) {
                    return null;
                }
                mesa = n;
            }
        }
        return mesa == null ? null : MesaIsland.fringeColumn(mesa, x, z);
    }

    private static void paintUnderside(ChunkAccess chunk, BlockPos.MutableBlockPos pos, int type, IslandLayout l, int x, int z,
            int top, int minY) {
        // Most columns of a type have nothing under them, so ask before looking for the bottom.
        if (!hasUnderside(type, l, x, z)) {
            return;
        }
        int y = top;
        while (y >= minY && !chunk.getBlockState(pos.set(x, y, z)).isAir()) {
            y--;
        }
        int bottom = y + 1;
        // The underside never reaches the top layers, however thin the column.
        int highest = top - topLayers(type);
        for (int height = 0; height < UNDERSIDE && bottom + height <= highest; height++) {
            pos.set(x, bottom + height, z);
            if (!isGround(chunk.getBlockState(pos))) {
                continue;
            }
            BlockState paint = blockFor(type, l, x, bottom + height, z, -1, height);
            if (paint != null) {
                chunk.setBlockState(pos, paint, false);
            }
        }
    }

    /**
     * Paint runs at the end of buildSurface, when the chunk holds only noise terrain and what the surface rules laid on
     * it (no features, structures or carvers yet), so every solid block is ground: snow block, red sand, terracotta and
     * other mods' surface blocks as much as dirt and stone.
     */
    private static boolean isGround(BlockState state) {
        return !state.isAir() && state.getFluidState().isEmpty();
    }
}
