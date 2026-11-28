package com.skylore.islands.worldgen;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.skylore.islands.config.SkyloreConfig;
import com.skylore.islands.worldgen.density.CellularIslandDensityFunction.IslandLayout;
import com.skylore.islands.worldgen.density.CellularIslandDensityFunction.WaterColumn;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SeaPickleBlock;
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
import java.util.BitSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Atoll islands read against the blocks the game builds: {@link RiverTest#game} (the interpolated terrain with the
 * floor patches, cleared air and water noise fill puts in), with the density corners cached per island.
 */
class AtollIslandTest {
    private static final int HALF = 100;
    /** Atolls the block-level tests walk, spread over the radius range, besides every one that got the smaller hole. */
    private static final int SAMPLE = 10;
    private static final int[][] SIDES = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
    private static final int[][] FACES = {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}};
    /**
     * The hole is 48 to 88 across at block level; a smaller atoll's (radius 18 to 23) 35 to 46, a block under twice
     * its smallest radius where the rim rounds off.
     */
    private static final int ACROSS_MIN = 48;
    private static final int ACROSS_MAX = 88;
    private static final int SMALL_ACROSS_MIN = 35;
    private static final int SMALL_ACROSS_MAX = 46;
    /**
     * The ring is at least 36 wide at block level, as fitted; a smaller atoll's at least SMALL_RING_BLOCKS, a block
     * under the 28 fitted, where its rounded rim and outline take a block between them.
     */
    private static final int RING_BLOCKS = 36;
    private static final int SMALL_RING_BLOCKS = 27;
    /** The hole's rim rounds off over this many columns, between a density corner on the ring and one in the hole. */
    private static final int EDGE_ROUND = 3;
    /** Water over this many blocks over the altitude is the lagoon's; the pools lie lower. */
    private static final int LAGOON_ABOVE = 16;
    /** A ledge reaches at most this far from its pool's water. */
    private static final double LEDGE_REACH = 15.0;
    /** A half-ray from the hole's centre passing within this of a pool's water is left to the ledge tests. */
    private static final double LEDGE_CLEAR = 9.0;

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

    private static List<IslandLayout> atollCache;
    private static List<IslandLayout> sampleCache;
    private static final Map<Long, Island> ISLANDS = new HashMap<>();

    /** Every atoll in the test area, found once for the class. */
    private static List<IslandLayout> atolls() {
        if (atollCache != null) {
            return atollCache;
        }
        List<IslandLayout> out = new ArrayList<>();
        TerrainProbe.findLayout(l -> {
            if (IslandType.isAtoll(l)) {
                out.add(l);
            }
            return false;
        }, HALF);
        atollCache = out;
        return out;
    }

    /** SAMPLE atolls with a hole, spread over the radius range, and every one that got the smaller hole. */
    private static List<IslandLayout> sample() {
        if (sampleCache != null) {
            return sampleCache;
        }
        List<IslandLayout> all = new ArrayList<>();
        for (IslandLayout l : atolls()) {
            if (AtollIsland.shape(l).fit != AtollIsland.FIT_NONE) {
                all.add(l);
            }
        }
        assertTrue(all.size() >= SAMPLE, "atolls with a hole " + all.size());
        all.sort((a, b) -> Integer.compare(a.baseRadius, b.baseRadius));
        List<IslandLayout> out = new ArrayList<>();
        for (int i = 0; i < SAMPLE; i++) {
            out.add(all.get(i * (all.size() - 1) / (SAMPLE - 1)));
        }
        for (IslandLayout l : all) {
            if (AtollIsland.shape(l).fit == AtollIsland.FIT_SMALL && !out.contains(l)) {
                out.add(l);
            }
        }
        sampleCache = out;
        return out;
    }

    private static boolean small(IslandLayout l) {
        return AtollIsland.shape(l).fit == AtollIsland.FIT_SMALL;
    }

    private static String who(IslandLayout l) {
        AtollIsland.Shape s = AtollIsland.shape(l);
        return "cell " + l.cellX + "," + l.cellZ + " radius " + l.baseRadius + " hole " + s.radius + " falls "
                + s.falls.length;
    }

    private static long[] centre(IslandLayout l) {
        return com.skylore.islands.worldgen.IslandLayout.unwarp(l.centerX, l.centerZ);
    }

    private static boolean own(IslandLayout l, int x, int z) {
        IslandLayout at = com.skylore.islands.worldgen.IslandLayout.layoutContaining(x, z);
        return at != null && at.cellX == l.cellX && at.cellZ == l.cellZ;
    }

    // ---- the island at block level ------------------------------------------------------------------------------

    /** Density corners over a box, 4 apart across and 8 up, worked out on first use; everything between trilinear. */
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
            java.util.Arrays.fill(c, Double.NaN);
        }

        double corner(int x, int y, int z) {
            int i = (x - x0) / 4;
            int k = (z - z0) / 4;
            int j = (y - y0) / 8;
            if (x < x0 || z < z0 || y < y0 || i >= nx || k >= nz || j >= ny) {
                return TerrainProbe.corner(x, y, z);
            }
            int at = (i * nz + k) * ny + j;
            double v = c[at];
            if (Double.isNaN(v)) {
                v = TerrainProbe.corner(x, y, z);
                c[at] = v;
            }
            return v;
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
     * An atoll as the game lays it, read on demand: the blocks ({@link RiverTest#game} with the density corners
     * cached) in the band from under the deepest belly to over the crest, and the pools' water found once.
     */
    private static final class Island {
        final IslandLayout l;
        final AtollIsland.Shape s;
        final int yLow;
        final int yHigh;
        final Corners corners;
        /** Every column holding a pool's water, as x and z pairs, and the pools' levels. */
        final List<int[]> poolWater = new ArrayList<>();
        final Set<Integer> poolLevels = new HashSet<>();

        Island(IslandLayout l) {
            this.l = l;
            s = AtollIsland.shape(l);
            long[] c = centre(l);
            int far = (int) Math.ceil(l.baseRadius * com.skylore.islands.worldgen.IslandLayout.MAX_SHAPE_SCALE) + 24;
            yLow = l.altitude - 100;
            yHigh = l.altitude + 45;
            corners = new Corners((int) c[0] - far, (int) c[1] - far, (int) c[0] + far, (int) c[1] + far, yLow - 8,
                    yHigh + 8);
            int r = s.radius;
            for (int x = s.hx - r; x <= s.hx + r; x++) {
                for (int z = s.hz - r; z <= s.hz + r; z++) {
                    if (Math.hypot(x - s.hx, z - s.hz) >= r) {
                        continue;
                    }
                    for (int y = l.altitude + 20; y >= l.altitude - 40; y--) {
                        int g = game(x, y, z);
                        if (g == RiverTest.SOURCE) {
                            poolWater.add(new int[] {x, z});
                            poolLevels.add(y);
                            break;
                        }
                        if (g == RiverTest.STONE) {
                            break;
                        }
                    }
                }
            }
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

        boolean rock(int x, int y, int z) {
            return game(x, y, z) == RiverTest.STONE;
        }

        private final Map<Long, Integer> tops = new HashMap<>();
        private final Map<Long, Integer> waters = new HashMap<>();

        /** The highest rock in the band at column (x, z), MIN_VALUE for none. */
        int top(int x, int z) {
            return tops.computeIfAbsent(BlockPos.asLong(x, 0, z), k -> {
                for (int y = yHigh; y >= yLow; y--) {
                    if (rock(x, y, z)) {
                        return y;
                    }
                }
                return Integer.MIN_VALUE;
            });
        }

        /** The lowest rock in the band at column (x, z), MAX_VALUE for none. */
        int bottom(int x, int z) {
            for (int y = yLow; y <= yHigh; y++) {
                if (rock(x, y, z)) {
                    return y;
                }
            }
            return Integer.MAX_VALUE;
        }

        /** The highest water source block in the band at column (x, z) with no rock over it, MIN_VALUE for none. */
        int water(int x, int z) {
            return waters.computeIfAbsent(BlockPos.asLong(x, 0, z), k -> {
                for (int y = yHigh; y >= yLow; y--) {
                    int g = game(x, y, z);
                    if (g == RiverTest.SOURCE) {
                        return y;
                    }
                    if (g == RiverTest.STONE) {
                        return Integer.MIN_VALUE;
                    }
                }
                return Integer.MIN_VALUE;
            });
        }

        /** True when column (x, z) lies within {@code reach} blocks of a pool's water. */
        boolean nearPool(double x, double z, double reach) {
            for (int[] p : poolWater) {
                if (Math.hypot(p[0] - x, p[1] - z) <= reach) {
                    return true;
                }
            }
            return false;
        }

        /**
         * True when the half-ray from the hole's centre along {@code a} passes within LEDGE_CLEAR of a pool on its
         * outer half, from halfway out to past the wall.
         */
        boolean rayNearPool(double a) {
            for (int r = s.radius / 2; r <= s.radius + 4; r += 2) {
                if (nearPool(s.hx + r * Math.cos(a), s.hz + r * Math.sin(a), LEDGE_CLEAR)) {
                    return true;
                }
            }
            return false;
        }

        int[] at(double a, double r) {
            return new int[] {s.hx + (int) Math.round(r * Math.cos(a)), s.hz + (int) Math.round(r * Math.sin(a))};
        }

        /**
         * The first distance out from the hole's centre along {@code a} whose column holds rock, past the first open
         * column (a smaller hole's ledge can reach its centre).
         */
        int holeEdge(double a) {
            boolean open = false;
            for (int r = 0; r < 200; r++) {
                int[] p = at(a, r);
                boolean rock = top(p[0], p[1]) != Integer.MIN_VALUE;
                if (rock && open) {
                    return r;
                }
                open |= !rock;
            }
            return -1;
        }
    }

    private static Island island(IslandLayout l) {
        long key = com.skylore.islands.worldgen.IslandLayout.packedXZ(l.cellX, l.cellZ);
        return ISLANDS.computeIfAbsent(key, k -> new Island(l));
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

    // ---- the fit -------------------------------------------------------------------------------------------------

    /**
     * Over every atoll in the test area the hole was fitted as the island allows: a full hole of radius 24 to 44 at
     * most 0.4 of the depth in at its centre (never under 24 for that alone) and leaving the ring 36 wide, a smaller
     * one of 18 to 23 leaving it 28, or none; its centre within 24 blocks of the island's, the column deepest in there;
     * the lagoon at least 10 across at every heading, as the per-column paths read it. Prints and pins how many got
     * each.
     */
    @Test
    void holeFitsEveryAtoll() {
        Misses m = new Misses();
        int[] counts = new int[3];
        Map<Integer, Integer> radii = new TreeMap<>();
        int narrowed = 0;
        int narrowedIslands = 0;
        double leastAcross = Double.MAX_VALUE;
        for (IslandLayout l : atolls()) {
            AtollIsland.Shape s = AtollIsland.shape(l);
            String on = " on " + who(l);
            counts[s.fit]++;
            long[] c = centre(l);
            m.check(Math.hypot(s.hx - c[0], s.hz - c[1]) <= AtollIsland.MOVE, "hole centre moved too far" + on);
            for (int x = (int) c[0] - AtollIsland.MOVE; x <= c[0] + AtollIsland.MOVE; x += 3) {
                for (int z = (int) c[1] - AtollIsland.MOVE; z <= c[1] + AtollIsland.MOVE; z += 3) {
                    if (Math.hypot(x - c[0], z - c[1]) <= AtollIsland.MOVE) {
                        m.check(s.grid.inDist(x, z) <= s.deepest, "deeper column than the hole's centre" + on);
                    }
                }
            }
            if (s.fit == AtollIsland.FIT_NONE) {
                m.check(s.deepest < 46.0, "no hole though one fits" + on);
                continue;
            }
            radii.merge(s.radius, 1, Integer::sum);
            if (s.fit == AtollIsland.FIT_FULL) {
                m.check(s.radius >= 24 && s.radius <= 44, "radius" + on);
                m.check(s.radius <= Math.max(24, 0.4 * s.deepest) && s.radius <= s.deepest - 36, "too wide" + on);
                m.check(s.radius == 44 || s.radius + 1 > Math.max(24, 0.4 * s.deepest) || s.radius + 1 > s.deepest - 36,
                        "narrower than it fits" + on);
            } else {
                m.check(s.deepest < 60.0 && s.radius >= 18 && s.radius <= 23 && s.radius <= s.deepest - 28, "smaller"
                        + on);
            }
            double least = Double.MAX_VALUE;
            for (int k = 0; k < 4 * AtollBuild.HEADINGS; k++) {
                least = Math.min(least, s.halfAt(k * 0.25));
            }
            leastAcross = Math.min(leastAcross, 2.0 * least);
            m.check(2.0 * least >= 10.0, "lagoon " + 2.0 * least + " across" + on);
            narrowed += s.narrowed;
            narrowedIslands += s.narrowed > 0 ? 1 : 0;
        }
        System.out.printf("atoll holes over %d islands: full %d, smaller %d, none %d; radii %s; lagoon narrowed on %d"
                + " headings of %d islands, at least %.1f across%n", atolls().size(), counts[0], counts[1], counts[2],
                radii, narrowed, narrowedIslands, leastAcross);
        m.assertNone();
        // The fit's choices on this seed, pinned so a change to it cannot quietly drop holes.
        assertEquals(List.of(78, 9, 0), java.util.Arrays.stream(counts).boxed().toList(), "full, smaller, none");
    }

    /**
     * Over every atoll in the test area the hole is empty at block level: no rock of the island's (its islets and
     * hanging rock over the hole included) on the columns 4 or more blocks inside the wall, anywhere from under the
     * deepest belly to over the crest; round a ledge, none over the ledge's floor.
     */
    @Test
    void holeEmptyOnEveryAtoll() {
        Misses m = new Misses();
        int checked = 0;
        for (IslandLayout l : atolls()) {
            AtollIsland.Shape s = AtollIsland.shape(l);
            if (s.fit == AtollIsland.FIT_NONE) {
                continue;
            }
            String on = " on " + who(l);
            int r = s.radius - 4;
            for (int x = s.hx - r; x <= s.hx + r; x += 3) {
                for (int z = s.hz - r; z <= s.hz + r; z += 3) {
                    if (Math.hypot(x - s.hx, z - s.hz) > r) {
                        continue;
                    }
                    checked++;
                    // Round a ledge only the ledge's own rock, nothing over its floor.
                    int from = l.altitude - 140;
                    FallWorks ledge = nearLedge(s, x, z);
                    if (ledge != null) {
                        from = ledge.poolY + 3;
                    }
                    int rock = Integer.MIN_VALUE;
                    for (int y = from; y <= l.altitude + 60 && rock == Integer.MIN_VALUE; y += 2) {
                        rock = TerrainProbe.solid(x, y, z) ? y : rock;
                    }
                    m.check(rock == Integer.MIN_VALUE, "rock in the hole at " + x + "," + rock + "," + z + on);
                }
            }
        }
        System.out.printf("atoll holes empty: %d columns over %d atolls%n", checked, atolls().size());
        m.assertNone();
    }

    /**
     * Over every atoll the water is sealed at the shape's own level: every lagoon, notch, fall and pool column has a
     * water column (water or a dry rim) on all four sides, so no water source stands beside open ground.
     */
    @Test
    void waterSealedOnEveryAtoll() {
        Misses m = new Misses();
        int wet = 0;
        for (IslandLayout l : atolls()) {
            AtollIsland.Shape s = AtollIsland.shape(l);
            if (s.fit == AtollIsland.FIT_NONE) {
                continue;
            }
            int reach = (int) Math.ceil(maxCrest(s)) + 12;
            for (int x = s.hx - reach; x <= s.hx + reach; x++) {
                for (int z = s.hz - reach; z <= s.hz + reach; z++) {
                    int p = AtollIsland.part(l, x, z);
                    if (p != AtollIsland.LAGOON && p != FallWorks.NOTCH && p != FallWorks.FALL && p != FallWorks.POOL) {
                        continue;
                    }
                    wet++;
                    for (int[] d : SIDES) {
                        m.check(AtollIsland.waterColumn(l, x + d[0], z + d[1]) != null, "water beside open ground at "
                                + (x + d[0]) + "," + (z + d[1]) + " on " + who(l));
                    }
                }
            }
        }
        System.out.printf("atoll water sealed: %d wet columns over %d atolls%n", wet, atolls().size());
        m.assertNone();
    }

    /** The fall whose ledge column (x, z) is within 3 blocks of (the ledges jut into the hole), or null. */
    private static FallWorks nearLedge(AtollIsland.Shape s, int x, int z) {
        for (FallWorks f : s.falls) {
            int a = f.along(x, z);
            int c = f.across(x, z);
            if (a > f.face - 2 && Math.hypot(a - f.poolA, c) < s.ledgeR + 3) {
                return f;
            }
        }
        return null;
    }

    // ---- the hole and the ring -----------------------------------------------------------------------------------

    /**
     * Every column within 4 blocks inside the hole's wall, away from the ledges (within 15 blocks of a pool's water,
     * as the game lays it), is open through the whole band; the hole is 48 to 88 across (a smaller atoll's 35 to 46)
     * at block level along diameters at 8 headings, twice the distance from its centre to the first column with rock
     * along each half (the halves near a ledge left out).
     */
    @Test
    void holeThroughTheMiddle() {
        Misses m = new Misses();
        List<Integer> widths = new ArrayList<>();
        for (IslandLayout l : sample()) {
            Island w = island(l);
            String on = " on " + who(l);
            int r = w.s.radius - 4;
            for (int x = w.s.hx - r; x <= w.s.hx + r; x++) {
                for (int z = w.s.hz - r; z <= w.s.hz + r; z++) {
                    if (Math.hypot(x - w.s.hx, z - w.s.hz) > r || w.nearPool(x, z, LEDGE_REACH)) {
                        continue;
                    }
                    if (((x + z) & 1) != 0) {
                        continue;
                    }
                    for (int y = w.yLow; y <= w.yHigh; y++) {
                        if (w.game(x, y, z) != RiverTest.AIR) {
                            m.check(false, "hole not open at " + x + "," + y + "," + z + on);
                            break;
                        }
                    }
                }
            }
            int measured = 0;
            for (int k = 0; k < 16; k++) {
                double a = Math.PI / 16.0 + k * Math.PI / 8.0;
                if (w.rayNearPool(a)) {
                    continue;
                }
                int across = 2 * w.holeEdge(a) - 1;
                widths.add(across);
                measured++;
                boolean ok = small(l) ? across >= SMALL_ACROSS_MIN && across <= SMALL_ACROSS_MAX
                        : across >= ACROSS_MIN && across <= ACROSS_MAX;
                m.check(ok, "hole " + across + " across at heading " + k + on);
            }
            m.check(measured >= 6, "headings measured " + measured + on);
        }
        System.out.println("atoll hole across " + summary(widths));
        m.assertNone();
    }

    /**
     * The hole's wall is steep: at 32 headings (away from the ledges) the rock within 8 blocks of the hole's edge
     * stands at least 20 blocks over the foot of the wall at the edge, and the edge's top (the highest of its first
     * EDGE_ROUND columns, which the density corners round off) is within 8 blocks of the highest there, so the wall is
     * a cliff, not a slope down to a lip.
     */
    @Test
    void innerWallSteep() {
        Misses m = new Misses();
        List<Integer> falls = new ArrayList<>();
        for (IslandLayout l : sample()) {
            Island w = island(l);
            String on = " on " + who(l);
            for (int k = 0; k < 32; k++) {
                double a = k * Math.PI / 16.0 + 0.05;
                if (w.rayNearPool(a)) {
                    continue;
                }
                int r0 = w.holeEdge(a);
                m.check(r0 >= AtollIsland.SMALL_MIN - 2, "no hole at heading " + k + on);
                int[] e = w.at(a, r0);
                int foot = w.bottom(e[0], e[1]);
                int edgeTop = Integer.MIN_VALUE;
                int high = Integer.MIN_VALUE;
                for (int d = 0; d <= 8; d++) {
                    int[] p = w.at(a, r0 + d);
                    high = Math.max(high, w.top(p[0], p[1]));
                    if (d < EDGE_ROUND) {
                        edgeTop = high;
                    }
                }
                falls.add(high - foot);
                m.check(high - foot >= 20, "wall " + (high - foot) + " tall at " + e[0] + "," + e[1] + on);
                m.check(edgeTop >= high - 8, "edge top " + edgeTop + " under " + high + " at " + e[0] + "," + e[1] + on);
            }
        }
        System.out.println("atoll inner wall height within 8 of the edge " + summary(falls));
        m.assertNone();
    }

    /**
     * Round the hole the island's rock is one piece: a 6-way flood over the island's own body columns (its satellites
     * past the outline float apart by design, and a bit of one reaching in over the outline is left with it) in a box
     * round the hole and 46 blocks past its wall, from under the deepest belly to over the crest, finds one piece only
     * among those
     * reaching within 30 blocks of the wall, and that piece reaches the box's side. Nothing stands free in the hole or
     * on the ring and nothing is cut off from the rest (a crumb at the box's side, joined outside it, lies in the outer
     * 16 blocks the flood has to spare).
     */
    @Test
    void ringHoldsTogether() {
        Misses m = new Misses();
        int apart = 0;
        int pieces = 0;
        for (IslandLayout l : sample()) {
            Island w = island(l);
            int inner = w.s.radius + 30;
            int r = inner + 16;
            int x0 = w.s.hx - r;
            int z0 = w.s.hz - r;
            int n = 2 * r + 1;
            int ny = w.yHigh - w.yLow + 1;
            BitSet solid = new BitSet(n * n * ny);
            BitSet extra = new BitSet(n * n * ny);
            for (int i = 0; i < n; i++) {
                for (int k = 0; k < n; k++) {
                    if (!own(l, x0 + i, z0 + k)) {
                        continue;
                    }
                    BitSet into = OutlineGrid.normAt(l, x0 + i, z0 + k) < 1.0 ? solid : extra;
                    for (int j = 0; j < ny; j++) {
                        if (w.game(x0 + i, w.yLow + j, z0 + k) == RiverTest.STONE) {
                            into.set((i * n + k) * ny + j);
                        }
                    }
                }
            }
            BitSet seen = new BitSet(n * n * ny);
            int found = 0;
            for (int start = solid.nextSetBit(0); start >= 0; start = solid.nextSetBit(start + 1)) {
                if (seen.get(start)) {
                    continue;
                }
                ArrayDeque<Integer> queue = new ArrayDeque<>();
                queue.add(start);
                seen.set(start);
                boolean side = false;
                boolean near = false;
                boolean onExtra = false;
                int size = 0;
                while (!queue.isEmpty()) {
                    int at = queue.poll();
                    size++;
                    int i = at / ny / n;
                    int k = at / ny % n;
                    int j = at % ny;
                    side |= i == 0 || k == 0 || i == n - 1 || k == n - 1;
                    near |= Math.abs(i - r) <= inner && Math.abs(k - r) <= inner;
                    for (int[] f : FACES) {
                        int ni = i + f[0];
                        int nj = j + f[1];
                        int nk = k + f[2];
                        if (ni < 0 || nk < 0 || nj < 0 || ni >= n || nk >= n || nj >= ny) {
                            continue;
                        }
                        int next = (ni * n + nk) * ny + nj;
                        onExtra |= extra.get(next);
                        if (solid.get(next) && !seen.get(next)) {
                            seen.set(next);
                            queue.add(next);
                        }
                    }
                }
                if (!near || onExtra && !side) {
                    continue;
                }
                found++;
                if (!side || found > 1) {
                    apart += size;
                    int i = start / ny / n;
                    int k = start / ny % n;
                    m.check(false, size + " blocks " + (side ? "apart" : "standing free") + " at " + (x0 + i) + ","
                            + (w.yLow + start % ny) + "," + (z0 + k) + " on " + who(l));
                }
            }
            pieces += found;
            m.check(found == 1, found + " pieces on " + who(l));
        }
        System.out.println("atoll ring pieces " + pieces + " over " + sample().size() + " atolls, blocks apart "
                + apart);
        m.assertNone();
    }

    /**
     * The ring is low and wide: its highest ground stands 20 to 30 over the altitude, and at 32 headings (away from the
     * ledges) the run of columns with rock from the hole's edge out is at least 36 wide (a smaller atoll's 27).
     */
    @Test
    void ringIsLow() {
        Misses m = new Misses();
        List<Integer> crests = new ArrayList<>();
        List<Integer> rings = new ArrayList<>();
        for (IslandLayout l : sample()) {
            Island w = island(l);
            String on = " on " + who(l);
            int high = Integer.MIN_VALUE;
            for (int k = 0; k < 64; k++) {
                double a = k * Math.PI / 32.0;
                int r0 = w.holeEdge(a);
                for (int d = 0; d < 200; d += 2) {
                    int[] p = w.at(a, r0 + d);
                    if (!own(l, p[0], p[1])) {
                        break;
                    }
                    high = Math.max(high, w.top(p[0], p[1]));
                }
            }
            crests.add(high - l.altitude);
            m.check(high - l.altitude >= 20 && high - l.altitude <= 30, "crest " + (high - l.altitude) + on);
            for (int k = 0; k < 32; k++) {
                double a = k * Math.PI / 16.0 + 0.03;
                if (w.rayNearPool(a)) {
                    continue;
                }
                int r0 = w.holeEdge(a);
                int d = 0;
                while (d < 300) {
                    int[] p = w.at(a, r0 + d);
                    if (w.top(p[0], p[1]) == Integer.MIN_VALUE) {
                        break;
                    }
                    d++;
                }
                rings.add(d);
                m.check(d >= (small(l) ? SMALL_RING_BLOCKS : RING_BLOCKS), "ring " + d + " wide at heading " + k + on);
            }
        }
        System.out.println("atoll crest over the altitude " + summary(crests) + "; ring width " + summary(rings));
        m.assertNone();
    }

    // ---- the lagoon ----------------------------------------------------------------------------------------------

    /**
     * At 64 headings from the hole's centre the crest holds a lagoon 10 to 16 columns across (measured straight along
     * the heading between its two banks), at one level all round, 2 or 3 deep, with rock on both sides at its level;
     * headings where the water runs on inward (down a notch) are left to the fall tests.
     */
    @Test
    void lagoonAllRound() {
        Misses m = new Misses();
        List<Integer> widths = new ArrayList<>();
        List<Integer> depths = new ArrayList<>();
        int skipped = 0;
        for (IslandLayout l : sample()) {
            Island w = island(l);
            String on = " on " + who(l);
            Set<Integer> levels = new HashSet<>();
            for (int k = 0; k < 64; k++) {
                double a = k * Math.PI / 32.0 + 0.02;
                int r0 = w.holeEdge(a);
                int first = -1;
                int last = -1;
                int level = Integer.MIN_VALUE;
                for (int d = 0; d < 200; d++) {
                    int[] p = w.at(a, r0 + d);
                    int wl = w.water(p[0], p[1]);
                    if (first < 0 && wl != Integer.MIN_VALUE && wl > l.altitude + LAGOON_ABOVE) {
                        first = d;
                        level = wl;
                    }
                    if (first >= 0) {
                        if (wl != level) {
                            break;
                        }
                        last = d;
                    }
                }
                if (first < 0) {
                    m.check(false, "no lagoon at heading " + k + on);
                    continue;
                }
                int[] in = w.at(a, r0 + first - 1);
                int[] out = w.at(a, r0 + last + 1);
                if (RiverTest.water(w.game(in[0], level, in[1]))) {
                    skipped++;
                    continue;
                }
                levels.add(level);
                int[] mid = w.at(a, r0 + (first + last) / 2);
                int deep = 0;
                while (w.game(mid[0], level - deep, mid[1]) == RiverTest.SOURCE) {
                    deep++;
                }
                // Between the two bank columns, less one: the columns a diagonal heading skips count too.
                int across = (int) Math.round(Math.hypot(out[0] - in[0], out[1] - in[1])) - 1;
                widths.add(across);
                depths.add(deep);
                m.check(across >= 10 && across <= 16, "lagoon " + across + " across at heading " + k + on);
                m.check(deep >= 2 && deep <= 3, "lagoon " + deep + " deep at heading " + k + on);
                m.check(w.rock(in[0], level, in[1]) && w.rock(out[0], level, out[1]), "no bank at heading " + k + on);
            }
            m.check(levels.size() == 1, "lagoon levels " + levels + on);
        }
        System.out.println("atoll lagoon across " + summary(widths) + "; deep " + summary(depths) + "; headings down a"
                + " notch " + skipped);
        m.assertNone();
    }

    // ---- the falls -----------------------------------------------------------------------------------------------

    private static int simAt(Island w, int x, int y, int z) {
        return switch (w.game(x, y, z)) {
            case RiverTest.STONE -> FluidSim.SOLID;
            case RiverTest.SOURCE -> FluidSim.SOURCE;
            case RiverTest.SPILL -> FluidSim.flowing(7, false);
            case RiverTest.FALL -> FluidSim.flowing(8, true);
            default -> FluidSim.AIR;
        };
    }

    /**
     * One fall under radius 130, two from 130; each drops 14 to 24 blocks from its spill to its pool's water, the pool
     * rimmed all round (every pool water block has water or rock on all four sides); vanilla water ticks (FluidSim)
     * from every wet block of the lagoon, notches, falls and pools settle with no block wet that wasn't, and each fall
     * keeps flowing. Over every atoll, the island counts by falls are pinned.
     */
    @Test
    void fallsLandInTheirPools() {
        Misses m = new Misses();
        List<Integer> drops = new ArrayList<>();
        int[] big = new int[3];
        int[] smallOnes = new int[3];
        for (IslandLayout l : atolls()) {
            AtollIsland.Shape s = AtollIsland.shape(l);
            if (s.fit == AtollIsland.FIT_NONE) {
                continue;
            }
            (l.baseRadius >= AtollIsland.TWO_FALLS_RADIUS ? big : smallOnes)[s.falls.length]++;
        }
        for (IslandLayout l : sample()) {
            Island w = island(l);
            String on = " on " + who(l);
            m.check(w.s.falls.length == (l.baseRadius >= AtollIsland.TWO_FALLS_RADIUS ? 2 : 1), "falls" + on);
            List<int[]> start = new ArrayList<>();
            for (FallWorks f : w.s.falls) {
                int x = f.x(f.face + 1, 0);
                int z = f.z(f.face + 1, 0);
                int spill = Integer.MIN_VALUE;
                int pool = Integer.MIN_VALUE;
                for (int y = w.yHigh; y >= w.yLow; y--) {
                    int g = w.game(x, y, z);
                    if (g == RiverTest.SPILL && spill == Integer.MIN_VALUE) {
                        spill = y;
                    }
                    if (g == RiverTest.SOURCE) {
                        pool = y;
                        break;
                    }
                }
                m.check(spill != Integer.MIN_VALUE && pool != Integer.MIN_VALUE, "no fall at " + x + "," + z + on);
                drops.add(spill - pool);
                m.check(spill - pool >= 14 && spill - pool <= 24, "drop " + (spill - pool) + on);
                for (int y = pool + 1; y < spill; y++) {
                    m.check(w.game(x, y, z) == RiverTest.FALL, "fall broken at " + x + "," + y + "," + z + on);
                }
                // The pool's water from the fall's foot, and its rim.
                ArrayDeque<int[]> queue = new ArrayDeque<>();
                Set<Long> seen = new HashSet<>();
                queue.add(new int[] {x, z});
                seen.add(BlockPos.asLong(x, 0, z));
                int count = 0;
                while (!queue.isEmpty()) {
                    int[] c = queue.poll();
                    count++;
                    for (int[] d : SIDES) {
                        int nx = c[0] + d[0];
                        int nz = c[1] + d[1];
                        int g = w.game(nx, pool, nz);
                        m.check(RiverTest.water(g) || g == RiverTest.STONE, "pool beside air at " + nx + "," + pool + ","
                                + nz + on);
                        if (g == RiverTest.SOURCE && seen.add(BlockPos.asLong(nx, 0, nz)) && count < 400) {
                            queue.add(new int[] {nx, nz});
                        }
                    }
                }
                m.check(count >= 40 && count < 400, "pool of " + count + " columns" + on);
            }
            // Every wet block of the waterworks, from the shape's water columns, as the game holds it.
            AtollIsland.Shape s = w.s;
            int reach = (int) Math.ceil(maxCrest(s)) + 16;
            for (int x = s.hx - reach; x <= s.hx + reach; x++) {
                for (int z = s.hz - reach; z <= s.hz + reach; z++) {
                    WaterColumn col = AtollIsland.waterColumn(l, x, z);
                    if (col == null) {
                        continue;
                    }
                    int highest = Math.max(col.waterLevel, col.spillY);
                    for (int y = col.seabedY + 1; y <= highest; y++) {
                        if (RiverTest.water(w.game(x, y, z))) {
                            start.add(new int[] {x, y, z});
                        }
                    }
                }
            }
            FluidSim sim = new FluidSim((x, y, z) -> simAt(w, x, y, z));
            FluidSim.Problem p = sim.run(start, 5_000_000);
            m.check(p == null, p + on);
            for (FallWorks f : s.falls) {
                int x = f.x(f.face + 1, 0);
                int z = f.z(f.face + 1, 0);
                m.check(FluidSim.wet(sim.get(x, f.poolY + 1, z)) && FluidSim.wet(sim.get(x, f.topY - 1, z)),
                        "fall stopped at " + x + "," + z + on);
            }
        }
        System.out.println("atoll fall drops " + summary(drops) + "; falls by island under 130 " + List.of(smallOnes[0],
                smallOnes[1], smallOnes[2]) + ", from 130 " + List.of(big[0], big[1], big[2]));
        m.assertNone();
        assertEquals(List.of(0, 0), List.of(smallOnes[0] + smallOnes[2], big[0]), "falls under 130 and from 130");
    }

    private static double maxCrest(AtollIsland.Shape s) {
        double most = 0.0;
        for (float c : s.crest) {
            most = Math.max(most, c);
        }
        return most;
    }

    /**
     * {@link FallWorks#isFallBlock} is true over each fall from its pool up to the lagoon's level, and false a block
     * aside, in the pool, over the lagoon, on a paddy and on an ordinary island.
     */
    @Test
    void fallExemptOnlyOnFall() {
        for (IslandLayout l : sample()) {
            AtollIsland.Shape s = AtollIsland.shape(l);
            for (FallWorks f : s.falls) {
                for (int across = -FallWorks.NOTCH_HALF - 1; across <= FallWorks.NOTCH_HALF + 1; across++) {
                    int x = f.x(f.face + 1, across);
                    int z = f.z(f.face + 1, across);
                    boolean fall = Math.abs(across) <= FallWorks.NOTCH_HALF;
                    for (int y = f.poolY + 1; y <= f.topY; y++) {
                        assertEquals(fall, FallWorks.isFallBlock(x, y, z), "at " + x + "," + y + "," + z + " " + who(l));
                    }
                    assertFalse(FallWorks.isFallBlock(x, f.poolY, z));
                    assertFalse(FallWorks.isFallBlock(x, f.topY + 1, z));
                    assertFalse(FallWorks.isFallBlock(f.x(f.face + 2, across), f.topY - 5, f.z(f.face + 2, across)));
                }
            }
            double a = 1.0;
            double r = s.crestAt(a * AtollBuild.HEADINGS / (2.0 * Math.PI));
            assertFalse(FallWorks.isFallBlock(s.hx + (int) Math.round(r * Math.cos(a)), s.lagoonY,
                    s.hz + (int) Math.round(r * Math.sin(a))), "over the lagoon on " + who(l));
        }
        IslandLayout paddy = TerrainProbe.findLayout(i -> IslandType.isPaddy(i) && PaddyIsland.builtTerraces(i) > 0, 60);
        IslandLayout ordinary = TerrainProbe.findLayout(i -> IslandType.of(i) == IslandType.NONE && i.baseRadius >= 80,
                40);
        for (IslandLayout o : new IslandLayout[] {paddy, ordinary}) {
            assertNotNull(o);
            long[] c = centre(o);
            for (int dx = -40; dx <= 40; dx += 4) {
                for (int dz = -40; dz <= 40; dz += 4) {
                    for (int y = o.altitude - 10; y <= o.altitude + 50; y += 3) {
                        assertFalse(FallWorks.isFallBlock((int) c[0] + dx, y, (int) c[1] + dz));
                    }
                }
            }
        }
    }

    /**
     * {@link FallWorks#keepsOpenAt} is true on the lagoon's, notches', falls' and pools' columns and false elsewhere on
     * the atoll: every column holding water at the lagoon's or a pool's level in the game is kept open, and every
     * column with rock at its top and no water is not.
     */
    @Test
    void waterStaysOpen() {
        Misses m = new Misses();
        for (IslandLayout l : sample()) {
            Island w = island(l);
            AtollIsland.Shape s = w.s;
            String on = " on " + who(l);
            int open = 0;
            int reach = (int) Math.ceil(maxCrest(s)) + 16;
            for (int x = s.hx - reach; x <= s.hx + reach; x += 2) {
                for (int z = s.hz - reach; z <= s.hz + reach; z += 2) {
                    if (!own(l, x, z)) {
                        continue;
                    }
                    int part = AtollIsland.part(l, x, z);
                    boolean want = part == AtollIsland.LAGOON || part == FallWorks.NOTCH || part == FallWorks.FALL
                            || part == FallWorks.POOL;
                    m.check(want == FallWorks.keepsOpenAt(x, z), "part " + part + " at " + x + "," + z + on);
                    int water = w.water(x, z);
                    if (water == s.lagoonY || w.poolLevels.contains(water)) {
                        m.check(FallWorks.keepsOpenAt(x, z), "water left to freeze at " + x + "," + z + on);
                    } else if (water == Integer.MIN_VALUE && w.top(x, z) != Integer.MIN_VALUE) {
                        m.check(!FallWorks.keepsOpenAt(x, z), "dry ground kept open at " + x + "," + z + on);
                    }
                    open += want ? 1 : 0;
                }
            }
            m.check(open > 300, "open columns " + open + on);
        }
        IslandLayout ordinary = TerrainProbe.findLayout(i -> IslandType.of(i) == IslandType.NONE && i.baseRadius >= 70,
                40);
        long[] c = centre(ordinary);
        assertFalse(FallWorks.keepsOpenAt((int) c[0], (int) c[1]));
        m.assertNone();
    }

    /** Every lagoon, bank, notch, fall, pool, rim, ledge and life-site column, and its sides, are the island's. */
    @Test
    void waterworksOnIslandColumns() {
        Misses m = new Misses();
        for (IslandLayout l : sample()) {
            AtollIsland.Shape s = AtollIsland.shape(l);
            String on = " on " + who(l);
            int reach = (int) Math.ceil(maxCrest(s)) + 16;
            int checked = 0;
            for (int x = s.hx - reach; x <= s.hx + reach; x++) {
                for (int z = s.hz - reach; z <= s.hz + reach; z++) {
                    if (AtollIsland.waterColumn(l, x, z) == null && !AtollIsland.onLedge(l, x, z)) {
                        continue;
                    }
                    checked++;
                    boolean all = own(l, x, z);
                    for (int[] d : SIDES) {
                        all &= own(l, x + d[0], z + d[1]);
                    }
                    m.check(all, "waterworks by another island's column at " + x + "," + z + on);
                }
            }
            int[] life = AtollIsland.lifeSites(l);
            for (int i = 0; i < life.length; i += AtollIsland.SITE_STRIDE) {
                m.check(own(l, life[i], life[i + 2]), "life off the island at " + life[i] + "," + life[i + 2] + on);
            }
            m.check(checked > 1000, "columns " + checked + on);
        }
        m.assertNone();
    }

    /**
     * Every ledge floor column (rock a block over a pool's level within 14 blocks of its water, as the game lays it) is
     * within 6 blocks of a column open to the sky from the floor up.
     */
    @Test
    void ledgeSeesTheSky() {
        Misses m = new Misses();
        int worst = 0;
        for (IslandLayout l : sample()) {
            Island w = island(l);
            String on = " on " + who(l);
            int floors = 0;
            for (FallWorks f : w.s.falls) {
                int floor = f.poolY + 1;
                for (int a = f.face + 1; a <= f.poolA + 14; a++) {
                    for (int c = -14; c <= 14; c++) {
                        int x = f.x(a, c);
                        int z = f.z(a, c);
                        if (w.top(x, z) != floor || !w.nearPool(x, z, 14.0)) {
                            continue;
                        }
                        floors++;
                        int best = Integer.MAX_VALUE;
                        for (int dx = -6; dx <= 6 && best > 0; dx++) {
                            for (int dz = -6; dz <= 6; dz++) {
                                if (dx * dx + dz * dz <= 36 && w.top(x + dx, z + dz) <= floor + 1) {
                                    best = Math.min(best, (int) Math.ceil(Math.hypot(dx, dz)));
                                }
                            }
                        }
                        worst = Math.max(worst, best);
                        m.check(best <= 6, "ledge floor in the dark at " + x + "," + floor + "," + z + on);
                    }
                }
            }
            m.check(floors > 30, "ledge floors " + floors + on);
        }
        System.out.println("atoll ledge floor farthest from an open column " + worst);
        m.assertNone();
    }

    /**
     * One cache, on the lowest ledge beside its pool (within 4 columns of the pool's water): on the island, rock under
     * it and open over it at block level, with the atoll cache's loot table, every entry of which is a real thing.
     */
    @Test
    void oneCacheOnALedge() throws Exception {
        Misses m = new Misses();
        assertEquals("skylore_islands:chests/atoll_cache", SkyCaches.ATOLL_CACHE_LOOT.location().toString());
        assertEquals(9, SkyCaches.KIND_ATOLL);
        for (IslandLayout l : sample()) {
            Island w = island(l);
            int[] cache = AtollIsland.ledgeFloor(l);
            assertEquals(3, cache.length, who(l));
            String at = " at " + cache[0] + "," + cache[1] + "," + cache[2] + " on " + who(l);
            int lowest = Integer.MAX_VALUE;
            for (int level : w.poolLevels) {
                lowest = Math.min(lowest, level);
            }
            m.check(own(l, cache[0], cache[2]), "cache off the island" + at);
            m.check(w.rock(cache[0], cache[1], cache[2]), "no floor under the cache" + at);
            m.check(cache[1] == lowest + 1, "cache not on the lowest ledge" + at);
            m.check(w.nearPool(cache[0], cache[2], 4.0), "cache away from the pool" + at);
            for (int y = cache[1] + 1; y <= cache[1] + 4; y++) {
                m.check(w.game(cache[0], y, cache[2]) == RiverTest.AIR, "no room over the cache at " + y + at);
            }
        }
        try (InputStream in = AtollIslandTest.class.getResourceAsStream(
                "/data/skylore_islands/loot_table/chests/atoll_cache.json")) {
            assertNotNull(in);
            JsonObject root = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
            assertEquals("minecraft:chest", root.get("type").getAsString());
            int named = 0;
            for (JsonElement pool : root.getAsJsonArray("pools")) {
                for (JsonElement entry : pool.getAsJsonObject().getAsJsonArray("entries")) {
                    JsonObject e = entry.getAsJsonObject();
                    if (e.get("type").getAsString().equals("minecraft:item")) {
                        String name = e.get("name").getAsString();
                        m.check(BuiltInRegistries.ITEM.containsKey(ResourceLocation.parse(name)), name);
                        named++;
                    }
                }
            }
            m.check(named >= 8, "entries " + named);
        }
        m.assertNone();
    }

    /**
     * 6 to 12 sea pickles (counted in their blocks, a block holding 1 to 4) and 8 to 16 coral blocks and fans, each
     * where water stands in the game, with water over it or beside it, on a bed block that is rock painted sand; each
     * block one that lives there. Over every atoll, the pickles and corals its sites hold are in the same bands.
     */
    @Test
    void lagoonLife() {
        Misses m = new Misses();
        List<Integer> everyPickles = new ArrayList<>();
        for (IslandLayout l : atolls()) {
            int[] sites = AtollIsland.lifeSites(l);
            int p = 0;
            int c = 0;
            for (int i = 0; i < sites.length; i += AtollIsland.SITE_STRIDE) {
                BlockState b = AtollIsland.lifeBlock(l, sites[i], sites[i + 1], sites[i + 2], sites[i + 3],
                        sites[i + 4]);
                p += sites[i + 3] == AtollIsland.SEA_PICKLE ? b.getValue(SeaPickleBlock.PICKLES) : 0;
                c += sites[i + 3] == AtollIsland.SEA_PICKLE ? 0 : 1;
            }
            everyPickles.add(p);
            m.check(p >= 6 && p <= 12 && c >= 8 && c <= 16, p + " sea pickles, " + c + " corals on " + who(l));
        }
        List<Integer> pickles = new ArrayList<>();
        List<Integer> corals = new ArrayList<>();
        for (IslandLayout l : sample()) {
            Island w = island(l);
            String on = " on " + who(l);
            int[] sites = AtollIsland.lifeSites(l);
            int p = 0;
            int c = 0;
            for (int i = 0; i < sites.length; i += AtollIsland.SITE_STRIDE) {
                int x = sites[i];
                int y = sites[i + 1];
                int z = sites[i + 2];
                int kind = sites[i + 3];
                String at = " at " + x + "," + y + "," + z + on;
                BlockState b = AtollIsland.lifeBlock(l, x, y, z, kind, sites[i + 4]);
                p += kind == AtollIsland.SEA_PICKLE ? b.getValue(SeaPickleBlock.PICKLES) : 0;
                c += kind != AtollIsland.SEA_PICKLE ? 1 : 0;
                m.check(w.game(x, y, z) == RiverTest.SOURCE, "no water for the life" + at);
                boolean wet = RiverTest.water(w.game(x, y + 1, z));
                for (int[] d : SIDES) {
                    wet |= RiverTest.water(w.game(x + d[0], y, z + d[1]));
                }
                m.check(wet, "no water round the life" + at);
                m.check(w.rock(x, y - 1, z), "no bed under the life" + at);
                AtollIsland.Column col = AtollIsland.paintColumn(l, x, z);
                m.check(col != null && col.blockAt(x, y - 1, z) == Blocks.SAND.defaultBlockState(), "bed not sand" + at);
                m.check(kind == AtollIsland.SEA_PICKLE ? b.is(Blocks.SEA_PICKLE)
                        : b.getBlock().getDescriptionId().contains("coral") && !b.getBlock().getDescriptionId()
                        .contains("dead"), "life block " + b + at);
            }
            pickles.add(p);
            corals.add(c);
            m.check(p >= 6 && p <= 12, p + " sea pickles" + on);
            m.check(c >= 8 && c <= 16, c + " corals" + on);
        }
        System.out.println("atoll sea pickles " + summary(pickles) + "; corals " + summary(corals)
                + "; sea pickles over every atoll " + summary(everyPickles));
        m.assertNone();
    }

    // ---- carvers, structures, band, paint, debug -----------------------------------------------------------------

    /**
     * Carvers stay out of each notch's rock, the rock behind each fall from its pool to the lagoon, and each ledge;
     * they may still cut the ring away from the waterworks.
     */
    @Test
    void carversKeepOffTheFalls() {
        Misses m = new Misses();
        for (IslandLayout l : sample()) {
            AtollIsland.Shape s = AtollIsland.shape(l);
            String on = " on " + who(l);
            for (FallWorks f : s.falls) {
                for (int a = f.notchFrom + 1; a <= f.face; a++) {
                    for (int c = -FallWorks.NOTCH_HALF - 1; c <= FallWorks.NOTCH_HALF + 1; c++) {
                        int y = s.lagoonY - FallWorks.NOTCH_DEPTH - 2;
                        m.check(IslandWater.shouldSkipCarver(f.x(a, c), y, f.z(a, c)), "carver under the notch at "
                                + f.x(a, c) + "," + y + "," + f.z(a, c) + on);
                    }
                }
                for (int y = f.poolY; y <= s.lagoonY; y += 2) {
                    for (int c = -4; c <= 4; c++) {
                        m.check(IslandWater.shouldSkipCarver(f.x(f.face - 1, c), y, f.z(f.face - 1, c)),
                                "carver behind the fall at " + f.x(f.face - 1, c) + "," + y + "," + f.z(f.face - 1, c)
                                + on);
                    }
                }
                for (int y = f.poolY - FallWorks.POOL_DEPTH - 12; y <= f.poolY + 1; y += 2) {
                    for (int c = -6; c <= 6; c += 3) {
                        int a = f.poolA + 2;
                        m.check(IslandWater.shouldSkipCarver(f.x(a, c), y, f.z(a, c)), "carver in the ledge at "
                                + f.x(a, c) + "," + y + "," + f.z(a, c) + on);
                    }
                }
            }
            double a = 2.5;
            double r = s.crestAt(a * AtollBuild.HEADINGS / (2.0 * Math.PI)) - s.halfAt(a * AtollBuild.HEADINGS
                    / (2.0 * Math.PI)) - AtollIsland.BANK_W - 3;
            int x = s.hx + (int) Math.round(r * Math.cos(a));
            int z = s.hz + (int) Math.round(r * Math.sin(a));
            if (AtollIsland.part(l, x, z) == AtollIsland.NONE && !AtollIsland.treeless(l, x, z)) {
                m.check(!IslandWater.shouldSkipCarver(x, l.altitude, z), "carver kept off the ring at " + x + "," + z
                        + on);
            }
        }
        m.assertNone();
    }

    /** Structures are kept off the hole's columns. */
    @Test
    void structuresBlockedOverTheHole() {
        Misses m = new Misses();
        for (IslandLayout l : sample()) {
            AtollIsland.Shape s = AtollIsland.shape(l);
            for (int x = s.hx - s.radius; x <= s.hx + s.radius; x += 4) {
                for (int z = s.hz - s.radius; z <= s.hz + s.radius; z += 4) {
                    if (Math.hypot(x - s.hx, z - s.hz) < s.radius) {
                        m.check(own(l, x, z), "hole column not the island's at " + x + "," + z + " on " + who(l));
                        m.check(IslandType.structureBlockedAt(x, z), "structure allowed over the hole at " + x + "," + z
                                + " on " + who(l));
                    }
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
     * The lagoon's paint depends on the position alone: the same whatever order the columns are asked in, and the same
     * from a shape built afresh, cold, as from the one the test built.
     */
    @Test
    void paintIsPerBlock() {
        for (IslandLayout l : sample().subList(0, 3)) {
            AtollIsland.Shape s = AtollIsland.shape(l);
            int reach = (int) Math.ceil(maxCrest(s)) + 16;
            Map<Long, BlockState> first = new HashMap<>();
            for (int pass = 0; pass < 2; pass++) {
                int checked = 0;
                for (int x = s.hx - reach; x <= s.hx + reach; x += 3) {
                    for (int z = s.hz - reach; z <= s.hz + reach; z += 3) {
                        AtollIsland.Column col = AtollIsland.paintColumn(l, x, z);
                        if (col == null) {
                            continue;
                        }
                        for (int y = col.bottomY(); y <= col.topY(); y++) {
                            BlockState b = col.blockAt(x, y, z);
                            AtollIsland.Column other = AtollIsland.paintColumn(l, x + 1, z - 2);
                            if (other != null) {
                                other.blockAt(x + 1, y + 1, z - 2);
                            }
                            assertEquals(b, AtollIsland.paintColumn(l, x, z).blockAt(x, y, z), x + "," + y + "," + z);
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
                for (IslandLayout o : atolls()) {
                    o.typeShape = null;
                }
                AtollIsland.forgetShapes();
                assertTrue(AtollIsland.shape(l) != s, "shape not built again");
            }
        }
    }

    /**
     * Where the debug command lands on an atoll ({@link AtollIsland#ringTop}) is over the ring, not over its hole: on
     * a bank's top block, rock under it and open over it at block level.
     */
    @Test
    void landingOverTheRing() {
        Misses m = new Misses();
        for (IslandLayout l : sample()) {
            Island w = island(l);
            int[] top = AtollIsland.ringTop(l);
            String on = " on " + who(l);
            m.check(AtollIsland.part(l, top[0], top[2]) == AtollIsland.BANK, "landing off the banks" + on);
            m.check(own(l, top[0], top[2]) && !AtollIsland.inHole(l, top[0], top[2]), "landing off the ring" + on);
            m.check(w.rock(top[0], top[1], top[2]), "no rock under the landing" + on);
            m.check(w.game(top[0], top[1] + 1, top[2]) == RiverTest.AIR && w.game(top[0], top[1] + 2, top[2])
                    == RiverTest.AIR, "no room over the landing" + on);
        }
        m.assertNone();
    }

    /**
     * Trees are kept off the waterworks (every column holding water at the lagoon's or a pool's level in the game and
     * every ledge floor) and allowed on the ring 6 or more columns from any water and 20 from a pool.
     */
    @Test
    void noTreesOnTheWaterworks() {
        Misses m = new Misses();
        for (IslandLayout l : sample()) {
            Island w = island(l);
            AtollIsland.Shape s = w.s;
            String on = " on " + who(l);
            int reach = (int) Math.ceil(maxCrest(s)) + 20;
            int ring = 0;
            for (int x = s.hx - reach; x <= s.hx + reach; x += 3) {
                for (int z = s.hz - reach; z <= s.hz + reach; z += 3) {
                    if (!own(l, x, z)) {
                        continue;
                    }
                    int water = w.water(x, z);
                    int top = w.top(x, z);
                    if (water == s.lagoonY || w.poolLevels.contains(water) || w.poolLevels.contains(top - 1)
                            && w.nearPool(x, z, 14.0)) {
                        m.check(IslandType.treelessAt(x, z), "tree allowed on the waterworks at " + x + "," + z + on);
                    } else if (top != Integer.MIN_VALUE && water == Integer.MIN_VALUE && dryAround(w, x, z, 6)
                            && !w.nearPool(x, z, 20.0)) {
                        ring++;
                        m.check(!IslandType.treelessAt(x, z), "tree kept off the ring at " + x + "," + z + on);
                    }
                }
            }
            m.check(ring > 50, "ring columns " + ring + on);
        }
        m.assertNone();
    }

    private static boolean dryAround(Island w, int x, int z, int reach) {
        for (int dx = -reach; dx <= reach; dx += 2) {
            for (int dz = -reach; dz <= reach; dz += 2) {
                if (w.water(x + dx, z + dz) != Integer.MIN_VALUE) {
                    return false;
                }
            }
        }
        return true;
    }

    // ---- kept size and chunk order -------------------------------------------------------------------------------

    /**
     * Islands of radius {@code min} to {@code max} with an atoll's or a paddy's shape (archetype 0, 2 or 3, not mega)
     * within 200 cells, at most 40 of them: whatever their type, the largest a kept shape is built on.
     */
    static List<IslandLayout> largestIslands(int min, int max) {
        List<IslandLayout> out = new ArrayList<>();
        TerrainProbe.findLayout(l -> {
            if (out.size() < 40 && !l.mega && l.baseRadius >= min && l.baseRadius <= max
                    && (l.archetype == 0 || l.archetype == 2 || l.archetype == 3)) {
                out.add(l);
            }
            return false;
        }, 200);
        return out;
    }

    /**
     * The kept shape stays small (the distance grid and per-heading lists, no per-block arrays) and cheap to build,
     * over every atoll and on the biggest islands an atoll can be.
     */
    @Test
    void shapeStaysSmall() {
        long most = 0;
        long worst = 0;
        long total = 0;
        // Built once over every atoll first, so the timing is of the build, not of the code warming up.
        for (int pass = 0; pass < 2; pass++) {
            for (IslandLayout l : atolls()) {
                l.typeShape = null;
            }
            AtollIsland.forgetShapes();
            if (pass == 0) {
                for (IslandLayout l : atolls()) {
                    AtollIsland.retainedBytes(l);
                }
            }
        }
        for (IslandLayout l : atolls()) {
            long start = System.nanoTime();
            long bytes = AtollIsland.retainedBytes(l);
            long took = System.nanoTime() - start;
            worst = Math.max(worst, took);
            total += took;
            most = Math.max(most, bytes);
        }
        long largest = 0;
        List<IslandLayout> big = largestIslands(165, 170);
        for (IslandLayout l : big) {
            largest = Math.max(largest, new AtollIsland.Shape(l).retainedBytes());
        }
        System.out.printf("atoll shapes: %d islands, mean build %.2f ms, worst %.2f ms, most kept %d bytes; %d of"
                + " radius 165 to 170, most kept %d bytes%n", atolls().size(), total / 1e6 / atolls().size(),
                worst / 1e6, most, big.size(), largest);
        assertTrue(most < 64 * 1024 && largest < 64 * 1024, "kept shape " + most + " and " + largest + " bytes");
        assertTrue(big.size() >= 10, "islands of radius 165 to 170 " + big.size());
        assertFalse(atolls().isEmpty());
    }

    /**
     * Drops every kept atoll shape (on the test's layouts, the terrain's and the shared builds), warms the other sample
     * islands' column and water caches, then has the game's water cache build {@code l}'s shape again while it fills
     * the chunk over column (px, pz) (or, where that cache already held it, the uncached water it fills from).
     */
    private static void rebuildInsideWaterFill(IslandLayout l, int px, int pz) {
        for (IslandLayout o : atolls()) {
            o.typeShape = null;
        }
        com.skylore.islands.worldgen.IslandLayout.layoutContaining(px, pz).typeShape = null;
        TerrainProbe.layoutOfCell(l.cellX, l.cellZ).typeShape = null;
        AtollIsland.forgetShapes();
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

    /** Every column's part, hole and paint over the island's box, chunk by chunk, forwards or backwards. */
    private static Map<String, Object> sweep(IslandLayout l, boolean forwards) {
        long[] c = centre(l);
        int reach = (int) (l.baseRadius * com.skylore.islands.worldgen.IslandLayout.MAX_SHAPE_SCALE);
        int x0 = (int) (c[0] - reach) >> 4;
        int x1 = (int) (c[0] + reach) >> 4;
        int z0 = (int) (c[1] - reach) >> 4;
        int z1 = (int) (c[1] + reach) >> 4;
        Map<String, Object> out = new HashMap<>();
        int[] sites = AtollIsland.lifeSites(l);
        for (int i = 0; i <= x1 - x0; i++) {
            for (int k = 0; k <= z1 - z0; k++) {
                int chx = forwards ? x0 + i : x1 - i;
                int chz = forwards ? z0 + k : z1 - k;
                for (int x = chx << 4; x < (chx << 4) + 16; x++) {
                    for (int z = chz << 4; z < (chz << 4) + 16; z++) {
                        int part = AtollIsland.part(l, x, z);
                        boolean hole = AtollIsland.inHole(l, x, z);
                        if (part == AtollIsland.NONE && !hole) {
                            continue;
                        }
                        AtollIsland.Column col = AtollIsland.paintColumn(l, x, z);
                        StringBuilder b = new StringBuilder().append(part).append(hole);
                        if (col != null) {
                            for (int y = col.bottomY(); y <= col.topY(); y++) {
                                b.append(col.blockAt(x, y, z));
                            }
                        }
                        out.put(x + "," + z, b.toString());
                    }
                }
                for (int q = 0; q < sites.length; q += AtollIsland.SITE_STRIDE) {
                    if (sites[q] >> 4 == chx && sites[q + 2] >> 4 == chz) {
                        out.put("site " + sites[q] + "," + sites[q + 1] + "," + sites[q + 2], sites[q + 3]);
                    }
                }
            }
        }
        return out;
    }

    /**
     * The lagoon, hole, falls and life come out the same from a shape built in the test and from one built afresh,
     * cold, inside the game's water cache filling a chunk on the lagoon, after other islands' caches were warmed,
     * swept chunk by chunk the other way round.
     */
    @Test
    void sameWhateverChunkOrder() {
        Misses m = new Misses();
        for (IslandLayout l : sample()) {
            String on = " on " + who(l);
            AtollIsland.Shape s = AtollIsland.shape(l);
            int[] sites = AtollIsland.lifeSites(l);
            int[] cache = AtollIsland.ledgeFloor(l);
            int[] landing = AtollIsland.ringTop(l);
            Map<String, Object> forward = sweep(l, true);
            rebuildInsideWaterFill(l, sites[0], sites[2]);
            IslandLayout filled = com.skylore.islands.worldgen.IslandLayout.layoutContaining(sites[0], sites[2]);
            m.check(filled.typeShape instanceof AtollIsland.Shape, "shape not built by the water" + on);
            m.check(AtollIsland.shape(l) != s, "shape not built again" + on);
            Map<String, Object> back = sweep(l, false);
            m.check(!forward.isEmpty() && forward.equals(back), "atoll differs" + on);
            m.check(java.util.Arrays.equals(sites, AtollIsland.lifeSites(l)), "life differs" + on);
            m.check(java.util.Arrays.equals(cache, AtollIsland.ledgeFloor(l)), "cache differs" + on);
            m.check(java.util.Arrays.equals(landing, AtollIsland.ringTop(l)), "landing differs" + on);
        }
        m.assertNone();
    }
}
