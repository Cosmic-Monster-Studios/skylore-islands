package com.skylore.islands.worldgen;

import com.skylore.islands.config.SkyloreConfig;
import com.skylore.islands.worldgen.IslandFeatures.Type;
import com.skylore.islands.worldgen.density.CellularIslandDensityFunction.IslandLayout;
import com.skylore.islands.worldgen.density.CellularIslandDensityFunction.WaterColumn;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Pond and river water lies open to the sky: no stone sits in the 6 blocks over the level of any pond or river column
 * that holds water, read as the game builds it (noise fill wins over interpolated stone). Run under the default
 * config and the pack's (cell 512, altitude 60-260, radius 65-230).
 *
 * <p>The in-game roofed pond at -1295,2293 (pack config) was not a density fault: the probe there is open. Its lid
 * came from the beardifier, at junctions of trial chambers that had been sunk 71 blocks without them (see
 * {@code StructureJunctionTest}). This test pins the density side: no contribution (another island's body, a
 * satellite, islet, shelf or bridge, the edge ramp or 3D noise) may build ground over feature water.
 */
class OpenWaterTest {

    private static final int PONDS = 60;
    private static final int RIVERS = 20;
    private static final int HEADROOM = 6;

    /** A feature site with the block box that holds all its water columns. */
    private record Site(IslandLayout layout, Type type, int minX, int minZ, int maxX, int maxZ) {
        String where() {
            return type + " in " + minX + "," + minZ + ".." + maxX + "," + maxZ + " on cell " + layout.cellX + "," + layout.cellZ;
        }
    }

    @AfterEach
    void clearConfig() {
        SkyloreConfig.clearTestOverride();
    }

    @Test
    void noGroundOverFeatureWater() {
        check();
    }

    @Test
    void noGroundOverFeatureWaterOnPackConfig() {
        SkyloreConfig.setTestOverride(512, 60, 260, 65, 230);
        check();
    }

    private static List<Site> sitesNearOrigin() {
        TerrainProbe.useSeed(TerrainProbe.SEED + 1);
        TerrainProbe.layoutOfCell(0, 0);
        TerrainProbe.useSeed(TerrainProbe.SEED);
        List<Site> out = new ArrayList<>();
        int ponds = 0;
        int rivers = 0;
        for (int r = 0; r <= 60 && (ponds < PONDS || rivers < RIVERS); r++) {
            for (int cx = -r; cx <= r; cx++) {
                for (int cz = -r; cz <= r; cz++) {
                    if (Math.max(Math.abs(cx), Math.abs(cz)) != r) {
                        continue;
                    }
                    IslandLayout l = TerrainProbe.layoutOfCell(cx, cz);
                    if (l == null) {
                        continue;
                    }
                    double[] s = IslandFeatures.sites(l);
                    for (int o = 0; o < s.length; o += IslandFeatures.STRIDE) {
                        int type = (int) s[o + IslandFeatures.TYPE];
                        if (type == Type.POND.ordinal() && ponds < PONDS) {
                            int bx = (int) s[o + IslandFeatures.HEADING];
                            int bz = (int) s[o + IslandFeatures.EXTRA_B];
                            int reach = (int) Math.ceil(s[o + IslandFeatures.EXTRA_A] * (1.0 + IslandFeatures.POND_WOBBLE)
                                    + IslandFeatures.POND_SHORE_RING) + 1;
                            out.add(new Site(l, Type.POND, bx - reach, bz - reach, bx + reach, bz + reach));
                            ponds++;
                        } else if (type == Type.RIVER.ordinal() && rivers < RIVERS) {
                            double[] d = IslandFeatures.riverData(s, o, IslandFeatures.paths(l));
                            out.add(new Site(l, Type.RIVER, (int) d[IslandFeatures.RD_MIN_X], (int) d[IslandFeatures.RD_MIN_Z],
                                    (int) d[IslandFeatures.RD_MAX_X], (int) d[IslandFeatures.RD_MAX_Z]));
                            rivers++;
                        }
                    }
                }
            }
        }
        assertEquals(PONDS, ponds, "not enough ponds");
        assertEquals(RIVERS, rivers, "not enough rivers");
        return out;
    }

    private static int fill(int x, int y, int z) {
        ChunkGenColumnCache.ensureFor(x, z);
        return ChunkGenColumnCache.basinFill(x, y, z);
    }

    /**
     * Stone in the game: the floor patch, or interpolated stone where noise fill places nothing. Fill wins over
     * stone (NoiseChunkMixin sees null for solid), so fluid, and a river lip's spill, are never ground.
     */
    private static boolean ground(int x, int y, int z) {
        int f = fill(x, y, z);
        return f == ChunkGenColumnCache.FILL_FLOOR || (f == ChunkGenColumnCache.FILL_NONE && TerrainProbe.solid(x, y, z));
    }

    private static void check() {
        int total = 0;
        for (Site site : sitesNearOrigin()) {
            int open = 0;
            for (int x = site.minX; x <= site.maxX; x++) {
                for (int z = site.minZ; z <= site.maxZ; z++) {
                    var warp = com.skylore.islands.worldgen.IslandLayout.warpedPoint(x, z, SkyloreConfig.cellSize());
                    WaterColumn w = IslandFeatures.waterColumn(site.layout, x, z, warp.wx, warp.wz);
                    if (w == null || w.seabedY >= w.waterLevel) {
                        continue;
                    }
                    int level = w.waterLevel;
                    if (fill(x, level, z) == ChunkGenColumnCache.FILL_FLUID) {
                        open++;
                    }
                    for (int y = level + 1; y <= level + HEADROOM; y++) {
                        assertFalse(ground(x, y, z), "ground at y " + y + " over water at level " + level
                                + " at " + x + "," + z + ", " + site.where());
                    }
                }
            }
            assertTrue(open > 0, "no open water to check: " + site.where());
            total += open;
        }
        System.out.println("open-water columns checked: " + total);
    }
}
