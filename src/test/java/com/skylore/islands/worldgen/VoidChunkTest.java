package com.skylore.islands.worldgen;

import com.skylore.islands.config.SkyloreConfig;
import com.skylore.islands.worldgen.density.CellularIslandDensityFunction;
import com.skylore.islands.worldgen.density.CellularIslandDensityFunction.IslandLayout;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The chunk check stamps a chunk void, and the generator skips its noise, paint and decoration, when it answers false.
 * These walk every chunk round sample islands of plain land and of each of the eight newest types, block by block
 * through the interpolated density corners, as the noise fill would lay them.
 */
class VoidChunkTest {
    private static final int HALF = 100;
    private static final int SAMPLE = 10;
    private static final int[] TYPES = {IslandType.NONE, IslandType.MESA, IslandType.TOADSTOOL, IslandType.STORMCAP,
            IslandType.ARCHWAY, IslandType.CENOTE, IslandType.PADDY, IslandType.ATOLL, IslandType.CHAINED};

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

    /** SAMPLE islands of {@code type} that are not mega, spread over the radius range. */
    private static List<IslandLayout> spread(int type) {
        List<IslandLayout> all = new ArrayList<>();
        for (int cx = -HALF; cx < HALF; cx++) {
            for (int cz = -HALF; cz < HALF; cz++) {
                IslandLayout l = TerrainProbe.layoutOfCell(cx, cz);
                if (l != null && l.archetype >= 0 && !l.mega && IslandType.of(l) == type) {
                    all.add(l);
                }
            }
        }
        all.sort((a, b) -> Integer.compare(a.baseRadius, b.baseRadius));
        List<IslandLayout> out = new ArrayList<>();
        for (int i = 0; i < SAMPLE; i++) {
            out.add(all.get(i * (all.size() - 1) / (SAMPLE - 1)));
        }
        return out;
    }

    /** Every chunk within an island's reach of the sample islands of {@code type}, each once over the whole walk. */
    private static List<long[]> chunksRound(int type, Set<Long> seen) {
        List<long[]> out = new ArrayList<>();
        for (IslandLayout l : spread(type)) {
            long[] c = com.skylore.islands.worldgen.IslandLayout.unwarp(l.centerX, l.centerZ);
            int reach = (int) com.skylore.islands.worldgen.IslandLayout.layoutSkipRadius(l) + 80;
            for (int cx = Math.floorDiv((int) c[0] - reach, 16); cx <= Math.floorDiv((int) c[0] + reach, 16); cx++) {
                for (int cz = Math.floorDiv((int) c[1] - reach, 16); cz <= Math.floorDiv((int) c[1] + reach, 16); cz++) {
                    if (seen.add(((long) cx << 32) ^ (cz & 0xFFFFFFFFL))) {
                        out.add(new long[] {cx, cz});
                    }
                }
            }
        }
        return out;
    }

    /**
     * No chunk stamped void holds a solid block on a column an island of the eight newest types holds. What void
     * chunks still hold is printed and pinned per sample set: chunks, solid columns and blocks, split into columns
     * another island holds, plain or of an older type (its own rim between the samples, which the chunk check leaves
     * to them), and columns no island holds (rock the lattice draws in from the next chunk's corners at x0 + 16 and
     * z0 + 16). The samples alone, without the look at chunks one of the eight may reach, are printed beside them.
     */
    @Test
    void voidChunksHoldNoTypedColumn() {
        Set<Long> seen = new HashSet<>();
        int typedHeld = 0;
        List<String> where = new ArrayList<>();
        List<Integer> pins = new ArrayList<>();
        for (int type : TYPES) {
            int[] now = new int[5];
            int[] before = new int[5];
            for (long[] c : chunksRound(type, seen)) {
                int cx = (int) c[0];
                int cz = (int) c[1];
                boolean samplesOnly = com.skylore.islands.worldgen.IslandLayout.chunkAabbMightContainIsland(cx, cz)
                        && (com.skylore.islands.worldgen.IslandLayout.chunkHasSampledIslandColumn(cx, cz)
                        || com.skylore.islands.worldgen.IslandLayout.isletLayoutNearChunk(cx, cz) != null);
                boolean island = CellularIslandDensityFunction.chunkMightContainIsland(cx, cz);
                if (samplesOnly) {
                    continue;
                }
                int[] r = solidIn(cx, cz);
                if (r[1] == 0) {
                    continue;
                }
                add(before, r);
                if (!island) {
                    add(now, r);
                    if (r[2] > 0) {
                        typedHeld += r[2];
                        where.add(IslandType.name(type) + " chunk " + cx + "," + cz + ": " + r[2] + " columns of the eight");
                    }
                }
            }
            System.out.printf("VOID %s: before %d chunks, %d columns (%d newer, %d other, %d none), %d blocks; "
                    + "now %d chunks, %d columns (%d newer, %d other, %d none), %d blocks%n", IslandType.name(type),
                    before[0], before[2] + before[3] + before[4], before[2], before[3], before[4], before[1], now[0],
                    now[2] + now[3] + now[4], now[2], now[3], now[4], now[1]);
            pins.add(now[0]);
            pins.add(now[3]);
            pins.add(now[4]);
        }
        assertEquals(0, typedHeld, "newer types' columns in void chunks: " + where);
        // What void chunks still hold, per set in TYPES order: chunks, plain-held columns, columns no island holds.
        assertEquals(PINNED, pins, "void chunks, plain columns, lattice columns per set");
    }

    /**
     * {@link #voidChunksHoldNoTypedColumn}'s pinned counts, three per set in TYPES order (plain, mesa, toadstool,
     * stormcap, archway, cenote, paddy, atoll, chained): void chunks with solid blocks, their columns an island not of
     * the eight holds, their columns no island holds.
     */
    private static final List<Integer> PINNED = List.of(6, 7, 3, 1, 0, 1, 2, 7, 0, 0, 0, 0, 0, 0, 0, 2, 3, 0, 4, 3, 1,
            0, 0, 0, 2, 1, 16);

    /**
     * Every chunk the chunk check lets through gets an island band, so the stamp after the noise fill never marks a
     * chunk with terrain void (which would skip its features, decoration and random ticks).
     */
    @Test
    void islandChunksGetABand() {
        Set<Long> seen = new HashSet<>();
        int island = 0;
        for (int type : TYPES) {
            for (long[] c : chunksRound(type, seen)) {
                int cx = (int) c[0];
                int cz = (int) c[1];
                if (!CellularIslandDensityFunction.chunkMightContainIsland(cx, cz)) {
                    continue;
                }
                island++;
                assertNotNull(CellularIslandDensityFunction.sampleIslandYBand(cx, cz), "chunk " + cx + "," + cz
                        + " has terrain but no band");
            }
        }
        assertTrue(island > 10_000, "island chunks " + island);
    }

    private static final int[] OLDER = {IslandType.SHATTERED, IslandType.SPIRE, IslandType.GEODE, IslandType.FROZEN,
            IslandType.CAPSIZED, IslandType.HONEYCOMB, IslandType.FOSSIL, IslandType.ROOTED, IslandType.CASCADE};

    /** The chunk check by its samples alone: the answer for plain islands and the nine older types. */
    private static boolean bySamples(int cx, int cz) {
        return com.skylore.islands.worldgen.IslandLayout.chunkAabbMightContainIsland(cx, cz)
                && (com.skylore.islands.worldgen.IslandLayout.chunkHasSampledIslandColumn(cx, cz)
                || com.skylore.islands.worldgen.IslandLayout.isletLayoutNearChunk(cx, cz) != null);
    }

    /**
     * Round plain islands and the nine older types the chunk check answers by its samples alone, as before the eight
     * newest types were added: the column by column look is for the eight. Prints, per older type, what its sample
     * islands still lose in chunks the samples call void (columns the type's islands hold, and their blocks), for the
     * record; nothing is asserted of it.
     */
    @Test
    void olderTypesAndPlainKeepTheSamplesAnswer() {
        Set<Long> seen = new HashSet<>();
        int chunks = 0;
        int newer = 0;
        for (int type : new int[] {IslandType.NONE, IslandType.SHATTERED, IslandType.SPIRE, IslandType.GEODE,
                IslandType.FROZEN, IslandType.CAPSIZED, IslandType.HONEYCOMB, IslandType.FOSSIL, IslandType.ROOTED,
                IslandType.CASCADE}) {
            int lostChunks = 0;
            int lostColumns = 0;
            int lostBlocks = 0;
            for (long[] c : chunksRound(type, seen)) {
                int cx = (int) c[0];
                int cz = (int) c[1];
                chunks++;
                boolean samples = bySamples(cx, cz);
                boolean island = CellularIslandDensityFunction.chunkMightContainIsland(cx, cz);
                if (island != samples) {
                    // Only a chunk holding a column of one of the eight newest types may answer otherwise.
                    assertTrue(holdsNewer(cx, cz), "chunk " + cx + "," + cz + " near " + IslandType.name(type));
                    newer++;
                    continue;
                }
                if (samples || type == IslandType.NONE) {
                    continue;
                }
                int[] r = solidIn(cx, cz);
                if (r[3] > 0) {
                    lostChunks++;
                    lostColumns += r[3];
                    lostBlocks += r[1];
                }
            }
            System.out.printf("VOID older %s: chunks the samples call void holding island columns %d, columns %d,"
                    + " blocks in those chunks %d%n", IslandType.name(type), lostChunks, lostColumns, lostBlocks);
        }
        System.out.println("VOID older: chunks " + chunks + ", let through for a newer island's column " + newer);
        assertTrue(chunks > 10_000, "chunks " + chunks);
    }

    private static boolean holdsNewer(int cx, int cz) {
        for (int x = cx * 16; x < cx * 16 + 16; x++) {
            for (int z = cz * 16; z < cz * 16 + 16; z++) {
                IslandLayout at = com.skylore.islands.worldgen.IslandLayout.layoutContaining(x, z);
                if (at != null && (IslandType.NEWER_TYPES >>> IslandType.of(at) & 1) != 0) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * Chunks seen in game on seed 20261126 under the pack's config, which the samples call void: mesa "b"'s two (its
     * cell -19,8) and the toadstool's cap rows z 1358 and 1359 from x -19255 to -19239 (its cell -38,2). They are
     * island chunks, with a band.
     */
    @Test
    void chunksSeenInGameStayIslands() {
        TerrainProbe.useSeed(20261126L);
        try {
            assertEquals(IslandType.MESA, IslandType.of(TerrainProbe.layoutOfCell(-19, 8)));
            assertEquals(IslandType.TOADSTOOL, IslandType.of(TerrainProbe.layoutOfCell(-38, 2)));
            for (int[] c : new int[][] {{-599, 268}, {-603, 269}, {-1204, 84}, {-1203, 84}}) {
                assertTrue(CellularIslandDensityFunction.chunkMightContainIsland(c[0], c[1]), "chunk " + c[0] + ","
                        + c[1]);
                assertNotNull(CellularIslandDensityFunction.sampleIslandYBand(c[0], c[1]), "band of " + c[0] + ","
                        + c[1]);
            }
            for (int[] c : new int[][] {{-599, 268}, {-603, 269}, {-1203, 84}}) {
                assertTrue(!bySamples(c[0], c[1]), "the samples alone find chunk " + c[0] + "," + c[1]);
            }
        } finally {
            TerrainProbe.useSeed(TerrainProbe.SEED);
        }
    }

    private static void add(int[] to, int[] r) {
        to[0]++;
        to[1] += r[1];
        to[2] += r[2];
        to[3] += r[3];
        to[4] += r[4];
    }

    /**
     * Chunk (cx, cz) as the noise fill lays it: {solid columns, solid blocks, of the solid columns those a typed
     * island holds, those a plain island holds, those no island holds}.
     */
    private static int[] solidIn(int cx, int cz) {
        int x0 = cx * 16;
        int z0 = cz * 16;
        int lo = Integer.MAX_VALUE;
        int hi = Integer.MIN_VALUE;
        for (int i = 0; i <= 4; i++) {
            for (int k = 0; k <= 4; k++) {
                int x = x0 + i * 4;
                int z = z0 + k * 4;
                int top = IslandVolume.solidTopY(x, z);
                if (top == Integer.MIN_VALUE) {
                    continue;
                }
                IslandVolume.ColumnDensity col = IslandVolume.columnDensityAt(x, z, SkyloreConfig.cellSize(),
                        SkyloreConfig.minIslandAltitude(), SkyloreConfig.maxIslandAltitude(),
                        SkyloreConfig.minIslandRadius(), SkyloreConfig.maxIslandRadius());
                lo = Math.min(lo, col.minY);
                hi = Math.max(hi, top);
            }
        }
        int[] out = new int[5];
        if (hi == Integer.MIN_VALUE) {
            return out;
        }
        int y0 = TerrainProbe.MIN_Y + Math.floorDiv(Math.max(lo, TerrainProbe.MIN_Y) - TerrainProbe.MIN_Y, 8) * 8;
        int y1 = Math.min(TerrainProbe.MAX_Y - 1, hi + 8);
        int ny = (y1 - y0) / 8 + 2;
        double[][][] corner = new double[5][ny][5];
        for (int i = 0; i <= 4; i++) {
            for (int j = 0; j < ny; j++) {
                for (int k = 0; k <= 4; k++) {
                    corner[i][j][k] = TerrainProbe.corner(x0 + i * 4, y0 + j * 8, z0 + k * 4);
                }
            }
        }
        for (int dx = 0; dx < 16; dx++) {
            for (int dz = 0; dz < 16; dz++) {
                int i = dx / 4;
                int k = dz / 4;
                double tx = (dx % 4) / 4.0;
                double tz = (dz % 4) / 4.0;
                int here = 0;
                for (int y = y0; y < y0 + (ny - 1) * 8 && y < TerrainProbe.MAX_Y; y++) {
                    int j = (y - y0) / 8;
                    double ty = ((y - y0) % 8) / 8.0;
                    double b = lerp(tz, lerp(tx, corner[i][j][k], corner[i + 1][j][k]),
                            lerp(tx, corner[i][j][k + 1], corner[i + 1][j][k + 1]));
                    double t = lerp(tz, lerp(tx, corner[i][j + 1][k], corner[i + 1][j + 1][k]),
                            lerp(tx, corner[i][j + 1][k + 1], corner[i + 1][j + 1][k + 1]));
                    here += lerp(ty, b, t) > 0 ? 1 : 0;
                }
                if (here == 0) {
                    continue;
                }
                out[0]++;
                out[1] += here;
                IslandLayout at = com.skylore.islands.worldgen.IslandLayout.layoutContaining(x0 + dx, z0 + dz);
                out[at == null ? 4 : (IslandType.NEWER_TYPES >>> IslandType.of(at) & 1) != 0 ? 2 : 3]++;
            }
        }
        return out;
    }

    private static double lerp(double t, double a, double b) {
        return a + t * (b - a);
    }
}
