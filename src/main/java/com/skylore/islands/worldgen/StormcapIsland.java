package com.skylore.islands.worldgen;

import com.skylore.islands.worldgen.density.CellularIslandDensityFunction.IslandLayout;

/**
 * Stormcap islands: a steep scorched horn in the middle of the island with a copper spire on its peak, a lightning rod
 * on top.
 *
 * <p>Everything here is a pure function of the layout.
 */
public final class StormcapIsland {
    /** Highest block a stormcap may reach. */
    private static final int CEILING = 304;
    /** Headroom for surface noise over the designed peak. */
    private static final int NOISE_MARGIN = 8;
    /** The highest the peak stands over the altitude. */
    private static final int MAX_PEAK = 86;
    /** The horn rises HORN_MIN, plus up to HORN_SPREAD - 1 by hash, over an ordinary island's top. */
    private static final int HORN_MIN = 30;
    private static final int HORN_SPREAD = 16;
    /** The tuff brick collar the spire stands on, in blocks. */
    public static final int COLLAR = 2;
    /** The tallest copper spire, in blocks: peak, collar, spire and rod stay within 109 of the altitude. */
    public static final int SPIKE_MAX = 20;

    private StormcapIsland() {
    }

    /** Height of the horn's peak over the altitude: 30 to 45 over the ordinary top, never over 86. */
    public static int peak(IslandLayout l) {
        long h = l.cellHash ^ 0x5851F42D4C957F2DL;
        h *= 0xC2B2AE3D27D4EB4FL;
        h ^= h >>> 33;
        int horn = HORN_MIN + (int) ((h >>> 44) & (HORN_SPREAD - 1));
        return Math.min(MAX_PEAK, IslandSurface.plainIslandHeight(l) + horn);
    }

    /** True when the tallest spire and its rod, on the collar on the peak, stay under the world top. */
    public static boolean fits(IslandLayout l) {
        return l.altitude + peak(l) + COLLAR + SPIKE_MAX + 1 + NOISE_MARGIN <= CEILING;
    }
}
