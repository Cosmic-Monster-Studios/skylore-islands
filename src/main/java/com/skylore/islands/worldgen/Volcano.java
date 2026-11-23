package com.skylore.islands.worldgen;

import com.skylore.islands.config.SkyloreConfig;
import com.skylore.islands.worldgen.density.CellularIslandDensityFunction;
import com.skylore.islands.worldgen.density.CellularIslandDensityFunction.IslandLayout;
import com.skylore.islands.worldgen.density.OceanBowlContinentalnessDensityFunction;

/**
 * Which islands are volcanoes, chosen from each island's own hash so the answer never depends on query order.
 * Only large regular Overworld islands qualify, and only when the cone fits under the world top.
 */
public final class Volcano {
    private static final byte UNKNOWN = 0;
    private static final byte NO = 1;
    private static final byte YES = 2;

    /** Cones lower than this read as a bump, not a volcano. */
    private static final double MIN_RISE = 15.0;
    private static final double MAX_RISE = 60.0;
    private static final double MIN_BASE_RISE = 25.0;
    private static final int MIN_BASE_RADIUS = 70;
    /** Highest block a volcano may reach. */
    private static final int CEILING = 304;
    /** Headroom for surface noise on top of the plain island height. */
    private static final int NOISE_MARGIN = 8;

    /** How far the crater floor at the centre sits below the rim. */
    public static final double CRATER_DEPTH = 10.0;
    /** Crater rim radius as a share of the island radius, before the wobble. */
    private static final double CRATER_NORM = 1.0 / 6.0;
    /** Largest relative change of the rim radius, so the crater is not a perfect circle. */
    private static final double CRATER_WOBBLE = 0.15;
    /**
     * Surface noise is off in the crater and at the rim and blends back in out to this multiple of the rim
     * radius, so the rim stands level enough for the floor to sit a steady depth below its lowest point.
     */
    private static final double RIM_CALM = 1.3;

    /** Angles sampled around the rim to find its lowest point. */
    static final int RIM_SAMPLES = 48;

    /** The lava's bank reaches this multiple of the rim radius, wider than the warp can shift a column. */
    private static final double BANK_REACH = 1.35;

    private Volcano() {
    }

    public static boolean isVolcano(IslandLayout l) {
        byte state = l.volcanoState;
        if (state == UNKNOWN) {
            state = compute(l) ? YES : NO;
            l.volcanoState = state;
        }
        return state == YES;
    }

    /** Height the cone adds over the island's plain top, 0 when the island is not a volcano. */
    public static double rise(IslandLayout l) {
        return isVolcano(l) ? riseOf(l) : 0.0;
    }

    /** Crater rim position as normDist at this angle: about a sixth of the radius, wobbling by up to 15%. */
    public static double craterNorm(IslandLayout l, double angle) {
        long h = l.cellHash;
        double p1 = ((h >>> 40) & 0xFF) * (Math.PI / 128.0);
        double p2 = ((h >>> 48) & 0xFF) * (Math.PI / 128.0);
        // Whole-number frequencies keep the rim closed across the angle wrap; the weights sum to 1.
        double wobble = 0.6 * Math.sin(3.0 * angle + p1) + 0.4 * Math.sin(5.0 * angle + p2);
        return CRATER_NORM * (1.0 + CRATER_WOBBLE * wobble);
    }

    /**
     * Top thickness of a volcano island before steps: the plain top plus a cone whose concave flanks are
     * steepest at the rim, and inside the rim a bowl {@link #CRATER_DEPTH} deep. {@code detail} is the plain
     * top's surface noise, which fades out toward the rim. Only call for layouts where {@link #isVolcano} is true.
     */
    public static double coneTop(IslandLayout l, double c, double normDist, double angle, double smoothHoriz, double detail) {
        double height = IslandSurface.plainIslandHeight(l);
        double rise = riseOf(l);
        if (normDist >= c) {
            double calm = RIM_CALM * c;
            double damp = 1.0;
            if (normDist < calm) {
                // Smoothstep: no noise at the rim, full noise at the band's edge, no kink at either end.
                double t = (normDist - c) / (calm - c);
                damp = t * t * (3.0 - 2.0 * t);
            }
            double f = (1.0 - normDist) / (1.0 - c);
            return height * Math.pow(smoothHoriz, 0.7) + detail * damp * smoothHoriz + rise * f * Math.sqrt(f);
        }
        double rimTop = rimTop(l, c);
        double r = normDist / c;
        return rimTop - CRATER_DEPTH * (1.0 - r * r);
    }

    /** Top thickness at the rim, where surface noise and steps are both off: the plain top there plus the full rise. */
    private static double rimTop(IslandLayout l, double c) {
        return IslandSurface.plainIslandHeight(l) * Math.pow(Math.cos(c * (Math.PI / 2.0)), 0.7) + riseOf(l);
    }

    /** True for columns inside the crater rim of a volcano, where the lava lake sits. */
    public static boolean isLavaColumn(IslandLayout l, double normDist, double angle) {
        return isVolcano(l) && normDist < craterNorm(l, angle);
    }

    /** The crater and a margin past its rim: the columns whose water column {@link #isLavaColumn} and the lava's bank cover. */
    public static boolean isLavaBank(IslandLayout l, double normDist, double angle) {
        return isVolcano(l) && normDist < BANK_REACH * craterNorm(l, angle);
    }

    /**
     * Absolute Y of the lava surface: three blocks under the lowest rim point, and no more than seven over the
     * crater's centre. Computed once per layout. Only call for layouts where {@link #isVolcano} is true.
     */
    public static int lavaLevel(IslandLayout l) {
        int level = l.volcanoLavaLevel;
        if (level == Integer.MIN_VALUE) {
            double lowestRim = Double.POSITIVE_INFINITY;
            for (int k = 0; k < RIM_SAMPLES; k++) {
                double a = -Math.PI + k * (2.0 * Math.PI / RIM_SAMPLES);
                lowestRim = Math.min(lowestRim, rimTop(l, craterNorm(l, a)));
            }
            double centre = rimTop(l, craterNorm(l, 0.0)) - CRATER_DEPTH;
            level = Math.min((int) Math.floor(l.altitude + lowestRim) - 3, (int) Math.floor(l.altitude + centre) + 7);
            l.volcanoLavaLevel = level;
        }
        return level;
    }

    /**
     * True when the column is within {@code reach} blocks of a volcano's crater and its bank: inside the rim radius
     * (at this angle) times {@link #BANK_REACH}, plus reach. Finds the island's layout itself and answers false at
     * once when the column is not on a volcano.
     */
    public static boolean craterNear(int x, int z, double reach) {
        IslandLayout l = com.skylore.islands.worldgen.IslandLayout.layoutContaining(x, z);
        if (l == null || !isVolcano(l)) {
            return false;
        }
        com.skylore.islands.worldgen.IslandLayout.WarpedPoint w = com.skylore.islands.worldgen.IslandLayout.warpedPoint(x, z, SkyloreConfig.cellSize());
        double dx = w.wx - l.centerX;
        double dz = w.wz - l.centerZ;
        double angle = Math.atan2(dz, dx);
        double effective = effectiveRadius(l, angle);
        double rim = craterNorm(l, angle) * effective;
        return Math.hypot(dx, dz) < rim * BANK_REACH + reach;
    }

    /**
     * True when the column lies on the island's main body (normDist under 1) and the island is a volcano. Islets and
     * satellites orbit outside the body, so they answer false, as does every non-volcano island.
     */
    public static boolean onConeBody(IslandLayout l, int x, int z) {
        return coneNorm(l, x, z) >= 0.0;
    }

    /** Island radius at this angle in warped space: the base radius shaped by the archetype's outline. */
    static double effectiveRadius(IslandLayout l, double angle) {
        double phase1 = ((l.cellHash >> 16) & 0xFF) * 0.025;
        double phase2 = ((l.cellHash >> 24) & 0xFF) * 0.025;
        return l.baseRadius * CellularIslandDensityFunction.getShapeMod(l.archetype, angle, phase1, phase2);
    }

    /** normDist of a column on a volcano's main body, or -1 when the column is off the body or the island is no volcano. */
    static double coneNorm(IslandLayout l, int x, int z) {
        if (!isVolcano(l)) {
            return -1.0;
        }
        com.skylore.islands.worldgen.IslandLayout.WarpedPoint w = com.skylore.islands.worldgen.IslandLayout.warpedPoint(x, z, SkyloreConfig.cellSize());
        double dx = w.wx - l.centerX;
        double dz = w.wz - l.centerZ;
        return bodyNorm(l, dx, dz, Math.atan2(dz, dx));
    }

    /** normDist of the warped offset (dx, dz) from the centre at {@code angle}, or -1 when it lies outside the main body. */
    static double bodyNorm(IslandLayout l, double dx, double dz, double angle) {
        double effective = effectiveRadius(l, angle);
        double dist = Math.hypot(dx, dz);
        return dist < effective ? dist / effective : -1.0;
    }

    /** Angle of a column around the island centre in warped space, as the body shape and the crater rim use it. */
    static double coneAngle(IslandLayout l, int x, int z) {
        com.skylore.islands.worldgen.IslandLayout.WarpedPoint w = com.skylore.islands.worldgen.IslandLayout.warpedPoint(x, z, SkyloreConfig.cellSize());
        return Math.atan2(w.wz - l.centerZ, w.wx - l.centerX);
    }

    /**
     * Fills {@code out[0]} (when given) with a 4x4 mask of the chunk's biome quart columns that sit on a volcano's
     * main body, bit {@code (qz & 3) * 4 + (qx & 3)} for quart column (qx, qz), judged at the quart's centre block.
     * Returns whether any bit is set. Chunks away from every volcano cost one cached layout lookup per quart column.
     */
    public static boolean biomeMask(int chunkX, int chunkZ, long[] out) {
        long mask = 0L;
        int cellSize = SkyloreConfig.cellSize();
        for (int j = 0; j < 4; j++) {
            for (int i = 0; i < 4; i++) {
                int x = (chunkX * 4 + i) * 4 + 2;
                int z = (chunkZ * 4 + j) * 4 + 2;
                IslandLayout l = com.skylore.islands.worldgen.IslandLayout.layoutContaining(x, z);
                if (l != null && isVolcano(l)) {
                    com.skylore.islands.worldgen.IslandLayout.WarpedPoint w = com.skylore.islands.worldgen.IslandLayout.warpedPoint(x, z, cellSize);
                    double dx = w.wx - l.centerX;
                    double dz = w.wz - l.centerZ;
                    if (bodyNorm(l, dx, dz, Math.atan2(dz, dx)) >= 0.0) {
                        mask |= 1L << (j * 4 + i);
                    }
                }
            }
        }
        if (out != null) {
            out[0] = mask;
        }
        return mask != 0L;
    }

    private static boolean compute(IslandLayout l) {
        int chance = SkyloreConfig.volcanoChance();
        if (chance <= 0 || l.mega || CellularIslandDensityFunction.usingNetherLayout() || l.baseRadius < MIN_BASE_RADIUS
                || !(l.archetype == 0 || l.archetype == 2 || l.archetype == 3)
                || (l.cellX == 0 && l.cellZ == 0)
                || OceanBowlContinentalnessDensityFunction.isMushroomIsland(l)) {
            return false;
        }
        long h = l.cellHash ^ 0x5DEECE66DL;
        h *= 0xC2B2AE3D27D4EB4FL;
        h ^= h >>> 33;
        return Math.floorMod(h, (long) chance) == 0 && riseOf(l) >= MIN_RISE;
    }

    private static double riseOf(IslandLayout l) {
        double want = Math.max(MIN_BASE_RISE, Math.min(MAX_RISE, 0.35 * l.baseRadius));
        int islandHeight = IslandSurface.plainIslandHeight(l);
        double cap = CEILING - l.altitude - islandHeight - NOISE_MARGIN;
        return Math.min(want, cap);
    }
}
