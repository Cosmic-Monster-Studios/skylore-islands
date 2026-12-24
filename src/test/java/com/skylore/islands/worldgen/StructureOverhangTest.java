package com.skylore.islands.worldgen;

import com.skylore.islands.config.SkyloreConfig;
import com.skylore.islands.worldgen.density.CellularIslandDensityFunction;
import com.skylore.islands.worldgen.density.CellularIslandDensityFunction.IslandLayout;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * A building at an island's edge keeps the part that hangs over the void. The nearest island centre says nothing about
 * that: at the rim of a big island it often belongs to a small neighbour, which may be too far away or too high.
 */
class StructureOverhangTest {

    /** A void column just past an island's edge. */
    private record Rim(int x, int z, IslandLayout island) {}

    @AfterEach
    void restoreSalt() {
        CellularIslandDensityFunction.setLayoutSalt(CellularIslandDensityFunction.OVERWORLD_SALT);
    }

    @Test
    void buildingsKeepWhatHangsOverTheEdge() {
        List<Rim> rims = rims(12);
        assertTrue(rims.size() > 500, "only " + rims.size() + " rims");
        List<String> cut = new ArrayList<>();
        for (Rim r : rims) {
            if (!StructureIslandPolicy.allowsPlacement(r.x, r.island.altitude + 6, r.z)) {
                cut.add(r.x + " " + r.z + " (island at " + r.island.centerX + " " + r.island.centerZ + ", radius " + r.island.baseRadius + ")");
            }
        }
        assertEquals(0, cut.size(), cut.size() + " of " + rims.size() + " rims cut, first: " + cut.stream().limit(3).toList());
    }

    /** Lamp posts under an island's plug and pieces at vanilla heights still go. */
    @Test
    void whatHangsFarBelowEveryIslandIsStillStripped() {
        for (Rim r : rims(12)) {
            int y = SkyloreConfig.minIslandAltitude() - StructureIslandPolicy.SURFACE_SLACK - 1;
            assertFalse(StructureIslandPolicy.allowsPlacement(r.x, y, r.z), "kept at " + r.x + " " + y + " " + r.z);
        }
    }

    /** What a column answered in one world, or in the Overworld, says nothing about the next world, or the Nether. */
    @Test
    void anotherWorldOrDimensionStartsFresh() throws Exception {
        List<Rim> rims = rims(12);
        for (Rim r : rims) {
            StructureIslandPolicy.allowsPlacement(r.x, r.island.altitude + 6, r.z);
        }
        CellularIslandDensityFunction.setLayoutSalt(CellularIslandDensityFunction.NETHER_SALT);
        assertEquals(onFreshThread(rims, CellularIslandDensityFunction.NETHER_SALT), answers(rims), "Nether after the Overworld");
        TerrainProbe.useSeed(TerrainProbe.SEED + 1);
        assertEquals(onFreshThread(rims, CellularIslandDensityFunction.OVERWORLD_SALT), answers(rims), "second world after the first");
    }

    private static List<Boolean> answers(List<Rim> rims) {
        return rims.stream().map(r -> StructureIslandPolicy.allowsPlacement(r.x, r.island.altitude + 6, r.z)).toList();
    }

    /** The same questions with nothing remembered: every cache of the policy belongs to its thread. */
    private static List<Boolean> onFreshThread(List<Rim> rims, long salt) throws Exception {
        java.util.concurrent.FutureTask<List<Boolean>> task = new java.util.concurrent.FutureTask<>(() -> {
            CellularIslandDensityFunction.setLayoutSalt(salt);
            return answers(rims);
        });
        Thread thread = new Thread(task);
        thread.start();
        return task.get();
    }

    /** Walks out from the middle of each island in sixteen directions and takes the column {@code past} blocks off its edge. */
    private static List<Rim> rims(int past) {
        TerrainProbe.useSeed(TerrainProbe.SEED);
        List<Rim> rims = new ArrayList<>();
        for (int cx = -8; cx <= 8; cx++) {
            for (int cz = -8; cz <= 8; cz++) {
                IslandLayout l = TerrainProbe.layoutOfCell(cx, cz);
                if (l == null) {
                    continue;
                }
                long[] c = com.skylore.islands.worldgen.IslandLayout.unwarp(l.centerX, l.centerZ);
                for (int i = 0; i < 16; i++) {
                    double dx = Math.cos(i * Math.PI / 8);
                    double dz = Math.sin(i * Math.PI / 8);
                    int edge = 0;
                    for (int d = 0; d <= l.baseRadius * 2; d += 4) {
                        if (CellularIslandDensityFunction.layoutContaining((int) (c[0] + dx * d), (int) (c[1] + dz * d)) == l) {
                            edge = d;
                        }
                    }
                    int x = (int) (c[0] + dx * (edge + past));
                    int z = (int) (c[1] + dz * (edge + past));
                    if (edge > 0 && CellularIslandDensityFunction.layoutContaining(x, z) == null) {
                        rims.add(new Rim(x, z, l));
                    }
                }
            }
        }
        return rims;
    }
}
