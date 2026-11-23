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
    public static double coneTop(IslandLayout l, double normDist, double angle, double smoothHoriz, double detail) {
        double c = craterNorm(l, angle);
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
        double rimTop = height * Math.pow(Math.cos(c * (Math.PI / 2.0)), 0.7) + rise;
        double r = normDist / c;
        return rimTop - CRATER_DEPTH * (1.0 - r * r);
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
