package com.skylore.islands.worldgen;

import com.skylore.islands.SkyloreIslands;
import com.skylore.islands.api.IslandsApi;
import com.skylore.islands.block.WreckContainerBlock;
import com.skylore.islands.config.SkyloreConfig;
import com.skylore.islands.init.SkyloreBlocks;
import com.skylore.islands.worldgen.density.CellularIslandDensityFunction;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.RandomizableContainer;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.storage.loot.LootTable;

/**
 * Buried Sky Caches on islets and satellites. One in {@link SkyloreConfig#skyCacheChance()} small
 * islands gets one, under its warped centre, with a lantern post on the surface above.
 * The chunk holding the unwarped centre places it, so each cache is placed exactly once.
 * Every spire also gets one, under the centre of its top, with the {@link #SPIRE_CACHE_LOOT} table.
 */
public final class SkyCaches {

    public static final ResourceKey<LootTable> SKY_CACHE_LOOT = ResourceKey.create(Registries.LOOT_TABLE,
            ResourceLocation.fromNamespaceAndPath(SkyloreIslands.MOD_ID, "chests/sky_cache"));

    /** The cache on a spire's top: one per spire, a better table than the islets'. */
    public static final ResourceKey<LootTable> SPIRE_CACHE_LOOT = ResourceKey.create(Registries.LOOT_TABLE,
            ResourceLocation.fromNamespaceAndPath(SkyloreIslands.MOD_ID, "chests/spire_cache"));

    /** The cache in a honeycomb island's chamber: one per island. */
    public static final ResourceKey<LootTable> HONEYCOMB_CACHE_LOOT = ResourceKey.create(Registries.LOOT_TABLE,
            ResourceLocation.fromNamespaceAndPath(SkyloreIslands.MOD_ID, "chests/honeycomb_cache"));

    /** The cache in a rooted island's hollow: one per island, about the spire cache's tier. */
    public static final ResourceKey<LootTable> ROOTED_CACHE_LOOT = ResourceKey.create(Registries.LOOT_TABLE,
            ResourceLocation.fromNamespaceAndPath(SkyloreIslands.MOD_ID, "chests/rooted_cache"));

    /** The cache in the cave behind a cascade island's fall: one per island. */
    public static final ResourceKey<LootTable> CASCADE_CACHE_LOOT = ResourceKey.create(Registries.LOOT_TABLE,
            ResourceLocation.fromNamespaceAndPath(SkyloreIslands.MOD_ID, "chests/cascade_cache"));

    /** The cache in the bay halfway up a mesa's canyon: one per island, about the spire cache's tier. */
    public static final ResourceKey<LootTable> MESA_CACHE_LOOT = ResourceKey.create(Registries.LOOT_TABLE,
            ResourceLocation.fromNamespaceAndPath(SkyloreIslands.MOD_ID, "chests/mesa_cache"));

    /** The cache on an archway's crown: one per island, about the spire cache's tier. */
    public static final ResourceKey<LootTable> ARCHWAY_CACHE_LOOT = ResourceKey.create(Registries.LOOT_TABLE,
            ResourceLocation.fromNamespaceAndPath(SkyloreIslands.MOD_ID, "chests/archway_cache"));

    /** The cache on an atoll's catch ledge, beside the pool: one per island, about the spire cache's tier. */
    public static final ResourceKey<LootTable> ATOLL_CACHE_LOOT = ResourceKey.create(Registries.LOOT_TABLE,
            ResourceLocation.fromNamespaceAndPath(SkyloreIslands.MOD_ID, "chests/atoll_cache"));

    /** The cache on a chained island's lowest anchor: one per island, about the spire cache's tier. */
    public static final ResourceKey<LootTable> CHAINED_CACHE_LOOT = ResourceKey.create(Registries.LOOT_TABLE,
            ResourceLocation.fromNamespaceAndPath(SkyloreIslands.MOD_ID, "chests/chained_cache"));

    private static final long CACHE_SALT = 0x5C1CAC4EL;
    private static final int KIND_ISLET = 1;
    private static final int KIND_SATELLITE = 2;
    private static final int KIND_SPIRE = 3;
    public static final int KIND_HONEYCOMB = 4;
    public static final int KIND_ROOTED = 5;
    public static final int KIND_CASCADE = 6;
    public static final int KIND_MESA = 7;
    public static final int KIND_ARCHWAY = 8;
    public static final int KIND_ATOLL = 9;
    public static final int KIND_CHAINED = 10;
    /** Cache sits this far under the island surface. */
    private static final int BURY_DEPTH = 3;
    /** Unwarp must land within this many blocks of the warped centre (squared, x1000). */
    private static final long MAX_UNWARP_ERROR = 4_000L;
    private static final int SCAN_ABOVE = 30;
    private static final int SCAN_BELOW = 10;
    private static final Direction[] FACINGS = {Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST};

    private SkyCaches() {
    }

    /**
     * Whether the islet or satellite {@code index} of this kind, centred at warped (wx, wz), carries a cache. A volcano's
     * islets and satellites stay ordinary and get caches like any other island's; only one whose centre lies on the
     * cone's body goes without, so the cone itself stays bare.
     */
    public static boolean hasCache(CellularIslandDensityFunction.IslandLayout layout, int kind, int index, int chance,
            double wx, double wz) {
        long h = IslandLayout.hashCoordinates(index, kind, layout.cellHash ^ CACHE_SALT);
        return Math.floorMod(h, chance) == 0 && !Volcano.onBodyWarped(layout, wx, wz);
    }

    /** Where a spire's cache goes, block x, y, z (y its top block, the cache buried under it); null for any other island. */
    public static int[] spireCacheSite(CellularIslandDensityFunction.IslandLayout layout) {
        return IslandType.isSpire(layout) ? SpireIsland.topCentre(layout) : null;
    }

    /** {@link #spireCacheSite} when the chunk at (chunkX, chunkZ) holds it, else null: exactly one chunk places it. */
    public static int[] spireCacheIn(CellularIslandDensityFunction.IslandLayout layout, int chunkX, int chunkZ) {
        int[] site = spireCacheSite(layout);
        return site != null && (site[0] >> 4) == chunkX && (site[2] >> 4) == chunkZ ? site : null;
    }

    /** Runs after biome decoration of an ISLAND chunk; layout salt must be bound for this level. */
    public static void decorate(WorldGenLevel level, ChunkAccess chunk) {
        if (!IslandsApi.hasIslands(level.getLevel())) {
            return;
        }
        ChunkPos pos = chunk.getPos();
        int cellSize = SkyloreConfig.cellSize();
        int x0 = pos.getMinBlockX();
        int z0 = pos.getMinBlockZ();
        IslandLayout.WarpedPoint center = IslandLayout.warpedPoint(x0 + 8, z0 + 8, cellSize);
        int minAlt = SkyloreConfig.minIslandAltitude();
        int maxAlt = SkyloreConfig.maxIslandAltitude();
        int minRad = SkyloreConfig.minIslandRadius();
        int maxRad = SkyloreConfig.maxIslandRadius();
        int far = IslandLayout.farLayoutsForCell(center.cellX, center.cellZ, cellSize, minAlt, maxAlt, minRad, maxRad).length;
        CellularIslandDensityFunction.IslandLayout[] nearby = new CellularIslandDensityFunction.IslandLayout[IslandLayout.INNER_CELLS + far];
        int n = IslandLayout.collectNearbyLayouts(nearby, center.cellX, center.cellZ, cellSize, minAlt, maxAlt, minRad, maxRad);

        // The spire's cache is its reward, so it does not follow skyCacheChance: it is placed even when that is 0.
        for (int i = 0; i < n; i++) {
            int[] site = spireCacheIn(nearby[i], pos.x, pos.z);
            if (site != null) {
                int groundY = findGround(chunk, site[0], site[2], site[1]);
                // Paint or a modded block on the summit the ground list does not know: the designed top is still rock.
                place(level, chunk, nearby[i], site[0], site[2], groundY == Integer.MIN_VALUE ? site[1] : groundY,
                        KIND_SPIRE, 0, SPIRE_CACHE_LOOT);
            }
        }

        int chance = SkyloreConfig.skyCacheChance();
        if (chance <= 0) {
            return;
        }
        if (CellularIslandDensityFunction.usingNetherLayout() && !SkyloreConfig.skyCacheInNether()) {
            return;
        }

        double minWx = Double.MAX_VALUE;
        double minWz = Double.MAX_VALUE;
        double maxWx = -Double.MAX_VALUE;
        double maxWz = -Double.MAX_VALUE;
        for (int corner = 0; corner < 4; corner++) {
            IslandLayout.WarpedPoint p = IslandLayout.warpedPoint(x0 + ((corner & 1) * 15), z0 + ((corner >> 1) * 15), cellSize);
            minWx = Math.min(minWx, p.wx);
            minWz = Math.min(minWz, p.wz);
            maxWx = Math.max(maxWx, p.wx);
            maxWz = Math.max(maxWz, p.wz);
        }
        // The warp bends a little across 16 blocks; pad so edge centres still reach the unwarp test.
        minWx -= 4.0;
        minWz -= 4.0;
        maxWx += 4.0;
        maxWz += 4.0;

        for (int i = 0; i < n; i++) {
            CellularIslandDensityFunction.IslandLayout layout = nearby[i];
            double[] islets = layout.islets;
            for (int o = 0, index = 0; o < islets.length; o += IslandLayout.ISLET_STRIDE, index++) {
                if (inBox(islets[o], islets[o + 1], minWx, minWz, maxWx, maxWz)
                        && hasCache(layout, KIND_ISLET, index, chance, islets[o], islets[o + 1])) {
                    // Islet tops are a 5-block mound over altitude + yOffset.
                    tryPlace(level, chunk, layout, islets[o], islets[o + 1], layout.altitude + (int) islets[o + 3] + 5, KIND_ISLET, index);
                }
            }
            double[] sats = layout.satellites;
            for (int o = 0, index = 0; o < sats.length; o += IslandLayout.SATELLITE_STRIDE, index++) {
                if (inBox(sats[o], sats[o + 1], minWx, minWz, maxWx, maxWz)
                        && hasCache(layout, KIND_SATELLITE, index, chance, sats[o], sats[o + 1])) {
                    tryPlace(level, chunk, layout, sats[o], sats[o + 1], layout.altitude + 10, KIND_SATELLITE, index);
                }
            }
        }
    }

    private static boolean inBox(double wx, double wz, double minWx, double minWz, double maxWx, double maxWz) {
        return wx >= minWx && wx <= maxWx && wz >= minWz && wz <= maxWz;
    }

    private static void tryPlace(WorldGenLevel level, ChunkAccess chunk, CellularIslandDensityFunction.IslandLayout layout,
            double wx, double wz, int expectedTop, int kind, int index) {
        long[] column = IslandLayout.unwarp(wx, wz);
        if (column[2] > MAX_UNWARP_ERROR) {
            return;
        }
        int x = (int) column[0];
        int z = (int) column[1];
        ChunkPos pos = chunk.getPos();
        if ((x >> 4) != pos.x || (z >> 4) != pos.z) {
            return;
        }
        int groundY = findGround(chunk, x, z, expectedTop);
        if (groundY == Integer.MIN_VALUE) {
            return;
        }
        place(level, chunk, layout, x, z, groundY, kind, index, SKY_CACHE_LOOT);
    }

    /** Buries a cache BURY_DEPTH under the ground block at (x, groundY, z), with a lantern post over it. */
    private static void place(WorldGenLevel level, ChunkAccess chunk, CellularIslandDensityFunction.IslandLayout layout,
            int x, int z, int groundY, int kind, int index, ResourceKey<LootTable> loot) {
        BlockPos cachePos = new BlockPos(x, groundY - BURY_DEPTH, z);
        if (chunk.getBlockState(cachePos.below()).isAir()) {
            cachePos = cachePos.above();
        }

        long seed = CellularIslandDensityFunction.worldSeed() ^ layout.cellHash ^ ((long) kind << 40) ^ ((long) index * 0x9E3779B97F4A7C15L);
        RandomSource random = RandomSource.create(seed);
        BlockState cache = SkyloreBlocks.SKY_CACHE.get().defaultBlockState()
                .setValue(WreckContainerBlock.FACING, FACINGS[random.nextInt(FACINGS.length)]);
        level.setBlock(cachePos, cache, 2);
        RandomizableContainer.setBlockEntityLootTable(level, random, cachePos, loot);

        BlockPos post = new BlockPos(x, groundY + 1, z);
        if (chunk.getBlockState(post).canBeReplaced() && chunk.getBlockState(post.above()).canBeReplaced()) {
            level.setBlock(post, Blocks.MOSSY_COBBLESTONE_WALL.defaultBlockState(), 2);
            level.setBlock(post.above(), Blocks.LANTERN.defaultBlockState(), 2);
        }
    }

    /**
     * A cache standing in the open on the designed floor block at (x, floorY, z), one block over it: in a chamber,
     * where {@link #findGround} (which scans down from well over the floor) would find the roof. No burial and no post.
     * Placed only where the block is still open (air or a snow layer).
     */
    public static void placeOpen(WorldGenLevel level, CellularIslandDensityFunction.IslandLayout layout, int x, int floorY,
            int z, int kind, ResourceKey<LootTable> loot) {
        BlockPos cachePos = new BlockPos(x, floorY + 1, z);
        BlockState there = level.getBlockState(cachePos);
        if (!there.isAir() && !there.is(Blocks.SNOW)) {
            return;
        }
        long seed = CellularIslandDensityFunction.worldSeed() ^ layout.cellHash ^ ((long) kind << 40);
        RandomSource random = RandomSource.create(seed);
        BlockState cache = SkyloreBlocks.SKY_CACHE.get().defaultBlockState()
                .setValue(WreckContainerBlock.FACING, FACINGS[random.nextInt(FACINGS.length)]);
        level.setBlock(cachePos, cache, 2);
        RandomizableContainer.setBlockEntityLootTable(level, random, cachePos, loot);
    }

    /**
     * Topmost ground block near the expected surface, skipping plants, logs and leaves. Biome
     * surfaces and terrain noise can lift the real top well above the density estimate, so
     * search high; scanning down means the first hit has no ground above it.
     */
    private static int findGround(ChunkAccess chunk, int x, int z, int expectedTop) {
        BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
        for (int y = expectedTop + SCAN_ABOVE; y >= expectedTop - SCAN_BELOW; y--) {
            BlockState state = chunk.getBlockState(cursor.set(x, y, z));
            if (isGround(state)) {
                return y;
            }
        }
        return Integer.MIN_VALUE;
    }

    private static boolean isGround(BlockState state) {
        return state.is(BlockTags.DIRT)
                || state.is(BlockTags.BASE_STONE_OVERWORLD)
                || state.is(BlockTags.BASE_STONE_NETHER)
                || state.is(BlockTags.SAND)
                || state.is(BlockTags.NYLIUM)
                || state.is(Blocks.GRAVEL)
                || state.is(Blocks.SNOW_BLOCK)
                || state.is(Blocks.COBBLESTONE)
                || state.is(Blocks.MOSSY_COBBLESTONE);
    }
}
