package com.skylore.islands.worldgen;

import com.skylore.islands.config.SkyloreConfig;
import com.skylore.islands.worldgen.density.CellularIslandDensityFunction.IslandLayout;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/** Run with ./gradlew benchTest. Prints median ns per chunk of corner density evaluation. */
@Tag("bench")
class TerrainBenchTest {
    private static final int CHUNKS = 24;
    private static final int WARMUP = 3;
    private static final int ROUNDS = 10;
    private static volatile double sink;

    @Test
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

    @Test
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
     * Median ms of each once-per-island build of the five newer types, from cold: the shared builds are dropped and the
     * config generation moved before every round, so each round works the shape and the lights out again.
     */
    @Test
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
