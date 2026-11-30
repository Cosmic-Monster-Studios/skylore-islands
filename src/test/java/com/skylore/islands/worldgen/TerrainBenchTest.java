package com.skylore.islands.worldgen;

import com.skylore.islands.config.SkyloreConfig;
import com.skylore.islands.worldgen.density.CellularIslandDensityFunction.IslandLayout;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Supplier;
import java.util.function.ToLongFunction;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Run with ./gradlew benchTest. Prints median ns per chunk of corner density evaluation, under the pack's island
 * config. The mega and normal rows run first, so they see the same warm-up whatever else the class holds.
 */
@Tag("bench")
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class TerrainBenchTest {
    private static final int CHUNKS = 24;
    private static final int WARMUP = 3;
    private static final int ROUNDS = 10;
    private static volatile double sink;

    @BeforeEach
    void packConfig() {
        SkyloreConfig.setTestOverride(512, 60, 260, 65, 230);
        SkyloreConfig.configChanged();
    }

    @AfterEach
    void clearConfig() {
        SkyloreConfig.clearTestOverride();
        SkyloreConfig.configChanged();
    }

    @Test
    @Order(1)
    void benchMegaAndNormal() {
        TerrainProbe.useSeed(TerrainProbe.SEED);
        IslandLayout mega = TerrainProbe.findLayout(l -> l.mega, 40);
        IslandLayout normal = TerrainProbe.findLayout(l -> !l.mega && l.baseRadius >= 60, 40);
        assertNotNull(mega);
        assertNotNull(normal);
        assertEquals(IslandType.NONE, IslandType.of(normal), "the normal island has a type");
        report("mega", mega);
        report("normal", normal);
    }

    /** Every type, the oldest first. */
    @Test
    @Order(2)
    void benchTypedIslands() {
        TerrainProbe.useSeed(TerrainProbe.SEED);
        for (int type = IslandType.SHATTERED; type <= IslandType.LAST; type++) {
            int wanted = type;
            IslandLayout l = TerrainProbe.findLayout(i -> !i.mega && IslandType.of(i) == wanted, 60);
            assertNotNull(l, IslandType.name(type));
            report(IslandType.name(type), l);
        }
    }

    /**
     * Median ms of each once-per-island build of the types that keep one, from cold: the shared builds are dropped and
     * the config generation moved before every round, so each round works the shape and the lights out again.
     */
    @Test
    @Order(3)
    void benchTypeBuilds() {
        TerrainProbe.useSeed(TerrainProbe.SEED);
        IslandLayout capsized = typed(IslandType.CAPSIZED);
        IslandLayout honeycomb = typed(IslandType.HONEYCOMB);
        IslandLayout fossil = typed(IslandType.FOSSIL);
        IslandLayout rooted = typed(IslandType.ROOTED);
        IslandLayout cascade = typed(IslandType.CASCADE);
        build("capsized shape", capsized, () -> CapsizedIsland.heading(capsized));
        build("honeycomb shape", honeycomb, () -> HoneycombIsland.shape(honeycomb));
        build("honeycomb lights", honeycomb, () -> HoneycombIsland.lightSites(honeycomb));
        build("fossil lights", fossil, () -> FossilIsland.lightSites(fossil));
        build("rooted tree", rooted, () -> RootedIsland.shape(rooted));
        build("cascade lights", cascade, () -> CascadeIsland.lightSites(cascade));
        IslandLayout mesa = typed(IslandType.MESA);
        IslandLayout toadstool = typed(IslandType.TOADSTOOL);
        IslandLayout stormcap = typed(IslandType.STORMCAP);
        IslandLayout archway = typed(IslandType.ARCHWAY);
        IslandLayout cenote = typed(IslandType.CENOTE);
        build("mesa shape", mesa, () -> MesaIsland.shape(mesa));
        build("toadstool shape", toadstool, () -> ToadstoolIsland.shape(toadstool));
        build("stormcap shape", stormcap, () -> StormcapIsland.shape(stormcap));
        build("archway shape", archway, () -> ArchwayIsland.shape(archway));
        build("cenote shape", cenote, () -> CenoteIsland.shape(cenote));
        IslandLayout paddy = typed(IslandType.PADDY);
        IslandLayout atoll = typed(IslandType.ATOLL);
        IslandLayout chained = typed(IslandType.CHAINED);
        build("paddy shape", paddy, () -> PaddyIsland.shape(paddy));
        build("atoll shape", atoll, () -> AtollIsland.shape(atoll));
        build("chained shape", chained, () -> ChainedIsland.shape(chained));
    }

    /**
     * Each kept type shape holds under 64 KiB, on every island of its type in the test area. Every shape is built twice
     * from cold, the first pass only to warm the code, and the second pass's build times are printed with the most
     * any shape keeps.
     */
    @Test
    @Order(4)
    void shapesStaySmall() {
        TerrainProbe.useSeed(TerrainProbe.SEED);
        int half = 100;
        List<List<IslandLayout>> byType = new ArrayList<>();
        for (int type = IslandType.MESA; type <= IslandType.CHAINED; type++) {
            byType.add(new ArrayList<>());
        }
        for (int cx = -half; cx < half; cx++) {
            for (int cz = -half; cz < half; cz++) {
                IslandLayout l = TerrainProbe.layoutOfCell(cx, cz);
                if (l != null && l.archetype >= 0) {
                    int type = IslandType.of(l);
                    if (type >= IslandType.MESA && type <= IslandType.CHAINED) {
                        byType.get(type - IslandType.MESA).add(l);
                    }
                }
            }
        }
        kept("mesa", byType.get(0), MesaIsland::forgetShapes, MesaIsland::retainedBytes);
        kept("toadstool", byType.get(1), ToadstoolIsland::forgetShapes, ToadstoolIsland::retainedBytes);
        kept("stormcap", byType.get(2), StormcapIsland::forgetShapes, StormcapIsland::retainedBytes);
        kept("archway", byType.get(3), ArchwayIsland::forgetShapes, ArchwayIsland::retainedBytes);
        kept("cenote", byType.get(4), CenoteIsland::forgetShapes, CenoteIsland::retainedBytes);
        kept("paddy", byType.get(5), PaddyIsland::forgetShapes, PaddyIsland::retainedBytes);
        kept("atoll", byType.get(6), AtollIsland::forgetShapes, AtollIsland::retainedBytes);
        kept("chained", byType.get(7), ChainedIsland::forgetShapes, ChainedIsland::retainedBytes);
    }

    private static void kept(String name, List<IslandLayout> all, Runnable forget, ToLongFunction<IslandLayout> bytes) {
        assertFalse(all.isEmpty(), name);
        long[] ns = new long[all.size()];
        long most = 0;
        for (int pass = 0; pass < 2; pass++) {
            for (IslandLayout l : all) {
                l.typeShape = null;
            }
            forget.run();
            for (int i = 0; i < all.size(); i++) {
                long start = System.nanoTime();
                long b = bytes.applyAsLong(all.get(i));
                ns[i] = System.nanoTime() - start;
                most = Math.max(most, b);
            }
        }
        Arrays.sort(ns);
        System.out.printf("BENCH kept %s shapes: %d islands, build median %.2f ms, worst %.2f ms, most kept %d bytes%n",
                name, all.size(), ns[ns.length / 2] / 1e6, ns[ns.length - 1] / 1e6, most);
        assertTrue(most < 64 * 1024, name + " kept shape " + most + " bytes");
    }

    private static IslandLayout typed(int type) {
        IslandLayout l = TerrainProbe.findLayout(i -> !i.mega && IslandType.of(i) == type, 60);
        assertNotNull(l, IslandType.name(type));
        return l;
    }

    private static void build(String name, IslandLayout l, Supplier<Object> work) {
        int warmup = 2;
        int rounds = 7;
        long[] ns = new long[rounds];
        for (int i = -warmup; i < rounds; i++) {
            forgetBuilds(l);
            long start = System.nanoTime();
            Object result = work.get();
            long elapsed = System.nanoTime() - start;
            sink = result == null ? 0 : result.hashCode();
            if (i >= 0) {
                ns[i] = elapsed;
            }
        }
        Arrays.sort(ns);
        System.out.printf("BENCH build %s at %d,%d r=%d: median %.1f ms (min %.1f, max %.1f, %d rounds)%n",
                name, l.centerX, l.centerZ, l.baseRadius, ns[rounds / 2] / 1e6, ns[0] / 1e6, ns[rounds - 1] / 1e6, rounds);
    }

    private static void forgetBuilds(IslandLayout l) {
        SkyloreConfig.configChanged();
        HoneycombIsland.forgetShared();
        FossilIsland.forgetShared();
        RootedIsland.forgetShapes();
        CascadeIsland.forgetShared();
        MesaIsland.forgetShapes();
        ToadstoolIsland.forgetShapes();
        StormcapIsland.forgetShapes();
        ArchwayIsland.forgetShapes();
        CenoteIsland.forgetShapes();
        PaddyIsland.forgetShapes();
        AtollIsland.forgetShapes();
        ChainedIsland.forgetShapes();
        l.typeShape = null;
    }

    private static void report(String name, IslandLayout l) {
        int cx0 = (l.centerX >> 4) - CHUNKS / 2;
        int cz0 = (l.centerZ >> 4) - CHUNKS / 2;
        for (int i = 0; i < WARMUP; i++) {
            round(cx0, cz0);
        }
        long[] perChunk = new long[ROUNDS];
        for (int i = 0; i < ROUNDS; i++) {
            perChunk[i] = round(cx0, cz0) / (CHUNKS * CHUNKS);
        }
        Arrays.sort(perChunk);
        long median = (perChunk[ROUNDS / 2 - 1] + perChunk[ROUNDS / 2]) / 2;
        System.out.printf("BENCH %s island at %d,%d r=%d mega=%b: median %d ns/chunk (%d chunks, %d rounds)%n",
                name, l.centerX, l.centerZ, l.baseRadius, l.mega, median, CHUNKS * CHUNKS, ROUNDS);
    }

    /** One pass over the area from cold caches; returns elapsed ns. */
    private static long round(int cx0, int cz0) {
        // A different seed then back clears every thread cache keyed by the layout stamp.
        TerrainProbe.useSeed(TerrainProbe.SEED + 1);
        IslandVolume.solidTopY(0, 0);
        TerrainProbe.useSeed(TerrainProbe.SEED);
        int cell = SkyloreConfig.cellSize();
        int minAlt = SkyloreConfig.minIslandAltitude();
        int maxAlt = SkyloreConfig.maxIslandAltitude();
        int minRad = SkyloreConfig.minIslandRadius();
        int maxRad = SkyloreConfig.maxIslandRadius();
        double acc = 0;
        long start = System.nanoTime();
        for (int cx = cx0; cx < cx0 + CHUNKS; cx++) {
            for (int cz = cz0; cz < cz0 + CHUNKS; cz++) {
                int x0 = cx << 4;
                int z0 = cz << 4;
                ChunkGenColumnCache.ensureFor(x0, z0);
                int top = ChunkGenColumnCache.solidTopY(x0, z0, 4);
                if (top == Integer.MIN_VALUE) {
                    continue;
                }
                int topClamp = top == Integer.MAX_VALUE ? TerrainProbe.MIN_Y + TerrainProbe.HEIGHT : top;
                for (int dx = 0; dx <= 16; dx += 4) {
                    for (int dz = 0; dz <= 16; dz += 4) {
                        for (int y = TerrainProbe.MIN_Y; y <= topClamp + 8; y += 8) {
                            acc += IslandVolume.compute(x0 + dx, y, z0 + dz, cell, minAlt, maxAlt, minRad, maxRad);
                        }
                    }
                }
            }
        }
        long elapsed = System.nanoTime() - start;
        sink = acc;
        return elapsed;
    }
}
