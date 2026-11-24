package com.skylore.islands.worldgen;

import com.skylore.islands.worldgen.density.CellularIslandDensityFunction.IslandLayout;

/**
 * Capsized islands: the whole island tilted 20 to 30 degrees, its top a long slope rising to a sheer cliff on the high
 * side.
 *
 * <p>Everything here is a pure function of the layout.
 */
public final class CapsizedIsland {
    /** Highest block a capsized island may reach. */
    private static final int CEILING = 304;
    /** Headroom for surface noise over the designed high side. */
    private static final int NOISE_MARGIN = 8;
    /** The high side stays this far under the top of the band the terrain fills over the altitude. */
    private static final int BAND_MARGIN = 10;
    /**
     * Cliff face height: FACE_MIN at radius FACE_FROM_RADIUS, growing to FACE_MIN + FACE_SPREAD over the next
     * FACE_FULL_SPAN blocks of radius.
     */
    private static final double FACE_MIN = 20.0;
    private static final double FACE_SPREAD = 20.0;
    private static final int FACE_FROM_RADIUS = 45;
    private static final double FACE_FULL_SPAN = 65.0;
    /** Tilt in degrees: TILT_MIN to just under TILT_MIN + TILT_SPREAD. */
    private static final double TILT_MIN = 20.0;
    private static final double TILT_SPREAD = 10.0;
    /** Angles sampled round the outline for {@link #maxReach}. */
    private static final int REACH_SAMPLES = 64;

    private CapsizedIsland() {
    }

    /**
     * True when the island sits low enough for its high side, cliff face included, to stay under the world top and
     * inside the band the terrain fills over the altitude.
     */
    public static boolean fits(IslandLayout l) {
        double rise = faceHeight(l) + Math.tan(tiltRadians(l)) * maxReach(l);
        return l.altitude + rise + NOISE_MARGIN <= CEILING
                && rise <= com.skylore.islands.worldgen.IslandLayout.Y_PAD_ABOVE - BAND_MARGIN;
    }

    /** Height of the sheer face on the high side: 20 blocks on the smallest islands, 40 on the largest. */
    static double faceHeight(IslandLayout l) {
        double t = Math.max(0.0, Math.min(1.0, (l.baseRadius - FACE_FROM_RADIUS) / FACE_FULL_SPAN));
        return FACE_MIN + FACE_SPREAD * t;
    }

    /** The island's tilt in radians, from 20 to 30 degrees by hash. */
    static double tiltRadians(IslandLayout l) {
        long h = (l.cellHash ^ 0x5851F42D4C957F2DL) * 0xC2B2AE3D27D4EB4FL;
        h ^= h >>> 33;
        double fraction = ((h >>> 40) & 1023) / 1024.0;
        return Math.toRadians(TILT_MIN + TILT_SPREAD * fraction);
    }

    /** The farthest the island's outline reaches from its centre, over {@link #REACH_SAMPLES} angles. */
    static double maxReach(IslandLayout l) {
        double reach = 0.0;
        for (int i = 0; i < REACH_SAMPLES; i++) {
            reach = Math.max(reach, Volcano.effectiveRadius(l, i * 2.0 * Math.PI / REACH_SAMPLES));
        }
        return reach;
    }
}
