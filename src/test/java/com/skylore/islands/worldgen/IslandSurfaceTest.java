package com.skylore.islands.worldgen;

import com.skylore.islands.worldgen.density.CellularIslandDensityFunction;
import com.skylore.islands.worldgen.density.CellularIslandDensityFunction.FastNoise;
import com.skylore.islands.worldgen.density.CellularIslandDensityFunction.IslandLayout;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class IslandSurfaceTest {

    /**
     * River water sits on the terrain the game builds (the bed is the shaped top), never above the natural
     * ground, and never deeper under it than the valley's cut, on the islands whose surface the archetype
     * modifiers change most (terraces, ridges).
     */
    @Test
    void riverWaterMatchesTerrainOnModifiedIslands() {
        TerrainProbe.useSeed(TerrainProbe.SEED);
        IslandLayout terraced = TerrainProbe.findLayout(l -> l.archetype == 3 && !l.mega && IslandVolume.islandHasRiver(l), 60);
        IslandLayout ridged = TerrainProbe.findLayout(l -> IslandVolume.hasRidge(l) && IslandVolume.islandHasRiver(l), 80);
        assertNotNull(terraced, "no terraced island with a river");
        assertNotNull(ridged, "no ridged island with a river");
        for (IslandLayout l : new IslandLayout[] {terraced, ridged}) {
            double[] s = IslandFeatures.sites(l);
            int checked = 0;
            for (int o = 0; o < s.length; o += IslandFeatures.STRIDE) {
                if ((int) s[o] != IslandFeatures.Type.RIVER.ordinal()) {
                    continue;
                }
                double[] d = IslandFeatures.riverData(s, o, IslandFeatures.paths(l));
                for (int x = (int) d[IslandFeatures.RD_MIN_X]; x <= d[IslandFeatures.RD_MAX_X]; x++) {
                    for (int z = (int) d[IslandFeatures.RD_MIN_Z]; z <= d[IslandFeatures.RD_MAX_Z]; z++) {
                        int part = IslandFeatures.riverPart(d, x, z);
                        if (part != IslandFeatures.RIVER_CHANNEL && part != IslandFeatures.RIVER_POOL || RiverTest.pastFace(d, x, z)) {
                            continue; // a rim waterfall's catch pool lies on its ledge, by design (WaterfallTest)
                        }
                        CellularIslandDensityFunction.WaterColumn w = IslandWater.waterColumnAt(x, z);
                        double[] g = geometry(l, x, z);
                        assertNotNull(w, "no water on the river at " + x + "," + z);
                        assertNotNull(g);
                        double natural = l.altitude + IslandSurface.baseTop(l, x, z, g[0], g[1], g[2], g[3], g[4]);
                        double top = l.altitude + IslandSurface.top(l, x, z, g[0], g[1], g[2], g[3], g[4]);
                        String at = "arch " + l.archetype + " at " + x + "," + z + " water " + w.waterLevel + " natural " + natural;
                        assertEquals((int) Math.floor(top), w.seabedY, at);
                        assertTrue(w.waterLevel <= natural + 1.0, "perched water: " + at);
                        assertTrue(w.waterLevel >= natural - 12.0, "water in a canyon: " + at);
                        checked++;
                    }
                }
            }
            assertTrue(checked > 20, "barely any river columns on archetype " + l.archetype + ": " + checked);
        }
    }

    /**
     * Guards everything except the step shaping itself: the old formula is kept verbatim minus the fixed
     * terrace, with the shared step hook applied where the real code applies it. Ocean bowls and the
     * archetype 1 lake interior never pass through the hook and negative tops come back untouched, so basins
     * and water levels are still compared against the original arithmetic.
     */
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
                    if (l == null || l.archetype < 0 || l.archetype > 5 || Volcano.isVolcano(l) || IslandType.isGeode(l)
                            || IslandType.isShattered(l) || IslandType.isCapsized(l) || IslandType.isHoneycomb(l)
                            || IslandType.isFossil(l) || IslandType.isRooted(l) || IslandType.isCascade(l)
                            || IslandType.isToadstool(l) || IslandType.isStormcap(l) || IslandType.isArchway(l)
                            || IslandType.isCenote(l) || IslandType.isPaddy(l)) {
                        // The frozen old formula has no cone, no dome, no lifted pieces, no tilt, no lake or shelf, no
                        // horn, no levelled table, no pit, no terraces and no plain-step top in place of ridge or twin
                        // peak, so volcanoes, geodes, shattered, capsized, honeycomb, fossil, rooted, cascade,
                        // toadstool, stormcap, archway, cenote and paddy islands differ by design (VolcanoTest,
                        // GeodeIslandTest, ShatteredIslandTest, CapsizedIslandTest, HoneycombIslandTest,
                        // FossilIslandTest, RootedIslandTest, CascadeIslandTest, ToadstoolIslandTest,
                        // StormcapIslandTest, ArchwayIslandTest, CenoteIslandTest and PaddyIslandTest cover them).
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
                            // Feature shaping (ponds, rivers) is applied on top of the old formula, as in IslandSurface.top.
                            double old = IslandFeatures.surfaceAdjust(l, x, z, wx, wz,
                                    oldTopThickness(l, wx, wz, x, z, g[3], g[5], g[0], g[2]));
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

    /**
     * Steps must not build walls, with a bound derived from the curve rather than tuned to islands. The step
     * shift (stepped minus raw) is at most max|g(f)-f| * s * strength = 0.2271 * 6 * 1 = 1.363 in magnitude,
     * so between any two neighbouring columns the stepped difference exceeds the raw difference by at most
     * twice that, 2.725, however steep the raw ground is (3.0 here leaves room for step height and strength
     * drifting slightly between neighbours). Hence stepped <= 5 wherever raw <= 2.2. Checked on every
     * neighbour pair, steep ones included, on one island of each stepped archetype and a mega island.
     */
    @Test
    void noWallsTallerThanFive() {
        TerrainProbe.useSeed(TerrainProbe.SEED);
        java.util.List<IslandLayout> islands = new java.util.ArrayList<>();
        for (int a : new int[] {0, 1, 2, 3, 5}) {
            final int arch = a;
            IslandLayout l = TerrainProbe.findLayout(x -> x.archetype == arch && !x.mega, 120);
            assertNotNull(l, "no archetype " + a + " island");
            islands.add(l);
        }
        IslandLayout megaIsland = TerrainProbe.findLayout(l -> l.mega, 120);
        assertNotNull(megaIsland);
        islands.add(megaIsland);
        for (IslandLayout l : islands) {
            double[] w = wallStats(l, g -> g[2] < 0.92,
                    (x, z, g) -> unsteppedTop(l, g[0], g[1], x, z, g[3], ((l.cellHash >> 16) & 0xFF) * 0.025, g[2], g[4]));
            String who = "archetype " + l.archetype + " mega=" + l.mega;
            assertTrue(w[0] > 1000, "too few pairs on " + who + ": " + w[0]);
            assertTrue(w[1] <= 5.0, "wall of " + w[1] + " on gentle ground, " + who);
            assertTrue(w[2] <= 3.0, "steps added " + w[2] + " to a neighbour difference, " + who);
        }
    }

    /** The surface a column would have without step shaping, given its {@link #geometry(IslandLayout, int, int)}. */
    interface RawTop {
        double at(int x, int z, double[] g);
    }

    /**
     * The wall metric over every neighbour pair of kept columns on an island: {pairs checked, worst stepped
     * difference where the raw difference is at most 2.2, worst amount steps added to a raw difference, worst
     * stepped difference anywhere}. {@code keep} sees the column's {@link #geometry(IslandLayout, int, int)}.
     */
    static double[] wallStats(IslandLayout l, java.util.function.Predicate<double[]> keep, RawTop rawTop) {
        int r = l.baseRadius;
        int w = 2 * r + 1;
        double[][] top = new double[w][w];
        double[][] raw = new double[w][w];
        boolean[][] ok = new boolean[w][w];
        for (int i = 0; i < w; i++) {
            for (int j = 0; j < w; j++) {
                int x = l.centerX - r + i;
                int z = l.centerZ - r + j;
                double[] g = geometry(l, x, z);
                if (g != null && keep.test(g)) {
                    top[i][j] = IslandSurface.top(l, x, z, g[0], g[1], g[2], g[3], g[4]);
                    raw[i][j] = rawTop.at(x, z, g);
                    ok[i][j] = true;
                }
            }
        }
        int checked = 0;
        double worstOnGentle = 0;
        double worstAdded = 0;
        double worstAny = 0;
        for (int i = 0; i < w - 1; i++) {
            for (int j = 0; j < w - 1; j++) {
                if (!ok[i][j]) {
                    continue;
                }
                for (int[] d : new int[][] {{1, 0}, {0, 1}}) {
                    int i2 = i + d[0];
                    int j2 = j + d[1];
                    if (!ok[i2][j2]) {
                        continue;
                    }
                    double stepped = Math.abs(top[i2][j2] - top[i][j]);
                    double before = Math.abs(raw[i2][j2] - raw[i][j]);
                    if (before <= 2.2) {
                        worstOnGentle = Math.max(worstOnGentle, stepped);
                    }
                    worstAdded = Math.max(worstAdded, stepped - before);
                    worstAny = Math.max(worstAny, stepped);
                    checked++;
                }
            }
        }
        return new double[] {checked, worstOnGentle, worstAdded, worstAny};
    }

    /** Returns {wx, wz, normDist, angle, smoothHoriz} or null off the body. */
    static double[] geometry(IslandLayout l, int x, int z) {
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
        return oldTopThickness(layout, wx, wz, x, z, angle, phase1, normDist, smoothHoriz, true);
    }

    /** The same surface with step shaping off (and no feature shaping). */
    private static double unsteppedTop(IslandLayout layout, double wx, double wz, int x, int z, double angle,
            double phase1, double normDist, double smoothHoriz) {
        return oldTopThickness(layout, wx, wz, x, z, angle, phase1, normDist, smoothHoriz, false);
    }

    private static double oldTopThickness(IslandLayout layout, double wx, double wz, int x, int z, double angle,
            double phase1, double normDist, double smoothHoriz, boolean steps) {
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
                double mountain = mountainHeight + (topSurfaceNoise + macroNoise * 0.3) * smoothHoriz;
                topThickness = steps ? IslandSurface.applySteps(layout, x, z, mountain, smoothHoriz) : mountain;
            } else {
                double outerRatio = (normDist - 0.78) / 0.22;
                double outerHeight = 32.0 * Math.cos(outerRatio * (Math.PI / 2.0));
                double outer = outerHeight + (topSurfaceNoise + macroNoise * 0.3) * smoothHoriz;
                topThickness = steps ? IslandSurface.applySteps(layout, x, z, outer, smoothHoriz) : outer;
            }
        } else if (archetype == 5) {
            double swampNoise = FastNoise.noise2D(wx * 0.04, wz * 0.04, 801);
            double baseTop = (islandHeight * 0.6) * Math.pow(smoothHoriz, 0.7) + (topSurfaceNoise + macroNoise * 0.4) * smoothHoriz;
            baseTop = steps ? IslandSurface.applySteps(layout, x, z, baseTop, smoothHoriz) : baseTop;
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
            if (IslandVolume.hasAshPlateau(layout)) {
                baseTop *= 0.55;
            }
            // The old noise river carving is gone: rivers are feature sites now, shaped by surfaceAdjust.
            topThickness = steps ? IslandSurface.applySteps(layout, x, z, baseTop, smoothHoriz) : baseTop;
        }
        return topThickness;
    }
}
