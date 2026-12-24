package com.skylore.islands.gameplay;

import com.skylore.islands.SkyloreIslands;
import com.skylore.islands.config.SkyloreConfig;
import com.skylore.islands.worldgen.IslandLayout;
import com.skylore.islands.worldgen.IslandLayoutBinder;
import com.skylore.islands.worldgen.IslandScope;
import com.skylore.islands.worldgen.density.CellularIslandDensityFunction;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.phys.Vec3;

/**
 * Rocket arrivals in the Nether (Ignis). Landers keep the launch x,z, and Ignis is islands over
 * void, so most arrivals would fall forever. This moves the arrival over the nearest island instead,
 * keeping the arrival height so the lander still descends onto it.
 *
 * <p>Nothing here loads or generates chunks: columns are tested against the island layout (the same
 * lookup world generation uses), and only island columns get the generator's one-column height
 * check. Only the Nether is handled; the Overworld has its own void-fall rescue, and other
 * dimensions have no islands.
 */
public final class IgnisLanding {
    private IgnisLanding() {}

    /** How far out from the arrival column to look for land. */
    private static final int MAX_RADIUS = 2048;
    /** Spacing of the search rings and of the points along each ring. */
    private static final int STEP = 16;
    /**
     * Height checks allowed per arrival; each is up to two noise columns (about 0.2 ms). The layout
     * test is a conservative footprint, so many island columns near a rim or over a lava lake fail
     * the height check and the budget has to allow for that.
     */
    private static final int MAX_PROBES = 512;
    /** The four columns this far out must be solid too, so the lander doesn't come down on a rim. */
    private static final int EDGE_MARGIN = 4;
    /** Once land is found, step this far further in (twice at most) to come down away from the rim. */
    private static final int INSET = 16;
    /** Half-width of the fallback pad; obsidian so a hard landing can't blow it apart. */
    private static final int PAD_RADIUS = 3;

    /** Where a rocket arrival at {@code pos} in {@code level} should really come down. */
    public static Vec3 adjust(ServerLevel level, Vec3 pos) {
        if (!IslandScope.isIslandLevel(level) || Level.OVERWORLD.equals(level.dimension())) {
            return pos;
        }
        ChunkGenerator generator = level.getChunkSource().getGenerator();
        if (!IslandScope.isIslandGenerator(generator)) {
            return pos;
        }
        int x0 = Mth.floor(pos.x);
        int z0 = Mth.floor(pos.z);

        // The layout salt is thread-local worldgen state; restore it so callers are unaffected.
        long previousSalt = CellularIslandDensityFunction.layoutSalt();
        IslandLayoutBinder.bindFromLevel(level);
        long started = System.nanoTime();
        try {
            Probe probe = new Probe(level);
            if (probe.landable(x0, z0)) {
                return pos;
            }
            BlockPos found = search(probe, x0, z0);
            long ms = (System.nanoTime() - started) / 1_000_000L;
            if (found != null) {
                SkyloreIslands.LOGGER.info("Ignis landing moved from {}, {} to the island at {}, {} ({} blocks; {} columns, {} height checks, {} ms)",
                        x0, z0, found.getX(), found.getZ(),
                        (int) Math.sqrt(distSq(found.getX(), found.getZ(), x0, z0)), probe.columns, probe.used, ms);
                return new Vec3(found.getX() + 0.5, pos.y, found.getZ() + 0.5);
            }
            SkyloreIslands.LOGGER.warn("Ignis landing at {}, {}: no safe island column within {} blocks ({} columns, {} height checks, {} ms)",
                    x0, z0, MAX_RADIUS, probe.columns, probe.used, ms);
        } finally {
            CellularIslandDensityFunction.setLayoutSalt(previousSalt);
        }
        BlockPos pad = buildPad(level, x0, z0);
        SkyloreIslands.LOGGER.warn("Ignis landing at {}, {}: built an obsidian landing pad at Y {}", x0, z0, pad.getY());
        return new Vec3(x0 + 0.5, pos.y, z0 + 0.5);
    }

    /**
     * Rings around the arrival column, nearest first, so the first island column found is on the
     * nearest island. From there the spot moves up to two steps further along the same bearing,
     * while it stays safe, so the lander comes down inside the rim rather than on it.
     */
    private static BlockPos search(Probe probe, int x0, int z0) {
        for (int r = STEP; r <= MAX_RADIUS; r += STEP) {
            int points = Math.max(8, (int) Math.ceil(2 * Math.PI * r / STEP));
            for (int i = 0; i < points; i++) {
                double angle = Math.PI * 2 * i / points;
                double dx = Math.cos(angle);
                double dz = Math.sin(angle);
                int x = x0 + (int) Math.round(dx * r);
                int z = z0 + (int) Math.round(dz * r);
                if (probe.used >= MAX_PROBES) {
                    return null;
                }
                if (!probe.landable(x, z)) {
                    continue;
                }
                BlockPos best = new BlockPos(x, 0, z);
                for (int in = INSET; in <= INSET * 2 && probe.used < MAX_PROBES; in += INSET) {
                    int ix = x0 + (int) Math.round(dx * (r + in));
                    int iz = z0 + (int) Math.round(dz * (r + in));
                    if (!probe.landable(ix, iz)) {
                        break;
                    }
                    best = new BlockPos(ix, 0, iz);
                }
                return best;
            }
        }
        return null;
    }

    private static double distSq(int ax, int az, int bx, int bz) {
        double dx = ax - bx;
        double dz = az - bz;
        return dx * dx + dz * dz;
    }

    /**
     * Last resort: an obsidian pad under the arrival column. Over void it goes at mid island height;
     * over anything else (a lava lake, say) it goes just above the highest block in its footprint.
     */
    private static BlockPos buildPad(ServerLevel level, int x, int z) {
        int top = level.getMinBuildHeight();
        for (int dx = -PAD_RADIUS; dx <= PAD_RADIUS; dx++) {
            for (int dz = -PAD_RADIUS; dz <= PAD_RADIUS; dz++) {
                top = Math.max(top, level.getHeight(Heightmap.Types.WORLD_SURFACE, x + dx, z + dz));
            }
        }
        int y = top > level.getMinBuildHeight()
                ? top
                : (SkyloreConfig.minIslandAltitude() + SkyloreConfig.maxIslandAltitude()) / 2;
        y = Mth.clamp(y, level.getMinBuildHeight() + 1, level.getMaxBuildHeight() - 8);
        BlockPos.MutableBlockPos at = new BlockPos.MutableBlockPos();
        for (int dx = -PAD_RADIUS; dx <= PAD_RADIUS; dx++) {
            for (int dz = -PAD_RADIUS; dz <= PAD_RADIUS; dz++) {
                level.setBlockAndUpdate(at.set(x + dx, y, z + dz), Blocks.OBSIDIAN.defaultBlockState());
            }
        }
        return new BlockPos(x, y, z);
    }

    /** Solid-ground test for one column, from the layout and the generator alone. */
    private static final class Probe {
        private static final int[][] AROUND = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};

        final ServerLevel level;
        int columns;
        int used;

        Probe(ServerLevel level) {
            this.level = level;
        }

        /** Solid here and on the four columns around it. */
        boolean landable(int x, int z) {
            if (!solid(x, z)) {
                return false;
            }
            for (int[] d : AROUND) {
                if (!solid(x + d[0] * EDGE_MARGIN, z + d[1] * EDGE_MARGIN)) {
                    return false;
                }
            }
            return true;
        }

        /** Island column whose top block is solid (not void, not a lava or water basin). */
        boolean solid(int x, int z) {
            columns++;
            if (!IslandLayout.hasIslandColumn(x, z)) {
                return false;
            }
            used++;
            return dryGround(level, x, z) > level.getMinBuildHeight();
        }
    }

    /** Where the generator puts the top of the ground in a column, without loading it. The bottom of the world over void, water and lava. */
    static int dryGround(ServerLevel level, int x, int z) {
        ChunkGenerator generator = level.getChunkSource().getGenerator();
        RandomState random = level.getChunkSource().randomState();
        int surface = generator.getBaseHeight(x, z, Heightmap.Types.WORLD_SURFACE_WG, level, random);
        if (surface <= level.getMinBuildHeight() + 1) {
            return level.getMinBuildHeight();
        }
        int floor = generator.getBaseHeight(x, z, Heightmap.Types.OCEAN_FLOOR_WG, level, random);
        return floor == surface ? surface : level.getMinBuildHeight();
    }
}
