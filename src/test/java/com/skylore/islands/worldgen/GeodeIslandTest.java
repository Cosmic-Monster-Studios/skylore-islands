package com.skylore.islands.worldgen;

import com.skylore.islands.config.SkyloreConfig;
import com.skylore.islands.worldgen.density.CellularIslandDensityFunction.IslandLayout;
import net.minecraft.SharedConstants;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GeodeIslandTest {
    private static final int HALF = 100;
    /** Geodes whose chamber is flood-filled at block level. */
    private static final int SEALED_SAMPLE = 12;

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
        SkyloreConfig.setIslandTypeChanceOverride(IslandType.SPIRE, null);
        TerrainProbe.useSeed(TerrainProbe.SEED);
    }

    private static List<IslandLayout> geodes(int max) {
        List<IslandLayout> out = new ArrayList<>();
        for (int cx = -HALF; cx < HALF && out.size() < max; cx++) {
            for (int cz = -HALF; cz < HALF && out.size() < max; cz++) {
                IslandLayout l = TerrainProbe.layoutOfCell(cx, cz);
                if (l != null && l.archetype >= 0 && IslandType.isGeode(l)) {
                    out.add(l);
                }
            }
        }
        return out;
    }

    /** The geodes the block-level tests walk: spread over the radius range, smallest and largest included. */
    private static List<IslandLayout> sample() {
        List<IslandLayout> all = new ArrayList<>(geodes(Integer.MAX_VALUE));
        all.sort((a, b) -> Integer.compare(a.baseRadius, b.baseRadius));
        List<IslandLayout> out = new ArrayList<>();
        for (int i = 0; i < SEALED_SAMPLE && i < all.size(); i++) {
            out.add(all.get(i * (all.size() - 1) / Math.max(1, SEALED_SAMPLE - 1)));
        }
        return out;
    }

    // ---- block-level terrain of one island, with corner densities computed once --------------------------------

    /** The interpolated terrain over a box round one island, as TerrainProbe reads it but from cached corners. */
    static final class Terrain {
        final IslandLayout l;
        final int minX;
        final int minZ;
        final int minY;
        final int sizeX;
        final int sizeZ;
        final int sizeY;
        private final int cx0;
        private final int cz0;
        private final int cy0;
        private final int ncx;
        private final int ncz;
        private final int ncy;
        private final double[] corners;
        private final int[] tops;

        Terrain(IslandLayout l) {
            this.l = l;
            long[] c = com.skylore.islands.worldgen.IslandLayout.unwarp(l.centerX, l.centerZ);
            int half = l.baseRadius + 32;
            minX = (int) c[0] - half;
            minZ = (int) c[1] - half;
            minY = l.altitude - 32;
            sizeX = half * 2;
            sizeZ = half * 2;
            sizeY = Math.min(TerrainProbe.MAX_Y - 1, l.altitude + 140) - minY;
            cx0 = Math.floorDiv(minX, TerrainProbe.CELL_H) * TerrainProbe.CELL_H;
            cz0 = Math.floorDiv(minZ, TerrainProbe.CELL_H) * TerrainProbe.CELL_H;
            cy0 = TerrainProbe.MIN_Y + Math.floorDiv(minY - TerrainProbe.MIN_Y, TerrainProbe.CELL_V) * TerrainProbe.CELL_V;
            ncx = (minX + sizeX - cx0) / TerrainProbe.CELL_H + 2;
            ncz = (minZ + sizeZ - cz0) / TerrainProbe.CELL_H + 2;
            ncy = (minY + sizeY - cy0) / TerrainProbe.CELL_V + 2;
            corners = new double[ncx * ncz * ncy];
            for (int i = 0; i < ncx; i++) {
                for (int k = 0; k < ncz; k++) {
                    for (int j = 0; j < ncy; j++) {
                        corners[(i * ncz + k) * ncy + j] = TerrainProbe.corner(cx0 + i * TerrainProbe.CELL_H,
                                cy0 + j * TerrainProbe.CELL_V, cz0 + k * TerrainProbe.CELL_H);
                    }
                }
            }
            tops = new int[sizeX * sizeZ];
            java.util.Arrays.fill(tops, Integer.MAX_VALUE);
        }

        boolean inside(int x, int y, int z) {
            return x >= minX && x < minX + sizeX && z >= minZ && z < minZ + sizeZ && y >= minY && y < minY + sizeY;
        }

        private double corner(int i, int j, int k) {
            return corners[(i * ncz + k) * ncy + j];
        }

        double density(int x, int y, int z) {
            int i = Math.floorDiv(x - cx0, TerrainProbe.CELL_H);
            int k = Math.floorDiv(z - cz0, TerrainProbe.CELL_H);
            int j = Math.floorDiv(y - cy0, TerrainProbe.CELL_V);
            double tx = (x - cx0 - i * TerrainProbe.CELL_H) / (double) TerrainProbe.CELL_H;
            double tz = (z - cz0 - k * TerrainProbe.CELL_H) / (double) TerrainProbe.CELL_H;
            double ty = (y - cy0 - j * TerrainProbe.CELL_V) / (double) TerrainProbe.CELL_V;
            double bottom = lerp(tz, lerp(tx, corner(i, j, k), corner(i + 1, j, k)), lerp(tx, corner(i, j, k + 1), corner(i + 1, j, k + 1)));
            double top = lerp(tz, lerp(tx, corner(i, j + 1, k), corner(i + 1, j + 1, k)),
                    lerp(tx, corner(i, j + 1, k + 1), corner(i + 1, j + 1, k + 1)));
            return lerp(ty, bottom, top);
        }

        private static double lerp(double t, double a, double b) {
            return a + t * (b - a);
        }

        boolean solid(int x, int y, int z) {
            return density(x, y, z) > 0;
        }

        /** Highest solid y of the column inside the box, Integer.MIN_VALUE if none. */
        int top(int x, int z) {
            int idx = (x - minX) * sizeZ + (z - minZ);
            int t = tops[idx];
            if (t == Integer.MAX_VALUE) {
                t = Integer.MIN_VALUE;
                for (int y = minY + sizeY - 1; y >= minY; y--) {
                    if (solid(x, y, z)) {
                        t = y;
                        break;
                    }
                }
                tops[idx] = t;
            }
            return t;
        }

        int index(int x, int y, int z) {
            return ((x - minX) * sizeZ + (z - minZ)) * sizeY + (y - minY);
        }
    }

    /** The air reachable from the chamber's middle, stopping at open sky (air over its column's top block). */
    static final class Flood {
        final Terrain t;
        final BitSet air = new BitSet();
        /** Air cells over their column's top block that the fill reached; it goes no further from them. */
        final BitSet sky = new BitSet();
        final List<String> leaks = new ArrayList<>();
        int skyColumns;
        int crackSky;
        int startX;
        int startY;
        int startZ;

        Flood(Terrain t) {
            this.t = t;
            IslandLayout l = t.l;
            long[] c = com.skylore.islands.worldgen.IslandLayout.unwarp(l.centerX, l.centerZ);
            startX = (int) c[0];
            startZ = (int) c[1];
            startY = l.altitude + GeodeIsland.FLOOR_DY + 4;
            ArrayDeque<int[]> queue = new ArrayDeque<>();
            if (t.solid(startX, startY, startZ)) {
                leaks.add("chamber middle " + startX + "," + startY + "," + startZ + " is solid");
                return;
            }
            air.set(t.index(startX, startY, startZ));
            queue.add(new int[] {startX, startY, startZ});
            java.util.Set<Long> skyCols = new java.util.HashSet<>();
            int[][] steps = {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}};
            while (!queue.isEmpty() && leaks.size() < 20) {
                int[] p = queue.poll();
                if (p[1] <= l.altitude) {
                    leaks.add("down to the underside at " + p[0] + "," + p[1] + "," + p[2]);
                    continue;
                }
                // Open sky: over the column's top block, or anywhere in a crack's trench outside the chamber (it runs
                // out to the open air, where another island overhead may hide the sky).
                if (p[1] > t.top(p[0], p[2]) || outsideInCrack(l, p[0], p[2])) {
                    sky.set(t.index(p[0], p[1], p[2]));
                    if (skyCols.add(((long) p[0] << 32) ^ (p[2] & 0xFFFFFFFFL))) {
                        skyColumns++;
                        if (GeodeIsland.isCrack(l, p[0], p[2])) {
                            crackSky++;
                        } else {
                            leaks.add("open sky off the cracks at " + p[0] + "," + p[1] + "," + p[2]);
                        }
                    }
                    continue;
                }
                for (int[] s : steps) {
                    int x = p[0] + s[0];
                    int y = p[1] + s[1];
                    int z = p[2] + s[2];
                    if (!t.inside(x, y, z)) {
                        leaks.add("out of the box at " + x + "," + y + "," + z);
                        continue;
                    }
                    int idx = t.index(x, y, z);
                    if (air.get(idx) || t.solid(x, y, z)) {
                        continue;
                    }
                    air.set(idx);
                    queue.add(new int[] {x, y, z});
                }
            }
        }

        private static boolean outsideInCrack(IslandLayout l, int x, int z) {
            if (!GeodeIsland.isCrack(l, x, z)) {
                return false;
            }
            GeodeIsland.Chamber c = new GeodeIsland.Chamber();
            return !GeodeIsland.chamber(l, x, z, c) || c.carveHoriz > 0.0;
        }

        /** True for a chamber air cell the fill expanded from (not open sky). */
        boolean inner(int x, int y, int z) {
            if (!t.inside(x, y, z)) {
                return false;
            }
            int idx = t.index(x, y, z);
            return air.get(idx) && !sky.get(idx);
        }
    }

    private static final Map<Long, Flood> FLOODS = new HashMap<>();

    private static Flood flood(IslandLayout l) {
        return FLOODS.computeIfAbsent(((long) l.cellX << 32) ^ (l.cellZ & 0xFFFFFFFFL), k -> new Flood(new Terrain(l)));
    }

    private static final int[][] FACES = {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}};

    private interface Exposed {
        /** A solid block at (x, y, z) with chamber air on face (fx, fy, fz). */
        void at(int x, int y, int z, int fx, int fy, int fz);
    }

    /** Every solid block next to chamber air, once per block (with the first air face found). */
    private static void forExposed(Flood f, Exposed each) {
        Terrain t = f.t;
        BitSet seen = new BitSet();
        for (int idx = f.air.nextSetBit(0); idx >= 0; idx = f.air.nextSetBit(idx + 1)) {
            if (f.sky.get(idx)) {
                continue;
            }
            int y = idx % t.sizeY + t.minY;
            int col = idx / t.sizeY;
            int x = col / t.sizeZ + t.minX;
            int z = col % t.sizeZ + t.minZ;
            for (int[] s : FACES) {
                int bx = x + s[0];
                int by = y + s[1];
                int bz = z + s[2];
                if (!t.inside(bx, by, bz) || !t.solid(bx, by, bz)) {
                    continue;
                }
                int b = t.index(bx, by, bz);
                if (!seen.get(b)) {
                    seen.set(b);
                    each.at(bx, by, bz, -s[0], -s[1], -s[2]);
                }
            }
        }
    }

    // ---- tests -----------------------------------------------------------------------------------------------

    @Test
    void domeUnderCeiling() {
        List<IslandLayout> all = geodes(Integer.MAX_VALUE);
        assertTrue(all.size() >= 20, "geodes " + all.size());
        IslandLayout highest = null;
        double highestTop = Double.NEGATIVE_INFINITY;
        for (IslandLayout l : all) {
            double peak = Double.NEGATIVE_INFINITY;
            for (int x = l.centerX - l.baseRadius; x <= l.centerX + l.baseRadius; x += 2) {
                for (int z = l.centerZ - l.baseRadius; z <= l.centerZ + l.baseRadius; z += 2) {
                    double[] g = IslandSurfaceTest.geometry(l, x, z);
                    if (g != null) {
                        peak = Math.max(peak, IslandSurface.top(l, x, z, g[0], g[1], g[2], g[3], g[4]));
                    }
                }
            }
            assertTrue(l.altitude + peak <= 304, "peak " + (l.altitude + peak) + " at cell " + l.cellX + "," + l.cellZ);
            // The dome really stands over the ring: its middle is well above the plain top.
            assertTrue(peak >= IslandSurface.plainIslandHeight(l) + GeodeIsland.domeHeight(l) * 0.6,
                    "flat dome at cell " + l.cellX + "," + l.cellZ);
            if (l.altitude + peak > highestTop) {
                highestTop = l.altitude + peak;
                highest = l;
            }
        }
        // At block level too, over the highest dome's middle.
        long[] c = com.skylore.islands.worldgen.IslandLayout.unwarp(highest.centerX, highest.centerZ);
        for (int d = -12; d <= 12; d += 3) {
            for (int e = -12; e <= 12; e += 3) {
                assertTrue(TerrainProbe.surfaceY((int) c[0] + d, (int) c[1] + e) <= 304, "block over 304 on the highest dome");
            }
        }
        // fits turns away every island whose dome would pass the world top, and only those.
        int rejected = 0;
        for (int cx = -HALF; cx < HALF; cx++) {
            for (int cz = -HALF; cz < HALF; cz++) {
                IslandLayout l = TerrainProbe.layoutOfCell(cx, cz);
                if (l == null || l.archetype < 0 || l.mega || l.baseRadius < 60 || l.baseRadius > 120) {
                    continue;
                }
                double peak = l.altitude + IslandSurface.plainIslandHeight(l) + GeodeIsland.domeHeight(l);
                boolean room = peak + 8 <= 304;
                assertEquals(room, GeodeIsland.fits(l), "cell " + cx + "," + cz);
                if (!room) {
                    rejected++;
                    assertFalse(IslandType.isGeode(l), "geode too high at cell " + cx + "," + cz);
                }
            }
        }
        assertTrue(rejected > 0, "no island too high for a dome");
    }

    @Test
    void chamberSealedExceptCracks() {
        List<IslandLayout> list = sample();
        assertEquals(SEALED_SAMPLE, list.size());
        StringBuilder bad = new StringBuilder();
        for (IslandLayout l : list) {
            Flood f = flood(l);
            String who = "cell " + l.cellX + "," + l.cellZ + " radius " + l.baseRadius + " archetype " + l.archetype;
            if (!f.leaks.isEmpty()) {
                bad.append(who).append(": ").append(f.leaks.size()).append(" leaks, first ").append(f.leaks.get(0)).append('\n');
                continue;
            }
            if (f.crackSky == 0) {
                bad.append(who).append(": no crack opens to the sky\n");
            }
            if (f.air.cardinality() < 2000) {
                bad.append(who).append(": chamber only ").append(f.air.cardinality()).append(" blocks\n");
            }
        }
        assertTrue(bad.length() == 0, bad.toString());
    }

    @Test
    void chamberFloorWalkable() {
        for (IslandLayout l : sample()) {
            Flood f = flood(l);
            Terrain t = f.t;
            int floorY = l.altitude + GeodeIsland.FLOOR_DY;
            int columns = 0;
            int flat = 0;
            GeodeIsland.Chamber c = new GeodeIsland.Chamber();
            for (int x = t.minX; x < t.minX + t.sizeX; x++) {
                for (int z = t.minZ; z < t.minZ + t.sizeZ; z++) {
                    if (!GeodeIsland.chamber(l, x, z, c) || c.carveHoriz >= 0.0 || GeodeIsland.isCrack(l, x, z)) {
                        continue;
                    }
                    columns++;
                    int y = floorY + 6;
                    while (y > floorY - 10 && !t.solid(x, y, z)) {
                        y--;
                    }
                    flat += Math.abs(y - floorY) <= 1 ? 1 : 0;
                }
            }
            assertTrue(columns > 200, "floor columns " + columns);
            assertTrue(flat >= 0.6 * columns, "flat " + flat + " of " + columns + " on cell " + l.cellX + "," + l.cellZ);
        }
    }

    private static int rank(BlockState s) {
        if (s == null) {
            return 3;
        }
        if (s.is(Blocks.AMETHYST_BLOCK) || s.is(Blocks.BUDDING_AMETHYST) || isOre(s)) {
            return 0;
        }
        if (s.is(Blocks.CALCITE)) {
            return 1;
        }
        if (s.is(Blocks.SMOOTH_BASALT) || s.is(Blocks.TUFF)) {
            return 2;
        }
        return 4;
    }

    private static boolean isOre(BlockState s) {
        return s.is(Blocks.COAL_ORE) || s.is(Blocks.IRON_ORE) || s.is(Blocks.COPPER_ORE) || s.is(Blocks.GOLD_ORE)
                || s.is(Blocks.REDSTONE_ORE) || s.is(Blocks.LAPIS_ORE) || s.is(Blocks.DIAMOND_ORE);
    }

    /**
     * Every face of the chamber is amethyst, and climbing out of it into the rock come calcite, then smooth basalt or
     * tuff. Both are judged at block level, on the faces the interpolated terrain shows, against the designed shell;
     * where the warp folds the island a few faces in ten thousand land a layer deeper, so each island is allowed 1 face
     * in 200 and 1 climb in 50 short of basalt; no climb may go back a layer.
     */
    @Test
    void shellLayers() {
        for (IslandLayout l : sample()) {
            Flood f = flood(l);
            Terrain t = f.t;
            // faces, faces not amethyst, rays walked, rays with calcite then basalt, rays going back a layer
            int[] n = new int[5];
            List<String> seen = new ArrayList<>();
            Map<Long, GeodeIsland.Column> columns = new HashMap<>();
            java.util.function.BiFunction<Integer, Integer, GeodeIsland.Column> column = (cx, cz) ->
                    columns.computeIfAbsent(((long) cx << 32) ^ (cz & 0xFFFFFFFFL), k -> GeodeIsland.column(l, cx, cz));
            forExposed(f, (x, y, z, fx, fy, fz) -> {
                if (GeodeIsland.isCrack(l, x, z) || GeodeIsland.isCrack(l, x + fx, z + fz)) {
                    // A crack's sides show the shell cut across.
                    return;
                }
                n[0]++;
                BlockState first = column.apply(x, z).blockAt(x, y, z);
                if (rank(first) != 0) {
                    n[1]++;
                    if (seen.size() < 3) {
                        seen.add("face " + first + " at " + x + "," + y + "," + z);
                    }
                    return;
                }
                // Climb out of the face block by block towards the deepest rock, to the end of the shell (the first
                // block left as it is) or as far as the rock goes.
                int last = 0;
                boolean calcite = false;
                boolean basalt = false;
                boolean back = false;
                boolean through = false;
                int px = x;
                int py = y;
                int pz = z;
                double pd = column.apply(x, z).depthIntoShell(y);
                for (int i = 0; i < 16 && !through; i++) {
                    int bx = 0;
                    int by = 0;
                    int bz = 0;
                    double best = pd;
                    for (int[] s : FACES) {
                        int qx = px + s[0];
                        int qy = py + s[1];
                        int qz = pz + s[2];
                        if (!t.inside(qx, qy, qz) || !t.solid(qx, qy, qz)) {
                            continue;
                        }
                        GeodeIsland.Column qc = column.apply(qx, qz);
                        double qd = qc == null ? Double.NEGATIVE_INFINITY : qc.depthIntoShell(qy);
                        if (qd > best) {
                            best = qd;
                            bx = qx;
                            by = qy;
                            bz = qz;
                        }
                    }
                    if (best == pd) {
                        break;
                    }
                    px = bx;
                    py = by;
                    pz = bz;
                    pd = best;
                    int r = rank(column.apply(px, pz).blockAt(px, py, pz));
                    if (r == 3) {
                        through = true;
                        break;
                    }
                    back |= r < last;
                    last = Math.max(last, r);
                    calcite |= r == 1;
                    basalt |= r == 2 && calcite;
                    through = basalt && pd > 7.5;
                }
                if (through) {
                    n[2]++;
                    n[3] += calcite && basalt ? 1 : 0;
                    n[4] += back ? 1 : 0;
                }
            });
            String who = "cell " + l.cellX + "," + l.cellZ + " faces " + n[0] + " off " + n[1] + " rays " + n[2]
                    + " layered " + n[3] + " back " + n[4] + " " + seen;
            assertTrue(n[0] > 1000, who);
            assertTrue(n[2] > 1000, who);
            assertTrue(n[1] <= n[0] / 200, who);
            assertTrue(n[2] >= n[0] / 2, who);
            assertTrue(n[2] - n[3] <= n[2] / 50, who);
            assertEquals(0, n[4], who);
        }
    }

    @Test
    void buddingInBand() {
        List<IslandLayout> list = geodes(Integer.MAX_VALUE);
        assertTrue(list.size() >= 10, "geodes " + list.size());
        BlockState budding = Blocks.BUDDING_AMETHYST.defaultBlockState();
        for (IslandLayout l : list) {
            int count = GeodeIsland.buddingCount(l);
            String who = "cell " + l.cellX + "," + l.cellZ + " radius " + l.baseRadius;
            assertTrue(count >= 6 && count <= 16, "budding " + count + " on " + who);
            int[] s = GeodeIsland.buddingSites(l);
            for (int i = 0; i < s.length; i += 3) {
                String at = s[i] + "," + s[i + 1] + "," + s[i + 2] + " on " + who;
                assertEquals(budding, GeodeIsland.blockFor(l, s[i], s[i + 1], s[i + 2]), at);
                assertEquals(0, rank(GeodeIsland.blockFor(l, s[i], s[i + 1] - 1, s[i + 2])), "amethyst layer under " + at);
                assertTrue(TerrainProbe.solid(s[i], s[i + 1], s[i + 2]), "budding in the air at " + at);
                assertFalse(TerrainProbe.solid(s[i], s[i + 1] + 1, s[i + 2]), "budding buried at " + at);
            }
        }
    }

    @Test
    void wallOresCapped() {
        int totalWall = 0;
        int totalOre = 0;
        for (IslandLayout l : sample()) {
            Flood f = flood(l);
            Terrain t = f.t;
            int[] n = new int[2];
            List<String> bad = new ArrayList<>();
            forExposed(f, (x, y, z, fx, fy, fz) -> {
                n[0]++;
                BlockState s = GeodeIsland.blockFor(l, x, y, z);
                if (s == null || !isOre(s)) {
                    return;
                }
                n[1]++;
                int depth = t.top(x, z) - y;
                if (s.is(Blocks.DIAMOND_ORE)
                        || s.is(Blocks.GOLD_ORE) && depth < 15
                        || (s.is(Blocks.REDSTONE_ORE) || s.is(Blocks.LAPIS_ORE)) && depth < 25) {
                    bad.add(s + " at depth " + depth + " at " + x + "," + y + "," + z);
                }
            });
            assertTrue(bad.isEmpty(), "cell " + l.cellX + "," + l.cellZ + ": " + bad);
            double share = n[1] / (double) n[0];
            assertTrue(share <= 1.0 / 40 + 0.005, "ore share " + share + " on cell " + l.cellX + "," + l.cellZ);
            totalWall += n[0];
            totalOre += n[1];
        }
        assertTrue(totalOre > 50, "ores " + totalOre + " in " + totalWall + " wall blocks");
    }

    @Test
    void paintIsPerBlock() {
        for (IslandLayout l : geodes(3)) {
            long[] c = com.skylore.islands.worldgen.IslandLayout.unwarp(l.centerX, l.centerZ);
            int checked = 0;
            for (int d = -l.baseRadius; d <= l.baseRadius; d += 5) {
                int x = (int) c[0] + d;
                int z = (int) c[1] + d / 3;
                for (int y = l.altitude - 10; y < l.altitude + 100; y += 3) {
                    BlockState first = GeodeIsland.blockFor(l, x, y, z);
                    // Asking other blocks and columns first changes nothing.
                    GeodeIsland.blockFor(l, x + 1, y, z - 1);
                    GeodeIsland.surfaceBlock(l, x - 1, y + 1, z, 0);
                    assertEquals(first, GeodeIsland.blockFor(l, x, y, z), x + "," + y + "," + z);
                    assertEquals(GeodeIsland.surfaceBlock(l, x, y, z, 1), GeodeIsland.surfaceBlock(l, x, y, z, 1));
                    checked++;
                }
                assertEquals(GeodeIsland.coverFor(l, x, z), GeodeIsland.coverFor(l, x, z));
            }
            assertTrue(checked > 100);
        }
    }

    /** Rock over a dome column's own top is another island's overhang and is never painted. */
    @Test
    void nothingPaintedOverTheDome() {
        int checked = 0;
        for (IslandLayout l : geodes(4)) {
            long[] c = com.skylore.islands.worldgen.IslandLayout.unwarp(l.centerX, l.centerZ);
            for (int d = -l.baseRadius / 2; d <= l.baseRadius / 2; d += 3) {
                int x = (int) c[0] + d;
                int z = (int) c[1] - d / 2;
                GeodeIsland.Column col = GeodeIsland.column(l, x, z);
                if (col == null || !col.lined()) {
                    continue;
                }
                int top = l.altitude + (int) Math.ceil(col.top);
                assertNotNull(GeodeIsland.blockFor(l, x, top - 1, z), "roof under the top at " + x + "," + z);
                for (int y = top + 3; y < top + 40; y += 4) {
                    assertNull(GeodeIsland.blockFor(l, x, y, z), "painted over the dome at " + x + "," + y + "," + z);
                    assertNull(GeodeIsland.surfaceBlock(l, x, y, z, 0), "top paint over the dome at " + x + "," + y + "," + z);
                }
                checked++;
            }
        }
        assertTrue(checked > 40, "columns " + checked);
    }

    /** The dome's outside is rock with moss carpet, never a block plants or trees can root in. */
    @Test
    void domeOutsideHasNoDirt() {
        for (IslandLayout l : geodes(4)) {
            long[] c = com.skylore.islands.worldgen.IslandLayout.unwarp(l.centerX, l.centerZ);
            int dome = 0;
            int moss = 0;
            for (int x = (int) c[0] - l.baseRadius; x <= c[0] + l.baseRadius; x += 2) {
                for (int z = (int) c[1] - l.baseRadius; z <= c[1] + l.baseRadius; z += 2) {
                    GeodeIsland.Column col = GeodeIsland.column(l, x, z);
                    if (col == null || col.normDist > GeodeIsland.DOME_SHARE - 0.05 || GeodeIsland.isCrack(l, x, z)) {
                        continue;
                    }
                    int y = l.altitude + (int) Math.floor(col.top);
                    for (int depth = 0; depth < GeodeIsland.TOP_LAYERS; depth++) {
                        BlockState s = GeodeIsland.surfaceBlock(l, x, y - depth, z, depth);
                        assertNotNull(s, "unpainted dome at " + x + "," + (y - depth) + "," + z);
                        assertTrue(s.is(Blocks.SMOOTH_BASALT) || s.is(Blocks.TUFF), s + " on the dome at " + x + "," + z);
                    }
                    BlockState cover = GeodeIsland.coverFor(l, x, z);
                    if (cover != null) {
                        assertEquals(Blocks.MOSS_CARPET.defaultBlockState(), cover);
                        moss++;
                    }
                    dome++;
                }
            }
            assertTrue(dome > 200, "dome columns " + dome);
            assertTrue(moss > dome / 30 && moss < dome / 2, "moss " + moss + " of " + dome);
        }
    }

    /** A one-biome registry: enough for a ProtoChunk's biome containers. */
    static net.minecraft.core.Registry<net.minecraft.world.level.biome.Biome> plainsOnly() {
        net.minecraft.core.MappedRegistry<net.minecraft.world.level.biome.Biome> biomes = new net.minecraft.core.MappedRegistry<>(
                net.minecraft.core.registries.Registries.BIOME, com.mojang.serialization.Lifecycle.stable());
        net.minecraft.world.level.biome.Biome plains = new net.minecraft.world.level.biome.Biome.BiomeBuilder()
                .hasPrecipitation(false).temperature(0.8F).downfall(0.4F)
                .specialEffects(new net.minecraft.world.level.biome.BiomeSpecialEffects.Builder()
                        .fogColor(0).waterColor(0).waterFogColor(0).skyColor(0).build())
                .mobSpawnSettings(net.minecraft.world.level.biome.MobSpawnSettings.EMPTY)
                .generationSettings(net.minecraft.world.level.biome.BiomeGenerationSettings.EMPTY)
                .build();
        net.minecraft.core.Registry.register(biomes, net.minecraft.world.level.biome.Biomes.PLAINS, plains);
        return biomes;
    }

    /**
     * paint on a chunk built from the real terrain (stone, grass on top) over a geode's budding block: the dome's top
     * layers become its rock, the chamber's rock its lining, the budding block appears, and nothing else changes.
     */
    @Test
    void paintLinesTheChamberOfAChunk() {
        IslandLayout l = sample().get(SEALED_SAMPLE / 2);
        int[] site = GeodeIsland.buddingSites(l);
        net.minecraft.world.level.ChunkPos pos = new net.minecraft.world.level.ChunkPos(Math.floorDiv(site[0], 16), Math.floorDiv(site[2], 16));
        net.minecraft.world.level.chunk.ProtoChunk chunk = new net.minecraft.world.level.chunk.ProtoChunk(pos,
                net.minecraft.world.level.chunk.UpgradeData.EMPTY,
                net.minecraft.world.level.LevelHeightAccessor.create(TerrainProbe.MIN_Y, TerrainProbe.HEIGHT), plainsOnly(), null);
        net.minecraft.core.BlockPos.MutableBlockPos p = new net.minecraft.core.BlockPos.MutableBlockPos();
        int minY = l.altitude - 20;
        int maxY = Math.min(TerrainProbe.MAX_Y - 2, l.altitude + 130);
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
                if (top > minY) {
                    chunk.setBlockState(p.set(x, top, z), Blocks.GRASS_BLOCK.defaultBlockState(), false);
                }
                tops[dx * 16 + dz] = top;
            }
        }
        net.minecraft.world.level.levelgen.Heightmap.primeHeightmaps(chunk,
                java.util.EnumSet.of(net.minecraft.world.level.levelgen.Heightmap.Types.WORLD_SURFACE_WG));
        @SuppressWarnings("unchecked")
        net.minecraft.core.MappedRegistry<net.minecraft.world.level.block.Block> blocks =
                (net.minecraft.core.MappedRegistry<net.minecraft.world.level.block.Block>) net.minecraft.core.registries.BuiltInRegistries.BLOCK;
        blocks.bindTags(Map.of(
                net.minecraft.tags.BlockTags.DIRT, List.of(Blocks.GRASS_BLOCK.builtInRegistryHolder(), Blocks.DIRT.builtInRegistryHolder()),
                net.minecraft.tags.BlockTags.BASE_STONE_OVERWORLD, List.of(Blocks.STONE.builtInRegistryHolder(), Blocks.TUFF.builtInRegistryHolder())));
        try {
            IslandTypeSurface.paint(chunk);
        } finally {
            blocks.resetTags();
        }
        assertEquals(Blocks.BUDDING_AMETHYST.defaultBlockState(), chunk.getBlockState(p.set(site[0], site[1], site[2])));
        int lining = 0;
        int dome = 0;
        for (int dx = 0; dx < 16; dx++) {
            for (int dz = 0; dz < 16; dz++) {
                int x = pos.getMinBlockX() + dx;
                int z = pos.getMinBlockZ() + dz;
                int top = tops[dx * 16 + dz];
                IslandLayout at = com.skylore.islands.worldgen.IslandLayout.layoutContaining(x, z);
                if (top <= minY || at == null || at.cellX != l.cellX || at.cellZ != l.cellZ) {
                    continue;
                }
                GeodeIsland.Column c = GeodeIsland.column(l, x, z);
                String where = x + "," + z;
                for (int depth = 0; depth < GeodeIsland.TOP_LAYERS; depth++) {
                    BlockState want = GeodeIsland.surfaceBlock(l, x, top - depth, z, depth);
                    BlockState had = depth == 0 ? Blocks.GRASS_BLOCK.defaultBlockState() : Blocks.STONE.defaultBlockState();
                    if (!TerrainProbe.solid(x, top - depth, z)) {
                        continue;
                    }
                    assertEquals(want != null ? want : had, chunk.getBlockState(p.set(x, top - depth, z)), "depth " + depth + " at " + where);
                }
                dome += GeodeIsland.surfaceBlock(l, x, top, z, 0) != null ? 1 : 0;
                for (int y = minY; y <= top - GeodeIsland.TOP_LAYERS; y++) {
                    if (!TerrainProbe.solid(x, y, z)) {
                        assertTrue(chunk.getBlockState(p.set(x, y, z)).isAir(), "air filled at " + where + "," + y);
                        continue;
                    }
                    BlockState want = c.blockAt(x, y, z);
                    assertEquals(want != null ? want : Blocks.STONE.defaultBlockState(), chunk.getBlockState(p.set(x, y, z)),
                            "y " + y + " at " + where);
                    lining += want != null && want.is(Blocks.AMETHYST_BLOCK) ? 1 : 0;
                }
            }
        }
        assertTrue(lining > 100, "amethyst " + lining);
        assertTrue(dome > 50, "dome columns " + dome);
    }

    /**
     * A chunk of the real terrain as the surface rules leave it: stone, with {@code surface} on every block that has air
     * over it, the chamber floor included. {@code tops} gets each column's highest solid y (index dx * 16 + dz).
     */
    private static net.minecraft.world.level.chunk.ProtoChunk surfacedChunk(net.minecraft.world.level.ChunkPos pos,
            BlockState surface, int minY, int maxY, int[] tops) {
        net.minecraft.world.level.chunk.ProtoChunk chunk = new net.minecraft.world.level.chunk.ProtoChunk(pos,
                net.minecraft.world.level.chunk.UpgradeData.EMPTY,
                net.minecraft.world.level.LevelHeightAccessor.create(TerrainProbe.MIN_Y, TerrainProbe.HEIGHT), plainsOnly(), null);
        net.minecraft.core.BlockPos.MutableBlockPos p = new net.minecraft.core.BlockPos.MutableBlockPos();
        for (int dx = 0; dx < 16; dx++) {
            for (int dz = 0; dz < 16; dz++) {
                int x = pos.getMinBlockX() + dx;
                int z = pos.getMinBlockZ() + dz;
                int top = Integer.MIN_VALUE;
                boolean solidAbove = false;
                for (int y = maxY; y >= minY; y--) {
                    boolean solid = TerrainProbe.solid(x, y, z);
                    if (solid) {
                        chunk.setBlockState(p.set(x, y, z), solidAbove ? Blocks.STONE.defaultBlockState() : surface, false);
                        top = Math.max(top, y);
                    }
                    solidAbove = solid;
                }
                tops[dx * 16 + dz] = top;
            }
        }
        primeSurface(chunk);
        return chunk;
    }

    /** paint with the game's dirt and stone tags bound, as they are in a world. */
    private static void paintTagged(net.minecraft.world.level.chunk.ProtoChunk chunk) {
        @SuppressWarnings("unchecked")
        net.minecraft.core.MappedRegistry<net.minecraft.world.level.block.Block> blocks =
                (net.minecraft.core.MappedRegistry<net.minecraft.world.level.block.Block>) net.minecraft.core.registries.BuiltInRegistries.BLOCK;
        blocks.bindTags(Map.of(
                net.minecraft.tags.BlockTags.DIRT, List.of(Blocks.GRASS_BLOCK.builtInRegistryHolder(), Blocks.DIRT.builtInRegistryHolder()),
                net.minecraft.tags.BlockTags.BASE_STONE_OVERWORLD, List.of(Blocks.STONE.builtInRegistryHolder(), Blocks.TUFF.builtInRegistryHolder())));
        try {
            IslandTypeSurface.paint(chunk);
        } finally {
            blocks.resetTags();
        }
    }

    private static void primeSurface(net.minecraft.world.level.chunk.ProtoChunk chunk) {
        net.minecraft.world.level.levelgen.Heightmap.primeHeightmaps(chunk,
                java.util.EnumSet.of(net.minecraft.world.level.levelgen.Heightmap.Types.WORLD_SURFACE_WG));
    }

    /**
     * Every solid block of {@code l}'s columns in a {@link #surfacedChunk} after paint: the type's block where it wants
     * one (top layers from the top block down, the lining under them), the surface or stone it had everywhere else.
     */
    private static void assertPainted(net.minecraft.world.level.chunk.ProtoChunk chunk, IslandLayout l, BlockState surface,
            int minY, int[] tops) {
        net.minecraft.world.level.ChunkPos pos = chunk.getPos();
        net.minecraft.core.BlockPos.MutableBlockPos p = new net.minecraft.core.BlockPos.MutableBlockPos();
        int painted = 0;
        for (int dx = 0; dx < 16; dx++) {
            for (int dz = 0; dz < 16; dz++) {
                int x = pos.getMinBlockX() + dx;
                int z = pos.getMinBlockZ() + dz;
                int top = tops[dx * 16 + dz];
                IslandLayout at = com.skylore.islands.worldgen.IslandLayout.layoutContaining(x, z);
                if (top <= minY || at == null || at.cellX != l.cellX || at.cellZ != l.cellZ) {
                    continue;
                }
                GeodeIsland.Column c = GeodeIsland.column(l, x, z);
                for (int y = minY; y <= top; y++) {
                    if (!TerrainProbe.solid(x, y, z)) {
                        continue;
                    }
                    BlockState had = TerrainProbe.solid(x, y + 1, z) ? Blocks.STONE.defaultBlockState() : surface;
                    int depth = top - y;
                    BlockState want = depth < GeodeIsland.TOP_LAYERS ? GeodeIsland.surfaceBlock(l, x, y, z, depth)
                            : c == null ? null : c.blockAt(x, y, z);
                    assertEquals(want != null ? want : had, chunk.getBlockState(p.set(x, y, z)),
                            surface.getBlock() + " ground, y " + y + " at " + x + "," + z);
                    painted += want != null && depth == 0 ? 1 : 0;
                }
            }
        }
        assertTrue(painted > 0, "no top painted over " + surface.getBlock());
    }

    /** The budding blocks of {@code l} inside the chunk, as their count; each must be budding amethyst after paint. */
    private static int assertBudding(net.minecraft.world.level.chunk.ProtoChunk chunk, IslandLayout l, BlockState surface) {
        net.minecraft.core.BlockPos.MutableBlockPos p = new net.minecraft.core.BlockPos.MutableBlockPos();
        int[] s = GeodeIsland.buddingSites(l);
        int found = 0;
        for (int i = 0; i < s.length; i += 3) {
            if (Math.floorDiv(s[i], 16) == chunk.getPos().x && Math.floorDiv(s[i + 2], 16) == chunk.getPos().z) {
                assertEquals(Blocks.BUDDING_AMETHYST.defaultBlockState(), chunk.getBlockState(p.set(s[i], s[i + 1], s[i + 2])),
                        "budding under " + surface.getBlock() + " at " + s[i] + "," + s[i + 1] + "," + s[i + 2]);
                found++;
            }
        }
        return found;
    }

    /**
     * Snowy biomes leave snow block on the dome and the chamber floor: paint still lays the dome's shell and the
     * chamber's lining over it, and every budding block the layout picks is there.
     */
    @Test
    void paintCoversSnowyGround() {
        BlockState snow = Blocks.SNOW_BLOCK.defaultBlockState();
        IslandLayout l = sample().get(SEALED_SAMPLE / 2);
        int[] s = GeodeIsland.buddingSites(l);
        int minY = l.altitude - 20;
        int maxY = Math.min(TerrainProbe.MAX_Y - 2, l.altitude + 130);
        java.util.Set<Long> done = new java.util.HashSet<>();
        int budding = 0;
        for (int i = 0; i < s.length; i += 3) {
            net.minecraft.world.level.ChunkPos pos = new net.minecraft.world.level.ChunkPos(Math.floorDiv(s[i], 16), Math.floorDiv(s[i + 2], 16));
            if (!done.add(pos.toLong())) {
                continue;
            }
            int[] tops = new int[256];
            net.minecraft.world.level.chunk.ProtoChunk chunk = surfacedChunk(pos, snow, minY, maxY, tops);
            paintTagged(chunk);
            assertPainted(chunk, l, snow, minY, tops);
            budding += assertBudding(chunk, l, snow);
        }
        assertEquals(GeodeIsland.buddingCount(l), budding);
        assertTrue(budding >= 6 && budding <= 16, "budding " + budding);
    }

    /** Badlands and desert tops (red sand, terracotta) get the shell and the lining too. */
    @Test
    void paintCoversRedSandAndTerracotta() {
        IslandLayout l = sample().get(SEALED_SAMPLE / 2);
        int[] s = GeodeIsland.buddingSites(l);
        net.minecraft.world.level.ChunkPos pos = new net.minecraft.world.level.ChunkPos(Math.floorDiv(s[0], 16), Math.floorDiv(s[2], 16));
        int minY = l.altitude - 20;
        int maxY = Math.min(TerrainProbe.MAX_Y - 2, l.altitude + 130);
        for (BlockState surface : new BlockState[] {Blocks.RED_SAND.defaultBlockState(), Blocks.TERRACOTTA.defaultBlockState()}) {
            int[] tops = new int[256];
            net.minecraft.world.level.chunk.ProtoChunk chunk = surfacedChunk(pos, surface, minY, maxY, tops);
            paintTagged(chunk);
            assertPainted(chunk, l, surface, minY, tops);
            assertTrue(assertBudding(chunk, l, surface) > 0);
        }
    }

    /** A column with fluid on top keeps its top layers as they were. */
    @Test
    void fluidOnTopLeavesTheTopAlone() {
        BlockState snow = Blocks.SNOW_BLOCK.defaultBlockState();
        IslandLayout l = sample().get(SEALED_SAMPLE / 2);
        int[] s = GeodeIsland.buddingSites(l);
        net.minecraft.world.level.ChunkPos pos = new net.minecraft.world.level.ChunkPos(Math.floorDiv(s[0], 16), Math.floorDiv(s[2], 16));
        int minY = l.altitude - 20;
        int maxY = Math.min(TerrainProbe.MAX_Y - 2, l.altitude + 130);
        int[] tops = new int[256];
        net.minecraft.world.level.chunk.ProtoChunk chunk = surfacedChunk(pos, snow, minY, maxY, tops);
        net.minecraft.core.BlockPos.MutableBlockPos p = new net.minecraft.core.BlockPos.MutableBlockPos();
        List<int[]> wet = new ArrayList<>();
        for (int dx = 0; dx < 16; dx += 3) {
            for (int dz = 0; dz < 16; dz += 3) {
                int x = pos.getMinBlockX() + dx;
                int z = pos.getMinBlockZ() + dz;
                int top = tops[dx * 16 + dz];
                if (top > minY && GeodeIsland.surfaceBlock(l, x, top, z, 0) != null
                        && TerrainProbe.solid(x, top - 1, z) && TerrainProbe.solid(x, top - 2, z)) {
                    chunk.setBlockState(p.set(x, top, z), Blocks.WATER.defaultBlockState(), false);
                    wet.add(new int[] {x, top, z});
                }
            }
        }
        assertFalse(wet.isEmpty());
        primeSurface(chunk);
        paintTagged(chunk);
        for (int[] w : wet) {
            String at = w[0] + "," + w[2];
            assertEquals(Blocks.WATER.defaultBlockState(), chunk.getBlockState(p.set(w[0], w[1], w[2])), at);
            for (int depth = 1; depth < GeodeIsland.TOP_LAYERS; depth++) {
                assertEquals(Blocks.STONE.defaultBlockState(), chunk.getBlockState(p.set(w[0], w[1] - depth, w[2])),
                        "depth " + depth + " at " + at);
            }
        }
    }

    @Test
    void springsSkippedOnGeodeAndShattered() {
        String[] skipped = {"minecraft:spring_water", "minecraft:spring_lava", "minecraft:spring_lava_frozen",
                "minecraft:lake_lava_underground", "minecraft:lake_lava_surface", "minecraft:amethyst_geode",
                // Any spring, other mods' too.
                "biomesoplenty:spring_lava_nether", "somemod:hot_spring_water",
                // Any geode, other mods' too.
                "spectrum:topaz_geode", "spectrum:citrine_geode",
                // Any lake, other mods' too.
                "minecraft:lake_water", "biomeswevegone:crag_lake"};
        for (String id : skipped) {
            ResourceLocation rl = ResourceLocation.parse(id);
            assertTrue(IslandType.listedOffBody(rl), id);
        }
        for (String id : new String[] {"minecraft:ore_diamond", "minecraft:trees_plains",
                "biomeswevegone:crag_lake_vegetation", "spectrum:topaz_ore", "minecraft:ice_spike"}) {
            assertFalse(IslandType.listedOffBody(ResourceLocation.parse(id)), id);
        }
        assertFalse(IslandType.listedOffBody(null));
        // The listed features stay off shattered, geode, capsized, honeycomb, fossil and cascade bodies and those of
        // the eight later types; frozen, spire and rooted islands keep them like ordinary ones. The type alone decides,
        // with no id to read.
        assertTrue(IslandType.keepsListedFeaturesOff(IslandType.GEODE));
        assertTrue(IslandType.keepsListedFeaturesOff(IslandType.SHATTERED));
        assertFalse(IslandType.keepsListedFeaturesOff(IslandType.FROZEN));
        assertFalse(IslandType.keepsListedFeaturesOff(IslandType.SPIRE));
        assertFalse(IslandType.keepsListedFeaturesOff(IslandType.NONE));
        // The position lookup names the type of the body holding the column, and NONE over open void.
        IslandLayout geode = geodes(1).get(0);
        long[] c = com.skylore.islands.worldgen.IslandLayout.unwarp(geode.centerX, geode.centerZ);
        assertEquals(IslandType.GEODE, IslandType.bodyTypeAt((int) c[0], (int) c[1]));
        assertEquals(IslandType.NONE, IslandType.bodyTypeAt((int) c[0] + 3 * SkyloreConfig.cellSize() / 2 + 7, (int) c[1] + 100000));
        IslandLayout plain = TerrainProbe.findLayout(i -> IslandType.of(i) == IslandType.NONE && !Volcano.isVolcano(i), 10);
        long[] p = com.skylore.islands.worldgen.IslandLayout.unwarp(plain.centerX, plain.centerZ);
        assertEquals(IslandType.NONE, IslandType.bodyTypeAt((int) p[0], (int) p[1]));
    }

    @Test
    void clustersOnlyBesideBudding() {
        int clusters = 0;
        for (IslandLayout l : geodes(6)) {
            int[] s = GeodeIsland.buddingSites(l);
            for (int i = 0; i < s.length; i += 3) {
                for (net.minecraft.core.Direction d : net.minecraft.core.Direction.values()) {
                    BlockState cl = GeodeIsland.clusterFor(l, s[i], s[i + 1], s[i + 2], d);
                    assertEquals(cl, GeodeIsland.clusterFor(l, s[i], s[i + 1], s[i + 2], d));
                    if (cl != null) {
                        assertTrue(cl.is(Blocks.AMETHYST_CLUSTER) || cl.is(Blocks.LARGE_AMETHYST_BUD)
                                || cl.is(Blocks.MEDIUM_AMETHYST_BUD) || cl.is(Blocks.SMALL_AMETHYST_BUD), cl.toString());
                        assertEquals(d, cl.getValue(net.minecraft.world.level.block.AmethystClusterBlock.FACING));
                        clusters++;
                    }
                }
                // Not beside a budding block: nothing.
                assertNull(GeodeIsland.clusterFor(l, s[i] + 1, s[i + 1] + 5, s[i + 2], net.minecraft.core.Direction.UP));
            }
        }
        assertTrue(clusters > 20, "clusters " + clusters);
    }

    // ---- chamber lights --------------------------------------------------------------------------------------

    /** Block light each placed block gives, as vanilla has it; 0 for anything else. */
    private static int emits(BlockState s) {
        return s == null ? 0 : s.getLightEmission();
    }

    /** The lights of {@code l}: x, y, z and the block. */
    private static List<Object[]> placedLights(IslandLayout l) {
        List<Object[]> out = new ArrayList<>();
        int[] s = GeodeIsland.lightSites(l);
        for (int i = 0; i < s.length; i += GeodeIsland.LIGHT_STRIDE) {
            out.add(new Object[] {s[i], s[i + 1], s[i + 2], GeodeIsland.lightBlock(s[i + 3])});
        }
        return out;
    }

    /**
     * The chamber's air as the terrain draws it: everything open reachable from the chamber's middle, staying under
     * the designed roof, and in a crack's columns (inside the chamber or out in its trench) under the dome's designed
     * top less half the shell, so the floor under every crack and the trench's sunken floor are in it.
     */
    private static BitSet chamberAir(Terrain t) {
        IslandLayout l = t.l;
        BitSet air = new BitSet();
        Map<Long, Double> ceilings = new HashMap<>();
        long[] c = com.skylore.islands.worldgen.IslandLayout.unwarp(l.centerX, l.centerZ);
        int sy = l.altitude + GeodeIsland.FLOOR_DY + 4;
        ArrayDeque<int[]> queue = new ArrayDeque<>();
        air.set(t.index((int) c[0], sy, (int) c[1]));
        queue.add(new int[] {(int) c[0], sy, (int) c[1]});
        GeodeIsland.Chamber ch = new GeodeIsland.Chamber();
        while (!queue.isEmpty()) {
            int[] p = queue.poll();
            for (int[] f : FACES) {
                int x = p[0] + f[0];
                int y = p[1] + f[1];
                int z = p[2] + f[2];
                if (!t.inside(x, y, z) || air.get(t.index(x, y, z)) || t.solid(x, y, z)) {
                    continue;
                }
                // A crack's column is open as far up as the dome's rock would stand over it, less half the shell:
                // its trench and slit, wherever the crack runs, never the outside of the dome.
                double ceiling = ceilings.computeIfAbsent(((long) x << 32) ^ (z & 0xFFFFFFFFL), k ->
                        GeodeIsland.isCrack(l, x, z) ? GeodeIsland.topAt(l, x, z) - GeodeIsland.ROOF_DEPTH / 2.0
                                : GeodeIsland.chamber(l, x, z, ch) && ch.carveHoriz < 4.0 * TerrainProbe.CELL_H ? ch.carveTopDy
                                : Double.NEGATIVE_INFINITY);
                if (y - l.altitude > ceiling) {
                    continue;
                }
                air.set(t.index(x, y, z));
                queue.add(new int[] {x, y, z});
            }
        }
        return air;
    }

    /**
     * Block light over the terrain box, one less per block moved through open blocks. Each block gives what is really
     * placed there, as the decoration places it: the budding blocks' clusters first, then each light only where its
     * block is still open.
     */
    private static byte[] blockLight(Terrain t, List<Object[]> lights) {
        byte[] light = new byte[t.sizeX * t.sizeZ * t.sizeY];
        ArrayDeque<int[]> queue = new ArrayDeque<>();
        List<Object[]> all = new ArrayList<>();
        int[] b = GeodeIsland.buddingSites(t.l);
        for (int i = 0; i < b.length; i += 3) {
            for (net.minecraft.core.Direction d : net.minecraft.core.Direction.values()) {
                int x = b[i] + d.getStepX();
                int y = b[i + 1] + d.getStepY();
                int z = b[i + 2] + d.getStepZ();
                BlockState cl = GeodeIsland.clusterFor(t.l, b[i], b[i + 1], b[i + 2], d);
                if (cl != null && t.inside(x, y, z) && !t.solid(x, y, z)) {
                    all.add(new Object[] {x, y, z, cl});
                }
            }
        }
        all.addAll(lights);
        java.util.Set<Integer> taken = new java.util.HashSet<>();
        for (Object[] o : all) {
            int x = (int) o[0];
            int y = (int) o[1];
            int z = (int) o[2];
            int idx = t.index(x, y, z);
            if (!taken.add(idx)) {
                continue;
            }
            int e = emits((BlockState) o[3]);
            if (e > light[idx]) {
                light[idx] = (byte) e;
                queue.add(new int[] {x, y, z});
            }
        }
        while (!queue.isEmpty()) {
            int[] p = queue.poll();
            int next = light[t.index(p[0], p[1], p[2])] - 1;
            if (next <= 0) {
                continue;
            }
            for (int[] f : FACES) {
                int x = p[0] + f[0];
                int y = p[1] + f[1];
                int z = p[2] + f[2];
                if (!t.inside(x, y, z) || t.solid(x, y, z)) {
                    continue;
                }
                int idx = t.index(x, y, z);
                if (light[idx] < next) {
                    light[idx] = (byte) next;
                    queue.add(new int[] {x, y, z});
                }
            }
        }
        return light;
    }

    /**
     * Every open block over the chamber's ground (its floor, the ledges up its walls, and the floor under the cracks and
     * along their trenches) has block light from the lichen and amethyst, sky light left out, so no monster spawns in
     * there by day or night; the smallest and largest chambers
     * included. A chamber takes about twice the lichen its floor alone needs (one per 85 blocks), for its ledges and
     * cracks.
     */
    @Test
    void lightsReachEveryFloorBlock() {
        StringBuilder bad = new StringBuilder();
        StringBuilder counts = new StringBuilder();
        for (IslandLayout l : sample()) {
            Terrain t = flood(l).t;
            List<Object[]> lights = placedLights(l);
            byte[] light = blockLight(t, lights);
            BitSet air = chamberAir(t);
            int floor = 0;
            int crackFloor = 0;
            int dark = 0;
            String first = null;
            for (int idx = air.nextSetBit(0); idx >= 0; idx = air.nextSetBit(idx + 1)) {
                int y = idx % t.sizeY + t.minY;
                int col = idx / t.sizeY;
                int x = col / t.sizeZ + t.minX;
                int z = col % t.sizeZ + t.minZ;
                if (!t.solid(x, y - 1, z)) {
                    continue;
                }
                floor++;
                crackFloor += GeodeIsland.isCrack(l, x, z) ? 1 : 0;
                if (light[idx] < 1) {
                    dark++;
                    if (first == null) {
                        first = x + "," + y + "," + z + " (dy " + (y - l.altitude - GeodeIsland.FLOOR_DY - 1) + ")";
                    }
                }
            }
            long lichen = lights.stream().filter(o -> ((BlockState) o[3]).is(Blocks.GLOW_LICHEN)).count();
            String who = "cell " + l.cellX + "," + l.cellZ + " radius " + l.baseRadius;
            counts.append(who).append(": floor ").append(floor).append(" lichen ").append(lichen).append('\n');
            if (dark > 0) {
                bad.append(who).append(": ").append(dark).append(" dark of ").append(floor).append(", first ").append(first)
                        .append('\n');
            }
            assertTrue(floor > 2000, "floor " + floor + " on " + who);
            assertTrue(crackFloor > 100, "floor under the cracks " + crackFloor + " on " + who);
            // A light 7 block lights at most 85 blocks of a flat floor; the ledges up the walls and the cracks' floors take
            // about as many again.
            if (lichen > floor / 85 * 2 + 60) {
                bad.append(who).append(": lichen ").append(lichen).append('\n');
            }
        }
        assertTrue(bad.length() == 0, bad + "counts:\n" + counts);
    }

    /**
     * Each light is in an open block of its own: lichen on the one face it claims, which is solid (ground, wall or
     * roof), a loose cluster standing on the ground. None takes a block where a budding block's clusters grow.
     */
    @Test
    void lightsSitOnSolidFaces() {
        int lichen = 0;
        int onWalls = 0;
        int clusters = 0;
        for (IslandLayout l : sample()) {
            Terrain t = flood(l).t;
            int[] b = GeodeIsland.buddingSites(l);
            java.util.Set<List<Integer>> blocks = new java.util.HashSet<>();
            for (Object[] o : placedLights(l)) {
                assertTrue(blocks.add(List.of((int) o[0], (int) o[1], (int) o[2])), "two lights in one block at "
                        + o[0] + "," + o[1] + "," + o[2]);
                int x = (int) o[0];
                int y = (int) o[1];
                int z = (int) o[2];
                BlockState s = (BlockState) o[3];
                String at = s + " at " + x + "," + y + "," + z;
                assertFalse(t.solid(x, y, z), "buried " + at);
                for (int i = 0; i < b.length; i += 3) {
                    assertTrue(Math.abs(b[i] - x) + Math.abs(b[i + 1] - y) + Math.abs(b[i + 2] - z) > 1, "on budding " + at);
                }
                if (!s.is(Blocks.GLOW_LICHEN)) {
                    assertEquals(Blocks.AMETHYST_CLUSTER.defaultBlockState()
                            .setValue(net.minecraft.world.level.block.AmethystClusterBlock.FACING, net.minecraft.core.Direction.UP), s);
                    assertTrue(t.solid(x, y - 1, z), "floating " + at);
                    clusters++;
                    continue;
                }
                lichen++;
                int faces = 0;
                for (net.minecraft.core.Direction d : net.minecraft.core.Direction.values()) {
                    if (s.getValue(net.minecraft.world.level.block.MultifaceBlock.getFaceProperty(d))) {
                        faces++;
                        assertTrue(t.solid(x + d.getStepX(), y + d.getStepY(), z + d.getStepZ()), "nothing on the " + d + " of " + at);
                        onWalls += d == net.minecraft.core.Direction.DOWN ? 0 : 1;
                    }
                }
                assertEquals(1, faces, at);
            }
        }
        assertTrue(lichen > 1000, "lichen " + lichen);
        assertTrue(onWalls > 50, "lichen on walls " + onWalls);
        assertTrue(clusters >= 3 * sample().size(), "clusters " + clusters);
    }

    /**
     * The lights of every geode of the test area, in cell order, hash to what they were before the lighting engine was
     * shared with the other types' dark spaces: moving it changed no light.
     */
    @Test
    void geodeLightsUnchanged() {
        int h = 1;
        int count = 0;
        for (IslandLayout l : geodes(Integer.MAX_VALUE)) {
            h = 31 * h + java.util.Arrays.hashCode(GeodeIsland.lightSites(l));
            count++;
        }
        assertEquals(GEODE_FINGERPRINT, h, "over " + count + " geodes");
    }

    private static final int GEODE_FINGERPRINT = 1898135918;

    /** No two lights of a chamber share a block, on every geode of the test area. */
    @Test
    void oneLightPerBlock() {
        int chambers = 0;
        for (IslandLayout l : geodes(Integer.MAX_VALUE)) {
            int[] s = GeodeIsland.lightSites(l);
            java.util.Set<List<Integer>> blocks = new java.util.HashSet<>();
            for (int i = 0; i < s.length; i += GeodeIsland.LIGHT_STRIDE) {
                assertTrue(blocks.add(List.of(s[i], s[i + 1], s[i + 2])), "two lights at " + s[i] + "," + s[i + 1] + ","
                        + s[i + 2] + " on cell " + l.cellX + "," + l.cellZ);
            }
            chambers += s.length > 0 ? 1 : 0;
        }
        assertTrue(chambers >= 20, "chambers " + chambers);
    }

    /** Another thread, with its own copy of the layout, gets the lights already worked out rather than working them out again. */
    @Test
    void lightSitesSharedAcrossThreads() throws Exception {
        IslandLayout l = sample().get(0);
        l.geodeLights = null;
        GeodeIsland.forgetSharedLights();
        int builds = GeodeLights.BUILDS.get();
        int[] mine = GeodeIsland.lightSites(l);
        assertEquals(builds + 1, GeodeLights.BUILDS.get());
        int[][] theirs = new int[1][];
        IslandLayout[] copy = new IslandLayout[1];
        Thread other = new Thread(() -> {
            TerrainProbe.useSeed(TerrainProbe.SEED);
            copy[0] = TerrainProbe.layoutOfCell(l.cellX, l.cellZ);
            theirs[0] = GeodeIsland.lightSites(copy[0]);
        });
        other.start();
        other.join();
        assertTrue(copy[0] != l, "the other thread had the same layout object");
        org.junit.jupiter.api.Assertions.assertArrayEquals(mine, theirs[0]);
        assertEquals(builds + 1, GeodeLights.BUILDS.get());
    }

    /**
     * The sites are a pure function of the layout, worked out once however many chunks ask, and each chunk is handed
     * exactly the sites whose column is inside it, whatever order the chunks come in.
     */
    @Test
    void lightSitesDeterministic() {
        for (IslandLayout l : List.of(sample().get(0), sample().get(SEALED_SAMPLE - 1))) {
            int[] first = GeodeIsland.lightSites(l).clone();
            l.geodeLights = null;
            GeodeIsland.forgetSharedLights();
            org.junit.jupiter.api.Assertions.assertArrayEquals(first, GeodeIsland.lightSites(l));
            java.util.Set<List<Integer>> want = new java.util.HashSet<>();
            for (int i = 0; i < first.length; i += GeodeIsland.LIGHT_STRIDE) {
                want.add(List.of(first[i], first[i + 1], first[i + 2], first[i + 3]));
            }
            assertEquals(first.length / GeodeIsland.LIGHT_STRIDE, want.size(), "duplicate sites");
            long[] c = com.skylore.islands.worldgen.IslandLayout.unwarp(l.centerX, l.centerZ);
            int half = l.baseRadius + 32;
            int cx0 = Math.floorDiv((int) c[0] - half, 16);
            int cz0 = Math.floorDiv((int) c[1] - half, 16);
            int n = half * 2 / 16 + 2;
            for (boolean reverse : new boolean[] {false, true}) {
                l.geodeLights = null;
                GeodeIsland.forgetSharedLights();
                int builds = GeodeLights.BUILDS.get();
                java.util.Set<List<Integer>> geodeCells = new java.util.HashSet<>();
                java.util.Set<List<Integer>> got = new java.util.HashSet<>();
                int handed = 0;
                for (int a = 0; a < n * n; a++) {
                    int i = reverse ? n * n - 1 - a : a;
                    int chunkX = cx0 + i / n;
                    int chunkZ = cz0 + i % n;
                    IslandLayout[] near = GeodeIsland.geodesNearChunk(chunkX, chunkZ);
                    for (IslandLayout g : near) {
                        geodeCells.add(List.of(g.cellX, g.cellZ));
                    }
                    int[] s = GeodeIsland.lightsInChunk(near, chunkX, chunkZ);
                    for (int k = 0; k < s.length; k += GeodeIsland.LIGHT_STRIDE) {
                        assertEquals(chunkX, Math.floorDiv(s[k], 16));
                        assertEquals(chunkZ, Math.floorDiv(s[k + 2], 16));
                        List<Integer> site = List.of(s[k], s[k + 1], s[k + 2], s[k + 3]);
                        if (want.contains(site)) {
                            handed++;
                            got.add(site);
                        }
                    }
                }
                java.util.Set<List<Integer>> missing = new java.util.HashSet<>(want);
                missing.removeAll(got);
                assertTrue(missing.isEmpty(), "not handed to any chunk: " + missing);
                assertEquals(want.size(), handed, "a site handed to two chunks");
                // At most one build per geode, however many chunks ask.
                int built = GeodeLights.BUILDS.get() - builds;
                assertTrue(built <= geodeCells.size(), "builds " + built + " for " + geodeCells.size() + " geodes");
            }
        }
    }

    /**
     * The geode at -2356 -7926 in seed 20261121 with the pack's config (spire chance 14), whose cracks open on a snowy
     * taiga. The snowy biomes' freeze_top_layer runs before the island decoration and lays a snow layer on every open
     * block over ground under open sky, the crack floor included. Every light still goes in, so the floor under the
     * cracks, which went dark in a world of this seed, is lit.
     */
    @Test
    void lightsGoInUnderSnowOnSnowyCracks() {
        SkyloreConfig.setIslandTypeChanceOverride(IslandType.SPIRE, 14);
        IslandLayout l = TerrainProbe.layoutOfCell(-5, -16);
        assertTrue(l != null && IslandType.isGeode(l) && l.baseRadius == 118 && l.altitude == 139, "not the seed's geode");
        Terrain t = new Terrain(l);
        BlockState snow = Blocks.SNOW.defaultBlockState();
        BlockState air = Blocks.AIR.defaultBlockState();
        List<Object[]> lights = new ArrayList<>();
        int snowed = 0;
        for (Object[] o : placedLights(l)) {
            int x = (int) o[0];
            int y = (int) o[1];
            int z = (int) o[2];
            BlockState there = y == t.top(x, z) + 1 ? snow : air;
            snowed += there == snow ? 1 : 0;
            if (GeodeIsland.lightFits(there)) {
                lights.add(o);
            }
        }
        assertTrue(snowed > 20, "lights under open sky " + snowed);
        byte[] light = blockLight(t, lights);
        BitSet chamber = chamberAir(t);
        StringBuilder dark = new StringBuilder();
        int floor = 0;
        int darkCount = 0;
        for (int idx = chamber.nextSetBit(0); idx >= 0; idx = chamber.nextSetBit(idx + 1)) {
            int y = idx % t.sizeY + t.minY;
            int col = idx / t.sizeY;
            int x = col / t.sizeZ + t.minX;
            int z = col % t.sizeZ + t.minZ;
            if (!t.solid(x, y - 1, z)) {
                continue;
            }
            floor++;
            if (light[idx] < 1 && darkCount++ < 12) {
                dark.append(' ').append(x).append(',').append(y).append(',').append(z);
            }
        }
        // The floor spots under the cracks that a world of this seed showed at block light 0.
        int[][] seen = {{-2312, -7964}, {-2314, -7962}, {-2316, -7960}, {-2320, -7958}, {-2322, -7956}, {-2324, -7954},
                {-2330, -7950}, {-2324, -7944}, {-2326, -7942}, {-2328, -7940}, {-2330, -7938}, {-2390, -7920}};
        StringBuilder seenDark = new StringBuilder();
        for (int[] p : seen) {
            assertFalse(t.solid(p[0], 142, p[1]) || !t.solid(p[0], 141, p[1]), "not floor at " + p[0] + "," + p[1]);
            if (light[t.index(p[0], 142, p[1])] < 1) {
                seenDark.append(' ').append(p[0]).append(",142,").append(p[1]);
            }
        }
        assertTrue(darkCount == 0 && seenDark.length() == 0, darkCount + " dark of " + floor + ":" + dark
                + "; dark where the world was:" + seenDark + " (" + snowed + " lights under open sky)");
    }
}
