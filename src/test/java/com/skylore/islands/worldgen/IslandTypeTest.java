package com.skylore.islands.worldgen;

import com.skylore.islands.config.SkyloreConfig;
import com.skylore.islands.worldgen.density.CellularIslandDensityFunction;
import com.skylore.islands.worldgen.density.CellularIslandDensityFunction.IslandLayout;
import com.skylore.islands.worldgen.density.OceanBowlContinentalnessDensityFunction;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class IslandTypeTest {
    private static final int HALF = 100;
    private static final int[] TYPES = {IslandType.SHATTERED, IslandType.SPIRE, IslandType.GEODE, IslandType.FROZEN};

    @BeforeEach
    void pack() {
        SkyloreConfig.setTestOverride(512, 60, 260, 65, 230);
        TerrainProbe.useSeed(TerrainProbe.SEED);
    }

    @AfterEach
    void reset() {
        SkyloreConfig.clearTestOverride();
        for (int type : TYPES) {
            SkyloreConfig.setIslandTypeChanceOverride(type, null);
        }
        TerrainProbe.useSeed(TerrainProbe.SEED);
    }

    private static boolean regular(IslandLayout l) {
        return l != null && l.archetype >= 0 && !l.mega && (l.archetype == 0 || l.archetype == 2 || l.archetype == 3)
                && !(l.cellX == 0 && l.cellZ == 0) && !OceanBowlContinentalnessDensityFunction.isMushroomIsland(l);
    }

    private static List<IslandLayout> regularLayouts() {
        List<IslandLayout> out = new ArrayList<>();
        for (int cx = -HALF; cx < HALF; cx++) {
            for (int cz = -HALF; cz < HALF; cz++) {
                IslandLayout l = TerrainProbe.layoutOfCell(cx, cz);
                if (regular(l)) {
                    out.add(l);
                }
            }
        }
        return out;
    }

    @Test
    void fourTypesTogetherAboutOneInSixteen() {
        int[] count = new int[5];
        List<IslandLayout> all = regularLayouts();
        for (IslandLayout l : all) {
            count[IslandType.of(l)]++;
        }
        int typed = count[1] + count[2] + count[3] + count[4];
        double share = typed / (double) all.size();
        assertTrue(Math.abs(share - 1.0 / 16) <= 0.01, "share " + share + " of " + all.size() + " counts " + java.util.Arrays.toString(count));
        for (int type : TYPES) {
            assertTrue(count[type] >= 20, IslandType.name(type) + " islands " + count[type]);
        }
    }

    @Test
    void onlyEligibleIslands() {
        for (long salt : new long[] {CellularIslandDensityFunction.OVERWORLD_SALT, CellularIslandDensityFunction.NETHER_SALT}) {
            CellularIslandDensityFunction.setLayoutSalt(salt);
            boolean nether = salt == CellularIslandDensityFunction.NETHER_SALT;
            for (int cx = -HALF; cx < HALF; cx++) {
                for (int cz = -HALF; cz < HALF; cz++) {
                    IslandLayout l = TerrainProbe.layoutOfCell(cx, cz);
                    if (l == null) {
                        continue;
                    }
                    int type = IslandType.of(l);
                    if (type == IslandType.NONE) {
                        continue;
                    }
                    String at = " at cell " + cx + "," + cz + " type " + IslandType.name(type);
                    assertFalse(nether, "Nether island" + at);
                    assertFalse(l.mega, "mega" + at);
                    assertTrue(l.archetype == 0 || l.archetype == 2 || l.archetype == 3, "archetype " + l.archetype + at);
                    assertFalse(cx == 0 && cz == 0, "spawn island");
                    assertFalse(OceanBowlContinentalnessDensityFunction.isMushroomIsland(l), "mushroom" + at);
                    assertFalse(Volcano.isVolcano(l), "volcano" + at);
                    assertFalse(Volcano.hashRollPasses(l), "volcano hash roll" + at);
                    switch (type) {
                        case IslandType.SHATTERED -> assertTrue(l.baseRadius >= 70, "radius " + l.baseRadius + at);
                        case IslandType.SPIRE -> {
                            assertTrue(l.baseRadius >= 45 && l.baseRadius <= 120, "radius " + l.baseRadius + at);
                            assertTrue(SpireIsland.fits(l), "too high" + at);
                        }
                        case IslandType.GEODE -> {
                            assertTrue(l.baseRadius >= 60 && l.baseRadius <= 120, "radius " + l.baseRadius + at);
                            assertTrue(GeodeIsland.fits(l), "too high" + at);
                        }
                        default -> {
                        }
                    }
                }
            }
        }
    }

    @Test
    void atMostOneType() {
        int typed = 0;
        for (IslandLayout l : regularLayouts()) {
            int type = IslandType.of(l);
            int flags = (IslandType.isShattered(l) ? 1 : 0) + (IslandType.isSpire(l) ? 1 : 0)
                    + (IslandType.isGeode(l) ? 1 : 0) + (IslandType.isFrozen(l) ? 1 : 0);
            assertEquals(type == IslandType.NONE ? 0 : 1, flags, "cell " + l.cellX + "," + l.cellZ);
            if (type != IslandType.NONE) {
                typed++;
                assertFalse(Volcano.isVolcano(l), "volcano and typed at cell " + l.cellX + "," + l.cellZ);
            }
        }
        assertTrue(typed > 100, "typed " + typed);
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
                int first = IslandType.of(b);
                assertEquals(first, IslandType.of(b));
                assertEquals(first, IslandType.of(a));
                checked++;
            }
        }
        assertTrue(checked > 100);
    }

    @Test
    void zeroChanceDisablesEachType() {
        List<IslandLayout> all = regularLayouts();
        for (int off : TYPES) {
            SkyloreConfig.setIslandTypeChanceOverride(off, 0);
            int[] count = new int[5];
            for (IslandLayout l : all) {
                count[IslandType.of(l)]++;
            }
            assertEquals(0, count[off], IslandType.name(off) + " still appears at chance 0");
            for (int other : TYPES) {
                if (other != off) {
                    assertTrue(count[other] >= 20, IslandType.name(other) + " islands " + count[other] + " with " + IslandType.name(off) + " off");
                }
            }
            SkyloreConfig.setIslandTypeChanceOverride(off, null);
        }
    }

    /** A layout cached before an override change answers with the new chance afterwards, with no cache eviction. */
    @Test
    void chanceChangeReachesCachedLayouts() {
        List<IslandLayout> typed = new ArrayList<>();
        for (IslandLayout l : regularLayouts()) {
            if (IslandType.of(l) != IslandType.NONE) {
                typed.add(l);
            }
        }
        assertTrue(typed.size() >= 80, "typed " + typed.size());
        int[] before = new int[typed.size()];
        for (int i = 0; i < before.length; i++) {
            before[i] = IslandType.of(typed.get(i));
        }
        for (int type : TYPES) {
            SkyloreConfig.setIslandTypeChanceOverride(type, 0);
        }
        for (IslandLayout l : typed) {
            assertEquals(IslandType.NONE, IslandType.of(l), "still typed at chance 0: cell " + l.cellX + "," + l.cellZ);
        }
        for (int type : TYPES) {
            SkyloreConfig.setIslandTypeChanceOverride(type, null);
        }
        for (int i = 0; i < before.length; i++) {
            assertEquals(before[i], IslandType.of(typed.get(i)), "not restored: cell " + typed.get(i).cellX + "," + typed.get(i).cellZ);
        }
        // A chance under which a different set of islands is typed changes cached answers.
        SkyloreConfig.setIslandTypeChanceOverride(IslandType.FROZEN, 7);
        int changed = 0;
        for (int i = 0; i < before.length; i++) {
            changed += IslandType.of(typed.get(i)) != before[i] ? 1 : 0;
        }
        assertTrue(changed > 0, "every cached answer is the same at frozen chance 7");
    }

    /**
     * Another island's body over the centre drops a shattered, spire or geode candidate and leaves a frozen one alone.
     * Covered centres are rare, so each type in turn is made the only one and certain, which makes every eligible
     * island a candidate.
     */
    @Test
    void coveredCentreDropsBodyTypes() {
        int[] dropped = new int[5];
        for (int only : TYPES) {
            for (int type : TYPES) {
                SkyloreConfig.setIslandTypeChanceOverride(type, type == only ? 1 : 0);
            }
            int kept = 0;
            for (IslandLayout l : regularLayouts()) {
                if (IslandType.candidate(l) != only) {
                    continue;
                }
                boolean owns = IslandCentre.ownsItsCentre(l);
                String who = "cell " + l.cellX + "," + l.cellZ + " " + IslandType.name(only);
                if (only == IslandType.FROZEN) {
                    assertEquals(IslandType.FROZEN, IslandType.of(l), who);
                } else {
                    assertEquals(owns ? only : IslandType.NONE, IslandType.of(l), who);
                }
                dropped[only] += owns ? 0 : 1;
                kept += owns ? 1 : 0;
            }
            String name = IslandType.name(only);
            assertTrue(kept > 0, "no " + name + " candidate kept");
            assertTrue(dropped[only] > 0, "no " + name + " candidate with a covered centre found");
        }
    }

    @Test
    void helpersMatchTheType() {
        for (IslandLayout l : regularLayouts()) {
            int type = IslandType.of(l);
            boolean body = type == IslandType.SHATTERED || type == IslandType.SPIRE || type == IslandType.GEODE;
            assertEquals(body, IslandType.reshapesBody(l));
            assertEquals(body, IslandType.keepsFeaturesOff(l));
        }
        assertEquals("shattered", IslandType.name(IslandType.SHATTERED));
        assertEquals("spire", IslandType.name(IslandType.SPIRE));
        assertEquals("geode", IslandType.name(IslandType.GEODE));
        assertEquals("frozen", IslandType.name(IslandType.FROZEN));
    }
}
