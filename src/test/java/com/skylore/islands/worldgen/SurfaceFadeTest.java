package com.skylore.islands.worldgen;

import com.skylore.islands.config.SkyloreConfig;
import com.skylore.islands.worldgen.density.CellularIslandDensityFunction.IslandLayout;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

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
                // The rim (normDist 0.9 and over) is thin enough for this window to reach the underside; noRimChips covers it.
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
     * No floating chips on steep rim walls: over 16 plain land islands, blocks with air under them and 2 under and
     * ground within 6 under that, in the top 6 blocks of a rim column (own normDist 0.85 to 1). At most 3 on any
     * island, and none on at least 14.
     */
    @Test
    void noRimChips() {
        TerrainProbe.useSeed(TerrainProbe.SEED);
        List<IslandLayout> islands = new ArrayList<>();
        for (int r = 0; r <= 40 && islands.size() < 16; r++) {
            for (int cx = -r; cx <= r && islands.size() < 16; cx++) {
                for (int cz = -r; cz <= r && islands.size() < 16; cz++) {
                    if (Math.max(Math.abs(cx), Math.abs(cz)) != r) {
                        continue;
                    }
                    IslandLayout l = TerrainProbe.layoutOfCell(cx, cz);
                    if (l != null && !l.mega && l.baseRadius >= 90 && (l.archetype == 0 || l.archetype == 2 || l.archetype == 3)) {
                        islands.add(l);
                    }
                }
            }
        }
        assertEquals(16, islands.size(), "not enough plain land islands");
        int clean = 0;
        int worst = 0;
        StringBuilder report = new StringBuilder();
        for (IslandLayout l : islands) {
            int chips = rimChips(l);
            report.append(String.format("  %d,%d r%d a%d: %d%n", l.centerX, l.centerZ, l.baseRadius, l.archetype, chips));
            if (chips == 0) {
                clean++;
            }
            worst = Math.max(worst, chips);
        }
        System.out.print("rim chips per island:\n" + report);
        assertTrue(worst <= 3, "an island has " + worst + " rim chips:\n" + report);
        assertTrue(clean >= 14, "only " + clean + " of 16 islands have no rim chips:\n" + report);
    }

    private static int rimChips(IslandLayout l) {
        int reach = (int) Math.ceil(l.baseRadius * com.skylore.islands.worldgen.IslandLayout.MAX_SHAPE_SCALE) + 4;
        int chips = 0;
        for (int x = l.centerX - reach; x <= l.centerX + reach; x++) {
            for (int z = l.centerZ - reach; z <= l.centerZ + reach; z++) {
                IslandVolume.ColumnContrib c = ownContrib(l, x, z);
                if (c == null || !c.onBody || c.normDist < 0.85) {
                    continue;
                }
                int from = IslandVolume.solidTopY(x, z);
                if (from == Integer.MIN_VALUE) {
                    continue;
                }
                int top = Integer.MIN_VALUE;
                for (int y = Math.min(from, TerrainProbe.MAX_Y - 1); y >= TerrainProbe.MIN_Y; y--) {
                    if (TerrainProbe.solid(x, y, z)) {
                        top = y;
                        break;
                    }
                }
                if (top == Integer.MIN_VALUE) {
                    continue;
                }
                // A chip floats over ground: air under it for 2 blocks, then ground within 6 blocks under it. The
                // island's own underside (nothing below) is not a chip; rim columns are thin enough to reach it.
                for (int y = top; y > top - 6; y--) {
                    if (TerrainProbe.solid(x, y, z) && !TerrainProbe.solid(x, y - 1, z) && !TerrainProbe.solid(x, y - 2, z)
                            && groundUnder(x, y - 3, z)) {
                        chips++;
                    }
                }
            }
        }
        return chips;
    }

    private static boolean groundUnder(int x, int y, int z) {
        for (int d = 0; d < 6; d++) {
            if (TerrainProbe.solid(x, y - d, z)) {
                return true;
            }
        }
        return false;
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
