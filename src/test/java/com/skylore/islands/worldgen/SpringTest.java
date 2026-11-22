package com.skylore.islands.worldgen;

import com.skylore.islands.config.SkyloreConfig;
import com.skylore.islands.worldgen.IslandFeatures.Type;
import com.skylore.islands.worldgen.density.CellularIslandDensityFunction;
import com.skylore.islands.worldgen.density.CellularIslandDensityFunction.IslandLayout;
import com.skylore.islands.worldgen.density.CellularIslandDensityFunction.WaterColumn;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Hot-spring pool chains read against the terrain the game builds: {@link TerrainProbe#solid} for stone, and the
 * production {@link ChunkGenColumnCache#basinFill} for what noise fill puts into the air, which wins over stone (the
 * mixin sees null for solid). Each pool is sealed by its dry rim, so no fluid block may touch air, and a pool's water
 * never touches the next pool's.
 */
class SpringTest {

    private static final int SPRINGS = 16;
    private static final int[][] SIDES = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};

    /** A spring site with the layout it sits on. */
    record Spring(IslandLayout layout, int offset) {
        double[] sites() {
            return IslandFeatures.sites(layout);
        }

        double[] data() {
            return IslandFeatures.springData(sites(), offset, IslandFeatures.paths(layout));
        }

        int pools() {
            return (int) data()[IslandFeatures.SD_POOLS];
        }

        double pool(int i, int field) {
            return data()[IslandFeatures.SD_HEADER + i * IslandFeatures.SD_STRIDE + field];
        }

        int px(int i) {
            return (int) pool(i, IslandFeatures.SP_X);
        }

        int pz(int i) {
            return (int) pool(i, IslandFeatures.SP_Z);
        }

        int level(int i) {
            return (int) pool(i, IslandFeatures.SP_LEVEL);
        }

        /** The pool whose outline holds the column, or -1. */
        int poolOf(int x, int z) {
            double[] d = data();
            for (int i = 0; i < pools(); i++) {
                double dx = x - px(i);
                double dz = z - pz(i);
                double dist = Math.hypot(dx, dz);
                if (dist < IslandFeatures.springOutline(d, i, dist > 1e-9 ? dx / dist : 1.0, dist > 1e-9 ? dz / dist : 0.0)) {
                    return i;
                }
            }
            return -1;
        }

        /** True within the rim band of any pool or the saddle between two consecutive pools (and outside every outline). */
        boolean rim(int x, int z) {
            return rimTop(x, z) != Integer.MIN_VALUE;
        }

        /** Block distance from the column to pool i's outline (negative inside). */
        double edge(int i, int x, int z) {
            double dx = x - px(i);
            double dz = z - pz(i);
            double dist = Math.hypot(dx, dz);
            return dist - IslandFeatures.springOutline(data(), i, dist > 1e-9 ? dx / dist : 1.0, dist > 1e-9 ? dz / dist : 0.0);
        }

        /**
         * The rim's designed top at the column: a block over the highest level among the pools whose outline is within
         * SPRING_RIM, and over the nearer pool's level in the saddle between consecutive pools (where the distances to
         * both outlines sum to less than their centre-line gap plus SPRING_RIM); MIN_VALUE off the rims.
         */
        int rimTop(int x, int z) {
            if (poolOf(x, z) >= 0) {
                return Integer.MIN_VALUE;
            }
            int top = Integer.MIN_VALUE;
            for (int i = 0; i < pools(); i++) {
                double e = edge(i, x, z);
                if (e < IslandFeatures.SPRING_RIM) {
                    top = Math.max(top, level(i) + 1);
                }
                if (i > 0) {
                    double prev = edge(i - 1, x, z);
                    if (prev + e < pool(i - 1, IslandFeatures.SP_GAP) + IslandFeatures.SPRING_RIM) {
                        top = Math.max(top, (prev < e ? level(i - 1) : level(i)) + 1);
                    }
                }
            }
            return top;
        }

        /** Within any pool's whole shaping. */
        boolean inReach(int x, int z) {
            for (int i = 0; i < pools(); i++) {
                if (Math.hypot(x - px(i), z - pz(i)) < IslandFeatures.springPoolReach(pool(i, IslandFeatures.SP_R))) {
                    return true;
                }
            }
            return false;
        }

        /** Box holding every wet and rim column. */
        int[] box() {
            int pad = (int) Math.ceil(IslandFeatures.SPRING_DECOR_REACH) + 2;
            int minX = Integer.MAX_VALUE;
            int minZ = Integer.MAX_VALUE;
            int maxX = Integer.MIN_VALUE;
            int maxZ = Integer.MIN_VALUE;
            for (int i = 0; i < pools(); i++) {
                minX = Math.min(minX, px(i) - pad);
                minZ = Math.min(minZ, pz(i) - pad);
                maxX = Math.max(maxX, px(i) + pad);
                maxZ = Math.max(maxZ, pz(i) + pad);
            }
            return new int[] {minX, minZ, maxX, maxZ};
        }

        String where() {
            return "spring from " + px(0) + "," + pz(0) + " (" + pools() + " pools) on cell " + layout.cellX + "," + layout.cellZ;
        }
    }

    private static List<Spring> springs;

    @BeforeAll
    static void findSprings() {
        springs = springsNearOrigin(SPRINGS);
        assertEquals(SPRINGS, springs.size(), "not enough springs near the origin");
    }

    @AfterEach
    void clearConfig() {
        SkyloreConfig.clearTestOverride();
    }

    static List<Spring> springsNearOrigin(int wanted) {
        // useSeed binds the overworld salt: keep the caller's, so holdsInTheNether searches the Nether layout.
        long salt = CellularIslandDensityFunction.layoutSalt();
        TerrainProbe.useSeed(TerrainProbe.SEED + 1);
        TerrainProbe.layoutOfCell(0, 0);
        com.skylore.islands.worldgen.IslandLayout.layoutContaining(0, 0);
        TerrainProbe.useSeed(TerrainProbe.SEED);
        CellularIslandDensityFunction.setLayoutSalt(salt);
        List<Spring> out = new ArrayList<>();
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
                        if ((int) s[o + IslandFeatures.TYPE] == Type.SPRING.ordinal()) {
                            out.add(new Spring(l, o));
                        }
                    }
                }
            }
        }
        return out;
    }

    private static List<Spring> packSprings() {
        SkyloreConfig.setTestOverride(512, 60, 260, 65, 230);
        List<Spring> pack = springsNearOrigin(SPRINGS);
        assertEquals(SPRINGS, pack.size(), "not enough springs near the origin on pack config");
        return pack;
    }

    private static WaterColumn featureColumn(Spring s, int x, int z) {
        var w = com.skylore.islands.worldgen.IslandLayout.warpedPoint(x, z, SkyloreConfig.cellSize());
        return IslandFeatures.waterColumn(s.layout, x, z, w.wx, w.wz);
    }

    private static int fill(int x, int y, int z) {
        ChunkGenColumnCache.ensureFor(x, z);
        return ChunkGenColumnCache.basinFill(x, y, z);
    }

    private static final int AIR = 0;
    private static final int STONE = 1;
    private static final int SOURCE = 2;
    private static final int FLOWING = 3;

    /** What the game holds at a block: noise fill wins over interpolated stone. */
    private static int game(int x, int y, int z) {
        switch (fill(x, y, z)) {
            case ChunkGenColumnCache.FILL_FLOOR:
                return STONE;
            case ChunkGenColumnCache.FILL_FLUID:
                return SOURCE;
            case ChunkGenColumnCache.FILL_SPILL:
            case ChunkGenColumnCache.FILL_FALL:
                return FLOWING;
            default:
                return TerrainProbe.solid(x, y, z) ? STONE : AIR;
        }
    }

    // ---- containment ------------------------------------------------------------------------------------

    @Test
    void containmentHolds() {
        checkContainment(springs);
    }

    @Test
    void containmentHoldsOnPackConfig() {
        checkContainment(packSprings());
    }

    /**
     * Against what the game places: every pool column holds its pool's level (and the game reads the same column);
     * no source touches air below or beside it; a source beside another source is in the same pool, so a lower pool
     * next door is fine but water never touches across a rim; spring water never touches other water; nothing flows;
     * every pool has open water at its level. Every chain has its pools next door, a rim apart.
     */
    private static void checkContainment(List<Spring> list) {
        for (Spring s : list) {
            int[] b = s.box();
            int[] open = new int[s.pools()];
            for (int x = b[0]; x <= b[2]; x++) {
                for (int z = b[1]; z <= b[3]; z++) {
                    int pool = s.poolOf(x, z);
                    boolean rim = s.rim(x, z);
                    WaterColumn w = featureColumn(s, x, z);
                    if (pool < 0 && !rim) {
                        continue;
                    }
                    assertNotNull(w, "spring column without a water column at " + x + "," + z + ", " + s.where());
                    WaterColumn g = IslandWater.waterColumnAt(x, z);
                    assertNotNull(g, "the game misses the spring at " + x + "," + z + ", " + s.where());
                    assertEquals(w.waterLevel, g.waterLevel, "the game reads the level at " + x + "," + z + ", " + s.where());
                    assertEquals(w.seabedY, g.seabedY, "the game reads the bed at " + x + "," + z + ", " + s.where());
                    if (rim) {
                        assertTrue(w.seabedY > w.waterLevel, "a rim column holds water at " + x + "," + z + ", " + s.where());
                        continue;
                    }
                    assertEquals(s.level(pool), w.waterLevel, "one level per pool at " + x + "," + z + ", " + s.where());
                    for (int y = w.seabedY + 1; y <= w.waterLevel + 1; y++) {
                        int here = game(x, y, z);
                        assertNotEquals(FLOWING, here, "flowing water at " + x + "," + y + "," + z + ", " + s.where());
                        if (here != SOURCE) {
                            continue;
                        }
                        assertNotEquals(AIR, game(x, y - 1, z), "fluid over air at " + x + "," + y + "," + z + ", " + s.where());
                        for (int[] side : SIDES) {
                            int nx = x + side[0];
                            int nz = z + side[1];
                            int there = game(nx, y, nz);
                            assertNotEquals(AIR, there, "fluid beside air at " + x + "," + y + "," + z + " toward " + side[0] + ","
                                    + side[1] + ", " + s.where());
                            if (there == SOURCE) {
                                assertEquals(pool, s.poolOf(nx, nz), "water touches across a rim at " + x + "," + y + "," + z
                                        + " toward " + side[0] + "," + side[1] + ", " + s.where());
                            }
                            // Other water: a wet column (a dry rim or bank patch holds no water) outside this pool.
                            WaterColumn other = IslandWater.waterColumnAt(nx, nz);
                            if (other != null && other.seabedY < other.waterLevel && s.poolOf(nx, nz) != pool) {
                                fail("spring water touches other water at " + nx + "," + nz + ", " + s.where());
                            }
                        }
                        if (y == w.waterLevel && game(x, y + 1, z) == AIR) {
                            open[pool]++;
                        }
                    }
                }
            }
            for (int i = 0; i < s.pools(); i++) {
                assertTrue(open[i] >= 8, "only " + open[i] + " open water blocks in pool " + i + " of " + s.where());
                if (i > 0) {
                    // Next door: the widest outlines are a rim apart (the gap, its rounding slack, and the column rounding
                    // itself), not a stretch of ground.
                    double rr = (s.pool(i, IslandFeatures.SP_R) + s.pool(i - 1, IslandFeatures.SP_R)) * (1.0 + IslandFeatures.SPRING_WOBBLE);
                    double gap = Math.hypot(s.px(i) - s.px(i - 1), s.pz(i) - s.pz(i - 1)) - rr;
                    assertTrue(gap <= IslandFeatures.SPRING_GAP + 0.75 + Math.sqrt(0.5) + 1e-9, "pools " + (i - 1) + " and " + i
                            + " are " + gap + " apart, " + s.where());
                }
            }
        }
    }

    /**
     * Nether islands get springs from the same generator, holding lava (basinFluid; IslandDecorTest checks the fluid):
     * the same containment and tick checks on the Nether layout.
     */
    @Test
    void holdsInTheNether() {
        CellularIslandDensityFunction.setLayoutSalt(CellularIslandDensityFunction.NETHER_SALT);
        try {
            List<Spring> nether = springsNearOrigin(8);
            assertEquals(8, nether.size(), "not enough Nether springs near the origin");
            assertTrue(CellularIslandDensityFunction.usingNetherLayout(), "the search must keep the Nether layout");
            assertEquals(Blocks.LAVA.defaultBlockState(), CellularIslandDensityFunction.basinFluid(), "Nether springs hold lava");
            List<Spring> overworld;
            CellularIslandDensityFunction.setLayoutSalt(CellularIslandDensityFunction.OVERWORLD_SALT);
            try {
                overworld = springsNearOrigin(8);
            } finally {
                CellularIslandDensityFunction.setLayoutSalt(CellularIslandDensityFunction.NETHER_SALT);
            }
            assertNotEquals(overworld.get(0).where(), nether.get(0).where(), "the Nether springs are not the overworld's");
            checkContainment(nether);
            checkTicks(nether);
            checkOutline(nether);
        } finally {
            CellularIslandDensityFunction.setLayoutSalt(CellularIslandDensityFunction.OVERWORLD_SALT);
            springsNearOrigin(0);
        }
    }

    /**
     * Hot springs don't freeze (Task 11b): springPoolAt holds on exactly the pool columns, which the generation-time
     * freeze (SnowAndFreezeFeatureMixin) skips, and the mixin applies to the feature class.
     */
    @Test
    void springPoolsDontFreeze() {
        int wet = 0;
        for (Spring s : springs) {
            int[] b = s.box();
            for (int x = b[0]; x <= b[2]; x++) {
                for (int z = b[1]; z <= b[3]; z++) {
                    boolean pool = s.poolOf(x, z) >= 0;
                    assertEquals(pool, IslandFeatures.springPoolAt(x, z), "springPoolAt at " + x + "," + z + ", " + s.where());
                    wet += pool ? 1 : 0;
                }
            }
        }
        assertTrue(wet > SPRINGS * 50, "too few pool columns: " + wet);
        // Loading the feature class applies the mixin (a missing target fails here, injectors require 1).
        assertNotNull(new net.minecraft.world.level.levelgen.feature.SnowAndFreezeFeature(
                net.minecraft.world.level.levelgen.feature.configurations.NoneFeatureConfiguration.CODEC));
    }

    /**
     * Vanilla water ticks (modelled by {@link FluidSim}) leave every chain as placed: no source creeps over a rim
     * into the next pool or out over the ground. Every placed cell is a source, so the sim's teeth are the "spread
     * into a dry block" check; the control below shows they bite when a rim block is taken away.
     */
    @Test
    void springsHoldUnderFluidTicks() {
        checkTicks(springs);
    }

    @Test
    void springsHoldUnderFluidTicksOnPackConfig() {
        checkTicks(packSprings());
    }

    private static void checkTicks(List<Spring> list) {
        for (Spring s : list) {
            FluidSim.Problem p = sim(s, null).run(wetBlocks(s), 2_000_000);
            assertNull(p, () -> p + ", " + s.where());
        }
        // Control: open one rim block beside the first pool's water at its level; the water must get out.
        Spring s = list.get(0);
        int[] hole = rimBesideWater(s, 0);
        assertNotNull(hole, "no rim column beside pool 0 of " + s.where());
        FluidSim.Problem leak = sim(s, hole).run(wetBlocks(s), 2_000_000);
        assertTrue(leak != null && leak.isLeak(), "the simulator missed water running through a gap in the rim of " + s.where()
                + " (" + leak + ")");
    }

    private static FluidSim sim(Spring s, int[] hole) {
        return new FluidSim((x, y, z) -> {
            if (hole != null && x == hole[0] && y == hole[1] && z == hole[2]) {
                return FluidSim.AIR;
            }
            return switch (game(x, y, z)) {
                case STONE -> FluidSim.SOLID;
                case SOURCE -> FluidSim.SOURCE;
                case FLOWING -> FluidSim.flowing(7, false);
                default -> FluidSim.AIR;
            };
        });
    }

    private static List<int[]> wetBlocks(Spring s) {
        List<int[]> start = new ArrayList<>();
        int[] b = s.box();
        for (int x = b[0]; x <= b[2]; x++) {
            for (int z = b[1]; z <= b[3]; z++) {
                if (s.poolOf(x, z) < 0) {
                    continue;
                }
                WaterColumn w = featureColumn(s, x, z);
                for (int y = w.seabedY + 1; y <= w.waterLevel; y++) {
                    start.add(new int[] {x, y, z});
                }
            }
        }
        return start;
    }

    /** A rim block at the pool's level beside one of its water columns, with air above it (an opening to the ground). */
    private static int[] rimBesideWater(Spring s, int pool) {
        int[] b = s.box();
        int level = s.level(pool);
        for (int x = b[0]; x <= b[2]; x++) {
            for (int z = b[1]; z <= b[3]; z++) {
                if (s.poolOf(x, z) != pool) {
                    continue;
                }
                for (int[] side : SIDES) {
                    int nx = x + side[0];
                    int nz = z + side[1];
                    if (s.rim(nx, nz) && game(nx, level, nz) == STONE && game(x, level, z) == SOURCE) {
                        return new int[] {nx, level, nz};
                    }
                }
            }
        }
        return null;
    }

    // ---- levels -----------------------------------------------------------------------------------------

    /**
     * Each pool is 1 or 2 below the one before; the first is one under the lowest natural ground on its rim's outer
     * edge (16 points).
     */
    @Test
    void levelsDescend() {
        checkLevels(springs);
    }

    @Test
    void levelsDescendOnPackConfig() {
        checkLevels(packSprings());
    }

    private static void checkLevels(List<Spring> list) {
        int[] drops = new int[3];
        for (Spring s : list) {
            IslandFeatures.Placer p = IslandFeatures.newPlacer(s.layout);
            double[] d = s.data();
            double rimMin = Double.MAX_VALUE;
            for (int k = 0; k < 16; k++) {
                double a = k * (Math.PI * 2.0 / 16);
                double rr = IslandFeatures.springOutline(d, 0, Math.cos(a), Math.sin(a)) + IslandFeatures.SPRING_RIM;
                rimMin = Math.min(rimMin, p.baseTopAt(s.px(0) + Math.cos(a) * rr, s.pz(0) + Math.sin(a) * rr));
            }
            assertEquals((int) Math.floor(s.layout.altitude + rimMin) - 1, s.level(0), "first level, " + s.where());
            for (int i = 1; i < s.pools(); i++) {
                int drop = s.level(i - 1) - s.level(i);
                assertTrue(drop >= 1 && drop <= 2, "drop of " + drop + " into pool " + i + " of " + s.where());
                drops[drop]++;
            }
        }
        // Both drops occur in the sample, so the containment and tick tests cover a 1-block drop as well as 2.
        System.out.println("spring drops: " + drops[1] + " of 1, " + drops[2] + " of 2");
        assertTrue(drops[1] > 0 && drops[2] > 0, "drops of 1: " + drops[1] + ", of 2: " + drops[2]);
    }

    // ---- shape ------------------------------------------------------------------------------------------

    /**
     * The water's edge follows the pools' own water columns, not the 4-block terrain corners: every pool column is
     * water at its level with no stone over it for 6 blocks. Allowed: 1 in 2000 columns (the pond rule).
     */
    @Test
    void outlineSetByWaterColumns() {
        checkOutline(springs);
    }

    @Test
    void outlineSetByWaterColumnsOnPackConfig() {
        checkOutline(packSprings());
    }

    private static void checkOutline(List<Spring> list) {
        int poking = 0;
        int columns = 0;
        StringBuilder worst = new StringBuilder();
        for (Spring s : list) {
            int[] b = s.box();
            for (int x = b[0]; x <= b[2]; x++) {
                for (int z = b[1]; z <= b[3]; z++) {
                    int pool = s.poolOf(x, z);
                    if (pool < 0) {
                        continue;
                    }
                    int level = s.level(pool);
                    columns++;
                    boolean open = game(x, level, z) == SOURCE;
                    for (int y = level + 1; y <= level + 6 && open; y++) {
                        open = game(x, y, z) != STONE;
                    }
                    if (!open && poking++ < 12) {
                        worst.append("\n  ").append(x).append(',').append(z).append(" pool ").append(pool).append(" level ")
                                .append(level).append(" surface ").append(TerrainProbe.surfaceY(x, z)).append(" in ").append(s.where());
                    }
                }
            }
        }
        System.out.println("spring columns not open at the level: " + poking + " of " + columns);
        assertTrue(columns > 500, "too few pool columns: " + columns);
        assertTrue(poking * 2000 <= columns, poking + " of " + columns + " columns: terrain pokes through spring water" + worst);
    }

    /**
     * Banks rise gently (the pond rule): within the chain's shaping, no dry column's ground (with the rims' floor
     * patch) differs from a 4-neighbour's by more than 2 wherever the chain reshaped either. Rim to rim between two
     * pools steps by the drop, at most 2. Pairs left at natural ground are reported, not held.
     */
    @Test
    void banksAreGentle() {
        checkBanks(springs);
    }

    @Test
    void banksAreGentleOnPackConfig() {
        checkBanks(packSprings());
    }

    private static void checkBanks(List<Spring> list) {
        int over = 0;
        int worstStep = 0;
        int worstNatural = 0;
        int pairs = 0;
        String where = "";
        for (Spring s : list) {
            double[] d = s.data();
            for (int x = (int) d[IslandFeatures.SD_MIN_X]; x <= d[IslandFeatures.SD_MAX_X]; x++) {
                for (int z = (int) d[IslandFeatures.SD_MIN_Z]; z <= d[IslandFeatures.SD_MAX_Z]; z++) {
                    if (!inBank(s, x, z)) {
                        continue;
                    }
                    int here = groundY(x, z);
                    boolean shapedHere = reshaped(s, x, z);
                    for (int[] side : new int[][] {{1, 0}, {0, 1}}) {
                        int nx = x + side[0];
                        int nz = z + side[1];
                        if (!inBank(s, nx, nz)) {
                            continue;
                        }
                        int step = Math.abs(groundY(nx, nz) - here);
                        if (!shapedHere && !reshaped(s, nx, nz)) {
                            worstNatural = Math.max(worstNatural, step);
                            continue;
                        }
                        pairs++;
                        if (step > 2) {
                            over++;
                        }
                        if (step > worstStep) {
                            worstStep = step;
                            where = x + "," + z + " toward " + side[0] + "," + side[1] + ", " + s.where();
                        }
                    }
                }
            }
        }
        System.out.println("steepest shaped spring bank step " + worstStep + " (" + over + " over 2) over " + pairs
                + " pairs at " + where + "; steepest natural step " + worstNatural);
        assertTrue(pairs > 1000, "too few bank pairs: " + pairs);
        assertTrue(worstStep <= 2, "bank step of " + worstStep + " at " + where);
    }

    /** The top stone the game builds: the probe's surface, or the floor patch over it (a rim). */
    private static int groundY(int x, int z) {
        int y = TerrainProbe.surfaceY(x, z);
        while (fill(x, y + 1, z) == ChunkGenColumnCache.FILL_FLOOR) {
            y++;
        }
        return y;
    }

    /** Dry ground of the chain's shaping (rims out to the reach), on the spring's own island. */
    private static boolean inBank(Spring s, int x, int z) {
        if (s.poolOf(x, z) >= 0 || !s.inReach(x, z)) {
            return false;
        }
        IslandLayout l = com.skylore.islands.worldgen.IslandLayout.layoutContaining(x, z);
        return l != null && l.cellX == s.layout.cellX && l.cellZ == s.layout.cellZ;
    }

    /** True when the chain moved this column's designed surface by half a block or more, or built a rim on it. */
    private static boolean reshaped(Spring s, int x, int z) {
        if (s.rim(x, z)) {
            return true;
        }
        double[] ns = RiverTest.naturalAndShaped(s.layout, x, z);
        return ns != null && Math.abs(ns[1] - ns[0]) >= 0.5;
    }

    /** The floor patch under every pool and rim column reaches the ground. */
    @Test
    void waterNotFloating() {
        for (Spring s : springs) {
            int[] b = s.box();
            for (int x = b[0]; x <= b[2]; x++) {
                for (int z = b[1]; z <= b[3]; z++) {
                    if (s.poolOf(x, z) < 0 && !s.rim(x, z)) {
                        continue;
                    }
                    WaterColumn w = featureColumn(s, x, z);
                    int surface = TerrainProbe.surfaceY(x, z);
                    assertTrue(TerrainProbe.solid(x, w.seabedY, z) || surface >= w.floorBottomY,
                            "seabed " + w.seabedY + " (patch to " + (w.floorBottomY + 1) + ") over surface " + surface + " at "
                                    + x + "," + z + ", " + s.where());
                }
            }
        }
    }

    /**
     * Values from the brief: 3 to 6 pools of radius 3 to 5, beds 1 or 2 under the level, rims a block over the highest
     * level they hold; RADIUS covers every pool's bank in warped space; X and Z are the first pool's warped centre.
     */
    @Test
    void sitesUseBriefValues() {
        for (Spring s : springs) {
            double[] site = s.sites();
            assertTrue(s.pools() >= 3 && s.pools() <= 6, "pool count " + s.pools() + ", " + s.where());
            var c = com.skylore.islands.worldgen.IslandLayout.warpedPoint(s.px(0), s.pz(0), SkyloreConfig.cellSize());
            assertEquals(c.wx, site[s.offset + IslandFeatures.X], 1e-9, s.where());
            assertEquals(c.wz, site[s.offset + IslandFeatures.Z], 1e-9, s.where());
            assertEquals(s.level(0), (int) site[s.offset + IslandFeatures.LEVEL], s.where());
            for (int i = 0; i < s.pools(); i++) {
                double r = s.pool(i, IslandFeatures.SP_R);
                assertTrue(r >= 3 && r <= 5, "radius " + r + ", " + s.where());
                double bank = IslandFeatures.springBankRadius(r);
                for (int k = 0; k < 64; k++) {
                    double a = k * (Math.PI * 2.0 / 64);
                    int x = (int) Math.round(s.px(i) + Math.cos(a) * bank);
                    int z = (int) Math.round(s.pz(i) + Math.sin(a) * bank);
                    var w = com.skylore.islands.worldgen.IslandLayout.warpedPoint(x, z, SkyloreConfig.cellSize());
                    double[] core = IslandFeatures.paths(s.layout)[(int) site[s.offset + IslandFeatures.EXTRA_A]];
                    assertTrue(Math.hypot(w.wx - core[2 * i], w.wz - core[2 * i + 1]) <= site[s.offset + IslandFeatures.RADIUS],
                            "placer radius misses bank column " + x + "," + z + " of pool " + i + ", " + s.where());
                }
            }
            int[] b = s.box();
            int rims = 0;
            for (int x = b[0]; x <= b[2]; x++) {
                for (int z = b[1]; z <= b[3]; z++) {
                    int pool = s.poolOf(x, z);
                    WaterColumn w = featureColumn(s, x, z);
                    if (pool >= 0) {
                        int depth = w.waterLevel - w.seabedY;
                        assertTrue(depth >= 1 && depth <= 2, "bed " + depth + " under the level at " + x + "," + z + ", " + s.where());
                    } else if (s.rim(x, z)) {
                        assertEquals(s.rimTop(x, z), w.seabedY, "rim top at " + x + "," + z + ", " + s.where());
                        rims++;
                    }
                }
            }
            assertTrue(rims > 30 * s.pools(), "only " + rims + " rim columns, " + s.where());
        }
    }

    /** 3D noise is damped to 0.2 within r + 3 of every pool centre and climbs back to full past it. */
    @Test
    void noiseDampedOverSprings() {
        for (Spring s : springs) {
            for (int i = 0; i < s.pools(); i++) {
                double r = s.pool(i, IslandFeatures.SP_R);
                assertEquals(0.2, damping(s, s.px(i), s.pz(i)), 1e-9, s.where());
                assertEquals(0.2, damping(s, s.px(i), s.pz(i) + (int) Math.floor(r + 2.9)), 1e-9, s.where());
            }
            // Past every pool's damped disc and fall-off, the noise is back to full (unless another feature damps it).
            double r0 = s.pool(0, IslandFeatures.SP_R);
            double heading = Math.atan2(s.pz(0) - s.pz(1), s.px(0) - s.px(1));
            int fx = s.px(0) + (int) Math.round(Math.cos(heading) * (r0 + 7));
            int fz = s.pz(0) + (int) Math.round(Math.sin(heading) * (r0 + 7));
            double far = damping(s, fx, fz);
            assertTrue(far > 0.2, "noise still damped at " + fx + "," + fz + ", " + s.where());
        }
    }

    private static double damping(Spring s, int x, int z) {
        var w = com.skylore.islands.worldgen.IslandLayout.warpedPoint(x, z, SkyloreConfig.cellSize());
        return IslandFeatures.noiseDamping(s.layout, x, z, w.wx, w.wz);
    }

    // ---- neighbours -------------------------------------------------------------------------------------

    /**
     * A crash crater on dry ground just past a pool's rim would cut it, so crash sites treat each pool out to its bank
     * as blocked; well past it, the spring no longer blocks.
     */
    @Test
    void crashCraterKeepsClearOfSprings() {
        double crater = SkyloreConfig.crashCraterRadius() + CrashSiteBuilder.FEATURE_MARGIN;
        int checked = 0;
        for (Spring s : springs) {
            for (int i = 0; i < s.pools(); i++) {
                for (int k = 0; k < 8; k++) {
                    double a = k * (Math.PI / 4);
                    double rw = IslandFeatures.springOutline(s.data(), i, Math.cos(a), Math.sin(a));
                    for (double dd = rw; dd < rw + 12; dd += 0.5) {
                        int x = (int) Math.round(s.px(i) + Math.cos(a) * dd);
                        int z = (int) Math.round(s.pz(i) + Math.sin(a) * dd);
                        if (IslandWater.waterColumnAt(x, z) != null) {
                            continue;
                        }
                        assertTrue(CrashSiteBuilder.blockedColumn(x, z, crater), "crater at " + x + "," + z + " would cut " + s.where());
                        checked++;
                        break;
                    }
                }
            }
            double[] d = s.data();
            int fx = (int) Math.ceil(d[IslandFeatures.SD_MAX_X] + crater + 2);
            IslandLayout own = com.skylore.islands.worldgen.IslandLayout.layoutContaining(fx, s.pz(0));
            if (own != null && own.cellX == s.layout.cellX && own.cellZ == s.layout.cellZ && !otherFootprintNear(s, fx, s.pz(0), crater)) {
                assertFalse(IslandFeatures.featureNear(fx, s.pz(0), crater), "far column blocked: " + s.where());
            }
        }
        // Some directions run into the next pool's rims and bank patches (all water columns) and find no dry column.
        assertTrue(checked > SPRINGS * 3 * 4, "too few rim columns checked: " + checked);
        // Every rim column, saddles between pools included, lies inside the footprint (Task 11b: the saddle lens).
        int rims = 0;
        for (Spring s : springs) {
            int[] b = s.box();
            for (int x = b[0]; x <= b[2]; x++) {
                for (int z = b[1]; z <= b[3]; z++) {
                    if (s.rim(x, z)) {
                        assertTrue(IslandFeatures.springFootprintDistance(s.data(), x, z) < 0.0, "rim outside the footprint at " + x + "," + z
                                + ", " + s.where());
                        assertTrue(IslandFeatures.featureNear(x, z, 0.0), "rim not a feature column at " + x + "," + z + ", " + s.where());
                        rims++;
                    }
                }
            }
        }
        assertTrue(rims > SPRINGS * 20, "too few rim columns: " + rims);
        // The worst case: two of the largest pools as far apart as the generator allows, the widest gap between their
        // outlines. Every rim column of the saddle between them is still inside the footprint.
        double r = IslandFeatures.SPRING_MAX_RADIUS;
        double gap = IslandFeatures.springWidestGap();
        double apart = 2.0 * r * (1.0 + IslandFeatures.SPRING_WOBBLE) + IslandFeatures.SPRING_GAP + 0.75 + Math.sqrt(0.5);
        double[] d = IslandFeatures.springDataFor(new double[] {1000, 2000, r, 100, gap, 1000 + apart, 2000, r, 99, gap});
        int saddle = 0;
        for (int x = 990; x <= 1000 + (int) apart + 10; x++) {
            for (int z = 1985; z <= 2015; z++) {
                if (IslandFeatures.springColumnKindAt(d, x, z) == IslandFeatures.SPRING_COL_RIM) {
                    assertTrue(IslandFeatures.springFootprintDistance(d, x, z) < 0.0, "saddle rim outside the footprint at " + x + "," + z);
                    saddle++;
                }
            }
        }
        assertTrue(saddle > 20, "too few saddle rim columns: " + saddle);
    }

    /** True when a footprint other than the spring's own comes within reach of the column. */
    private static boolean otherFootprintNear(Spring s, int x, int z, double reach) {
        double[] site = s.sites();
        double[][] paths = IslandFeatures.paths(s.layout);
        double[] only = new double[IslandFeatures.STRIDE * (site.length / IslandFeatures.STRIDE - 1)];
        for (int o = 0, k = 0; o < site.length; o += IslandFeatures.STRIDE) {
            if (o != s.offset) {
                System.arraycopy(site, o, only, k, IslandFeatures.STRIDE);
                k += IslandFeatures.STRIDE;
            }
        }
        try {
            IslandFeatures.publish(s.layout, only, paths);
            return IslandFeatures.featureNear(x, z, reach);
        } finally {
            IslandFeatures.publish(s.layout, site, paths);
        }
    }

    /**
     * Over the islands within 40 cells: every pool's whole shaping keeps clear (in blocks) of every pond's, river's,
     * sinkhole's and gorge's reach and of every tor's footprint and ground ring, and lies on its own island (by cell)
     * with no other island's ground over it.
     */
    @Test
    void springsKeepClearOfOtherFeatures() {
        checkClear();
    }

    @Test
    void springsKeepClearOfOtherFeaturesOnPackConfig() {
        SkyloreConfig.setTestOverride(512, 60, 260, 65, 230);
        checkClear();
    }

    private static void checkClear() {
        int pools = 0;
        for (int cx = -40; cx <= 40; cx++) {
            for (int cz = -40; cz <= 40; cz++) {
                IslandLayout l = TerrainProbe.layoutOfCell(cx, cz);
                if (l == null) {
                    continue;
                }
                double[] s = IslandFeatures.sites(l);
                double[][] paths = IslandFeatures.paths(l);
                for (int o = 0; o < s.length; o += IslandFeatures.STRIDE) {
                    if ((int) s[o] != Type.SPRING.ordinal()) {
                        continue;
                    }
                    double[] d = IslandFeatures.springData(s, o, paths);
                    for (int i = 0; i < (int) d[IslandFeatures.SD_POOLS]; i++) {
                        int q = IslandFeatures.SD_HEADER + i * IslandFeatures.SD_STRIDE;
                        int bx = (int) d[q + IslandFeatures.SP_X];
                        int bz = (int) d[q + IslandFeatures.SP_Z];
                        double reach = IslandFeatures.springPoolReach(d[q + IslandFeatures.SP_R]);
                        pools++;
                        String where = "pool at " + bx + "," + bz + " on cell " + cx + "," + cz;
                        for (int k = 0; k < s.length; k += IslandFeatures.STRIDE) {
                            int t = (int) s[k];
                            double gap = Double.MAX_VALUE;
                            if (t == Type.POND.ordinal()) {
                                gap = Math.hypot(bx - s[k + IslandFeatures.HEADING], bz - s[k + IslandFeatures.EXTRA_B])
                                        - IslandFeatures.pondReach(s[k + IslandFeatures.EXTRA_A]);
                            } else if (t == Type.SINKHOLE.ordinal()) {
                                gap = Math.hypot(bx - s[k + IslandFeatures.HEADING], bz - s[k + IslandFeatures.EXTRA_B])
                                        - IslandFeatures.sinkholeReach(s[k + IslandFeatures.EXTRA_A]);
                            } else if (t == Type.TOR.ordinal()) {
                                gap = Math.hypot(bx - s[k + IslandFeatures.HEADING], bz - s[k + IslandFeatures.EXTRA_B])
                                        - IslandFeatures.TOR_CLEAR;
                            } else if (t == Type.GORGE.ordinal()) {
                                double[] g = IslandFeatures.gorgeData(s, k, paths);
                                gap = IslandFeatures.gorgeActiveDistance(g, bx, bz) - g[IslandFeatures.GD_REACH];
                            } else if (t == Type.RIVER.ordinal()) {
                                double[] r = IslandFeatures.riverData(s, k, paths);
                                gap = Math.min(IslandFeatures.riverNearest(r, bx, bz)[0] - IslandFeatures.riverReach(r),
                                        Math.hypot(bx - r[IslandFeatures.RD_POOL_X], bz - r[IslandFeatures.RD_POOL_Z])
                                                - IslandFeatures.riverPoolReach(r));
                            }
                            assertTrue(gap >= reach, Type.of(t) + " within the shaping of the " + where);
                        }
                        for (int x = bx - (int) reach; x <= bx + reach; x++) {
                            for (int z = bz - (int) reach; z <= bz + reach; z++) {
                                if (Math.hypot(x - bx, z - bz) >= IslandFeatures.springBankRadius(d[q + IslandFeatures.SP_R])) {
                                    continue;
                                }
                                IslandLayout own = com.skylore.islands.worldgen.IslandLayout.layoutContaining(x, z);
                                assertTrue(own != null && own.cellX == cx && own.cellZ == cz,
                                        "column " + x + "," + z + " of the " + where + " is on another island");
                            }
                        }
                    }
                }
            }
        }
        assertTrue(pools > 100, "too few pools: " + pools);
    }
}
