package com.skylore.islands.worldgen;

import com.skylore.islands.worldgen.density.CellularIslandDensityFunction.IslandLayout;

/** Spire islands: a rock column that stands well over the island's ground. */
public final class SpireIsland {
    /** The column's top stands at least this far over the plain island top. */
    static final int MIN_RISE = 80;
    /** Highest block a spire may reach. */
    private static final int CEILING = 304;
    /** Headroom for surface noise over the plain top and the column. */
    private static final int NOISE_MARGIN = 8;

    private SpireIsland() {
    }

    /** True when the island sits low enough for a column {@link #MIN_RISE} high to stay under the world top. */
    public static boolean fits(IslandLayout l) {
        return l.altitude + IslandSurface.plainIslandHeight(l) + MIN_RISE + NOISE_MARGIN <= CEILING;
    }
}
