package com.skylore.islands.worldgen;

import com.skylore.islands.config.SkyloreConfig;
import com.skylore.islands.worldgen.density.CellularIslandDensityFunction.IslandLayout;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ShatteredIslandTest {
    private static final int HALF = 100;
    /** Islands the block-level tests walk, spread over the radius range. */
    private static final int SAMPLE = 8;

    @BeforeAll
    static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @BeforeEach
    void pack() {
        SkyloreConfig.setTestOverride(512, 60, 260, 65, 230);
        TerrainProbe.useSeed(TerrainProbe.SEED);
    }

    @AfterEach
    void reset() {
        SkyloreConfig.clearTestOverride();
        TerrainProbe.useSeed(TerrainProbe.SEED);
    }

    private static List<IslandLayout> shattered() {
        List<IslandLayout> out = new ArrayList<>();
        for (int cx = -HALF; cx < HALF; cx++) {
            for (int cz = -HALF; cz < HALF; cz++) {
                IslandLayout l = TerrainProbe.layoutOfCell(cx, cz);
                if (l != null && l.archetype >= 0 && IslandType.isShattered(l)) {
                    out.add(l);
                }
            }
        }
        return out;
    }

    private static List<IslandLayout> sample() {
        List<IslandLayout> all = new ArrayList<>(shattered());
        all.sort((a, b) -> Integer.compare(a.baseRadius, b.baseRadius));
        List<IslandLayout> out = new ArrayList<>();
        for (int i = 0; i < SAMPLE && i < all.size(); i++) {
            out.add(all.get(i * (all.size() - 1) / (SAMPLE - 1)));
        }
        return out;
    }

    private static String who(IslandLayout l) {
        return "cell " + l.cellX + "," + l.cellZ + " radius " + l.baseRadius;
    }

    /** True when block column (x, z) lies on the island's main body. */
    private static boolean onBody(IslandLayout l, int x, int z) {
        return normDist(l, x, z) < 1.0;
    }

    private static double normDist(IslandLayout l, int x, int z) {
        double wx = x + com.skylore.islands.worldgen.IslandLayout.warpOffsetX(x, z);
        double wz = z + com.skylore.islands.worldgen.IslandLayout.warpOffsetZ(x, z);
        double dx = wx - l.centerX;
        double dz = wz - l.centerZ;
        return Math.hypot(dx, dz) / Volcano.effectiveRadius(l, Math.atan2(dz, dx));
    }

    private interface ColumnVisitor {
        void at(int x, int z);
    }

    /** Every step-th block column of the island's main body. */
    private static void forBody(IslandLayout l, int step, ColumnVisitor each) {
        long[] c = com.skylore.islands.worldgen.IslandLayout.unwarp(l.centerX, l.centerZ);
        int reach = (int) (l.baseRadius * com.skylore.islands.worldgen.IslandLayout.MAX_SHAPE_SCALE) + 64;
        for (int x = (int) c[0] - reach; x <= c[0] + reach; x += step) {
            for (int z = (int) c[1] - reach; z <= c[1] + reach; z += step) {
                if (onBody(l, x, z)) {
                    each.at(x, z);
                }
            }
        }
    }

    private static boolean isOre(BlockState s) {
        return s != null && (s.is(Blocks.COAL_ORE) || s.is(Blocks.IRON_ORE) || s.is(Blocks.COPPER_ORE)
                || s.is(Blocks.GOLD_ORE) || s.is(Blocks.REDSTONE_ORE) || s.is(Blocks.LAPIS_ORE) || s.is(Blocks.DIAMOND_ORE));
    }

    // ---- tests -----------------------------------------------------------------------------------------------

    @Test
    void fiveToTwelvePieces() {
        List<IslandLayout> all = shattered();
        assertTrue(all.size() >= 40, "shattered " + all.size());
        for (IslandLayout l : all) {
            int count = ShatteredIsland.pieceCount(l);
            assertTrue(count >= 5 && count <= 12, count + " pieces on " + who(l));
            Set<Integer> seen = new HashSet<>();
            forBody(l, 3, (x, z) -> seen.add(ShatteredIsland.pieceAt(l, x, z)));
            seen.remove(-1);
            assertEquals(count, seen.size(), "pieces on the body of " + who(l));
        }
    }

    /** Each piece is one connected stretch of body columns, none smaller than a disc of radius 6. */
    @Test
    void noCrumbs() {
        for (IslandLayout l : sample()) {
            Map<Long, Integer> piece = new HashMap<>();
            forBody(l, 1, (x, z) -> {
                int p = ShatteredIsland.pieceAt(l, x, z);
                if (p >= 0) {
                    piece.put(((long) x << 32) ^ (z & 0xFFFFFFFFL), p);
                }
            });
            Set<Long> done = new HashSet<>();
            int[] perPiece = new int[ShatteredIsland.pieceCount(l)];
            List<String> crumbs = new ArrayList<>();
            for (Map.Entry<Long, Integer> e : piece.entrySet()) {
                if (!done.add(e.getKey())) {
                    continue;
                }
                int p = e.getValue();
                int size = 0;
                ArrayDeque<Long> queue = new ArrayDeque<>();
                queue.add(e.getKey());
                while (!queue.isEmpty()) {
                    long k = queue.poll();
                    size++;
                    int x = (int) (k >> 32);
                    int z = (int) k;
                    long[] next = {
                            ((long) (x + 1) << 32) ^ (z & 0xFFFFFFFFL), ((long) (x - 1) << 32) ^ (z & 0xFFFFFFFFL),
                            ((long) x << 32) ^ ((z + 1) & 0xFFFFFFFFL), ((long) x << 32) ^ ((z - 1) & 0xFFFFFFFFL)};
                    for (long n : next) {
                        Integer q = piece.get(n);
                        if (q != null && q == p && done.add(n)) {
                            queue.add(n);
                        }
                    }
                }
                perPiece[p] += size;
                if (size < ShatteredIsland.MIN_PIECE_COLUMNS) {
                    crumbs.add("piece " + p + " part of " + size + " at " + (int) (e.getKey() >> 32) + "," + (int) (long) e.getKey());
                }
            }
            assertTrue(crumbs.isEmpty(), who(l) + ": " + crumbs);
            for (int p = 0; p < perPiece.length; p++) {
                assertTrue(perPiece[p] >= ShatteredIsland.MIN_PIECE_COLUMNS, "piece " + p + " " + perPiece[p] + " on " + who(l));
            }
        }
    }

    /** Kinds of crack point the block-level crack test takes on every island. */
    private static final int INLAND = 0;
    private static final int NARROW = 1;
    private static final int RIM = 2;
    private static final int JUNCTION = 3;
    private static final String[] KIND = {"inland", "narrow", "rim", "junction"};
    private static final int[] PER_ISLAND = {3, 2, 3, 2};

    /**
     * Across every sampled crack the terrain is open, at least 3 columns wide, from over the highest wall's top to under
     * the lowest belly. Every shattered island of the test area gives a few points of each kind: inland, where the crack
     * is narrowest, near the rim and at junctions. Only other islands (not this island's satellites and islets) rule a
     * point out.
     */
    @Test
    void cracksOpenToSkyAtBlockLevel() {
        int[] points = new int[4];
        int islands = 0;
        List<String> bad = new ArrayList<>();
        for (IslandLayout l : shattered()) {
            islands++;
            int[] taken = new int[4];
            forBody(l, 5, (x, z) -> {
                double edge = ShatteredIsland.crackEdge(l, x, z);
                if (edge >= -1.0) {
                    return;
                }
                double nd = normDist(l, x, z);
                double half = ShatteredIsland.halfWidthAt(x, z);
                int kind = nd >= 0.8 && nd < 0.95 ? RIM
                        : nd >= 0.8 ? -1
                        : junction(l, x, z) ? JUNCTION
                        : half < ShatteredIsland.HALF_MIN + 0.25 && edge < -half + 0.75 ? NARROW
                        : INLAND;
                if (kind < 0 || taken[kind] >= PER_ISLAND[kind] || Math.floorMod(x * 31 + z * 17, 3) != 0
                        || !alone(l, x, z)) {
                    return;
                }
                taken[kind]++;
                points[kind]++;
                String fail = openAcross(l, x, z);
                if (fail != null) {
                    bad.add(KIND[kind] + " " + who(l) + " at " + x + "," + z + ": " + fail);
                }
            });
        }
        String counts = islands + " islands, inland " + points[INLAND] + " narrow " + points[NARROW] + " rim " + points[RIM]
                + " junction " + points[JUNCTION];
        assertTrue(islands >= 40 && points[INLAND] >= 100 && points[NARROW] >= 30 && points[RIM] >= 100
                && points[JUNCTION] >= 50, counts);
        assertTrue(bad.isEmpty(), bad.size() + " closed of " + counts + ": " + bad.subList(0, Math.min(8, bad.size())));
    }

    /** True when the columns 10 blocks round (x, z) belong to three or more pieces. */
    private static boolean junction(IslandLayout l, int x, int z) {
        Set<Integer> pieces = new HashSet<>();
        for (int a = 0; a < 8; a++) {
            double t = a * Math.PI / 4.0;
            pieces.add(ShatteredIsland.pieceAt(l, x + (int) Math.round(10 * Math.cos(t)), z + (int) Math.round(10 * Math.sin(t))));
        }
        pieces.remove(-1);
        return pieces.size() >= 3;
    }

    /** True when every column within 16 blocks of (x, z) belongs to {@code l} or to no island. */
    private static boolean alone(IslandLayout l, int x, int z) {
        for (int dx = -16; dx <= 16; dx += 4) {
            for (int dz = -16; dz <= 16; dz += 4) {
                IslandLayout at = com.skylore.islands.worldgen.IslandLayout.layoutContaining(x + dx, z + dz);
                if (at != null && (at.cellX != l.cellX || at.cellZ != l.cellZ)) {
                    return false;
                }
            }
        }
        return true;
    }

    private static final int[][] AXES = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};

    /** Null when the crack through (x, z) is open; otherwise what is wrong. */
    private static String openAcross(IslandLayout l, int x, int z) {
        // The walls: the first non-crack body column each way along both axes, within 24 blocks.
        int low = Integer.MAX_VALUE;
        int high = Integer.MIN_VALUE;
        int walls = 0;
        boolean rock = false;
        for (int[] u : AXES) {
            int d = 1;
            while (d <= 24 && ShatteredIsland.isCrack(l, x + u[0] * d, z + u[1] * d)) {
                d++;
            }
            ShatteredIsland.Column w = d > 24 ? null : ShatteredIsland.wallColumn(l, x + u[0] * d, z + u[1] * d);
            if (w == null) {
                continue;
            }
            walls++;
            low = Math.min(low, w.bottomY());
            high = Math.max(high, w.topY());
            // The walls are real rock, looked for away from the crack only: on from the wall, up to 24 blocks.
            for (int k = d; k <= d + 24 && !rock; k++) {
                for (int y = w.bottomY(); y <= w.topY() && !rock; y += 2) {
                    rock = TerrainProbe.solid(x + u[0] * k, y, z + u[1] * k);
                }
            }
        }
        if (walls == 0) {
            return "no wall within 24 blocks";
        }
        if (!rock) {
            return "no wall rock past any wall";
        }
        for (int y = low; y <= high; y++) {
            if (TerrainProbe.solid(x, y, z)) {
                return "solid at y " + y + " (" + low + ".." + high + ")";
            }
            int run = Math.max(run(x, y, z, 1, 0), run(x, y, z, 0, 1));
            if (run < 3) {
                return "only " + run + " open at y " + y;
            }
        }
        return null;
    }

    /** Open blocks in a row through (x, y, z) along (ux, uz), counting up to 3 each way. */
    private static int run(int x, int y, int z, int ux, int uz) {
        int run = 1;
        for (int d = 1; d <= 3 && !TerrainProbe.solid(x + ux * d, y, z + uz * d); d++) {
            run++;
        }
        for (int d = 1; d <= 3 && !TerrainProbe.solid(x - ux * d, y, z - uz * d); d++) {
            run++;
        }
        return run;
    }

    /**
     * A piece moves as one: inside it, away from the cracks, the terrain's top and belly both follow the designed ones
     * moved by the piece's offset, and the rock is solid from half way down the belly to the top. The belly's detail
     * noise and the interpolation move a real belly by several blocks either way, so the belly is judged by how its
     * error goes with the offset: the same for raised and sunk pieces, where an unmoved belly would differ by their
     * whole offset.
     */
    @Test
    void piecesMoveAsOne() {
        // columns, sum of top error, sum of belly error on raised (offset >= 6) and sunk (<= -6) columns, and their counts
        double[] sum = new double[6];
        List<String> bad = new ArrayList<>();
        for (IslandLayout l : sample()) {
            forBody(l, 7, (x, z) -> {
                double[] g = IslandSurfaceTest.geometry(l, x, z);
                if (g == null || g[2] >= 0.7 || ShatteredIsland.crackEdge(l, x, z) < 8.0 || !alone(l, x, z)) {
                    return;
                }
                double off = ShatteredIsland.offsetAt(l, x, z);
                double top = l.altitude + IslandSurface.top(l, x, z, g[0], g[1], g[2], g[3], g[4]);
                double belly = IslandVolume.bottomBase(l, g[4], IslandVolume.surfaceNoise2D(x, z));
                if (com.skylore.islands.worldgen.IslandLayout.isLargeLand(l)) {
                    belly += IslandVolume.spireDepth(x, z, g[4], belly);
                }
                double bottom = l.altitude + off
                        - Math.min(belly, com.skylore.islands.worldgen.IslandLayout.Y_PAD_BELOW - 12.0 + off);
                int surface = Integer.MIN_VALUE;
                for (int y = (int) top + 8; y > bottom - 30 && surface == Integer.MIN_VALUE; y--) {
                    if (TerrainProbe.solid(x, y, z)) {
                        surface = y;
                    }
                }
                int lowest = Integer.MIN_VALUE;
                for (int y = (int) bottom - 30; y < surface; y++) {
                    if (TerrainProbe.solid(x, y, z)) {
                        lowest = y;
                        break;
                    }
                }
                String at = x + "," + z + " offset " + String.format("%.1f", off) + " on " + who(l);
                if (surface == Integer.MIN_VALUE || Math.abs(surface - top) > 5) {
                    bad.add("top " + surface + " designed " + String.format("%.1f", top) + " at " + at);
                    return;
                }
                // The belly's lower half is ragged on any island (hanging spires, detail noise), so the check runs from
                // half way down the moved belly to the top.
                for (int y = (int) Math.ceil(l.altitude + off - 0.5 * belly); y <= surface - 4; y++) {
                    if (!TerrainProbe.solid(x, y, z)) {
                        bad.add("hollow at y " + y + " between " + lowest + " and " + surface + " at " + at);
                        return;
                    }
                }
                sum[0]++;
                sum[1] += Math.abs(surface - top);
                if (off >= 6.0) {
                    sum[2] += lowest - bottom;
                    sum[4]++;
                } else if (off <= -6.0) {
                    sum[3] += lowest - bottom;
                    sum[5]++;
                }
            });
        }
        assertTrue(bad.isEmpty(), bad.size() + " off: " + bad.subList(0, Math.min(8, bad.size())));
        String stats = "columns " + (int) sum[0] + ", raised " + (int) sum[4] + ", sunk " + (int) sum[5];
        assertTrue(sum[0] > 300 && sum[4] > 30 && sum[5] > 30, stats);
        assertTrue(sum[1] / sum[0] <= 1.5, "mean top error " + sum[1] / sum[0] + ", " + stats);
        double raised = sum[2] / sum[4];
        double sunk = sum[3] / sum[5];
        assertTrue(Math.abs(raised - sunk) <= 3.0, "belly error raised " + raised + " sunk " + sunk + ", " + stats);
    }

    /** Threads meeting a new island at once build its pieces once and all get that build. */
    @Test
    void piecesBuiltOncePerIsland() throws Exception {
        IslandLayout l = shattered().get(0);
        ShatteredIsland.forgetSharedPieces();
        int before = ShatteredIsland.BUILDS.get();
        int threads = 8;
        java.util.concurrent.CountDownLatch start = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(threads);
        List<java.util.concurrent.Future<double[]>> got = new ArrayList<>();
        try {
            for (int t = 0; t < threads; t++) {
                got.add(pool.submit(() -> {
                    SkyloreConfig.setTestOverride(512, 60, 260, 65, 230);
                    TerrainProbe.useSeed(TerrainProbe.SEED);
                    // Each thread has its own layout object for the island, as each worker's layout cache does.
                    IslandLayout mine = new IslandLayout(l.cellX, l.cellZ, l.centerX, l.centerZ, l.altitude, l.baseRadius,
                            l.archetype, l.mega, l.cellHash);
                    start.await();
                    return ShatteredIsland.pieces(mine);
                }));
            }
            start.countDown();
            double[] first = got.get(0).get();
            for (java.util.concurrent.Future<double[]> f : got) {
                assertTrue(f.get() == first, "a thread got another build");
            }
        } finally {
            pool.shutdownNow();
        }
        assertEquals(1, ShatteredIsland.BUILDS.get() - before, "builds");
    }

    /** An island too small or lobed for the seeds' discs still gets MIN_PIECES pieces, from the ring. */
    @Test
    void smallIslandStillBreaksIntoFive() {
        for (int r : new int[] {20, 30, 45}) {
            for (int archetype : new int[] {0, 2}) {
                IslandLayout l = new IslandLayout(90001 + r, 90001 + archetype, 4_608_000 + r * 1000, 4_608_000, 150, r,
                        archetype, false, 0x5DEECE66DL * r + archetype);
                int count = ShatteredIsland.pieceCount(l);
                assertTrue(count >= 5 && count <= 12, count + " pieces at radius " + r + " archetype " + archetype);
                // Every piece's seed is its own point, so the cracks are well defined.
                Set<Integer> seen = new HashSet<>();
                long[] c = com.skylore.islands.worldgen.IslandLayout.unwarp(l.centerX, l.centerZ);
                for (int dx = -2 * r - 20; dx <= 2 * r + 20; dx++) {
                    for (int dz = -2 * r - 20; dz <= 2 * r + 20; dz++) {
                        seen.add(ShatteredIsland.pieceAt(l, (int) c[0] + dx, (int) c[1] + dz));
                    }
                }
                seen.remove(-1);
                assertEquals(count, seen.size(), "pieces seen at radius " + r);
            }
        }
        // The ring itself: from one seed up to five, all distinct and inside the outline.
        IslandLayout l = new IslandLayout(90100, 90100, 4_620_000, 4_620_000, 150, 25, 0, false, 77L);
        double[] seeds = new double[10];
        seeds[0] = l.centerX;
        seeds[1] = l.centerZ;
        assertEquals(5, ShatteredIsland.fillRing(l, seeds, 1, 99L));
        for (int i = 0; i < 5; i++) {
            double dx = seeds[2 * i] - l.centerX;
            double dz = seeds[2 * i + 1] - l.centerZ;
            assertTrue(Math.hypot(dx, dz) < Volcano.effectiveRadius(l, Math.atan2(dz, dx)), "seed " + i + " outside");
            for (int k = 0; k < i; k++) {
                assertTrue(Math.hypot(seeds[2 * i] - seeds[2 * k], seeds[2 * i + 1] - seeds[2 * k + 1]) > 1.0, "seeds " + k + "," + i);
            }
        }
    }

    @Test
    void piecesOffsetAndTilted() {
        for (IslandLayout l : shattered()) {
            int n = ShatteredIsland.pieceCount(l);
            double lo = Double.MAX_VALUE;
            double hi = -Double.MAX_VALUE;
            for (int p = 0; p < n; p++) {
                double lift = ShatteredIsland.lift(l, p);
                assertTrue(Math.abs(lift) <= 15.0, "lift " + lift + " on " + who(l));
                lo = Math.min(lo, lift);
                hi = Math.max(hi, lift);
                double[] tilt = ShatteredIsland.tilt(l, p);
                assertTrue(Math.hypot(tilt[0], tilt[1]) <= 0.08, "tilt " + tilt[0] + "," + tilt[1] + " on " + who(l));
            }
            assertTrue(hi - lo >= 6.0, "lifts span " + (hi - lo) + " on " + who(l));
            assertFalse(IslandVolume.hasThroughArch(l), "arch on " + who(l));
            assertFalse(IslandVolume.hasHangingShelf(l), "shelf on " + who(l));
        }
        // Per block, inside a piece the offset changes by the tilt at most, and the top carries it.
        for (IslandLayout l : sample()) {
            int[] checked = new int[1];
            forBody(l, 5, (x, z) -> {
                int p = ShatteredIsland.pieceAt(l, x, z);
                if (p < 0 || ShatteredIsland.pieceAt(l, x + 1, z) != p || ShatteredIsland.pieceAt(l, x, z + 1) != p) {
                    return;
                }
                double off = ShatteredIsland.offsetAt(l, x, z);
                assertTrue(Math.abs(off) <= 15.0, "offset " + off);
                assertTrue(Math.abs(ShatteredIsland.offsetAt(l, x + 1, z) - off) <= 0.08 + 1e-9, "x tilt at " + x + "," + z);
                assertTrue(Math.abs(ShatteredIsland.offsetAt(l, x, z + 1) - off) <= 0.08 + 1e-9, "z tilt at " + x + "," + z);
                double[] g = IslandSurfaceTest.geometry(l, x, z);
                if (g == null) {
                    return;
                }
                double plain = SpireIsland.plainTop(l, Math.cos(g[2] * (Math.PI / 2.0)), IslandVolume.surfaceNoise2D(x, z),
                        IslandSurface.topSurfaceNoise(x, z), x, z);
                double top = IslandSurface.top(l, x, z, g[0], g[1], g[2], g[3], g[4]);
                assertEquals(Math.min(plain + off, ShatteredIsland.CEILING - 2 - l.altitude), top, 1e-9, "top at " + x + "," + z);
                checked[0]++;
            });
            assertTrue(checked[0] > 100, "checked " + checked[0]);
        }
    }

    /**
     * Ores on the rock faces the cracks show: about one in 40, gold only 15 or more under the wall's top, redstone and
     * lapis 25 or more, diamonds only in the lowest fifth of the island's belly and at most one in 1000 of the faces
     * there, and some there.
     */
    @Test
    void wallOresCapped() {
        int[] total = new int[5];
        for (IslandLayout l : sample()) {
            // faces, ores, faces in the lowest fifth, diamonds
            int[] n = new int[4];
            List<String> bad = new ArrayList<>();
            Map<Long, int[]> extent = new HashMap<>();
            forBody(l, 1, (x, z) -> {
                if (ShatteredIsland.isCrack(l, x, z) || !alone(l, x, z)) {
                    return;
                }
                int[][] dirs = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
                ShatteredIsland.Column c = ShatteredIsland.wallColumn(l, x, z);
                for (int[] d : dirs) {
                    if (!ShatteredIsland.isCrack(l, x + d[0], z + d[1])) {
                        continue;
                    }
                    if (c == null) {
                        bad.add("no wall column beside the crack at " + x + "," + z);
                        return;
                    }
                    int[] e = extent.computeIfAbsent(((long) x << 32) ^ (z & 0xFFFFFFFFL), k -> columnExtent(x, z, c));
                    if (e == null) {
                        return;
                    }
                    // The lowest fifth of the island's belly (as deep as at its middle), under this piece.
                    double fifth = l.altitude + ShatteredIsland.offsetAt(l, x, z) - 0.8 * IslandVolume.bottomBase(l, 1.0, 0.0);
                    for (int y = e[0]; y <= e[1]; y++) {
                        if (!TerrainProbe.solid(x, y, z) || TerrainProbe.solid(x + d[0], y, z + d[1])) {
                            continue;
                        }
                        n[0]++;
                        boolean deep = y <= fifth;
                        n[2] += deep ? 1 : 0;
                        BlockState s = ShatteredIsland.blockFor(l, x, y, z);
                        if (!isOre(s)) {
                            continue;
                        }
                        n[1]++;
                        int depth = e[1] - y;
                        if (s.is(Blocks.DIAMOND_ORE)) {
                            n[3]++;
                            if (!deep) {
                                bad.add("diamond over the lowest fifth at " + x + "," + y + "," + z + " (fifth " + fifth + ")");
                            }
                        }
                        if (s.is(Blocks.GOLD_ORE) && depth < 15
                                || (s.is(Blocks.REDSTONE_ORE) || s.is(Blocks.LAPIS_ORE)) && depth < 25) {
                            bad.add(s + " at depth " + depth + " at " + x + "," + y + "," + z);
                        }
                    }
                    return;
                }
            });
            assertTrue(bad.isEmpty(), who(l) + ": " + bad.subList(0, Math.min(6, bad.size())));
            double share = n[1] / (double) n[0];
            assertTrue(share <= 1.0 / 40 + 0.005, "ore share " + share + " on " + who(l));
            for (int i = 0; i < 4; i++) {
                total[i] += n[i];
            }
        }
        assertTrue(total[1] > 200, "ores " + total[1] + " in " + total[0] + " faces");
        assertTrue(total[2] > 1000, "lowest-fifth faces " + total[2]);
        assertTrue(total[3] > 0 && total[3] <= total[2] / 1000.0, "diamonds " + total[3] + " in " + total[2] + " lowest-fifth faces");
    }

    /** {lowest, highest} solid y of the island's rock in column (x, z), or null when there is none. */
    private static int[] columnExtent(int x, int z, ShatteredIsland.Column c) {
        int top = Integer.MIN_VALUE;
        for (int y = Math.min(TerrainProbe.MAX_Y - 1, c.topY() + 2); y >= c.bottomY() - 2; y--) {
            if (TerrainProbe.solid(x, y, z)) {
                top = y;
                break;
            }
        }
        if (top == Integer.MIN_VALUE) {
            return null;
        }
        int bottom = top;
        for (int y = c.bottomY() - 2; y < top; y++) {
            if (TerrainProbe.solid(x, y, z)) {
                bottom = y;
                break;
            }
        }
        return new int[] {bottom, top};
    }

    @Test
    void paintIsPerBlock() {
        for (IslandLayout l : sample().subList(0, 3)) {
            int[] checked = new int[1];
            forBody(l, 4, (x, z) -> {
                if (ShatteredIsland.wallColumn(l, x, z) == null) {
                    return;
                }
                for (int y = l.altitude - 120; y < l.altitude + 60; y += 3) {
                    BlockState first = ShatteredIsland.blockFor(l, x, y, z);
                    boolean crack = ShatteredIsland.isCrack(l, x, z);
                    double off = ShatteredIsland.offsetAt(l, x, z);
                    // Asking other blocks and columns first changes nothing.
                    ShatteredIsland.blockFor(l, x + 1, y, z - 1);
                    ShatteredIsland.isCrack(l, x - 1, z + 2);
                    ShatteredIsland.offsetAt(l, x + 3, z);
                    assertEquals(first, ShatteredIsland.blockFor(l, x, y, z), x + "," + y + "," + z);
                    assertEquals(crack, ShatteredIsland.isCrack(l, x, z));
                    assertEquals(off, ShatteredIsland.offsetAt(l, x, z));
                    checked[0]++;
                }
            });
            assertTrue(checked[0] > 500, "checked " + checked[0]);
            // Off the walls nothing is painted.
            forBody(l, 9, (x, z) -> {
                if (ShatteredIsland.crackEdge(l, x, z) > ShatteredIsland.WALL_BAND) {
                    assertNull(ShatteredIsland.blockFor(l, x, l.altitude, z), "ore off the walls at " + x + "," + z);
                }
            });
        }
    }

    /**
     * paint on a chunk built from the real terrain (stone, grass on top) across a crack: the stone of the crack walls
     * gets the walls' ores through the whole height, and nothing else changes.
     */
    @Test
    void paintPutsOresInTheCrackWalls() {
        IslandLayout l = sample().get(SAMPLE / 2);
        int[] site = null;
        long[] c = com.skylore.islands.worldgen.IslandLayout.unwarp(l.centerX, l.centerZ);
        for (int d = 0; d < l.baseRadius && site == null; d++) {
            if (ShatteredIsland.isCrack(l, (int) c[0] + d, (int) c[1])) {
                site = new int[] {(int) c[0] + d, (int) c[1]};
            }
        }
        assertTrue(site != null, "no crack east of the middle of " + who(l));
        net.minecraft.world.level.ChunkPos pos = new net.minecraft.world.level.ChunkPos(Math.floorDiv(site[0], 16), Math.floorDiv(site[1], 16));
        net.minecraft.world.level.chunk.ProtoChunk chunk = new net.minecraft.world.level.chunk.ProtoChunk(pos,
                net.minecraft.world.level.chunk.UpgradeData.EMPTY,
                net.minecraft.world.level.LevelHeightAccessor.create(TerrainProbe.MIN_Y, TerrainProbe.HEIGHT),
                GeodeIslandTest.plainsOnly(), null);
        net.minecraft.core.BlockPos.MutableBlockPos p = new net.minecraft.core.BlockPos.MutableBlockPos();
        int minY = Math.max(TerrainProbe.MIN_Y, l.altitude - 200);
        int maxY = Math.min(TerrainProbe.MAX_Y - 2, l.altitude + 90);
        for (int dx = 0; dx < 16; dx++) {
            for (int dz = 0; dz < 16; dz++) {
                int x = pos.getMinBlockX() + dx;
                int z = pos.getMinBlockZ() + dz;
                int top = Integer.MIN_VALUE;
                for (int y = minY; y <= maxY; y++) {
                    if (TerrainProbe.solid(x, y, z)) {
                        chunk.setBlockState(p.set(x, y, z), Blocks.STONE.defaultBlockState(), false);
                        top = y;
                    }
                }
                if (top > minY) {
                    chunk.setBlockState(p.set(x, top, z), Blocks.GRASS_BLOCK.defaultBlockState(), false);
                }
            }
        }
        net.minecraft.world.level.levelgen.Heightmap.primeHeightmaps(chunk,
                java.util.EnumSet.of(net.minecraft.world.level.levelgen.Heightmap.Types.WORLD_SURFACE_WG));
        @SuppressWarnings("unchecked")
        net.minecraft.core.MappedRegistry<net.minecraft.world.level.block.Block> blocks =
                (net.minecraft.core.MappedRegistry<net.minecraft.world.level.block.Block>) net.minecraft.core.registries.BuiltInRegistries.BLOCK;
        blocks.bindTags(Map.of(
                net.minecraft.tags.BlockTags.DIRT, List.of(Blocks.GRASS_BLOCK.builtInRegistryHolder(), Blocks.DIRT.builtInRegistryHolder()),
                net.minecraft.tags.BlockTags.BASE_STONE_OVERWORLD, List.of(Blocks.STONE.builtInRegistryHolder())));
        try {
            IslandTypeSurface.paint(chunk);
        } finally {
            blocks.resetTags();
        }
        int ores = 0;
        int lowest = Integer.MAX_VALUE;
        int highest = Integer.MIN_VALUE;
        for (int dx = 0; dx < 16; dx++) {
            for (int dz = 0; dz < 16; dz++) {
                int x = pos.getMinBlockX() + dx;
                int z = pos.getMinBlockZ() + dz;
                IslandLayout at = com.skylore.islands.worldgen.IslandLayout.layoutContaining(x, z);
                boolean ours = at != null && at.cellX == l.cellX && at.cellZ == l.cellZ;
                for (int y = minY; y <= maxY; y++) {
                    BlockState had = chunk.getBlockState(p.set(x, y, z));
                    if (!TerrainProbe.solid(x, y, z)) {
                        assertTrue(had.isAir(), "air filled at " + x + "," + y + "," + z);
                        continue;
                    }
                    if (had.is(Blocks.GRASS_BLOCK)) {
                        continue;
                    }
                    BlockState want = ours ? ShatteredIsland.blockFor(l, x, y, z) : null;
                    assertEquals(want != null ? want : Blocks.STONE.defaultBlockState(), had, "at " + x + "," + y + "," + z);
                    if (want != null) {
                        ores++;
                        lowest = Math.min(lowest, y);
                        highest = Math.max(highest, y);
                    }
                }
            }
        }
        assertTrue(ores > 20, "ores " + ores);
        assertTrue(highest - lowest > 40, "ores only from " + lowest + " to " + highest);
    }

    /** With every island between Y 240 and 260, plenty of pieces would pass the world top without the cap. */
    @Test
    void underCeiling() {
        SkyloreConfig.setTestOverride(512, 240, 260, 65, 230);
        IslandLayout highest = null;
        double highestTop = Double.NEGATIVE_INFINITY;
        int[] best = null;
        for (IslandLayout l : shattered()) {
            double[] peak = {Double.NEGATIVE_INFINITY, 0, 0};
            forBody(l, 4, (x, z) -> {
                double[] g = IslandSurfaceTest.geometry(l, x, z);
                if (g != null) {
                    double top = l.altitude + IslandSurface.top(l, x, z, g[0], g[1], g[2], g[3], g[4]);
                    if (top > peak[0]) {
                        peak[0] = top;
                        peak[1] = x;
                        peak[2] = z;
                    }
                }
            });
            assertTrue(peak[0] <= 304 - 2, "designed top " + peak[0] + " on " + who(l));
            if (peak[0] > highestTop) {
                highestTop = peak[0];
                highest = l;
                best = new int[] {(int) peak[1], (int) peak[2]};
            }
        }
        assertTrue(highestTop > 290, "no shattered island near the ceiling: " + highestTop);
        for (int d = -12; d <= 12; d++) {
            for (int e = -12; e <= 12; e++) {
                assertTrue(TerrainProbe.surfaceY(best[0] + d, best[1] + e) <= 304, "block over 304 on " + who(highest));
            }
        }
    }
}
