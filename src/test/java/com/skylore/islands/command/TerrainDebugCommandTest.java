package com.skylore.islands.command;

import com.skylore.islands.cutscene.ArrivalCutscene;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** {@code /skylore_islands debug feature} refuses where there are no islands, and during the cutscenes (Task 11b). */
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
}
