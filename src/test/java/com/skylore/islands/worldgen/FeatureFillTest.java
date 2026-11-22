package com.skylore.islands.worldgen;

import com.skylore.islands.config.SkyloreConfig;
import com.skylore.islands.worldgen.IslandFeatures.Type;
import com.skylore.islands.worldgen.density.CellularIslandDensityFunction.IslandLayout;
import com.skylore.islands.worldgen.density.CellularIslandDensityFunction.WaterColumn;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Ponds, rivers and hot springs build no tall artificial mounds: anywhere in a feature's reach, the ground it builds (its shaped
 * surface, or the bank's floor patch where that stands higher) is at most {@link #MAX_FILL} blocks over the natural
 * surface. Measured over 40 ponds, 20 rivers and 16 spring chains near the origin, under the default config and the pack's.
 */
class FeatureFillTest {

    private static final int PONDS = 40;
    private static final int RIVERS = 20;
    private static final int SPRINGS = 16;
    private static final int MAX_FILL = 3;

    @AfterEach
    void clearConfig() {
        SkyloreConfig.clearTestOverride();
    }

    @Test
    void fillStaysLow() {
        check("default");
    }

    @Test
    void fillStaysLowOnPackConfig() {
        SkyloreConfig.setTestOverride(512, 60, 260, 65, 230);
        check("pack");
    }

    /** A feature: its layout, and a predicate over columns of its reach, with the reach's block box. */
    private record Feature(IslandLayout layout, Type type, int offset, int minX, int minZ, int maxX, int maxZ) {
        boolean inReach(int x, int z) {
            double[] s = IslandFeatures.sites(layout);
            if (type == Type.POND) {
                double r = IslandFeatures.pondReach(s[offset + IslandFeatures.EXTRA_A]);
                return Math.hypot(x - s[offset + IslandFeatures.HEADING], z - s[offset + IslandFeatures.EXTRA_B]) < r;
            }
            if (type == Type.SPRING) {
                double[] d = IslandFeatures.springData(s, offset, IslandFeatures.paths(layout));
                for (int i = 0; i < (int) d[IslandFeatures.SD_POOLS]; i++) {
                    int q = IslandFeatures.SD_HEADER + i * IslandFeatures.SD_STRIDE;
                    if (Math.hypot(x - d[q + IslandFeatures.SP_X], z - d[q + IslandFeatures.SP_Z])
                            < IslandFeatures.springPoolReach(d[q + IslandFeatures.SP_R])) {
                        return true;
                    }
                }
                return false;
            }
            double[] d = IslandFeatures.riverData(s, offset, IslandFeatures.paths(layout));
            return IslandFeatures.riverNearest(d, x, z)[0] < IslandFeatures.riverReach(d)
                    || Math.hypot(x - d[IslandFeatures.RD_POOL_X], z - d[IslandFeatures.RD_POOL_Z]) < IslandFeatures.riverPoolReach(d);
        }

        String where() {
            return type + " in " + minX + "," + minZ + ".." + maxX + "," + maxZ + " on cell " + layout.cellX + "," + layout.cellZ;
        }
    }

    private static List<Feature> featuresNearOrigin() {
        TerrainProbe.useSeed(TerrainProbe.SEED + 1);
        TerrainProbe.layoutOfCell(0, 0);
        TerrainProbe.useSeed(TerrainProbe.SEED);
        List<Feature> out = new ArrayList<>();
        int ponds = 0;
        int rivers = 0;
        int springs = 0;
        for (int r = 0; r <= 60 && (ponds < PONDS || rivers < RIVERS || springs < SPRINGS); r++) {
            for (int cx = -r; cx <= r; cx++) {
                for (int cz = -r; cz <= r; cz++) {
                    if (Math.max(Math.abs(cx), Math.abs(cz)) != r) {
                        continue;
                    }
                    IslandLayout l = TerrainProbe.layoutOfCell(cx, cz);
                    if (l == null) {
                        continue;
                    }
                    double[] s = IslandFeatures.sites(l);
                    for (int o = 0; o < s.length; o += IslandFeatures.STRIDE) {
                        int type = (int) s[o + IslandFeatures.TYPE];
                        if (type == Type.POND.ordinal() && ponds < PONDS) {
                            int bx = (int) s[o + IslandFeatures.HEADING];
                            int bz = (int) s[o + IslandFeatures.EXTRA_B];
                            int reach = (int) Math.ceil(IslandFeatures.pondReach(s[o + IslandFeatures.EXTRA_A]));
                            out.add(new Feature(l, Type.POND, o, bx - reach, bz - reach, bx + reach, bz + reach));
                            ponds++;
                        } else if (type == Type.SPRING.ordinal() && springs < SPRINGS) {
                            double[] d = IslandFeatures.springData(s, o, IslandFeatures.paths(l));
                            out.add(new Feature(l, Type.SPRING, o, (int) Math.floor(d[IslandFeatures.SD_MIN_X]),
                                    (int) Math.floor(d[IslandFeatures.SD_MIN_Z]), (int) Math.ceil(d[IslandFeatures.SD_MAX_X]),
                                    (int) Math.ceil(d[IslandFeatures.SD_MAX_Z])));
                            springs++;
                        } else if (type == Type.RIVER.ordinal() && rivers < RIVERS) {
                            double[] d = IslandFeatures.riverData(s, o, IslandFeatures.paths(l));
                            out.add(new Feature(l, Type.RIVER, o, (int) d[IslandFeatures.RD_MIN_X], (int) d[IslandFeatures.RD_MIN_Z],
                                    (int) d[IslandFeatures.RD_MAX_X], (int) d[IslandFeatures.RD_MAX_Z]));
                            rivers++;
                        }
                    }
                }
            }
        }
        assertEquals(PONDS, ponds, "not enough ponds");
        assertEquals(RIVERS, rivers, "not enough rivers");
        assertEquals(SPRINGS, springs, "not enough springs");
        return out;
    }

    private static void check(String config) {
        int[] worst = {Integer.MIN_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE};
        String[] where = {"", "", ""};
        int columns = 0;
        for (Feature f : featuresNearOrigin()) {
            IslandLayout l = f.layout;
            for (int x = f.minX; x <= f.maxX; x++) {
                for (int z = f.minZ; z <= f.maxZ; z++) {
                    if (!f.inReach(x, z)) {
                        continue;
                    }
                    IslandLayout own = com.skylore.islands.worldgen.IslandLayout.layoutContaining(x, z);
                    if (own == null || own.cellX != l.cellX || own.cellZ != l.cellZ) {
                        continue;
                    }
                    double[] ns = RiverTest.naturalAndShaped(l, x, z);
                    if (ns == null) {
                        continue;
                    }
                    int natural = (int) Math.floor(l.altitude + ns[0]);
                    int built = (int) Math.floor(l.altitude + ns[1]);
                    var w = com.skylore.islands.worldgen.IslandLayout.warpedPoint(x, z, SkyloreConfig.cellSize());
                    WaterColumn wc = IslandFeatures.waterColumn(l, x, z, w.wx, w.wz);
                    if (wc != null && wc.seabedY > wc.waterLevel) {
                        // A dry bank column: the floor patch builds it up to its seabed.
                        built = Math.max(built, wc.seabedY);
                    } else if (wc != null && f.type == Type.SPRING) {
                        // A spring pool: its bed's floor patch, which stands over natural ground on a downhill side.
                        built = Math.max(built, wc.seabedY);
                    }
                    columns++;
                    int k = f.type == Type.POND ? 0 : f.type == Type.RIVER ? 1 : 2;
                    if (built - natural > worst[k]) {
                        worst[k] = built - natural;
                        where[k] = x + "," + z + " (natural " + natural + ", built " + built + "), " + f.where();
                    }
                }
            }
        }
        System.out.println("max fill on " + config + " config: ponds " + worst[0] + " at " + where[0] + "; rivers " + worst[1]
                + " at " + where[1] + "; springs " + worst[2] + " at " + where[2] + " over " + columns + " columns");
        assertTrue(columns > 10000, "too few columns: " + columns);
        assertTrue(worst[0] <= MAX_FILL, "pond fill of " + worst[0] + " at " + where[0]);
        assertTrue(worst[1] <= MAX_FILL, "river fill of " + worst[1] + " at " + where[1]);
        assertTrue(worst[2] <= MAX_FILL, "spring fill of " + worst[2] + " at " + where[2]);
    }
}
