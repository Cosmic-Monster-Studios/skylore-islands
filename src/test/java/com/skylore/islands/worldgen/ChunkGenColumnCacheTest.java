package com.skylore.islands.worldgen;

import com.skylore.islands.config.SkyloreConfig;
import com.skylore.islands.worldgen.density.CellularIslandDensityFunction.IslandLayout;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ChunkGenColumnCacheTest {
    private static final int HALF = 40;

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

    /** Runs {@code work} on a thread of its own, whose caches start empty, with the test's config and seed. */
    private static <T> T cold(Supplier<T> work) {
        AtomicReference<T> out = new AtomicReference<>();
        AtomicReference<Throwable> failed = new AtomicReference<>();
        Thread t = new Thread(() -> {
            try {
                TerrainProbe.useSeed(TerrainProbe.SEED);
                out.set(work.get());
            } catch (Throwable e) {
                failed.set(e);
            }
        });
        t.start();
        try {
            t.join();
        } catch (InterruptedException e) {
            throw new RuntimeException(e);
        }
        if (failed.get() != null) {
            throw new RuntimeException(failed.get());
        }
        return out.get();
    }

    /** True for a chunk judged to hold island only through an islet near it: none of its sampled columns is land. */
    private static boolean isletOnly(int cx, int cz) {
        return com.skylore.islands.worldgen.IslandLayout.chunkMightContainIsland(cx, cz)
                && !com.skylore.islands.worldgen.IslandLayout.chunkHasSampledIslandColumn(cx, cz);
    }

    /** Every column's state and every fill over a chunk, after the cache was prepared for it, as one string. */
    private static String fills(int cx, int cz, int y0, int y1) {
        StringBuilder b = new StringBuilder();
        for (int x = cx << 4; x < (cx << 4) + 16; x++) {
            for (int z = cz << 4; z < (cz << 4) + 16; z++) {
                ChunkGenColumnCache.ensureFor(x, z);
                b.append(ChunkGenColumnCache.isActiveFor(x, z) ? 'A' : '-');
                for (int y = y0; y <= y1; y++) {
                    b.append((char) ('0' + ChunkGenColumnCache.noiseFill(x, y, z)));
                }
            }
        }
        return b.toString();
    }

    /**
     * A chunk's column cache comes out the same whatever chunk the thread prepared before it: after an islet-only
     * chunk (judged to hold island, its columns all off it), a cascade island's chunk with a floor patch in it is
     * active and fills just as on a thread that never saw the islet's chunk.
     */
    @Test
    void sameAfterAnIsletOnlyChunk() {
        int[] islet = null;
        int[] body = null;
        int y0 = 0;
        int y1 = 0;
        for (int r = 0; r <= HALF && (islet == null || body == null); r++) {
            for (int i = -r; i <= r; i++) {
                for (int k = -r; k <= r; k++) {
                    if (Math.max(Math.abs(i), Math.abs(k)) != r) {
                        continue;
                    }
                    IslandLayout l = TerrainProbe.layoutOfCell(i, k);
                    if (l == null || l.archetype < 0) {
                        continue;
                    }
                    for (int o = 0; islet == null && o < l.islets.length;
                            o += com.skylore.islands.worldgen.IslandLayout.ISLET_STRIDE) {
                        long[] c = com.skylore.islands.worldgen.IslandLayout.unwarp(l.islets[o], l.islets[o + 1]);
                        int cx = (int) c[0] >> 4;
                        int cz = (int) c[1] >> 4;
                        for (int dx = -1; dx <= 1 && islet == null; dx++) {
                            for (int dz = -1; dz <= 1 && islet == null; dz++) {
                                int ax = cx + dx;
                                int az = cz + dz;
                                if (cold(() -> isletOnly(ax, az))) {
                                    islet = new int[] {ax, az};
                                }
                            }
                        }
                    }
                    if (body == null && IslandType.isCascade(l)) {
                        body = floorChunk(l);
                        if (body != null) {
                            y0 = l.altitude - 40;
                            y1 = l.altitude + 40;
                        }
                    }
                }
            }
        }
        assertNotNull(islet, "no islet-only chunk");
        assertNotNull(body, "no cascade chunk with a floor patch");
        int[] a = islet;
        int[] c = body;
        int lo = y0;
        int hi = y1;
        String alone = cold(() -> fills(c[0], c[1], lo, hi));
        String after = cold(() -> {
            fills(a[0], a[1], lo, hi);
            return fills(c[0], c[1], lo, hi);
        });
        assertTrue(alone.indexOf('A') >= 0 && alone.indexOf('0' + ChunkGenColumnCache.FILL_FLOOR) >= 0,
                "the cascade chunk holds no floor");
        assertEquals(alone, after, "chunk " + c[0] + "," + c[1] + " fills differently after islet-only chunk " + a[0]
                + "," + a[1]);
    }

    /** A chunk over cascade island {@code l}'s lake, one no islet reaches, with a floor patch in it; null if none. */
    private static int[] floorChunk(IslandLayout l) {
        long[] c = com.skylore.islands.worldgen.IslandLayout.unwarp(l.centerX, l.centerZ);
        List<int[]> near = new ArrayList<>();
        for (int dx = -6; dx <= 6; dx++) {
            for (int dz = -6; dz <= 6; dz++) {
                near.add(new int[] {((int) c[0] >> 4) + dx, ((int) c[1] >> 4) + dz});
            }
        }
        for (int[] ch : near) {
            boolean floor = cold(() -> {
                if (com.skylore.islands.worldgen.IslandLayout.isletLayoutNearChunk(ch[0], ch[1]) != null) {
                    return false;
                }
                for (int x = ch[0] << 4; x < (ch[0] << 4) + 16; x++) {
                    for (int z = ch[1] << 4; z < (ch[1] << 4) + 16; z++) {
                        ChunkGenColumnCache.ensureFor(x, z);
                        for (int y = l.altitude - 40; y <= l.altitude + 40; y++) {
                            if (ChunkGenColumnCache.noiseFill(x, y, z) == ChunkGenColumnCache.FILL_FLOOR) {
                                return true;
                            }
                        }
                    }
                }
                return false;
            });
            if (floor) {
                return ch;
            }
        }
        return null;
    }
}
