package com.skylore.islands.worldgen;

import com.skylore.islands.config.SkyloreConfig;
import com.skylore.islands.worldgen.IslandFeatures.Reject;
import com.skylore.islands.worldgen.IslandFeatures.Type;
import com.skylore.islands.worldgen.density.CellularIslandDensityFunction.IslandLayout;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.SplittableRandom;

import static org.junit.jupiter.api.Assertions.*;

/**
 * The site lists are empty until Tasks 5 to 11 fill them, so the rule tests run twice: once over the real
 * sites of many layouts, and once over synthetic candidates pushed through the same placer the generators
 * use. The synthetic results are checked against geometry written out here, not against the placer's own code.
 */
class IslandFeaturesTest {

    private static final int RULE_LAYOUTS = 400;
    private static final int RATE_LAYOUTS = 3000;

    @BeforeEach
    void seed() {
        resetCaches();
    }

    /**
     * Layout caches are thread-local and shared with other test classes. A seed flip that only touched some of
     * them leaves stale but equal layout instances in the others, so query every cache under another seed first.
     */
    private static void resetCaches() {
        TerrainProbe.useSeed(TerrainProbe.SEED + 1);
        TerrainProbe.layoutOfCell(0, 0);
        com.skylore.islands.worldgen.IslandLayout.layoutContaining(0, 0);
        TerrainProbe.useSeed(TerrainProbe.SEED);
    }

    // ---- real sites -------------------------------------------------------------------------------------

    @Test
    void deterministic() {
        List<IslandLayout> layouts = layouts(60);
        List<double[]> first = new ArrayList<>();
        for (IslandLayout l : layouts) {
            double[] a = IslandFeatures.sites(l);
            double[] b = IslandFeatures.sites(l);
            assertSame(a, b, "sites are built once per layout");
            assertNotNull(l.features, "sites are stored on the layout");
            assertEquals(0, a.length % IslandFeatures.STRIDE);
            first.add(a.clone());
        }
        // A different seed clears the layout caches, so coming back builds fresh layouts and fresh sites.
        resetCaches();
        for (int i = 0; i < layouts.size(); i++) {
            IslandLayout old = layouts.get(i);
            IslandLayout fresh = TerrainProbe.layoutOfCell(old.cellX, old.cellZ);
            assertNotSame(old, fresh, "cache was not cleared");
            assertNull(fresh.features, "a new layout starts unbuilt");
            assertArrayEquals(first.get(i), IslandFeatures.sites(fresh));
        }
    }

    @Test
    void synthetic_placementIsDeterministic() {
        IslandLayout l = TerrainProbe.findLayout(x -> isLand(x) && x.baseRadius >= 90, 40);
        assertNotNull(l);
        assertArrayEquals(fuzz(l, 7L, null).sites(), fuzz(l, 7L, null).sites());
    }

    @Test
    void sitesAvoidExistingLandforms() {
        for (IslandLayout l : ruleLayouts()) {
            assertSitesFollowRules(l, IslandFeatures.sites(l), IslandFeatures.paths(l));
        }
    }

    @Test
    void noOverlap() {
        for (IslandLayout l : ruleLayouts()) {
            assertNoOverlap(l, IslandFeatures.sites(l), IslandFeatures.paths(l));
        }
    }

    @Test
    void featuresStayInsideFootprint() {
        for (IslandLayout l : ruleLayouts()) {
            assertInsideFootprint(l, IslandFeatures.sites(l));
        }
    }

    @Test
    void bowlArchetypesHaveNoSites() {
        int seen = 0;
        for (IslandLayout l : layouts(RULE_LAYOUTS)) {
            if (com.skylore.islands.worldgen.IslandLayout.isBowlArchetype(l.archetype)) {
                assertEquals(0, IslandFeatures.sites(l).length);
                assertEquals(0, IslandFeatures.paths(l).length);
                seen++;
            }
        }
        assertTrue(seen > 10, "too few bowl islands to mean anything: " + seen);
    }

    // ---- synthetic candidates through the real placer --------------------------------------------------

    @Test
    void synthetic_acceptedSitesFollowEveryRule() {
        Map<Reject, Integer> reasons = new EnumMap<>(Reject.class);
        int accepted = 0;
        int pathsAccepted = 0;
        long seed = 1;
        for (IslandLayout l : ruleLayouts()) {
            IslandFeatures.Placer p = fuzz(l, seed++, reasons);
            double[] sites = p.sites();
            double[][] paths = p.paths();
            accepted += sites.length / IslandFeatures.STRIDE;
            pathsAccepted += paths.length;
            assertSitesFollowRules(l, sites, paths);
            assertNoOverlap(l, sites, paths);
            assertInsideFootprint(l, sites);
        }
        assertTrue(accepted > 200, "placer accepted too little to test: " + accepted);
        assertTrue(pathsAccepted > 10, "too few path sites accepted: " + pathsAccepted);
        for (Reject r : Reject.values()) {
            assertTrue(reasons.getOrDefault(r, 0) > 0, "no candidate was ever rejected for " + r + ": " + reasons);
        }
    }

    @Test
    void synthetic_bowlArchetypesRejectEverything() {
        for (int arch : new int[] {1, 4, 5}) {
            IslandLayout l = TerrainProbe.findLayout(x -> x.archetype == arch, 60);
            assertNotNull(l, "no archetype " + arch);
            IslandFeatures.Placer p = IslandFeatures.newPlacer(l);
            double[] pt = atNorm(l, 0.3, 1.0);
            assertFalse(p.tryPlace(Type.TOR, pt[0], pt[1], 3, 0, 1, 0, 0, 0, 0, null));
            assertEquals(Reject.BOWL_ARCHETYPE, p.lastReject());
        }
    }

    @Test
    void synthetic_archBandRejected() {
        IslandLayout l = archLayout();
        IslandFeatures.Placer p = IslandFeatures.newPlacer(l);
        double h = archHeading(l);
        double r = l.baseRadius * IslandVolume.getShapeMod(l.archetype, h, phase1(l), phase2(l));
        double cx = l.centerX + Math.cos(h) * 0.67 * r;
        double cz = l.centerZ + Math.sin(h) * 0.67 * r;
        assertFalse(p.tryPlace(Type.TOR, cx, cz, 3, 0, 1, 0, 0, 0, 0, null));
        assertEquals(Reject.ARCH_BAND, p.lastReject());
        // Just inside the padded band (perp 14 + r - 1) on the far side of the island is still rejected.
        double px = -Math.sin(h);
        double pz = Math.cos(h);
        double fx = l.centerX - Math.cos(h) * 0.67 * r + px * (14 + 3 - 1);
        double fz = l.centerZ - Math.sin(h) * 0.67 * r + pz * (14 + 3 - 1);
        assertFalse(p.tryPlace(Type.TOR, fx, fz, 3, 0, 1, 0, 0, 0, 0, null));
        assertEquals(Reject.ARCH_BAND, p.lastReject());
        // Well clear of the band sideways: whatever happens, the arch is not the reason.
        double ox = cx + px * (14 + 3 + 6);
        double oz = cz + pz * (14 + 3 + 6);
        p.tryPlace(Type.TOR, ox, oz, 3, 0, 1, 0, 0, 0, 0, null);
        assertNotEquals(Reject.ARCH_BAND, p.lastReject());
        // A path crossing the band is rejected even though its anchor is clear.
        double[] path = {ox, oz, cx, cz};
        assertFalse(p.tryPlace(Type.GORGE, ox, oz, 4, 0, 1, 0, 0, 0, 0, path));
        assertEquals(Reject.ARCH_BAND, p.lastReject());
    }

    @Test
    void synthetic_shelfZoneRejected() {
        IslandLayout l = shelfLayout();
        IslandFeatures.Placer p = IslandFeatures.newPlacer(l);
        double ang = clearOfArch(l);
        double[] in = atNorm(l, 0.3, ang);
        assertFalse(p.tryPlace(Type.TOR, in[0], in[1], 3, 0, 1, 0, 0, 0, 0, null));
        assertEquals(Reject.SHELF_ZONE, p.lastReject());
        // Centre outside the shelf but the circle reaching back into it.
        double[] edge = atNorm(l, 0.52, ang);
        assertFalse(p.tryPlace(Type.TOR, edge[0], edge[1], 6, 0, 1, 0, 0, 0, 0, null));
        assertEquals(Reject.SHELF_ZONE, p.lastReject());
        double[] out = atNorm(l, 0.7, ang);
        assertTrue(p.tryPlace(Type.TOR, out[0], out[1], 3, 0, 1, 0, 0, 0, 0, null), "rejected: " + p.lastReject());
    }

    @Test
    void synthetic_overlapRejected() {
        IslandLayout l = plainLayout();
        IslandFeatures.Placer p = IslandFeatures.newPlacer(l);
        double[] a = atNorm(l, 0.4, 0.5);
        assertTrue(p.tryPlace(Type.POND, a[0], a[1], 6, IslandFeatures.WATER_MIN_NORM, IslandFeatures.WATER_MAX_NORM,
                0, 0, 0, 0, null), "rejected: " + p.lastReject());
        // Probe toward the centre so the footprint rule stays out of the way.
        double ix = -Math.cos(0.5);
        double iz = -Math.sin(0.5);
        double tooClose = 6 + 5 + IslandFeatures.SITE_GAP - 0.5;
        assertFalse(p.tryPlace(Type.TOR, a[0] + ix * tooClose, a[1] + iz * tooClose, 5, 0, 1, 0, 0, 0, 0, null));
        assertEquals(Reject.OVERLAP, p.lastReject());
        double clear = 6 + 5 + IslandFeatures.SITE_GAP + 0.5;
        assertTrue(p.tryPlace(Type.TOR, a[0] + ix * clear, a[1] + iz * clear, 5, 0, 1, 0, 0, 0, 0, null), "rejected: " + p.lastReject());
        // Paths overlap along their whole length, not just at the anchor.
        double[] b = atNorm(l, 0.4, 0.5 + Math.PI);
        double[] path = {b[0], b[1], b[0] + 1, b[1] + 1, a[0] - ix * 10, a[1] - iz * 10};
        assertFalse(p.tryPlace(Type.GORGE, b[0], b[1], 4, 0, 1, 0, 0, 0, 0, path));
        assertEquals(Reject.OVERLAP, p.lastReject());
    }

    @Test
    void synthetic_waterfallMayTouchItsRiver() {
        IslandLayout l = plainLayout();
        IslandFeatures.Placer p = IslandFeatures.newPlacer(l);
        double[] src = atNorm(l, 0.3, 1.0);
        double[] mouth = atNorm(l, 0.8, 1.0);
        double[] path = {src[0], src[1], mouth[0], mouth[1]};
        assertTrue(p.tryPlace(Type.RIVER, src[0], src[1], 3, 0, 1, 0, 0, 0, 0, path), "rejected: " + p.lastReject());
        double[] ledge = atNorm(l, 1.05, 1.0);
        assertTrue(p.tryPlace(Type.WATERFALL, ledge[0], ledge[1], 8, 0, 2, 0, 0, 0, 0, null),
                "a waterfall ledge sits past the rim and on its river's mouth: " + p.lastReject());
        // Anything else on the river still overlaps.
        double[] onRiver = atNorm(l, 0.6, 1.0);
        assertFalse(p.tryPlace(Type.TOR, onRiver[0], onRiver[1], 3, 0, 1, 0, 0, 0, 0, null));
        assertEquals(Reject.OVERLAP, p.lastReject());
    }

    @Test
    void synthetic_normLimitsRejected() {
        IslandLayout l = plainLayout();
        IslandFeatures.Placer p = IslandFeatures.newPlacer(l);
        double ang = clearOfArch(l);
        double[] near = atNorm(l, 0.08, ang);
        assertFalse(p.tryPlace(Type.POND, near[0], near[1], 3, IslandFeatures.WATER_MIN_NORM, IslandFeatures.WATER_MAX_NORM, 0, 0, 0, 0, null));
        assertEquals(Reject.NORM_RANGE, p.lastReject());
        double[] far = atNorm(l, 0.68, ang);
        assertFalse(p.tryPlace(Type.POND, far[0], far[1], 3, IslandFeatures.WATER_MIN_NORM, IslandFeatures.WATER_MAX_NORM, 0, 0, 0, 0, null));
        assertEquals(Reject.NORM_RANGE, p.lastReject());
        double[] rim = atNorm(l, 0.8, ang);
        assertFalse(p.tryPlace(Type.TOR, rim[0], rim[1], 12, 0, 1, 0, 0, 0, 0, null));
        assertEquals(Reject.OUTSIDE_FOOTPRINT, p.lastReject());
        double[] ok = atNorm(l, 0.4, ang);
        assertTrue(p.tryPlace(Type.POND, ok[0], ok[1], 6, IslandFeatures.WATER_MIN_NORM, IslandFeatures.WATER_MAX_NORM, 0, 0, 0, 0, null),
                "rejected: " + p.lastReject());
    }

    // ---- column queries ---------------------------------------------------------------------------------

    @Test
    void featureColumnCoversPaddedFootprint() {
        IslandLayout l = plainLayout();
        int[] col = islandColumn(l, 0.4, clearOfArch(l));
        com.skylore.islands.worldgen.IslandLayout.WarpedPoint w =
                com.skylore.islands.worldgen.IslandLayout.warpedPoint(col[0], col[1], SkyloreConfig.cellSize());
        double wx = w.wx;
        double wz = w.wz;
        // Sinkholes are drawn in blocks like ponds: centre column in HEADING / EXTRA_B, radius in EXTRA_A, footprint
        // out to the end of the lip.
        double r = 6;
        double sinkReach = IslandFeatures.sinkholeReach(r);
        // Gorges are drawn in blocks too: a block path with a data array (EXTRA_B), footprint out to the gorge's reach.
        double gorgeHalf = 4;
        double[] gorgePath = {col[0] + 45, col[1] - 20, col[0] + 45, col[1] + 20};
        double[] gorgeData = IslandFeatures.gorgeDataFor(gorgePath, gorgeHalf, 0);
        double gorgeReach = gorgeData[IslandFeatures.GD_REACH];
        // Ponds are drawn in blocks: centre column in HEADING / EXTRA_B, radius in EXTRA_A, footprint out to the bank.
        int pbx = col[0] - 40;
        int pbz = col[1];
        double pondR = 8;
        com.skylore.islands.worldgen.IslandLayout.WarpedPoint pw =
                com.skylore.islands.worldgen.IslandLayout.warpedPoint(pbx, pbz, SkyloreConfig.cellSize());
        double pondPx = pw.wx;
        double pondPz = pw.wz;
        double[] sites = {
                Type.SINKHOLE.ordinal(), wx, wz, 20, 0, col[0], r, col[1],
                Type.GORGE.ordinal(), wx + 45, wz, gorgeHalf, 0, gorgeHalf, 0, 1,
                Type.POND.ordinal(), pondPx, pondPz, 20, 0, pbx, pondR, pbz,
        };
        withSites(l, sites, new double[][] {{wx + 45, wz}, gorgeData}, () -> {
            int on = 0;
            int off = 0;
            for (int x = col[0] - 60; x <= col[0] + 60; x++) {
                for (int z = col[1] - 30; z <= col[1] + 30; z++) {
                    if (com.skylore.islands.worldgen.IslandLayout.layoutContaining(x, z) != l) {
                        continue;
                    }
                    com.skylore.islands.worldgen.IslandLayout.WarpedPoint p =
                            com.skylore.islands.worldgen.IslandLayout.warpedPoint(x, z, SkyloreConfig.cellSize());
                    double dSink = Math.hypot(x - col[0], z - col[1]);
                    double dGorge = com.skylore.islands.worldgen.IslandLayout.distanceToSegment(x, z,
                            gorgePath[0], gorgePath[1], gorgePath[2], gorgePath[3]);
                    double dPond = Math.hypot(x - pbx, z - pbz);
                    double bank = IslandFeatures.pondBankRadius(pondR);
                    boolean expected = dSink < sinkReach + IslandFeatures.FEATURE_COLUMN_PAD || dGorge < gorgeReach + IslandFeatures.FEATURE_COLUMN_PAD
                            || dPond < bank + IslandFeatures.FEATURE_COLUMN_PAD;
                    assertEquals(expected, IslandFeatures.isFeatureColumn(x, z), "column " + x + "," + z);
                    // A wider reach (a crater of radius 12 plus margin) grows both footprints by the same amount.
                    boolean near = dSink < sinkReach + 14 || dGorge < gorgeReach + 14 || dPond < bank + 14;
                    assertEquals(near, IslandFeatures.featureNear(x, z, 14), "reach 14 at column " + x + "," + z);
                    if (expected) {
                        on++;
                    } else {
                        off++;
                    }
                }
            }
            assertTrue(on > 150 && off > 1000, "on " + on + " off " + off);
        });
        assertFalse(IslandFeatures.isFeatureColumn(col[0], col[1]), "the real (empty) sites came back after the test");
    }

    @Test
    void crashSiteAvoidsFeatures() {
        IslandLayout l = plainLayout();
        int[] col = islandColumn(l, 0.4, clearOfArch(l));
        int[] far = islandColumn(l, 0.4, clearOfArch(l) + Math.PI);
        double crater = SkyloreConfig.crashCraterRadius() + CrashSiteBuilder.FEATURE_MARGIN;
        assertFalse(CrashSiteBuilder.blockedColumn(col[0], col[1], crater), "plain dry land is allowed");
        com.skylore.islands.worldgen.IslandLayout.WarpedPoint w =
                com.skylore.islands.worldgen.IslandLayout.warpedPoint(col[0], col[1], SkyloreConfig.cellSize());
        // A one-pool chain in block form (r 5) on the column: its core polyline is path 0, its data path 1.
        double[] data = IslandFeatures.springDataFor(new double[] {col[0], col[1], 5, 100, Double.NaN});
        double[] sites = {Type.SPRING.ordinal(), w.wx, w.wz, 12, 100, col[0], 0, 1};
        withSites(l, sites, new double[][] {{w.wx, w.wz}, data}, () -> {
            assertTrue(IslandFeatures.isFeatureColumn(col[0], col[1]));
            assertTrue(CrashSiteBuilder.blockedColumn(col[0], col[1], crater), "crash site lands on a hot spring");
            assertFalse(CrashSiteBuilder.blockedColumn(far[0], far[1], crater), "dry land away from the spring is still allowed");
        });
    }

    /** Tors stay out of the footprint index, so crash sites ask for them separately: no crater or pod on the boulders. */
    @Test
    void crashSiteAvoidsTors() {
        IslandLayout l = plainLayout();
        int[] col = islandColumn(l, 0.4, clearOfArch(l));
        int[] far = islandColumn(l, 0.4, clearOfArch(l) + Math.PI);
        double crater = SkyloreConfig.crashCraterRadius() + CrashSiteBuilder.FEATURE_MARGIN;
        assertFalse(CrashSiteBuilder.blockedColumn(col[0], col[1], crater), "plain dry land is allowed");
        com.skylore.islands.worldgen.IslandLayout.WarpedPoint w =
                com.skylore.islands.worldgen.IslandLayout.warpedPoint(col[0], col[1], SkyloreConfig.cellSize());
        // A tor in block form: HEADING and EXTRA_B hold its centre column.
        double[] sites = {Type.TOR.ordinal(), w.wx, w.wz, IslandFeatures.TOR_REACH, 100, col[0], 0, col[1]};
        int edge = (int) Math.floor(IslandFeatures.TOR_REACH + crater - 0.5);
        withSites(l, sites, new double[0][], () -> {
            assertFalse(IslandFeatures.isFeatureColumn(col[0], col[1]), "tors are not footprint columns");
            assertTrue(CrashSiteBuilder.blockedColumn(col[0], col[1], crater), "crash site lands on a tor");
            assertTrue(CrashSiteBuilder.blockedColumn(col[0] + edge, col[1], crater), "crater edge reaches the tor's boulders");
            assertFalse(CrashSiteBuilder.blockedColumn(far[0], far[1], crater), "dry land away from the tor is still allowed");
        });
    }

    /** A crater centred outside a feature's padded edge can still carve into it; the reach must cover the crater. */
    @Test
    void crashCraterKeepsClearOfNearbyFeatures() {
        IslandLayout l = plainLayout();
        int[] col = islandColumn(l, 0.4, clearOfArch(l));
        int[] far = islandColumn(l, 0.4, clearOfArch(l) + Math.PI);
        int craterRadius = SkyloreConfig.crashCraterRadius();
        double crater = craterRadius + CrashSiteBuilder.FEATURE_MARGIN;
        com.skylore.islands.worldgen.IslandLayout.WarpedPoint w =
                com.skylore.islands.worldgen.IslandLayout.warpedPoint(col[0], col[1], SkyloreConfig.cellSize());
        // Sinkhole edge (the end of the lip of a radius-6 sinkhole, in blocks) and gorge edge (the end of its reach, in
        // blocks) both sit inside the crater radius of the centre, but the centre itself is well clear of their padded
        // footprints.
        double sinkR = 6;
        double sinkReach = IslandFeatures.sinkholeReach(sinkR);
        double sinkGap = craterRadius - 4;
        int sinkX = col[0] + (int) Math.round(sinkReach + sinkGap);
        int sinkZ = col[1];
        com.skylore.islands.worldgen.IslandLayout.WarpedPoint sw =
                com.skylore.islands.worldgen.IslandLayout.warpedPoint(sinkX, sinkZ, SkyloreConfig.cellSize());
        double gorgeHalf = 5;
        double gorgeReach = IslandFeatures.gorgeDataFor(new double[] {0, 0, 1, 0}, gorgeHalf, 0)[IslandFeatures.GD_REACH];
        double gorgeGap = craterRadius - 3;
        double gz = col[1] - gorgeReach - gorgeGap;
        double[] gorgePath = {col[0] - 12, gz, col[0] + 12, gz};
        double[] gorgeData = IslandFeatures.gorgeDataFor(gorgePath, gorgeHalf, 0);
        double farGap = Math.min(Math.hypot(far[0] - sinkX, far[1] - sinkZ) - sinkReach,
                com.skylore.islands.worldgen.IslandLayout.distanceToSegment(far[0], far[1],
                        gorgePath[0], gorgePath[1], gorgePath[2], gorgePath[3]) - gorgeReach);
        assertTrue(farGap > crater, "test setup: far column only " + farGap + " from the features");
        for (int which = 0; which < 2; which++) {
            double[] sites = which == 0
                    ? new double[] {Type.SINKHOLE.ordinal(), sw.wx, sw.wz, 20, 0, sinkX, sinkR, sinkZ}
                    : new double[] {Type.GORGE.ordinal(), w.wx, w.wz - gorgeReach - gorgeGap, gorgeHalf, 0, gorgeHalf, 0, 1};
            double[][] paths = which == 0 ? new double[0][] : new double[][] {{w.wx, w.wz - gorgeReach - gorgeGap}, gorgeData};
            String what = which == 0 ? "sinkhole" : "gorge";
            withSites(l, sites, paths, () -> {
                assertFalse(IslandFeatures.isFeatureColumn(col[0], col[1]), what + ": centre is outside the padded footprint");
                assertTrue(CrashSiteBuilder.blockedColumn(col[0], col[1], crater), what + " edge lies inside the crater");
                assertFalse(CrashSiteBuilder.blockedColumn(far[0], far[1], crater), what + ": far side of the island is fine");
            });
        }
    }

    @Test
    void nearestFindsSiteAtItsSurface() {
        IslandLayout l = plainLayout();
        int[] col = islandColumn(l, 0.4, clearOfArch(l));
        com.skylore.islands.worldgen.IslandLayout.WarpedPoint w =
                com.skylore.islands.worldgen.IslandLayout.warpedPoint(col[0], col[1], SkyloreConfig.cellSize());
        
        double[] sites = {Type.TOR.ordinal(), w.wx, w.wz, 3, 0, 0, 0, 0};
        withSites(l, sites, new double[0][], () -> {
            int[] hit = IslandFeatures.nearest(Type.TOR, col[0], col[1], 3);
            assertNotNull(hit);
            assertTrue(Math.abs(hit[0] - col[0]) <= 1 && Math.abs(hit[2] - col[1]) <= 1,
                    "found " + hit[0] + "," + hit[2] + " expected " + col[0] + "," + col[1]);
            assertEquals(IslandVolume.solidTopY(hit[0], hit[2]), hit[1], "nearest reports the surface; the command adds the lift");
            assertNull(IslandFeatures.nearest(Type.GORGE, l.centerX, l.centerZ, 3));
        });
    }

    // ---- rates (each later task enables its own) -------------------------------------------------------

    @Test
    void pondRatesMatch() {
        // Controller ruling (Task 5): the spec only says "0-3 per island"; the old 1.5 mean was a guess, and
        // containment and natural-looking terrain outrank count. Controller ruling (Task 5b-2): banks within 2 blocks
        // per block ("doesn't look odd" outranks pond count), so the default-config floor drops from 0.45 to 0.35.
        double mean = pondMean("default");
        assertTrue(mean >= 0.35 && mean <= 2.1, "POND mean on default config " + mean);
    }

    @Test
    void pondRatesMatchOnPackConfig() {
        // Controller ruling (Task 5b-2): under the pack's config (cell 512, altitude 60-260, radius 65-230) the mean
        // must lie in [0.35, 2.1] ponds per eligible island.
        SkyloreConfig.setTestOverride(512, 60, 260, 65, 230);
        double mean = pondMean("pack");
        assertTrue(mean >= 0.35 && mean <= 2.1, "POND mean on pack config " + mean);
    }

    private static double pondMean(String config) {
        int eligible = 0;
        int total = 0;
        for (IslandLayout l : layouts(RATE_LAYOUTS)) {
            if (IslandFeatures.eligible(Type.POND, l)) {
                eligible++;
                total += count(IslandFeatures.sites(l), Type.POND);
            }
        }
        assertTrue(eligible > 30, "too few eligible islands: " + eligible);
        double mean = total / (double) eligible;
        System.out.println("POND mean on " + config + " config: " + total + "/" + eligible + " = " + mean);
        return mean;
    }

    @Test
    void riverRatesMatch() {
        // Controller ruling (Task 6): every eligible island (baseRadius >= 75, no through-arch, not a bowl) tries a
        // river and containment and shape rules stay as they are. Default-config domes are steep, so this is a
        // regression band around the measured mean (about 0.15); the pack-config test below holds the real target.
        double mean = riverMean("default");
        assertTrue(mean >= 0.12 && mean <= 0.5, "RIVER mean on default config " + mean);
    }

    @Test
    void riverRatesMatchOnPackConfig() {
        // Controller ruling (Task 6): under the pack's config (cell 512, altitude 60-260, radius 65-230) the mean
        // must lie in [0.2, 0.9] rivers per eligible island.
        SkyloreConfig.setTestOverride(512, 60, 260, 65, 230);
        double mean = riverMean("pack");
        assertTrue(mean >= 0.2 && mean <= 0.9, "RIVER mean on pack config " + mean);
    }

    @AfterEach
    void clearConfig() {
        SkyloreConfig.clearTestOverride();
    }

    private static double riverMean(String config) {
        int eligible = 0;
        int total = 0;
        for (IslandLayout l : layouts(RATE_LAYOUTS)) {
            if (IslandFeatures.eligible(Type.RIVER, l)) {
                eligible++;
                total += count(IslandFeatures.sites(l), Type.RIVER);
            }
        }
        assertTrue(eligible > 30, "too few eligible islands: " + eligible);
        double mean = total / (double) eligible;
        System.out.println("RIVER mean on " + config + " config: " + total + "/" + eligible + " = " + mean);
        return mean;
    }

    @Test
    void sinkholeRatesMatch() {
        assertShareWithSite(Type.SINKHOLE, 1.0 / 5.0); // 1 in 5 of isLargeLand
    }

    @Test
    void sinkholeRatesMatchOnPackConfig() {
        SkyloreConfig.setTestOverride(512, 60, 260, 65, 230);
        assertShareWithSite(Type.SINKHOLE, 1.0 / 5.0);
    }

    @Test
    void gorgeRatesMatch() {
        assertShareWithSite(Type.GORGE, 1.0 / 6.0); // 1 in 6 of isLargeLand || mega
    }

    @Test
    void gorgeRatesMatchOnPackConfig() {
        SkyloreConfig.setTestOverride(512, 60, 260, 65, 230);
        assertShareWithSite(Type.GORGE, 1.0 / 6.0);
    }

    // torRatesMatch lives in IslandDecorTest (default and pack config).

    @Test
    void springRatesMatch() {
        assertShareWithSite(Type.SPRING, 1.0 / 6.0); // 1 in 6 islands
    }

    @Test
    void springRatesMatchOnPackConfig() {
        SkyloreConfig.setTestOverride(512, 60, 260, 65, 230);
        assertShareWithSite(Type.SPRING, 1.0 / 6.0);
    }

    /** Within 40% of the target, over the layouts eligible for the type. */
    private static void assertShareWithSite(Type t, double target) {
        int eligible = 0;
        int with = 0;
        for (IslandLayout l : layouts(RATE_LAYOUTS)) {
            if (!IslandFeatures.eligible(t, l)) {
                continue;
            }
            eligible++;
            if (count(IslandFeatures.sites(l), t) > 0) {
                with++;
            }
        }
        assertTrue(eligible > 30, "too few eligible islands for " + t + ": " + eligible);
        double rate = with / (double) eligible;
        System.out.println(t + " share on " + (SkyloreConfig.cellSize() == 512 ? "pack" : "default") + " config: " + with + "/" + eligible + " = " + rate);
        assertEquals(target, rate, target * 0.4, t + " share " + with + "/" + eligible);
    }

    private static void assertMeanCount(Type t, double target) {
        int eligible = 0;
        int total = 0;
        for (IslandLayout l : layouts(RATE_LAYOUTS)) {
            if (!IslandFeatures.eligible(t, l)) {
                continue;
            }
            eligible++;
            total += count(IslandFeatures.sites(l), t);
        }
        assertTrue(eligible > 30, "too few eligible islands for " + t + ": " + eligible);
        double mean = total / (double) eligible;
        assertEquals(target, mean, target * 0.4, t + " mean " + total + "/" + eligible);
    }

    private static int count(double[] sites, Type t) {
        int n = 0;
        for (int o = 0; o < sites.length; o += IslandFeatures.STRIDE) {
            if ((int) sites[o] == t.ordinal()) {
                n++;
            }
        }
        return n;
    }

    // ---- independent rule geometry ---------------------------------------------------------------------

    private static final int CIRCLE_CHECK = 96;

    private static void assertSitesFollowRules(IslandLayout l, double[] sites, double[][] paths) {
        if (sites.length > 0) {
            assertFalse(com.skylore.islands.worldgen.IslandLayout.isBowlArchetype(l.archetype),
                    "site on archetype " + l.archetype);
        }
        for (int o = 0; o < sites.length; o += IslandFeatures.STRIDE) {
            Type t = Type.values()[(int) sites[o]];
            double r = sites[o + 3];
            for (double[] c : coreSamples(sites, o, paths)) {
                String where = t + " at " + c[0] + "," + c[1] + " r " + r + " on cell " + l.cellX + "," + l.cellZ;
                if (IslandVolume.hasHangingShelf(l)) {
                    assertTrue(Math.hypot(c[0] - l.centerX, c[1] - l.centerZ) > r, "shelf covers the centre: " + where);
                    for (double[] q : circle(c[0], c[1], r)) {
                        assertTrue(normDist(l, q[0], q[1]) >= 0.5 - 1e-9, "in shelf zone: " + where);
                    }
                }
                if (IslandVolume.hasThroughArch(l)) {
                    for (int dx = (int) -Math.ceil(r); dx <= Math.ceil(r); dx++) {
                        for (int dz = (int) -Math.ceil(r); dz <= Math.ceil(r); dz++) {
                            if (dx * dx + dz * dz <= r * r) {
                                assertFalse(inArchBand(l, c[0] + dx, c[1] + dz), "in arch band: " + where);
                            }
                        }
                    }
                    for (double[] q : circle(c[0], c[1], r)) {
                        assertFalse(inArchBand(l, q[0], q[1]), "in arch band: " + where);
                    }
                }
            }
        }
    }

    private static void assertInsideFootprint(IslandLayout l, double[] sites) {
        for (int o = 0; o < sites.length; o += IslandFeatures.STRIDE) {
            Type t = Type.values()[(int) sites[o]];
            if (t == Type.WATERFALL) {
                continue;
            }
            double x = sites[o + 1];
            double z = sites[o + 2];
            double r = sites[o + 3];
            for (double[] q : circle(x, z, r)) {
                assertTrue(normDist(l, q[0], q[1]) <= IslandFeatures.FOOTPRINT_MAX_NORM + 1e-9,
                        t + " leaves the footprint at " + q[0] + "," + q[1] + " normDist " + normDist(l, q[0], q[1]));
            }
        }
    }

    private static void assertNoOverlap(IslandLayout l, double[] sites, double[][] paths) {
        for (int a = 0; a < sites.length; a += IslandFeatures.STRIDE) {
            for (int b = a + IslandFeatures.STRIDE; b < sites.length; b += IslandFeatures.STRIDE) {
                Type ta = Type.values()[(int) sites[a]];
                Type tb = Type.values()[(int) sites[b]];
                if ((ta == Type.WATERFALL && tb == Type.RIVER) || (ta == Type.RIVER && tb == Type.WATERFALL)) {
                    continue;
                }
                if (ta == Type.TOR && tb == Type.TOR) {
                    // Tors keep apart in blocks instead (IslandDecorTest.torsKeepClearOfOtherFeatures).
                    continue;
                }
                double need = sites[a + 3] + sites[b + 3] + IslandFeatures.SITE_GAP;
                double best = Double.MAX_VALUE;
                for (double[] p : coreSamples(sites, a, paths)) {
                    for (double[] q : coreSamples(sites, b, paths)) {
                        best = Math.min(best, Math.hypot(p[0] - q[0], p[1] - q[1]));
                    }
                }
                // Path cores are sampled every 0.25 blocks, so allow that much slack.
                assertTrue(best >= need - 0.3, ta + " and " + tb + " are " + best + " apart, need " + need
                        + " on cell " + l.cellX + "," + l.cellZ);
            }
        }
    }

    /** The site's centre, or points every 0.25 blocks along its path. */
    private static List<double[]> coreSamples(double[] sites, int o, double[][] paths) {
        List<double[]> out = new ArrayList<>();
        Type t = Type.values()[(int) sites[o]];
        if ((t == Type.RIVER || t == Type.GORGE) && sites[o + 6] >= 0 && (int) sites[o + 6] < paths.length) {
            double[] path = paths[(int) sites[o + 6]];
            for (int i = 0; i + 3 < path.length; i += 2) {
                double len = Math.hypot(path[i + 2] - path[i], path[i + 3] - path[i + 1]);
                int steps = Math.max(1, (int) Math.ceil(len / 0.25));
                for (int s = 0; s <= steps; s++) {
                    double f = s / (double) steps;
                    out.add(new double[] {path[i] + (path[i + 2] - path[i]) * f, path[i + 1] + (path[i + 3] - path[i + 1]) * f});
                }
            }
            if (path.length == 2) {
                out.add(new double[] {path[0], path[1]});
            }
        } else {
            out.add(new double[] {sites[o + 1], sites[o + 2]});
        }
        return out;
    }

    private static List<double[]> circle(double x, double z, double r) {
        List<double[]> pts = new ArrayList<>(CIRCLE_CHECK);
        for (int i = 0; i < CIRCLE_CHECK; i++) {
            double a = i * (Math.PI * 2.0 / CIRCLE_CHECK);
            pts.add(new double[] {x + Math.cos(a) * r, z + Math.sin(a) * r});
        }
        return pts;
    }

    private static double phase1(IslandLayout l) {
        return ((l.cellHash >> 16) & 0xFF) * 0.025;
    }

    private static double phase2(IslandLayout l) {
        return ((l.cellHash >> 24) & 0xFF) * 0.025;
    }

    private static double normDist(IslandLayout l, double wx, double wz) {
        double dx = wx - l.centerX;
        double dz = wz - l.centerZ;
        double eff = l.baseRadius * IslandVolume.getShapeMod(l.archetype, Math.atan2(dz, dx), phase1(l), phase2(l));
        return Math.sqrt(dx * dx + dz * dz) / eff;
    }

    private static double archHeading(IslandLayout l) {
        return ((l.cellHash >> 20) & 255) * (Math.PI * 2.0 / 256.0);
    }

    /** The arch as {@link IslandVolume#isArchColumn} lays it out, widened to 14 blocks either side of the heading. */
    private static boolean inArchBand(IslandLayout l, double wx, double wz) {
        double dx = wx - l.centerX;
        double dz = wz - l.centerZ;
        double h = archHeading(l);
        double hx = Math.cos(h);
        double hz = Math.sin(h);
        double along = Math.abs(dx * hx + dz * hz);
        double perp = Math.abs(-dx * hz + dz * hx);
        double eff = l.baseRadius * IslandVolume.getShapeMod(l.archetype, Math.atan2(dz, dx), phase1(l), phase2(l));
        return perp <= 14.0 && along >= 0.52 * eff && along <= 0.82 * eff;
    }

    // ---- synthetic candidate generator -----------------------------------------------------------------

    /** Fires random candidates of every type at the placer, tallying why each rejected one failed. */
    private static IslandFeatures.Placer fuzz(IslandLayout l, long seed, Map<Reject, Integer> reasons) {
        IslandFeatures.Placer p = IslandFeatures.newPlacer(l);
        SplittableRandom rng = new SplittableRandom(seed ^ l.cellHash);
        Type[] types = Type.values();
        for (int i = 0; i < 80; i++) {
            Type t = types[rng.nextInt(types.length)];
            double ang = rng.nextDouble() * Math.PI * 2.0;
            double norm = rng.nextDouble() * 1.1;
            double[] c = atNorm(l, norm, ang);
            double r = 3 + rng.nextDouble() * 11;
            double minNorm = 0;
            double maxNorm = 1;
            if (t == Type.POND || t == Type.SPRING) {
                minNorm = IslandFeatures.WATER_MIN_NORM;
                maxNorm = IslandFeatures.WATER_MAX_NORM;
            } else if (t == Type.WATERFALL) {
                maxNorm = 2;
            }
            double[] path = null;
            if (t == Type.RIVER || t == Type.GORGE) {
                r = 2 + rng.nextDouble() * 5;
                int pts = 2 + rng.nextInt(4);
                path = new double[pts * 2];
                double heading = rng.nextDouble() * Math.PI * 2.0;
                double px = c[0];
                double pz = c[1];
                for (int k = 0; k < pts; k++) {
                    path[k * 2] = px;
                    path[k * 2 + 1] = pz;
                    heading += (rng.nextDouble() - 0.5) * 1.2;
                    double step = 8 + rng.nextDouble() * 25;
                    px += Math.cos(heading) * step;
                    pz += Math.sin(heading) * step;
                }
            }
            boolean ok = p.tryPlace(t, c[0], c[1], r, minNorm, maxNorm, 0, ang, 0, 0, path);
            if (ok) {
                assertNull(p.lastReject());
            } else if (reasons != null) {
                assertNotNull(p.lastReject());
                reasons.merge(p.lastReject(), 1, Integer::sum);
            }
        }
        return p;
    }

    // ---- layouts ---------------------------------------------------------------------------------------

    private static double[] atNorm(IslandLayout l, double norm, double ang) {
        double eff = l.baseRadius * IslandVolume.getShapeMod(l.archetype, ang, phase1(l), phase2(l));
        return new double[] {l.centerX + Math.cos(ang) * norm * eff, l.centerZ + Math.sin(ang) * norm * eff};
    }

    /** An angle a quarter turn from the arch heading, so arch-band rules stay out of the way. */
    private static double clearOfArch(IslandLayout l) {
        return archHeading(l) + Math.PI / 2.0;
    }

    /** A dry block column on l whose warped point sits near normDist n, searching from startAngle. */
    private static int[] islandColumn(IslandLayout l, double n, double startAngle) {
        for (int k = 0; k < 64; k++) {
            double ang = startAngle + k * 0.1;
            double[] w = atNorm(l, n, ang);
            long[] col = com.skylore.islands.worldgen.IslandLayout.unwarp(w[0], w[1]);
            int x = (int) col[0];
            int z = (int) col[1];
            if (com.skylore.islands.worldgen.IslandLayout.layoutContaining(x, z) == l && IslandWater.waterColumnAt(x, z) == null) {
                return new int[] {x, z};
            }
        }
        throw new AssertionError("no dry column near normDist " + n + " on cell " + l.cellX + "," + l.cellZ);
    }

    private static boolean isLand(IslandLayout l) {
        return !com.skylore.islands.worldgen.IslandLayout.isBowlArchetype(l.archetype);
    }

    private static IslandLayout plainLayout() {
        IslandLayout l = TerrainProbe.findLayout(x -> isLand(x) && !x.mega && x.baseRadius >= 70
                && !IslandVolume.hasThroughArch(x) && !IslandVolume.hasHangingShelf(x) && !IslandVolume.islandHasRiver(x)
                && !IslandFeatures.hasSite(x, Type.POND) && !IslandFeatures.hasSite(x, Type.SINKHOLE)
                && !IslandFeatures.hasSite(x, Type.GORGE) && !IslandFeatures.hasSite(x, Type.SPRING), 40);
        assertNotNull(l, "no plain land island");
        return l;
    }

    private static IslandLayout archLayout() {
        IslandLayout l = TerrainProbe.findLayout(x -> IslandVolume.hasThroughArch(x) && !IslandVolume.hasHangingShelf(x), 80);
        assertNotNull(l, "no arch island");
        return l;
    }

    private static IslandLayout shelfLayout() {
        IslandLayout l = TerrainProbe.findLayout(x -> IslandVolume.hasHangingShelf(x) && !IslandVolume.hasThroughArch(x), 80);
        assertNotNull(l, "no shelf island");
        return l;
    }

    /** RULE_LAYOUTS ordinary layouts plus a few arch and shelf islands, which are too rare to turn up reliably. */
    private static List<IslandLayout> ruleLayouts() {
        List<IslandLayout> out = new ArrayList<>(layouts(RULE_LAYOUTS));
        int arch = 0;
        int shelf = 0;
        for (IslandLayout l : layouts(RATE_LAYOUTS)) {
            if (arch < 8 && IslandVolume.hasThroughArch(l)) {
                out.add(l);
                arch++;
            } else if (shelf < 8 && IslandVolume.hasHangingShelf(l)) {
                out.add(l);
                shelf++;
            }
        }
        assertTrue(arch >= 4 && shelf >= 4, "arch " + arch + " shelf " + shelf);
        return out;
    }

    private static List<IslandLayout> layouts(int n) {
        List<IslandLayout> out = new ArrayList<>(n);
        for (int r = 0; out.size() < n; r++) {
            for (int cx = -r; cx <= r && out.size() < n; cx++) {
                for (int cz = -r; cz <= r && out.size() < n; cz++) {
                    if (Math.max(Math.abs(cx), Math.abs(cz)) != r) {
                        continue;
                    }
                    IslandLayout l = TerrainProbe.layoutOfCell(cx, cz);
                    if (l != null) {
                        out.add(l);
                    }
                }
            }
        }
        return out;
    }

    /** Swaps in synthetic sites on the cached layout for the body, then puts the layout back to unbuilt. */
    private static void withSites(IslandLayout l, double[] sites, double[][] paths, Runnable body) {
        assertSame(l, TerrainProbe.layoutOfCell(l.cellX, l.cellZ), "layout must be the cached instance");
        try {
            IslandFeatures.publish(l, sites, paths);
            body.run();
        } finally {
            l.features = null;
            l.featurePaths = null;
            l.featureFootprints = null;
        }
    }
}
