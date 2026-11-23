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
        } finally {
            SkyloreConfig.clearTestOverride();
        }
    }
}
