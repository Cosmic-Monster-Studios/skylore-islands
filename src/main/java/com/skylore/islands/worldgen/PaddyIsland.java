package com.skylore.islands.worldgen;

import com.skylore.islands.worldgen.density.CellularIslandDensityFunction.IslandLayout;

/**
 * Paddy islands: the whole top cut into flooded terraces that follow wobbling contours round a summit pond, each a
 * little lower than the one inside it.
 *
 * <p>Everything here is a pure function of the layout.
 */
public final class PaddyIsland {
    /** Highest block a paddy may reach. */
    private static final int CEILING = 304;
    /** Headroom for surface noise over the designed summit. */
    private static final int NOISE_MARGIN = 8;
    /** The outline comes no nearer the centre than this, in warped blocks, so at least the fewest terraces fit. */
    public static final double MIN_REACH = 60.0;
    /** The fewest and the most terraces. */
    public static final int MIN_TERRACES = 5;
    public static final int MAX_TERRACES = 13;
    /** The summit pond stands this much over the top terrace's drop. */
    private static final int SUMMIT_BASE = 4;

    private PaddyIsland() {
    }

    /** How many terraces fall away from the summit: one per 10 blocks of the outline's least reach, less one, 5 to 13. */
    public static int terraces(IslandLayout l) {
        return Math.max(MIN_TERRACES, Math.min(MAX_TERRACES, (int) (IslandType.minReach(l) / 10) - 1));
    }

    /** How far each terrace sits under the one inside it: 2 or 3 blocks, by hash. */
    public static int drop(IslandLayout l) {
        long h = l.cellHash ^ 0x2B9D4C6E81F05A37L;
        h *= 0xC2B2AE3D27D4EB4FL;
        h ^= h >>> 33;
        return 2 + (int) ((h >>> 40) & 1);
    }

    /** Height of the summit over the altitude. */
    public static int summit(IslandLayout l) {
        return SUMMIT_BASE + terraces(l) * drop(l);
    }

    /** True when the fewest terraces fit inside the outline and the summit stays under the world top. */
    public static boolean fits(IslandLayout l) {
        return IslandType.minReach(l) >= MIN_REACH && l.altitude + summit(l) + NOISE_MARGIN <= CEILING;
    }
}
