package com.skylore.islands.worldgen;

import com.skylore.islands.config.SkyloreConfig;
import com.skylore.islands.worldgen.density.CellularIslandDensityFunction;
import com.skylore.islands.worldgen.density.CellularIslandDensityFunction.IslandLayout;
import com.skylore.islands.worldgen.density.OceanBowlContinentalnessDensityFunction;
import net.minecraft.world.level.ChunkPos;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class IslandTypeTest {
    private static final int HALF = 100;
    private static final int[] FIRST_FOUR = {IslandType.SHATTERED, IslandType.SPIRE, IslandType.GEODE, IslandType.FROZEN};
    private static final int[] NEW_FIVE = {IslandType.CAPSIZED, IslandType.HONEYCOMB, IslandType.FOSSIL, IslandType.ROOTED,
            IslandType.CASCADE};
    private static final int[] BODY_FOUR = {IslandType.MESA, IslandType.TOADSTOOL, IslandType.STORMCAP, IslandType.ARCHWAY};
    private static final int[] VOID_FOUR = {IslandType.CENOTE, IslandType.PADDY, IslandType.ATOLL, IslandType.CHAINED};
    private static final int[] EIGHT = {IslandType.MESA, IslandType.TOADSTOOL, IslandType.STORMCAP, IslandType.ARCHWAY,
            IslandType.CENOTE, IslandType.PADDY, IslandType.ATOLL, IslandType.CHAINED};
    private static final int[] TYPES = {IslandType.SHATTERED, IslandType.SPIRE, IslandType.GEODE, IslandType.FROZEN,
            IslandType.CAPSIZED, IslandType.HONEYCOMB, IslandType.FOSSIL, IslandType.ROOTED, IslandType.CASCADE,
            IslandType.MESA, IslandType.TOADSTOOL, IslandType.STORMCAP, IslandType.ARCHWAY, IslandType.CENOTE,
            IslandType.PADDY, IslandType.ATOLL, IslandType.CHAINED};

    /**
     * Islands the tests that make the fossil certain look at, at most: each works out a fossil's whole shape (tens of
     * milliseconds), so they take a bounded sample rather than every eligible island in the area.
     */
    private static final int FOSSIL_SAMPLE = 60;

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
        int[] count = new int[IslandType.LAST + 1];
        List<IslandLayout> all = regularLayouts();
        for (IslandLayout l : all) {
            count[IslandType.of(l)]++;
        }
        int typed = count[1] + count[2] + count[3] + count[4];
        double share = typed / (double) all.size();
        assertTrue(Math.abs(share - 1.0 / 16) <= 0.01, "share " + share + " of " + all.size() + " counts " + java.util.Arrays.toString(count));
        for (int type : FIRST_FOUR) {
            assertTrue(count[type] >= 20, IslandType.name(type) + " islands " + count[type]);
        }
    }

    @Test
    void fiveTypesTogetherAboutOneInEight() {
        int[] count = new int[IslandType.LAST + 1];
        List<IslandLayout> all = regularLayouts();
        for (IslandLayout l : all) {
            count[IslandType.of(l)]++;
        }
        int typed = 0;
        for (int type : NEW_FIVE) {
            typed += count[type];
        }
        String counts = " of " + all.size() + " counts " + java.util.Arrays.toString(count);
        double share = typed / (double) all.size();
        assertTrue(Math.abs(share - 1.0 / 8) <= 0.01, "share " + share + counts);
        for (int type : NEW_FIVE) {
            double own = count[type] / (double) all.size();
            assertTrue(own >= 1.0 / 60 && own <= 1.0 / 27, IslandType.name(type) + " share " + own + counts);
            assertTrue(count[type] >= 20, IslandType.name(type) + " islands " + count[type]);
        }
    }

    @Test
    void fourBodyTypesTogetherAboutOneInTwenty() {
        int[] count = typeCounts();
        String counts = shares(count, regularLayouts().size());
        System.out.println("test config: " + counts);
        assertQuarterBand(BODY_FOUR, count, 1.0 / 20, 0.006, counts);
    }

    @Test
    void fourVoidTypesTogetherAboutOneInTwenty() {
        int[] count = typeCounts();
        assertQuarterBand(VOID_FOUR, count, 1.0 / 20, 0.006, shares(count, regularLayouts().size()));
    }

    @Test
    void eightTogetherAboutOneInTen() {
        int[] count = typeCounts();
        assertQuarterBand(EIGHT, count, 1.0 / 10, 0.01, shares(count, regularLayouts().size()));
    }

    private static int[] typeCounts() {
        int[] count = new int[IslandType.LAST + 1];
        for (IslandLayout l : regularLayouts()) {
            count[IslandType.of(l)]++;
        }
        return count;
    }

    /** The types together within {@code slack} of {@code target} of regular islands, each between 1/160 and 1/45. */
    private static void assertQuarterBand(int[] types, int[] count, double target, double slack, String counts) {
        int all = regularLayouts().size();
        int typed = 0;
        for (int type : types) {
            typed += count[type];
        }
        double share = typed / (double) all;
        assertTrue(Math.abs(share - target) <= slack, "share " + share + counts);
        for (int type : types) {
            double own = count[type] / (double) all;
            assertTrue(own >= 1.0 / 160 && own <= 1.0 / 45, IslandType.name(type) + " share " + own + counts);
            assertTrue(count[type] >= 20, IslandType.name(type) + " islands " + count[type]);
        }
    }

    /**
     * A second check under the mod's own default island sizes, which are smaller than the pack's (the test config, where
     * the chances are tuned), so the types that need a big island are rarer there: the eight together still come to
     * about 1 in 10 of regular Overworld islands, and every one of them is there.
     */
    @Test
    void eightTypesUnderModDefaultSizes() {
        SkyloreConfig.clearTestOverride();
        int[] count = new int[IslandType.LAST + 1];
        int[] room = new int[IslandType.LAST + 1];
        List<IslandLayout> all = regularLayouts();
        for (IslandLayout l : all) {
            count[IslandType.of(l)]++;
            for (int type : EIGHT) {
                room[type] += eligible(type, l) ? 1 : 0;
            }
        }
        String counts = shares(count, all.size());
        System.out.println("mod default sizes: " + counts + " room" + roomShares(room, all.size()));
        assertTrue(all.size() > 1000, "regular islands " + all.size());
        int eight = 0;
        for (int type : EIGHT) {
            eight += count[type];
            assertTrue(count[type] >= 20, IslandType.name(type) + " islands " + count[type] + counts);
        }
        double share = eight / (double) all.size();
        assertTrue(Math.abs(share - 1.0 / 10) <= 0.015, "eight share " + share + counts);
    }

    /** Each type's share, the two fours, the eight and the nine together, for the printed rates. */
    private static String shares(int[] count, int all) {
        StringBuilder out = new StringBuilder(" of " + all + ":");
        int body = 0;
        int open = 0;
        int nine = 0;
        for (int type = IslandType.SHATTERED; type <= IslandType.LAST; type++) {
            out.append(String.format(" %s %d (%.4f)", IslandType.name(type), count[type], count[type] / (double) all));
            if (type >= IslandType.CENOTE) {
                open += count[type];
            } else if (type >= IslandType.MESA) {
                body += count[type];
            } else {
                nine += count[type];
            }
        }
        return out.append(String.format(" four %.4f four more %.4f eight %.4f nine %.4f", body / (double) all,
                open / (double) all, (body + open) / (double) all, nine / (double) all)).toString();
    }

    private static String roomShares(int[] room, int all) {
        StringBuilder out = new StringBuilder();
        for (int type : EIGHT) {
            out.append(String.format(" %s %.4f", IslandType.name(type), room[type] / (double) all));
        }
        return out.toString();
    }

    /** Each of the eight passes its radius and fit rules on enough islands to be rolled at a sane chance. */
    @Test
    void eachTypeHasRoom() {
        List<IslandLayout> all = regularLayouts();
        int[] room = new int[IslandType.LAST + 1];
        for (IslandLayout l : all) {
            for (int type : EIGHT) {
                room[type] += eligible(type, l) ? 1 : 0;
            }
        }
        System.out.println("room on " + all.size() + " islands:" + roomShares(room, all.size()));
        for (int type : EIGHT) {
            double share = room[type] / (double) all.size();
            assertTrue(share >= 0.03, IslandType.name(type) + " eligible on " + share);
        }
    }

    /**
     * The sizes the four read stay in their ranges on every island they fit: 5 to 13 terraces dropping 2 or 3, a hole
     * 24 to 44 across in radius, and 2 anchors (3 from radius 70) 18 to 22 out whose chains, each turned 25 degrees
     * aside from the centre, climb one block per block of run.
     */
    @Test
    void sizesInRange() {
        int[] seen = new int[IslandType.LAST + 1];
        for (IslandLayout l : regularLayouts()) {
            double reach = IslandType.minReach(l);
            if (eligible(IslandType.PADDY, l)) {
                seen[IslandType.PADDY]++;
                int t = PaddyIsland.terraces(l);
                int drop = PaddyIsland.drop(l);
                assertTrue(t >= 5 && t <= 13, "terraces " + t);
                assertTrue(drop == 2 || drop == 3, "drop " + drop);
                assertEquals(4 + t * drop, PaddyIsland.summit(l));
            }
            if (eligible(IslandType.ATOLL, l)) {
                seen[IslandType.ATOLL]++;
                double hole = AtollIsland.holeRadius(l);
                assertTrue(hole >= 24 && hole <= 44, "hole " + hole);
                assertTrue(reach - hole >= 36, "ring " + (reach - hole));
            }
            if (eligible(IslandType.CHAINED, l)) {
                seen[IslandType.CHAINED]++;
                double[] p = ChainedIsland.planned(l);
                int stride = ChainedIsland.ANCHOR_STRIDE;
                assertEquals((l.baseRadius >= 70 ? 3 : 2) * stride, p.length);
                double run = 40 + 0.35 * IslandSurface.plainIslandHeight(l);
                for (int i = 0; i < p.length; i += stride) {
                    double out = Math.hypot(p[i], p[i + 1]);
                    assertTrue(out >= 18 - 1e-9 && out <= 22 + 1e-9, "anchor " + out + " out");
                    assertEquals(run, Math.hypot(p[i + 3] - p[i], p[i + 4] - p[i + 1]), 1e-9);
                    double inward = Math.atan2(-p[i + 1], -p[i]);
                    double aside = Math.abs(Math.IEEEremainder(p[i + 2] - inward, 2 * Math.PI));
                    assertEquals(Math.toRadians(25), aside, 1e-9);
                }
            }
        }
        for (int type : new int[] {IslandType.PADDY, IslandType.ATOLL, IslandType.CHAINED}) {
            assertTrue(seen[type] > 100, IslandType.name(type) + " islands " + seen[type]);
        }
    }

    /** The four only take islands the nine leave ordinary: the nine keep their exact islands. */
    @Test
    void firstNineUnchanged() {
        List<IslandLayout> all = regularLayouts();
        int[] withDefaults = new int[all.size()];
        for (int i = 0; i < withDefaults.length; i++) {
            withDefaults[i] = IslandType.of(all.get(i));
        }
        for (int type : BODY_FOUR) {
            SkyloreConfig.setIslandTypeChanceOverride(type, 0);
        }
        int nine = 0;
        int four = 0;
        for (int i = 0; i < withDefaults.length; i++) {
            int without = IslandType.of(all.get(i));
            if (without != IslandType.NONE && without <= IslandType.CASCADE
                    || withDefaults[i] != IslandType.NONE && withDefaults[i] <= IslandType.CASCADE) {
                nine++;
                assertEquals(without, withDefaults[i], "cell " + all.get(i).cellX + "," + all.get(i).cellZ);
            }
            four += withDefaults[i] >= IslandType.MESA && withDefaults[i] <= IslandType.ARCHWAY ? 1 : 0;
        }
        assertTrue(nine > 500, "islands of the nine " + nine);
        assertTrue(four > 100, "islands of the four " + four);
    }

    /** Cenote, paddy, atoll and chained only take islands the thirteen before them leave ordinary. */
    @Test
    void firstThirteenUnchanged() {
        List<IslandLayout> all = regularLayouts();
        int[] withDefaults = new int[all.size()];
        for (int i = 0; i < withDefaults.length; i++) {
            withDefaults[i] = IslandType.of(all.get(i));
        }
        for (int type : VOID_FOUR) {
            SkyloreConfig.setIslandTypeChanceOverride(type, 0);
        }
        int thirteen = 0;
        int four = 0;
        for (int i = 0; i < withDefaults.length; i++) {
            int without = IslandType.of(all.get(i));
            if (without != IslandType.NONE && without <= IslandType.ARCHWAY
                    || withDefaults[i] != IslandType.NONE && withDefaults[i] <= IslandType.ARCHWAY) {
                thirteen++;
                assertEquals(without, withDefaults[i], "cell " + all.get(i).cellX + "," + all.get(i).cellZ);
            }
            four += withDefaults[i] >= IslandType.CENOTE ? 1 : 0;
        }
        assertTrue(thirteen > 800, "islands of the thirteen " + thirteen);
        assertTrue(four > 100, "islands of the four " + four);
    }

    /** The eight roll after the rooted island's altitude is settled, so no island's altitude moves with their chances. */
    @Test
    void rootedAltitudesUnchanged() {
        java.util.Map<Long, IslandLayout> before = new java.util.HashMap<>();
        for (int cx = -HALF; cx < HALF; cx++) {
            for (int cz = -HALF; cz < HALF; cz++) {
                IslandLayout l = TerrainProbe.layoutOfCell(cx, cz);
                if (l != null) {
                    before.put((long) cx << 32 | (cz & 0xFFFFFFFFL), l);
                }
            }
        }
        for (int type : EIGHT) {
            SkyloreConfig.setIslandTypeChanceOverride(type, 0);
        }
        int checked = 0;
        int remade = 0;
        for (int cx = -HALF; cx < HALF; cx++) {
            for (int cz = -HALF; cz < HALF; cz++) {
                IslandLayout l = TerrainProbe.layoutOfCell(cx, cz);
                IslandLayout old = before.get((long) cx << 32 | (cz & 0xFFFFFFFFL));
                if (old == null) {
                    continue;
                }
                assertNotNull(l, "cell " + cx + "," + cz);
                assertEquals(old.altitude, l.altitude, "cell " + cx + "," + cz);
                checked++;
                remade += l != old ? 1 : 0;
            }
        }
        assertEquals(before.size(), checked);
        // The layouts are made again under the changed chances, not handed back from before.
        assertTrue(remade > 0, "every layout handed back unchanged");
    }

    /**
     * Relocated structures still find about as many homes: over the candidate grid {@link #relocationAvoidsBodyTypes}
     * sweeps, the answers off blocked islands with the eight rolled are at least 94% of those with the eight off.
     */
    @Test
    void structuresStillFindHomes() {
        StructureRelocation.bindOverworldForTests(true);
        try {
            int withEight = homes();
            for (int type : EIGHT) {
                SkyloreConfig.setIslandTypeChanceOverride(type, 0);
            }
            int withoutEight = homes();
            System.out.println("structure homes " + withEight + " of " + withoutEight + " ratio " + withEight / (double) withoutEight);
            assertTrue(withEight < withoutEight, "the eight block no home: " + withEight);
            assertTrue(withEight >= 0.94 * withoutEight, "homes " + withEight + " of " + withoutEight);
        } finally {
            StructureRelocation.bindOverworldForTests(false);
        }
    }

    /** Relocation answers over the candidate grid, spacings 16 and 32, that are not on a structure-blocking island. */
    private static int homes() {
        int homes = 0;
        for (int spacing : new int[] {16, 32}) {
            for (int cx = -300; cx < 300; cx += 7) {
                for (int cz = -300; cz < 300; cz += 7) {
                    ChunkPos result = StructureRelocation.relocate(new ChunkPos(cx, cz), spacing, 1234, false);
                    homes += IslandType.structureBlockedAt(result.getMiddleBlockX(), result.getMiddleBlockZ()) ? 0 : 1;
                }
            }
        }
        return homes;
    }

    /** The five new types only take islands the first four leave ordinary: the first four keep their exact islands. */
    @Test
    void firstFourUnchanged() {
        List<IslandLayout> all = regularLayouts();
        int[] withDefaults = new int[all.size()];
        for (int i = 0; i < withDefaults.length; i++) {
            withDefaults[i] = IslandType.of(all.get(i));
        }
        for (int type : NEW_FIVE) {
            SkyloreConfig.setIslandTypeChanceOverride(type, 0);
        }
        int firstFour = 0;
        for (int i = 0; i < withDefaults.length; i++) {
            int without = IslandType.of(all.get(i));
            if (without <= IslandType.FROZEN && without != IslandType.NONE
                    || withDefaults[i] <= IslandType.FROZEN && withDefaults[i] != IslandType.NONE) {
                firstFour++;
                assertEquals(without, withDefaults[i], "cell " + all.get(i).cellX + "," + all.get(i).cellZ);
            }
        }
        assertTrue(firstFour > 100, "first four islands " + firstFour);
    }

    /** True when the island passes every rule of {@code type} but its chance roll. */
    private static boolean eligible(int type, IslandLayout l) {
        if (!regular(l) || Volcano.hashRollPasses(l)) {
            return false;
        }
        int r = l.baseRadius;
        return switch (type) {
            case IslandType.CAPSIZED -> r >= 45 && r <= 110 && CapsizedIsland.fits(l);
            case IslandType.HONEYCOMB -> r >= 60 && r <= 140;
            case IslandType.FOSSIL -> r >= 70 && FossilIsland.fits(l);
            case IslandType.ROOTED -> r >= 50 && r <= 130 && RootedIsland.fits(l);
            case IslandType.CASCADE -> r >= 70 && CascadeIsland.fits(l);
            case IslandType.MESA -> r >= 55 && r <= 120 && MesaIsland.fits(l);
            case IslandType.TOADSTOOL -> r >= 50 && r <= 110 && ToadstoolIsland.fits(l);
            case IslandType.STORMCAP -> r >= 60 && r <= 130 && StormcapIsland.fits(l);
            case IslandType.ARCHWAY -> r >= 70 && r <= 140 && ArchwayIsland.fits(l);
            case IslandType.CENOTE -> r >= 80 && CenoteIsland.fits(l);
            case IslandType.PADDY -> r >= 80 && r <= 160 && PaddyIsland.fits(l);
            case IslandType.ATOLL -> r >= 80 && r <= 170 && AtollIsland.fits(l);
            case IslandType.CHAINED -> r >= 60 && r <= 89 && ChainedIsland.fits(l);
            default -> throw new IllegalArgumentException("type " + type);
        };
    }

    /**
     * Every type, up to the last, round-trips through the cached state, which keeps the type plus one: chained's 18
     * needs a fifth bit.
     */
    @Test
    void stateHoldsEveryType() {
        List<IslandLayout> all = regularLayouts();
        int[] later = java.util.stream.IntStream.concat(java.util.Arrays.stream(NEW_FIVE), java.util.Arrays.stream(EIGHT)).toArray();
        for (int only : later) {
            for (int type : TYPES) {
                SkyloreConfig.setIslandTypeChanceOverride(type, type == only ? 1 : 0);
            }
            int held = 0;
            for (IslandLayout l : all) {
                if (only == IslandType.FOSSIL && held >= FOSSIL_SAMPLE) {
                    break;
                }
                if (!eligible(only, l) || !IslandCentre.ownsItsCentre(l)) {
                    continue;
                }
                String who = "cell " + l.cellX + "," + l.cellZ + " " + IslandType.name(only);
                assertEquals(only, IslandType.of(l), who);
                assertEquals(only, IslandType.of(l), who + " on the second call");
                held++;
            }
            assertTrue(held >= 20, IslandType.name(only) + " islands " + held);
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
                        case IslandType.CAPSIZED -> {
                            assertTrue(l.baseRadius >= 45 && l.baseRadius <= 110, "radius " + l.baseRadius + at);
                            assertTrue(CapsizedIsland.fits(l), "too high" + at);
                        }
                        case IslandType.HONEYCOMB -> assertTrue(l.baseRadius >= 60 && l.baseRadius <= 140, "radius " + l.baseRadius + at);
                        case IslandType.FOSSIL -> assertTrue(l.baseRadius >= 70 && FossilIsland.fits(l), "radius " + l.baseRadius + at);
                        case IslandType.ROOTED -> {
                            assertTrue(l.baseRadius >= 50 && l.baseRadius <= 130, "radius " + l.baseRadius + at);
                            assertTrue(RootedIsland.fits(l), "canopy too high" + at);
                        }
                        case IslandType.CASCADE -> {
                            assertTrue(l.baseRadius >= 70, "radius " + l.baseRadius + at);
                            assertTrue(CascadeIsland.fits(l), "pool too low" + at);
                        }
                        case IslandType.MESA -> {
                            assertTrue(l.baseRadius >= 55 && l.baseRadius <= 120, "radius " + l.baseRadius + at);
                            assertTrue(MesaIsland.fits(l), "no room for the table" + at);
                        }
                        case IslandType.TOADSTOOL -> {
                            assertTrue(l.baseRadius >= 50 && l.baseRadius <= 110, "radius " + l.baseRadius + at);
                            assertTrue(ToadstoolIsland.fits(l), "cap too short over the stalk" + at);
                        }
                        case IslandType.STORMCAP -> {
                            assertTrue(l.baseRadius >= 60 && l.baseRadius <= 130, "radius " + l.baseRadius + at);
                            assertTrue(StormcapIsland.fits(l), "spire too high" + at);
                        }
                        case IslandType.ARCHWAY -> {
                            assertTrue(l.baseRadius >= 70 && l.baseRadius <= 140, "radius " + l.baseRadius + at);
                            assertTrue(ArchwayIsland.fits(l), "no room for the arch" + at);
                        }
                        case IslandType.CENOTE -> {
                            assertTrue(l.baseRadius >= 80, "radius " + l.baseRadius + at);
                            assertTrue(CenoteIsland.fits(l), "no room for the pit" + at);
                        }
                        case IslandType.PADDY -> {
                            assertTrue(l.baseRadius >= 80 && l.baseRadius <= 160, "radius " + l.baseRadius + at);
                            assertTrue(PaddyIsland.fits(l), "too few terraces or too high" + at);
                        }
                        case IslandType.ATOLL -> {
                            assertTrue(l.baseRadius >= 80 && l.baseRadius <= 170, "radius " + l.baseRadius + at);
                            assertTrue(AtollIsland.fits(l), "ring too narrow" + at);
                        }
                        case IslandType.CHAINED -> {
                            assertTrue(l.baseRadius >= 60 && l.baseRadius <= 89, "radius " + l.baseRadius + at);
                            assertTrue(ChainedIsland.fits(l), "no room for the anchors and chains" + at);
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
                    + (IslandType.isGeode(l) ? 1 : 0) + (IslandType.isFrozen(l) ? 1 : 0)
                    + (IslandType.isCapsized(l) ? 1 : 0) + (IslandType.isHoneycomb(l) ? 1 : 0)
                    + (IslandType.isFossil(l) ? 1 : 0) + (IslandType.isRooted(l) ? 1 : 0)
                    + (IslandType.isCascade(l) ? 1 : 0) + (IslandType.isMesa(l) ? 1 : 0)
                    + (IslandType.isToadstool(l) ? 1 : 0) + (IslandType.isStormcap(l) ? 1 : 0)
                    + (IslandType.isArchway(l) ? 1 : 0) + (IslandType.isCenote(l) ? 1 : 0)
                    + (IslandType.isPaddy(l) ? 1 : 0) + (IslandType.isAtoll(l) ? 1 : 0)
                    + (IslandType.isChained(l) ? 1 : 0);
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
        int four = 0;
        int fourMore = 0;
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
                four += first >= IslandType.MESA && first <= IslandType.ARCHWAY ? 1 : 0;
                fourMore += first >= IslandType.CENOTE ? 1 : 0;
            }
        }
        assertTrue(checked > 100);
        assertTrue(four > 0, "none of the four among " + checked);
        assertTrue(fourMore > 0, "none of cenote, paddy, atoll or chained among " + checked);
    }

    @Test
    void zeroChanceDisablesEachType() {
        List<IslandLayout> all = regularLayouts();
        for (int off : TYPES) {
            SkyloreConfig.setIslandTypeChanceOverride(off, 0);
            int[] count = new int[IslandType.LAST + 1];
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
        // A chance under which a different set of islands is typed changes cached answers. The new types' chance is a
        // large prime, so their islands are not kept by a default that happens to be its multiple.
        for (int type : new int[] {IslandType.FROZEN, IslandType.CAPSIZED, IslandType.HONEYCOMB, IslandType.FOSSIL,
                IslandType.ROOTED, IslandType.CASCADE, IslandType.MESA, IslandType.TOADSTOOL, IslandType.STORMCAP,
                IslandType.ARCHWAY, IslandType.CENOTE, IslandType.PADDY, IslandType.ATOLL, IslandType.CHAINED}) {
            int chance = type == IslandType.FROZEN ? 7 : 9973;
            SkyloreConfig.setIslandTypeChanceOverride(type, chance);
            int changed = 0;
            for (int i = 0; i < before.length; i++) {
                changed += IslandType.of(typed.get(i)) != before[i] ? 1 : 0;
            }
            assertTrue(changed > 0, "every cached answer is the same at " + IslandType.name(type) + " chance " + chance);
            SkyloreConfig.setIslandTypeChanceOverride(type, null);
        }
    }

    /**
     * Another island's body over the centre drops a candidate of every body-changing type and leaves a frozen one alone.
     * Covered centres are rare, so each type in turn is made the only one and certain, which makes every eligible
     * island a candidate.
     */
    @Test
    void coveredCentreDropsBodyTypes() {
        int[] dropped = new int[IslandType.LAST + 1];
        for (int only : TYPES) {
            for (int type : TYPES) {
                SkyloreConfig.setIslandTypeChanceOverride(type, type == only ? 1 : 0);
            }
            int kept = 0;
            int fossilTried = 0;
            for (IslandLayout l : regularLayouts()) {
                // A fossil candidate works its whole shape out: a bounded sample of the islands large enough for one.
                if (only == IslandType.FOSSIL && l.baseRadius >= 70 && ++fossilTried > FOSSIL_SAMPLE) {
                    break;
                }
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
            // A fossil only fits where its skull, spine and ribs lie on columns no other island's body covers, so an island
            // whose centre another body covers is rarely a fossil candidate at all; the check above still holds for any.
            if (only != IslandType.FOSSIL) {
                assertTrue(dropped[only] > 0, "no " + name + " candidate with a covered centre found");
            }
        }
    }

    @Test
    void helpersMatchTheType() {
        for (IslandLayout l : regularLayouts()) {
            int type = IslandType.of(l);
            boolean body = body(type);
            assertEquals(body, IslandType.reshapesBody(l));
            assertEquals(body, IslandType.keepsFeaturesOff(l));
            assertEquals(body, IslandType.keepsStructuresOff(l));
            assertEquals(body, IslandType.keepsArchAndShelfOff(l));
        }
        assertEquals("shattered", IslandType.name(IslandType.SHATTERED));
        assertEquals("spire", IslandType.name(IslandType.SPIRE));
        assertEquals("geode", IslandType.name(IslandType.GEODE));
        assertEquals("frozen", IslandType.name(IslandType.FROZEN));
        assertEquals("capsized", IslandType.name(IslandType.CAPSIZED));
        assertEquals("honeycomb", IslandType.name(IslandType.HONEYCOMB));
        assertEquals("fossil", IslandType.name(IslandType.FOSSIL));
        assertEquals("rooted", IslandType.name(IslandType.ROOTED));
        assertEquals("cascade", IslandType.name(IslandType.CASCADE));
        assertEquals("mesa", IslandType.name(IslandType.MESA));
        assertEquals("toadstool", IslandType.name(IslandType.TOADSTOOL));
        assertEquals("stormcap", IslandType.name(IslandType.STORMCAP));
        assertEquals("archway", IslandType.name(IslandType.ARCHWAY));
        assertEquals("cenote", IslandType.name(IslandType.CENOTE));
        assertEquals("paddy", IslandType.name(IslandType.PADDY));
        assertEquals("atoll", IslandType.name(IslandType.ATOLL));
        assertEquals("chained", IslandType.name(IslandType.CHAINED));
        assertEquals(IslandType.CHAINED, IslandType.LAST);
    }

    @Test
    void listedFeaturesOffNewBodies() {
        for (int type : new int[] {IslandType.CAPSIZED, IslandType.HONEYCOMB, IslandType.FOSSIL, IslandType.CASCADE,
                IslandType.MESA, IslandType.TOADSTOOL, IslandType.STORMCAP, IslandType.ARCHWAY, IslandType.CENOTE,
                IslandType.PADDY, IslandType.ATOLL, IslandType.CHAINED}) {
            assertTrue(IslandType.keepsListedFeaturesOff(type), IslandType.name(type));
        }
        // The check reads LISTED_OFF_TYPES itself, so the types left out are spelled out here as well.
        for (int type : new int[] {IslandType.NONE, IslandType.SPIRE, IslandType.FROZEN, IslandType.ROOTED}) {
            assertFalse(IslandType.keepsListedFeaturesOff(type), IslandType.name(type));
        }
        int mask = 0;
        for (int type = IslandType.NONE; type <= IslandType.LAST; type++) {
            mask |= IslandType.keepsListedFeaturesOff(type) ? 1 << type : 0;
        }
        assertEquals(mask, IslandType.LISTED_OFF_TYPES);
        // Other mods' fluid pools are listed by their path, beside springs and geodes; an unrelated feature is not.
        assertTrue(IslandType.listedOffBody(
                net.minecraft.resources.ResourceLocation.parse("fisharecool:surface_mining_pool")));
        // Other mods' lakes too, but not a lake biome's plants.
        for (String id : new String[] {"biomeswevegone:crag_lake", "biomesoplenty:lake_water",
                "biomesoplenty:lake_water_marsh", "geophilic:desert/lava_lakes"}) {
            assertTrue(IslandType.listedOffBody(net.minecraft.resources.ResourceLocation.parse(id)), id);
        }
        for (String id : new String[] {"biomeswevegone:crag_lake_vegetation", "biomeswevegone:cold_lake_vegetation",
                "minecraft:patch_waterlily"}) {
            assertFalse(IslandType.listedOffBody(net.minecraft.resources.ResourceLocation.parse(id)), id);
        }
    }

    /**
     * The per-chunk mask that lets placed features skip the per-position lookups names the type of every island that
     * holds a column within {@link IslandType#NEAR_CHUNK_PAD} of the chunk, and chunks on ordinary islands away from
     * every typed one answer 0.
     */
    @Test
    void typesNearChunkCoversEveryTypedColumn() {
        int pad = IslandType.NEAR_CHUNK_PAD;
        int[] seen = new int[IslandType.LAST + 1];
        for (int type : TYPES) {
            int islands = 0;
            for (IslandLayout l : regularLayouts()) {
                if (IslandType.of(l) != type || islands++ >= 2) {
                    continue;
                }
                long[] c = com.skylore.islands.worldgen.IslandLayout.unwarp(l.centerX, l.centerZ);
                int reach = (int) (l.baseRadius * 1.6) + 80;
                for (int cx = Math.floorDiv((int) c[0] - reach, 16); cx <= Math.floorDiv((int) c[0] + reach, 16); cx += 2) {
                    for (int cz = Math.floorDiv((int) c[1] - reach, 16); cz <= Math.floorDiv((int) c[1] + reach, 16); cz += 2) {
                        int mask = IslandType.typesNearChunk(cx, cz);
                        for (int x = cx * 16 - pad; x <= cx * 16 + 15 + pad; x += 8) {
                            for (int z = cz * 16 - pad; z <= cz * 16 + 15 + pad; z += 8) {
                                IslandLayout at = com.skylore.islands.worldgen.IslandLayout.layoutContaining(x, z);
                                int t = at == null ? IslandType.NONE : IslandType.of(at);
                                if (t != IslandType.NONE) {
                                    assertTrue((mask >>> t & 1) != 0, IslandType.name(t) + " column " + x + "," + z
                                            + " missing from chunk " + cx + "," + cz + " mask " + mask);
                                    seen[t]++;
                                }
                            }
                        }
                    }
                }
            }
        }
        for (int type : TYPES) {
            assertTrue(seen[type] > 100, IslandType.name(type) + " columns checked " + seen[type]);
        }
        int empty = 0;
        int plain = 0;
        for (IslandLayout l : regularLayouts()) {
            if (IslandType.of(l) != IslandType.NONE || plain >= 60) {
                continue;
            }
            plain++;
            long[] c = com.skylore.islands.worldgen.IslandLayout.unwarp(l.centerX, l.centerZ);
            empty += IslandType.typesNearChunk(Math.floorDiv((int) c[0], 16), Math.floorDiv((int) c[1], 16)) == 0 ? 1 : 0;
        }
        assertTrue(empty >= 50, "ordinary island centres with an empty mask " + empty + " of " + plain);
    }

    /** SAMPLE islands of {@code type} in the test area, spread over the radius range as the type tests pick them. */
    private static List<IslandLayout> spread(int type, int sample) {
        List<IslandLayout> all = new ArrayList<>();
        for (int cx = -HALF; cx < HALF; cx++) {
            for (int cz = -HALF; cz < HALF; cz++) {
                IslandLayout l = TerrainProbe.layoutOfCell(cx, cz);
                if (l != null && l.archetype >= 0 && IslandType.of(l) == type) {
                    all.add(l);
                }
            }
        }
        assertTrue(all.size() >= sample, IslandType.name(type) + " islands " + all.size());
        all.sort((a, b) -> Integer.compare(a.baseRadius, b.baseRadius));
        List<IslandLayout> out = new ArrayList<>();
        for (int i = 0; i < sample; i++) {
            out.add(all.get(i * (all.size() - 1) / (sample - 1)));
        }
        return out;
    }

    /**
     * The typed paint's chunk gate passes every chunk with a column that belongs to a typed island, its satellites,
     * islets, waterfall ledges and land bridges included: walked over every chunk the sample islands of the mesa,
     * toadstool, cascade, rooted and frozen types can reach, column by column. The counts printed are the chunks with
     * no typed column the gate still passes, and the chunks with typed columns that five probes (the corners and the
     * middle) would have missed.
     */
    @Test
    void paintGatePassesEveryTypedChunk() {
        Set<Long> seen = new HashSet<>();
        int chunks = 0;
        int typedChunks = 0;
        int passedEmpty = 0;
        int probesMissed = 0;
        int probesMissedColumns = 0;
        int probesMissedVoid = 0;
        int bridgeColumns = 0;
        for (int type : new int[] {IslandType.MESA, IslandType.TOADSTOOL, IslandType.CASCADE, IslandType.ROOTED,
                IslandType.FROZEN}) {
            for (IslandLayout l : spread(type, 10)) {
                long[] c = com.skylore.islands.worldgen.IslandLayout.unwarp(l.centerX, l.centerZ);
                int reach = (int) (com.skylore.islands.worldgen.IslandLayout.layoutSkipRadius(l)
                        + IslandFeatures.LEDGE_WARPED_REACH) + 80;
                for (int cx = Math.floorDiv((int) c[0] - reach, 16); cx <= Math.floorDiv((int) c[0] + reach, 16); cx++) {
                    for (int cz = Math.floorDiv((int) c[1] - reach, 16); cz <= Math.floorDiv((int) c[1] + reach, 16); cz++) {
                        if (!seen.add(((long) cx << 32) ^ (cz & 0xFFFFFFFFL))) {
                            continue;
                        }
                        chunks++;
                        int typedColumns = 0;
                        for (int x = cx * 16; x < cx * 16 + 16; x++) {
                            for (int z = cz * 16; z < cz * 16 + 16; z++) {
                                if (typedAt(x, z)) {
                                    typedColumns++;
                                    // Off the island's body, satellites and islets: a land bridge's column.
                                    IslandLayout at = com.skylore.islands.worldgen.IslandLayout.layoutContaining(x, z);
                                    double wx = x + com.skylore.islands.worldgen.IslandLayout.warpOffsetX(x, z);
                                    double wz = z + com.skylore.islands.worldgen.IslandLayout.warpOffsetZ(x, z);
                                    bridgeColumns += com.skylore.islands.worldgen.IslandLayout.columnOnIslandOrExtra(at,
                                            x, z, wx, wz) ? 0 : 1;
                                }
                            }
                        }
                        boolean gate = TypedReach.mayHoldTypedColumn(cx, cz);
                        int x0 = cx * 16;
                        int z0 = cz * 16;
                        boolean probes = typedAt(x0, z0) || typedAt(x0 + 15, z0) || typedAt(x0, z0 + 15)
                                || typedAt(x0 + 15, z0 + 15) || typedAt(x0 + 8, z0 + 8);
                        if (typedColumns > 0) {
                            typedChunks++;
                            assertTrue(gate, "chunk " + cx + "," + cz + " with " + typedColumns
                                    + " typed columns skipped near " + IslandType.name(type) + " cell " + l.cellX + ","
                                    + l.cellZ);
                            if (!probes) {
                                probesMissed++;
                                probesMissedColumns += typedColumns;
                                probesMissedVoid += CellularIslandDensityFunction.chunkMightContainIsland(cx, cz) ? 0 : 1;
                            }
                        } else if (gate) {
                            passedEmpty++;
                        }
                    }
                }
            }
        }
        System.out.println("PAINT GATE chunks " + chunks + " typed " + typedChunks + " passed with no typed column "
                + passedEmpty + " missed by five probes " + probesMissed + " (" + probesMissedColumns + " columns, "
                + probesMissedVoid + " of the chunks stamped void); typed bridge columns " + bridgeColumns);
        assertTrue(typedChunks > 1000, "typed chunks " + typedChunks);
        // The gate stays tight: chunks it lets through with nothing to paint stay well under those with something.
        assertTrue(passedEmpty * 3 < typedChunks, "passed with no typed column " + passedEmpty);
        // Land bridges are rare, so the bridges' own columns are walked again with every island the other types leave
        // eligible a toadstool: every chunk along a bridge with a typed bridge column passes.
        SkyloreConfig.setIslandTypeChanceOverride(IslandType.TOADSTOOL, 1);
        int bridges = 0;
        int bridgeChunks = 0;
        int onBridges = 0;
        for (IslandLayout a : regularLayouts()) {
            for (int[] d : new int[][] {{1, 0}, {0, 1}, {1, 1}, {1, -1}}) {
                IslandLayout b = TerrainProbe.layoutOfCell(a.cellX + d[0], a.cellZ + d[1]);
                if (b == null || b.archetype < 0 || !com.skylore.islands.worldgen.IslandLayout.isLandBridge(a, b)
                        || IslandType.of(a) == IslandType.NONE && IslandType.of(b) == IslandType.NONE) {
                    continue;
                }
                bridges++;
                Set<Long> along = new HashSet<>();
                double len = Math.hypot(b.centerX - a.centerX, b.centerZ - a.centerZ);
                for (double t = 0; t <= len; t += 4.0) {
                    long[] p = com.skylore.islands.worldgen.IslandLayout.unwarp(
                            a.centerX + (b.centerX - a.centerX) * t / len, a.centerZ + (b.centerZ - a.centerZ) * t / len);
                    along.add(((long) Math.floorDiv((int) p[0], 16) << 32) ^ (Math.floorDiv((int) p[1], 16) & 0xFFFFFFFFL));
                }
                for (long key : along) {
                    int cx = (int) (key >> 32);
                    int cz = (int) key;
                    int onChunk = 0;
                    for (int x = cx * 16; x < cx * 16 + 16; x++) {
                        for (int z = cz * 16; z < cz * 16 + 16; z++) {
                            IslandLayout at = com.skylore.islands.worldgen.IslandLayout.layoutContaining(x, z);
                            if (at == null || IslandType.of(at) == IslandType.NONE) {
                                continue;
                            }
                            double wx = x + com.skylore.islands.worldgen.IslandLayout.warpOffsetX(x, z);
                            double wz = z + com.skylore.islands.worldgen.IslandLayout.warpOffsetZ(x, z);
                            onChunk += com.skylore.islands.worldgen.IslandLayout.columnOnIslandOrExtra(at, x, z,
                                    wx, wz) ? 0 : 1;
                        }
                    }
                    if (onChunk > 0) {
                        bridgeChunks++;
                        onBridges += onChunk;
                        assertTrue(TypedReach.mayHoldTypedColumn(cx, cz), "chunk " + cx + "," + cz + " with "
                                + onChunk + " typed bridge columns skipped");
                    }
                }
            }
        }
        System.out.println("PAINT GATE bridges with a typed end " + bridges + ", chunks with typed bridge columns "
                + bridgeChunks + " (" + onBridges + " columns)");
        assertTrue(onBridges > 100, "typed bridge columns " + onBridges);
    }

    /**
     * The paint gate bounds how far the block warp moves across a chunk by its slope: over chunks spread across the
     * test area, no column's offset differs from the middle column's by more than the slope times their distance.
     */
    @Test
    void warpStaysWithinItsSlope() {
        double most = 0.0;
        java.util.Random random = new java.util.Random(7);
        for (int i = 0; i < 3000; i++) {
            int x0 = (random.nextInt(40000) - 20000) & ~15;
            int z0 = (random.nextInt(40000) - 20000) & ~15;
            double midX = com.skylore.islands.worldgen.IslandLayout.warpOffsetX(x0 + 8, z0 + 8);
            double midZ = com.skylore.islands.worldgen.IslandLayout.warpOffsetZ(x0 + 8, z0 + 8);
            for (int x = x0; x < x0 + 16; x++) {
                for (int z = z0; z < z0 + 16; z++) {
                    double d = Math.hypot(x - x0 - 8, z - z0 - 8);
                    if (d == 0.0) {
                        continue;
                    }
                    double dx = Math.abs(com.skylore.islands.worldgen.IslandLayout.warpOffsetX(x, z) - midX);
                    double dz = Math.abs(com.skylore.islands.worldgen.IslandLayout.warpOffsetZ(x, z) - midZ);
                    most = Math.max(most, Math.max(dx, dz) / d);
                }
            }
        }
        System.out.println("WARP SLOPE most " + most + " bound " + TypedReach.WARP_SLOPE);
        assertTrue(most <= TypedReach.WARP_SLOPE, "warp slope " + most);
        assertTrue(most > 0.5, "warp slope " + most);
    }

    private static boolean typedAt(int x, int z) {
        IslandLayout at = com.skylore.islands.worldgen.IslandLayout.layoutContaining(x, z);
        return at != null && IslandType.of(at) != IslandType.NONE;
    }

    /**
     * The mesa, toadstool and archway trace their outlines without taking other islands' columns off, so their canyon,
     * stalk and arch could stand on a column another island holds. Over every one of them in the test area none does:
     * no canyon, stalk or arch column is held by another island's body, satellite, islet or land bridge.
     */
    @Test
    void canyonStalkAndArchStayOnTheirOwnColumns() {
        int[] seen = new int[3];
        int[] other = new int[3];
        List<String> where = new ArrayList<>();
        for (IslandLayout l : regularLayouts()) {
            int type = IslandType.of(l);
            if (type != IslandType.MESA && type != IslandType.TOADSTOOL && type != IslandType.ARCHWAY) {
                continue;
            }
            int kind = type == IslandType.MESA ? 0 : type == IslandType.TOADSTOOL ? 1 : 2;
            long[] c = com.skylore.islands.worldgen.IslandLayout.unwarp(l.centerX, l.centerZ);
            int reach = (int) (l.baseRadius * com.skylore.islands.worldgen.IslandLayout.MAX_SHAPE_SCALE) + 70;
            int minX = (int) c[0] - reach;
            int maxX = (int) c[0] + reach;
            int minZ = (int) c[1] - reach;
            int maxZ = (int) c[1] + reach;
            int[] box = null;
            if (kind == 2) {
                box = ArchwayIsland.archBox(l);
                minX = box[0];
                minZ = box[2];
                maxX = box[3];
                maxZ = box[5];
            }
            for (int x = minX; x <= maxX; x++) {
                for (int z = minZ; z <= maxZ; z++) {
                    boolean on;
                    if (kind == 0) {
                        on = MesaIsland.inCanyon(l, x, z);
                    } else if (kind == 1) {
                        int[] st = ToadstoolIsland.stalkCentre(l);
                        on = Math.hypot(x - st[0], z - st[1]) < ToadstoolIsland.shape(l).stalkR + 1.0;
                    } else {
                        on = false;
                        for (int y = box[1]; y <= box[4] && !on; y++) {
                            on = ArchwayIsland.archBlock(l, x, y, z) != null;
                        }
                    }
                    if (!on) {
                        continue;
                    }
                    seen[kind]++;
                    IslandLayout at = com.skylore.islands.worldgen.IslandLayout.layoutContaining(x, z);
                    if (at != null && (at.cellX != l.cellX || at.cellZ != l.cellZ)) {
                        other[kind]++;
                        if (where.size() < 10) {
                            where.add(IslandType.name(type) + " column " + x + "," + z + " held by cell " + at.cellX
                                    + "," + at.cellZ);
                        }
                    }
                }
            }
        }
        System.out.println("own columns: canyon " + other[0] + " of " + seen[0] + " held by others, stalk " + other[1]
                + " of " + seen[1] + ", arch " + other[2] + " of " + seen[2] + " " + where);
        for (int k = 0; k < 3; k++) {
            assertTrue(seen[k] > 1000, "columns checked " + seen[k]);
        }
        assertEquals(0, other[0] + other[1] + other[2], "held by other islands: " + where);
    }

    /**
     * Both kinds of distance grid are worked out over the square round the warp's greatest reach and kept over the
     * island's own bounding box and a margin: over sample mesas, toadstools, archways, chained islands, paddies and
     * atolls, with and without the other islands' columns taken off, the kept grid reads the same block distance as the
     * whole square on every column inside its box, and the plain grid everywhere the whole square reaches.
     */
    @Test
    void clippedGridsMatchTheWhole() {
        int[] types = {IslandType.MESA, IslandType.TOADSTOOL, IslandType.ARCHWAY, IslandType.CHAINED, IslandType.PADDY,
                IslandType.ATOLL};
        long columns = 0;
        long most = 0;
        long mostWhole = 0;
        try {
            for (int type : types) {
                for (IslandLayout l : spread(type, 4)) {
                    long[] c = com.skylore.islands.worldgen.IslandLayout.unwarp(l.centerX, l.centerZ);
                    for (boolean others : new boolean[] {false, true}) {
                        for (boolean deep : new boolean[] {false, true}) {
                            OutlineGrid.keepWhole = false;
                            OutlineGrid kept = grid(l, c, others, deep);
                            OutlineGrid.keepWhole = true;
                            OutlineGrid whole = grid(l, c, others, deep);
                            OutlineGrid.keepWhole = false;
                            if (!deep) {
                                most = Math.max(most, kept.retainedBytes());
                                mostWhole = Math.max(mostWhole, whole.retainedBytes());
                            }
                            int[] box = deep ? kept.box() : whole.box();
                            for (int x = box[0] - 2; x <= box[2] + 2; x++) {
                                for (int z = box[1] - 2; z <= box[3] + 2; z++) {
                                    boolean inside = x >= kept.box()[0] && x < kept.box()[2] && z >= kept.box()[1]
                                            && z < kept.box()[3];
                                    if (deep && !inside) {
                                        continue;
                                    }
                                    columns++;
                                    if (kept.inDist(x, z) != whole.inDist(x, z)) {
                                        assertEquals(whole.inDist(x, z), kept.inDist(x, z), (deep ? "deep " : "")
                                                + "grid at " + x + "," + z + " on " + IslandType.name(type) + " cell "
                                                + l.cellX + "," + l.cellZ);
                                    }
                                }
                            }
                        }
                    }
                }
            }
        } finally {
            OutlineGrid.keepWhole = false;
        }
        System.out.println("clipped grids: " + columns + " columns compared; most kept by a plain grid " + most
                + " bytes, against " + mostWhole + " for the whole square");
        assertTrue(columns > 1_000_000, "columns " + columns);
    }

    private static OutlineGrid grid(IslandLayout l, long[] c, boolean others, boolean deep) {
        OutlineGrid.Trace t = others ? new OutlineGrid.Trace(l, (int) c[0], (int) c[1], OutlineGrid.others(l))
                : new OutlineGrid.Trace(l, (int) c[0], (int) c[1]);
        return deep ? t.deepGrid() : t.grid();
    }

    /** Every type but frozen changes the body. */
    private static boolean body(int type) {
        return type != IslandType.NONE && type != IslandType.FROZEN;
    }

    @Test
    void noFeaturesOnBodyTypes() {
        int checked = 0;
        int[] perType = new int[IslandType.LAST + 1];
        for (IslandLayout l : regularLayouts()) {
            if (!body(IslandType.of(l))) {
                continue;
            }
            checked++;
            perType[IslandType.of(l)]++;
            for (IslandFeatures.Type t : IslandFeatures.Type.values()) {
                assertFalse(IslandFeatures.hasSite(l, t), t + " site on " + IslandType.name(IslandType.of(l)) + " cell " + l.cellX + "," + l.cellZ);
                assertFalse(IslandFeatures.eligible(t, l), t + " eligible on cell " + l.cellX + "," + l.cellZ);
            }
        }
        assertTrue(checked > 50, "body islands " + checked);
        for (int type : TYPES) {
            assertTrue(type == IslandType.FROZEN || perType[type] > 0, IslandType.name(type) + " never checked");
        }
    }

    @Test
    void frozenHasNoHotSprings() {
        int frozen = 0;
        int ponds = 0;
        int rivers = 0;
        for (IslandLayout l : regularLayouts()) {
            if (!IslandType.isFrozen(l)) {
                continue;
            }
            frozen++;
            assertFalse(IslandFeatures.hasSite(l, IslandFeatures.Type.SPRING), "spring on frozen cell " + l.cellX + "," + l.cellZ);
            assertFalse(IslandFeatures.eligible(IslandFeatures.Type.SPRING, l));
            ponds += IslandFeatures.hasSite(l, IslandFeatures.Type.POND) ? 1 : 0;
            rivers += IslandFeatures.hasSite(l, IslandFeatures.Type.RIVER) ? 1 : 0;
        }
        assertTrue(frozen > 50, "frozen islands " + frozen);
        assertTrue(ponds > 0, "no pond on any frozen island");
        assertTrue(rivers > 0, "no river on any frozen island");
    }

    @Test
    void crashSitesSkipTypedIslands() {
        int[] seen = new int[IslandType.LAST + 1];
        int ordinary = 0;
        int suitable = 0;
        for (IslandLayout l : regularLayouts()) {
            int type = IslandType.of(l);
            if (type == IslandType.NONE) {
                ordinary += Volcano.isVolcano(l) || com.skylore.islands.worldgen.IslandLayout.isBowlArchetype(l.archetype) ? 0 : 1;
                suitable += com.skylore.islands.event.CrashIslandHandler.unsuitableForCrash(l) ? 0 : 1;
                continue;
            }
            seen[type]++;
            assertTrue(com.skylore.islands.event.CrashIslandHandler.unsuitableForCrash(l), IslandType.name(type) + " takes a crash site");
        }
        for (int type : TYPES) {
            assertTrue(seen[type] > 0, IslandType.name(type) + " never seen");
        }
        assertTrue(ordinary > 100);
        assertEquals(ordinary, suitable, "ordinary islands rejected for crash sites");
    }

    /** The block column that holds the island's centre, or null when another island's body owns that column. */
    private static int[] centreColumn(IslandLayout l) {
        long[] c = com.skylore.islands.worldgen.IslandLayout.unwarp(l.centerX, l.centerZ);
        int x = (int) c[0];
        int z = (int) c[1];
        IslandLayout at = com.skylore.islands.worldgen.IslandLayout.layoutContaining(x, z);
        return at != null && at.cellX == l.cellX && at.cellZ == l.cellZ ? new int[] {x, z} : null;
    }

    @Test
    void relocationAvoidsBodyTypes() {
        StructureRelocation.bindOverworldForTests(true);
        try {
            int asked = 0;
            int moved = 0;
            int onBody = 0;
            int[] perType = new int[IslandType.LAST + 1];
            for (IslandLayout l : regularLayouts()) {
                if (!body(IslandType.of(l))) {
                    continue;
                }
                int[] c = centreColumn(l);
                if (c == null) {
                    continue;
                }
                onBody++;
                perType[IslandType.of(l)]++;
                for (int spacing : new int[] {16, 32}) {
                    ChunkPos candidate = new ChunkPos(c[0] >> 4, c[1] >> 4);
                    ChunkPos result = StructureRelocation.relocate(candidate, spacing, 1234, false);
                    asked++;
                    moved += result.equals(candidate) ? 0 : 1;
                    if (result.equals(candidate) && IslandType.structureBlockedAt(result.getMiddleBlockX(), result.getMiddleBlockZ())) {
                        assertTrue(StructureIslandPolicy.boxOnBlockedIsland(result.getMinBlockX(), result.getMinBlockZ(),
                                result.getMaxBlockX(), result.getMaxBlockZ()), "unmoved start on a body island not rejected: " + result);
                    }
                    // A candidate left where it was (nothing better in its region) is turned away by the start check.
                    assertTrue(result.equals(candidate)
                                    || !IslandType.structureBlockedAt(result.getMiddleBlockX(), result.getMiddleBlockZ()),
                            "relocated onto a body island: " + result + " from " + candidate + " spacing " + spacing);
                }
            }
            // A grid of candidates over the whole square, wherever they fall.
            for (int cx = -300; cx < 300; cx += 7) {
                for (int cz = -300; cz < 300; cz += 7) {
                    ChunkPos result = StructureRelocation.relocate(new ChunkPos(cx, cz), 32, 99, false);
                    if (!result.equals(new ChunkPos(cx, cz))) {
                        assertFalse(IslandType.structureBlockedAt(result.getMiddleBlockX(), result.getMiddleBlockZ()),
                                "relocated onto a body island: " + result);
                    }
                }
            }
            assertTrue(onBody > 20, "body islands with their centre " + onBody);
            for (int type : TYPES) {
                assertTrue(type == IslandType.FROZEN || perType[type] > 0, IslandType.name(type) + " never checked");
            }
            assertTrue(moved > 0, "no candidate on a body island was moved off it (" + asked + " asked)");
        } finally {
            StructureRelocation.bindOverworldForTests(false);
        }
    }

    @Test
    void structureStartRejectedOnBodyTypes() {
        int body = 0;
        int frozen = 0;
        int[] perType = new int[IslandType.LAST + 1];
        for (IslandLayout l : regularLayouts()) {
            int type = IslandType.of(l);
            if (type == IslandType.NONE) {
                continue;
            }
            int[] c = centreColumn(l);
            if (c == null) {
                continue;
            }
            boolean rejected = StructureIslandPolicy.boxOnBlockedIsland(c[0] - 2, c[1] - 2, c[0] + 2, c[1] + 2);
            if (body(type)) {
                body++;
                perType[type]++;
                assertTrue(rejected, IslandType.name(type) + " box accepted at cell " + l.cellX + "," + l.cellZ);
                assertTrue(StructureIslandPolicy.startOnBlockedIsland(c[0], c[1], java.util.List.of()), "start column accepted");
                assertTrue(StructureIslandPolicy.startOnBlockedIsland(c[0] + 90, c[1] + 90,
                        java.util.List.of(piece(c[0] - 2, c[1] - 2, c[0] + 2, c[1] + 2))), "pieces accepted on " + IslandType.name(type));
                // A floating void-craft start is never placed where an island column is in reach.
                assertFalse(StructureIslandPolicy.hasOpenSky(c[0], c[1], 0), "open sky over " + IslandType.name(type));
                assertFalse(StructureIslandPolicy.hasOpenSky(c[0] + 5, c[1], 20), "open sky beside " + IslandType.name(type));
            } else if (type == IslandType.FROZEN) {
                frozen++;
                assertFalse(rejected, "frozen box rejected at cell " + l.cellX + "," + l.cellZ);
                assertFalse(StructureIslandPolicy.startOnBlockedIsland(c[0], c[1],
                        java.util.List.of(piece(c[0] - 2, c[1] - 2, c[0] + 2, c[1] + 2))), "frozen start rejected");
            }
        }
        assertTrue(body > 20, "body islands " + body);
        for (int type : TYPES) {
            assertTrue(type == IslandType.FROZEN || perType[type] > 0, IslandType.name(type) + " never checked");
        }
        assertTrue(frozen > 20, "frozen islands " + frozen);
    }

    /**
     * The home the in-game check (seed 20261124) found on fossil -791,3868's east rim, a void craft that starts on an
     * island: the blocked-island check rejects its start and its pieces, so it stood there only because that check was
     * skipped for every void craft, not only for those floating in open sky.
     */
    @Test
    void blockedIslandCheckRejectsTheRimHomeOnTheFossil() {
        TerrainProbe.useSeed(20261124L);
        IslandLayout l = com.skylore.islands.worldgen.IslandLayout.layoutContaining(-737, 3806);
        assertNotNull(l);
        assertTrue(IslandType.isFossil(l), "type " + IslandType.name(IslandType.of(l)));
        assertTrue(StructureIslandPolicy.boxOnBlockedIsland(-745, 3795, -730, 3810), "piece box accepted");
        assertTrue(StructureIslandPolicy.startOnBlockedIsland(-736, 3856, java.util.List.of(piece(-745, 3795, -730, 3810))),
                "start accepted");
    }

    private static net.minecraft.world.level.levelgen.structure.StructurePiece piece(int minX, int minZ, int maxX, int maxZ) {
        return new net.minecraft.world.level.levelgen.structure.StructurePiece(
                net.minecraft.world.level.levelgen.structure.pieces.StructurePieceType.MINE_SHAFT_ROOM, 0,
                new net.minecraft.world.level.levelgen.structure.BoundingBox(minX, 90, minZ, maxX, 104, maxZ)) {
            @Override
            protected void addAdditionalSaveData(net.minecraft.world.level.levelgen.structure.pieces.StructurePieceSerializationContext context,
                    net.minecraft.nbt.CompoundTag tag) {
            }

            @Override
            public void postProcess(net.minecraft.world.level.WorldGenLevel level, net.minecraft.world.level.StructureManager structures,
                    net.minecraft.world.level.chunk.ChunkGenerator generator, net.minecraft.util.RandomSource random,
                    net.minecraft.world.level.levelgen.structure.BoundingBox box, ChunkPos chunk, net.minecraft.core.BlockPos pivot) {
            }
        };
    }
}
