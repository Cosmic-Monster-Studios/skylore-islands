package com.skylore.islands.worldgen;

import com.skylore.islands.config.SkyloreConfig;
import com.skylore.islands.worldgen.IslandFeatures.Type;
import com.skylore.islands.worldgen.density.CellularIslandDensityFunction.IslandLayout;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Gorges read against the terrain the game builds ({@link TerrainProbe}: corners 4 blocks apart and 8 high,
 * trilinear between), and against the designed surface ({@link IslandSurface#top}). Each terrain check runs under
 * the default config and the pack's (cell 512, altitude 60-260, radius 65-230).
 */
class GorgeTest {

    private static final int GORGES = 12;

    /** A gorge site with the layout it sits on. */
    private record Gorge(IslandLayout layout, int offset) {
        double[] sites() {
            return IslandFeatures.sites(layout);
        }

        double[] data() {
            return IslandFeatures.gorgeData(sites(), offset, IslandFeatures.paths(layout));
        }

        double half() {
            return data()[IslandFeatures.GD_HALF];
        }

        double reach() {
            return data()[IslandFeatures.GD_REACH];
        }

        /** The floor line's dy at arclength s (before the column's jitter). */
        double floorLine(double s) {
            double[] d = data();
            return d[IslandFeatures.GD_FLOOR] + d[IslandFeatures.GD_SLOPE] * (s - d[IslandFeatures.GD_MID_S]);
        }

        /** {x, z, unit direction x, unit direction z} at arclength s of the block path. */
        double[] at(double s) {
            double[] d = data();
            int n = (int) d[IslandFeatures.GD_VERTS];
            for (int i = 0; i + 1 < n; i++) {
                int v = IslandFeatures.GD_HEADER + 3 * i;
                if (s <= d[v + 5] || i + 2 == n) {
                    double len = d[v + 5] - d[v + 2];
                    double f = (s - d[v + 2]) / len;
                    return new double[] {d[v] + (d[v + 3] - d[v]) * f, d[v + 1] + (d[v + 4] - d[v + 1]) * f,
                            (d[v + 3] - d[v]) / len, (d[v + 4] - d[v + 1]) / len};
                }
            }
            throw new AssertionError();
        }

        /** {block distance to the path, arclength of the nearest point}, brute force over the segments. */
        double[] nearest(int x, int z) {
            double[] d = data();
            int n = (int) d[IslandFeatures.GD_VERTS];
            double best = Double.MAX_VALUE;
            double bestS = 0;
            for (int i = 0; i + 1 < n; i++) {
                int v = IslandFeatures.GD_HEADER + 3 * i;
                double ax = d[v];
                double az = d[v + 1];
                double vx = d[v + 3] - ax;
                double vz = d[v + 4] - az;
                double t = Math.max(0, Math.min(1, ((x - ax) * vx + (z - az) * vz) / (vx * vx + vz * vz)));
                double dist = Math.hypot(x - ax - vx * t, z - az - vz * t);
                if (dist < best) {
                    best = dist;
                    bestS = d[v + 2] + t * (d[v + 5] - d[v + 2]);
                }
            }
            return new double[] {best, bestS};
        }

        int midX() {
            return (int) Math.round(at(data()[IslandFeatures.GD_MID_S])[0]);
        }

        int midZ() {
            return (int) Math.round(at(data()[IslandFeatures.GD_MID_S])[1]);
        }

        String where() {
            return "gorge through " + midX() + "," + midZ() + " half " + String.format("%.2f", half()) + " on cell "
                    + layout.cellX + "," + layout.cellZ;
        }
    }

    private static List<Gorge> gorges;

    @BeforeAll
    static void findGorges() {
        // Islands of the later types carry no gorge, so with them off the sample keeps the same gorges throughout.
        for (int type = IslandType.CAPSIZED; type <= IslandType.LAST; type++) {
            SkyloreConfig.setIslandTypeChanceOverride(type, 0);
        }
        gorges = gorgesNearOrigin(GORGES);
        assertEquals(GORGES, gorges.size(), "not enough gorges near the origin");
    }

    @AfterAll
    static void clearTypeChances() {
        for (int type = IslandType.CAPSIZED; type <= IslandType.LAST; type++) {
            SkyloreConfig.setIslandTypeChanceOverride(type, null);
        }
    }

    @AfterEach
    void clearConfig() {
        SkyloreConfig.clearTestOverride();
    }

    private static List<Gorge> pack() {
        SkyloreConfig.setTestOverride(512, 60, 260, 65, 230);
        List<Gorge> pack = gorgesNearOrigin(GORGES);
        assertEquals(GORGES, pack.size(), "not enough gorges near the origin on pack config");
        return pack;
    }

    private static List<Gorge> gorgesNearOrigin(int wanted) {
        TerrainProbe.useSeed(TerrainProbe.SEED + 1);
        TerrainProbe.layoutOfCell(0, 0);
        com.skylore.islands.worldgen.IslandLayout.layoutContaining(0, 0);
        TerrainProbe.useSeed(TerrainProbe.SEED);
        List<Gorge> out = new ArrayList<>();
        for (int r = 0; r <= 60 && out.size() < wanted; r++) {
            for (int cx = -r; cx <= r && out.size() < wanted; cx++) {
                for (int cz = -r; cz <= r && out.size() < wanted; cz++) {
                    if (Math.max(Math.abs(cx), Math.abs(cz)) != r) {
                        continue;
                    }
                    IslandLayout l = TerrainProbe.layoutOfCell(cx, cz);
                    if (l == null) {
                        continue;
                    }
                    double[] s = IslandFeatures.sites(l);
                    for (int o = 0; o < s.length && out.size() < wanted; o += IslandFeatures.STRIDE) {
                        if ((int) s[o + IslandFeatures.TYPE] == Type.GORGE.ordinal()) {
                            out.add(new Gorge(l, o));
                        }
                    }
                }
            }
        }
        return out;
    }

    /**
     * The spec puts gorges on mega islands too (5 of the 29 eligible megas within 60 cells get one, on either config).
     * Every terrain check but irregularity (a statistic over many gorges), on the nearest mega gorge.
     */
    @Test
    void megaGorgePassesEveryCheck() {
        Gorge mega = null;
        for (int r = 0; r <= 60 && mega == null; r++) {
            for (int cx = -r; cx <= r && mega == null; cx++) {
                for (int cz = -r; cz <= r && mega == null; cz++) {
                    IslandLayout l = Math.max(Math.abs(cx), Math.abs(cz)) == r ? TerrainProbe.layoutOfCell(cx, cz) : null;
                    if (l == null || !l.mega) {
                        continue;
                    }
                    double[] s = IslandFeatures.sites(l);
                    for (int o = 0; o < s.length; o += IslandFeatures.STRIDE) {
                        if ((int) s[o + IslandFeatures.TYPE] == Type.GORGE.ordinal()) {
                            mega = new Gorge(l, o);
                        }
                    }
                }
            }
        }
        assertNotNull(mega, "no mega gorge within 60 cells");
        List<Gorge> one = List.of(mega);
        checkDepth(one);
        checkEnds(one);
        checkWalls(one, "mega");
        checkUnderside(one);
        checkAlone(one);
        checkDesignedValues(one);
    }

    /**
     * Past the end of the stretch a gorge cuts, the path runs on inside its bounds box; the gorge must leave those
     * columns alone (other features may sit there, measuring their clearance to the cut stretch). A synthetic gorge
     * with a level floor at dy 0 whose cut stops halfway: with a top of 200, a centre-line column 3 blocks past the
     * end keeps 200, and one 3 blocks inside it is cut.
     */
    @Test
    void nothingIsShapedPastTheCutsEnd() {
        IslandLayout l = TerrainProbe.findLayout(x -> !com.skylore.islands.worldgen.IslandLayout.isBowlArchetype(x.archetype)
                && x.baseRadius >= 70, 40);
        assertNotNull(l);
        assertSame(l, TerrainProbe.layoutOfCell(l.cellX, l.cellZ), "layout must be the cached instance");
        int x0 = l.centerX - 60;
        int z0 = l.centerZ;
        double[] d = IslandFeatures.gorgeDataFor(new double[] {x0, z0, x0 + 120, z0}, 5.0, 0.0);
        d[IslandFeatures.GD_ACTIVE_TO] = 60.0;
        var w = com.skylore.islands.worldgen.IslandLayout.warpedPoint(x0 + 30, z0, SkyloreConfig.cellSize());
        double[] sites = {Type.GORGE.ordinal(), w.wx, w.wz, 5.0, 0, 5.0, 0, 1};
        try {
            IslandFeatures.publish(l, sites, new double[][] {{w.wx, w.wz}, d});
            var past = com.skylore.islands.worldgen.IslandLayout.warpedPoint(x0 + 63, z0, SkyloreConfig.cellSize());
            assertEquals(200.0, IslandFeatures.surfaceAdjust(l, x0 + 63, z0, past.wx, past.wz, 200.0), 0.0,
                    "shaped 3 blocks past the end of the cut");
            var inside = com.skylore.islands.worldgen.IslandLayout.warpedPoint(x0 + 57, z0, SkyloreConfig.cellSize());
            assertTrue(IslandFeatures.surfaceAdjust(l, x0 + 57, z0, inside.wx, inside.wz, 200.0) < 200.0,
                    "not cut 3 blocks inside the end");
        } finally {
            l.features = null;
            l.featurePaths = null;
            l.featureFootprints = null;
        }
    }

    /** By cell, not identity: a cache eviction can hand back a fresh copy of the same layout. */
    private static boolean onOwnIsland(Gorge g, int x, int z) {
        IslandLayout l = com.skylore.islands.worldgen.IslandLayout.layoutContaining(x, z);
        return l != null && l.cellX == g.layout.cellX && l.cellZ == g.layout.cellZ;
    }

    private static double normDist(IslandLayout l, int x, int z) {
        var w = com.skylore.islands.worldgen.IslandLayout.warpedPoint(x, z, SkyloreConfig.cellSize());
        double dx = w.wx - l.centerX;
        double dz = w.wz - l.centerZ;
        double eff = l.baseRadius * IslandVolume.getShapeMod(l.archetype, Math.atan2(dz, dx),
                ((l.cellHash >> 16) & 0xFF) * 0.025, ((l.cellHash >> 24) & 0xFF) * 0.025);
        return Math.hypot(dx, dz) / eff;
    }

    /** The game's surface y at a column, scanning down from a little over the designed (natural) top. */
    private static int surface(Gorge g, int x, int z, double natural) {
        for (int y = g.layout.altitude + (int) Math.ceil(natural) + 10; y > TerrainProbe.MIN_Y; y--) {
            if (TerrainProbe.solid(x, y, z)) {
                return y;
            }
        }
        return Integer.MIN_VALUE;
    }

    /**
     * True when the gorge lowers the designed surface at this column by more than cut blocks: within its reach (a
     * sinkhole's lip or a pond nearby lowers ground too, outside it).
     */
    private static boolean cut(Gorge g, int x, int z, double[] ns, double cut) {
        return ns != null && ns[1] < ns[0] - cut && g.nearest(x, z)[0] < g.reach();
    }

    // ---- depth ----------------------------------------------------------------------------------------------

    @Test
    void depthInRange() {
        checkDepth(gorges);
    }

    @Test
    void depthInRangeOnPackConfig() {
        checkDepth(pack());
    }

    /** At the gorge's crossing point the game's surface is 12 to 25 under the surface 30 blocks to either side. */
    private static void checkDepth(List<Gorge> list) {
        for (Gorge g : list) {
            double[] d = g.data();
            int mx = g.midX();
            int mz = g.midZ();
            double[] mid = RiverTest.naturalAndShaped(g.layout, mx, mz);
            int floor = surface(g, mx, mz, mid[0]) - g.layout.altitude;
            for (int side = -1; side <= 1; side += 2) {
                int sx = (int) Math.round(mx + side * d[IslandFeatures.GD_MID_NX] * IslandFeatures.GORGE_SIDE);
                int sz = (int) Math.round(mz + side * d[IslandFeatures.GD_MID_NZ] * IslandFeatures.GORGE_SIDE);
                double[] ns = RiverTest.naturalAndShaped(g.layout, sx, sz);
                assertNotNull(ns, "side off the island: " + g.where());
                double depth = ns[1] - floor;
                assertTrue(depth >= IslandFeatures.GORGE_MIN_DEPTH && depth <= IslandFeatures.GORGE_MAX_DEPTH,
                        "surface " + depth + " under the side at " + sx + "," + sz + ": " + g.where());
            }
        }
    }

    // ---- open ends ------------------------------------------------------------------------------------------

    @Test
    void floorReachesRim() {
        checkEnds(gorges);
    }

    @Test
    void floorReachesRimOnPackConfig() {
        checkEnds(pack());
    }

    /**
     * No closed pit: walking the centre line out from the crossing point toward each end, the last column the gorge
     * cuts (its exit) is followed, still on the island, by columns where the floor stands at or over the natural
     * ground, and the game's surface along the floor never climbs more than 2 blocks per block, from the crossing
     * point to 4 blocks past the exit: no wall closes either end.
     */
    private static void checkEnds(List<Gorge> list) {
        for (Gorge g : list) {
            double[] d = g.data();
            double midS = d[IslandFeatures.GD_MID_S];
            for (int dir = -1; dir <= 1; dir += 2) {
                double exit = Double.NaN;
                double daylight = Double.NaN;
                for (double s = midS; s >= 0 && s <= d[IslandFeatures.GD_LENGTH]; s += dir) {
                    double[] p = g.at(s);
                    int x = (int) Math.round(p[0]);
                    int z = (int) Math.round(p[1]);
                    double[] ns = RiverTest.naturalAndShaped(g.layout, x, z);
                    if (ns == null || !onOwnIsland(g, x, z)) {
                        break;
                    }
                    if (cut(g, x, z, ns, 0.5)) {
                        exit = s;
                        daylight = Double.NaN;
                    } else if (Double.isNaN(daylight)) {
                        daylight = s;
                    }
                }
                assertFalse(Double.isNaN(exit), "the crossing point is not cut: " + g.where());
                assertFalse(Double.isNaN(daylight), "the gorge runs off the island toward " + dir + " without coming out: " + g.where());
                // The floor at the exit stands over the ground of the next columns out.
                for (int k = 1; k <= 3; k++) {
                    double[] p = g.at(exit + dir * k);
                    double[] ns = RiverTest.naturalAndShaped(g.layout, (int) Math.round(p[0]), (int) Math.round(p[1]));
                    if (ns == null) {
                        break;
                    }
                    assertTrue(ns[0] <= g.floorLine(exit) + IslandFeatures.GORGE_FLOOR_JITTER + 1.0,
                            "ground " + ns[0] + " past the exit over the floor " + g.floorLine(exit) + ": " + g.where());
                }
                int prev = Integer.MIN_VALUE;
                for (double s = midS; dir < 0 ? s >= exit - 4 : s <= exit + 4; s += dir) {
                    double[] p = g.at(s);
                    int x = (int) Math.round(p[0]);
                    int z = (int) Math.round(p[1]);
                    double[] ns = RiverTest.naturalAndShaped(g.layout, x, z);
                    if (ns == null) {
                        break;
                    }
                    int y = surface(g, x, z, ns[0]);
                    assertTrue(prev == Integer.MIN_VALUE || y - prev <= 2,
                            "the floor climbs " + (y - prev) + " at " + x + "," + z + " toward " + dir + ": " + g.where());
                    prev = y;
                }
            }
        }
    }

    // ---- walls ----------------------------------------------------------------------------------------------

    @Test
    void noWallsTallerThanSix() {
        checkWalls(gorges, "default");
    }

    @Test
    void noWallsTallerThanSixOnPackConfig() {
        checkWalls(pack(), "pack");
    }

    /**
     * On the game's terrain, neighbouring columns the gorge cut (and their neighbours) differ by at most 6, away from
     * the rim (normDist 0.9, where natural rim walls already drop more). The drops are printed as a histogram, to show
     * how much of the stepped wall the 4-block interpolation keeps.
     */
    private static void checkWalls(List<Gorge> list, String config) {
        int pairs = 0;
        int worst = 0;
        int[] hist = new int[8];
        String where = "";
        for (Gorge g : list) {
            double[] d = g.data();
            for (int x = (int) d[IslandFeatures.GD_MIN_X]; x <= d[IslandFeatures.GD_MAX_X]; x++) {
                for (int z = (int) d[IslandFeatures.GD_MIN_Z]; z <= d[IslandFeatures.GD_MAX_Z]; z++) {
                    double[] ns = RiverTest.naturalAndShaped(g.layout, x, z);
                    if (!cut(g, x, z, ns, 1.0) || !onOwnIsland(g, x, z) || normDist(g.layout, x, z) >= 0.9) {
                        continue;
                    }
                    int y = surface(g, x, z, ns[0]);
                    for (int[] side : new int[][] {{1, 0}, {0, 1}, {-1, 0}, {0, -1}}) {
                        int nx = x + side[0];
                        int nz = z + side[1];
                        double[] nn = RiverTest.naturalAndShaped(g.layout, nx, nz);
                        if (nn == null || !onOwnIsland(g, nx, nz) || normDist(g.layout, nx, nz) >= 0.9) {
                            continue;
                        }
                        int drop = Math.abs(surface(g, nx, nz, nn[0]) - y);
                        pairs++;
                        hist[Math.min(7, drop)]++;
                        if (drop > worst) {
                            worst = drop;
                            where = x + "," + z + " toward " + side[0] + "," + side[1] + ", " + g.where();
                        }
                    }
                }
            }
        }
        System.out.println("gorge neighbour drops on " + config + " config (0,1,..,7+): " + java.util.Arrays.toString(hist)
                + " over " + pairs + " pairs; worst " + worst + " at " + where);
        assertTrue(pairs > list.size() * 1000, "too few gorge columns: " + pairs);
        assertTrue(worst <= 6, "a " + worst + "-block wall at " + where);
    }

    /**
     * The designed surface: inside the half-width the floor line plus the column's floor jitter, past
     * it the floor plus TerrainSteps.apply((d - half) * 2.5, 4, 0.9) at the column's jittered distance, never over the
     * natural ground, and nothing at all from the gorge's reach out or off the stretch it cuts.
     */
    @Test
    void wallsFollowTheDesign() {
        int walls = 0;
        int floors = 0;
        for (Gorge g : gorges) {
            double[] d = g.data();
            double half = g.half();
            for (int x = (int) d[IslandFeatures.GD_MIN_X]; x <= d[IslandFeatures.GD_MAX_X]; x += 2) {
                for (int z = (int) d[IslandFeatures.GD_MIN_Z]; z <= d[IslandFeatures.GD_MAX_Z]; z += 2) {
                    double[] ns = RiverTest.naturalAndShaped(g.layout, x, z);
                    if (ns == null || !onOwnIsland(g, x, z)) {
                        continue;
                    }
                    double[] near = g.nearest(x, z);
                    if (near[0] >= g.reach() || near[1] < d[IslandFeatures.GD_ACTIVE_FROM] || near[1] > d[IslandFeatures.GD_ACTIVE_TO]) {
                        if (!otherShaping(g, x, z)) {
                            assertEquals(ns[0], ns[1], 1e-9, "shaped past the reach at " + x + "," + z + ": " + g.where());
                        }
                        continue;
                    }
                    double floor = g.floorLine(near[1]) + IslandFeatures.GORGE_FLOOR_JITTER
                            * Math.max(-1, Math.min(1, IslandSurface.topSurfaceNoise(x, z) / 6.5));
                    double dist = near[0] + IslandFeatures.GORGE_WALL_JITTER
                            * Math.max(-1, Math.min(1, IslandVolume.surfaceNoise2D(x, z) / 20.0));
                    // The half-width and the step grid's phase wander along the path.
                    double ws = IslandFeatures.gorgeWanderS(d, x, z, near[0]);
                    double h = IslandFeatures.gorgeHalfAt(d[IslandFeatures.GD_HEADER], d[IslandFeatures.GD_HEADER + 1], half, ws);
                    double ph = IslandFeatures.gorgePhaseAt(d[IslandFeatures.GD_HEADER], d[IslandFeatures.GD_HEADER + 1], ws);
                    double wall = dist <= h ? 0.0 : TerrainSteps.apply((dist - h) * 2.5 + ph, 4.0, 0.9) - TerrainSteps.apply(ph, 4.0, 0.9);
                    assertEquals(Math.min(ns[0], floor + wall), ns[1], 1e-9, "at " + x + "," + z + ": " + g.where());
                    if (ns[1] < ns[0]) {
                        if (dist <= h) {
                            floors++;
                        } else {
                            walls++;
                        }
                    }
                }
            }
        }
        assertTrue(walls > 2000 && floors > 2000, "walls " + walls + " floors " + floors);
    }

    /**
     * From above, the wall's foot is not a line ruled parallel to the path: along the stretch the floor cuts,
     * the floor's half-width as the shaped surface shows it (where the wall first stands a block over the column's own
     * floor, on each side) varies with a standard deviation of at least 0.8 blocks, averaged over the gorges, and the
     * designed half-width wanders by about +-2 blocks and the step phase by about a step.
     */
    @Test
    void wallsWanderAlongThePath() {
        double sumStd = 0.0;
        int measured = 0;
        double halfSpan = 0.0;
        double phaseSpan = 0.0;
        for (Gorge g : gorges) {
            double[] d = g.data();
            double x0 = d[IslandFeatures.GD_HEADER];
            double z0 = d[IslandFeatures.GD_HEADER + 1];
            double hMin = Double.MAX_VALUE;
            double hMax = -Double.MAX_VALUE;
            double pMin = Double.MAX_VALUE;
            double pMax = -Double.MAX_VALUE;
            List<Double> widths = new ArrayList<>();
            for (double s = d[IslandFeatures.GD_ACTIVE_FROM]; s <= d[IslandFeatures.GD_ACTIVE_TO]; s += 2.0) {
                double h = IslandFeatures.gorgeHalfAt(x0, z0, g.half(), s);
                double ph = IslandFeatures.gorgePhaseAt(x0, z0, s);
                hMin = Math.min(hMin, h);
                hMax = Math.max(hMax, h);
                pMin = Math.min(pMin, ph);
                pMax = Math.max(pMax, ph);
                double[] pt = g.at(s);
                for (int side = -1; side <= 1; side += 2) {
                    double foot = Double.NaN;
                    for (double o = 0.0; o <= g.half() + 8.0; o += 0.5) {
                        int x = (int) Math.round(pt[0] - pt[3] * o * side);
                        int z = (int) Math.round(pt[1] + pt[2] * o * side);
                        double[] ns = RiverTest.naturalAndShaped(g.layout, x, z);
                        if (ns == null || !onOwnIsland(g, x, z) || otherShaping(g, x, z)) {
                            break;
                        }
                        double floor = g.floorLine(s) + IslandFeatures.GORGE_FLOOR_JITTER
                                * Math.max(-1, Math.min(1, IslandSurface.topSurfaceNoise(x, z) / 6.5));
                        if (ns[1] >= ns[0]) {
                            break; // uncut: the floor doesn't reach here
                        }
                        if (ns[1] > floor + 1.0) {
                            foot = o;
                            break;
                        }
                    }
                    if (!Double.isNaN(foot)) {
                        widths.add(foot);
                    }
                }
            }
            halfSpan = Math.max(halfSpan, hMax - hMin);
            phaseSpan = Math.max(phaseSpan, pMax - pMin);
            if (widths.size() < 20) {
                continue;
            }
            double mean = widths.stream().mapToDouble(Double::doubleValue).average().orElse(0.0);
            double var = widths.stream().mapToDouble(w -> (w - mean) * (w - mean)).sum() / widths.size();
            sumStd += Math.sqrt(var);
            measured++;
        }
        double meanStd = sumStd / measured;
        System.out.println("gorge floor half-width std (mean over " + measured + " gorges): " + meanStd
                + "; widest designed half-width span " + halfSpan + ", phase span " + phaseSpan);
        assertTrue(measured >= 6, "too few gorges measured: " + measured);
        assertTrue(meanStd >= 0.8, "the wall foot runs too parallel to the path: std " + meanStd);
        assertTrue(halfSpan >= 3.0 && halfSpan <= 2.0 * IslandFeatures.GORGE_HALF_WANDER + 1e-9, "half-width span " + halfSpan);
        assertTrue(phaseSpan >= 4.0 && phaseSpan <= 2.0 * IslandFeatures.GORGE_PHASE_WANDER + 1e-9, "phase span " + phaseSpan);
    }

    /**
     * No seam at the bends: the wander is read at an arclength blended across segments, so between
     * 4-neighbour columns in a gorge's reach the half-width changes by at most 1 block and the step phase by at most 2.
     * Read at the nearest point's arclength instead, both jump across the bisector inside every bend. And the designed
     * surface changes by at most 5 between neighbours (measured 4.6; 5.6 with the nearest point's arclength).
     */
    @Test
    void wallsHaveNoSeamAtBends() {
        double worstHalf = 0.0;
        double worstPhase = 0.0;
        double worstTop = 0.0;
        int pairs = 0;
        for (Gorge g : gorges) {
            double[] d = g.data();
            double x0 = d[IslandFeatures.GD_HEADER];
            double z0 = d[IslandFeatures.GD_HEADER + 1];
            for (int x = (int) d[IslandFeatures.GD_MIN_X]; x <= d[IslandFeatures.GD_MAX_X]; x++) {
                for (int z = (int) d[IslandFeatures.GD_MIN_Z]; z <= d[IslandFeatures.GD_MAX_Z]; z++) {
                    double[] near = g.nearest(x, z);
                    if (near[0] >= g.reach()) {
                        continue;
                    }
                    double s = IslandFeatures.gorgeWanderS(d, x, z, near[0]);
                    double[] ns = RiverTest.naturalAndShaped(g.layout, x, z);
                    for (int[] side : new int[][] {{1, 0}, {0, 1}}) {
                        int nx = x + side[0];
                        int nz = z + side[1];
                        double[] nn = g.nearest(nx, nz);
                        if (nn[0] >= g.reach()) {
                            continue;
                        }
                        double t = IslandFeatures.gorgeWanderS(d, nx, nz, nn[0]);
                        worstHalf = Math.max(worstHalf, Math.abs(IslandFeatures.gorgeHalfAt(x0, z0, g.half(), s) - IslandFeatures.gorgeHalfAt(x0, z0, g.half(), t)));
                        worstPhase = Math.max(worstPhase, Math.abs(IslandFeatures.gorgePhaseAt(x0, z0, s) - IslandFeatures.gorgePhaseAt(x0, z0, t)));
                        double[] other = RiverTest.naturalAndShaped(g.layout, nx, nz);
                        if (ns != null && other != null && onOwnIsland(g, x, z) && onOwnIsland(g, nx, nz)
                                && !otherShaping(g, x, z) && !otherShaping(g, nx, nz) && (ns[1] < ns[0] || other[1] < other[0])) {
                            worstTop = Math.max(worstTop, Math.abs(ns[1] - other[1]));
                        }
                        pairs++;
                    }
                }
            }
        }
        System.out.println("gorge neighbour changes over " + pairs + " pairs: half " + worstHalf + ", phase " + worstPhase + ", top " + worstTop);
        assertTrue(pairs > 10000, "too few pairs: " + pairs);
        assertTrue(worstHalf <= 1.0, "half-width seam of " + worstHalf);
        assertTrue(worstPhase <= 2.0, "phase seam of " + worstPhase);
        assertTrue(worstTop <= 5.0, "designed surface jumps " + worstTop);
    }

    /**
     * Inside a gorge's bounds but outside its cut (past the ends of the stretch it cuts, or past its reach), other
     * features keep their own shape: on every column of each pond's, sinkhole's, river's or spring's reach that lies in a gorge's
     * bounds, surfaceAdjust gives the same with the gorge's site removed. Over islands within 40 cells, both configs.
     */
    @Test
    void otherFeaturesInsideGorgeBoundsKeepTheirShape() {
        int compared = checkOthersKeepShape();
        SkyloreConfig.setTestOverride(512, 60, 260, 65, 230);
        compared += checkOthersKeepShape();
        assertTrue(compared > 0, "no other feature's columns inside a gorge's bounds: nothing was compared");
    }

    private static int checkOthersKeepShape() {
        TerrainProbe.useSeed(TerrainProbe.SEED + 1);
        TerrainProbe.layoutOfCell(0, 0);
        com.skylore.islands.worldgen.IslandLayout.layoutContaining(0, 0);
        TerrainProbe.useSeed(TerrainProbe.SEED);
        int compared = 0;
        for (int cx = -40; cx <= 40; cx++) {
            for (int cz = -40; cz <= 40; cz++) {
                IslandLayout l = TerrainProbe.layoutOfCell(cx, cz);
                if (l == null || !IslandFeatures.hasSite(l, Type.GORGE)) {
                    continue;
                }
                double[] s = IslandFeatures.sites(l);
                double[][] paths = IslandFeatures.paths(l);
                List<int[]> cols = new ArrayList<>();
                for (int g = 0; g < s.length; g += IslandFeatures.STRIDE) {
                    if ((int) s[g + IslandFeatures.TYPE] != Type.GORGE.ordinal()) {
                        continue;
                    }
                    double[] d = IslandFeatures.gorgeData(s, g, paths);
                    for (int o = 0; o < s.length; o += IslandFeatures.STRIDE) {
                        int type = (int) s[o + IslandFeatures.TYPE];
                        double cxB;
                        double czB;
                        double r;
                        if (type == Type.POND.ordinal() || type == Type.SINKHOLE.ordinal()) {
                            cxB = s[o + IslandFeatures.HEADING];
                            czB = s[o + IslandFeatures.EXTRA_B];
                            r = type == Type.POND.ordinal() ? IslandFeatures.pondReach(s[o + IslandFeatures.EXTRA_A])
                                    : IslandFeatures.sinkholeReach(s[o + IslandFeatures.EXTRA_A]);
                        } else if (type == Type.SPRING.ordinal()) {
                            double[] sd = IslandFeatures.springData(s, o, paths);
                            cxB = (sd[IslandFeatures.SD_MIN_X] + sd[IslandFeatures.SD_MAX_X]) / 2;
                            czB = (sd[IslandFeatures.SD_MIN_Z] + sd[IslandFeatures.SD_MAX_Z]) / 2;
                            r = Math.max(sd[IslandFeatures.SD_MAX_X] - sd[IslandFeatures.SD_MIN_X], sd[IslandFeatures.SD_MAX_Z] - sd[IslandFeatures.SD_MIN_Z]) / 2;
                        } else if (type == Type.RIVER.ordinal()) {
                            double[] rd = IslandFeatures.riverData(s, o, paths);
                            cxB = (rd[IslandFeatures.RD_MIN_X] + rd[IslandFeatures.RD_MAX_X]) / 2;
                            czB = (rd[IslandFeatures.RD_MIN_Z] + rd[IslandFeatures.RD_MAX_Z]) / 2;
                            r = Math.max(rd[IslandFeatures.RD_MAX_X] - rd[IslandFeatures.RD_MIN_X], rd[IslandFeatures.RD_MAX_Z] - rd[IslandFeatures.RD_MIN_Z]) / 2;
                        } else {
                            continue;
                        }
                        for (int x = (int) Math.max(d[IslandFeatures.GD_MIN_X], cxB - r); x <= Math.min(d[IslandFeatures.GD_MAX_X], cxB + r); x++) {
                            for (int z = (int) Math.max(d[IslandFeatures.GD_MIN_Z], czB - r); z <= Math.min(d[IslandFeatures.GD_MAX_Z], czB + r); z++) {
                                boolean in = type == Type.RIVER.ordinal() ? inRiverReach(IslandFeatures.riverData(s, o, paths), x, z)
                                        : type == Type.SPRING.ordinal() ? inSpringReach(IslandFeatures.springData(s, o, paths), x, z)
                                        : Math.hypot(x - cxB, z - czB) < r;
                                if (!in) {
                                    continue;
                                }
                                cols.add(new int[] {x, z});
                            }
                        }
                    }
                }
                if (cols.isEmpty()) {
                    continue;
                }
                List<Double> actual = new ArrayList<>();
                for (int[] c : cols) {
                    var w = com.skylore.islands.worldgen.IslandLayout.warpedPoint(c[0], c[1], SkyloreConfig.cellSize());
                    actual.add(IslandFeatures.surfaceAdjust(l, c[0], c[1], w.wx, w.wz, 20.0));
                }
                // The same sites (and paths, so river data indices hold) without the gorge.
                double[] without = new double[s.length];
                int n = 0;
                for (int o = 0; o < s.length; o += IslandFeatures.STRIDE) {
                    if ((int) s[o + IslandFeatures.TYPE] != Type.GORGE.ordinal()) {
                        System.arraycopy(s, o, without, n, IslandFeatures.STRIDE);
                        n += IslandFeatures.STRIDE;
                    }
                }
                try {
                    IslandFeatures.publish(l, java.util.Arrays.copyOf(without, n), paths);
                    for (int i = 0; i < cols.size(); i++) {
                        int[] c = cols.get(i);
                        var w = com.skylore.islands.worldgen.IslandLayout.warpedPoint(c[0], c[1], SkyloreConfig.cellSize());
                        double expected = IslandFeatures.surfaceAdjust(l, c[0], c[1], w.wx, w.wz, 20.0);
                        assertEquals(expected, actual.get(i), 0.0, "shape lost at " + c[0] + "," + c[1] + " on cell " + l.cellX + "," + l.cellZ);
                        if (expected != 20.0) {
                            compared++;
                        }
                    }
                } finally {
                    l.features = null;
                    l.featurePaths = null;
                    l.featureFootprints = null;
                }
            }
        }
        System.out.println("columns of other features inside gorge bounds compared on " + (SkyloreConfig.cellSize() == 512 ? "pack" : "default")
                + " config: " + compared);
        return compared;
    }

    private static boolean inRiverReach(double[] r, int x, int z) {
        return IslandFeatures.riverNearest(r, x, z)[0] < IslandFeatures.riverReach(r)
                || Math.hypot(x - r[IslandFeatures.RD_POOL_X], z - r[IslandFeatures.RD_POOL_Z]) < IslandFeatures.riverPoolReach(r);
    }

    private static boolean inSpringReach(double[] d, int x, int z) {
        for (int i = 0; i < (int) d[IslandFeatures.SD_POOLS]; i++) {
            int q = IslandFeatures.SD_HEADER + i * IslandFeatures.SD_STRIDE;
            if (Math.hypot(x - d[q + IslandFeatures.SP_X], z - d[q + IslandFeatures.SP_Z]) < IslandFeatures.springPoolReach(d[q + IslandFeatures.SP_R])) {
                return true;
            }
        }
        return false;
    }

    /** True when a pond, sinkhole, river or spring on the gorge's island shapes column (x, z). */
    private static boolean otherShaping(Gorge g, int x, int z) {
        double[] s = g.sites();
        for (int o = 0; o < s.length; o += IslandFeatures.STRIDE) {
            int type = (int) s[o + IslandFeatures.TYPE];
            double dc = Math.hypot(x - s[o + IslandFeatures.HEADING], z - s[o + IslandFeatures.EXTRA_B]);
            if (type == Type.POND.ordinal() && dc < IslandFeatures.pondReach(s[o + IslandFeatures.EXTRA_A])
                    || type == Type.SINKHOLE.ordinal() && dc < IslandFeatures.sinkholeReach(s[o + IslandFeatures.EXTRA_A])) {
                return true;
            }
            if (type == Type.SPRING.ordinal() && inSpringReach(IslandFeatures.springData(s, o, IslandFeatures.paths(g.layout)), x, z)) {
                return true;
            }
            if (type == Type.RIVER.ordinal()) {
                double[] r = IslandFeatures.riverData(s, o, IslandFeatures.paths(g.layout));
                if (IslandFeatures.riverNearest(r, x, z)[0] < IslandFeatures.riverReach(r)
                        || Math.hypot(x - r[IslandFeatures.RD_POOL_X], z - r[IslandFeatures.RD_POOL_Z]) < IslandFeatures.riverPoolReach(r)) {
                    return true;
                }
            }
        }
        return false;
    }

    @Test
    void floorAndWallsAreIrregular() {
        checkIrregular(gorges, "default");
    }

    @Test
    void floorAndWallsAreIrregularOnPackConfig() {
        checkIrregular(pack(), "pack");
    }

    /**
     * Not a machined trench, on the game's terrain. The floor: along the centre line, the surface strays from the
     * floor line by more than integer rounding of a smooth ramp would (standard deviation 0.29). The walls: every 4
     * blocks along the cut, each wall's distance from the path (where the surface first stands 8 over the floor line)
     * moves along the gorge by more than a block (standard deviation about its gorge's mean).
     */
    private static void checkIrregular(List<Gorge> list, String config) {
        double floorSq = 0;
        int floorN = 0;
        double wallSq = 0;
        int wallN = 0;
        for (Gorge g : list) {
            double[] d = g.data();
            List<Double> walls = new ArrayList<>();
            for (double s = d[IslandFeatures.GD_ACTIVE_FROM]; s <= d[IslandFeatures.GD_ACTIVE_TO]; s += 2) {
                double[] p = g.at(s);
                int x = (int) Math.round(p[0]);
                int z = (int) Math.round(p[1]);
                double[] ns = RiverTest.naturalAndShaped(g.layout, x, z);
                if (!cut(g, x, z, ns, 4.0) || normDist(g.layout, x, z) >= 0.85) {
                    continue;
                }
                double r = surface(g, x, z, ns[0]) - g.layout.altitude - g.floorLine(s);
                floorSq += r * r;
                floorN++;
                if (Math.round(s) % 4 != 0) {
                    continue;
                }
                for (int side = -1; side <= 1; side += 2) {
                    for (double o = 0; o <= g.reach(); o += 0.5) {
                        int wx = (int) Math.round(p[0] - p[3] * o * side);
                        int wz = (int) Math.round(p[1] + p[2] * o * side);
                        double[] wn = RiverTest.naturalAndShaped(g.layout, wx, wz);
                        if (wn == null || wn[0] < g.floorLine(s) + 10) {
                            break;
                        }
                        if (surface(g, wx, wz, wn[0]) - g.layout.altitude >= g.floorLine(s) + 8) {
                            walls.add(o);
                            break;
                        }
                    }
                }
            }
            double mean = walls.stream().mapToDouble(Double::doubleValue).average().orElse(0);
            for (double w : walls) {
                wallSq += (w - mean) * (w - mean);
                wallN++;
            }
        }
        double floorSd = Math.sqrt(floorSq / floorN);
        double wallSd = Math.sqrt(wallSq / wallN);
        System.out.println("gorge irregularity on " + config + " config: floor sd " + String.format("%.2f", floorSd)
                + " over " + floorN + " columns, wall sd " + String.format("%.2f", wallSd) + " over " + wallN + " walls");
        assertTrue(floorN > 200 && wallN > 200, "floor " + floorN + " walls " + wallN);
        // Thresholds sit about halfway between the gorges with no jitter (floor 0.63 default / 0.62 pack, walls 0.48 /
        // 0.44: interpolation rounding and body noise alone) and with it (floor 0.80 / 0.81, walls 0.86 / 0.84).
        assertTrue(floorSd >= 0.71, "floor sd " + floorSd + ": the floor reads machined");
        assertTrue(wallSd >= 0.66, "wall sd " + wallSd + ": the walls read machined");
    }

    // ---- underside ------------------------------------------------------------------------------------------

    @Test
    void floorAboveUnderside() {
        checkUnderside(gorges);
    }

    @Test
    void floorAboveUndersideOnPackConfig() {
        checkUnderside(pack());
    }

    /**
     * At every second column the gorge cuts, the game's stone runs unbroken from the surface down at least
     * {@link IslandFeatures#GORGE_UNDERSIDE} blocks, so no cut comes near the underside.
     */
    private static void checkUnderside(List<Gorge> list) {
        int columns = 0;
        for (Gorge g : list) {
            double[] d = g.data();
            for (int x = (int) d[IslandFeatures.GD_MIN_X]; x <= d[IslandFeatures.GD_MAX_X]; x += 2) {
                for (int z = (int) d[IslandFeatures.GD_MIN_Z]; z <= d[IslandFeatures.GD_MAX_Z]; z += 2) {
                    double[] ns = RiverTest.naturalAndShaped(g.layout, x, z);
                    if (!cut(g, x, z, ns, 0.5) || !onOwnIsland(g, x, z)) {
                        continue;
                    }
                    int y = surface(g, x, z, ns[0]);
                    for (int k = 1; k <= IslandFeatures.GORGE_UNDERSIDE; k++) {
                        assertTrue(TerrainProbe.solid(x, y - k, z), "air " + k + " under the surface " + y + " at "
                                + x + "," + z + ": " + g.where());
                    }
                    columns++;
                }
            }
        }
        assertTrue(columns > list.size() * 300, "too few gorge columns: " + columns);
    }

    // ---- dry and alone --------------------------------------------------------------------------------------

    /**
     * No water anywhere in a gorge's reach; no other island's ground in it; and every later feature keeps its whole
     * shaping clear of the gorge's reach in blocks (rivers also at least {@link IslandFeatures#GORGE_RIVER_GAP}).
     */
    @Test
    void gorgesAreDryAndAlone() {
        checkAlone(gorges);
    }

    @Test
    void gorgesAreDryAndAloneOnPackConfig() {
        checkAlone(pack());
    }

    private static void checkAlone(List<Gorge> list) {
        {
            for (Gorge g : list) {
                double[] d = g.data();
                for (int x = (int) d[IslandFeatures.GD_MIN_X]; x <= d[IslandFeatures.GD_MAX_X]; x += 2) {
                    for (int z = (int) d[IslandFeatures.GD_MIN_Z]; z <= d[IslandFeatures.GD_MAX_Z]; z += 2) {
                        if (IslandFeatures.gorgeActiveDistance(d, x, z) >= g.reach()) {
                            continue;
                        }
                        assertNull(IslandWater.waterColumnAt(x, z), "water at " + x + "," + z + " in " + g.where());
                        double[] ns = RiverTest.naturalAndShaped(g.layout, x, z);
                        if (cut(g, x, z, ns, 0.5)) {
                            assertTrue(onOwnIsland(g, x, z), "another island's ground in the cut at " + x + "," + z + ": " + g.where());
                        }
                    }
                }
                double[] s = g.sites();
                for (int o = 0; o < s.length; o += IslandFeatures.STRIDE) {
                    int type = (int) s[o + IslandFeatures.TYPE];
                    if (type == Type.POND.ordinal()) {
                        assertTrue(IslandFeatures.gorgeActiveDistance(d, s[o + IslandFeatures.HEADING], s[o + IslandFeatures.EXTRA_B])
                                >= g.reach() + IslandFeatures.pondReach(s[o + IslandFeatures.EXTRA_A]), "pond meets " + g.where());
                    } else if (type == Type.SINKHOLE.ordinal()) {
                        assertTrue(IslandFeatures.gorgeActiveDistance(d, s[o + IslandFeatures.HEADING], s[o + IslandFeatures.EXTRA_B])
                                >= g.reach() + IslandFeatures.sinkholeReach(s[o + IslandFeatures.EXTRA_A]), "sinkhole meets " + g.where());
                    } else if (type == Type.RIVER.ordinal()) {
                        double[] r = IslandFeatures.riverData(s, o, IslandFeatures.paths(g.layout));
                        double length = r[IslandFeatures.RD_LENGTH];
                        for (double t = 0; t <= length; t += 1) {
                            double[] p = riverPoint(r, t);
                            assertTrue(IslandFeatures.gorgeActiveDistance(d, p[0], p[1])
                                    >= Math.max(IslandFeatures.GORGE_RIVER_GAP, g.reach() + IslandFeatures.riverReach(r)), "river meets " + g.where());
                        }
                        assertTrue(IslandFeatures.gorgeActiveDistance(d, r[IslandFeatures.RD_POOL_X], r[IslandFeatures.RD_POOL_Z])
                                >= g.reach() + IslandFeatures.riverPoolReach(r), "river pool meets " + g.where());
                    }
                }
            }
        }
    }

    private static double[] riverPoint(double[] r, double t) {
        int n = (int) r[IslandFeatures.RD_VERTS];
        for (int i = 0; i + 1 < n; i++) {
            int v = IslandFeatures.RD_HEADER + 3 * i;
            if (t <= r[v + 5] || i + 2 == n) {
                double f = (t - r[v + 2]) / (r[v + 5] - r[v + 2]);
                return new double[] {r[v] + (r[v + 3] - r[v]) * f, r[v + 1] + (r[v + 4] - r[v + 1]) * f};
            }
        }
        throw new AssertionError();
    }

    /**
     * A crash crater centred just past the gorge's reach would cut into its wall, so crash sites treat the whole
     * reach as blocked: checked at the first column past the reach on both sides of every 8 blocks of the cut.
     */
    @Test
    void crashCraterKeepsClearOfGorges() {
        double crater = SkyloreConfig.crashCraterRadius() + CrashSiteBuilder.FEATURE_MARGIN;
        int checked = 0;
        for (Gorge g : gorges) {
            assertTrue(IslandFeatures.isFeatureColumn(g.midX(), g.midZ()), "crossing point is not a feature column: " + g.where());
            double[] d = g.data();
            for (double s = d[IslandFeatures.GD_ACTIVE_FROM]; s <= d[IslandFeatures.GD_ACTIVE_TO]; s += 8) {
                double[] p = g.at(s);
                int cx = (int) Math.round(p[0]);
                int cz = (int) Math.round(p[1]);
                if (!cut(g, cx, cz, RiverTest.naturalAndShaped(g.layout, cx, cz), 0.5)) {
                    continue;
                }
                for (int side = -1; side <= 1; side += 2) {
                    int x = (int) Math.round(p[0] - p[3] * side * (g.reach() + 0.5));
                    int z = (int) Math.round(p[1] + p[2] * side * (g.reach() + 0.5));
                    if (!onOwnIsland(g, x, z)) {
                        continue;
                    }
                    assertTrue(IslandFeatures.featureNear(x, z, crater), "crater at " + x + "," + z + " would cut " + g.where());
                    checked++;
                }
            }
        }
        assertTrue(checked > GORGES * 10, "too few wall columns checked: " + checked);
    }

    /**
     * Designed values: 3 to 5 points, half-width 4 to 7, depth 12 to 25, both ends past normDist 1.0 and the
     * path through normDist 0.35 or less; the floor a straight line falling gently toward one end. The site's warped
     * position is its crossing point's.
     */
    @Test
    void sitesUseDesignedValues() {
        checkDesignedValues(gorges);
    }

    @Test
    void sitesUseDesignedValuesOnPackConfig() {
        checkDesignedValues(pack());
    }

    private static void checkDesignedValues(List<Gorge> list) {
        {
            for (Gorge g : list) {
                double[] d = g.data();
                int n = (int) d[IslandFeatures.GD_VERTS];
                assertTrue(n >= 3 && n <= 5, "points " + n + ": " + g.where());
                assertTrue(g.half() >= 4 && g.half() <= 7, g.where());
                assertTrue(d[IslandFeatures.GD_DEPTH] >= 12 && d[IslandFeatures.GD_DEPTH] <= 25, g.where());
                double slope = Math.abs(d[IslandFeatures.GD_SLOPE]);
                assertTrue(slope >= IslandFeatures.GORGE_MIN_GRADE && slope <= IslandFeatures.GORGE_MAX_GRADE, g.where());
                int last = IslandFeatures.GD_HEADER + 3 * (n - 1);
                assertTrue(normDist(g.layout, (int) d[IslandFeatures.GD_HEADER], (int) d[IslandFeatures.GD_HEADER + 1]) > 1.0, "start inside the rim: " + g.where());
                assertTrue(normDist(g.layout, (int) d[last], (int) d[last + 1]) > 1.0, "end inside the rim: " + g.where());
                double least = Double.MAX_VALUE;
                for (double s = 0; s <= d[IslandFeatures.GD_LENGTH]; s += 1) {
                    double[] p = g.at(s);
                    least = Math.min(least, normDist(g.layout, (int) Math.round(p[0]), (int) Math.round(p[1])));
                }
                assertTrue(least <= IslandFeatures.GORGE_MID_NORM, "closest to the centre " + least + ": " + g.where());
                var w = com.skylore.islands.worldgen.IslandLayout.warpedPoint(g.midX(), g.midZ(), SkyloreConfig.cellSize());
                assertEquals(w.wx, g.sites()[g.offset + IslandFeatures.X], 1e-9, g.where());
                assertEquals(w.wz, g.sites()[g.offset + IslandFeatures.Z], 1e-9, g.where());
            }
        }
    }
}
