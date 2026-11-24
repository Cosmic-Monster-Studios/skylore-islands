package com.skylore.islands.worldgen;

import com.skylore.islands.config.SkyloreConfig;
import com.skylore.islands.worldgen.density.CellularIslandDensityFunction.IslandLayout;

/**
 * Cascade islands: a lake on the island spilling over a notch and down a tall face into a pool on a lower shelf.
 *
 * <p>Everything here is a pure function of the layout.
 */
public final class CascadeIsland {
    /** The pool lies at least this far under the lake. */
    static final int MIN_DROP = 30;
    /** The lake's surface sits this share of the plain island top over the altitude. */
    private static final double LAKE_SHARE = 0.6;

    private CascadeIsland() {
    }

    /** True when the island sits high enough for the pool, at the shortest drop, to stay above the lowest islands. */
    public static boolean fits(IslandLayout l) {
        return l.altitude + lakeDy(l) - MIN_DROP >= SkyloreConfig.minIslandAltitude();
    }

    /** Height of the lake's surface over the altitude. */
    static int lakeDy(IslandLayout l) {
        return (int) Math.round(LAKE_SHARE * IslandSurface.plainIslandHeight(l));
    }
}
