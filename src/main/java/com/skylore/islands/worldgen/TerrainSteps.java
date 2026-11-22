package com.skylore.islands.worldgen;

import com.skylore.islands.worldgen.density.CellularIslandDensityFunction.FastNoise;

/**
 * Soft, uneven ledges for island slopes. The surface is pulled toward the nearest multiple of a step height
 * with an S-curve, so each tread is nearly flat and each riser is a short slope, not a wall. Step height and
 * strength both vary by noise, which keeps the ledges from lining up as concentric rings.
 */
public final class TerrainSteps {

    public static final double MIN_STEP = 3.0;
    public static final double MAX_STEP = 6.0;

    private TerrainSteps() {
    }

    /** Pure step shaping. {@code strength} 0 leaves {@code top} untouched, 1 gives full flat treads. */
    public static double apply(double top, double stepHeight, double strength) {
        double base = Math.floor(top / stepHeight) * stepHeight;
        double f = (top - base) / stepHeight;
        double f3 = f * f * f;
        double g1 = 1.0 - f;
        double g = f3 / (f3 + g1 * g1 * g1);
        double stepped = base + stepHeight * g;
        return top + (stepped - top) * strength;
    }

    /** Step height in [3, 6], varying slowly across the world. */
    public static double stepHeightAt(int x, int z) {
        double t = FastNoise.noise2D(x * 0.006, z * 0.006, 1101) * 0.5 + 0.5;
        return MIN_STEP + (MAX_STEP - MIN_STEP) * Math.min(1.0, Math.max(0.0, t));
    }

    /** How hard the ledges bite at a column, in [0, 1]. Steeper ground steps harder. */
    public static double strengthAt(int x, int z, double slopeProxy, boolean strong) {
        double s = FastNoise.noise2D(x * 0.01, z * 0.01, 1103) * 0.8 + 0.2 + 0.6 * slopeProxy;
        s = Math.min(1.0, Math.max(0.0, s));
        return strong ? Math.max(0.85, s) : s;
    }
}
