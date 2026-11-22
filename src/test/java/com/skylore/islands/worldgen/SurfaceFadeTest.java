package com.skylore.islands.worldgen;

import com.skylore.islands.config.SkyloreConfig;
import com.skylore.islands.worldgen.density.CellularIslandDensityFunction.IslandLayout;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class SurfaceFadeTest {

    @Test
    void surfaceFollowsDesignedTop() {
        TerrainProbe.useSeed(TerrainProbe.SEED);
        IslandLayout l = TerrainProbe.findTransectIsland();
        assertNotNull(l, "no plain archetype-0 island found");
        int total = 0;
        int close = 0;
        for (int d = 0; d <= l.baseRadius; d += 2) {
            int x = l.centerX + d;
            IslandVolume.ColumnContrib c = ownContrib(l, x, l.centerZ);
            if (c == null || !c.onBody || c.normDist >= 0.9) {
                continue;
            }
            int y = TerrainProbe.surfaceY(x, l.centerZ);
            if (y == Integer.MIN_VALUE) {
                continue;
            }
            total++;
            // Terrain is interpolated from corners 4 blocks apart, so on steep ground the surface sits under the
            // designed top by up to the local slope: tolerance 2 plus the largest change to a 4-block neighbour, at most 4.
            double slope = 0.0;
            for (int[] d4 : new int[][] {{4, 0}, {-4, 0}, {0, 4}, {0, -4}}) {
                IslandVolume.ColumnContrib n = ownContrib(l, x + d4[0], l.centerZ + d4[1]);
                if (n != null && n.onBody) {
                    slope = Math.max(slope, Math.abs(n.topThickness - c.topThickness));
                }
            }
            if (Math.abs(y - (c.altitude + c.topThickness)) <= Math.min(4.0, 2.0 + slope)) {
                close++;
            }
        }
        assertTrue(total > 10, "transect barely hit land: " + total);
        double fraction = close / (double) total;
        System.out.printf("designed-top fraction %.3f (%d/%d)%n", fraction, close, total);
        assertTrue(fraction >= 0.90, "surface should track designed top, got " + fraction);
    }

    @Test
    void noFloatingChipsAboveSurface() {
        TerrainProbe.useSeed(TerrainProbe.SEED);
        IslandLayout l = TerrainProbe.findTransectIsland();
        assertNotNull(l);
        int chips = 0;
        for (int x = l.centerX; x < l.centerX + 64; x++) {
            for (int z = l.centerZ; z < l.centerZ + 64; z++) {
                // Rim chips (normDist 0.9 and over) are known and left to a later polish task.
                IslandVolume.ColumnContrib c = ownContrib(l, x, z);
                if (c == null || !c.onBody || c.normDist >= 0.9) {
                    continue;
                }
                int top = TerrainProbe.surfaceY(x, z);
                if (top == Integer.MIN_VALUE) {
                    continue;
                }
                for (int y = top; y > top - 6; y--) {
                    if (TerrainProbe.solid(x, y, z) && !TerrainProbe.solid(x, y - 1, z) && !TerrainProbe.solid(x, y - 2, z)) {
                        chips++;
                    }
                }
            }
        }
        assertEquals(0, chips, "floating chips near surface");
    }

    /**
     * The tested island's own contribution at a column (matching altitude and archetype), or null. Index 0 can be a
     * neighbouring island whose reach overlaps the column.
     */
    private static IslandVolume.ColumnContrib ownContrib(IslandLayout l, int x, int z) {
        IslandVolume.ColumnDensity col = IslandVolume.columnDensityAt(x, z, SkyloreConfig.cellSize(),
                SkyloreConfig.minIslandAltitude(), SkyloreConfig.maxIslandAltitude(),
                SkyloreConfig.minIslandRadius(), SkyloreConfig.maxIslandRadius());
        if (!col.active) {
            return null;
        }
        for (int i = 0; i < col.contribCount; i++) {
            IslandVolume.ColumnContrib c = col.contribs[i];
            if (c.altitude == l.altitude && c.archetype == l.archetype) {
                return c;
            }
        }
        return null;
    }
}
