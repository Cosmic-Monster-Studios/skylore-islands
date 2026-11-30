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

    /** The top layer at {@code depth} of a column whose top block stands at the highest y the island's own top reaches. */
    private static BlockState top(IslandLayout l, int x, int z, int depth) {
        FrozenIsland.Column c = FrozenIsland.column(l, x, z);
        return FrozenIsland.blockFor(l, x, (c == null ? 100 : c.topY()) - depth, z, depth, -1);
    }

    /** The underside block {@code height} over the lowest block of a column whose bottom is where the island's is. */
    private static BlockState under(IslandLayout l, int x, int z, int height) {
        FrozenIsland.Column c = FrozenIsland.column(l, x, z);
        return FrozenIsland.blockFor(l, x, (c == null ? 0 : c.bottomY()) + height, z, -1, height);
    }

    @Test
    void topIsSnowAndIce() {
        List<IslandLayout> islands = frozenIslands(12);
        assertEquals(12, islands.size());
        int[] columns = new int[1];
        for (IslandLayout l : islands) {
            forBody(l, (x, z) -> {
                BlockState top = top(l, x, z, 0);
                assertNotNull(top, "no top block at " + x + "," + z);
                assertTrue(top == SNOW || top == PACKED || top == BLUE, "top " + top + " at " + x + "," + z);
                assertEquals(FrozenIsland.inPocket(l, x, z) ? BLUE : SNOW, top(l, x, z, 1));
                assertNull(top(l, x, z, 3), "paint reaches below its layers");
                // A top over the island's own belongs to another body above it: none of its layers is painted.
                int over = FrozenIsland.column(l, x, z).topY() + 1;
                for (int depth = 0; depth < FrozenIsland.TOP_LAYERS; depth++) {
                    assertNull(FrozenIsland.blockFor(l, x, over - depth, z, depth, -1), "layer " + depth + " of a higher top");
                }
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
            // Every blue ice block the paint places: the top layers and the underside.
            int[] blue = new int[1];
            forBody(l, (x, z) -> {
                for (int depth = 0; depth < FrozenIsland.TOP_LAYERS; depth++) {
                    blue[0] += top(l, x, z, depth) == BLUE ? 1 : 0;
                }
                for (int height = 0; height < FrozenIsland.ICICLE_HEIGHT; height++) {
                    blue[0] += under(l, x, z, height) == BLUE ? 1 : 0;
                }
            });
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
                assertEquals(BLUE, top(l, p[i], p[i + 1], 0));
                assertEquals(BLUE, top(l, p[i], p[i + 1], 1));
                assertEquals(SNOW, top(l, p[i], p[i + 1], 2));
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
                FrozenIsland.Column c = FrozenIsland.column(l, x, z);
                boolean hanging = FrozenIsland.hangingSpire(l, x, z);
                // A spire too short to hold a whole icicle keeps its rock.
                assertEquals(c.spireDepth() >= FrozenIsland.ICICLE_HEIGHT, hanging, "spire depth " + c.spireDepth());
                if (!hanging) {
                    assertNull(under(l, x, z, 0), "ice under a plain column at " + x + "," + z);
                    return;
                }
                for (int h = 0; h < FrozenIsland.ICICLE_HEIGHT; h++) {
                    assertEquals(PACKED, under(l, x, z, h), "height " + h);
                }
                assertNull(under(l, x, z, FrozenIsland.ICICLE_HEIGHT));
                // A bottom far from the island's own is another body's, or a run of rock over an air gap.
                int plain = c.bottomY() + (int) Math.ceil(c.spireDepth());
                assertEquals(PACKED, FrozenIsland.blockFor(l, x, plain, z, -1, 0), "underside short of the spire's tip");
                assertNull(FrozenIsland.blockFor(l, x, plain + 9, z, -1, 0), "underside 9 over the plain one");
                assertNull(FrozenIsland.blockFor(l, x, c.bottomY() - 9, z, -1, 0), "underside 9 under the spire's tip");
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
                    assertEquals(top(l, x, z, depth), top(l, x, z, depth));
                }
                // The neighbour tops come from the layout, so asking a column in another order changes nothing.
                BlockState before = top(l, x, z, 0);
                top(l, x + 1, z, 0);
                top(l, x, z - 1, 0);
                assertEquals(before, top(l, x, z, 0));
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
                    assertNull(top(l, (int) p[0], (int) p[1], 0));
                    assertNull(under(l, (int) p[0], (int) p[1], 0));
                    assertNull(FrozenIsland.column(l, (int) p[0], (int) p[1]));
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

    /**
     * The windows that keep paint off other bodies hold the island's own terrain: nearly every real top of the main
     * body is within the column's top window, and nearly every real underside (the lowest block, under any cave) of a
     * hanging spire is within its bottom window.
     */
    @Test
    void windowsHoldTheRealTerrain() {
        int tops = 0;
        int topsIn = 0;
        int bottoms = 0;
        int bottomsIn = 0;
        for (IslandLayout l : frozenIslands(3)) {
            for (int x = l.centerX - l.baseRadius * 2; x <= l.centerX + l.baseRadius * 2; x += 3) {
                for (int z = l.centerZ - l.baseRadius * 2; z <= l.centerZ + l.baseRadius * 2; z += 3) {
                    FrozenIsland.Column c = FrozenIsland.column(l, x, z);
                    if (c == null || com.skylore.islands.worldgen.IslandLayout.layoutContaining(x, z) != l) {
                        continue;
                    }
                    int y = c.topY() + 12;
                    while (y > l.altitude - 160 && !TerrainProbe.solid(x, y, z)) {
                        y--;
                    }
                    tops++;
                    topsIn += y <= c.topY() ? 1 : 0;
                    if (!FrozenIsland.hangingSpire(l, x, z)) {
                        continue;
                    }
                    // The lowest block of the column, under any cave in it.
                    int bottom = l.altitude - 160;
                    while (bottom < y && !TerrainProbe.solid(x, bottom, z)) {
                        bottom++;
                    }
                    bottoms++;
                    bottomsIn += c.bottomFits(bottom) ? 1 : 0;
                }
            }
        }
        assertTrue(tops > 3000, "tops " + tops);
        assertTrue(bottoms > 50, "bottoms " + bottoms);
        assertTrue(topsIn >= tops * 0.99, "tops in the window " + topsIn + " of " + tops);
        assertTrue(bottomsIn >= bottoms * 0.98, "bottoms in the window " + bottomsIn + " of " + bottoms);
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

    /** A chunk mostly on a frozen island's main body, with columns under hanging spires. */
    private static net.minecraft.world.level.ChunkPos frozenChunk() {
        for (IslandLayout l : frozenIslands(Integer.MAX_VALUE)) {
            for (int x = l.centerX - l.baseRadius; x < l.centerX + l.baseRadius; x += 16) {
                for (int z = l.centerZ - l.baseRadius; z < l.centerZ + l.baseRadius; z += 16) {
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
                    if (whole >= 64 && spire >= 4) {
                        return new net.minecraft.world.level.ChunkPos(cx, cz);
                    }
                }
            }
        }
        throw new AssertionError("no chunk mostly on a frozen body with hanging spires");
    }

    private interface ColumnBuilder {
        /** Fills column (x, z) of the chunk; {@code c} is null off every frozen body. */
        void build(net.minecraft.world.level.chunk.ProtoChunk chunk, int x, int z, FrozenIsland.Column c);
    }

    private static final BlockState STONE = Blocks.STONE.defaultBlockState();
    private static final BlockState GRASS = Blocks.GRASS_BLOCK.defaultBlockState();

    /** Stone from {@code from} to {@code to} with grass on top. */
    private static void fill(net.minecraft.world.level.chunk.ProtoChunk chunk, int x, int z, int from, int to) {
        net.minecraft.core.BlockPos.MutableBlockPos p = new net.minecraft.core.BlockPos.MutableBlockPos();
        for (int y = from; y < to; y++) {
            chunk.setBlockState(p.set(x, y, z), STONE, false);
        }
        chunk.setBlockState(p.set(x, to, z), GRASS, false);
    }

    /** Builds a chunk column by column and paints it as buildSurface's last step does. */
    private static net.minecraft.world.level.chunk.ProtoChunk paintChunk(net.minecraft.world.level.ChunkPos pos, ColumnBuilder builder) {
        net.minecraft.world.level.chunk.ProtoChunk chunk = new net.minecraft.world.level.chunk.ProtoChunk(pos,
                net.minecraft.world.level.chunk.UpgradeData.EMPTY,
                net.minecraft.world.level.LevelHeightAccessor.create(TerrainProbe.MIN_Y, TerrainProbe.HEIGHT), plainsOnly(), null);
        for (int dx = 0; dx < 16; dx++) {
            for (int dz = 0; dz < 16; dz++) {
                int x = pos.getMinBlockX() + dx;
                int z = pos.getMinBlockZ() + dz;
                builder.build(chunk, x, z, frozenColumn(x, z));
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
        return chunk;
    }

    /** The frozen main-body column at (x, z), or null. */
    private static FrozenIsland.Column frozenColumn(int x, int z) {
        IslandLayout at = com.skylore.islands.worldgen.IslandLayout.layoutContaining(x, z);
        return at == null || !IslandType.isFrozen(at) ? null : FrozenIsland.column(at, x, z);
    }

    private static BlockState at(net.minecraft.world.level.chunk.ProtoChunk chunk, int x, int y, int z) {
        return chunk.getBlockState(new net.minecraft.core.BlockPos(x, y, z));
    }

    /** Columns at least this thick hold the top layers and a whole icicle with rock between them. */
    private static final int THICK = 16;

    private static boolean thick(FrozenIsland.Column c) {
        return designedTop(c) - c.bottomY() >= THICK;
    }

    /** The designed top of a column: its window's top less the slack. */
    private static int designedTop(FrozenIsland.Column c) {
        return c.topY() - FrozenIsland.TOP_SLACK;
    }

    /**
     * paint starts at the top block the heightmap names and builds icicles up from the lowest solid block: on columns
     * of grass over stone at the island's own top and bottom, the grass and the two layers under it are painted, and a
     * hanging-spire column gets packed ice at its bottom.
     */
    @Test
    void paintTopAndUndersideOfAChunk() {
        net.minecraft.world.level.ChunkPos pos = frozenChunk();
        net.minecraft.world.level.chunk.ProtoChunk chunk = paintChunk(pos, (ch, x, z, c) -> {
            if (c != null) {
                fill(ch, x, z, c.bottomY(), designedTop(c));
            }
        });
        int spires = 0;
        for (int dx = 0; dx < 16; dx++) {
            for (int dz = 0; dz < 16; dz++) {
                int x = pos.getMinBlockX() + dx;
                int z = pos.getMinBlockZ() + dz;
                FrozenIsland.Column c = frozenColumn(x, z);
                if (c == null) {
                    continue;
                }
                if (!thick(c)) {
                    continue;
                }
                IslandLayout l = com.skylore.islands.worldgen.IslandLayout.layoutContaining(x, z);
                String where = x + "," + z;
                int top = designedTop(c);
                assertEquals(FrozenIsland.blockFor(l, x, top, z, 0, -1), at(chunk, x, top, z), "top at " + where);
                assertTrue(at(chunk, x, top + 1, z).isAir(), "above the top at " + where);
                BlockState layer = FrozenIsland.inPocket(l, x, z) ? BLUE : SNOW;
                assertEquals(layer, at(chunk, x, top - 1, z), "layer 1 at " + where);
                assertEquals(SNOW, at(chunk, x, top - 2, z), "layer 2 at " + where);
                assertEquals(STONE, at(chunk, x, top - 3, z), "below the paint at " + where);
                boolean spire = FrozenIsland.hangingSpire(l, x, z);
                for (int h = 0; h < 8; h++) {
                    BlockState want = spire && h < FrozenIsland.ICICLE_HEIGHT ? PACKED : STONE;
                    assertEquals(want, at(chunk, x, c.bottomY() + h, z), "height " + h + " at " + where);
                }
                assertTrue(at(chunk, x, c.bottomY() - 1, z).isAir());
                spires += spire ? 1 : 0;
            }
        }
        assertTrue(spires >= 4, "spire columns " + spires);
    }

    /**
     * A column whose heightmap top belongs to a higher body (a neighbour's overhang, an islet, a bridge) gets no frozen
     * paint: neither the higher body's top and underside nor the frozen body under it.
     */
    @Test
    void higherBodyGetsNoFrozenPaint() {
        net.minecraft.world.level.ChunkPos pos = frozenChunk();
        net.minecraft.world.level.chunk.ProtoChunk chunk = paintChunk(pos, (ch, x, z, c) -> {
            if (c != null) {
                fill(ch, x, z, c.bottomY(), designedTop(c));
                fill(ch, x, z, c.topY() + 4, c.topY() + 8);
            }
        });
        int columns = 0;
        for (int dx = 0; dx < 16; dx++) {
            for (int dz = 0; dz < 16; dz++) {
                int x = pos.getMinBlockX() + dx;
                int z = pos.getMinBlockZ() + dz;
                FrozenIsland.Column c = frozenColumn(x, z);
                if (c == null) {
                    continue;
                }
                String where = x + "," + z;
                for (int y = c.topY() + 4; y < c.topY() + 8; y++) {
                    assertEquals(STONE, at(chunk, x, y, z), "higher body at y " + y + " at " + where);
                }
                assertEquals(GRASS, at(chunk, x, c.topY() + 8, z), "higher body's top at " + where);
                assertEquals(GRASS, at(chunk, x, designedTop(c), z), "frozen top under it at " + where);
                columns++;
            }
        }
        assertTrue(columns >= 64, "columns " + columns);
    }

    /**
     * A thin run of rock over an air gap (a rim lip, a slit, an arch) is not taken for the underside: under a hanging
     * spire, rock over a gap a few blocks under the top keeps its top paint and stays rock below it. And where the
     * body itself is that thin, the icicle stops short of the top layers.
     */
    @Test
    void thinRunIsNotIced() {
        net.minecraft.world.level.ChunkPos pos = frozenChunk();
        // Half the columns get a 6-block run over a gap at the top; the other half are only 5 blocks thick at the bottom.
        net.minecraft.world.level.chunk.ProtoChunk chunk = paintChunk(pos, (ch, x, z, c) -> {
            if (c == null) {
                return;
            }
            if (((x + z) & 1) == 0) {
                if (!thick(c)) {
                    return;
                }
                fill(ch, x, z, c.bottomY(), designedTop(c) - 9);
                fill(ch, x, z, designedTop(c) - 5, designedTop(c));
            } else {
                fill(ch, x, z, c.bottomY(), c.bottomY() + 4);
            }
        });
        int lips = 0;
        int thin = 0;
        for (int dx = 0; dx < 16; dx++) {
            for (int dz = 0; dz < 16; dz++) {
                int x = pos.getMinBlockX() + dx;
                int z = pos.getMinBlockZ() + dz;
                FrozenIsland.Column c = frozenColumn(x, z);
                IslandLayout l = com.skylore.islands.worldgen.IslandLayout.layoutContaining(x, z);
                if (c == null || !FrozenIsland.hangingSpire(l, x, z)) {
                    continue;
                }
                String where = x + "," + z;
                if (((x + z) & 1) == 0) {
                    if (!thick(c)) {
                        continue;
                    }
                    int top = designedTop(c);
                    assertEquals(FrozenIsland.blockFor(l, x, top, z, 0, -1), at(chunk, x, top, z), "lip top at " + where);
                    for (int y = top - 5; y <= top - 3; y++) {
                        assertEquals(STONE, at(chunk, x, y, z), "lip at y " + y + " at " + where);
                    }
                    lips++;
                } else {
                    int top = c.bottomY() + 4;
                    assertEquals(PACKED, at(chunk, x, c.bottomY(), z), "icicle at " + where);
                    assertEquals(PACKED, at(chunk, x, c.bottomY() + 1, z), "icicle at " + where);
                    assertEquals(FrozenIsland.blockFor(l, x, top, z, 0, -1), at(chunk, x, top, z), "thin top at " + where);
                    BlockState layer = FrozenIsland.inPocket(l, x, z) ? BLUE : SNOW;
                    assertEquals(layer, at(chunk, x, top - 1, z), "thin layer 1 at " + where);
                    assertEquals(SNOW, at(chunk, x, top - 2, z), "thin layer 2 at " + where);
                    thin++;
                }
            }
        }
        assertTrue(lips >= 1 && thin >= 1, "lips " + lips + " thin " + thin);
    }
}
