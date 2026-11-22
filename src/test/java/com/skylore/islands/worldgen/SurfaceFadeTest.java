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
            IslandVolume.ColumnDensity col = IslandVolume.columnDensityAt(x, l.centerZ, SkyloreConfig.cellSize(),
                    SkyloreConfig.minIslandAltitude(), SkyloreConfig.maxIslandAltitude(),
                    SkyloreConfig.minIslandRadius(), SkyloreConfig.maxIslandRadius());
            if (!col.active || col.contribCount == 0 || !col.contribs[0].onBody || col.contribs[0].normDist >= 0.9) {
                continue;
            }
            IslandVolume.ColumnContrib c = col.contribs[0];
            int y = TerrainProbe.surfaceY(x, l.centerZ);
            if (y == Integer.MIN_VALUE) {
                continue;
            }
            total++;
            if (Math.abs(y - (c.altitude + c.topThickness)) <= 2) {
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
}
