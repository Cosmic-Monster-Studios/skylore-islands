package com.skylore.islands.worldgen;

import com.skylore.islands.worldgen.density.CellularIslandDensityFunction.IslandLayout;

/** Geode islands: a flat basalt dome over the island's centre with a chamber inside. */
public final class GeodeIsland {
    /** The dome covers this share of the island's base radius. */
    static final double DOME_SHARE = 0.7;
    /** The dome is this share as high as it is wide at its foot. */
    static final double DOME_FLATNESS = 0.5;
    /** Highest block a geode dome may reach. */
    private static final int CEILING = 304;
    /** Headroom for surface noise over the plain top and the dome. */
    private static final int NOISE_MARGIN = 8;

    private GeodeIsland() {
    }

    /** Radius of the dome at its foot. */
    static double domeRadius(IslandLayout l) {
        return DOME_SHARE * l.baseRadius;
    }

    /** Height of the dome over the island's plain top. */
    static double domeHeight(IslandLayout l) {
        return DOME_FLATNESS * domeRadius(l);
    }

    /** True when the island sits low enough for its dome to stay under the world top. */
    public static boolean fits(IslandLayout l) {
        return l.altitude + IslandSurface.plainIslandHeight(l) + domeHeight(l) + NOISE_MARGIN <= CEILING;
    }
}
