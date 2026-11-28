package com.skylore.islands.worldgen;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.skylore.islands.config.SkyloreConfig;
import com.skylore.islands.worldgen.density.CellularIslandDensityFunction.IslandLayout;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.VineBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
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

class ArchwayIslandTest {
    private static final int HALF = 100;
    /** Archways the block-level tests walk, spread over the radius range. */
    private static final int SAMPLE = 10;
    /** The gap is 16 to 24 wide at the lobes' tops, and never under MIN_GAP at any depth. */
    private static final int GAP_MIN = 16;
    private static final int GAP_MAX = 24;
    private static final int MIN_GAP = 12;
    /** The lobes' surface under the arch's strip stays within LEVEL_SLACK over altitude + lobeTop. */
    private static final int LEVEL_SLACK = 2;
    /** The strip either side of the arch's line the level test walks. */
    private static final int STRIP = 6;
    /** Each lobe holds at least this share of the body's columns. */
    private static final double LOBE_SHARE = 0.3;
    /**
     * A group of ground columns under this share of them is a crumb of the rim's noise, not a lobe: on the sample, two
     * islands have rim crumbs of 1 to 45 columns (at a stride of 2) far from the gap, nearly at the outline.
     */
    private static final double CRUMB = 0.01;
    /** Each foot buries at least FOOT_BLOCKS of its blocks at or under the terrain's surface. */
    private static final int FOOT_BLOCKS = 20;
    /** Each end of the span stands at least FOOT_BACK back from the gap's edge at block level. */
    private static final int FOOT_BACK = 14;
    /** The crown's underside stands at least CLEARANCE over altitude + lobeTop. */
    private static final int CLEARANCE = 7;
    /** Air under the arch reaches at least PAST blocks past each of the gap's edges. */
    private static final int PAST = 6;
    /** Air over the walk. */
    private static final int HEADROOM = 3;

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

    private static List<IslandLayout> archwayCache;
    private static List<IslandLayout> sampleCache;
    private static final Map<Long, Grid> GRIDS = new HashMap<>();

    /** Every archway in the test area, found once for the class. */
    private static List<IslandLayout> archways() {
        if (archwayCache != null) {
            return archwayCache;
        }
        List<IslandLayout> out = new ArrayList<>();
        TerrainProbe.findLayout(l -> {
            if (IslandType.isArchway(l)) {
                out.add(l);
            }
            return false;
        }, HALF);
        archwayCache = out;
        return out;
    }

    private static List<IslandLayout> sample() {
        if (sampleCache != null) {
            return sampleCache;
        }
        List<IslandLayout> all = new ArrayList<>(archways());
        assertTrue(all.size() >= SAMPLE, "archways " + all.size());
        all.sort((a, b) -> Integer.compare(a.baseRadius, b.baseRadius));
        List<IslandLayout> out = new ArrayList<>();
        for (int i = 0; i < SAMPLE; i++) {
            out.add(all.get(i * (all.size() - 1) / (SAMPLE - 1)));
        }
        sampleCache = out;
        return out;
    }

    private static String who(IslandLayout l) {
        return "cell " + l.cellX + "," + l.cellZ + " radius " + l.baseRadius + " span " + ArchwayIsland.archSpan(l);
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

    // ---- the arch's frame ----------------------------------------------------------------------------------------

    /** The column at u blocks across the gap from its axis and w along it from the arch's middle. */
    private static int[] column(IslandLayout l, double u, double w) {
        ArchwayIsland.Shape s = ArchwayIsland.shape(l);
        double along = s.offset + w;
        return new int[] {(int) Math.round(s.cx + s.px * u + s.ax * along),
                (int) Math.round(s.cz + s.pz * u + s.az * along)};
    }

    /** The column t blocks along the gap's axis from the centre column. */
    private static int[] axis(IslandLayout l, double t) {
        ArchwayIsland.Shape s = ArchwayIsland.shape(l);
        return new int[] {(int) Math.round(s.cx + s.ax * t), (int) Math.round(s.cz + s.az * t)};
    }

    /** Blocks across the gap from its axis at column (x, z), signed. */
    private static double across(IslandLayout l, int x, int z) {
        ArchwayIsland.Shape s = ArchwayIsland.shape(l);
        return (x - s.cx) * s.px + (z - s.cz) * s.pz;
    }

    /** Blocks along the gap's axis from the arch's middle at column (x, z), signed. */
    private static double along(IslandLayout l, int x, int z) {
        ArchwayIsland.Shape s = ArchwayIsland.shape(l);
        return (x - s.cx) * s.ax + (z - s.cz) * s.az - s.offset;
    }

    /** The arch's blocks, by packed position. */
    private static Map<Long, BlockState> archBlocks(IslandLayout l) {
        int[] box = ArchwayIsland.archBox(l);
        Map<Long, BlockState> out = new HashMap<>();
        for (int x = box[0]; x <= box[3]; x++) {
            for (int z = box[2]; z <= box[5]; z++) {
                for (int y = box[1]; y <= box[4]; y++) {
                    BlockState b = ArchwayIsland.archBlock(l, x, y, z);
                    if (b != null) {
                        out.put(BlockPos.asLong(x, y, z), b);
                    }
                }
            }
        }
        return out;
    }

    /** The arch's highest and lowest block in column (x, z), or null where it has none. */
    private static int[] archSpan(IslandLayout l, int x, int z) {
        int[] box = ArchwayIsland.archBox(l);
        int hi = Integer.MIN_VALUE;
        int lo = Integer.MAX_VALUE;
        for (int y = box[1]; y <= box[4]; y++) {
            if (ArchwayIsland.archBlock(l, x, y, z) != null) {
                hi = Math.max(hi, y);
                lo = Math.min(lo, y);
            }
        }
        return hi == Integer.MIN_VALUE ? null : new int[] {hi, lo};
    }

    private static boolean solid(IslandLayout l, Grid g, int x, int y, int z) {
        return ArchwayIsland.archBlock(l, x, y, z) != null || g.solid(x, y, z);
    }

    /**
     * Blocks out from the gap's axis to its edge at block level on the side {@code side} of axis column (x, z), along
     * the arch's line: the first column, stepping from the axis, with terrain between lowY and highY. -1 when none is
     * met within {@code limit}, or when the opening passes over a column past the island's outline (open sky round the
     * rim, not the gap).
     */
    private static int edgeFrom(IslandLayout l, Grid g, int x, int z, int side, int lowY, int highY, int limit) {
        ArchwayIsland.Shape s = ArchwayIsland.shape(l);
        for (int j = 1; j <= limit; j++) {
            int px = (int) Math.round(x + s.px * j * side);
            int pz = (int) Math.round(z + s.pz * j * side);
            if (normDist(l, px, pz) >= 1.0) {
                return -1;
            }
            int top = g.rockTop(px, pz, highY);
            if (top != Integer.MIN_VALUE && top >= lowY) {
                return j;
            }
        }
        return -1;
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

        /** Highest solid y of the column at or under {@code from}, or Integer.MIN_VALUE. */
        int rockTop(int x, int z, int from) {
            for (int y = Math.min(from, topY()); y >= y0; y--) {
                if (solid(x, y, z)) {
                    return y;
                }
            }
            return Integer.MIN_VALUE;
        }

        /** Highest solid y of the column. */
        int surfaceY(int x, int z) {
            return rockTop(x, z, topY());
        }

        private static double lerp(double t, double a, double b) {
            return a + t * (b - a);
        }
    }

    private static Grid grid(IslandLayout l) {
        long key = com.skylore.islands.worldgen.IslandLayout.packedXZ(l.cellX, l.cellZ);
        Grid g = GRIDS.get(key);
        if (g == null) {
            long[] c = centre(l);
            int reach = (int) (l.baseRadius * com.skylore.islands.worldgen.IslandLayout.MAX_SHAPE_SCALE) + 24;
            g = new Grid((int) c[0] - reach, (int) c[1] - reach, (int) c[0] + reach, (int) c[1] + reach,
                    l.altitude - com.skylore.islands.worldgen.IslandLayout.Y_PAD_BELOW,
                    l.altitude + com.skylore.islands.worldgen.IslandLayout.Y_PAD_ABOVE);
            GRIDS.put(key, g);
        }
        return g;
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

    // ---- tests -----------------------------------------------------------------------------------------------------

    /**
     * The gap cuts straight through: at points every 8 blocks along its axis with normDist under 0.9 the column is open
     * from the band's top to its floor, and across the arch's line the gap is 16 to 24 wide at the lobes' tops and at
     * least 12 at every depth where both its walls stand.
     */
    @Test
    void gapCutsThrough() {
        Misses m = new Misses();
        List<Integer> tops = new ArrayList<>();
        List<Integer> least = new ArrayList<>();
        for (IslandLayout l : sample()) {
            Grid g = grid(l);
            String on = " on " + who(l);
            int floor = l.altitude - com.skylore.islands.worldgen.IslandLayout.Y_PAD_BELOW;
            int ceiling = l.altitude + com.skylore.islands.worldgen.IslandLayout.Y_PAD_ABOVE;
            int lobeTop = l.altitude + ArchwayIsland.lobeTop(l);
            int points = 0;
            int reach = (int) (l.baseRadius * com.skylore.islands.worldgen.IslandLayout.MAX_SHAPE_SCALE);
            for (int t = -reach; t <= reach; t += 8) {
                int[] p = axis(l, t);
                if (normDist(l, p[0], p[1]) >= 0.9 || !own(l, p[0], p[1])) {
                    continue;
                }
                points++;
                String at = " at " + p[0] + "," + p[1] + on;
                int rock = g.rockTop(p[0], p[1], ceiling);
                m.check(rock == Integer.MIN_VALUE || rock < floor, "rock at " + rock + " in the gap" + at);
                // The walls either side: the lobes' tops, the lower of the two first columns with ground.
                int a = edgeFrom(l, g, p[0], p[1], 1, floor, ceiling, 40);
                int b = edgeFrom(l, g, p[0], p[1], -1, floor, ceiling, 40);
                if (a < 0 || b < 0) {
                    continue;
                }
                int[] wa = {(int) Math.round(p[0] + ArchwayIsland.shape(l).px * a),
                        (int) Math.round(p[1] + ArchwayIsland.shape(l).pz * a)};
                int[] wb = {(int) Math.round(p[0] - ArchwayIsland.shape(l).px * b),
                        (int) Math.round(p[1] - ArchwayIsland.shape(l).pz * b)};
                int top = Math.min(Math.min(g.surfaceY(wa[0], wa[1]), g.surfaceY(wb[0], wb[1])), lobeTop);
                int y = top - 1;
                int ea = edgeFrom(l, g, p[0], p[1], 1, y, y, 40);
                int eb = edgeFrom(l, g, p[0], p[1], -1, y, y, 40);
                if (ea > 0 && eb > 0) {
                    int width = ea + eb - 1;
                    tops.add(width);
                    m.check(width >= GAP_MIN && width <= GAP_MAX, "gap " + width + " wide at the top " + y + at);
                }
                int narrowest = Integer.MAX_VALUE;
                for (int d = top; d >= floor; d--) {
                    int da = edgeFrom(l, g, p[0], p[1], 1, d, d, 30);
                    int db = edgeFrom(l, g, p[0], p[1], -1, d, d, 30);
                    if (da > 0 && db > 0) {
                        narrowest = Math.min(narrowest, da + db - 1);
                    }
                }
                if (narrowest != Integer.MAX_VALUE) {
                    least.add(narrowest);
                    m.check(narrowest >= MIN_GAP, "gap " + narrowest + " wide at its narrowest" + at);
                }
            }
            m.check(points >= 6, "gap points " + points + on);
        }
        System.out.println("archway gap at the lobes' tops " + summary(tops) + "; narrowest " + summary(least));
        m.assertNone();
    }

    /**
     * Two lobes: a flood over the body columns with solid within 3 of their designed top gives exactly two groups, each
     * at least 30% of those columns, besides crumbs of the rim under CRUMB of them.
     */
    @Test
    void twoLobes() {
        Misses m = new Misses();
        List<Integer> shares = new ArrayList<>();
        int stride = 2;
        for (IslandLayout l : sample()) {
            Grid g = grid(l);
            Set<Long> ground = new HashSet<>();
            int lobeTop = ArchwayIsland.lobeTop(l);
            forBody(l, stride, (x, z) -> {
                if (!own(l, x, z)) {
                    return;
                }
                int top = l.altitude + (int) Math.floor(Math.min(SpireIsland.plainTopAt(l, x, z), lobeTop + 0.5));
                for (int y = top - 3; y <= top + 3; y++) {
                    if (g.solid(x, y, z)) {
                        ground.add(com.skylore.islands.worldgen.IslandLayout.packedXZ(x, z));
                        return;
                    }
                }
            });
            List<Integer> groups = new ArrayList<>();
            Set<Long> seen = new HashSet<>();
            for (long start : ground) {
                if (!seen.add(start)) {
                    continue;
                }
                int size = 0;
                ArrayDeque<Long> queue = new ArrayDeque<>();
                queue.add(start);
                while (!queue.isEmpty()) {
                    long p = queue.poll();
                    size++;
                    int x = (int) (p >> 32);
                    int z = (int) p;
                    for (int[] d : new int[][] {{stride, 0}, {-stride, 0}, {0, stride}, {0, -stride}}) {
                        long q = com.skylore.islands.worldgen.IslandLayout.packedXZ(x + d[0], z + d[1]);
                        if (ground.contains(q) && seen.add(q)) {
                            queue.add(q);
                        }
                    }
                }
                groups.add(size);
            }
            groups.sort((a, b) -> b - a);
            int lobes = 0;
            for (int size : groups) {
                lobes += size >= CRUMB * ground.size() ? 1 : 0;
            }
            m.check(lobes == 2, "groups " + groups + " on " + who(l));
            for (int i = 0; i < Math.min(2, groups.size()); i++) {
                int share = 100 * groups.get(i) / Math.max(1, ground.size());
                shares.add(share);
                m.check(share >= 100 * LOBE_SHARE, "lobe holds " + share + "% on " + who(l));
            }
        }
        System.out.println("archway lobe share, percent " + summary(shares));
        m.assertNone();
    }

    /**
     * One stone arch spans the gap: its blocks are one 6-connected piece with blocks over ground on both lobes; its span
     * at block level (where its top is at or over the lobes' table) is 56 to 96, its rise within 1 of a quarter of
     * that; at mid-span it is 7 to 9 wide and 5 or 6 thick.
     */
    @Test
    void archSpansTheGap() {
        Misses m = new Misses();
        List<Integer> spans = new ArrayList<>();
        for (IslandLayout l : sample()) {
            Grid g = grid(l);
            String on = " on " + who(l);
            Map<Long, BlockState> blocks = archBlocks(l);
            m.check(!blocks.isEmpty(), "no arch" + on);
            if (blocks.isEmpty()) {
                continue;
            }
            Set<Long> seen = new HashSet<>();
            ArrayDeque<Long> queue = new ArrayDeque<>();
            long first = blocks.keySet().iterator().next();
            seen.add(first);
            queue.add(first);
            while (!queue.isEmpty()) {
                long p = queue.poll();
                BlockPos at = BlockPos.of(p);
                for (Direction d : Direction.values()) {
                    long q = at.relative(d).asLong();
                    if (blocks.containsKey(q) && seen.add(q)) {
                        queue.add(q);
                    }
                }
            }
            m.check(seen.size() == blocks.size(), "arch in pieces: " + seen.size() + " of " + blocks.size() + on);
            boolean[] sides = new boolean[2];
            for (long p : blocks.keySet()) {
                BlockPos at = BlockPos.of(p);
                int surface = g.surfaceY(at.getX(), at.getZ());
                if (surface != Integer.MIN_VALUE && at.getY() <= surface) {
                    sides[across(l, at.getX(), at.getZ()) < 0 ? 0 : 1] = true;
                }
            }
            m.check(sides[0] && sides[1], "arch not on both lobes" + on);
            int lobeTop = l.altitude + ArchwayIsland.lobeTop(l);
            int[] crown = ArchwayIsland.crownTop(l);
            // Out from the crown along the centreline, while the top stands at or over the table.
            int[] reach = new int[2];
            for (int side = 0; side < 2; side++) {
                int sign = side == 0 ? -1 : 1;
                for (int u = 0; u < 80; u++) {
                    int[] c = column(l, sign * u, 0);
                    int[] col = archSpan(l, c[0], c[1]);
                    if (col == null || col[0] < lobeTop) {
                        break;
                    }
                    reach[side] = u;
                }
            }
            int span = reach[0] + reach[1];
            spans.add(span);
            m.check(span >= 56 && span <= 96, "span " + span + on);
            int rise = crown[1] - lobeTop;
            m.check(Math.abs(rise - span / 4.0) <= 1.0, "rise " + rise + " for span " + span + on);
            // Width across the gap's axis at mid-span, over the arch's columns within a block of the centreline.
            double lo = Double.MAX_VALUE;
            double hi = -Double.MAX_VALUE;
            for (long p : blocks.keySet()) {
                BlockPos at = BlockPos.of(p);
                double u = across(l, at.getX(), at.getZ()) - across(l, crown[0], crown[2]);
                if (Math.abs(u) <= 1.0) {
                    double w = along(l, at.getX(), at.getZ());
                    lo = Math.min(lo, w);
                    hi = Math.max(hi, w);
                }
            }
            int width = (int) Math.floor(hi - lo + 1e-9) + 1;
            m.check(width >= 7 && width <= 9, "width " + width + " at mid-span" + on);
            int[] col = archSpan(l, crown[0], crown[2]);
            int thick = col == null ? 0 : col[0] - col[1] + 1;
            m.check(thick >= 5 && thick <= 6, "thickness " + thick + " at mid-span" + on);
            m.check(col != null && col[0] == crown[1], "crown top " + crown[1] + " is not the top" + on);
        }
        System.out.println("archway spans at block level " + summary(spans));
        m.assertNone();
    }

    /** The lobes' surface on columns within STRIP blocks of the arch's line stays within LEVEL_SLACK over the table. */
    @Test
    void lobesLevelUnderTheArch() {
        Misses m = new Misses();
        List<Integer> over = new ArrayList<>();
        for (IslandLayout l : sample()) {
            Grid g = grid(l);
            int table = l.altitude + ArchwayIsland.lobeTop(l);
            int[] most = {Integer.MIN_VALUE};
            int[] seen = new int[1];
            forBody(l, 1, (x, z) -> {
                if (Math.abs(along(l, x, z)) > STRIP || !own(l, x, z)) {
                    return;
                }
                int top = g.surfaceY(x, z);
                if (top == Integer.MIN_VALUE) {
                    return;
                }
                seen[0]++;
                most[0] = Math.max(most[0], top - table);
                m.check(top <= table + LEVEL_SLACK, "lobe at " + top + " over the table " + table + " at " + x + "," + z
                        + " on " + who(l));
            });
            over.add(most[0]);
            m.check(seen[0] > 100, "strip columns " + seen[0] + " on " + who(l));
        }
        System.out.println("archway lobes under the arch, highest over the table " + summary(over));
        m.assertNone();
    }

    /**
     * Each foot stands on its lobe: at least FOOT_BLOCKS of its blocks at or under the terrain's surface; each end of the
     * span is at least FOOT_BACK blocks back from the gap's edge at block level.
     */
    @Test
    void feetStandOnTheLobes() {
        Misses m = new Misses();
        List<Integer> backs = new ArrayList<>();
        List<Integer> buried = new ArrayList<>();
        for (IslandLayout l : sample()) {
            Grid g = grid(l);
            String on = " on " + who(l);
            int span = ArchwayIsland.archSpan(l);
            int[] count = new int[2];
            for (Map.Entry<Long, BlockState> e : archBlocks(l).entrySet()) {
                BlockPos at = BlockPos.of(e.getKey());
                double u = across(l, at.getX(), at.getZ());
                if (Math.abs(u) < span / 2.0 - ArchwayIsland.FOOT_IN) {
                    continue;
                }
                int surface = g.surfaceY(at.getX(), at.getZ());
                if (surface != Integer.MIN_VALUE && at.getY() <= surface) {
                    count[u < 0 ? 0 : 1]++;
                }
            }
            for (int side = 0; side < 2; side++) {
                buried.add(count[side]);
                m.check(count[side] >= FOOT_BLOCKS, "foot buries " + count[side] + on);
                int sign = side == 0 ? -1 : 1;
                int[] end = column(l, sign * span / 2.0, 0);
                // Back towards the axis to the first column with no rock at all: the gap.
                int back = -1;
                for (int j = 0; j < span; j++) {
                    int[] c = column(l, sign * (span / 2.0 - j), 0);
                    if (g.surfaceY(c[0], c[1]) == Integer.MIN_VALUE) {
                        back = j;
                        break;
                    }
                }
                backs.add(back);
                m.check(back >= FOOT_BACK, "end " + back + " back from the gap's edge at " + end[0] + "," + end[1] + on);
            }
        }
        System.out.println("archway feet: blocks buried " + summary(buried) + "; ends back from the gap " + summary(backs));
        m.assertNone();
    }

    /**
     * The arch's top is a walkable stair: along the centreline from foot to foot, a column at a time, the top block's y
     * changes by at most 1, with HEADROOM open blocks over it (the cache on the crown apart).
     */
    @Test
    void archWalkable() {
        Misses m = new Misses();
        for (IslandLayout l : sample()) {
            Grid g = grid(l);
            String on = " on " + who(l);
            int span = ArchwayIsland.archSpan(l);
            int[] crown = ArchwayIsland.crownTop(l);
            List<int[]> path = new ArrayList<>();
            for (double u = -span / 2.0; u <= span / 2.0; u += 0.25) {
                int[] c = column(l, u, 0);
                if (!path.isEmpty()) {
                    int[] last = path.get(path.size() - 1);
                    if (last[0] == c[0] && last[1] == c[1]) {
                        continue;
                    }
                    if (last[0] != c[0] && last[1] != c[1]) {
                        // A diagonal move: through the side column nearer the centreline, a walker's way.
                        int[] a = {c[0], last[1]};
                        int[] b = {last[0], c[1]};
                        path.add(Math.abs(along(l, a[0], a[1])) <= Math.abs(along(l, b[0], b[1])) ? a : b);
                    }
                }
                path.add(c);
            }
            int lastTop = Integer.MIN_VALUE;
            for (int[] c : path) {
                int[] col = archSpan(l, c[0], c[1]);
                String at = " at " + c[0] + "," + c[1] + on;
                m.check(col != null, "no arch on the walk" + at);
                if (col == null) {
                    continue;
                }
                int top = Math.max(col[0], g.surfaceY(c[0], c[1]));
                if (lastTop != Integer.MIN_VALUE) {
                    m.check(Math.abs(top - lastTop) <= 1, "step of " + (top - lastTop) + at);
                }
                lastTop = top;
                boolean cache = c[0] == crown[0] && c[1] == crown[2];
                for (int y = top + (cache ? 2 : 1); y <= top + HEADROOM; y++) {
                    m.refute(solid(l, g, c[0], y, c[1]), "no headroom at " + y + at);
                }
            }
        }
        m.assertNone();
    }

    /**
     * The crown stands clear: its underside at least CLEARANCE over altitude + lobeTop; air under the arch across the
     * whole gap and at least PAST blocks past each of its edges, on the centreline and along both of the arch's sides.
     */
    @Test
    void crownClearOfTheLobes() {
        Misses m = new Misses();
        List<Integer> clear = new ArrayList<>();
        for (IslandLayout l : sample()) {
            Grid g = grid(l);
            String on = " on " + who(l);
            int table = l.altitude + ArchwayIsland.lobeTop(l);
            int[] crown = ArchwayIsland.crownTop(l);
            int[] col = archSpan(l, crown[0], crown[2]);
            int under = col == null ? Integer.MIN_VALUE : col[1] - table;
            clear.add(under);
            m.check(under >= CLEARANCE, "crown's underside " + under + " over the table" + on);
            double half = ArchwayIsland.shape(l).archHalf;
            // A block in from each side, so a probe's rounding to its column stays under the arch.
            for (double w : new double[] {1.0 - half, 0.0, half - 1.0}) {
                for (int side = -1; side <= 1; side += 2) {
                    // The gap's edge at block level along this row: the first column out from the axis with any rock.
                    int edge = -1;
                    for (int u = 0; u < 60 && edge < 0; u++) {
                        int[] c = column(l, side * u, w);
                        if (g.surfaceY(c[0], c[1]) != Integer.MIN_VALUE) {
                            edge = u;
                        }
                    }
                    m.check(edge > 0, "no gap edge along the arch" + on);
                    for (int u = 0; u <= edge + PAST - 1; u++) {
                        int[] c = column(l, side * u, w);
                        int[] a = archSpan(l, c[0], c[1]);
                        String at = " at " + c[0] + "," + c[1] + on;
                        m.check(a != null, "no arch over the gap" + at);
                        if (a != null) {
                            m.refute(g.solid(c[0], a[1] - 1, c[1]), "no air under the arch at " + (a[1] - 1) + at);
                        }
                    }
                }
            }
        }
        System.out.println("archway crown underside over the table " + summary(clear));
        m.assertNone();
    }

    /** Every column the arch or a vine stands on is the archway's own. */
    @Test
    void archOnIslandColumns() {
        Misses m = new Misses();
        for (IslandLayout l : sample()) {
            Set<Long> columns = new HashSet<>();
            for (long p : archBlocks(l).keySet()) {
                BlockPos at = BlockPos.of(p);
                columns.add(com.skylore.islands.worldgen.IslandLayout.packedXZ(at.getX(), at.getZ()));
            }
            int[] vines = ArchwayIsland.vineSites(l);
            for (int i = 0; i < vines.length; i += ArchwayIsland.VINE_STRIDE) {
                columns.add(com.skylore.islands.worldgen.IslandLayout.packedXZ(vines[i], vines[i + 2]));
            }
            for (long c : columns) {
                int x = (int) (c >> 32);
                int z = (int) c;
                m.check(own(l, x, z), "arch off the island at " + x + "," + z + " on " + who(l));
            }
        }
        m.assertNone();
    }

    /**
     * Every chunk the arch's box touches, those wholly in the gap included, is decorated: it has a column band holding
     * the arch's blocks in it, and the archway among the typed islands near it.
     */
    @Test
    void archChunksAreDecorated() {
        Misses m = new Misses();
        int inGap = 0;
        int chunks = 0;
        for (IslandLayout l : sample()) {
            Map<Long, int[]> extent = new HashMap<>();
            for (long p : archBlocks(l).keySet()) {
                BlockPos at = BlockPos.of(p);
                long key = com.skylore.islands.worldgen.IslandLayout.packedXZ(at.getX() >> 4, at.getZ() >> 4);
                int[] e = extent.computeIfAbsent(key, k -> new int[] {Integer.MAX_VALUE, Integer.MIN_VALUE});
                e[0] = Math.min(e[0], at.getY());
                e[1] = Math.max(e[1], at.getY());
            }
            for (Map.Entry<Long, int[]> e : extent.entrySet()) {
                int chx = (int) (e.getKey() >> 32);
                int chz = (int) (long) e.getKey();
                chunks++;
                boolean gap = true;
                for (int x = chx << 4; x < (chx << 4) + 16 && gap; x++) {
                    for (int z = chz << 4; z < (chz << 4) + 16 && gap; z++) {
                        gap = ArchwayIsland.gapEdge(l, x, z) < 0.0;
                    }
                }
                inGap += gap ? 1 : 0;
                String at = " in chunk " + chx + "," + chz + " on " + who(l);
                int[] band = com.skylore.islands.worldgen.IslandLayout.sampleIslandYBand(chx, chz);
                m.check(band != null && band[0] <= e.getValue()[0] && band[1] >= e.getValue()[1], "band "
                        + (band == null ? "none" : band[0] + ".." + band[1]) + " for the arch's " + e.getValue()[0] + ".."
                        + e.getValue()[1] + at);
                m.check((IslandType.typesNearChunk(chx, chz) & 1 << IslandType.ARCHWAY) != 0, "not typed near" + at);
            }
        }
        System.out.println("archway chunks under the arch " + chunks + ", wholly in the gap " + inGap);
        assertTrue(inGap > 0, "no chunk wholly in a gap on the sample");
        m.assertNone();
    }

    /** Sweeping the arch's box chunk by chunk in two orders, other islands asked in between, gives the same blocks. */
    @Test
    void archSameWhateverChunkOrder() {
        Misses m = new Misses();
        for (IslandLayout l : sample()) {
            Map<Long, BlockState> forward = archBlocks(l);
            int[] box = ArchwayIsland.archBox(l);
            Map<Long, BlockState> back = new HashMap<>();
            for (int chx = box[3] >> 4; chx >= box[0] >> 4; chx--) {
                for (int chz = box[5] >> 4; chz >= box[2] >> 4; chz--) {
                    for (IslandLayout o : sample()) {
                        ArchwayIsland.archBlock(o, chx << 4, box[1], chz << 4);
                    }
                    for (int x = Math.min(box[3], (chx << 4) + 15); x >= Math.max(box[0], chx << 4); x--) {
                        for (int z = Math.min(box[5], (chz << 4) + 15); z >= Math.max(box[2], chz << 4); z--) {
                            for (int y = box[4]; y >= box[1]; y--) {
                                BlockState b = ArchwayIsland.archBlock(l, x, y, z);
                                if (b != null) {
                                    back.put(BlockPos.asLong(x, y, z), b);
                                }
                            }
                        }
                    }
                }
            }
            m.check(!forward.isEmpty() && forward.equals(back), "arch differs by chunk order on " + who(l));
        }
        m.assertNone();
    }

    /**
     * One cache, on the crown: the arch's highest block, at mid-span, with open air over it; the table is
     * {@code chests/archway_cache}.
     */
    @Test
    void oneCacheOnTheCrown() throws Exception {
        Misses m = new Misses();
        assertEquals("skylore_islands:chests/archway_cache", SkyCaches.ARCHWAY_CACHE_LOOT.location().toString());
        for (IslandLayout l : sample()) {
            Grid g = grid(l);
            int[] crown = ArchwayIsland.crownTop(l);
            assertEquals(3, crown.length, who(l));
            String at = " at " + crown[0] + "," + crown[1] + "," + crown[2] + " on " + who(l);
            m.check(own(l, crown[0], crown[2]), "cache off the island" + at);
            m.check(ArchwayIsland.archBlock(l, crown[0], crown[1], crown[2]) != null, "no arch under the cache" + at);
            int highest = Integer.MIN_VALUE;
            for (long p : archBlocks(l).keySet()) {
                highest = Math.max(highest, BlockPos.of(p).getY());
            }
            m.check(crown[1] == highest, "crown " + crown[1] + " under the arch's highest " + highest + at);
            m.check(Math.abs(across(l, crown[0], crown[2])) <= 1.0, "cache off mid-span" + at);
            for (int y = crown[1] + 1; y <= crown[1] + 4; y++) {
                m.refute(solid(l, g, crown[0], y, crown[2]), "rock over the cache at " + y + at);
            }
        }
        try (InputStream in = ArchwayIslandTest.class.getResourceAsStream(
                "/data/skylore_islands/loot_table/chests/archway_cache.json")) {
            assertNotNull(in);
            JsonObject root = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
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
     * 6 to 14 vine runs, 3 to 10 long, each hanging beside the arch under the crown, over open air: every vine in a run
     * stays where it is put, its one face backed by rock or by the same face on the vine over it.
     */
    @Test
    void vinesHangUnderTheCrown() {
        Misses m = new Misses();
        List<Integer> runs = new ArrayList<>();
        List<Integer> lengths = new ArrayList<>();
        for (IslandLayout l : sample()) {
            Grid g = grid(l);
            String on = " on " + who(l);
            int[] v = ArchwayIsland.vineSites(l);
            int n = v.length / ArchwayIsland.VINE_STRIDE;
            runs.add(n);
            m.check(n >= 6 && n <= 14, "vine runs " + n + on);
            Map<Long, BlockState> vines = new HashMap<>();
            for (int i = 0; i < v.length; i += ArchwayIsland.VINE_STRIDE) {
                lengths.add(v[i + 4]);
                m.check(v[i + 4] >= 3 && v[i + 4] <= 10, "run " + v[i + 4] + " long" + on);
                m.check(Math.abs(across(l, v[i], v[i + 2])) < ArchwayIsland.archSpan(l) / 4.0, "run far from the crown"
                        + on);
                for (int k = 0; k < v[i + 4]; k++) {
                    vines.put(BlockPos.asLong(v[i], v[i + 1] - k, v[i + 2]), ArchwayIsland.vine(v[i + 3]));
                }
            }
            BlockGetter world = new BlockGetter() {
                @Override
                public BlockEntity getBlockEntity(BlockPos pos) {
                    return null;
                }

                @Override
                public BlockState getBlockState(BlockPos pos) {
                    BlockState b = vines.get(pos.asLong());
                    if (b == null) {
                        b = ArchwayIsland.archBlock(l, pos.getX(), pos.getY(), pos.getZ());
                    }
                    if (b == null) {
                        b = g.solid(pos.getX(), pos.getY(), pos.getZ()) ? Blocks.STONE.defaultBlockState()
                                : Blocks.AIR.defaultBlockState();
                    }
                    return b;
                }

                @Override
                public FluidState getFluidState(BlockPos pos) {
                    return Fluids.EMPTY.defaultFluidState();
                }

                @Override
                public int getHeight() {
                    return TerrainProbe.MAX_Y - TerrainProbe.MIN_Y;
                }

                @Override
                public int getMinBuildHeight() {
                    return TerrainProbe.MIN_Y;
                }
            };
            for (Map.Entry<Long, BlockState> e : vines.entrySet()) {
                BlockPos pos = BlockPos.of(e.getKey());
                String at = " at " + pos.getX() + "," + pos.getY() + "," + pos.getZ() + on;
                m.check(ArchwayIsland.archBlock(l, pos.getX(), pos.getY(), pos.getZ()) == null
                        && !g.solid(pos.getX(), pos.getY(), pos.getZ()), "vine not in air" + at);
                BlockState vine = e.getValue();
                m.refute(vine.getValue(VineBlock.UP), "vine on its top face" + at);
                int faces = 0;
                boolean held = false;
                for (Direction d : Direction.Plane.HORIZONTAL) {
                    if (!vine.getValue(VineBlock.getPropertyForFace(d))) {
                        continue;
                    }
                    faces++;
                    BlockState above = world.getBlockState(pos.above());
                    held = VineBlock.isAcceptableNeighbour(world, pos.relative(d), d)
                            || above.is(Blocks.VINE) && above.getValue(VineBlock.getPropertyForFace(d));
                }
                m.check(faces == 1 && held, "vine would fall" + at);
            }
            for (int i = 0; i < v.length; i += ArchwayIsland.VINE_STRIDE) {
                Direction d = Direction.from2DDataValue(v[i + 3]);
                BlockPos top = new BlockPos(v[i], v[i + 1], v[i + 2]);
                BlockPos back = top.relative(d);
                m.check(ArchwayIsland.archBlock(l, back.getX(), back.getY(), back.getZ()) != null,
                        "run not hung from the arch at " + top + on);
            }
        }
        System.out.println("archway vine runs " + summary(runs) + "; lengths " + summary(lengths));
        m.assertNone();
    }

    /**
     * Trees stay off the arch's columns, and are allowed on the lobes 6 blocks out from its sides and 6 past the 3
     * columns kept clear round each end.
     */
    @Test
    void noTreesOnTheArch() {
        Misses m = new Misses();
        for (IslandLayout l : sample()) {
            String on = " on " + who(l);
            Set<Long> columns = new HashSet<>();
            for (long p : archBlocks(l).keySet()) {
                BlockPos at = BlockPos.of(p);
                columns.add(com.skylore.islands.worldgen.IslandLayout.packedXZ(at.getX(), at.getZ()));
            }
            for (long c : columns) {
                int x = (int) (c >> 32);
                int z = (int) c;
                m.check(IslandType.treelessAt(x, z), "tree allowed on the arch at " + x + "," + z + on);
            }
            ArchwayIsland.Shape s = ArchwayIsland.shape(l);
            double out = s.archHalf + 6;
            int span = ArchwayIsland.archSpan(l);
            int seen = 0;
            for (int u = -span / 2 - ArchwayIsland.FOOT_OUT; u <= span / 2 + ArchwayIsland.FOOT_OUT; u++) {
                for (double w : new double[] {-out - 0.5, out + 0.5}) {
                    int[] c = column(l, u, w);
                    if (ArchwayIsland.gapEdge(l, c[0], c[1]) < 0.0 || !own(l, c[0], c[1])) {
                        continue;
                    }
                    seen++;
                    m.refute(IslandType.treelessAt(c[0], c[1]), "tree kept off beside the arch at " + c[0] + "," + c[1]
                            + on);
                }
            }
            for (int sign = -1; sign <= 1; sign += 2) {
                int[] c = column(l, sign * (span / 2.0 + s.runOut[sign < 0 ? 0 : 1] + 3 + 6.5), 0);
                if (own(l, c[0], c[1])) {
                    m.refute(IslandType.treelessAt(c[0], c[1]), "tree kept off past the foot at " + c[0] + "," + c[1]
                            + on);
                }
            }
            m.check(seen > 20, "lobe columns beside the arch " + seen + on);
        }
        m.assertNone();
    }

    /** Structures are kept off the gap's columns. */
    @Test
    void structuresBlockedOverTheGap() {
        Misses m = new Misses();
        for (IslandLayout l : sample()) {
            int reach = l.baseRadius;
            for (int t = -reach; t <= reach; t += 4) {
                int[] p = axis(l, t);
                if (own(l, p[0], p[1])) {
                    m.check(IslandType.structureBlockedAt(p[0], p[1]), "structure allowed over the gap at " + p[0] + ","
                            + p[1] + " on " + who(l));
                }
            }
        }
        m.assertNone();
    }

    /**
     * Carvers stay out of the ground round each foot: every column within 6 of the foot, the top 12 blocks of its
     * ground; they may still cut the lobes away from the feet.
     */
    @Test
    void carversKeepOffTheFeet() {
        Misses m = new Misses();
        for (IslandLayout l : sample()) {
            Grid g = grid(l);
            String on = " on " + who(l);
            ArchwayIsland.Shape s = ArchwayIsland.shape(l);
            int span = ArchwayIsland.archSpan(l);
            for (int sign = -1; sign <= 1; sign += 2) {
                // A block in from the edge, so a probe's rounding to its column stays within 6 of the foot.
                for (double u = span / 2.0 - ArchwayIsland.FOOT_IN - 5; u <= span / 2.0 + ArchwayIsland.FOOT_OUT + 5;
                        u += 2) {
                    for (double w = -s.archHalf - 5; w <= s.archHalf + 5; w += 2) {
                        int[] c = column(l, sign * u, w);
                        int top = g.surfaceY(c[0], c[1]);
                        if (!own(l, c[0], c[1]) || top == Integer.MIN_VALUE || top < l.altitude - 20) {
                            continue;
                        }
                        for (int y = top - 11; y <= top; y++) {
                            m.check(IslandWater.shouldSkipCarver(c[0], y, c[1]), "carver at the foot at " + c[0] + ","
                                    + y + "," + c[1] + on);
                        }
                    }
                }
            }
            // A lobe column halfway between the gap and a foot, well under its top, is open to carvers.
            int[] c = column(l, (s.gapHalf + span / 2.0 - ArchwayIsland.FOOT_IN) / 2.0, s.archHalf + 12);
            m.refute(IslandWater.shouldSkipCarver(c[0], l.altitude - 30, c[1]), "carver kept off the lobe" + on);
        }
        m.assertNone();
    }

    /** No block, the arch's included, over Y 304 or the band over the altitude, none under the band's lowest 12. */
    @Test
    void bodyInBand() {
        for (IslandLayout l : sample()) {
            Grid g = grid(l);
            int[] extent = {Integer.MIN_VALUE, Integer.MAX_VALUE};
            int floor = l.altitude - com.skylore.islands.worldgen.IslandLayout.Y_PAD_BELOW;
            forBody(l, 5, (x, z) -> {
                int top = g.surfaceY(x, z);
                extent[0] = Math.max(extent[0], top);
                for (int y = Math.max(TerrainProbe.MIN_Y, floor - 4); y < top; y++) {
                    if (g.solid(x, y, z)) {
                        extent[1] = Math.min(extent[1], y);
                        break;
                    }
                }
            });
            int crown = ArchwayIsland.crownTop(l)[1] + 1;
            int highest = Math.max(extent[0], crown);
            assertTrue(highest <= 304, "top " + extent[0] + ", cache " + crown + " on " + who(l));
            assertTrue(highest <= l.altitude + com.skylore.islands.worldgen.IslandLayout.Y_PAD_ABOVE - 10,
                    "top " + extent[0] + ", cache " + crown + " over the band on " + who(l));
            assertTrue(extent[1] >= Math.max(TerrainProbe.MIN_Y, floor + 12), "bottom " + extent[1] + " on " + who(l));
        }
    }

    /**
     * On every archway in the test area the gap is open through the band at points every 16 blocks along its axis, and
     * the fitted arch stands: every column of the arch and of its vines is the island's own, and probed at its feet's
     * inner ends, middles and outer ends across its width, each column's ground reaches the arch's lowest block there.
     * Prints how many placements needed each fallback.
     */
    @Test
    void everyArchStandsOnItsLobes() {
        Misses m = new Misses();
        int[] fits = new int[5];
        Map<Integer, Integer> spans = new java.util.TreeMap<>();
        int lo = Integer.MAX_VALUE;
        int hi = Integer.MIN_VALUE;
        double share = 1.0;
        for (IslandLayout l : archways()) {
            ArchwayIsland.Shape s = ArchwayIsland.shape(l);
            fits[s.fit]++;
            spans.merge(s.span, 1, Integer::sum);
            lo = Math.min(lo, s.span);
            hi = Math.max(hi, s.span);
            share = Math.min(share, s.lobeShare);
            String on = " on " + who(l);
            int[] box = ArchwayIsland.archBox(l);
            int[] crown = ArchwayIsland.crownTop(l);
            for (int x = box[0]; x <= box[3]; x++) {
                for (int z = box[2]; z <= box[5]; z++) {
                    if (archSpan(l, x, z) != null) {
                        m.check(own(l, x, z), "arch off the island at " + x + "," + z + on);
                    }
                    // Nothing of the arch just outside its box's heights, nothing over the crown.
                    m.check(ArchwayIsland.archBlock(l, x, box[1] - 1, z) == null
                            && ArchwayIsland.archBlock(l, x, box[4] + 1, z) == null, "arch outside its box at " + x
                            + "," + z + on);
                    for (int y = crown[1] + 1; y <= box[4]; y++) {
                        m.check(ArchwayIsland.archBlock(l, x, y, z) == null, "arch over the crown at " + x + "," + y
                                + "," + z + on);
                    }
                }
            }
            // The cache's column: an arch column whose top block is the crown, with HEADROOM open blocks over it.
            int[] top = archSpan(l, crown[0], crown[2]);
            m.check(top != null && top[0] == crown[1], "crown " + crown[1] + " not the top of its column" + on);
            for (int y = crown[1] + 1; y <= crown[1] + HEADROOM; y++) {
                m.refute(ArchwayIsland.archBlock(l, crown[0], y, crown[2]) != null
                        || TerrainProbe.solid(crown[0], y, crown[2]), "no room over the crown at " + y + on);
            }
            int[] vines = ArchwayIsland.vineSites(l);
            for (int i = 0; i < vines.length; i += ArchwayIsland.VINE_STRIDE) {
                m.check(own(l, vines[i], vines[i + 2]), "vine off the island at " + vines[i] + "," + vines[i + 2] + on);
            }
            // The gap is open through the band at points along its axis, whatever else stands over or under it.
            int floor = l.altitude - com.skylore.islands.worldgen.IslandLayout.Y_PAD_BELOW;
            int ceiling = l.altitude + com.skylore.islands.worldgen.IslandLayout.Y_PAD_ABOVE;
            for (int t = -l.baseRadius * 2; t <= l.baseRadius * 2; t += 16) {
                int[] p = axis(l, t);
                if (normDist(l, p[0], p[1]) >= 0.9 || !own(l, p[0], p[1])) {
                    continue;
                }
                for (int y = floor; y <= ceiling; y++) {
                    if (TerrainProbe.solid(p[0], y, p[1])) {
                        m.check(false, "rock at " + y + " in the gap at " + p[0] + "," + p[1] + on);
                        break;
                    }
                }
            }
            for (int sign = -1; sign <= 1; sign += 2) {
                // A block in from the foot's ends and sides, so a probe's rounding to its column stays on the foot.
                for (int du : new int[] {1 - ArchwayIsland.FOOT_IN, 0, ArchwayIsland.FOOT_OUT - 1}) {
                    for (double w : new double[] {1.0 - s.archHalf, 0.0, s.archHalf - 1.0}) {
                        int[] c = column(l, sign * (s.span / 2.0 + du), w);
                        String at = " at " + c[0] + "," + c[1] + on;
                        m.check(own(l, c[0], c[1]), "foot off the island" + at);
                        int[] col = archSpan(l, c[0], c[1]);
                        m.check(col != null, "no foot" + at);
                        if (col != null) {
                            m.check(TerrainProbe.surfaceY(c[0], c[1]) >= col[1], "foot over air, ground "
                                    + TerrainProbe.surfaceY(c[0], c[1]) + " under " + col[1] + at);
                        }
                    }
                }
            }
        }
        System.out.printf("archway fits over %d islands: first %d, slid %d, shorter %d, turned %d, none %d; spans %d..%d;"
                + " least lobe share %.2f%n", archways().size(), fits[ArchwayIsland.FIT_FIRST],
                fits[ArchwayIsland.FIT_SLIDE], fits[ArchwayIsland.FIT_SHORTER], fits[ArchwayIsland.FIT_TURNED],
                fits[ArchwayIsland.FIT_NONE], lo, hi, share);
        m.assertNone();
        // The fit's placements on this seed, pinned so a change to its cost cannot quietly change its choices.
        assertEquals(List.of(54, 17, 4, 9, 0), java.util.Arrays.stream(fits).boxed().toList(), "fallbacks");
        assertEquals(Map.of(60, 1, 74, 1, 76, 2, 78, 1, 80, 3, 82, 1, 88, 3, 92, 2, 94, 2, 96, 68), spans, "spans");
    }

    /**
     * When no placement stands, the fallback is one whose arch stays on the body if any does, then the one with the
     * most foot columns standing (no archway in the test area needs it, so made-up cases).
     */
    @Test
    void fallbackKeepsTheArchOnTheBody() {
        assertTrue(ArchwayIsland.betterFallback(10, true, 50, false), "on the body beats more feet off it");
        assertFalse(ArchwayIsland.betterFallback(60, false, 50, true), "more feet off the body loses");
        assertTrue(ArchwayIsland.betterFallback(60, true, 50, true), "more feet wins on the body");
        assertFalse(ArchwayIsland.betterFallback(50, true, 50, true), "a tie keeps the first");
        assertTrue(ArchwayIsland.betterFallback(0, false, -1, false), "anything beats nothing");
    }

    /** The kept shape stays small: it holds no per-block arrays. */
    @Test
    void shapeStaysSmall() {
        long most = 0;
        long worst = 0;
        long total = 0;
        for (IslandLayout l : archways()) {
            l.typeShape = null;
        }
        ArchwayIsland.forgetShapes();
        for (IslandLayout l : archways()) {
            long start = System.nanoTime();
            long bytes = ArchwayIsland.retainedBytes(l);
            long took = System.nanoTime() - start;
            worst = Math.max(worst, took);
            total += took;
            most = Math.max(most, bytes);
        }
        System.out.printf("archway shapes: %d islands, mean build %.2f ms, worst %.2f ms, most kept %d bytes%n",
                archways().size(), total / 1e6 / archways().size(), worst / 1e6, most);
        assertTrue(most < 64 * 1024, "kept shape " + most + " bytes");
        assertFalse(archways().isEmpty());
    }





    // ---- mouths, the walk from ground to ground, trees ------------------------------------------------------------

    /** The seed and island seen in game, with the pack's own config (the test config's values). */
    private static final long SEEN_SEED = 20261126L;
    private static final int SEEN_CELL_X = -39;
    private static final int SEEN_CELL_Z = 7;
    /** The gap stays open this far past the island's edge, in blocks from the outline. */
    private static final int MOUTH_PAST = 8;
    /** The mouth tests look this far in from the outline too. */
    private static final int MOUTH_IN = 12;
    /** Trees are kept off where the walk passes within TREE_REACH over the lobes, and 2 columns either side. */
    private static final int TREE_REACH = 14;

    /** The sample and every archway whose fit took a fallback: the block-level tests' islands. */
    private static List<IslandLayout> blockSet() {
        List<IslandLayout> out = new ArrayList<>(sample());
        for (IslandLayout l : archways()) {
            if (ArchwayIsland.shape(l).fit != ArchwayIsland.FIT_FIRST && !out.contains(l)) {
                out.add(l);
            }
        }
        return out;
    }

    /** Block distance in from {@code l}'s outline at column (x, z), negative past it. */
    private static double inFromEdge(IslandLayout l, int x, int z) {
        return ArchwayIsland.shape(l).outline.inDist(x, z);
    }

    /**
     * The gap's mouths, at block level with the terrain as {@link TerrainProbe} gives it: on its axis and on a row 3
     * blocks in from each wall, every column from MOUTH_IN in from the outline to MOUTH_PAST past it is open through the
     * whole band. Records each miss's column.
     */
    private static void mouthsOpen(IslandLayout l, Misses m, int[] columns) {
        ArchwayIsland.Shape s = ArchwayIsland.shape(l);
        int floor = l.altitude - com.skylore.islands.worldgen.IslandLayout.Y_PAD_BELOW;
        int ceiling = l.altitude + com.skylore.islands.worldgen.IslandLayout.Y_PAD_ABOVE;
        int reach = (int) (l.baseRadius * com.skylore.islands.worldgen.IslandLayout.MAX_SHAPE_SCALE) + 60;
        for (double u : new double[] {3.0 - s.gapHalf, 0.0, s.gapHalf - 3.0}) {
            for (int t = -reach; t <= reach; t++) {
                int x = (int) Math.round(s.cx + s.ax * t + s.px * u);
                int z = (int) Math.round(s.cz + s.az * t + s.pz * u);
                double in = inFromEdge(l, x, z);
                if (in > MOUTH_IN || in < -MOUTH_PAST) {
                    continue;
                }
                columns[0]++;
                int rock = Integer.MIN_VALUE;
                for (int y = floor; y <= ceiling && rock == Integer.MIN_VALUE; y++) {
                    rock = TerrainProbe.solid(x, y, z) ? y : rock;
                }
                m.check(rock == Integer.MIN_VALUE, "rock at " + rock + " in the mouth at " + x + "," + z + " ("
                        + String.format("%.1f", in) + " in) on " + who(l));
            }
        }
    }

    /** The gap is open through both mouths and MOUTH_PAST blocks past the island's edge, at every height. */
    @Test
    void gapClearThroughTheMouths() {
        Misses m = new Misses();
        int[] columns = new int[1];
        for (IslandLayout l : blockSet()) {
            mouthsOpen(l, m, columns);
        }
        System.out.println("archway mouth columns probed " + columns[0] + " on " + blockSet().size() + " islands");
        assertTrue(columns[0] > 100 * blockSet().size(), "mouth columns " + columns[0]);
        m.assertNone();
    }

    /**
     * Whatever the gap's cut does past the outline leaves other islands alone: near every mouth, on columns that are
     * not the archway's own (another island's body, satellite or islet, or a land bridge), the blocks are the same with
     * the cut as without it. Such columns are rare at the usual chance, so here every eligible island is an archway.
     */
    @Test
    void mouthCutLeavesNeighboursAlone() {
        Misses m = new Misses();
        List<int[]> columns = new ArrayList<>();
        try {
            SkyloreConfig.setIslandTypeChanceOverride(IslandType.ARCHWAY, 1);
            for (int cx = -HALF / 2; cx < HALF / 2; cx++) {
                for (int cz = -HALF / 2; cz < HALF / 2; cz++) {
                    IslandLayout l = TerrainProbe.layoutOfCell(cx, cz);
                    if (l == null || l.archetype < 0 || !IslandType.isArchway(l)) {
                        continue;
                    }
                    ArchwayIsland.Shape s = ArchwayIsland.shape(l);
                    int reach = (int) (l.baseRadius * com.skylore.islands.worldgen.IslandLayout.MAX_SHAPE_SCALE) + 60;
                    for (int t = -reach; t <= reach; t++) {
                        for (double u = -s.gapHalf - 8; u <= s.gapHalf + 8; u += 1.0) {
                            int x = (int) Math.round(s.cx + s.ax * t + s.px * u);
                            int z = (int) Math.round(s.cz + s.az * t + s.pz * u);
                            double in = inFromEdge(l, x, z);
                            if (in >= 0.0 || in < -MOUTH_IN - 8) {
                                continue;
                            }
                            IslandLayout at = com.skylore.islands.worldgen.IslandLayout.layoutContaining(x, z);
                            double wx = x + com.skylore.islands.worldgen.IslandLayout.warpOffsetX(x, z);
                            double wz = z + com.skylore.islands.worldgen.IslandLayout.warpOffsetZ(x, z);
                            boolean ownExtra = com.skylore.islands.worldgen.IslandLayout.columnOnIslandOrExtra(l, x, z, wx,
                                    wz);
                            if (at != null && !ownExtra) {
                                columns.add(new int[] {x, z, l.altitude});
                            }
                        }
                    }
                }
            }
            List<boolean[]> with = new ArrayList<>();
            int span = com.skylore.islands.worldgen.IslandLayout.Y_PAD_BELOW
                    + com.skylore.islands.worldgen.IslandLayout.Y_PAD_ABOVE;
            for (int[] c : columns) {
                boolean[] b = new boolean[span + 1];
                for (int y = 0; y <= span; y++) {
                    b[y] = TerrainProbe.solid(c[0], c[2] - com.skylore.islands.worldgen.IslandLayout.Y_PAD_BELOW + y, c[1]);
                }
                with.add(b);
            }
            ArchwayIsland.mouthsOff = true;
            SkyloreConfig.setIslandTypeChanceOverride(IslandType.ARCHWAY, 1);
            for (int i = 0; i < columns.size(); i++) {
                int[] c = columns.get(i);
                for (int y = 0; y <= span; y++) {
                    int by = c[2] - com.skylore.islands.worldgen.IslandLayout.Y_PAD_BELOW + y;
                    m.check(TerrainProbe.solid(c[0], by, c[1]) == with.get(i)[y], "block at " + c[0] + "," + by + ","
                            + c[1] + " changed by the mouth's cut");
                }
            }
        } finally {
            ArchwayIsland.mouthsOff = false;
            SkyloreConfig.setIslandTypeChanceOverride(IslandType.ARCHWAY, null);
        }
        System.out.println("archway mouths: neighbour columns compared " + columns.size());
        m.assertNone();
    }

    /** The arch's column stands, by packed column: x, z, the stand's y (the arch's top, or rock over it), the top. */
    private static Map<Long, int[]> archStands(IslandLayout l) {
        int[] box = ArchwayIsland.archBox(l);
        Map<Long, int[]> out = new HashMap<>();
        for (int x = box[0]; x <= box[3]; x++) {
            for (int z = box[2]; z <= box[5]; z++) {
                int[] col = archSpan(l, x, z);
                if (col == null) {
                    continue;
                }
                int y = col[0];
                while (solidAt(l, x, y + 1, z)) {
                    y++;
                }
                out.put(com.skylore.islands.worldgen.IslandLayout.packedXZ(x, z), new int[] {x, z, y, col[0]});
            }
        }
        return out;
    }

    /** The arch's block or the terrain's rock at (x, y, z), as {@link TerrainProbe} gives the terrain. */
    private static boolean solidAt(IslandLayout l, int x, int y, int z) {
        return ArchwayIsland.archBlock(l, x, y, z) != null || TerrainProbe.solid(x, y, z);
    }

    /** True when the HEADROOM blocks over stand y in column (x, z) are open. */
    private static boolean headroom(IslandLayout l, int x, int y, int z) {
        for (int h = 1; h <= HEADROOM; h++) {
            if (solidAt(l, x, y + h, z)) {
                return false;
            }
        }
        return true;
    }

    /** The terrain's highest rock in column (x, z) from {@code from} down to {@code to}, or Integer.MIN_VALUE. */
    private static int groundY(int x, int z, int from, int to) {
        for (int y = from; y >= to; y--) {
            if (TerrainProbe.solid(x, y, z)) {
                return y;
            }
        }
        return Integer.MIN_VALUE;
    }

    private static final int[][] SIDES4 = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};

    /**
     * Each foot's walk-ons and the crossing between them on archway {@code l}, at block level with the arch's blocks
     * laid over the terrain. A walk-on is an arch column, on the lobe, whose stand has a 4-neighbour off the arch on the
     * island's own ground within a block of it, up or down, with HEADROOM open blocks over both stands. The crossing is
     * a walk over the arch's columns by 4-neighbour moves from a walk-on of one foot to one of the other's, no move
     * rising or falling more than a block, every stand with HEADROOM open blocks over it (the cache's column apart).
     * Returns how many feet have a walk-on.
     */
    private static int walkOnsAndCrossing(IslandLayout l, Misses m) {
        ArchwayIsland.Shape s = ArchwayIsland.shape(l);
        String on = " on " + who(l);
        int[] crown = ArchwayIsland.crownTop(l);
        Map<Long, int[]> stands = archStands(l);
        Map<Long, Boolean> open = new HashMap<>();
        List<List<Long>> walkOns = List.of(new ArrayList<>(), new ArrayList<>());
        for (Map.Entry<Long, int[]> e : stands.entrySet()) {
            int[] c = e.getValue();
            boolean cache = c[0] == crown[0] && c[1] == crown[2];
            open.put(e.getKey(), cache || headroom(l, c[0], c[2], c[1]));
            double u = across(l, c[0], c[1]);
            if (Math.abs(u) <= s.gapHalf || !open.get(e.getKey())) {
                continue;
            }
            for (int[] d : SIDES4) {
                int nx = c[0] + d[0];
                int nz = c[1] + d[1];
                if (stands.containsKey(com.skylore.islands.worldgen.IslandLayout.packedXZ(nx, nz)) || !own(l, nx, nz)) {
                    continue;
                }
                int g = groundY(nx, nz, c[2] + 2, c[2] - 2);
                if (g != Integer.MIN_VALUE && Math.abs(g - c[2]) <= 1 && headroom(l, nx, g, nz)) {
                    walkOns.get(u < 0 ? 0 : 1).add(e.getKey());
                    break;
                }
            }
        }
        int feet = 0;
        for (int side = 0; side < 2; side++) {
            m.check(!walkOns.get(side).isEmpty(), "no walk-on at the " + (side == 0 ? "first" : "second") + " foot" + on);
            feet += walkOns.get(side).isEmpty() ? 0 : 1;
        }
        // The crossing: every arch column reachable from the first foot's walk-ons.
        Set<Long> seen = new HashSet<>(walkOns.get(0));
        ArrayDeque<Long> queue = new ArrayDeque<>(walkOns.get(0));
        while (!queue.isEmpty()) {
            int[] c = stands.get(queue.poll());
            for (int[] d : SIDES4) {
                long q = com.skylore.islands.worldgen.IslandLayout.packedXZ(c[0] + d[0], c[1] + d[1]);
                int[] n = stands.get(q);
                if (n != null && open.get(q) && Math.abs(n[2] - c[2]) <= 1 && seen.add(q)) {
                    queue.add(q);
                }
            }
        }
        boolean crossed = false;
        for (long w : walkOns.get(1)) {
            crossed |= seen.contains(w);
        }
        m.check(crossed || walkOns.get(0).isEmpty() || walkOns.get(1).isEmpty(), "no crossing from foot to foot" + on);
        return feet;
    }

    /**
     * The arch's top never rises or falls more than a block from a column to any of its eight neighbours on the arch
     * (a landing's single treads left out), so a walker crossing it straight on any heading meets no step of 2.
     */
    private static void archTopsWithinABlock(IslandLayout l, Misses m) {
        int[] box = ArchwayIsland.archBox(l);
        Map<Long, Integer> tops = new HashMap<>();
        for (int x = box[0]; x <= box[3]; x++) {
            for (int z = box[2]; z <= box[5]; z++) {
                int[] col = archSpan(l, x, z);
                if (col != null && col[0] > col[1]) {
                    tops.put(com.skylore.islands.worldgen.IslandLayout.packedXZ(x, z), col[0]);
                }
            }
        }
        for (Map.Entry<Long, Integer> e : tops.entrySet()) {
            int x = (int) (e.getKey() >> 32);
            int z = (int) (long) e.getKey();
            for (int dx = 0; dx <= 1; dx++) {
                for (int dz = dx == 0 ? 1 : -1; dz <= 1; dz++) {
                    Integer n = tops.get(com.skylore.islands.worldgen.IslandLayout.packedXZ(x + dx, z + dz));
                    if (n != null) {
                        m.check(Math.abs(n - e.getValue()) <= 1, "top " + e.getValue() + " at " + x + "," + z + " beside "
                                + n + " at " + (x + dx) + "," + (z + dz) + " on " + who(l));
                    }
                }
            }
        }
    }

    /** On every archway, the arch's top steps by at most a block between neighbouring columns, diagonals included. */
    @Test
    void archTopStepsByABlock() {
        Misses m = new Misses();
        for (IslandLayout l : archways()) {
            archTopsWithinABlock(l, m);
        }
        m.assertNone();
    }

    /** Both feet have a walk-on and the arch's top is a crossing between them (see {@link #walkOnsAndCrossing}). */
    @Test
    void walkOnAndCrossing() {
        Misses m = new Misses();
        List<IslandLayout> islands = new ArrayList<>(blockSet());
        for (IslandLayout l : archways()) {
            int[] landing = ArchwayIsland.shape(l).landing;
            if ((landing[0] > 0 || landing[1] > 0) && !islands.contains(l)) {
                islands.add(l);
            }
        }
        int feet = 0;
        for (IslandLayout l : islands) {
            feet += walkOnsAndCrossing(l, m);
        }
        System.out.println("archway walk-ons at block level: " + feet + " feet of " + 2 * islands.size() + " on "
                + islands.size() + " islands");
        m.assertNone();
    }

    /**
     * Over every archway in the test area, by the kept shape: each foot has a walk-on as designed, by itself or by a
     * landing of at most 6 treads; none has neither.
     */
    @Test
    void everyFootHasAWalkOn() {
        int natural = 0;
        int landed = 0;
        int neither = 0;
        List<Integer> treads = new ArrayList<>();
        for (IslandLayout l : archways()) {
            ArchwayIsland.Shape s = ArchwayIsland.shape(l);
            for (int side = 0; side < 2; side++) {
                if (s.walkOn[side]) {
                    natural++;
                } else if (s.landing[side] > 0) {
                    landed++;
                    treads.add(s.landing[side]);
                } else {
                    neither++;
                }
            }
        }
        System.out.println("archway feet: walk-on " + natural + ", landing " + landed + " (treads " + treads + "), neither "
                + neither);
        assertEquals(0, neither, "feet with neither a walk-on nor a landing");
        for (int t : treads) {
            assertTrue(t <= 6, "landing of " + t + " treads");
        }
    }

    /**
     * The archway seen in game (seed 20261126, the pack's config): its north mouth open where rock was left across the
     * gap (x -19716 to -19680, z 3770 to 3792), both mouths open, the arch's top stepping by at most a block between
     * neighbouring columns (it had a step of 2 at the west foot, from -19785,3885 to -19784,3886), a walk-on at each foot
     * and the crossing between them.
     */
    @Test
    void seenArchwayMouthAndWalk() {
        Misses m = new Misses();
        try {
            TerrainProbe.useSeed(SEEN_SEED);
            IslandLayout l = TerrainProbe.layoutOfCell(SEEN_CELL_X, SEEN_CELL_Z);
            assertNotNull(l);
            assertEquals(IslandType.ARCHWAY, IslandType.of(l), who(l));
            int floor = l.altitude - com.skylore.islands.worldgen.IslandLayout.Y_PAD_BELOW;
            int ceiling = l.altitude + com.skylore.islands.worldgen.IslandLayout.Y_PAD_ABOVE;
            for (int x = -19716; x <= -19680; x++) {
                for (int z = 3770; z <= 3792; z++) {
                    if (ArchwayIsland.gapEdge(l, x, z) >= -1.0) {
                        continue;
                    }
                    for (int y = floor; y <= ceiling; y++) {
                        if (TerrainProbe.solid(x, y, z)) {
                            m.check(false, "rock at " + x + "," + y + "," + z + " across the seen gap");
                            break;
                        }
                    }
                }
            }
            mouthsOpen(l, m, new int[1]);
            archTopsWithinABlock(l, m);
            walkOnsAndCrossing(l, m);
        } finally {
            TerrainProbe.useSeed(TerrainProbe.SEED);
        }
        m.assertNone();
    }

    /**
     * Trees are kept off wherever the walk passes within TREE_REACH over the lobes' table, and 2 columns either side,
     * as well as round the feet; they are allowed on the lobes 6 blocks out from that guard.
     */
    @Test
    void treeGuardCoversTheWalk() {
        Misses m = new Misses();
        for (IslandLayout l : archways()) {
            ArchwayIsland.Shape s = ArchwayIsland.shape(l);
            String on = " on " + who(l);
            int table = l.altitude + s.lobeTop;
            int[] box = ArchwayIsland.archBox(l);
            int guarded = 0;
            for (int x = box[0]; x <= box[3]; x++) {
                for (int z = box[2]; z <= box[5]; z++) {
                    int[] col = archSpan(l, x, z);
                    if (col == null || col[0] > table + TREE_REACH || ArchwayIsland.gapEdge(l, x, z) < 0.0) {
                        continue;
                    }
                    for (int dx = -2; dx <= 2; dx++) {
                        for (int dz = -2; dz <= 2; dz++) {
                            if (own(l, x + dx, z + dz)) {
                                guarded++;
                                m.check(IslandType.treelessAt(x + dx, z + dz), "tree allowed by the walk at " + (x + dx)
                                        + "," + (z + dz) + on);
                            }
                        }
                    }
                }
            }
            m.check(guarded > 100, "guarded columns " + guarded + on);
            // 6 blocks out from the guard's widest reach, 3 blocks (2 columns, diagonals included) from the arch's side.
            double out = s.archHalf + 3 + 6.5;
            for (int u = -s.span / 2; u <= s.span / 2; u++) {
                for (double w : new double[] {-out, out}) {
                    int[] c = column(l, u, w);
                    if (ArchwayIsland.gapEdge(l, c[0], c[1]) >= 0.0 && own(l, c[0], c[1])) {
                        m.refute(IslandType.treelessAt(c[0], c[1]), "tree kept off 6 from the guard at " + c[0] + ","
                                + c[1] + on);
                    }
                }
            }
        }
        m.assertNone();
    }

    /**
     * Over the arch's top block in every column, the HEADROOM blocks are cleared of leaves, vines and plants, and the
     * block over them is not; the rule clears leaves, vines, grass and snow layers, never a log, fluid, a container or
     * rock.
     */
    @Test
    void clearedOverTheWalk() {
        Misses m = new Misses();
        for (IslandLayout l : archways()) {
            int[] box = ArchwayIsland.archBox(l);
            for (int x = box[0]; x <= box[3]; x++) {
                for (int z = box[2]; z <= box[5]; z++) {
                    int[] col = archSpan(l, x, z);
                    if (col == null) {
                        continue;
                    }
                    String at = " at " + x + "," + z + " on " + who(l);
                    m.refute(ArchwayIsland.clearedAt(l, x, col[0], z), "the top block cleared" + at);
                    for (int h = 1; h <= HEADROOM; h++) {
                        m.check(ArchwayIsland.clearedAt(l, x, col[0] + h, z), "not cleared " + h + " over the walk" + at);
                    }
                    m.refute(ArchwayIsland.clearedAt(l, x, col[0] + HEADROOM + 1, z), "cleared over the headroom" + at);
                }
            }
        }
        for (BlockState b : List.of(Blocks.OAK_LEAVES.defaultBlockState(), Blocks.VINE.defaultBlockState(),
                Blocks.SHORT_GRASS.defaultBlockState(), Blocks.SNOW.defaultBlockState())) {
            m.check(ArchwayIsland.clears(b), "keeps " + b);
        }
        for (BlockState b : List.of(Blocks.AIR.defaultBlockState(), Blocks.OAK_LOG.defaultBlockState(),
                Blocks.WATER.defaultBlockState(), Blocks.CHEST.defaultBlockState(), Blocks.STONE.defaultBlockState())) {
            m.refute(ArchwayIsland.clears(b), "clears " + b);
        }
        m.assertNone();
    }

}
