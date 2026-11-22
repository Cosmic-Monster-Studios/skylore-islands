package com.skylore.islands.worldgen;

import com.skylore.islands.worldgen.density.CellularIslandDensityFunction;
import com.skylore.islands.worldgen.density.CellularIslandDensityFunction.FastNoise;
import com.skylore.islands.worldgen.density.CellularIslandDensityFunction.IslandLayout;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class IslandSurfaceTest {

    @Test
    void riverWaterMatchesTerrainOnModifiedIslands() {
        TerrainProbe.useSeed(TerrainProbe.SEED);
        IslandLayout terraced = TerrainProbe.findLayout(l -> l.archetype == 3 && !l.mega && IslandVolume.islandHasRiver(l), 60);
        IslandLayout ridged = TerrainProbe.findLayout(l -> IslandVolume.hasRidge(l) && IslandVolume.islandHasRiver(l), 80);
        assertNotNull(terraced, "no terraced island with a river");
        assertNotNull(ridged, "no ridged island with a river");
        for (IslandLayout l : new IslandLayout[] {terraced, ridged}) {
            int checked = 0;
            for (int x = l.centerX - l.baseRadius; x <= l.centerX + l.baseRadius; x++) {
                for (int z = l.centerZ - l.baseRadius; z <= l.centerZ + l.baseRadius; z++) {
                    CellularIslandDensityFunction.WaterColumn w = IslandWater.waterColumnAt(x, z);
                    if (w == null || w.oceanBowl) {
                        continue;
                    }
                    double[] g = geometry(l, x, z);
                    if (g == null) {
                        continue;
                    }
                    double top = l.altitude + IslandSurface.baseTop(l, x, z, g[0], g[1], g[2], g[3], g[4]);
                    checked++;
                    assertTrue(w.waterLevel <= top && w.waterLevel >= top - 2,
                            "arch " + l.archetype + " at " + x + "," + z + " water " + w.waterLevel + " vs top " + top);
                }
            }
            assertTrue(checked > 20, "barely any river columns on archetype " + l.archetype + ": " + checked);
        }
    }

    @Test
    void topThicknessUnchangedByExtraction() {
        int compared = 0;
        for (long salt : new long[] {CellularIslandDensityFunction.OVERWORLD_SALT, CellularIslandDensityFunction.NETHER_SALT}) {
            TerrainProbe.useSeed(TerrainProbe.SEED);
            CellularIslandDensityFunction.setLayoutSalt(salt);
            boolean[] seen = new boolean[6];
            for (int cx = -12; cx <= 12; cx++) {
                for (int cz = -12; cz <= 12; cz++) {
                    IslandLayout l = TerrainProbe.layoutOfCell(cx, cz);
                    if (l == null || l.archetype < 0 || l.archetype > 5) {
                        continue;
                    }
                    seen[l.archetype] = true;
                    for (int dx = -l.baseRadius; dx <= l.baseRadius; dx += 7) {
                        for (int dz = -l.baseRadius; dz <= l.baseRadius; dz += 7) {
                            int x = l.centerX + dx;
                            int z = l.centerZ + dz;
                            double wx = x + 0.37;
                            double wz = z - 0.61;
                            double[] g = geometry(l, x, z, wx, wz);
                            if (g == null) {
                                continue;
                            }
                            IslandVolume.ColumnContrib c = new IslandVolume.ColumnContrib();
                            c.smoothHoriz = g[2];
                            IslandVolume.fillBodyThickness(c, l, wx, wz, x, z, g[3], g[5], g[0]);
                            double old = oldTopThickness(l, wx, wz, x, z, g[3], g[5], g[0], g[2]);
                            assertEquals(old, c.topThickness, 0.0, "arch " + l.archetype + " salt " + salt + " at " + x + "," + z);
                            compared++;
                        }
                    }
                }
            }
            for (int a = 0; a < 6; a++) {
                assertTrue(seen[a], "archetype " + a + " not sampled, salt " + salt);
            }
        }
        System.out.println("topThickness compared columns: " + compared);
        assertTrue(compared > 5000);
        TerrainProbe.useSeed(TerrainProbe.SEED);
    }

    /** Returns {wx, wz, normDist, angle, smoothHoriz} or null off the body. */
    private static double[] geometry(IslandLayout l, int x, int z) {
        com.skylore.islands.worldgen.IslandLayout.WarpedPoint wp = com.skylore.islands.worldgen.IslandLayout.warpedPoint(x, z,
                com.skylore.islands.config.SkyloreConfig.cellSize());
        double[] g = geometry(l, x, z, wp.wx, wp.wz);
        return g == null ? null : new double[] {wp.wx, wp.wz, g[0], g[3], g[2]};
    }

    /** Returns {normDist, dist, smoothHoriz, angle, effRadius, phase1} or null when off the body. */
    private static double[] geometry(IslandLayout l, int x, int z, double wx, double wz) {
        double dx = wx - l.centerX;
        double dz = wz - l.centerZ;
        double dist = Math.sqrt(dx * dx + dz * dz);
        double angle = Math.atan2(dz, dx);
        double phase1 = ((l.cellHash >> 16) & 0xFF) * 0.025;
        double phase2 = ((l.cellHash >> 24) & 0xFF) * 0.025;
        double eff = l.baseRadius * CellularIslandDensityFunction.getShapeMod(l.archetype, angle, phase1, phase2);
        if (dist >= eff) {
            return null;
        }
        double normDist = dist / eff;
        return new double[] {normDist, dist, Math.cos(normDist * (Math.PI / 2.0)), angle, eff, phase1};
    }

    /** Verbatim copy of the pre-extraction fillBodyThickness top formula. */
    private static double oldTopThickness(IslandLayout layout, double wx, double wz, int x, int z, double angle,
            double phase1, double normDist, double smoothHoriz) {
        int archetype = layout.archetype;
        boolean isMega = layout.mega;
        long cellHash = layout.cellHash;
        double islandHeight = isMega ? 80.0 : (archetype == 4 ? 48.0 : 34.0 + ((cellHash >> 3) & 15));
        double macroNoise = IslandVolume.surfaceNoise2D(x, z);
        double topSurfaceNoise = FastNoise.noise2D(x * 0.035, z * 0.035, 401) * 6.5;
        double topThickness;

        if (archetype == 4) {
            if (normDist < 0.70) {
                double seabedRatio = normDist / 0.70;
                double basinDepth = 26.0 * (1.0 - Math.pow(seabedRatio, 1.5));
                topThickness = -4.0 - basinDepth + (topSurfaceNoise + macroNoise * 0.3) * smoothHoriz;
            } else if (normDist < 0.88) {
                double beachRatio = (normDist - 0.70) / 0.18;
                double coastalHeight = -4.0 + 20.0 * Math.sin(beachRatio * (Math.PI / 2.0));
                topThickness = coastalHeight + (topSurfaceNoise + macroNoise * 0.3) * smoothHoriz;
            } else {
                double cliffRatio = (normDist - 0.88) / 0.12;
                double cliffHeight = 16.0 * Math.cos(cliffRatio * (Math.PI / 2.0));
                topThickness = cliffHeight + (topSurfaceNoise + macroNoise * 0.3) * smoothHoriz;
            }
        } else if (archetype == 1) {
            if (normDist < 0.45) {
                double lakeRatio = normDist / 0.45;
                double lakeDepth = 16.0 * (1.0 - Math.pow(lakeRatio, 1.6));
                topThickness = -4.0 - lakeDepth + (topSurfaceNoise + macroNoise * 0.3) * smoothHoriz;
            } else if (normDist < 0.78) {
                double mountainRatio = (normDist - 0.45) / 0.33;
                double mountainHeight = -4.0 + 36.0 * Math.sin(mountainRatio * (Math.PI / 2.0));
                topThickness = mountainHeight + (topSurfaceNoise + macroNoise * 0.3) * smoothHoriz;
            } else {
                double outerRatio = (normDist - 0.78) / 0.22;
                double outerHeight = 32.0 * Math.cos(outerRatio * (Math.PI / 2.0));
                topThickness = outerHeight + (topSurfaceNoise + macroNoise * 0.3) * smoothHoriz;
            }
        } else if (archetype == 5) {
            double swampNoise = FastNoise.noise2D(wx * 0.04, wz * 0.04, 801);
            double baseTop = (islandHeight * 0.6) * Math.pow(smoothHoriz, 0.7) + (topSurfaceNoise + macroNoise * 0.4) * smoothHoriz;
            if (normDist < 0.60 && swampNoise < -0.15) {
                topThickness = baseTop - 3.0 * (-0.15 - swampNoise) * (1.0 - normDist / 0.60);
            } else {
                topThickness = baseTop;
            }
        } else {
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
            if (archetype == 3 && !isMega) {
                double step = IslandVolume.hasStrongTerrace(layout) ? 4.0 : 7.0;
                baseTop = Math.floor(Math.max(0.0, baseTop) / step) * step;
            }
            if (IslandVolume.hasAshPlateau(layout)) {
                baseTop *= 0.55;
            }
            boolean hasRiver = ((cellHash >> 9) & 3) == 0 && layout.baseRadius >= 75;
            if (hasRiver && normDist < 0.55) {
                double riverNoise = Math.abs(FastNoise.noise2D(wx * 0.012 + 500, wz * 0.012 + 500, 701));
                if (riverNoise < 0.07) {
                    topThickness = baseTop - 4.5 * (1.0 - riverNoise / 0.07) * (1.0 - normDist / 0.55);
                } else {
                    topThickness = baseTop;
                }
            } else {
                topThickness = baseTop;
            }
        }
        return topThickness;
    }
}
