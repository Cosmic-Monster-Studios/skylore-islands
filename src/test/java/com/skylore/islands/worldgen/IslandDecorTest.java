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

/**
 * The decoration feature's site selection and the pure parts of the tor (shape, palette, and its placement over synthetic
 * ground through the feature's own plan and column writer). Writing into a real chunk is checked in game.
 */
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
     * some stacked off-centre with an overhang; within the reach, resting in the ground block, shape from the seed only.
     * The model alone can't tell a boulder that stands clear from one sunk flush with the ground: see
     * {@link #placedTorsStandClearOfTheGround} for what shows.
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
            assertTrue(tor.radius[0] >= 2.2 && tor.radius[0] <= 2.9, "ground boulder radius " + tor.radius[0]);
            for (int k = 1; k < tor.count; k++) {
                double scale = tor.stacked[k] ? 0.75 : 1.0;
                assertTrue(tor.radius[k] >= 1.5 * scale && tor.radius[k] <= 2.2 * scale, "radius " + tor.radius[k]);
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
                    overhang |= tor.fillBottom(dx, dz) == Integer.MIN_VALUE;
                    for (int dy = -4; dy <= 14; dy++) {
                        if (tor.contains(dx, dy, dz)) {
                            bottom = Math.min(bottom, dy);
                        }
                    }
                }
            }
            assertTrue(columns > 10, "a tor covers some columns");
            assertEquals(tor.height, top, "tallest column is the tor's height above the ground block");
            assertTrue(bottom == -1 || bottom == 0, "rests in its ground block, bottom " + bottom);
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
        assertTrue(withGap >= n / 3, "gaps between boulders in only " + withGap + " of " + n);
        assertTrue(withOverhang >= n / 10, "stacked overhangs in only " + withOverhang + " of " + n);
    }

    /**
     * Tor rock is natural stone that the pack's dirt and moss disks and ores don't target (fix round 1): smooth basalt,
     * calcite and basalt, none of them stone, a stone variant, deepslate, a dirt-tag block, cobblestone (which read as a
     * man-made pile in game) or dripstone block (which read as coarse dirt). A neighbouring chunk's later decoration writes into a tor's chunk, and Geophilic's
     * coarse-dirt disks over #moss_replaceable capped a stone tor (see torPalette). Each boulder mixes its blocks (two
     * kinds or more in nearly all boulders of ten blocks or more), boulders differ in their main rock, and all three
     * rocks are common overall.
     */
    @Test
    void torPaletteIsNaturalAndAvoidsDiskTargets() {
        BlockState[] palette = IslandDecorFeature.torPalette(false);
        assertEquals(Set.of(Blocks.SMOOTH_BASALT, Blocks.CALCITE, Blocks.BASALT),
                Set.of(palette[0].getBlock(), palette[1].getBlock(), palette[2].getBlock()));
        Set<Block> banned = Set.of(Blocks.STONE, Blocks.ANDESITE, Blocks.GRANITE, Blocks.DIORITE, Blocks.TUFF, Blocks.DEEPSLATE,
                Blocks.DIRT, Blocks.COARSE_DIRT, Blocks.GRASS_BLOCK, Blocks.PODZOL, Blocks.ROOTED_DIRT, Blocks.MOSS_BLOCK,
                Blocks.COBBLESTONE, Blocks.MOSSY_COBBLESTONE, Blocks.DRIPSTONE_BLOCK);
        for (BlockState b : palette) {
            assertFalse(banned.contains(b.getBlock()), "tor block a disk or ore targets, or man-made: " + b.getBlock());
        }
        SplittableRandom rng = new SplittableRandom(3);
        int[] totals = new int[palette.length];
        int boulders = 0;
        int basaltBoulders = 0;
        int mixed = 0;
        Set<Integer> mains = new HashSet<>();
        int toursWithTwoRocks = 0;
        for (int i = 0; i < 200; i++) {
            IslandDecorFeature.Tor tor = IslandDecorFeature.Tor.of(rng.nextInt());
            Set<Integer> own = new HashSet<>();
            for (int k = 0; k < tor.count; k++) {
                mains.add(tor.rock[k]);
                own.add(tor.rock[k]);
            }
            toursWithTwoRocks += own.size() >= 2 ? 1 : 0;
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
            for (int bi = 0; bi < perBoulder.length; bi++) {
                int[] c = perBoulder[bi];
                // One rock per boulder: calcite is never speckled with basalt, nor basalt with calcite.
                assertFalse(c[1] > 0 && (c[0] > 0 || c[2] > 0), "boulder " + bi + " of a tor mixes calcite with basalt: "
                        + java.util.Arrays.toString(c));
                assertTrue(tor.rock[bi] == 1 ? c[0] + c[2] == 0 : c[1] == 0, "boulder " + bi + " of main rock " + tor.rock[bi]
                        + " holds " + java.util.Arrays.toString(c));
                int size = 0;
                int kinds = 0;
                for (int v : c) {
                    size += v;
                    kinds += v > 0 ? 1 : 0;
                }
                if (size >= 10) {
                    boulders++;
                    if (tor.rock[bi] != 1) {
                        basaltBoulders++;
                        mixed += kinds >= 2 ? 1 : 0;
                    }
                }
            }
        }
        int all = 0;
        for (int v : totals) {
            all += v;
        }
        System.out.println("tor blocks: " + java.util.Arrays.toString(totals) + "; mixed boulders " + mixed + " of " + boulders
                + "; tors with boulders of two main rocks " + toursWithTwoRocks + " of 200");
        assertTrue(mixed >= 0.8 * basaltBoulders, "basalt boulders speckle with the other basalt: " + mixed + " of " + basaltBoulders);
        assertEquals(Set.of(0, 1, 2), mains, "every rock is some boulder's main rock");
        assertTrue(toursWithTwoRocks >= 60, "boulders of a tor differ: " + toursWithTwoRocks);
        for (int v : totals) {
            assertTrue(v > 0.1 * all, "every rock is common: " + java.util.Arrays.toString(totals));
        }
    }

    /**
     * What a tor looks like once placed (fix round 2): the feature's own plan and column writer run over synthetic
     * ground, flat, sloping, and terraced like the badlands and the gorge walls, and only the rock standing above that
     * ground is judged, as a player sees it. In game the first tors were 1 to 3 block heaps: boulders sat half sunk, a
     * side boulder often never rose over the ground block, and on terraces the plane through the ring buried the uphill
     * half. Most tors must show two or more separate rocks, stand 3 or more blocks high, and lose little to the ground.
     */
    @Test
    void placedTorsStandClearOfTheGround() {
        record Terrain(String name, IslandDecorFeature.Ground ground) { }
        List<Terrain> terrains = List.of(
                new Terrain("flat", (x, z) -> 100),
                new Terrain("slope", (x, z) -> 100 + (int) Math.floor(0.45 * x + 0.2 * z)),
                // Steps of 2 blocks every 5 along x and of 1 every 4 along z, like badlands terraces.
                new Terrain("terraces", (x, z) -> 100 + 2 * Math.floorDiv(x, 5) + Math.floorDiv(z + 1, 4)),
                new Terrain("bumpy", (x, z) -> 100 + (int) Math.round(1.2 * Math.sin(x * 0.7) + Math.cos(z * 0.9 + x * 0.3))));
        int reach = (int) Math.ceil(IslandFeatures.TOR_REACH);
        List<String> failures = new ArrayList<>();
        for (Terrain terrain : terrains) {
            SplittableRandom rng = new SplittableRandom(11);
            int n = 300;
            int twoRocks = 0;
            int tallEnough = 0;
            int noRock = 0;
            int buried = 0;
            int modelColumns = 0;
            int tallest = 0;
            for (int i = 0; i < n; i++) {
                int seed = rng.nextInt();
                int bx = rng.nextInt(-40, 40);
                int bz = rng.nextInt(-40, 40);
                // Planning reads the ring and the ground under each boulder, all within the ring's radius: the read
                // range sitesTouchingChunk's padding allows for.
                int ring = reach + 1;
                IslandDecorFeature.Tor tor = IslandDecorFeature.planTor(seed, bx, bz, (x, z) -> {
                    assertTrue(Math.abs(x - bx) <= ring && Math.abs(z - bz) <= ring, "ground read at " + (x - bx) + "," + (z - bz));
                    return terrain.ground().at(x, z);
                });
                assertNotNull(tor, terrain.name() + ": a plane on full ground");
                // Rock above its column's ground, packed (x, y, z) to its height over that ground.
                java.util.Map<Long, Integer> visible = new java.util.HashMap<>();
                for (int dx = -reach; dx <= reach; dx++) {
                    for (int dz = -reach; dz <= reach; dz++) {
                        int x = bx + dx;
                        int z = bz + dz;
                        int surface = terrain.ground().at(x, z);
                        int before = visible.size();
                        // Fill under a boulder takes the rock family (calcite or basalt) of the boulder it holds up.
                        int fillLow = tor.fillBottom(dx, dz);
                        int ownerCalcite = fillLow == Integer.MIN_VALUE ? -1 : tor.rock[tor.boulderAt(dx, fillLow, dz)] == 1 ? 1 : 0;
                        int groundDy = (int) Math.round(tor.plane[0] + tor.plane[1] * dx + tor.plane[2] * dz);
                        IslandDecorFeature.placeTorColumn(tor, x, z, surface, 400, 3, new IslandDecorFeature.TorSink() {
                            @Override
                            public boolean rock(int wx, int y, int wz, int paletteIndex) {
                                assertTrue(y >= surface, "rock below the column's ground");
                                if (ownerCalcite >= 0 && y - groundDy < fillLow) {
                                    assertEquals(ownerCalcite, paletteIndex == 1 ? 1 : 0, terrain.name() + ": fill under a boulder at "
                                            + (wx - bx) + "," + (wz - bz) + " is the wrong rock family");
                                }
                                if (y > surface) {
                                    visible.put(((long) (wx - bx + 64) << 40) | ((long) (y - 50) << 20) | (wz - bz + 64), y - surface);
                                }
                                return true;
                            }

                            @Override
                            public void moss(int wx, int y, int wz) {
                            }
                        });
                        if (tor.topOffset(dx, dz) != Integer.MIN_VALUE) {
                            modelColumns++;
                            buried += visible.size() > before ? 0 : 1;
                        }
                    }
                }
                // A rock is a body of 4 or more blocks standing 2 or more over the ground.
                int rocks = 0;
                int rise = 0;
                for (int[] body : bodies(visible)) {
                    rise = Math.max(rise, body[1]);
                    rocks += body[0] >= 4 && body[1] >= 2 ? 1 : 0;
                }
                twoRocks += rocks >= 2 ? 1 : 0;
                noRock += rocks == 0 ? 1 : 0;
                tallEnough += rise >= 3 ? 1 : 0;
                tallest = Math.max(tallest, rise);
            }
            System.out.println("placed tors on " + terrain.name() + ": two or more rocks " + twoRocks + ", 3+ high " + tallEnough
                    + ", no rock " + noRock + ", tallest " + tallest + ", buried columns " + buried + " of " + modelColumns
                    + " (of " + n + ")");
            check(failures, twoRocks >= n * 0.45, terrain.name() + ": separate rocks in only " + twoRocks + " of " + n);
            check(failures, tallEnough >= n * 0.7, terrain.name() + ": 3 or more blocks high in only " + tallEnough + " of " + n);
            check(failures, noRock <= n / 50, terrain.name() + ": " + noRock + " tors without a rock 2 high");
            // Over its own column's ground, which on a slope or a lower step lies under the tor's.
            int low = terrain.name().equals("flat") ? 8 : 10;
            check(failures, tallest <= low, terrain.name() + ": tors stay low, tallest " + tallest);
            check(failures, buried <= modelColumns * 0.1, terrain.name() + ": " + buried + " of " + modelColumns + " columns buried");
        }
        assertTrue(failures.isEmpty(), String.join("; ", failures));
    }

    private static void check(List<String> failures, boolean ok, String message) {
        if (!ok) {
            failures.add(message);
        }
    }

    /** The 26-connected bodies among packed (x, y, z) voxels, each as {blocks, greatest height over the ground}. */
    private static List<int[]> bodies(java.util.Map<Long, Integer> voxels) {
        Set<Long> seen = new HashSet<>();
        List<int[]> out = new ArrayList<>();
        // 26-connected: rocks touching only at an edge or a corner still read as one.
        long[] steps = new long[26];
        int k = 0;
        for (int sx = -1; sx <= 1; sx++) {
            for (int sy = -1; sy <= 1; sy++) {
                for (int sz = -1; sz <= 1; sz++) {
                    if (sx != 0 || sy != 0 || sz != 0) {
                        steps[k++] = ((long) sx << 40) + ((long) sy << 20) + sz;
                    }
                }
            }
        }
        for (long start : voxels.keySet()) {
            if (!seen.add(start)) {
                continue;
            }
            int size = 0;
            int rise = 0;
            java.util.ArrayDeque<Long> queue = new java.util.ArrayDeque<>();
            queue.add(start);
            while (!queue.isEmpty()) {
                long v = queue.poll();
                size++;
                rise = Math.max(rise, voxels.get(v));
                for (long st : steps) {
                    long w = v + st;
                    if (voxels.containsKey(w) && seen.add(w)) {
                        queue.add(w);
                    }
                }
            }
            out.add(new int[] {size, rise});
        }
        return out;
    }

    /**
     * The ground plane a tor follows (fix round 1): a flat ring gives a level plane at its height, a sloping ring the
     * slope (so a tor on a hillside isn't buried uphill), a too-steep ring is clamped, one odd ring point (a roof, a
     * hole) moves the centre at most 2 from the median, and too few valid points give no plane.
     */
    @Test
    void torGroundPlaneFollowsTheSlope() {
        boolean[] all = new boolean[8];
        java.util.Arrays.fill(all, true);
        int[] flat = {70, 70, 70, 70, 70, 70, 70, 70};
        double[] p = IslandDecorFeature.fitGround(flat, all, 8);
        assertEquals(70.0, p[0], 1e-9);
        assertEquals(0.0, p[1], 1e-9);
        assertEquals(0.0, p[2], 1e-9);
        int[] slope = new int[8];
        for (int i = 0; i < 8; i++) {
            double a = i * Math.PI / 4;
            slope[i] = 70 + (int) Math.round(0.5 * Math.round(Math.cos(a) * 8));
        }
        p = IslandDecorFeature.fitGround(slope, all, 8);
        assertEquals(70.0, p[0], 0.3);
        assertEquals(0.5, p[1], 0.1, "slope along x");
        assertEquals(0.0, p[2], 0.1);
        int[] steep = new int[8];
        for (int i = 0; i < 8; i++) {
            steep[i] = 70 + 3 * (int) Math.round(Math.sin(i * Math.PI / 4) * 8);
        }
        p = IslandDecorFeature.fitGround(steep, all, 8);
        assertEquals(1.0, Math.hypot(p[1], p[2]), 1e-9, "clamped");
        int[] roof = {70, 70, 70, 70, 90, 70, 70, 70};
        p = IslandDecorFeature.fitGround(roof, all, 8);
        assertTrue(Math.abs(p[0] - 70.0) <= 2.0 + 1e-9, "one odd point: centre " + p[0]);
        boolean[] few = {true, false, true, false, true, false, false, false};
        assertNull(IslandDecorFeature.fitGround(flat, few, 8));
    }

    @Test
    void netherUsesLavaAndNetherBlocks() {
        Set<Block> blocks = new HashSet<>();
        for (BlockState s : IslandDecorFeature.torPalette(true)) {
            blocks.add(s.getBlock());
        }
        assertEquals(Set.of(Blocks.BLACKSTONE, Blocks.BASALT), blocks);
        // Basalt is in both (the overworld's streaked dark rock); the Nether's own blackstone stays out of the overworld.
        for (BlockState s : IslandDecorFeature.torPalette(false)) {
            assertFalse(s.is(Blocks.BLACKSTONE), "overworld palette holds blackstone");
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
