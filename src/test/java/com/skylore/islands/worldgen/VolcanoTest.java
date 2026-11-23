package com.skylore.islands.worldgen;

import com.skylore.islands.config.SkyloreConfig;
import com.skylore.islands.worldgen.density.CellularIslandDensityFunction;
import com.skylore.islands.worldgen.density.CellularIslandDensityFunction.IslandLayout;
import com.skylore.islands.worldgen.density.OceanBowlContinentalnessDensityFunction;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class VolcanoTest {
    private static final int HALF = 100;

    @BeforeEach
    void pack() {
        SkyloreConfig.setTestOverride(512, 60, 260, 65, 230);
        TerrainProbe.useSeed(TerrainProbe.SEED);
    }

    @AfterEach
    void reset() {
        SkyloreConfig.clearTestOverride();
        SkyloreConfig.setVolcanoChanceOverride(null);
        TerrainProbe.useSeed(TerrainProbe.SEED);
    }

    private static boolean eligibleIgnoringCap(IslandLayout l) {
        return !l.mega && (l.archetype == 0 || l.archetype == 2 || l.archetype == 3) && l.baseRadius >= 70
                && !(l.cellX == 0 && l.cellZ == 0) && !OceanBowlContinentalnessDensityFunction.isMushroomIsland(l);
    }

    @Test
    void rateIsAboutOneInThirtyOfEligible() {
        int eligible = 0;
        int volcanoes = 0;
        for (int cx = -HALF; cx < HALF; cx++) {
            for (int cz = -HALF; cz < HALF; cz++) {
                IslandLayout l = TerrainProbe.layoutOfCell(cx, cz);
                if (l == null || l.archetype < 0 || !eligibleIgnoringCap(l)) {
                    continue;
                }
                eligible++;
                if (Volcano.isVolcano(l)) {
                    volcanoes++;
                }
            }
        }
        double share = volcanoes / (double) eligible;
        assertTrue(Math.abs(share - 1.0 / 30) <= 0.012, "share " + share + " of " + eligible);
        assertTrue(volcanoes >= 25, "volcanoes " + volcanoes);
    }

    @Test
    void onlyEligibleIslands() {
        for (long salt : new long[] {CellularIslandDensityFunction.OVERWORLD_SALT, CellularIslandDensityFunction.NETHER_SALT}) {
            CellularIslandDensityFunction.setLayoutSalt(salt);
            boolean nether = salt == CellularIslandDensityFunction.NETHER_SALT;
            for (int cx = -HALF; cx < HALF; cx++) {
                for (int cz = -HALF; cz < HALF; cz++) {
                    IslandLayout l = TerrainProbe.layoutOfCell(cx, cz);
                    if (l == null || !Volcano.isVolcano(l)) {
                        continue;
                    }
                    String at = " at cell " + cx + "," + cz;
                    assertFalse(nether, "Nether volcano" + at);
                    assertFalse(l.mega, "mega" + at);
                    assertTrue(l.archetype == 0 || l.archetype == 2 || l.archetype == 3, "archetype " + l.archetype + at);
                    assertTrue(l.baseRadius >= 70, "radius " + l.baseRadius + at);
                    assertFalse(cx == 0 && cz == 0, "spawn island");
                    assertFalse(OceanBowlContinentalnessDensityFunction.isMushroomIsland(l), "mushroom" + at);
                    assertTrue(Volcano.rise(l) >= 15 && Volcano.rise(l) <= 60, "rise " + Volcano.rise(l) + at);
                }
            }
        }
    }

    @Test
    void riseKeepsTheHighestBlockUnderTheWorldTop() {
        for (int cx = -HALF; cx < HALF; cx++) {
            for (int cz = -HALF; cz < HALF; cz++) {
                IslandLayout l = TerrainProbe.layoutOfCell(cx, cz);
                if (l == null || l.archetype < 0 || !Volcano.isVolcano(l)) {
                    continue;
                }
                int height = 34 + (int) ((l.cellHash >> 3) & 15);
                assertTrue(l.altitude + height + Volcano.rise(l) + 8 <= 304 + 1e-9, "too tall at cell " + cx + "," + cz);
            }
        }
        IslandLayout none = TerrainProbe.layoutOfCell(0, 0);
        assertEquals(0.0, Volcano.rise(none), "spawn island has no rise");
    }

    @Test
    void deterministic() {
        int checked = 0;
        for (int cx = -40; cx < 40; cx++) {
            for (int cz = -40; cz < 40; cz++) {
                IslandLayout a = TerrainProbe.layoutOfCell(cx, cz);
                if (a == null || a.archetype < 0) {
                    continue;
                }
                IslandLayout b = new IslandLayout(a.cellX, a.cellZ, a.centerX, a.centerZ, a.altitude, a.baseRadius,
                        a.archetype, a.mega, a.cellHash);
                // Ask the fresh copy twice and the original once, in the opposite order.
                boolean first = Volcano.isVolcano(b);
                assertEquals(first, Volcano.isVolcano(b));
                assertEquals(first, Volcano.isVolcano(a));
                assertEquals(Volcano.rise(a), Volcano.rise(b), 0.0);
                checked++;
            }
        }
        assertTrue(checked > 100);
    }

    @Test
    void zeroChanceDisables() {
        SkyloreConfig.setVolcanoChanceOverride(0);
        for (int cx = -HALF; cx < HALF; cx++) {
            for (int cz = -HALF; cz < HALF; cz++) {
                IslandLayout l = TerrainProbe.layoutOfCell(cx, cz);
                if (l == null) {
                    continue;
                }
                assertFalse(Volcano.isVolcano(l), "volcano at cell " + cx + "," + cz);
                assertEquals(0.0, Volcano.rise(l), 0.0);
            }
        }
    }
}
