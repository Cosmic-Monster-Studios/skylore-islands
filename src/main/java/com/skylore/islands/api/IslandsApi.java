package com.skylore.islands.api;

import com.skylore.islands.config.SkyloreConfig;
import com.skylore.islands.worldgen.CrashIslandSavedData;
import com.skylore.islands.worldgen.IslandLayout;
import com.skylore.islands.worldgen.IslandLayoutBinder;
import com.skylore.islands.worldgen.density.CellularIslandDensityFunction;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.ServerLevelAccessor;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Stable surface for companion mods (Skylore Hearts). Every call is a fixed-cost
 * lookup: nothing here scans chunks or generates terrain.
 */
public final class IslandsApi {
    private static final List<AddedLand> ADDED = new CopyOnWriteArrayList<>();

    private IslandsApi() {}

    /** Land another mod has put into the sky. Asked for every fluid that ticks outside the islands, so it must be quick and must not load a chunk. */
    @FunctionalInterface
    public interface AddedLand {
        boolean isLand(Level level, int x, int z);
    }

    /** From now on fluids stay on that land as they do on an island's own. It doesn't change {@link #isIslandColumn}. */
    public static void addLand(AddedLand land) {
        ADDED.add(land);
    }

    /** Whether another mod has put land there. */
    public static boolean isAddedLand(LevelAccessor level, int x, int z) {
        if (ADDED.isEmpty()) {
            return false;
        }
        Level world = level instanceof Level own ? own : level instanceof ServerLevelAccessor region ? region.getLevel() : null;
        return world != null && ADDED.stream().anyMatch(land -> land.isLand(world, x, z));
    }

    /** The Overworld and the Nether are island dimensions. */
    public static boolean hasIslands(Level level) {
        return level.dimension() == Level.OVERWORLD || level.dimension() == Level.NETHER;
    }

    /**
     * Cell owning a position, using the worldgen domain warp so island rims map to their own island. A big island
     * reaches further than that, into the cells around its own: {@link #islandAt} answers whose land it is.
     */
    public static IslandCell cellAt(Level level, BlockPos pos) {
        int[] cell = IslandLayout.cellOfWarped(pos.getX(), pos.getZ(), SkyloreConfig.cellSize());
        return new IslandCell(cell[0], cell[1]);
    }

    public static boolean islandExists(Level level, IslandCell cell) {
        return layout(level, cell) != null;
    }

    /** The player's crash-island cell, once its crash site has been built. */
    public static Optional<IslandCell> homeCellOf(ServerPlayer player) {
        CrashIslandSavedData data = CrashIslandSavedData.get(player.server.overworld());
        int[] cell = data.assignedCell(player.getUUID());
        if (cell == null || !data.isBuilt(cell[0], cell[1])) {
            return Optional.empty();
        }
        return Optional.of(new IslandCell(cell[0], cell[1]));
    }

    /** Where the player stood after their crash landing (Overworld), if recorded. */
    public static Optional<BlockPos> crashSiteOf(ServerPlayer player) {
        CrashIslandSavedData data = CrashIslandSavedData.get(player.server.overworld());
        return homeCellOf(player).map(cell -> data.site(cell.x(), cell.z()));
    }

    /** Island centre column at its layout altitude. Rough: not a surface Y. */
    public static Optional<BlockPos> islandCenter(Level level, IslandCell cell) {
        CellularIslandDensityFunction.IslandLayout layout = layout(level, cell);
        return layout == null
                ? Optional.empty()
                : Optional.of(new BlockPos(layout.centerX, layout.altitude, layout.centerZ));
    }

    /**
     * True when the column at (x, z) is island land: the worldgen footprint, rims and islets.
     * One noise lookup; never loads a chunk. Blocks placed later don't change the answer.
     */
    public static boolean isIslandColumn(Level level, int x, int z) {
        if (!hasIslands(level)) {
            return false;
        }
        // The layout salt is thread-local worldgen state; restore it so callers are unaffected.
        long previous = CellularIslandDensityFunction.layoutSalt();
        IslandLayoutBinder.bindFromLevel(level);
        try {
            return IslandLayout.hasIslandColumn(x, z);
        } finally {
            CellularIslandDensityFunction.setLayoutSalt(previous);
        }
    }

    /**
     * The island whose land is at (x, z), rims and islets included; empty over the void.
     * One noise lookup; never loads a chunk. Blocks placed later don't change the answer.
     */
    public static Optional<IslandCell> islandAt(Level level, int x, int z) {
        if (!hasIslands(level)) {
            return Optional.empty();
        }
        // The layout salt is thread-local worldgen state; restore it so callers are unaffected.
        long previous = CellularIslandDensityFunction.layoutSalt();
        IslandLayoutBinder.bindFromLevel(level);
        try {
            return islandAt(x, z);
        } finally {
            CellularIslandDensityFunction.setLayoutSalt(previous);
        }
    }

    /** {@link #islandAt(Level, int, int)} once the layout is bound to the level. */
    static Optional<IslandCell> islandAt(int x, int z) {
        CellularIslandDensityFunction.IslandLayout island = IslandLayout.layoutContaining(x, z);
        return island == null ? Optional.empty() : Optional.of(new IslandCell(island.cellX, island.cellZ));
    }

    private static CellularIslandDensityFunction.IslandLayout layout(Level level, IslandCell cell) {
        if (!hasIslands(level)) {
            return null;
        }
        // The layout salt is thread-local worldgen state; restore it so callers are unaffected.
        long previous = CellularIslandDensityFunction.layoutSalt();
        IslandLayoutBinder.bindFromLevel(level);
        try {
            return IslandLayout.layoutForCell(cell.x(), cell.z(), SkyloreConfig.cellSize(),
                    SkyloreConfig.minIslandAltitude(), SkyloreConfig.maxIslandAltitude(),
                    SkyloreConfig.minIslandRadius(), SkyloreConfig.maxIslandRadius());
        } finally {
            CellularIslandDensityFunction.setLayoutSalt(previous);
        }
    }
}
