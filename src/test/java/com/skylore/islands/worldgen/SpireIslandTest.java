package com.skylore.islands.worldgen;

import com.skylore.islands.config.SkyloreConfig;
import com.skylore.islands.worldgen.density.CellularIslandDensityFunction.IslandLayout;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SpireIslandTest {
    private static final int HALF = 100;
    /** Spires walked at block level by the slower tests. */
    private static final int SAMPLE = 10;

    @BeforeEach
    void pack() {
        SkyloreConfig.setTestOverride(512, 60, 260, 65, 230);
        TerrainProbe.useSeed(TerrainProbe.SEED);
    }

    @AfterEach
    void reset() {
        SkyloreConfig.clearTestOverride();
        SkyloreConfig.setIslandTypeChanceOverride(IslandType.SPIRE, null);
        TerrainProbe.useSeed(TerrainProbe.SEED);
    }

    private static List<IslandLayout> spires(int max) {
        List<IslandLayout> out = new ArrayList<>();
        for (int cx = -HALF; cx < HALF && out.size() < max; cx++) {
            for (int cz = -HALF; cz < HALF && out.size() < max; cz++) {
                IslandLayout l = TerrainProbe.layoutOfCell(cx, cz);
                if (l != null && l.archetype >= 0 && IslandType.isSpire(l)) {
                    out.add(l);
                }
            }
        }
        return out;
    }

    /** Spires spread over the radius range, smallest and largest included. */
    private static List<IslandLayout> sample() {
        List<IslandLayout> all = new ArrayList<>(spires(Integer.MAX_VALUE));
        all.sort((a, b) -> Integer.compare(a.baseRadius, b.baseRadius));
        List<IslandLayout> out = new ArrayList<>();
        for (int i = 0; i < SAMPLE && i < all.size(); i++) {
            out.add(all.get(i * (all.size() - 1) / Math.max(1, SAMPLE - 1)));
        }
        return out;
    }

    /** The interpolated terrain over a box round one spire, as TerrainProbe reads it but from cached corners. */
    static final class Terrain {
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

        Terrain(int centreX, int centreZ, int half, int fromY, int toY) {
            minX = centreX - half;
            minZ = centreZ - half;
            minY = fromY;
            sizeX = half * 2 + 1;
            sizeZ = half * 2 + 1;
            sizeY = Math.min(TerrainProbe.MAX_Y - 1, toY) - minY;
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
        }

        private double corner(int i, int j, int k) {
            return corners[(i * ncz + k) * ncy + j];
        }

        boolean inside(int x, int y, int z) {
            return x >= minX && x < minX + sizeX && z >= minZ && z < minZ + sizeZ && y >= minY && y < minY + sizeY;
        }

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

        /** Highest solid y of the column inside the box, Integer.MIN_VALUE if none. */
        int top(int x, int z) {
            for (int y = minY + sizeY - 1; y >= minY; y--) {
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

    private static Terrain terrainOf(IslandLayout l) {
        int[] c = SpireIsland.topCentre(l);
        return new Terrain(c[0], c[2], (int) Math.ceil(SpireIsland.footRadius(l)) + 12, l.altitude, c[1] + 12);
    }

    /** The top of the island's skirt the spire's height is measured from. */
    private static int skirtY(IslandLayout l) {
        return l.altitude + IslandSurface.plainIslandHeight(l);
    }

    @Test
    void spiresExist() {
        assertTrue(spires(Integer.MAX_VALUE).size() >= 20, "spires " + spires(Integer.MAX_VALUE).size());
    }

    @Test
    void spireTopIsRealBlocks() {
        for (IslandLayout l : spires(Integer.MAX_VALUE)) {
            int[] c = SpireIsland.topCentre(l);
            int surface = TerrainProbe.surfaceY(c[0], c[2]);
            String who = "spire at " + l.centerX + "," + l.centerZ + " r=" + l.baseRadius + " alt=" + l.altitude;
            assertTrue(Math.abs(surface - c[1]) <= 2, who + ": surface " + surface + " designed " + c[1]);
            assertTrue(surface >= skirtY(l) + SpireIsland.MIN_RISE, who + ": surface " + surface + " skirt " + skirtY(l));
            assertTrue(surface <= 304, who + ": surface " + surface);
        }
    }

    @Test
    void spireTopIsRealBlocksUnderALowAltitudeCap() {
        // A low maxIslandAltitude puts maxAlt + the usual pad well under a spire's top.
        SkyloreConfig.setTestOverride(512, 20, 100, 65, 230);
        TerrainProbe.useSeed(TerrainProbe.SEED);
        List<IslandLayout> found = spires(6);
        assertTrue(found.size() >= 3, "spires " + found.size());
        int overPad = 0;
        for (IslandLayout l : found) {
            int[] c = SpireIsland.topCentre(l);
            if (c[1] > SkyloreConfig.maxIslandAltitude() + com.skylore.islands.worldgen.IslandLayout.Y_PAD_ABOVE) {
                overPad++;
            }
            int surface = TerrainProbe.surfaceY(c[0], c[2]);
            assertTrue(Math.abs(surface - c[1]) <= 2, "spire at " + l.centerX + "," + l.centerZ + ": surface " + surface
                    + " designed " + c[1]);
        }
        assertTrue(overPad > 0, "no spire reaches over maxAlt + the usual pad");
    }

    @Test
    void fillBandAndColumnTopsCoverTheSpire() {
        for (IslandLayout l : sample()) {
            int[] c = SpireIsland.topCentre(l);
            int r = (int) Math.ceil(SpireIsland.footRadius(l));
            for (int chunkX = (c[0] - r) >> 4; chunkX <= (c[0] + r) >> 4; chunkX++) {
                for (int chunkZ = (c[2] - r) >> 4; chunkZ <= (c[2] + r) >> 4; chunkZ++) {
                    int x0 = chunkX << 4;
                    int z0 = chunkZ << 4;
                    ChunkGenColumnCache.ensureFor(x0, z0);
                    int band = ChunkGenColumnCache.solidTopY(x0, z0, 4);
                    int highest = Integer.MIN_VALUE;
                    for (int dx = 0; dx < 16; dx++) {
                        for (int dz = 0; dz < 16; dz++) {
                            highest = Math.max(highest, TerrainProbe.surfaceY(x0 + dx, z0 + dz));
                        }
                    }
                    assertTrue(band >= highest, "chunk " + chunkX + "," + chunkZ + " fill band " + band + " under " + highest);
                    for (int dx = 0; dx <= 16; dx += 4) {
                        for (int dz = 0; dz <= 16; dz += 4) {
                            int top = IslandVolume.solidTopY(x0 + dx, z0 + dz);
                            int real = TerrainProbe.surfaceY(x0 + dx, z0 + dz);
                            assertTrue(top >= real, "column " + (x0 + dx) + "," + (z0 + dz) + " solidTopY " + top + " under " + real);
                        }
                    }
                }
            }
            int[] ticket = com.skylore.islands.worldgen.IslandLayout.sampleIslandYBand(c[0] >> 4, c[2] >> 4);
            assertNotNull(ticket);
            assertTrue(ticket[1] >= c[1], "ticket band top " + ticket[1] + " under the spire's top " + c[1]);
        }
    }

    @Test
    void tallAndNarrow() {
        for (IslandLayout l : spires(Integer.MAX_VALUE)) {
            Terrain t = terrainOf(l);
            int[] c = SpireIsland.topCentre(l);
            int summit = t.top(c[0], c[2]);
            String who = "spire at " + l.centerX + "," + l.centerZ + " r=" + l.baseRadius;
            // The connected area within 5 blocks of the summit. The ledge's last stretch climbs into that band beside
            // the summit; it is the way up, not the top, so ledge columns past the summit's edge are left out.
            Set<Long> seen = new HashSet<>();
            ArrayDeque<int[]> queue = new ArrayDeque<>();
            queue.add(new int[] {c[0], c[2]});
            seen.add(key(c[0], c[2]));
            int minX = c[0];
            int maxX = c[0];
            int minZ = c[2];
            int maxZ = c[2];
            while (!queue.isEmpty()) {
                int[] p = queue.poll();
                minX = Math.min(minX, p[0]);
                maxX = Math.max(maxX, p[0]);
                minZ = Math.min(minZ, p[1]);
                maxZ = Math.max(maxZ, p[1]);
                for (int[] d : new int[][] {{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
                    int x = p[0] + d[0];
                    int z = p[1] + d[1];
                    if (seen.add(key(x, z)) && t.inside(x, summit, z) && t.top(x, z) >= summit - 4
                            && !(SpireIsland.ledgeAt(l, x, z) && Math.hypot(x - c[0], z - c[2]) > SpireIsland.topRadius(l))) {
                        queue.add(new int[] {x, z});
                    }
                }
            }
            int width = maxX - minX + 1;
            int depth = maxZ - minZ + 1;
            assertTrue(width >= 15 && width <= 25 && depth >= 15 && depth <= 25, who + ": top " + width + " x " + depth);
            int height = summit - skirtY(l);
            assertTrue(height >= 3 * Math.max(width, depth), who + ": height " + height + " top " + width + " x " + depth);
        }
    }

    private static long key(int x, int z) {
        return ((long) x << 32) ^ (z & 0xFFFFFFFFL);
    }

    private static long key(int x, int y, int z) {
        return (((long) x & 0x1FFFFF) << 42) | (((long) z & 0x1FFFFF) << 21) | ((long) y & 0x1FFFFF);
    }

    @Test
    void ledgesClimbable() {
        // Every spire: a broken path comes from how the helix lines up with the terrain grid, not from the radius.
        for (IslandLayout l : spires(Integer.MAX_VALUE)) {
            Terrain t = terrainOf(l);
            int[] c = SpireIsland.topCentre(l);
            double foot = SpireIsland.footRadius(l);
            double topRadius = SpireIsland.topRadius(l);
            String who = "spire at " + l.centerX + "," + l.centerZ + " r=" + l.baseRadius;
            // Standing places: solid with two blocks of air over it.
            Set<Long> stand = new HashSet<>();
            for (int x = t.minX; x < t.minX + t.sizeX; x++) {
                for (int z = t.minZ; z < t.minZ + t.sizeZ; z++) {
                    boolean above1 = false;
                    boolean above2 = false;
                    for (int y = t.minY + t.sizeY - 1; y >= t.minY; y--) {
                        boolean s = t.solid(x, y, z);
                        if (s && !above1 && !above2) {
                            stand.add(key(x, y, z));
                        }
                        above2 = above1;
                        above1 = s;
                    }
                }
            }
            ArrayDeque<int[]> queue = new ArrayDeque<>();
            Set<Long> reached = new HashSet<>();
            for (long k : stand) {
                int x = (int) (k >> 42);
                int z = (int) ((k >> 21) & 0x1FFFFF);
                int y = (int) (k & 0x1FFFFF);
                x = x << 11 >> 11;
                z = z << 11 >> 11;
                double d = Math.hypot(x - c[0], z - c[2]);
                if (d >= foot + 2 && d <= foot + 6 && y <= skirtY(l) + 20) {
                    reached.add(k);
                    queue.add(new int[] {x, y, z});
                }
            }
            assertTrue(!queue.isEmpty(), who + ": no skirt to start from");
            int best = Integer.MIN_VALUE;
            boolean top = false;
            while (!queue.isEmpty() && !top) {
                int[] p = queue.poll();
                best = Math.max(best, p[1]);
                if (p[1] >= c[1] - 1 && Math.hypot(p[0] - c[0], p[2] - c[2]) <= topRadius) {
                    top = true;
                    break;
                }
                for (int dx = -4; dx <= 4; dx++) {
                    for (int dz = -4; dz <= 4; dz++) {
                        double reach = Math.hypot(dx, dz);
                        if (reach > 4.0 || (dx == 0 && dz == 0)) {
                            continue;
                        }
                        // A step or a jump up of one block over a gap of at most two, level jumps over at most three.
                        int up = reach <= 3.0 ? 1 : 0;
                        for (int y = p[1] + up; y >= p[1] - 24; y--) {
                            long k = key(p[0] + dx, y, p[2] + dz);
                            if (stand.contains(k) && reached.add(k)) {
                                queue.add(new int[] {p[0] + dx, y, p[2] + dz});
                            }
                        }
                    }
                }
            }
            assertTrue(top, who + ": top at " + c[1] + " not reached from the skirt, highest " + best);
        }
    }

    @Test
    void ledgesWindRoundTheColumn() {
        for (IslandLayout l : sample()) {
            int[] c = SpireIsland.topCentre(l);
            int r = (int) Math.ceil(SpireIsland.footRadius(l));
            boolean[] quadrant = new boolean[4];
            int count = 0;
            for (int x = c[0] - r; x <= c[0] + r; x++) {
                for (int z = c[2] - r; z <= c[2] + r; z++) {
                    if (SpireIsland.ledgeAt(l, x, z)) {
                        count++;
                        quadrant[(x >= c[0] ? 1 : 0) + (z >= c[2] ? 2 : 0)] = true;
                    }
                }
            }
            assertTrue(count > 0 && quadrant[0] && quadrant[1] && quadrant[2] && quadrant[3],
                    "spire at " + l.centerX + "," + l.centerZ + " ledge columns " + count);
        }
    }

    @Test
    void oneCachePerSpire() {
        assertEquals("skylore_islands:chests/spire_cache", SkyCaches.SPIRE_CACHE_LOOT.location().toString());
        assertNotNull(SkyCaches.class.getResource("/data/skylore_islands/loot_table/chests/spire_cache.json"));
        List<IslandLayout> all = spires(Integer.MAX_VALUE);
        for (IslandLayout l : all) {
            int[] site = SkyCaches.spireCacheSite(l);
            int[] c = SpireIsland.topCentre(l);
            assertArrayEquals(c, site);
            // Exactly one chunk places it.
            int chunks = 0;
            for (int chunkX = (site[0] >> 4) - 2; chunkX <= (site[0] >> 4) + 2; chunkX++) {
                for (int chunkZ = (site[2] >> 4) - 2; chunkZ <= (site[2] >> 4) + 2; chunkZ++) {
                    if (SkyCaches.spireCacheIn(l, chunkX, chunkZ) != null) {
                        chunks++;
                    }
                }
            }
            assertEquals(1, chunks, "spire at " + l.centerX + "," + l.centerZ);
            // On the top: the summit's own surface.
            int surface = TerrainProbe.surfaceY(site[0], site[2]);
            assertTrue(Math.abs(surface - site[1]) <= 2, "cache " + site[1] + " surface " + surface);
        }
        // Every other island gets none.
        int others = 0;
        for (int cx = -20; cx < 20; cx++) {
            for (int cz = -20; cz < 20; cz++) {
                IslandLayout l = TerrainProbe.layoutOfCell(cx, cz);
                if (l != null && l.archetype >= 0 && !IslandType.isSpire(l)) {
                    assertNull(SkyCaches.spireCacheSite(l));
                    others++;
                }
            }
        }
        assertTrue(others > 100);
    }

    @Test
    void spireIsletsKeepTheirCaches() {
        // The islet rule ignores spires: a spire's islets and satellites roll like any island's.
        int checked = 0;
        for (IslandLayout l : spires(Integer.MAX_VALUE)) {
            for (int o = 0, index = 0; o < l.islets.length; o += com.skylore.islands.worldgen.IslandLayout.ISLET_STRIDE, index++) {
                assertTrue(SkyCaches.hasCache(l, 1, index, 1, l.islets[o], l.islets[o + 1]));
                checked++;
            }
        }
        assertTrue(checked > 0);
    }

    @Test
    void skirtKeepsGround() {
        for (IslandLayout l : sample()) {
            int[] c = SpireIsland.topCentre(l);
            int half = (int) (l.baseRadius * 1.6);
            int bad = 0;
            int checked = 0;
            String worst = "";
            for (int x = c[0] - half; x <= c[0] + half; x += 3) {
                for (int z = c[2] - half; z <= c[2] + half; z += 3) {
                    IslandLayout at = com.skylore.islands.worldgen.IslandLayout.layoutContaining(x, z);
                    if (at == null || at.cellX != l.cellX || at.cellZ != l.cellZ) {
                        continue;
                    }
                    double normDist = normDistAt(l, x, z);
                    // Toward the rim the top falls faster and the corner dip described below turns up more often.
                    if (normDist < 0.45 || normDist > 0.7) {
                        continue;
                    }
                    // The plain top as the terrain draws it: interpolated between the corner columns 4 blocks apart.
                    int x0 = Math.floorDiv(x, TerrainProbe.CELL_H) * TerrainProbe.CELL_H;
                    int z0 = Math.floorDiv(z, TerrainProbe.CELL_H) * TerrainProbe.CELL_H;
                    double tx = (x - x0) / (double) TerrainProbe.CELL_H;
                    double tz = (z - z0) / (double) TerrainProbe.CELL_H;
                    double plain = (1 - tz) * ((1 - tx) * plainAt(l, x0, z0) + tx * plainAt(l, x0 + 4, z0))
                            + tz * ((1 - tx) * plainAt(l, x0, z0 + 4) + tx * plainAt(l, x0 + 4, z0 + 4));
                    int expected = l.altitude + (int) Math.floor(plain);
                    int real = Integer.MIN_VALUE;
                    for (int y = expected + 12; y >= expected - 12; y--) {
                        if (TerrainProbe.solid(x, y, z)) {
                            real = y;
                            break;
                        }
                    }
                    checked++;
                    if (Math.abs(real - expected) > 3) {
                        bad++;
                        worst = x + "," + z + " n=" + String.format("%.2f", normDist) + " real " + real + " plain " + expected;
                    }
                }
            }
            assertTrue(checked > 50, "checked " + checked);
            // Any island's body dips where a terrain corner lands exactly FADE_BLOCKS under its top (bodyRamp drops from
            // the edge ramp to deepRamp there), which can pull one column in several hundred 4 to 7 blocks under the
            // plain top; allow those, not a lowered or raised ring.
            assertTrue(bad * 500 <= checked, "spire at " + l.centerX + "," + l.centerZ + ": " + bad + " of " + checked
                    + " off, e.g. " + worst);
        }
    }

    private static double normDistAt(IslandLayout l, int x, int z) {
        double wx = x + com.skylore.islands.worldgen.IslandLayout.warpOffsetX(x, z);
        double wz = z + com.skylore.islands.worldgen.IslandLayout.warpOffsetZ(x, z);
        double dx = wx - l.centerX;
        double dz = wz - l.centerZ;
        return Math.hypot(dx, dz) / Volcano.effectiveRadius(l, Math.atan2(dz, dx));
    }

    /** The top of an ordinary island with no ridge, twin peak or terrace at block column (x, z), over the altitude. */
    private static double plainAt(IslandLayout l, int x, int z) {
        double smooth = Math.cos(Math.min(1.0, normDistAt(l, x, z)) * (Math.PI / 2.0));
        double plain = IslandSurface.plainIslandHeight(l) * Math.pow(smooth, 0.7)
                + (IslandSurface.topSurfaceNoise(x, z) + IslandVolume.surfaceNoise2D(x, z) * 0.5) * smooth;
        return TerrainSteps.apply(plain, TerrainSteps.stepHeightAt(x, z), TerrainSteps.strengthAt(x, z, 1.0 - smooth * smooth, false));
    }

    @Test
    void zeroChanceDisables() {
        SkyloreConfig.setIslandTypeChanceOverride(IslandType.SPIRE, 0);
        assertTrue(spires(1).isEmpty());
    }

    @Test
    void heightInRangeAndUnderTheCeiling() {
        for (IslandLayout l : spires(Integer.MAX_VALUE)) {
            int h = SpireIsland.height(l);
            assertTrue(h >= SpireIsland.MIN_RISE && h <= 130, "height " + h);
            assertTrue(SpireIsland.topCentre(l)[1] <= 304 - 2, "top " + SpireIsland.topCentre(l)[1]);
            double rt = SpireIsland.topRadius(l);
            assertTrue(rt >= 7.0 && rt <= 12.0, "top radius " + rt);
        }
    }
}
