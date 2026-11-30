package com.skylore.islands.worldgen;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.skylore.islands.config.SkyloreConfig;
import com.skylore.islands.worldgen.density.CellularIslandDensityFunction.IslandLayout;
import com.skylore.islands.worldgen.density.CellularIslandDensityFunction.WaterColumn;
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
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Cascade islands read against the blocks the game builds: {@link RiverTest#game} (the interpolated terrain with the
 * floor patches, cleared air and water noise fill puts in), memoised per island over a box round its waterworks.
 */
class CascadeIslandTest {
    private static final int HALF = 100;
    /** Cascade islands the block-level tests walk. */
    private static final int SAMPLE = 10;
    private static final int[][] SIDES = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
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

    private static List<IslandLayout> allCache;

    /** Every cascade island in the test area, found once. */
    private static List<IslandLayout> all() {
        if (allCache == null) {
            List<IslandLayout> out = new ArrayList<>();
            for (int cx = -HALF; cx < HALF; cx++) {
                for (int cz = -HALF; cz < HALF; cz++) {
                    IslandLayout l = TerrainProbe.layoutOfCell(cx, cz);
                    if (l != null && IslandType.isCascade(l)) {
                        out.add(l);
                    }
                }
            }
            allCache = out;
        }
        return allCache;
    }

    private static List<IslandLayout> sampleCache;

    /** The cascade islands the block-level tests walk: spread over the radius range, smallest and largest included. */
    private static List<IslandLayout> sample() {
        if (sampleCache == null) {
            List<IslandLayout> sorted = new ArrayList<>(all());
            sorted.sort((a, b) -> Integer.compare(a.baseRadius, b.baseRadius));
            List<IslandLayout> out = new ArrayList<>();
            for (int i = 0; i < SAMPLE && i < sorted.size(); i++) {
                out.add(sorted.get(i * (sorted.size() - 1) / Math.max(1, SAMPLE - 1)));
            }
            assertTrue(out.size() >= SAMPLE, "cascade islands in the test area: " + sorted.size());
            sampleCache = out;
        }
        return sampleCache;
    }

    private static String who(IslandLayout l) {
        CascadeIsland.Shape s = CascadeIsland.shape(l);
        return "cell " + l.cellX + "," + l.cellZ + " radius " + l.baseRadius + " axis " + s.ax + "," + s.az + " face "
                + s.face;
    }

    // ---- the game's blocks round one island's waterworks, worked out once ----------------------------------------

    /** {@link RiverTest#game} over a box of (along, across, y), filled chunk by chunk so each chunk is prepared once. */
    static final class Box {
        final IslandLayout l;
        final CascadeIsland.Shape s;
        final int minX;
        final int minZ;
        final int minY;
        final int sizeX;
        final int sizeZ;
        final int sizeY;
        private final byte[] blocks;

        Box(IslandLayout l, int minAlong, int maxAlong, int halfAcross, int minY, int maxY) {
            this.l = l;
            s = CascadeIsland.shape(l);
            int x0 = Math.min(s.x(minAlong, -halfAcross), s.x(maxAlong, halfAcross));
            int x1 = Math.max(s.x(minAlong, -halfAcross), s.x(maxAlong, halfAcross));
            int z0 = Math.min(s.z(minAlong, -halfAcross), s.z(maxAlong, halfAcross));
            int z1 = Math.max(s.z(minAlong, -halfAcross), s.z(maxAlong, halfAcross));
            minX = x0;
            minZ = z0;
            sizeX = x1 - x0 + 1;
            sizeZ = z1 - z0 + 1;
            this.minY = minY;
            sizeY = maxY - minY + 1;
            blocks = new byte[sizeX * sizeZ * sizeY];
            for (int cx = x0 >> 4; cx <= x1 >> 4; cx++) {
                for (int cz = z0 >> 4; cz <= z1 >> 4; cz++) {
                    for (int x = Math.max(x0, cx << 4); x <= Math.min(x1, (cx << 4) + 15); x++) {
                        for (int z = Math.max(z0, cz << 4); z <= Math.min(z1, (cz << 4) + 15); z++) {
                            for (int y = minY; y <= maxY; y++) {
                                blocks[index(x, y, z)] = (byte) RiverTest.game(x, y, z);
                            }
                        }
                    }
                }
            }
        }

        /** The box round the waterworks and the room, from a few blocks under the pool to over the lake. */
        static Box of(IslandLayout l) {
            CascadeIsland.Shape s = CascadeIsland.shape(l);
            int half = Math.max(s.maxAcross, s.shelfHalf) + 6;
            return new Box(l, Math.min(s.minAlong, s.face - CascadeIsland.ROOM_DEPTH - 4) - 3, s.maxAlong + 8, half,
                    s.poolY - 30, s.lakeY + 12);
        }

        boolean inside(int x, int y, int z) {
            return x >= minX && x < minX + sizeX && z >= minZ && z < minZ + sizeZ && y >= minY && y < minY + sizeY;
        }

        int index(int x, int y, int z) {
            return ((x - minX) * sizeZ + (z - minZ)) * sizeY + (y - minY);
        }

        /** The game's block at (x, y, z): from the box inside it, worked out afresh outside. */
        int at(int x, int y, int z) {
            return inside(x, y, z) ? blocks[index(x, y, z)] : RiverTest.game(x, y, z);
        }

        int atA(int along, int across, int y) {
            return at(s.x(along, across), y, s.z(along, across));
        }
    }

    private static final Map<Long, Box> BOXES = new HashMap<>();

    private static Box box(IslandLayout l) {
        return BOXES.computeIfAbsent(((long) l.cellX << 32) ^ (l.cellZ & 0xFFFFFFFFL), k -> Box.of(l));
    }

    /** Every (along, across) of the shape's water and rim columns, by part. */
    private static List<int[]> columns(CascadeIsland.Shape s, int... parts) {
        List<int[]> out = new ArrayList<>();
        for (int along = s.minAlong; along <= s.maxAlong; along++) {
            for (int across = -s.maxAcross; across <= s.maxAcross; across++) {
                int part = s.part(along, across);
                for (int p : parts) {
                    if (part == p) {
                        out.add(new int[] {along, across, part});
                    }
                }
            }
        }
        return out;
    }

    private static final int[] WET = {CascadeIsland.LAKE, FallWorks.NOTCH, FallWorks.FALL, FallWorks.POOL};
    private static final int[] ALL_PARTS = {CascadeIsland.LAKE, CascadeIsland.BANK, FallWorks.NOTCH,
            FallWorks.NOTCH_SIDE, FallWorks.FALL, FallWorks.POOL, FallWorks.POOL_RIM};

    // ---- shape ---------------------------------------------------------------------------------------------------

    /** Every cascade island's shape fits, and its pool lies 30 to 60 under its lake, at or over the lowest altitude. */
    @Test
    void fallDropsThirtyToSixty() {
        assertTrue(all().size() >= SAMPLE, "cascade islands " + all().size());
        int lowest = Integer.MAX_VALUE;
        int highest = Integer.MIN_VALUE;
        for (IslandLayout l : all()) {
            CascadeIsland.Shape s = CascadeIsland.shape(l);
            assertTrue(s.valid, "shape doesn't fit on " + who(l));
            int drop = s.lakeY - s.poolY;
            assertTrue(drop >= 30 && drop <= 60, "drop " + drop + " on " + who(l));
            assertTrue(s.poolY >= SkyloreConfig.minIslandAltitude(), "pool at " + s.poolY + " on " + who(l));
            assertTrue(s.lakeY + 4 <= 304, "lake at " + s.lakeY + " on " + who(l));
            lowest = Math.min(lowest, drop);
            highest = Math.max(highest, drop);
        }
        assertTrue(highest - lowest >= 15, "drops " + lowest + " to " + highest);
    }

    /**
     * Every lake, bank, notch, fall, pool, rim and room column is on the island's own columns, and every water and rim
     * column has island columns on all four sides (noise fill lays a water column's patch only there).
     */
    @Test
    void waterworksOnIslandColumns() {
        for (IslandLayout l : all()) {
            CascadeIsland.Shape s = CascadeIsland.shape(l);
            for (int[] c : columns(s, ALL_PARTS)) {
                int x = s.x(c[0], c[1]);
                int z = s.z(c[0], c[1]);
                String at = who(l) + " part " + c[2] + " at " + x + "," + z;
                assertTrue(HoneycombIsland.ownColumn(l, x, z), at);
                for (int[] d : SIDES) {
                    assertNotNull(com.skylore.islands.worldgen.IslandLayout.layoutContaining(x + d[0], z + d[1]), at);
                }
            }
            for (int along = s.face - CascadeIsland.ROOM_DEPTH + 1; along <= s.face; along++) {
                for (int across = -CascadeIsland.ROOM_HALF; across <= CascadeIsland.ROOM_HALF; across++) {
                    assertTrue(HoneycombIsland.ownColumn(l, s.x(along, across), s.z(along, across)), who(l) + " room");
                }
            }
        }
    }

    /**
     * Every water, bank and rim column's floor patch stands on rock: the block just under it is stone in the game, so no
     * patch hangs as a lip off the shelf's or the island's edge. Over every cascade island in the area.
     */
    @Test
    void patchesStandOnRock() {
        int checked = 0;
        for (IslandLayout l : all()) {
            CascadeIsland.Shape s = CascadeIsland.shape(l);
            for (int[] c : columns(s, ALL_PARTS)) {
                int x = s.x(c[0], c[1]);
                int z = s.z(c[0], c[1]);
                WaterColumn w = CascadeIsland.waterColumn(l, x, z);
                assertEquals(RiverTest.STONE, RiverTest.game(x, w.floorBottomY, z), "patch over air at " + x + ","
                        + w.floorBottomY + "," + z + " part " + c[2] + " on " + who(l));
                checked++;
            }
        }
        assertTrue(checked > 100 * all().size(), "columns " + checked);
    }

    /**
     * Every pool water block (the fall's foot included) has water or stone on all four sides at the pool's level, and
     * every lake and notch water block at the lake's level (the notch's last row meets the fall's spill, which is water).
     */
    @Test
    void poolRimAllRound() {
        for (IslandLayout l : sample()) {
            Box b = box(l);
            CascadeIsland.Shape s = b.s;
            checkRim(b, columns(s, FallWorks.POOL, FallWorks.FALL), s.poolY);
            checkRim(b, columns(s, CascadeIsland.LAKE, FallWorks.NOTCH), s.lakeY);
        }
    }

    private static void checkRim(Box b, List<int[]> wet, int y) {
        CascadeIsland.Shape s = b.s;
        assertTrue(wet.size() > 20, "water columns " + wet.size() + " on " + who(b.l));
        for (int[] c : wet) {
            int x = s.x(c[0], c[1]);
            int z = s.z(c[0], c[1]);
            assertEquals(RiverTest.SOURCE, b.at(x, y, z), "no source at " + x + "," + y + "," + z + " on " + who(b.l));
            for (int[] d : SIDES) {
                int g = b.at(x + d[0], y, z + d[1]);
                assertTrue(RiverTest.water(g) || g == RiverTest.STONE, "water beside air at " + (x + d[0]) + "," + y + ","
                        + (z + d[1]) + " on " + who(b.l));
            }
        }
    }

    private static int simAt(Box b, int x, int y, int z) {
        return switch (b.at(x, y, z)) {
            case RiverTest.STONE -> FluidSim.SOLID;
            case RiverTest.SOURCE -> FluidSim.SOURCE;
            case RiverTest.SPILL -> FluidSim.flowing(7, false);
            case RiverTest.FALL -> FluidSim.flowing(8, true);
            default -> FluidSim.AIR;
        };
    }

    /**
     * Vanilla water ticks (FluidSim) over the game's blocks settle with no block wet that wasn't, and every placed
     * flowing cell (the spill and the falling water) is already what a tick makes of it: the fall keeps flowing. The
     * only water in the box is in the lake, the notch, the fall and the pool.
     */
    @Test
    void waterContained() {
        for (IslandLayout l : sample()) {
            Box b = box(l);
            CascadeIsland.Shape s = b.s;
            Set<Long> waterworks = new HashSet<>();
            for (int[] c : columns(s, WET)) {
                waterworks.add(colKey(s.x(c[0], c[1]), s.z(c[0], c[1])));
            }
            for (int x = b.minX; x < b.minX + b.sizeX; x++) {
                for (int z = b.minZ; z < b.minZ + b.sizeZ; z++) {
                    if (waterworks.contains(colKey(x, z))) {
                        continue;
                    }
                    for (int y = b.minY; y < b.minY + b.sizeY; y++) {
                        assertFalse(RiverTest.water(b.at(x, y, z)), "water off the waterworks at " + x + "," + y + "," + z
                                + " on " + who(l));
                    }
                }
            }
            FluidSim sim = new FluidSim((x, y, z) -> simAt(b, x, y, z));
            List<int[]> start = new ArrayList<>();
            for (int[] c : columns(s, WET)) {
                int x = s.x(c[0], c[1]);
                int z = s.z(c[0], c[1]);
                WaterColumn w = CascadeIsland.waterColumn(l, x, z);
                for (int y = w.seabedY + 1; y <= Math.max(w.waterLevel, w.spillY); y++) {
                    start.add(new int[] {x, y, z});
                }
            }
            FluidSim.Problem p = sim.run(start, 2_000_000);
            assertNull(p, () -> p + " on " + who(l));
            for (int across = -FallWorks.NOTCH_HALF; across <= FallWorks.NOTCH_HALF; across++) {
                int x = s.x(s.face + 1, across);
                int z = s.z(s.face + 1, across);
                assertEquals(FluidSim.flowing(7, false), sim.get(x, s.lakeY, z), "spill at " + x + "," + z);
                for (int y = s.poolY + 1; y < s.lakeY; y++) {
                    assertEquals(FluidSim.flowing(8, true), sim.get(x, y, z), "fall at " + x + "," + y + "," + z);
                }
            }
        }
    }

    private static long colKey(int x, int z) {
        return ((long) x << 32) ^ (z & 0xFFFFFFFFL);
    }

    /**
     * {@link CascadeIsland#isFallBlock} holds over the fall's three columns from the pool's level plus one to the
     * lake's level, and nowhere else: not a column aside, not at the pool's level or over the lake's, and not on any
     * other island.
     */
    /**
     * No carver cuts the waterworks: every fall block from the pool up to the spill, every water block of the lake, the
     * notch and the pool, the shell under and round them down to their floor patches (the banks and rims included), the
     * rock behind the fall from the room's floor up to the lake, and the room the lights see. Away from all of it, under
     * the island's middle, carvers still cut.
     */
    @Test
    void carversKeepOutOfTheWaterworks() {
        StringBuilder bad = new StringBuilder();
        int checked = 0;
        for (IslandLayout l : sample()) {
            CascadeIsland.Shape s = CascadeIsland.shape(l);
            for (int along = s.minAlong; along <= s.maxAlong; along++) {
                for (int across = -s.maxAcross; across <= s.maxAcross; across++) {
                    int x = s.x(along, across);
                    int z = s.z(along, across);
                    WaterColumn w = CascadeIsland.waterColumn(l, x, z);
                    if (w == null) {
                        continue;
                    }
                    int top = Math.max(Math.max(w.seabedY, w.waterLevel), w.spillY);
                    for (int y = w.floorBottomY + 1; y <= top; y++) {
                        checked++;
                        if (!IslandWater.shouldSkipCarver(x, y, z)) {
                            bad.append(who(l)).append(": carver may cut part ").append(s.part(along, across)).append(" at ")
                                    .append(x).append(',').append(y).append(',').append(z).append('\n');
                        }
                    }
                }
            }
            for (int across = -FallWorks.NOTCH_HALF; across <= FallWorks.NOTCH_HALF; across++) {
                int fx = s.x(s.face + 1, across);
                int fz = s.z(s.face + 1, across);
                for (int y = s.poolY + 1; y <= s.lakeY; y++) {
                    checked++;
                    if (!IslandWater.shouldSkipCarver(fx, y, fz)) {
                        bad.append(who(l)).append(": carver may cut the fall at ").append(fx).append(',').append(y)
                                .append(',').append(fz).append('\n');
                    }
                }
                for (int along = s.face - 3; along <= s.face; along++) {
                    int x = s.x(along, across);
                    int z = s.z(along, across);
                    for (int y = s.floorY(); y <= s.lakeY; y++) {
                        checked++;
                        if (!IslandWater.shouldSkipCarver(x, y, z)) {
                            bad.append(who(l)).append(": carver may cut the rock behind the fall at ").append(x).append(',')
                                    .append(y).append(',').append(z).append('\n');
                        }
                    }
                }
            }
            for (int along = s.face - CascadeIsland.ROOM_DEPTH + 1; along <= s.face; along++) {
                for (int across = -CascadeIsland.ROOM_HALF; across <= CascadeIsland.ROOM_HALF; across++) {
                    int x = s.x(along, across);
                    int z = s.z(along, across);
                    for (int y = s.floorY() - 1; y <= s.floorY() + CascadeIsland.ROOM_HEIGHT + 1; y++) {
                        checked++;
                        if (!IslandWater.shouldSkipCarver(x, y, z)) {
                            bad.append(who(l)).append(": carver may cut the room at ").append(x).append(',').append(y)
                                    .append(',').append(z).append('\n');
                        }
                    }
                }
            }
            // Under the island's middle, past the lake's far bank, well under the lake: an ordinary cave there.
            int along = s.minAlong - 6;
            int x = s.x(along, 0);
            int z = s.z(along, 0);
            int y = s.lakeY - 20;
            if (IslandType.isCascade(com.skylore.islands.worldgen.IslandLayout.layoutContaining(x, z))
                    && IslandWater.shouldSkipCarver(x, y, z)) {
                bad.append(who(l)).append(": carvers kept out away from the waterworks at ").append(x).append(',').append(y)
                        .append(',').append(z).append('\n');
            }
        }
        assertTrue(checked > 10_000, "blocks checked " + checked);
        assertTrue(bad.length() == 0, bad.toString());
    }

    /**
     * The blocks the in-game check (seed 20261124, cascade at 1248,4251) found carved: the top of the fall, a hole lower
     * down it, the rock under the notch, the hollow under the lake's bank behind the face, and two bank blocks at the
     * lake's edge. The carver guard covers every one.
     */
    @Test
    void carverGuardCoversWhatTheGameCarved() {
        TerrainProbe.useSeed(20261124L);
        IslandLayout l = com.skylore.islands.worldgen.IslandLayout.layoutContaining(1248, 4251);
        assertNotNull(l);
        assertTrue(IslandType.isCascade(l), "type " + IslandType.of(l));
        CascadeIsland.Shape s = CascadeIsland.shape(l);
        assertEquals(126, s.lakeY);
        assertEquals(72, s.poolY);
        List<int[]> carved = new ArrayList<>();
        for (int z = 4250; z <= 4252; z++) {
            for (int y = 119; y <= 126; y++) {
                carved.add(new int[] {1211, y, z});
            }
            for (int x = 1212; x <= 1213; x++) {
                for (int y = 120; y <= 124; y++) {
                    carved.add(new int[] {x, y, z});
                }
            }
        }
        carved.add(new int[] {1211, 82, 4250});
        carved.add(new int[] {1231, 126, 4241});
        carved.add(new int[] {1232, 126, 4241});
        StringBuilder bad = new StringBuilder();
        for (int[] p : carved) {
            if (!IslandWater.shouldSkipCarver(p[0], p[1], p[2])) {
                bad.append(p[0]).append(',').append(p[1]).append(',').append(p[2]).append(" part ")
                        .append(s.part(s.along(p[0], p[2]), s.across(p[0], p[2]))).append('\n');
            }
        }
        assertTrue(bad.length() == 0, "carver may cut:\n" + bad);
    }

    @Test
    void fallExemptOnlyOnFall() {
        for (IslandLayout l : sample()) {
            CascadeIsland.Shape s = CascadeIsland.shape(l);
            for (int across = -FallWorks.NOTCH_HALF - 1; across <= FallWorks.NOTCH_HALF + 1; across++) {
                int x = s.x(s.face + 1, across);
                int z = s.z(s.face + 1, across);
                boolean fall = Math.abs(across) <= FallWorks.NOTCH_HALF;
                for (int y = s.poolY + 1; y <= s.lakeY; y++) {
                    assertEquals(fall, FallWorks.isFallBlock(x, y, z), "at " + x + "," + y + "," + z + " " + who(l));
                }
                assertFalse(FallWorks.isFallBlock(x, s.poolY, z));
                assertFalse(FallWorks.isFallBlock(x, s.lakeY + 1, z));
                assertFalse(FallWorks.isFallBlock(s.x(s.face, across), s.lakeY - 5, s.z(s.face, across)));
                assertFalse(FallWorks.isFallBlock(s.x(s.face + 2, across), s.lakeY - 5, s.z(s.face + 2, across)));
            }
        }
        int others = 0;
        for (int cx = -12; cx < 12; cx++) {
            for (int cz = -12; cz < 12; cz++) {
                IslandLayout l = TerrainProbe.layoutOfCell(cx, cz);
                if (l == null || IslandType.isCascade(l)) {
                    continue;
                }
                long[] c = com.skylore.islands.worldgen.IslandLayout.unwarp(l.centerX, l.centerZ);
                for (int dx = -40; dx <= 40; dx += 8) {
                    for (int dz = -40; dz <= 40; dz += 8) {
                        for (int y = l.altitude - 40; y <= l.altitude + 40; y += 10) {
                            assertFalse(FallWorks.isFallBlock((int) c[0] + dx, y, (int) c[1] + dz));
                        }
                    }
                }
                others++;
            }
        }
        assertTrue(others > 20, "other islands " + others);
    }

    /** The lake's, notch's and pool's columns (the fall's foot with them) stay open in the cold; nothing else does. */
    @Test
    void lakeNotchAndPoolStayOpen() {
        for (IslandLayout l : sample()) {
            CascadeIsland.Shape s = CascadeIsland.shape(l);
            int open = 0;
            for (int along = s.minAlong - 4; along <= s.maxAlong + 4; along++) {
                for (int across = -s.maxAcross - 4; across <= s.maxAcross + 4; across++) {
                    int part = s.part(along, across);
                    boolean want = part == CascadeIsland.LAKE || part == FallWorks.NOTCH || part == FallWorks.POOL
                            || part == FallWorks.FALL;
                    int x = s.x(along, across);
                    int z = s.z(along, across);
                    assertEquals(want, FallWorks.keepsOpenAt(x, z), "part " + part + " at " + x + "," + z + " " + who(l));
                    open += want ? 1 : 0;
                }
            }
            assertTrue(open > 200, "open columns " + open);
        }
        IslandLayout ordinary = TerrainProbe.findLayout(i -> IslandType.of(i) == IslandType.NONE && i.baseRadius >= 70, 40);
        long[] c = com.skylore.islands.worldgen.IslandLayout.unwarp(ordinary.centerX, ordinary.centerZ);
        assertFalse(FallWorks.keepsOpenAt((int) c[0], (int) c[1]));
    }

    /**
     * The room behind the fall is open at block level: over its middle five columns at every row, its floor block is
     * stone and the blocks over it are open for 8 (the walkway) or 7 (the cave), never water.
     */
    @Test
    void roomOpenAtBlockLevel() {
        for (IslandLayout l : sample()) {
            Box b = box(l);
            CascadeIsland.Shape s = b.s;
            int floor = s.floorY();
            for (int along = s.face - CascadeIsland.ROOM_DEPTH + 1; along <= s.face; along++) {
                int high = along > s.face - CascadeIsland.WALKWAY_DEPTH ? 8 : 7;
                for (int across = -2; across <= 2; across++) {
                    String at = who(l) + " room at along " + (along - s.face) + " across " + across;
                    assertEquals(RiverTest.STONE, b.atA(along, across, floor), at + " floor\n" + section(b, along));
                    for (int y = floor + 1; y <= floor + high; y++) {
                        assertEquals(RiverTest.AIR, b.atA(along, across, y), at + " y " + y + "\n" + section(b, along));
                    }
                }
            }
        }
    }

    /** A cross-section of the box across the axis at {@code along}: # stone, ~ water, . air. */
    private static String section(Box b, int along) {
        CascadeIsland.Shape s = b.s;
        StringBuilder out = new StringBuilder();
        for (int y = s.floorY() + 30; y >= s.floorY() - 3; y--) {
            for (int across = -14; across <= 14; across++) {
                int g = b.atA(along, across, y);
                out.append(g == RiverTest.STONE ? '#' : RiverTest.water(g) ? '~' : '.');
            }
            out.append(' ').append(y).append('\n');
        }
        return out.toString();
    }

    /** True for a block a player can stand in: open, open over it, stone under it. */
    private static boolean stand(Box b, int x, int y, int z) {
        return b.at(x, y, z) == RiverTest.AIR && b.at(x, y + 1, z) == RiverTest.AIR && b.at(x, y - 1, z) == RiverTest.STONE;
    }

    /**
     * A walk from the pool's rim beside the walkway (standing on stone, two open blocks high, a block up or down per
     * move at most, never into water) reaches the cave's back rows.
     */
    @Test
    void caveBehindFallReachable() {
        for (IslandLayout l : sample()) {
            Box b = box(l);
            CascadeIsland.Shape s = b.s;
            ArrayDeque<int[]> queue = new ArrayDeque<>();
            Set<Long> seen = new HashSet<>();
            for (int across : new int[] {-FallWorks.NOTCH_HALF - 2, FallWorks.NOTCH_HALF + 2}) {
                int x = s.x(s.face + 1, across);
                int z = s.z(s.face + 1, across);
                assertEquals(FallWorks.POOL_RIM, s.part(s.face + 1, across), who(l));
                assertTrue(stand(b, x, s.floorY() + 1, z), "can't stand on the rim at " + x + "," + z + " " + who(l));
                queue.add(new int[] {x, s.floorY() + 1, z});
            }
            boolean reached = false;
            while (!queue.isEmpty() && !reached) {
                int[] p = queue.poll();
                int along = s.along(p[0], p[2]);
                if (along <= s.face - CascadeIsland.ROOM_DEPTH + 3 && Math.abs(s.across(p[0], p[2])) <= 2) {
                    reached = true;
                    break;
                }
                for (int[] d : SIDES) {
                    for (int dy = -1; dy <= 1; dy++) {
                        int x = p[0] + d[0];
                        int y = p[1] + dy;
                        int z = p[2] + d[1];
                        if (!b.inside(x, y, z) || !stand(b, x, y, z) || dy > 0 && b.at(p[0], p[1] + 2, p[2]) != RiverTest.AIR
                                || !seen.add(key(x, y, z))) {
                            continue;
                        }
                        queue.add(new int[] {x, y, z});
                    }
                }
            }
            assertTrue(reached, "can't walk from the rim to the cave's back on " + who(l) + "\n" + section(b, s.face)
                    + "\n" + section(b, s.face - 6));
        }
    }

    private static long key(int x, int y, int z) {
        return ((long) x & 0x3FFFFFF) << 38 | ((long) z & 0x3FFFFFF) << 12 | (y & 0xFFF);
    }

    /**
     * Block light (each light giving what vanilla's block gives, one less per move through open blocks, sky light left
     * out) is at least 1 on every open block standing on stone that the room reaches behind the face, a snow layer on
     * every such floor under open sky. One cache on the cave's floor, stone under it; no light shares a block with the
     * cache, a dripleaf or a vine.
     */
    @Test
    void caveLitWithOneCache() {
        assertEquals("skylore_islands:chests/cascade_cache", SkyCaches.CASCADE_CACHE_LOOT.location().toString());
        for (IslandLayout l : sample()) {
            Box b = box(l);
            CascadeIsland.Shape s = b.s;
            int[] cache = CascadeIsland.caveFloor(l);
            assertEquals(3, cache.length, "no cache on " + who(l));
            String atCache = who(l) + " cache floor " + cache[0] + "," + cache[1] + "," + cache[2];
            assertEquals(RiverTest.STONE, b.at(cache[0], cache[1], cache[2]), atCache);
            assertEquals(RiverTest.AIR, b.at(cache[0], cache[1] + 1, cache[2]), atCache);
            assertTrue(s.inRoom(s.along(cache[0], cache[2]), s.across(cache[0], cache[2]))
                    && s.along(cache[0], cache[2]) <= s.face - CascadeIsland.WALKWAY_DEPTH, atCache);
            Set<Long> taken = new HashSet<>();
            taken.add(key(cache[0], cache[1] + 1, cache[2]));
            int[] leaves = CascadeIsland.dripleafSites(l);
            for (int i = 0; i < leaves.length; i += 4) {
                taken.add(key(leaves[i], leaves[i + 1], leaves[i + 2]));
                if (leaves[i + 3] == CascadeIsland.SMALL_DRIPLEAF) {
                    taken.add(key(leaves[i], leaves[i + 1] + 1, leaves[i + 2]));
                }
            }
            int[] vines = CascadeIsland.vineSites(l);
            for (int i = 0; i < vines.length; i += 4) {
                for (int k = 0; k < vines[i + 3]; k++) {
                    taken.add(key(vines[i], vines[i + 1] - k, vines[i + 2]));
                }
            }
            assertTrue(leaves.length > 0 && vines.length > 0, "dripleaf " + leaves.length / 4 + " vines " + vines.length / 4
                    + " on " + who(l));
            // The room's open blocks behind the face, and those standing on stone.
            Set<Long> space = new HashSet<>();
            ArrayDeque<int[]> queue = new ArrayDeque<>();
            int[] seed = {s.x(s.face - CascadeIsland.ROOM_DEPTH / 2, 0), s.floorY() + 2,
                    s.z(s.face - CascadeIsland.ROOM_DEPTH / 2, 0)};
            assertEquals(RiverTest.AIR, b.at(seed[0], seed[1], seed[2]), who(l));
            space.add(key(seed[0], seed[1], seed[2]));
            queue.add(seed);
            while (!queue.isEmpty()) {
                int[] p = queue.poll();
                for (int[] f : FACES) {
                    int x = p[0] + f[0];
                    int y = p[1] + f[1];
                    int z = p[2] + f[2];
                    if (s.along(x, z) > s.face || b.at(x, y, z) != RiverTest.AIR || !space.add(key(x, y, z))) {
                        continue;
                    }
                    assertTrue(y <= s.floorY() + CascadeIsland.ROOM_HEIGHT + 6 && s.along(x, z) >= s.face - CascadeIsland.ROOM_DEPTH - 6,
                            "the room opens far away at " + x + "," + y + "," + z + " along " + (s.along(x, z) - s.face)
                                    + " across " + s.across(x, z) + " floor " + s.floorY() + " on " + who(l) + "\n"
                                    + section(b, s.along(x, z)));
                    queue.add(new int[] {x, y, z});
                }
            }
            List<int[]> floors = new ArrayList<>();
            Set<Long> snow = new HashSet<>();
            for (long k : space) {
                int[] p = unkey(k);
                if (b.at(p[0], p[1] - 1, p[2]) == RiverTest.STONE) {
                    floors.add(p);
                    boolean roofed = false;
                    for (int y = p[1] + 1; y <= s.lakeY + 12 && !roofed; y++) {
                        roofed = b.at(p[0], y, p[2]) != RiverTest.AIR;
                    }
                    if (!roofed) {
                        snow.add(k);
                    }
                }
            }
            Map<Long, Integer> light = new HashMap<>();
            ArrayDeque<int[]> lit = new ArrayDeque<>();
            int[] sites = CascadeIsland.lightSites(l);
            for (int i = 0; i < sites.length; i += DarkSpaceLights.LIGHT_STRIDE) {
                int x = sites[i];
                int y = sites[i + 1];
                int z = sites[i + 2];
                assertFalse(taken.contains(key(x, y, z)), "light on the cache, a dripleaf or a vine at " + x + "," + y + ","
                        + z + " on " + who(l));
                BlockState state = DarkSpaceLights.lightBlock(sites[i + 3]);
                BlockState there = snow.contains(key(x, y, z)) ? Blocks.SNOW.defaultBlockState() : Blocks.AIR.defaultBlockState();
                if (b.at(x, y, z) != RiverTest.AIR || !DarkSpaceLights.lightFits(there) || !holds(b, state, x, y, z)) {
                    continue;
                }
                int e = state.getLightEmission();
                if (e > light.getOrDefault(key(x, y, z), 0)) {
                    light.put(key(x, y, z), e);
                    lit.add(new int[] {x, y, z});
                }
            }
            while (!lit.isEmpty()) {
                int[] p = lit.poll();
                int next = light.get(key(p[0], p[1], p[2])) - 1;
                if (next <= 0) {
                    continue;
                }
                for (int[] f : FACES) {
                    int x = p[0] + f[0];
                    int y = p[1] + f[1];
                    int z = p[2] + f[2];
                    if (b.at(x, y, z) != RiverTest.AIR || light.getOrDefault(key(x, y, z), 0) >= next) {
                        continue;
                    }
                    light.put(key(x, y, z), next);
                    lit.add(new int[] {x, y, z});
                }
            }
            int dark = 0;
            String first = null;
            for (int[] p : floors) {
                if (light.getOrDefault(key(p[0], p[1], p[2]), 0) < 1) {
                    dark++;
                    if (first == null) {
                        first = p[0] + "," + p[1] + "," + p[2] + " along " + (s.along(p[0], p[2]) - s.face) + " across "
                                + s.across(p[0], p[2]);
                    }
                }
            }
            assertTrue(floors.size() >= 100, "room floor " + floors.size() + " on " + who(l));
            assertEquals(0, dark, dark + " dark of " + floors.size() + " floor blocks, first " + first + " on " + who(l)
                    + "\n" + section(b, s.face) + "\n" + section(b, s.face + 1));
        }
    }

    private static int[] unkey(long k) {
        int x = (int) (k >> 38);
        x = (x << 6) >> 6;
        int z = (int) ((k >> 12) & 0x3FFFFFF);
        z = (z << 6) >> 6;
        int y = (int) (k & 0xFFF);
        y = (y << 20) >> 20;
        return new int[] {x, y, z};
    }

    /** True when the light {@code state} at (x, y, z) has every face it claims on stone. */
    private static boolean holds(Box b, BlockState state, int x, int y, int z) {
        if (!state.is(Blocks.GLOW_LICHEN)) {
            return b.at(x, y - 1, z) == RiverTest.STONE;
        }
        for (net.minecraft.core.Direction d : net.minecraft.core.Direction.values()) {
            if (state.getValue(net.minecraft.world.level.block.MultifaceBlock.getFaceProperty(d))
                    && b.at(x + d.getStepX(), y + d.getStepY(), z + d.getStepZ()) != RiverTest.STONE) {
                return false;
            }
        }
        return true;
    }

    /** The paint is a pure function of the block: the same whatever order the blocks are asked in, on any copy of the layout. */
    @Test
    void paintIsPerBlock() {
        IslandLayout l = sample().get(0);
        CascadeIsland.Shape s = CascadeIsland.shape(l);
        List<int[]> blocks = new ArrayList<>();
        long h = 12345L;
        for (int k = 0; k < 4000; k++) {
            h = h * 6364136223846793005L + 1442695040888963407L;
            int along = s.face - CascadeIsland.ROOM_DEPTH - 2 + (int) Math.floorMod(h >>> 8, (long) CascadeIsland.ROOM_DEPTH + 4);
            int across = -9 + (int) Math.floorMod(h >>> 24, 19L);
            int y = s.poolY - 2 + (int) Math.floorMod(h >>> 40, (long) CascadeIsland.ROOM_HEIGHT + 6);
            blocks.add(new int[] {s.x(along, across), y, s.z(along, across)});
        }
        List<BlockState> forward = new ArrayList<>();
        for (int[] b : blocks) {
            forward.add(paint(l, b[0], b[1], b[2]));
        }
        int clay = 0;
        int moss = 0;
        for (int k = blocks.size() - 1; k >= 0; k--) {
            int[] b = blocks.get(k);
            BlockState again = paint(l, b[0], b[1], b[2]);
            assertEquals(forward.get(k), again, "at " + b[0] + "," + b[1] + "," + b[2]);
            clay += again != null && again.is(Blocks.CLAY) ? 1 : 0;
            moss += again != null && again.is(Blocks.MOSS_BLOCK) ? 1 : 0;
        }
        assertTrue(clay > 20 && moss > 200, "clay " + clay + " moss " + moss);
        IslandLayout copy = TerrainProbe.layoutOfCell(l.cellX, l.cellZ);
        for (int k = 0; k < blocks.size(); k += 7) {
            int[] b = blocks.get(k);
            assertEquals(forward.get(k), paint(copy, b[0], b[1], b[2]));
        }
    }

    private static BlockState paint(IslandLayout l, int x, int y, int z) {
        CascadeIsland.Column c = CascadeIsland.caveColumn(l, x, z);
        return c == null || y < c.bottomY() || y > c.topY() ? null : c.blockAt(x, y, z);
    }

    // ---- crumbs --------------------------------------------------------------------------------------------------

    /** Loose pieces the cascade islands may show whatever the ordinary ones do. */
    private static final int LOOSE_ALLOWANCE = 3;

    /**
     * Nothing floats round the shelf, the face and the pool's rim: every group of solid blocks in a box round them
     * reaches the box's sides (the rest of the island), as many loose groups as the same islands show with every
     * type's chance at 0, or a small allowance.
     */
    @Test
    void noLooseBlocksOnShelfCliffOrRim() {
        List<String> cascadeLoose = new ArrayList<>();
        for (IslandLayout l : sample()) {
            cascadeLoose.addAll(loosePieces(crumbBox(l), l));
        }
        for (int type = IslandType.SHATTERED; type <= IslandType.LAST; type++) {
            SkyloreConfig.setIslandTypeChanceOverride(type, 0);
        }
        List<String> ordinaryLoose = new ArrayList<>();
        for (IslandLayout c : sample()) {
            IslandLayout l = TerrainProbe.layoutOfCell(c.cellX, c.cellZ);
            assertEquals(IslandType.NONE, IslandType.of(l), who(c));
            // The ordinary island really is rebuilt: the ground just past the face stands well over the pool's level.
            CascadeIsland.Shape s = CascadeIsland.shape(c);
            int x = s.x(s.face + 1, 0);
            int z = s.z(s.face + 1, 0);
            int top = s.lakeY + 12;
            while (top > s.poolY - 40 && RiverTest.game(x, top, z) == RiverTest.AIR) {
                top--;
            }
            assertTrue(top > s.poolY + 5, "ordinary top " + top + " at " + x + "," + z + " pool " + s.poolY + " " + who(c));
            ordinaryLoose.addAll(loosePieces(crumbBox(c), l));
        }
        System.out.println("LOOSE cascade " + cascadeLoose.size() + " ordinary " + ordinaryLoose.size());
        assertTrue(cascadeLoose.size() <= Math.max(ordinaryLoose.size(), LOOSE_ALLOWANCE), "loose pieces over " + SAMPLE
                + " islands: cascade " + cascadeLoose + ", the same islands ordinary " + ordinaryLoose);
    }

    /** The box round the shelf, the face and the pool's rim, from under the shelf's belly to over the lake. */
    private static Box crumbBox(IslandLayout l) {
        CascadeIsland.Shape s = CascadeIsland.shape(l);
        return new Box(l, s.face - 8, s.maxAlong + 16, s.shelfHalf + 6, s.poolY - FallWorks.POOL_DEPTH
                - CascadeIsland.BELLY_UNDER_POOL - 12, s.lakeY + 12);
    }

    private static List<String> loosePieces(Box b, IslandLayout l) {
        boolean[] seen = new boolean[b.sizeX * b.sizeZ * b.sizeY];
        List<String> out = new ArrayList<>();
        int[] stack = new int[1 << 16];
        for (int x = b.minX; x < b.minX + b.sizeX; x++) {
            for (int z = b.minZ; z < b.minZ + b.sizeZ; z++) {
                for (int y = b.minY; y < b.minY + b.sizeY; y++) {
                    int idx = b.index(x, y, z);
                    if (seen[idx] || b.at(x, y, z) != RiverTest.STONE) {
                        continue;
                    }
                    seen[idx] = true;
                    int top = 0;
                    stack[top++] = idx;
                    int size = 0;
                    boolean edge = false;
                    while (top > 0) {
                        int i = stack[--top];
                        size++;
                        int py = i % b.sizeY + b.minY;
                        int col = i / b.sizeY;
                        int px = col / b.sizeZ + b.minX;
                        int pz = col % b.sizeZ + b.minZ;
                        for (int[] f : FACES) {
                            int nx = px + f[0];
                            int ny = py + f[1];
                            int nz = pz + f[2];
                            if (!b.inside(nx, ny, nz)) {
                                edge = true;
                                continue;
                            }
                            int j = b.index(nx, ny, nz);
                            if (seen[j] || b.at(nx, ny, nz) != RiverTest.STONE) {
                                continue;
                            }
                            seen[j] = true;
                            if (top == stack.length) {
                                stack = java.util.Arrays.copyOf(stack, top * 2);
                            }
                            stack[top++] = j;
                        }
                    }
                    if (!edge) {
                        out.add(x + "," + y + "," + z + " size " + size + " on cell " + l.cellX + "," + l.cellZ);
                    }
                }
            }
        }
        return out;
    }

    // ---- rewards and cost ----------------------------------------------------------------------------------------

    @Test
    void lootTableNamesRealItems() throws Exception {
        try (InputStream in = CascadeIslandTest.class.getResourceAsStream(
                "/data/skylore_islands/loot_table/chests/cascade_cache.json")) {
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
            assertTrue(items >= 8, "items " + items);
        }
    }

    /**
     * Every cascade island's water comes out as it did before its notch, fall and pool were shared with the atoll: a
     * hash of every field of every water column over each island's waterworks and four blocks round them, of where
     * its water stays open and of every block of its fall columns that may fall into open air, joined in cell order
     * over the test area.
     */
    @Test
    void cascadeWaterUnchanged() {
        long h = 17;
        int columns = 0;
        for (IslandLayout l : all()) {
            CascadeIsland.Shape s = CascadeIsland.shape(l);
            h = h * 31 + l.cellX * 65599L + l.cellZ;
            for (int along = s.minAlong - 4; along <= s.maxAlong + 4; along++) {
                for (int across = -s.maxAcross - 4; across <= s.maxAcross + 4; across++) {
                    int x = s.x(along, across);
                    int z = s.z(along, across);
                    WaterColumn w = CascadeIsland.waterColumn(l, x, z);
                    if (w == null) {
                        h = h * 31 + 7;
                    } else {
                        columns++;
                        h = h * 31 + w.seabedY;
                        h = h * 31 + w.waterLevel;
                        h = h * 31 + (w.oceanBowl ? 1 : 2);
                        h = h * 31 + w.floorBottomY;
                        h = h * 31 + w.spillY;
                        h = h * 31 + w.airTopY;
                        h = h * 31 + (w.rock ? 3 : 4);
                        h = h * 31 + (w.lava ? 5 : 6);
                    }
                    h = h * 31 + (FallWorks.keepsOpenAt(x, z) ? 11 : 13);
                }
            }
            for (int across = -FallWorks.NOTCH_HALF - 2; across <= FallWorks.NOTCH_HALF + 2; across++) {
                for (int along = s.face - 1; along <= s.face + 2; along++) {
                    int x = s.x(along, across);
                    int z = s.z(along, across);
                    for (int y = s.poolY - 2; y <= s.lakeY + 2; y++) {
                        h = h * 31 + (FallWorks.isFallBlock(x, y, z) ? 19 : 23);
                    }
                }
            }
        }
        System.out.printf("cascade water fingerprint over %d islands, %d water columns: %d%n", all().size(), columns, h);
        assertEquals(FINGERPRINT, h, "cascade water changed");
    }

    /** {@link #cascadeWaterUnchanged}'s hash on this seed. */
    private static final long FINGERPRINT = -7177252393477845261L;

    /**
     * The shape and the decor are worked out once per island; this prints what each takes cold (the shape over every
     * cascade island in the area, the decor over the sample) and keeps both well inside a chunk's budget.
     */
    @Test
    void buildCost() {
        List<IslandLayout> islands = all();
        CascadeIsland.forgetShared();
        long worstShape = 0;
        long totalShape = 0;
        for (IslandLayout l : islands) {
            IslandLayout fresh = TerrainProbe.layoutOfCell(l.cellX, l.cellZ);
            fresh.typeShape = null;
            long t = System.nanoTime();
            new CascadeIsland.Shape(fresh);
            long took = System.nanoTime() - t;
            worstShape = Math.max(worstShape, took);
            totalShape += took;
        }
        // How many islands that pass every other cascade rule the shape's own fit turns down.
        int candidates = 0;
        int rejected = 0;
        for (int cx = -HALF; cx < HALF && candidates < 400; cx++) {
            for (int cz = -HALF; cz < HALF && candidates < 400; cz++) {
                IslandLayout l = TerrainProbe.layoutOfCell(cx, cz);
                if (l == null || l.mega || l.baseRadius < 70 || !(l.archetype == 0 || l.archetype == 2 || l.archetype == 3)
                        || Volcano.hashRollPasses(l) || !IslandCentre.ownsItsCentre(l)
                        || l.altitude + CascadeIsland.lakeDy(l) - CascadeIsland.MIN_DROP < SkyloreConfig.minIslandAltitude()) {
                    continue;
                }
                candidates++;
                rejected += new CascadeIsland.Shape(l).valid ? 0 : 1;
            }
        }
        System.out.printf("FITS cascade shape turns down %d of %d otherwise eligible islands%n", rejected, candidates);
        long worstDecor = 0;
        long totalDecor = 0;
        for (IslandLayout l : sample()) {
            CascadeIsland.forgetShared();
            long t = System.nanoTime();
            CascadeIsland.lightSites(l);
            long took = System.nanoTime() - t;
            worstDecor = Math.max(worstDecor, took);
            totalDecor += took;
        }
        System.out.printf("BUILD cascade shape: mean %.2f ms, worst %.2f ms over %d islands; decor: mean %.2f ms, worst %.2f ms"
                + " over %d%n", totalShape / 1e6 / islands.size(), worstShape / 1e6, islands.size(),
                totalDecor / 1e6 / sample().size(), worstDecor / 1e6, sample().size());
        assertTrue(worstShape < 200_000_000L && worstDecor < 500_000_000L, "shape " + worstShape + " decor " + worstDecor);
    }
}
