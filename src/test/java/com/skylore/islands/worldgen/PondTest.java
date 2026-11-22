package com.skylore.islands.worldgen;

import com.skylore.islands.config.SkyloreConfig;
import com.skylore.islands.worldgen.IslandFeatures.Type;
import com.skylore.islands.worldgen.density.CellularIslandDensityFunction.IslandLayout;
import com.skylore.islands.worldgen.density.CellularIslandDensityFunction.WaterColumn;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Ponds read against the terrain the game actually builds: {@link TerrainProbe#solid} for stone, and the
 * production {@link ChunkGenColumnCache#basinFill} for what noise fill puts into the air (fluid or a floor patch).
 */
class PondTest {

    private static final int PONDS = 30;
    private static final int[][] SIDES = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};

    /** A pond site with the layout it sits on and its centre column. */
    private record Pond(IslandLayout layout, int offset, int bx, int bz) {
        double[] sites() {
            return IslandFeatures.sites(layout);
        }

        int level() {
            return (int) sites()[offset + IslandFeatures.LEVEL];
        }

        /** Half-width of the box that holds every water column of the pond. */
        int reach() {
            double r = sites()[offset + IslandFeatures.EXTRA_A];
            return (int) Math.ceil(r * (1.0 + IslandFeatures.POND_WOBBLE) + IslandFeatures.POND_SHORE_RING) + 3;
        }

        String where() {
            return "pond at " + bx + "," + bz + " level " + level() + " on cell " + layout.cellX + "," + layout.cellZ;
        }
    }

    private static List<Pond> ponds;

    @BeforeAll
    static void findPonds() {
        TerrainProbe.useSeed(TerrainProbe.SEED + 1);
        TerrainProbe.layoutOfCell(0, 0);
        com.skylore.islands.worldgen.IslandLayout.layoutContaining(0, 0);
        TerrainProbe.useSeed(TerrainProbe.SEED);
        ponds = new ArrayList<>();
        for (int r = 0; r <= 30 && ponds.size() < PONDS; r++) {
            for (int cx = -r; cx <= r && ponds.size() < PONDS; cx++) {
                for (int cz = -r; cz <= r && ponds.size() < PONDS; cz++) {
                    if (Math.max(Math.abs(cx), Math.abs(cz)) != r) {
                        continue;
                    }
                    IslandLayout l = TerrainProbe.layoutOfCell(cx, cz);
                    if (l == null) {
                        continue;
                    }
                    double[] s = IslandFeatures.sites(l);
                    for (int o = 0; o < s.length && ponds.size() < PONDS; o += IslandFeatures.STRIDE) {
                        if ((int) s[o + IslandFeatures.TYPE] == Type.POND.ordinal()) {
                            ponds.add(new Pond(l, o, (int) s[o + IslandFeatures.HEADING], (int) s[o + IslandFeatures.EXTRA_B]));
                        }
                    }
                }
            }
        }
        assertEquals(PONDS, ponds.size(), "not enough ponds near the origin");
    }

    /** The pond's own water column at a block column, or null. */
    private static WaterColumn pondColumn(Pond p, int x, int z) {
        com.skylore.islands.worldgen.IslandLayout.WarpedPoint w =
                com.skylore.islands.worldgen.IslandLayout.warpedPoint(x, z, SkyloreConfig.cellSize());
        return IslandFeatures.waterColumn(p.layout, x, z, w.wx, w.wz);
    }

    private static int fill(int x, int y, int z) {
        ChunkGenColumnCache.ensureFor(x, z);
        return ChunkGenColumnCache.basinFill(x, y, z);
    }

    /** Stone, the floor patch, or fluid: anything water does not flow into. */
    private static boolean holds(int x, int y, int z) {
        return TerrainProbe.solid(x, y, z) || fill(x, y, z) != ChunkGenColumnCache.FILL_NONE;
    }

    @Test
    void containmentHolds() {
        for (Pond p : ponds) {
            int level = p.level();
            int reach = p.reach();
            int columns = 0;
            int surfaceFluid = 0;
            for (int x = p.bx - reach; x <= p.bx + reach; x++) {
                for (int z = p.bz - reach; z <= p.bz + reach; z++) {
                    WaterColumn w = pondColumn(p, x, z);
                    if (w == null) {
                        continue;
                    }
                    columns++;
                    assertEquals(level, w.waterLevel, "one level per pond: " + p.where());
                    assertEquals(w.waterLevel, IslandWater.waterColumnAt(x, z).waterLevel,
                            "the game reads the pond's water at " + x + "," + z + ", " + p.where());
                    // The brief's probe-only rule, for columns that can hold water. By construction their neighbours
                    // are bowl or shore-ring columns, so this clause should never find a dry neighbour to test; it
                    // guards that construction. The real pin is the fluid loop below: probe stone plus floor patch.
                    for (int[] d : w.seabedY >= level ? new int[0][] : SIDES) {
                        int nx = x + d[0];
                        int nz = z + d[1];
                        if (pondColumn(p, nx, nz) == null) {
                            assertTrue(TerrainProbe.solid(nx, level, nz),
                                    "air at the level beside water column " + x + "," + z + " at " + nx + "," + nz + ", " + p.where());
                        }
                    }
                    // Every fluid block noise fill places: nothing it can flow into beside or below it.
                    for (int y = w.seabedY + 1; y <= level; y++) {
                        if (TerrainProbe.solid(x, y, z) || fill(x, y, z) != ChunkGenColumnCache.FILL_FLUID) {
                            continue;
                        }
                        assertTrue(holds(x, y - 1, z), "fluid over air at " + x + "," + y + "," + z + ", " + p.where());
                        for (int[] d : SIDES) {
                            assertTrue(holds(x + d[0], y, z + d[1]),
                                    "fluid beside air at " + x + "," + y + "," + z + " toward " + d[0] + "," + d[1] + ", " + p.where());
                            WaterColumn other = IslandWater.waterColumnAt(x + d[0], z + d[1]);
                            assertTrue(other == null || pondColumn(p, x + d[0], z + d[1]) != null,
                                    "pond fluid touches other water at " + x + "," + z + ", " + p.where());
                        }
                        if (y == level && !TerrainProbe.solid(x, y + 1, z) && fill(x, y + 1, z) == ChunkGenColumnCache.FILL_NONE) {
                            surfaceFluid++;
                        }
                    }
                }
            }
            assertTrue(columns > 0, "no water columns: " + p.where());
            assertTrue(surfaceFluid >= 15, "only " + surfaceFluid + " open water blocks: " + p.where());
        }
    }

    @Test
    void waterNotFloating() {
        for (Pond p : ponds) {
            int reach = p.reach();
            for (int x = p.bx - reach; x <= p.bx + reach; x++) {
                for (int z = p.bz - reach; z <= p.bz + reach; z++) {
                    WaterColumn w = pondColumn(p, x, z);
                    if (w == null) {
                        continue;
                    }
                    int surface = TerrainProbe.surfaceY(x, z);
                    assertTrue(TerrainProbe.solid(x, w.seabedY, z) || w.seabedY - surface <= 4,
                            "seabed " + w.seabedY + " over surface " + surface + " at " + x + "," + z + ", " + p.where());
                }
            }
        }
    }

    /**
     * A crash crater centred on dry ground just past a pond's shore would carve through the bank, so crash sites
     * treat the pond out to its bank as blocked. Measured on real ponds, at the first column past the shore ring.
     */
    @Test
    void crashCraterKeepsClearOfPonds() {
        double crater = SkyloreConfig.crashCraterRadius() + CrashSiteBuilder.FEATURE_MARGIN;
        int checked = 0;
        for (Pond p : ponds) {
            double[] s = p.sites();
            for (int i = 0; i < 8; i++) {
                double a = i * (Math.PI / 4);
                double cos = Math.cos(a);
                double sin = Math.sin(a);
                double rw = IslandFeatures.pondOutline(s, p.offset, cos, sin);
                for (double d = rw; d < rw + 10; d += 0.5) {
                    int x = (int) Math.round(p.bx + cos * d);
                    int z = (int) Math.round(p.bz + sin * d);
                    if (pondColumn(p, x, z) != null || IslandWater.waterColumnAt(x, z) != null) {
                        continue;
                    }
                    // First dry column past the shore ring: no water at the centre, so only the footprint can block it.
                    assertTrue(CrashSiteBuilder.blockedColumn(x, z, crater),
                            "crater at " + x + "," + z + " would cut the bank of " + p.where());
                    assertTrue(IslandFeatures.featureNear(x, z, crater), p.where());
                    checked++;
                    break;
                }
            }
            // Well past the bank plus a crater radius, the pond no longer blocks (unless another feature is near).
            int fx = p.bx + (int) Math.ceil(IslandFeatures.pondBankRadius(s[p.offset + IslandFeatures.EXTRA_A]) + crater + 2);
            if (com.skylore.islands.worldgen.IslandLayout.layoutContaining(fx, p.bz) == p.layout && !otherPondNear(p, fx, p.bz, crater)) {
                assertFalse(IslandFeatures.featureNear(fx, p.bz, crater), "far column blocked: " + p.where());
            }
        }
        assertTrue(checked > PONDS * 6, "too few shore columns checked: " + checked);
    }

    private static boolean otherPondNear(Pond p, int x, int z, double reach) {
        double[] s = p.sites();
        for (int o = 0; o < s.length; o += IslandFeatures.STRIDE) {
            if (o != p.offset && Math.hypot(x - s[o + IslandFeatures.HEADING], z - s[o + IslandFeatures.EXTRA_B])
                    < IslandFeatures.pondBankRadius(s[o + IslandFeatures.EXTRA_A]) + reach) {
                return true;
            }
        }
        return false;
    }

    /** No perfectly round ponds: the outline swings by a clear margin around every pond. */
    @Test
    void outlinesAreNotRound() {
        for (Pond p : ponds) {
            double min = Double.MAX_VALUE;
            double max = 0;
            for (int i = 0; i < 64; i++) {
                double a = i * (Math.PI * 2.0 / 64);
                double r = IslandFeatures.pondOutline(p.sites(), p.offset, Math.cos(a), Math.sin(a));
                min = Math.min(min, r);
                max = Math.max(max, r);
            }
            assertTrue(max / min >= 1.1, "round outline " + min + " to " + max + ": " + p.where());
            double r = p.sites()[p.offset + IslandFeatures.EXTRA_A];
            assertTrue(min >= r * (1.0 - IslandFeatures.POND_WOBBLE) - 1e-9 && max <= r * (1.0 + IslandFeatures.POND_WOBBLE) + 1e-9,
                    "outline outside +-20%: " + p.where());
        }
    }

    /** Values from the brief: radius 6 to 14, centre depth 2 to 5, water a block under the lowest rim point. */
    @Test
    void sitesUseBriefValues() {
        for (Pond p : ponds) {
            double[] s = p.sites();
            double r = s[p.offset + IslandFeatures.EXTRA_A];
            double depth = IslandFeatures.pondDepth(s, p.offset);
            assertTrue(r >= 6 && r <= 14, "radius " + r + ": " + p.where());
            assertTrue(depth >= 2 && depth <= 5, "depth " + depth + ": " + p.where());
            // The placer radius is warped; it must cover every column containment relies on, out to the bank.
            double reach = IslandFeatures.pondBankRadius(r);
            for (int i = 0; i < 96; i++) {
                double a = i * (Math.PI * 2.0 / 96);
                for (double f = 0.25; f <= 1.0; f += 0.25) {
                    int x = (int) Math.round(p.bx + Math.cos(a) * reach * f);
                    int z = (int) Math.round(p.bz + Math.sin(a) * reach * f);
                    var w = com.skylore.islands.worldgen.IslandLayout.warpedPoint(x, z, SkyloreConfig.cellSize());
                    assertTrue(Math.hypot(w.wx - s[p.offset + IslandFeatures.X], w.wz - s[p.offset + IslandFeatures.Z])
                            <= s[p.offset + IslandFeatures.RADIUS], "placer radius misses column " + x + "," + z + ": " + p.where());
                }
            }
            // The site's warped centre is its centre column's warped position.
            var c = com.skylore.islands.worldgen.IslandLayout.warpedPoint(p.bx, p.bz, SkyloreConfig.cellSize());
            assertEquals(c.wx, s[p.offset + IslandFeatures.X], 1e-9, p.where());
            assertEquals(c.wz, s[p.offset + IslandFeatures.Z], 1e-9, p.where());
        }
    }

    private static double damping(Pond p, int x, int z) {
        var w = com.skylore.islands.worldgen.IslandLayout.warpedPoint(x, z, SkyloreConfig.cellSize());
        return IslandFeatures.noiseDamping(p.layout, x, z, w.wx, w.wz);
    }

    /** 3D noise is damped to a quarter over the pond and climbs back toward full by 2.2 radii. */
    @Test
    void noiseDampedOverPonds() {
        for (Pond p : ponds) {
            double r = p.sites()[p.offset + IslandFeatures.EXTRA_A];
            assertEquals(0.25, damping(p, p.bx, p.bz), 1e-9, p.where());
            assertEquals(0.25, damping(p, p.bx + (int) Math.floor(1.59 * r), p.bz), 1e-9, p.where());
            double mid = damping(p, p.bx + (int) Math.round(1.9 * r), p.bz);
            assertTrue(mid > 0.25 && mid < 1.0, p.where());
        }
    }
}
