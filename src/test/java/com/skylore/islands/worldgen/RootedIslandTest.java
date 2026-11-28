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
import net.minecraft.world.level.EmptyBlockGetter;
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

class RootedIslandTest {
    private static final int HALF = 100;
    /** Rooted islands the block-level tests walk, spread over the radius range. */
    private static final int SAMPLE = 10;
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

    private static List<IslandLayout> rootedCache;
    private static List<IslandLayout> sampleCache;
    private static final Map<Long, Terrain> TERRAIN = new HashMap<>();

    /** Every rooted island in the test area, found once for the class: their shapes stay built on these layouts. */
    private static List<IslandLayout> rooted() {
        if (rootedCache != null) {
            return rootedCache;
        }
        List<IslandLayout> out = new ArrayList<>();
        for (int cx = -HALF; cx < HALF; cx++) {
            for (int cz = -HALF; cz < HALF; cz++) {
                IslandLayout l = TerrainProbe.layoutOfCell(cx, cz);
                if (l != null && l.archetype >= 0 && IslandType.isRooted(l)) {
                    out.add(l);
                }
            }
        }
        rootedCache = out;
        return out;
    }

    /** SAMPLE rooted islands spread over the radius range, smallest and largest included. */
    private static List<IslandLayout> sample() {
        if (sampleCache != null) {
            return sampleCache;
        }
        List<IslandLayout> all = new ArrayList<>(rooted());
        assertTrue(all.size() >= SAMPLE, "rooted islands " + all.size());
        all.sort((a, b) -> Integer.compare(a.baseRadius, b.baseRadius));
        List<IslandLayout> out = new ArrayList<>();
        for (int i = 0; i < SAMPLE; i++) {
            out.add(all.get(i * (all.size() - 1) / (SAMPLE - 1)));
        }
        sampleCache = out;
        return out;
    }

    private static String who(IslandLayout l) {
        return "cell " + l.cellX + "," + l.cellZ + " radius " + l.baseRadius;
    }

    /** The island's terrain at block level, its density corners kept as they are worked out. */
    private static Terrain terrain(IslandLayout l) {
        return TERRAIN.computeIfAbsent(((long) l.cellX << 32) ^ (l.cellZ & 0xFFFFFFFFL), k -> new Terrain());
    }

    /** Terrain interpolated as the noise generator does it, between corners 4 apart across and 8 up. */
    private static final class Terrain {
        private final Map<Long, Double> corners = new HashMap<>();

        private double corner(int x, int y, int z) {
            return corners.computeIfAbsent(BlockPos.asLong(x, y, z), k -> TerrainProbe.corner(x, y, z));
        }

        boolean solid(int x, int y, int z) {
            int x0 = Math.floorDiv(x, 4) * 4;
            int z0 = Math.floorDiv(z, 4) * 4;
            int y0 = TerrainProbe.MIN_Y + Math.floorDiv(y - TerrainProbe.MIN_Y, 8) * 8;
            double tx = (x - x0) / 4.0;
            double ty = (y - y0) / 8.0;
            double tz = (z - z0) / 4.0;
            double bottom = lerp(tz, lerp(tx, corner(x0, y0, z0), corner(x0 + 4, y0, z0)),
                    lerp(tx, corner(x0, y0, z0 + 4), corner(x0 + 4, y0, z0 + 4)));
            double top = lerp(tz, lerp(tx, corner(x0, y0 + 8, z0), corner(x0 + 4, y0 + 8, z0)),
                    lerp(tx, corner(x0, y0 + 8, z0 + 4), corner(x0 + 4, y0 + 8, z0 + 4)));
            return lerp(ty, bottom, top) > 0.0;
        }

        /** Highest solid block at or under {@code from}, down to {@code to}; Integer.MIN_VALUE for none. */
        int topBelow(int x, int z, int from, int to) {
            for (int y = from; y >= to; y--) {
                if (solid(x, y, z)) {
                    return y;
                }
            }
            return Integer.MIN_VALUE;
        }

        /** Lowest solid block at or over {@code from}, up to {@code to}; Integer.MIN_VALUE for none. */
        int lowestAbove(int x, int z, int from, int to) {
            for (int y = from; y <= to; y++) {
                if (solid(x, y, z)) {
                    return y;
                }
            }
            return Integer.MIN_VALUE;
        }

        private static double lerp(double t, double a, double b) {
            return a + t * (b - a);
        }
    }

    /**
     * No carver opens the hollow or cuts the way in, with two blocks to spare all round: the hollow, its doorway, the
     * ground under its floor down past the trunk's foot and the light over it; and every column of the stair lane out to
     * where it meets the ground, from two under its designed ground up past the doorway's top.
     */
    @Test
    void carversKeepOutOfTheHollow() {
        StringBuilder bad = new StringBuilder();
        int margin = 2;
        assertTrue(RootedIsland.CARVER_PAD >= margin);
        for (IslandLayout l : sample()) {
            RootedIsland.Shape s = RootedIsland.shape(l);
            int cut = 0;
            for (int along = -RootedIsland.HOLLOW_HALF - margin; along <= s.laneEnd + margin; along++) {
                boolean room = along <= s.doorEnd + margin;
                int half = room ? RootedIsland.HOLLOW_HALF + margin : RootedIsland.DOOR_HALF + margin;
                for (int across = -half; across <= half; across++) {
                    int x = s.hollowX + along * s.doorX + across * s.doorZ;
                    int z = s.hollowZ + along * s.doorZ + across * s.doorX;
                    if (!own(l, x, z)) {
                        // Past the island's outline at the lane's end: no ground of this island to cut.
                        continue;
                    }
                    int ground = l.altitude + (int) Math.floor(RootedIsland.designedTop(l, x, z));
                    int low = room ? Math.min(s.baseY, s.floorY) - margin : ground - margin;
                    int high = room ? s.floorY + RootedIsland.HOLLOW + 1 + margin : s.floorY + RootedIsland.DOOR_H + margin;
                    if (along > s.doorEnd) {
                        low = Math.min(low, ground - margin);
                    }
                    for (int y = low; y <= high; y++) {
                        if (!IslandWater.shouldSkipCarver(x, y, z) && cut++ < 5) {
                            bad.append(who(l)).append(": carver may cut ").append(x).append(',').append(y).append(',')
                                    .append(z).append(" (").append(along).append(" along of lane end ").append(s.laneEnd)
                                    .append(")\n");
                        }
                    }
                }
            }
        }
        assertTrue(bad.length() == 0, bad.toString());
    }

    /**
     * Highest tree block under the world top and the island's band; trunk 12 to 18 across, and 70 to 110 tall as it is
     * seen: from over the highest block-level ground at its edge and centre to its top log. Its foot, over the ground,
     * is at least a fifth wider than the trunk.
     */
    @Test
    void treeUnderCeiling() {
        StringBuilder bad = new StringBuilder();
        int tall = 0;
        for (IslandLayout l : rooted()) {
            Terrain t = terrain(l);
            int[] box = RootedIsland.treeBox(l);
            double[] trunk = RootedIsland.trunk(l);
            int base = (int) trunk[3];
            int top = (int) trunk[4];
            int surface = (int) trunk[5];
            if (box[4] > 304 || box[4] > com.skylore.islands.worldgen.IslandLayout.padTopY(l)) {
                bad.append(who(l)).append(": top ").append(box[4]).append(" over band ")
                        .append(com.skylore.islands.worldgen.IslandLayout.padTopY(l)).append('\n');
            }
            int cz = (int) Math.floor(trunk[1]);
            int cx = (int) Math.floor(trunk[0]);
            int r = (int) Math.floor(trunk[2]) - 1;
            int ground = Integer.MIN_VALUE;
            for (int[] c : new int[][] {{0, 0}, {r, 0}, {-r, 0}, {0, r}, {0, -r}}) {
                ground = Math.max(ground, t.topBelow(cx + c[0], cz + c[1], surface + 8, base - 8));
            }
            // As the game reads it: the logs standing over the ground, up to the top one.
            int seen = top - ground;
            if (seen < 70 || top - surface + 1 > 110) {
                bad.append(who(l)).append(": trunk ").append(seen).append(" tall over ground ").append(ground).append('\n');
            }
            tall += seen >= 90 ? 1 : 0;
            int mid = (surface + top) / 2;
            int acrossX = 0;
            int acrossZ = 0;
            int areaMid = 0;
            int areaFoot = 0;
            for (int d = -20; d <= 20; d++) {
                acrossX += isLog(RootedIsland.treeBlock(l, cx + d, mid, cz)) ? 1 : 0;
                acrossZ += isLog(RootedIsland.treeBlock(l, cx, mid, cz + d)) ? 1 : 0;
                for (int e = -20; e <= 20; e++) {
                    areaMid += isLog(RootedIsland.treeBlock(l, cx + d, mid, cz + e)) ? 1 : 0;
                    // The hollow counts as trunk: it is cut into the foot.
                    // Under the flared foot only, so a buttress fin's logs past it never count as flare.
                    areaFoot += RootedIsland.inFootprint(l, cx + d, cz + e)
                            && (isLog(RootedIsland.treeBlock(l, cx + d, surface, cz + e))
                            || RootedIsland.inHollow(l, cx + d, surface, cz + e)) ? 1 : 0;
                }
            }
            if (acrossX < 12 || acrossX > 18 || acrossZ < 12 || acrossZ > 18) {
                bad.append(who(l)).append(": trunk ").append(acrossX).append(" by ").append(acrossZ).append('\n');
            }
            // A block over the highest ground round the trunk, so over the designed top everywhere under it: the foot's
            // cross-section is at least 1.4 times the trunk's, so about a fifth wider or more.
            if (areaFoot < 1.4 * areaMid) {
                bad.append(who(l)).append(": no flare, foot ").append(areaFoot).append(" blocks over trunk ")
                        .append(areaMid).append('\n');
            }
            if (RootedIsland.treeBlock(l, cx, top, cz) == null || RootedIsland.treeBlock(l, cx, base, cz) == null) {
                bad.append(who(l)).append(": trunk cut\n");
            }
        }
        assertTrue(rooted().size() >= SAMPLE, "rooted islands " + rooted().size());
        assertTrue(bad.length() == 0, bad.toString());
        // Not every tree is held down to the shortest by the world top.
        assertTrue(tall * 4 >= rooted().size(), "trunks 90 or more tall: " + tall + " of " + rooted().size());
    }

    /**
     * Only rooted islands have their altitude lowered: every other island keeps the altitude its cell rolls, and every
     * lowered one is rooted at exactly the highest altitude its tree fits at. Changing the rooted chance gives the same
     * cells their own altitude back.
     */
    @Test
    void onlyRootedIslandsComeDown() {
        StringBuilder bad = new StringBuilder();
        int lowered = 0;
        List<int[]> loweredCells = new ArrayList<>();
        for (int cx = -HALF; cx < HALF; cx++) {
            for (int cz = -HALF; cz < HALF; cz++) {
                IslandLayout l = TerrainProbe.layoutOfCell(cx, cz);
                if (l == null || l.archetype < 0) {
                    continue;
                }
                int rolled = com.skylore.islands.worldgen.IslandLayout.computeAltitude(cx, cz, l.cellHash,
                        SkyloreConfig.minIslandAltitude(), SkyloreConfig.maxIslandAltitude());
                if (l.altitude == rolled) {
                    continue;
                }
                lowered++;
                loweredCells.add(new int[] {cx, cz});
                if (!IslandType.isRooted(l) || !RootedIsland.fits(l) || l.altitude != RootedIsland.highestAltitude(l)
                        || l.altitude > rolled) {
                    bad.append("cell ").append(cx).append(',').append(cz).append(": altitude ").append(l.altitude)
                            .append(" rolled ").append(rolled).append(" type ").append(IslandType.of(l)).append('\n');
                }
            }
        }
        assertTrue(bad.length() == 0, bad.toString());
        assertTrue(lowered > 0, "no rooted island came down");
        SkyloreConfig.setIslandTypeChanceOverride(IslandType.ROOTED, 0);
        for (int[] c : loweredCells) {
            IslandLayout l = TerrainProbe.layoutOfCell(c[0], c[1]);
            assertEquals(com.skylore.islands.worldgen.IslandLayout.computeAltitude(c[0], c[1], l.cellHash,
                    SkyloreConfig.minIslandAltitude(), SkyloreConfig.maxIslandAltitude()), l.altitude);
            assertFalse(IslandType.isRooted(l));
        }
        SkyloreConfig.setIslandTypeChanceOverride(IslandType.ROOTED, null);
        for (int[] c : loweredCells) {
            IslandLayout l = TerrainProbe.layoutOfCell(c[0], c[1]);
            assertTrue(IslandType.isRooted(l), "cell " + c[0] + "," + c[1]);
            assertEquals(RootedIsland.highestAltitude(l), l.altitude);
        }
    }

    private static boolean isLeaves(BlockState s) {
        return s != null && s.getBlock() instanceof net.minecraft.world.level.block.LeavesBlock;
    }

    private static boolean isLog(BlockState s) {
        return s != null && s.hasProperty(net.minecraft.world.level.block.RotatedPillarBlock.AXIS);
    }

    /** The trunk's base is buried: every column under its flared foot has ground at or over the base block. */
    @Test
    void trunkStandsInTheGround() {
        StringBuilder bad = new StringBuilder();
        for (IslandLayout l : sample()) {
            Terrain t = terrain(l);
            double[] trunk = RootedIsland.trunk(l);
            int base = (int) trunk[3];
            int reach = (int) Math.ceil(trunk[2] * 1.5) + 2;
            for (int x = (int) Math.floor(trunk[0] - reach); x <= trunk[0] + reach; x++) {
                for (int z = (int) Math.floor(trunk[1] - reach); z <= trunk[1] + reach; z++) {
                    if (!RootedIsland.inFootprint(l, x, z) || RootedIsland.treeBlock(l, x, base, z) == null) {
                        continue;
                    }
                    int ground = t.topBelow(x, z, base + 20, base - 20);
                    if (ground < base) {
                        bad.append(who(l)).append(": ground ").append(ground).append(" under base ").append(base)
                                .append(" at ").append(x).append(',').append(z).append('\n');
                    }
                }
            }
        }
        assertTrue(bad.length() == 0, bad.toString());
    }

    /**
     * Every log and leaf over the tree's box joins the trunk's base through logs and leaves, face to face; the same blocks
     * come out whether the box is asked block by block, chunk by chunk or in reverse order on a fresh layout.
     */
    @Test
    void treeAllOfAPiece() {
        StringBuilder bad = new StringBuilder();
        for (IslandLayout l : sample()) {
            int[] box = RootedIsland.treeBox(l);
            Map<Long, BlockState> whole = new HashMap<>();
            for (int x = box[0]; x <= box[3]; x++) {
                for (int z = box[2]; z <= box[5]; z++) {
                    for (int y = box[1]; y <= box[4]; y++) {
                        BlockState s = RootedIsland.treeBlock(l, x, y, z);
                        if (s != null) {
                            whole.put(BlockPos.asLong(x, y, z), s);
                        }
                    }
                }
            }
            Map<Long, BlockState> byChunk = new HashMap<>();
            for (int cx = box[0] >> 4; cx <= box[3] >> 4; cx++) {
                for (int cz = box[2] >> 4; cz <= box[5] >> 4; cz++) {
                    int[] list = RootedIsland.treeInChunk(l, cx, cz);
                    for (int i = 0; i < list.length; i += 4) {
                        assertEquals(cx, list[i] >> 4);
                        assertEquals(cz, list[i + 2] >> 4);
                        byChunk.put(BlockPos.asLong(list[i], list[i + 1], list[i + 2]), RootedIsland.stateFor(l, list[i + 3]));
                    }
                }
            }
            assertEquals(whole, byChunk, "by chunk on " + who(l));
            IslandLayout fresh = com.skylore.islands.worldgen.IslandLayout.layoutForCell(l.cellX, l.cellZ,
                    SkyloreConfig.cellSize(), SkyloreConfig.minIslandAltitude(), SkyloreConfig.maxIslandAltitude(),
                    SkyloreConfig.minIslandRadius(), SkyloreConfig.maxIslandRadius());
            fresh.typeShape = null;
            RootedIsland.forgetShapes();
            Map<Long, BlockState> reversed = new HashMap<>();
            for (int x = box[3]; x >= box[0]; x--) {
                for (int z = box[5]; z >= box[2]; z--) {
                    for (int y = box[4]; y >= box[1]; y--) {
                        BlockState s = RootedIsland.treeBlock(fresh, x, y, z);
                        if (s != null) {
                            reversed.put(BlockPos.asLong(x, y, z), s);
                        }
                    }
                }
            }
            assertEquals(whole, reversed, "reversed on " + who(l));

            double[] trunk = RootedIsland.trunk(l);
            long start = BlockPos.asLong((int) Math.floor(trunk[0]), (int) trunk[3], (int) Math.floor(trunk[1]));
            assertTrue(whole.containsKey(start), "no trunk base on " + who(l));
            Set<Long> seen = new HashSet<>();
            ArrayDeque<Long> queue = new ArrayDeque<>();
            seen.add(start);
            queue.add(start);
            while (!queue.isEmpty()) {
                long p = queue.poll();
                for (int[] f : FACES) {
                    long n = BlockPos.asLong(BlockPos.getX(p) + f[0], BlockPos.getY(p) + f[1], BlockPos.getZ(p) + f[2]);
                    BlockState s = whole.get(n);
                    if (s != null && !s.is(Blocks.SHROOMLIGHT) && seen.add(n)) {
                        queue.add(n);
                    }
                }
            }
            // The canopy's outer leaves cross chunk borders, and every one is the same block by chunk as whole. The
            // canopy reaches as far as the island's top ground runs, so its outer leaves are judged by its own reach.
            double farthest = 0.0;
            for (var e : whole.entrySet()) {
                if (isLeaves(e.getValue())) {
                    farthest = Math.max(farthest, Math.hypot(BlockPos.getX(e.getKey()) + 0.5 - trunk[0],
                            BlockPos.getZ(e.getKey()) + 0.5 - trunk[1]));
                }
            }
            if (farthest < 25.0) {
                bad.append(who(l)).append(": canopy reaches only ").append((int) farthest).append('\n');
            }
            Set<Long> edgeChunks = new HashSet<>();
            for (var e : whole.entrySet()) {
                int x = BlockPos.getX(e.getKey());
                int z = BlockPos.getZ(e.getKey());
                if (isLeaves(e.getValue()) && Math.hypot(x + 0.5 - trunk[0], z + 0.5 - trunk[1]) > 0.75 * farthest) {
                    edgeChunks.add(com.skylore.islands.worldgen.IslandLayout.packedXZ(x >> 4, z >> 4));
                }
            }
            if (edgeChunks.size() < 3) {
                bad.append(who(l)).append(": canopy edge in ").append(edgeChunks.size()).append(" chunks\n");
            }
            long leaves = whole.values().stream().filter(s -> isLeaves(s)).count();
            long logs = whole.values().stream().filter(RootedIslandTest::isLog).count();
            int loose = whole.size() - 1 - seen.size();
            if (loose != 0) {
                bad.append(who(l)).append(": ").append(loose).append(" loose of ").append(whole.size()).append('\n');
            }
            if (leaves < 5000 || logs < 15000) {
                bad.append(who(l)).append(": leaves ").append(leaves).append(" logs ").append(logs).append('\n');
            }
            for (BlockState s : whole.values()) {
                if (isLeaves(s)) {
                    assertTrue(s.getValue(net.minecraft.world.level.block.LeavesBlock.PERSISTENT), "leaves decay");
                }
            }
        }
        assertTrue(bad.length() == 0, bad.toString());
    }

    /**
     * Every tree, path, step and strand column is one of the island's own; every leaf column is within the canopy's
     * radius of the trunk; and every leaf and log column has the island's top terrain under it (solid at block level at
     * or over the altitude), so no branch or leaf hangs over the rim or the void.
     */
    @Test
    void treeAndRootsOnIslandColumns() {
        StringBuilder bad = new StringBuilder();
        for (IslandLayout l : sample()) {
            Terrain t = terrain(l);
            int[] box = RootedIsland.treeBox(l);
            double[] trunk = RootedIsland.trunk(l);
            double canopy = RootedIsland.canopyRadius(l);
            assertTrue(canopy <= Math.min(48.0, 0.7 * l.baseRadius) + 1e-9, "canopy " + canopy);
            for (int x = box[0]; x <= box[3]; x++) {
                for (int z = box[2]; z <= box[5]; z++) {
                    boolean any = false;
                    boolean leaf = false;
                    for (int y = box[1]; y <= box[4]; y++) {
                        BlockState s = RootedIsland.treeBlock(l, x, y, z);
                        any |= s != null;
                        leaf |= s != null && isLeaves(s);
                    }
                    if (any && !own(l, x, z)) {
                        bad.append(who(l)).append(": tree off the island at ").append(x).append(',').append(z).append('\n');
                    }
                    if (any && t.lowestAbove(x, z, l.altitude, l.altitude + 80) == Integer.MIN_VALUE) {
                        bad.append(who(l)).append(": tree over no top ground at ").append(x).append(',').append(z)
                                .append(" at ").append((int) Math.hypot(x + 0.5 - trunk[0], z + 0.5 - trunk[1]))
                                .append(" out\n");
                    }
                    if (leaf && Math.hypot(x + 0.5 - trunk[0], z + 0.5 - trunk[1]) > canopy) {
                        bad.append(who(l)).append(": leaf past the canopy at ").append(x).append(',').append(z).append('\n');
                    }
                    if (RootedIsland.stepTop(l, x, z) != Integer.MIN_VALUE && !own(l, x, z)) {
                        bad.append(who(l)).append(": step off the island\n");
                    }
                }
            }
            for (int[] path : RootedIsland.rootPaths(l)) {
                for (int i = 0; i < path.length; i += 2) {
                    if (!own(l, path[i], path[i + 1])) {
                        bad.append(who(l)).append(": path off the island at ").append(path[i]).append(',')
                                .append(path[i + 1]).append('\n');
                    }
                }
            }
            for (int[] c : strandColumns(l)) {
                if (!own(l, c[0], c[1])) {
                    bad.append(who(l)).append(": strand off the island\n");
                }
            }
        }
        assertTrue(bad.length() == 0, bad.toString());
    }

    private static boolean own(IslandLayout l, int x, int z) {
        IslandLayout at = com.skylore.islands.worldgen.IslandLayout.layoutContaining(x, z);
        return at != null && at.cellX == l.cellX && at.cellZ == l.cellZ;
    }

    /** Every column with a strand: under the canopy or on a path. */
    private static List<int[]> strandColumns(IslandLayout l) {
        List<int[]> out = new ArrayList<>();
        Set<Long> done = new HashSet<>();
        int[] sq = RootedIsland.canopySquare(l);
        for (int x = sq[0]; x <= sq[2]; x++) {
            for (int z = sq[1]; z <= sq[3]; z++) {
                if (done.add(com.skylore.islands.worldgen.IslandLayout.packedXZ(x, z)) && RootedIsland.strandLength(l, x, z) > 0) {
                    out.add(new int[] {x, z});
                }
            }
        }
        for (int[] path : RootedIsland.rootPaths(l)) {
            for (int i = 0; i < path.length; i += 2) {
                if (done.add(com.skylore.islands.worldgen.IslandLayout.packedXZ(path[i], path[i + 1]))
                        && RootedIsland.strandLength(l, path[i], path[i + 1]) > 0) {
                    out.add(new int[] {path[i], path[i + 1]});
                }
            }
        }
        return out;
    }

    /**
     * Buttress fins stand over the ground where the root paths leave the trunk: on most paths a column half the trunk's
     * radius out past the flared foot carries at least four logs over its block-level ground.
     */
    @Test
    void buttressFinsStandOverTheGround() {
        StringBuilder bad = new StringBuilder();
        for (IslandLayout l : sample()) {
            Terrain t = terrain(l);
            double[] trunk = RootedIsland.trunk(l);
            int[][] paths = RootedIsland.rootPaths(l);
            int finned = 0;
            int out = (int) Math.round(trunk[2] / 2);
            for (int[] path : paths) {
                int k = out;
                while (2 * k + 1 < path.length && RootedIsland.inFootprint(l, path[2 * k], path[2 * k + 1])) {
                    k++;
                }
                if (2 * k + 1 >= path.length) {
                    continue;
                }
                int x = path[2 * k];
                int z = path[2 * k + 1];
                int ground = t.topBelow(x, z, (int) trunk[5] + 10, (int) trunk[3] - 30);
                int logs = 0;
                for (int y = ground + 1; y <= ground + 16; y++) {
                    logs += isLog(RootedIsland.treeBlock(l, x, y, z)) ? 1 : 0;
                }
                finned += logs >= 4 ? 1 : 0;
            }
            if (finned * 2 < paths.length) {
                bad.append(who(l)).append(": fins on ").append(finned).append(" of ").append(paths.length).append(" paths\n");
            }
        }
        assertTrue(bad.length() == 0, bad.toString());
    }

    /** 5 to 8 paths, each a chain of columns side by side from beside the trunk out to the island's outline. */
    @Test
    void rootsReachTheRim() {
        StringBuilder bad = new StringBuilder();
        for (IslandLayout l : rooted()) {
            int[][] paths = RootedIsland.rootPaths(l);
            if (paths.length < 5 || paths.length > 8) {
                bad.append(who(l)).append(": ").append(paths.length).append(" paths\n");
            }
            double[] trunk = RootedIsland.trunk(l);
            for (int[] path : paths) {
                if (path.length < 2) {
                    bad.append(who(l)).append(": empty path\n");
                    continue;
                }
                if (!besideTrunk(l, path[0], path[1])) {
                    bad.append(who(l)).append(": path starts away from the trunk at ").append(path[0]).append(',')
                            .append(path[1]).append('\n');
                }
                for (int i = 2; i < path.length; i += 2) {
                    if (Math.abs(path[i] - path[i - 2]) + Math.abs(path[i + 1] - path[i - 1]) != 1) {
                        bad.append(who(l)).append(": path broken at ").append(path[i]).append(',').append(path[i + 1])
                                .append('\n');
                        break;
                    }
                    assertTrue(RootedIsland.rootPathAt(l, path[i], path[i + 1]));
                }
                int ex = path[path.length - 2];
                int ez = path[path.length - 1];
                boolean atOutline = !own(l, ex + 1, ez) || !own(l, ex - 1, ez) || !own(l, ex, ez + 1) || !own(l, ex, ez - 1);
                if (!atOutline) {
                    bad.append(who(l)).append(": path ends inside at ").append(ex).append(',').append(ez).append('\n');
                }
                // The outline is the island's own edge, out near its radius, or where another island's columns begin.
                double n = normDist(l, ex, ez);
                boolean neighbour = otherIsland(l, ex + 1, ez) || otherIsland(l, ex - 1, ez) || otherIsland(l, ex, ez + 1)
                        || otherIsland(l, ex, ez - 1);
                if (n < 0.85 && !neighbour) {
                    bad.append(who(l)).append(": path ends at ").append(String.format("%.2f", n)).append(" of the radius, ")
                            .append((int) Math.hypot(ex + 0.5 - trunk[0], ez + 0.5 - trunk[1])).append(" long\n");
                }
            }
        }
        assertTrue(bad.length() == 0, bad.toString());
    }

    private static boolean otherIsland(IslandLayout l, int x, int z) {
        IslandLayout at = com.skylore.islands.worldgen.IslandLayout.layoutContaining(x, z);
        return at != null && !(at.cellX == l.cellX && at.cellZ == l.cellZ);
    }

    private static double normDist(IslandLayout l, int x, int z) {
        double wx = x + com.skylore.islands.worldgen.IslandLayout.warpOffsetX(x, z);
        double wz = z + com.skylore.islands.worldgen.IslandLayout.warpOffsetZ(x, z);
        double dx = wx - l.centerX;
        double dz = wz - l.centerZ;
        return Math.hypot(dx, dz) / Volcano.effectiveRadius(l, Math.atan2(dz, dx));
    }

    private static boolean besideTrunk(IslandLayout l, int x, int z) {
        double[] t = RootedIsland.trunk(l);
        int base = (int) t[3];
        return isLog(RootedIsland.treeBlock(l, x + 1, base, z)) || isLog(RootedIsland.treeBlock(l, x - 1, base, z))
                || isLog(RootedIsland.treeBlock(l, x, base, z + 1)) || isLog(RootedIsland.treeBlock(l, x, base, z - 1));
    }

    /**
     * Strands are 15 to 40 long, and every strand's and rim root's lowest block stays 4 over the bottom of the island's
     * band, which bounds random ticks and the chunk's band.
     */
    @Test
    void strandsInBand() {
        StringBuilder bad = new StringBuilder();
        int strands = 0;
        for (IslandLayout l : sample()) {
            Terrain t = terrain(l);
            int floor = l.altitude - com.skylore.islands.worldgen.IslandLayout.Y_PAD_BELOW + 4;
            List<int[]> columns = strandColumns(l);
            if (columns.size() < 20) {
                bad.append(who(l)).append(": ").append(columns.size()).append(" strands\n");
            }
            for (int[] c : columns) {
                int len = RootedIsland.strandLength(l, c[0], c[1]);
                if (len < 15 || len > 40) {
                    bad.append(who(l)).append(": strand ").append(len).append('\n');
                }
                int lowest = t.lowestAbove(c[0], c[1], l.altitude - 200, l.altitude + 80);
                if (lowest == Integer.MIN_VALUE) {
                    continue;
                }
                strands++;
                int bottom = RootedIsland.rootsBottom(l, c[0], c[1], lowest, TerrainProbe.MIN_Y);
                if (bottom < floor || bottom <= TerrainProbe.MIN_Y) {
                    bad.append(who(l)).append(": strand bottom ").append(bottom).append(" under ").append(floor).append('\n');
                }
            }
        }
        assertTrue(strands > 200, "strands " + strands);
        assertTrue(bad.length() == 0, bad.toString());
    }

    /**
     * Every strand and every root under a path's rim column hangs from island rock, one block under the next: the block
     * it hangs from is solid at block level, and every root block is open air before it goes in.
     */
    @Test
    void rootsHangFromRock() {
        StringBuilder bad = new StringBuilder();
        int rim = 0;
        int hanging = 0;
        for (IslandLayout l : sample()) {
            Terrain t = terrain(l);
            List<int[]> columns = new ArrayList<>(strandColumns(l));
            for (int[] path : RootedIsland.rootPaths(l)) {
                int underRim = 0;
                for (int i = 0; i < path.length; i += 2) {
                    if (RootedIsland.rimRoots(l, path[i], path[i + 1]) > 0) {
                        columns.add(new int[] {path[i], path[i + 1]});
                        if (t.lowestAbove(path[i], path[i + 1], l.altitude - 200, l.altitude + 80) != Integer.MIN_VALUE) {
                            underRim++;
                        }
                    }
                }
                rim += underRim;
                // Each path runs on under the island: its outer quarter has columns with rock to hang roots from.
                if (underRim == 0) {
                    bad.append(who(l)).append(": a path with no roots under its rim\n");
                }
            }
            for (int[] c : columns) {
                int lowest = t.lowestAbove(c[0], c[1], l.altitude - 200, l.altitude + 80);
                if (lowest == Integer.MIN_VALUE) {
                    continue;
                }
                int bottom = RootedIsland.rootsBottom(l, c[0], c[1], lowest, TerrainProbe.MIN_Y);
                // The block it hangs from is rock with rock over it or beside it, not a lone speck.
                boolean held = t.solid(c[0], lowest + 1, c[1]) || t.solid(c[0] + 1, lowest, c[1]) || t.solid(c[0] - 1, lowest, c[1])
                        || t.solid(c[0], lowest, c[1] + 1) || t.solid(c[0], lowest, c[1] - 1);
                if (!held) {
                    bad.append(who(l)).append(": roots hang from a speck at ").append(c[0]).append(',').append(lowest)
                            .append(',').append(c[1]).append('\n');
                }
                for (int y = lowest - 1; y >= bottom; y--) {
                    hanging++;
                    if (t.solid(c[0], y, c[1])) {
                        bad.append(who(l)).append(": root in rock at ").append(c[0]).append(',').append(y).append(',')
                                .append(c[1]).append('\n');
                        break;
                    }
                }
            }
        }
        assertTrue(rim > 50, "rim roots " + rim);
        assertTrue(hanging > 2000, "hanging roots " + hanging);
        assertTrue(bad.length() == 0, bad.toString());
        // A hanging root survives under a mangrove root, which is sturdy underneath.
        assertTrue(Blocks.MANGROVE_ROOTS.defaultBlockState().isFaceSturdy(EmptyBlockGetter.INSTANCE, BlockPos.ZERO,
                Direction.DOWN));
    }

    /**
     * The hollow is open at block level and lit: one cache on its floor, with solid under it; the floor's open blocks have
     * block light from the shroomlight (sky light left out); and the way in through the doorway is open and climbs at
     * most a block at a time from the ground outside, up the steps where the ground falls away.
     */
    @Test
    void hollowLitWithOneCache() {
        StringBuilder bad = new StringBuilder();
        for (IslandLayout l : sample()) {
            Terrain t = terrain(l);
            RootedIsland.Shape s = RootedIsland.shape(l);
            int[] cache = RootedIsland.hollowFloor(l);
            assertTrue(RootedIsland.inHollow(l, cache[0], cache[1] + 1, cache[2]), "cache outside the hollow on " + who(l));
            if (!solidAt(l, t, cache[0], cache[1], cache[2])) {
                bad.append(who(l)).append(": nothing under the cache\n");
            }
            List<int[]> open = new ArrayList<>();
            int span = s.doorEnd + 3;
            for (int x = s.hollowX - span; x <= s.hollowX + span; x++) {
                for (int z = s.hollowZ - span; z <= s.hollowZ + span; z++) {
                    for (int y = s.floorY + 1; y <= s.floorY + RootedIsland.HOLLOW; y++) {
                        if (RootedIsland.inHollow(l, x, y, z)) {
                            open.add(new int[] {x, y, z});
                            if (solidAt(l, t, x, y, z)) {
                                bad.append(who(l)).append(": hollow filled at ").append(x).append(',').append(y).append(',')
                                        .append(z).append('\n');
                            }
                        }
                    }
                }
            }
            assertEquals(RootedIsland.hollowSize(l), open.size(), "hollow and doorway blocks on " + who(l));
            assertEquals(RootedIsland.hollowSize(l) * 3, RootedIsland.hollowBlocks(l).length);
            // Five wide and five high, with a doorway through the trunk's wall.
            assertTrue(RootedIsland.HOLLOW == 5 && 2 * RootedIsland.HOLLOW_HALF + 1 == 5);
            assertTrue(s.doorEnd > RootedIsland.HOLLOW_HALF, "no doorway on " + who(l));
            // Block light from the shroomlight through the open blocks round the hollow.
            Map<Long, Integer> light = new HashMap<>();
            ArrayDeque<int[]> queue = new ArrayDeque<>();
            light.put(BlockPos.asLong(s.hollowX, s.floorY + RootedIsland.HOLLOW + 1, s.hollowZ), 15);
            assertTrue(RootedIsland.treeBlock(l, s.hollowX, s.floorY + RootedIsland.HOLLOW + 1, s.hollowZ).is(Blocks.SHROOMLIGHT));
            queue.add(new int[] {s.hollowX, s.floorY + RootedIsland.HOLLOW + 1, s.hollowZ, 15});
            while (!queue.isEmpty()) {
                int[] p = queue.poll();
                if (p[3] <= 1) {
                    continue;
                }
                for (int[] f : FACES) {
                    int x = p[0] + f[0];
                    int y = p[1] + f[1];
                    int z = p[2] + f[2];
                    long k = BlockPos.asLong(x, y, z);
                    if (Math.abs(x - s.hollowX) > 8 || Math.abs(z - s.hollowZ) > 8 || solidAt(l, t, x, y, z)
                            || light.getOrDefault(k, 0) >= p[3] - 1) {
                        continue;
                    }
                    light.put(k, p[3] - 1);
                    queue.add(new int[] {x, y, z, p[3] - 1});
                }
            }
            for (int[] o : open) {
                if (solidAt(l, t, o[0], o[1] - 1, o[2]) && light.getOrDefault(BlockPos.asLong(o[0], o[1], o[2]), 0) < 1) {
                    bad.append(who(l)).append(": dark floor at ").append(o[0]).append(',').append(o[1]).append(',')
                            .append(o[2]).append('\n');
                }
            }
            // Walk in from outside along the doorway's middle: each column's top a block at most over the last, two open
            // blocks over it.
            int prev = Integer.MIN_VALUE;
            for (int along = s.laneEnd + 1; along >= 0; along--) {
                int x = s.hollowX + along * s.doorX;
                int z = s.hollowZ + along * s.doorZ;
                int top = along <= s.doorEnd ? s.floorY : Math.max(t.topBelow(x, z, s.floorY + 6, s.floorY - 30),
                        RootedIsland.stepTop(l, x, z));
                if (prev != Integer.MIN_VALUE && top > prev + 1) {
                    bad.append(who(l)).append(": a ").append(top - prev).append("-block climb ").append(along)
                            .append(" out\n");
                }
                if (solidAt(l, t, x, top + 1, z) || solidAt(l, t, x, top + 2, z)) {
                    bad.append(who(l)).append(": no headroom ").append(along).append(" out\n");
                }
                if (along > s.doorEnd && RootedIsland.rootOnTop(l, x, z)) {
                    bad.append(who(l)).append(": a root on top in the doorway's lane\n");
                }
                prev = top;
            }
        }
        assertTrue(bad.length() == 0, bad.toString());
        assertEquals("skylore_islands:chests/rooted_cache", SkyCaches.ROOTED_CACHE_LOOT.location().toString());
        assertEquals(5, SkyCaches.KIND_ROOTED);
    }

    /** On every rooted island in the area, no terrain stands in the hollow or its doorway, and its floor is solid. */
    @Test
    void hollowOpenOnEveryIsland() {
        StringBuilder bad = new StringBuilder();
        for (IslandLayout l : rooted()) {
            Terrain t = new Terrain();
            RootedIsland.Shape s = RootedIsland.shape(l);
            int span = s.doorEnd + 3;
            for (int x = s.hollowX - span; x <= s.hollowX + span; x++) {
                for (int z = s.hollowZ - span; z <= s.hollowZ + span; z++) {
                    if (!RootedIsland.inHollow(l, x, s.floorY + 1, z)) {
                        continue;
                    }
                    if (!solidAt(l, t, x, s.floorY, z)) {
                        bad.append(who(l)).append(": open floor at ").append(x).append(',').append(z).append('\n');
                    }
                    for (int y = s.floorY + 1; y <= s.floorY + RootedIsland.HOLLOW; y++) {
                        if (t.solid(x, y, z)) {
                            bad.append(who(l)).append(": hollow filled at ").append(x).append(',').append(y).append(',')
                                    .append(z).append('\n');
                        }
                    }
                }
            }
        }
        assertTrue(bad.length() == 0, bad.toString());
    }

    /** Terrain or a tree block at (x, y, z). */
    private static boolean solidAt(IslandLayout l, Terrain t, int x, int y, int z) {
        return t.solid(x, y, z) || RootedIsland.treeBlock(l, x, y, z) != null;
    }

    @Test
    void lootTableNamesRealItems() throws Exception {
        try (InputStream in = RootedIslandTest.class.getResourceAsStream(
                "/data/skylore_islands/loot_table/chests/rooted_cache.json")) {
            assertNotNull(in);
            JsonObject root = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
            assertEquals("minecraft:chest", root.get("type").getAsString());
            int items = 0;
            for (JsonElement pool : root.getAsJsonArray("pools")) {
                for (JsonElement entry : pool.getAsJsonObject().getAsJsonArray("entries")) {
                    JsonObject e = entry.getAsJsonObject();
                    if (!e.get("type").getAsString().equals("minecraft:item")) {
                        continue;
                    }
                    String name = e.get("name").getAsString();
                    assertTrue(BuiltInRegistries.ITEM.containsKey(ResourceLocation.parse(name)), name);
                    items++;
                }
            }
            assertTrue(items >= 8);
        }
    }

    /**
     * Trees, tall birches, bamboo, huge mushrooms and vegetation mixes (by name, other mods' included) are kept off the
     * canopy's reach near the top, grass and flowers are not; springs and lakes are kept off the whole reach at any height.
     * The reach covers the canopy and ends UNDER_CANOPY_PAD past it.
     */
    @Test
    void noOtherTreesUnderCanopy() {
        for (String id : new String[] {"minecraft:trees_plains", "minecraft:dark_forest_vegetation",
                "minecraft:mangrove_vegetation", "biomesoplenty:trees_maple", "minecraft:birch_tall", "minecraft:bamboo",
                "minecraft:bamboo_light", "minecraft:mushroom_island_vegetation", "biomeswevegone:redwood_trees",
                "biomeswevegone:huge_red_glowshroom"}) {
            assertTrue(IslandType.keptOffCanopy(ResourceLocation.parse(id)), id);
        }
        for (String id : new String[] {"minecraft:patch_grass_plain", "minecraft:flower_default", "skylore_islands:island_decor"}) {
            assertFalse(IslandType.keptOffCanopy(ResourceLocation.parse(id)), id);
        }
        assertFalse(IslandType.keptOffCanopy(null));
        for (String id : new String[] {"minecraft:spring_water", "minecraft:spring_lava", "minecraft:lake_lava_surface",
                "minecraft:lake_lava_underground", "biomesoplenty:spring_water_extra"}) {
            assertTrue(IslandType.keptOffTree(ResourceLocation.parse(id)), id);
        }
        for (String id : new String[] {"minecraft:trees_plains", "minecraft:patch_grass_plain", "minecraft:ore_iron_upper"}) {
            assertFalse(IslandType.keptOffTree(ResourceLocation.parse(id)), id);
        }
        // Wide enough that no vanilla tree's foliage (5 from its trunk at most) meets the canopy's edge.
        assertTrue(RootedIsland.UNDER_CANOPY_PAD >= 6);
        int past = 0;
        for (IslandLayout l : sample()) {
            double[] trunk = RootedIsland.trunk(l);
            double canopy = RootedIsland.canopyRadius(l);
            double reach = canopy + RootedIsland.UNDER_CANOPY_PAD;
            for (int a = 0; a < 32; a++) {
                double angle = a * Math.PI / 16;
                for (double d = 0; d <= reach + 4; d += 0.5) {
                    int x = (int) Math.floor(trunk[0] + d * Math.cos(angle));
                    int z = (int) Math.floor(trunk[1] + d * Math.sin(angle));
                    double r = Math.hypot(x + 0.5 - trunk[0], z + 0.5 - trunk[1]);
                    boolean mine = own(l, x, z);
                    if (r <= reach) {
                        // The whole reach, whoever owns the column: a canopy this wide passes an irregular island's
                        // outline, and another island's trees and springs there would meet the leaves.
                        assertTrue(IslandType.underCanopyAt(x, z), "not under the canopy at " + r + " on " + who(l));
                        if (!mine) {
                            past++;
                        }
                    } else if (r > reach + 1 && mine) {
                        assertFalse(IslandType.underCanopyAt(x, z), "under the canopy at " + r + " on " + who(l));
                    }
                    if (mine && r <= canopy) {
                        // Trees are kept off near the top only: the caves and the underside keep their plants.
                        int top = l.altitude + (int) Math.floor(RootedIsland.designedTop(l, x, z));
                        assertTrue(IslandType.underCanopyAt(x, top + 1, z), "surface not under the canopy on " + who(l));
                        assertTrue(IslandType.underCanopyAt(x, top - RootedIsland.UNDER_CANOPY_DEPTH + 1, z));
                        assertFalse(IslandType.underCanopyAt(x, top - RootedIsland.UNDER_CANOPY_DEPTH - 2, z),
                                "deep under the canopy on " + who(l));
                    }
                }
            }
        }
        assertTrue(past > 0, "no canopy reaches past an outline");
        // Ordinary islands have no canopy.
        IslandLayout plain = TerrainProbe.findLayout(i -> !i.mega && IslandType.of(i) == IslandType.NONE && i.baseRadius > 60, 20);
        long[] c = com.skylore.islands.worldgen.IslandLayout.unwarp(plain.centerX, plain.centerZ);
        assertFalse(IslandType.underCanopyAt((int) c[0], (int) c[1]));
    }

    /**
     * Placed tree features ask {@link IslandType#keepsTreesOff} once per position: with a rooted island near the
     * feature's chunk it answers as the canopy keep-off or the typed treeless columns did when asked one after the
     * other, and without one it answers as the treeless columns alone. Wherever a block is under a canopy, a rooted
     * island is near every chunk a feature placing there can start in, so leaving the canopy out keeps nothing off
     * that was kept off before.
     * Walked over the sample's canopy reach and over every column of a mesa, near the top and deep under it.
     */
    @Test
    void treeKeepOffMatchesBothAnswers() {
        int under = 0;
        int treeless = 0;
        List<IslandLayout> islands = new ArrayList<>(sample());
        islands.add(TerrainProbe.findLayout(IslandType::isMesa, 40));
        for (IslandLayout l : islands) {
            long[] c = com.skylore.islands.worldgen.IslandLayout.unwarp(l.centerX, l.centerZ);
            int reach = (int) (l.baseRadius * com.skylore.islands.worldgen.IslandLayout.MAX_SHAPE_SCALE) + 20;
            for (int x = (int) c[0] - reach; x <= c[0] + reach; x += 3) {
                for (int z = (int) c[1] - reach; z <= c[1] + reach; z += 3) {
                    for (int y = l.altitude - 40; y <= l.altitude + 40; y += 20) {
                        boolean canopy = IslandType.underCanopyAt(x, y, z);
                        boolean bare = IslandType.treelessAt(x, z);
                        assertEquals(canopy || bare, IslandType.keepsTreesOff(x, y, z, true), x + "," + y + "," + z);
                        assertEquals(bare, IslandType.keepsTreesOff(x, y, z, false), x + "," + y + "," + z);
                        if (canopy) {
                            under++;
                            // Every chunk a feature can start in and still place here, its positions spreading up to
                            // NEAR_CHUNK_PAD past it.
                            int pad = IslandType.NEAR_CHUNK_PAD;
                            for (int ox = Math.floorDiv(x - 15 - pad, 16) + 1; ox <= Math.floorDiv(x + pad, 16); ox++) {
                                for (int oz = Math.floorDiv(z - 15 - pad, 16) + 1; oz <= Math.floorDiv(z + pad, 16); oz++) {
                                    assertTrue((IslandType.typesNearChunk(ox, oz) & 1 << IslandType.ROOTED) != 0,
                                            "canopy at " + x + "," + z + " with no rooted island near chunk " + ox + ","
                                                    + oz);
                                }
                            }
                        }
                        if (bare) {
                            treeless++;
                        }
                    }
                }
            }
        }
        assertTrue(under > 100, "under a canopy " + under);
        assertTrue(treeless > 100, "treeless " + treeless);
    }

    /**
     * Past the island's outline, trees and vegetation are kept off every column within UNDER_CANOPY_PAD of the tree's
     * columns, from TALL_TREE under the lowest leaf up to the tree's top, where a tree grown there could reach the
     * leaves; under that, and away from the tree, a neighbour's caves and underside keep their plants. Walked over the
     * test area and over the game's default spacing. In both, the columns past the outline near a tree are void, islets
     * and satellites: another island's body stays 16 or more past the canopy's radius. The keep-off asks only whether a
     * column is the rooted island's own, so another island's column is treated as these are.
     */
    @Test
    void keptOffPastTheOutlineOnlyWhereATreeCouldReach() {
        StringBuilder bad = new StringBuilder();
        int[] n = new int[3];
        walkPastTheOutline(rooted(), bad, n);
        assertTrue(bad.length() == 0, bad.toString());
        assertTrue(n[0] > 0 && n[1] > 0 && n[2] > 0, "past the outline: " + n[0] + " near, " + n[2] + " away");

        SkyloreConfig.setTestOverride(384, 20, 260, 45, 170);
        List<IslandLayout> close = new ArrayList<>();
        for (int cx = -NEIGHBOUR_HALF; cx < NEIGHBOUR_HALF; cx++) {
            for (int cz = -NEIGHBOUR_HALF; cz < NEIGHBOUR_HALF; cz++) {
                IslandLayout l = TerrainProbe.layoutOfCell(cx, cz);
                if (l != null && l.archetype >= 0 && IslandType.isRooted(l)) {
                    close.add(l);
                }
            }
        }
        n = new int[3];
        walkPastTheOutline(close, bad, n);
        assertTrue(bad.length() == 0, bad.toString());
        assertTrue(n[0] > 0 && n[1] > 0 && n[2] > 0, "past the outline at the default spacing: " + n[0] + " near on "
                + close.size() + " rooted islands");
    }

    /** Cells each way walked for rooted islands at the game's default spacing. */
    private static final int NEIGHBOUR_HALF = 40;

    /**
     * Walks the columns past each island's outline round its tree; counts into {@code n} the columns near the tree, the
     * heights under the leaves checked there and the columns away from it.
     */
    private static void walkPastTheOutline(List<IslandLayout> islands, StringBuilder bad, int[] n) {
        int pad = RootedIsland.UNDER_CANOPY_PAD;
        for (IslandLayout l : islands) {
            RootedIsland.Shape s = RootedIsland.shape(l);
            int[] box = RootedIsland.treeBox(l);
            int low = s.lowLeafY;
            assertTrue(low > box[1] && low <= box[4], "lowest leaf " + low + " on " + who(l));
            List<IslandLayout> others = new ArrayList<>();
            for (IslandLayout r : islands) {
                if (r != l && Math.abs(r.centerX - l.centerX) < 400 && Math.abs(r.centerZ - l.centerZ) < 400) {
                    others.add(r);
                }
            }
            // The tree's columns, read from its blocks chunk by chunk, on a grid round its box.
            int edge = 2 * pad + 6;
            int gx = box[0] - edge;
            int gz = box[2] - edge;
            int gw = box[3] - box[0] + 1 + 2 * edge;
            int gd = box[5] - box[2] + 1 + 2 * edge;
            boolean[] treeColumns = new boolean[gw * gd];
            for (int cx = box[0] >> 4; cx <= box[3] >> 4; cx++) {
                for (int cz = box[2] >> 4; cz <= box[5] >> 4; cz++) {
                    int[] blocks = RootedIsland.treeInChunk(l, cx, cz);
                    for (int i = 0; i < blocks.length; i += 4) {
                        treeColumns[(blocks[i + 2] - gz) * gw + blocks[i] - gx] = true;
                    }
                }
            }
            for (int x = box[0] - pad - 3; x <= box[3] + pad + 3; x++) {
                for (int z = box[2] - pad - 3; z <= box[5] + pad + 3; z++) {
                    if (own(l, x, z) || otherRootedHolds(l, x, z)) {
                        continue;
                    }
                    double nearest = Double.MAX_VALUE;
                    for (int dx = -pad - 2; dx <= pad + 2; dx++) {
                        for (int dz = -pad - 2; dz <= pad + 2; dz++) {
                            if (treeColumns[(z + dz - gz) * gw + x + dx - gx]) {
                                nearest = Math.min(nearest, Math.hypot(dx, dz));
                            }
                        }
                    }
                    if (nearest <= pad) {
                        n[0]++;
                        // A tree grown here, up to TALL_TREE tall, could reach the leaves: kept off.
                        for (int y : new int[] {low - RootedIsland.TALL_TREE, low - 20, low, box[4]}) {
                            if (!IslandType.underCanopyAt(x, y, z)) {
                                bad.append(who(l)).append(": a tree may grow into the leaves at ").append(x).append(',')
                                        .append(y).append(',').append(z).append('\n');
                            }
                        }
                        // Well under the leaves, in a neighbour's cave or under its underside: its plants stay.
                        for (int y : new int[] {low - RootedIsland.TALL_TREE - 10, low - RootedIsland.TALL_TREE - 60}) {
                            n[1]++;
                            if (IslandType.underCanopyAt(x, y, z) && !otherTreeReaches(others, x, y, z)) {
                                bad.append(who(l)).append(": kept off well under the leaves at ").append(x).append(',')
                                        .append(y).append(',').append(z).append('\n');
                            }
                        }
                        assertTrue(IslandType.underCanopyAt(x, z), "spring allowed near the tree on " + who(l));
                    } else if (nearest > pad + 1.5) {
                        n[2]++;
                        if (IslandType.underCanopyAt(x, low, z) && !otherTreeReaches(others, x, low, z)) {
                            bad.append(who(l)).append(": kept off away from the tree at ").append(x).append(',')
                                    .append(z).append('\n');
                        }
                    }
                }
            }
        }
    }

    /** True when the tree of one of {@code others}, rooted islands, could be reached from (x, y, z). */
    private static boolean otherTreeReaches(List<IslandLayout> others, int x, int y, int z) {
        for (IslandLayout r : others) {
            if (RootedIsland.reachesTree(r, x, y, z)) {
                return true;
            }
        }
        return false;
    }

    /** True when column (x, z) is held by a rooted island other than {@code l}, which keeps its own canopy. */
    private static boolean otherRootedHolds(IslandLayout l, int x, int z) {
        IslandLayout at = com.skylore.islands.worldgen.IslandLayout.layoutContaining(x, z);
        return at != null && !(at.cellX == l.cellX && at.cellZ == l.cellZ) && IslandType.of(at) == IslandType.ROOTED;
    }

    /** The tree takes air, snow layers, leaves and plants of any mod only: never fluid, solid blocks or blocks with contents. */
    @Test
    void treeReplacesOnlyOpenOrPlants() {
        for (BlockState s : new BlockState[] {Blocks.AIR.defaultBlockState(), Blocks.SNOW.defaultBlockState(),
                Blocks.OAK_LEAVES.defaultBlockState(), Blocks.SHORT_GRASS.defaultBlockState(), Blocks.POPPY.defaultBlockState(),
                Blocks.TALL_GRASS.defaultBlockState(), Blocks.OAK_SAPLING.defaultBlockState(), Blocks.FERN.defaultBlockState(),
                // Plants told by what they are, not by name, as another mod's would be: no body, a bush, replaceable.
                Blocks.SUGAR_CANE.defaultBlockState(), Blocks.SWEET_BERRY_BUSH.defaultBlockState(),
                Blocks.GLOW_LICHEN.defaultBlockState(), Blocks.COBWEB.defaultBlockState(), Blocks.BIRCH_LEAVES.defaultBlockState()}) {
            assertTrue(RootedIsland.treeReplaces(s), s.toString());
        }
        for (BlockState s : new BlockState[] {Blocks.WATER.defaultBlockState(), Blocks.LAVA.defaultBlockState(),
                Blocks.STONE.defaultBlockState(), Blocks.DIRT.defaultBlockState(), Blocks.GRASS_BLOCK.defaultBlockState(),
                Blocks.OAK_LOG.defaultBlockState(), Blocks.CHEST.defaultBlockState(), Blocks.SEAGRASS.defaultBlockState(),
                Blocks.SNOW_BLOCK.defaultBlockState(), Blocks.BEE_NEST.defaultBlockState(), Blocks.CACTUS.defaultBlockState(),
                Blocks.OAK_SIGN.defaultBlockState(), Blocks.BAMBOO.defaultBlockState(), Blocks.MUSHROOM_STEM.defaultBlockState(),
                Blocks.OAK_LEAVES.defaultBlockState().setValue(net.minecraft.world.level.block.LeavesBlock.WATERLOGGED, true)}) {
            assertFalse(RootedIsland.treeReplaces(s), s.toString());
        }
    }

    /**
     * Paint is a pure function of the layout and the block: the same in any order and from a fresh layout object. Moss and
     * rooted dirt lie under the canopy, rooted dirt on every path's top block, nothing past the canopy off the paths.
     */
    @Test
    void paintIsPerBlock() {
        int moss = 0;
        int dirt = 0;
        for (IslandLayout l : sample()) {
            double[] trunk = RootedIsland.trunk(l);
            double canopy = RootedIsland.canopyRadius(l);
            int y = l.altitude + 40;
            Map<Long, BlockState> forward = new HashMap<>();
            int r = (int) canopy + 6;
            int cx = (int) Math.floor(trunk[0]);
            int cz = (int) Math.floor(trunk[1]);
            for (int x = cx - r; x <= cx + r; x++) {
                for (int z = cz - r; z <= cz + r; z++) {
                    for (int depth = 0; depth < RootedIsland.TOP_LAYERS; depth++) {
                        BlockState s = RootedIsland.blockFor(l, x, y - depth, z, depth);
                        if (s != null) {
                            forward.put(BlockPos.asLong(x, y - depth, z), s);
                            moss += s.is(Blocks.MOSS_BLOCK) ? 1 : 0;
                            dirt += s.is(Blocks.ROOTED_DIRT) ? 1 : 0;
                        }
                        boolean path = RootedIsland.rootPathAt(l, x, z);
                        if (path && depth == 0) {
                            assertTrue(s != null && s.is(Blocks.ROOTED_DIRT), "path top not rooted dirt on " + who(l));
                        }
                        if (!path && Math.hypot(x + 0.5 - trunk[0], z + 0.5 - trunk[1]) > canopy) {
                            assertEquals(null, s, "paint past the canopy on " + who(l));
                        }
                    }
                }
            }
            IslandLayout fresh = com.skylore.islands.worldgen.IslandLayout.layoutForCell(l.cellX, l.cellZ,
                    SkyloreConfig.cellSize(), SkyloreConfig.minIslandAltitude(), SkyloreConfig.maxIslandAltitude(),
                    SkyloreConfig.minIslandRadius(), SkyloreConfig.maxIslandRadius());
            fresh.typeShape = null;
            Map<Long, BlockState> backward = new HashMap<>();
            for (int x = cx + r; x >= cx - r; x--) {
                for (int z = cz + r; z >= cz - r; z--) {
                    for (int depth = RootedIsland.TOP_LAYERS - 1; depth >= 0; depth--) {
                        BlockState s = RootedIsland.blockFor(fresh, x, y - depth, z, depth);
                        if (s != null) {
                            backward.put(BlockPos.asLong(x, y - depth, z), s);
                        }
                    }
                }
            }
            assertEquals(forward, backward, who(l));
        }
        assertTrue(moss > 1000, "moss " + moss);
        assertTrue(dirt > 1000, "rooted dirt " + dirt);
    }

    /** Shape build cost per island, for the record. */
    @Test
    void shapeBuildCost() {
        List<IslandLayout> all = rooted();
        long worst = 0;
        long total = 0;
        int blocks = 0;
        long mostBytes = 0;
        long allBytes = 0;
        for (IslandLayout l : all) {
            l.typeShape = null;
        }
        RootedIsland.forgetShapes();
        for (IslandLayout l : all) {
            long start = System.nanoTime();
            RootedIsland.treeBox(l);
            long took = System.nanoTime() - start;
            worst = Math.max(worst, took);
            total += took;
            blocks = Math.max(blocks, RootedIsland.shape(l).blocks);
            long bytes = RootedIsland.shape(l).retainedBytes();
            mostBytes = Math.max(mostBytes, bytes);
            allBytes += bytes;
        }
        System.out.printf("rooted shapes: %d islands, mean %.2f ms, worst %.2f ms, most tree blocks %d, kept mean %d KiB,"
                + " most %d KiB%n", all.size(), total / 1e6 / all.size(), worst / 1e6, blocks,
                allBytes / all.size() / 1024, mostBytes / 1024);
        // Up to 256 shapes are kept, so each stays small.
        assertTrue(mostBytes <= 512 * 1024, "kept shape " + mostBytes + " bytes");
        // The decoration's pure work over every chunk of the canopy and the paths (not the chunk reads it also does).
        long decor = 0;
        long decorWorst = 0;
        long sink = 0;
        for (IslandLayout l : all) {
            long start = System.nanoTime();
            int[] sq = RootedIsland.canopySquare(l);
            Set<Long> chunks = new HashSet<>();
            for (int cx = sq[0] >> 4; cx <= sq[2] >> 4; cx++) {
                for (int cz = sq[1] >> 4; cz <= sq[3] >> 4; cz++) {
                    chunks.add(com.skylore.islands.worldgen.IslandLayout.packedXZ(cx, cz));
                }
            }
            for (int[] path : RootedIsland.rootPaths(l)) {
                for (int i = 0; i < path.length; i += 2) {
                    chunks.add(com.skylore.islands.worldgen.IslandLayout.packedXZ(path[i] >> 4, path[i + 1] >> 4));
                }
            }
            for (long key : chunks) {
                int cx = (int) (key >> 32);
                int cz = (int) key;
                sink += RootedIsland.treeInChunk(l, cx, cz).length + RootedIsland.pathsInChunk(l, cx, cz).length
                        + RootedIsland.hollowBlocks(l).length + RootedIsland.stepColumns(l).length;
                for (int x = Math.max(sq[0], cx << 4); x <= Math.min(sq[2], (cx << 4) + 15); x++) {
                    for (int z = Math.max(sq[1], cz << 4); z <= Math.min(sq[3], (cz << 4) + 15); z++) {
                        sink += RootedIsland.strandLength(l, x, z) + RootedIsland.rimRoots(l, x, z);
                    }
                }
            }
            long took = System.nanoTime() - start;
            decor += took;
            decorWorst = Math.max(decorWorst, took);
        }
        System.out.printf("rooted decoration (pure part, whole island): mean %.2f ms, worst %.2f ms (%d)%n",
                decor / 1e6 / all.size(), decorWorst / 1e6, sink % 2);
    }
}
