package com.skylore.islands.worldgen;

import com.skylore.islands.config.SkyloreConfig;
import com.skylore.islands.worldgen.density.CellularIslandDensityFunction;
import com.skylore.islands.worldgen.density.CellularIslandDensityFunction.IslandLayout;
import com.skylore.islands.worldgen.density.OceanBowlContinentalnessDensityFunction;
import net.minecraft.world.level.ChunkPos;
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

    /**
     * The per-chunk mask that lets placed features skip the per-position lookups names the type of every island that
     * holds a column within {@link IslandType#NEAR_CHUNK_PAD} of the chunk, and chunks on ordinary islands away from
     * every typed one answer 0.
     */
    @Test
    void typesNearChunkCoversEveryTypedColumn() {
        int pad = IslandType.NEAR_CHUNK_PAD;
        int[] seen = new int[5];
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

    private static boolean body(int type) {
        return type == IslandType.SHATTERED || type == IslandType.SPIRE || type == IslandType.GEODE;
    }

    @Test
    void noFeaturesOnBodyTypes() {
        int checked = 0;
        for (IslandLayout l : regularLayouts()) {
            if (!body(IslandType.of(l))) {
                continue;
            }
            checked++;
            for (IslandFeatures.Type t : IslandFeatures.Type.values()) {
                assertFalse(IslandFeatures.hasSite(l, t), t + " site on " + IslandType.name(IslandType.of(l)) + " cell " + l.cellX + "," + l.cellZ);
                assertFalse(IslandFeatures.eligible(t, l), t + " eligible on cell " + l.cellX + "," + l.cellZ);
            }
        }
        assertTrue(checked > 50, "body islands " + checked);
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
        int[] seen = new int[5];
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
            for (IslandLayout l : regularLayouts()) {
                if (!body(IslandType.of(l))) {
                    continue;
                }
                int[] c = centreColumn(l);
                if (c == null) {
                    continue;
                }
                onBody++;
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
            assertTrue(moved > 0, "no candidate on a body island was moved off it (" + asked + " asked)");
        } finally {
            StructureRelocation.bindOverworldForTests(false);
        }
    }

    @Test
    void structureStartRejectedOnBodyTypes() {
        int body = 0;
        int frozen = 0;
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
                assertTrue(rejected, IslandType.name(type) + " box accepted at cell " + l.cellX + "," + l.cellZ);
                assertTrue(StructureIslandPolicy.startOnBlockedIsland(c[0], c[1], java.util.List.of()), "start column accepted");
                assertTrue(StructureIslandPolicy.startOnBlockedIsland(c[0] + 90, c[1] + 90,
                        java.util.List.of(piece(c[0] - 2, c[1] - 2, c[0] + 2, c[1] + 2))), "pieces accepted on " + IslandType.name(type));
                // A floating void-craft start is never placed where an island column is in reach.
                assertFalse(StructureIslandPolicy.hasOpenSky(c[0], c[1], 0), "open sky over " + IslandType.name(type));
                assertFalse(StructureIslandPolicy.hasOpenSky(c[0] + 5, c[1], 20), "open sky beside " + IslandType.name(type));
            } else {
                frozen++;
                assertFalse(rejected, "frozen box rejected at cell " + l.cellX + "," + l.cellZ);
                assertFalse(StructureIslandPolicy.startOnBlockedIsland(c[0], c[1],
                        java.util.List.of(piece(c[0] - 2, c[1] - 2, c[0] + 2, c[1] + 2))), "frozen start rejected");
            }
        }
        assertTrue(body > 20, "body islands " + body);
        assertTrue(frozen > 20, "frozen islands " + frozen);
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
