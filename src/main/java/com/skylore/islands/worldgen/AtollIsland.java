package com.skylore.islands.worldgen;

import com.skylore.islands.worldgen.density.CellularIslandDensityFunction.IslandLayout;

/**
 * Atoll islands: a low ring round a round hole straight through the island, a lagoon running round the ring's crest.
 *
 * <p>Everything here is a pure function of the layout.
 */
public final class AtollIsland {
    /** The hole's radius stays within these, in warped blocks. */
    public static final double MIN_HOLE = 24.0;
    public static final double MAX_HOLE = 44.0;
    /** The hole's radius is this share of the outline's least reach, within the bounds above. */
    private static final double HOLE_SHARE = 0.4;
    /** The ring is at least this wide at its narrowest, in warped blocks. */
    public static final double MIN_RING = 36.0;

    private AtollIsland() {
    }

    /** The hole's radius: 0.4 of the outline's least reach, 24 to 44 blocks. */
    public static double holeRadius(IslandLayout l) {
        return Math.max(MIN_HOLE, Math.min(MAX_HOLE, HOLE_SHARE * IslandType.minReach(l)));
    }

    /** True when the ring round the hole is at least {@link #MIN_RING} wide at every heading. */
    public static boolean fits(IslandLayout l) {
        return IslandType.minReach(l) >= holeRadius(l) + MIN_RING;
    }
}
