package com.skylore.islands.gameplay;

import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.fail;

/** Where a fall into the void ends: back where the player last stood, unless they were far from it. */
class VoidFallRescueTest {
    private static final BlockPos FOOTING = new BlockPos(0, 100, 0);
    private static final BlockPos NEAREST = new BlockPos(950, 80, 0);

    @Test
    void fellCloseBy() {
        // A neighbour may well be closer than the footing here. It still isn't where the player fell from.
        assertEquals(FOOTING, VoidFallProtectionHandler.rescueTarget(FOOTING, 300, 0, () -> NEAREST));
    }

    @Test
    void aFallCloseByNeverLooksForTheNearestIsland() {
        assertEquals(FOOTING, VoidFallProtectionHandler.rescueTarget(FOOTING, -20, 35, () -> fail("not needed")));
    }

    @Test
    void theRangeIsMeasuredFlat() {
        assertEquals(FOOTING, VoidFallProtectionHandler.rescueTarget(FOOTING, 512, 0, () -> NEAREST));
        assertEquals(NEAREST, VoidFallProtectionHandler.rescueTarget(FOOTING, 513, 0, () -> NEAREST));
        assertEquals(NEAREST, VoidFallProtectionHandler.rescueTarget(FOOTING, 400, 400, () -> NEAREST));
    }

    @Test
    void flewFar() {
        assertEquals(NEAREST, VoidFallProtectionHandler.rescueTarget(FOOTING, 900, 0, () -> NEAREST));
        assertEquals(NEAREST, VoidFallProtectionHandler.rescueTarget(FOOTING, 3_000_000, -3_000_000, () -> NEAREST));
    }

    @Test
    void neverStoodAnywhere() {
        assertEquals(NEAREST, VoidFallProtectionHandler.rescueTarget(null, 300, 0, () -> NEAREST));
    }
}
