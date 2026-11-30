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
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class VolcanoSurfaceTest {
    private static final int HALF = 100;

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

    private static List<IslandLayout> volcanoes(int max) {
        List<IslandLayout> out = new ArrayList<>();
        for (int cx = -HALF; cx < HALF && out.size() < max; cx++) {
            for (int cz = -HALF; cz < HALF && out.size() < max; cz++) {
                IslandLayout l = TerrainProbe.layoutOfCell(cx, cz);
                if (l != null && l.archetype >= 0 && Volcano.isVolcano(l)) {
                    out.add(l);
                }
            }
        }
        return out;
    }

    /** Body columns as {x, z, normDist, craterNorm at this angle}. */
    private static List<double[]> body(IslandLayout l) {
        List<double[]> cols = new ArrayList<>();
        for (int x = l.centerX - l.baseRadius - 4; x <= l.centerX + l.baseRadius + 4; x++) {
            for (int z = l.centerZ - l.baseRadius - 4; z <= l.centerZ + l.baseRadius + 4; z++) {
                double n = Volcano.coneNorm(l, x, z);
                if (n >= 0.0) {
                    cols.add(new double[] {x, z, n, Volcano.craterNorm(l, Volcano.coneAngle(l, x, z))});
                }
            }
        }
        return cols;
    }

    private static boolean isRock(BlockState s) {
        return s == Blocks.SMOOTH_BASALT.defaultBlockState() || s == Blocks.BASALT.defaultBlockState()
                || s == Blocks.MAGMA_BLOCK.defaultBlockState() || s == VolcanoSurface.blackSand();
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
     * paint starts at the top block the heightmap names (getHeight is the top block's Y, not the first air above it):
     * on a chunk of grass over stone on the upper cone, the grass itself is painted, the layers under it follow, and
     * nothing above the old top is touched.
     */
    @Test
    void paintStartsAtTheTopBlock() {
        IslandLayout l = volcanoes(5).get(4);
        long[] col = com.skylore.islands.worldgen.IslandLayout.unwarp(l.centerX + 0.35 * l.baseRadius, l.centerZ);
        net.minecraft.world.level.ChunkPos pos = new net.minecraft.world.level.ChunkPos(
                Math.floorDiv((int) col[0], 16), Math.floorDiv((int) col[1], 16));
        net.minecraft.world.level.chunk.ProtoChunk chunk = new net.minecraft.world.level.chunk.ProtoChunk(pos,
                net.minecraft.world.level.chunk.UpgradeData.EMPTY,
                net.minecraft.world.level.LevelHeightAccessor.create(TerrainProbe.MIN_Y, TerrainProbe.HEIGHT), plainsOnly(), null);
        int top = 200;
        net.minecraft.core.BlockPos.MutableBlockPos p = new net.minecraft.core.BlockPos.MutableBlockPos();
        for (int dx = 0; dx < 16; dx++) {
            for (int dz = 0; dz < 16; dz++) {
                for (int y = top - 8; y < top; y++) {
                    chunk.setBlockState(p.set(pos.getMinBlockX() + dx, y, pos.getMinBlockZ() + dz), Blocks.STONE.defaultBlockState(), false);
                }
                chunk.setBlockState(p.set(pos.getMinBlockX() + dx, top, pos.getMinBlockZ() + dz), Blocks.GRASS_BLOCK.defaultBlockState(), false);
            }
        }
        assertEquals(top, chunk.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.WORLD_SURFACE_WG,
                pos.getMinBlockX(), pos.getMinBlockZ()), "getHeight names the top block");
        // No datapack is loaded here, so bind the two block tags paint reads as natural ground, and unbind them after.
        @SuppressWarnings("unchecked")
        net.minecraft.core.MappedRegistry<net.minecraft.world.level.block.Block> blocks =
                (net.minecraft.core.MappedRegistry<net.minecraft.world.level.block.Block>) net.minecraft.core.registries.BuiltInRegistries.BLOCK;
        blocks.bindTags(java.util.Map.of(
                net.minecraft.tags.BlockTags.DIRT, List.of(Blocks.GRASS_BLOCK.builtInRegistryHolder(), Blocks.DIRT.builtInRegistryHolder()),
                net.minecraft.tags.BlockTags.BASE_STONE_OVERWORLD, List.of(Blocks.STONE.builtInRegistryHolder())));
        try {
            VolcanoSurface.paint(chunk);
        } finally {
            blocks.resetTags();
        }
        int checked = 0;
        for (int dx = 0; dx < 16; dx++) {
            for (int dz = 0; dz < 16; dz++) {
                int x = pos.getMinBlockX() + dx;
                int z = pos.getMinBlockZ() + dz;
                IslandLayout at = com.skylore.islands.worldgen.IslandLayout.layoutContaining(x, z);
                BlockState want = at == null ? null : VolcanoSurface.blockFor(at, x, z, 0);
                if (want == null) {
                    continue;
                }
                String where = x + "," + z;
                assertEquals(want, chunk.getBlockState(p.set(x, top, z)), "top block at " + where);
                assertTrue(chunk.getBlockState(p.set(x, top + 1, z)).isAir(), "above the top at " + where);
                BlockState under = VolcanoSurface.blockFor(at, x, z, 1);
                for (int d = 1; d < 4; d++) {
                    assertEquals(under, chunk.getBlockState(p.set(x, top - d, z)), "layer " + d + " at " + where);
                }
                assertEquals(Blocks.STONE.defaultBlockState(), chunk.getBlockState(p.set(x, top - 4, z)), "below the paint at " + where);
                checked++;
            }
        }
        assertTrue(checked >= 128, "painted columns " + checked + " in chunk " + pos);
    }

    @Test
    void upperConeIsRock() {
        List<IslandLayout> list = volcanoes(5);
        assertEquals(5, list.size());
        for (IslandLayout l : list) {
            int total = 0;
            int smooth = 0;
            int basalt = 0;
            int sand = 0;
            for (double[] c : body(l)) {
                if (c[2] < c[3] || c[2] > 0.5) {
                    continue;
                }
                BlockState s = VolcanoSurface.blockFor(l, (int) c[0], (int) c[1], 0);
                assertNotNull(s, "upper cone column left as grass");
                assertTrue(isRock(s), "not rock: " + s);
                total++;
                if (s == Blocks.SMOOTH_BASALT.defaultBlockState()) {
                    smooth++;
                } else if (s == Blocks.BASALT.defaultBlockState()) {
                    basalt++;
                } else if (s == VolcanoSurface.blackSand()) {
                    sand++;
                }
            }
            assertTrue(smooth >= 0.10 * total, "smooth basalt " + smooth + "/" + total);
            assertTrue(basalt >= 0.10 * total, "basalt " + basalt + "/" + total);
            assertTrue(sand >= 0.10 * total, "black sand " + sand + "/" + total);
            System.out.printf("palette cell %d,%d: smooth %.1f%% basalt %.1f%% sand %.1f%%%n", l.cellX, l.cellZ,
                    100.0 * smooth / total, 100.0 * basalt / total, 100.0 * sand / total);
        }
    }

    @Test
    void footStaysGrass() {
        for (IslandLayout l : volcanoes(5)) {
            int total = 0;
            int left = 0;
            for (double[] c : body(l)) {
                int x = (int) c[0];
                int z = (int) c[1];
                if (c[2] <= 0.75 || VolcanoSurface.onStreak(l, x, z)) {
                    continue;
                }
                total++;
                if (VolcanoSurface.blockFor(l, x, z, 0) == null) {
                    left++;
                }
            }
            assertTrue(total > 0);
            assertTrue(left >= 0.9 * total, "grass " + left + "/" + total);
        }
    }

    @Test
    void magmaRingsCrater() {
        for (IslandLayout l : volcanoes(5)) {
            int band = 0;
            int magma = 0;
            for (double[] c : body(l)) {
                BlockState s = VolcanoSurface.blockFor(l, (int) c[0], (int) c[1], 0);
                boolean inBand = c[2] >= c[3] && c[2] <= 1.4 * c[3];
                if (s == Blocks.MAGMA_BLOCK.defaultBlockState()) {
                    assertTrue(inBand, "magma outside the crater band at n=" + c[2]);
                    magma++;
                }
                if (inBand) {
                    band++;
                }
            }
            assertTrue(magma >= 0.15 * band, "magma " + magma + "/" + band);
            System.out.printf("magma share cell %d,%d: %.1f%%%n", l.cellX, l.cellZ, 100.0 * magma / band);
        }
    }

    @Test
    void streaksRunDownhill() {
        for (IslandLayout l : volcanoes(5)) {
            int count = VolcanoSurface.streakCount(l);
            assertTrue(count >= 3 && count <= 5, "streak count " + count);
            boolean[] reachesFoot = new boolean[count];
            boolean[] atRim = new boolean[count];
            for (double[] c : body(l)) {
                int x = (int) c[0];
                int z = (int) c[1];
                int i = VolcanoSurface.streakAt(l, x, z);
                if (i < 0) {
                    continue;
                }
                BlockState s = VolcanoSurface.blockFor(l, x, z, 0);
                boolean magma = s == Blocks.MAGMA_BLOCK.defaultBlockState();
                if (!magma) {
                    assertTrue(s == Blocks.BASALT.defaultBlockState() || s == Blocks.SMOOTH_BASALT.defaultBlockState(),
                            "streak top " + s);
                }
                if (c[2] >= 0.8) {
                    reachesFoot[i] = true;
                }
                if (c[2] <= 1.5 * c[3]) {
                    atRim[i] = true;
                }
            }
            for (int i = 0; i < count; i++) {
                assertTrue(reachesFoot[i], "streak " + i + " stops short of n=0.8");
                assertTrue(atRim[i], "streak " + i + " does not start at the rim");
            }
        }
    }

    @Test
    void paintIsPerColumn() {
        IslandLayout l = volcanoes(1).get(0);
        List<int[]> cols = new ArrayList<>();
        for (double[] c : body(l)) {
            cols.add(new int[] {(int) c[0], (int) c[1]});
        }
        List<BlockState> forward = new ArrayList<>();
        for (int[] c : cols) {
            for (int d = 0; d < 5; d++) {
                forward.add(VolcanoSurface.blockFor(l, c[0], c[1], d));
            }
        }
        int k = forward.size();
        for (int i = cols.size() - 1; i >= 0; i--) {
            for (int d = 4; d >= 0; d--) {
                k--;
                assertEquals(forward.get(k), VolcanoSurface.blockFor(l, cols.get(i)[0], cols.get(i)[1], d));
            }
        }
        // Same answer after the warp cache holds some other column.
        int[] a = cols.get(cols.size() / 2);
        BlockState first = VolcanoSurface.blockFor(l, a[0], a[1], 0);
        VolcanoSurface.blockFor(l, a[0] + 500, a[1], 0);
        assertEquals(first, VolcanoSurface.blockFor(l, a[0], a[1], 0));
        // Below the top, black sand reads as smooth basalt.
        for (int[] c : cols) {
            for (int d = 1; d < 4; d++) {
                assertFalse(VolcanoSurface.blockFor(l, c[0], c[1], d) == VolcanoSurface.blackSand()
                        && VolcanoSurface.blackSand() != Blocks.SMOOTH_BASALT.defaultBlockState());
            }
        }
        assertNull(VolcanoSurface.blockFor(l, a[0], a[1], 4));
    }

    @Test
    void paintOnlyOnConeBody() {
        for (IslandLayout l : volcanoes(5)) {
            assertTrue(l.islets.length > 0 && l.satellites.length > 0);
            int offBody = 0;
            int reach = (int) (1.8 * l.baseRadius);
            for (int x = l.centerX - reach; x <= l.centerX + reach; x += 2) {
                for (int z = l.centerZ - reach; z <= l.centerZ + reach; z += 2) {
                    var w = com.skylore.islands.worldgen.IslandLayout.warpedPoint(x, z, SkyloreConfig.cellSize());
                    if (!onIsletOrSatellite(l, w.wx, w.wz)) {
                        continue;
                    }
                    if (Volcano.coneNorm(l, x, z) < 0.0) {
                        assertNull(VolcanoSurface.blockFor(l, x, z, 0), "islet or satellite column painted");
                        assertFalse(Volcano.onConeBody(l, x, z));
                        offBody++;
                    }
                }
            }
            assertTrue(offBody > 0, "no islet or satellite columns found");
        }
        Set<Long> seen = new HashSet<>();
        int checked = 0;
        for (int cx = -20; cx < 20; cx++) {
            for (int cz = -20; cz < 20; cz++) {
                IslandLayout l = TerrainProbe.layoutOfCell(cx, cz);
                if (l == null || l.archetype < 0 || Volcano.isVolcano(l) || !seen.add(l.cellHash)) {
                    continue;
                }
                for (int d = 0; d < 4; d++) {
                    assertNull(VolcanoSurface.blockFor(l, l.centerX, l.centerZ, d));
                    assertNull(VolcanoSurface.blockFor(l, l.centerX + 5, l.centerZ - 7, d));
                }
                assertFalse(Volcano.onConeBody(l, l.centerX, l.centerZ));
                checked++;
            }
        }
        assertTrue(checked > 50);
    }

    private static boolean onIsletOrSatellite(IslandLayout l, double wx, double wz) {
        int is = com.skylore.islands.worldgen.IslandLayout.ISLET_STRIDE;
        for (int i = 0; i + 2 < l.islets.length; i += is) {
            if (Math.hypot(wx - l.islets[i], wz - l.islets[i + 1]) < l.islets[i + 2]) {
                return true;
            }
        }
        int ss = com.skylore.islands.worldgen.IslandLayout.SATELLITE_STRIDE;
        for (int i = 0; i + 2 < l.satellites.length; i += ss) {
            if (Math.hypot(wx - l.satellites[i], wz - l.satellites[i + 1]) < l.satellites[i + 2]) {
                return true;
            }
        }
        return false;
    }

    @Test
    void blackSandFallsBack() {
        assertEquals(Blocks.BLACKSTONE.defaultBlockState(), VolcanoSurface.blackSand());
    }
}
