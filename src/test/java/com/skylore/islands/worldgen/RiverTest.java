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
 * Rivers read against the terrain the game actually builds: {@link TerrainProbe#solid} for stone, and the
 * production {@link ChunkGenColumnCache#basinFill} for what noise fill puts into the air (fluid or a floor patch).
 * Every level change is sealed by a dry sill, so no fluid block may touch air, not even at a cascade.
 */
class RiverTest {

    private static final int RIVERS = 16;
    private static final int[][] SIDES = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};

    /** A river site with the layout it sits on. */
    record River(IslandLayout layout, int offset) {
        double[] sites() {
            return IslandFeatures.sites(layout);
        }

        double[] data() {
            return IslandFeatures.riverData(sites(), offset, IslandFeatures.paths(layout));
        }

        double[] warpedPath() {
            return IslandFeatures.paths(layout)[(int) sites()[offset + IslandFeatures.EXTRA_A]];
        }

        int part(int x, int z) {
            return IslandFeatures.riverPart(data(), x, z);
        }

        String where() {
            double[] d = data();
            return (fall() ? "waterfall river from " : "river from ") + (int) d[IslandFeatures.RD_HEADER] + ","
                    + (int) d[IslandFeatures.RD_HEADER + 1] + " on cell " + layout.cellX + "," + layout.cellZ;
        }

        /** True for a river that ends in a rim waterfall (its RD_POOL_* fields are then the catch pool). */
        boolean fall() {
            return data()[IslandFeatures.RD_FALL] > 0;
        }
    }

    private static List<River> rivers;

    @BeforeAll
    static void findRivers() {
        rivers = riversNearOrigin(RIVERS);
        assertEquals(RIVERS, rivers.size(), "not enough rivers near the origin");
    }

    private static List<River> riversNearOrigin(int wanted) {
        return riversNearOrigin(wanted, false);
    }

    /** The first rivers found ring by ring around cell 0,0: pool rivers, or rim waterfall rivers when falls is set. */
    static List<River> riversNearOrigin(int wanted, boolean falls) {
        // useSeed binds the overworld salt: keep the caller's (WaterfallTest checks the Nether layout too).
        long salt = com.skylore.islands.worldgen.density.CellularIslandDensityFunction.layoutSalt();
        TerrainProbe.useSeed(TerrainProbe.SEED + 1);
        TerrainProbe.layoutOfCell(0, 0);
        com.skylore.islands.worldgen.IslandLayout.layoutContaining(0, 0);
        TerrainProbe.useSeed(TerrainProbe.SEED);
        com.skylore.islands.worldgen.density.CellularIslandDensityFunction.setLayoutSalt(salt);
        List<River> out = new ArrayList<>();
        for (int r = 0; r <= (falls ? 90 : 40) && out.size() < wanted; r++) {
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
                        if ((int) s[o + IslandFeatures.TYPE] == Type.RIVER.ordinal()) {
                            River river = new River(l, o);
                            if (river.fall() == falls) {
                                out.add(river);
                            }
                        }
                    }
                }
            }
        }
        return out;
    }

    @AfterEach
    void clearConfig() {
        SkyloreConfig.clearTestOverride();
    }

    static WaterColumn featureColumn(River r, int x, int z) {
        com.skylore.islands.worldgen.IslandLayout.WarpedPoint w =
                com.skylore.islands.worldgen.IslandLayout.warpedPoint(x, z, SkyloreConfig.cellSize());
        return IslandFeatures.waterColumn(r.layout, x, z, w.wx, w.wz);
    }

    static int fill(int x, int y, int z) {
        ChunkGenColumnCache.ensureFor(x, z);
        return ChunkGenColumnCache.basinFill(x, y, z);
    }

    /** What the game holds at a block: noise fill wins over interpolated stone (NoiseChunkMixin sees null for solid). */
    static final int AIR = 0;
    static final int STONE = 1;
    static final int SOURCE = 2;
    static final int SPILL = 3;
    static final int FALL = 4;

    static int game(int x, int y, int z) {
        switch (fill(x, y, z)) {
            case ChunkGenColumnCache.FILL_FLOOR:
                return STONE;
            case ChunkGenColumnCache.FILL_FLUID:
                return SOURCE;
            case ChunkGenColumnCache.FILL_SPILL:
                return SPILL;
            case ChunkGenColumnCache.FILL_FALL:
                return FALL;
            case ChunkGenColumnCache.FILL_AIR:
                return AIR;
            default:
                return TerrainProbe.solid(x, y, z) ? STONE : AIR;
        }
    }

    static boolean water(int g) {
        return g == SOURCE || g == SPILL || g == FALL;
    }

    static boolean wet(int part) {
        return part == IslandFeatures.RIVER_CHANNEL || part == IslandFeatures.RIVER_POOL || part == IslandFeatures.RIVER_LIP
                || part == IslandFeatures.RIVER_FALL;
    }

    @Test
    void containmentHolds() {
        checkContainment(rivers);
    }

    /** The same checks under the pack's config (cell 512, altitude 60-260, radius 65-230), where islands are bigger. */
    @Test
    void containmentHoldsOnPackConfig() {
        SkyloreConfig.setTestOverride(512, 60, 260, 65, 230);
        List<River> pack = riversNearOrigin(RIVERS);
        assertEquals(RIVERS, pack.size(), "not enough rivers near the origin on pack config");
        checkContainment(pack);
    }

    /**
     * A river's bounding box reaches well past its valley on a bent path, and ponds may sit there: their columns
     * must get the pond's shaping, exactly as if the river were not there.
     */
    @Test
    void pondsInsideRiverBoundsKeepTheirShape() {
        int inBox = 0;
        for (int cx = -40; cx <= 40; cx++) {
            for (int cz = -40; cz <= 40; cz++) {
                IslandLayout l = TerrainProbe.layoutOfCell(cx, cz);
                if (l == null) {
                    continue;
                }
                double[] s = IslandFeatures.sites(l);
                double[][] paths = IslandFeatures.paths(l);
                List<double[]> riverData = new ArrayList<>();
                List<Integer> ponds = new ArrayList<>();
                for (int o = 0; o < s.length; o += IslandFeatures.STRIDE) {
                    if ((int) s[o] == Type.RIVER.ordinal()) {
                        riverData.add(IslandFeatures.riverData(s, o, paths));
                    } else if ((int) s[o] == Type.POND.ordinal()) {
                        ponds.add(o);
                    }
                }
                if (riverData.isEmpty() || ponds.isEmpty()) {
                    continue;
                }
                // Columns of each pond's reach, with what surfaceAdjust gives now and with the river removed.
                List<int[]> cols = new ArrayList<>();
                List<Double> actual = new ArrayList<>();
                for (int o : ponds) {
                    int bx = (int) s[o + IslandFeatures.HEADING];
                    int bz = (int) s[o + IslandFeatures.EXTRA_B];
                    double pondReach = IslandFeatures.pondReach(s[o + IslandFeatures.EXTRA_A]);
                    int reach = (int) Math.ceil(pondReach);
                    for (int x = bx - reach; x <= bx + reach; x += 2) {
                        for (int z = bz - reach; z <= bz + reach; z += 2) {
                            if (Math.hypot(x - bx, z - bz) >= pondReach) {
                                continue; // the box corners lie past the pond's shaping, where only the river shapes
                            }
                            cols.add(new int[] {x, z});
                            var w = warp(x, z);
                            actual.add(IslandFeatures.surfaceAdjust(l, x, z, w.wx, w.wz, 20.0));
                            for (double[] d : riverData) {
                                if (x >= d[IslandFeatures.RD_MIN_X] && x <= d[IslandFeatures.RD_MAX_X]
                                        && z >= d[IslandFeatures.RD_MIN_Z] && z <= d[IslandFeatures.RD_MAX_Z]) {
                                    inBox++;
                                }
                            }
                        }
                    }
                }
                double[] pondOnly = new double[ponds.size() * IslandFeatures.STRIDE];
                for (int i = 0; i < ponds.size(); i++) {
                    System.arraycopy(s, ponds.get(i), pondOnly, i * IslandFeatures.STRIDE, IslandFeatures.STRIDE);
                }
                try {
                    IslandFeatures.publish(l, pondOnly, new double[0][]);
                    for (int i = 0; i < cols.size(); i++) {
                        int[] c = cols.get(i);
                        var w = warp(c[0], c[1]);
                        assertEquals(IslandFeatures.surfaceAdjust(l, c[0], c[1], w.wx, w.wz, 20.0), actual.get(i), 0.0,
                                "pond shaping lost at " + c[0] + "," + c[1] + " on cell " + cx + "," + cz);
                    }
                } finally {
                    IslandFeatures.publish(l, s, paths);
                }
            }
        }
        assertTrue(inBox > 0, "no pond column inside a river's bounding box: the test would pass vacuously");
    }

    /**
     * Against what the game places: no source touches air (below or beside), so a river only spills where it is
     * built to; spill and falling cells sit only in a sill's lip columns, on water or solid ground; every step has
     * a spill on its lip; and every 8 blocks of path have open water.
     */
    static void checkContainment(List<River> rivers) {
        for (River r : rivers) {
            double[] d = r.data();
            double length = d[IslandFeatures.RD_LENGTH];
            int bins = (int) Math.ceil(length / 8.0) + 1;
            int[] open = new int[bins];
            int steps = (int) d[IslandFeatures.RD_STEPS];
            int[] spills = new int[steps];
            int columns = 0;
            for (int x = (int) d[IslandFeatures.RD_MIN_X]; x <= d[IslandFeatures.RD_MAX_X]; x++) {
                for (int z = (int) d[IslandFeatures.RD_MIN_Z]; z <= d[IslandFeatures.RD_MAX_Z]; z++) {
                    int part = r.part(x, z);
                    if (part == IslandFeatures.RIVER_NONE) {
                        continue;
                    }
                    WaterColumn w = featureColumn(r, x, z);
                    if (w == null && part == IslandFeatures.RIVER_CLEAR) {
                        continue; // a waterfall's cleared ground needs the island's surface: off the island there is none
                    }
                    assertNotNull(w, "river part without a water column at " + x + "," + z + ", " + r.where());
                    WaterColumn game = IslandWater.waterColumnAt(x, z);
                    assertNotNull(game, "the game misses the river at " + x + "," + z + ", " + r.where());
                    assertEquals(w.waterLevel, game.waterLevel, "the game reads the river's level at " + x + "," + z + ", " + r.where());
                    assertEquals(w.seabedY, game.seabedY, "the game reads the river's bed at " + x + "," + z + ", " + r.where());
                    assertEquals(w.spillY, game.spillY, "the game reads the river's spill at " + x + "," + z + ", " + r.where());
                    if (!wet(part) && part != IslandFeatures.RIVER_SILL) {
                        assertEquals(WaterColumn.NO_SPILL, w.spillY, "spill off the lip at " + x + "," + z + ", " + r.where());
                        continue;
                    }
                    columns++;
                    // No ground over the water: another contribution merged over the river would show here. A waterfall's
                    // lip and catch pool clear their air at noise fill (FILL_AIR), whatever the probe's terrain says;
                    // the game-model checks below and checkOutline hold them.
                    int surface = TerrainProbe.surfaceY(x, z);
                    boolean pastFace = pastFace(d, x, z);
                    assertTrue(pastFace || surface <= w.waterLevel + 2, "ground at " + surface + " over water " + w.waterLevel + " at " + x + "," + z + ", " + r.where());
                    double s = IslandFeatures.riverNearest(d, x, z)[1];
                    int top = Math.max(w.waterLevel, w.spillY);
                    for (int y = w.seabedY + 1; y <= top; y++) {
                        int g = game(x, y, z);
                        if (g == SPILL || g == FALL) {
                            assertTrue(part == IslandFeatures.RIVER_LIP || part == IslandFeatures.RIVER_FALL,
                                    "flowing water off the lip at " + x + "," + y + "," + z + ", " + r.where());
                            assertTrue(game(x, y - 1, z) != AIR, "flowing water over air at " + x + "," + y + "," + z + ", " + r.where());
                            if (g == SPILL && part == IslandFeatures.RIVER_LIP) {
                                spills[stepOf(d, s)]++;
                            }
                            continue;
                        }
                        if (g != SOURCE) {
                            continue;
                        }
                        assertTrue(game(x, y - 1, z) != AIR, "fluid over air at " + x + "," + y + "," + z + ", " + r.where());
                        for (int[] side : SIDES) {
                            int nx = x + side[0];
                            int nz = z + side[1];
                            assertTrue(game(nx, y, nz) != AIR,
                                    "fluid beside air at " + x + "," + y + "," + z + " toward " + side[0] + "," + side[1] + ", " + r.where());
                            WaterColumn other = IslandWater.waterColumnAt(nx, nz);
                            if (other != null && r.part(nx, nz) == IslandFeatures.RIVER_NONE) {
                                fail("river fluid touches other water at " + nx + "," + nz + ", " + r.where());
                            }
                        }
                        if (y == w.waterLevel && game(x, y + 1, z) == AIR) {
                            open[Math.min(bins - 1, (int) (Math.max(0.0, s) / 8.0))]++;
                        }
                    }
                }
            }
            assertTrue(columns > 0, "no water columns: " + r.where());
            for (int j = 0; j < steps; j++) {
                assertTrue(spills[j] > 0, "no spill at step " + j + " of " + r.where());
            }
            // Water along the whole path: every 8 blocks of river has open water, not a stone-filled channel.
            for (int b = 0; b + 1 < bins; b++) {
                assertTrue(open[b] >= 4, "only " + open[b] + " open water blocks at " + (b * 8) + " to " + (b * 8 + 8)
                        + " blocks along " + r.where());
            }
        }
    }

    /** True for a column past a waterfall's face (along the chute axis beyond the mouth row); false for pool rivers. */
    static boolean pastFace(double[] d, int x, int z) {
        return alongFace(d, x, z) > 0;
    }

    /** A column's distance out past a waterfall's mouth row along the chute axis; minus infinity for a pool river. */
    static int alongFace(double[] d, int x, int z) {
        int fo = (int) d[IslandFeatures.RD_FALL];
        if (fo <= 0) {
            return Integer.MIN_VALUE;
        }
        return (x - (int) d[fo + IslandFeatures.FD_MOUTH_X]) * (int) d[fo + IslandFeatures.FD_AXIS_X]
                + (z - (int) d[fo + IslandFeatures.FD_MOUTH_Z]) * (int) d[fo + IslandFeatures.FD_AXIS_Z];
    }

    /** The step whose spill a lip column at arclength s belongs to: the last step at or before s. */
    private static int stepOf(double[] d, double s) {
        int so = IslandFeatures.riverStepOffset(d);
        int j = 0;
        for (int i = 0; i < (int) d[IslandFeatures.RD_STEPS]; i++) {
            if (d[so + IslandFeatures.RD_STEP_STRIDE * i] <= s) {
                j = i;
            }
        }
        return j;
    }

    /** The block column on the path at arclength s. */
    private static int[] pathColumn(double[] d, double s) {
        int n = (int) d[IslandFeatures.RD_VERTS];
        int v = IslandFeatures.RD_HEADER;
        int i = 0;
        while (i + 2 < n && s > d[v + 3 * (i + 1) + 2]) {
            i++;
        }
        double s0 = d[v + 3 * i + 2];
        double s1 = d[v + 3 * i + 5];
        double f = s1 > s0 ? Math.max(0.0, Math.min(1.0, (s - s0) / (s1 - s0))) : 0.0;
        return new int[] {(int) Math.round(d[v + 3 * i] + (d[v + 3 * i + 3] - d[v + 3 * i]) * f),
                (int) Math.round(d[v + 3 * i + 1] + (d[v + 3 * i + 4] - d[v + 3 * i + 1]) * f)};
    }

    /**
     * One flowing stream, not a chain of pools: walking the path a block at a time, the top block of the centre
     * column is water everywhere except at most one block in a row.
     */
    @Test
    void riverIsContinuous() {
        checkContinuous(rivers);
    }

    @Test
    void riverIsContinuousOnPackConfig() {
        SkyloreConfig.setTestOverride(512, 60, 260, 65, 230);
        checkContinuous(riversNearOrigin(RIVERS));
    }

    static void checkContinuous(List<River> rivers) {
        for (River r : rivers) {
            double[] d = r.data();
            int top = (int) d[IslandFeatures.RD_LEVEL0] + 6;
            int bottom = (int) d[IslandFeatures.RD_POOL_LEVEL] - 8;
            int run = 0;
            for (double s = 0.0; s <= d[IslandFeatures.RD_LENGTH]; s += 1.0) {
                int[] c = pathColumn(d, s);
                int g = AIR;
                int y = top;
                for (; y >= bottom && g == AIR; y--) {
                    g = game(c[0], y, c[1]);
                }
                run = water(g) ? 0 : run + 1;
                assertTrue(run <= 1, "no water at the surface for " + run + " blocks up to " + c[0] + "," + (y + 1) + "," + c[1]
                        + " (" + (int) s + " blocks along), " + r.where());
            }
        }
    }

    /**
     * Vanilla water ticks (modelled by {@link FluidSim}) leave every river as placed: each placed flowing cell is
     * already what a tick makes of it, and no source creeps out over a sill, a bank or the island.
     */
    @Test
    void spillsHoldUnderFluidTicks() {
        checkTicks(rivers);
    }

    @Test
    void spillsHoldUnderFluidTicksOnPackConfig() {
        SkyloreConfig.setTestOverride(512, 60, 260, 65, 230);
        checkTicks(riversNearOrigin(RIVERS));
    }

    static void checkTicks(List<River> rivers) {
        for (River r : rivers) {
            double[] d = r.data();
            FluidSim sim = new FluidSim((x, y, z) -> switch (game(x, y, z)) {
                case STONE -> FluidSim.SOLID;
                case SOURCE -> FluidSim.SOURCE;
                case SPILL -> FluidSim.flowing(7, false);
                case FALL -> FluidSim.flowing(8, true);
                default -> FluidSim.AIR;
            });
            List<int[]> start = new ArrayList<>();
            for (int x = (int) d[IslandFeatures.RD_MIN_X]; x <= d[IslandFeatures.RD_MAX_X]; x++) {
                for (int z = (int) d[IslandFeatures.RD_MIN_Z]; z <= d[IslandFeatures.RD_MAX_Z]; z++) {
                    int part = r.part(x, z);
                    if (!wet(part) && part != IslandFeatures.RIVER_SILL) {
                        continue;
                    }
                    WaterColumn w = featureColumn(r, x, z);
                    for (int y = w.seabedY + 1; y <= Math.max(w.waterLevel, w.spillY); y++) {
                        start.add(new int[] {x, y, z});
                    }
                }
            }
            FluidSim.Problem p = sim.run(start, 2_000_000);
            assertNull(p, () -> p + ", " + r.where());
        }
    }

    /**
     * The water's edge follows the river's own water columns, not the 4-block terrain corners: every channel, lip
     * and pool column is open at its level with nothing over it for 6 blocks. The game puts fluid over stone at the
     * level (noise fill wins), so stone there would show as a dry or roofed edge only above it; the probe holds both.
     * Allowed: 1 in 2000 columns, the pond rule.
     */
    @Test
    void outlineSetByWaterColumns() {
        checkOutline(rivers);
    }

    @Test
    void outlineSetByWaterColumnsOnPackConfig() {
        SkyloreConfig.setTestOverride(512, 60, 260, 65, 230);
        checkOutline(riversNearOrigin(RIVERS));
    }

    static void checkOutline(List<River> rivers) {
        int poking = 0;
        int columns = 0;
        StringBuilder worst = new StringBuilder();
        for (River r : rivers) {
            double[] d = r.data();
            for (int x = (int) d[IslandFeatures.RD_MIN_X]; x <= d[IslandFeatures.RD_MAX_X]; x++) {
                for (int z = (int) d[IslandFeatures.RD_MIN_Z]; z <= d[IslandFeatures.RD_MAX_Z]; z++) {
                    if (!wet(r.part(x, z))) {
                        continue;
                    }
                    int level = featureColumn(r, x, z).waterLevel;
                    columns++;
                    boolean open = true;
                    for (int y = level; y <= level + 6 && open; y++) {
                        open = game(x, y, z) != STONE;
                    }
                    if (!open && poking++ < 12) {
                        worst.append("\n  ").append(x).append(',').append(z).append(" part ").append(r.part(x, z)).append(" level ").append(level)
                                .append(" surface ").append(TerrainProbe.surfaceY(x, z)).append(" in ").append(r.where());
                    }
                }
            }
        }
        System.out.println("river columns not open at the level: " + poking + " of " + columns);
        assertTrue(poking * 2000 <= columns, poking + " of " + columns + " columns: terrain pokes through river water" + worst);
    }

    /**
     * Banks rise gently from the water (the pond rule): between the shore and the end of the river's shaping, no
     * column's ground (with the floor patch the game lays on the shore ring) differs from a 4-neighbour's by more
     * than 2 blocks wherever the river reshaped either of them. Pairs left at natural ground are reported, not
     * held: natural ledges (TerrainSteps) can be taller.
     */
    @Test
    void banksAreGentle() {
        checkBanks(rivers);
    }

    @Test
    void banksAreGentleOnPackConfig() {
        SkyloreConfig.setTestOverride(512, 60, 260, 65, 230);
        checkBanks(riversNearOrigin(RIVERS));
    }

    static void checkBanks(List<River> rivers) {
        int over = 0;
        int worstStep = 0;
        int worstNatural = 0;
        int pairs = 0;
        String where = "";
        for (River r : rivers) {
            double[] d = r.data();
            for (int x = (int) d[IslandFeatures.RD_MIN_X]; x <= d[IslandFeatures.RD_MAX_X]; x++) {
                for (int z = (int) d[IslandFeatures.RD_MIN_Z]; z <= d[IslandFeatures.RD_MAX_Z]; z++) {
                    if (!inBank(r, x, z)) {
                        continue;
                    }
                    int here = groundY(x, z);
                    boolean shapedHere = reshaped(r, x, z);
                    for (int[] side : new int[][] {{1, 0}, {0, 1}}) {
                        int nx = x + side[0];
                        int nz = z + side[1];
                        if (!inBank(r, nx, nz)) {
                            continue;
                        }
                        int step = Math.abs(groundY(nx, nz) - here);
                        if (!shapedHere && !reshaped(r, nx, nz)) {
                            worstNatural = Math.max(worstNatural, step);
                            continue;
                        }
                        pairs++;
                        if (step > 2) {
                            over++;
                        }
                        if (step > worstStep) {
                            worstStep = step;
                            where = x + "," + z + " toward " + side[0] + "," + side[1] + ", " + r.where();
                        }
                    }
                }
            }
        }
        System.out.println("steepest shaped river bank step " + worstStep + " (" + over + " over 2) over " + pairs
                + " pairs at " + where + "; steepest natural step " + worstNatural);
        assertTrue(pairs > 1000, "too few bank pairs: " + pairs);
        assertTrue(worstStep <= 2, "bank step of " + worstStep + " at " + where);
    }

    /** The top stone the game builds: the probe's surface, or the floor patch over it (the shore ring's bank). */
    static int groundY(int x, int z) {
        int y = TerrainProbe.surfaceY(x, z);
        while (fill(x, y + 1, z) == ChunkGenColumnCache.FILL_FLOOR) {
            y++;
        }
        return y;
    }

    /** Dry ground of the river's shaping (the shore ring out to its reach), on the river's own island. */
    private static boolean inBank(River r, int x, int z) {
        double[] d = r.data();
        // A waterfall's cliff (the face and the rows just behind it, where interpolation runs down to the catch pool)
        // and everything past it are WaterfallTest's to check.
        if (alongFace(d, x, z) > -FACE_ROWS) {
            return false;
        }
        int part = r.part(x, z);
        if (part != IslandFeatures.RIVER_NONE && part != IslandFeatures.RIVER_SHORE) {
            return false;
        }
        double[] near = IslandFeatures.riverNearest(d, x, z);
        double pool = Math.hypot(x - d[IslandFeatures.RD_POOL_X], z - d[IslandFeatures.RD_POOL_Z]);
        if (near[0] >= IslandFeatures.riverReach(d) && pool >= IslandFeatures.riverPoolReach(d)) {
            return false;
        }
        IslandLayout l = com.skylore.islands.worldgen.IslandLayout.layoutContaining(x, z);
        return l != null && l.cellX == r.layout.cellX && l.cellZ == r.layout.cellZ;
    }

    /** Rows behind a waterfall's face that bank checks leave to WaterfallTest: the face rows and one interpolation cell. */
    private static final int FACE_ROWS = IslandFeatures.FALL_FACE_DEPTH + 4;

    /** True when the river moved this column's designed surface by half a block or more. */
    private static boolean reshaped(River r, int x, int z) {
        double[] ns = naturalAndShaped(r.layout, x, z);
        return ns != null && Math.abs(ns[1] - ns[0]) >= 0.5;
    }

    /** {natural baseTop, shaped top} at the column, or null off the island. */
    static double[] naturalAndShaped(IslandLayout l, int x, int z) {
        var w = warp(x, z);
        double dx = w.wx - l.centerX;
        double dz = w.wz - l.centerZ;
        double angle = Math.atan2(dz, dx);
        double eff = l.baseRadius * IslandVolume.getShapeMod(l.archetype, angle,
                ((l.cellHash >> 16) & 0xFF) * 0.025, ((l.cellHash >> 24) & 0xFF) * 0.025);
        double nd = Math.hypot(dx, dz) / eff;
        if (nd >= 1.0) {
            return null;
        }
        double smooth = Math.cos(nd * (Math.PI / 2.0));
        return new double[] {IslandSurface.baseTop(l, x, z, w.wx, w.wz, nd, angle, smooth),
                IslandSurface.top(l, x, z, w.wx, w.wz, nd, angle, smooth)};
    }

    /** Neighbouring columns of one river never differ by more than one cascade (2 blocks). */
    @Test
    void dropsAreSmall() {
        for (River r : rivers) {
            double[] d = r.data();
            int pairs = 0;
            for (int x = (int) d[IslandFeatures.RD_MIN_X]; x <= d[IslandFeatures.RD_MAX_X]; x++) {
                for (int z = (int) d[IslandFeatures.RD_MIN_Z]; z <= d[IslandFeatures.RD_MAX_Z]; z++) {
                    int part = r.part(x, z);
                    if (!wet(part) && part != IslandFeatures.RIVER_SILL) {
                        continue;
                    }
                    int level = featureColumn(r, x, z).waterLevel;
                    for (int[] side : new int[][] {{1, 0}, {0, 1}}) {
                        int np = r.part(x + side[0], z + side[1]);
                        if (!wet(np) && np != IslandFeatures.RIVER_SILL) {
                            continue;
                        }
                        int other = featureColumn(r, x + side[0], z + side[1]).waterLevel;
                        assertTrue(Math.abs(level - other) <= 2, "levels " + level + " and " + other + " at " + x + "," + z + ", " + r.where());
                        pairs++;
                    }
                }
            }
            assertTrue(pairs > 20, "too few river pairs: " + r.where());
            // Along the path the level never rises, and every step is 1 or 2 blocks.
            int steps = (int) d[IslandFeatures.RD_STEPS];
            int stepAt = IslandFeatures.riverStepOffset(d);
            int level = (int) d[IslandFeatures.RD_LEVEL0];
            double last = -1;
            for (int i = 0; i < steps; i++) {
                double sigma = d[stepAt + IslandFeatures.RD_STEP_STRIDE * i];
                int after = (int) d[stepAt + IslandFeatures.RD_STEP_STRIDE * i + 1];
                double w = d[stepAt + IslandFeatures.RD_STEP_STRIDE * i + 2];
                assertTrue(sigma - w > last, "sills overlap or touch: " + r.where());
                assertTrue(i == 0 || sigma - d[stepAt + IslandFeatures.RD_STEP_STRIDE * (i - 1)] >= IslandFeatures.RIVER_SAMPLE - 1e-9,
                        "steps closer than " + IslandFeatures.RIVER_SAMPLE + " blocks: " + r.where());
                assertTrue(level - after == 1 || level - after == 2, "drop " + (level - after) + ": " + r.where());
                level = after;
                last = sigma + w;
            }
            assertEquals(level, (int) d[IslandFeatures.RD_POOL_LEVEL], "the pool sits at the river's last level: " + r.where());
        }
    }

    /** The pond rule: the floor patch under every water column reaches the ground. */
    @Test
    void waterNotFloating() {
        for (River r : rivers) {
            double[] d = r.data();
            for (int x = (int) d[IslandFeatures.RD_MIN_X]; x <= d[IslandFeatures.RD_MAX_X]; x++) {
                for (int z = (int) d[IslandFeatures.RD_MIN_Z]; z <= d[IslandFeatures.RD_MAX_Z]; z++) {
                    if (r.part(x, z) == IslandFeatures.RIVER_NONE) {
                        continue;
                    }
                    WaterColumn w = featureColumn(r, x, z);
                    int surface = TerrainProbe.surfaceY(x, z);
                    // The floor patch fills floorBottomY < y <= seabedY (4 deep, deeper on banks that hold the upper
                    // level past a step): it must reach the ground.
                    assertTrue(TerrainProbe.solid(x, w.seabedY, z) || surface >= w.floorBottomY,
                            "seabed " + w.seabedY + " (patch to " + (w.floorBottomY + 1) + ") over surface " + surface
                                    + " at " + x + "," + z + " (part " + r.part(x, z) + "), " + r.where());
                }
            }
        }
    }

    private static double normDist(IslandLayout l, double wx, double wz) {
        double dx = wx - l.centerX;
        double dz = wz - l.centerZ;
        double eff = l.baseRadius * IslandVolume.getShapeMod(l.archetype, Math.atan2(dz, dx),
                ((l.cellHash >> 16) & 0xFF) * 0.025, ((l.cellHash >> 24) & 0xFF) * 0.025);
        return Math.sqrt(dx * dx + dz * dz) / eff;
    }

    private static com.skylore.islands.worldgen.IslandLayout.WarpedPoint warp(double x, double z) {
        return com.skylore.islands.worldgen.IslandLayout.warpedPoint((int) Math.round(x), (int) Math.round(z), SkyloreConfig.cellSize());
    }

    /** Values from the brief: 4 to 6 points from normDist ~0.3 to a pool at ~0.8, half-width 2 to 4, depth 2 to 3. */
    @Test
    void sitesUseBriefValues() {
        for (River r : rivers) {
            double[] s = r.sites();
            double[] d = r.data();
            double half = d[IslandFeatures.RD_HALF];
            double depth = d[IslandFeatures.RD_DEPTH];
            int n = (int) d[IslandFeatures.RD_VERTS];
            assertTrue(half >= 2 && half <= 4, "half-width " + half + ": " + r.where());
            assertTrue(depth >= 2 && depth <= 3, "depth " + depth + ": " + r.where());
            assertTrue(n >= 4 && n <= 6, n + " points: " + r.where());
            assertTrue(d[IslandFeatures.RD_LENGTH] >= IslandFeatures.RIVER_MIN_LENGTH - 1.5, "river only " + d[IslandFeatures.RD_LENGTH] + " long: " + r.where());
            int v = IslandFeatures.RD_HEADER;
            var src = warp(d[v], d[v + 1]);
            var end = warp(d[v + 3 * (n - 1)], d[v + 3 * (n - 1) + 1]);
            assertEquals(src.wx, s[r.offset + IslandFeatures.X], 1e-9, r.where());
            assertEquals(src.wz, s[r.offset + IslandFeatures.Z], 1e-9, r.where());
            double n0 = normDist(r.layout, src.wx, src.wz);
            double n1 = normDist(r.layout, end.wx, end.wz);
            assertTrue(n0 >= 0.25 && n0 <= 0.5, "source at normDist " + n0 + ": " + r.where());
            assertTrue(n1 >= 0.64 && n1 <= 0.85, "pool at normDist " + n1 + ": " + r.where());
            assertEquals(d[v + 3 * (n - 1)], d[IslandFeatures.RD_POOL_X], 0.0, "the pool closes the path: " + r.where());
            assertEquals(d[v + 3 * (n - 1) + 1], d[IslandFeatures.RD_POOL_Z], 0.0, "the pool closes the path: " + r.where());
            // Heading turns at most 35 degrees per segment, measured on the drawn (warped) points.
            for (int i = 1; i + 1 < n; i++) {
                var a = warp(d[v + 3 * (i - 1)], d[v + 3 * (i - 1) + 1]);
                var b = warp(d[v + 3 * i], d[v + 3 * i + 1]);
                var c = warp(d[v + 3 * (i + 1)], d[v + 3 * (i + 1) + 1]);
                double h1 = Math.atan2(b.wz - a.wz, b.wx - a.wx);
                double h2 = Math.atan2(c.wz - b.wz, c.wx - b.wx);
                double turn = Math.abs(Math.IEEEremainder(h2 - h1, Math.PI * 2.0));
                // 35 degrees as drawn, plus the rounding of each vertex to its column on short segments.
                assertTrue(turn <= Math.toRadians(45), "turn of " + Math.toDegrees(turn) + " degrees: " + r.where());
            }
            // The warped core and radius cover every column containment relies on: channel plus bank, and the pool's bank.
            double[] core = r.warpedPath();
            double radius = s[r.offset + IslandFeatures.RADIUS];
            for (int x = (int) d[IslandFeatures.RD_MIN_X]; x <= d[IslandFeatures.RD_MAX_X]; x++) {
                for (int z = (int) d[IslandFeatures.RD_MIN_Z]; z <= d[IslandFeatures.RD_MAX_Z]; z++) {
                    double[] near = IslandFeatures.riverNearest(d, x, z);
                    double pool = Math.hypot(x - d[IslandFeatures.RD_POOL_X], z - d[IslandFeatures.RD_POOL_Z]);
                    if (near[0] > half + IslandFeatures.RIVER_BANK && pool > IslandFeatures.riverPoolBank(d[IslandFeatures.RD_POOL_R])) {
                        continue;
                    }
                    var w = warp(x, z);
                    assertTrue(IslandFeatures.polylineDistance(core, w.wx, w.wz) <= radius,
                            "placer radius misses column " + x + "," + z + ": " + r.where());
                }
            }
        }
    }

    private static double damping(River r, int x, int z) {
        var w = warp(x, z);
        return IslandFeatures.noiseDamping(r.layout, x, z, w.wx, w.wz);
    }

    @Test
    void noiseDampedOverRivers() {
        for (River r : rivers) {
            double[] d = r.data();
            int v = IslandFeatures.RD_HEADER;
            int x = (int) Math.round((d[v] + d[v + 3]) / 2);
            int z = (int) Math.round((d[v + 1] + d[v + 4]) / 2);
            assertEquals(0.25, damping(r, x, z), 1e-9, r.where());
        }
    }

    /** A crater on dry ground just past the shore ring would cut the bank, so crash sites treat the bank as blocked. */
    @Test
    void crashCraterKeepsClearOfRivers() {
        double crater = SkyloreConfig.crashCraterRadius() + CrashSiteBuilder.FEATURE_MARGIN;
        int checked = 0;
        for (River r : rivers) {
            double[] d = r.data();
            int v = IslandFeatures.RD_HEADER;
            int n = (int) d[IslandFeatures.RD_VERTS];
            for (int i = 0; i + 1 < n; i++) {
                double ax = d[v + 3 * i];
                double az = d[v + 3 * i + 1];
                double bx = d[v + 3 * i + 3];
                double bz = d[v + 3 * i + 4];
                double len = Math.hypot(bx - ax, bz - az);
                double px = -(bz - az) / len;
                double pz = (bx - ax) / len;
                for (int sign = -1; sign <= 1; sign += 2) {
                    double mx = (ax + bx) / 2;
                    double mz = (az + bz) / 2;
                    for (double off = 0; off < 30; off += 0.5) {
                        int x = (int) Math.round(mx + sign * px * off);
                        int z = (int) Math.round(mz + sign * pz * off);
                        if (r.part(x, z) != IslandFeatures.RIVER_NONE || IslandWater.waterColumnAt(x, z) != null) {
                            continue;
                        }
                        assertTrue(CrashSiteBuilder.blockedColumn(x, z, crater), "crater at " + x + "," + z + " would cut the bank of " + r.where());
                        assertTrue(IslandFeatures.featureNear(x, z, crater), r.where());
                        checked++;
                        break;
                    }
                }
            }
        }
        assertTrue(checked > RIVERS * 4, "too few bank columns checked: " + checked);
    }

    /** Ponds keep their whole shaping clear of a river's whole valley, measured in blocks. */
    @Test
    void pondsKeepClearOfRivers() {
        for (River r : rivers) {
            double[] d = r.data();
            double[] s = r.sites();
            for (int o = 0; o < s.length; o += IslandFeatures.STRIDE) {
                if ((int) s[o + IslandFeatures.TYPE] != Type.POND.ordinal()) {
                    continue;
                }
                int px = (int) s[o + IslandFeatures.HEADING];
                int pz = (int) s[o + IslandFeatures.EXTRA_B];
                double gap = IslandFeatures.riverNearest(d, px, pz)[0];
                double pool = Math.hypot(px - d[IslandFeatures.RD_POOL_X], pz - d[IslandFeatures.RD_POOL_Z]);
                double pondReach = IslandFeatures.pondReach(s[o + IslandFeatures.EXTRA_A]);
                assertTrue(gap >= pondReach + IslandFeatures.riverReach(d), "pond at " + px + "," + pz + " in the valley of " + r.where());
                assertTrue(pool >= pondReach + IslandFeatures.riverPoolReach(d), "pond at " + px + "," + pz + " on the pool of " + r.where());
            }
        }
    }

    /** Ruling R2: a layout has a river exactly when it has a RIVER site, and never together with a through-arch. */
    @Test
    void riverMeansRiverSite() {
        int withRiver = 0;
        for (int cx = -20; cx <= 20; cx++) {
            for (int cz = -20; cz <= 20; cz++) {
                IslandLayout l = TerrainProbe.layoutOfCell(cx, cz);
                if (l == null || l.archetype < 0) {
                    continue;
                }
                boolean site = false;
                double[] s = IslandFeatures.sites(l);
                for (int o = 0; o < s.length; o += IslandFeatures.STRIDE) {
                    site |= (int) s[o] == Type.RIVER.ordinal();
                }
                assertEquals(site, IslandVolume.islandHasRiver(l), "cell " + cx + "," + cz);
                if (site) {
                    withRiver++;
                    assertFalse(IslandVolume.hasThroughArch(l), "river on an arch island, cell " + cx + "," + cz);
                }
            }
        }
        assertTrue(withRiver > 3, "too few rivers: " + withRiver);
    }
}
