package com.skylore.islands.worldgen;

import com.skylore.islands.config.SkyloreConfig;
import com.skylore.islands.worldgen.density.CellularIslandDensityFunction.IslandLayout;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FrozenIslandTest {
    private static final int HALF = 100;
    private static final BlockState SNOW = Blocks.SNOW_BLOCK.defaultBlockState();
    private static final BlockState PACKED = Blocks.PACKED_ICE.defaultBlockState();
    private static final BlockState BLUE = Blocks.BLUE_ICE.defaultBlockState();

    @BeforeAll
    static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @BeforeEach
    void pack() {
        SkyloreConfig.setTestOverride(512, 60, 260, 65, 230);
        TerrainProbe.useSeed(TerrainProbe.SEED);
    }

    @AfterEach
    void reset() {
        SkyloreConfig.clearTestOverride();
        TerrainProbe.useSeed(TerrainProbe.SEED);
    }

    private static List<IslandLayout> frozenIslands(int max) {
        List<IslandLayout> out = new ArrayList<>();
        for (int cx = -HALF; cx < HALF && out.size() < max; cx++) {
            for (int cz = -HALF; cz < HALF && out.size() < max; cz++) {
                IslandLayout l = TerrainProbe.layoutOfCell(cx, cz);
                if (l != null && l.archetype >= 0 && IslandType.isFrozen(l)) {
                    out.add(l);
                }
            }
        }
        return out;
    }

    private interface Columns {
        void at(int x, int z);
    }

    /** Every block column of the island's main body. */
    private static void forBody(IslandLayout l, Columns each) {
        for (int x = l.centerX - l.baseRadius * 2; x <= l.centerX + l.baseRadius * 2; x++) {
            for (int z = l.centerZ - l.baseRadius * 2; z <= l.centerZ + l.baseRadius * 2; z++) {
                if (FrozenIsland.onBody(l, x, z)) {
                    each.at(x, z);
                }
            }
        }
    }

    @Test
    void topIsSnowAndIce() {
        List<IslandLayout> islands = frozenIslands(12);
        assertEquals(12, islands.size());
        int[] columns = new int[1];
        for (IslandLayout l : islands) {
            forBody(l, (x, z) -> {
                BlockState top = FrozenIsland.blockFor(l, x, z, 0, -1);
                assertNotNull(top, "no top block at " + x + "," + z);
                assertTrue(top == SNOW || top == PACKED || top == BLUE, "top " + top + " at " + x + "," + z);
                assertEquals(FrozenIsland.inPocket(l, x, z) ? BLUE : SNOW, FrozenIsland.blockFor(l, x, z, 1, -1));
                assertNull(FrozenIsland.blockFor(l, x, z, 3, -1), "paint reaches below its layers");
                columns[0]++;
            });
        }
        assertTrue(columns[0] > 10000, "columns " + columns[0]);
    }

    @Test
    void blueIceInBand() {
        List<IslandLayout> islands = frozenIslands(Integer.MAX_VALUE);
        assertTrue(islands.size() >= 10, "frozen islands " + islands.size());
        for (IslandLayout l : islands) {
            int[] blue = new int[1];
            forBody(l, (x, z) -> blue[0] += FrozenIsland.blockFor(l, x, z, 0, -1) == BLUE ? 1 : 0);
            assertTrue(blue[0] >= 24 && blue[0] <= 120, "blue ice " + blue[0] + " on cell " + l.cellX + "," + l.cellZ
                    + " radius " + l.baseRadius);
        }
    }

    @Test
    void bluePocketsAreRoundAndTwoDeep() {
        for (IslandLayout l : frozenIslands(12)) {
            int[] p = FrozenIsland.pockets(l);
            assertTrue(p.length >= 6 && p.length <= 12 && p.length % 3 == 0, "pockets " + p.length / 3);
            for (int i = 0; i < p.length; i += 3) {
                assertEquals(BLUE, FrozenIsland.blockFor(l, p[i], p[i + 1], 0, -1));
                assertEquals(BLUE, FrozenIsland.blockFor(l, p[i], p[i + 1], 1, -1));
                assertEquals(SNOW, FrozenIsland.blockFor(l, p[i], p[i + 1], 2, -1));
            }
            assertSame(p, FrozenIsland.pockets(l), "cached on the layout");
        }
    }

    @Test
    void iciclesUnderneath() {
        int islandsWithIcicles = 0;
        int columns = 0;
        for (IslandLayout l : frozenIslands(Integer.MAX_VALUE)) {
            int[] seen = new int[1];
            forBody(l, (x, z) -> {
                if (!FrozenIsland.hangingSpire(l, x, z)) {
                    assertNull(FrozenIsland.blockFor(l, x, z, -1, 0), "ice under a plain column at " + x + "," + z);
                    return;
                }
                assertEquals(BLUE, FrozenIsland.blockFor(l, x, z, -1, 0));
                assertEquals(BLUE, FrozenIsland.blockFor(l, x, z, -1, 1));
                for (int h = 2; h < 6; h++) {
                    assertEquals(PACKED, FrozenIsland.blockFor(l, x, z, -1, h), "height " + h);
                }
                assertNull(FrozenIsland.blockFor(l, x, z, -1, 6));
                seen[0]++;
            });
            columns += seen[0];
            islandsWithIcicles += seen[0] > 0 ? 1 : 0;
        }
        assertTrue(islandsWithIcicles >= 3, "frozen islands with hanging spires " + islandsWithIcicles);
        assertTrue(columns > 100, "spire columns " + columns);
    }

    /** Nothing but layout, column and depths goes in, so the same call answers the same wherever it is made from. */
    @Test
    void paintIsPerBlock() {
        for (IslandLayout l : frozenIslands(4)) {
            int[] checked = new int[1];
            forBody(l, (x, z) -> {
                if ((x + z) % 7 != 0) {
                    return;
                }
                for (int depth = 0; depth < 4; depth++) {
                    assertEquals(FrozenIsland.blockFor(l, x, z, depth, -1), FrozenIsland.blockFor(l, x, z, depth, -1));
                }
                // The neighbour tops come from the layout, so asking a column in another order changes nothing.
                BlockState before = FrozenIsland.blockFor(l, x, z, 0, -1);
                FrozenIsland.blockFor(l, x + 1, z, 0, -1);
                FrozenIsland.blockFor(l, x, z - 1, 0, -1);
                assertEquals(before, FrozenIsland.blockFor(l, x, z, 0, -1));
                checked[0]++;
            });
            assertTrue(checked[0] > 100);
        }
    }

    @Test
    void offBodyIsNeverPainted() {
        int checked = 0;
        for (IslandLayout l : frozenIslands(8)) {
            for (int o = 0; o < l.islets.length; o += com.skylore.islands.worldgen.IslandLayout.ISLET_STRIDE) {
                long[] p = com.skylore.islands.worldgen.IslandLayout.unwarp(l.islets[o], l.islets[o + 1]);
                if (!FrozenIsland.onBody(l, (int) p[0], (int) p[1])) {
                    assertNull(FrozenIsland.blockFor(l, (int) p[0], (int) p[1], 0, -1));
                    assertNull(FrozenIsland.blockFor(l, (int) p[0], (int) p[1], -1, 0));
                    checked++;
                }
            }
        }
        assertTrue(checked > 0);
    }

    private static long mask(int chunkX, int chunkZ) {
        long[] out = new long[1];
        boolean any = FrozenIsland.biomeMask(chunkX, chunkZ, out);
        assertEquals(any, out[0] != 0L, "return value matches the bits");
        return out[0];
    }

    private static boolean bit(long mask, int qx, int qz) {
        return (mask >>> ((qz & 3) * 4 + (qx & 3)) & 1L) != 0L;
    }

    @Test
    void biomeMaskCoversBodyOnly() {
        List<IslandLayout> islands = frozenIslands(3);
        assertEquals(3, islands.size());
        int outliers = 0;
        for (IslandLayout l : islands) {
            long[] c = com.skylore.islands.worldgen.IslandLayout.unwarp(l.centerX, l.centerZ);
            int reach = (int) (l.baseRadius * 1.6) + 80;
            int set = 0;
            for (int cx = Math.floorDiv((int) c[0] - reach, 16); cx <= Math.floorDiv((int) c[0] + reach, 16); cx++) {
                for (int cz = Math.floorDiv((int) c[1] - reach, 16); cz <= Math.floorDiv((int) c[1] + reach, 16); cz++) {
                    long m = mask(cx, cz);
                    for (int i = 0; i < 4; i++) {
                        for (int j = 0; j < 4; j++) {
                            int qx = cx * 4 + i;
                            int qz = cz * 4 + j;
                            int x = qx * 4 + 2;
                            int z = qz * 4 + 2;
                            IslandLayout at = com.skylore.islands.worldgen.IslandLayout.layoutContaining(x, z);
                            boolean expected = at != null && IslandType.isFrozen(at) && FrozenIsland.onBody(at, x, z);
                            assertEquals(expected, bit(m, qx, qz), "quart " + qx + "," + qz + " of cell " + l.cellX + "," + l.cellZ);
                            set += expected ? 1 : 0;
                        }
                    }
                }
            }
            assertTrue(set > l.baseRadius, "only " + set + " quarts on cell " + l.cellX + "," + l.cellZ);
            for (int o = 0; o < l.islets.length; o += com.skylore.islands.worldgen.IslandLayout.ISLET_STRIDE) {
                outliers += unmasked(l, l.islets[o], l.islets[o + 1]);
            }
            for (int o = 0; o < l.satellites.length; o += com.skylore.islands.worldgen.IslandLayout.SATELLITE_STRIDE) {
                outliers += unmasked(l, l.satellites[o], l.satellites[o + 1]);
            }
        }
        assertTrue(outliers > 0, "no islet or satellite checked");
    }

    private static int unmasked(IslandLayout l, double wx, double wz) {
        long[] p = com.skylore.islands.worldgen.IslandLayout.unwarp(wx, wz);
        int qx = Math.floorDiv((int) p[0], 4);
        int qz = Math.floorDiv((int) p[1], 4);
        long m = mask(Math.floorDiv(qx, 4), Math.floorDiv(qz, 4));
        int x = qx * 4 + 2;
        int z = qz * 4 + 2;
        IslandLayout owner = com.skylore.islands.worldgen.IslandLayout.layoutContaining(x, z);
        boolean ownerBody = owner != null && IslandType.isFrozen(owner) && FrozenIsland.onBody(owner, x, z);
        assertEquals(ownerBody, bit(m, qx, qz), "outlier at " + p[0] + "," + p[1] + " of cell " + l.cellX + "," + l.cellZ);
        return 1;
    }

    @Test
    void biomeMaskEmptyAwayFromFrozen() {
        int tested = 0;
        for (int cx = -HALF; cx < HALF && tested < 60; cx++) {
            for (int cz = -HALF; cz < HALF && tested < 60; cz++) {
                IslandLayout l = TerrainProbe.layoutOfCell(cx, cz);
                if (l == null || l.archetype < 0 || IslandType.isFrozen(l)) {
                    continue;
                }
                long[] c = com.skylore.islands.worldgen.IslandLayout.unwarp(l.centerX, l.centerZ);
                int chunkX = Math.floorDiv((int) c[0], 16);
                int chunkZ = Math.floorDiv((int) c[1], 16);
                if (com.skylore.islands.worldgen.IslandLayout.layoutContaining((int) c[0], (int) c[1]) != l) {
                    continue;
                }
                assertEquals(0L, mask(chunkX, chunkZ), "cell " + cx + "," + cz);
                assertFalse(FrozenIsland.biomeMask(chunkX, chunkZ, null));
                tested++;
            }
        }
        assertEquals(60, tested);
    }

    /** Solid blocks in a row from the highest solid block of the column under {@code fromY}, up to {@code cap}. */
    private static int groundDepth(int x, int z, int fromY, int lowestY, int cap) {
        int y = fromY;
        while (y >= lowestY && !TerrainProbe.solid(x, y, z)) {
            y--;
        }
        int depth = 0;
        while (y >= lowestY && depth < cap && TerrainProbe.solid(x, y, z)) {
            depth++;
            y--;
        }
        return depth;
    }

    /**
     * Vanilla ice spikes stay off a frozen island's rim, where their packed ice would run down past the edge: origins
     * by or past the edge are dropped, plateau origins and every origin on an ordinary island are kept, and round every
     * origin kept near the edge the ground is deep enough to stop the spike's stalk.
     */
    @Test
    void iceSpikesKeptOffTheRim() {
        assertTrue(IslandType.keptOffFrozenRim(net.minecraft.resources.ResourceLocation.parse("minecraft:ice_spike")));
        for (String id : new String[] {"minecraft:ice_patch", "minecraft:trees_plains", "minecraft:amethyst_geode"}) {
            assertFalse(IslandType.keptOffFrozenRim(net.minecraft.resources.ResourceLocation.parse(id)), id);
        }
        assertFalse(IslandType.keptOffFrozenRim(null));
        int rays = 16;
        int rim = 0;
        int plateau = 0;
        int nearEdgeKept = 0;
        for (IslandLayout l : frozenIslands(4)) {
            for (int a = 0; a < rays; a++) {
                double angle = a * 2.0 * Math.PI / rays;
                double eff = Volcano.effectiveRadius(l, angle);
                for (double r = 0.0; r <= eff + 6.0; r += 2.0) {
                    long[] col = com.skylore.islands.worldgen.IslandLayout.unwarp(l.centerX + r * Math.cos(angle), l.centerZ + r * Math.sin(angle));
                    int x = (int) col[0];
                    int z = (int) col[1];
                    if (com.skylore.islands.worldgen.IslandLayout.layoutContaining(x, z) != l) {
                        continue;
                    }
                    com.skylore.islands.worldgen.IslandLayout.WarpedPoint w =
                            com.skylore.islands.worldgen.IslandLayout.warpedPoint(x, z, SkyloreConfig.cellSize());
                    double dx = w.wx - l.centerX;
                    double dz = w.wz - l.centerZ;
                    double n = Volcano.bodyNorm(l, dx, dz, Math.atan2(dz, dx));
                    boolean dropped = IslandType.frozenRimAt(x, z);
                    String at = x + "," + z + " n " + n;
                    if (n < 0.0 || n > 0.98) {
                        assertTrue(dropped, "rim origin kept at " + at);
                        rim++;
                    } else if (n <= 0.5) {
                        assertFalse(dropped, "plateau origin dropped at " + at);
                        plateau++;
                    } else if (!dropped && n > 0.75) {
                        // The stalk runs down the 3x3 round the origin through snow and dirt: rock must stop it.
                        for (int ox = -1; ox <= 1; ox++) {
                            for (int oz = -1; oz <= 1; oz++) {
                                int depth = groundDepth(x + ox, z + oz, l.altitude + 90, l.altitude - 140, 10);
                                assertTrue(depth >= 10, "ground " + depth + " deep beside the origin at " + at);
                            }
                        }
                        nearEdgeKept++;
                    }
                }
            }
        }
        assertTrue(rim > 50, "rim origins " + rim);
        assertTrue(plateau > 200, "plateau origins " + plateau);
        assertTrue(nearEdgeKept > 50, "kept origins near the edge " + nearEdgeKept);
        IslandLayout plain = TerrainProbe.findLayout(i -> IslandType.of(i) == IslandType.NONE && !Volcano.isVolcano(i), 10);
        for (int a = 0; a < rays; a++) {
            double angle = a * 2.0 * Math.PI / rays;
            double eff = Volcano.effectiveRadius(plain, angle);
            for (double r = eff * 0.5; r <= eff + 6.0; r += 2.0) {
                long[] col = com.skylore.islands.worldgen.IslandLayout.unwarp(plain.centerX + r * Math.cos(angle), plain.centerZ + r * Math.sin(angle));
                assertFalse(IslandType.frozenRimAt((int) col[0], (int) col[1]), "ordinary island at " + col[0] + "," + col[1]);
            }
        }
    }

    @Test
    void biomeIsIceSpikes() {
        assertEquals("minecraft:ice_spikes", FrozenIsland.BIOME.location().toString());
    }

    /** A one-biome registry: enough for a ProtoChunk's biome containers. */
    private static net.minecraft.core.Registry<net.minecraft.world.level.biome.Biome> plainsOnly() {
        net.minecraft.core.MappedRegistry<net.minecraft.world.level.biome.Biome> biomes = new net.minecraft.core.MappedRegistry<>(
                net.minecraft.core.registries.Registries.BIOME, com.mojang.serialization.Lifecycle.stable());
        net.minecraft.world.level.biome.Biome plains = new net.minecraft.world.level.biome.Biome.BiomeBuilder()
                .hasPrecipitation(false).temperature(0.8F).downfall(0.4F)
                .specialEffects(new net.minecraft.world.level.biome.BiomeSpecialEffects.Builder()
                        .fogColor(0).waterColor(0).waterFogColor(0).skyColor(0).build())
                .mobSpawnSettings(net.minecraft.world.level.biome.MobSpawnSettings.EMPTY)
                .generationSettings(net.minecraft.world.level.biome.BiomeGenerationSettings.EMPTY)
                .build();
        net.minecraft.core.Registry.register(biomes, net.minecraft.world.level.biome.Biomes.PLAINS, plains);
        return biomes;
    }

    /**
     * paint starts at the top block the heightmap names and builds icicles up from the lowest solid block: on a chunk
     * of grass over stone with air beneath, the grass and the layers under it are painted and a hanging-spire column
     * gets blue ice at its bottom and packed ice above.
     */
    @Test
    void paintTopAndUndersideOfAChunk() {
        net.minecraft.world.level.ChunkPos pos = null;
        for (IslandLayout l : frozenIslands(Integer.MAX_VALUE)) {
            for (int x = l.centerX - l.baseRadius; x < l.centerX + l.baseRadius && pos == null; x += 16) {
                for (int z = l.centerZ - l.baseRadius; z < l.centerZ + l.baseRadius && pos == null; z += 16) {
                    int cx = Math.floorDiv(x, 16);
                    int cz = Math.floorDiv(z, 16);
                    int spire = 0;
                    int whole = 0;
                    for (int dx = 0; dx < 16; dx++) {
                        for (int dz = 0; dz < 16; dz++) {
                            IslandLayout at = com.skylore.islands.worldgen.IslandLayout.layoutContaining(cx * 16 + dx, cz * 16 + dz);
                            if (at != null && at.cellX == l.cellX && at.cellZ == l.cellZ && FrozenIsland.onBody(l, cx * 16 + dx, cz * 16 + dz)) {
                                whole++;
                                spire += FrozenIsland.hangingSpire(l, cx * 16 + dx, cz * 16 + dz) ? 1 : 0;
                            }
                        }
                    }
                    if (whole >= 64 && spire >= 2) {
                        pos = new net.minecraft.world.level.ChunkPos(cx, cz);
                    }
                }
            }
        }
        assertNotNull(pos, "no chunk mostly on a frozen body with hanging spires");
        net.minecraft.world.level.chunk.ProtoChunk chunk = new net.minecraft.world.level.chunk.ProtoChunk(pos,
                net.minecraft.world.level.chunk.UpgradeData.EMPTY,
                net.minecraft.world.level.LevelHeightAccessor.create(TerrainProbe.MIN_Y, TerrainProbe.HEIGHT), plainsOnly(), null);
        int top = 200;
        int bottom = 150;
        net.minecraft.core.BlockPos.MutableBlockPos p = new net.minecraft.core.BlockPos.MutableBlockPos();
        for (int dx = 0; dx < 16; dx++) {
            for (int dz = 0; dz < 16; dz++) {
                for (int y = bottom; y < top; y++) {
                    chunk.setBlockState(p.set(pos.getMinBlockX() + dx, y, pos.getMinBlockZ() + dz), Blocks.STONE.defaultBlockState(), false);
                }
                chunk.setBlockState(p.set(pos.getMinBlockX() + dx, top, pos.getMinBlockZ() + dz), Blocks.GRASS_BLOCK.defaultBlockState(), false);
            }
        }
        @SuppressWarnings("unchecked")
        net.minecraft.core.MappedRegistry<net.minecraft.world.level.block.Block> blocks =
                (net.minecraft.core.MappedRegistry<net.minecraft.world.level.block.Block>) net.minecraft.core.registries.BuiltInRegistries.BLOCK;
        blocks.bindTags(java.util.Map.of(
                net.minecraft.tags.BlockTags.DIRT, List.of(Blocks.GRASS_BLOCK.builtInRegistryHolder(), Blocks.DIRT.builtInRegistryHolder()),
                net.minecraft.tags.BlockTags.BASE_STONE_OVERWORLD, List.of(Blocks.STONE.builtInRegistryHolder())));
        try {
            IslandTypeSurface.paint(chunk);
        } finally {
            blocks.resetTags();
        }
        int spires = 0;
        for (int dx = 0; dx < 16; dx++) {
            for (int dz = 0; dz < 16; dz++) {
                int x = pos.getMinBlockX() + dx;
                int z = pos.getMinBlockZ() + dz;
                IslandLayout at = com.skylore.islands.worldgen.IslandLayout.layoutContaining(x, z);
                String where = x + "," + z;
                if (at == null || !IslandType.isFrozen(at) || !FrozenIsland.onBody(at, x, z)) {
                    continue;
                }
                assertEquals(FrozenIsland.blockFor(at, x, z, 0, -1), chunk.getBlockState(p.set(x, top, z)), "top at " + where);
                assertTrue(chunk.getBlockState(p.set(x, top + 1, z)).isAir(), "above the top at " + where);
                assertEquals(SNOW, chunk.getBlockState(p.set(x, top - 1, z)), "layer 1 at " + where);
                assertEquals(SNOW, chunk.getBlockState(p.set(x, top - 2, z)), "layer 2 at " + where);
                assertEquals(Blocks.STONE.defaultBlockState(), chunk.getBlockState(p.set(x, top - 3, z)), "below the paint at " + where);
                boolean spire = FrozenIsland.hangingSpire(at, x, z);
                for (int h = 0; h < 8; h++) {
                    BlockState want = spire && h < 2 ? BLUE : spire && h < 6 ? PACKED : Blocks.STONE.defaultBlockState();
                    assertEquals(want, chunk.getBlockState(p.set(x, bottom + h, z)), "height " + h + " at " + where);
                }
                assertTrue(chunk.getBlockState(p.set(x, bottom - 1, z)).isAir());
                spires += spire ? 1 : 0;
            }
        }
        assertTrue(spires >= 2, "spire columns " + spires);
    }
}
