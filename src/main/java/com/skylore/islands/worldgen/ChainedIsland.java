package com.skylore.islands.worldgen;

import com.skylore.islands.worldgen.density.CellularIslandDensityFunction.IslandLayout;

/**
 * Chained islands: a thin island tethered to anchor rocks that hang under it, inside its own outline. A chain climbs
 * from each anchor at 45 degrees and comes out on the surface.
 *
 * <p>Everything here is a pure function of the layout.
 */
public final class ChainedIsland {
    /** The deepest an anchor's lowest block hangs under the altitude. */
    public static final int ANCHOR_DEEPEST = 82;
    /** The anchors' lowest blocks stay at or over this Y, a few blocks over the world's floor. */
    private static final int FLOOR_Y = -60;
    /** Islands this wide or wider hold 3 anchors, smaller ones 2. */
    private static final int THREE_ANCHOR_RADIUS = 70;
    /** Each anchor's centre lies ANCHOR_OUT_MIN to ANCHOR_OUT_MIN + ANCHOR_OUT_SPREAD blocks from the island's centre. */
    private static final double ANCHOR_OUT_MIN = 18.0;
    private static final double ANCHOR_OUT_SPREAD = 4.0;
    /** Each anchor's heading strays this far, either way, from an even spacing round the centre. */
    private static final double ANCHOR_STRAY = Math.toRadians(20.0);
    /** A chain heads toward the island's centre, turned this far aside. */
    private static final double CHAIN_ASIDE = Math.toRadians(25.0);
    /** The shallowest anchor top, under the altitude, that {@link #planned} lays the chains out for. */
    private static final int SHALLOWEST_ANCHOR_TOP = 40;
    /** The surface where a chain comes out stands at most this share of an ordinary island's height. */
    private static final double SURFACE_SHARE = 0.35;
    /** A chain comes out at least this far inside the outline. */
    private static final double EXIT_INSET = 10.0;
    /** The widest anchor's radius, and the points sampled round that circle to check it lies on the island. */
    private static final double ANCHOR_RIM = 11.0;
    private static final int RIM_SAMPLES = 8;
    /** Every point of an anchor's rim lies within this share of the outline's reach at its heading. */
    private static final double RIM_SHARE = 0.85;
    /** Values per anchor in {@link #planned}. */
    public static final int ANCHOR_STRIDE = 5;

    private ChainedIsland() {
    }

    /**
     * Each anchor and its chain, laid out for the shallowest anchor top (40 under the altitude) and the highest surface
     * where the chain comes out ({@link #SURFACE_SHARE} of an ordinary island's height): {@link #ANCHOR_STRIDE} values
     * per anchor, in warped blocks from the island's centre: the anchor's centre (x, z), its chain's heading (radians,
     * measured as {@code atan2(dz, dx)} but not wrapped), and the point (x, z) where the chain comes out on the surface.
     * 2 anchors, 3 from radius 70, spaced evenly round the centre from a heading by hash, each straying up to 20 degrees
     * and lying 18 to 22 blocks out. Each chain heads toward the centre turned 25 degrees aside and rises one block per
     * block of run.
     */
    public static double[] planned(IslandLayout l) {
        long h = l.cellHash ^ 0x7C3E1A9F25B6D84DL;
        h *= 0xC2B2AE3D27D4EB4FL;
        h ^= h >>> 33;
        int anchors = l.baseRadius >= THREE_ANCHOR_RADIUS ? 3 : 2;
        double first = ((h >>> 40) & 255) * (Math.PI * 2.0 / 256.0);
        double run = SHALLOWEST_ANCHOR_TOP + SURFACE_SHARE * IslandSurface.plainIslandHeight(l);
        double[] out = new double[anchors * ANCHOR_STRIDE];
        for (int i = 0; i < anchors; i++) {
            double stray = (((h >>> (8 * i)) & 255) / 255.0 * 2.0 - 1.0) * ANCHOR_STRAY;
            double reach = ANCHOR_OUT_MIN + ((h >>> (24 + 4 * i)) & 15) / 15.0 * ANCHOR_OUT_SPREAD;
            double a = first + i * Math.PI * 2.0 / anchors + stray;
            double ax = reach * Math.cos(a);
            double az = reach * Math.sin(a);
            double heading = a + Math.PI + CHAIN_ASIDE;
            int o = i * ANCHOR_STRIDE;
            out[o] = ax;
            out[o + 1] = az;
            out[o + 2] = heading;
            out[o + 3] = ax + run * Math.cos(heading);
            out[o + 4] = az + run * Math.sin(heading);
        }
        return out;
    }

    /**
     * True when every chain comes out at least 10 blocks inside the outline, every anchor's widest rim lies well inside
     * it (an anchor spans a wide arc of a lobed outline, so its centre's heading alone does not vouch for it), and the
     * deepest anchor stays a few blocks over the world's floor.
     */
    public static boolean fits(IslandLayout l) {
        if (l.altitude - ANCHOR_DEEPEST < FLOOR_Y) {
            return false;
        }
        double[] p = planned(l);
        for (int o = 0; o < p.length; o += ANCHOR_STRIDE) {
            double ex = p[o + 3];
            double ez = p[o + 4];
            if (Math.hypot(ex, ez) + EXIT_INSET > Volcano.effectiveRadius(l, Math.atan2(ez, ex))) {
                return false;
            }
            for (int k = 0; k < RIM_SAMPLES; k++) {
                double t = k * Math.PI * 2.0 / RIM_SAMPLES;
                double rx = p[o] + ANCHOR_RIM * Math.cos(t);
                double rz = p[o + 1] + ANCHOR_RIM * Math.sin(t);
                if (Math.hypot(rx, rz) > RIM_SHARE * Volcano.effectiveRadius(l, Math.atan2(rz, rx))) {
                    return false;
                }
            }
        }
        return true;
    }
}
