package com.skylore.islands.worldgen;

import com.skylore.islands.config.SkyloreConfig;
import com.skylore.islands.worldgen.density.CellularIslandDensityFunction;
import com.skylore.islands.worldgen.density.CellularIslandDensityFunction.IslandLayout;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.Heightmap;

/**
 * Bare rock on a volcano's cone: smooth basalt, basalt and black sand in small clusters, magma around the crater and
 * basalt flow streaks running down the flanks, fading to the island's own grass at the foot. Every answer is a pure
 * function of layout, column and depth, so chunks agree along their borders.
 * The palette avoids blocks in #minecraft:base_stone_overworld, #minecraft:dirt and #minecraft:moss_replaceable,
 * which packs aim their ground-cover disks at.
 */
public final class VolcanoSurface {
    /** Rock fills the cone up to here, then gives way to grass over a noisy band out to {@link #ROCK_FADE_END}. */
    private static final double ROCK_FULL = 0.5;
    private static final double ROCK_FADE_END = 0.7;
    /** Layers painted down from the top block. */
    private static final int DEPTHS = 4;

    private static final double MAGMA_REACH = 1.4;
    private static final double MAGMA_THRESHOLD = 0.3;
    /** noise2D seldom leaves +-0.7, so it is stretched to use the whole range. */
    private static final double NOISE_STRETCH = 1.4;

    private static final double STREAK_END = 0.9;
    private static final double STREAK_HALF_WIDTH = 1.5;
    private static final double STREAK_WOBBLE = 0.12;

    private static volatile BlockState blackSand;

    private VolcanoSurface() {
    }

    /** BoP black sand when that mod is installed, blackstone otherwise. Looked up on first use, never at class load. */
    public static BlockState blackSand() {
        BlockState state = blackSand;
        if (state == null) {
            state = BuiltInRegistries.BLOCK.getOptional(ResourceLocation.parse("biomesoplenty:black_sand"))
                    .map(b -> b.defaultBlockState())
                    .orElseGet(Blocks.BLACKSTONE::defaultBlockState);
            blackSand = state;
        }
        return state;
    }

    /**
     * The block that replaces the column's block at {@code depth} below its top (0 is the top block), or null to leave
     * it as the surface rules made it.
     */
    public static BlockState blockFor(IslandLayout l, int x, int z, int depth) {
        if (depth < 0 || depth >= DEPTHS) {
            return null;
        }
        double n = Volcano.coneNorm(l, x, z);
        if (n < 0.0) {
            return null;
        }
        double angle = Volcano.coneAngle(l, x, z);
        return blockAt(l, x, z, n, angle, Volcano.craterNorm(l, angle), depth);
    }

    /**
     * {@link #blockFor} for a column whose normDist {@code n}, angle and crater rim are already known. Only the top
     * block (depth 0) differs from the layers under it, so callers need depth 0 and depth 1 at most.
     */
    private static BlockState blockAt(IslandLayout l, int x, int z, double n, double angle, double rim, int depth) {
        if (depth == 0 && n >= rim && n <= MAGMA_REACH * rim
                && CellularIslandDensityFunction.FastNoise.noise2D(x * 0.15, z * 0.15, 1311) * NOISE_STRETCH > MAGMA_THRESHOLD) {
            return Blocks.MAGMA_BLOCK.defaultBlockState();
        }
        if (n >= rim && streakIndex(l, n, angle) >= 0) {
            return Blocks.BASALT.defaultBlockState();
        }
        if (!isRock(x, z, n)) {
            return null;
        }
        int pick = Math.floorMod(mix(l.cellHash, Math.floorDiv(x, 3), Math.floorDiv(z, 3)), 100);
        if (pick < 45) {
            return Blocks.SMOOTH_BASALT.defaultBlockState();
        }
        if (pick < 80) {
            return Blocks.BASALT.defaultBlockState();
        }
        return depth == 0 ? blackSand() : Blocks.SMOOTH_BASALT.defaultBlockState();
    }

    /** Whether the column is on one of the island's flow streaks (package-visible for the tests). */
    static boolean onStreak(IslandLayout l, int x, int z) {
        return streakAt(l, x, z) >= 0;
    }

    /** Index of the streak covering the column, or -1. */
    static int streakAt(IslandLayout l, int x, int z) {
        double n = Volcano.coneNorm(l, x, z);
        if (n < 0.0) {
            return -1;
        }
        double angle = Volcano.coneAngle(l, x, z);
        return n >= Volcano.craterNorm(l, angle) ? streakIndex(l, n, angle) : -1;
    }

    /** 3 to 5 streaks per volcano. */
    static int streakCount(IslandLayout l) {
        return 3 + (int) Math.floorMod(streakHash(l.cellHash), 3L);
    }

    private static int streakIndex(IslandLayout l, double n, double angle) {
        if (n > STREAK_END) {
            return -1;
        }
        long h = streakHash(l.cellHash);
        int count = 3 + (int) Math.floorMod(h, 3L);
        double base = ((h >>> 8) & 0xFF) * (Math.PI * 2.0 / 256.0);
        // Angular half width of a streak about three blocks across at this distance from the centre.
        double half = STREAK_HALF_WIDTH / Math.max(1.0, n * l.baseRadius);
        for (int i = 0; i < count; i++) {
            double jitter = (((h >>> (16 + i * 4)) & 0xF) - 7.5) * 0.03;
            double centre = base + i * (Math.PI * 2.0 / count) + jitter
                    + STREAK_WOBBLE * Math.sin(n * 14.0 + i * 2.1 + ((h >>> 4) & 0xF));
            double diff = Math.IEEEremainder(angle - centre, Math.PI * 2.0);
            if (Math.abs(diff) <= half) {
                return i;
            }
        }
        return -1;
    }

    private static long streakHash(long cellHash) {
        long h = cellHash * 0x9E3779B97F4A7C15L + 0x2545F4914F6CDD1DL;
        h ^= h >>> 29;
        h *= 0xBF58476D1CE4E5B9L;
        return h ^ (h >>> 32);
    }

    private static boolean isRock(int x, int z, double n) {
        if (n <= ROCK_FULL) {
            return true;
        }
        if (n >= ROCK_FADE_END) {
            return false;
        }
        double edge = 2.0 * (n - ROCK_FULL) / (ROCK_FADE_END - ROCK_FULL) - 1.0;
        return CellularIslandDensityFunction.FastNoise.noise2D(x * 0.08, z * 0.08, 1301) > edge;
    }

    private static int mix(long cellHash, int cx, int cz) {
        long h = cellHash ^ (cx * 0x9E3779B97F4A7C15L) ^ (cz * 0xC2B2AE3D27D4EB4FL);
        h *= 0xFF51AFD7ED558CCDL;
        h ^= h >>> 32;
        return (int) (h & 0x7FFFFFFF);
    }

    /** Paints every volcano column of a freshly surfaced chunk. Returns at once for chunks nowhere near a volcano. */
    public static void paint(ChunkAccess chunk) {
        int x0 = chunk.getPos().getMinBlockX();
        int z0 = chunk.getPos().getMinBlockZ();
        if (!isVolcanoAt(x0, z0) && !isVolcanoAt(x0 + 15, z0) && !isVolcanoAt(x0, z0 + 15)
                && !isVolcanoAt(x0 + 15, z0 + 15) && !isVolcanoAt(x0 + 8, z0 + 8)) {
            return;
        }
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        int minY = chunk.getMinBuildHeight();
        int cellSize = SkyloreConfig.cellSize();
        for (int dx = 0; dx < 16; dx++) {
            for (int dz = 0; dz < 16; dz++) {
                int x = x0 + dx;
                int z = z0 + dz;
                IslandLayout l = com.skylore.islands.worldgen.IslandLayout.layoutContaining(x, z);
                if (l == null || !Volcano.isVolcano(l)) {
                    continue;
                }
                com.skylore.islands.worldgen.IslandLayout.WarpedPoint w = com.skylore.islands.worldgen.IslandLayout.warpedPoint(x, z, cellSize);
                double wdx = w.wx - l.centerX;
                double wdz = w.wz - l.centerZ;
                double angle = Math.atan2(wdz, wdx);
                double n = Volcano.bodyNorm(l, wdx, wdz, angle);
                if (n < 0.0) {
                    continue;
                }
                double rim = Volcano.craterNorm(l, angle);
                BlockState under = null;
                boolean underKnown = false;
                int top = chunk.getHeight(Heightmap.Types.WORLD_SURFACE_WG, x, z) - 1;
                for (int depth = 0; depth < DEPTHS && top - depth >= minY; depth++) {
                    pos.set(x, top - depth, z);
                    BlockState current = chunk.getBlockState(pos);
                    if (!isNaturalGround(current)) {
                        // Fluid or anything else on top leaves the column alone.
                        if (depth == 0) {
                            break;
                        }
                        continue;
                    }
                    BlockState paint;
                    if (depth == 0) {
                        paint = blockAt(l, x, z, n, angle, rim, 0);
                    } else {
                        if (!underKnown) {
                            under = blockAt(l, x, z, n, angle, rim, 1);
                            underKnown = true;
                        }
                        paint = under;
                    }
                    if (paint != null) {
                        chunk.setBlockState(pos, paint, false);
                    }
                }
            }
        }
    }

    private static boolean isVolcanoAt(int x, int z) {
        IslandLayout l = com.skylore.islands.worldgen.IslandLayout.layoutContaining(x, z);
        return l != null && Volcano.isVolcano(l);
    }

    private static boolean isNaturalGround(BlockState state) {
        return state.is(BlockTags.DIRT) || state.is(BlockTags.BASE_STONE_OVERWORLD)
                || state.is(Blocks.GRAVEL) || state.is(Blocks.SAND);
    }
}
