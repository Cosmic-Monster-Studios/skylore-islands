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

    /**
     * Task 11b's tors: low, wide clusters of 2 to 5 rounded boulders of different sizes, some with gaps between them,
     * some stacked off-centre with an overhang; within the reach, one block into the ground, shape from the seed only.
     */
    @Test
    void torShapeFollowsTheBrief() {
        SplittableRandom rng = new SplittableRandom(7);
        Set<Integer> counts = new HashSet<>();
        int reach = (int) Math.ceil(IslandFeatures.TOR_REACH) + 3;
        int n = 400;
        int withGap = 0;
        int withOverhang = 0;
        double aspect = 0.0;
        int tallest = 0;
        for (int i = 0; i < n; i++) {
            int seed = rng.nextInt();
            IslandDecorFeature.Tor tor = IslandDecorFeature.Tor.of(seed);
            assertEquals(tor.toString(), IslandDecorFeature.Tor.of(seed).toString(), "shape depends on the seed only");
            assertTrue(tor.count >= 2 && tor.count <= 5, "boulders " + tor.count);
            counts.add(tor.count);
            assertTrue(tor.radius[0] >= 2.2 && tor.radius[0] <= 3.2, "ground boulder radius " + tor.radius[0]);
            for (int k = 1; k < tor.count; k++) {
                assertTrue(tor.radius[k] >= 1.0 && tor.radius[k] <= 2.4, "radius " + tor.radius[k]);
            }
            int top = Integer.MIN_VALUE;
            int bottom = Integer.MAX_VALUE;
            int minX = Integer.MAX_VALUE;
            int maxX = Integer.MIN_VALUE;
            int columns = 0;
            boolean overhang = false;
            for (int dx = -reach; dx <= reach; dx++) {
                for (int dz = -reach; dz <= reach; dz++) {
                    int t = tor.topOffset(dx, dz);
                    if (t == Integer.MIN_VALUE) {
                        continue;
                    }
                    columns++;
                    minX = Math.min(minX, dx);
                    maxX = Math.max(maxX, dx);
                    assertTrue(Math.hypot(dx, dz) <= IslandFeatures.TOR_REACH, "column " + dx + "," + dz + " outside the reach");
                    top = Math.max(top, t);
                    overhang |= tor.groundRunTop(dx, dz) == Integer.MIN_VALUE;
                    for (int dy = -4; dy <= 14; dy++) {
                        if (tor.contains(dx, dy, dz)) {
                            bottom = Math.min(bottom, dy);
                        }
                    }
                }
            }
            assertTrue(columns > 10, "a tor covers some columns");
            assertEquals(tor.height, top, "tallest column is the tor's height above the ground block");
            assertEquals(-1, bottom, "sits one block into the ground");
            tallest = Math.max(tallest, tor.height);
            aspect += (maxX - minX + 1) / (double) (tor.height + 2);
            withOverhang += overhang ? 1 : 0;
            // A gap: some column on the line between the ground boulder and a boulder resting beside it holds no rock.
            boolean gap = false;
            for (int k = 1; k < tor.count && !gap; k++) {
                if (tor.stacked[k]) {
                    continue;
                }
                for (double f = 0.0; f <= 1.0 && !gap; f += 0.05) {
                    int x = (int) Math.round(tor.offsetX[k] * f);
                    int z = (int) Math.round(tor.offsetZ[k] * f);
                    gap = tor.topOffset(x, z) == Integer.MIN_VALUE;
                }
            }
            withGap += gap ? 1 : 0;
        }
        System.out.println("tors: tallest " + tallest + ", mean width / height " + aspect / n + ", with a gap " + withGap
                + ", with an overhang " + withOverhang + " of " + n);
        assertEquals(Set.of(2, 3, 4, 5), counts, "all boulder counts occur");
        assertTrue(tallest <= 7, "tors stay low: tallest " + tallest);
        assertTrue(aspect / n >= 1.3, "tors are wider than tall: " + aspect / n);
        assertTrue(withGap >= n / 5, "gaps between boulders in only " + withGap + " of " + n);
        assertTrue(withOverhang >= n / 10, "stacked overhangs in only " + withOverhang + " of " + n);
    }

    /**
     * No overworld tor block is one that dirt or moss disks and ores target (stone, the stone variants, deepslate,
     * dirt): a later neighbouring chunk's decoration writes into a tor's chunk, and Geophilic's coarse-dirt disks over
     * #moss_replaceable capped a stone tor with coarse dirt (see torPalette). Within a boulder the blocks mix: most
     * boulders of ten or more blocks hold at least two kinds, and both main kinds are common overall.
     */
    @Test
    void torPaletteMixesAndAvoidsDiskTargets() {
        BlockState[] palette = IslandDecorFeature.torPalette(false);
        Set<Block> banned = Set.of(Blocks.STONE, Blocks.ANDESITE, Blocks.GRANITE, Blocks.DIORITE, Blocks.TUFF, Blocks.DEEPSLATE,
                Blocks.DIRT, Blocks.COARSE_DIRT, Blocks.GRASS_BLOCK, Blocks.PODZOL, Blocks.ROOTED_DIRT, Blocks.CALCITE);
        for (BlockState b : palette) {
            assertFalse(banned.contains(b.getBlock()), "tor block a disk or ore targets: " + b.getBlock());
        }
        SplittableRandom rng = new SplittableRandom(3);
        int[] totals = new int[palette.length];
        int boulders = 0;
        int mixed = 0;
        for (int i = 0; i < 200; i++) {
            IslandDecorFeature.Tor tor = IslandDecorFeature.Tor.of(rng.nextInt());
            int[][] perBoulder = new int[tor.count][palette.length];
            for (int dx = -8; dx <= 8; dx++) {
                for (int dz = -8; dz <= 8; dz++) {
                    for (int dy = -1; dy <= 10; dy++) {
                        int b = tor.boulderAt(dx, dy, dz);
                        if (b < 0 || !tor.contains(dx, dy, dz)) {
                            continue;
                        }
                        int idx = tor.blockIndex(dx, dy, dz, 1000 + dx, 80 + dy, -300 + dz, palette.length);
                        perBoulder[b][idx]++;
                        totals[idx]++;
                        assertEquals(idx, tor.blockIndex(dx, dy, dz, 1000 + dx, 80 + dy, -300 + dz, palette.length), "position only");
                    }
                }
            }
            for (int[] c : perBoulder) {
                int size = 0;
                int kinds = 0;
                for (int v : c) {
                    size += v;
                    kinds += v > 0 ? 1 : 0;
                }
                if (size >= 10) {
                    boulders++;
                    mixed += kinds >= 2 ? 1 : 0;
                }
            }
        }
        int all = 0;
        for (int v : totals) {
            all += v;
        }
        System.out.println("tor blocks: " + java.util.Arrays.toString(totals) + "; mixed boulders " + mixed + " of " + boulders);
        assertTrue(mixed >= 0.9 * boulders, "boulders mix their blocks: " + mixed + " of " + boulders);
        assertTrue(totals[0] > 0.25 * all && totals[1] > 0.25 * all, "both main blocks are common: " + java.util.Arrays.toString(totals));
        assertTrue(totals[2] > 0.03 * all && totals[2] < 0.2 * all, "a few blocks of the third kind: " + java.util.Arrays.toString(totals));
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
