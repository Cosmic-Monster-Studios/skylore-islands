package com.skylore.islands.worldgen;

import com.skylore.islands.config.SkyloreConfig;
import com.skylore.islands.worldgen.IslandFeatures.Type;
import com.skylore.islands.worldgen.density.CellularIslandDensityFunction.IslandLayout;
import com.skylore.islands.worldgen.density.CellularIslandDensityFunction.WaterColumn;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Sinkholes read against the terrain the game actually builds: {@link TerrainProbe#solid} for interpolated stone,
 * and the production {@link ChunkGenColumnCache#basinFill} for what noise fill puts there (fluid or a floor patch),
 * fill winning over stone as in the game (NoiseChunkMixin sees null for solid). Each check runs under the default
 * config and the pack's (cell 512, altitude 60-260, radius 65-230).
 */
class SinkholeTest {

    private static final int SINKHOLES = 16;
    private static final int[][] SIDES = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};

    /** A sinkhole site with the layout it sits on and its centre column. */
    private record Sinkhole(IslandLayout layout, int offset, int bx, int bz) {
        double[] sites() {
            return IslandFeatures.sites(layout);
        }

        int level() {
            return (int) sites()[offset + IslandFeatures.LEVEL];
        }

        int seabed() {
            return level() - IslandFeatures.SINKHOLE_WATER_DEPTH;
        }

        double r() {
            return sites()[offset + IslandFeatures.EXTRA_A];
        }

        /** The designed wall's radius toward column offset (dx, dz). */
        double wall(double dx, double dz) {
            double d = Math.hypot(dx, dz);
            return IslandFeatures.sinkholeOutline(sites(), offset, d > 1e-9 ? dx / d : 1.0, d > 1e-9 ? dz / d : 0.0);
        }

        /** Half-width of a box holding the shaft, its ring and the lip. */
        int box() {
            return (int) Math.ceil(IslandFeatures.sinkholeReach(r())) + 2;
        }

        String where() {
            return "sinkhole at " + bx + "," + bz + " r " + String.format("%.2f", r()) + " level " + level()
                    + " on cell " + layout.cellX + "," + layout.cellZ;
        }
    }

    private static List<Sinkhole> sinkholes;

    @BeforeAll
    static void findSinkholes() {
        sinkholes = sinkholesNearOrigin(SINKHOLES);
        assertEquals(SINKHOLES, sinkholes.size(), "not enough sinkholes near the origin");
    }

    @AfterEach
    void clearConfig() {
        SkyloreConfig.clearTestOverride();
    }

    private static List<Sinkhole> pack() {
        SkyloreConfig.setTestOverride(512, 60, 260, 65, 230);
        List<Sinkhole> pack = sinkholesNearOrigin(SINKHOLES);
        assertEquals(SINKHOLES, pack.size(), "not enough sinkholes near the origin on pack config");
        return pack;
    }

    private static List<Sinkhole> sinkholesNearOrigin(int wanted) {
        TerrainProbe.useSeed(TerrainProbe.SEED + 1);
        TerrainProbe.layoutOfCell(0, 0);
        com.skylore.islands.worldgen.IslandLayout.layoutContaining(0, 0);
        TerrainProbe.useSeed(TerrainProbe.SEED);
        List<Sinkhole> out = new ArrayList<>();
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
                        if ((int) s[o + IslandFeatures.TYPE] == Type.SINKHOLE.ordinal()) {
                            out.add(new Sinkhole(l, o, (int) s[o + IslandFeatures.HEADING], (int) s[o + IslandFeatures.EXTRA_B]));
                        }
                    }
                }
            }
        }
        return out;
    }

    private static WaterColumn sinkColumn(Sinkhole h, int x, int z) {
        var w = com.skylore.islands.worldgen.IslandLayout.warpedPoint(x, z, SkyloreConfig.cellSize());
        return IslandFeatures.waterColumn(h.layout, x, z, w.wx, w.wz);
    }

    private static int fill(int x, int y, int z) {
        ChunkGenColumnCache.ensureFor(x, z);
        return ChunkGenColumnCache.basinFill(x, y, z);
    }

    private static final int AIR = 0;
    private static final int STONE = 1;
    private static final int SOURCE = 2;

    /** What the game holds at a block: noise fill wins over interpolated stone. */
    private static int game(int x, int y, int z) {
        return switch (fill(x, y, z)) {
            case ChunkGenColumnCache.FILL_FLOOR -> STONE;
            case ChunkGenColumnCache.FILL_FLUID -> SOURCE;
            case ChunkGenColumnCache.FILL_NONE -> TerrainProbe.solid(x, y, z) ? STONE : AIR;
            default -> throw new AssertionError("spill fill in a sinkhole at " + x + "," + y + "," + z);
        };
    }

    private static boolean wet(WaterColumn w) {
        return w != null && w.seabedY < w.waterLevel;
    }

    /** By cell, not identity: a cache eviction can hand back a fresh copy of the same layout. */
    private static boolean onOwnIsland(Sinkhole h, int x, int z) {
        IslandLayout l = com.skylore.islands.worldgen.IslandLayout.layoutContaining(x, z);
        return l != null && l.cellX == h.layout.cellX && l.cellZ == h.layout.cellZ;
    }

    // ---- underside ------------------------------------------------------------------------------------------

    @Test
    void sinkholeFloorAboveUnderside() {
        checkUnderside(sinkholes);
    }

    @Test
    void sinkholeFloorAboveUndersideOnPackConfig() {
        checkUnderside(pack());
    }

    /**
     * At every column of the shaft and the soft band of its wall, the island's stone runs unbroken from the floor
     * (seabedY) down at least {@link IslandFeatures#SINKHOLE_UNDERSIDE} blocks: the lowest solid block of that run is
     * at least 15 under seabedY. Pond columns must also stand on stone at seabedY (no floating water).
     */
    private static void checkUnderside(List<Sinkhole> list) {
        int columns = 0;
        int thinnest = Integer.MAX_VALUE;
        String where = "";
        for (Sinkhole h : list) {
            int seabed = h.seabed();
            for (int x = h.bx - h.box(); x <= h.bx + h.box(); x++) {
                for (int z = h.bz - h.box(); z <= h.bz + h.box(); z++) {
                    double dx = x - h.bx;
                    double dz = z - h.bz;
                    if (Math.hypot(dx, dz) >= h.wall(dx, dz) + IslandFeatures.SINKHOLE_WALL_SOFT) {
                        continue;
                    }
                    assertEquals(STONE, game(x, seabed, z), "no stone at the floor " + seabed + " at " + x + "," + z + ", " + h.where());
                    int y = seabed;
                    while (game(x, y - 1, z) == STONE) {
                        y--;
                    }
                    columns++;
                    if (seabed - y < thinnest) {
                        thinnest = seabed - y;
                        where = x + "," + z + ", " + h.where();
                    }
                    assertTrue(seabed - y >= IslandFeatures.SINKHOLE_UNDERSIDE,
                            "lowest solid y " + y + " only " + (seabed - y) + " under the floor at " + x + "," + z + ", " + h.where());
                }
            }
        }
        System.out.println("thinnest stone under a sinkhole floor: " + thinnest + " blocks at " + where + " (" + columns + " columns)");
        assertTrue(columns > list.size() * 100, "too few shaft columns: " + columns);
    }

    @Test
    void undersideCapHolds() {
        checkCap(sinkholes);
    }

    @Test
    void undersideCapHoldsOnPackConfig() {
        checkCap(pack());
    }

    /**
     * Real islands are so thick under their middle that the underside cap seldom binds, so the check above never
     * sees it. Here every sinkhole's floor is planned again with an absurd depth, so the floor sits at the cap
     * itself: at every column of the shaft and its wall's soft band, the island's real lowest solid block (scanning
     * down from the built floor) must still be at least {@link IslandFeatures#SINKHOLE_UNDERSIDE} under that floor.
     */
    private static void checkCap(List<Sinkhole> list) {
        int sites = 0;
        int tightest = Integer.MAX_VALUE;
        String where = "";
        for (Sinkhole h : list) {
            double capped = IslandFeatures.sinkholeFloor(IslandFeatures.newPlacer(h.layout), h.bx, h.bz, h.r(), 1000.0);
            if (Double.isNaN(capped)) {
                continue;
            }
            sites++;
            int cappedY = h.layout.altitude + (int) capped;
            assertTrue(cappedY <= h.seabed(), "the cap " + cappedY + " is over the built floor: " + h.where());
            for (int x = h.bx - h.box(); x <= h.bx + h.box(); x++) {
                for (int z = h.bz - h.box(); z <= h.bz + h.box(); z++) {
                    double dx = x - h.bx;
                    double dz = z - h.bz;
                    if (Math.hypot(dx, dz) >= h.wall(dx, dz) + IslandFeatures.SINKHOLE_WALL_SOFT) {
                        continue;
                    }
                    int y = h.seabed();
                    while (game(x, y - 1, z) == STONE) {
                        y--;
                    }
                    if (cappedY - y < tightest) {
                        tightest = cappedY - y;
                        where = x + "," + z + ", " + h.where();
                    }
                    assertTrue(cappedY - y >= IslandFeatures.SINKHOLE_UNDERSIDE, "a floor at the cap " + cappedY
                            + " would stand only " + (cappedY - y) + " over the underside at " + x + "," + z + ", " + h.where());
                }
            }
        }
        System.out.println("tightest underside under a floor at the cap: " + tightest + " blocks at " + where + " (" + sites + " sites)");
        assertTrue(sites * 4 >= list.size() * 3, "only " + sites + " of " + list.size() + " sites could take a floor at the cap");
    }

    // ---- open shaft -----------------------------------------------------------------------------------------

    @Test
    void shaftIsOpen() {
        checkOpen(sinkholes);
    }

    @Test
    void shaftIsOpenOnPackConfig() {
        checkOpen(pack());
    }

    /** The highest probe surface on the lip. */
    private static int lipTop(Sinkhole h) {
        return lipSurface(h, true);
    }

    /** The highest (or lowest) probe surface on the lip, a block past the furthest the wall jag can recess it. */
    private static int lipSurface(Sinkhole h, boolean highest) {
        int top = highest ? Integer.MIN_VALUE : Integer.MAX_VALUE;
        for (int i = 0; i < 32; i++) {
            double a = i * (Math.PI * 2.0 / 32);
            double d = h.wall(Math.cos(a), Math.sin(a)) + IslandFeatures.SINKHOLE_JAG_MAX + 1.0;
            int y = TerrainProbe.surfaceY((int) Math.round(h.bx + Math.cos(a) * d), (int) Math.round(h.bz + Math.sin(a) * d));
            top = highest ? Math.max(top, y) : Math.min(top, y);
        }
        return top;
    }

    /**
     * Nothing over the water: at the centre (the brief's check) and at every pond column, the game holds air from
     * the level + 1 up to the lip's surface, so no wall overhangs the pond and no other contribution roofs it.
     */
    private static void checkOpen(List<Sinkhole> list) {
        for (Sinkhole h : list) {
            int level = h.level();
            int lip = lipTop(h);
            assertTrue(lip - level >= IslandFeatures.SINKHOLE_LEAST_DEPTH - IslandFeatures.SINKHOLE_WATER_DEPTH - IslandFeatures.SINKHOLE_LIP_DROP,
                    "lip " + lip + " barely over the water: " + h.where());
            for (int y = level + 1; y <= lip; y++) {
                assertFalse(TerrainProbe.solid(h.bx, y, h.bz), "stone at the centre at y " + y + ": " + h.where());
            }
            int wetColumns = 0;
            for (int x = h.bx - h.box(); x <= h.bx + h.box(); x++) {
                for (int z = h.bz - h.box(); z <= h.bz + h.box(); z++) {
                    if (!wet(sinkColumn(h, x, z))) {
                        continue;
                    }
                    wetColumns++;
                    for (int y = level + 1; y <= lip; y++) {
                        assertEquals(AIR, game(x, y, z), "ground at y " + y + " over the pond at " + x + "," + z + ", " + h.where());
                    }
                }
            }
            assertTrue(wetColumns >= 24, "only " + wetColumns + " pond columns: " + h.where());
        }
    }

    // ---- containment ----------------------------------------------------------------------------------------

    @Test
    void containmentHolds() {
        checkContainment(sinkholes);
    }

    @Test
    void containmentHoldsOnPackConfig() {
        checkContainment(pack());
    }

    /**
     * Against what the game places: the game reads the sinkhole's own water columns; no source touches air below or
     * beside it, nor other water; the pond has open water; vanilla fluid ticks (FluidSim) wet nothing new; and right
     * past the ring the wall is stone at the level (no dry moat between the pond's edge and the wall).
     */
    private static void checkContainment(List<Sinkhole> list) {
        for (Sinkhole h : list) {
            int level = h.level();
            int open = 0;
            List<int[]> start = new ArrayList<>();
            for (int x = h.bx - h.box(); x <= h.bx + h.box(); x++) {
                for (int z = h.bz - h.box(); z <= h.bz + h.box(); z++) {
                    WaterColumn w = sinkColumn(h, x, z);
                    double dx = x - h.bx;
                    double dz = z - h.bz;
                    double d = Math.hypot(dx, dz);
                    if (w == null) {
                        if (d < h.wall(dx, dz) + IslandFeatures.SINKHOLE_RING_OUT + 3 && onOwnIsland(h, x, z)) {
                            assertEquals(STONE, game(x, level, z), "open beside the ring at " + x + "," + level + "," + z + ", " + h.where());
                        }
                        continue;
                    }
                    WaterColumn g = IslandWater.waterColumnAt(x, z);
                    assertNotNull(g, "the game misses the sinkhole's water at " + x + "," + z + ", " + h.where());
                    assertEquals(w.waterLevel, g.waterLevel, "the game reads the level at " + x + "," + z + ", " + h.where());
                    assertEquals(w.seabedY, g.seabedY, "the game reads the bed at " + x + "," + z + ", " + h.where());
                    assertEquals(level, w.waterLevel, "one level per sinkhole: " + h.where());
                    if (!wet(w)) {
                        assertEquals(STONE, game(x, level, z), "ring open at the level at " + x + "," + z + ", " + h.where());
                        continue;
                    }
                    for (int y = w.seabedY + 1; y <= level; y++) {
                        assertEquals(SOURCE, game(x, y, z), "no water at " + x + "," + y + "," + z + ", " + h.where());
                        start.add(new int[] {x, y, z});
                        assertNotEquals(AIR, game(x, y - 1, z), "fluid over air at " + x + "," + y + "," + z + ", " + h.where());
                        for (int[] side : SIDES) {
                            int nx = x + side[0];
                            int nz = z + side[1];
                            assertNotEquals(AIR, game(nx, y, nz), "fluid beside air at " + x + "," + y + "," + z
                                    + " toward " + side[0] + "," + side[1] + ", " + h.where());
                            WaterColumn other = IslandWater.waterColumnAt(nx, nz);
                            assertTrue(other == null || sinkColumn(h, nx, nz) != null, "sinkhole water touches other water at " + nx + "," + nz + ", " + h.where());
                        }
                    }
                    if (game(x, level + 1, z) == AIR) {
                        open++;
                    }
                }
            }
            assertTrue(open >= 24, "only " + open + " open water blocks: " + h.where());
            FluidSim sim = new FluidSim((x, y, z) -> switch (game(x, y, z)) {
                case STONE -> FluidSim.SOLID;
                case SOURCE -> FluidSim.SOURCE;
                default -> FluidSim.AIR;
            });
            FluidSim.Problem p = sim.run(start, 2_000_000);
            assertNull(p, () -> p + ", " + h.where());
        }
    }

    // ---- shape ----------------------------------------------------------------------------------------------

    @Test
    void shaftIsRound() {
        checkRound(sinkholes, "default");
    }

    @Test
    void shaftIsRoundOnPackConfig() {
        checkRound(pack(), "pack");
    }

    private static final int ROUND_ANGLES = 32;

    /** Widens each ray's lo / hi open radius with its open radius at height y. */
    private static void measureRays(Sinkhole h, int y, double[] lo, double[] hi) {
        for (int i = 0; i < ROUND_ANGLES; i++) {
            double a = i * (Math.PI * 2.0 / ROUND_ANGLES);
            double cos = Math.cos(a);
            double sin = Math.sin(a);
            double limit = h.wall(cos, sin) + 8;
            double d = 0;
            while (d < limit && !TerrainProbe.solid((int) Math.round(h.bx + cos * d), y, (int) Math.round(h.bz + sin * d))) {
                d += 0.25;
            }
            lo[i] = Math.min(lo[i], d);
            hi[i] = Math.max(hi[i], d);
        }
    }
    /** Interpolation flattens lobes by up to about 2 blocks; the wall jag moves the wall up to about 2 more. */
    private static final double MAX_WALL_ERROR = 2.0 + IslandFeatures.SINKHOLE_JAG_MAX;
    private static final double MIN_VARYING = 0.5;

    /**
     * Terrain is interpolated on a 4-block grid, so a narrow shaft can come out as a square. At a quarter, half and
     * three quarters of the way from the water up to the lip's lowest point, the open radius (walking out from the centre until the
     * probe finds stone) follows the designed wall within {@link #MAX_WALL_ERROR} blocks at every angle (the corners'
     * flattening plus the wall jag), and over all sinkholes the open radius along the grid's axes and along its
     * diagonals agree within 10% (a square gives about 1.4). The jag must show: on at least {@link #MIN_VARYING} of
     * the rays the wall moves a block or more between depths (the three above, and every 2 blocks from where the jag
     * is full up to the lip).
     */
    private static void checkRound(List<Sinkhole> list, String config) {
        double axis = 0;
        double diagonal = 0;
        int axisN = 0;
        int diagonalN = 0;
        double worst = 0;
        double sumErr = 0;
        int n = 0;
        String where = "";
        int varying = 0;
        int rays = 0;
        for (Sinkhole h : list) {
            int level = h.level();
            // Measured under the lowest point of the lip: higher up, the low side of the rim is open sky.
            int lip = lipSurface(h, false);
            double[] lo = new double[ROUND_ANGLES];
            double[] hi = new double[ROUND_ANGLES];
            java.util.Arrays.fill(lo, Double.MAX_VALUE);
            for (double f : new double[] {0.25, 0.5, 0.75}) {
                int y = (int) Math.round(level + 1 + (lip - level - 1) * f);
                measureRays(h, y, lo, hi);
                for (int i = 0; i < ROUND_ANGLES; i++) {
                    double a = i * (Math.PI * 2.0 / ROUND_ANGLES);
                    double cos = Math.cos(a);
                    double sin = Math.sin(a);
                    double rw = h.wall(cos, sin);
                    double d = 0;
                    while (d < rw + 8 && !TerrainProbe.solid((int) Math.round(h.bx + cos * d), y, (int) Math.round(h.bz + sin * d))) {
                        d += 0.25;
                    }
                    double err = d - rw;
                    sumErr += err;
                    n++;
                    if (Math.abs(err) > worst) {
                        worst = Math.abs(err);
                        where = "angle " + i + " y " + y + " open " + d + " wall " + String.format("%.2f", rw) + ", " + h.where();
                    }
                    if (i % 8 == 0) {
                        axis += d / rw;
                        axisN++;
                    } else if (i % 8 == 4) {
                        diagonal += d / rw;
                        diagonalN++;
                    }
                }
            }
            // The jag: every 2 blocks from where it is full (7 over the water) up to the lip's lowest point.
            for (int y = level + 7; y <= lip - 2; y += 2) {
                measureRays(h, y, lo, hi);
            }
            for (int i = 0; i < ROUND_ANGLES; i++) {
                rays++;
                if (hi[i] - lo[i] >= 1.0) {
                    varying++;
                }
            }
        }
        double varied = varying / (double) rays;
        double ratio = (diagonal / diagonalN) / (axis / axisN);
        System.out.println("sinkhole roundness on " + config + " config: mean open - wall " + String.format("%.2f", sumErr / n)
                + ", worst " + String.format("%.2f", worst) + " at " + where + "; diagonal / axis " + String.format("%.3f", ratio)
                + "; rays whose wall moves a block or more with depth " + String.format("%.2f", varied));
        assertTrue(worst <= MAX_WALL_ERROR, "open radius " + worst + " off the designed wall at " + where);
        // Not a machined bore: along many rays the wall stands in or out by a block or more between depths.
        assertTrue(varied >= MIN_VARYING, "only " + varied + " of rays change with depth: the wall reads machined");
        assertTrue(ratio >= 0.9 && ratio <= 1.1, "diagonal / axis open radius " + ratio + ": the shaft reads square");
    }

    /**
     * Values from the brief: radius in 5 to 9, the wall wobbled within 25%, depth (from the lowest natural ground on
     * the wall to the floor) 20 to 35 unless the underside cap raised the floor, never under 15. The placer's warped
     * radius covers the whole lip, and the site's warped centre is its centre column's.
     */
    @Test
    void sitesUseBriefValues() {
        for (Sinkhole h : sinkholes) {
            double[] s = h.sites();
            double r = h.r();
            assertTrue(r >= 5 && r <= 9 && r >= IslandFeatures.SINKHOLE_MIN_RADIUS, "radius " + r + ": " + h.where());
            double min = Double.MAX_VALUE;
            double max = 0;
            double rim = Double.MAX_VALUE;
            for (int i = 0; i < 64; i++) {
                double a = i * (Math.PI * 2.0 / 64);
                double rw = h.wall(Math.cos(a), Math.sin(a));
                min = Math.min(min, rw);
                max = Math.max(max, rw);
                double[] ns = RiverTest.naturalAndShaped(h.layout, (int) Math.round(h.bx + Math.cos(a) * rw), (int) Math.round(h.bz + Math.sin(a) * rw));
                assertNotNull(ns, "wall off the island: " + h.where());
                rim = Math.min(rim, ns[0]);
            }
            assertTrue(min >= r * 0.75 - 1e-9 && max <= r * 1.25 + 1e-9, "wall outside +-25%: " + h.where());
            assertTrue(max / min >= 1.1, "round wall " + min + " to " + max + ": " + h.where());
            double depth = rim - IslandFeatures.sinkholeFloorDy(s, h.offset, h.layout.altitude);
            // The rim is sampled more finely here than by the generator (64 points against 24), so allow a block.
            assertTrue(depth >= IslandFeatures.SINKHOLE_LEAST_DEPTH - 1 && depth <= IslandFeatures.SINKHOLE_MAX_DEPTH + 1,
                    "depth " + depth + ": " + h.where());
            checkLip(h);
            double reach = IslandFeatures.sinkholeReach(r);
            for (int i = 0; i < 96; i++) {
                double a = i * (Math.PI * 2.0 / 96);
                for (double f = 0.25; f <= 1.0; f += 0.25) {
                    int x = (int) Math.round(h.bx + Math.cos(a) * reach * f);
                    int z = (int) Math.round(h.bz + Math.sin(a) * reach * f);
                    var w = com.skylore.islands.worldgen.IslandLayout.warpedPoint(x, z, SkyloreConfig.cellSize());
                    assertTrue(Math.hypot(w.wx - s[h.offset + IslandFeatures.X], w.wz - s[h.offset + IslandFeatures.Z])
                            <= s[h.offset + IslandFeatures.RADIUS], "placer radius misses column " + x + "," + z + ": " + h.where());
                }
            }
            var c = com.skylore.islands.worldgen.IslandLayout.warpedPoint(h.bx, h.bz, SkyloreConfig.cellSize());
            assertEquals(c.wx, s[h.offset + IslandFeatures.X], 1e-9, h.where());
            assertEquals(c.wz, s[h.offset + IslandFeatures.Z], 1e-9, h.where());
        }
    }

    /**
     * The funnel lip: past the wall the designed surface is lowered by 3 * (1 - out / 4), out being the column's
     * distance past its own wall, and left alone from 4 blocks out to the end of the sinkhole's reach.
     */
    private static void checkLip(Sinkhole h) {
        int lowered = 0;
        int untouched = 0;
        double reach = IslandFeatures.sinkholeReach(h.r());
        for (int i = 0; i < 48; i++) {
            double a = i * (Math.PI * 2.0 / 48);
            double rw = h.wall(Math.cos(a), Math.sin(a));
            for (double past : new double[] {1.0, 3.0, 4.5}) {
                int x = (int) Math.round(h.bx + Math.cos(a) * (rw + past));
                int z = (int) Math.round(h.bz + Math.sin(a) * (rw + past));
                double dx = x - h.bx;
                double dz = z - h.bz;
                double d = Math.hypot(dx, dz);
                double out = d - h.wall(dx, dz);
                double[] ns = RiverTest.naturalAndShaped(h.layout, x, z);
                assertNotNull(ns, "lip off the island: " + h.where());
                if (out > 0 && out < IslandFeatures.SINKHOLE_LIP) {
                    assertEquals(-IslandFeatures.SINKHOLE_LIP_DROP * (1.0 - out / IslandFeatures.SINKHOLE_LIP), ns[1] - ns[0], 1e-9,
                            "lip at " + x + "," + z + " (" + out + " past the wall), " + h.where());
                    lowered++;
                } else if (out >= IslandFeatures.SINKHOLE_LIP && d < reach) {
                    assertEquals(ns[0], ns[1], 1e-9, "ground past the lip moved at " + x + "," + z + ", " + h.where());
                    untouched++;
                }
            }
        }
        assertTrue(lowered >= 80 && untouched > 0, "lip checked on " + lowered + " and " + untouched + " columns: " + h.where());
    }

    // ---- neighbours -----------------------------------------------------------------------------------------

    /**
     * A crash crater centred just past the lip would cut into it, so crash sites treat the sinkhole out to the end
     * of its lip as blocked. Checked at the first column past the lip in 8 directions.
     */
    @Test
    void crashCraterKeepsClearOfSinkholes() {
        double crater = SkyloreConfig.crashCraterRadius() + CrashSiteBuilder.FEATURE_MARGIN;
        int checked = 0;
        for (Sinkhole h : sinkholes) {
            double reach = IslandFeatures.sinkholeReach(h.r());
            assertTrue(IslandFeatures.isFeatureColumn(h.bx, h.bz), "centre is not a feature column: " + h.where());
            for (int i = 0; i < 8; i++) {
                double a = i * (Math.PI / 4);
                int x = (int) Math.round(h.bx + Math.cos(a) * (reach + 0.5));
                int z = (int) Math.round(h.bz + Math.sin(a) * (reach + 0.5));
                if (!onOwnIsland(h, x, z)) {
                    continue;
                }
                assertTrue(IslandFeatures.featureNear(x, z, crater), "crater at " + x + "," + z + " would cut the lip of " + h.where());
                assertTrue(CrashSiteBuilder.blockedColumn(x, z, crater), h.where());
                checked++;
            }
        }
        assertTrue(checked > SINKHOLES * 6, "too few lip columns checked: " + checked);
    }

    /** Ponds and rivers keep their whole shaping clear of the lip (in blocks), so one feature shapes each column. */
    @Test
    void pondsAndRiversKeepClearOfSinkholes() {
        for (Sinkhole h : sinkholes) {
            double[] s = h.sites();
            double reach = IslandFeatures.sinkholeReach(h.r());
            for (int o = 0; o < s.length; o += IslandFeatures.STRIDE) {
                int type = (int) s[o + IslandFeatures.TYPE];
                if (type == Type.POND.ordinal()) {
                    double gap = Math.hypot(h.bx - s[o + IslandFeatures.HEADING], h.bz - s[o + IslandFeatures.EXTRA_B]);
                    assertTrue(gap >= reach + IslandFeatures.pondReach(s[o + IslandFeatures.EXTRA_A]), "pond meets " + h.where());
                } else if (type == Type.RIVER.ordinal()) {
                    double[] d = IslandFeatures.riverData(s, o, IslandFeatures.paths(h.layout));
                    assertTrue(IslandFeatures.riverNearest(d, h.bx, h.bz)[0] >= reach + IslandFeatures.riverReach(d), "river meets " + h.where());
                    assertTrue(Math.hypot(h.bx - d[IslandFeatures.RD_POOL_X], h.bz - d[IslandFeatures.RD_POOL_Z])
                            >= reach + IslandFeatures.riverPoolReach(d), "river pool meets " + h.where());
                }
            }
        }
    }
}
