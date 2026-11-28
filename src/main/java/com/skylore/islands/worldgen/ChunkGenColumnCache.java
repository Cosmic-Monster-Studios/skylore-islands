package com.skylore.islands.worldgen;

import com.skylore.islands.config.SkyloreConfig;
import com.skylore.islands.worldgen.density.CellularIslandDensityFunction;

/**
 * During noise fill, the same 16x16 columns are sampled thousands of times per chunk.
 * Precompute layout, water, and interior flags once per chunk on first touch.
 */
public final class ChunkGenColumnCache {
    private static final int PAD = 18;
    private static final ThreadLocal<State> STATE = ThreadLocal.withInitial(State::new);

    private ChunkGenColumnCache() {}

    public static void ensureFor(int blockX, int blockZ) {
        int chunkX = blockX >> 4;
        int chunkZ = blockZ >> 4;
        State state = STATE.get();
        if (state.prepared && state.chunkX == chunkX && state.chunkZ == chunkZ
                && state.layoutSalt == CellularIslandDensityFunction.layoutSalt()
                && state.worldSeed == CellularIslandDensityFunction.worldSeed()
                && state.generation == SkyloreConfig.generation()) {
            return;
        }
        prepare(chunkX, chunkZ);
    }

    public static boolean isActiveFor(int blockX, int blockZ) {
        State state = STATE.get();
        return state.active && state.prepared
                && state.layoutSalt == CellularIslandDensityFunction.layoutSalt()
                && state.worldSeed == CellularIslandDensityFunction.worldSeed()
                && state.generation == SkyloreConfig.generation()
                && state.chunkX == (blockX >> 4) && state.chunkZ == (blockZ >> 4);
    }

    public static CellularIslandDensityFunction.IslandLayout layoutAt(int blockX, int blockZ) {
        return STATE.get().layouts[index(blockX, blockZ)];
    }

    public static CellularIslandDensityFunction.WaterColumn waterAt(int blockX, int blockZ) {
        return STATE.get().water[index(blockX, blockZ)];
    }

    public static boolean waterInteriorAt(int blockX, int blockZ) {
        return STATE.get().waterInterior[index(blockX, blockZ)];
    }

    /** {@link #basinFill} results. */
    public static final int FILL_NONE = 0;
    public static final int FILL_FLOOR = 1;
    public static final int FILL_FLUID = 2;
    /** Falling basin fluid: under a river's spill cell, down to the lower water. */
    public static final int FILL_FALL = 3;
    /** Flowing basin fluid (amount 7, not falling): a river's spill cell, just past a sill at the upper level. */
    public static final int FILL_SPILL = 4;
    /** Air whatever the terrain says: over a rim waterfall's lip and catch pool, up to the column's airTopY. */
    public static final int FILL_AIR = 5;
    /**
     * What noise fill should put at a block: nothing, a basin floor patch, basin fluid, a river spill's flowing or
     * falling fluid, or a waterfall's cleared air. One cache lookup per block, and an early out for chunks with no
     * interior water.
     */
    public static int basinFill(int x, int y, int z) {
        return fill(x, y, z, false);
    }

    /** {@link #noiseFill}: a floor cell of a rocky patch (a waterfall's cliff face, see {@link #rockyFloor}). */
    public static final int FILL_FLOOR_ROCKY = 6;
    /** {@link #noiseFill}: a floor cell of a volcano's crater or its bank. */
    public static final int FILL_FLOOR_VOLCANO = 7;
    /** {@link #noiseFill}: basin fluid in a volcano's crater, which is lava. */
    public static final int FILL_LAVA = 8;

    /**
     * {@link #basinFill} for noise fill, which also needs to know the floor's rock and the fluid: FILL_FLOOR splits into
     * {@link #FILL_FLOOR_ROCKY} and {@link #FILL_FLOOR_VOLCANO}, and FILL_FLUID in a crater's column becomes
     * {@link #FILL_LAVA}. Both follow the water column (its lava flag), not the island the column lies on, so a crater
     * another island's body reaches into still holds lava. Answers from the same cache read, so a basin block costs one
     * thread-local lookup like any other.
     */
    public static int noiseFill(int x, int y, int z) {
        return fill(x, y, z, true);
    }

    private static int fill(int x, int y, int z, boolean detail) {
        State state = STATE.get();
        if (!state.prepared || state.chunkX != (x >> 4) || state.chunkZ != (z >> 4)
                || state.layoutSalt != CellularIslandDensityFunction.layoutSalt()
                || state.worldSeed != CellularIslandDensityFunction.worldSeed()
                || state.generation != SkyloreConfig.generation()) {
            return slowFill(x, y, z, detail);
        }
        if (!state.active) {
            return slowFill(x, y, z, detail);
        }
        if (!state.anyWaterInterior) {
            return FILL_NONE;
        }
        int idx = index(x, z);
        if (!state.waterInterior[idx]) {
            return FILL_NONE;
        }
        CellularIslandDensityFunction.WaterColumn water = state.water[idx];
        if (water == null) {
            return FILL_NONE;
        }
        if (y <= water.seabedY && y > water.floorBottomY) {
            if (!detail) {
                return FILL_FLOOR;
            }
            if (water.rock && y < water.seabedY - 1) {
                return FILL_FLOOR_ROCKY;
            }
            return water.lava ? FILL_FLOOR_VOLCANO : FILL_FLOOR;
        }
        if (!CellularIslandDensityFunction.couldHaveWaterAtY(y) || state.layouts[idx] == null || y <= water.seabedY) {
            return FILL_NONE;
        }
        if (y <= water.waterLevel) {
            return detail && water.lava ? FILL_LAVA : FILL_FLUID;
        }
        // Over the water: only a river lip's spill (spillY is NO_SPILL everywhere else), then a waterfall's air
        // (airTopY is NO_SPILL everywhere else).
        if (y > water.spillY) {
            return y <= water.airTopY ? FILL_AIR : FILL_NONE;
        }
        return y == water.spillY ? FILL_SPILL : FILL_FALL;
    }

    /**
     * True when a {@link #FILL_FLOOR} block at (x, y, z) belongs to a rocky patch (a waterfall's cliff face): every
     * patch cell but the top two. Asked only for floor cells of the prepared chunk, after basinFill said so.
     */
    public static boolean rockyFloor(int x, int y, int z) {
        State state = STATE.get();
        if (!state.prepared || state.chunkX != (x >> 4) || state.chunkZ != (z >> 4)) {
            return false;
        }
        CellularIslandDensityFunction.WaterColumn water = state.water[index(x, z)];
        return water != null && water.rock && y < water.seabedY - 1;
    }

    /**
     * Highest Y in the prepared chunk that noise fill can make non-air: the solid top over the
     * interpolation corner columns, and the basin water levels. Integer.MAX_VALUE when unknown
     * (no trimming); Integer.MIN_VALUE when the whole chunk is air.
     */
    public static int solidTopY(int blockX, int blockZ, int cellWidth) {
        State state = STATE.get();
        if (!state.prepared || !state.active || state.chunkX != (blockX >> 4) || state.chunkZ != (blockZ >> 4)
                || state.layoutSalt != CellularIslandDensityFunction.layoutSalt()
                || state.worldSeed != CellularIslandDensityFunction.worldSeed()
                || state.generation != SkyloreConfig.generation()
                || cellWidth <= 0 || 16 % cellWidth != 0) {
            return Integer.MAX_VALUE;
        }
        int x0 = state.chunkX << 4;
        int z0 = state.chunkZ << 4;
        int top = Integer.MIN_VALUE;
        for (int dx = 0; dx <= 16; dx += cellWidth) {
            for (int dz = 0; dz <= 16; dz += cellWidth) {
                top = Math.max(top, IslandVolume.solidTopY(x0 + dx, z0 + dz));
            }
        }
        for (int i = 0; i < 256; i++) {
            CellularIslandDensityFunction.WaterColumn water = state.water[i];
            if (water != null) {
                top = Math.max(top, Math.max(Math.max(water.waterLevel, water.seabedY), water.spillY));
            }
        }
        return top;
    }

    /**
     * Columns outside the prepared chunk: basin fluid through the per-column lookups. Noise fill always prepares its
     * own chunk first, so floor patches and spills are never asked for here.
     */
    private static int slowFill(int x, int y, int z, boolean detail) {
        if (!CellularIslandDensityFunction.couldHaveWaterAtY(y)) {
            return FILL_NONE;
        }
        CellularIslandDensityFunction.WaterColumn column = IslandWater.interiorBasinColumnAt(x, y, z);
        if (column == null) {
            return FILL_NONE;
        }
        return detail && column.lava ? FILL_LAVA : FILL_FLUID;
    }

    private static void prepare(int chunkX, int chunkZ) {
        State state = STATE.get();
        // Unprepared until every array holds this chunk: the column lookups made while the chunk is judged and filled
        // must not read the last chunk's layouts as this one's.
        state.prepared = false;
        boolean active = CellularIslandDensityFunction.chunkMightContainIsland(chunkX, chunkZ);
        state.chunkX = chunkX;
        state.chunkZ = chunkZ;
        state.layoutSalt = CellularIslandDensityFunction.layoutSalt();
        state.worldSeed = CellularIslandDensityFunction.worldSeed();
        state.generation = SkyloreConfig.generation();
        state.anyWaterInterior = false;
        state.active = active;
        if (!state.active) {
            state.prepared = true;
            return;
        }

        int cellSize = SkyloreConfig.cellSize();
        int minAlt = SkyloreConfig.minIslandAltitude();
        int maxAlt = SkyloreConfig.maxIslandAltitude();
        int minRad = SkyloreConfig.minIslandRadius();
        int maxRad = SkyloreConfig.maxIslandRadius();

        int baseX = chunkX << 4;
        int baseZ = chunkZ << 4;

        // Water right after each column's layout so both reuse the same cached warp point.
        for (int dz = 0; dz < PAD; dz++) {
            for (int dx = 0; dx < PAD; dx++) {
                int x = baseX + dx - 1;
                int z = baseZ + dz - 1;
                CellularIslandDensityFunction.IslandLayout layout = CellularIslandDensityFunction.findLayoutContainingUncached(
                        x, z, cellSize, minAlt, maxAlt, minRad, maxRad);
                state.paddedLayouts[dx + dz * PAD] = layout;
                if (dx == 0 || dz == 0 || dx == PAD - 1 || dz == PAD - 1) {
                    continue;
                }
                int idx = (dx - 1) + (dz - 1) * 16;
                state.layouts[idx] = layout;
                state.water[idx] = layout == null
                        ? null
                        : CellularIslandDensityFunction.computeWaterColumnUncached(
                                x, z, cellSize, minAlt, maxAlt, minRad, maxRad);
            }
        }

        for (int dz = 0; dz < 16; dz++) {
            for (int dx = 0; dx < 16; dx++) {
                int idx = dx + dz * 16;
                CellularIslandDensityFunction.WaterColumn water = state.water[idx];
                if (water == null) {
                    state.waterInterior[idx] = false;
                    continue;
                }
                int padIdx = (dx + 1) + (dz + 1) * PAD;
                state.waterInterior[idx] = state.paddedLayouts[padIdx - 1] != null
                        && state.paddedLayouts[padIdx + 1] != null
                        && state.paddedLayouts[padIdx - PAD] != null
                        && state.paddedLayouts[padIdx + PAD] != null;
                state.anyWaterInterior |= state.waterInterior[idx];
            }
        }
        state.prepared = true;
    }

    private static int index(int blockX, int blockZ) {
        return (blockX & 15) + ((blockZ & 15) * 16);
    }

    private static final class State {
        boolean prepared;
        boolean active;
        boolean anyWaterInterior;
        int chunkX;
        int chunkZ;
        long layoutSalt;
        long worldSeed;
        int generation;
        final CellularIslandDensityFunction.IslandLayout[] layouts = new CellularIslandDensityFunction.IslandLayout[256];
        final CellularIslandDensityFunction.WaterColumn[] water = new CellularIslandDensityFunction.WaterColumn[256];
        final boolean[] waterInterior = new boolean[256];
        final CellularIslandDensityFunction.IslandLayout[] paddedLayouts = new CellularIslandDensityFunction.IslandLayout[PAD * PAD];
    }
}
