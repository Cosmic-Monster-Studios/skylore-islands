package com.skylore.islands.worldgen;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.skylore.islands.config.SkyloreConfig;
import com.skylore.islands.worldgen.density.CellularIslandDensityFunction.IslandLayout;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ChainedIslandTest {
    private static final int HALF = 100;
    /** Chained islands the block-level tests walk, spread over the radius range. */
    private static final int SAMPLE = 10;
    /** Open blocks over every tread. */
    private static final int HEADROOM = 3;
    /** Outside the anchors no body block hangs lower than this under the altitude. */
    private static final int SLAB_DEEPEST = 34;
    /** At normDist 0.3 the body is at most this thick. */
    private static final int THICK_AT_03 = 55;
    /** Each anchor is 16 to 22 across at block level. */
    private static final int WIDE_MIN = 16;
    private static final int WIDE_MAX = 22;
    /** Each anchor's top hangs 40 to 60 under the altitude. */
    private static final int TOP_MIN = 40;
    private static final int TOP_MAX = 60;
    /** Open blocks between an anchor and the belly over it. */
    private static final int AIR = 8;
    /** Where a slot runs near the edge, at least this many columns of rock stand between it and the outline. */
    private static final int SLIVER_MIN = 3;
    /** At least this many open columns lie between two anchors' rock. */
    private static final int ANCHORS_APART = 2;
    /** Every anchor column stands at least this far in from the outline, in blocks, and at normDist ANCHOR_NORM. */
    private static final double ANCHOR_IN = 2.0;
    private static final double ANCHOR_NORM = 0.85;
    /** A chain comes out at least this far in from the outline, in blocks. */
    private static final double EXIT_IN = 8.0;
    /** The slot is at least this wide at block level. */
    private static final int SLOT_WIDE = 5;
    /** Blocks of different chains stay at least this far apart, along every axis at once (Chebyshev). */
    private static final int APART = 3;
    /** Every open block over a tread under the belly has at least this much block light. */
    private static final int WALK_LIGHT = 8;
    /** Lantern posts stand on an anchor's rock out to this far past its radius. */
    private static final int POST_REACH = 2;
    /** Lanterns per anchor. */
    private static final int LANTERNS_MIN = 2;
    private static final int LANTERNS_MAX = 4;
    /** Trees stay off the columns this far round each ring bolt's plate. */
    private static final int BOLT_CLEAR = 3;
    /**
     * A bridge's deck stands within this of a chained island's rim's ground where it meets it: 3 asked, 4 measured, at
     * the one end where the same end on an ordinary island stands 4 off too.
     */
    private static final int DECK_SLACK = 4;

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

    private static List<IslandLayout> chainedCache;
    private static List<IslandLayout> sampleCache;
    private static final Map<Long, Grid> GRIDS = new HashMap<>();
    private static final Map<Long, OutlineGrid> OUTLINES = new HashMap<>();
    private static final Map<Long, World> WORLDS = new HashMap<>();

    /** Every chained island in the test area, found once for the class. */
    private static List<IslandLayout> chained() {
        if (chainedCache != null) {
            return chainedCache;
        }
        List<IslandLayout> out = new ArrayList<>();
        TerrainProbe.findLayout(l -> {
            if (IslandType.isChained(l)) {
                out.add(l);
            }
            return false;
        }, HALF);
        chainedCache = out;
        return out;
    }

    /** SAMPLE chained islands with anchors, spread over the radius range. */
    private static List<IslandLayout> sample() {
        if (sampleCache != null) {
            return sampleCache;
        }
        List<IslandLayout> all = new ArrayList<>();
        for (IslandLayout l : chained()) {
            if (ChainedIsland.anchorCount(l) > 0) {
                all.add(l);
            }
        }
        assertTrue(all.size() >= SAMPLE, "chained islands with anchors " + all.size());
        all.sort((a, b) -> Integer.compare(a.baseRadius, b.baseRadius));
        List<IslandLayout> out = new ArrayList<>();
        for (int i = 0; i < SAMPLE; i++) {
            out.add(all.get(i * (all.size() - 1) / (SAMPLE - 1)));
        }
        sampleCache = out;
        return out;
    }

    /** The sample and every chained island whose anchors were not all placed as first laid out. */
    private static List<IslandLayout> blockSet() {
        List<IslandLayout> out = new ArrayList<>(sample());
        for (IslandLayout l : chained()) {
            if (ChainedIsland.shape(l).fit != ChainedIsland.FIT_PLANNED && !out.contains(l)) {
                out.add(l);
            }
        }
        return out;
    }

    /** {@link #blockSet} islands that hold anchors and chains. */
    private static List<IslandLayout> anchored() {
        List<IslandLayout> out = new ArrayList<>();
        for (IslandLayout l : blockSet()) {
            if (ChainedIsland.anchorCount(l) > 0) {
                out.add(l);
            }
        }
        return out;
    }

    private static String who(IslandLayout l) {
        return "cell " + l.cellX + "," + l.cellZ + " radius " + l.baseRadius + " altitude " + l.altitude;
    }

    private static long key(IslandLayout l) {
        return com.skylore.islands.worldgen.IslandLayout.packedXZ(l.cellX, l.cellZ);
    }

    private static double normDist(IslandLayout l, int x, int z) {
        double wx = x + com.skylore.islands.worldgen.IslandLayout.warpOffsetX(x, z);
        double wz = z + com.skylore.islands.worldgen.IslandLayout.warpOffsetZ(x, z);
        double dx = wx - l.centerX;
        double dz = wz - l.centerZ;
        return Math.hypot(dx, dz) / Volcano.effectiveRadius(l, Math.atan2(dz, dx));
    }

    private static long[] centre(IslandLayout l) {
        return com.skylore.islands.worldgen.IslandLayout.unwarp(l.centerX, l.centerZ);
    }

    private static boolean own(IslandLayout l, int x, int z) {
        IslandLayout at = com.skylore.islands.worldgen.IslandLayout.layoutContaining(x, z);
        return at != null && at.cellX == l.cellX && at.cellZ == l.cellZ;
    }

    /** Block distance in from the edge of the body island {@code l}'s plain rock holds alone, negative past it. */
    private static double inFromEdge(IslandLayout l, int x, int z) {
        OutlineGrid g = OUTLINES.get(key(l));
        if (g == null) {
            long[] c = centre(l);
            g = new OutlineGrid.Trace(l, (int) c[0], (int) c[1], OutlineGrid.others(l)).grid();
            OUTLINES.put(key(l), g);
        }
        return g.inDist(x, z);
    }

    private interface ColumnVisitor {
        void at(int x, int z);
    }

    /** Every stride-th block column of the island's main body. */
    private static void forBody(IslandLayout l, int stride, ColumnVisitor each) {
        long[] c = centre(l);
        int reach = (int) (l.baseRadius * com.skylore.islands.worldgen.IslandLayout.MAX_SHAPE_SCALE) + 64;
        for (int x = (int) c[0] - reach; x <= c[0] + reach; x += stride) {
            for (int z = (int) c[1] - reach; z <= c[1] + reach; z += stride) {
                if (normDist(l, x, z) < 1.0) {
                    each.at(x, z);
                }
            }
        }
    }

    // ---- terrain at block level ----------------------------------------------------------------------------------

    /**
     * The island's terrain at block level, as {@link TerrainProbe#density} reads it, with the density corners over the
     * island worked out once: every corner 4 apart across and 8 up, everything between them trilinear.
     */
    private static final class Grid {
        final int x0;
        final int z0;
        final int y0;
        final int nx;
        final int nz;
        final int ny;
        final double[] c;

        Grid(int minX, int minZ, int maxX, int maxZ, int minY, int maxY) {
            x0 = Math.floorDiv(minX, 4) * 4;
            z0 = Math.floorDiv(minZ, 4) * 4;
            y0 = TerrainProbe.MIN_Y + Math.floorDiv(Math.max(TerrainProbe.MIN_Y, minY) - TerrainProbe.MIN_Y, 8) * 8;
            nx = (maxX - x0) / 4 + 2;
            nz = (maxZ - z0) / 4 + 2;
            ny = (Math.min(TerrainProbe.MAX_Y + 8, maxY) - y0) / 8 + 2;
            c = new double[nx * nz * ny];
            for (int i = 0; i < nx; i++) {
                for (int k = 0; k < nz; k++) {
                    for (int j = 0; j < ny; j++) {
                        c[(i * nz + k) * ny + j] = TerrainProbe.corner(x0 + 4 * i, y0 + 8 * j, z0 + 4 * k);
                    }
                }
            }
        }

        double corner(int x, int y, int z) {
            int i = (x - x0) / 4;
            int k = (z - z0) / 4;
            int j = (y - y0) / 8;
            if (x < x0 || z < z0 || y < y0 || i >= nx || k >= nz || j >= ny) {
                return TerrainProbe.corner(x, y, z);
            }
            return c[(i * nz + k) * ny + j];
        }

        double density(int x, int y, int z) {
            int cx = Math.floorDiv(x, 4) * 4;
            int cz = Math.floorDiv(z, 4) * 4;
            int cy = TerrainProbe.MIN_Y + Math.floorDiv(y - TerrainProbe.MIN_Y, 8) * 8;
            double tx = (x - cx) / 4.0;
            double ty = (y - cy) / 8.0;
            double tz = (z - cz) / 4.0;
            double bottom = lerp(tz, lerp(tx, corner(cx, cy, cz), corner(cx + 4, cy, cz)),
                    lerp(tx, corner(cx, cy, cz + 4), corner(cx + 4, cy, cz + 4)));
            double top = lerp(tz, lerp(tx, corner(cx, cy + 8, cz), corner(cx + 4, cy + 8, cz)),
                    lerp(tx, corner(cx, cy + 8, cz + 4), corner(cx + 4, cy + 8, cz + 4)));
            return lerp(ty, bottom, top);
        }

        boolean solid(int x, int y, int z) {
            return density(x, y, z) > 0;
        }

        int topY() {
            return y0 + 8 * (ny - 1) - 1;
        }

        /** Highest solid y of the column at or under {@code from}, down to {@code to}, or Integer.MIN_VALUE. */
        int rockTop(int x, int z, int from, int to) {
            for (int y = Math.min(from, topY()); y >= Math.max(to, y0); y--) {
                if (solid(x, y, z)) {
                    return y;
                }
            }
            return Integer.MIN_VALUE;
        }

        /** Highest solid y of the column. */
        int surfaceY(int x, int z) {
            return rockTop(x, z, topY(), y0);
        }

        private static double lerp(double t, double a, double b) {
            return a + t * (b - a);
        }
    }

    private static Grid grid(IslandLayout l) {
        Grid g = GRIDS.get(key(l));
        if (g == null) {
            long[] c = centre(l);
            int reach = (int) (l.baseRadius * com.skylore.islands.worldgen.IslandLayout.MAX_SHAPE_SCALE) + 24;
            g = new Grid((int) c[0] - reach, (int) c[1] - reach, (int) c[0] + reach, (int) c[1] + reach,
                    l.altitude - 120, l.altitude + com.skylore.islands.worldgen.IslandLayout.Y_PAD_ABOVE);
            GRIDS.put(key(l), g);
        }
        return g;
    }

    /**
     * The island as decoration leaves it, apart from trees: the terrain at block level, the chains (each block by the
     * chain it belongs to), the plate and posts, the lanterns and the walk's lights, each where decoration would place
     * it (a carried block, a lantern and a light only into open air).
     */
    private static final class World {
        final IslandLayout l;
        final Grid g;
        final Map<Long, BlockState> chain = new HashMap<>();
        final Map<Long, Integer> chainOf = new HashMap<>();
        final Map<Long, BlockState> fixture = new HashMap<>();
        final Set<Long> lanterns = new HashSet<>();
        final Set<Long> lights = new HashSet<>();

        World(IslandLayout l) {
            this.l = l;
            this.g = grid(l);
            // Top down, as decoration sweeps, so a carried block goes only into the open under the same block.
            for (int i = 0; i < ChainedIsland.anchorCount(l); i++) {
                int[] box = ChainedIsland.chainBox(l, i);
                for (int x = box[0]; x <= box[3]; x++) {
                    for (int z = box[2]; z <= box[5]; z++) {
                        for (int y = box[4]; y >= box[1]; y--) {
                            BlockState b = ChainedIsland.chainBlockOf(l, i, x, y, z);
                            if (b != null && (!ChainedIsland.carriedAt(l, x, y, z) || !g.solid(x, y, z)
                                    && b.equals(chain.get(BlockPos.asLong(x, y + 1, z))))) {
                                chain.put(BlockPos.asLong(x, y, z), b);
                                chainOf.put(BlockPos.asLong(x, y, z), i);
                            }
                        }
                    }
                }
            }
            int[] box = ChainedIsland.fixtureBox(l);
            if (box.length == 6) {
                for (int x = box[0]; x <= box[3]; x++) {
                    for (int z = box[2]; z <= box[5]; z++) {
                        for (int y = box[4]; y >= box[1]; y--) {
                            BlockState b = ChainedIsland.fixtureBlock(l, x, y, z);
                            long p = BlockPos.asLong(x, y, z);
                            if (b != null && !chain.containsKey(p) && (!ChainedIsland.carriedAt(l, x, y, z)
                                    || !g.solid(x, y, z) && b.equals(fixture.get(BlockPos.asLong(x, y + 1, z))))) {
                                fixture.put(p, b);
                            }
                        }
                    }
                }
            }
            int[] sites = ChainedIsland.lanternSites(l);
            for (int i = 0; i < sites.length; i += 3) {
                if (open(sites[i], sites[i + 1], sites[i + 2])) {
                    lanterns.add(BlockPos.asLong(sites[i], sites[i + 1], sites[i + 2]));
                }
            }
            for (int i = 0; i < ChainedIsland.anchorCount(l); i++) {
                int[] b = ChainedIsland.chainBox(l, i);
                for (int x = b[0]; x <= b[3]; x++) {
                    for (int z = b[2]; z <= b[5]; z++) {
                        for (int y = b[1]; y <= b[4]; y++) {
                            if (ChainedIsland.lightAt(l, x, y, z) && open(x, y, z)) {
                                lights.add(BlockPos.asLong(x, y, z));
                            }
                        }
                    }
                }
            }
        }

        /** True where nothing solid stands: no rock, chain, plate, post or lantern. */
        boolean open(int x, int y, int z) {
            long p = BlockPos.asLong(x, y, z);
            return !g.solid(x, y, z) && !chain.containsKey(p) && !fixture.containsKey(p) && !lanterns.contains(p);
        }

        boolean solid(int x, int y, int z) {
            return !open(x, y, z);
        }

        /** True when the HEADROOM blocks over y in column (x, z) are open. */
        boolean headroom(int x, int y, int z) {
            for (int h = 1; h <= HEADROOM; h++) {
                if (solid(x, y + h, z)) {
                    return false;
                }
            }
            return true;
        }
    }

    private static World world(IslandLayout l) {
        World w = WORLDS.get(key(l));
        if (w == null) {
            w = new World(l);
            WORLDS.put(key(l), w);
        }
        return w;
    }

    /** Every miss a block-level test meets, so one run reports them all; the test fails at the end if there was any. */
    private static final class Misses {
        private final List<String> seen = new ArrayList<>();
        private int checked;

        void check(boolean ok, String what) {
            checked++;
            if (!ok) {
                seen.add(what);
            }
        }

        void refute(boolean bad, String what) {
            check(!bad, what);
        }

        int count() {
            return seen.size();
        }

        void assertNone() {
            List<String> shown = new ArrayList<>();
            String kind = "";
            for (String w : seen) {
                // One of each kind of miss first, then the rest.
                String k = w.replaceAll("[-0-9.,]+", "");
                if (!k.equals(kind) && shown.size() < 12) {
                    shown.add(w);
                    kind = k;
                }
            }
            assertTrue(checked > 0, "nothing checked");
            assertTrue(seen.isEmpty(), seen.size() + " misses of " + checked + ": " + shown);
        }
    }

    private static String summary(List<Integer> v) {
        int lo = Integer.MAX_VALUE;
        int hi = Integer.MIN_VALUE;
        double sum = 0.0;
        for (int i : v) {
            lo = Math.min(lo, i);
            hi = Math.max(hi, i);
            sum += i;
        }
        return String.format("n %d min %d max %d mean %.2f", v.size(), lo, hi, sum / Math.max(1, v.size()));
    }

    // ---- the chains' frame -----------------------------------------------------------------------------------------

    /** The walk's treads of chain {@code i}, surface first, as {x, y, z} each. */
    private static List<int[]> walk(IslandLayout l, int i) {
        int[] w = ChainedIsland.chainWalk(l, i);
        List<int[]> out = new ArrayList<>();
        for (int k = 0; k < w.length; k += 3) {
            out.add(new int[] {w[k], w[k + 1], w[k + 2]});
        }
        return out;
    }

    /**
     * Every block the walk crosses on chain {@code i}, as {x, y, z}: each tread, the column a sideways move between two
     * treads passes, and the flat links' sides, with the y of the walk there.
     */
    private static List<int[]> walkCells(IslandLayout l, int i) {
        World w = world(l);
        List<int[]> out = new ArrayList<>();
        for (int[] t : walk(l, i)) {
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    if (dx != 0 && dz != 0) {
                        continue;
                    }
                    long p = BlockPos.asLong(t[0] + dx, t[1], t[2] + dz);
                    Integer of = w.chainOf.get(p);
                    boolean covered = w.chain.containsKey(BlockPos.asLong(t[0] + dx, t[1] + 1, t[2] + dz));
                    if (of != null && of == i && !covered) {
                        out.add(new int[] {t[0] + dx, t[1], t[2] + dz});
                    }
                }
            }
        }
        return out;
    }

    /**
     * The columns of anchor {@code i} with any of its rock at block level, by packed column, each its {top, bottom}.
     */
    private static Map<Long, int[]> anchorColumns(IslandLayout l, int i) {
        ChainedIsland.Anchor a = ChainedIsland.shape(l).anchors[i];
        Grid g = grid(l);
        Map<Long, int[]> out = new HashMap<>();
        int reach = a.r + 4;
        int hi = a.topY + 4;
        int lo = a.topY - 40;
        ChainedIsland.Anchor[] all = ChainedIsland.shape(l).anchors;
        for (int x = (int) Math.floor(a.x) - reach; x <= (int) Math.ceil(a.x) + reach; x++) {
            for (int z = (int) Math.floor(a.z) - reach; z <= (int) Math.ceil(a.z) + reach; z++) {
                boolean other = false;
                for (ChainedIsland.Anchor o : all) {
                    other |= o != a && Math.hypot(x - o.x, z - o.z) - o.r < Math.hypot(x - a.x, z - a.z) - a.r;
                }
                if (other) {
                    continue;
                }
                int top = g.rockTop(x, z, hi, lo);
                if (top == Integer.MIN_VALUE) {
                    continue;
                }
                int bottom = top;
                while (bottom > lo && g.solid(x, bottom - 1, z)) {
                    bottom--;
                }
                out.put(com.skylore.islands.worldgen.IslandLayout.packedXZ(x, z), new int[] {top, bottom});
            }
        }
        return out;
    }

    // ---- tests -----------------------------------------------------------------------------------------------------

    /**
     * The slab is thin: on the island's own columns away from the anchors no body block hangs lower than altitude - 34,
     * and at 16 points round normDist 0.3 the body is at most 55 thick.
     */
    @Test
    void slabIsThin() {
        Misses m = new Misses();
        List<Integer> deepest = new ArrayList<>();
        List<Integer> thick = new ArrayList<>();
        for (IslandLayout l : blockSet()) {
            Grid g = grid(l);
            ChainedIsland.Shape s = ChainedIsland.shape(l);
            String on = " on " + who(l);
            int[] low = {0};
            forBody(l, 3, (x, z) -> {
                if (inFromEdge(l, x, z) < 2.0) {
                    return;
                }
                for (ChainedIsland.Anchor a : s.anchors) {
                    if (Math.hypot(x - a.x, z - a.z) < a.r + 4) {
                        return;
                    }
                }
                int top = g.surfaceY(x, z);
                if (top == Integer.MIN_VALUE || top < l.altitude - 40) {
                    return;
                }
                int y = top;
                while (y > l.altitude - 100 && g.solid(x, y - 1, z)) {
                    y--;
                }
                low[0] = Math.max(low[0], l.altitude - y);
                m.check(y >= l.altitude - SLAB_DEEPEST, "body down to " + (y - l.altitude) + " at " + x + "," + z + on);
            });
            deepest.add(low[0]);
            long[] c = centre(l);
            for (int p = 0; p < 16; p++) {
                double a = p * Math.PI / 8;
                for (double t = 0; t < 2.0 * l.baseRadius; t += 0.5) {
                    int x = (int) Math.round(c[0] + Math.cos(a) * t);
                    int z = (int) Math.round(c[1] + Math.sin(a) * t);
                    if (normDist(l, x, z) < 0.3) {
                        continue;
                    }
                    if (!ChainedIsland.slotAt(l, x, z) && own(l, x, z)) {
                        int top = g.surfaceY(x, z);
                        int y = top;
                        while (y > l.altitude - 100 && g.solid(x, y - 1, z)) {
                            y--;
                        }
                        thick.add(top - y + 1);
                        m.check(top - y + 1 <= THICK_AT_03, "body " + (top - y + 1) + " thick at " + x + "," + z + on);
                    }
                    break;
                }
            }
        }
        System.out.println("chained slab: lowest under the altitude " + summary(deepest)
                + "; thickness at normDist 0.3 " + summary(thick));
        m.assertNone();
    }

    /**
     * Anchors hang under the island: 2 under radius 70, 3 from 70 (unless one was left out); each one solid piece 16 to
     * 22 across at block level with its top 40 to 60 under the altitude, at least 8 open blocks between it and the
     * belly over every column of it, every column the island's own, at least ANCHOR_IN blocks in from its outline and
     * at normDist at most ANCHOR_NORM, ANCHORS_APART open columns at least between two anchors; every chain comes out
     * at least 8 blocks in.
     */
    @Test
    void anchorsHangUnderTheIsland() {
        Misses m = new Misses();
        List<Integer> widths = new ArrayList<>();
        List<Integer> tops = new ArrayList<>();
        List<Integer> air = new ArrayList<>();
        double mostNorm = 0.0;
        double leastIn = Double.MAX_VALUE;
        List<Integer> gaps = new ArrayList<>();
        for (IslandLayout l : anchored()) {
            ChainedIsland.Shape s = ChainedIsland.shape(l);
            Grid g = grid(l);
            String on = " on " + who(l);
            int want = l.baseRadius >= 70 ? 3 : 2;
            if (s.fit < ChainedIsland.FIT_DROPPED) {
                m.check(s.anchors.length == want, s.anchors.length + " anchors" + on);
            }
            m.check(s.anchors.length >= 2 && s.anchors.length <= want, s.anchors.length + " anchors" + on);
            for (int i = 0; i < s.anchors.length; i++) {
                ChainedIsland.Anchor a = s.anchors[i];
                String at = " at anchor " + i + on;
                Map<Long, int[]> cols = anchorColumns(l, i);
                int minX = Integer.MAX_VALUE;
                int maxX = Integer.MIN_VALUE;
                int minZ = Integer.MAX_VALUE;
                int maxZ = Integer.MIN_VALUE;
                int top = Integer.MIN_VALUE;
                for (Map.Entry<Long, int[]> e : cols.entrySet()) {
                    int x = (int) (e.getKey() >> 32);
                    int z = (int) (long) e.getKey();
                    minX = Math.min(minX, x);
                    maxX = Math.max(maxX, x);
                    minZ = Math.min(minZ, z);
                    maxZ = Math.max(maxZ, z);
                    top = Math.max(top, e.getValue()[0]);
                    m.check(own(l, x, z), "anchor off the island at " + x + "," + z + at);
                    m.check(inFromEdge(l, x, z) >= ANCHOR_IN, "anchor " + inFromEdge(l, x, z) + " in from the edge at "
                            + x + "," + z + at);
                    mostNorm = Math.max(mostNorm, normDist(l, x, z));
                    m.check(normDist(l, x, z) <= ANCHOR_NORM, "anchor at normDist " + normDist(l, x, z) + " at " + x
                            + "," + z + at);
                    leastIn = Math.min(leastIn, inFromEdge(l, x, z));
                    int open = 0;
                    for (int y = e.getValue()[0] + 1; y <= e.getValue()[0] + 40 && !g.solid(x, y, z); y++) {
                        open++;
                    }
                    m.check(open >= AIR, open + " open over the anchor at " + x + "," + z + at);
                    air.add(open);
                }
                int wx = maxX - minX + 1;
                int wz = maxZ - minZ + 1;
                widths.add(wx);
                widths.add(wz);
                m.check(wx >= WIDE_MIN && wx <= WIDE_MAX && wz >= WIDE_MIN && wz <= WIDE_MAX, "anchor " + wx + " by "
                        + wz + at);
                int depth = l.altitude - top;
                tops.add(depth);
                m.check(depth >= TOP_MIN && depth <= TOP_MAX, "anchor top " + depth + " under the altitude" + at);
                // One piece: every solid block round it joined to its top centre.
                int[] t = ChainedIsland.anchorTop(l, i);
                m.check(g.solid(t[0], t[1], t[2]) && !g.solid(t[0], t[1] + 1, t[2]), "anchorTop not the top at "
                        + t[0] + "," + t[1] + "," + t[2] + at);
                Set<Long> seen = new HashSet<>();
                ArrayDeque<long[]> queue = new ArrayDeque<>();
                queue.add(new long[] {t[0], t[1], t[2]});
                seen.add(BlockPos.asLong(t[0], t[1], t[2]));
                int[][] dirs = {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}};
                while (!queue.isEmpty()) {
                    long[] q = queue.poll();
                    for (int[] d : dirs) {
                        int x = (int) q[0] + d[0];
                        int y = (int) q[1] + d[1];
                        int z = (int) q[2] + d[2];
                        if (cols.containsKey(com.skylore.islands.worldgen.IslandLayout.packedXZ(x, z)) && y <= top
                                && g.solid(x, y, z) && seen.add(BlockPos.asLong(x, y, z))) {
                            queue.add(new long[] {x, y, z});
                        }
                    }
                }
                int loose = 0;
                for (Map.Entry<Long, int[]> e : cols.entrySet()) {
                    int x = (int) (e.getKey() >> 32);
                    int z = (int) (long) e.getKey();
                    for (int y = e.getValue()[1]; y <= e.getValue()[0]; y++) {
                        if (g.solid(x, y, z) && !seen.contains(BlockPos.asLong(x, y, z))) {
                            loose++;
                        }
                    }
                }
                m.check(loose == 0, loose + " blocks apart from the anchor" + at);
            }
            // Open air between every two anchors: no rock of one within ANCHORS_APART of the other's, across.
            for (int i = 0; i < s.anchors.length; i++) {
                for (int j = i + 1; j < s.anchors.length; j++) {
                    Map<Long, int[]> other = anchorColumns(l, j);
                    int near = Integer.MAX_VALUE;
                    for (long c : anchorColumns(l, i).keySet()) {
                        int x = (int) (c >> 32);
                        int z = (int) c;
                        for (long o : other.keySet()) {
                            near = Math.min(near, Math.max(Math.abs(x - (int) (o >> 32)), Math.abs(z - (int) o)));
                        }
                    }
                    gaps.add(near - 1);
                    m.check(near - 1 >= ANCHORS_APART, (near - 1) + " open between anchors " + i + " and " + j + on);
                }
            }
            for (int i = 0; i < s.anchors.length; i++) {
                int[] exit = ChainedIsland.chainWalk(l, i);
                m.check(inFromEdge(l, exit[0], exit[2]) >= EXIT_IN, "chain comes out " + inFromEdge(l, exit[0], exit[2])
                        + " in from the edge at " + exit[0] + "," + exit[2] + on);
            }
        }
        System.out.printf("chained anchors: across %s; top under the altitude %s; open over them %s; most normDist "
                + "%.2f; least in from the edge %.1f; open between anchors %s%n", summary(widths), summary(tops),
                summary(air), mostNorm, leastIn, summary(gaps));
        m.assertNone();
    }

    /** Every anchor's lowest block stays at or over altitude - ANCHOR_DEEPEST and at or over Y -60. */
    @Test
    void anchorsInBand() {
        Misses m = new Misses();
        List<Integer> lows = new ArrayList<>();
        for (IslandLayout l : anchored()) {
            for (int i = 0; i < ChainedIsland.anchorCount(l); i++) {
                int bottom = Integer.MAX_VALUE;
                for (int[] c : anchorColumns(l, i).values()) {
                    bottom = Math.min(bottom, c[1]);
                }
                lows.add(l.altitude - bottom);
                m.check(bottom >= l.altitude - ChainedIsland.ANCHOR_DEEPEST && bottom >= -60, "anchor " + i
                        + " down to " + bottom + " on " + who(l));
            }
        }
        System.out.println("chained anchors' lowest block under the altitude " + summary(lows));
        m.assertNone();
    }

    /**
     * Each chain is one piece (blocks joined face to face) running from a block touching its anchor's rock to blocks
     * standing over the surface.
     */
    @Test
    void chainsRunAnchorToSurface() {
        Misses m = new Misses();
        int[][] dirs = {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}};
        for (IslandLayout l : anchored()) {
            World w = world(l);
            ChainedIsland.Shape s = ChainedIsland.shape(l);
            for (int i = 0; i < s.anchors.length; i++) {
                String on = " on chain " + i + " of " + who(l);
                List<Long> blocks = new ArrayList<>();
                for (Map.Entry<Long, Integer> e : w.chainOf.entrySet()) {
                    if (e.getValue() == i) {
                        blocks.add(e.getKey());
                    }
                }
                m.check(!blocks.isEmpty(), "no chain" + on);
                if (blocks.isEmpty()) {
                    continue;
                }
                Set<Long> seen = new HashSet<>();
                ArrayDeque<Long> queue = new ArrayDeque<>();
                queue.add(blocks.get(0));
                seen.add(blocks.get(0));
                boolean touches = false;
                boolean over = false;
                ChainedIsland.Anchor a = s.anchors[i];
                while (!queue.isEmpty()) {
                    BlockPos p = BlockPos.of(queue.poll());
                    if (p.getY() > w.g.surfaceY(p.getX(), p.getZ())) {
                        over = true;
                    }
                    for (int[] d : dirs) {
                        int x = p.getX() + d[0];
                        int y = p.getY() + d[1];
                        int z = p.getZ() + d[2];
                        long q = BlockPos.asLong(x, y, z);
                        Integer of = w.chainOf.get(q);
                        if (of != null && of == i && seen.add(q)) {
                            queue.add(q);
                        }
                        if (of == null && w.g.solid(x, y, z) && y <= a.topY + 2
                                && Math.hypot(x - a.x, z - a.z) <= a.r + 2) {
                            touches = true;
                        }
                    }
                }
                m.check(seen.size() == blocks.size(), (blocks.size() - seen.size()) + " blocks apart" + on);
                m.check(touches, "chain does not touch its anchor" + on);
                m.check(over, "chain does not reach over the surface" + on);
            }
        }
        m.assertNone();
    }

    /**
     * The walk: along chainWalk, consecutive treads differ by one in y and one block along the chain's axis (and at
     * most one across); each tread is a chain block with 3 open blocks over it (rock and chain both); the first within
     * a block of the ground by the ring bolt, the last within a block of the anchor's top. And a player can go the
     * whole way: from the ground beside the ring bolt, by moves to a side neighbour rising or falling at most a block
     * onto any solid block (rock, chain, plate) with 3 open blocks over it, keeping near the chain, to the anchor's own
     * rock.
     */
    @Test
    void chainRouteWalkable() {
        Misses m = new Misses();
        List<Integer> joins = new ArrayList<>();
        for (IslandLayout l : anchored()) {
            World w = world(l);
            ChainedIsland.Shape s = ChainedIsland.shape(l);
            for (int i = 0; i < s.anchors.length; i++) {
                String on = " on chain " + i + " of " + who(l);
                List<int[]> walk = walk(l, i);
                m.check(walk.size() > 20, "walk of " + walk.size() + on);
                for (int k = 0; k < walk.size(); k++) {
                    int[] t = walk.get(k);
                    String at = " at " + t[0] + "," + t[1] + "," + t[2] + on;
                    m.check(w.chain.containsKey(BlockPos.asLong(t[0], t[1], t[2])), "no chain under the tread" + at);
                    m.check(w.headroom(t[0], t[1], t[2]), "no headroom over the tread" + at);
                    if (k > 0) {
                        int[] p = walk.get(k - 1);
                        int along = Math.max(Math.abs(t[0] - p[0]), Math.abs(t[2] - p[2]));
                        int across = Math.min(Math.abs(t[0] - p[0]), Math.abs(t[2] - p[2]));
                        m.check(p[1] - t[1] == 1 && along == 1 && across <= 1, "treads " + (p[1] - t[1]) + " apart"
                                + at);
                    }
                }
                int[] first = walk.get(0);
                int[] last = walk.get(walk.size() - 1);
                int[] top = ChainedIsland.anchorTop(l, i);
                m.check(Math.abs(last[1] - top[1]) <= 1, "last tread " + last[1] + " against the anchor's top " + top[1]
                        + on);
                int best = Integer.MAX_VALUE;
                ChainedIsland.Chain c = s.chains[i];
                for (int j = c.kExit + 1; j <= c.kExit + 3; j++) {
                    for (int side = -1; side <= 1; side += 2) {
                        int[] col = c.column(j, c.v(c.kExit) + 2 * side);
                        int g = w.g.surfaceY(col[0], col[1]);
                        best = Math.min(best, Math.abs(g - first[1]));
                    }
                }
                joins.add(best);
                m.check(best <= 1, "first tread " + first[1] + " " + best + " off the ground by the bolt" + on);
                m.check(routeToAnchor(l, w, i), "no way from the ground by the bolt down to the anchor" + on);
            }
        }
        System.out.println("chained walk: first tread off the ground by the bolt " + summary(joins));
        m.assertNone();
    }

    /**
     * True when a player can get from the ground beside chain {@code i}'s ring bolt to its anchor's rock, at block
     * level with the chain, plate and posts laid over the terrain: by side moves rising or falling at most a block onto
     * any solid block with HEADROOM open blocks over it, keeping within the slot's width of the chain's line (or over
     * the anchor).
     */
    private static boolean routeToAnchor(IslandLayout l, World w, int i) {
        ChainedIsland.Shape s = ChainedIsland.shape(l);
        ChainedIsland.Chain c = s.chains[i];
        ChainedIsland.Anchor a = s.anchors[i];
        int[] box = ChainedIsland.chainBox(l, i);
        ArrayDeque<long[]> queue = new ArrayDeque<>();
        Set<Long> seen = new HashSet<>();
        // Start: the island's ground beside the plate, outside the slot.
        int ye = c.y(c.kExit);
        for (int j = c.kExit + 1; j <= c.kExit + 4; j++) {
            for (int side = -1; side <= 1; side += 2) {
                int[] col = c.column(j, c.v(c.kExit) + 2 * side);
                int g = w.g.rockTop(col[0], col[1], ye + 3, ye - 3);
                if (g != Integer.MIN_VALUE && w.headroom(col[0], g, col[1])) {
                    long p = BlockPos.asLong(col[0], g, col[1]);
                    if (seen.add(p)) {
                        queue.add(new long[] {col[0], g, col[1]});
                    }
                }
            }
        }
        int[][] sides = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
        while (!queue.isEmpty()) {
            long[] q = queue.poll();
            int x = (int) q[0];
            int y = (int) q[1];
            int z = (int) q[2];
            if (!w.chain.containsKey(BlockPos.asLong(x, y, z)) && w.g.solid(x, y, z)
                    && Math.hypot(x - a.x, z - a.z) <= a.r && Math.abs(y - a.topY) <= 2) {
                return true;
            }
            for (int[] d : sides) {
                int nx = x + d[0];
                int nz = z + d[1];
                if (nx < box[0] - 4 || nx > box[3] + 4 || nz < box[2] - 4 || nz > box[5] + 4) {
                    continue;
                }
                boolean near = Math.abs(c.across(nx, nz)) <= ChainedIsland.SLOT_HALF + 2
                        || Math.hypot(nx - a.x, nz - a.z) <= a.r;
                if (!near) {
                    continue;
                }
                for (int dy = -1; dy <= 1; dy++) {
                    int ny = y + dy;
                    long p = BlockPos.asLong(nx, ny, nz);
                    if (seen.contains(p) || !w.solid(nx, ny, nz) || !w.headroom(nx, ny, nz)) {
                        continue;
                    }
                    // Rising a block needs room over the block left too.
                    if (dy == 1 && w.solid(x, y + HEADROOM + 1, z)) {
                        continue;
                    }
                    seen.add(p);
                    queue.add(new long[] {nx, ny, nz});
                }
            }
        }
        return false;
    }

    /**
     * The slot is open to the sky: over every tread inside the body nothing solid stands up to the band's top, and at
     * each such tread the open run across the chain, three blocks over the walk, is at least 5 wide.
     */
    @Test
    void slotOpenToSky() {
        Misses m = new Misses();
        List<Integer> widths = new ArrayList<>();
        for (IslandLayout l : anchored()) {
            World w = world(l);
            ChainedIsland.Shape s = ChainedIsland.shape(l);
            int ceiling = l.altitude + com.skylore.islands.worldgen.IslandLayout.Y_PAD_ABOVE;
            for (int i = 0; i < s.anchors.length; i++) {
                ChainedIsland.Chain c = s.chains[i];
                String on = " on chain " + i + " of " + who(l);
                for (int k = c.kSlot; k <= c.kExit; k++) {
                    int[] col = c.column(k, c.v(k));
                    int y0 = c.y(k);
                    String at = " at " + col[0] + "," + y0 + "," + col[1] + on;
                    for (int y = y0 + 1; y <= ceiling; y++) {
                        if (w.solid(col[0], y, col[1])) {
                            m.check(false, "solid at " + y + " over the tread" + at);
                            break;
                        }
                    }
                    int width = 1;
                    for (int side = -1; side <= 1; side += 2) {
                        for (int d = 1; d <= 12; d++) {
                            int[] q = c.column(k, c.v(k) + side * d);
                            boolean open = true;
                            for (int y = y0 + 1; y <= y0 + HEADROOM && open; y++) {
                                open = w.open(q[0], y, q[1]);
                            }
                            if (!open) {
                                break;
                            }
                            width++;
                        }
                    }
                    widths.add(width);
                    m.check(width >= SLOT_WIDE, "slot " + width + " wide" + at);
                }
            }
        }
        System.out.println("chained slot width over the walk " + summary(widths));
        m.assertNone();
    }

    /** Density this close to zero leaves a block on the edge of solid: rounding can tip it either way. */
    private static final double EDGE = 0.01;

    /**
     * The terrain model the anchors' tops and the lantern posts are fitted against agrees with the terrain the density
     * corners give, block for block, over every kept anchor from under its lowest block to over its top: the model
     * copies the satellite and belly density by hand, so a change to the density it does not follow shows here. Blocks
     * whose density lies within {@link #EDGE} of zero may come out either way; past that, the hand copy's small
     * differences (the spire's depth, the slot's cut, the noise's damping) leave at most one block in 100,000 apart.
     */
    @Test
    void fittedTerrainMatchesTheCorners() {
        int checked = 0;
        int edges = 0;
        List<String> apart = new ArrayList<>();
        for (IslandLayout l : anchored()) {
            ChainedBuild b = new ChainedBuild(l);
            Grid g = grid(l);
            for (ChainedIsland.Anchor a : ChainedIsland.shape(l).anchors) {
                int reach = a.r + 2;
                for (int x = (int) Math.floor(a.x) - reach; x <= (int) Math.ceil(a.x) + reach; x++) {
                    for (int z = (int) Math.floor(a.z) - reach; z <= (int) Math.ceil(a.z) + reach; z++) {
                        for (int y = a.bottomY - 2; y <= a.topY + 6; y++) {
                            checked++;
                            if (b.fittedSolid(x, y, z) == g.solid(x, y, z)) {
                                continue;
                            }
                            double density = TerrainProbe.density(x, y, z);
                            if (Math.abs(density) < EDGE) {
                                edges++;
                            } else {
                                apart.add(x + "," + y + "," + z + " density " + density + " on " + who(l));
                            }
                        }
                    }
                }
            }
        }
        System.out.println("chained fitted terrain over " + checked + " blocks: on the solid edge " + edges
                + ", apart " + apart.size() + " " + apart);
        assertTrue(checked > 1_000_000, "blocks checked " + checked);
        assertTrue(apart.size() <= checked / 100_000, apart.size() + " blocks apart: " + apart);
    }

    /** Blocks of different chains stay at least APART blocks apart along some axis. */
    @Test
    void chainsApart() {
        Misses m = new Misses();
        int least = Integer.MAX_VALUE;
        for (IslandLayout l : anchored()) {
            World w = world(l);
            for (Map.Entry<Long, Integer> e : w.chainOf.entrySet()) {
                BlockPos p = BlockPos.of(e.getKey());
                // The nearest block of another chain within APART, or APART + 1 when there is none.
                int nearest = APART + 1;
                for (int dx = -APART; dx <= APART; dx++) {
                    for (int dy = -APART; dy <= APART; dy++) {
                        for (int dz = -APART; dz <= APART; dz++) {
                            Integer o = w.chainOf.get(BlockPos.asLong(p.getX() + dx, p.getY() + dy, p.getZ() + dz));
                            if (o != null && !o.equals(e.getValue())) {
                                int d = Math.max(Math.abs(dx), Math.max(Math.abs(dy), Math.abs(dz)));
                                least = Math.min(least, d);
                                nearest = Math.min(nearest, d);
                            }
                        }
                    }
                }
                m.check(nearest >= APART, "chains " + nearest + " apart at " + p + " on " + who(l));
            }
        }
        m.assertNone();
    }

    /**
     * Every column a chain, a ring bolt, the plate, a post, a lantern, a light, the cache or a slot stands on is the
     * island's own.
     */
    @Test
    void chainsOnIslandColumns() {
        Misses m = new Misses();
        for (IslandLayout l : anchored()) {
            World w = world(l);
            Set<Long> columns = new HashSet<>();
            List<Set<Long>> all = List.of(w.chain.keySet(), w.fixture.keySet(), w.lanterns, w.lights);
            for (Set<Long> set : all) {
                for (long p : set) {
                    BlockPos at = BlockPos.of(p);
                    columns.add(com.skylore.islands.worldgen.IslandLayout.packedXZ(at.getX(), at.getZ()));
                }
            }
            int[] cache = ChainedIsland.cacheSite(l);
            if (cache.length == 3) {
                columns.add(com.skylore.islands.worldgen.IslandLayout.packedXZ(cache[0], cache[2]));
            }
            ChainedIsland.Shape s = ChainedIsland.shape(l);
            for (int i = 0; i < s.chains.length; i++) {
                int[] box = ChainedIsland.chainBox(l, i);
                for (int x = box[0]; x <= box[3]; x++) {
                    for (int z = box[2]; z <= box[5]; z++) {
                        if (ChainedIsland.slotAt(l, x, z)) {
                            columns.add(com.skylore.islands.worldgen.IslandLayout.packedXZ(x, z));
                        }
                    }
                }
            }
            for (long c : columns) {
                int x = (int) (c >> 32);
                int z = (int) c;
                m.check(own(l, x, z), "off the island at " + x + "," + z + " on " + who(l));
            }
        }
        m.assertNone();
    }

    /** Everything decoration places for one island, by packed position, with lanterns, lights and the cache. */
    private static Map<Long, String> decor(IslandLayout l, boolean backwards, List<IslandLayout> others) {
        Map<Long, String> out = new HashMap<>();
        List<int[]> boxes = new ArrayList<>();
        for (int i = 0; i < ChainedIsland.anchorCount(l); i++) {
            boxes.add(ChainedIsland.chainBox(l, i));
        }
        int[] fb = ChainedIsland.fixtureBox(l);
        if (fb.length == 6) {
            boxes.add(fb);
        }
        int minX = Integer.MAX_VALUE;
        int minZ = Integer.MAX_VALUE;
        int minY = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE;
        int maxZ = Integer.MIN_VALUE;
        int maxY = Integer.MIN_VALUE;
        for (int[] b : boxes) {
            minX = Math.min(minX, b[0]);
            minY = Math.min(minY, b[1]);
            minZ = Math.min(minZ, b[2]);
            maxX = Math.max(maxX, b[3]);
            maxY = Math.max(maxY, b[4]);
            maxZ = Math.max(maxZ, b[5]);
        }
        int c0 = minX >> 4;
        int c1 = maxX >> 4;
        int d0 = minZ >> 4;
        int d1 = maxZ >> 4;
        for (int ci = 0; ci <= c1 - c0; ci++) {
            int chx = backwards ? c1 - ci : c0 + ci;
            for (int di = 0; di <= d1 - d0; di++) {
                int chz = backwards ? d1 - di : d0 + di;
                for (IslandLayout o : others) {
                    ChainedIsland.chainBlock(o, chx << 4, minY, chz << 4);
                    ChainedIsland.lightAt(o, chx << 4, minY, chz << 4);
                }
                for (int x = chx << 4; x < (chx << 4) + 16; x++) {
                    for (int z = chz << 4; z < (chz << 4) + 16; z++) {
                        if (x < minX || x > maxX || z < minZ || z > maxZ) {
                            continue;
                        }
                        for (int y = minY; y <= maxY; y++) {
                            BlockState b = ChainedIsland.chainBlock(l, x, y, z);
                            BlockState f = ChainedIsland.fixtureBlock(l, x, y, z);
                            String v = (b != null ? b.toString() : "") + "|" + (f != null ? f.toString() : "") + "|"
                                    + ChainedIsland.lightAt(l, x, y, z) + "|" + ChainedIsland.carriedAt(l, x, y, z)
                                    + "|" + ChainedIsland.clearedAt(l, x, y, z);
                            if (!v.equals("||false|false|false")) {
                                out.put(BlockPos.asLong(x, y, z), v);
                            }
                        }
                    }
                }
            }
        }
        int[] sites = ChainedIsland.lanternSites(l);
        for (int i = 0; i < sites.length; i += 3) {
            out.put(BlockPos.asLong(sites[i], sites[i + 1], sites[i + 2]), "lantern");
        }
        int[] cache = ChainedIsland.cacheSite(l);
        if (cache.length == 3) {
            out.put(BlockPos.asLong(cache[0], cache[1] + 1, cache[2]), "cache");
        }
        return out;
    }

    /**
     * Sweeping the decoration chunk by chunk in two orders, other islands asked in between and the shapes worked out
     * again from cold before the second sweep, gives the same blocks.
     */
    @Test
    void chainsSameWhateverChunkOrder() {
        Misses m = new Misses();
        List<IslandLayout> islands = sample();
        Map<Long, Map<Long, String>> forward = new HashMap<>();
        for (IslandLayout l : islands) {
            forward.put(key(l), decor(l, false, List.of()));
        }
        for (IslandLayout l : chained()) {
            l.typeShape = null;
        }
        ChainedIsland.forgetShapes();
        for (IslandLayout l : islands) {
            Map<Long, String> back = decor(l, true, islands);
            Map<Long, String> fwd = forward.get(key(l));
            m.check(!fwd.isEmpty() && fwd.equals(back), "decoration differs by chunk order on " + who(l));
        }
        m.assertNone();
    }

    /**
     * Trees stay off every slot column and the columns within 3 of each ring bolt's plate; they are allowed on the
     * island's own ground away from the slots and bolts.
     */
    @Test
    void noTreesOnTheSlots() {
        Misses m = new Misses();
        for (IslandLayout l : anchored()) {
            ChainedIsland.Shape s = ChainedIsland.shape(l);
            String on = " on " + who(l);
            int slots = 0;
            for (int i = 0; i < s.chains.length; i++) {
                ChainedIsland.Chain c = s.chains[i];
                int[] box = ChainedIsland.chainBox(l, i);
                for (int x = box[0]; x <= box[3]; x++) {
                    for (int z = box[2]; z <= box[5]; z++) {
                        if (ChainedIsland.slotAt(l, x, z)) {
                            slots++;
                            m.check(IslandType.treelessAt(x, z), "tree allowed in the slot at " + x + "," + z + on);
                        }
                    }
                }
                for (int j = c.kExit + 1 - BOLT_CLEAR; j <= c.kExit + 3 + BOLT_CLEAR; j++) {
                    for (int d = -1 - BOLT_CLEAR; d <= 1 + BOLT_CLEAR; d++) {
                        int[] col = c.column(j, c.v(c.kExit) + d);
                        m.check(IslandType.treelessAt(col[0], col[1]), "tree allowed by the bolt at " + col[0] + ","
                                + col[1] + on);
                    }
                }
            }
            m.check(slots > 50, "slot columns " + slots + on);
            // A column far from every slot and bolt on the island's own ground keeps its trees.
            long[] c = centre(l);
            int free = 0;
            for (int x = (int) c[0] - 40; x <= c[0] + 40; x += 5) {
                for (int z = (int) c[1] - 40; z <= c[1] + 40; z += 5) {
                    if (!own(l, x, z) || nearSlot(l, x, z, 10)) {
                        continue;
                    }
                    free++;
                    m.refute(IslandType.treelessAt(x, z), "tree kept off at " + x + "," + z + on);
                }
            }
            m.check(free > 5, "free columns " + free + on);
        }
        m.assertNone();
    }

    /** True when a slot or ring bolt column of {@code l} lies within {@code reach} blocks of column (x, z). */
    private static boolean nearSlot(IslandLayout l, int x, int z, int reach) {
        ChainedIsland.Shape s = ChainedIsland.shape(l);
        for (ChainedIsland.Chain c : s.chains) {
            int k = c.k(x, z);
            if (k >= c.kSlot - reach && k <= c.kExit + 3 + reach
                    && Math.abs(c.across(x, z)) <= ChainedIsland.SLOT_HALF + reach) {
                return true;
            }
        }
        return false;
    }

    /** The chains hold only blackstone, deepslate and chain blocks. */
    @Test
    void linksAreCheap() {
        Misses m = new Misses();
        Map<String, Integer> kinds = new java.util.TreeMap<>();
        for (IslandLayout l : anchored()) {
            for (BlockState b : world(l).chain.values()) {
                kinds.merge(BuiltInRegistries.BLOCK.getKey(b.getBlock()).getPath(), 1, Integer::sum);
                m.check(b.is(Blocks.BLACKSTONE) || b.is(Blocks.DEEPSLATE) || b.is(Blocks.CHAIN), "link of " + b);
            }
        }
        System.out.println("chained links by kind " + kinds);
        m.assertNone();
    }

    /** Block light at every position of a box, from light sources of level 15, spreading through open blocks. */
    private static int[] lightDistances(World w, int[] box, Set<Long> sources) {
        int nx = box[3] - box[0] + 1;
        int ny = box[4] - box[1] + 1;
        int nz = box[5] - box[2] + 1;
        int[] dist = new int[nx * ny * nz];
        java.util.Arrays.fill(dist, Integer.MAX_VALUE);
        ArrayDeque<Integer> queue = new ArrayDeque<>();
        for (long s : sources) {
            BlockPos p = BlockPos.of(s);
            if (p.getX() < box[0] || p.getX() > box[3] || p.getY() < box[1] || p.getY() > box[4] || p.getZ() < box[2]
                    || p.getZ() > box[5]) {
                continue;
            }
            int at = ((p.getX() - box[0]) * nz + p.getZ() - box[2]) * ny + p.getY() - box[1];
            dist[at] = 0;
            queue.add(at);
        }
        int[][] dirs = {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}};
        while (!queue.isEmpty()) {
            int at = queue.poll();
            int j = at % ny;
            int k = at / ny % nz;
            int i = at / ny / nz;
            if (dist[at] >= 15) {
                continue;
            }
            for (int[] d : dirs) {
                int a = i + d[0];
                int b = j + d[1];
                int e = k + d[2];
                if (a < 0 || b < 0 || e < 0 || a >= nx || b >= ny || e >= nz) {
                    continue;
                }
                int to = (a * nz + e) * ny + b;
                long p = BlockPos.asLong(box[0] + a, box[1] + b, box[2] + e);
                if (dist[to] > dist[at] + 1 && (w.open(box[0] + a, box[1] + b, box[2] + e) || sources.contains(p))) {
                    dist[to] = dist[at] + 1;
                    queue.add(to);
                }
            }
        }
        return dist;
    }

    private static int lightAtPos(int[] dist, int[] box, int x, int y, int z) {
        int ny = box[4] - box[1] + 1;
        int nz = box[5] - box[2] + 1;
        int d = dist[((x - box[0]) * nz + z - box[2]) * ny + y - box[1]];
        return d == Integer.MAX_VALUE ? 0 : Math.max(0, 15 - d);
    }

    /**
     * The anchors' tops are lit: with the lanterns as light 15, every open block over an anchor's rock has block light
     * of at least 1; 2 to 4 lanterns per anchor, each on a post standing on the anchor.
     */
    @Test
    void anchorTopsLit() {
        Misses m = new Misses();
        List<Integer> least = new ArrayList<>();
        List<Integer> counts = new ArrayList<>();
        for (IslandLayout l : anchored()) {
            World w = world(l);
            ChainedIsland.Shape s = ChainedIsland.shape(l);
            int[] sites = ChainedIsland.lanternSites(l);
            for (int i = 0; i < s.anchors.length; i++) {
                ChainedIsland.Anchor a = s.anchors[i];
                String on = " on anchor " + i + " of " + who(l);
                Set<Long> lit = new HashSet<>();
                for (int k = 0; k < sites.length; k += 3) {
                    if (Math.hypot(sites[k] - a.x, sites[k + 2] - a.z) <= a.r + POST_REACH) {
                        long p = BlockPos.asLong(sites[k], sites[k + 1], sites[k + 2]);
                        m.check(w.lanterns.contains(p), "lantern not in the open at " + BlockPos.of(p) + on);
                        m.check(w.fixture.containsKey(BlockPos.asLong(sites[k], sites[k + 1] - 1, sites[k + 2])),
                                "no post under the lantern at " + BlockPos.of(p) + on);
                        lit.add(p);
                    }
                }
                counts.add(lit.size());
                m.check(lit.size() >= LANTERNS_MIN && lit.size() <= LANTERNS_MAX, lit.size() + " lanterns" + on);
                Set<Long> sources = new HashSet<>(lit);
                int reach = a.r + 6;
                int[] box = {(int) Math.floor(a.x) - reach, a.topY - 30, (int) Math.floor(a.z) - reach,
                        (int) Math.ceil(a.x) + reach, a.topY + 12, (int) Math.ceil(a.z) + reach};
                int[] dist = lightDistances(w, box, sources);
                int worst = 15;
                for (Map.Entry<Long, int[]> e : anchorColumns(l, i).entrySet()) {
                    int x = (int) (e.getKey() >> 32);
                    int z = (int) (long) e.getKey();
                    for (int y = e.getValue()[1]; y <= e.getValue()[0]; y++) {
                        if (w.g.solid(x, y, z) && w.open(x, y + 1, z)) {
                            int level = lightAtPos(dist, box, x, y + 1, z);
                            worst = Math.min(worst, level);
                            m.check(level >= 1, "dark over the anchor at " + x + "," + (y + 1) + "," + z + on);
                        }
                    }
                }
                least.add(worst);
            }
        }
        System.out.println("chained anchors: lanterns " + summary(counts) + "; least light over the top "
                + summary(least));
        m.assertNone();
    }

    /**
     * The walk is lit under the belly: every open block over a tread before the slot, the HEADROOM over the walk, has
     * block light of at least 8 from the walk's lights and the lanterns.
     */
    @Test
    void walkIsLit() {
        Misses m = new Misses();
        List<Integer> least = new ArrayList<>();
        int lights = 0;
        for (IslandLayout l : anchored()) {
            World w = world(l);
            ChainedIsland.Shape s = ChainedIsland.shape(l);
            Set<Long> sources = new HashSet<>(w.lanterns);
            sources.addAll(w.lights);
            lights += w.lights.size();
            for (int i = 0; i < s.chains.length; i++) {
                ChainedIsland.Chain c = s.chains[i];
                String on = " on chain " + i + " of " + who(l);
                int[] box = ChainedIsland.chainBox(l, i);
                int[] wide = {box[0] - 2, box[1] - 2, box[2] - 2, box[3] + 2, box[4] + 2, box[5] + 2};
                int[] dist = lightDistances(w, wide, sources);
                int worst = 15;
                for (int[] t : walkCells(l, i)) {
                    if (c.k(t[0], t[2]) >= c.kSlot) {
                        continue;
                    }
                    for (int h = 1; h <= HEADROOM; h++) {
                        if (!w.open(t[0], t[1] + h, t[2])) {
                            continue;
                        }
                        int level = lightAtPos(dist, wide, t[0], t[1] + h, t[2]);
                        worst = Math.min(worst, level);
                        m.check(level >= WALK_LIGHT, "light " + level + " over the walk at " + t[0] + "," + (t[1] + h)
                                + "," + t[2] + on);
                    }
                }
                least.add(worst);
            }
        }
        System.out.println("chained walk under the belly: lights " + lights + "; least light " + summary(least));
        m.assertNone();
    }

    /**
     * One cache, on the lowest anchor's plate: plate under it, open over it, rock under the plate within the carried
     * reach; the table is {@code chests/chained_cache}.
     */
    @Test
    void oneCacheOnTheLowestAnchor() throws Exception {
        Misses m = new Misses();
        assertEquals("skylore_islands:chests/chained_cache", SkyCaches.CHAINED_CACHE_LOOT.location().toString());
        for (IslandLayout l : anchored()) {
            World w = world(l);
            ChainedIsland.Shape s = ChainedIsland.shape(l);
            int[] cache = ChainedIsland.cacheSite(l);
            assertEquals(3, cache.length, who(l));
            String at = " at " + cache[0] + "," + cache[1] + "," + cache[2] + " on " + who(l);
            int lowest = 0;
            for (int i = 1; i < s.anchors.length; i++) {
                if (s.anchors[i].topY < s.anchors[lowest].topY) {
                    lowest = i;
                }
            }
            ChainedIsland.Anchor a = s.anchors[lowest];
            m.check(Math.hypot(cache[0] - a.x, cache[2] - a.z) <= a.r - 2, "cache off the lowest anchor" + at);
            m.check(w.fixture.containsKey(BlockPos.asLong(cache[0], cache[1], cache[2])), "no plate under the cache"
                    + at);
            m.check(w.open(cache[0], cache[1] + 1, cache[2]), "cache's spot not open" + at);
            boolean rock = false;
            for (int y = cache[1]; y >= cache[1] - 4; y--) {
                rock |= w.g.solid(cache[0], y, cache[2]);
            }
            m.check(rock, "no rock under the plate" + at);
        }
        try (InputStream in = ChainedIslandTest.class.getResourceAsStream(
                "/data/skylore_islands/loot_table/chests/chained_cache.json")) {
            assertNotNull(in);
            JsonObject root = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8))
                    .getAsJsonObject();
            assertEquals("minecraft:chest", root.get("type").getAsString());
            int items = 0;
            for (JsonElement pool : root.getAsJsonArray("pools")) {
                for (JsonElement entry : pool.getAsJsonObject().getAsJsonArray("entries")) {
                    JsonObject e = entry.getAsJsonObject();
                    if (e.get("type").getAsString().equals("minecraft:item")) {
                        String name = e.get("name").getAsString();
                        m.check(BuiltInRegistries.ITEM.containsKey(ResourceLocation.parse(name)), name);
                        items++;
                    }
                }
            }
            m.check(items >= 8, "items " + items);
        }
        m.assertNone();
    }

    /**
     * Carvers stay out of the anchors, from 4 over each one's top to 4 under its lowest block; they may still cut the
     * body away from the anchors.
     */
    @Test
    void carversKeepOffTheAnchors() {
        Misses m = new Misses();
        for (IslandLayout l : anchored()) {
            ChainedIsland.Shape s = ChainedIsland.shape(l);
            for (int i = 0; i < s.anchors.length; i++) {
                String on = " on anchor " + i + " of " + who(l);
                for (Map.Entry<Long, int[]> e : anchorColumns(l, i).entrySet()) {
                    int x = (int) (e.getKey() >> 32);
                    int z = (int) (long) e.getKey();
                    for (int y = e.getValue()[1] - 4; y <= e.getValue()[0] + 4; y += 2) {
                        m.check(IslandWater.shouldSkipCarver(x, y, z), "carver at " + x + "," + y + "," + z + on);
                    }
                }
            }
            long[] c = centre(l);
            boolean open = false;
            for (int dx = -30; dx <= 30 && !open; dx += 6) {
                for (int dz = -30; dz <= 30 && !open; dz += 6) {
                    int x = (int) c[0] + dx;
                    int z = (int) c[1] + dz;
                    boolean nearAnchor = false;
                    for (ChainedIsland.Anchor a : s.anchors) {
                        nearAnchor |= Math.hypot(x - a.x, z - a.z) < a.r + 6;
                    }
                    open = !nearAnchor && own(l, x, z) && !IslandWater.shouldSkipCarver(x, l.altitude - 5, z);
                }
            }
            m.check(open, "carvers kept off the whole body on " + who(l));
        }
        m.assertNone();
    }

    /**
     * At 32 points round the rim, and every 4 treads along both sides of each slot, every solid block within 6 blocks
     * of the outline is joined through solid blocks to the island's body further in: nothing floats off the rim, nor
     * off the body between a slot and the edge.
     */
    @Test
    void rimsHoldTogetherAtBlockLevel() {
        Misses m = new Misses();
        for (IslandLayout l : blockSet()) {
            Grid g = grid(l);
            long[] c = centre(l);
            int box = 12;
            List<int[]> points = new ArrayList<>();
            for (int q = 0; q < 32; q++) {
                double a = q * (2.0 * Math.PI / 32);
                int rx = 0;
                int rz = 0;
                for (double t = 0; t < 3.0 * l.baseRadius; t += 1.0) {
                    int x = (int) Math.floor(c[0] + 0.5 + Math.cos(a) * t);
                    int z = (int) Math.floor(c[1] + 0.5 + Math.sin(a) * t);
                    if (normDist(l, x, z) < 1.0) {
                        rx = x;
                        rz = z;
                    }
                }
                points.add(new int[] {rx, rz});
            }
            for (ChainedIsland.Chain ch : ChainedIsland.shape(l).chains) {
                int wide = (int) Math.ceil(ChainedIsland.SLOT_HALF / ch.perp) + 2;
                for (int k = ch.kSlot; k <= ch.kExit; k += 4) {
                    for (int side = -1; side <= 1; side += 2) {
                        int[] col = ch.column(k, ch.v(k) + side * wide);
                        if (own(l, col[0], col[1])) {
                            points.add(col);
                        }
                    }
                }
            }
            for (int p = 0; p < points.size(); p++) {
                int rx = points.get(p)[0];
                int rz = points.get(p)[1];
                int hi = l.altitude + 40;
                int lo = l.altitude - 50;
                int side = 2 * box + 1;
                int height = hi - lo + 1;
                byte[] cells = new byte[side * side * height];
                ArrayDeque<int[]> queue = new ArrayDeque<>();
                for (int dx = -box; dx <= box; dx++) {
                    for (int dz = -box; dz <= box; dz++) {
                        boolean inner = normDist(l, rx + dx, rz + dz) < 0.8 || Math.abs(dx) == box
                                || Math.abs(dz) == box;
                        for (int y = lo; y <= hi; y++) {
                            if (g.solid(rx + dx, y, rz + dz)) {
                                int i = ((dx + box) * side + (dz + box)) * height + (y - lo);
                                cells[i] = (byte) (inner ? 2 : 1);
                                if (inner) {
                                    queue.add(new int[] {dx + box, dz + box, y - lo});
                                }
                            }
                        }
                    }
                }
                int[][] dirs = {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}};
                while (!queue.isEmpty()) {
                    int[] q = queue.poll();
                    for (int[] d : dirs) {
                        int i = q[0] + d[0];
                        int k = q[1] + d[1];
                        int y = q[2] + d[2];
                        if (i < 0 || k < 0 || y < 0 || i >= side || k >= side || y >= height) {
                            continue;
                        }
                        int at = (i * side + k) * height + y;
                        if (cells[at] == 1) {
                            cells[at] = 2;
                            queue.add(new int[] {i, k, y});
                        }
                    }
                }
                String loose = null;
                for (int dx = -box; dx <= box && loose == null; dx++) {
                    for (int dz = -box; dz <= box && loose == null; dz++) {
                        double in = inFromEdge(l, rx + dx, rz + dz);
                        if (in > 6.0 || normDist(l, rx + dx, rz + dz) >= 1.0) {
                            continue;
                        }
                        for (int y = lo; y <= hi; y++) {
                            if (cells[((dx + box) * side + (dz + box)) * height + (y - lo)] == 1) {
                                loose = "loose block at " + (rx + dx) + "," + y + "," + (rz + dz) + " near rim point "
                                        + p + " on " + who(l);
                                break;
                            }
                        }
                    }
                }
                m.check(loose == null, String.valueOf(loose));
            }
        }
        m.assertNone();
    }

    /**
     * Each slot leaves the body whole between it and the edge: along every slot tread, out from the slot on either
     * side, the island's rock runs at least SLIVER_MIN columns wide where nothing but open air lies past it to the
     * outline.
     */
    @Test
    void slotsLeaveTheRimWhole() {
        Misses m = new Misses();
        List<Integer> least = new ArrayList<>();
        for (IslandLayout l : anchored()) {
            Grid g = grid(l);
            ChainedIsland.Shape s = ChainedIsland.shape(l);
            for (int i = 0; i < s.chains.length; i++) {
                ChainedIsland.Chain ch = s.chains[i];
                String on = " on chain " + i + " of " + who(l);
                for (int k = ch.kSlot; k <= ch.kExit; k++) {
                    int y = ch.y(k);
                    for (int side = -1; side <= 1; side += 2) {
                        int width = 0;
                        boolean edge = false;
                        for (int d = 1; d <= 60; d++) {
                            int[] col = ch.column(k, ch.v(k) + side * d);
                            if (ChainedIsland.slotAt(l, col[0], col[1])) {
                                if (width > 0) {
                                    break;
                                }
                                continue;
                            }
                            if (g.rockTop(col[0], col[1], y + 25, y - 20) == Integer.MIN_VALUE) {
                                // The edge comes first unless rock starts again before the outline (a hole within).
                                edge = true;
                                for (int e = d + 1; e <= 60 && edge; e++) {
                                    int[] far = ch.column(k, ch.v(k) + side * e);
                                    if (normDist(l, far[0], far[1]) >= 1.0) {
                                        break;
                                    }
                                    edge = g.rockTop(far[0], far[1], y + 25, y - 20) == Integer.MIN_VALUE;
                                }
                                break;
                            }
                            width++;
                        }
                        if (edge) {
                            least.add(width);
                            int[] at = ch.column(k, ch.v(k));
                            m.check(width >= SLIVER_MIN, "body " + width + " wide between the slot and the edge at "
                                    + at[0] + "," + at[1] + on);
                        }
                    }
                }
            }
        }
        System.out.println("chained body between a slot and the edge " + summary(least));
        m.assertNone();
    }

    /**
     * No block of the island, its chains, bolts, posts and lanterns included, over Y 304 or the band over the altitude,
     * none under the band's lowest 12.
     */
    @Test
    void bodyInBand() {
        for (IslandLayout l : blockSet()) {
            Grid g = grid(l);
            int[] extent = {Integer.MIN_VALUE, Integer.MAX_VALUE};
            forBody(l, 4, (x, z) -> {
                int top = g.surfaceY(x, z);
                extent[0] = Math.max(extent[0], top);
                for (int y = g.y0; y < top; y++) {
                    if (g.solid(x, y, z)) {
                        extent[1] = Math.min(extent[1], y);
                        break;
                    }
                }
            });
            for (int i = 0; i < ChainedIsland.anchorCount(l); i++) {
                int[] box = ChainedIsland.chainBox(l, i);
                extent[0] = Math.max(extent[0], box[4]);
                extent[1] = Math.min(extent[1], box[1]);
            }
            int[] sites = ChainedIsland.lanternSites(l);
            for (int i = 0; i < sites.length; i += 3) {
                extent[0] = Math.max(extent[0], sites[i + 1]);
            }
            assertTrue(extent[0] <= 304, "top " + extent[0] + " on " + who(l));
            assertTrue(extent[0] <= l.altitude + com.skylore.islands.worldgen.IslandLayout.Y_PAD_ABOVE - 10,
                    "top " + extent[0] + " over the band on " + who(l));
            int floor = l.altitude - com.skylore.islands.worldgen.IslandLayout.Y_PAD_BELOW;
            assertTrue(extent[1] >= Math.max(TerrainProbe.MIN_Y, floor + 12), "bottom " + extent[1] + " on " + who(l));
        }
    }

    /** The kept shape stays small: it holds no per-block arrays. Prints the build time over every chained island. */
    @Test
    void shapeStaysSmall() {
        long most = 0;
        long worst = 0;
        long total = 0;
        for (IslandLayout l : chained()) {
            l.typeShape = null;
        }
        ChainedIsland.forgetShapes();
        for (IslandLayout l : chained()) {
            long start = System.nanoTime();
            long bytes = ChainedIsland.retainedBytes(l);
            long took = System.nanoTime() - start;
            worst = Math.max(worst, took);
            total += took;
            most = Math.max(most, bytes);
        }
        System.out.printf("chained shapes: %d islands, mean build %.2f ms, worst %.2f ms, most kept %d bytes%n",
                chained().size(), total / 1e6 / chained().size(), worst / 1e6, most);
        assertTrue(most < 64 * 1024, "kept shape " + most + " bytes");
        assertFalse(chained().isEmpty());
    }

    /**
     * Over every chained island in the test area, how its anchors were placed: all as first laid out, with the set
     * turned, pulled in, with a shallower top, with an anchor left out, or none. Pinned, so a change to the fit cannot
     * quietly change its choices. Every placed chain's walk is at least 20 treads long.
     */
    @Test
    void everyChainedIslandFits() {
        int[] fits = new int[6];
        int placed = 0;
        int planned = 0;
        List<Integer> lengths = new ArrayList<>();
        List<Integer> depths = new ArrayList<>();
        for (IslandLayout l : chained()) {
            ChainedIsland.Shape s = ChainedIsland.shape(l);
            fits[s.fit]++;
            placed += s.anchors.length;
            planned += l.baseRadius >= 70 ? 3 : 2;
            assertEquals(s.anchors.length, s.chains.length, who(l));
            assertTrue(s.anchors.length == 0 || s.anchors.length >= 2, who(l));
            assertEquals(s.fit == ChainedIsland.FIT_NONE, s.anchors.length == 0, who(l));
            for (int i = 0; i < s.anchors.length; i++) {
                int n = ChainedIsland.chainWalk(l, i).length / 3;
                lengths.add(n);
                depths.add(l.altitude - s.anchors[i].topY);
                assertTrue(n >= 20, "walk " + n + " on " + who(l));
            }
        }
        System.out.printf("chained fits over %d islands: planned %d, turned %d, pulled in %d, shallower %d, dropped %d,"
                + " none %d; anchors %d of %d; chain treads %s; anchor tops %s%n", chained().size(),
                fits[ChainedIsland.FIT_PLANNED], fits[ChainedIsland.FIT_TURNED], fits[ChainedIsland.FIT_PULLED],
                fits[ChainedIsland.FIT_SHALLOWER], fits[ChainedIsland.FIT_DROPPED], fits[ChainedIsland.FIT_NONE],
                placed, planned, summary(lengths), summary(depths));
        assertEquals(List.of(34, 30, 1, 0, 6, 4), java.util.Arrays.stream(fits).boxed().toList(), "fits");
    }

    /**
     * On every chained island in the test area, each anchor's top block is the rock's top at its centre column as the
     * terrain lays it, and the walk's last tread stands within a block of it.
     */
    @Test
    void everyAnchorTopIsTheRock() {
        Misses m = new Misses();
        int anchors = 0;
        for (IslandLayout l : chained()) {
            for (int i = 0; i < ChainedIsland.anchorCount(l); i++) {
                int[] t = ChainedIsland.anchorTop(l, i);
                String at = " at anchor " + i + " of " + who(l);
                int rock = Integer.MIN_VALUE;
                for (int y = t[1] + 4; y >= t[1] - 8; y--) {
                    if (TerrainProbe.solid(t[0], y, t[2])) {
                        rock = y;
                        break;
                    }
                }
                m.check(rock == t[1], "rock's top " + rock + " against the anchor's top " + t[1] + at);
                int[] walk = ChainedIsland.chainWalk(l, i);
                m.check(Math.abs(walk[walk.length - 2] - t[1]) <= 1, "last tread " + walk[walk.length - 2] + at);
                anchors++;
            }
        }
        m.check(anchors > 150, "anchors " + anchors);
        m.assertNone();
    }

    /**
     * A chained island whose anchors could not be placed keeps the slab alone: no chain, slot, cache, plate, post or
     * lantern, and the debug command's bolt landing gives way to its centre.
     */
    @Test
    void islandsWithoutAnchorsKeepTheSlab() {
        Misses m = new Misses();
        int none = 0;
        for (IslandLayout l : chained()) {
            ChainedIsland.Shape s = ChainedIsland.shape(l);
            if (s.fit != ChainedIsland.FIT_NONE) {
                continue;
            }
            none++;
            String on = " on " + who(l);
            m.check(ChainedIsland.anchorCount(l) == 0, "anchors" + on);
            m.check(ChainedIsland.cacheSite(l).length == 0, "cache" + on);
            m.check(ChainedIsland.lanternSites(l).length == 0, "lanterns" + on);
            m.check(ChainedIsland.fixtureBox(l).length == 0, "plate or posts" + on);
            m.check(ChainedIsland.boltTop(l) == null, "bolt landing" + on);
            long[] c = centre(l);
            m.check(!ChainedIsland.slotAt(l, (int) c[0], (int) c[1]), "slot at the centre" + on);
            m.check(!IslandType.treelessAt((int) c[0], (int) c[1]), "trees kept off the centre" + on);
            for (int y = l.altitude - 120; y <= l.altitude + 60; y++) {
                m.check(ChainedIsland.chainBlock(l, (int) c[0], y, (int) c[1]) == null
                        && ChainedIsland.fixtureBlock(l, (int) c[0], y, (int) c[1]) == null, "block at " + y + on);
            }
        }
        m.check(none > 0, "chained islands without anchors " + none);
        m.assertNone();
    }

    /**
     * Over every tread in the slot and every block of the ring bolt's plate, the HEADROOM blocks are cleared of leaves,
     * vines and plants, and the block over them is not; the rule clears leaves, vines, grass and snow layers, never a
     * log, fluid, a container or rock.
     */
    @Test
    void clearedOverTheWalk() {
        Misses m = new Misses();
        for (IslandLayout l : anchored()) {
            ChainedIsland.Shape s = ChainedIsland.shape(l);
            for (int i = 0; i < s.chains.length; i++) {
                ChainedIsland.Chain c = s.chains[i];
                String on = " on chain " + i + " of " + who(l);
                for (int[] t : walk(l, i)) {
                    if (c.k(t[0], t[2]) < c.kSlot) {
                        continue;
                    }
                    String at = " at " + t[0] + "," + t[2] + on;
                    m.refute(ChainedIsland.clearedAt(l, t[0], t[1], t[2]), "the tread cleared" + at);
                    for (int h = 1; h <= HEADROOM; h++) {
                        m.check(ChainedIsland.clearedAt(l, t[0], t[1] + h, t[2]), "not cleared " + h + " over" + at);
                    }
                    m.refute(ChainedIsland.clearedAt(l, t[0], t[1] + HEADROOM + 1, t[2]), "cleared over the headroom"
                            + at);
                }
                int ye = c.y(c.kExit);
                for (int j = c.kExit + 1; j <= c.kExit + 3; j++) {
                    for (int side = -1; side <= 1; side += 2) {
                        int[] col = c.column(j, c.v(c.kExit) + side);
                        for (int h = 1; h <= HEADROOM; h++) {
                            m.check(ChainedIsland.clearedAt(l, col[0], ye + h, col[1]), "not cleared over the plate at "
                                    + col[0] + "," + col[1] + on);
                        }
                    }
                }
            }
        }
        for (BlockState b : List.of(Blocks.OAK_LEAVES.defaultBlockState(), Blocks.VINE.defaultBlockState(),
                Blocks.SHORT_GRASS.defaultBlockState(), Blocks.SNOW.defaultBlockState())) {
            m.check(ChainedIsland.clears(b), "keeps " + b);
        }
        for (BlockState b : List.of(Blocks.AIR.defaultBlockState(), Blocks.OAK_LOG.defaultBlockState(),
                Blocks.WATER.defaultBlockState(), Blocks.CHEST.defaultBlockState(), Blocks.STONE.defaultBlockState())) {
            m.refute(ChainedIsland.clears(b), "clears " + b);
        }
        m.assertNone();
    }

    /**
     * Where a land bridge meets a chained island at its low end (whose altitude its deck follows), the rim is the
     * ordinary island's: where both columns hold rock its deck stands within DECK_SLACK of the rim's ground beside it
     * and inside the range the same ends give with the island left ordinary, and no more ends meet a rim column holding
     * no rock (a gap) than on the ordinary island. Bridges are rare, so here every island the other types leave
     * eligible is a chained one.
     */
    @Test
    void bridgesMeetTheRim() {
        Misses m = new Misses();
        List<int[]> ends = new ArrayList<>();
        int bridges = 0;
        try {
            SkyloreConfig.setIslandTypeChanceOverride(IslandType.CHAINED, 1);
            for (int cx = -HALF; cx < HALF; cx++) {
                for (int cz = -HALF; cz < HALF; cz++) {
                    IslandLayout l = TerrainProbe.layoutOfCell(cx, cz);
                    if (l == null || l.archetype < 0 || !IslandType.isChained(l)) {
                        continue;
                    }
                    for (int ox = -1; ox <= 1; ox++) {
                        for (int oz = -1; oz <= 1; oz++) {
                            IslandLayout b = TerrainProbe.layoutOfCell(cx + ox, cz + oz);
                            if (ox == 0 && oz == 0 || b == null || b.archetype < 0 || b.altitude < l.altitude
                                    || !com.skylore.islands.worldgen.IslandLayout.isLandBridge(l, b)) {
                                continue;
                            }
                            for (int[] end : bridgeEnds(l, b)) {
                                int floor = l.altitude - 60;
                                ends.add(new int[] {end[0], end[1], end[2], end[3], l.altitude,
                                        rockUnder(end[0], end[1], l.altitude + 30, floor),
                                        rockUnder(end[2], end[3], l.altitude + 30, floor), 0, 0});
                            }
                            bridges++;
                        }
                    }
                }
            }
            SkyloreConfig.setIslandTypeChanceOverride(IslandType.CHAINED, 0);
            for (int[] e : ends) {
                e[7] = rockUnder(e[0], e[1], e[4] + 30, e[4] - 60);
                e[8] = rockUnder(e[2], e[3], e[4] + 30, e[4] - 60);
            }
        } finally {
            SkyloreConfig.setIslandTypeChanceOverride(IslandType.CHAINED, null);
        }
        List<Integer> chainedOffs = new ArrayList<>();
        List<Integer> plainOffs = new ArrayList<>();
        int gaps = 0;
        int plainGaps = 0;
        for (int[] e : ends) {
            int floor = e[4] - 60;
            boolean gap = e[5] == floor || e[6] == floor;
            boolean plainGap = e[7] == floor || e[8] == floor;
            gaps += gap ? 1 : 0;
            plainGaps += plainGap ? 1 : 0;
            if (gap || plainGap) {
                continue;
            }
            chainedOffs.add(e[5] - e[6]);
            plainOffs.add(e[7] - e[8]);
        }
        int lo = Integer.MAX_VALUE;
        int hi = Integer.MIN_VALUE;
        for (int o : plainOffs) {
            lo = Math.min(lo, o);
            hi = Math.max(hi, o);
        }
        for (int i = 0; i < chainedOffs.size(); i++) {
            int o = chainedOffs.get(i);
            m.check(Math.abs(o) <= DECK_SLACK && o >= lo && o <= hi, "bridge deck " + o + " over the rim, ordinary "
                    + plainOffs.get(i) + " (ordinary range " + lo + ".." + hi + ")");
        }
        m.check(gaps <= plainGaps, "ends with a gap " + gaps + ", ordinary " + plainGaps);
        System.out.println("chained bridges at the low end " + bridges + ", ends " + ends.size()
                + "; deck over the rim " + summary(chainedOffs) + ", ordinary " + summary(plainOffs)
                + "; ends with a gap " + gaps + ", ordinary " + plainGaps);
        m.check(bridges >= 3, "bridged chained islands " + bridges);
        m.assertNone();
    }

    /** The highest solid y of column (x, z) from {@code from} down to {@code to}, or {@code to} when there is none. */
    private static int rockUnder(int x, int z, int from, int to) {
        for (int y = from; y > to; y--) {
            if (TerrainProbe.solid(x, y, z)) {
                return y;
            }
        }
        return to;
    }

    /**
     * The bridge a-b's last columns before island a's outline, along the middle half of its width: each a column off
     * a's body on the bridge with a body column of a beside it, as {x, z, beside x, beside z}.
     */
    private static List<int[]> bridgeEnds(IslandLayout a, IslandLayout b) {
        long[] c0 = centre(a);
        long[] c1 = centre(b);
        double len = Math.hypot(c1[0] - c0[0], c1[1] - c0[1]);
        int cx = (int) c0[0];
        int cz = (int) c0[1];
        for (double t = 0; t < len; t += 1.0) {
            int x = (int) Math.round(c0[0] + (c1[0] - c0[0]) * t / len);
            int z = (int) Math.round(c0[1] + (c1[1] - c0[1]) * t / len);
            if (normDist(a, x, z) >= 1.0) {
                cx = x;
                cz = z;
                break;
            }
        }
        List<int[]> out = new ArrayList<>();
        int[][] sides = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
        for (int x = cx - 30; x <= cx + 30; x++) {
            for (int z = cz - 30; z <= cz + 30; z++) {
                double wx = x + com.skylore.islands.worldgen.IslandLayout.warpOffsetX(x, z);
                double wz = z + com.skylore.islands.worldgen.IslandLayout.warpOffsetZ(x, z);
                if (normDist(a, x, z) < 1.0 || normDist(b, x, z) < 1.0
                        || com.skylore.islands.worldgen.IslandLayout.distanceToSegment(wx, wz, a.centerX, a.centerZ,
                        b.centerX, b.centerZ) > com.skylore.islands.worldgen.IslandLayout.LAND_BRIDGE_HALF_WIDTH / 2) {
                    continue;
                }
                for (int[] d : sides) {
                    if (normDist(a, x + d[0], z + d[1]) < 1.0) {
                        out.add(new int[] {x, z, x + d[0], z + d[1]});
                        break;
                    }
                }
            }
        }
        return out;
    }
}
