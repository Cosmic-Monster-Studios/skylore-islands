package com.skylore.islands.command;

import com.skylore.islands.cutscene.ArrivalCutscene;
import com.skylore.islands.config.SkyloreConfig;
import com.skylore.islands.worldgen.IslandFeatures;
import com.skylore.islands.worldgen.TerrainProbe;
import com.skylore.islands.worldgen.Volcano;
import com.skylore.islands.worldgen.density.CellularIslandDensityFunction;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** {@code /skylore_islands debug feature} refuses where there are no islands, and during the cutscenes. */
class TerrainDebugCommandTest {

    @Test
    void refusesWithoutIslands() {
        String transit = TerrainDebugCommand.refusal(ArrivalCutscene.TRANSIT, false, false);
        assertNotNull(transit, "the transit dimension has no islands");
        assertTrue(transit.contains("skylore_islands:transit") && transit.contains("Overworld and the Nether"), transit);
        assertNotNull(TerrainDebugCommand.refusal(Level.END, false, false), "the End has no islands");
    }

    @Test
    void refusesDuringCutscenes() {
        assertNotNull(TerrainDebugCommand.refusal(Level.OVERWORLD, true, true));
    }

    @Test
    void runsInIslandDimensions() {
        assertNull(TerrainDebugCommand.refusal(Level.OVERWORLD, true, false));
        assertNull(TerrainDebugCommand.refusal(Level.NETHER, true, false));
    }

    @Test
    void volcanoIsAKnownTypeName() {
        assertTrue(TerrainDebugCommand.typeNames().contains("volcano"), TerrainDebugCommand.typeNames());
        assertTrue(TerrainDebugCommand.isVolcanoName("volcano"));
        assertTrue(TerrainDebugCommand.isVolcanoName("Volcano"));
        assertFalse(TerrainDebugCommand.isVolcanoName("tor"));
    }

    @Test
    void findsAVolcanoWithinTheUsualSearch() {
        SkyloreConfig.setTestOverride(512, 60, 260, 65, 230);
        try {
            TerrainProbe.useSeed(TerrainProbe.SEED);
            int[] hit = TerrainDebugCommand.findVolcano(0, 0, IslandFeatures.NEAREST_CELLS);
            assertNotNull(hit, "a volcano within " + IslandFeatures.NEAREST_CELLS + " cells");
            var l = com.skylore.islands.worldgen.IslandLayout.layoutContaining(hit[0], hit[2]);
            assertNotNull(l);
            assertTrue(Volcano.isVolcano(l), "hit is on a volcano");
            assertTrue(Volcano.onConeBody(l, hit[0], hit[2]));
            assertTrue(hit[1] > l.altitude, "above the island");
            // Over the crater's lava, at its level, wherever the warp puts the crater relative to the centre.
            var w = com.skylore.islands.worldgen.IslandWater.waterColumnAt(hit[0], hit[2]);
            assertNotNull(w, "hit over a crater column");
            assertTrue(w.lava && w.seabedY < w.waterLevel, "hit over lava");
            assertEquals(Volcano.lavaLevel(l), hit[1], "hovers from the lava level");
        } finally {
            SkyloreConfig.clearTestOverride();
        }
    }

    @Test
    void islandTypesAreKnownNames() {
        for (String name : new String[] {"shattered", "spire", "geode", "frozen"}) {
            assertTrue(TerrainDebugCommand.typeNames().contains(name), TerrainDebugCommand.typeNames());
            assertEquals(name, com.skylore.islands.worldgen.IslandType.name(TerrainDebugCommand.islandTypeOf(name.toUpperCase())));
        }
        assertEquals(com.skylore.islands.worldgen.IslandType.NONE, TerrainDebugCommand.islandTypeOf("tor"));
    }

    @Test
    void debugNamesCoverEveryType() {
        for (int type = 1; type <= com.skylore.islands.worldgen.IslandType.LAST; type++) {
            String name = com.skylore.islands.worldgen.IslandType.name(type);
            assertEquals(type, TerrainDebugCommand.islandTypeOf(name), name);
            assertTrue(TerrainDebugCommand.typeNames().contains(name), TerrainDebugCommand.typeNames());
        }
    }

    @Test
    void findsEachIslandType() {
        SkyloreConfig.setTestOverride(512, 60, 260, 65, 230);
        try {
            TerrainProbe.useSeed(TerrainProbe.SEED);
            for (int type = com.skylore.islands.worldgen.IslandType.SHATTERED; type <= com.skylore.islands.worldgen.IslandType.FROZEN; type++) {
                int[] hit = TerrainDebugCommand.findIslandOfType(type, 0, 0, TerrainDebugCommand.TYPE_SEARCH_CELLS);
                String name = com.skylore.islands.worldgen.IslandType.name(type);
                assertNotNull(hit, "a " + name + " island within " + TerrainDebugCommand.TYPE_SEARCH_CELLS + " cells");
                assertTrue(hit[1] > 60, name + " lands above the sea of void: " + hit[1]);
            }
        } finally {
            SkyloreConfig.clearTestOverride();
        }
    }

    /** The debug command lands over a rooted island's canopy, as it lands over a geode's dome. */
    @Test
    void debugLandsOverTheCanopy() {
        SkyloreConfig.setTestOverride(512, 60, 260, 65, 230);
        try {
            TerrainProbe.useSeed(TerrainProbe.SEED);
            int[] hit = TerrainDebugCommand.findIslandOfType(com.skylore.islands.worldgen.IslandType.ROOTED, 0, 0,
                    TerrainDebugCommand.TYPE_SEARCH_CELLS);
            assertNotNull(hit, "a rooted island within " + TerrainDebugCommand.TYPE_SEARCH_CELLS + " cells");
            var l = com.skylore.islands.worldgen.IslandLayout.layoutContaining(hit[0], hit[2]);
            assertNotNull(l);
            assertTrue(com.skylore.islands.worldgen.IslandType.isRooted(l), "lands on a rooted island");
            int canopyTop = com.skylore.islands.worldgen.RootedIsland.treeBox(l)[4];
            assertTrue(hit[1] > canopyTop, "lands at " + hit[1] + ", the canopy's top at " + canopyTop);
        } finally {
            SkyloreConfig.clearTestOverride();
        }
    }

    /** The debug command lands over a stormcap's spire, its lightning rod included. */
    @Test
    void debugLandsOverTheSpire() {
        SkyloreConfig.setTestOverride(512, 60, 260, 65, 230);
        try {
            TerrainProbe.useSeed(TerrainProbe.SEED);
            int[] hit = TerrainDebugCommand.findIslandOfType(com.skylore.islands.worldgen.IslandType.STORMCAP, 0, 0,
                    TerrainDebugCommand.TYPE_SEARCH_CELLS);
            assertNotNull(hit, "a stormcap within " + TerrainDebugCommand.TYPE_SEARCH_CELLS + " cells");
            var l = com.skylore.islands.worldgen.IslandLayout.layoutContaining(hit[0], hit[2]);
            assertNotNull(l);
            assertTrue(com.skylore.islands.worldgen.IslandType.isStormcap(l), "lands on a stormcap");
            int spireTop = com.skylore.islands.worldgen.StormcapIsland.spireBox(l)[4];
            assertTrue(hit[1] > spireTop, "lands at " + hit[1] + ", the spire's top at " + spireTop);
        } finally {
            SkyloreConfig.clearTestOverride();
        }
    }

    /** The debug command lands on an archway's crown, not over the gap under its centre. */
    @Test
    void debugLandsOnTheCrown() {
        SkyloreConfig.setTestOverride(512, 60, 260, 65, 230);
        try {
            TerrainProbe.useSeed(TerrainProbe.SEED);
            int[] hit = TerrainDebugCommand.findIslandOfType(com.skylore.islands.worldgen.IslandType.ARCHWAY, 0, 0,
                    TerrainDebugCommand.TYPE_SEARCH_CELLS);
            assertNotNull(hit, "an archway within " + TerrainDebugCommand.TYPE_SEARCH_CELLS + " cells");
            var l = com.skylore.islands.worldgen.IslandLayout.layoutContaining(hit[0], hit[2]);
            assertNotNull(l);
            assertTrue(com.skylore.islands.worldgen.IslandType.isArchway(l), "lands on an archway");
            assertArrayEquals(com.skylore.islands.worldgen.ArchwayIsland.crownTop(l), hit, "lands on the crown");
        } finally {
            SkyloreConfig.clearTestOverride();
        }
    }
    /** The debug command lands on a cenote's lip at the ledge's head, beside the mouth, on solid ground. */
    @Test
    void debugLandsOverTheMouth() {
        SkyloreConfig.setTestOverride(512, 60, 260, 65, 230);
        try {
            TerrainProbe.useSeed(TerrainProbe.SEED);
            int[] hit = TerrainDebugCommand.findIslandOfType(com.skylore.islands.worldgen.IslandType.CENOTE, 0, 0,
                    TerrainDebugCommand.TYPE_SEARCH_CELLS);
            assertNotNull(hit, "a cenote within " + TerrainDebugCommand.TYPE_SEARCH_CELLS + " cells");
            var l = com.skylore.islands.worldgen.IslandLayout.layoutContaining(hit[0], hit[2]);
            assertNotNull(l);
            assertTrue(com.skylore.islands.worldgen.IslandType.isCenote(l), "lands on a cenote");
            assertArrayEquals(com.skylore.islands.worldgen.CenoteIsland.mouthTop(l), hit, "lands at the mouth");
            assertTrue(TerrainProbe.solid(hit[0], hit[1], hit[2]), "solid under the landing");
            assertFalse(TerrainProbe.solid(hit[0], hit[1] + 1, hit[2]), "open over the landing");
        } finally {
            SkyloreConfig.clearTestOverride();
        }
    }

    @Test
    void debugLandsOverTheRing() {
        SkyloreConfig.setTestOverride(512, 60, 260, 65, 230);
        try {
            TerrainProbe.useSeed(TerrainProbe.SEED);
            int[] hit = TerrainDebugCommand.findIslandOfType(com.skylore.islands.worldgen.IslandType.ATOLL, 0, 0,
                    TerrainDebugCommand.TYPE_SEARCH_CELLS);
            assertNotNull(hit, "an atoll within " + TerrainDebugCommand.TYPE_SEARCH_CELLS + " cells");
            var l = com.skylore.islands.worldgen.IslandLayout.layoutContaining(hit[0], hit[2]);
            assertNotNull(l);
            assertTrue(com.skylore.islands.worldgen.IslandType.isAtoll(l), "lands on an atoll");
            assertArrayEquals(com.skylore.islands.worldgen.AtollIsland.ringTop(l), hit, "lands on the ring's top");
            assertFalse(com.skylore.islands.worldgen.AtollIsland.inHole(l, hit[0], hit[2]), "lands over the hole");
            // The bank's top block is laid by its floor patch; the terrain under it is solid within a few blocks.
            assertTrue(TerrainProbe.solid(hit[0], hit[1] - 3, hit[2]), "solid under the landing");
            assertFalse(TerrainProbe.solid(hit[0], hit[1] + 1, hit[2]), "open over the landing");
        } finally {
            SkyloreConfig.clearTestOverride();
        }
    }

    @Test
    void debugLandsOnTheBolt() {
        SkyloreConfig.setTestOverride(512, 60, 260, 65, 230);
        try {
            TerrainProbe.useSeed(TerrainProbe.SEED);
            int[] hit = TerrainDebugCommand.findIslandOfType(com.skylore.islands.worldgen.IslandType.CHAINED, 0, 0,
                    TerrainDebugCommand.TYPE_SEARCH_CELLS);
            assertNotNull(hit, "a chained island within " + TerrainDebugCommand.TYPE_SEARCH_CELLS + " cells");
            var l = com.skylore.islands.worldgen.IslandLayout.layoutContaining(hit[0], hit[2]);
            assertNotNull(l);
            assertTrue(com.skylore.islands.worldgen.IslandType.isChained(l), "lands on a chained island");
            assertTrue(com.skylore.islands.worldgen.ChainedIsland.anchorCount(l) > 0, "the island holds chains");
            assertArrayEquals(com.skylore.islands.worldgen.ChainedIsland.boltTop(l), hit, "lands on the bolt's plate");
            assertTrue(com.skylore.islands.worldgen.ChainedIsland.chainBlock(l, hit[0], hit[1], hit[2]) != null,
                    "the plate under the landing");
            assertFalse(com.skylore.islands.worldgen.ChainedIsland.slotAt(l, hit[0], hit[2]), "lands over a slot");
            for (int y = hit[1] + 1; y <= hit[1] + 2; y++) {
                assertFalse(TerrainProbe.solid(hit[0], y, hit[2]), "rock over the landing");
                assertNull(com.skylore.islands.worldgen.ChainedIsland.chainBlock(l, hit[0], y, hit[2]),
                        "chain over the landing");
            }
        } finally {
            SkyloreConfig.clearTestOverride();
        }
    }

    @Test
    void debugLandsAtTheCentreWithoutChains() {
        SkyloreConfig.setTestOverride(512, 60, 260, 65, 230);
        try {
            TerrainProbe.useSeed(TerrainProbe.SEED);
            var l = TerrainProbe.findLayout(o -> com.skylore.islands.worldgen.IslandType.isChained(o)
                    && com.skylore.islands.worldgen.ChainedIsland.anchorCount(o) == 0, 100);
            assertNotNull(l, "a chained island without chains");
            long[] c = com.skylore.islands.worldgen.IslandLayout.unwarp(l.centerX, l.centerZ);
            int[] hit = TerrainDebugCommand.findIslandOfType(com.skylore.islands.worldgen.IslandType.CHAINED,
                    (int) c[0], (int) c[1], 0);
            assertNotNull(hit);
            assertEquals((int) c[0], hit[0], "lands on the centre column");
            assertEquals((int) c[1], hit[2], "lands on the centre column");
            assertEquals(com.skylore.islands.worldgen.IslandVolume.solidTopY(hit[0], hit[2]), hit[1], "over its top");
        } finally {
            SkyloreConfig.clearTestOverride();
        }
    }
}
