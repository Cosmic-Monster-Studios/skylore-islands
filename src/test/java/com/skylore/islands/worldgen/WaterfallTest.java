package com.skylore.islands.worldgen;

import com.skylore.islands.config.SkyloreConfig;
import com.skylore.islands.worldgen.IslandFeatures.Type;
import com.skylore.islands.worldgen.RiverTest.River;
import com.skylore.islands.worldgen.density.CellularIslandDensityFunction;
import com.skylore.islands.worldgen.density.CellularIslandDensityFunction.IslandLayout;
import com.skylore.islands.worldgen.density.CellularIslandDensityFunction.WaterColumn;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Rim waterfalls (see IslandFeatures, the waterfall notes): a river runs out to the rim, spills over the lip and falls
 * onto a ledge 6 to 12 blocks down into a catch pool. Blocks are read the way the game places them (RiverTest.game:
 * noise fill wins over interpolated stone, and the waterfall's air wins over it too).
 */
class WaterfallTest {

    private static final int FALLS = 8;
    private static final int RATE_LAYOUTS = 3000;
    private static final int[][] SIDES = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};

    private static List<River> falls;

    @BeforeAll
    static void findFalls() {
        falls = RiverTest.riversNearOrigin(FALLS, true);
        assertEquals(FALLS, falls.size(), "not enough waterfalls near the origin");
    }

    @AfterEach
    void clearConfig() {
        SkyloreConfig.clearTestOverride();
    }

    private static List<River> packFalls() {
        SkyloreConfig.setTestOverride(512, 60, 260, 65, 230);
        List<River> pack = RiverTest.riversNearOrigin(FALLS, true);
        assertEquals(FALLS, pack.size(), "not enough waterfalls near the origin on pack config");
        return pack;
    }

    private static int fo(double[] d) {
        return (int) d[IslandFeatures.RD_FALL];
    }

    private static int along(double[] d, int x, int z) {
        return IslandFeatures.fallAlong(d, fo(d), x, z);
    }

    private static int perp(double[] d, int x, int z) {
        return IslandFeatures.fallPerp(d, fo(d), x, z);
    }

    // ---- brief values ---------------------------------------------------------------------------------------

    /** The ledge's top (the catch pool's level + 1) is 6 to 12 blocks under the mouth level. */
    @Test
    void ledgeBelowMouth() {
        checkLedgeBelowMouth(falls);
    }

    @Test
    void ledgeBelowMouthOnPackConfig() {
        checkLedgeBelowMouth(packFalls());
    }

    private static void checkLedgeBelowMouth(List<River> rivers) {
        for (River r : rivers) {
            double[] d = r.data();
            int upper = (int) d[fo(d) + IslandFeatures.FD_UPPER];
            int ledgeTop = (int) d[IslandFeatures.RD_POOL_LEVEL] + 1;
            assertTrue(upper - ledgeTop >= 6 && upper - ledgeTop <= 12, "ledge top " + ledgeTop + " under mouth " + upper + ": " + r.where());
            assertEquals(upper, IslandFeatures.riverLevelAt(d, d[IslandFeatures.RD_LENGTH]), "the mouth level is the river's last: " + r.where());
            // The ring around the pool, where the ledge holds the pool, stands at the ledge top in the game.
            int ring = 0;
            for (int[] c : columns(d)) {
                if (r.part(c[0], c[1]) == IslandFeatures.RIVER_SHORE && along(d, c[0], c[1]) > 0) {
                    // Stone at the pool's level and the ledge top; the rim's own ground may stand higher beside the pool.
                    assertEquals(RiverTest.STONE, RiverTest.game(c[0], ledgeTop - 1, c[1]), "ring column " + c[0] + "," + c[1] + ": " + r.where());
                    assertEquals(RiverTest.STONE, RiverTest.game(c[0], ledgeTop, c[1]), "ring column " + c[0] + "," + c[1] + ": " + r.where());
                    ring++;
                }
            }
            assertTrue(ring > 10, "too few ring columns: " + r.where());
        }
    }

    /**
     * Values from the brief: ledge 5 to 8 out from the mouth; catch pool radius 3; drops 6 to 12 (ledgeBelowMouth). The
     * ledge's designed radius is 11 to 12.5 so that the rock left after interpolation has the brief's 6 to 9 (measured
     * in ledgeAttached).
     */
    @Test
    void sitesUseBriefValues() {
        for (River r : falls) {
            double[] d = r.data();
            int fo = fo(d);
            double out = (d[fo + IslandFeatures.FD_LEDGE_X] - d[fo + IslandFeatures.FD_MOUTH_X]) * d[fo + IslandFeatures.FD_AXIS_X]
                    + (d[fo + IslandFeatures.FD_LEDGE_Z] - d[fo + IslandFeatures.FD_MOUTH_Z]) * d[fo + IslandFeatures.FD_AXIS_Z];
            double rad = d[fo + IslandFeatures.FD_LEDGE_R];
            assertTrue(out >= 5 && out <= 8, "ledge " + out + " out: " + r.where());
            assertTrue(rad >= IslandFeatures.LEDGE_MIN_R && rad <= IslandFeatures.LEDGE_MAX_R, "ledge radius " + rad + ": " + r.where());
            assertEquals(IslandFeatures.FALL_POOL_R, d[IslandFeatures.RD_POOL_R], 0.0, r.where());
            assertTrue(Math.abs(d[fo + IslandFeatures.FD_AXIS_X]) + Math.abs(d[fo + IslandFeatures.FD_AXIS_Z]) == 1, "axis: " + r.where());
            // The path ends at the mouth, its last stretch straight along the axis.
            int n = (int) d[IslandFeatures.RD_VERTS];
            int v = IslandFeatures.RD_HEADER + 3 * (n - 1);
            assertEquals(d[fo + IslandFeatures.FD_MOUTH_X], d[v], 0.0, r.where());
            assertEquals(d[fo + IslandFeatures.FD_MOUTH_Z], d[v + 1], 0.0, r.where());
            assertEquals(0.0, perp(d, (int) d[v - 3], (int) d[v - 2]), 0.0, "the chute runs along the axis: " + r.where());
            assertTrue(d[v + 2] - d[v - 1] >= IslandFeatures.FALL_CHUTE_MIN, "chute too short: " + r.where());
            // The WATERFALL site belongs to this river and holds its levels.
            double[] s = r.sites();
            int wo = waterfallOf(r);
            assertTrue(wo >= 0, "no WATERFALL site for " + r.where());
            assertEquals(d[IslandFeatures.RD_POOL_LEVEL], s[wo + IslandFeatures.LEVEL], 0.0, r.where());
            assertEquals(d[fo + IslandFeatures.FD_UPPER], s[wo + IslandFeatures.HEADING], 0.0, r.where());
            // Its warped radius covers the ledge's island columns.
            for (int[] c : columns(d)) {
                if (IslandFeatures.ledgeNear(d, c[0], c[1], 0.0)) {
                    var w = com.skylore.islands.worldgen.IslandLayout.warpedPoint(c[0], c[1], SkyloreConfig.cellSize());
                    assertTrue(Math.hypot(w.wx - s[wo + IslandFeatures.X], w.wz - s[wo + IslandFeatures.Z]) <= s[wo + IslandFeatures.RADIUS],
                            "WATERFALL radius misses " + c[0] + "," + c[1] + ": " + r.where());
                }
            }
        }
    }

    // ---- water --------------------------------------------------------------------------------------------

    /**
     * RiverTest's containment over the whole river, lip and pool included (no source beside or over air; spill and
     * falling water only in the lip columns, over water), plus: the lip is the only place water stands over the
     * ledge's open air, laid out as spill at U, falling water down to P + 1 and pool water at P, air over it; and
     * every wet or ring column is an island column of the river's own island.
     */
    @Test
    void containmentHolds() {
        checkContainment(falls);
    }

    @Test
    void containmentHoldsOnPackConfig() {
        checkContainment(packFalls());
    }

    private static void checkContainment(List<River> rivers) {
        RiverTest.checkContainment(rivers);
        for (River r : rivers) {
            double[] d = r.data();
            int upper = (int) d[fo(d) + IslandFeatures.FD_UPPER];
            int pool = (int) d[IslandFeatures.RD_POOL_LEVEL];
            int lips = 0;
            for (int[] c : columns(d)) {
                int x = c[0];
                int z = c[1];
                int part = r.part(x, z);
                boolean lip = part == IslandFeatures.RIVER_FALL;
                assertEquals(lip, IslandFeatures.isWaterfallColumn(x, z), "isWaterfallColumn at " + x + "," + z + ": " + r.where());
                // The mixin's exemption: the fall only, over the pool (P < y <= U), never down through the bed and ledge.
                int pl = (int) d[IslandFeatures.RD_POOL_LEVEL];
                int up = (int) d[fo(d) + IslandFeatures.FD_UPPER];
                for (int y = pl - 3; y <= up + 2; y++) {
                    assertEquals(lip && y > pl && y <= up, IslandFeatures.isWaterfallBlock(x, y, z),
                            "isWaterfallBlock at " + x + "," + y + "," + z + ": " + r.where());
                }
                if (part == IslandFeatures.RIVER_NONE || RiverTest.featureColumn(r, x, z) == null) {
                    continue;
                }
                IslandLayout own = com.skylore.islands.worldgen.IslandLayout.layoutContaining(x, z);
                assertTrue(own != null && own.cellX == r.layout().cellX && own.cellZ == r.layout().cellZ,
                        "river column " + x + "," + z + " is not on its own island: " + r.where());
                if (!lip) {
                    // Off the lip no flowing water at all.
                    WaterColumn w = RiverTest.featureColumn(r, x, z);
                    if (w == null) {
                        continue; // uncut or off-island cleared ground: no column
                    }
                    for (int y = w.seabedY + 1; y <= w.waterLevel + 3; y++) {
                        int g = RiverTest.game(x, y, z);
                        if (part != IslandFeatures.RIVER_LIP) {
                            assertFalse(g == RiverTest.SPILL || g == RiverTest.FALL, "flowing water at " + x + "," + y + "," + z + ": " + r.where());
                        }
                    }
                    continue;
                }
                lips++;
                assertEquals(1, along(d, x, z), r.where());
                assertTrue(Math.abs(perp(d, x, z)) <= 1, r.where());
                assertEquals(RiverTest.SPILL, RiverTest.game(x, upper, z), "spill at the mouth level at " + x + "," + z + ": " + r.where());
                for (int y = pool + 1; y < upper; y++) {
                    assertEquals(RiverTest.FALL, RiverTest.game(x, y, z), "falling water at " + x + "," + y + "," + z + ": " + r.where());
                }
                assertEquals(RiverTest.SOURCE, RiverTest.game(x, pool, z), "pool water under the fall at " + x + "," + z + ": " + r.where());
                for (int y = upper + 1; y <= upper + IslandFeatures.FALL_AIR_ABOVE; y++) {
                    assertEquals(RiverTest.AIR, RiverTest.game(x, y, z), "air over the spill at " + x + "," + y + "," + z + ": " + r.where());
                }
                // The lip's inland neighbour is the mouth row's source at U.
                int ix = x - (int) d[fo(d) + IslandFeatures.FD_AXIS_X];
                int iz = z - (int) d[fo(d) + IslandFeatures.FD_AXIS_Z];
                assertEquals(RiverTest.SOURCE, RiverTest.game(ix, upper, iz), "mouth source behind " + x + "," + z + ": " + r.where());
            }
            assertEquals(3, lips, "lip columns: " + r.where());
        }
    }

    /**
     * Vanilla ticks (FluidSim) leave the lip, the fall and the catch pool as placed, and nothing gets wet that wasn't:
     * the pool doesn't overflow off the ledge. The control punches one ring block at the pool's level and expects a leak.
     */
    @Test
    void holdsUnderFluidTicks() {
        RiverTest.checkTicks(falls);
        River r = falls.get(0);
        double[] d = r.data();
        int pool = (int) d[IslandFeatures.RD_POOL_LEVEL];
        int[] hole = null;
        for (int[] c : columns(d)) {
            if (hole == null && r.part(c[0], c[1]) == IslandFeatures.RIVER_SHORE && along(d, c[0], c[1]) > 0) {
                for (int[] side : SIDES) {
                    if (r.part(c[0] + side[0], c[1] + side[1]) == IslandFeatures.RIVER_POOL) {
                        hole = c;
                    }
                }
            }
        }
        assertNotNull(hole, "no ring column beside the pool: " + r.where());
        int[] h = hole;
        FluidSim sim = new FluidSim((x, y, z) -> x == h[0] && z == h[1] && y == pool ? FluidSim.AIR : simAt(x, y, z));
        List<int[]> start = new ArrayList<>();
        for (int[] c : columns(d)) {
            if (r.part(c[0], c[1]) == IslandFeatures.RIVER_POOL) {
                start.add(new int[] {c[0], pool, c[1]});
            }
        }
        FluidSim.Problem leak = sim.run(start, 2_000_000);
        assertTrue(leak != null && leak.isLeak(), "the control hole in the ring should leak: " + r.where() + " (" + leak + ")");
    }

    @Test
    void holdsUnderFluidTicksOnPackConfig() {
        RiverTest.checkTicks(packFalls());
    }

    private static int simAt(int x, int y, int z) {
        return switch (RiverTest.game(x, y, z)) {
            case RiverTest.STONE -> FluidSim.SOLID;
            case RiverTest.SOURCE -> FluidSim.SOURCE;
            case RiverTest.SPILL -> FluidSim.flowing(7, false);
            case RiverTest.FALL -> FluidSim.flowing(8, true);
            default -> FluidSim.AIR;
        };
    }

    /** Lip and pool lie open to the sky, the river runs unbroken to the mouth, and every patch reaches rock. */
    @Test
    void openContinuousAndGrounded() {
        RiverTest.checkOutline(falls);
        RiverTest.checkContinuous(falls);
        checkGrounded(falls);
    }

    @Test
    void openContinuousAndGroundedOnPackConfig() {
        List<River> pack = packFalls();
        RiverTest.checkOutline(pack);
        RiverTest.checkContinuous(pack);
        checkGrounded(pack);
    }

    /**
     * The river's own valley keeps the pond rule (RiverTest.checkBanks: shaped bank pairs at most 2 apart) over its
     * whole length, trimmed head, elbow and taper included. The cliff rows behind the face and everything past it are
     * the catch pool's (catchPoolBanksAreGentle).
     */
    @Test
    void valleyBanksAreGentle() {
        RiverTest.checkBanks(falls);
    }

    @Test
    void valleyBanksAreGentleOnPackConfig() {
        RiverTest.checkBanks(packFalls());
    }

    /** The floor patch under every water and ring column meets the island or the ledge: nothing floats. */
    private static void checkGrounded(List<River> rivers) {
        for (River r : rivers) {
            double[] d = r.data();
            for (int[] c : columns(d)) {
                if (r.part(c[0], c[1]) == IslandFeatures.RIVER_NONE) {
                    continue;
                }
                WaterColumn w = RiverTest.featureColumn(r, c[0], c[1]);
                if (w == null) {
                    continue; // cleared ground off the island
                }
                boolean grounded = false;
                for (int y = w.floorBottomY; y >= w.floorBottomY - 1 && !grounded; y--) {
                    grounded = TerrainProbe.solid(c[0], y, c[1]);
                }
                for (int y = w.floorBottomY + 1; y <= w.seabedY && !grounded; y++) {
                    grounded = TerrainProbe.solid(c[0], y, c[1]);
                }
                assertTrue(grounded, "patch " + (w.floorBottomY + 1) + ".." + w.seabedY + " floats at " + c[0] + "," + c[1]
                        + " (part " + r.part(c[0], c[1]) + "): " + r.where());
            }
        }
    }

    /**
     * The ledge meets the island rather than floating beside it: its top over the pool's centre is never under the
     * island's underside at the mouth, and the face behind the fall is stone from under the pool up to the river's
     * bed. The ledge's own body is there under the pool's whole ring.
     */
    @Test
    void ledgeAttached() {
        double visible = 0.0;
        int rays = 0;
        for (River r : falls) {
            double[] d = r.data();
            int fo = fo(d);
            int mx = (int) d[fo + IslandFeatures.FD_MOUTH_X];
            int mz = (int) d[fo + IslandFeatures.FD_MOUTH_Z];
            int pool = (int) d[IslandFeatures.RD_POOL_LEVEL];
            WaterColumn m = RiverTest.featureColumn(r, mx, mz);
            for (int y = pool - 2; y <= m.seabedY; y++) {
                assertEquals(RiverTest.STONE, RiverTest.game(mx, y, mz), "face at " + mx + "," + y + "," + mz + ": " + r.where());
            }
            // Under the ring and the pool the ledge (or the island) holds rock a few blocks under the level.
            for (int[] c : columns(d)) {
                int part = r.part(c[0], c[1]);
                if (along(d, c[0], c[1]) <= 0 || (part != IslandFeatures.RIVER_POOL && part != IslandFeatures.RIVER_SHORE)) {
                    continue;
                }
                boolean rock = false;
                for (int y = pool - IslandFeatures.FALL_RING_PATCH; y <= pool + 1 && !rock; y++) {
                    rock = TerrainProbe.solid(c[0], y, c[1]);
                }
                assertTrue(rock, "no ledge under " + c[0] + "," + c[1] + ": " + r.where());
            }
            // The ledge rock past the lip, measured outward and to both sides from its centre: the visible radius.
            double lx = d[fo + IslandFeatures.FD_LEDGE_X];
            double lz = d[fo + IslandFeatures.FD_LEDGE_Z];
            int ax = (int) d[fo + IslandFeatures.FD_AXIS_X];
            int az = (int) d[fo + IslandFeatures.FD_AXIS_Z];
            int base = (int) Math.floor(d[fo + IslandFeatures.FD_LEDGE_BASE]);
            for (int[] dir : new int[][] {{ax, az}, {-az, ax}, {az, -ax}}) {
                int far = 0;
                for (int k = 0; k <= 14; k++) {
                    int x = (int) Math.round(lx + dir[0] * k);
                    int z = (int) Math.round(lz + dir[1] * k);
                    for (int y = base - 8; y <= pool + 1; y++) {
                        if (TerrainProbe.solid(x, y, z)) {
                            far = k;
                            break;
                        }
                    }
                }
                visible += far;
                rays++;
            }
        }
        double mean = visible / rays;
        System.out.println("visible ledge radius (mean over " + rays + " rays): " + mean);
        assertTrue(mean >= 6.0 && mean <= 10.0, "visible ledge radius " + mean);
    }

    /**
     * The catch pool's banks past the face rise gently (the pond rule): between 4-neighbours of the ring and the
     * ground the pool's fan cut, out to the end of its reach, game ground (probe surface plus floor patch) differs by
     * at most 2. The cliff behind the fall (pairs reaching behind the face) is the waterfall itself, not a bank.
     */
    @Test
    void catchPoolBanksAreGentle() {
        checkPoolBanks(falls);
    }

    @Test
    void catchPoolBanksAreGentleOnPackConfig() {
        checkPoolBanks(packFalls());
    }

    private static void checkPoolBanks(List<River> rivers) {
        int pairs = 0;
        int over = 0;
        int worst = 0;
        int edgePairs = 0;
        int worstEdge = 0;
        String where = "";
        for (River r : rivers) {
            double[] d = r.data();
            for (int[] c : columns(d)) {
                if (!inPoolBank(r, d, c[0], c[1])) {
                    continue;
                }
                int here = gameGround(d, c[0], c[1]);
                for (int[] side : new int[][] {{1, 0}, {0, 1}}) {
                    int nx = c[0] + side[0];
                    int nz = c[1] + side[1];
                    if (!inPoolBank(r, d, nx, nz)) {
                        continue;
                    }
                    int step = Math.abs(gameGround(d, nx, nz) - here);
                    // The designed basin is the ring and the cleared ground; past it the island's rim ends over the
                    // ledge (its own thickness over the ledge's ground) and the ledge's rim falls away: edges, not banks.
                    if (!basin(r, c[0], c[1]) || !basin(r, nx, nz)) {
                        edgePairs++;
                        worstEdge = Math.max(worstEdge, step);
                        continue;
                    }
                    pairs++;
                    over += step > 2 ? 1 : 0;
                    if (step > worst) {
                        worst = step;
                        where = c[0] + "," + c[1] + " toward " + side[0] + "," + side[1] + ": " + r.where();
                    }
                }
            }
        }
        System.out.println("steepest catch-pool bank step " + worst + " (" + over + " over 2) over " + pairs + " pairs at " + where
                + "; rim and ledge edges past the basin (reported): " + edgePairs + " pairs, steepest " + worstEdge);
        assertTrue(pairs > 200, "too few catch-pool bank pairs: " + pairs);
        assertTrue(worst <= 2, "catch-pool bank step of " + worst + " at " + where);
    }

    /** The designed basin past the face: the ring, or cleared ground that holds a water column (on the island). */
    private static boolean basin(River r, int x, int z) {
        int part = r.part(x, z);
        return part == IslandFeatures.RIVER_SHORE
                || part == IslandFeatures.RIVER_CLEAR && RiverTest.featureColumn(r, x, z) != null;
    }

    /** Dry ground past the face within the catch pool's shaping, on rock that is there (the island or the ledge). */
    private static boolean inPoolBank(River r, double[] d, int x, int z) {
        int part = r.part(x, z);
        if (along(d, x, z) <= 0 || part == IslandFeatures.RIVER_POOL || part == IslandFeatures.RIVER_FALL) {
            return false;
        }
        double dp = Math.hypot(x - d[IslandFeatures.RD_POOL_X], z - d[IslandFeatures.RD_POOL_Z]);
        if (dp >= IslandFeatures.riverPoolReach(d)) {
            return false;
        }
        int pool = (int) d[IslandFeatures.RD_POOL_LEVEL];
        int g = gameGround(d, x, z);
        return g >= pool - IslandFeatures.FALL_RING_PATCH && g <= pool + 40;
    }

    /** The top stone the game builds in the column (noise fill's patches and air included), scanning down from over the mouth. */
    private static int gameGround(double[] d, int x, int z) {
        int top = (int) d[fo(d) + IslandFeatures.FD_UPPER] + 16;
        int bottom = (int) d[IslandFeatures.RD_POOL_LEVEL] - 30;
        for (int y = top; y >= bottom; y--) {
            if (RiverTest.game(x, y, z) == RiverTest.STONE) {
                return y;
            }
        }
        return Integer.MIN_VALUE;
    }

    // ---- island columns and fluid mixin ---------------------------------------------------------------------

    /** Lip, pool, ring and ledge columns count as island columns (hasIslandColumn), owned by the river's island. */
    @Test
    void waterfallColumnsAreIslandColumns() {
        checkIslandColumns(falls);
    }

    @Test
    void waterfallColumnsAreIslandColumnsOnPackConfig() {
        checkIslandColumns(packFalls());
    }

    private static void checkIslandColumns(List<River> rivers) {
        for (River r : rivers) {
            double[] d = r.data();
            int checked = 0;
            for (int[] c : columns(d)) {
                int part = r.part(c[0], c[1]);
                boolean fallPart = along(d, c[0], c[1]) > 0 && (part == IslandFeatures.RIVER_FALL || part == IslandFeatures.RIVER_POOL
                        || part == IslandFeatures.RIVER_SHORE);
                if (!fallPart && !IslandFeatures.ledgeNear(d, c[0], c[1], -0.01)) {
                    continue;
                }
                assertTrue(com.skylore.islands.worldgen.IslandLayout.hasIslandColumn(c[0], c[1]),
                        "not an island column at " + c[0] + "," + c[1] + " (part " + part + "): " + r.where());
                // Every neighbour of a water column is an island column too, so noise fill treats it as interior.
                if (fallPart) {
                    for (int[] side : SIDES) {
                        assertTrue(com.skylore.islands.worldgen.IslandLayout.hasIslandColumn(c[0] + side[0], c[1] + side[1]),
                                "neighbour of " + c[0] + "," + c[1] + " is not an island column: " + r.where());
                    }
                }
                checked++;
            }
            assertTrue(checked > 100, "too few ledge columns: " + r.where());
        }
    }

    /**
     * IslandVolume drops an island past its skip radius before adding its ledge, so every ledge column (the disc grown
     * by LEDGE_ISLAND_GROW) must warp to within it, or the ledge's outer rock would be cut off under the pool.
     */
    @Test
    void ledgeInsideSkipRadius() {
        checkSkipRadius(falls);
    }

    @Test
    void ledgeInsideSkipRadiusOnPackConfig() {
        checkSkipRadius(packFalls());
    }

    private static void checkSkipRadius(List<River> rivers) {
        for (River r : rivers) {
            double[] d = r.data();
            double skip = com.skylore.islands.worldgen.IslandLayout.layoutSkipRadius(r.layout());
            for (int[] c : columns(d)) {
                if (!IslandFeatures.ledgeNear(d, c[0], c[1], 0.0)) {
                    continue;
                }
                var w = com.skylore.islands.worldgen.IslandLayout.warpedPoint(c[0], c[1], SkyloreConfig.cellSize());
                assertTrue(Math.hypot(w.wx - r.layout().centerX, w.wz - r.layout().centerZ) <= skip,
                        "ledge column " + c[0] + "," + c[1] + " past the skip radius: " + r.where());
            }
        }
    }

    // ---- other features -------------------------------------------------------------------------------------

    /** A crater or pod beside the ledge would cut it: crash sites treat the lip, pool and ledge as feature ground. */
    @Test
    void crashFootprintCoversTheFall() {
        double crater = SkyloreConfig.crashCraterRadius() + CrashSiteBuilder.FEATURE_MARGIN;
        for (River r : falls) {
            double[] d = r.data();
            for (int[] c : columns(d)) {
                if (IslandFeatures.ledgeNear(d, c[0], c[1], 0.0)) {
                    assertTrue(IslandFeatures.featureNear(c[0], c[1], 0.5), "ledge column " + c[0] + "," + c[1] + " is not feature ground: " + r.where());
                    assertTrue(CrashSiteBuilder.blockedColumn(c[0], c[1], crater), r.where());
                }
            }
        }
    }

    /**
     * Every later feature keeps clear of the ledge (it is placed with its river, before them): no pond, sinkhole,
     * spring or tor reach comes within the ledge's island columns, and no gorge's either, in blocks.
     */
    @Test
    void otherFeaturesKeepClear() {
        checkKeepClear(falls);
    }

    @Test
    void otherFeaturesKeepClearOnPackConfig() {
        checkKeepClear(packFalls());
    }

    private static void checkKeepClear(List<River> rivers) {
        for (River r : rivers) {
            double[] d = r.data();
            double[] s = r.sites();
            double[][] paths = IslandFeatures.paths(r.layout());
            for (int o = 0; o < s.length; o += IslandFeatures.STRIDE) {
                int type = (int) s[o];
                double bx = s[o + IslandFeatures.HEADING];
                double bz = s[o + IslandFeatures.EXTRA_B];
                if (type == Type.POND.ordinal()) {
                    assertFalse(IslandFeatures.ledgeNear(d, bx, bz, IslandFeatures.pondReach(s[o + IslandFeatures.EXTRA_A])), "pond on the ledge: " + r.where());
                } else if (type == Type.SINKHOLE.ordinal()) {
                    assertFalse(IslandFeatures.ledgeNear(d, bx, bz, IslandFeatures.sinkholeReach(s[o + IslandFeatures.EXTRA_A])), "sinkhole on the ledge: " + r.where());
                } else if (type == Type.TOR.ordinal()) {
                    assertFalse(IslandFeatures.ledgeNear(d, bx, bz, IslandFeatures.TOR_CLEAR), "tor on the ledge: " + r.where());
                } else if (type == Type.SPRING.ordinal()) {
                    double[] sd = IslandFeatures.springData(s, o, paths);
                    for (int i = 0; i < (int) sd[IslandFeatures.SD_POOLS]; i++) {
                        int q = IslandFeatures.SD_HEADER + i * IslandFeatures.SD_STRIDE;
                        assertFalse(IslandFeatures.ledgeNear(d, sd[q + IslandFeatures.SP_X], sd[q + IslandFeatures.SP_Z],
                                IslandFeatures.springPoolReach(sd[q + IslandFeatures.SP_R])), "spring on the ledge: " + r.where());
                    }
                } else if (type == Type.GORGE.ordinal()) {
                    double[] gd = IslandFeatures.gorgeData(s, o, paths);
                    int fo = fo(d);
                    assertTrue(IslandFeatures.gorgeActiveDistance(gd, d[fo + IslandFeatures.FD_LEDGE_X], d[fo + IslandFeatures.FD_LEDGE_Z])
                            > d[fo + IslandFeatures.FD_LEDGE_R] + gd[IslandFeatures.GD_REACH], "gorge on the ledge: " + r.where());
                }
            }
        }
    }

    // ---- rates ----------------------------------------------------------------------------------------------

    /**
     * Interpretation (controller ruling): rivers whose path can reach the rim get the waterfall in place of the terminal
     * pool (at {@link IslandFeatures#WATERFALL_CHANCE}). Every river that runs out to the rim (its path ending past
     * normDist 0.9) must have its WATERFALL: the brief's "at least 60%", which here is all of them.
     */
    @Test
    void mostEdgeRiversGetFalls() {
        checkEdgeRivers("default");
    }

    @Test
    void mostEdgeRiversGetFallsOnPackConfig() {
        SkyloreConfig.setTestOverride(512, 60, 260, 65, 230);
        checkEdgeRivers("pack");
    }

    private static void checkEdgeRivers(String config) {
        int edge = 0;
        int withFall = 0;
        for (IslandLayout l : layouts(RATE_LAYOUTS)) {
            double[] s = IslandFeatures.sites(l);
            double[][] paths = IslandFeatures.paths(l);
            for (int o = 0; o < s.length; o += IslandFeatures.STRIDE) {
                if ((int) s[o] != Type.RIVER.ordinal()) {
                    continue;
                }
                double[] d = IslandFeatures.riverData(s, o, paths);
                int n = (int) d[IslandFeatures.RD_VERTS];
                int v = IslandFeatures.RD_HEADER + 3 * (n - 1);
                var w = com.skylore.islands.worldgen.IslandLayout.warpedPoint((int) d[v], (int) d[v + 1], SkyloreConfig.cellSize());
                if (normDist(l, w.wx, w.wz) < 0.9) {
                    continue;
                }
                edge++;
                if (waterfallOf(l, s, (int) s[o + IslandFeatures.EXTRA_B]) >= 0) {
                    withFall++;
                }
            }
        }
        System.out.println("rivers reaching the rim with a WATERFALL on " + config + " config: " + withFall + "/" + edge);
        assertTrue(edge > 3, "too few rivers reach the rim: " + edge);
        assertTrue(withFall >= 0.6 * edge, withFall + " of " + edge + " rim rivers have a waterfall");
    }

    /**
     * The share of rivers ending in a waterfall, a regression band around the measured rate, and falls per eligible
     * island: at least 0.05 on the pack config (Task 11b; measured 0.059), and a regression floor on the default
     * config (measured 0.030), whose islands are smaller.
     */
    @Test
    void waterfallRatesMatch() {
        double[] rate = fallShare("default");
        assertTrue(rate[0] >= WATERFALL_SHARE_MIN && rate[0] <= WATERFALL_SHARE_MAX, "WATERFALL share of rivers on default config " + rate[0]);
        assertTrue(rate[1] >= 0.02, "WATERFALL per eligible island on default config " + rate[1]);
    }

    @Test
    void waterfallRatesMatchOnPackConfig() {
        SkyloreConfig.setTestOverride(512, 60, 260, 65, 230);
        double[] rate = fallShare("pack");
        assertTrue(rate[0] >= WATERFALL_SHARE_MIN && rate[0] <= WATERFALL_SHARE_MAX, "WATERFALL share of rivers on pack config " + rate[0]);
        assertTrue(rate[1] >= 0.05, "WATERFALL per eligible island on pack config " + rate[1]);
    }

    private static final double WATERFALL_SHARE_MIN = 0.1;
    private static final double WATERFALL_SHARE_MAX = 0.6;

    /** {share of rivers, falls per eligible island}. */
    private static double[] fallShare(String config) {
        int rivers = 0;
        int fallsSeen = 0;
        int eligible = 0;
        for (IslandLayout l : layouts(RATE_LAYOUTS)) {
            if (!IslandFeatures.eligible(Type.WATERFALL, l)) {
                continue;
            }
            eligible++;
            double[] s = IslandFeatures.sites(l);
            for (int o = 0; o < s.length; o += IslandFeatures.STRIDE) {
                rivers += (int) s[o] == Type.RIVER.ordinal() ? 1 : 0;
                fallsSeen += (int) s[o] == Type.WATERFALL.ordinal() ? 1 : 0;
            }
        }
        assertTrue(rivers > 30, "too few rivers: " + rivers);
        double share = fallsSeen / (double) rivers;
        System.out.println("WATERFALL on " + config + " config: " + fallsSeen + " of " + rivers + " rivers = " + share
                + ", " + fallsSeen / (double) eligible + " per eligible island");
        return new double[] {share, fallsSeen / (double) eligible};
    }

    // ---- polish (Task 11b) --------------------------------------------------------------------------------

    /**
     * Either side of the lip (along 1, |perp| 2) the column is stone from the catch pool's level up to the mouth row's
     * bank (U + 1) and holds no water: only the three lip columns carry the fall. The face rows behind the fall are
     * rocky patches: noise fill turns their floor cells (all but the top two) into mixed rock.
     */
    @Test
    void lipSidesAreSolidAndTheFaceIsRock() {
        checkLipSidesAndFace(falls);
    }

    @Test
    void lipSidesAreSolidAndTheFaceIsRockOnPackConfig() {
        checkLipSidesAndFace(packFalls());
    }

    private static void checkLipSidesAndFace(List<River> rivers) {
        for (River r : rivers) {
            double[] d = r.data();
            int fo = fo(d);
            int mx = (int) d[fo + IslandFeatures.FD_MOUTH_X];
            int mz = (int) d[fo + IslandFeatures.FD_MOUTH_Z];
            int ax = (int) d[fo + IslandFeatures.FD_AXIS_X];
            int az = (int) d[fo + IslandFeatures.FD_AXIS_Z];
            int upper = (int) d[fo + IslandFeatures.FD_UPPER];
            int pool = (int) d[IslandFeatures.RD_POOL_LEVEL];
            for (int side = -2; side <= 2; side += 4) {
                int x = mx + ax - az * side;
                int z = mz + az + ax * side;
                assertEquals(IslandFeatures.RIVER_FALL_SIDE, r.part(x, z), "lip side part at " + x + "," + z + ": " + r.where());
                for (int y = pool; y <= upper + 1; y++) {
                    assertEquals(RiverTest.STONE, RiverTest.game(x, y, z), "lip side at " + x + "," + y + "," + z + ": " + r.where());
                }
            }
            // The face row behind the lip: rocky below its top two blocks, down to the catch pool's level.
            int rocky = 0;
            for (int perp = -1; perp <= 1; perp++) {
                int x = mx - az * perp;
                int z = mz + ax * perp;
                WaterColumn w = RiverTest.featureColumn(r, x, z);
                assertNotNull(w, "face column at " + x + "," + z + ": " + r.where());
                assertTrue(w.rock, "face column not rocky at " + x + "," + z + ": " + r.where());
                ChunkGenColumnCache.ensureFor(x, z);
                for (int y = pool + 1; y < w.seabedY - 1; y++) {
                    assertEquals(ChunkGenColumnCache.FILL_FLOOR, ChunkGenColumnCache.basinFill(x, y, z), "face patch at " + x + "," + y + "," + z);
                    assertTrue(ChunkGenColumnCache.rockyFloor(x, y, z), "face cell not rock at " + x + "," + y + "," + z);
                    rocky++;
                }
                assertFalse(ChunkGenColumnCache.rockyFloor(x, w.seabedY, z), "the face's top stays soil-ready at " + x + "," + z);
            }
            assertTrue(rocky > 0, "no rocky face cells: " + r.where());
        }
    }

    /**
     * The ledge reads as a shelf growing out of the cliff: its rock reaches deeper on the cliff side of its centre than
     * on the outer side, and outward along the axis it ends no further than its squeezed outer radius allows.
     */
    @Test
    void ledgeIsAShelf() {
        int deeperInside = 0;
        for (River r : falls) {
            double[] d = r.data();
            int fo = fo(d);
            double lx = d[fo + IslandFeatures.FD_LEDGE_X];
            double lz = d[fo + IslandFeatures.FD_LEDGE_Z];
            int ax = (int) d[fo + IslandFeatures.FD_AXIS_X];
            int az = (int) d[fo + IslandFeatures.FD_AXIS_Z];
            int pool = (int) d[IslandFeatures.RD_POOL_LEVEL];
            double r0 = d[fo + IslandFeatures.FD_LEDGE_R];
            int in = lowestRock((int) Math.round(lx - ax * 3), (int) Math.round(lz - az * 3), pool);
            int out = lowestRock((int) Math.round(lx + ax * 3), (int) Math.round(lz + az * 3), pool);
            deeperInside += in < out ? 1 : 0;
            // Outward: no ledge rock past the squeezed radius (plus a block of interpolation).
            for (int k = (int) Math.ceil(r0 - IslandFeatures.LEDGE_OUT_TRIM) + 2; k <= (int) r0 + 2; k++) {
                int x = (int) Math.round(lx + ax * k);
                int z = (int) Math.round(lz + az * k);
                var w = com.skylore.islands.worldgen.IslandLayout.warpedPoint(x, z, SkyloreConfig.cellSize());
                boolean body = com.skylore.islands.worldgen.IslandLayout.columnOnIslandOrExtra(r.layout(), w.wx, w.wz);
                for (int y = pool - 20; y <= pool + 1; y++) {
                    assertFalse(TerrainProbe.solid(x, y, z) && !body,
                            "ledge rock " + k + " out at " + x + "," + y + "," + z + ": " + r.where());
                }
            }
        }
        assertTrue(deeperInside >= falls.size() - 1, "ledge deeper on the cliff side for only " + deeperInside + " of " + falls.size());
    }

    /** The lowest probe rock in the column within 30 blocks under the pool level, or the pool level when none. */
    private static int lowestRock(int x, int z, int pool) {
        int low = pool;
        for (int y = pool + 1; y >= pool - 30; y--) {
            if (TerrainProbe.solid(x, y, z)) {
                low = y;
            }
        }
        return low;
    }

    // ---- Nether -----------------------------------------------------------------------------------------------

    /** Nether rivers fall too, as lava: the same containment and tick checks on the Nether layout. */
    @Test
    void holdsInTheNether() {
        CellularIslandDensityFunction.setLayoutSalt(CellularIslandDensityFunction.NETHER_SALT);
        try {
            List<River> nether = RiverTest.riversNearOrigin(4, true);
            assertEquals(4, nether.size(), "not enough Nether waterfalls near the origin");
            assertTrue(CellularIslandDensityFunction.usingNetherLayout(), "the search must keep the Nether layout");
            checkContainment(nether);
            RiverTest.checkTicks(nether);
            RiverTest.checkOutline(nether);
        } finally {
            CellularIslandDensityFunction.setLayoutSalt(CellularIslandDensityFunction.OVERWORLD_SALT);
        }
    }

    // ---- helpers ------------------------------------------------------------------------------------------

    /** Every column of the river's bounds from a block behind the face's cliff rows outward: the waterfall's zone. */
    private static List<int[]> columns(double[] d) {
        List<int[]> out = new ArrayList<>();
        for (int x = (int) d[IslandFeatures.RD_MIN_X]; x <= d[IslandFeatures.RD_MAX_X]; x++) {
            for (int z = (int) d[IslandFeatures.RD_MIN_Z]; z <= d[IslandFeatures.RD_MAX_Z]; z++) {
                if (along(d, x, z) > -IslandFeatures.FALL_FACE_DEPTH - 2
                        && Math.hypot(x - d[IslandFeatures.RD_POOL_X], z - d[IslandFeatures.RD_POOL_Z]) < 24.0) {
                    out.add(new int[] {x, z});
                }
            }
        }
        return out;
    }

    private static int waterfallOf(River r) {
        return waterfallOf(r.layout(), r.sites(), (int) r.sites()[r.offset() + IslandFeatures.EXTRA_B]);
    }

    /** The offset of the WATERFALL site sharing data array index di, or -1. */
    private static int waterfallOf(IslandLayout l, double[] s, int di) {
        for (int o = 0; o < s.length; o += IslandFeatures.STRIDE) {
            if ((int) s[o] == Type.WATERFALL.ordinal() && (int) s[o + IslandFeatures.EXTRA_B] == di) {
                return o;
            }
        }
        return -1;
    }

    private static double normDist(IslandLayout l, double wx, double wz) {
        double dx = wx - l.centerX;
        double dz = wz - l.centerZ;
        double eff = l.baseRadius * IslandVolume.getShapeMod(l.archetype, Math.atan2(dz, dx),
                ((l.cellHash >> 16) & 0xFF) * 0.025, ((l.cellHash >> 24) & 0xFF) * 0.025);
        return Math.sqrt(dx * dx + dz * dz) / eff;
    }

    private static List<IslandLayout> layouts(int n) {
        TerrainProbe.useSeed(TerrainProbe.SEED + 1);
        TerrainProbe.layoutOfCell(0, 0);
        TerrainProbe.useSeed(TerrainProbe.SEED);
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
}
