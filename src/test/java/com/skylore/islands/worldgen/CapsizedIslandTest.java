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
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CapsizedIslandTest {
    private static final int HALF = 100;
    /** Islands the block-level tests walk, spread over the radius range. */
    private static final int SAMPLE = 10;
    /** Islands of each kind {@link #noMoreLooseRimBlocksThanOrdinaryIslands} walks, 32 rim points each. */
    private static final int RIM_ISLANDS = 40;
    /** Rim points with a loose block the capsized islands may show whatever the ordinary ones do. */
    private static final int LOOSE_ALLOWANCE = 3;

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
        for (int type = IslandType.SHATTERED; type <= IslandType.LAST; type++) {
            SkyloreConfig.setIslandTypeChanceOverride(type, null);
        }
        TerrainProbe.useSeed(TerrainProbe.SEED);
    }

    private static List<IslandLayout> capsized() {
        List<IslandLayout> out = new ArrayList<>();
        for (int cx = -HALF; cx < HALF; cx++) {
            for (int cz = -HALF; cz < HALF; cz++) {
                IslandLayout l = TerrainProbe.layoutOfCell(cx, cz);
                if (l != null && l.archetype >= 0 && IslandType.isCapsized(l)) {
                    out.add(l);
                }
            }
        }
        return out;
    }

    private static List<IslandLayout> sample() {
        List<IslandLayout> all = new ArrayList<>(capsized());
        assertTrue(all.size() >= SAMPLE, "capsized islands " + all.size());
        all.sort((a, b) -> Integer.compare(a.baseRadius, b.baseRadius));
        List<IslandLayout> out = new ArrayList<>();
        for (int i = 0; i < SAMPLE; i++) {
            out.add(all.get(i * (all.size() - 1) / (SAMPLE - 1)));
        }
        return out;
    }

    private static String who(IslandLayout l) {
        return "cell " + l.cellX + "," + l.cellZ + " radius " + l.baseRadius;
    }

    private static double normDist(IslandLayout l, int x, int z) {
        double wx = x + com.skylore.islands.worldgen.IslandLayout.warpOffsetX(x, z);
        double wz = z + com.skylore.islands.worldgen.IslandLayout.warpOffsetZ(x, z);
        double dx = wx - l.centerX;
        double dz = wz - l.centerZ;
        return Math.hypot(dx, dz) / Volcano.effectiveRadius(l, Math.atan2(dz, dx));
    }

    /** Warped blocks from block column (x, z) in to the outline: negative outside the body. */
    private static double rimDistance(IslandLayout l, int x, int z) {
        double wx = x + com.skylore.islands.worldgen.IslandLayout.warpOffsetX(x, z);
        double wz = z + com.skylore.islands.worldgen.IslandLayout.warpOffsetZ(x, z);
        double dx = wx - l.centerX;
        double dz = wz - l.centerZ;
        double eff = Volcano.effectiveRadius(l, Math.atan2(dz, dx));
        return eff - Math.hypot(dx, dz);
    }

    /** True when a column off the body lies within {@code blocks} blocks of block column (x, z). */
    private static boolean nearOutline(IslandLayout l, int x, int z, int blocks) {
        for (int d = 1; d <= blocks; d++) {
            for (int a = 0; a < 16; a++) {
                double t = a * Math.PI / 8;
                if (normDist(l, x + (int) Math.round(d * Math.cos(t)), z + (int) Math.round(d * Math.sin(t))) >= 1.0) {
                    return true;
                }
            }
        }
        return false;
    }

    private interface ColumnVisitor {
        void at(int x, int z);
    }

    private static long[] centre(IslandLayout l) {
        return com.skylore.islands.worldgen.IslandLayout.unwarp(l.centerX, l.centerZ);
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

    private static final Set<net.minecraft.world.level.block.Block> BANDS = Set.of(Blocks.STONE, Blocks.TUFF,
            Blocks.ANDESITE, Blocks.GRANITE, Blocks.CALCITE);
    private static final Set<net.minecraft.world.level.block.Block> SHALLOW = Set.of(Blocks.COAL_ORE, Blocks.IRON_ORE,
            Blocks.COPPER_ORE);
    private static final Set<net.minecraft.world.level.block.Block> DEEP = Set.of(Blocks.GOLD_ORE, Blocks.REDSTONE_ORE,
            Blocks.LAPIS_ORE);

    private static boolean isOre(BlockState s) {
        return s != null && !BANDS.contains(s.getBlock());
    }

    /** The highest solid block of column (x, z) at or under {@code from}, or Integer.MIN_VALUE when there is none. */
    private static int rockTop(int x, int z, int from) {
        for (int y = Math.min(from, TerrainProbe.MAX_Y - 1); y >= TerrainProbe.MIN_Y; y--) {
            if (TerrainProbe.solid(x, y, z)) {
                return y;
            }
        }
        return Integer.MIN_VALUE;
    }

    private static boolean exposed(int x, int y, int z) {
        return TerrainProbe.solid(x, y, z) && (!TerrainProbe.solid(x + 1, y, z) || !TerrainProbe.solid(x - 1, y, z)
                || !TerrainProbe.solid(x, y, z + 1) || !TerrainProbe.solid(x, y, z - 1));
    }

    // ---- tests -----------------------------------------------------------------------------------------------

    /**
     * The designed tilt is 20 to 30 degrees, and the real surface follows it: a plane fitted to the top of the body's
     * inner columns slopes within 1.5 degrees of it and rises along the island's heading.
     */
    @Test
    void tiltWithinTwentyToThirty() {
        for (IslandLayout l : sample()) {
            double tilt = Math.toDegrees(CapsizedIsland.tiltRadians(l));
            assertTrue(tilt >= 20.0 && tilt <= 30.0, "tilt " + tilt + " on " + who(l));
            // Least squares y = a + b x + c z, about the centre.
            long[] c = centre(l);
            double[][] m = new double[3][3];
            double[] v = new double[3];
            forBody(l, 4, (x, z) -> {
                // Where the warp squeezes the outline close, a column this far in can be at the face, or past it.
                if (normDist(l, x, z) >= 0.7 || CapsizedIsland.cliffColumn(l, x, z) != null) {
                    return;
                }
                int y = TerrainProbe.surfaceY(x, z);
                double[] r = {1.0, x - c[0], z - c[1]};
                for (int i = 0; i < 3; i++) {
                    for (int k = 0; k < 3; k++) {
                        m[i][k] += r[i] * r[k];
                    }
                    v[i] += r[i] * y;
                }
            });
            double[] fit = solve(m, v);
            double slope = Math.toDegrees(Math.atan(Math.hypot(fit[1], fit[2])));
            assertTrue(Math.abs(slope - tilt) <= 1.5, "fitted slope " + slope + " for tilt " + tilt + " on " + who(l));
            double[] h = CapsizedIsland.heading(l);
            double off = Math.toDegrees(Math.abs(angleBetween(Math.atan2(fit[2], fit[1]), Math.atan2(h[1], h[0]))));
            assertTrue(off <= 10.0, "uphill " + off + " degrees off the heading on " + who(l));
        }
    }

    private static double angleBetween(double a, double b) {
        double d = a - b;
        while (d > Math.PI) {
            d -= 2.0 * Math.PI;
        }
        while (d < -Math.PI) {
            d += 2.0 * Math.PI;
        }
        return d;
    }

    private static double[] solve(double[][] m, double[] v) {
        int n = v.length;
        double[][] a = new double[n][n + 1];
        for (int i = 0; i < n; i++) {
            System.arraycopy(m[i], 0, a[i], 0, n);
            a[i][n] = v[i];
        }
        for (int p = 0; p < n; p++) {
            int best = p;
            for (int r = p + 1; r < n; r++) {
                if (Math.abs(a[r][p]) > Math.abs(a[best][p])) {
                    best = r;
                }
            }
            double[] t = a[p];
            a[p] = a[best];
            a[best] = t;
            for (int r = 0; r < n; r++) {
                if (r != p) {
                    double f = a[r][p] / a[p][p];
                    for (int k = p; k <= n; k++) {
                        a[r][k] -= f * a[p][k];
                    }
                }
            }
        }
        double[] out = new double[n];
        for (int i = 0; i < n; i++) {
            out[i] = a[i][n] / a[i][i];
        }
        return out;
    }

    /** One block uphill along the heading's main axis changes the surface by at most a block, almost everywhere. */
    @Test
    void slopeWalkable() {
        for (IslandLayout l : sample()) {
            double[] h = CapsizedIsland.heading(l);
            int sx = Math.abs(h[0]) >= Math.abs(h[1]) ? (int) Math.signum(h[0]) : 0;
            int sz = sx == 0 ? (int) Math.signum(h[1]) : 0;
            int[] n = new int[2];
            forBody(l, 3, (x, z) -> {
                if (normDist(l, x, z) >= 0.8 || normDist(l, x + sx, z + sz) >= 0.8
                        || CapsizedIsland.cliffColumn(l, x, z) != null
                        || CapsizedIsland.cliffColumn(l, x + sx, z + sz) != null) {
                    return;
                }
                n[0]++;
                n[1] += Math.abs(TerrainProbe.surfaceY(x + sx, z + sz) - TerrainProbe.surfaceY(x, z)) <= 1 ? 1 : 0;
            });
            assertTrue(n[0] > 200, "moves " + n[0] + " on " + who(l));
            double share = n[1] / (double) n[0];
            assertTrue(share >= 0.95, "walkable share " + share + " of " + n[0] + " on " + who(l));
        }
    }

    /**
     * Across the high rim (along the rise heading, which meets the outline square on at its highest point, and beside
     * it), the face stands solid from its top down for most of its height, and the column three blocks past the
     * outermost solid one is open air over the whole of it. The face is one of the three outermost solid columns the
     * line crosses: where the face falls just past a column, the interpolation leaves that column rock over only part
     * of the height, and a line crossing the face aslant can meet two such. Lines that only graze the outline, past the
     * tip of a lobe, are left out.
     */
    @Test
    void highSideIsASheerFace() {
        int total = 0;
        for (IslandLayout l : sample()) {
            double face = CapsizedIsland.faceHeight(l);
            assertTrue(face >= 20.0 && face <= 40.0, "face " + face + " on " + who(l));
            long[] c = centre(l);
            double[] high = highPoint(l);
            double[] h = CapsizedIsland.heading(l);
            int lines = 0;
            for (int side = -16; side <= 16; side += 8) {
                double bx = c[0] + 0.5 + high[0] - side * h[1];
                double bz = c[1] + 0.5 + high[1] + side * h[0];
                // The body columns the line crosses, in order out along the heading, with where along it.
                List<int[]> crossed = new ArrayList<>();
                for (double t = -60.0; t <= 40.0; t += 0.5) {
                    int x = (int) Math.floor(bx + h[0] * t);
                    int z = (int) Math.floor(bz + h[1] * t);
                    int[] lastSeen = crossed.isEmpty() ? null : crossed.get(crossed.size() - 1);
                    if ((lastSeen == null || lastSeen[0] != x || lastSeen[1] != z)
                            && normDist(l, x, z) < 1.0 && TerrainProbe.surfaceY(x, z) != Integer.MIN_VALUE) {
                        crossed.add(new int[] {x, z, (int) Math.round(t)});
                    }
                }
                if (crossed.size() < 16) {
                    continue;
                }
                lines++;
                int[] outer = crossed.get(crossed.size() - 1);
                int[] best = outer;
                int run = run(outer[0], outer[1]);
                for (int k = 2; k <= 3; k++) {
                    int[] inner = crossed.get(crossed.size() - k);
                    if (run(inner[0], inner[1]) > run) {
                        best = inner;
                        run = run(inner[0], inner[1]);
                    }
                }
                int top = TerrainProbe.surfaceY(best[0], best[1]);
                String at = " at " + best[0] + "," + top + "," + best[1] + " (" + side + " blocks aside) on " + who(l);
                assertTrue(run >= face - 4, "face only " + run + " of " + face + at);
                int ox = (int) Math.floor(bx + h[0] * (outer[2] + 3));
                int oz = (int) Math.floor(bz + h[1] * (outer[2] + 3));
                for (int y = top; y > top - run; y--) {
                    assertTrue(!TerrainProbe.solid(ox, y, oz), "rock beyond the face at " + ox + "," + y + "," + oz + at);
                }
            }
            assertTrue(lines >= 1, "no line across the high rim of " + who(l));
            total += lines;
        }
        assertTrue(total >= 3 * SAMPLE, "lines across the high rims " + total);
    }

    /** Solid blocks from the top of column (x, z) down to the first air. */
    private static int run(int x, int z) {
        int top = TerrainProbe.surfaceY(x, z);
        int run = 0;
        while (TerrainProbe.solid(x, top - run, z)) {
            run++;
        }
        return run;
    }

    /**
     * The outline's highest point in block space, from the block column under the centre: of 64 points round the
     * outline, the one farthest along the rise heading.
     */
    private static double[] highPoint(IslandLayout l) {
        long[] c = centre(l);
        double[] h = CapsizedIsland.heading(l);
        double best = Double.NEGATIVE_INFINITY;
        double[] point = null;
        for (int i = 0; i < 64; i++) {
            double a = i * 2.0 * Math.PI / 64;
            double r = Volcano.effectiveRadius(l, a);
            long[] b = com.skylore.islands.worldgen.IslandLayout.unwarp(l.centerX + r * Math.cos(a), l.centerZ + r * Math.sin(a));
            double along = (b[0] - c[0]) * h[0] + (b[1] - c[1]) * h[1];
            if (along > best) {
                best = along;
                point = new double[] {b[0] - c[0], b[1] - c[1]};
            }
        }
        return point;
    }

    /**
     * At 32 points round the rim, high side and low side alike, every solid block within 6 blocks of the outline is
     * joined through solid blocks to the island's body further in: nothing floats off the rim.
     */
    @Test
    void rimsHoldTogetherAtBlockLevel() {
        for (IslandLayout l : sample()) {
            List<String> loose = looseRimPoints(l);
            assertTrue(loose.isEmpty(), loose.toString());
        }
    }

    /**
     * Loose blocks off the rim are about as rare on capsized islands as on ordinary ones of the same sizes and
     * archetypes: the warp's wavering outline leaves the odd one on any island, but the tilted rims and the cut face
     * must not add to them. The ordinary islands are taken with every type's chance at 0, so later types do not change
     * them; the capsized count may reach the ordinary count or a small allowance, whichever is higher.
     */
    @Test
    void noMoreLooseRimBlocksThanOrdinaryIslands() {
        List<IslandLayout> caps = capsized();
        assertTrue(caps.size() >= RIM_ISLANDS, "only " + caps.size() + " capsized islands");
        int capsizedLoose = 0;
        for (IslandLayout l : caps.subList(0, RIM_ISLANDS)) {
            capsizedLoose += looseRimPoints(l).size();
        }
        for (int type = IslandType.SHATTERED; type <= IslandType.LAST; type++) {
            SkyloreConfig.setIslandTypeChanceOverride(type, 0);
        }
        List<IslandLayout> ordinary = new ArrayList<>();
        for (int cx = -HALF; cx < HALF && ordinary.size() < RIM_ISLANDS; cx++) {
            for (int cz = -HALF; cz < HALF && ordinary.size() < RIM_ISLANDS; cz++) {
                IslandLayout l = TerrainProbe.layoutOfCell(cx, cz);
                if (l != null && l.archetype >= 0 && !l.mega && (l.archetype == 0 || l.archetype == 2 || l.archetype == 3)
                        && l.baseRadius >= 45 && l.baseRadius <= 110 && !Volcano.isVolcano(l)
                        && ((cx * 31 + cz) & 7) == 0) {
                    assertEquals(IslandType.NONE, IslandType.of(l), who(l));
                    ordinary.add(l);
                }
            }
        }
        assertEquals(RIM_ISLANDS, ordinary.size(), "ordinary islands found");
        int ordinaryLoose = 0;
        for (IslandLayout l : ordinary) {
            ordinaryLoose += looseRimPoints(l).size();
        }
        assertTrue(capsizedLoose <= Math.max(ordinaryLoose, LOOSE_ALLOWANCE), "rim points with loose blocks over "
                + RIM_ISLANDS + " islands: capsized " + capsizedLoose + ", ordinary " + ordinaryLoose);
    }

    /** One line per rim point (of 32) with a loose block within 6 blocks of the outline of {@code l}. */
    private static List<String> looseRimPoints(IslandLayout l) {
        int box = 12;
        List<String> out = new ArrayList<>();
        long[] c = centre(l);
        for (int p = 0; p < 32; p++) {
            String loose = null;
            double a = p * (2.0 * Math.PI / 32);
            // The outermost body column along this direction from the centre.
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
            int hi = Integer.MIN_VALUE;
            for (int dx = -box; dx <= box; dx++) {
                for (int dz = -box; dz <= box; dz++) {
                    hi = Math.max(hi, TerrainProbe.surfaceY(rx + dx, rz + dz));
                }
            }
            int lo = Math.max(TerrainProbe.MIN_Y, hi - 140);
            int side = 2 * box + 1;
            int height = hi - lo + 1;
            // 0 air, 1 solid, 2 joined to the inside. Rock further in, or running on past the box, counts as the
            // inside.
            byte[] grid = new byte[side * side * height];
            ArrayDeque<int[]> queue = new ArrayDeque<>();
            for (int dx = -box; dx <= box; dx++) {
                for (int dz = -box; dz <= box; dz++) {
                    boolean inner = rimDistance(l, rx + dx, rz + dz) >= 9.0 || Math.abs(dx) == box || Math.abs(dz) == box;
                    for (int y = lo; y <= hi; y++) {
                        if (TerrainProbe.solid(rx + dx, y, rz + dz)) {
                            int i = ((dx + box) * side + (dz + box)) * height + (y - lo);
                            boolean joined = inner || y == lo;
                            grid[i] = (byte) (joined ? 2 : 1);
                            if (joined) {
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
                    if (grid[at] == 1) {
                        grid[at] = 2;
                        queue.add(new int[] {i, k, y});
                    }
                }
            }
            for (int dx = -box; dx <= box; dx++) {
                for (int dz = -box; dz <= box; dz++) {
                    double rim = rimDistance(l, rx + dx, rz + dz);
                    if (Math.abs(rim) > 6.0) {
                        continue;
                    }
                    for (int y = lo; y <= hi; y++) {
                        int i = ((dx + box) * side + (dz + box)) * height + (y - lo);
                        if (grid[i] == 1 && loose == null) {
                            loose = "loose block at " + (rx + dx) + "," + y + "," + (rz + dz) + " near rim point " + p
                                    + " on " + who(l);
                        }
                    }
                }
            }
            if (loose != null) {
                out.add(loose);
            }
        }
        return out;
    }

    /**
     * The body stays inside the band its columns fill: no block over Y 304, over the band's top or over the high side
     * {@code fits} allowed for, and none under the band's lowest 12 blocks.
     */
    @Test
    void bodyInBand() {
        for (IslandLayout l : sample()) {
            double allowed = l.altitude + CapsizedIsland.faceHeight(l)
                    + StrictMath.tan(CapsizedIsland.tiltRadians(l)) * CapsizedIsland.maxReach(l) + 8;
            int[] extent = {Integer.MIN_VALUE, Integer.MAX_VALUE};
            int floor = l.altitude - com.skylore.islands.worldgen.IslandLayout.Y_PAD_BELOW;
            forBody(l, 5, (x, z) -> {
                int top = TerrainProbe.surfaceY(x, z);
                extent[0] = Math.max(extent[0], top);
                for (int y = Math.max(TerrainProbe.MIN_Y, floor - 4); y < top; y++) {
                    if (TerrainProbe.solid(x, y, z)) {
                        extent[1] = Math.min(extent[1], y);
                        break;
                    }
                }
            });
            assertTrue(extent[0] <= 304, "top " + extent[0] + " on " + who(l));
            assertTrue(extent[0] <= l.altitude + com.skylore.islands.worldgen.IslandLayout.Y_PAD_ABOVE,
                    "top " + extent[0] + " over the band on " + who(l));
            assertTrue(extent[0] <= allowed, "top " + extent[0] + " over the allowed " + allowed + " on " + who(l));
            assertTrue(extent[1] >= Math.max(TerrainProbe.MIN_Y, floor + 12), "bottom " + extent[1] + " on " + who(l));
        }
    }

    /**
     * The cliff's blocks come in bands of stone, tuff, andesite, granite and calcite, at least three of them on each
     * face, and a band is a function of the height over the tilted plane: blocks at the same height over it match.
     */
    @Test
    void strataOnTheCliff() {
        for (IslandLayout l : sample()) {
            int bandHeight = CapsizedIsland.bandHeight(l);
            assertTrue(bandHeight >= 3 && bandHeight <= 5, "band height " + bandHeight + " on " + who(l));
            Map<Long, BlockState> byBand = new HashMap<>();
            Set<net.minecraft.world.level.block.Block> seen = new HashSet<>();
            int[] checked = new int[1];
            forBody(l, 1, (x, z) -> {
                CapsizedIsland.Column col = CapsizedIsland.cliffColumn(l, x, z);
                if (col == null) {
                    return;
                }
                int top = TerrainProbe.surfaceY(x, z);
                for (int y = top; y > top - 20; y--) {
                    if (!exposed(x, y, z)) {
                        continue;
                    }
                    BlockState s = col.blockAt(x, y, z);
                    if (isOre(s)) {
                        continue;
                    }
                    assertTrue(s != null && BANDS.contains(s.getBlock()), s + " on the cliff at " + x + "," + y + "," + z);
                    seen.add(s.getBlock());
                    long band = (long) Math.floor((y - CapsizedIsland.riseAt(l, x, z)) / bandHeight);
                    BlockState had = byBand.putIfAbsent(band, s);
                    assertTrue(had == null || had == s, "band " + band + " is both " + had + " and " + s + " on " + who(l));
                    checked[0]++;
                }
            });
            assertTrue(checked[0] > 200, "face blocks " + checked[0] + " on " + who(l));
            assertTrue(seen.size() >= 3, "bands " + seen + " on " + who(l));
        }
    }

    /**
     * About one exposed block in 12 of the seam's stripe, its depth under the column's top as the terrain draws it, is
     * ore, nowhere else on the cliff; a shallow seam holds coal, iron and copper, a deep one gold, redstone and lapis
     * 25 or more blocks under the ground over them, never diamond; and each island shows tens of ores on its face.
     */
    @Test
    void seamDensity() {
        int[] total = new int[2];
        boolean[] kinds = new boolean[2];
        for (IslandLayout l : capsized().subList(0, 24)) {
            int depth = CapsizedIsland.seamDepth(l);
            int thickness = CapsizedIsland.seamThickness(l);
            boolean deep = CapsizedIsland.seamDeep(l);
            kinds[deep ? 1 : 0] = true;
            assertTrue(thickness == 2 || thickness == 3, "thickness " + thickness + " on " + who(l));
            if (deep) {
                assertTrue(CapsizedIsland.faceHeight(l) >= 30, "deep seam on a face of " + CapsizedIsland.faceHeight(l));
                assertTrue(depth >= 25 && depth <= CapsizedIsland.faceHeight(l) - 5, "deep seam at " + depth + " on " + who(l));
            } else {
                assertTrue(depth >= 4 && depth <= 9, "shallow seam at " + depth + " on " + who(l));
            }
            // exposed stripe blocks, ores among them
            int[] n = new int[2];
            List<String> bad = new ArrayList<>();
            forBody(l, 1, (x, z) -> {
                CapsizedIsland.Column col = CapsizedIsland.cliffColumn(l, x, z);
                if (col == null) {
                    return;
                }
                int top = rockTop(x, z, col.topY());
                int surface = TerrainProbe.surfaceY(x, z);
                if (top == Integer.MIN_VALUE) {
                    return;
                }
                for (int y = top; y > top - 60; y--) {
                    if (!TerrainProbe.solid(x, y, z)) {
                        continue;
                    }
                    BlockState s = col.blockAt(x, y, z);
                    int under = top - y;
                    boolean stripe = under >= depth && under < depth + thickness;
                    if (isOre(s)) {
                        if (!stripe) {
                            bad.add(s + " off the stripe at " + x + "," + y + "," + z);
                        }
                        if (s.is(Blocks.DIAMOND_ORE) || !(deep ? DEEP : SHALLOW).contains(s.getBlock())) {
                            bad.add(s + " in a " + (deep ? "deep" : "shallow") + " seam at " + x + "," + y + "," + z);
                        }
                        if (deep && (under < 25 || surface - y < 25)) {
                            bad.add(s + " only " + (surface - y) + " under the ground at " + x + "," + y + "," + z);
                        }
                    }
                    if (stripe && exposed(x, y, z)) {
                        n[0]++;
                        n[1] += isOre(s) ? 1 : 0;
                    }
                }
            });
            assertTrue(bad.isEmpty(), who(l) + ": " + bad.subList(0, Math.min(6, bad.size())));
            assertTrue(n[1] >= 10 && n[1] <= 150, n[1] + " exposed ores in " + n[0] + " stripe blocks on " + who(l));
            total[0] += n[0];
            total[1] += n[1];
        }
        double share = total[1] / (double) total[0];
        assertTrue(Math.abs(share - 1.0 / 12) <= 0.02, "ore share " + share + " of " + total[0]);
        assertTrue(kinds[0] && kinds[1], "shallow and deep seams both seen: " + kinds[0] + ", " + kinds[1]);
    }

    @Test
    void paintIsPerBlock() {
        for (IslandLayout l : sample().subList(0, 3)) {
            int[] checked = new int[1];
            forBody(l, 2, (x, z) -> {
                if (CapsizedIsland.cliffColumn(l, x, z) == null) {
                    return;
                }
                double rise = CapsizedIsland.riseAt(l, x, z);
                int highest = CapsizedIsland.cliffColumn(l, x, z).topY();
                for (int y = highest - 50; y <= highest; y += 3) {
                    BlockState first = CapsizedIsland.cliffColumn(l, x, z).blockAt(x, y, z);
                    // Asking other blocks and columns first changes nothing.
                    CapsizedIsland.Column other = CapsizedIsland.cliffColumn(l, x + 1, z - 1);
                    if (other != null) {
                        other.blockAt(x + 1, y + 1, z - 1);
                    }
                    CapsizedIsland.riseAt(l, x - 3, z + 2);
                    assertEquals(first, CapsizedIsland.cliffColumn(l, x, z).blockAt(x, y, z), x + "," + y + "," + z);
                    assertEquals(rise, CapsizedIsland.riseAt(l, x, z));
                    checked[0]++;
                }
            });
            assertTrue(checked[0] > 500, "checked " + checked[0]);
            // Away from the rim nothing is a cliff.
            forBody(l, 7, (x, z) -> {
                if (!nearOutline(l, x, z, 16)) {
                    assertNull(CapsizedIsland.cliffColumn(l, x, z), "cliff inland at " + x + "," + z);
                }
            });
        }
    }

    /**
     * paint on a chunk built from the real terrain (stone, grass on top) across the high face: the stone of the cliff
     * columns gets the bands and the seam under the top layers, and nothing else changes.
     */
    @Test
    void paintBandsTheCliff() {
        IslandLayout l = sample().get(SAMPLE / 2);
        long[] c = centre(l);
        double[] h = CapsizedIsland.heading(l);
        int[] site = null;
        for (double t = 0; t < 3.0 * l.baseRadius; t += 1.0) {
            int x = (int) Math.floor(c[0] + 0.5 + h[0] * t);
            int z = (int) Math.floor(c[1] + 0.5 + h[1] * t);
            if (CapsizedIsland.cliffColumn(l, x, z) != null && TerrainProbe.surfaceY(x, z) != Integer.MIN_VALUE) {
                site = new int[] {x, z};
            }
        }
        assertTrue(site != null, "no cliff up the heading of " + who(l));
        net.minecraft.world.level.ChunkPos pos = new net.minecraft.world.level.ChunkPos(Math.floorDiv(site[0], 16), Math.floorDiv(site[1], 16));
        net.minecraft.world.level.chunk.ProtoChunk chunk = new net.minecraft.world.level.chunk.ProtoChunk(pos,
                net.minecraft.world.level.chunk.UpgradeData.EMPTY,
                net.minecraft.world.level.LevelHeightAccessor.create(TerrainProbe.MIN_Y, TerrainProbe.HEIGHT),
                GeodeIslandTest.plainsOnly(), null);
        net.minecraft.core.BlockPos.MutableBlockPos p = new net.minecraft.core.BlockPos.MutableBlockPos();
        int minY = TerrainProbe.MIN_Y;
        int maxY = TerrainProbe.MAX_Y - 2;
        int[] tops = new int[256];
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
                tops[dx * 16 + dz] = top;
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
        int painted = 0;
        for (int dx = 0; dx < 16; dx++) {
            for (int dz = 0; dz < 16; dz++) {
                int x = pos.getMinBlockX() + dx;
                int z = pos.getMinBlockZ() + dz;
                IslandLayout at = com.skylore.islands.worldgen.IslandLayout.layoutContaining(x, z);
                boolean ours = at != null && at.cellX == l.cellX && at.cellZ == l.cellZ;
                CapsizedIsland.Column col = ours ? CapsizedIsland.cliffColumn(l, x, z) : null;
                int top = tops[dx * 16 + dz];
                for (int y = minY; y <= maxY; y++) {
                    BlockState had = chunk.getBlockState(p.set(x, y, z));
                    if (!TerrainProbe.solid(x, y, z)) {
                        assertTrue(had.isAir(), "air filled at " + x + "," + y + "," + z);
                        continue;
                    }
                    if (y == top) {
                        assertEquals(Blocks.GRASS_BLOCK.defaultBlockState(), had, "top at " + x + "," + y + "," + z);
                        continue;
                    }
                    BlockState want = col != null && y <= top - CapsizedIsland.KEPT_TOP_LAYERS ? col.blockAt(x, y, z) : null;
                    assertEquals(want != null ? want : Blocks.STONE.defaultBlockState(), had, "at " + x + "," + y + "," + z);
                    painted += want != null && !want.is(Blocks.STONE) ? 1 : 0;
                }
            }
        }
        assertTrue(painted > 100, "painted " + painted);
    }

    /** An island eligible by radius whose roll is made to pass is still ordinary when its high side does not fit. */
    @Test
    void staysOrdinaryWhenItDoesNotFit() {
        for (int type = IslandType.SHATTERED; type <= IslandType.LAST; type++) {
            SkyloreConfig.setIslandTypeChanceOverride(type, type == IslandType.CAPSIZED ? 1 : 0);
        }
        int[] n = new int[2];
        for (int cx = -HALF; cx < HALF; cx++) {
            for (int cz = -HALF; cz < HALF; cz++) {
                IslandLayout l = TerrainProbe.layoutOfCell(cx, cz);
                if (l == null || l.archetype < 0 || l.mega || !(l.archetype == 0 || l.archetype == 2 || l.archetype == 3)
                        || (cx == 0 && cz == 0)
                        || com.skylore.islands.worldgen.density.OceanBowlContinentalnessDensityFunction.isMushroomIsland(l)
                        || Volcano.hashRollPasses(l) || l.baseRadius < 45 || l.baseRadius > 110) {
                    continue;
                }
                boolean fits = CapsizedIsland.fits(l);
                assertEquals(fits ? IslandType.CAPSIZED : IslandType.NONE, IslandType.candidate(l), who(l) + " fits " + fits);
                n[fits ? 0 : 1]++;
            }
        }
        assertTrue(n[0] > 50 && n[1] > 50, "fitting " + n[0] + ", not fitting " + n[1]);
    }
}
