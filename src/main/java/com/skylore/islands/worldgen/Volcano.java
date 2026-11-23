package com.skylore.islands.worldgen;

import com.skylore.islands.config.SkyloreConfig;
import com.skylore.islands.worldgen.density.CellularIslandDensityFunction;
import com.skylore.islands.worldgen.density.CellularIslandDensityFunction.IslandLayout;
import com.skylore.islands.worldgen.density.OceanBowlContinentalnessDensityFunction;

/**
 * Which islands are volcanoes, chosen from each island's own hash so the answer never depends on query order.
 * Only large regular Overworld islands qualify, and only when the cone fits under the world top.
 */
public final class Volcano {
    private static final byte UNKNOWN = 0;
    private static final byte NO = 1;
    private static final byte YES = 2;

    /** Cones lower than this read as a bump, not a volcano. */
    private static final double MIN_RISE = 15.0;
    private static final double MAX_RISE = 60.0;
    private static final double MIN_BASE_RISE = 25.0;
    private static final int MIN_BASE_RADIUS = 70;
    /** Highest block a volcano may reach. */
    private static final int CEILING = 304;
    /** Headroom for surface noise on top of the plain island height. */
    private static final int NOISE_MARGIN = 8;

    private Volcano() {
    }

    public static boolean isVolcano(IslandLayout l) {
        byte state = l.volcanoState;
        if (state == UNKNOWN) {
            state = compute(l) ? YES : NO;
            l.volcanoState = state;
        }
        return state == YES;
    }

    /** Height the cone adds over the island's plain top, 0 when the island is not a volcano. */
    public static double rise(IslandLayout l) {
        return isVolcano(l) ? riseOf(l) : 0.0;
    }

    private static boolean compute(IslandLayout l) {
        int chance = SkyloreConfig.volcanoChance();
        if (chance <= 0 || l.mega || CellularIslandDensityFunction.usingNetherLayout() || l.baseRadius < MIN_BASE_RADIUS
                || !(l.archetype == 0 || l.archetype == 2 || l.archetype == 3)
                || (l.cellX == 0 && l.cellZ == 0)
                || OceanBowlContinentalnessDensityFunction.isMushroomIsland(l)) {
            return false;
        }
        long h = l.cellHash ^ 0x5DEECE66DL;
        h *= 0xC2B2AE3D27D4EB4FL;
        h ^= h >>> 33;
        return Math.floorMod(h, (long) chance) == 0 && riseOf(l) >= MIN_RISE;
    }

    private static double riseOf(IslandLayout l) {
        double want = Math.max(MIN_BASE_RISE, Math.min(MAX_RISE, 0.35 * l.baseRadius));
        int islandHeight = 34 + (int) ((l.cellHash >> 3) & 15);
        double cap = CEILING - l.altitude - islandHeight - NOISE_MARGIN;
        return Math.min(want, cap);
    }
}
