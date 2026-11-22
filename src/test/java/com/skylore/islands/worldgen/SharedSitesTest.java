package com.skylore.islands.worldgen;

import com.skylore.islands.config.SkyloreConfig;
import com.skylore.islands.worldgen.IslandFeatures.Type;
import com.skylore.islands.worldgen.density.CellularIslandDensityFunction.IslandLayout;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Feature sites are built once and shared between threads (each thread keeps its own layout objects), and the plain
 * island lookup's waterfall-ledge check gives the same answer as the full site list, whichever thread asks and
 * whether it built the sites or took them from another thread.
 */
class SharedSitesTest {

    private static final int ISLANDS = 6;

    @AfterEach
    void clearConfig() {
        SkyloreConfig.clearTestOverride();
    }

    @Test
    void ledgeAnswerMatchesFullSites() throws Exception {
        check();
    }

    @Test
    void ledgeAnswerMatchesFullSitesOnPackConfig() throws Exception {
        SkyloreConfig.setTestOverride(512, 60, 260, 65, 230);
        check();
    }

    private static void check() throws Exception {
        IslandFeatures.forgetSharedSites();
        TerrainProbe.useSeed(TerrainProbe.SEED + 1);
        TerrainProbe.layoutOfCell(0, 0);
        TerrainProbe.useSeed(TerrainProbe.SEED);
        List<int[]> cells = new ArrayList<>();
        for (int r = 0; r <= 40 && cells.size() < ISLANDS; r++) {
            for (int cx = -r; cx <= r && cells.size() < ISLANDS; cx++) {
                for (int cz = -r; cz <= r && cells.size() < ISLANDS; cz++) {
                    if (Math.max(Math.abs(cx), Math.abs(cz)) != r) {
                        continue;
                    }
                    IslandLayout l = TerrainProbe.layoutOfCell(cx, cz);
                    if (IslandFeatures.eligible(Type.WATERFALL, l) && IslandFeatures.hasSite(l, Type.WATERFALL)) {
                        cells.add(new int[] {cx, cz});
                    }
                }
            }
        }
        assertEquals(ISLANDS, cells.size(), "not enough waterfall islands near the origin");
        // The search built (and shared) hundreds of islands; start again from nothing so only these are built.
        IslandFeatures.forgetSharedSites();
        TerrainProbe.useSeed(TerrainProbe.SEED + 1);
        TerrainProbe.layoutOfCell(0, 0);
        TerrainProbe.useSeed(TerrainProbe.SEED);

        // This thread built every island's sites: its answers, against the full site list.
        List<double[]> built = new ArrayList<>();
        List<boolean[]> answers = new ArrayList<>();
        int ledgeColumns = 0;
        for (int[] c : cells) {
            IslandLayout l = TerrainProbe.layoutOfCell(c[0], c[1]);
            built.add(IslandFeatures.sites(l));
            int[][] cols = columns(l);
            boolean[] a = answers(l, cols);
            answers.add(a);
            assertArrayEquals(fullAnswers(l, cols), a, "ledge answer differs from the full sites on cell " + c[0] + "," + c[1]);
            for (int i = 0; i < a.length; i++) {
                ledgeColumns += a[i] && !body(l, cols[i]) ? 1 : 0;
            }
        }
        assertTrue(ledgeColumns > 100 * ISLANDS, "too few ledge-only columns checked: " + ledgeColumns);

        // Another thread has its own layout objects: it takes the same arrays instead of building, and answers alike.
        onOtherThread(() -> {
            for (int k = 0; k < cells.size(); k++) {
                IslandLayout l = TerrainProbe.layoutOfCell(cells.get(k)[0], cells.get(k)[1]);
                assertNull(l.features, "a fresh thread starts without sites");
                assertSame(built.get(k), IslandFeatures.sites(l), "sites were built again instead of shared");
                assertArrayEquals(answers.get(k), answers(l, columns(l)), "shared sites answer differently");
            }
        });

        // With nothing shared, another thread builds its own copy: equal arrays, equal answers.
        IslandFeatures.forgetSharedSites();
        onOtherThread(() -> {
            for (int k = 0; k < cells.size(); k++) {
                IslandLayout l = TerrainProbe.layoutOfCell(cells.get(k)[0], cells.get(k)[1]);
                double[] s = IslandFeatures.sites(l);
                assertNotSame(built.get(k), s);
                assertArrayEquals(built.get(k), s, "a second build differs");
                assertArrayEquals(answers.get(k), answers(l, columns(l)), "a second build answers differently");
            }
        });
    }

    private static void onOtherThread(Runnable r) throws Exception {
        long seed = com.skylore.islands.worldgen.density.CellularIslandDensityFunction.worldSeed();
        AtomicReference<Throwable> failure = new AtomicReference<>();
        Thread t = new Thread(() -> {
            try {
                TerrainProbe.useSeed(seed);
                r.run();
            } catch (Throwable e) {
                failure.set(e);
            }
        });
        t.start();
        t.join();
        if (failure.get() instanceof Error e) {
            throw e;
        }
        if (failure.get() != null) {
            throw new AssertionError(failure.get());
        }
    }

    /** Columns around every ledge of the layout, then a ring of columns around the island's widest shape. */
    private static int[][] columns(IslandLayout l) {
        List<int[]> out = new ArrayList<>();
        double[] s = IslandFeatures.sites(l);
        double[][] paths = IslandFeatures.paths(l);
        for (int o = 0; o < s.length; o += IslandFeatures.STRIDE) {
            if ((int) s[o + IslandFeatures.TYPE] != Type.WATERFALL.ordinal()) {
                continue;
            }
            double[] d = paths[(int) s[o + IslandFeatures.EXTRA_B]];
            int fo = (int) d[IslandFeatures.RD_FALL];
            int lx = (int) Math.round(d[fo + IslandFeatures.FD_LEDGE_X]);
            int lz = (int) Math.round(d[fo + IslandFeatures.FD_LEDGE_Z]);
            int reach = (int) Math.ceil(d[fo + IslandFeatures.FD_LEDGE_R]) + 6;
            for (int x = lx - reach; x <= lx + reach; x++) {
                for (int z = lz - reach; z <= lz + reach; z++) {
                    out.add(new int[] {x, z});
                }
            }
        }
        double far = l.baseRadius * com.skylore.islands.worldgen.IslandLayout.MAX_SHAPE_SCALE + 60.0;
        for (int i = 0; i < 2000; i++) {
            double a = i * (Math.PI * 2.0 / 2000.0);
            for (double f = 0.6; f <= 1.0; f += 0.1) {
                out.add(new int[] {(int) Math.round(l.centerX + Math.cos(a) * far * f), (int) Math.round(l.centerZ + Math.sin(a) * far * f)});
            }
        }
        return out.toArray(new int[0][]);
    }

    private static boolean[] answers(IslandLayout l, int[][] cols) {
        boolean[] out = new boolean[cols.length];
        for (int i = 0; i < cols.length; i++) {
            var w = com.skylore.islands.worldgen.IslandLayout.warpedPoint(cols[i][0], cols[i][1], SkyloreConfig.cellSize());
            out[i] = com.skylore.islands.worldgen.IslandLayout.columnOnIslandOrExtra(l, cols[i][0], cols[i][1], w.wx, w.wz);
        }
        return out;
    }

    private static boolean body(IslandLayout l, int[] c) {
        var w = com.skylore.islands.worldgen.IslandLayout.warpedPoint(c[0], c[1], SkyloreConfig.cellSize());
        return com.skylore.islands.worldgen.IslandLayout.columnOnIslandOrExtra(l, w.wx, w.wz);
    }

    /** The body, or any WATERFALL site's ledge disc grown by LEDGE_ISLAND_GROW, read straight from the site list. */
    private static boolean[] fullAnswers(IslandLayout l, int[][] cols) {
        double[] s = IslandFeatures.sites(l);
        double[][] paths = IslandFeatures.paths(l);
        boolean[] out = new boolean[cols.length];
        for (int i = 0; i < cols.length; i++) {
            int x = cols[i][0];
            int z = cols[i][1];
            var w = com.skylore.islands.worldgen.IslandLayout.warpedPoint(x, z, SkyloreConfig.cellSize());
            boolean on = com.skylore.islands.worldgen.IslandLayout.columnOnIslandOrExtra(l, w.wx, w.wz);
            for (int o = 0; o < s.length && !on; o += IslandFeatures.STRIDE) {
                if ((int) s[o + IslandFeatures.TYPE] != Type.WATERFALL.ordinal()) {
                    continue;
                }
                double[] d = paths[(int) s[o + IslandFeatures.EXTRA_B]];
                int fo = (int) d[IslandFeatures.RD_FALL];
                double dx = x - d[fo + IslandFeatures.FD_LEDGE_X];
                double dz = z - d[fo + IslandFeatures.FD_LEDGE_Z];
                double r = d[fo + IslandFeatures.FD_LEDGE_R] + IslandFeatures.LEDGE_ISLAND_GROW;
                on = dx * dx + dz * dz < r * r;
            }
            out[i] = on;
        }
        return out;
    }
}
