package com.skylore.islands.worldgen;

import com.skylore.islands.worldgen.density.CellularIslandDensityFunction.IslandLayout;

/**
 * Cenote islands: one wide pit near the centre, open to the sky, with a pool and a garden at its foot.
 *
 * <p>Everything here is a pure function of the layout.
 */
public final class CenoteIsland {
    /** The outline comes no nearer the centre than this, in warped blocks, so the pit and its rim fit inside it. */
    public static final double MIN_REACH = 52.0;

    private CenoteIsland() {
    }

    /** True when the outline stays at least {@link #MIN_REACH} from the centre at every heading. */
    public static boolean fits(IslandLayout l) {
        return IslandType.minReach(l) >= MIN_REACH;
    }
}
