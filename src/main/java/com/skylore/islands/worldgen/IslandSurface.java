package com.skylore.islands.worldgen;

import com.skylore.islands.worldgen.density.CellularIslandDensityFunction;
import com.skylore.islands.worldgen.density.CellularIslandDensityFunction.FastNoise;

/**
 * The one definition of an island's top surface, as thickness above {@code layout.altitude}. Terrain
 * ({@link IslandVolume}) and water ({@link IslandWater}) both read it, so they cannot drift apart.
 */
public final class IslandSurface {

    private IslandSurface() {
    }

    public static double topSurfaceNoise(int x, int z) {
        return FastNoise.noise2D(x * 0.035, z * 0.035, 401) * 6.5;
    }

    /**
     * Top thickness with every archetype modifier (basins, ridge, twin peak, spine, terrace, ash plateau),
     * but without the river and swamp-pool carving that {@link #top} adds.
     */
    public static double baseTop(CellularIslandDensityFunction.IslandLayout layout, int x, int z, double wx, double wz,
            double normDist, double angle, double smoothHoriz) {
        return baseTop(layout, normDist, angle, smoothHoriz, IslandVolume.surfaceNoise2D(x, z), topSurfaceNoise(x, z));
    }

    /** Same as the public overload with both surface noises already computed by the caller. */
    static double baseTop(CellularIslandDensityFunction.IslandLayout layout, double normDist, double angle,
            double smoothHoriz, double macroNoise, double topSurfaceNoise) {
        int archetype = layout.archetype;
        long cellHash = layout.cellHash;
        double islandHeight = layout.mega ? 80.0 : (archetype == 4 ? 48.0 : 34.0 + ((cellHash >> 3) & 15));
        double detail = topSurfaceNoise + macroNoise * 0.3;

        if (archetype == 4) {
            if (normDist < 0.70) {
                double seabedRatio = normDist / 0.70;
                double basinDepth = 26.0 * (1.0 - Math.pow(seabedRatio, 1.5));
                return -4.0 - basinDepth + detail * smoothHoriz;
            } else if (normDist < 0.88) {
                double beachRatio = (normDist - 0.70) / 0.18;
                double coastalHeight = -4.0 + 20.0 * Math.sin(beachRatio * (Math.PI / 2.0));
                return coastalHeight + detail * smoothHoriz;
            } else {
                double cliffRatio = (normDist - 0.88) / 0.12;
                double cliffHeight = 16.0 * Math.cos(cliffRatio * (Math.PI / 2.0));
                return cliffHeight + detail * smoothHoriz;
            }
        } else if (archetype == 1) {
            if (normDist < 0.45) {
                double lakeRatio = normDist / 0.45;
                double lakeDepth = 16.0 * (1.0 - Math.pow(lakeRatio, 1.6));
                return -4.0 - lakeDepth + detail * smoothHoriz;
            } else if (normDist < 0.78) {
                double mountainRatio = (normDist - 0.45) / 0.33;
                double mountainHeight = -4.0 + 36.0 * Math.sin(mountainRatio * (Math.PI / 2.0));
                return mountainHeight + detail * smoothHoriz;
            } else {
                double outerRatio = (normDist - 0.78) / 0.22;
                double outerHeight = 32.0 * Math.cos(outerRatio * (Math.PI / 2.0));
                return outerHeight + detail * smoothHoriz;
            }
        } else if (archetype == 5) {
            return (islandHeight * 0.6) * Math.pow(smoothHoriz, 0.7) + (topSurfaceNoise + macroNoise * 0.4) * smoothHoriz;
        }

        double phase1 = ((cellHash >> 16) & 0xFF) * 0.025;
        double baseTop = islandHeight * Math.pow(smoothHoriz, 0.7) + (topSurfaceNoise + macroNoise * 0.5) * smoothHoriz;
        if (archetype == 2 && IslandVolume.hasRidge(layout)) {
            baseTop *= 1.0 + 0.55 * Math.abs(Math.sin(angle - phase1));
        }
        if (archetype == 0 && IslandVolume.hasTwinPeak(layout)) {
            baseTop *= 1.0 + 0.40 * Math.abs(Math.sin(2.0 * angle + phase1));
        }
        if (archetype == 2 && IslandVolume.hasNetherSpine(layout)) {
            baseTop *= 1.0 + 0.70 * Math.abs(Math.sin(5.0 * angle + phase1));
        }
        if (archetype == 3 && !layout.mega) {
            double step = IslandVolume.hasStrongTerrace(layout) ? 4.0 : 7.0;
            baseTop = Math.floor(Math.max(0.0, baseTop) / step) * step;
        }
        if (IslandVolume.hasAshPlateau(layout)) {
            baseTop *= 0.55;
        }
        return baseTop;
    }

    /** {@link #baseTop} plus river and swamp-pool carving. */
    public static double top(CellularIslandDensityFunction.IslandLayout layout, int x, int z, double wx, double wz,
            double normDist, double angle, double smoothHoriz) {
        return top(layout, wx, wz, normDist, angle, smoothHoriz, IslandVolume.surfaceNoise2D(x, z), topSurfaceNoise(x, z));
    }

    static double top(CellularIslandDensityFunction.IslandLayout layout, double wx, double wz, double normDist,
            double angle, double smoothHoriz, double macroNoise, double topSurfaceNoise) {
        double baseTop = baseTop(layout, normDist, angle, smoothHoriz, macroNoise, topSurfaceNoise);
        int archetype = layout.archetype;
        if (archetype == 5) {
            if (normDist < 0.60) {
                double swampNoise = FastNoise.noise2D(wx * 0.04, wz * 0.04, 801);
                if (swampNoise < -0.15) {
                    return baseTop - 3.0 * (-0.15 - swampNoise) * (1.0 - normDist / 0.60);
                }
            }
            return baseTop;
        }
        if (archetype != 4 && archetype != 1 && normDist < 0.55 && IslandVolume.islandHasRiver(layout)) {
            double riverNoise = Math.abs(FastNoise.noise2D(wx * 0.012 + 500, wz * 0.012 + 500, 701));
            if (riverNoise < 0.07) {
                return baseTop - 4.5 * (1.0 - riverNoise / 0.07) * (1.0 - normDist / 0.55);
            }
        }
        return baseTop;
    }
}
