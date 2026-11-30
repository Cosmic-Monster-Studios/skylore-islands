package com.skylore.islands.worldgen;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.skylore.islands.config.SkyloreConfig;
import com.skylore.islands.worldgen.density.CellularIslandDensityFunction.IslandLayout;
import net.minecraft.SharedConstants;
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
import java.util.BitSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FossilIslandTest {
    private static final int HALF = 100;
    /** Fossil islands the block-level tests walk. */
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

    private static List<IslandLayout> fossilCache;

    /** Every fossil island in the test area, found once for the class: their shapes stay built on these layouts. */
    private static List<IslandLayout> fossils() {
        if (fossilCache != null) {
            return fossilCache;
        }
        List<IslandLayout> out = new ArrayList<>();
        for (int cx = -HALF; cx < HALF; cx++) {
            for (int cz = -HALF; cz < HALF; cz++) {
                IslandLayout l = TerrainProbe.layoutOfCell(cx, cz);
                if (l != null && l.archetype >= 0 && IslandType.isFossil(l)) {
                    out.add(l);
                }
            }
        }
        fossilCache = out;
        return out;
    }

    private static List<IslandLayout> sampleCache;

    /** The fossil islands the block-level tests walk: spread over the radius range, smallest and largest included. */
    private static List<IslandLayout> sample() {
        if (sampleCache == null) {
            List<IslandLayout> all = new ArrayList<>(fossils());
            all.sort((a, b) -> Integer.compare(a.baseRadius, b.baseRadius));
            List<IslandLayout> out = new ArrayList<>();
            for (int i = 0; i < SAMPLE && i < all.size(); i++) {
                out.add(all.get(i * (all.size() - 1) / Math.max(1, SAMPLE - 1)));
            }
            assertTrue(out.size() >= 10, "fossil islands in the test area: " + all.size());
            sampleCache = out;
        }
        return sampleCache;
    }

    private static String who(IslandLayout l) {
        return "cell " + l.cellX + "," + l.cellZ + " radius " + l.baseRadius;
    }

    // ---- block-level terrain of one island, with corner densities computed once --------------------------------

    /** The interpolated terrain over a box round one island, as TerrainProbe reads it, and the bones placed in it. */
    static final class Terrain {
        /** The box reaches this far under the altitude: past every belly. */
        private static final int BELOW = 190;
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
        private final int ncz;
        private final int ncy;
        private final double[] corners;
        /** Bone blocks of the island (none for an ordinary one), by box index. */
        final BitSet bone = new BitSet();
        private final Map<Long, double[]> bodies = new HashMap<>();

        /** The box round fossil {@code l}'s body and bones. */
        Terrain(IslandLayout l) {
            this(l, box(l), true);
        }

        /** The box {min x, min z, min y, max x, max z, max y} round {@code l}, with its bones when {@code bones}. */
        Terrain(IslandLayout l, int[] box, boolean bones) {
            this.l = l;
            minX = box[0];
            minZ = box[1];
            minY = box[2];
            sizeX = box[3] - minX + 1;
            sizeZ = box[4] - minZ + 1;
            sizeY = box[5] - minY + 1;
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
            if (bones) {
                int[] b = FossilIsland.boneBox(l);
                for (int cx = b[0] >> 4; cx <= b[3] >> 4; cx++) {
                    for (int cz = b[2] >> 4; cz <= b[5] >> 4; cz++) {
                        int[] in = FossilIsland.bonesInChunk(l, cx, cz);
                        for (int o = 0; o < in.length; o += 4) {
                            assertTrue(inside(in[o], in[o + 1], in[o + 2]), "bone outside the box on " + who(l));
                            bone.set(index(in[o], in[o + 1], in[o + 2]));
                        }
                    }
                }
            }
        }

        static int[] box(IslandLayout l) {
            long[] c = com.skylore.islands.worldgen.IslandLayout.unwarp(l.centerX, l.centerZ);
            int half = (int) (l.baseRadius * com.skylore.islands.worldgen.IslandLayout.MAX_SHAPE_SCALE) + 8;
            int[] b = FossilIsland.boneBox(l);
            FossilIsland.Shape s = FossilIsland.shape(l);
            int minY = Math.max(TerrainProbe.MIN_Y, Math.min(Math.min(b[1], s.carveMinY), l.altitude - BELOW) - 8);
            int maxY = Math.min(TerrainProbe.MAX_Y - 1, Math.max(Math.max(b[4], s.carveMaxY), l.altitude + 64) + 8);
            return new int[] {Math.min(b[0], (int) c[0] - half) - 4, Math.min(b[2], (int) c[1] - half) - 4, minY,
                    Math.max(b[3], (int) c[0] + half) + 4, Math.max(b[5], (int) c[1] + half) + 4, maxY};
        }

        int[] box() {
            return new int[] {minX, minZ, minY, minX + sizeX - 1, minZ + sizeZ - 1, minY + sizeY - 1};
        }

        boolean inside(int x, int y, int z) {
            return x >= minX && x < minX + sizeX && z >= minZ && z < minZ + sizeZ && y >= minY && y < minY + sizeY;
        }

        int index(int x, int y, int z) {
            return ((x - minX) * sizeZ + (z - minZ)) * sizeY + (y - minY);
        }

        int[] at(int idx) {
            int y = idx % sizeY + minY;
            int col = idx / sizeY;
            return new int[] {col / sizeZ + minX, y, col % sizeZ + minZ};
        }

        private double corner(int i, int j, int k) {
            return corners[(i * ncz + k) * ncy + j];
        }

        private static double lerp(double t, double a, double b) {
            return a + t * (b - a);
        }

        /** True for terrain rock at (x, y, z), bones left out. */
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

        boolean isBone(int x, int y, int z) {
            return inside(x, y, z) && bone.get(index(x, y, z));
        }

        /** True for rock or bone at (x, y, z): what the generated world holds there. */
        boolean filled(int x, int y, int z) {
            return isBone(x, y, z) || solid(x, y, z);
        }

        private int[] tops;
        private int[] bottoms;

        /** Highest rock y of the column inside the box, Integer.MIN_VALUE if none. */
        int top(int x, int z) {
            column(x, z);
            return tops[(x - minX) * sizeZ + (z - minZ)];
        }

        /** Lowest rock y of the column inside the box, Integer.MAX_VALUE if none. */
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

        /** True for rock somewhere over (x, y, z) in the box. */
        boolean roofed(int x, int y, int z) {
            return y < top(x, z);
        }

        /** True inside the island's designed body: on its outline and own columns, under its designed top, over its belly. */
        boolean inBody(int x, int y, int z) {
            double[] b = bodies.computeIfAbsent(((long) x << 32) ^ (z & 0xFFFFFFFFL), key -> body(x, z));
            double dy = y - l.altitude;
            return b != null && dy <= b[0] && dy >= -b[1];
        }

        private double[] body(int x, int z) {
            double[] b = HoneycombIsland.designedBody(l, x, z);
            return b == null || !HoneycombIsland.ownColumn(l, x, z) ? null : new double[] {b[1], b[2]};
        }
    }

    private static final Map<Long, Terrain> TERRAINS = new HashMap<>();

    private static Terrain terrain(IslandLayout l) {
        return TERRAINS.computeIfAbsent(((long) l.cellX << 32) ^ (l.cellZ & 0xFFFFFFFFL), k -> new Terrain(l));
    }

    private static long key(int x, int y, int z) {
        return ((long) x & 0x1FFFFF) << 42 | ((long) y & 0x1FFFFF) << 21 | ((long) z & 0x1FFFFF);
    }

    // ---- the spine and the ribs ----------------------------------------------------------------------------------

    /**
     * The spine's axis runs 4 to 10 blocks under the designed top along at least 60% of its length, and near its tail
     * end at least 10 of its bone blocks stand in the open over the terrain's top.
     */
    @Test
    void spineRunsUnderTheTopAndSurfaces() {
        StringBuilder bad = new StringBuilder();
        for (IslandLayout l : sample()) {
            Terrain t = terrain(l);
            FossilIsland.Shape s = FossilIsland.shape(l);
            int stations = 0;
            int under = 0;
            for (int k = 0; k + 1 < s.spineX.length; k++) {
                for (double f = 0.0; f < 1.0; f += 0.5) {
                    double x = s.spineX[k] + (s.spineX[k + 1] - s.spineX[k]) * f;
                    double y = s.spineY[k] + (s.spineY[k + 1] - s.spineY[k]) * f;
                    double z = s.spineZ[k] + (s.spineZ[k + 1] - s.spineZ[k]) * f;
                    double depth = l.altitude + FossilIsland.topAt(l, x, z) - y;
                    stations++;
                    under += depth >= 4.0 && depth <= 10.0 ? 1 : 0;
                }
            }
            double tx = s.spineX[s.spineX.length - 1];
            double tz = s.spineZ[s.spineZ.length - 1];
            int shown = 0;
            for (int idx = t.bone.nextSetBit(0); idx >= 0; idx = t.bone.nextSetBit(idx + 1)) {
                int[] p = t.at(idx);
                if (Math.hypot(p[0] - tx, p[2] - tz) <= 25.0 && p[1] > t.top(p[0], p[2])
                        && FossilIsland.boneKindAt(l, p[0], p[1], p[2]) == FossilIsland.SPINE) {
                    shown++;
                }
            }
            if (stations == 0 || under < 0.6 * stations || shown < 10) {
                bad.append(who(l)).append(": ").append(under).append(" of ").append(stations)
                        .append(" spine stations 4-10 under the top, ").append(shown).append(" tail blocks in the open\n");
            }
        }
        assertTrue(bad.length() == 0, bad.toString());
    }

    /**
     * 6 to 10 ribs; each has at least 30% of its blocks in terrain air, some of them under the island's belly; ribs are
     * 3 to 5 blocks thick across their plane.
     */
    @Test
    void ribsBreakOutOfTheBody() {
        StringBuilder bad = new StringBuilder();
        StringBuilder counts = new StringBuilder();
        for (IslandLayout l : sample()) {
            Terrain t = terrain(l);
            FossilIsland.Shape s = FossilIsland.shape(l);
            if (s.ribCount < 6 || s.ribCount > 10) {
                bad.append(who(l)).append(": ").append(s.ribCount).append(" ribs\n");
            }
            int[] total = new int[s.ribCount];
            int[] air = new int[s.ribCount];
            int[] under = new int[s.ribCount];
            for (int idx = t.bone.nextSetBit(0); idx >= 0; idx = t.bone.nextSetBit(idx + 1)) {
                int[] p = t.at(idx);
                int k = FossilIsland.boneKindAt(l, p[0], p[1], p[2]);
                if (k < 0) {
                    continue;
                }
                total[k]++;
                if (!t.solid(p[0], p[1], p[2])) {
                    air[k]++;
                    int bottom = t.bottom(p[0], p[2]);
                    under[k] += bottom != Integer.MAX_VALUE && p[1] < bottom ? 1 : 0;
                }
            }
            counts.append(who(l)).append(':');
            for (int k = 0; k < s.ribCount; k++) {
                counts.append(' ').append(air[k]).append('/').append(total[k]).append(" (").append(under[k]).append(')');
                if (total[k] == 0 || air[k] < 0.3 * total[k] || under[k] == 0) {
                    bad.append(who(l)).append(": rib ").append(k).append(' ').append(air[k]).append(" of ").append(total[k])
                            .append(" in air, ").append(under[k]).append(" under the belly\n");
                }
            }
            counts.append('\n');
            // Thickness across the rib's plane (along the spine's heading), at each rib segment's middle past where it
            // leaves the spine: the run of the rib's blocks along whichever of x and z is nearer the heading, scaled back
            // onto the heading. Each rib's median is 3 to 5 blocks.
            boolean alongX = Math.abs(s.ux) >= Math.abs(s.uz);
            double scale = alongX ? Math.abs(s.ux) : Math.abs(s.uz);
            Map<Integer, List<Double>> widths = new HashMap<>();
            int seen = 0;
            for (int i = 0; i < s.boneCount; i++) {
                int k = s.bpart[i];
                if (k < 0) {
                    continue;
                }
                seen = i > 0 && s.bpart[i - 1] == k ? seen + 1 : 0;
                double r = s.brad[i];
                if (2.0 * r < 3.0 || 2.0 * r > 5.0) {
                    bad.append(who(l)).append(": rib ").append(k).append(" radius ").append(r).append('\n');
                }
                if (seen < 4) {
                    continue;
                }
                // The longest run over the lines through the blocks round the axis's middle: the one through the axis.
                int cx = (int) Math.round((s.bax[i] + s.bbx[i]) / 2.0);
                int cy = (int) Math.round((s.bay[i] + s.bby[i]) / 2.0);
                int cz = (int) Math.round((s.baz[i] + s.bbz[i]) / 2.0);
                int best = 0;
                for (int dy = -1; dy <= 1; dy++) {
                    for (int dp = -1; dp <= 1; dp++) {
                        int mx = cx + (alongX ? 0 : dp);
                        int my = cy + dy;
                        int mz = cz + (alongX ? dp : 0);
                        if (FossilIsland.boneKindAt(l, mx, my, mz) != k) {
                            continue;
                        }
                        int run = 1;
                        for (int dir = -1; dir <= 1; dir += 2) {
                            for (int w = 1; w < 10 && FossilIsland.boneKindAt(l, mx + (alongX ? dir * w : 0), my,
                                    mz + (alongX ? 0 : dir * w)) == k; w++) {
                                run++;
                            }
                        }
                        best = Math.max(best, run);
                    }
                }
                if (best > 0) {
                    widths.computeIfAbsent(k, key -> new ArrayList<>()).add(best * scale);
                }
            }
            for (Map.Entry<Integer, List<Double>> e : widths.entrySet()) {
                List<Double> w = e.getValue();
                java.util.Collections.sort(w);
                double median = w.get(w.size() / 2);
                if (median < 2.5 || median > 5.5) {
                    bad.append(who(l)).append(": rib ").append(e.getKey()).append(" median ")
                            .append(String.format("%.1f", median)).append(" blocks across\n");
                }
            }
        }
        assertTrue(bad.length() == 0, bad + "counts (air/total (under belly)):\n" + counts);
    }

    /** Every bone block stands on a column of the island's own. */
    @Test
    void ribsStayOnIslandColumns() {
        StringBuilder bad = new StringBuilder();
        for (IslandLayout l : sample()) {
            Terrain t = terrain(l);
            int off = 0;
            for (int idx = t.bone.nextSetBit(0); idx >= 0; idx = t.bone.nextSetBit(idx + 1)) {
                int[] p = t.at(idx);
                if (!HoneycombIsland.ownColumn(l, p[0], p[2])) {
                    off++;
                }
            }
            if (t.bone.cardinality() < 500 || off > 0) {
                bad.append(who(l)).append(": ").append(off).append(" of ").append(t.bone.cardinality())
                        .append(" bone blocks off the island's columns\n");
            }
        }
        assertTrue(bad.length() == 0, bad.toString());
    }

    /** Every bone block joins, through bone blocks (six ways), a bone block set in the island's rock. */
    @Test
    void bonesAnchored() {
        StringBuilder bad = new StringBuilder();
        for (IslandLayout l : sample()) {
            Terrain t = terrain(l);
            BitSet reached = new BitSet();
            ArrayDeque<Integer> queue = new ArrayDeque<>();
            for (int idx = t.bone.nextSetBit(0); idx >= 0; idx = t.bone.nextSetBit(idx + 1)) {
                int[] p = t.at(idx);
                if (t.solid(p[0], p[1], p[2])) {
                    reached.set(idx);
                    queue.add(idx);
                }
            }
            while (!queue.isEmpty()) {
                int[] p = t.at(queue.poll());
                for (int[] f : FACES) {
                    int x = p[0] + f[0];
                    int y = p[1] + f[1];
                    int z = p[2] + f[2];
                    if (!t.isBone(x, y, z) || reached.get(t.index(x, y, z))) {
                        continue;
                    }
                    reached.set(t.index(x, y, z));
                    queue.add(t.index(x, y, z));
                }
            }
            BitSet loose = (BitSet) t.bone.clone();
            loose.andNot(reached);
            if (!loose.isEmpty()) {
                int[] p = t.at(loose.nextSetBit(0));
                bad.append(who(l)).append(": ").append(loose.cardinality()).append(" bone blocks not anchored, first at ")
                        .append(p[0]).append(',').append(p[1]).append(',').append(p[2]).append('\n');
            }
        }
        assertTrue(bad.length() == 0, bad.toString());
    }

    /** Every bone block lies in the island's band (from Y_PAD_BELOW - 4 under its altitude), over the world's floor and under Y 304. */
    @Test
    void bonesInBand() {
        StringBuilder bad = new StringBuilder();
        for (IslandLayout l : fossils()) {
            int[] b = FossilIsland.boneBox(l);
            int low = Math.max(l.altitude - com.skylore.islands.worldgen.IslandLayout.Y_PAD_BELOW + 4, TerrainProbe.MIN_Y + 1);
            if (b[1] < low || b[4] > 304) {
                bad.append(who(l)).append(" altitude ").append(l.altitude).append(": bones from y ").append(b[1])
                        .append(" to ").append(b[4]).append('\n');
            }
        }
        assertTrue(bad.length() == 0, bad.toString());
    }

    // ---- the skull ------------------------------------------------------------------------------------------------

    /** The flood from the room takes open blocks this far past the room's or the sockets' designed walls. */
    private static final double SKULL_REACH = 4.0;

    /**
     * An air flood from the room's middle through the island's designed body (near the skull) gets outside it only through the two
     * sockets, and through both; each socket is clear 5 wide by 6 high at every 4 blocks to where it opens, the two
     * open 4 to 6 blocks apart edge to edge, and the room is at least 6 blocks high over a floor on its designed block.
     */
    /**
     * No carver opens the skull: every block within the light engine's reach of the room's or a socket's designed wall,
     * on the island's own columns, is carver-proof, so the terrain there is the terrain the lights were worked out from.
     */
    @Test
    void carversKeepOutOfTheSkull() {
        StringBuilder bad = new StringBuilder();
        int checked = 0;
        for (IslandLayout l : sample()) {
            FossilIsland.Shape s = FossilIsland.shape(l);
            int misses = 0;
            String first = null;
            for (int x = s.carveMinX; x <= s.carveMaxX; x++) {
                for (int z = s.carveMinZ; z <= s.carveMaxZ; z++) {
                    IslandLayout at = com.skylore.islands.worldgen.IslandLayout.layoutContaining(x, z);
                    if (at == null || at.cellX != l.cellX || at.cellZ != l.cellZ) {
                        continue;
                    }
                    for (int y = s.carveMinY; y <= s.carveMaxY; y++) {
                        if (s.skullDistance(x, y, z) > FossilIsland.LIGHT_REACH) {
                            continue;
                        }
                        checked++;
                        if (!IslandWater.shouldSkipCarver(x, y, z)) {
                            misses++;
                            if (first == null) {
                                first = x + "," + y + "," + z;
                            }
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

    @Test
    void skullOpensThroughEyeSockets() {
        StringBuilder bad = new StringBuilder();
        for (IslandLayout l : sample()) {
            Terrain t = terrain(l);
            FossilIsland.Shape s = FossilIsland.shape(l);
            int sx = (int) Math.floor(s.skullX);
            int sz = (int) Math.floor(s.skullZ);
            int sy = s.floorY + 2;
            if (t.filled(sx, sy, sz) || !t.filled(sx, s.floorY, sz)) {
                bad.append(who(l)).append(": room middle not open over its floor\n");
                continue;
            }
            int clear = 0;
            while (!t.filled(sx, s.floorY + 1 + clear, sz)) {
                clear++;
            }
            if (clear < 6) {
                bad.append(who(l)).append(": room ").append(clear).append(" high\n");
            }
            BitSet air = new BitSet();
            ArrayDeque<int[]> queue = new ArrayDeque<>();
            air.set(t.index(sx, sy, sz));
            queue.add(new int[] {sx, sy, sz});
            int[] escapes = new int[2];
            int stray = 0;
            String firstStray = null;
            while (!queue.isEmpty()) {
                int[] p = queue.poll();
                for (int[] f : FACES) {
                    int x = p[0] + f[0];
                    int y = p[1] + f[1];
                    int z = p[2] + f[2];
                    if (!t.inside(x, y, z) || air.get(t.index(x, y, z)) || t.filled(x, y, z)) {
                        continue;
                    }
                    boolean outside = !t.inBody(x, y, z);
                    if (!outside && s.skullDistance(x, y, z) > SKULL_REACH) {
                        // Open blocks this far from the skull are the island's own surface pitting, not the skull's.
                        continue;
                    }
                    air.set(t.index(x, y, z));
                    if (outside) {
                        int socket = -1;
                        for (int i = 0; i < 2; i++) {
                            if (s.socketDistance(i, x, y, z) <= FossilIsland.SOCKET_R + SKULL_REACH + 1.5) {
                                socket = i;
                            }
                        }
                        if (socket < 0) {
                            stray++;
                            if (firstStray == null) {
                                firstStray = x + "," + y + "," + z;
                            }
                        } else {
                            escapes[socket]++;
                        }
                        continue;
                    }
                    queue.add(new int[] {x, y, z});
                }
            }
            if (stray > 0 || escapes[0] == 0 || escapes[1] == 0) {
                bad.append(who(l)).append(": ").append(stray).append(" escapes outside the sockets (first ").append(firstStray)
                        .append("), ").append(escapes[0]).append(" and ").append(escapes[1]).append(" through them\n");
            }
            double gap = Math.hypot(s.sex[0] - s.sex[1], s.sez[0] - s.sez[1]) - 2.0 * FossilIsland.SOCKET_R;
            if (gap < 4.0 || gap > 6.5) {
                bad.append(who(l)).append(": sockets open ").append(String.format("%.2f", gap)).append(" apart\n");
            }
            for (int i = 0; i < 2; i++) {
                double ux = s.sbx[i] - s.sax[i];
                double uy = s.sby[i] - s.say[i];
                double uz = s.sbz[i] - s.saz[i];
                double len = Math.sqrt(ux * ux + uy * uy + uz * uz);
                ux /= len;
                uy /= len;
                uz /= len;
                double end = Math.sqrt(Math.pow(s.sex[i] - s.sax[i], 2) + Math.pow(s.sey[i] - s.say[i], 2)
                        + Math.pow(s.sez[i] - s.saz[i], 2));
                for (double d = 0.0; d <= end; d += 4.0) {
                    double px = s.sax[i] + ux * d;
                    double py = s.say[i] + uy * d;
                    double pz = s.saz[i] + uz * d;
                    if (!clearAcross(t, px, py, pz, ux, uy, uz)) {
                        bad.append(who(l)).append(": socket ").append(i).append(" not clear 5 by 6 at ").append(Math.round(px))
                                .append(',').append(Math.round(py)).append(',').append(Math.round(pz)).append(" d ").append(d)
                                .append(" of ").append(String.format("%.1f", end)).append('\n');
                    }
                }
            }
        }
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

    private static boolean closedAt(Terrain t, int x, int y, int z) {
        return t.inside(x, y, z) && t.filled(x, y, z);
    }

    /**
     * 6 to 12 suspicious gravel sites per island, each a floor block of the room at block level with rock under it (so
     * the gravel cannot fall) and open air over it; the loot table is the fossil skull's and is in the jar.
     */
    @Test
    void suspiciousGravelInBand() {
        assertEquals("skylore_islands:archaeology/fossil_skull", FossilIsland.FOSSIL_SKULL_LOOT.location().toString());
        StringBuilder bad = new StringBuilder();
        for (IslandLayout l : sample()) {
            Terrain t = terrain(l);
            FossilIsland.Shape s = FossilIsland.shape(l);
            int[] g = FossilIsland.gravelSites(l);
            if (g.length / 3 < 6 || g.length / 3 > 12) {
                bad.append(who(l)).append(": ").append(g.length / 3).append(" gravel sites\n");
            }
            for (int k = 0; k < g.length; k += 3) {
                int x = g[k];
                int y = g[k + 1];
                int z = g[k + 2];
                if (y != s.floorY || Math.hypot(x - s.skullX, z - s.skullZ) >= s.roomA || !t.solid(x, y, z)
                        || !t.solid(x, y - 1, z) || t.filled(x, y + 1, z) || !HoneycombIsland.ownColumn(l, x, z)) {
                    bad.append(who(l)).append(": gravel at ").append(x).append(',').append(y).append(',').append(z)
                            .append(" not on the room's floor over rock\n");
                }
            }
        }
        assertTrue(bad.length() == 0, bad.toString());
    }

    /** The loot table parses as an archaeology table and every item it names is a real item. */
    @Test
    void lootTableNamesRealItems() throws Exception {
        try (InputStream in = FossilIslandTest.class.getResourceAsStream(
                "/data/skylore_islands/loot_table/archaeology/fossil_skull.json")) {
            assertNotNull(in);
            JsonObject root = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
            assertEquals("minecraft:archaeology", root.get("type").getAsString());
            int items = 0;
            for (JsonElement pool : root.getAsJsonArray("pools")) {
                for (JsonElement entry : pool.getAsJsonObject().getAsJsonArray("entries")) {
                    String name = entry.getAsJsonObject().get("name").getAsString();
                    assertTrue(BuiltInRegistries.ITEM.containsKey(ResourceLocation.parse(name)), name);
                    items++;
                }
            }
            assertTrue(items >= 5);
        }
    }

    /**
     * Block light (each light giving what vanilla's block gives, one less per move through open blocks) is at least 1
     * on every open block over rock that the room and the sockets reach inside the island's outline, sky light left
     * out. A snow layer lies on every such floor under open sky, as a snowy biome lays it before the decoration: each
     * light there still goes in and the floor is still lit. No light stands in or on a gravel site.
     */
    @Test
    void skullLit() {
        StringBuilder bad = new StringBuilder();
        StringBuilder counts = new StringBuilder();
        int allSnowed = 0;
        for (IslandLayout l : sample()) {
            Terrain t = terrain(l);
            FossilIsland.Shape s = FossilIsland.shape(l);
            BitSet space = new BitSet();
            ArrayDeque<int[]> queue = new ArrayDeque<>();
            int[] starts = {(int) Math.floor(s.skullX), s.floorY + 2, (int) Math.floor(s.skullZ)};
            if (!t.filled(starts[0], starts[1], starts[2])) {
                space.set(t.index(starts[0], starts[1], starts[2]));
                queue.add(starts);
            }
            while (!queue.isEmpty()) {
                int[] p = queue.poll();
                for (int[] f : FACES) {
                    int x = p[0] + f[0];
                    int y = p[1] + f[1];
                    int z = p[2] + f[2];
                    if (!t.inside(x, y, z) || space.get(t.index(x, y, z)) || t.filled(x, y, z) || !t.inBody(x, y, z)
                            || s.skullDistance(x, y, z) > 5.0) {
                        continue;
                    }
                    space.set(t.index(x, y, z));
                    queue.add(new int[] {x, y, z});
                }
            }
            BitSet floors = new BitSet();
            BitSet snow = new BitSet();
            for (int idx = space.nextSetBit(0); idx >= 0; idx = space.nextSetBit(idx + 1)) {
                int[] p = t.at(idx);
                if (t.filled(p[0], p[1] - 1, p[2])) {
                    floors.set(idx);
                    if (!t.roofed(p[0], p[1], p[2])) {
                        snow.set(idx);
                    }
                }
            }
            Set<Long> gravel = new HashSet<>();
            int[] g = FossilIsland.gravelSites(l);
            for (int k = 0; k < g.length; k += 3) {
                gravel.add(key(g[k], g[k + 1], g[k + 2]));
                gravel.add(key(g[k], g[k + 1] + 1, g[k + 2]));
            }
            int[] sites = FossilIsland.lightSites(l);
            byte[] light = new byte[t.sizeX * t.sizeZ * t.sizeY];
            ArrayDeque<int[]> lit = new ArrayDeque<>();
            int placed = 0;
            for (int k = 0; k < sites.length; k += DarkSpaceLights.LIGHT_STRIDE) {
                int x = sites[k];
                int y = sites[k + 1];
                int z = sites[k + 2];
                if (gravel.contains(key(x, y, z))) {
                    bad.append(who(l)).append(": light on a gravel site at ").append(x).append(',').append(y).append(',')
                            .append(z).append('\n');
                }
                BlockState state = DarkSpaceLights.lightBlock(sites[k + 3]);
                boolean snowed = t.inside(x, y, z) && snow.get(t.index(x, y, z));
                BlockState there = snowed ? Blocks.SNOW.defaultBlockState() : Blocks.AIR.defaultBlockState();
                if (!t.inside(x, y, z) || t.filled(x, y, z) || !DarkSpaceLights.lightFits(there) || !holds(t, state, x, y, z)) {
                    continue;
                }
                placed++;
                int e = state.getLightEmission();
                if (e > light[t.index(x, y, z)]) {
                    light[t.index(x, y, z)] = (byte) e;
                    lit.add(new int[] {x, y, z});
                }
            }
            while (!lit.isEmpty()) {
                int[] p = lit.poll();
                int next = light[t.index(p[0], p[1], p[2])] - 1;
                if (next <= 0) {
                    continue;
                }
                for (int[] f : FACES) {
                    int x = p[0] + f[0];
                    int y = p[1] + f[1];
                    int z = p[2] + f[2];
                    if (!t.inside(x, y, z) || t.filled(x, y, z)) {
                        continue;
                    }
                    int idx = t.index(x, y, z);
                    if (light[idx] < next) {
                        light[idx] = (byte) next;
                        lit.add(new int[] {x, y, z});
                    }
                }
            }
            int dark = 0;
            String first = null;
            for (int idx = floors.nextSetBit(0); idx >= 0; idx = floors.nextSetBit(idx + 1)) {
                if (light[idx] >= 1) {
                    continue;
                }
                dark++;
                if (first == null) {
                    int[] p = t.at(idx);
                    first = p[0] + "," + p[1] + "," + p[2] + " wall " + String.format("%.2f", s.skullDistance(p[0], p[1], p[2]))
                            + " snow " + snow.get(idx);
                }
            }
            allSnowed += snow.cardinality();
            counts.append(who(l)).append(": floor ").append(floors.cardinality()).append(" (").append(snow.cardinality())
                    .append(" under open sky) lights ").append(placed).append(" of ").append(sites.length / 4).append('\n');
            if (floors.cardinality() < 60 || dark > 0) {
                bad.append(who(l)).append(": ").append(dark).append(" dark of ").append(floors.cardinality())
                        .append(", first ").append(first).append('\n');
            }
        }
        // The sockets keep rock over them up to their openings, so only the openings' floors see the sky: a few, but the
        // snow case must be met at all.
        assertTrue(allSnowed >= 5, "floors under open sky " + allSnowed);
        assertTrue(bad.length() == 0, bad + "counts:\n" + counts);
    }

    /** True when the light {@code state} at (x, y, z) has every face it claims on rock. */
    private static boolean holds(Terrain t, BlockState state, int x, int y, int z) {
        if (!state.is(Blocks.GLOW_LICHEN)) {
            return t.filled(x, y - 1, z);
        }
        for (net.minecraft.core.Direction d : net.minecraft.core.Direction.values()) {
            if (state.getValue(net.minecraft.world.level.block.MultifaceBlock.getFaceProperty(d))
                    && !t.filled(x + d.getStepX(), y + d.getStepY(), z + d.getStepZ())) {
                return false;
            }
        }
        return true;
    }

    // ---- the shape over every fossil, and building it cold -------------------------------------------------------

    /** Bone blocks may hang at most this far under the lowest rock over their column. */
    private static final int MAX_HANG = 10;

    /**
     * On every fossil island found, each rib comes back into the body: its far end lies in rock or against it at block
     * level. And no bone block hangs more than MAX_HANG blocks under the lowest rock over its column: the ribs hug the
     * belly rather than dangling into the void.
     */
    @Test
    void ribsComeBackIntoTheBody() {
        StringBuilder bad = new StringBuilder();
        int islands = 0;
        int ribs = 0;
        for (IslandLayout l : fossils()) {
            islands++;
            FossilIsland.Shape s = FossilIsland.shape(l);
            for (int i = 0; i < s.boneCount; i++) {
                int k = s.bpart[i];
                if (k < 0 || i + 1 < s.boneCount && s.bpart[i + 1] == k) {
                    continue;
                }
                ribs++;
                int x = (int) Math.round(s.bbx[i]);
                int y = (int) Math.round(s.bby[i]);
                int z = (int) Math.round(s.bbz[i]);
                boolean rock = false;
                for (int[] f : FACES) {
                    rock |= TerrainProbe.solid(x + f[0], y + f[1], z + f[2]);
                }
                if (!rock && !TerrainProbe.solid(x, y, z)) {
                    bad.append(who(l)).append(": rib ").append(k).append(" ends in the open at ").append(x).append(',')
                            .append(y).append(',').append(z).append(" dy ").append(y - l.altitude).append('\n');
                }
            }
            // The lowest bone block of each column, and the rock over it.
            int[] b = FossilIsland.boneBox(l);
            Map<Long, Integer> lowest = new HashMap<>();
            for (int cx = b[0] >> 4; cx <= b[3] >> 4; cx++) {
                for (int cz = b[2] >> 4; cz <= b[5] >> 4; cz++) {
                    int[] in = FossilIsland.bonesInChunk(l, cx, cz);
                    for (int o = 0; o < in.length; o += 4) {
                        lowest.merge(((long) in[o] << 32) ^ (in[o + 2] & 0xFFFFFFFFL), in[o + 1], Math::min);
                    }
                }
            }
            int hanging = 0;
            String first = null;
            for (Map.Entry<Long, Integer> e : lowest.entrySet()) {
                int x = (int) (e.getKey() >> 32);
                int z = (int) (long) e.getKey().intValue();
                int y = e.getValue();
                boolean near = false;
                for (int h = y; h <= y + MAX_HANG && !near; h++) {
                    near = TerrainProbe.solid(x, h, z);
                }
                if (near) {
                    continue;
                }
                int over = -1;
                for (int h = y + MAX_HANG + 1; h <= Math.min(TerrainProbe.MAX_Y - 1, l.altitude + 64) && over < 0; h++) {
                    over = TerrainProbe.solid(x, h, z) ? h : -1;
                }
                if (over >= 0) {
                    hanging++;
                    if (first == null) {
                        first = x + "," + y + "," + z + " dy " + (y - l.altitude) + " hangs " + (over - y);
                    }
                }
            }
            if (hanging > 0) {
                bad.append(who(l)).append(": ").append(hanging).append(" columns of bone hang more than ").append(MAX_HANG)
                        .append(" under the rock over them, first ").append(first).append('\n');
            }
        }
        assertTrue(islands >= 100 && ribs >= 600, islands + " islands, " + ribs + " ribs");
        assertTrue(bad.length() == 0, bad.length() > 6000 ? bad.substring(0, 6000) + "..." : bad.toString());
    }

    /** Every fossil island in the test area gets real sockets and 6 to 10 ribs. */
    @Test
    void everyFossilHasSocketsAndRibs() {
        StringBuilder bad = new StringBuilder();
        int count = 0;
        for (IslandLayout l : fossils()) {
            count++;
            FossilIsland.Shape s = FossilIsland.shape(l);
            for (int i = 0; i < 2; i++) {
                double len = Math.sqrt(Math.pow(s.sbx[i] - s.sax[i], 2) + Math.pow(s.sby[i] - s.say[i], 2)
                        + Math.pow(s.sbz[i] - s.saz[i], 2));
                if (len < 4.0) {
                    bad.append(who(l)).append(": socket ").append(i).append(' ').append(len).append(" long\n");
                }
            }
            if (s.ribCount < 6 || s.ribCount > 10) {
                bad.append(who(l)).append(": ").append(s.ribCount).append(" ribs\n");
            }
        }
        assertTrue(count >= 100, "fossil islands " + count);
        assertTrue(bad.length() == 0, bad.toString());
    }

    /**
     * Working the shape out from inside the terrain's own column walk, with nothing cached, gives the same terrain as
     * with the shape already built: the build looks up island columns, and must leave the walk's per-thread lists as
     * it found them.
     */
    @Test
    void coldBuildLeavesTheTerrainAlone() {
        for (IslandLayout f : sample().subList(0, 4)) {
            FossilIsland.Shape warmShape = FossilIsland.shape(f);
            int x0 = warmShape.carveMinX - 24;
            int x1 = warmShape.carveMaxX + 24;
            int z0 = warmShape.carveMinZ - 24;
            int z1 = warmShape.carveMaxZ + 24;
            int y0 = warmShape.carveMinY;
            int y1 = warmShape.carveMaxY;
            double[] cold = corners(x0, x1, z0, z1, y0, y1, true);
            double[] warm = corners(x0, x1, z0, z1, y0, y1, false);
            for (int k = 0; k < cold.length; k++) {
                assertEquals(warm[k], cold[k], 0.0, who(f) + " corner " + k);
            }
        }
    }

    /**
     * The corner densities over a box, every 4 across and 8 up, after dropping every per-thread cache; with
     * {@code forget}, the shared fossil shapes too, so the first column of the island works its shape out.
     */
    private static double[] corners(int x0, int x1, int z0, int z1, int y0, int y1, boolean forget) {
        TerrainProbe.useSeed(TerrainProbe.SEED + 1);
        IslandVolume.solidTopY(0, 0);
        if (forget) {
            FossilIsland.forgetShared();
        }
        TerrainProbe.useSeed(TerrainProbe.SEED);
        if (!forget) {
            for (IslandLayout l : sample()) {
                FossilIsland.shape(TerrainProbe.layoutOfCell(l.cellX, l.cellZ));
            }
        }
        List<Double> out = new ArrayList<>();
        for (int x = Math.floorDiv(x0, 4) * 4; x <= x1; x += 4) {
            for (int z = Math.floorDiv(z0, 4) * 4; z <= z1; z += 4) {
                for (int y = Math.floorDiv(y0, 8) * 8; y <= y1; y += 8) {
                    out.add(TerrainProbe.corner(x, y, z));
                }
            }
        }
        double[] d = new double[out.size()];
        for (int k = 0; k < d.length; k++) {
            d[k] = out.get(k);
        }
        return d;
    }

    /** Each socket has rock over it at block level from the room to near where it opens: an eye, not a trench. */
    @Test
    void socketsRoofed() {
        StringBuilder bad = new StringBuilder();
        for (IslandLayout l : sample()) {
            Terrain t = terrain(l);
            FossilIsland.Shape s = FossilIsland.shape(l);
            for (int i = 0; i < 2; i++) {
                double ux = s.sbx[i] - s.sax[i];
                double uy = s.sby[i] - s.say[i];
                double uz = s.sbz[i] - s.saz[i];
                double len = Math.sqrt(ux * ux + uy * uy + uz * uz);
                double end = Math.sqrt(Math.pow(s.sex[i] - s.sax[i], 2) + Math.pow(s.sey[i] - s.say[i], 2)
                        + Math.pow(s.sez[i] - s.saz[i], 2));
                for (double d = 0.0; d <= end - 4.0; d += 2.0) {
                    int x = (int) Math.round(s.sax[i] + ux / len * d);
                    int y = (int) Math.round(s.say[i] + uy / len * d);
                    int z = (int) Math.round(s.saz[i] + uz / len * d);
                    int roof = y + (int) Math.ceil(FossilIsland.SOCKET_R / HoneycombIsland.VERTICAL);
                    boolean rock = false;
                    for (int h = y + 1; h <= roof + 4 && !rock; h++) {
                        rock = t.solid(x, h, z);
                    }
                    if (!rock) {
                        bad.append(who(l)).append(": socket ").append(i).append(" open to the sky at ").append(x).append(',')
                                .append(y).append(',').append(z).append(" d ").append(d).append(" of ")
                                .append(String.format("%.1f", end)).append('\n');
                    }
                }
            }
        }
        assertTrue(bad.length() == 0, bad.toString());
    }

    /**
     * The gravel, the lights and the bones are worked out once for every thread: another thread, with its own copy of
     * the layout, gets the same ones without working them out again, and working them out again gives the same.
     */
    @Test
    void decorSharedAcrossThreads() throws Exception {
        IslandLayout l = sample().get(0);
        FossilIsland.forgetShared();
        l.typeShape = null;
        int builds = FossilIsland.DECOR_BUILDS.get();
        int[] lights = FossilIsland.lightSites(l).clone();
        int[] gravel = FossilIsland.gravelSites(l).clone();
        int[] b = FossilIsland.boneBox(l);
        int[] bones = FossilIsland.bonesInChunk(l, b[0] >> 4, b[2] >> 4).clone();
        assertEquals(builds + 1, FossilIsland.DECOR_BUILDS.get());
        int[][] theirs = new int[2][];
        IslandLayout[] copy = new IslandLayout[1];
        Thread other = new Thread(() -> {
            TerrainProbe.useSeed(TerrainProbe.SEED);
            copy[0] = TerrainProbe.layoutOfCell(l.cellX, l.cellZ);
            theirs[0] = FossilIsland.lightSites(copy[0]);
            theirs[1] = FossilIsland.gravelSites(copy[0]);
        });
        other.start();
        other.join();
        assertTrue(copy[0] != l, "the other thread had the same layout object");
        org.junit.jupiter.api.Assertions.assertArrayEquals(lights, theirs[0]);
        org.junit.jupiter.api.Assertions.assertArrayEquals(gravel, theirs[1]);
        assertEquals(builds + 1, FossilIsland.DECOR_BUILDS.get());
        FossilIsland.forgetShared();
        l.typeShape = null;
        org.junit.jupiter.api.Assertions.assertArrayEquals(lights, FossilIsland.lightSites(l));
        org.junit.jupiter.api.Assertions.assertArrayEquals(bones, FossilIsland.bonesInChunk(l, b[0] >> 4, b[2] >> 4));
        assertTrue(lights.length > 0 && gravel.length > 0);
    }

    /** An island whose light box would pass the most blocks a build may hold gets no lights or gravel, never a throw. */
    @Test
    void oversizedLightBoxGivesNoLightsRatherThanFailing() {
        IslandLayout l = sample().get(0);
        FossilIsland.Decor d = FossilIsland.decorWithin(l, 1000L);
        assertEquals(0, d.lights.length);
        assertEquals(0, d.gravel.length);
        assertTrue(FossilIsland.lightSites(l).length > 0, "the island's own box fits");
    }

    // ---- paint and decoration ------------------------------------------------------------------------------------

    /** The paint's block at (x, y, z) for ground there, as IslandTypeSurface walks a column: null leaves it. */
    private static BlockState paint(IslandLayout l, int x, int y, int z) {
        FossilIsland.Column c = FossilIsland.fossilColumn(l, x, z);
        return c == null || y < c.bottomY() || y > c.topY() ? null : c.blockAt(x, y, z);
    }

    /**
     * The paint is a pure function of the block: the same whatever order the columns are asked in, and for another
     * layout object of the same island. It puts bone round the skull, gravel on part of its floor, and calcite and
     * dripstone round the bones.
     */
    @Test
    void paintIsPerBlock() {
        IslandLayout l = sample().get(0);
        FossilIsland.Shape s = FossilIsland.shape(l);
        int[] b = FossilIsland.boneBox(l);
        List<int[]> blocks = new ArrayList<>();
        long h = 12345L;
        for (int k = 0; k < 6000; k++) {
            h = h * 6364136223846793005L + 1442695040888963407L;
            if (k % 2 == 0) {
                blocks.add(new int[] {s.carveMinX + (int) Math.floorMod(h >>> 8, (long) (s.carveMaxX - s.carveMinX + 1)),
                        s.carveMinY + (int) Math.floorMod(h >>> 24, (long) (s.carveMaxY - s.carveMinY + 1)),
                        s.carveMinZ + (int) Math.floorMod(h >>> 40, (long) (s.carveMaxZ - s.carveMinZ + 1))});
            } else {
                // Near a bone segment, where the halo is.
                int i = (int) Math.floorMod(h >>> 8, (long) s.boneCount);
                blocks.add(new int[] {(int) Math.round(s.bax[i]) + (int) Math.floorMod(h >>> 24, 9L) - 4,
                        (int) Math.round(s.bay[i]) + (int) Math.floorMod(h >>> 32, 9L) - 4,
                        (int) Math.round(s.baz[i]) + (int) Math.floorMod(h >>> 40, 9L) - 4});
            }
        }
        List<BlockState> forward = new ArrayList<>();
        for (int[] p : blocks) {
            forward.add(paint(l, p[0], p[1], p[2]));
        }
        Map<net.minecraft.world.level.block.Block, Integer> kinds = new HashMap<>();
        for (int k = blocks.size() - 1; k >= 0; k--) {
            int[] p = blocks.get(k);
            assertEquals(forward.get(k), paint(l, p[0], p[1], p[2]), "at " + p[0] + "," + p[1] + "," + p[2]);
            if (forward.get(k) != null) {
                kinds.merge(forward.get(k).getBlock(), 1, Integer::sum);
            }
        }
        assertTrue(kinds.getOrDefault(Blocks.BONE_BLOCK, 0) > 20 && kinds.getOrDefault(Blocks.CALCITE, 0) > 20
                && kinds.getOrDefault(Blocks.DRIPSTONE_BLOCK, 0) > 20, "painted " + kinds);
        IslandLayout copy = TerrainProbe.layoutOfCell(l.cellX, l.cellZ);
        for (int k = 0; k < blocks.size(); k += 7) {
            int[] p = blocks.get(k);
            assertEquals(forward.get(k), paint(copy, p[0], p[1], p[2]));
        }
        // The room's floor is partly gravel.
        int gravel = 0;
        int floor = 0;
        for (int x = (int) (s.skullX - s.roomA); x <= s.skullX + s.roomA; x++) {
            for (int z = (int) (s.skullZ - s.roomA); z <= s.skullZ + s.roomA; z++) {
                if (Math.hypot(x - s.skullX, z - s.skullZ) <= s.roomA - 1.0) {
                    floor++;
                    BlockState p = paint(l, x, s.floorY, z);
                    gravel += p != null && p.is(Blocks.GRAVEL) ? 1 : 0;
                }
            }
        }
        assertTrue(gravel >= 0.2 * floor && gravel <= 0.6 * floor, gravel + " gravel of " + floor);
        assertTrue(b[4] >= b[1]);
    }

    /** A bone placed by decoration takes air, a snow layer or the island's own ground only: never fluid or anything else. */
    @Test
    void boneReplacesOnlyOpenOrGround() {
        for (net.minecraft.world.level.block.Block yes : new net.minecraft.world.level.block.Block[] {Blocks.AIR, Blocks.SNOW,
                Blocks.STONE, Blocks.DIRT, Blocks.GRASS_BLOCK, Blocks.CALCITE, Blocks.DRIPSTONE_BLOCK, Blocks.GRAVEL,
                Blocks.SNOW_BLOCK, Blocks.TUFF}) {
            assertTrue(FossilIsland.boneReplaces(yes.defaultBlockState()), yes.toString());
        }
        for (net.minecraft.world.level.block.Block no : new net.minecraft.world.level.block.Block[] {Blocks.WATER, Blocks.LAVA,
                Blocks.OAK_LOG, Blocks.OAK_LEAVES, Blocks.SUSPICIOUS_GRAVEL, Blocks.CHEST, Blocks.BEE_NEST, Blocks.GLOW_LICHEN,
                Blocks.COAL_ORE, Blocks.BONE_BLOCK}) {
            assertFalse(FossilIsland.boneReplaces(no.defaultBlockState()), no.toString());
        }
    }

    // ---- crumbs ---------------------------------------------------------------------------------------------------

    /** Loose pieces the fossil islands may show whatever the ordinary ones do. */
    private static final int LOOSE_ALLOWANCE = 3;

    /**
     * Every block of rock or bone on the island's own columns is joined through rock or bone to the island's core: the
     * skull, the sockets and the bones cut nothing loose to float, at the rim, under the belly or round the eyes. The
     * warp's wavering outline leaves the odd loose block on any island, and the ordinary island's own features (kept
     * off a fossil) move its noise a little, so pieces are counted near the fossil's parts only: within NEAR_PART of the
     * skull's walls or a bone. There the fossil islands may show as many loose pieces as the same islands do with every
     * type's chance at 0 (counted over the same places), or a small allowance, and at most that allowance of pieces the
     * ordinary islands don't have.
     */
    @Test
    void noLooseBlocksOffRimsOrBelly() {
        List<String> fossilLoose = new ArrayList<>();
        List<int[]> boxes = new ArrayList<>();
        for (IslandLayout l : sample()) {
            Terrain t = terrain(l);
            boxes.add(t.box());
            fossilLoose.addAll(loosePieces(t, FossilIsland.shape(l)));
        }
        for (int type = IslandType.SHATTERED; type <= IslandType.LAST; type++) {
            SkyloreConfig.setIslandTypeChanceOverride(type, 0);
        }
        List<String> ordinaryLoose = new ArrayList<>();
        int k = 0;
        for (IslandLayout f : sample()) {
            IslandLayout l = TerrainProbe.layoutOfCell(f.cellX, f.cellZ);
            assertEquals(IslandType.NONE, IslandType.of(l), who(l));
            ordinaryLoose.addAll(loosePieces(new Terrain(l, boxes.get(k++), false), FossilIsland.shape(f)));
        }
        List<String> fresh = new ArrayList<>(fossilLoose);
        fresh.removeAll(ordinaryLoose);
        assertTrue(fossilLoose.size() <= Math.max(ordinaryLoose.size(), LOOSE_ALLOWANCE) && fresh.size() <= LOOSE_ALLOWANCE,
                "loose pieces over " + SAMPLE + " islands: fossil " + fossilLoose + ", the same islands ordinary "
                        + ordinaryLoose + ", new " + fresh);
    }

    /**
     * The loose pieces of the island in {@code t}: groups of rock or bone on its own columns not joined through rock or
     * bone to its core (the columns round its centre and round each satellite's and islet's centre).
     */
    private static List<String> loosePieces(Terrain t, FossilIsland.Shape near) {
        IslandLayout l = t.l;
        BitSet joined = new BitSet();
        int[] stack = new int[1 << 16];
        int top = 0;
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
                        if (t.inside(x, y, z) && t.filled(x, y, z) && !joined.get(t.index(x, y, z))) {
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
        spread(t, joined, stack, top);
        List<String> out = new ArrayList<>();
        BitSet counted = new BitSet();
        for (int x = t.minX; x < t.minX + t.sizeX; x++) {
            for (int z = t.minZ; z < t.minZ + t.sizeZ; z++) {
                if (!HoneycombIsland.ownColumn(l, x, z)) {
                    continue;
                }
                for (int y = t.minY; y < t.minY + t.sizeY; y++) {
                    if (!t.filled(x, y, z)) {
                        continue;
                    }
                    int idx = t.index(x, y, z);
                    if (joined.get(idx) || counted.get(idx) || !nearPart(near, x, y, z)) {
                        continue;
                    }
                    int before = counted.cardinality();
                    counted.set(idx);
                    stack[0] = idx;
                    spread(t, counted, stack, 1);
                    out.add(x + "," + y + "," + z + " on " + who(l) + " size " + (counted.cardinality() - before) + " dy "
                            + (y - l.altitude) + (t.isBone(x, y, z) ? " bone" : ""));
                }
            }
        }
        return out;
    }

    /** Blocks this close to the skull's walls or a bone's surface count as near the fossil's parts. */
    private static final double NEAR_PART = 8.0;

    /** True within NEAR_PART of the skull's designed walls or of a bone's surface. */
    private static boolean nearPart(FossilIsland.Shape s, int x, int y, int z) {
        if (s.skullDistance(x, y, z) <= NEAR_PART) {
            return true;
        }
        for (int i : s.near(x, y, z)) {
            if (s.boneDistance(i, x, y, z) - s.brad[i] <= NEAR_PART) {
                return true;
            }
        }
        return false;
    }

    /** Marks in {@code seen} every block of rock or bone joined to the {@code top} blocks on {@code stack}. */
    private static void spread(Terrain t, BitSet seen, int[] stack, int top) {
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
                if (seen.get(j) || !t.filled(nx, ny, nz)) {
                    continue;
                }
                seen.set(j);
                if (top == work.length) {
                    work = java.util.Arrays.copyOf(work, top * 2);
                }
                work[top++] = j;
            }
        }
    }
}
