package com.skylore.islands.worldgen;

import com.skylore.islands.config.SkyloreConfig;
import com.skylore.islands.worldgen.density.CellularIslandDensityFunction.IslandLayout;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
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
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PaddyIslandTest {
    private static final int HALF = 100;
    /** Paddies the block-level tests walk, spread over the radius range, besides every one with fewer than 5. */
    private static final int SAMPLE = 10;
    /** Headings from each summit pond's deepest column the outward walks start along. */
    private static final int WALKS = 16;
    /** The grid's distance in is within this many blocks of the nearest column off the body. */
    private static final double DIST_SLACK = 2.0;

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

    private static List<IslandLayout> paddyCache;
    private static List<IslandLayout> sampleCache;
    private static final Map<Long, Island> ISLANDS = new HashMap<>();

    /** Every paddy in the test area, found once for the class. */
    private static List<IslandLayout> paddies() {
        if (paddyCache != null) {
            return paddyCache;
        }
        List<IslandLayout> out = new ArrayList<>();
        TerrainProbe.findLayout(l -> {
            if (IslandType.isPaddy(l)) {
                out.add(l);
            }
            return false;
        }, HALF);
        paddyCache = out;
        return out;
    }

    /** SAMPLE paddies with terraces, spread over the radius range, and every one built with fewer than 5. */
    private static List<IslandLayout> sample() {
        if (sampleCache != null) {
            return sampleCache;
        }
        List<IslandLayout> all = new ArrayList<>();
        for (IslandLayout l : paddies()) {
            if (PaddyIsland.builtTerraces(l) > 0) {
                all.add(l);
            }
        }
        assertTrue(all.size() >= SAMPLE, "paddies with terraces " + all.size());
        all.sort((a, b) -> Integer.compare(a.baseRadius, b.baseRadius));
        List<IslandLayout> out = new ArrayList<>();
        for (int i = 0; i < SAMPLE; i++) {
            out.add(all.get(i * (all.size() - 1) / (SAMPLE - 1)));
        }
        for (IslandLayout l : all) {
            if (PaddyIsland.builtTerraces(l) < PaddyIsland.MIN_TERRACES && !out.contains(l)) {
                out.add(l);
            }
        }
        sampleCache = out;
        return out;
    }

    private static String who(IslandLayout l) {
        PaddyIsland.Shape s = PaddyIsland.shape(l);
        return "cell " + l.cellX + "," + l.cellZ + " radius " + l.baseRadius + " terraces " + s.terraces + " width "
                + s.width;
    }

    private static long[] centre(IslandLayout l) {
        return com.skylore.islands.worldgen.IslandLayout.unwarp(l.centerX, l.centerZ);
    }

    private static boolean own(IslandLayout l, int x, int z) {
        IslandLayout at = com.skylore.islands.worldgen.IslandLayout.layoutContaining(x, z);
        return at != null && at.cellX == l.cellX && at.cellZ == l.cellZ;
    }

    // ---- the island at block level ------------------------------------------------------------------------------

    /** Density corners over a box, 4 apart across and 8 up, worked out once; everything between them trilinear. */
    private static final class Corners {
        final int x0;
        final int z0;
        final int y0;
        final int nx;
        final int nz;
        final int ny;
        final double[] c;

        Corners(int minX, int minZ, int maxX, int maxZ, int minY, int maxY) {
            x0 = Math.floorDiv(minX, 4) * 4;
            z0 = Math.floorDiv(minZ, 4) * 4;
            y0 = TerrainProbe.MIN_Y + Math.floorDiv(minY - TerrainProbe.MIN_Y, 8) * 8;
            nx = (maxX - x0) / 4 + 2;
            nz = (maxZ - z0) / 4 + 2;
            ny = (maxY - y0) / 8 + 2;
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

        boolean solid(int x, int y, int z) {
            int cx = Math.floorDiv(x, 4) * 4;
            int cz = Math.floorDiv(z, 4) * 4;
            int cy = TerrainProbe.MIN_Y + Math.floorDiv(y - TerrainProbe.MIN_Y, 8) * 8;
            double tx = (x - cx) / 4.0;
            double ty = (y - cy) / 8.0;
            double tz = (z - cz) / 4.0;
            double b = lerp(tz, lerp(tx, corner(cx, cy, cz), corner(cx + 4, cy, cz)),
                    lerp(tx, corner(cx, cy, cz + 4), corner(cx + 4, cy, cz + 4)));
            double t = lerp(tz, lerp(tx, corner(cx, cy + 8, cz), corner(cx + 4, cy + 8, cz)),
                    lerp(tx, corner(cx, cy + 8, cz + 4), corner(cx + 4, cy + 8, cz + 4)));
            return lerp(ty, b, t) > 0.0;
        }

        private static double lerp(double t, double a, double b) {
            return a + t * (b - a);
        }
    }

    /**
     * A paddy as the game lays it, read once: which columns are its body (from normDist and the other islands'
     * outlines, not from the shape), each body column's block distance to the nearest column off the body, and per
     * column the highest water and the highest rock in the band the terraces use, as {@link RiverTest#game} has them
     * (with the density corners cached).
     */
    private static final class Island {
        final IslandLayout l;
        final PaddyIsland.Shape s;
        final int x0;
        final int z0;
        final int nx;
        final int nz;
        final boolean[] body;
        final double[] dist;
        /** Highest source block's y, highest rock's y, and whether a spill or fall is in the column; MIN for none. */
        final int[] water;
        final int[] ground;
        final boolean[] falls;
        final int yLow;
        final int yHigh;
        final Corners corners;
        final Set<Integer> levels = new HashSet<>();

        Island(IslandLayout l) {
            this.l = l;
            s = PaddyIsland.shape(l);
            long[] c = centre(l);
            int far = (int) Math.ceil(l.baseRadius * com.skylore.islands.worldgen.IslandLayout.MAX_SHAPE_SCALE) + 64;
            x0 = (int) c[0] - far;
            z0 = (int) c[1] - far;
            nx = 2 * far + 1;
            nz = 2 * far + 1;
            body = bodyOf(l, x0, z0, nx, nz);
            dist = distanceTransform(body, nx, nz);
            for (int b = 0; b <= s.terraces; b++) {
                levels.add(PaddyIsland.level(s, b));
            }
            yLow = l.altitude - 10;
            yHigh = (s.terraces > 0 ? PaddyIsland.level(s, 0) : l.altitude + 40) + s.drop + 8;
            int minX = Integer.MAX_VALUE;
            int minZ = Integer.MAX_VALUE;
            int maxX = Integer.MIN_VALUE;
            int maxZ = Integer.MIN_VALUE;
            for (int i = 0; i < nx; i++) {
                for (int k = 0; k < nz; k++) {
                    if (body[i * nz + k]) {
                        minX = Math.min(minX, x0 + i);
                        maxX = Math.max(maxX, x0 + i);
                        minZ = Math.min(minZ, z0 + k);
                        maxZ = Math.max(maxZ, z0 + k);
                    }
                }
            }
            corners = new Corners(minX - 8, minZ - 8, maxX + 8, maxZ + 8, yLow - 8, yHigh + 8);
            water = new int[nx * nz];
            ground = new int[nx * nz];
            falls = new boolean[nx * nz];
            java.util.Arrays.fill(water, Integer.MIN_VALUE);
            java.util.Arrays.fill(ground, Integer.MIN_VALUE);
            // Chunk by chunk, so the game's water cache fills each chunk once.
            for (int cx = Math.floorDiv(minX - 1, 16); cx <= Math.floorDiv(maxX + 1, 16); cx++) {
                for (int cz = Math.floorDiv(minZ - 1, 16); cz <= Math.floorDiv(maxZ + 1, 16); cz++) {
                    for (int x = cx * 16; x < cx * 16 + 16; x++) {
                        for (int z = cz * 16; z < cz * 16 + 16; z++) {
                            int at = index(x, z);
                            if (at < 0 || !nearBody(x, z)) {
                                continue;
                            }
                            for (int y = yHigh; y >= yLow; y--) {
                                int g = game(x, y, z);
                                if (g == RiverTest.SPILL || g == RiverTest.FALL) {
                                    falls[at] = true;
                                } else if (g == RiverTest.SOURCE) {
                                    water[at] = y;
                                    break;
                                } else if (g == RiverTest.STONE) {
                                    ground[at] = y;
                                    break;
                                }
                            }
                        }
                    }
                }
            }
        }

        int index(int x, int z) {
            int i = x - x0;
            int k = z - z0;
            return i < 0 || k < 0 || i >= nx || k >= nz ? -1 : i * nz + k;
        }

        boolean onBody(int x, int z) {
            int at = index(x, z);
            return at >= 0 && body[at];
        }

        /** On the body or beside it. */
        boolean nearBody(int x, int z) {
            return onBody(x, z) || onBody(x + 1, z) || onBody(x - 1, z) || onBody(x, z + 1) || onBody(x, z - 1);
        }

        double distAt(int x, int z) {
            int at = index(x, z);
            return at < 0 ? 0.0 : dist[at];
        }

        int waterAt(int x, int z) {
            int at = index(x, z);
            return at < 0 ? Integer.MIN_VALUE : water[at];
        }

        int groundAt(int x, int z) {
            int at = index(x, z);
            return at < 0 ? Integer.MIN_VALUE : ground[at];
        }

        boolean wet(int x, int z) {
            return waterAt(x, z) != Integer.MIN_VALUE;
        }

        /** What the game holds at a block, as {@link RiverTest#game} has it, with the density corners cached. */
        int game(int x, int y, int z) {
            switch (RiverTest.fill(x, y, z)) {
                case ChunkGenColumnCache.FILL_FLOOR:
                    return RiverTest.STONE;
                case ChunkGenColumnCache.FILL_FLUID:
                    return RiverTest.SOURCE;
                case ChunkGenColumnCache.FILL_SPILL:
                    return RiverTest.SPILL;
                case ChunkGenColumnCache.FILL_FALL:
                    return RiverTest.FALL;
                case ChunkGenColumnCache.FILL_AIR:
                    return RiverTest.AIR;
                default:
                    return corners.solid(x, y, z) ? RiverTest.STONE : RiverTest.AIR;
            }
        }

        /** The level a column stands for: its water's, or a block under its rock's top (a dyke's band). */
        int levelAt(int x, int z) {
            int w = waterAt(x, z);
            return w != Integer.MIN_VALUE ? w : groundAt(x, z) - 1;
        }

        /** The block the finished world holds at (x, y, z) before decoration: the game's, with the paint over rock. */
        BlockState block(int x, int y, int z) {
            int g = game(x, y, z);
            if (g == RiverTest.SOURCE) {
                return Blocks.WATER.defaultBlockState();
            }
            if (g == RiverTest.SPILL || g == RiverTest.FALL) {
                return Blocks.WATER.defaultBlockState();
            }
            if (g == RiverTest.AIR) {
                return Blocks.AIR.defaultBlockState();
            }
            PaddyIsland.Column col = PaddyIsland.paintColumn(l, x, z);
            BlockState paint = col == null ? null : col.blockAt(x, y, z);
            return paint != null ? paint : Blocks.STONE.defaultBlockState();
        }
    }

    private static Island island(IslandLayout l) {
        long key = com.skylore.islands.worldgen.IslandLayout.packedXZ(l.cellX, l.cellZ);
        return ISLANDS.computeIfAbsent(key, k -> new Island(l));
    }

    /**
     * The body of {@code l} over a box, as the terrain draws it and no other rock stands on it: normDist under 1, no
     * other island's body, satellite or islet over the column, and none of its own islets (past half its radius) or
     * satellites (past 1.1 of it), where the terrain draws them.
     */
    private static boolean[] bodyOf(IslandLayout l, int x0, int z0, int nx, int nz) {
        List<IslandLayout> others = new ArrayList<>();
        for (int i = -2; i <= 2; i++) {
            for (int k = -2; k <= 2; k++) {
                IslandLayout o = TerrainProbe.layoutOfCell(l.cellX + i, l.cellZ + k);
                if (o != null && o.archetype >= 0 && (i != 0 || k != 0)) {
                    others.add(o);
                }
            }
        }
        boolean[] out = new boolean[nx * nz];
        for (int i = 0; i < nx; i++) {
            for (int k = 0; k < nz; k++) {
                int x = x0 + i;
                int z = z0 + k;
                if (OutlineGrid.normAt(l, x, z) >= 1.0) {
                    continue;
                }
                double wx = x + com.skylore.islands.worldgen.IslandLayout.warpOffsetX(x, z);
                double wz = z + com.skylore.islands.worldgen.IslandLayout.warpOffsetZ(x, z);
                double r = Math.hypot(wx - l.centerX, wz - l.centerZ);
                boolean off = r >= 0.5 * l.baseRadius && com.skylore.islands.worldgen.IslandLayout.onIslet(l, wx, wz);
                if (!off && com.skylore.islands.worldgen.IslandLayout.hasSatellites(l) && r >= 1.1 * l.baseRadius) {
                    double[] sats = l.satellites;
                    for (int o = 0; o < sats.length; o += com.skylore.islands.worldgen.IslandLayout.SATELLITE_STRIDE) {
                        off |= Math.hypot(wx - sats[o], wz - sats[o + 1]) < sats[o + 2];
                    }
                }
                for (IslandLayout o : others) {
                    off |= com.skylore.islands.worldgen.IslandLayout.columnOnIslandOrExtra(o, wx, wz);
                }
                out[i * nz + k] = !off;
            }
        }
        return out;
    }

    /** Each column's exact block distance to the nearest column off the body (0 off it), by two squared passes. */
    private static double[] distanceTransform(boolean[] body, int nx, int nz) {
        double inf = 1e18;
        double[] g = new double[nx * nz];
        double[] f = new double[Math.max(nx, nz)];
        double[] d = new double[Math.max(nx, nz)];
        for (int i = 0; i < nx; i++) {
            for (int k = 0; k < nz; k++) {
                f[k] = body[i * nz + k] ? inf : 0.0;
            }
            squared(f, nz, d);
            for (int k = 0; k < nz; k++) {
                g[i * nz + k] = d[k];
            }
        }
        double[] out = new double[nx * nz];
        for (int k = 0; k < nz; k++) {
            for (int i = 0; i < nx; i++) {
                f[i] = g[i * nz + k];
            }
            squared(f, nx, d);
            for (int i = 0; i < nx; i++) {
                out[i * nz + k] = Math.sqrt(d[i]);
            }
        }
        return out;
    }

    /** The lower envelope of parabolas: d[q] = min over p of (q - p)^2 + f[p]. */
    private static void squared(double[] f, int n, double[] d) {
        int[] v = new int[n];
        double[] z = new double[n + 1];
        int k = 0;
        v[0] = 0;
        z[0] = Double.NEGATIVE_INFINITY;
        z[1] = Double.POSITIVE_INFINITY;
        for (int q = 1; q < n; q++) {
            double s = ((f[q] + q * (double) q) - (f[v[k]] + v[k] * (double) v[k])) / (2.0 * q - 2.0 * v[k]);
            while (s <= z[k]) {
                k--;
                s = ((f[q] + q * (double) q) - (f[v[k]] + v[k] * (double) v[k])) / (2.0 * q - 2.0 * v[k]);
            }
            k++;
            v[k] = q;
            z[k] = s;
            z[k + 1] = Double.POSITIVE_INFINITY;
        }
        k = 0;
        for (int q = 0; q < n; q++) {
            while (z[k + 1] < q) {
                k++;
            }
            d[q] = (q - v[k]) * (double) (q - v[k]) + f[v[k]];
        }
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

        int count() {
            return seen.size();
        }

        int checked() {
            return checked;
        }

        void assertNone() {
            List<String> shown = new ArrayList<>();
            String kind = "";
            for (String w : seen) {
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

    private static final int[][] SIDES = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};

    /** The columns holding the summit pond's water, joined into pieces (the columns that touch). */
    private static List<List<int[]>> ponds(Island w) {
        int top = PaddyIsland.level(w.s, 0);
        List<List<int[]>> out = new ArrayList<>();
        Set<Long> seen = new HashSet<>();
        for (int i = 0; i < w.nx; i++) {
            for (int k = 0; k < w.nz; k++) {
                int x = w.x0 + i;
                int z = w.z0 + k;
                if (w.waterAt(x, z) != top || !seen.add(BlockPos.asLong(x, 0, z))) {
                    continue;
                }
                List<int[]> piece = new ArrayList<>();
                ArrayDeque<int[]> queue = new ArrayDeque<>();
                queue.add(new int[] {x, z});
                while (!queue.isEmpty()) {
                    int[] c = queue.poll();
                    piece.add(c);
                    for (int[] d : SIDES) {
                        int ax = c[0] + d[0];
                        int az = c[1] + d[1];
                        if (w.waterAt(ax, az) == top && seen.add(BlockPos.asLong(ax, 0, az))) {
                            queue.add(new int[] {ax, az});
                        }
                    }
                }
                out.add(piece);
            }
        }
        return out;
    }

    /**
     * Walks outward from each summit pond: from the pond's column furthest along each of WALKS headings from its
     * deepest column, always to the side neighbour with the least distance in, until off the body.
     */
    private static List<List<int[]>> walks(Island w) {
        List<List<int[]>> out = new ArrayList<>();
        for (List<int[]> pond : ponds(w)) {
            int[] deep = pond.get(0);
            for (int[] c : pond) {
                if (w.distAt(c[0], c[1]) > w.distAt(deep[0], deep[1])) {
                    deep = c;
                }
            }
            Set<Long> starts = new HashSet<>();
            for (int h = 0; h < WALKS; h++) {
                double a = h * 2.0 * Math.PI / WALKS;
                int[] best = deep;
                double far = -1.0;
                for (int[] c : pond) {
                    double along = (c[0] - deep[0]) * Math.cos(a) + (c[1] - deep[1]) * Math.sin(a);
                    if (along > far) {
                        far = along;
                        best = c;
                    }
                }
                if (!starts.add(BlockPos.asLong(best[0], 0, best[1]))) {
                    continue;
                }
                List<int[]> walk = new ArrayList<>();
                int[] cur = best;
                while (w.distAt(cur[0], cur[1]) > 0.0) {
                    walk.add(cur);
                    int[] next = null;
                    for (int[] d : SIDES) {
                        int[] n = {cur[0] + d[0], cur[1] + d[1]};
                        if (next == null || w.distAt(n[0], n[1]) < w.distAt(next[0], next[1])) {
                            next = n;
                        }
                    }
                    cur = next;
                }
                out.add(walk);
            }
        }
        return out;
    }

    /** One band met along a walk: its level, its length straight across in blocks, and its water's columns. */
    private record Run(int level, double length, int water) {
    }

    /**
     * The runs of columns at one level along a walk, from the summit pond out to the run holding the last water, that
     * one ending a dyke's width past its last water: each column's level its water's, or a block under its rock's top.
     */
    private static List<Run> runs(Island w, List<int[]> walk) {
        int last = -1;
        for (int i = 0; i < walk.size(); i++) {
            if (w.wet(walk.get(i)[0], walk.get(i)[1])) {
                last = i;
            }
        }
        List<Run> out = new ArrayList<>();
        int i = 0;
        while (i <= last) {
            int level = w.levelAt(walk.get(i)[0], walk.get(i)[1]);
            int first = i;
            int water = 0;
            while (i < walk.size() && w.levelAt(walk.get(i)[0], walk.get(i)[1]) == level
                    && i <= last + (int) PaddyIsland.DYKE_W) {
                water += w.wet(walk.get(i)[0], walk.get(i)[1]) ? 1 : 0;
                i++;
            }
            int[] a = walk.get(first);
            int[] b = walk.get(i - 1);
            out.add(new Run(level, Math.hypot(b[0] - a[0], b[1] - a[1]) + 1.0, water));
        }
        return out;
    }

    // ---- tests ------------------------------------------------------------------------------------------------------

    /**
     * The grid's distance in, on every corner column of the body of every sampled paddy, is within DIST_SLACK of the
     * exact block distance to the nearest column off the body (found from normDist and the other islands' outlines by
     * an exact transform over the island's box); off the body it is never over 0.
     */
    @Test
    void distanceInIsRight() {
        Misses m = new Misses();
        double worst = 0.0;
        double deepest = 0.0;
        for (IslandLayout l : sample()) {
            Island w = island(l);
            OutlineGrid g = w.s.grid;
            for (int i = 0; i < w.nx; i++) {
                for (int k = 0; k < w.nz; k++) {
                    int x = w.x0 + i;
                    int z = w.z0 + k;
                    if ((x & 3) != 0 || (z & 3) != 0) {
                        continue;
                    }
                    double d = g.inDist(x, z);
                    if (w.body[i * w.nz + k]) {
                        double miss = Math.abs(d - w.dist[i * w.nz + k]);
                        worst = Math.max(worst, miss);
                        deepest = Math.max(deepest, w.dist[i * w.nz + k]);
                        m.check(miss <= DIST_SLACK, "distance " + d + " for " + w.dist[i * w.nz + k] + " at " + x
                                + "," + z + " on " + who(l));
                    } else {
                        m.check(d <= 0.0, "distance " + d + " off the body at " + x + "," + z + " on " + who(l));
                    }
                }
            }
        }
        System.out.printf("paddy distance in: worst miss %.2f blocks, deepest %.1f, over %d corners%n", worst, deepest,
                m.checked());
        m.assertNone();
    }

    /**
     * 3 to 13 terraces; the game's water stands at exactly the shape's levels, every one of them met; along the walks
     * the water levels only fall, by the island's drop at each dyke, through every level; the lowest 3 to 5 over the
     * altitude.
     */
    @Test
    void terracesStepDown() {
        Misses m = new Misses();
        List<Integer> walked = new ArrayList<>();
        for (IslandLayout l : sample()) {
            Island w = island(l);
            PaddyIsland.Shape s = w.s;
            String on = " on " + who(l);
            m.check(s.terraces >= PaddyIsland.FEWEST_BUILT && s.terraces <= PaddyIsland.MAX_TERRACES, "terraces" + on);
            Set<Integer> found = new HashSet<>();
            for (int at = 0; at < w.water.length; at++) {
                if (w.water[at] != Integer.MIN_VALUE) {
                    found.add(w.water[at]);
                }
            }
            m.check(found.equals(w.levels), "levels " + new java.util.TreeSet<>(found) + " for "
                    + new java.util.TreeSet<>(w.levels) + on);
            int lowest = PaddyIsland.level(s, s.terraces);
            m.check(lowest - l.altitude >= 3 && lowest - l.altitude <= 5, "lowest " + (lowest - l.altitude) + on);
            List<List<int[]>> walks = walks(w);
            m.check(!walks.isEmpty(), "no walk" + on);
            for (List<int[]> walk : walks) {
                int last = Integer.MAX_VALUE;
                int levels = 0;
                for (int[] c : walk) {
                    int y = w.waterAt(c[0], c[1]);
                    if (y == Integer.MIN_VALUE || y == last) {
                        continue;
                    }
                    m.check(last == Integer.MAX_VALUE || last - y == s.drop, "water " + y + " after " + last + " at "
                            + c[0] + "," + c[1] + on);
                    last = y;
                    levels++;
                }
                walked.add(levels);
                m.check(levels == s.terraces + 1, levels + " levels along the walk from " + walk.get(0)[0] + ","
                        + walk.get(0)[1] + on);
                m.check(last == lowest, "walk ends at " + last + on);
            }
        }
        System.out.println("paddy levels along the walks " + summary(walked));
        m.assertNone();
    }

    /**
     * Along the walks every terrace is at least 8 blocks across (straight from its first column to its last, plus one)
     * and holds at least 4 columns of water; the summit pond is not counted.
     */
    @Test
    void bandsAtLeastEightWide() {
        Misses m = new Misses();
        List<Double> widths = new ArrayList<>();
        List<Integer> waters = new ArrayList<>();
        for (IslandLayout l : sample()) {
            Island w = island(l);
            String on = " on " + who(l);
            int pond = PaddyIsland.level(w.s, 0);
            m.check(!walks(w).isEmpty(), "no walk" + on);
            for (List<int[]> walk : walks(w)) {
                String from = " on the walk from " + walk.get(0)[0] + "," + walk.get(0)[1] + on;
                for (Run r : runs(w, walk)) {
                    m.check(w.levels.contains(r.level()), "stray level " + r.level() + from);
                    if (r.level() == pond) {
                        continue;
                    }
                    widths.add(r.length());
                    waters.add(r.water());
                    m.check(r.length() >= 8.0, String.format("band %.2f across at %d", r.length(), r.level()) + from);
                    m.check(r.water() >= 4, "water " + r.water() + " long at " + r.level() + from);
                }
            }
        }
        System.out.printf("paddy bands along the walks: least %.2f, mean %.2f blocks across; water %s%n",
                widths.stream().mapToDouble(Double::doubleValue).min().orElse(0.0),
                widths.stream().mapToDouble(Double::doubleValue).average().orElse(0.0), summary(waters));
        m.assertNone();
    }

    /**
     * Every water column holds exactly one block of water (counted over the whole band the terraces use), at one of the
     * shape's levels, over a solid bed.
     */
    @Test
    void waterOneDeep() {
        Misses m = new Misses();
        for (IslandLayout l : sample()) {
            Island w = island(l);
            int columns = 0;
            for (int i = 0; i < w.nx; i++) {
                for (int k = 0; k < w.nz; k++) {
                    int top = w.water[i * w.nz + k];
                    if (top == Integer.MIN_VALUE) {
                        continue;
                    }
                    columns++;
                    int x = w.x0 + i;
                    int z = w.z0 + k;
                    String at = " at " + x + "," + top + "," + z + " on " + who(l);
                    m.check(w.levels.contains(top), "water at a stray level" + at);
                    m.check(w.game(x, top - 1, z) == RiverTest.STONE, "no bed under the water" + at);
                    int sources = 0;
                    for (int y = w.yLow; y <= w.yHigh; y++) {
                        sources += w.game(x, y, z) == RiverTest.SOURCE ? 1 : 0;
                    }
                    m.check(sources == 1, sources + " blocks of water" + at);
                }
            }
            m.check(columns > 1000, columns + " water columns on " + who(l));
        }
        m.assertNone();
    }

    /**
     * Every water block has water or rock beside it at its level, but for the one spill beside each notch; the rock
     * beside it tops out a block over it (its own dyke) or a drop and a block over it (the dyke of the band inside);
     * every column of rock beside water stands a block over the highest water beside it, or a drop more (the outer
     * column of a dyke, or dry ground, over the band below); along x and along z every run of rock between water of
     * two levels is at least 2 columns; and every column of rock beside water is rock from its top down past the band
     * below's bed.
     */
    @Test
    void dykesAllRound() {
        Misses m = new Misses();
        Map<Integer, Integer> across = new TreeMap<>();
        for (IslandLayout l : sample()) {
            Island w = island(l);
            PaddyIsland.Shape s = w.s;
            String on = " on " + who(l);
            int spills = 0;
            int lowest = PaddyIsland.level(s, s.terraces);
            for (int i = 0; i < w.nx; i++) {
                for (int k = 0; k < w.nz; k++) {
                    int x = w.x0 + i;
                    int z = w.z0 + k;
                    int top = w.water[i * w.nz + k];
                    if (top != Integer.MIN_VALUE) {
                        for (int[] d : SIDES) {
                            int g = w.game(x + d[0], top, z + d[1]);
                            spills += g == RiverTest.SPILL ? 1 : 0;
                            m.check(g == RiverTest.SOURCE || g == RiverTest.STONE || g == RiverTest.SPILL,
                                    "water beside " + g + " at " + x + "," + top + "," + z + on);
                            int over = w.groundAt(x + d[0], z + d[1]) - top;
                            m.check(g != RiverTest.STONE || w.wet(x + d[0], z + d[1]) || over == 1
                                    || over == s.drop + 1, "rock " + over + " over the water beside " + x + "," + top
                                    + "," + z + on);
                        }
                        continue;
                    }
                    int ground = w.ground[i * w.nz + k];
                    int held = Integer.MIN_VALUE;
                    for (int[] d : SIDES) {
                        held = Math.max(held, w.waterAt(x + d[0], z + d[1]));
                    }
                    if (held == Integer.MIN_VALUE || w.falls[i * w.nz + k]) {
                        continue;
                    }
                    m.check(ground - 1 == held || ground - 1 == held + s.drop, "dyke top " + ground
                            + " beside water at " + held + " at " + x + "," + z + on);
                    for (int y = ground; y >= held - s.drop - 1; y--) {
                        if (w.game(x, y, z) != RiverTest.STONE) {
                            m.check(false, "dyke open at " + x + "," + y + "," + z + on);
                            break;
                        }
                    }
                }
            }
            m.check(spills == PaddyIsland.notchSites(l).length / PaddyIsland.NOTCH_STRIDE, spills + " spills beside "
                    + "water for " + PaddyIsland.notchSites(l).length / PaddyIsland.NOTCH_STRIDE + " notches" + on);
            // Along x and along z, every run of rock between water of two levels is at least 2 columns, but from a
            // notch's own columns, whose water reaches through its dyke.
            Set<Integer> notches = notchColumns(w, l);
            for (int axis = 0; axis < 2; axis++) {
                for (int a = 0; a < (axis == 0 ? w.nz : w.nx); a++) {
                    int lastWater = Integer.MIN_VALUE;
                    int lastAt = -1;
                    int run = 0;
                    boolean whole = true;
                    for (int b = 0; b < (axis == 0 ? w.nx : w.nz); b++) {
                        int at = axis == 0 ? b * w.nz + a : a * w.nz + b;
                        int y = w.water[at];
                        if (y == Integer.MIN_VALUE) {
                            run++;
                            whole &= w.ground[at] != Integer.MIN_VALUE;
                            continue;
                        }
                        if (lastWater != Integer.MIN_VALUE && run > 0 && whole && y != lastWater
                                && !byNotch(w, notches, at) && !byNotch(w, notches, lastAt)) {
                            across.merge(Math.min(run, 9), 1, Integer::sum);
                            int x = w.x0 + (axis == 0 ? b : a);
                            int z = w.z0 + (axis == 0 ? a : b);
                            m.check(run >= 2, "dyke " + run + " across between " + lastWater + " and " + y + " at " + x
                                    + "," + z + on);
                        }
                        lastWater = y;
                        lastAt = at;
                        run = 0;
                        whole = true;
                    }
                }
            }
        }
        System.out.println("paddy rock runs between two levels along x and z, by columns (9: 9 or more) " + across);
        m.assertNone();
    }

    /**
     * True when column {@code at} of the island's box is one of a notch's own: its two columns through the dyke or the
     * fall's column past them.
     */
    private static boolean byNotch(Island w, Set<Integer> notchColumns, int at) {
        return notchColumns.contains(at);
    }

    /** The box indices of every notch's own columns, as {@link #byNotch} asks for them. */
    private static Set<Integer> notchColumns(Island w, IslandLayout l) {
        Set<Integer> out = new HashSet<>();
        int[] n = PaddyIsland.notchSites(l);
        for (int o = 0; o < n.length; o += PaddyIsland.NOTCH_STRIDE) {
            for (int a = 0; a <= 2; a++) {
                int at = w.index(n[o] + a * n[o + 2], n[o + 1] + a * n[o + 3]);
                if (at >= 0) {
                    out.add(at);
                }
            }
        }
        return out;
    }

    /**
     * Every notch: its two columns hold the upper band's water over rock, with rock either side, water before them; the
     * column past them spills at the upper level, falls 2 or 3 blocks and lands in the band below's water. No notch
     * on the lowest band.
     */
    @Test
    void notchesBetweenTerraces() {
        Misses m = new Misses();
        List<Integer> per = new ArrayList<>();
        for (IslandLayout l : sample()) {
            Island w = island(l);
            PaddyIsland.Shape s = w.s;
            int[] n = PaddyIsland.notchSites(l);
            per.add(n.length / PaddyIsland.NOTCH_STRIDE);
            for (int o = 0; o < n.length; o += PaddyIsland.NOTCH_STRIDE) {
                int x = n[o];
                int z = n[o + 1];
                int dx = n[o + 2];
                int dz = n[o + 3];
                int band = n[o + 4];
                String at = " at " + x + "," + z + " on " + who(l);
                m.check(band < s.terraces, "notch on the lowest band" + at);
                int upper = PaddyIsland.level(s, band);
                int lower = PaddyIsland.level(s, band + 1);
                m.check(upper - lower == 2 || upper - lower == 3, "fall " + (upper - lower) + at);
                m.check(w.game(x - dx, upper, z - dz) == RiverTest.SOURCE, "no water before the notch" + at);
                for (int a = 0; a < 2; a++) {
                    int cx = x + a * dx;
                    int cz = z + a * dz;
                    m.check(w.game(cx, upper, cz) == RiverTest.SOURCE, "notch dry" + at);
                    m.check(w.game(cx, upper - 1, cz) == RiverTest.STONE, "notch bed open" + at);
                    m.check(w.game(cx + dz, upper, cz + dx) == RiverTest.STONE
                            && w.game(cx - dz, upper, cz - dx) == RiverTest.STONE, "notch wider than a column" + at);
                }
                int fx = x + 2 * dx;
                int fz = z + 2 * dz;
                m.check(w.game(fx, upper, fz) == RiverTest.SPILL, "no spill past the notch" + at);
                for (int y = lower + 1; y < upper; y++) {
                    m.check(w.game(fx, y, fz) == RiverTest.FALL, "no fall at " + y + at);
                }
                m.check(w.game(fx, lower, fz) == RiverTest.SOURCE, "fall lands on no water" + at);
            }
        }
        System.out.println("paddy notches per island " + summary(per));
        m.assertNone();
    }

    /**
     * The game's water joined into pieces (columns of one level that touch): each piece above the lowest level has 1 or
     * 2 spills from its water, each landing in water a drop lower; the lowest pieces have none.
     */
    @Test
    void everyPieceDrains() {
        Misses m = new Misses();
        int split = 0;
        Map<Integer, Integer> spillsPer = new TreeMap<>();
        for (IslandLayout l : sample()) {
            Island w = island(l);
            PaddyIsland.Shape s = w.s;
            String on = " on " + who(l);
            int lowest = PaddyIsland.level(s, s.terraces);
            Set<Long> seen = new HashSet<>();
            Map<Integer, Integer> perLevel = new HashMap<>();
            for (int i = 0; i < w.nx; i++) {
                for (int k = 0; k < w.nz; k++) {
                    int x = w.x0 + i;
                    int z = w.z0 + k;
                    int level = w.waterAt(x, z);
                    if (level == Integer.MIN_VALUE || !seen.add(BlockPos.asLong(x, 0, z))) {
                        continue;
                    }
                    perLevel.merge(level, 1, Integer::sum);
                    Set<Long> spills = new HashSet<>();
                    ArrayDeque<int[]> queue = new ArrayDeque<>();
                    queue.add(new int[] {x, z});
                    while (!queue.isEmpty()) {
                        int[] c = queue.poll();
                        for (int[] d : SIDES) {
                            int ax = c[0] + d[0];
                            int az = c[1] + d[1];
                            if (w.game(ax, level, az) == RiverTest.SPILL) {
                                spills.add(BlockPos.asLong(ax, 0, az));
                                m.check(w.waterAt(ax, az) == level - s.drop, "spill lands at " + w.waterAt(ax, az)
                                        + " from " + level + " at " + ax + "," + az + on);
                            }
                            if (w.waterAt(ax, az) == level && seen.add(BlockPos.asLong(ax, 0, az))) {
                                queue.add(new int[] {ax, az});
                            }
                        }
                    }
                    spillsPer.merge(spills.size(), 1, Integer::sum);
                    if (level == lowest) {
                        m.check(spills.isEmpty(), spills.size() + " spills from the lowest terrace at " + x + "," + z
                                + on);
                    } else {
                        m.check(spills.size() >= 1 && spills.size() <= 2, spills.size() + " spills from the piece at "
                                + x + "," + level + "," + z + on);
                    }
                }
            }
            for (int c : perLevel.values()) {
                split += c > 1 ? 1 : 0;
            }
            m.check(perLevel.keySet().equals(w.levels), "pieces at " + perLevel.keySet() + on);
        }
        System.out.println("paddy pieces by spills " + spillsPer + "; levels in more than one piece " + split);
        m.assertNone();
    }

    private static final Map<Long, FluidSim.Problem> SETTLED = new HashMap<>();
    private static final Map<Long, List<int[]>> WET = new HashMap<>();

    /** Every wet block of the island in the game, before any tick. */
    private static List<int[]> wetBlocks(Island w) {
        long key = com.skylore.islands.worldgen.IslandLayout.packedXZ(w.l.cellX, w.l.cellZ);
        return WET.computeIfAbsent(key, q -> {
            List<int[]> out = new ArrayList<>();
            for (int i = 0; i < w.nx; i++) {
                for (int k = 0; k < w.nz; k++) {
                    if (w.water[i * w.nz + k] == Integer.MIN_VALUE && !w.falls[i * w.nz + k]) {
                        continue;
                    }
                    int x = w.x0 + i;
                    int z = w.z0 + k;
                    for (int y = w.yHigh; y >= w.yLow; y--) {
                        if (RiverTest.water(w.game(x, y, z))) {
                            out.add(new int[] {x, y, z});
                        }
                    }
                }
            }
            return out;
        });
    }

    /** The game's water ticks over the island, run once, with no block treated as a waterfall's. */
    private static FluidSim.Problem settle(Island w) {
        long key = com.skylore.islands.worldgen.IslandLayout.packedXZ(w.l.cellX, w.l.cellZ);
        return SETTLED.computeIfAbsent(key, q -> new FluidSim((x, y, z) -> switch (w.game(x, y, z)) {
            case RiverTest.STONE -> FluidSim.SOLID;
            case RiverTest.SOURCE -> FluidSim.SOURCE;
            case RiverTest.SPILL -> FluidSim.flowing(7, false);
            case RiverTest.FALL -> FluidSim.flowing(8, true);
            default -> FluidSim.AIR;
        }).run(wetBlocks(w), 20_000_000));
    }

    /**
     * The water ticks settle with every spill and fall a fixed point, though no block counts as a waterfall's; every
     * notch has its spill and fall; {@link IslandFeatures#isWaterfallBlock} is false on every wet block.
     */
    @Test
    void spillsFlowWithoutExemption() {
        Misses m = new Misses();
        for (IslandLayout l : sample()) {
            Island w = island(l);
            String on = " on " + who(l);
            FluidSim.Problem p = settle(w);
            m.check(p == null, p + on);
            int falls = 0;
            for (int[] b : wetBlocks(w)) {
                m.check(!IslandFeatures.isWaterfallBlock(b[0], b[1], b[2]), "waterfall block at " + b[0] + "," + b[1]
                        + "," + b[2] + on);
                falls += w.game(b[0], b[1], b[2]) == RiverTest.SPILL ? 1 : 0;
            }
            m.check(falls == PaddyIsland.notchSites(l).length / PaddyIsland.NOTCH_STRIDE, falls + " spills" + on);
        }
        m.assertNone();
    }

    /**
     * After the ticks settle no block is wet that the game did not lay wet, and every wet block is on the island's own
     * columns, inside the rim (within the grid's slack).
     */
    @Test
    void waterContained() {
        Misses m = new Misses();
        int blocks = 0;
        for (IslandLayout l : sample()) {
            Island w = island(l);
            String on = " on " + who(l);
            FluidSim.Problem p = settle(w);
            m.check(p == null || !p.isLeak(), p + on);
            m.check(wetBlocks(w).size() > 1000, wetBlocks(w).size() + " wet blocks" + on);
            for (int[] b : wetBlocks(w)) {
                blocks++;
                String at = " at " + b[0] + "," + b[1] + "," + b[2] + on;
                m.check(own(l, b[0], b[2]), "wet off the island" + at);
                m.check(w.distAt(b[0], b[2]) >= PaddyIsland.RIM_IN - DIST_SLACK, "wet on the rim" + at);
            }
        }
        System.out.println("paddy wet blocks over the sample " + blocks);
        m.assertNone();
    }

    /**
     * Each terrace's outer edge (its dyke's columns beside the band below's water) follows its designed contour: the
     * distance in of every edge column, less the unwobbled contour, is within the wobble's reach and the grid's slack;
     * and over every edge with at least EDGE_LEAST columns, that offset tracks the wobble the shape designed at the
     * column ({@link PaddyIsland#wobble}): correlation at least WOBBLE_CORRELATION, and once their mean gap is taken
     * off (the edge column lies up to a block inside the contour), the offset is within WOBBLE_ERROR of it on average.
     */
    @Test
    void contoursWobble() {
        Misses m = new Misses();
        List<Double> correlations = new ArrayList<>();
        List<Double> errors = new ArrayList<>();
        double sx = 0;
        double sy = 0;
        double sxx = 0;
        double syy = 0;
        double sxy = 0;
        int pooled = 0;
        for (IslandLayout l : sample()) {
            Island w = island(l);
            PaddyIsland.Shape s = w.s;
            String on = " on " + who(l);
            for (int band = 0; band < s.terraces; band++) {
                int level = PaddyIsland.level(s, band);
                int below = PaddyIsland.level(s, band + 1);
                double contour = PaddyIsland.RIM_IN + (s.terraces - band) * (double) s.width;
                List<double[]> pairs = new ArrayList<>();
                for (int i = 0; i < w.nx; i++) {
                    for (int k = 0; k < w.nz; k++) {
                        int x = w.x0 + i;
                        int z = w.z0 + k;
                        if (w.water[i * w.nz + k] != Integer.MIN_VALUE || w.ground[i * w.nz + k] != level + 1
                                || w.dist[i * w.nz + k] < PaddyIsland.RIM_IN) {
                            continue;
                        }
                        boolean edge = false;
                        for (int[] d : SIDES) {
                            edge |= w.waterAt(x + d[0], z + d[1]) == below;
                        }
                        if (!edge) {
                            continue;
                        }
                        double dev = w.distAt(x, z) - contour;
                        m.check(Math.abs(dev) <= s.amp + DIST_SLACK + 1.0, "edge " + dev + " off its contour at " + x
                                + "," + z + on);
                        pairs.add(new double[] {PaddyIsland.wobble(s, x, z), dev});
                    }
                }
                if (pairs.size() < EDGE_LEAST) {
                    continue;
                }
                double[] fit = correlate(pairs);
                correlations.add(fit[0]);
                errors.add(fit[1]);
                m.check(fit[0] >= WOBBLE_CORRELATION && fit[1] <= WOBBLE_ERROR, String.format(
                        "edge of band %d: correlation %.2f, error %.2f over %d columns", band, fit[0], fit[1],
                        pairs.size()) + on);
                for (double[] p : pairs) {
                    sx += p[0];
                    sy += p[1];
                    sxx += p[0] * p[0];
                    syy += p[1] * p[1];
                    sxy += p[0] * p[1];
                    pooled++;
                }
            }
        }
        double r = (pooled * sxy - sx * sy) / Math.sqrt((pooled * sxx - sx * sx) * (pooled * syy - sy * sy));
        System.out.printf("paddy edges against the designed wobble: %d edges, correlation least %.2f mean %.2f pooled"
                + " %.2f; error most %.2f mean %.2f blocks%n", correlations.size(),
                correlations.stream().mapToDouble(Double::doubleValue).min().orElse(0.0),
                correlations.stream().mapToDouble(Double::doubleValue).average().orElse(0.0), r,
                errors.stream().mapToDouble(Double::doubleValue).max().orElse(0.0),
                errors.stream().mapToDouble(Double::doubleValue).average().orElse(0.0));
        m.check(correlations.size() > 50, correlations.size() + " edges measured");
        m.assertNone();
    }

    /**
     * Pearson correlation of the pairs' second values on their first, and the mean absolute gap between them once
     * the mean gap is taken off.
     */
    private static double[] correlate(List<double[]> pairs) {
        double n = pairs.size();
        double sx = 0;
        double sy = 0;
        for (double[] p : pairs) {
            sx += p[0];
            sy += p[1];
        }
        double mx = sx / n;
        double my = sy / n;
        double cxy = 0;
        double cxx = 0;
        double cyy = 0;
        double err = 0;
        for (double[] p : pairs) {
            cxy += (p[0] - mx) * (p[1] - my);
            cxx += (p[0] - mx) * (p[0] - mx);
            cyy += (p[1] - my) * (p[1] - my);
            err += Math.abs((p[1] - my) - (p[0] - mx));
        }
        return new double[] {cxy / Math.sqrt(cxx * cyy), err / n};
    }

    /** Edges with fewer columns than this (a small summit pond's ring) are too short to meet the wobble. */
    private static final int EDGE_LEAST = 150;
    /** The least correlation, and the most mean gap in blocks, between an edge's offset and the designed wobble. */
    private static final double WOBBLE_CORRELATION = 0.65;
    private static final double WOBBLE_ERROR = 0.3;

    /** 40 to 60 percent of the beds clay, the rest mud or dirt; every dyke's top grass over two of dirt. */
    @Test
    void clayBeds() {
        Misses m = new Misses();
        int clay = 0;
        int beds = 0;
        for (IslandLayout l : sample()) {
            Island w = island(l);
            String on = " on " + who(l);
            int here = 0;
            int bedsHere = 0;
            for (int i = 0; i < w.nx; i++) {
                for (int k = 0; k < w.nz; k++) {
                    int x = w.x0 + i;
                    int z = w.z0 + k;
                    int top = w.water[i * w.nz + k];
                    if (top != Integer.MIN_VALUE) {
                        BlockState bed = w.block(x, top - 1, z);
                        bedsHere++;
                        here += bed.is(Blocks.CLAY) ? 1 : 0;
                        m.check(bed.is(Blocks.CLAY) || bed.is(Blocks.MUD) || bed.is(Blocks.DIRT), "bed " + bed + " at "
                                + x + "," + z + on);
                        continue;
                    }
                    int ground = w.ground[i * w.nz + k];
                    boolean dyke = false;
                    for (int[] d : SIDES) {
                        dyke |= w.waterAt(x + d[0], z + d[1]) == ground - 1;
                    }
                    if (dyke && !w.falls[i * w.nz + k]) {
                        boolean grass = w.block(x, ground, z).is(Blocks.GRASS_BLOCK);
                        boolean dirt = w.block(x, ground - 1, z).is(Blocks.DIRT)
                                && w.block(x, ground - 2, z).is(Blocks.DIRT);
                        m.check(grass && dirt, "dyke not grass over dirt at " + x + "," + z + on);
                    }
                }
            }
            double share = here / (double) Math.max(1, bedsHere);
            m.check(share >= 0.4 && share <= 0.6, String.format("clay on %.2f of the beds", share) + on);
            clay += here;
            beds += bedsHere;
        }
        System.out.printf("paddy beds: %d, clay %.3f%n", beds, clay / (double) Math.max(1, beds));
        m.assertNone();
    }

    /**
     * 30 to 60 sugar canes, each in the top block of a dyke column beside its band's water, standing on dirt with that
     * water beside it (vanilla's rule for cane); 20 to 40 lily pads, each in the open block over a column's water
     * (vanilla's rule for a lily pad); every site on the island's own columns, no two on one block.
     */
    @Test
    void plantsBesideWater() {
        Misses m = new Misses();
        List<Integer> canes = new ArrayList<>();
        List<Integer> lilies = new ArrayList<>();
        for (IslandLayout l : sample()) {
            Island w = island(l);
            String on = " on " + who(l);
            int[] sites = PaddyIsland.plantSites(l);
            int cane = 0;
            int lily = 0;
            Set<Long> blocks = new HashSet<>();
            for (int i = 0; i < sites.length; i += PaddyIsland.SITE_STRIDE) {
                int x = sites[i];
                int y = sites[i + 1];
                int z = sites[i + 2];
                String at = " at " + x + "," + y + "," + z + on;
                m.check(blocks.add(BlockPos.asLong(x, y, z)), "two sites on one block" + at);
                m.check(own(l, x, z), "site off the island" + at);
                if (sites[i + 3] == PaddyIsland.CANE) {
                    cane++;
                    BlockState under = w.block(x, y - 1, z);
                    boolean beside = false;
                    for (int[] d : SIDES) {
                        beside |= w.game(x + d[0], y - 1, z + d[1]) == RiverTest.SOURCE;
                    }
                    m.check(w.waterAt(x, z) == Integer.MIN_VALUE && w.groundAt(x, z) == y, "cane off a dyke top" + at);
                    m.check(under.is(Blocks.DIRT) && beside, "cane would not stand" + at);
                    m.check(w.game(x, y + 1, z) == RiverTest.AIR, "no room over the cane" + at);
                } else {
                    lily++;
                    m.check(w.game(x, y - 1, z) == RiverTest.SOURCE && w.game(x, y, z) == RiverTest.AIR,
                            "lily pad off the water" + at);
                }
            }
            canes.add(cane);
            lilies.add(lily);
            m.check(cane >= 30 && cane <= 60, cane + " canes" + on);
            m.check(lily >= 20 && lily <= 40, lily + " lily pads" + on);
        }
        System.out.println("paddy sugar cane " + summary(canes) + "; lily pads " + summary(lilies));
        m.assertNone();
    }

    /** Every column the terraces give a water column, and every side neighbour of one, is the island's own. */
    @Test
    void waterworksOnIslandColumns() {
        Misses m = new Misses();
        for (IslandLayout l : sample()) {
            Island w = island(l);
            for (int i = 0; i < w.nx; i++) {
                for (int k = 0; k < w.nz; k++) {
                    int x = w.x0 + i;
                    int z = w.z0 + k;
                    if (PaddyIsland.waterColumn(l, x, z) == null) {
                        continue;
                    }
                    boolean all = own(l, x, z);
                    for (int[] d : SIDES) {
                        all &= own(l, x + d[0], z + d[1]);
                    }
                    m.check(all, "water column by another island's at " + x + "," + z + " on " + who(l));
                }
            }
        }
        m.assertNone();
    }

    /** No block over Y 304 or the band over the altitude, none under the band's lowest 12. */
    @Test
    void bodyInBand() {
        for (IslandLayout l : sample().subList(0, 5)) {
            long[] c = centre(l);
            int reach = (int) (l.baseRadius * com.skylore.islands.worldgen.IslandLayout.MAX_SHAPE_SCALE) + 32;
            int floor = l.altitude - com.skylore.islands.worldgen.IslandLayout.Y_PAD_BELOW;
            int ceiling = l.altitude + com.skylore.islands.worldgen.IslandLayout.Y_PAD_ABOVE;
            int top = Integer.MIN_VALUE;
            int bottom = Integer.MAX_VALUE;
            for (int x = (int) c[0] - reach; x <= c[0] + reach; x += 11) {
                for (int z = (int) c[1] - reach; z <= c[1] + reach; z += 11) {
                    if (OutlineGrid.normAt(l, x, z) >= 1.0) {
                        continue;
                    }
                    for (int y = Math.min(TerrainProbe.MAX_Y - 1, ceiling + 8); y > l.altitude; y--) {
                        if (TerrainProbe.solid(x, y, z)) {
                            top = Math.max(top, y);
                            break;
                        }
                    }
                    for (int y = Math.max(TerrainProbe.MIN_Y, floor - 4); y < l.altitude; y++) {
                        if (TerrainProbe.solid(x, y, z)) {
                            bottom = Math.min(bottom, y);
                            break;
                        }
                    }
                }
            }
            assertTrue(top <= 304 && top <= ceiling - 10, "top " + top + " on " + who(l));
            assertTrue(bottom >= Math.max(TerrainProbe.MIN_Y, floor + 12), "bottom " + bottom + " on " + who(l));
            assertTrue(top > l.altitude && bottom < l.altitude, "no body measured on " + who(l));
        }
    }

    /**
     * The terraces' paint depends on the position alone: the same whatever order the columns are asked in, and the same
     * from a shape built afresh, cold, as from the one the test built.
     */
    @Test
    void paintIsPerBlock() {
        for (IslandLayout l : sample().subList(0, 3)) {
            PaddyIsland.Shape s = PaddyIsland.shape(l);
            long[] c = centre(l);
            int reach = (int) (l.baseRadius * com.skylore.islands.worldgen.IslandLayout.MAX_SHAPE_SCALE);
            Map<Long, BlockState> first = new HashMap<>();
            for (int pass = 0; pass < 2; pass++) {
                int checked = 0;
                for (int x = (int) c[0] - reach; x <= c[0] + reach; x += 3) {
                    for (int z = (int) c[1] - reach; z <= c[1] + reach; z += 3) {
                        PaddyIsland.Column col = PaddyIsland.paintColumn(l, x, z);
                        if (col == null) {
                            continue;
                        }
                        for (int y = col.bottomY(); y <= col.topY(); y++) {
                            BlockState b = col.blockAt(x, y, z);
                            PaddyIsland.Column other = PaddyIsland.paintColumn(l, x + 1, z - 2);
                            if (other != null) {
                                other.blockAt(x + 1, y + 1, z - 2);
                            }
                            assertEquals(b, PaddyIsland.paintColumn(l, x, z).blockAt(x, y, z), x + "," + y + "," + z);
                            long key = BlockPos.asLong(x, y, z);
                            if (pass == 0) {
                                first.put(key, b);
                            } else {
                                assertEquals(first.get(key), b, "rebuilt shape paints " + x + "," + y + "," + z);
                            }
                            checked += b != null ? 1 : 0;
                        }
                    }
                }
                assertTrue(checked > 300, "checked " + checked);
                for (IslandLayout o : paddies()) {
                    o.typeShape = null;
                }
                PaddyIsland.forgetShapes();
                assertTrue(PaddyIsland.shape(l) != s, "shape not built again");
            }
        }
    }

    /** The kept shape stays small (the distance grid and short lists, no per-block arrays), on the biggest ones too. */
    @Test
    void shapeStaysSmall() {
        long most = 0;
        long worst = 0;
        long total = 0;
        for (IslandLayout l : paddies()) {
            l.typeShape = null;
        }
        PaddyIsland.forgetShapes();
        PaddyIsland.retainedBytes(paddies().get(0));
        for (IslandLayout l : paddies()) {
            l.typeShape = null;
        }
        PaddyIsland.forgetShapes();
        for (IslandLayout l : paddies()) {
            long start = System.nanoTime();
            long bytes = PaddyIsland.retainedBytes(l);
            long took = System.nanoTime() - start;
            worst = Math.max(worst, took);
            total += took;
            most = Math.max(most, bytes);
        }
        long largest = 0;
        List<IslandLayout> big = AtollIslandTest.largestIslands(155, 160);
        for (IslandLayout l : big) {
            largest = Math.max(largest, new PaddyIsland.Shape(l).retainedBytes());
        }
        System.out.printf("paddy shapes: %d islands, mean build %.2f ms, worst %.2f ms, most kept %d bytes; %d of"
                + " radius 155 to 160, most kept %d bytes%n", paddies().size(), total / 1e6 / paddies().size(),
                worst / 1e6, most, big.size(), largest);
        assertTrue(most < 64 * 1024 && largest < 64 * 1024, "kept shape " + most + " and " + largest + " bytes");
        assertTrue(big.size() >= 10, "islands of radius 155 to 160 " + big.size());
        assertFalse(paddies().isEmpty());
    }

    /**
     * Over every paddy in the test area: the terraces built are none or 3 to 13, never more than {@link
     * PaddyIsland#terraces} asks, the summit never over {@link PaddyIsland#summit}. Prints the pieces made dry for want
     * of a notch ({@link #everyPieceDrains} checks the water itself) and pins how many got 5 or more, 4, 3 and none.
     */
    @Test
    void terraceCountsOverEveryPaddy() {
        Misses m = new Misses();
        int[] counts = new int[4];
        int fewer = 0;
        Map<Integer, Integer> built = new TreeMap<>();
        Map<Integer, Integer> shortBy = new TreeMap<>();
        Map<Integer, Integer> widths = new TreeMap<>();
        int pieces = 0;
        int split = 0;
        int dry = 0;
        int madeDry = 0;
        int notches = 0;
        for (IslandLayout l : paddies()) {
            PaddyIsland.Shape s = PaddyIsland.shape(l);
            String on = " on " + who(l);
            int n = s.terraces;
            counts[n >= 5 ? 0 : n == 4 ? 1 : n == 3 ? 2 : 3]++;
            m.check(n == 0 || n >= PaddyIsland.FEWEST_BUILT && n <= PaddyIsland.terraces(l), "terraces" + on);
            fewer += n < PaddyIsland.terraces(l) ? 1 : 0;
            built.merge(n, 1, Integer::sum);
            shortBy.merge(PaddyIsland.terraces(l) - n, 1, Integer::sum);
            if (n == 0) {
                long[] c = centre(l);
                m.check(PaddyIsland.waterColumn(l, (int) c[0], (int) c[1]) == null, "water without terraces" + on);
                continue;
            }
            m.check(PaddyIsland.level(s, 0) - l.altitude <= PaddyIsland.summit(l), "summit" + on);
            widths.merge(s.width, 1, Integer::sum);
            pieces += s.wetPieces;
            split += s.splitBands > 0 ? 1 : 0;
            dry += s.dryPieces;
            // A piece no notch fits is made dry ground rather than left holding water, so these count dry pieces.
            madeDry += s.undrained;
            notches += s.notches.length / PaddyIsland.NOTCH_STRIDE;
        }
        System.out.printf("paddy terraces over %d islands: 5+ %d, 4 %d, 3 %d, none %d; fewer than asked %d (built %s,"
                + " short of the ask by %s); widths %s;"
                + " pieces with water %d, islands with a band in pieces %d, dry pieces %d, made dry for want of a notch %d,"
                + " notches %d%n",
                paddies().size(), counts[0], counts[1], counts[2], counts[3], fewer, built, shortBy, widths, pieces,
                split, dry, madeDry, notches);
        m.assertNone();
        // The fit's choices on this seed, pinned so a change to it cannot quietly drop terraces.
        assertEquals(List.of(63, 7, 5, 0), java.util.Arrays.stream(counts).boxed().toList(), "5+, 4, 3, none");
    }

    /**
     * Drops every kept paddy shape (on the test's layouts, the terrain's and the shared builds), warms the other sample
     * islands' column and water caches, then has the game's water cache build {@code l}'s shape again while it fills
     * the chunk over column (px, pz) (or, where that cache already held it, the uncached water it fills from).
     */
    private static void rebuildInsideWaterFill(IslandLayout l, int px, int pz) {
        for (IslandLayout o : paddies()) {
            o.typeShape = null;
        }
        com.skylore.islands.worldgen.IslandLayout.layoutContaining(px, pz).typeShape = null;
        TerrainProbe.layoutOfCell(l.cellX, l.cellZ).typeShape = null;
        PaddyIsland.forgetShapes();
        for (IslandLayout o : sample()) {
            if (o != l) {
                long[] c = centre(o);
                IslandWater.waterColumnAt((int) c[0], (int) c[1]);
                TerrainProbe.corner((int) c[0], o.altitude, (int) c[1]);
            }
        }
        ChunkGenColumnCache.ensureFor(px + 4096, pz);
        ChunkGenColumnCache.ensureFor(px, pz);
        IslandLayout filled = com.skylore.islands.worldgen.IslandLayout.layoutContaining(px, pz);
        if (filled.typeShape == null) {
            IslandWater.computeWaterColumnUncached(px, pz, SkyloreConfig.cellSize(),
                    SkyloreConfig.minIslandAltitude(), SkyloreConfig.maxIslandAltitude(),
                    SkyloreConfig.minIslandRadius(), SkyloreConfig.maxIslandRadius());
        }
        l.typeShape = null;
    }

    /** Every column's part and paint over the island's box, chunk by chunk, forwards or backwards, and the sites. */
    private static Map<String, Object> sweep(IslandLayout l, boolean forwards) {
        long[] c = centre(l);
        int reach = (int) (l.baseRadius * com.skylore.islands.worldgen.IslandLayout.MAX_SHAPE_SCALE);
        int x0 = (int) (c[0] - reach) >> 4;
        int x1 = (int) (c[0] + reach) >> 4;
        int z0 = (int) (c[1] - reach) >> 4;
        int z1 = (int) (c[1] + reach) >> 4;
        Map<String, Object> out = new HashMap<>();
        int[] sites = PaddyIsland.plantSites(l);
        for (int i = 0; i <= x1 - x0; i++) {
            for (int k = 0; k <= z1 - z0; k++) {
                int chx = forwards ? x0 + i : x1 - i;
                int chz = forwards ? z0 + k : z1 - k;
                for (int x = chx << 4; x < (chx << 4) + 16; x++) {
                    for (int z = chz << 4; z < (chz << 4) + 16; z++) {
                        int part = PaddyIsland.part(l, x, z);
                        if (part == PaddyIsland.NONE) {
                            continue;
                        }
                        PaddyIsland.Column col = PaddyIsland.paintColumn(l, x, z);
                        StringBuilder b = new StringBuilder().append(part).append(PaddyIsland.band(l, x, z));
                        for (int y = col.bottomY(); y <= col.topY(); y++) {
                            b.append(col.blockAt(x, y, z));
                        }
                        out.put(x + "," + z, b.toString());
                    }
                }
                for (int q = 0; q < sites.length; q += PaddyIsland.SITE_STRIDE) {
                    if (sites[q] >> 4 == chx && sites[q + 2] >> 4 == chz) {
                        out.put("site " + sites[q] + "," + sites[q + 1] + "," + sites[q + 2], sites[q + 3]);
                    }
                }
            }
        }
        return out;
    }

    /**
     * The terraces, notches and plants come out the same from a shape built in the test and from one built afresh
     * inside the game's water cache filling a chunk on the terraces, after other islands' caches were warmed, swept
     * chunk by chunk the other way round.
     */
    @Test
    void sameWhateverChunkOrder() {
        Misses m = new Misses();
        for (IslandLayout l : sample()) {
            String on = " on " + who(l);
            PaddyIsland.Shape s = PaddyIsland.shape(l);
            int[] n = PaddyIsland.notchSites(l);
            int[] sites = PaddyIsland.plantSites(l);
            Map<String, Object> forward = sweep(l, true);
            int px = n.length > 0 ? n[0] : sites[0];
            int pz = n.length > 0 ? n[1] : sites[2];
            rebuildInsideWaterFill(l, px, pz);
            IslandLayout filled = com.skylore.islands.worldgen.IslandLayout.layoutContaining(px, pz);
            m.check(filled.typeShape instanceof PaddyIsland.Shape, "shape not built by the water" + on);
            m.check(PaddyIsland.shape(l) != s, "shape not built again" + on);
            Map<String, Object> back = sweep(l, false);
            m.check(!forward.isEmpty() && forward.equals(back), "terraces differ" + on);
            m.check(java.util.Arrays.equals(n, PaddyIsland.notchSites(l)), "notches differ" + on);
            m.check(java.util.Arrays.equals(sites, PaddyIsland.plantSites(l)), "plants differ" + on);
        }
        m.assertNone();
    }

    /**
     * Trees are kept off every column of the terraces (water, dykes, notches, the summit pond) and allowed on the rim
     * outside them.
     */
    @Test
    void noTreesOnTheTerraces() {
        Misses m = new Misses();
        for (IslandLayout l : sample()) {
            Island w = island(l);
            String on = " on " + who(l);
            int rim = 0;
            for (int i = 0; i < w.nx; i += 2) {
                for (int k = 0; k < w.nz; k += 2) {
                    int x = w.x0 + i;
                    int z = w.z0 + k;
                    if (!w.body[i * w.nz + k]) {
                        continue;
                    }
                    if (w.water[i * w.nz + k] != Integer.MIN_VALUE || w.levels.contains(w.ground[i * w.nz + k] - 1)
                            && w.dist[i * w.nz + k] >= PaddyIsland.RIM_IN + DIST_SLACK) {
                        m.check(IslandType.treelessAt(x, z), "tree allowed on the terraces at " + x + "," + z + on);
                    } else if (w.dist[i * w.nz + k] < PaddyIsland.RIM_IN - DIST_SLACK && own(l, x, z)) {
                        rim++;
                        m.check(!IslandType.treelessAt(x, z), "tree kept off the rim at " + x + "," + z + on);
                    }
                }
            }
            m.check(rim > 50, "rim columns " + rim + on);
        }
        m.assertNone();
    }
}
