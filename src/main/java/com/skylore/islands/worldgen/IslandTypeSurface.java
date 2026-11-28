package com.skylore.islands.worldgen;

import com.skylore.islands.config.SkyloreConfig;
import com.skylore.islands.worldgen.density.CellularIslandDensityFunction;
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
        if (!mayHoldTypedColumn(chunk.getPos().x, chunk.getPos().z)) {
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
        int highest = Math.min(top - MesaIsland.KEPT_TOP_LAYERS, column.topY());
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
     * Where the typed islands near one cell can hold columns, kept per thread. A column belongs to an island when its
     * warped point lies on the island's body, a satellite or an islet, or on a land bridge from it, or when the column
     * itself lies on one of the island's waterfall ledges; a column's warped point lies within
     * {@link com.skylore.islands.worldgen.IslandLayout#WARP_SLACK} of the column on each axis.
     */
    private static final class NearCell {
        long key = Long.MIN_VALUE;
        /** Typed bodies, in warped coordinates. */
        Body[] bodies = new Body[0];
        int bodyCount;
        /** Typed satellites and islets as x, z, radius, in warped coordinates. */
        double[] discs = new double[0];
        int discCount;
        /** Typed waterfall ledges as x, z, radius, in block coordinates. */
        double[] ledges = new double[0];
        int ledgeCount;
        /** Land bridges with a typed end, as x, z of one end then the other, in warped coordinates. */
        double[] bridges = new double[0];
        int bridgeCount;
    }

    /**
     * A typed island's body: its centre, radius and, for each of {@link #SECTORS} headings round it, the most its
     * outline's shape factor reaches over that sector, so a chunk is tested against the outline's reach on its own
     * headings rather than the widest the shape could be on any.
     */
    private record Body(double x, double z, double radius, double[] reach) {
    }

    private static final int SECTORS = 256;
    private static final double SECTOR = Math.PI * 2.0 / SECTORS;
    /** Shape factor samples per sector, its two ends included. */
    private static final int SECTOR_SAMPLES = 5;
    /**
     * The steepest any archetype's shape factor turns, per radian of heading (archetype 0: 3 x 0.30 + 5 x 0.18 + 2 x
     * 0.10), so the factor between two samples is at most this times half their spacing over the larger.
     */
    private static final double SHAPE_SLOPE = 2.0;

    /**
     * Cells kept per thread: chunks along a cell's edge, generated in turn with their neighbours over it, would
     * otherwise walk the cells round each again and again.
     */
    private static final int KEPT_CELLS = 4;

    private static final ThreadLocal<NearCell[]> NEAR_CELLS = ThreadLocal.withInitial(() -> {
        NearCell[] cells = new NearCell[KEPT_CELLS];
        for (int i = 0; i < KEPT_CELLS; i++) {
            cells[i] = new NearCell();
        }
        return cells;
    });

    /**
     * False only when no column of chunk (chunkX, chunkZ) can belong to a typed island: none of the typed islands'
     * bodies, on the chunk's own headings, nor their satellites, islets, ledges or land bridges comes within the warp's
     * reach of the chunk. The typed islands near the chunk's cell are kept per thread, so a chunk away from all of
     * them pays a thread-local read and a compare, and one near them a few box tests more.
     */
    static boolean mayHoldTypedColumn(int chunkX, int chunkZ) {
        int cellSize = SkyloreConfig.cellSize();
        int minX = chunkX << 4;
        int minZ = chunkZ << 4;
        int cellX = Math.floorDiv(minX, cellSize);
        int cellZ = Math.floorDiv(minZ, cellSize);
        long key = CellularIslandDensityFunction.worldSeed() ^ CellularIslandDensityFunction.layoutSalt()
                ^ com.skylore.islands.worldgen.IslandLayout.packedXZ(cellX, cellZ)
                ^ SkyloreConfig.generation() * 0x9E3779B97F4A7C15L;
        NearCell[] cells = NEAR_CELLS.get();
        NearCell near = cells[0];
        if (near.key != key) {
            // Most recent first: a cell found further down moves to the front, a new one takes the last slot's place.
            int at = 1;
            while (at < KEPT_CELLS && cells[at].key != key) {
                at++;
            }
            if (at == KEPT_CELLS) {
                at = KEPT_CELLS - 1;
                near = cells[at];
                near.key = Long.MIN_VALUE;
                fillNearCell(near, cellX, cellZ, cellSize);
                near.key = key;
            } else {
                near = cells[at];
            }
            System.arraycopy(cells, 0, cells, 1, at);
            cells[0] = near;
        }
        if (near.bodyCount == 0 && near.discCount == 0 && near.ledgeCount == 0 && near.bridgeCount == 0) {
            return false;
        }
        if (discReaches(near.ledges, near.ledgeCount, minX, minZ, minX + 15, minZ + 15)) {
            return true;
        }
        // First against the warp's whole reach, then against the warp worked out at the middle of the chunk, then of
        // its quarters and theirs: the warp moves by at most WARP_SLOPE a block from where it was worked out.
        double pad = com.skylore.islands.worldgen.IslandLayout.WARP_SLACK;
        return warpedPartsMeet(near, minX - pad, minZ - pad, minX + 15 + pad, minZ + 15 + pad)
                && squareMeets(near, minX, minZ, 16);
    }

    /** Smallest square of columns {@link #squareMeets} works the warp out for. */
    private static final int LEAST_SQUARE = 4;

    /**
     * True when a typed part may hold a column of the {@code size}-wide square of columns at (minX, minZ): tested with
     * the warp at the square's middle column, then, while that leaves it open and the square is wider than
     * {@link #LEAST_SQUARE}, quarter by quarter.
     */
    private static boolean squareMeets(NearCell near, int minX, int minZ, int size) {
        int half = size / 2;
        double spread = WARP_SLOPE * Math.sqrt(2.0 * half * half);
        double offX = com.skylore.islands.worldgen.IslandLayout.warpOffsetX(minX + half, minZ + half);
        double offZ = com.skylore.islands.worldgen.IslandLayout.warpOffsetZ(minX + half, minZ + half);
        if (!warpedPartsMeet(near, minX + offX - spread, minZ + offZ - spread, minX + size - 1 + offX + spread,
                minZ + size - 1 + offZ + spread)) {
            return false;
        }
        if (size <= LEAST_SQUARE) {
            return true;
        }
        return squareMeets(near, minX, minZ, half) || squareMeets(near, minX + half, minZ, half)
                || squareMeets(near, minX, minZ + half, half) || squareMeets(near, minX + half, minZ + half, half);
    }

    /**
     * Most the block warp's offset on either axis changes per block of distance: its broad part's amplitude times its
     * frequency plus its fine part's, times {@link #NOISE_SLOPE}.
     */
    static final double WARP_SLOPE = (com.skylore.islands.worldgen.IslandLayout.BROAD_WARP * 0.008
            + com.skylore.islands.worldgen.IslandLayout.FINE_WARP * 0.03) * IslandTypeSurface.NOISE_SLOPE;
    /**
     * Most the warp's noise changes per unit of its input, in any direction: 2.75 over every gradient choice at the
     * four corners of a lattice square, sampled every 1/400 across it, with room for what falls between samples.
     */
    static final double NOISE_SLOPE = 2.8;

    /** True when a typed body, satellite, islet or land bridge in warped coordinates meets the box. */
    private static boolean warpedPartsMeet(NearCell near, double loX, double loZ, double hiX, double hiZ) {
        for (int i = 0; i < near.bodyCount; i++) {
            if (bodyReaches(near.bodies[i], loX, loZ, hiX, hiZ)) {
                return true;
            }
        }
        if (discReaches(near.discs, near.discCount, loX, loZ, hiX, hiZ)) {
            return true;
        }
        double half = com.skylore.islands.worldgen.IslandLayout.LAND_BRIDGE_HALF_WIDTH;
        double[] b = near.bridges;
        for (int o = 0; o < near.bridgeCount * 4; o += 4) {
            if (segmentHitsBox(b[o], b[o + 1], b[o + 2], b[o + 3], loX - half, loZ - half, hiX + half, hiZ + half)) {
                return true;
            }
        }
        return false;
    }

    /** True when any of the {@code count} discs (x, z, radius) meets box [minX, maxX] x [minZ, maxZ]. */
    private static boolean discReaches(double[] d, int count, double minX, double minZ, double maxX, double maxZ) {
        for (int o = 0; o < count * 3; o += 3) {
            double dx = d[o] - Math.max(minX, Math.min(d[o], maxX));
            double dz = d[o + 1] - Math.max(minZ, Math.min(d[o + 1], maxZ));
            if (dx * dx + dz * dz < d[o + 2] * d[o + 2]) {
                return true;
            }
        }
        return false;
    }

    /**
     * True when the body's outline may take in a point of box [minX, maxX] x [minZ, maxZ]: the box's nearest point
     * lies within the radius times the most the shape factor reaches over the headings the box spans.
     */
    private static boolean bodyReaches(Body body, double minX, double minZ, double maxX, double maxZ) {
        double nx = Math.max(minX, Math.min(body.x(), maxX)) - body.x();
        double nz = Math.max(minZ, Math.min(body.z(), maxZ)) - body.z();
        double nearSq = nx * nx + nz * nz;
        double widest = body.radius() * com.skylore.islands.worldgen.IslandLayout.MAX_SHAPE_SCALE;
        if (nearSq >= widest * widest) {
            return false;
        }
        if (nearSq == 0.0) {
            return true;
        }
        // The box does not hold the centre, so it spans less than half a turn of headings round it.
        double mid = Math.atan2((minZ + maxZ) * 0.5 - body.z(), (minX + maxX) * 0.5 - body.x());
        double lo = 0.0;
        double hi = 0.0;
        for (int corner = 0; corner < 4; corner++) {
            double cx = (corner & 1) == 0 ? minX : maxX;
            double cz = (corner & 2) == 0 ? minZ : maxZ;
            double off = Math.atan2(cz - body.z(), cx - body.x()) - mid;
            off -= Math.PI * 2.0 * Math.floor((off + Math.PI) / (Math.PI * 2.0));
            lo = Math.min(lo, off);
            hi = Math.max(hi, off);
        }
        int from = (int) Math.floor((mid + lo) / SECTOR);
        int to = (int) Math.floor((mid + hi) / SECTOR);
        double reach = 0.0;
        for (int k = from; k <= to; k++) {
            reach = Math.max(reach, body.reach()[Math.floorMod(k, SECTORS)]);
        }
        double r = body.radius() * reach;
        return nearSq < r * r;
    }

    /** True when segment (ax, az)-(bx, bz) meets the box, by clipping it to each axis's slab in turn. */
    private static boolean segmentHitsBox(double ax, double az, double bx, double bz, double minX, double minZ,
            double maxX, double maxZ) {
        double[] start = {ax, az};
        double[] delta = {bx - ax, bz - az};
        double[] lo = {minX, minZ};
        double[] hi = {maxX, maxZ};
        double from = 0.0;
        double to = 1.0;
        for (int axis = 0; axis < 2; axis++) {
            if (delta[axis] == 0.0) {
                if (start[axis] < lo[axis] || start[axis] > hi[axis]) {
                    return false;
                }
                continue;
            }
            double t1 = (lo[axis] - start[axis]) / delta[axis];
            double t2 = (hi[axis] - start[axis]) / delta[axis];
            from = Math.max(from, Math.min(t1, t2));
            to = Math.min(to, Math.max(t1, t2));
            if (from > to) {
                return false;
            }
        }
        return true;
    }

    /**
     * Keeps the bodies, satellites, islets and ledges of every typed island, and every land bridge with a typed end,
     * that reach cell (cellX, cellZ) or the warp's reach round it. Walks the cells within an island's greatest reach,
     * as the chunk tests do, and for land bridges the cells a bridge's far island can stand in past them.
     */
    private static void fillNearCell(NearCell near, int cellX, int cellZ, int cellSize) {
        int minAlt = SkyloreConfig.minIslandAltitude();
        int maxAlt = SkyloreConfig.maxIslandAltitude();
        int minRad = SkyloreConfig.minIslandRadius();
        int maxRad = SkyloreConfig.maxIslandRadius();
        double pad = com.skylore.islands.worldgen.IslandLayout.WARP_SLACK + 16.0;
        double minX = (double) cellX * cellSize - pad;
        double minZ = (double) cellZ * cellSize - pad;
        double maxX = (double) cellX * cellSize + cellSize + pad;
        double maxZ = (double) cellZ * cellSize + cellSize + pad;
        double half = com.skylore.islands.worldgen.IslandLayout.LAND_BRIDGE_HALF_WIDTH;
        near.bodyCount = 0;
        near.discCount = 0;
        near.ledgeCount = 0;
        near.bridgeCount = 0;
        int reach = com.skylore.islands.worldgen.IslandLayout.maxHorizontalReach(maxRad)
                + (int) Math.ceil(IslandFeatures.LEDGE_WARPED_REACH);
        int fromX = Math.floorDiv((int) minX - reach, cellSize) - 1;
        int toX = Math.floorDiv((int) maxX + reach, cellSize) + 1;
        int fromZ = Math.floorDiv((int) minZ - reach, cellSize) - 1;
        int toZ = Math.floorDiv((int) maxZ + reach, cellSize) + 1;
        // A land bridge's two islands can stand this many cells apart; one of them stands within the walk whenever the
        // bridge reaches the box, so the typed ends are looked for this much further out.
        int apart = (int) Math.ceil((2.0 * maxRad * com.skylore.islands.worldgen.IslandLayout.MEGA_RADIUS_SCALE
                + com.skylore.islands.worldgen.IslandLayout.LAND_BRIDGE_GAP_SLACK) / cellSize) + 1;
        for (int cx = fromX - apart; cx <= toX + apart; cx++) {
            for (int cz = fromZ - apart; cz <= toZ + apart; cz++) {
                IslandLayout l = com.skylore.islands.worldgen.IslandLayout.layoutForCell(cx, cz, cellSize, minAlt, maxAlt,
                        minRad, maxRad);
                if (l == null || IslandType.of(l) == IslandType.NONE) {
                    continue;
                }
                if (cx >= fromX && cx <= toX && cz >= fromZ && cz <= toZ) {
                    keepTyped(near, l, minX, minZ, maxX, maxZ);
                }
                for (int ox = -apart; ox <= apart; ox++) {
                    for (int oz = -apart; oz <= apart; oz++) {
                        if (ox == 0 && oz == 0) {
                            continue;
                        }
                        IslandLayout b = com.skylore.islands.worldgen.IslandLayout.layoutForCell(cx + ox, cz + oz,
                                cellSize, minAlt, maxAlt, minRad, maxRad);
                        if (b == null || !com.skylore.islands.worldgen.IslandLayout.isLandBridge(l, b)
                                || !segmentHitsBox(l.centerX, l.centerZ, b.centerX, b.centerZ, minX - half,
                                        minZ - half, maxX + half, maxZ + half)) {
                            continue;
                        }
                        if (near.bridges.length < (near.bridgeCount + 1) * 4) {
                            near.bridges = java.util.Arrays.copyOf(near.bridges, near.bridges.length * 2 + 16);
                        }
                        int o = near.bridgeCount++ * 4;
                        near.bridges[o] = l.centerX;
                        near.bridges[o + 1] = l.centerZ;
                        near.bridges[o + 2] = b.centerX;
                        near.bridges[o + 3] = b.centerZ;
                    }
                }
            }
        }
    }

    /** Keeps typed island {@code l}'s body, satellites, islets and ledges that reach the box. */
    private static void keepTyped(NearCell near, IslandLayout l, double minX, double minZ, double maxX, double maxZ) {
        double widest = l.baseRadius * com.skylore.islands.worldgen.IslandLayout.MAX_SHAPE_SCALE;
        if (discMeets(l.centerX, l.centerZ, widest, minX, minZ, maxX, maxZ)) {
            double phase1 = ((l.cellHash >> 16) & 0xFF) * 0.025;
            double phase2 = ((l.cellHash >> 24) & 0xFF) * 0.025;
            double spacing = SECTOR / (SECTOR_SAMPLES - 1);
            double[] reach = new double[SECTORS];
            for (int k = 0; k < SECTORS; k++) {
                double most = 0.0;
                for (int i = 0; i < SECTOR_SAMPLES; i++) {
                    most = Math.max(most, IslandVolume.getShapeMod(l.archetype, k * SECTOR + i * spacing, phase1, phase2));
                }
                reach[k] = most + SHAPE_SLOPE * spacing * 0.5;
            }
            if (near.bodies.length == near.bodyCount) {
                near.bodies = java.util.Arrays.copyOf(near.bodies, near.bodies.length * 2 + 4);
            }
            near.bodies[near.bodyCount++] = new Body(l.centerX, l.centerZ, l.baseRadius, reach);
        }
        if (com.skylore.islands.worldgen.IslandLayout.hasSatellites(l)) {
            double[] sats = l.satellites;
            for (int o = 0; o < sats.length; o += com.skylore.islands.worldgen.IslandLayout.SATELLITE_STRIDE) {
                keepDisc(near, false, sats[o], sats[o + 1], sats[o + 2], minX, minZ, maxX, maxZ);
            }
        }
        double[] islets = l.islets;
        for (int o = 0; o < islets.length; o += com.skylore.islands.worldgen.IslandLayout.ISLET_STRIDE) {
            keepDisc(near, false, islets[o], islets[o + 1], islets[o + 2], minX, minZ, maxX, maxZ);
        }
        // A ledge column's warped point lies within the ledge reach of the widest shape, so the column within the warp
        // past that; the ledges are only built for an island that close.
        double ledgeReach = widest + IslandFeatures.LEDGE_WARPED_REACH
                + 2.0 * com.skylore.islands.worldgen.IslandLayout.WARP_SLACK;
        if (l.baseRadius >= 75 && discMeets(l.centerX, l.centerZ, ledgeReach, minX, minZ, maxX, maxZ)
                && IslandFeatures.eligible(IslandFeatures.Type.WATERFALL, l)) {
            double[] g = IslandFeatures.ledgesOf(l);
            for (int o = 0; o < g.length; o += IslandFeatures.LEDGE_STRIDE) {
                keepDisc(near, true, g[o + IslandFeatures.LG_X], g[o + IslandFeatures.LG_Z],
                        g[o + IslandFeatures.LG_R] + IslandFeatures.LEDGE_ISLAND_GROW, minX, minZ, maxX, maxZ);
            }
        }
    }

    /** Keeps disc (x, z, r) among the ledges or the other discs when it meets the box. */
    private static void keepDisc(NearCell near, boolean ledge, double x, double z, double r, double minX, double minZ,
            double maxX, double maxZ) {
        if (!discMeets(x, z, r, minX, minZ, maxX, maxZ)) {
            return;
        }
        double[] d = ledge ? near.ledges : near.discs;
        int n = ledge ? near.ledgeCount : near.discCount;
        if (d.length < (n + 1) * 3) {
            d = java.util.Arrays.copyOf(d, d.length * 2 + 12);
        }
        d[n * 3] = x;
        d[n * 3 + 1] = z;
        d[n * 3 + 2] = r;
        if (ledge) {
            near.ledges = d;
            near.ledgeCount = n + 1;
        } else {
            near.discs = d;
            near.discCount = n + 1;
        }
    }

    private static boolean discMeets(double x, double z, double r, double minX, double minZ, double maxX, double maxZ) {
        double dx = x - Math.max(minX, Math.min(x, maxX));
        double dz = z - Math.max(minZ, Math.min(z, maxZ));
        return dx * dx + dz * dz < r * r;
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
