package com.skylore.islands.worldgen;

import com.skylore.islands.worldgen.density.CellularIslandDensityFunction.IslandLayout;

/**
 * Mesa islands: a flat-topped table of banded rock over a ledge at the ordinary rim, climbed by one slot canyon that
 * runs in from the ledge along {@link #heading}.
 *
 * <p>Everything here is a pure function of the layout.
 */
public final class MesaIsland {
    /** Highest block a mesa may reach. */
    private static final int CEILING = 304;
    /** Headroom for surface noise over the designed top. */
    private static final int NOISE_MARGIN = 8;
    /** The table stands PLATEAU_MIN over the altitude at radius PLATEAU_FROM_RADIUS, up to PLATEAU_MIN + PLATEAU_SPREAD. */
    private static final int PLATEAU_MIN = 30;
    private static final int PLATEAU_SPREAD = 22;
    private static final int PLATEAU_FROM_RADIUS = 55;
    private static final double PLATEAU_FULL_SPAN = 65.0;
    /** The canyon runs over at most this share of the island's reach along its heading, the rest left to the ledge. */
    private static final double CANYON_SHARE = 0.8;
    /** Blocks of canyon floor per block of climb, so the floor rises in single-block stairs with flat runs between. */
    private static final double RUN_PER_RISE = 1.25;
    /** The canyon's mouth opens this far over the altitude, onto the ledge. */
    private static final int MOUTH_RISE = 2;

    private MesaIsland() {
    }

    /** Height of the table's top over the altitude: 30 blocks on the smallest islands, 52 on the largest. */
    public static int plateau(IslandLayout l) {
        double t = Math.max(0.0, Math.min(1.0, (l.baseRadius - PLATEAU_FROM_RADIUS) / PLATEAU_FULL_SPAN));
        return PLATEAU_MIN + (int) Math.round(PLATEAU_SPREAD * t);
    }

    /** The warped angle, from the centre, along which the canyon runs in from the ledge. */
    public static double heading(IslandLayout l) {
        long h = l.cellHash ^ 0x8EBC6AF09C88C6E3L;
        h *= 0xC2B2AE3D27D4EB4FL;
        h ^= h >>> 33;
        return ((h >>> 40) & 255) * (Math.PI * 2.0 / 256.0);
    }

    /**
     * True when the table's top stays under the world top and the canyon, along its heading, is long enough to climb
     * from the ledge to the top at {@link #RUN_PER_RISE} blocks of floor per block of climb.
     */
    public static boolean fits(IslandLayout l) {
        int plateau = plateau(l);
        return l.altitude + plateau + NOISE_MARGIN <= CEILING
                && CANYON_SHARE * Volcano.effectiveRadius(l, heading(l)) >= RUN_PER_RISE * (plateau - MOUTH_RISE);
    }
}
