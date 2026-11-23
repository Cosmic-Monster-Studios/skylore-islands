package com.skylore.islands.worldgen;

import com.skylore.islands.config.SkyloreConfig;
import com.skylore.islands.worldgen.density.CellularIslandDensityFunction;
import com.skylore.islands.worldgen.density.CellularIslandDensityFunction.IslandLayout;
import com.skylore.islands.worldgen.density.OceanBowlContinentalnessDensityFunction;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class VolcanoTest {
    private static final int HALF = 100;
    private static final int RIM_SAMPLES = Volcano.RIM_SAMPLES;

    @BeforeEach
    void pack() {
        SkyloreConfig.setTestOverride(512, 60, 260, 65, 230);
        TerrainProbe.useSeed(TerrainProbe.SEED);
    }

    @AfterEach
    void reset() {
        SkyloreConfig.clearTestOverride();
        SkyloreConfig.setVolcanoChanceOverride(null);
        TerrainProbe.useSeed(TerrainProbe.SEED);
    }

    private static boolean eligibleIgnoringCap(IslandLayout l) {
        return !l.mega && (l.archetype == 0 || l.archetype == 2 || l.archetype == 3) && l.baseRadius >= 70
                && !(l.cellX == 0 && l.cellZ == 0) && !OceanBowlContinentalnessDensityFunction.isMushroomIsland(l);
    }

    @Test
    void rateIsAboutOneInThirtyOfEligible() {
        int eligible = 0;
        int volcanoes = 0;
        for (int cx = -HALF; cx < HALF; cx++) {
            for (int cz = -HALF; cz < HALF; cz++) {
                IslandLayout l = TerrainProbe.layoutOfCell(cx, cz);
                if (l == null || l.archetype < 0 || !eligibleIgnoringCap(l)) {
                    continue;
                }
                eligible++;
                if (Volcano.isVolcano(l)) {
                    volcanoes++;
                }
            }
        }
        double share = volcanoes / (double) eligible;
        assertTrue(Math.abs(share - 1.0 / 30) <= 0.012, "share " + share + " of " + eligible);
        assertTrue(volcanoes >= 25, "volcanoes " + volcanoes);
    }

    @Test
    void onlyEligibleIslands() {
        for (long salt : new long[] {CellularIslandDensityFunction.OVERWORLD_SALT, CellularIslandDensityFunction.NETHER_SALT}) {
            CellularIslandDensityFunction.setLayoutSalt(salt);
            boolean nether = salt == CellularIslandDensityFunction.NETHER_SALT;
            for (int cx = -HALF; cx < HALF; cx++) {
                for (int cz = -HALF; cz < HALF; cz++) {
                    IslandLayout l = TerrainProbe.layoutOfCell(cx, cz);
                    if (l == null || !Volcano.isVolcano(l)) {
                        continue;
                    }
                    String at = " at cell " + cx + "," + cz;
                    assertFalse(nether, "Nether volcano" + at);
                    assertFalse(l.mega, "mega" + at);
                    assertTrue(l.archetype == 0 || l.archetype == 2 || l.archetype == 3, "archetype " + l.archetype + at);
                    assertTrue(l.baseRadius >= 70, "radius " + l.baseRadius + at);
                    assertFalse(cx == 0 && cz == 0, "spawn island");
                    assertFalse(OceanBowlContinentalnessDensityFunction.isMushroomIsland(l), "mushroom" + at);
                    assertTrue(Volcano.rise(l) >= 15 && Volcano.rise(l) <= 60, "rise " + Volcano.rise(l) + at);
                }
            }
        }
    }

    @Test
    void riseKeepsTheHighestBlockUnderTheWorldTop() {
        for (int cx = -HALF; cx < HALF; cx++) {
            for (int cz = -HALF; cz < HALF; cz++) {
                IslandLayout l = TerrainProbe.layoutOfCell(cx, cz);
                if (l == null || l.archetype < 0 || !Volcano.isVolcano(l)) {
                    continue;
                }
                int height = IslandSurface.plainIslandHeight(l);
                assertTrue(l.altitude + height + Volcano.rise(l) + Volcano.NOISE_MARGIN <= 304 + 1e-9, "too tall at cell " + cx + "," + cz);
            }
        }
        IslandLayout none = TerrainProbe.layoutOfCell(0, 0);
        assertEquals(0.0, Volcano.rise(none), "spawn island has no rise");
    }

    @Test
    void deterministic() {
        int checked = 0;
        for (int cx = -40; cx < 40; cx++) {
            for (int cz = -40; cz < 40; cz++) {
                IslandLayout a = TerrainProbe.layoutOfCell(cx, cz);
                if (a == null || a.archetype < 0) {
                    continue;
                }
                IslandLayout b = new IslandLayout(a.cellX, a.cellZ, a.centerX, a.centerZ, a.altitude, a.baseRadius,
                        a.archetype, a.mega, a.cellHash);
                // Ask the fresh copy twice and the original once, in the opposite order.
                boolean first = Volcano.isVolcano(b);
                assertEquals(first, Volcano.isVolcano(b));
                assertEquals(first, Volcano.isVolcano(a));
                assertEquals(Volcano.rise(a), Volcano.rise(b), 0.0);
                checked++;
            }
        }
        assertTrue(checked > 100);
    }

    @Test
    void zeroChanceDisables() {
        SkyloreConfig.setVolcanoChanceOverride(0);
        for (int cx = -HALF; cx < HALF; cx++) {
            for (int cz = -HALF; cz < HALF; cz++) {
                IslandLayout l = TerrainProbe.layoutOfCell(cx, cz);
                if (l == null) {
                    continue;
                }
                assertFalse(Volcano.isVolcano(l), "volcano at cell " + cx + "," + cz);
                assertEquals(0.0, Volcano.rise(l), 0.0);
            }
        }
    }

    /**
     * A config change reaches layouts that already answered: the same cached layout objects stop being volcanoes when
     * the chance drops to 0 and come back when it returns, with no cache eviction in between.
     */
    @Test
    void chanceChangeReachesCachedLayouts() {
        java.util.List<IslandLayout> list = volcanoes(Integer.MAX_VALUE);
        assertTrue(list.size() >= 25, "volcanoes " + list.size());
        int withVents = 0;
        for (IslandLayout l : list) {
            withVents += Volcano.vents(l).length > 0 ? 1 : 0;
        }
        assertTrue(withVents >= 8, "volcanoes with vents " + withVents);
        SkyloreConfig.setVolcanoChanceOverride(0);
        for (IslandLayout l : list) {
            String who = "cell " + l.cellX + "," + l.cellZ;
            assertFalse(Volcano.isVolcano(l), "still a volcano at chance 0: " + who);
            assertEquals(0.0, Volcano.rise(l), 0.0, who);
            assertEquals(0, Volcano.vents(l).length, "vents at chance 0: " + who);
        }
        SkyloreConfig.setVolcanoChanceOverride(null);
        for (IslandLayout l : list) {
            assertTrue(Volcano.isVolcano(l), "not a volcano again at the default chance: cell " + l.cellX + "," + l.cellZ);
        }
        // A chance under which a different set of islands are volcanoes changes cached answers both ways.
        SkyloreConfig.setVolcanoChanceOverride(7);
        int lost = 0;
        for (IslandLayout l : list) {
            lost += Volcano.isVolcano(l) ? 0 : 1;
        }
        assertTrue(lost > 0, "every default-chance volcano is still one at chance 7");
    }

    /**
     * A high island keeps its cone when the rise cap still leaves 15 blocks: cell -8,3 (altitude 236) was a volcano with
     * a 21-block rise, and the summit stays under 304 anyway because the top is clamped there, not because the cap
     * takes the noise's whole headroom.
     */
    @Test
    void highIslandKeepsItsCone() {
        IslandLayout l = TerrainProbe.layoutOfCell(-8, 3);
        assertTrue(Volcano.isVolcano(l), "cell -8,3 is no volcano, rise " + Volcano.rise(l));
        assertEquals(21.0, Volcano.rise(l), 1e-9);
        assertTrue(l.altitude + highest(l, 1.0)[0] <= 304, "peak over 304 on cell -8,3");
    }

    /**
     * Only another island's main body drops a volcano: cells -54,-10 and -43,-68, whose crater centres lie under a
     * larger neighbour's body, are no volcanoes, while every volcano candidate whose centre is clear of other bodies is.
     */
    @Test
    void onlyABuriedCentreDropsAVolcano() {
        assertFalse(Volcano.isVolcano(TerrainProbe.layoutOfCell(-54, -10)), "cell -54,-10");
        assertFalse(Volcano.isVolcano(TerrainProbe.layoutOfCell(-43, -68)), "cell -43,-68");
        int dropped = 0;
        for (int cx = -HALF; cx < HALF; cx++) {
            for (int cz = -HALF; cz < HALF; cz++) {
                IslandLayout l = TerrainProbe.layoutOfCell(cx, cz);
                if (l == null || l.archetype < 0 || !eligibleIgnoringCap(l)) {
                    continue;
                }
                long h = l.cellHash ^ 0x5DEECE66DL;
                h *= 0xC2B2AE3D27D4EB4FL;
                h ^= h >>> 33;
                if (Math.floorMod(h, 30L) != 0 || Volcano.riseOf(l) < 15.0) {
                    continue;
                }
                String who = "cell " + cx + "," + cz;
                boolean buried = buriedCandidate(l);
                assertEquals(!buried, Volcano.isVolcano(l), who + " buried " + buried);
                dropped += buried ? 1 : 0;
            }
        }
        assertEquals(2, dropped, "volcanoes dropped for a buried centre on the test seed");
    }

    /** True when another island's main body covers the column at l's centre. */
    private static boolean buriedCandidate(IslandLayout l) {
        long[] c = com.skylore.islands.worldgen.IslandLayout.unwarp(l.centerX, l.centerZ);
        int x = (int) c[0];
        int z = (int) c[1];
        double wx = x + com.skylore.islands.worldgen.IslandLayout.warpOffsetX(x, z);
        double wz = z + com.skylore.islands.worldgen.IslandLayout.warpOffsetZ(x, z);
        for (int cx = l.cellX - 3; cx <= l.cellX + 3; cx++) {
            for (int cz = l.cellZ - 3; cz <= l.cellZ + 3; cz++) {
                IslandLayout o = TerrainProbe.layoutOfCell(cx, cz);
                if (o == null || o.archetype < 0 || o.cellX == l.cellX && o.cellZ == l.cellZ) {
                    continue;
                }
                double dx = wx - o.centerX;
                double dz = wz - o.centerZ;
                if (Volcano.bodyNorm(o, dx, dz, Math.atan2(dz, dx)) >= 0.0) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * A prepared chunk follows a config change: after the chance drops to 0 the crater cells it filled with lava are
     * worked out again, through isActiveFor and the fill fast path alike.
     */
    @Test
    void preparedChunkFollowsAConfigChange() {
        IslandLayout l = volcanoes(Integer.MAX_VALUE).stream().filter(VolcanoTest::craterIsOpenAir).findFirst().orElseThrow();
        long[] mid = com.skylore.islands.worldgen.IslandLayout.unwarp(l.centerX, l.centerZ);
        int x = (int) mid[0];
        int z = (int) mid[1];
        var w = IslandWater.waterColumnAt(x, z);
        int y = w.waterLevel;
        ChunkGenColumnCache.ensureFor(x, z);
        assertTrue(ChunkGenColumnCache.isActiveFor(x, z));
        assertEquals(ChunkGenColumnCache.FILL_LAVA, ChunkGenColumnCache.noiseFill(x, y, z));
        SkyloreConfig.setVolcanoChanceOverride(0);
        assertFalse(ChunkGenColumnCache.isActiveFor(x, z), "prepared state outlived the config change");
        assertEquals(ChunkGenColumnCache.FILL_NONE, ChunkGenColumnCache.noiseFill(x, y, z), "lava from before the change");
    }

    /** Volcanoes in the test square, in scan order. */
    private static java.util.List<IslandLayout> volcanoes(int max) {
        java.util.List<IslandLayout> out = new java.util.ArrayList<>();
        for (int cx = -HALF; cx < HALF && out.size() < max; cx++) {
            for (int cz = -HALF; cz < HALF && out.size() < max; cz++) {
                IslandLayout l = TerrainProbe.layoutOfCell(cx, cz);
                if (l != null && l.archetype >= 0 && Volcano.isVolcano(l)) {
                    out.add(l);
                }
            }
        }
        return out;
    }

    /** {highest top, highest plain top} over the body columns with normDist at most maxNorm. */
    private static double[] highest(IslandLayout l, double maxNorm) {
        double top = Double.NEGATIVE_INFINITY;
        double plain = Double.NEGATIVE_INFINITY;
        int height = IslandSurface.plainIslandHeight(l);
        for (int x = l.centerX - l.baseRadius; x <= l.centerX + l.baseRadius; x++) {
            for (int z = l.centerZ - l.baseRadius; z <= l.centerZ + l.baseRadius; z++) {
                double[] g = IslandSurfaceTest.geometry(l, x, z);
                if (g == null || g[2] > maxNorm) {
                    continue;
                }
                top = Math.max(top, IslandSurface.top(l, x, z, g[0], g[1], g[2], g[3], g[4]));
                plain = Math.max(plain, height * Math.pow(g[4], 0.7));
            }
        }
        return new double[] {top, plain};
    }

    @Test
    void summitRisesByRise() {
        java.util.List<IslandLayout> list = volcanoes(10);
        assertEquals(10, list.size());
        for (IslandLayout l : list) {
            double[] h = highest(l, 1.0);
            double rise = Volcano.rise(l);
            String at = "cell " + l.cellX + "," + l.cellZ + " summit " + h[0] + " plain " + h[1] + " rise " + rise;
            assertTrue(h[0] >= h[1] + rise - 6 && h[0] <= h[1] + rise + 6, at);
        }
    }

    /** Surface top where the geometry puts normDist n on the ray at this angle from the island centre. */
    private static double topOnRay(IslandLayout l, double angle, double n) {
        double phase1 = ((l.cellHash >> 16) & 0xFF) * 0.025;
        double phase2 = ((l.cellHash >> 24) & 0xFF) * 0.025;
        double eff = l.baseRadius * CellularIslandDensityFunction.getShapeMod(l.archetype, angle, phase1, phase2);
        double wx = l.centerX + Math.cos(angle) * n * eff;
        double wz = l.centerZ + Math.sin(angle) * n * eff;
        return IslandSurface.top(l, (int) Math.floor(wx), (int) Math.floor(wz), wx, wz, n, angle,
                Math.cos(n * (Math.PI / 2.0)));
    }

    /**
     * The centre sits 8..12 below the lowest rim point, the inner crater (n below 0.7 of the rim) is below the
     * lowest rim point, and along every ray the top falls from the rim to the centre, so each column inside is
     * below its own rim point. Just inside a high stretch of rim the ground may stand above the lowest rim point.
     */
    @Test
    void craterIsABowl() {
        java.util.List<IslandLayout> list = volcanoes(10);
        assertTrue(list.size() >= 5, "volcanoes " + list.size());
        for (IslandLayout l : list) {
            double lowestRim = Double.POSITIVE_INFINITY;
            double highestRim = Double.NEGATIVE_INFINITY;
            double worstRise = Double.NEGATIVE_INFINITY;
            for (int k = 0; k < RIM_SAMPLES; k++) {
                double a = -Math.PI + k * (2.0 * Math.PI / RIM_SAMPLES);
                double c = Volcano.craterNorm(l, a);
                double rim = topOnRay(l, a, c);
                lowestRim = Math.min(lowestRim, rim);
                highestRim = Math.max(highestRim, rim);
                int samples = (int) Math.ceil(c * l.baseRadius);
                double previous = rim;
                for (int s = 1; s <= samples; s++) {
                    double t = topOnRay(l, a, c * (1.0 - s / (double) samples));
                    worstRise = Math.max(worstRise, t - previous);
                    previous = t;
                }
            }
            double centre = topOnRay(l, 0.0, 0.0);
            double worstInner = Double.NEGATIVE_INFINITY;
            for (int x = l.centerX - l.baseRadius / 3; x <= l.centerX + l.baseRadius / 3; x++) {
                for (int z = l.centerZ - l.baseRadius / 3; z <= l.centerZ + l.baseRadius / 3; z++) {
                    double[] g = IslandSurfaceTest.geometry(l, x, z);
                    if (g == null || g[2] >= 0.7 * Volcano.craterNorm(l, g[3])) {
                        continue;
                    }
                    worstInner = Math.max(worstInner, IslandSurface.top(l, x, z, g[0], g[1], g[2], g[3], g[4]));
                }
            }
            double depth = lowestRim - centre;
            String at = "cell " + l.cellX + "," + l.cellZ + " depth " + depth + " rim " + lowestRim + ".." + highestRim
                    + " highest inner " + worstInner + " worst rise toward centre " + worstRise;
            assertTrue(depth >= 8 && depth <= 12, at);
            assertTrue(worstInner < lowestRim, at);
            assertTrue(worstRise <= 0.5, at);
        }
    }

    /** Over the whole body, not just near the rim: noise outside the calm band can lift the flank above the rim. */
    @Test
    void summitStaysUnderBuildLimit() {
        java.util.List<IslandLayout> list = volcanoes(Integer.MAX_VALUE);
        assertTrue(list.size() >= 25, "volcanoes " + list.size());
        double worst = Double.NEGATIVE_INFINITY;
        for (IslandLayout l : list) {
            double peak = l.altitude + highest(l, 1.0)[0];
            worst = Math.max(worst, peak);
            assertTrue(peak <= 304, "peak " + peak + " at cell " + l.cellX + "," + l.cellZ);
        }
    }

    @Test
    void noWallsOnCone() {
        java.util.List<IslandLayout> cones = volcanoes(5);
        assertEquals(5, cones.size());
        for (IslandLayout l : cones) {
            double[] w = IslandSurfaceTest.wallStats(l,
                    g -> g[2] >= Volcano.craterNorm(l, g[3]) && g[2] <= 0.92,
                    (x, z, g) -> Volcano.coneTop(l, Volcano.craterNorm(l, g[3]), g[2], g[3], g[4],
                            IslandSurface.topSurfaceNoise(x, z) + IslandVolume.surfaceNoise2D(x, z) * 0.5));
            String who = "cell " + l.cellX + "," + l.cellZ + " pairs " + w[0] + " gentle " + w[1] + " added " + w[2]
                    + " any " + w[3];
            assertTrue(w[0] > 1000, "too few pairs on " + who);
            assertTrue(w[1] <= 5.0, "wall on gentle ground, " + who);
            assertTrue(w[2] <= 3.0, "steps added too much, " + who);
        }
    }

    private static IslandLayout copy(IslandLayout a) {
        return new IslandLayout(a.cellX, a.cellZ, a.centerX, a.centerZ, a.altitude, a.baseRadius, a.archetype, a.mega,
                a.cellHash);
    }

    /** Tops at up to 200 body columns, on a fresh copy of the layout so no cached volcano answer carries over. */
    private static double[] sampledTops(IslandLayout original) {
        IslandLayout l = copy(original);
        double[] out = new double[200];
        int n = 0;
        int step = Math.max(1, l.baseRadius / 7);
        for (int dx = -l.baseRadius; dx <= l.baseRadius && n < out.length; dx += step) {
            for (int dz = -l.baseRadius; dz <= l.baseRadius && n < out.length; dz += step) {
                int x = l.centerX + dx;
                int z = l.centerZ + dz;
                double[] g = IslandSurfaceTest.geometry(l, x, z);
                if (g != null) {
                    out[n++] = IslandSurface.top(l, x, z, g[0], g[1], g[2], g[3], g[4]);
                }
            }
        }
        return java.util.Arrays.copyOf(out, n);
    }

    @Test
    void nonVolcanoTopsUnchanged() {
        java.util.List<IslandLayout> plain = new java.util.ArrayList<>();
        for (int cx = -HALF; cx < HALF && plain.size() < 20; cx++) {
            for (int cz = -HALF; cz < HALF && plain.size() < 20; cz++) {
                IslandLayout l = TerrainProbe.layoutOfCell(cx, cz);
                if (l != null && l.archetype >= 0 && !Volcano.isVolcano(copy(l))) {
                    plain.add(l);
                }
            }
        }
        IslandLayout volcano = volcanoes(1).get(0);
        java.util.List<double[]> withVolcanoes = new java.util.ArrayList<>();
        for (IslandLayout l : plain) {
            withVolcanoes.add(sampledTops(l));
        }
        double[] volcanoOn = sampledTops(volcano);

        SkyloreConfig.setVolcanoChanceOverride(0);
        for (int i = 0; i < plain.size(); i++) {
            IslandLayout l = plain.get(i);
            double[] off = sampledTops(l);
            assertTrue(off.length >= 100, "few samples at cell " + l.cellX + "," + l.cellZ);
            assertTrue(java.util.Arrays.equals(withVolcanoes.get(i), off), "tops changed at cell " + l.cellX + "," + l.cellZ);
        }
        // Otherwise the comparison above could pass on a cached answer.
        assertFalse(java.util.Arrays.equals(volcanoOn, sampledTops(volcano)), "volcano shape missing");
    }

    private static final int[][] SIDES = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};

    private static int fill(int x, int y, int z) {
        ChunkGenColumnCache.ensureFor(x, z);
        return ChunkGenColumnCache.basinFill(x, y, z);
    }

    private static boolean holds(int x, int y, int z) {
        return TerrainProbe.solid(x, y, z) || fill(x, y, z) != ChunkGenColumnCache.FILL_NONE;
    }

    /**
     * True when the island's own body, and no other island's (a mega island's underside can pass through a crater),
     * fills the column at the crater's centre.
     */
    private static boolean craterIsOpenAir(IslandLayout l) {
        IslandLayout at = com.skylore.islands.worldgen.IslandLayout.findLayoutContainingUncached(l.centerX, l.centerZ,
                SkyloreConfig.cellSize(), SkyloreConfig.minIslandAltitude(), SkyloreConfig.maxIslandAltitude(),
                SkyloreConfig.minIslandRadius(), SkyloreConfig.maxIslandRadius());
        return at != null && at.cellX == l.cellX && at.cellZ == l.cellZ;
    }

    private static int noiseFillAt(int x, int y, int z) {
        ChunkGenColumnCache.ensureFor(x, z);
        return ChunkGenColumnCache.noiseFill(x, y, z);
    }

    /** What {@link #craterSweep} found on one seed: counts per kind of fault, and where the first ones were. */
    private static final class Sweep {
        int volcanoes;
        int faultyVolcanoes;
        int lavaCells;
        int overAir;
        int besideAir;
        int touchesWater;
        int wrongFluid;
        int missing;
        int wrongLevel;
        /** Per kind of fault, the volcanoes it showed on and the first cell there. */
        final java.util.Map<String, java.util.Map<String, String>> where = new java.util.TreeMap<>();

        int faults() {
            return overAir + besideAir + touchesWater + wrongFluid + missing + wrongLevel;
        }

        void note(String kind, String who, String at) {
            where.computeIfAbsent(kind, k -> new java.util.TreeMap<>()).putIfAbsent(who, at);
        }

        @Override
        public String toString() {
            return faultyVolcanoes + "/" + volcanoes + " volcanoes faulty, " + lavaCells + " lava cells: over air " + overAir
                    + ", beside air " + besideAir + ", touching water " + touchesWater + ", water in crater " + wrongFluid
                    + ", crater column without lava " + missing + ", other level " + wrongLevel + ". Where: " + where;
        }
    }

    /**
     * Every crater fluid cell of every volcano in the test square, overlapped volcanoes included: each crater column has
     * the lava level, every fluid cell there is lava (not water), and no lava cell sits over or beside a cell that holds
     * nothing, or beside water. Open-air craters keep a real lake ({@code >= 30} open lava blocks).
     */
    private static Sweep craterSweep() {
        Sweep s = new Sweep();
        for (IslandLayout l : volcanoes(Integer.MAX_VALUE)) {
            s.volcanoes++;
            int before = s.faults();
            int level = Volcano.lavaLevel(l);
            String who = "cell " + l.cellX + "," + l.cellZ;
            long[] mid = com.skylore.islands.worldgen.IslandLayout.unwarp(l.centerX, l.centerZ);
            int half = (int) (0.45 * l.baseRadius) + 8;
            int open = 0;
            for (int x = (int) mid[0] - half; x <= (int) mid[0] + half; x++) {
                for (int z = (int) mid[1] - half; z <= (int) mid[1] + half; z++) {
                    double[] g = IslandSurfaceTest.geometry(l, x, z);
                    if (g == null || g[2] >= 1.5 * Volcano.craterNorm(l, g[3])) {
                        continue;
                    }
                    boolean crater = Volcano.isLavaColumn(l, g[2], g[3]);
                    var w = IslandWater.waterColumnAt(x, z);
                    if (crater && w == null) {
                        s.missing++;
                        s.note("missing", who, x + "," + z);
                        continue;
                    }
                    if (w == null || w.waterLevel != level) {
                        if (crater) {
                            s.wrongLevel++;
                            s.note("level", who, w.waterLevel + " at " + x + "," + z);
                        }
                        continue;
                    }
                    for (int y = w.seabedY + 1; y <= level; y++) {
                        int f = noiseFillAt(x, y, z);
                        if ((f != ChunkGenColumnCache.FILL_LAVA && f != ChunkGenColumnCache.FILL_FLUID) || TerrainProbe.solid(x, y, z)) {
                            continue;
                        }
                        s.lavaCells++;
                        String at = x + "," + y + "," + z;
                        if (f == ChunkGenColumnCache.FILL_FLUID) {
                            s.wrongFluid++;
                            s.note("water", who, at);
                        }
                        if (!holds(x, y - 1, z)) {
                            s.overAir++;
                            s.note("over air", who, at);
                        }
                        for (int[] d : SIDES) {
                            int nx = x + d[0];
                            int nz = z + d[1];
                            if (!holds(nx, y, nz)) {
                                s.besideAir++;
                                s.note("beside air", who, at + " toward " + d[0] + "," + d[1]);
                            }
                            var other = IslandWater.waterColumnAt(nx, nz);
                            if (f == ChunkGenColumnCache.FILL_LAVA && (other != null && other.waterLevel != level
                                    || noiseFillAt(nx, y, nz) == ChunkGenColumnCache.FILL_FLUID && !TerrainProbe.solid(nx, y, nz))) {
                                s.touchesWater++;
                                s.note("touches water", who, at + " toward " + d[0] + "," + d[1]);
                            }
                        }
                        if (y == level && !TerrainProbe.solid(x, y + 1, z) && fill(x, y + 1, z) == ChunkGenColumnCache.FILL_NONE) {
                            open++;
                        }
                    }
                }
            }
            if (craterIsOpenAir(l) && open < 30) {
                s.missing++;
                s.note("small lake", who, open + " open lava blocks");
            }
            if (s.faults() > before) {
                s.faultyVolcanoes++;
            }
        }
        return s;
    }

    /** No lava leaves any crater, on the test seed and on two more. */
    @Test
    void craterHoldsLava() {
        StringBuilder report = new StringBuilder();
        boolean clean = true;
        for (long seed : new long[] {TerrainProbe.SEED, 12345L, 987654321L}) {
            TerrainProbe.useSeed(seed);
            Sweep s = craterSweep();
            System.out.println("CRATER_SWEEP seed " + seed + ": " + s);
            report.append("seed ").append(seed).append(": ").append(s).append('\n');
            assertTrue(s.volcanoes >= 100, "volcanoes on seed " + seed + ": " + s.volcanoes);
            assertTrue(s.lavaCells > 10_000, "lava cells on seed " + seed + ": " + s.lavaCells);
            clean &= s.faults() == 0;
        }
        assertTrue(clean, report.toString());
    }

    /**
     * noiseFill answers what basinFill, rockyFloor and the crater's geometry answer together (lava and basalt floors
     * in a crater and its bank, water and stone elsewhere), on volcano craters and on plain islands' water alike.
     */
    @Test
    void noiseFillMatchesBasinFillAndLayout() {
        java.util.List<IslandLayout> list = new java.util.ArrayList<>(volcanoes(Integer.MAX_VALUE).stream()
                .filter(VolcanoTest::craterIsOpenAir).limit(3).toList());
        int[] seen = new int[9];
        for (IslandLayout l : list) {
            long[] mid = com.skylore.islands.worldgen.IslandLayout.unwarp(l.centerX, l.centerZ);
            checkNoiseFill(l, (int) mid[0], (int) mid[1], Volcano.lavaLevel(l), seen);
        }
        // Plain islands: archetype 4 holds a lake in its basin.
        int plain = 0;
        for (int cx = -HALF; cx < HALF && plain < 3; cx++) {
            for (int cz = -HALF; cz < HALF && plain < 3; cz++) {
                IslandLayout l = TerrainProbe.layoutOfCell(cx, cz);
                if (l == null || l.archetype != 4 || l.mega || Volcano.isVolcano(l)) {
                    continue;
                }
                var w = IslandWater.waterColumnAt(l.centerX, l.centerZ);
                if (w == null) {
                    continue;
                }
                checkNoiseFill(l, l.centerX, l.centerZ, w.waterLevel, seen);
                plain++;
            }
        }
        assertTrue(seen[ChunkGenColumnCache.FILL_LAVA] > 0, "no lava seen");
        assertTrue(seen[ChunkGenColumnCache.FILL_FLOOR_VOLCANO] > 0, "no volcano floor seen");
        assertTrue(seen[ChunkGenColumnCache.FILL_FLUID] > 0, "no plain water seen");
        assertTrue(seen[ChunkGenColumnCache.FILL_FLOOR] > 0, "no plain floor seen");
    }

    private static void checkNoiseFill(IslandLayout l, int cx, int cz, int level, int[] seen) {
        for (int x = cx - 24; x <= cx + 24; x++) {
            for (int z = cz - 24; z <= cz + 24; z++) {
                ChunkGenColumnCache.ensureFor(x, z);
                // Lava and basalt belong to the crater and its bank, worked out from the volcano's own geometry.
                double[] g = IslandSurfaceTest.geometry(l, x, z);
                boolean volcano = g != null && Volcano.isLavaBank(l, g[2], g[3]);
                for (int y = level - 30; y <= level + 4; y++) {
                    int basin = ChunkGenColumnCache.basinFill(x, y, z);
                    int want = basin;
                    if (basin == ChunkGenColumnCache.FILL_FLOOR) {
                        want = ChunkGenColumnCache.rockyFloor(x, y, z) ? ChunkGenColumnCache.FILL_FLOOR_ROCKY
                                : volcano ? ChunkGenColumnCache.FILL_FLOOR_VOLCANO : ChunkGenColumnCache.FILL_FLOOR;
                    } else if (basin == ChunkGenColumnCache.FILL_FLUID && volcano) {
                        want = ChunkGenColumnCache.FILL_LAVA;
                    }
                    int got = ChunkGenColumnCache.noiseFill(x, y, z);
                    assertEquals(want, got, "noise fill at " + x + "," + y + "," + z + " on cell " + l.cellX + "," + l.cellZ);
                    seen[got]++;
                }
            }
        }
    }

    @Test
    void noFeaturesOnVolcanoes() {
        java.util.List<IslandLayout> list = volcanoes(Integer.MAX_VALUE);
        assertTrue(list.size() >= 25, "volcanoes " + list.size());
        for (IslandLayout l : list) {
            String who = "cell " + l.cellX + "," + l.cellZ;
            assertEquals(0, IslandFeatures.sites(l).length, "sites on " + who);
            for (IslandFeatures.Type t : IslandFeatures.Type.values()) {
                assertFalse(IslandFeatures.eligible(t, l), t + " eligible on " + who);
            }
        }
    }

    /**
     * Caches only ever go on islets and satellites, and a volcano's islets and satellites stay ordinary: they get caches
     * at the usual rate, the same answer a copy of the layout gets with volcanoes off, except an outlier whose centre
     * lies on the cone's body, which never gets one.
     */
    @Test
    void volcanoIsletsKeepTheirCaches() {
        java.util.List<IslandLayout> list = volcanoes(Integer.MAX_VALUE);
        java.util.List<boolean[]> on = new java.util.ArrayList<>();
        java.util.List<boolean[]> body = new java.util.ArrayList<>();
        int caches = 0;
        int onBody = 0;
        for (IslandLayout l : list) {
            double[][] sets = {l.islets, l.satellites};
            int[] strides = {com.skylore.islands.worldgen.IslandLayout.ISLET_STRIDE, com.skylore.islands.worldgen.IslandLayout.SATELLITE_STRIDE};
            for (int kind = 1; kind <= 2; kind++) {
                double[] a = sets[kind - 1];
                int n = a.length / strides[kind - 1];
                boolean[] has = new boolean[n];
                boolean[] inside = new boolean[n];
                for (int index = 0; index < n; index++) {
                    double wx = a[index * strides[kind - 1]];
                    double wz = a[index * strides[kind - 1] + 1];
                    has[index] = SkyCaches.hasCache(l, kind, index, 40, wx, wz);
                    inside[index] = Volcano.onBodyWarped(l, wx, wz);
                    caches += has[index] ? 1 : 0;
                    onBody += inside[index] ? 1 : 0;
                    assertEquals(!inside[index], SkyCaches.hasCache(l, kind, index, 1, wx, wz),
                            "chance 1 caches every outlier off the cone, cell " + l.cellX + "," + l.cellZ);
                }
                on.add(has);
                body.add(inside);
            }
        }
        assertTrue(caches > 0, "no caches over " + list.size() + " volcanoes");
        assertTrue(onBody > 0, "no outlier centred on a cone");
        SkyloreConfig.setVolcanoChanceOverride(0);
        int k = 0;
        for (IslandLayout l : list) {
            double[][] sets = {l.islets, l.satellites};
            int[] strides = {com.skylore.islands.worldgen.IslandLayout.ISLET_STRIDE, com.skylore.islands.worldgen.IslandLayout.SATELLITE_STRIDE};
            for (int kind = 1; kind <= 2; kind++, k++) {
                double[] a = sets[kind - 1];
                for (int index = 0; index < on.get(k).length; index++) {
                    boolean plain = SkyCaches.hasCache(l, kind, index, 40, a[index * strides[kind - 1]], a[index * strides[kind - 1] + 1]);
                    assertEquals(plain && !body.get(k)[index], on.get(k)[index],
                            "cache " + kind + "/" + index + " on cell " + l.cellX + "," + l.cellZ);
                }
            }
        }
    }

    @Test
    void craterNearMeasuresFromTheRim() {
        for (IslandLayout l : volcanoes(10)) {
            long[] c = com.skylore.islands.worldgen.IslandLayout.unwarp(l.centerX, l.centerZ);
            int x = (int) c[0];
            int z = (int) c[1];
            if (com.skylore.islands.worldgen.IslandLayout.layoutContaining(x, z) != l) {
                continue;
            }
            assertTrue(Volcano.craterNear(x, z, 0.0), "crater centre of cell " + l.cellX + "," + l.cellZ);
            // Well out on the flank, beyond the bank and a small reach.
            long[] f = com.skylore.islands.worldgen.IslandLayout.unwarp(l.centerX + 0.7 * l.baseRadius, l.centerZ);
            if (com.skylore.islands.worldgen.IslandLayout.layoutContaining((int) f[0], (int) f[1]) == l) {
                assertFalse(Volcano.craterNear((int) f[0], (int) f[1], 5.0), "flank of cell " + l.cellX + "," + l.cellZ);
            }
        }
        IslandLayout plain = TerrainProbe.findLayout(i -> !Volcano.isVolcano(i), 10);
        long[] c = com.skylore.islands.worldgen.IslandLayout.unwarp(plain.centerX, plain.centerZ);
        assertFalse(Volcano.craterNear((int) c[0], (int) c[1], 50.0));
    }

    /**
     * Crater and bank columns carry the lava flag, and it survives the packed encoding; a plain island's lake does
     * not. The structure mixins fill a basin with what the flag names.
     */
    @Test
    void lavaIsLava() {
        IslandLayout volcano = volcanoes(Integer.MAX_VALUE).stream().filter(VolcanoTest::craterIsOpenAir).findFirst().orElseThrow();
        long[] mid = com.skylore.islands.worldgen.IslandLayout.unwarp(volcano.centerX, volcano.centerZ);
        var crater = IslandWater.waterColumnAt((int) mid[0], (int) mid[1]);
        assertNotNull(crater, "crater centre column");
        assertTrue(crater.lava, "crater column flagged lava");
        assertEquals(Volcano.lavaLevel(volcano), crater.waterLevel);
        var decoded = IslandWater.decodeWaterColumn(IslandWater.encodeWaterColumn(crater));
        assertTrue(decoded.lava, "lava flag survives the packing");
        assertEquals(crater.seabedY, decoded.seabedY);
        assertEquals(crater.waterLevel, decoded.waterLevel);
        assertEquals(net.minecraft.world.level.block.Blocks.LAVA.defaultBlockState(),
                CellularIslandDensityFunction.basinFluid(crater));

        IslandLayout lake = TerrainProbe.findLayout(i -> i.archetype == 4 && !i.mega
                && IslandWater.waterColumnAt(i.centerX, i.centerZ) != null, 20);
        var water = IslandWater.waterColumnAt(lake.centerX, lake.centerZ);
        assertFalse(water.lava, "plain lake flagged lava");
        assertFalse(IslandWater.decodeWaterColumn(IslandWater.encodeWaterColumn(water)).lava);
        assertEquals(net.minecraft.world.level.block.Blocks.WATER.defaultBlockState(),
                CellularIslandDensityFunction.basinFluid(water));
    }

    @Test
    void lavaSitsBelowRim() {
        for (IslandLayout l : volcanoes(10)) {
            double lowestRim = Double.POSITIVE_INFINITY;
            for (int k = 0; k < RIM_SAMPLES; k++) {
                double a = -Math.PI + k * (2.0 * Math.PI / RIM_SAMPLES);
                lowestRim = Math.min(lowestRim, topOnRay(l, a, Volcano.craterNorm(l, a)));
            }
            double centre = topOnRay(l, 0.0, 0.0);
            int level = Volcano.lavaLevel(l);
            String who = "cell " + l.cellX + "," + l.cellZ + " level " + level + " rim " + (l.altitude + lowestRim)
                    + " centre " + (l.altitude + centre);
            assertTrue(level <= Math.floor(l.altitude + lowestRim) - 3, who);
            assertTrue(level >= Math.floor(l.altitude + centre) + 3, who);
            assertEquals(level, Volcano.lavaLevel(l), "cached");
        }
    }

    /** Surface lava lakes and geodes are the placed features kept off the cone; lakes underground and ores are not. */
    @Test
    void pitsKeptOffTheCone() {
        for (String id : new String[] {"biomesoplenty:lake_lava_surface_extra", "minecraft:lake_lava_surface",
                "minecraft:amethyst_geode"}) {
            assertTrue(Volcano.keepsOffCone(net.minecraft.resources.ResourceLocation.parse(id)), id);
        }
        for (String id : new String[] {"minecraft:lake_lava_underground", "minecraft:ore_diamond",
                "biomesoplenty:lake_lava_surface", "minecraft:spring_lava"}) {
            assertFalse(Volcano.keepsOffCone(net.minecraft.resources.ResourceLocation.parse(id)), id);
        }
        assertFalse(Volcano.keepsOffCone(null));
        // The position test agrees with the cone body, and is false on a plain island.
        int on = 0;
        for (IslandLayout l : volcanoes(3)) {
            long[] mid = com.skylore.islands.worldgen.IslandLayout.unwarp(l.centerX, l.centerZ);
            for (int d = -l.baseRadius * 2; d <= l.baseRadius * 2; d += 7) {
                int x = (int) mid[0] + d;
                int z = (int) mid[1] + d / 2;
                IslandLayout at = com.skylore.islands.worldgen.IslandLayout.layoutContaining(x, z);
                boolean body = at != null && Volcano.onConeBody(at, x, z);
                assertEquals(body, Volcano.onBodyAt(x, z), x + "," + z);
                on += body ? 1 : 0;
            }
        }
        assertTrue(on > 20, "body samples " + on);
        IslandLayout plain = TerrainProbe.findLayout(i -> !Volcano.isVolcano(i), 10);
        long[] c = com.skylore.islands.worldgen.IslandLayout.unwarp(plain.centerX, plain.centerZ);
        assertFalse(Volcano.onBodyAt((int) c[0], (int) c[1]));
    }

    private static long mask(int chunkX, int chunkZ) {
        long[] out = new long[1];
        boolean any = Volcano.biomeMask(chunkX, chunkZ, out);
        assertEquals(any, out[0] != 0L, "return value matches the bits");
        return out[0];
    }

    private static boolean bit(long mask, int qx, int qz) {
        return (mask >>> ((qz & 3) * 4 + (qx & 3)) & 1L) != 0L;
    }

    @Test
    void biomeMaskCoversCone() {
        java.util.List<IslandLayout> list = volcanoes(3);
        assertEquals(3, list.size());
        for (IslandLayout l : list) {
            long[] c = com.skylore.islands.worldgen.IslandLayout.unwarp(l.centerX, l.centerZ);
            int reach = (int) (l.baseRadius * 1.6) + 80;
            int set = 0;
            for (int cx = Math.floorDiv((int) c[0] - reach, 16); cx <= Math.floorDiv((int) c[0] + reach, 16); cx++) {
                for (int cz = Math.floorDiv((int) c[1] - reach, 16); cz <= Math.floorDiv((int) c[1] + reach, 16); cz++) {
                    long m = mask(cx, cz);
                    for (int i = 0; i < 4; i++) {
                        for (int j = 0; j < 4; j++) {
                            int qx = cx * 4 + i;
                            int qz = cz * 4 + j;
                            int x = qx * 4 + 2;
                            int z = qz * 4 + 2;
                            IslandLayout at = com.skylore.islands.worldgen.IslandLayout.layoutContaining(x, z);
                            boolean expected = at != null && Volcano.onConeBody(at, x, z);
                            assertEquals(expected, bit(m, qx, qz), "quart " + qx + "," + qz + " of cell " + l.cellX + "," + l.cellZ);
                            set += expected ? 1 : 0;
                        }
                    }
                }
            }
            assertTrue(set > l.baseRadius, "only " + set + " quarts on cell " + l.cellX + "," + l.cellZ);
        }
    }

    @Test
    void biomeMaskSkipsIslets() {
        int checked = 0;
        for (IslandLayout l : volcanoes(Integer.MAX_VALUE)) {
            for (int o = 0; o < l.islets.length; o += com.skylore.islands.worldgen.IslandLayout.ISLET_STRIDE) {
                checked += centreUnmasked(l, l.islets[o], l.islets[o + 1]);
            }
            for (int o = 0; o < l.satellites.length; o += com.skylore.islands.worldgen.IslandLayout.SATELLITE_STRIDE) {
                checked += centreUnmasked(l, l.satellites[o], l.satellites[o + 1]);
            }
        }
        assertTrue(checked >= 50, "checked " + checked);
    }

    private static int centreUnmasked(IslandLayout l, double wx, double wz) {
        long[] p = com.skylore.islands.worldgen.IslandLayout.unwarp(wx, wz);
        int qx = Math.floorDiv((int) p[0], 4);
        int qz = Math.floorDiv((int) p[1], 4);
        long m = mask(Math.floorDiv(qx, 4), Math.floorDiv(qz, 4));
        int x = qx * 4 + 2;
        int z = qz * 4 + 2;
        // An islet or satellite column is owned by its own layout; only a volcano body may set the bit. The owner is
        // looked up through the warp, so compare with it rather than with the island the islet orbits.
        IslandLayout owner = com.skylore.islands.worldgen.IslandLayout.layoutContaining(x, z);
        boolean ownerBody = owner != null && Volcano.onConeBody(owner, x, z);
        assertEquals(ownerBody, bit(m, qx, qz), "outlier at " + p[0] + "," + p[1] + " of cell " + l.cellX + "," + l.cellZ);
        return 1;
    }

    @Test
    void biomeMaskEmptyElsewhere() {
        int tested = 0;
        for (int cx = -HALF; cx < HALF && tested < 50; cx++) {
            for (int cz = -HALF; cz < HALF && tested < 50; cz++) {
                IslandLayout l = TerrainProbe.layoutOfCell(cx, cz);
                if (l == null || l.archetype < 0 || Volcano.isVolcano(l)) {
                    continue;
                }
                long[] c = com.skylore.islands.worldgen.IslandLayout.unwarp(l.centerX, l.centerZ);
                int chunkX = Math.floorDiv((int) c[0], 16);
                int chunkZ = Math.floorDiv((int) c[1], 16);
                if (com.skylore.islands.worldgen.IslandLayout.layoutContaining((int) c[0], (int) c[1]) != l) {
                    continue;
                }
                assertEquals(0L, mask(chunkX, chunkZ), "cell " + cx + "," + cz);
                assertFalse(Volcano.biomeMask(chunkX, chunkZ, null));
                tested++;
            }
        }
        assertEquals(50, tested);
    }

    private static boolean lavaAt(IslandLayout l, int x, int z) {
        double n = Volcano.coneNorm(l, x, z);
        return n >= 0.0 && n < Volcano.craterNorm(l, Volcano.coneAngle(l, x, z));
    }

    @Test
    void ventsSitOnDryRim() {
        java.util.List<IslandLayout> list = volcanoes(Integer.MAX_VALUE);
        assertTrue(list.size() >= 8, "volcanoes " + list.size());
        int fewest = Integer.MAX_VALUE;
        int checked = 0;
        for (IslandLayout l : list) {
            int[] v = Volcano.vents(l);
            // A volcano buried under a larger neighbour's body owns none of its own rim, so it has no vents.
            long[] mid = com.skylore.islands.worldgen.IslandLayout.unwarp(l.centerX, l.centerZ);
            IslandLayout midOwner = com.skylore.islands.worldgen.IslandLayout.layoutContaining((int) mid[0], (int) mid[1]);
            boolean owned = midOwner != null && midOwner.cellX == l.cellX && midOwner.cellZ == l.cellZ;
            if (owned) {
                fewest = Math.min(fewest, v.length / 2);
                checked++;
            }
            String who = "cell " + l.cellX + "," + l.cellZ;
            assertTrue(v.length <= 12 && v.length % 2 == 0, who + " has " + v.length / 2 + " vents");
            for (int i = 0; i < v.length; i += 2) {
                int x = v[i];
                int z = v[i + 1];
                IslandLayout owner = com.skylore.islands.worldgen.IslandLayout.layoutContaining(x, z);
                assertTrue(owner != null && owner.cellX == l.cellX && owner.cellZ == l.cellZ, who + " owns " + x + "," + z);
                double n = Volcano.coneNorm(l, x, z);
                assertTrue(n >= 0.0, who + " vent off the body");
                double c = Volcano.craterNorm(l, Volcano.coneAngle(l, x, z));
                assertTrue(n >= c * 1.05 - 1e-9 && n <= c * 1.5 + 1e-9, who + " vent n " + n + " c " + c);
                for (int dx = -3; dx <= 3; dx++) {
                    for (int dz = -3; dz <= 3; dz++) {
                        if (dx * dx + dz * dz <= 9) {
                            assertFalse(lavaAt(l, x + dx, z + dz), who + " lava within 3 of " + x + "," + z);
                        }
                    }
                }
            }
        }
        assertTrue(checked >= 8, "owned volcanoes " + checked);
        assertTrue(fewest >= 3, "fewest vents on any owned volcano: " + fewest + " of " + checked);
    }

    @Test
    void ventsAreStable() {
        for (IslandLayout l : volcanoes(4)) {
            int[] first = Volcano.vents(l);
            assertSame(first, Volcano.vents(l), "cached");
            IslandLayout twin = copy(l);
            assertArrayEquals(first, Volcano.vents(twin), "cell " + l.cellX + "," + l.cellZ);
        }
    }

    @Test
    void ventsInChunkMatchTheLayout() {
        IslandLayout l = volcanoes(1).get(0);
        int[] v = Volcano.vents(l);
        int found = 0;
        for (int i = 0; i < v.length; i += 2) {
            int cx = Math.floorDiv(v[i], 16);
            int cz = Math.floorDiv(v[i + 1], 16);
            int[] inChunk = Volcano.ventsInChunk(cx, cz);
            boolean has = false;
            for (int k = 0; k < inChunk.length; k += 2) {
                assertEquals(cx, Math.floorDiv(inChunk[k], 16));
                assertEquals(cz, Math.floorDiv(inChunk[k + 1], 16));
                has |= inChunk[k] == v[i] && inChunk[k + 1] == v[i + 1];
            }
            assertTrue(has, "vent " + v[i] + "," + v[i + 1]);
            found++;
        }
        assertTrue(found >= 3);
        IslandLayout plain = TerrainProbe.findLayout(i -> !Volcano.isVolcano(i), 10);
        long[] c = com.skylore.islands.worldgen.IslandLayout.unwarp(plain.centerX, plain.centerZ);
        assertEquals(0, Volcano.ventsInChunk(Math.floorDiv((int) c[0], 16), Math.floorDiv((int) c[1], 16)).length);
    }
}
