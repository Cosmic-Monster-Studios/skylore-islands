package com.skylore.islands.worldgen;

import com.skylore.islands.worldgen.density.CellularIslandDensityFunction.IslandLayout;

/**
 * Rooted islands: a giant tree on an ordinary island, its roots hanging far under the island.
 *
 * <p>Everything here is a pure function of the layout.
 */
public final class RootedIsland {
    /** Highest block a rooted island's canopy may reach. */
    private static final int CEILING = 304;
    /** Headroom for surface noise over the plain top. */
    private static final int NOISE_MARGIN = 8;
    /** The trunk rises at least this far over the plain island top. */
    static final int MIN_TRUNK = 30;
    /** The canopy rises this far over the trunk's top. */
    static final int CANOPY_RISE = 14;

    private RootedIsland() {
    }

    /** True when the island sits low enough for the shortest tree's canopy to stay under the world top. */
    public static boolean fits(IslandLayout l) {
        return l.altitude + IslandSurface.plainIslandHeight(l) + MIN_TRUNK + CANOPY_RISE + NOISE_MARGIN <= CEILING;
    }
}
