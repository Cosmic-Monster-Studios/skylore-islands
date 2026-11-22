package com.skylore.islands.worldgen;

import com.skylore.islands.config.SkyloreConfig;
import com.skylore.islands.feature.IslandDecorFeature;
import com.skylore.islands.worldgen.IslandFeatures.Type;
import com.skylore.islands.worldgen.density.CellularIslandDensityFunction;
import com.skylore.islands.worldgen.density.CellularIslandDensityFunction.IslandLayout;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.SplittableRandom;

import static org.junit.jupiter.api.Assertions.*;

/** The decoration feature's site selection and the pure parts of the tor (shape, palette). Placement itself is checked in game. */
class IslandDecorTest {

    private static final int RATE_LAYOUTS = 3000;

    @BeforeAll
    static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @BeforeEach
    void seed() {
        resetCaches();
    }

    @AfterEach
    void restore() {
        SkyloreConfig.clearTestOverride();
        CellularIslandDensityFunction.setLayoutSalt(CellularIslandDensityFunction.OVERWORLD_SALT);
        resetCaches();
    }

    private static void resetCaches() {
        TerrainProbe.useSeed(TerrainProbe.SEED + 1);
        TerrainProbe.layoutOfCell(0, 0);
        com.skylore.islands.worldgen.IslandLayout.layoutContaining(0, 0);
        TerrainProbe.useSeed(TerrainProbe.SEED);
    }

    // ---- site selection --------------------------------------------------------------------------------

    @Test
    void sitesTouchingChunkMatchesBruteForce() {
        // Every layout within 10 cells; chunks stay within 7 cells, so no tor from outside the list can touch them.
        int cell = SkyloreConfig.cellSize();
        int limit = 19 * cell;
        List<IslandLayout> all = new ArrayList<>();
        for (int cx = -22; cx <= 22; cx++) {
            for (int cz = -22; cz <= 22; cz++) {
                IslandLayout l = TerrainProbe.layoutOfCell(cx, cz);
                if (l != null) {
                    all.add(l);
                }
            }
        }
        List<int[]> tors = new ArrayList<>();
        for (IslandLayout l : all) {
            double[] s = IslandFeatures.sites(l);
            for (int o = 0; o < s.length; o += IslandFeatures.STRIDE) {
                int bx = (int) s[o + IslandFeatures.HEADING];
                int bz = (int) s[o + IslandFeatures.EXTRA_B];
                if ((int) s[o + IslandFeatures.TYPE] == Type.TOR.ordinal() && Math.abs(bx) < limit && Math.abs(bz) < limit) {
                    tors.add(new int[] {bx, bz});
                }
            }
        }
        assertTrue(tors.size() > 100, "too few tors to test with: " + tors.size());
        SplittableRandom rng = new SplittableRandom(42);
        int nonEmpty = 0;
        int empty = 0;
        for (int i = 0; i < 200; i++) {
            int chunkX;
            int chunkZ;
            if (i < 140) {
                // Around a tor, so footprint edges and the padding get hit from both sides.
                int[] t = tors.get(rng.nextInt(tors.size()));
                chunkX = (t[0] >> 4) + rng.nextInt(-3, 4);
                chunkZ = (t[1] >> 4) + rng.nextInt(-3, 4);
            } else {
                chunkX = rng.nextInt(-limit / 16, limit / 16);
                chunkZ = rng.nextInt(-limit / 16, limit / 16);
            }
            double[] fast = IslandFeatures.sitesTouchingChunk(chunkX, chunkZ);
            double[] slow = bruteForce(all, chunkX, chunkZ);
            assertEquals(describe(slow), describe(fast), "chunk " + chunkX + "," + chunkZ);
            if (fast.length > 0) {
                nonEmpty++;
            } else {
                empty++;
            }
        }
        System.out.println("sitesTouchingChunk: " + nonEmpty + " chunks with sites, " + empty + " without");
        assertTrue(nonEmpty > 40 && empty > 20, nonEmpty + " non-empty, " + empty + " empty");
    }

    @Test
    void sitesTouchingChunkIsEmptyFarFromIslands() {
        // Well outside any island's reach: nothing, and no allocation (the shared empty array).
        double[] a = IslandFeatures.sitesTouchingChunk(1_000_000, 1_000_000);
        assertEquals(0, a.length);
        assertSame(a, IslandFeatures.sitesTouchingChunk(-1_000_000, 3));
    }

    /**
     * Every TOR record whose block footprint (centre grown by its reach and the pad) overlaps the chunk's box, and a
     * record per SPRING pool whose centre column grown the same way does (LEVEL, HEADING, EXTRA_A, EXTRA_B: the pool's
     * level, x, radius, z; the rest copied from the site).
     */
    private static double[] bruteForce(List<IslandLayout> all, int chunkX, int chunkZ) {
        int minX = chunkX << 4;
        int minZ = chunkZ << 4;
        double grow = IslandFeatures.TOR_REACH + IslandFeatures.DECOR_PAD;
        List<double[]> hits = new ArrayList<>();
        for (IslandLayout l : all) {
            double[] s = IslandFeatures.sites(l);
            for (int o = 0; o < s.length; o += IslandFeatures.STRIDE) {
                if ((int) s[o + IslandFeatures.TYPE] == Type.SPRING.ordinal()) {
                    double[] d = IslandFeatures.springData(s, o, IslandFeatures.paths(l));
                    for (int i = 0; i < (int) d[IslandFeatures.SD_POOLS]; i++) {
                        int q = IslandFeatures.SD_HEADER + i * IslandFeatures.SD_STRIDE;
                        double bx = d[q + IslandFeatures.SP_X];
                        double bz = d[q + IslandFeatures.SP_Z];
                        if (bx >= minX - grow && bx <= minX + 15 + grow && bz >= minZ - grow && bz <= minZ + 15 + grow) {
                            double[] rec = Arrays.copyOfRange(s, o, o + IslandFeatures.STRIDE);
                            rec[IslandFeatures.LEVEL] = d[q + IslandFeatures.SP_LEVEL];
                            rec[IslandFeatures.HEADING] = bx;
                            rec[IslandFeatures.EXTRA_A] = d[q + IslandFeatures.SP_R];
                            rec[IslandFeatures.EXTRA_B] = bz;
                            hits.add(rec);
                        }
                    }
                    continue;
                }
                if ((int) s[o + IslandFeatures.TYPE] != Type.TOR.ordinal()) {
                    continue;
                }
                double bx = s[o + IslandFeatures.HEADING];
                double bz = s[o + IslandFeatures.EXTRA_B];
                if (bx >= minX - grow && bx <= minX + 15 + grow && bz >= minZ - grow && bz <= minZ + 15 + grow) {
                    hits.add(Arrays.copyOfRange(s, o, o + IslandFeatures.STRIDE));
                }
            }
        }
        double[] out = new double[hits.size() * IslandFeatures.STRIDE];
        for (int i = 0; i < hits.size(); i++) {
            System.arraycopy(hits.get(i), 0, out, i * IslandFeatures.STRIDE, IslandFeatures.STRIDE);
        }
        return out;
    }

    /** Order-independent text of a flat record list. */
    private static String describe(double[] flat) {
        List<String> rows = new ArrayList<>();
        for (int o = 0; o < flat.length; o += IslandFeatures.STRIDE) {
            rows.add(Arrays.toString(Arrays.copyOfRange(flat, o, o + IslandFeatures.STRIDE)));
        }
        rows.sort(null);
        return rows.toString();
    }

    // ---- tor sites -------------------------------------------------------------------------------------

    @Test
    void torRatesMatch() {
        double mean = torMean("default");
        assertTrue(mean >= 1.0 && mean <= 2.0, "TOR mean on default config " + mean);
    }

    @Test
    void torRatesMatchOnPackConfig() {
        SkyloreConfig.setTestOverride(512, 60, 260, 65, 230);
        double mean = torMean("pack");
        assertTrue(mean >= 1.0 && mean <= 2.0, "TOR mean on pack config " + mean);
    }

    private static double torMean(String config) {
        int eligible = 0;
        int total = 0;
        int max = 0;
        for (IslandLayout l : layouts(RATE_LAYOUTS)) {
            if (!IslandFeatures.eligible(Type.TOR, l)) {
                continue;
            }
            eligible++;
            int n = torSites(l).size();
            total += n;
            max = Math.max(max, n);
        }
        assertTrue(eligible > 30, "too few eligible islands: " + eligible);
        double mean = total / (double) eligible;
        System.out.println("TOR mean on " + config + " config: " + total + "/" + eligible + " = " + mean + ", max " + max);
        assertTrue(max <= 4, "at most 4 tors per island, saw " + max);
        return mean;
    }

    @Test
    void torsKeepClearOfOtherFeatures() {
        checkKeepClear();
    }

    @Test
    void torsKeepClearOfOtherFeaturesOnPackConfig() {
        SkyloreConfig.setTestOverride(512, 60, 260, 65, 230);
        checkKeepClear();
    }

    private static void checkKeepClear() {
        int tors = 0;
        for (IslandLayout l : layouts(1200)) {
            double[] s = IslandFeatures.sites(l);
            double[][] paths = IslandFeatures.paths(l);
            for (double[] t : torSites(l)) {
                tors++;
                int bx = (int) t[IslandFeatures.HEADING];
                int bz = (int) t[IslandFeatures.EXTRA_B];
                String where = "tor at " + bx + "," + bz + " on cell " + l.cellX + "," + l.cellZ;
                assertFalse(IslandFeatures.featureNear(bx, bz, IslandFeatures.TOR_REACH), where + " is in a feature column");
                for (int o = 0; o < s.length; o += IslandFeatures.STRIDE) {
                    Type type = Type.of(s[o + IslandFeatures.TYPE]);
                    double dx = bx - s[o + IslandFeatures.HEADING];
                    double dz = bz - s[o + IslandFeatures.EXTRA_B];
                    switch (type) {
                        case POND -> assertTrue(Math.hypot(dx, dz) >= IslandFeatures.TOR_REACH + IslandFeatures.pondReach(s[o + IslandFeatures.EXTRA_A]), where + " meets a pond");
                        case SINKHOLE -> assertTrue(Math.hypot(dx, dz) >= IslandFeatures.TOR_REACH + IslandFeatures.sinkholeReach(s[o + IslandFeatures.EXTRA_A]), where + " meets a sinkhole");
                        case GORGE -> {
                            double[] d = IslandFeatures.gorgeData(s, o, paths);
                            assertTrue(IslandFeatures.gorgeActiveDistance(d, bx, bz) >= IslandFeatures.TOR_REACH + d[IslandFeatures.GD_REACH], where + " meets a gorge");
                        }
                        case TOR -> {
                            if (dx != 0 || dz != 0) {
                                assertTrue(Math.hypot(dx, dz) >= 2 * IslandFeatures.TOR_CLEAR, where + " meets another tor");
                            }
                        }
                        default -> { }
                    }
                }
            }
        }
        System.out.println("checked " + tors + " tors");
        assertTrue(tors > 100, "too few tors: " + tors);
    }

    private static List<double[]> torSites(IslandLayout l) {
        double[] s = IslandFeatures.sites(l);
        List<double[]> out = new ArrayList<>();
        for (int o = 0; o < s.length; o += IslandFeatures.STRIDE) {
            if ((int) s[o + IslandFeatures.TYPE] == Type.TOR.ordinal()) {
                out.add(Arrays.copyOfRange(s, o, o + IslandFeatures.STRIDE));
            }
        }
        return out;
    }

    // ---- tor shape and blocks --------------------------------------------------------------------------

    @Test
    void torShapeFollowsTheBrief() {
        SplittableRandom rng = new SplittableRandom(7);
        Set<Integer> counts = new HashSet<>();
        int reach = (int) Math.ceil(IslandFeatures.TOR_REACH) + 3;
        for (int i = 0; i < 400; i++) {
            int seed = rng.nextInt();
            IslandDecorFeature.Tor tor = IslandDecorFeature.Tor.of(seed);
            assertEquals(tor.toString(), IslandDecorFeature.Tor.of(seed).toString(), "shape depends on the seed only");
            assertTrue(tor.count >= 2 && tor.count <= 4, "ellipsoids " + tor.count);
            counts.add(tor.count);
            for (int k = 0; k < tor.count; k++) {
                assertTrue(tor.radius[k] >= 2.0 && tor.radius[k] <= 3.5, "radius " + tor.radius[k]);
            }
            assertTrue(tor.height >= 3 && tor.height <= 8, "height " + tor.height);
            int top = Integer.MIN_VALUE;
            int bottom = Integer.MAX_VALUE;
            int columns = 0;
            for (int dx = -reach; dx <= reach; dx++) {
                for (int dz = -reach; dz <= reach; dz++) {
                    int t = tor.topOffset(dx, dz);
                    if (t == Integer.MIN_VALUE) {
                        continue;
                    }
                    columns++;
                    assertTrue(Math.hypot(dx, dz) <= IslandFeatures.TOR_REACH, "column " + dx + "," + dz + " outside the reach");
                    top = Math.max(top, t);
                    for (int dy = -4; dy <= 12; dy++) {
                        if (tor.contains(dx, dy, dz)) {
                            bottom = Math.min(bottom, dy);
                        }
                    }
                }
            }
            assertTrue(columns > 10, "a tor covers some columns");
            assertEquals(tor.height, top, "tallest column is the tor's height above the ground block");
            assertTrue(bottom >= -1, "sits at most one block into the ground, reached " + bottom);
            assertEquals(-1, bottom, "and does reach one block down");
        }
        assertEquals(Set.of(2, 3, 4), counts, "all ellipsoid counts occur");
    }

    @Test
    void torPaletteSharesMatch() {
        BlockState[] palette = IslandDecorFeature.torPalette(false);
        int stone = 0;
        int andesite = 0;
        int mossy = 0;
        int n = 200_000;
        SplittableRandom rng = new SplittableRandom(3);
        for (int i = 0; i < n; i++) {
            int idx = IslandDecorFeature.torBlockIndex(rng.nextInt(), rng.nextInt(-5000, 5000), rng.nextInt(0, 300),
                    rng.nextInt(-5000, 5000), palette.length);
            Block b = palette[idx].getBlock();
            if (b == Blocks.STONE) {
                stone++;
            } else if (b == Blocks.ANDESITE) {
                andesite++;
            } else if (b == Blocks.MOSSY_COBBLESTONE) {
                mossy++;
            } else {
                fail("unexpected overworld tor block " + b);
            }
        }
        assertEquals(0.5, stone / (double) n, 0.01);
        assertEquals(0.3, andesite / (double) n, 0.01);
        assertEquals(0.2, mossy / (double) n, 0.01);
        // Position-only: the same block twice gives the same index, whichever chunk asks.
        assertEquals(IslandDecorFeature.torBlockIndex(5, 10, 70, -20, palette.length), IslandDecorFeature.torBlockIndex(5, 10, 70, -20, palette.length));
    }

    @Test
    void netherUsesLavaAndNetherBlocks() {
        Set<Block> blocks = new HashSet<>();
        for (BlockState s : IslandDecorFeature.torPalette(true)) {
            blocks.add(s.getBlock());
        }
        assertEquals(Set.of(Blocks.BLACKSTONE, Blocks.BASALT), blocks);
        for (BlockState s : IslandDecorFeature.torPalette(false)) {
            assertFalse(blocks.contains(s.getBlock()), "overworld palette shares " + s.getBlock());
        }
        CellularIslandDensityFunction.setLayoutSalt(CellularIslandDensityFunction.NETHER_SALT);
        assertEquals(Blocks.LAVA.defaultBlockState(), CellularIslandDensityFunction.basinFluid(), "Nether feature water columns hold lava");
        CellularIslandDensityFunction.setLayoutSalt(CellularIslandDensityFunction.OVERWORLD_SALT);
        assertEquals(Blocks.WATER.defaultBlockState(), CellularIslandDensityFunction.basinFluid());
    }

    // ---- spring rims ----------------------------------------------------------------------------------

    @Test
    void springRimsAreCalciteOrSmoothBasalt() {
        assertEquals(Blocks.CALCITE.defaultBlockState(), IslandDecorFeature.rimBlock(false));
        assertEquals(Blocks.SMOOTH_BASALT.defaultBlockState(), IslandDecorFeature.rimBlock(true));
    }

    /**
     * The decoration turns exactly the rim columns (rim bands and saddles, as SpringTest defines them) to rim stone:
     * springRimAt agrees with them, each is a dry water column, and each lies within SPRING_DECOR_REACH of a pool
     * whose record sitesTouchingChunk hands its chunk.
     */
    @Test
    void springRimAtMatchesTheRims() {
        int rims = 0;
        for (SpringTest.Spring s : SpringTest.springsNearOrigin(8)) {
            int[] b = s.box();
            for (int x = b[0]; x <= b[2]; x++) {
                for (int z = b[1]; z <= b[3]; z++) {
                    boolean rim = s.rim(x, z);
                    assertEquals(rim, IslandFeatures.springRimAt(x, z), "rim at " + x + "," + z + ", " + s.where());
                    if (!rim) {
                        continue;
                    }
                    rims++;
                    var w = IslandWater.waterColumnAt(x, z);
                    assertTrue(w != null && w.seabedY > w.waterLevel, "rim without its dry patch at " + x + "," + z);
                    double[] recs = IslandFeatures.sitesTouchingChunk(x >> 4, z >> 4);
                    boolean covered = false;
                    for (int o = 0; o < recs.length && !covered; o += IslandFeatures.STRIDE) {
                        covered = (int) recs[o] == Type.SPRING.ordinal()
                                && Math.hypot(x - recs[o + IslandFeatures.HEADING], z - recs[o + IslandFeatures.EXTRA_B])
                                <= IslandFeatures.SPRING_DECOR_REACH;
                    }
                    assertTrue(covered, "no pool record reaches rim column " + x + "," + z + ", " + s.where());
                }
            }
        }
        assertTrue(rims > 500, "too few rim columns: " + rims);
    }

    // ---- helpers ---------------------------------------------------------------------------------------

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
}
