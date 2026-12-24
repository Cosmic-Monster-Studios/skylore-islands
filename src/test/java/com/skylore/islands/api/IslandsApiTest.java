package com.skylore.islands.api;

import com.skylore.islands.config.SkyloreConfig;
import com.skylore.islands.worldgen.IslandLayout;
import com.skylore.islands.worldgen.TerrainProbe;
import com.skylore.islands.worldgen.density.CellularIslandDensityFunction;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

class IslandsApiTest {

    private static IslandCell gridCell(int x, int z) {
        int[] cell = IslandLayout.cellOfWarped(x, z, SkyloreConfig.cellSize());
        return new IslandCell(cell[0], cell[1]);
    }

    /** The far ends of a big island lie in the grid cells around its own, and are still that island. */
    @Test
    void landNamesItsOwnIslandOutsideItsGridCell() {
        TerrainProbe.useSeed(TerrainProbe.SEED);
        CellularIslandDensityFunction.IslandLayout island = TerrainProbe.findLayout(i -> i.mega, 40);
        assertNotNull(island);
        IslandCell own = new IslandCell(island.cellX, island.cellZ);
        int outside = 0;
        for (int dx = -island.baseRadius; dx <= island.baseRadius; dx += 16) {
            for (int dz = -island.baseRadius; dz <= island.baseRadius; dz += 16) {
                int x = island.centerX + dx;
                int z = island.centerZ + dz;
                CellularIslandDensityFunction.IslandLayout land = IslandLayout.layoutContaining(x, z);
                if (land == null || land.cellX != island.cellX || land.cellZ != island.cellZ) {
                    continue;
                }
                assertEquals(Optional.of(own), IslandsApi.islandAt(x, z), "land at " + x + ", " + z);
                if (!own.equals(gridCell(x, z))) {
                    outside++;
                }
            }
        }
        assertTrue(outside > 20, "this island hardly leaves its grid cell (" + outside + "), so the test shows nothing");
    }

    @Test
    void theVoidBelongsToNoIsland() {
        TerrainProbe.useSeed(TerrainProbe.SEED);
        int checked = 0;
        for (int x = -2000; x <= 2000; x += 97) {
            for (int z = -2000; z <= 2000; z += 97) {
                if (IslandLayout.layoutContaining(x, z) == null) {
                    assertEquals(Optional.empty(), IslandsApi.islandAt(x, z), "void at " + x + ", " + z);
                    checked++;
                }
            }
        }
        assertTrue(checked > 100);
    }
}
