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
import java.util.BitSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HoneycombIslandTest {
    private static final int HALF = 100;
    /** Honeycomb islands the block-level tests walk. */
    private static final int SAMPLE = 12;
    private static final int[][] FACES = {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}};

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

    private static List<IslandLayout> honeycombs(int max) {
        List<IslandLayout> out = new ArrayList<>();
        for (int cx = -HALF; cx < HALF && out.size() < max; cx++) {
            for (int cz = -HALF; cz < HALF && out.size() < max; cz++) {
                IslandLayout l = TerrainProbe.layoutOfCell(cx, cz);
                if (l != null && l.archetype >= 0 && IslandType.isHoneycomb(l)) {
                    out.add(l);
                }
            }
        }
        return out;
    }

    private static List<IslandLayout> sampleCache;

    /** The honeycomb islands the block-level tests walk: spread over the radius range, smallest and largest included. */
    private static List<IslandLayout> sample() {
        if (sampleCache == null) {
            List<IslandLayout> all = new ArrayList<>(honeycombs(Integer.MAX_VALUE));
            all.sort((a, b) -> Integer.compare(a.baseRadius, b.baseRadius));
            List<IslandLayout> out = new ArrayList<>();
            for (int i = 0; i < SAMPLE && i < all.size(); i++) {
                out.add(all.get(i * (all.size() - 1) / Math.max(1, SAMPLE - 1)));
            }
            assertTrue(out.size() >= 10, "honeycomb islands in the test area: " + all.size());
            sampleCache = out;
        }
        return sampleCache;
    }

    private static String who(IslandLayout l) {
        return "cell " + l.cellX + "," + l.cellZ + " radius " + l.baseRadius;
    }

    // ---- block-level terrain of one island, with corner densities computed once --------------------------------

    /** The interpolated terrain over a box round one island's body and tunnels, as TerrainProbe reads it. */
    static final class Terrain {
        /** The box reaches this far under the altitude: past every belly and the deepest spire under it. */
        private static final int BELOW = 190;
        final IslandLayout l;
        final HoneycombIsland.Shape s;
        final int minX;
        final int minZ;
        final int minY;
        final int sizeX;
        final int sizeZ;
        final int sizeY;
        private final int cx0;
        private final int cz0;
        private final int cy0;
        private final int ncz;
        private final int ncy;
        private final double[] corners;
        private final Map<Long, double[]> bodies = new HashMap<>();

        Terrain(IslandLayout l) {
            this.l = l;
            s = HoneycombIsland.shape(l);
            long[] c = com.skylore.islands.worldgen.IslandLayout.unwarp(l.centerX, l.centerZ);
            int half = (int) (l.baseRadius * 1.6) + 16;
            minX = Math.min(s.minX, (int) c[0] - half) - 8;
            minZ = Math.min(s.minZ, (int) c[1] - half) - 8;
            sizeX = Math.max(s.maxX, (int) c[0] + half) + 8 - minX;
            sizeZ = Math.max(s.maxZ, (int) c[1] + half) + 8 - minZ;
            minY = Math.max(TerrainProbe.MIN_Y, Math.min(s.minY, l.altitude - BELOW) - 8);
            sizeY = Math.min(TerrainProbe.MAX_Y - 1, Math.max(s.maxY, l.altitude + 64) + 8) - minY;
            cx0 = Math.floorDiv(minX, TerrainProbe.CELL_H) * TerrainProbe.CELL_H;
            cz0 = Math.floorDiv(minZ, TerrainProbe.CELL_H) * TerrainProbe.CELL_H;
            cy0 = TerrainProbe.MIN_Y + Math.floorDiv(minY - TerrainProbe.MIN_Y, TerrainProbe.CELL_V) * TerrainProbe.CELL_V;
            int ncx = (minX + sizeX - cx0) / TerrainProbe.CELL_H + 2;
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
        }

        boolean inside(int x, int y, int z) {
            return x >= minX && x < minX + sizeX && z >= minZ && z < minZ + sizeZ && y >= minY && y < minY + sizeY;
        }

        int index(int x, int y, int z) {
            return ((x - minX) * sizeZ + (z - minZ)) * sizeY + (y - minY);
        }

        private double corner(int i, int j, int k) {
            return corners[(i * ncz + k) * ncy + j];
        }

        private static double lerp(double t, double a, double b) {
            return a + t * (b - a);
        }

        boolean solid(int x, int y, int z) {
            int i = Math.floorDiv(x - cx0, TerrainProbe.CELL_H);
            int k = Math.floorDiv(z - cz0, TerrainProbe.CELL_H);
            int j = Math.floorDiv(y - cy0, TerrainProbe.CELL_V);
            double tx = (x - cx0 - i * TerrainProbe.CELL_H) / (double) TerrainProbe.CELL_H;
            double tz = (z - cz0 - k * TerrainProbe.CELL_H) / (double) TerrainProbe.CELL_H;
            double ty = (y - cy0 - j * TerrainProbe.CELL_V) / (double) TerrainProbe.CELL_V;
            double bottom = lerp(tz, lerp(tx, corner(i, j, k), corner(i + 1, j, k)), lerp(tx, corner(i, j, k + 1), corner(i + 1, j, k + 1)));
            double top = lerp(tz, lerp(tx, corner(i, j + 1, k), corner(i + 1, j + 1, k)),
                    lerp(tx, corner(i, j + 1, k + 1), corner(i + 1, j + 1, k + 1)));
            return lerp(ty, bottom, top) > 0;
        }

        private int[] tops;
        private int[] bottoms;

        /** Highest solid y of the column inside the box, Integer.MIN_VALUE if none. */
        int top(int x, int z) {
            column(x, z);
            return tops[(x - minX) * sizeZ + (z - minZ)];
        }

        /** Lowest solid y of the column inside the box, Integer.MAX_VALUE if none. */
        int bottom(int x, int z) {
            column(x, z);
            return bottoms[(x - minX) * sizeZ + (z - minZ)];
        }

        private void column(int x, int z) {
            if (tops == null) {
                tops = new int[sizeX * sizeZ];
                bottoms = new int[sizeX * sizeZ];
                java.util.Arrays.fill(tops, Integer.MAX_VALUE);
            }
            int c = (x - minX) * sizeZ + (z - minZ);
            if (tops[c] != Integer.MAX_VALUE) {
                return;
            }
            int top = Integer.MIN_VALUE;
            for (int y = minY + sizeY - 1; y >= minY; y--) {
                if (solid(x, y, z)) {
                    top = y;
                    break;
                }
            }
            int bottom = Integer.MAX_VALUE;
            for (int y = minY; y <= top; y++) {
                if (solid(x, y, z)) {
                    bottom = y;
                    break;
                }
            }
            tops[c] = top;
            bottoms[c] = bottom;
        }

        /** True for solid somewhere over (x, y, z) in the box. */
        boolean roofed(int x, int y, int z) {
            return y < top(x, z);
        }

        /** True for solid somewhere under (x, y, z) in the box. */
        boolean floored(int x, int y, int z) {
            return y > bottom(x, z);
        }

        /** True inside the island's designed body: on its outline, under its designed top and over its belly. */
        boolean inBody(int x, int y, int z) {
            double[] b = bodies.computeIfAbsent(((long) x << 32) ^ (z & 0xFFFFFFFFL), key -> body(x, z));
            double dy = y - l.altitude;
            return b != null && dy <= b[0] && dy >= -b[1];
        }

        private double[] body(int x, int z) {
            double wx = x + com.skylore.islands.worldgen.IslandLayout.warpOffsetX(x, z);
            double wz = z + com.skylore.islands.worldgen.IslandLayout.warpOffsetZ(x, z);
            double dx = wx - l.centerX;
            double dz = wz - l.centerZ;
            double angle = Math.atan2(dz, dx);
            double n = Math.hypot(dx, dz) / Volcano.effectiveRadius(l, angle);
            if (n >= 1.0 || !HoneycombIsland.ownColumn(l, x, z)) {
                return null;
            }
            double smooth = Math.cos(n * (Math.PI / 2.0));
            double top = IslandSurface.baseTop(l, x, z, wx, wz, n, angle, smooth);
            double belly = IslandVolume.bottomBase(l, smooth, IslandVolume.surfaceNoise2D(x, z));
            if (com.skylore.islands.worldgen.IslandLayout.isLargeLand(l)) {
                belly += IslandVolume.spireDepth(x, z, smooth, belly);
            }
            return new double[] {top, belly};
        }
    }

    private static final Map<Long, Terrain> TERRAINS = new HashMap<>();

    private static Terrain terrain(IslandLayout l) {
        return TERRAINS.computeIfAbsent(((long) l.cellX << 32) ^ (l.cellZ & 0xFFFFFFFFL), k -> new Terrain(l));
    }

    private static boolean isMouth(HoneycombIsland.Shape s, int i) {
        return s.kind[i] == HoneycombIsland.SIDE_MOUTH || s.kind[i] == HoneycombIsland.UNDER_MOUTH;
    }

    /** Blocks from segment {@code i}'s first end to where it opens (its full length for a segment that doesn't). */
    private static double openingAlong(HoneycombIsland.Shape s, int i) {
        double ux = s.bx[i] - s.ax[i];
        double uy = s.by[i] - s.ay[i];
        double uz = s.bz[i] - s.az[i];
        double len = Math.sqrt(ux * ux + uy * uy + uz * uz);
        if (!isMouth(s, i)) {
            return len;
        }
        return Math.sqrt(Math.pow(s.ex[i] - s.ax[i], 2) + Math.pow(s.ey[i] - s.ay[i], 2) + Math.pow(s.ez[i] - s.az[i], 2));
    }

    // ---- shape ---------------------------------------------------------------------------------------------------

    /**
     * At points every 4 blocks along each tunnel, mouth and top opening, the opening across the axis is clear in the
     * interpolated terrain for at least 5 blocks wide by 6 high (a shaft, near upright, 5 by 5 across). Tunnels and
     * top openings are 3 to 4 blocks across from their axis, mouths 3 to 5, and taller than wide.
     */
    @Test
    void tunnelsOpenAtBlockLevel() {
        StringBuilder bad = new StringBuilder();
        int points = 0;
        for (IslandLayout l : sample()) {
            Terrain t = terrain(l);
            HoneycombIsland.Shape s = t.s;
            int closed = 0;
            String first = null;
            for (int i = 0; i < s.count; i++) {
                int kind = s.kind[i];
                if (kind == HoneycombIsland.POCKET) {
                    continue;
                }
                double r = s.radius[i];
                if (isMouth(s, i)) {
                    assertTrue(r >= 3.0 && r <= 5.0, "mouth half-width " + r + " on " + who(l));
                } else {
                    assertTrue(r >= 3.0 && r <= 4.0, "tunnel or opening half-width " + r + " on " + who(l));
                }
                double ux = s.bx[i] - s.ax[i];
                double uy = s.by[i] - s.ay[i];
                double uz = s.bz[i] - s.az[i];
                double len = Math.sqrt(ux * ux + uy * uy + uz * uz);
                ux /= len;
                uy /= len;
                uz /= len;
                double end = openingAlong(s, i);
                for (double d = 0.0; d <= end; d += 4.0) {
                    double px = s.ax[i] + ux * d;
                    double py = s.ay[i] + uy * d;
                    double pz = s.az[i] + uz * d;
                    points++;
                    if (!clearAcross(t, px, py, pz, ux, uy, uz)) {
                        closed++;
                        if (first == null) {
                            first = "kind " + kind + " r " + r + " at " + Math.round(px) + "," + Math.round(py) + ","
                                    + Math.round(pz) + " d " + d + " of " + end + " u " + String.format("%.2f,%.2f,%.2f", ux, uy, uz)
                                    + "\n" + section(t, px, py, pz, ux, uz);
                        }
                    }
                }
            }
            if (closed > 0) {
                bad.append(who(l)).append(": ").append(closed).append(" points not clear 5 by 6, first ").append(first)
                        .append('\n');
            }
        }
        assertTrue(points > 500, "points " + points);
        assertTrue(bad.length() == 0, bad.toString());
    }

    /**
     * True when the opening across unit axis (ux, uy, uz) at (px, py, pz) is clear: for a near upright axis 5 by 5
     * blocks round it; otherwise 5 blocks wide across the axis by 6 blocks high, the axis in the middle two rows.
     */
    private static boolean clearAcross(Terrain t, double px, double py, double pz, double ux, double uy, double uz) {
        int y0 = (int) Math.round(py);
        if (Math.abs(uy) > 0.8) {
            for (int w = -2; w <= 2; w++) {
                for (int v = -2; v <= 2; v++) {
                    if (closedAt(t, (int) Math.round(px) + w, y0, (int) Math.round(pz) + v)) {
                        return false;
                    }
                }
            }
            return true;
        }
        double al = Math.hypot(ux, uz);
        double ax = -uz / al;
        double az = ux / al;
        for (int low : new int[] {-2, -3}) {
            boolean clear = true;
            for (int w = -2; w <= 2 && clear; w++) {
                int x = (int) Math.round(px + w * ax);
                int z = (int) Math.round(pz + w * az);
                for (int h = low; h < low + 6 && clear; h++) {
                    clear = !closedAt(t, x, y0 + h, z);
                }
            }
            if (clear) {
                return true;
            }
        }
        return false;
    }

    private static String section(Terrain t, double px, double py, double pz, double ux, double uz) {
        double al = Math.hypot(ux, uz);
        double ax = -uz / al;
        double az = ux / al;
        StringBuilder b = new StringBuilder();
        int y0 = (int) Math.round(py);
        for (int h = 6; h >= -6; h--) {
            for (int w = -6; w <= 6; w++) {
                b.append(closedAt(t, (int) Math.round(px + w * ax), y0 + h, (int) Math.round(pz + w * az)) ? '#' : '.');
            }
            b.append(" ").append(y0 + h).append('\n');
        }
        return b.toString();
    }

    private static boolean closedAt(Terrain t, int x, int y, int z) {
        return t.inside(x, y, z) && t.solid(x, y, z);
    }

    /** The widest a tunnel may be across, in blocks, at its axis's height. */
    private static final int MAX_TUNNEL_WIDTH = 9;

    /**
     * Tunnels stay narrow: at points every 4 blocks along each tunnel, away from its ends and from every other tunnel,
     * mouth or pocket, the open run across the axis at the axis's height is at most MAX_TUNNEL_WIDTH blocks.
     */
    @Test
    void tunnelsNoWiderThanNine() {
        StringBuilder bad = new StringBuilder();
        List<Integer> widths = new ArrayList<>();
        List<Integer> heights = new ArrayList<>();
        for (IslandLayout l : sample()) {
            Terrain t = terrain(l);
            HoneycombIsland.Shape s = t.s;
            for (int i = 0; i < s.count; i++) {
                if (s.kind[i] != HoneycombIsland.TUNNEL) {
                    continue;
                }
                double ux = s.bx[i] - s.ax[i];
                double uy = s.by[i] - s.ay[i];
                double uz = s.bz[i] - s.az[i];
                double len = Math.sqrt(ux * ux + uy * uy + uz * uz);
                ux /= len;
                uy /= len;
                uz /= len;
                double al = Math.hypot(ux, uz);
                if (Math.abs(uy) > 0.8) {
                    continue;
                }
                double ax = -uz / al;
                double az = ux / al;
                for (double d = 12.0; d <= len - 12.0; d += 4.0) {
                    double px = s.ax[i] + ux * d;
                    double py = s.ay[i] + uy * d;
                    double pz = s.az[i] + uz * d;
                    boolean alone = true;
                    for (int j = 0; j < s.count && alone; j++) {
                        alone = j == i || s.axisDistance(j, px, py, pz) > s.radius[j] + 8.0;
                    }
                    if (!alone || Math.hypot(px - s.chamberX, pz - s.chamberZ) < s.chamberR + 12.0) {
                        continue;
                    }
                    int y0 = (int) Math.round(py);
                    int x0 = (int) Math.round(px);
                    int z0 = (int) Math.round(pz);
                    if (closedAt(t, x0, y0, z0)) {
                        continue;
                    }
                    int width = 1;
                    for (int dir = -1; dir <= 1; dir += 2) {
                        for (int k = 1; k < 20 && !closedAt(t, (int) Math.round(px + dir * k * ax), y0,
                                (int) Math.round(pz + dir * k * az)); k++) {
                            width++;
                        }
                    }
                    int height = 1;
                    for (int dir = -1; dir <= 1; dir += 2) {
                        for (int k = 1; k < 30 && !closedAt(t, x0, y0 + dir * k, z0); k++) {
                            height++;
                        }
                    }
                    widths.add(width);
                    heights.add(height);
                    if (width > MAX_TUNNEL_WIDTH) {
                        bad.append(who(l)).append(": ").append(width).append(" wide at ").append(x0).append(',').append(y0)
                                .append(',').append(z0).append('\n');
                    }
                }
            }
        }
        java.util.Collections.sort(widths);
        java.util.Collections.sort(heights);
        String counts = widths.size() + " points, width median " + widths.get(widths.size() / 2) + " max "
                + widths.get(widths.size() - 1) + ", height median " + heights.get(heights.size() / 2) + " max "
                + heights.get(heights.size() - 1);
        assertTrue(widths.size() > 150, counts);
        assertTrue(bad.length() == 0, bad + counts);
    }

    /** Mouths whose openings lie this close count as one. */
    private static final double SAME_OPENING = 8.0;

    /**
     * Each island has 24 to 40 distinct mouths (openings at least SAME_OPENING apart), and from 4 blocks inside each an
     * air flood reaches a block outside the island's outline (off its outline or columns, over its designed top or
     * under its designed belly) within 20 moves, by the mouth's own opening (within 8 blocks of it), not through a top
     * opening or a neighbouring tunnel.
     */
    @Test
    void mouthsOpenToTheSides() {
        StringBuilder bad = new StringBuilder();
        for (IslandLayout l : sample()) {
            Terrain t = terrain(l);
            HoneycombIsland.Shape s = t.s;
            List<double[]> openings = new ArrayList<>();
            for (int i = 0; i < s.count; i++) {
                if (!isMouth(s, i)) {
                    continue;
                }
                boolean same = false;
                for (double[] o : openings) {
                    same |= Math.sqrt(Math.pow(o[0] - s.ex[i], 2) + Math.pow(o[1] - s.ey[i], 2) + Math.pow(o[2] - s.ez[i], 2))
                            < SAME_OPENING;
                }
                if (!same) {
                    openings.add(new double[] {s.ex[i], s.ey[i], s.ez[i]});
                }
                double ux = s.bx[i] - s.ax[i];
                double uy = s.by[i] - s.ay[i];
                double uz = s.bz[i] - s.az[i];
                double len = Math.sqrt(ux * ux + uy * uy + uz * uz);
                double d = Math.max(0.0, openingAlong(s, i) - 4.0);
                int sx = (int) Math.round(s.ax[i] + ux / len * d);
                int sy = (int) Math.round(s.ay[i] + uy / len * d);
                int sz = (int) Math.round(s.az[i] + uz / len * d);
                if (!reachesOutside(t, sx, sy, sz, 20, s.ex[i], s.ey[i], s.ez[i])) {
                    bad.append(who(l)).append(": mouth ").append(i).append(" kind ").append(s.kind[i]).append(" from ")
                            .append(sx).append(',').append(sy).append(',').append(sz).append('\n');
                }
            }
            if (openings.size() < 24 || openings.size() > 40) {
                bad.append(who(l)).append(": ").append(openings.size()).append(" distinct mouths\n");
            }
        }
        assertTrue(bad.length() == 0, bad.toString());
    }

    /**
     * True when an air flood from (sx, sy, sz) reaches, within {@code moves} moves, a block outside the island's designed
     * outline within 8 blocks of the opening at (ex, ey, ez).
     */
    private static boolean reachesOutside(Terrain t, int sx, int sy, int sz, int moves, double ex, double ey, double ez) {
        if (t.solid(sx, sy, sz)) {
            return false;
        }
        Map<Long, Integer> seen = new HashMap<>();
        ArrayDeque<int[]> queue = new ArrayDeque<>();
        queue.add(new int[] {sx, sy, sz, 0});
        seen.put(key(sx, sy, sz), 0);
        while (!queue.isEmpty()) {
            int[] p = queue.poll();
            double dx = p[0] - ex;
            double dy = p[1] - ey;
            double dz = p[2] - ez;
            if (!t.inBody(p[0], p[1], p[2]) && dx * dx + dy * dy + dz * dz <= 64.0) {
                return true;
            }
            if (p[3] == moves) {
                continue;
            }
            for (int[] f : FACES) {
                int x = p[0] + f[0];
                int y = p[1] + f[1];
                int z = p[2] + f[2];
                if (!t.inside(x, y, z) || seen.containsKey(key(x, y, z)) || t.solid(x, y, z)) {
                    continue;
                }
                seen.put(key(x, y, z), p[3] + 1);
                queue.add(new int[] {x, y, z, p[3] + 1});
            }
        }
        return false;
    }

    private static long key(int x, int y, int z) {
        return ((long) x & 0x1FFFFF) << 42 | ((long) y & 0x1FFFFF) << 21 | ((long) z & 0x1FFFFF);
    }

    /**
     * Every pocket reaches the chamber through tunnels (10 to 24 of them, the chamber included), and an air flood from
     * the chamber through the island's body reaches at least 90% of the pockets' centres.
     */
    @Test
    void tunnelsConnected() {
        StringBuilder bad = new StringBuilder();
        for (IslandLayout l : honeycombs(Integer.MAX_VALUE)) {
            HoneycombIsland.Shape s = HoneycombIsland.shape(l);
            int n = s.nodeX.length;
            if (n < 10 || n > 24) {
                bad.append(who(l)).append(": ").append(n).append(" pockets\n");
            }
            int[] parent = new int[n];
            for (int i = 0; i < n; i++) {
                parent[i] = i;
            }
            for (int i = 0; i < s.links.length; i += 2) {
                parent[root(parent, s.links[i])] = root(parent, s.links[i + 1]);
            }
            for (int i = 0; i < n; i++) {
                if (root(parent, i) != root(parent, 0)) {
                    bad.append(who(l)).append(": pocket ").append(i).append(" apart from the chamber\n");
                }
            }
            long size = (long) (s.maxX - s.minX + 16) * (s.maxZ - s.minZ + 16) * (s.maxY - s.minY + 9);
            if (size > 32L << 20) {
                bad.append(who(l)).append(": light box ").append(size).append('\n');
            }
        }
        for (IslandLayout l : sample()) {
            Terrain t = terrain(l);
            HoneycombIsland.Shape s = t.s;
            BitSet air = flood(t, new int[] {s.chamberX, s.floorY + 2, s.chamberZ}, false);
            int reached = 0;
            for (int i = 0; i < s.nodeX.length; i++) {
                int y = i == 0 ? s.floorY + 2 : s.nodeY[i];
                if (t.inside(s.nodeX[i], y, s.nodeZ[i]) && air.get(t.index(s.nodeX[i], y, s.nodeZ[i]))) {
                    reached++;
                }
            }
            if (reached < 0.9 * s.nodeX.length) {
                bad.append(who(l)).append(": flood reached ").append(reached).append(" of ").append(s.nodeX.length).append('\n');
            }
        }
        assertTrue(bad.length() == 0, bad.toString());
    }

    private static int root(int[] parent, int i) {
        while (parent[i] != i) {
            i = parent[i];
        }
        return i;
    }

    /**
     * Open blocks this far past a tunnel's or the chamber's designed wall count as the tunnels', a block further than
     * the lights' own flood takes: the interpolated walls stand a block or two either side of the designed ones.
     */
    private static final double TUNNEL_REACH = 5.0;

    /**
     * The open blocks reachable from the starts (x, y, z triples) through the island's designed body; with
     * {@code nearTunnels}, only through those within TUNNEL_REACH of a tunnel's or the chamber's designed wall.
     */
    private static BitSet flood(Terrain t, int[] starts, boolean nearTunnels) {
        BitSet air = new BitSet();
        ArrayDeque<int[]> queue = new ArrayDeque<>();
        for (int k = 0; k < starts.length; k += 3) {
            int x = starts[k];
            int y = starts[k + 1];
            int z = starts[k + 2];
            if (t.inside(x, y, z) && !t.solid(x, y, z) && !air.get(t.index(x, y, z))) {
                air.set(t.index(x, y, z));
                queue.add(new int[] {x, y, z});
            }
        }
        while (!queue.isEmpty()) {
            int[] p = queue.poll();
            for (int[] f : FACES) {
                int x = p[0] + f[0];
                int y = p[1] + f[1];
                int z = p[2] + f[2];
                if (!t.inside(x, y, z) || air.get(t.index(x, y, z)) || t.solid(x, y, z) || !t.inBody(x, y, z)) {
                    continue;
                }
                if (nearTunnels && !t.s.reaches(x, y, z, TUNNEL_REACH)) {
                    continue;
                }
                air.set(t.index(x, y, z));
                queue.add(new int[] {x, y, z});
            }
        }
        return air;
    }

    /** At most 10% of the body's top columns lack rock in their top three blocks, and at least one does (an opening). */
    @Test
    void topKeepsItsGround() {
        StringBuilder bad = new StringBuilder();
        for (IslandLayout l : sample()) {
            Terrain t = terrain(l);
            int columns = 0;
            int open = 0;
            for (int x = t.minX; x < t.minX + t.sizeX; x += 2) {
                for (int z = t.minZ; z < t.minZ + t.sizeZ; z += 2) {
                    double wx = x + com.skylore.islands.worldgen.IslandLayout.warpOffsetX(x, z);
                    double wz = z + com.skylore.islands.worldgen.IslandLayout.warpOffsetZ(x, z);
                    double dx = wx - l.centerX;
                    double dz = wz - l.centerZ;
                    double angle = Math.atan2(dz, dx);
                    double n = Math.hypot(dx, dz) / Volcano.effectiveRadius(l, angle);
                    if (n >= 0.9 || !HoneycombIsland.ownColumn(l, x, z)) {
                        continue;
                    }
                    int top = l.altitude + (int) Math.round(IslandSurface.baseTop(l, x, z, wx, wz, n, angle,
                            Math.cos(n * (Math.PI / 2.0))));
                    columns++;
                    if (!t.solid(x, top, z) && !t.solid(x, top - 1, z) && !t.solid(x, top - 2, z)) {
                        open++;
                    }
                }
            }
            if (columns == 0 || open == 0 || open > columns / 10) {
                bad.append(who(l)).append(": ").append(open).append(" open of ").append(columns).append('\n');
            }
        }
        assertTrue(bad.length() == 0, bad.toString());
    }

    // ---- paint ---------------------------------------------------------------------------------------------------

    /** The paint's block at (x, y, z) for ground there, as IslandTypeSurface walks a column: null leaves it. */
    private static BlockState paint(IslandLayout l, int x, int y, int z) {
        HoneycombIsland.Column c = HoneycombIsland.tubeColumn(l, x, z);
        return c == null || y < c.bottomY() || y > c.topY() ? null : c.blockAt(x, y, z);
    }

    private static boolean amber(BlockState s) {
        return s != null && (s.is(Blocks.HONEYCOMB_BLOCK) || s.is(Blocks.HONEY_BLOCK) || s.is(Blocks.YELLOW_TERRACOTTA)
                || s.is(Blocks.ORANGE_TERRACOTTA));
    }

    /**
     * Of the rock showing into the tunnels, 30 to 60% is honeycomb block and 2 to 8% honey block, the rest left; round
     * the mouths, at least 40% of the outer rock showing within 6 blocks of where a mouth opens is honeycomb-coloured.
     */
    @Test
    void liningPartlyHoneycomb() {
        int walls = 0;
        int honeycomb = 0;
        int honey = 0;
        int sides = 0;
        int coloured = 0;
        for (IslandLayout l : sample()) {
            Terrain t = terrain(l);
            HoneycombIsland.Shape s = t.s;
            BitSet tunnel = flood(t, starts(s), true);
            Set<Long> seen = new HashSet<>();
            for (int idx = tunnel.nextSetBit(0); idx >= 0; idx = tunnel.nextSetBit(idx + 1)) {
                int y = idx % t.sizeY + t.minY;
                int col = idx / t.sizeY;
                int x = col / t.sizeZ + t.minX;
                int z = col % t.sizeZ + t.minZ;
                if (!t.roofed(x, y, z)) {
                    continue;
                }
                for (int[] f : FACES) {
                    int bx = x + f[0];
                    int by = y + f[1];
                    int bz = z + f[2];
                    if (!t.inside(bx, by, bz) || !t.solid(bx, by, bz) || !seen.add(key(bx, by, bz))) {
                        continue;
                    }
                    BlockState p = paint(l, bx, by, bz);
                    walls++;
                    honeycomb += p != null && p.is(Blocks.HONEYCOMB_BLOCK) ? 1 : 0;
                    honey += p != null && p.is(Blocks.HONEY_BLOCK) ? 1 : 0;
                }
            }
            // The outer rock round each mouth: solid blocks beside open air outside the island, within 6 of the opening.
            Set<Long> outer = new HashSet<>();
            for (int i = 0; i < s.count; i++) {
                if (!isMouth(s, i)) {
                    continue;
                }
                for (int x = (int) s.ex[i] - 7; x <= s.ex[i] + 7; x++) {
                    for (int y = (int) s.ey[i] - 7; y <= s.ey[i] + 7; y++) {
                        for (int z = (int) s.ez[i] - 7; z <= s.ez[i] + 7; z++) {
                            double dx = x - s.ex[i];
                            double dy = y - s.ey[i];
                            double dz = z - s.ez[i];
                            if (dx * dx + dy * dy + dz * dz > 36.0 || !t.inside(x, y, z) || !t.solid(x, y, z)
                                    || !HoneycombIsland.ownColumn(l, x, z) || !outer.add(key(x, y, z))) {
                                continue;
                            }
                            boolean showing = false;
                            for (int[] f : FACES) {
                                int ax = x + f[0];
                                int ay = y + f[1];
                                int az = z + f[2];
                                showing |= t.inside(ax, ay, az) && !t.solid(ax, ay, az)
                                        && (!t.roofed(ax, ay, az) || !t.floored(ax, ay, az));
                            }
                            if (showing) {
                                sides++;
                                coloured += amber(paint(l, x, y, z)) ? 1 : 0;
                            }
                        }
                    }
                }
            }
        }
        String counts = "walls " + walls + " honeycomb " + honeycomb + " honey " + honey + "; sides " + sides + " coloured "
                + coloured;
        assertTrue(walls > 5000 && sides > 1000, counts);
        assertTrue(honeycomb >= 0.30 * walls && honeycomb <= 0.60 * walls, counts);
        assertTrue(honey >= 0.02 * walls && honey <= 0.08 * walls, counts);
        assertTrue(coloured >= 0.40 * sides, counts);
    }

    /** The pockets' centres, the chamber's a couple of blocks over its floor, as (x, y, z) triples. */
    private static int[] starts(HoneycombIsland.Shape s) {
        int[] out = new int[s.nodeX.length * 3];
        for (int i = 0; i < s.nodeX.length; i++) {
            out[i * 3] = s.nodeX[i];
            out[i * 3 + 1] = i == 0 ? s.floorY + 2 : s.nodeY[i];
            out[i * 3 + 2] = s.nodeZ[i];
        }
        return out;
    }

    /** The paint is a pure function of the block: the same whatever order the columns are asked in. */
    @Test
    void paintIsPerBlock() {
        IslandLayout l = sample().get(0);
        HoneycombIsland.Shape s = HoneycombIsland.shape(l);
        List<int[]> blocks = new ArrayList<>();
        long h = 12345L;
        for (int k = 0; k < 4000; k++) {
            h = h * 6364136223846793005L + 1442695040888963407L;
            blocks.add(new int[] {s.minX + (int) Math.floorMod(h >>> 8, (long) (s.maxX - s.minX + 1)),
                    s.minY + (int) Math.floorMod(h >>> 24, (long) (s.maxY - s.minY + 1)),
                    s.minZ + (int) Math.floorMod(h >>> 40, (long) (s.maxZ - s.minZ + 1))});
        }
        List<BlockState> forward = new ArrayList<>();
        for (int[] b : blocks) {
            forward.add(paint(l, b[0], b[1], b[2]));
        }
        int painted = 0;
        for (int k = blocks.size() - 1; k >= 0; k--) {
            int[] b = blocks.get(k);
            assertEquals(forward.get(k), paint(l, b[0], b[1], b[2]), "at " + b[0] + "," + b[1] + "," + b[2]);
            painted += forward.get(k) != null ? 1 : 0;
        }
        assertTrue(painted > 20, "painted " + painted);
        // Another layout object for the same island paints the same.
        IslandLayout copy = TerrainProbe.layoutOfCell(l.cellX, l.cellZ);
        for (int k = 0; k < blocks.size(); k += 7) {
            int[] b = blocks.get(k);
            assertEquals(forward.get(k), paint(copy, b[0], b[1], b[2]));
        }
    }

    // ---- decor ---------------------------------------------------------------------------------------------------

    /**
     * 3 to 6 nests per island, each a rock block of a side mouth's wall (none on an underside mouth) within 4 blocks in
     * from where it opens, facing an open block, on the island's own columns.
     */
    @Test
    void nestsInSideMouths() {
        StringBuilder bad = new StringBuilder();
        for (IslandLayout l : sample()) {
            Terrain t = terrain(l);
            HoneycombIsland.Shape s = t.s;
            int[] nests = HoneycombIsland.nestSites(l);
            int count = nests.length / 4;
            if (count < 3 || count > 6) {
                bad.append(who(l)).append(": ").append(count).append(" nests\n");
            }
            for (int k = 0; k < nests.length; k += 4) {
                int x = nests[k];
                int y = nests[k + 1];
                int z = nests[k + 2];
                net.minecraft.core.Direction f = net.minecraft.core.Direction.from2DDataValue(nests[k + 3]);
                int fx = x + f.getStepX();
                int fz = z + f.getStepZ();
                String at = who(l) + " nest at " + x + "," + y + "," + z;
                if (!t.solid(x, y, z) || t.solid(fx, y, fz)) {
                    bad.append(at).append(": not rock facing open air\n");
                }
                if (!HoneycombIsland.ownColumn(l, x, z) || !HoneycombIsland.ownColumn(l, fx, fz)) {
                    bad.append(at).append(": off the island's columns\n");
                }
                int mouth = -1;
                for (int i = 0; i < s.count && mouth < 0; i++) {
                    if (!isMouth(s, i) || s.axisDistance(i, x, y, z) > s.radius[i] + 2.5) {
                        continue;
                    }
                    double ux = s.bx[i] - s.ax[i];
                    double uy = s.by[i] - s.ay[i];
                    double uz = s.bz[i] - s.az[i];
                    double len = Math.sqrt(ux * ux + uy * uy + uz * uz);
                    double along = ((x - s.ax[i]) * ux + (y - s.ay[i]) * uy + (z - s.az[i]) * uz) / len;
                    double in = openingAlong(s, i) - along;
                    if (in >= -1.0 && in <= HoneycombIsland.NEST_FROM_OPENING + 1.0) {
                        mouth = i;
                    }
                }
                if (mouth < 0) {
                    StringBuilder near = new StringBuilder();
                    for (int i = 0; i < s.count; i++) {
                        double e = Math.sqrt(Math.pow(x - s.ex[i], 2) + Math.pow(y - s.ey[i], 2) + Math.pow(z - s.ez[i], 2));
                        if (isMouth(s, i) && e < 12) {
                            near.append(" mouth ").append(i).append(" r ").append(s.radius[i]).append(" axis ")
                                    .append(String.format("%.2f", s.axisDistance(i, x, y, z))).append(" exit ").append(String.format("%.2f", e));
                        }
                    }
                    bad.append(at).append(": not within 4 of a mouth's opening;").append(near).append("\n");
                } else if (s.kind[mouth] != HoneycombIsland.SIDE_MOUTH) {
                    bad.append(at).append(": on an underside mouth\n");
                }
            }
        }
        assertTrue(bad.length() == 0, bad.toString());
    }

    /** One cache per island, in the chamber: its floor block rock at block level, open over it. */
    /**
     * The nests, the cache and the lights are worked out once for every thread: another thread, with its own copy of the
     * layout, gets the same ones without working them out again, and working them out again gives the same.
     */
    @Test
    void decorSharedAcrossThreads() throws Exception {
        IslandLayout l = sample().get(0);
        HoneycombIsland.forgetShared();
        l.typeShape = null;
        int builds = HoneycombIsland.DECOR_BUILDS.get();
        int[] lights = HoneycombIsland.lightSites(l).clone();
        int[] nests = HoneycombIsland.nestSites(l).clone();
        int[] cache = HoneycombIsland.chamberFloor(l).clone();
        assertEquals(builds + 1, HoneycombIsland.DECOR_BUILDS.get());
        int[][] theirs = new int[3][];
        IslandLayout[] copy = new IslandLayout[1];
        Thread other = new Thread(() -> {
            TerrainProbe.useSeed(TerrainProbe.SEED);
            copy[0] = TerrainProbe.layoutOfCell(l.cellX, l.cellZ);
            theirs[0] = HoneycombIsland.lightSites(copy[0]);
            theirs[1] = HoneycombIsland.nestSites(copy[0]);
            theirs[2] = HoneycombIsland.chamberFloor(copy[0]);
        });
        other.start();
        other.join();
        assertTrue(copy[0] != l, "the other thread had the same layout object");
        org.junit.jupiter.api.Assertions.assertArrayEquals(lights, theirs[0]);
        org.junit.jupiter.api.Assertions.assertArrayEquals(nests, theirs[1]);
        org.junit.jupiter.api.Assertions.assertArrayEquals(cache, theirs[2]);
        assertEquals(builds + 1, HoneycombIsland.DECOR_BUILDS.get());
        HoneycombIsland.forgetShared();
        l.typeShape = null;
        org.junit.jupiter.api.Assertions.assertArrayEquals(lights, HoneycombIsland.lightSites(l));
        assertTrue(lights.length > 0 && nests.length > 0 && cache.length == 3);
    }

    @Test
    void oneCacheInTheChamber() {
        assertEquals("skylore_islands:chests/honeycomb_cache", SkyCaches.HONEYCOMB_CACHE_LOOT.location().toString());
        assertNotNull(HoneycombIslandTest.class.getResource("/data/skylore_islands/loot_table/chests/honeycomb_cache.json"));
        for (IslandLayout l : sample()) {
            Terrain t = terrain(l);
            HoneycombIsland.Shape s = t.s;
            int[] c = HoneycombIsland.chamberFloor(l);
            assertEquals(3, c.length, "no cache on " + who(l));
            String at = who(l) + " cache floor " + c[0] + "," + c[1] + "," + c[2];
            assertTrue(t.solid(c[0], c[1], c[2]) && !t.solid(c[0], c[1] + 1, c[2]), at);
            assertTrue(Math.hypot(c[0] - s.chamberX, c[2] - s.chamberZ) < s.chamberR, at);
        }
    }

    /**
     * Block light (as the geode test works it out: each light giving what vanilla's block gives, one less per move
     * through open blocks) is at least 1 on every open block over rock that the tunnels reach inside the island's
     * outline, the mouths and top openings included, sky light left out. A snow layer lies on every such floor under
     * open sky, as a snowy biome lays it before the decoration: each light there still goes in and the floor is still
     * lit. A lichen whose face is a honey block isn't counted (it can't hold on there in the game). No light shares a
     * block with a nest or the cache.
     */
    /**
     * No carver opens the tunnels or the chamber: every open block of the space the lights cover, and every block
     * beside one (its floor, walls and roof), is carver-proof, so the terrain there is the terrain the lights were
     * worked out from.
     */
    @Test
    void carversKeepOutOfTheTunnels() {
        StringBuilder bad = new StringBuilder();
        int checked = 0;
        for (IslandLayout l : sample()) {
            Terrain t = terrain(l);
            BitSet tunnel = flood(t, starts(t.s), true);
            int misses = 0;
            String first = null;
            for (int idx = tunnel.nextSetBit(0); idx >= 0; idx = tunnel.nextSetBit(idx + 1)) {
                int y = idx % t.sizeY + t.minY;
                int col = idx / t.sizeY;
                int x = col / t.sizeZ + t.minX;
                int z = col % t.sizeZ + t.minZ;
                for (int[] f : FACES) {
                    int bx = x + f[0];
                    int by = y + f[1];
                    int bz = z + f[2];
                    if (!HoneycombIsland.ownColumn(l, bx, bz)) {
                        continue;
                    }
                    checked++;
                    if (!IslandWater.shouldSkipCarver(bx, by, bz)) {
                        misses++;
                        if (first == null) {
                            first = bx + "," + by + "," + bz;
                        }
                    }
                }
            }
            if (misses > 0) {
                bad.append(who(l)).append(": carver may cut ").append(misses).append(" blocks, first ").append(first)
                        .append('\n');
            }
        }
        assertTrue(checked > 10_000, "blocks checked " + checked);
        assertTrue(bad.length() == 0, bad.toString());
    }

    /**
     * The dark floors the in-game check (seed 20261124) found hostiles on, on honeycombs 2777,1236 and -3753,4454: each
     * is solid rock in the terrain noise fill makes, so a carver opened it; the carver guard now covers every one.
     */
    @Test
    void carverGuardCoversTheDarkSpotsTheGameFound() {
        TerrainProbe.useSeed(20261124L);
        int[][] spots = {{2816, 140, 1264}, {2878, 151, 1216}, {2806, 136, 1206}, {2852, 109, 1158}, {2849, 109, 1157},
                {2848, 110, 1157}, {2786, 101, 1294}, {2778, 93, 1305}, {-3736, 101, 4402}, {-3792, 109, 4480},
                {-3747, 88, 4384}, {-3780, 82, 4396}};
        StringBuilder bad = new StringBuilder();
        for (int[] p : spots) {
            IslandLayout l = com.skylore.islands.worldgen.IslandLayout.layoutContaining(p[0], p[2]);
            assertNotNull(l);
            assertTrue(IslandType.isHoneycomb(l), "type at " + p[0] + "," + p[2] + ": " + IslandType.of(l));
            if (!TerrainProbe.solid(p[0], p[1], p[2])) {
                bad.append(p[0]).append(',').append(p[1]).append(',').append(p[2]).append(" is open in the terrain\n");
            }
            if (!IslandWater.shouldSkipCarver(p[0], p[1], p[2])) {
                bad.append(p[0]).append(',').append(p[1]).append(',').append(p[2]).append(" carver may cut\n");
            }
        }
        assertTrue(bad.length() == 0, bad.toString());
    }

    @Test
    void tunnelsLit() {
        StringBuilder bad = new StringBuilder();
        StringBuilder counts = new StringBuilder();
        int allSnowed = 0;
        for (IslandLayout l : sample()) {
            Terrain t = terrain(l);
            HoneycombIsland.Shape s = t.s;
            BitSet tunnel = flood(t, starts(s), true);
            // The floors the tunnels reach, and those under open sky, which carry a snow layer.
            BitSet floors = new BitSet();
            BitSet snow = new BitSet();
            for (int idx = tunnel.nextSetBit(0); idx >= 0; idx = tunnel.nextSetBit(idx + 1)) {
                int y = idx % t.sizeY + t.minY;
                int col = idx / t.sizeY;
                int x = col / t.sizeZ + t.minX;
                int z = col % t.sizeZ + t.minZ;
                if (t.solid(x, y - 1, z)) {
                    floors.set(idx);
                    if (!t.roofed(x, y, z)) {
                        snow.set(idx);
                    }
                }
            }
            int[] sites = HoneycombIsland.lightSites(l);
            Set<Long> blocked = new HashSet<>();
            int[] nests = HoneycombIsland.nestSites(l);
            for (int k = 0; k < nests.length; k += 4) {
                net.minecraft.core.Direction f = net.minecraft.core.Direction.from2DDataValue(nests[k + 3]);
                blocked.add(key(nests[k], nests[k + 1], nests[k + 2]));
                blocked.add(key(nests[k] + f.getStepX(), nests[k + 1], nests[k + 2] + f.getStepZ()));
            }
            int[] c = HoneycombIsland.chamberFloor(l);
            if (c.length > 0) {
                blocked.add(key(c[0], c[1] + 1, c[2]));
            }
            byte[] light = new byte[t.sizeX * t.sizeZ * t.sizeY];
            ArrayDeque<int[]> queue = new ArrayDeque<>();
            int placed = 0;
            int onSnow = 0;
            for (int k = 0; k < sites.length; k += DarkSpaceLights.LIGHT_STRIDE) {
                int x = sites[k];
                int y = sites[k + 1];
                int z = sites[k + 2];
                if (blocked.contains(key(x, y, z))) {
                    bad.append(who(l)).append(": light on a nest or the cache at ").append(x).append(',').append(y)
                            .append(',').append(z).append('\n');
                }
                BlockState state = DarkSpaceLights.lightBlock(sites[k + 3]);
                boolean snowed = t.inside(x, y, z) && snow.get(t.index(x, y, z));
                BlockState there = snowed ? Blocks.SNOW.defaultBlockState() : Blocks.AIR.defaultBlockState();
                if (t.solid(x, y, z) || !DarkSpaceLights.lightFits(there) || !holds(l, t, state, x, y, z)) {
                    continue;
                }
                placed++;
                onSnow += snowed ? 1 : 0;
                int e = state.getLightEmission();
                if (e > light[t.index(x, y, z)]) {
                    light[t.index(x, y, z)] = (byte) e;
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
                    // A snow layer lets light through as air does.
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
            int dark = 0;
            int darkSnow = 0;
            String first = null;
            for (int idx = floors.nextSetBit(0); idx >= 0; idx = floors.nextSetBit(idx + 1)) {
                if (light[idx] >= 1) {
                    continue;
                }
                dark++;
                darkSnow += snow.get(idx) ? 1 : 0;
                if (first == null) {
                    int y = idx % t.sizeY + t.minY;
                    int col = idx / t.sizeY;
                    int x = col / t.sizeZ + t.minX;
                    int z = col % t.sizeZ + t.minZ;
                    int[] near = s.near(x, z);
                    first = x + "," + y + "," + z + " wall "
                            + String.format("%.2f", s.wallDistance(near, near.length, true, x, y, z)) + " snow " + snow.get(idx);
                }
            }
            int floor = floors.cardinality();
            allSnowed += snow.cardinality();
            counts.append(who(l)).append(": floor ").append(floor).append(" (").append(snow.cardinality())
                    .append(" under open sky) lights ").append(placed).append(" of ").append(sites.length / 4)
                    .append(" (").append(onSnow).append(" on snow)\n");
            if (floor < 500 || dark > 0) {
                bad.append(who(l)).append(": ").append(dark).append(" dark of ").append(floor).append(" (").append(darkSnow)
                        .append(" under snow), first ").append(first).append('\n');
            }
        }
        assertTrue(allSnowed > 200, "floors under open sky " + allSnowed);
        assertTrue(bad.length() == 0, bad + "counts:\n" + counts);
    }

    /** True when the light {@code state} at (x, y, z) has every face it claims on rock that holds lichen. */
    private static boolean holds(IslandLayout l, Terrain t, BlockState state, int x, int y, int z) {
        if (!state.is(Blocks.GLOW_LICHEN)) {
            return t.solid(x, y - 1, z);
        }
        for (net.minecraft.core.Direction d : net.minecraft.core.Direction.values()) {
            if (state.getValue(net.minecraft.world.level.block.MultifaceBlock.getFaceProperty(d))) {
                int bx = x + d.getStepX();
                int by = y + d.getStepY();
                int bz = z + d.getStepZ();
                BlockState under = paint(l, bx, by, bz);
                if (!t.solid(bx, by, bz) || under != null && under.is(Blocks.HONEY_BLOCK)) {
                    return false;
                }
            }
        }
        return true;
    }

    // ---- crumbs and the light box ---------------------------------------------------------------------------------

    /** Loose pieces the honeycomb islands may show whatever the ordinary ones do. */
    private static final int LOOSE_ALLOWANCE = 3;

    /**
     * Every solid block within 6 blocks of the outline, and round every mouth's opening, is joined through solid blocks
     * to the island's core: tunnels and mouths cut nothing loose to float. The warp's wavering outline leaves the odd
     * loose block on any island, so the honeycomb islands may show as many loose pieces as the same islands do with
     * every type's chance at 0 (counted over the same places, mouth openings included), or a small allowance.
     */
    @Test
    void noLooseBlocksOffRimsOrMouths() {
        List<String> honeycombLoose = new ArrayList<>();
        for (IslandLayout l : sample()) {
            honeycombLoose.addAll(loosePieces(terrain(l), true));
        }
        for (int type = IslandType.SHATTERED; type <= IslandType.LAST; type++) {
            SkyloreConfig.setIslandTypeChanceOverride(type, 0);
        }
        List<String> ordinaryLoose = new ArrayList<>();
        for (IslandLayout h : sample()) {
            IslandLayout l = TerrainProbe.layoutOfCell(h.cellX, h.cellZ);
            assertEquals(IslandType.NONE, IslandType.of(l), who(l));
            ordinaryLoose.addAll(loosePieces(new Terrain(l), true));
        }
        assertTrue(honeycombLoose.size() <= Math.max(ordinaryLoose.size(), LOOSE_ALLOWANCE), "loose pieces over "
                + SAMPLE + " islands: honeycomb " + honeycombLoose + ", the same islands ordinary " + ordinaryLoose);
    }

    /**
     * The loose pieces of the island in {@code t}: groups of solid blocks not joined through solid blocks to its core
     * (the columns round its centre and round each satellite's and islet's centre), each touching a block of its own
     * columns within 6 blocks of its outline or, with {@code mouths}, within a mouth's patch of where it opens.
     */
    private static List<String> loosePieces(Terrain t, boolean mouths) {
        IslandLayout l = t.l;
        HoneycombIsland.Shape s = t.s;
        BitSet joined = new BitSet();
        int[] stack = new int[1 << 16];
        int top = 0;
        // Each core as {x, z, reach}: the body's middle, and each satellite's and islet's half way out.
        List<long[]> cores = new ArrayList<>();
        long[] middle = com.skylore.islands.worldgen.IslandLayout.unwarp(l.centerX, l.centerZ);
        cores.add(new long[] {middle[0], middle[1], 2});
        for (int o = 0; o < l.satellites.length; o += com.skylore.islands.worldgen.IslandLayout.SATELLITE_STRIDE) {
            long[] c = com.skylore.islands.worldgen.IslandLayout.unwarp(l.satellites[o], l.satellites[o + 1]);
            cores.add(new long[] {c[0], c[1], Math.max(2, (long) (l.satellites[o + 2] / 2))});
        }
        for (int o = 0; o < l.islets.length; o += com.skylore.islands.worldgen.IslandLayout.ISLET_STRIDE) {
            long[] c = com.skylore.islands.worldgen.IslandLayout.unwarp(l.islets[o], l.islets[o + 1]);
            cores.add(new long[] {c[0], c[1], Math.max(2, (long) (l.islets[o + 2] / 2))});
        }
        for (long[] c : cores) {
            for (int x = (int) (c[0] - c[2]); x <= c[0] + c[2]; x++) {
                for (int z = (int) (c[1] - c[2]); z <= c[1] + c[2]; z++) {
                    for (int y = t.minY; y < t.minY + t.sizeY; y++) {
                        if (t.inside(x, y, z) && t.solid(x, y, z) && !joined.get(t.index(x, y, z))) {
                            joined.set(t.index(x, y, z));
                            if (top == stack.length) {
                                stack = java.util.Arrays.copyOf(stack, top * 2);
                            }
                            stack[top++] = t.index(x, y, z);
                        }
                    }
                }
            }
        }
        top = spread(t, joined, stack, top);
        List<String> out = new ArrayList<>();
        BitSet counted = new BitSet();
        for (int x = t.minX; x < t.minX + t.sizeX; x++) {
            for (int z = t.minZ; z < t.minZ + t.sizeZ; z++) {
                boolean rim = Math.abs(rimDistance(l, x, z)) <= 6.0;
                if (!rim && !mouths || !HoneycombIsland.ownColumn(l, x, z)) {
                    continue;
                }
                for (int y = t.minY; y < t.minY + t.sizeY; y++) {
                    if (!t.solid(x, y, z)) {
                        continue;
                    }
                    int idx = t.index(x, y, z);
                    if (joined.get(idx) || counted.get(idx) || !rim && !nearOpening(s, x, y, z)) {
                        continue;
                    }
                    // A piece of its own: mark it all, count it once.
                    int before = counted.cardinality();
                    counted.set(idx);
                    stack[0] = idx;
                    spread(t, counted, stack, 1);
                    out.add(x + "," + y + "," + z + " on " + who(l) + (rim ? " rim" : " mouth") + " size " + (counted.cardinality() - before) + " dy " + (y - l.altitude) + " rimd "
                            + String.format("%.1f", rimDistance(l, x, z)) + nearest(s, x, y, z));
                }
            }
        }
        return out;
    }

    /** Marks in {@code seen} every solid block joined to the {@code top} blocks on {@code stack}. */
    private static int spread(Terrain t, BitSet seen, int[] stack, int top) {
        int[] work = stack;
        while (top > 0) {
            int idx = work[--top];
            int y = idx % t.sizeY + t.minY;
            int col = idx / t.sizeY;
            int x = col / t.sizeZ + t.minX;
            int z = col % t.sizeZ + t.minZ;
            for (int[] f : FACES) {
                int nx = x + f[0];
                int ny = y + f[1];
                int nz = z + f[2];
                if (!t.inside(nx, ny, nz)) {
                    continue;
                }
                int j = t.index(nx, ny, nz);
                if (seen.get(j) || !t.solid(nx, ny, nz)) {
                    continue;
                }
                seen.set(j);
                if (top == work.length) {
                    work = java.util.Arrays.copyOf(work, top * 2);
                }
                work[top++] = j;
            }
        }
        return 0;
    }

    /** Warped blocks in from the outline to block column (x, z) (negative out past it). */
    private static double rimDistance(IslandLayout l, int x, int z) {
        double dx = x + com.skylore.islands.worldgen.IslandLayout.warpOffsetX(x, z) - l.centerX;
        double dz = z + com.skylore.islands.worldgen.IslandLayout.warpOffsetZ(x, z) - l.centerZ;
        double eff = Volcano.effectiveRadius(l, Math.atan2(dz, dx));
        return eff - Math.hypot(dx, dz);
    }

    private static String nearest(HoneycombIsland.Shape s, int x, int y, int z) {
        int best = -1;
        double bd = 1e9;
        for (int i = 0; i < s.count; i++) {
            double d = s.axisDistance(i, x, y, z) - s.radius[i];
            if (d < bd) {
                bd = d;
                best = i;
            }
        }
        return " nearest seg " + best + " kind " + (best < 0 ? -1 : s.kind[best]) + " wall " + String.format("%.1f", bd);
    }

    /** True within a mouth's patch (plus 2) of where it opens. */
    private static boolean nearOpening(HoneycombIsland.Shape s, int x, int y, int z) {
        for (int i : s.near(x, z)) {
            if (isMouth(s, i)) {
                double reach = s.patch[i] + 2.0;
                double dx = x - s.ex[i];
                double dy = y - s.ey[i];
                double dz = z - s.ez[i];
                if (dx * dx + dy * dy + dz * dz <= reach * reach) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * An island whose light box would pass the most blocks a build may hold gets no lights, nests or cache: never a
     * thrown exception in the middle of worldgen.
     */
    @Test
    void oversizedLightBoxGivesNoLightsRatherThanFailing() {
        IslandLayout l = sample().get(0);
        HoneycombIsland.Decor d = HoneycombIsland.decorWithin(l, 100_000L);
        assertEquals(0, d.lights.length);
        assertEquals(0, d.nests.length);
        assertEquals(0, d.cache.length);
        assertTrue(HoneycombIsland.lightSites(l).length > 0, "the island's own box fits");
    }
}
