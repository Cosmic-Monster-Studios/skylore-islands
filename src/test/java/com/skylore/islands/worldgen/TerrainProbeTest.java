package com.skylore.islands.worldgen;

import com.skylore.islands.worldgen.density.CellularIslandDensityFunction.IslandLayout;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class TerrainProbeTest {

    @Test
    void surfaceSnapsToEightToday() {
        TerrainProbe.useSeed(TerrainProbe.SEED);
        IslandLayout l = TerrainProbe.findLayout(
                i -> i.archetype == 0 && !i.mega && i.baseRadius >= 90 && !IslandVolume.islandHasRiver(i), 40);
        assertNotNull(l, "no plain archetype-0 island found");
        int total = 0;
        int snapped = 0;
        int solidCount = 0;
        for (int d = 0; d <= l.baseRadius; d += 2) {
            int y = TerrainProbe.surfaceY(l.centerX + d, l.centerZ);
            if (y == Integer.MIN_VALUE) {
                continue;
            }
            solidCount++;
            total++;
            int m = Math.floorMod(y, 8);
            if (m == 0 || m == 1) {
                snapped++;
            }
        }
        assertTrue(solidCount > 10, "transect barely hit land: " + solidCount);
        double fraction = snapped / (double) total;
        System.out.printf("snap fraction %.3f (%d/%d) at island %d,%d r=%d%n", fraction, snapped, total, l.centerX, l.centerZ, l.baseRadius);
        assertTrue(fraction >= 0.60, "expected surfaces to snap to 8 today, got " + fraction);
    }

    @Test
    void probeIsDeterministic() {
        TerrainProbe.useSeed(TerrainProbe.SEED);
        assertEquals(TerrainProbe.density(10, 70, 10), TerrainProbe.density(10, 70, 10));
    }
}
