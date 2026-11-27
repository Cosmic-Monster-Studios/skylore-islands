package com.skylore.islands.worldgen;

import com.skylore.islands.worldgen.density.CellularIslandDensityFunction.IslandLayout;

/**
 * Archway islands: a gap cut straight through the island along {@link #heading} splits it into two low lobes, and one
 * stone arch spans the gap over the centre from lobe to lobe.
 *
 * <p>Everything here is a pure function of the layout.
 */
public final class ArchwayIsland {
    /** Highest block an archway may reach. */
    private static final int CEILING = 304;
    /** Headroom for surface noise over the designed crown. */
    private static final int NOISE_MARGIN = 8;
    /** Each foot of the arch stands this far inside the shorter lobe's reach. */
    private static final int FOOT_INSET = 14;
    /** The arch's span, from foot to foot, stays within these. */
    private static final int MIN_SPAN = 56;
    private static final int MAX_SPAN = 96;
    /** The shorter lobe reaches at least this far from the centre, so the shortest arch's feet fit on both. */
    private static final double MIN_LOBE_REACH = 42.0;
    /** The lobes' tops are levelled to this share of an ordinary island's height. */
    private static final double LOBE_SHARE = 0.6;

    private ArchwayIsland() {
    }

    /** The warped angle, from the centre, of the gap's axis. */
    public static double heading(IslandLayout l) {
        long h = l.cellHash ^ 0x2D358DCCAA6C78A5L;
        h *= 0xC2B2AE3D27D4EB4FL;
        h ^= h >>> 33;
        return ((h >>> 40) & 255) * (Math.PI * 2.0 / 256.0);
    }

    /** How far the shorter lobe reaches from the centre, square to the gap: the lesser of the two outline reaches. */
    public static double lobeReach(IslandLayout l) {
        double a = heading(l);
        return Math.min(Volcano.effectiveRadius(l, a + Math.PI / 2.0), Volcano.effectiveRadius(l, a - Math.PI / 2.0));
    }

    /** The arch's span from foot to foot, as long as the shorter lobe allows: 56 to 96 blocks. */
    public static int span(IslandLayout l) {
        return Math.max(MIN_SPAN, Math.min(MAX_SPAN, 2 * (int) (lobeReach(l) - FOOT_INSET)));
    }

    /** How far the crown rises over the lobes' tops: a quarter of the span. */
    public static int rise(IslandLayout l) {
        return span(l) / 4;
    }

    /** Height of the lobes' levelled tops over the altitude. */
    public static int lobeTop(IslandLayout l) {
        return (int) Math.round(LOBE_SHARE * IslandSurface.plainIslandHeight(l));
    }

    /** True when the shorter lobe holds the shortest arch's foot and the crown stays under the world top. */
    public static boolean fits(IslandLayout l) {
        return lobeReach(l) >= MIN_LOBE_REACH && l.altitude + lobeTop(l) + rise(l) + NOISE_MARGIN <= CEILING;
    }
}
