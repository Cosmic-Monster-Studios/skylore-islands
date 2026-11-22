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

    private static double raw(int x, int y, int z) {
        return TerrainProbe.corner(x, y, z);
    }

    @Test
    void densityAtCornersEqualsRawCompute() {
        TerrainProbe.useSeed(TerrainProbe.SEED);
        IslandLayout l = TerrainProbe.findLayout(i -> i.archetype == 0 && !i.mega, 40);
        assertNotNull(l);
        int[][] corners = {
                {l.centerX - l.centerX % 4, 72, l.centerZ - l.centerZ % 4},
                {-4, -64, -8},
                {-100, 40, -60},
                {-652, 104, 860},
        };
        for (int[] c : corners) {
            assertEquals(IslandVolume.compute(c[0], c[1], c[2], com.skylore.islands.config.SkyloreConfig.cellSize(),
                            com.skylore.islands.config.SkyloreConfig.minIslandAltitude(), com.skylore.islands.config.SkyloreConfig.maxIslandAltitude(),
                            com.skylore.islands.config.SkyloreConfig.minIslandRadius(), com.skylore.islands.config.SkyloreConfig.maxIslandRadius()),
                    TerrainProbe.density(c[0], c[1], c[2]), 1e-12, "corner " + java.util.Arrays.toString(c));
        }
    }

    @Test
    void densityAtCellCentreIsMeanOfEightCorners() {
        TerrainProbe.useSeed(TerrainProbe.SEED);
        IslandLayout l = TerrainProbe.findLayout(i -> i.archetype == 0 && !i.mega, 40);
        assertNotNull(l);
        int bx = Math.floorDiv(l.centerX, 4) * 4;
        int bz = Math.floorDiv(l.centerZ, 4) * 4;
        // y base on the 8-grid anchored at -64; the last two cells are negative-coordinate cells.
        int[][] cells = {{bx, l.altitude - Math.floorMod(l.altitude + 64, 8), bz}, {-4, -8, -4}, {-104, 32, -60}};
        for (int[] c : cells) {
            double sum = 0;
            for (int dx = 0; dx <= 4; dx += 4) {
                for (int dy = 0; dy <= 8; dy += 8) {
                    for (int dz = 0; dz <= 4; dz += 4) {
                        sum += raw(c[0] + dx, c[1] + dy, c[2] + dz);
                    }
                }
            }
            assertEquals(sum / 8.0, TerrainProbe.density(c[0] + 2, c[1] + 4, c[2] + 2), 1e-9, "cell " + java.util.Arrays.toString(c));
        }
    }
}
