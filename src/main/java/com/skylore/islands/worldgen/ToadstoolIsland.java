package com.skylore.islands.worldgen;

import com.skylore.islands.worldgen.density.CellularIslandDensityFunction.IslandLayout;

/**
 * Toadstool islands: the island a wide mushroom cap on a narrow stalk, the cap's rim hanging down as a lip.
 *
 * <p>Everything here is a pure function of the layout.
 */
public final class ToadstoolIsland {
    /** The stalk's radius is this share of the island's radius, and never under MIN_STALK blocks. */
    private static final double STALK_SHARE = 0.24;
    private static final double MIN_STALK = 12.0;
    /** The cap overhangs the stalk by at least this many blocks at every heading. */
    private static final double MIN_OVERHANG = 24.0;

    private ToadstoolIsland() {
    }

    /** The stalk's radius in blocks, measured in warped distance from the centre. */
    public static double stalkRadius(IslandLayout l) {
        return Math.max(MIN_STALK, STALK_SHARE * l.baseRadius);
    }

    /** True when the cap, where the outline comes nearest the centre, still overhangs the stalk by MIN_OVERHANG. */
    public static boolean fits(IslandLayout l) {
        return IslandType.minReach(l) >= stalkRadius(l) + MIN_OVERHANG;
    }
}
