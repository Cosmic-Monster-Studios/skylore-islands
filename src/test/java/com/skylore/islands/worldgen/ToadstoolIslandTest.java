package com.skylore.islands.worldgen;

import com.skylore.islands.config.SkyloreConfig;
import com.skylore.islands.worldgen.density.CellularIslandDensityFunction.IslandLayout;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.HugeMushroomBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ToadstoolIslandTest {
    private static final int HALF = 100;
    /** Toadstools the block-level tests walk, spread over the radius range. */
    private static final int SAMPLE = 10;
    /** Points round the outline the rim tests stop at. */
    private static final int RIM_POINTS = 32;
    /** Headings from the centre the halfway test stops at. */
    private static final int HALFWAY_ANGLES = 16;
    /** The thickest the cap may be halfway out, and the shallowest a plain island's belly is there. */
    private static final int MAX_HALFWAY_CAP = 22;
    private static final int MIN_PLAIN_BELLY = 45;
    /** Rim points where the outline turns more than this over half a step to the next are left out: tips of lobes. */
    private static final double MAX_TURN = Math.toRadians(40.0);
    /** Rim points with anything but the island's own body this far past the outline are left out. */
    private static final int NEIGHBOUR_REACH = 8;
    /** The lip test's outer columns, and the inner ones this many further in. */
    private static final int OUTER_COLUMNS = 4;
    private static final int FURTHER_IN = 12;
    /** Blocks the cap's outer edge may round back from the outline between the density corners. */
    private static final int EDGE_ROUNDING = 4;
    /**
     * The underside test starts this far out from the stalk's centre past its radius: the wall's side reaches 4 blocks
     * out, and a column takes its blocks from the corners of its cell up to a diagonal of 6 more, so the corner between
     * the wall and the underside may fill blocks under it out to there (painted as the stalk's).
     */
    private static final double WALL_CORNER_REACH = 10.0;
    /** The lip's underside reaches this far in from the outline, its slope and a cell's diagonal included. */
    private static final int LIP_REACH = 17;
    /** The stalk's foot more than this far inside the wall is its underside, under the stalk: no skin to light. */
    private static final double FOOT_IN = 2.0;
    /** Every skin face stands at most this far through air from a light, so its block light is 9 or more. */
    private static final int LIT_REACH = 6;
    /** A bridge deck stands within this many blocks of the rim's ground where it meets the island. */
    private static final int DECK_SLACK = 2;
    /**
     * The traced distance may differ from one searched column by column by this much: the grid interpolates it between
     * corners 4 apart, which bends it most beside a small piece of the body apart from the rest.
     */
    private static final double TRACE_SLACK = 1.6;
    /** The grid test leaves out columns this near the outline, either side. */
    private static final int OUTLINE_SLACK = 4;
    /**
     * Cap rock may stand this many blocks past the outline: in a gap of open air narrower than the density corners'
     * spacing, between the cap and a sliver of the body beside it, the corners cannot keep the gap open.
     */
    private static final int PAST_SLACK = 2;
    /**
     * The shell's corners reach 4 blocks past the outline and a block takes its density from corners up to 3 blocks
     * from it, so the neighbour test compares columns this far out.
     */
    private static final int SHELL_NEIGHBOURS = 7;
    /** An island's own shell, with its body's factor, shapes its columns up to this far in from its outline. */
    private static final int OWN_SHELL_IN = 3;
    /**
     * The cover test leaves out the plain ground's outermost lattice column, this many blocks, where the plain rim is
     * a block or two thick and its edge falls between the lattice's columns.
     */
    private static final int COVER_SLACK = 2;
    /** The world seed of the island seen in game. */
    private static final long SEEN_SEED = 20261126L;

    private static final BlockState STEM = Blocks.MUSHROOM_STEM.defaultBlockState();
    private static final BlockState CAP_FACE = Blocks.BROWN_MUSHROOM_BLOCK.defaultBlockState();
    private static final BlockState PORES = Blocks.BROWN_MUSHROOM_BLOCK.defaultBlockState()
            .setValue(HugeMushroomBlock.UP, false).setValue(HugeMushroomBlock.DOWN, false)
            .setValue(HugeMushroomBlock.NORTH, false).setValue(HugeMushroomBlock.SOUTH, false)
            .setValue(HugeMushroomBlock.EAST, false).setValue(HugeMushroomBlock.WEST, false);
    private static final BlockState GLOW = Blocks.SHROOMLIGHT.defaultBlockState();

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

    private static List<IslandLayout> toadstoolCache;
    private static List<IslandLayout> sampleCache;
    private static final Map<Long, Grid> GRIDS = new HashMap<>();

    /** Every toadstool in the test area, found once for the class. */
    private static List<IslandLayout> toadstools() {
        if (toadstoolCache != null) {
            return toadstoolCache;
        }
        List<IslandLayout> out = new ArrayList<>();
        TerrainProbe.findLayout(l -> {
            if (IslandType.isToadstool(l)) {
                out.add(l);
            }
            return false;
        }, HALF);
        toadstoolCache = out;
        return out;
    }

    private static List<IslandLayout> sample() {
        if (sampleCache != null) {
            return sampleCache;
        }
        List<IslandLayout> all = new ArrayList<>(toadstools());
        assertTrue(all.size() >= SAMPLE, "toadstools " + all.size());
        all.sort((a, b) -> Integer.compare(a.baseRadius, b.baseRadius));
        List<IslandLayout> out = new ArrayList<>();
        for (int i = 0; i < SAMPLE; i++) {
            out.add(all.get(i * (all.size() - 1) / (SAMPLE - 1)));
        }
        sampleCache = out;
        return out;
    }

    private static String who(IslandLayout l) {
        return "cell " + l.cellX + "," + l.cellZ + " radius " + l.baseRadius + " stalk "
                + String.format("%.1f", ToadstoolIsland.stalkRadius(l)) + " depth " + ToadstoolIsland.stalkDepth(l);
    }

    private static double normDist(IslandLayout l, int x, int z) {
        double wx = x + com.skylore.islands.worldgen.IslandLayout.warpOffsetX(x, z);
        double wz = z + com.skylore.islands.worldgen.IslandLayout.warpOffsetZ(x, z);
        double dx = wx - l.centerX;
        double dz = wz - l.centerZ;
        return Math.hypot(dx, dz) / Volcano.effectiveRadius(l, Math.atan2(dz, dx));
    }

    private static long[] centre(IslandLayout l) {
        return com.skylore.islands.worldgen.IslandLayout.unwarp(l.centerX, l.centerZ);
    }

    /** Block distance from the column at the stalk's centre. */
    private static double fromCentre(IslandLayout l, int x, int z) {
        int[] c = ToadstoolIsland.stalkCentre(l);
        return Math.hypot(x - c[0], z - c[1]);
    }

    private static boolean own(IslandLayout l, int x, int z) {
        IslandLayout at = com.skylore.islands.worldgen.IslandLayout.layoutContaining(x, z);
        return at != null && at.cellX == l.cellX && at.cellZ == l.cellZ;
    }

    /** Block distance from column (x, z) to the nearest column off the island's body, searched out to {@code most}. */
    private static double toEdge(IslandLayout l, int x, int z, int most) {
        double best = most + 1.0;
        for (int dx = -most; dx <= most; dx++) {
            for (int dz = -most; dz <= most; dz++) {
                double d = Math.hypot(dx, dz);
                if (d < best && normDist(l, x + dx, z + dz) >= 1.0) {
                    best = d;
                }
            }
        }
        return best;
    }

    private interface ColumnVisitor {
        void at(int x, int z);
    }

    /** Every stride-th block column of the island's main body. */
    private static void forBody(IslandLayout l, int stride, ColumnVisitor each) {
        long[] c = centre(l);
        int reach = (int) (l.baseRadius * com.skylore.islands.worldgen.IslandLayout.MAX_SHAPE_SCALE) + 64;
        for (int x = (int) c[0] - reach; x <= c[0] + reach; x += stride) {
            for (int z = (int) c[1] - reach; z <= c[1] + reach; z += stride) {
                if (normDist(l, x, z) < 1.0) {
                    each.at(x, z);
                }
            }
        }
    }

    // ---- terrain at block level ----------------------------------------------------------------------------------

    /**
     * The island's terrain at block level, as {@link TerrainProbe#density} reads it, with the density corners over the
     * island worked out once: every corner 4 apart across and 8 up, everything between them trilinear.
     */
    private static final class Grid {
        final int x0;
        final int z0;
        final int y0;
        final int nx;
        final int nz;
        final int ny;
        final double[] c;

        Grid(int minX, int minZ, int maxX, int maxZ, int minY, int maxY) {
            x0 = Math.floorDiv(minX, 4) * 4;
            z0 = Math.floorDiv(minZ, 4) * 4;
            y0 = TerrainProbe.MIN_Y + Math.floorDiv(Math.max(TerrainProbe.MIN_Y, minY) - TerrainProbe.MIN_Y, 8) * 8;
            nx = (maxX - x0) / 4 + 2;
            nz = (maxZ - z0) / 4 + 2;
            ny = (Math.min(TerrainProbe.MAX_Y + 8, maxY) - y0) / 8 + 2;
            c = new double[nx * nz * ny];
            for (int i = 0; i < nx; i++) {
                for (int k = 0; k < nz; k++) {
                    for (int j = 0; j < ny; j++) {
                        c[(i * nz + k) * ny + j] = TerrainProbe.corner(x0 + 4 * i, y0 + 8 * j, z0 + 4 * k);
                    }
                }
            }
        }

        double corner(int x, int y, int z) {
            int i = (x - x0) / 4;
            int k = (z - z0) / 4;
            int j = (y - y0) / 8;
            if (x < x0 || z < z0 || y < y0 || i >= nx || k >= nz || j >= ny) {
                return TerrainProbe.corner(x, y, z);
            }
            return c[(i * nz + k) * ny + j];
        }

        double density(int x, int y, int z) {
            int cx = Math.floorDiv(x, 4) * 4;
            int cz = Math.floorDiv(z, 4) * 4;
            int cy = TerrainProbe.MIN_Y + Math.floorDiv(y - TerrainProbe.MIN_Y, 8) * 8;
            double tx = (x - cx) / 4.0;
            double ty = (y - cy) / 8.0;
            double tz = (z - cz) / 4.0;
            double bottom = lerp(tz, lerp(tx, corner(cx, cy, cz), corner(cx + 4, cy, cz)),
                    lerp(tx, corner(cx, cy, cz + 4), corner(cx + 4, cy, cz + 4)));
            double top = lerp(tz, lerp(tx, corner(cx, cy + 8, cz), corner(cx + 4, cy + 8, cz)),
                    lerp(tx, corner(cx, cy + 8, cz + 4), corner(cx + 4, cy + 8, cz + 4)));
            return lerp(ty, bottom, top);
        }

        boolean solid(int x, int y, int z) {
            return density(x, y, z) > 0;
        }

        int topY() {
            return y0 + 8 * (ny - 1) - 1;
        }

        /** Highest solid y of the column at or under {@code from}, or Integer.MIN_VALUE. */
        int rockTop(int x, int z, int from) {
            for (int y = Math.min(from, topY()); y >= y0; y--) {
                if (solid(x, y, z)) {
                    return y;
                }
            }
            return Integer.MIN_VALUE;
        }

        /** The lowest block of the solid run holding (x, y, z), walking down. */
        int runBottom(int x, int y, int z) {
            while (y > y0 && solid(x, y - 1, z)) {
                y--;
            }
            return y;
        }

        /**
         * The cap's lowest block at column (x, z) of {@code l}: the bottom of the run under its top; MIN_VALUE if none.
         */
        int capBottom(IslandLayout l, int x, int z) {
            int top = rockTop(x, z, l.altitude + 60);
            return top == Integer.MIN_VALUE ? top : runBottom(x, top, z);
        }

        private static double lerp(double t, double a, double b) {
            return a + t * (b - a);
        }
    }

    private static Grid grid(IslandLayout l) {
        long key = com.skylore.islands.worldgen.IslandLayout.packedXZ(l.cellX, l.cellZ);
        Grid g = GRIDS.get(key);
        if (g == null) {
            long[] c = centre(l);
            int reach = (int) (l.baseRadius * com.skylore.islands.worldgen.IslandLayout.MAX_SHAPE_SCALE) + 24;
            g = new Grid((int) c[0] - reach, (int) c[1] - reach, (int) c[0] + reach, (int) c[1] + reach,
                    l.altitude - com.skylore.islands.worldgen.IslandLayout.Y_PAD_BELOW,
                    l.altitude + com.skylore.islands.worldgen.IslandLayout.Y_PAD_ABOVE);
            GRIDS.put(key, g);
        }
        return g;
    }

    /** The solid run across (x, y, z) along (sx, sz), in blocks; 0 when the block itself is open. */
    private static int across(Grid g, int x, int y, int z, int sx, int sz) {
        if (!g.solid(x, y, z)) {
            return 0;
        }
        int n = 1;
        for (int s = -1; s <= 1; s += 2) {
            int k = 1;
            while (k < 200 && g.solid(x + s * sx * k, y, z + s * sz * k)) {
                k++;
            }
            n += k - 1;
        }
        return n;
    }

    // ---- the rim ---------------------------------------------------------------------------------------------------

    /** A point on the outline: the outermost body column along a ray from the centre, and the inward normal there. */
    private record Rim(int x, int z, double nx, double nz) {
        /** The column about {@code k} blocks in from the outline along the normal. */
        int[] in(double k) {
            return new int[] {(int) Math.floor(x + 0.5 + nx * k), (int) Math.floor(z + 0.5 + nz * k)};
        }
    }

    /** The rim point at block angle {@code a}, its normal along normDist's gradient over a few blocks. */
    private static Rim rim(IslandLayout l, double a) {
        long[] c = centre(l);
        double[] p = null;
        for (double t = 0; t < 3.0 * l.baseRadius; t += 0.5) {
            int x = (int) Math.floor(c[0] + 0.5 + Math.cos(a) * t);
            int z = (int) Math.floor(c[1] + 0.5 + Math.sin(a) * t);
            if (normDist(l, x, z) < 1.0) {
                p = new double[] {x, z};
            }
        }
        int x = (int) p[0];
        int z = (int) p[1];
        int d = 3;
        double gx = normDist(l, x + d, z) - normDist(l, x - d, z);
        double gz = normDist(l, x, z + d) - normDist(l, x, z - d);
        double len = Math.max(1e-9, Math.hypot(gx, gz));
        return new Rim(x, z, -gx / len, -gz / len);
    }

    /**
     * The rim points of {@code l} the rim tests stop at: of {@link #RIM_POINTS} round the outline, those with the
     * island's own body {@code depth} blocks in along the normal, nothing else standing within NEIGHBOUR_REACH past the
     * outline, and the outline turning gently there (not the tip of a lobe).
     */
    private static List<Rim> rims(IslandLayout l, int depth) {
        List<Rim> out = new ArrayList<>();
        for (int p = 0; p < RIM_POINTS; p++) {
            Rim r = rim(l, p * 2.0 * Math.PI / RIM_POINTS);
            boolean ours = true;
            for (int k = 0; k <= depth && ours; k++) {
                int[] at = r.in(k);
                ours = own(l, at[0], at[1]) && normDist(l, at[0], at[1]) < 1.0;
            }
            for (int k = 1; k <= NEIGHBOUR_REACH && ours; k++) {
                int[] at = r.in(-k);
                ours = normDist(l, at[0], at[1]) < 1.0
                        || com.skylore.islands.worldgen.IslandLayout.layoutContaining(at[0], at[1]) == null;
            }
            for (int side = -1; side <= 1; side += 2) {
                Rim n = rim(l, (p + side * 0.5) * 2.0 * Math.PI / RIM_POINTS);
                ours &= n.nx * r.nx + n.nz * r.nz >= Math.cos(MAX_TURN);
            }
            if (ours) {
                out.add(r);
            }
        }
        assertTrue(out.size() >= RIM_POINTS * 3 / 8, "only " + out.size() + " rim points on " + who(l));
        return out;
    }

    /** Every miss a block-level test meets, so one run reports them all; the test fails at the end if there was any. */
    private static final class Misses {
        private final List<String> seen = new ArrayList<>();
        private int checked;

        void check(boolean ok, String what) {
            checked++;
            if (!ok) {
                seen.add(what);
            }
        }

        void refute(boolean bad, String what) {
            check(!bad, what);
        }

        int count() {
            return seen.size();
        }

        void assertNone() {
            List<String> shown = new ArrayList<>();
            String kind = "";
            for (String w : seen) {
                // One of each kind of miss first, then the rest.
                String k = w.replaceAll("[-0-9.,]+", "");
                if (!k.equals(kind) && shown.size() < 12) {
                    shown.add(w);
                    kind = k;
                }
            }
            assertTrue(checked > 0, "nothing checked");
            assertTrue(seen.isEmpty(), seen.size() + " misses of " + checked + ": " + shown);
        }
    }

    private static String summary(List<Integer> v) {
        int lo = Integer.MAX_VALUE;
        int hi = Integer.MIN_VALUE;
        double sum = 0.0;
        for (int i : v) {
            lo = Math.min(lo, i);
            hi = Math.max(hi, i);
            sum += i;
        }
        return String.format("n %d min %d max %d mean %.2f", v.size(), lo, hi, sum / Math.max(1, v.size()));
    }

    // ---- tests -----------------------------------------------------------------------------------------------------

    /**
     * Halfway out the island is a thin cap with air under it, where a plain island is a fat cone: at normDist 0.5 the
     * solid run down from the surface is at most MAX_HALFWAY_CAP blocks with nothing under it to the band's floor,
     * where the plain profile's belly would be MIN_PLAIN_BELLY or more. Headings whose halfway point lies over the
     * stalk or the bulb (on a short heading of a large island) are left out.
     */
    @Test
    void thinWhereAPlainIslandIsFat() {
        Misses m = new Misses();
        List<Integer> runs = new ArrayList<>();
        for (IslandLayout l : sample()) {
            Grid g = grid(l);
            long[] c = centre(l);
            double clear = ToadstoolIsland.bulbRadius(l) + 2.0;
            int kept = 0;
            for (int a = 0; a < HALFWAY_ANGLES; a++) {
                double ang = a * 2.0 * Math.PI / HALFWAY_ANGLES;
                int[] p = null;
                for (double t = 0; t < 3.0 * l.baseRadius && p == null; t += 0.5) {
                    int x = (int) Math.floor(c[0] + 0.5 + Math.cos(ang) * t);
                    int z = (int) Math.floor(c[1] + 0.5 + Math.sin(ang) * t);
                    if (normDist(l, x, z) >= 0.5) {
                        p = new int[] {x, z};
                    }
                }
                if (p == null || !own(l, p[0], p[1]) || fromCentre(l, p[0], p[1]) < clear) {
                    continue;
                }
                kept++;
                int x = p[0];
                int z = p[1];
                String at = " at " + x + "," + z + " on " + who(l);
                int top = g.rockTop(x, z, l.altitude + 60);
                int bottom = g.runBottom(x, top, z);
                runs.add(top - bottom + 1);
                m.check(top - bottom + 1 <= MAX_HALFWAY_CAP, "cap " + (top - bottom + 1) + " thick" + at);
                int floor = Math.max(TerrainProbe.MIN_Y, l.altitude - com.skylore.islands.worldgen.IslandLayout.Y_PAD_BELOW);
                int under = Integer.MIN_VALUE;
                for (int y = bottom - 1; y >= floor && under == Integer.MIN_VALUE; y--) {
                    if (g.solid(x, y, z)) {
                        under = y;
                    }
                }
                m.check(under == Integer.MIN_VALUE, "rock at " + under + " under the cap" + at);
                double plain = IslandVolume.bottomBase(l, Math.cos(0.5 * Math.PI / 2.0), IslandVolume.surfaceNoise2D(x, z));
                m.check(plain >= MIN_PLAIN_BELLY, "plain belly " + plain + at);
            }
            m.check(kept >= HALFWAY_ANGLES * 3 / 4, "halfway points " + kept + " on " + who(l));
        }
        System.out.println("toadstool cap thickness halfway out " + summary(runs));
        m.assertNone();
    }

    /**
     * The stalk is narrow and deep: the centre column's run is at least stalkDepth - 6; at dy -50 the solid disc is at
     * least 20 across and within 6 of twice the stalk's radius, both ways; stalkDepth is 85 to 115.
     */
    @Test
    void stalkNarrowAndDeep() {
        Misses m = new Misses();
        List<Integer> widths = new ArrayList<>();
        for (IslandLayout l : sample()) {
            Grid g = grid(l);
            int[] c = ToadstoolIsland.stalkCentre(l);
            int cx = c[0];
            int cz = c[1];
            int depth = ToadstoolIsland.stalkDepth(l);
            double r = ToadstoolIsland.stalkRadius(l);
            m.check(depth >= 85 && depth <= 115, "stalk depth " + depth + " on " + who(l));
            int top = g.rockTop(cx, cz, l.altitude + 60);
            int run = top - g.runBottom(cx, top, cz) + 1;
            m.check(run >= depth - 6, "centre run " + run + " on " + who(l));
            int y = l.altitude - 50;
            for (int[] s : new int[][] {{1, 0}, {0, 1}}) {
                int w = across(g, cx, y, cz, s[0], s[1]);
                widths.add(w);
                m.check(w >= 20 && Math.abs(w - 2.0 * r) <= 6.0, "stalk " + w + " across at dy -50 along " + s[0] + ","
                        + s[1] + " on " + who(l));
            }
        }
        System.out.println("toadstool stalk width at dy -50 " + summary(widths));
        m.assertNone();
    }

    /** A bulb at the stalk's foot: the disc 8 over the foot is 4 to 10 wider than at dy -50, both ways. */
    @Test
    void bulbAtTheFoot() {
        Misses m = new Misses();
        List<Integer> wider = new ArrayList<>();
        for (IslandLayout l : sample()) {
            Grid g = grid(l);
            int[] c = ToadstoolIsland.stalkCentre(l);
            int cx = c[0];
            int cz = c[1];
            int foot = l.altitude - ToadstoolIsland.stalkDepth(l);
            for (int[] s : new int[][] {{1, 0}, {0, 1}}) {
                int bulb = across(g, cx, foot + 8, cz, s[0], s[1]);
                int stalk = across(g, cx, l.altitude - 50, cz, s[0], s[1]);
                wider.add(bulb - stalk);
                m.check(bulb - stalk >= 4 && bulb - stalk <= 10, "bulb " + bulb + " against the stalk " + stalk
                        + " along " + s[0] + "," + s[1] + " on " + who(l));
            }
        }
        System.out.println("toadstool bulb wider than the stalk by " + summary(wider));
        m.assertNone();
    }

    /**
     * The cap's rim hangs down as a lip: at every rim point the lowest solid block of the outermost OUTER_COLUMNS
     * columns of the cap (from the first along the normal with any rock: the edge rounds back by up to EDGE_ROUNDING)
     * is 4 to 8 under the lowest solid block FURTHER_IN columns further in. Rim points whose inner columns stand within
     * FURTHER_IN - 1 blocks of the outline some other way (a step along the normal is not a step in there), or over the
     * stalk, are left out.
     */
    @Test
    void lipHangsBelowGills() {
        Misses m = new Misses();
        List<Integer> drops = new ArrayList<>();
        int deepest = FURTHER_IN + OUTER_COLUMNS - 1 + EDGE_ROUNDING;
        for (IslandLayout l : sample()) {
            Grid g = grid(l);
            double stalk = ToadstoolIsland.bulbRadius(l) + 2.0;
            int kept = 0;
            for (Rim r : rims(l, deepest)) {
                int first = 0;
                while (first < EDGE_ROUNDING && g.capBottom(l, r.in(first)[0], r.in(first)[1]) == Integer.MIN_VALUE) {
                    first++;
                }
                int[] inner = r.in(first + FURTHER_IN);
                if (toEdge(l, inner[0], inner[1], FURTHER_IN) < FURTHER_IN - 1
                        || fromCentre(l, r.in(deepest)[0], r.in(deepest)[1]) < stalk) {
                    continue;
                }
                kept++;
                int outer = Integer.MAX_VALUE;
                int in = Integer.MAX_VALUE;
                for (int k = first; k < first + OUTER_COLUMNS; k++) {
                    int[] o = r.in(k);
                    int b = g.capBottom(l, o[0], o[1]);
                    if (b != Integer.MIN_VALUE) {
                        outer = Math.min(outer, b);
                    }
                    int[] i = r.in(k + FURTHER_IN);
                    int bi = g.capBottom(l, i[0], i[1]);
                    if (bi != Integer.MIN_VALUE) {
                        in = Math.min(in, bi);
                    }
                }
                String at = " at " + r.x + "," + r.z + " on " + who(l);
                m.check(outer != Integer.MAX_VALUE && in != Integer.MAX_VALUE, "no cap" + at);
                if (outer != Integer.MAX_VALUE && in != Integer.MAX_VALUE) {
                    drops.add(in - outer);
                    m.check(in - outer >= 4 && in - outer <= 8, "lip " + (in - outer) + " under the gills (" + outer
                            + " against " + in + ")" + at);
                }
            }
            m.check(kept >= RIM_POINTS / 4, "lip points " + kept + " on " + who(l));
        }
        System.out.println("toadstool lip drop " + summary(drops));
        m.assertNone();
    }

    /**
     * Every solid block of the lip, the outer 10 blocks, is joined through solid blocks (six ways) to the island's core
     * further in: nothing of the cap's rim floats.
     */
    @Test
    void capHoldsTogetherAtBlockLevel() {
        Misses m = new Misses();
        int box = 9;
        int[][] dirs = {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}};
        for (IslandLayout l : sample()) {
            Grid g = grid(l);
            int hi = l.altitude + 30;
            int lo = l.altitude - 30;
            int height = hi - lo + 1;
            int side = 2 * box + 1;
            for (int p = 0; p < RIM_POINTS; p++) {
                Rim r = rim(l, p * 2.0 * Math.PI / RIM_POINTS);
                byte[] cells = new byte[side * side * height];
                ArrayDeque<int[]> queue = new ArrayDeque<>();
                for (int dx = -box; dx <= box; dx++) {
                    for (int dz = -box; dz <= box; dz++) {
                        int x = r.x + dx;
                        int z = r.z + dz;
                        boolean core = Math.abs(dx) == box || Math.abs(dz) == box || !own(l, x, z)
                                || ToadstoolIsland.inDist(l, x, z) >= 14.0;
                        for (int y = lo; y <= hi; y++) {
                            if (g.solid(x, y, z)) {
                                int i = ((dx + box) * side + dz + box) * height + y - lo;
                                boolean joined = core || y == lo;
                                cells[i] = (byte) (joined ? 2 : 1);
                                if (joined) {
                                    queue.add(new int[] {dx + box, dz + box, y - lo});
                                }
                            }
                        }
                    }
                }
                while (!queue.isEmpty()) {
                    int[] q = queue.poll();
                    for (int[] d : dirs) {
                        int i = q[0] + d[0];
                        int k = q[1] + d[1];
                        int y = q[2] + d[2];
                        if (i < 0 || k < 0 || y < 0 || i >= side || k >= side || y >= height) {
                            continue;
                        }
                        int at = (i * side + k) * height + y;
                        if (cells[at] == 1) {
                            cells[at] = 2;
                            queue.add(new int[] {i, k, y});
                        }
                    }
                }
                for (int dx = -box; dx <= box; dx++) {
                    for (int dz = -box; dz <= box; dz++) {
                        int x = r.x + dx;
                        int z = r.z + dz;
                        if (!own(l, x, z) || ToadstoolIsland.inDist(l, x, z) > 10.0) {
                            continue;
                        }
                        if ((dx + dz) % 6 == 0 && normDist(l, x, z) < 1.0) {
                            // The traced distance agrees with one searched out column by column.
                            double in = ToadstoolIsland.inDist(l, x, z);
                            m.check(Math.abs(in - (toEdge(l, x, z, 14) - 0.5)) <= TRACE_SLACK, "traced " + in + " against "
                                    + toEdge(l, x, z, 14) + " at " + x + "," + z + " on " + who(l));
                        }
                        for (int y = lo; y <= hi; y++) {
                            int i = ((dx + box) * side + dz + box) * height + y - lo;
                            m.check(cells[i] != 1, "loose block at " + x + "," + y + "," + z + " on " + who(l));
                        }
                    }
                }
            }
        }
        m.assertNone();
    }

    /**
     * The underside is mushroom: on every body column past the stalk, the paint's block for the cap's lowest block is
     * brown mushroom block with all six faces false (pores), mushroom stem or shroomlight on a gill, or the cap's own
     * brown face on the lip's outer columns; nearer the stalk {@link #stalkAndLipSkins} has the corner under the cap.
     * Each island has 24 or more gills, each along one heading from beside the stalk out to where the lip starts.
     */
    @Test
    void undersideIsMushroom() {
        Misses m = new Misses();
        List<Integer> counts = new ArrayList<>();
        for (IslandLayout l : sample()) {
            Grid g = grid(l);
            double stalk = ToadstoolIsland.stalkRadius(l);
            int[] c = ToadstoolIsland.stalkCentre(l);
            int n = ToadstoolIsland.gillCount(l);
            counts.add(n);
            m.check(n >= 24, "gills " + n + " on " + who(l));
            double[] minT = new double[n];
            double[] maxT = new double[n];
            int[][] far = new int[n][];
            int[] columns = new int[n];
            java.util.Arrays.fill(minT, Double.POSITIVE_INFINITY);
            int[] seen = new int[1];
            forBody(l, 1, (x, z) -> {
                if (!own(l, x, z) || fromCentre(l, x, z) < stalk + 4.0) {
                    return;
                }
                boolean gill = ToadstoolIsland.gillAt(l, x, z);
                boolean pastWall = fromCentre(l, x, z) >= stalk + WALL_CORNER_REACH;
                if (gill) {
                    // The gill it is on: the nearest heading, and the column within a block's width of its line.
                    double dx = x - c[0];
                    double dz = z - c[1];
                    int best = 0;
                    double off = Double.POSITIVE_INFINITY;
                    for (int i = 0; i < n; i++) {
                        double a = ToadstoolIsland.gillHeading(l, i);
                        double t = dx * Math.cos(a) + dz * Math.sin(a);
                        double across = Math.abs(-dx * Math.sin(a) + dz * Math.cos(a));
                        if (t > 0 && across < off) {
                            off = across;
                            best = i;
                        }
                    }
                    double a = ToadstoolIsland.gillHeading(l, best);
                    double t = dx * Math.cos(a) + dz * Math.sin(a);
                    m.check(off <= 0.75, "gill column " + off + " off its line at " + x + "," + z + " on " + who(l));
                    columns[best]++;
                    minT[best] = Math.min(minT[best], t);
                    if (t > maxT[best]) {
                        maxT[best] = t;
                        far[best] = new int[] {x, z};
                    }
                }
                if ((x + z) % 2 != 0 || !pastWall) {
                    return;
                }
                ToadstoolIsland.Column col = ToadstoolIsland.capColumn(l, x, z);
                m.check(col != null, "no cap column at " + x + "," + z + " on " + who(l));
                if (col == null) {
                    return;
                }
                int bottom = g.capBottom(l, x, z);
                BlockState b = col.blockAt(x, bottom, z);
                String at = " at " + x + "," + bottom + "," + z + " on " + who(l);
                seen[0]++;
                if (col.lipFace()) {
                    m.check(b == CAP_FACE, b + " on the lip's face" + at);
                } else if (gill) {
                    m.check(b == STEM || b == GLOW, b + " on a gill" + at);
                } else {
                    m.check(b == PORES, b + " under the cap" + at);
                }
            });
            m.check(seen[0] > 300, "underside columns " + seen[0] + " on " + who(l));
            for (int i = 0; i < n; i++) {
                String at = " gill " + i + " on " + who(l);
                m.check(columns[i] > 0, "no columns on" + at);
                if (columns[i] == 0) {
                    continue;
                }
                m.check(minT[i] <= stalk + WALL_CORNER_REACH + 2.0, "starts " + minT[i] + " out, stalk " + stalk + at);
                m.check(columns[i] >= 0.7 * (maxT[i] - minT[i]), columns[i] + " columns over " + (maxT[i] - minT[i])
                        + at);
                double edge = toEdge(l, far[i][0], far[i][1], 16);
                m.check(edge >= 10.0 && edge <= 19.5, "ends " + edge + " from the outline at " + far[i][0] + ","
                        + far[i][1] + at);
            }
        }
        System.out.println("toadstool gills per island " + summary(counts));
        m.assertNone();
    }

    /**
     * 60 to 150 shroomlight per island, as the paint puts them: on the cap's lowest block of gill columns only, so each
     * has air under it, and never on the block over it or off a gill.
     */
    @Test
    void shroomlightInBand() {
        Misses m = new Misses();
        List<Integer> counts = new ArrayList<>();
        for (IslandLayout l : sample()) {
            Grid g = grid(l);
            int[] glow = new int[1];
            forBody(l, 1, (x, z) -> {
                if (!own(l, x, z)) {
                    return;
                }
                boolean gill = ToadstoolIsland.gillAt(l, x, z);
                if (!gill && (x % 3 != 0 || z % 3 != 0)) {
                    return;
                }
                ToadstoolIsland.Column col = ToadstoolIsland.capColumn(l, x, z);
                int bottom = g.capBottom(l, x, z);
                if (col == null || bottom == Integer.MIN_VALUE) {
                    return;
                }
                String at = " at " + x + "," + bottom + "," + z + " on " + who(l);
                boolean lit = col.blockAt(x, bottom, z) == GLOW;
                m.refute(col.blockAt(x, bottom + 1, z) == GLOW, "shroomlight over the lowest block" + at);
                if (lit) {
                    glow[0]++;
                    m.check(gill, "shroomlight off the gills" + at);
                    m.refute(g.solid(x, bottom - 1, z), "rock under the shroomlight" + at);
                }
            });
            counts.add(glow[0]);
            m.check(glow[0] >= 60 && glow[0] <= 150, "shroomlight " + glow[0] + " on " + who(l));
        }
        System.out.println("toadstool shroomlight per island " + summary(counts));
        m.assertNone();
    }

    /**
     * The stalk's skin is mushroom stem: every exposed block of the stalk and the bulb, under the cap's underside (and
     * not at the lip's height within LIP_REACH of the outline), is one the paint reaches (a skin column's stalk, or the
     * lowest two blocks of a column) and paints stem. The lip's outer
     * face, the outermost solid column along the normal at every rim point, is the cap's brown face from its lowest
     * block up to under the kept top layers.
     */
    @Test
    void stalkAndLipSkins() {
        Misses m = new Misses();
        int[][] dirs = {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}};
        int[] exposed = new int[1];
        List<Integer> faces = new ArrayList<>();
        for (IslandLayout l : sample()) {
            Grid g = grid(l);
            int[] c = ToadstoolIsland.stalkCentre(l);
            int reach = (int) Math.ceil(ToadstoolIsland.bulbRadius(l)) + 3;
            int foot = l.altitude - ToadstoolIsland.stalkDepth(l);
            int under = l.altitude + ToadstoolIsland.GILL_DY - 1;
            int before = exposed[0];
            for (int x = c[0] - reach; x <= c[0] + reach; x++) {
                for (int z = c[1] - reach; z <= c[1] + reach; z++) {
                    if (!own(l, x, z)) {
                        continue;
                    }
                    ToadstoolIsland.Column col = ToadstoolIsland.capColumn(l, x, z);
                    int top = g.rockTop(x, z, l.altitude + 60);
                    int lowest = top == Integer.MIN_VALUE ? Integer.MIN_VALUE : g.runBottom(x, top, z);
                    // Where the lip comes this near the stalk, the blocks at the lip's height are the lip's.
                    double edge = Double.NaN;
                    for (int y = foot - 4; y <= under; y++) {
                        if (!g.solid(x, y, z)) {
                            continue;
                        }
                        boolean open = false;
                        for (int[] d : dirs) {
                            open |= !g.solid(x + d[0], y + d[1], z + d[2]);
                        }
                        if (!open) {
                            continue;
                        }
                        if (y >= l.altitude + ToadstoolIsland.GILL_DY - ToadstoolIsland.LIP_DROP - 2) {
                            if (Double.isNaN(edge)) {
                                edge = toEdge(l, x, z, LIP_REACH);
                            }
                            if (edge < LIP_REACH) {
                                continue;
                            }
                        }
                        exposed[0]++;
                        String at = " at " + x + "," + y + "," + z + " on " + who(l);
                        m.check(col != null, "no column" + at);
                        if (col == null) {
                            continue;
                        }
                        boolean painted = col.skin() && y >= col.skinBottomY() && y <= col.skinTopY()
                                || y == lowest || y == lowest + 1;
                        m.check(painted, "unpainted stalk" + at);
                        m.check(col.blockAt(x, y, z) == STEM, col.blockAt(x, y, z) + " on the stalk" + at);
                    }
                }
            }
            m.check(exposed[0] - before > 1000, "exposed stalk blocks " + (exposed[0] - before) + " on " + who(l));
            for (Rim r : rims(l, 6)) {
                int y = l.altitude + ToadstoolIsland.GILL_DY - 1;
                int[] face = null;
                for (int k = 0; k <= 6 && face == null; k++) {
                    int[] at = r.in(k);
                    if (g.solid(at[0], y, at[1])) {
                        face = at;
                    }
                }
                String at = " at " + r.x + "," + y + "," + r.z + " on " + who(l);
                m.check(face != null, "no lip" + at);
                if (face == null) {
                    continue;
                }
                faces.add((int) Math.round(10 * ToadstoolIsland.inDist(l, face[0], face[1])));
                ToadstoolIsland.Column col = ToadstoolIsland.capColumn(l, face[0], face[1]);
                m.check(col != null && col.lipFace(), "no lip face column at " + face[0] + "," + face[1] + at);
                if (col == null) {
                    continue;
                }
                int top = g.rockTop(face[0], face[1], l.altitude + 60);
                for (int fy = g.runBottom(face[0], top, face[1]); fy <= top - ToadstoolIsland.KEPT_TOP_LAYERS; fy++) {
                    m.check(col.blockAt(face[0], fy, face[1]) == CAP_FACE, col.blockAt(face[0], fy, face[1])
                            + " on the lip's face at " + face[0] + "," + fy + "," + face[1] + " on " + who(l));
                }
            }
        }
        System.out.println("toadstool exposed stalk blocks " + exposed[0] + "; lip face, tenths in from the outline "
                + summary(faces));
        m.assertNone();
    }

    /** Carvers stay out of the cap past the stalk and out of the stalk's skin, and may still cut the stalk's core. */
    @Test
    void carversKeepOffTheCap() {
        Misses m = new Misses();
        int[] skin = new int[1];
        for (IslandLayout l : sample()) {
            Grid g = grid(l);
            double stalk = ToadstoolIsland.stalkRadius(l);
            for (Rim r : rims(l, 0)) {
                for (int k = 0; k <= 24; k++) {
                    int[] at = r.in(k);
                    if (!own(l, at[0], at[1]) || fromCentre(l, at[0], at[1]) < stalk + 1.0) {
                        continue;
                    }
                    int top = g.rockTop(at[0], at[1], l.altitude + 60);
                    if (top == Integer.MIN_VALUE) {
                        continue;
                    }
                    for (int y = g.runBottom(at[0], top, at[1]); y <= top; y += 2) {
                        m.check(IslandWater.shouldSkipCarver(at[0], y, at[1]), "carver in the cap at " + at[0] + "," + y
                                + "," + at[1] + " on " + who(l));
                    }
                }
            }
            int[] c = ToadstoolIsland.stalkCentre(l);
            m.refute(IslandWater.shouldSkipCarver(c[0], l.altitude - 50, c[1]), "carver kept off the stalk of " + who(l));
            // The skin, a block inside the stalk's wall and a block outside it, from the foot up to the underside.
            int foot = l.altitude - ToadstoolIsland.shape(l).stalkDepth;
            double wall = ToadstoolIsland.shape(l).stalkR;
            for (double out : new double[] {-1.0, 1.0}) {
                for (int a = 0; a < 16; a++) {
                    int x = (int) Math.round(c[0] + (wall + out) * Math.cos(a * Math.PI / 8));
                    int z = (int) Math.round(c[1] + (wall + out) * Math.sin(a * Math.PI / 8));
                    for (int y = foot; y < l.altitude + ToadstoolIsland.GILL_DY; y += 3) {
                        skin[0]++;
                        m.check(IslandWater.shouldSkipCarver(x, y, z), "carver in the stalk's skin at " + x + "," + y
                                + "," + z + " on " + who(l));
                    }
                }
            }
        }
        System.out.println("toadstool stalk skin blocks kept from carvers " + skin[0]);
        m.assertNone();
    }

    /** No block over Y 304 or the band over the altitude, none under the band's lowest 12. */
    @Test
    void bodyInBand() {
        for (IslandLayout l : sample()) {
            Grid g = grid(l);
            int[] extent = {Integer.MIN_VALUE, Integer.MAX_VALUE};
            int floor = l.altitude - com.skylore.islands.worldgen.IslandLayout.Y_PAD_BELOW;
            forBody(l, 5, (x, z) -> {
                int top = g.rockTop(x, z, g.topY());
                extent[0] = Math.max(extent[0], top);
                for (int y = Math.max(TerrainProbe.MIN_Y, floor - 4); y < top; y++) {
                    if (g.solid(x, y, z)) {
                        extent[1] = Math.min(extent[1], y);
                        break;
                    }
                }
            });
            assertTrue(extent[0] <= 304, "top " + extent[0] + " on " + who(l));
            assertTrue(extent[0] <= l.altitude + com.skylore.islands.worldgen.IslandLayout.Y_PAD_ABOVE - 10,
                    "top " + extent[0] + " over the band on " + who(l));
            assertTrue(extent[1] >= Math.max(TerrainProbe.MIN_Y, floor + 12), "bottom " + extent[1] + " on " + who(l));
        }
    }

    /** A cap column's blocks depend on the position alone, and every body column has one. */
    @Test
    void paintIsPerBlock() {
        for (IslandLayout l : sample().subList(0, 3)) {
            int[] checked = new int[1];
            int foot = l.altitude - ToadstoolIsland.stalkDepth(l) - 2;
            forBody(l, 3, (x, z) -> {
                ToadstoolIsland.Column col = ToadstoolIsland.capColumn(l, x, z);
                assertNotNull(col, "no cap column at " + x + "," + z);
                for (int y = foot; y <= l.altitude + 20; y += 3) {
                    BlockState first = col.blockAt(x, y, z);
                    ToadstoolIsland.Column other = ToadstoolIsland.capColumn(l, x + 1, z - 2);
                    if (other != null) {
                        other.blockAt(x + 1, y + 1, z - 2);
                    }
                    assertEquals(first, ToadstoolIsland.capColumn(l, x, z).blockAt(x, y, z), x + "," + y + "," + z);
                    checked[0]++;
                }
            });
            assertTrue(checked[0] > 5000, "checked " + checked[0]);
        }
    }

    /**
     * A land bridge ends on the rim: on toadstools at the low end of a bridge, the bridge's last column before the
     * outline stands within DECK_SLACK blocks of the rim's ground beside it. Bridges are rare, so here every island the
     * other types leave eligible is a toadstool. Bridges between islands that are neither mesa nor toadstool keep their
     * deck at the lower altitude plus 6.
     */
    @Test
    void bridgesEndOnTheRim() {
        Misses m = new Misses();
        SkyloreConfig.setIslandTypeChanceOverride(IslandType.TOADSTOOL, 1);
        List<Integer> offs = new ArrayList<>();
        List<Integer> hangs = new ArrayList<>();
        int bridges = 0;
        int plain = 0;
        int unmet = 0;
        for (int cx = -HALF; cx < HALF; cx++) {
            for (int cz = -HALF; cz < HALF; cz++) {
                IslandLayout l = TerrainProbe.layoutOfCell(cx, cz);
                if (l == null || l.archetype < 0) {
                    continue;
                }
                for (int ox = -1; ox <= 1; ox++) {
                    for (int oz = -1; oz <= 1; oz++) {
                        IslandLayout b = TerrainProbe.layoutOfCell(cx + ox, cz + oz);
                        if (ox == 0 && oz == 0 || b == null || b.archetype < 0 || b.altitude < l.altitude
                                || !com.skylore.islands.worldgen.IslandLayout.isLandBridge(l, b)) {
                            continue;
                        }
                        int tl = IslandType.of(l);
                        int tb = IslandType.of(b);
                        if (tl != IslandType.MESA && tl != IslandType.TOADSTOOL && tb != IslandType.MESA
                                && tb != IslandType.TOADSTOOL) {
                            m.check(IslandVolume.bridgeTopY(l, b) == l.altitude + 6, "plain bridge top "
                                    + IslandVolume.bridgeTopY(l, b) + " over " + l.altitude);
                            m.check(IslandVolume.bridgeDepth(l, b) == 28, "plain bridge depth "
                                    + IslandVolume.bridgeDepth(l, b));
                            plain++;
                        }
                        if (tl != IslandType.TOADSTOOL || cx + ox > HALF - 2 || cz + oz > HALF - 2) {
                            continue;
                        }
                        List<int[]> ends = bridgeEnds(l, b);
                        if (ends.isEmpty()) {
                            // Something else (a satellite, another island) stands where the bridge meets the outline.
                            unmet++;
                            continue;
                        }
                        int lip = l.altitude + ToadstoolIsland.GILL_DY - ToadstoolIsland.LIP_DROP;
                        for (int[] end : ends) {
                            int deck = rockUnder(end[0], end[1], l.altitude + 10, l.altitude - 60);
                            int ground = rockUnder(end[2], end[3], l.altitude + 10, l.altitude - 60);
                            // rockUnder answers its lower bound when it finds no rock, which would pass as level.
                            m.check(deck > l.altitude - 60, "no bridge deck at " + end[0] + "," + end[1] + " on " + who(l));
                            m.check(ground > l.altitude - 60, "no rim ground at " + end[2] + "," + end[3] + " on "
                                    + who(l));
                            offs.add(deck - ground);
                            m.check(Math.abs(deck - ground) <= DECK_SLACK, "bridge deck " + deck + " at " + end[0] + ","
                                    + end[1] + " against the rim " + ground + " at " + end[2] + "," + end[3] + " on "
                                    + who(l));
                            int y = deck;
                            while (y > l.altitude - 60 && TerrainProbe.solid(end[0], y - 1, end[1])) {
                                y--;
                            }
                            hangs.add(lip - y);
                        }
                        bridges++;
                    }
                }
            }
        }
        System.out.println("toadstool bridges " + bridges + " (" + unmet + " meeting something else first), plain " + plain
                + "; deck over the rim " + summary(offs)
                + "; bridge under the lip " + summary(hangs));
        m.check(bridges >= 3, "bridged toadstools " + bridges);
        m.check(plain >= 3, "plain bridges " + plain);
        m.assertNone();
    }

    /** The highest solid y of column (x, z) from {@code from} down to {@code to}, or {@code to} when there is none. */
    private static int rockUnder(int x, int z, int from, int to) {
        for (int y = from; y > to; y--) {
            if (TerrainProbe.solid(x, y, z)) {
                return y;
            }
        }
        return to;
    }

    /**
     * The bridge a-b's last columns before island a's outline, along the middle half of its width: each a column off
     * a's body on the bridge with a body column of a beside it, as {x, z, beside x, beside z}.
     */
    private static List<int[]> bridgeEnds(IslandLayout a, IslandLayout b) {
        long[] c0 = centre(a);
        long[] c1 = centre(b);
        double len = Math.hypot(c1[0] - c0[0], c1[1] - c0[1]);
        // Where the line between the centres leaves a's body: the bridge meets the outline round there.
        int cx = (int) c0[0];
        int cz = (int) c0[1];
        for (double t = 0; t < len; t += 1.0) {
            int x = (int) Math.round(c0[0] + (c1[0] - c0[0]) * t / len);
            int z = (int) Math.round(c0[1] + (c1[1] - c0[1]) * t / len);
            if (normDist(a, x, z) >= 1.0) {
                cx = x;
                cz = z;
                break;
            }
        }
        List<int[]> out = new ArrayList<>();
        int[][] sides = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
        for (int x = cx - 30; x <= cx + 30; x++) {
            for (int z = cz - 30; z <= cz + 30; z++) {
                double wx = x + com.skylore.islands.worldgen.IslandLayout.warpOffsetX(x, z);
                double wz = z + com.skylore.islands.worldgen.IslandLayout.warpOffsetZ(x, z);
                if (normDist(a, x, z) < 1.0 || normDist(b, x, z) < 1.0
                        || com.skylore.islands.worldgen.IslandLayout.distanceToSegment(wx, wz, a.centerX, a.centerZ,
                        b.centerX, b.centerZ) > com.skylore.islands.worldgen.IslandLayout.LAND_BRIDGE_HALF_WIDTH / 2) {
                    continue;
                }
                for (int[] d : sides) {
                    if (normDist(a, x + d[0], z + d[1]) < 1.0) {
                        out.add(new int[] {x, z, x + d[0], z + d[1]});
                        break;
                    }
                }
            }
        }
        return out;
    }

    /**
     * The traced distance grid agrees with the plain outline on every toadstool and every mesa in the test area: no
     * column inside the outline by more than OUTLINE_SLACK blocks reads as outside, and none outside it by more than
     * that reads as inside.
     */
    @Test
    void outlineGridMatchesTheOutline() {
        Misses m = new Misses();
        int islands = 0;
        long columns = 0;
        Map<String, Integer> kinds = new HashMap<>();
        for (int type : new int[] {IslandType.TOADSTOOL, IslandType.MESA}) {
            List<IslandLayout> all = new ArrayList<>();
            TerrainProbe.findLayout(l -> {
                if (IslandType.of(l) == type) {
                    all.add(l);
                }
                return false;
            }, HALF);
            for (IslandLayout l : all) {
                islands++;
                long[] c = centre(l);
                int reach = (int) (l.baseRadius * com.skylore.islands.worldgen.IslandLayout.MAX_SHAPE_SCALE) + 24;
                int side = 2 * reach + 1;
                int x0 = (int) c[0] - reach;
                int z0 = (int) c[1] - reach;
                boolean[] body = new boolean[side * side];
                for (int i = 0; i < side; i++) {
                    for (int k = 0; k < side; k++) {
                        body[i * side + k] = normDist(l, x0 + i, z0 + k) < 1.0;
                    }
                }
                int r = OUTLINE_SLACK;
                for (int i = r; i < side - r; i += 2) {
                    for (int k = r; k < side - r; k += 2) {
                        boolean in = body[i * side + k];
                        boolean deep = true;
                        for (int di = -r; di <= r && deep; di++) {
                            for (int dk = -r; dk <= r && deep; dk++) {
                                deep = di * di + dk * dk > r * r || body[(i + di) * side + k + dk] == in;
                            }
                        }
                        if (!deep) {
                            continue;
                        }
                        columns++;
                        int x = x0 + i;
                        int z = z0 + k;
                        double traced = type == IslandType.TOADSTOOL ? ToadstoolIsland.inDist(l, x, z)
                                : MesaIsland.inDist(l, x, z);
                        if (traced > 0.0 != in) {
                            kinds.merge(IslandType.name(type) + " " + l.cellX + "," + l.cellZ + (in ? " in" : " out"), 1, Integer::sum);
                        }
                        m.check(traced > 0.0 == in, (in ? "inside" : "outside") + " reads " + traced + " at " + x + ","
                                + z + " on " + IslandType.name(type) + " cell " + l.cellX + "," + l.cellZ);
                    }
                }
            }
        }
        System.out.println("outline grid: " + islands + " islands, " + columns + " columns, " + m.count() + " misses " + kinds);
        m.assertNone();
    }

    /**
     * The trace's scan, which leaves out the square's corners past the disc the body lies in and the angle wherever the
     * shape's bounds settle a column, builds exactly the grid and outer outline that scanning every column of the
     * square with normAt builds: on every mesa, toadstool and archway in the test area.
     */
    @Test
    void quickScanMatchesTheFullScan() {
        Misses m = new Misses();
        int islands = 0;
        long quick = 0;
        long full = 0;
        for (int type : new int[] {IslandType.TOADSTOOL, IslandType.MESA, IslandType.ARCHWAY}) {
            List<IslandLayout> all = new ArrayList<>();
            TerrainProbe.findLayout(l -> {
                if (IslandType.of(l) == type) {
                    all.add(l);
                }
                return false;
            }, HALF);
            for (IslandLayout l : all) {
                islands++;
                long[] c = centre(l);
                try {
                    long t0 = System.nanoTime();
                    OutlineGrid.fullScan = true;
                    OutlineGrid.Trace a = new OutlineGrid.Trace(l, (int) c[0], (int) c[1]);
                    long t1 = System.nanoTime();
                    OutlineGrid.fullScan = false;
                    OutlineGrid.Trace b = new OutlineGrid.Trace(l, (int) c[0], (int) c[1]);
                    long t2 = System.nanoTime();
                    full += t1 - t0;
                    quick += t2 - t1;
                    String at = " on " + IslandType.name(type) + " cell " + l.cellX + "," + l.cellZ;
                    m.check(a.grid().sameAs(b.grid()), "grids differ" + at);
                    m.check(java.util.Arrays.equals(a.outerPoints(), b.outerPoints()), "outer outlines differ" + at);
                    m.check(a.reach == b.reach, "reach " + a.reach + " against " + b.reach + at);
                } finally {
                    OutlineGrid.fullScan = false;
                }
            }
        }
        System.out.printf("quick scan against full: %d islands, traces %.2f ms against %.2f ms mean, %d misses%n", islands,
                quick / 1e6 / islands, full / 1e6 / islands, m.count());
        m.assertNone();
    }

    /** {@link OutlineGrid#shapeBounds} holds the shape factor of every archetype at every angle and phase. */
    @Test
    void shapeBoundsHold() {
        for (int arch = 0; arch <= 6; arch++) {
            double[] b = OutlineGrid.shapeBounds(arch);
            for (int p1 = 0; p1 < 256; p1 += 5) {
                for (int p2 = 0; p2 < 256; p2 += 5) {
                    for (int a = 0; a < 720; a++) {
                        double s = IslandVolume.getShapeMod(arch, a * Math.PI / 360.0, p1 * 0.025, p2 * 0.025);
                        assertTrue(s >= b[0] && s <= b[1], "archetype " + arch + " shape " + s + " outside " + b[0] + ".."
                                + b[1]);
                    }
                }
            }
        }
    }

    /**
     * The cap covers what the plain island covers: on every toadstool in the test area, every column of its body with
     * ground on the same island built plain (its type and the later ones off) more than COVER_SLACK blocks in from the
     * edge of that ground has cap rock; and no column more than PAST_SLACK blocks past the outline, with nothing else
     * standing within 3 blocks of it, has cap rock. (The plain island's own rim thins to nothing up to 15 blocks in
     * from the outline, so cap rock where it has none is the cap reaching its outline, not a fault.)
     */
    @Test
    void capCoversThePlainIsland() {
        Misses m = new Misses();
        List<int[]> cells = new ArrayList<>();
        for (IslandLayout l : toadstools()) {
            cells.add(new int[] {l.cellX, l.cellZ});
        }
        // Column lattice of each island, 2 blocks apart: ground at the cap's heights, toadstool first, plain second.
        List<boolean[][]> maps = new ArrayList<>();
        int past = 0;
        for (int pass = 0; pass < 2; pass++) {
            for (int type = IslandType.TOADSTOOL; type <= IslandType.LAST; type++) {
                SkyloreConfig.setIslandTypeChanceOverride(type, pass == 0 ? null : 0);
            }
            for (int n = 0; n < cells.size(); n++) {
                IslandLayout l = TerrainProbe.layoutOfCell(cells.get(n)[0], cells.get(n)[1]);
                assertEquals(pass == 0 ? IslandType.TOADSTOOL : IslandType.NONE, IslandType.of(l), who(l));
                long[] c = centre(l);
                int reach = (int) (l.baseRadius * com.skylore.islands.worldgen.IslandLayout.MAX_SHAPE_SCALE) + 8;
                Grid g = new Grid((int) c[0] - reach, (int) c[1] - reach, (int) c[0] + reach, (int) c[1] + reach,
                        l.altitude - 24, l.altitude + 16);
                int side = reach + 1;
                boolean[] ground = new boolean[side * side];
                for (int i = 0; i < side; i++) {
                    for (int k = 0; k < side; k++) {
                        int x = (int) c[0] - reach + 2 * i;
                        int z = (int) c[1] - reach + 2 * k;
                        boolean body = normDist(l, x, z) < 1.0;
                        boolean any = false;
                        for (int dy = -16; dy <= 6 && !any; dy += 2) {
                            any = g.solid(x, l.altitude + dy, z);
                        }
                        ground[i * side + k] = any && body;
                        if (pass == 0 && any && !body
                                && com.skylore.islands.worldgen.IslandLayout.layoutContaining(x, z) == null) {
                            boolean near = false;
                            boolean other = false;
                            for (int dx = -3; dx <= 3; dx++) {
                                for (int dz = -3; dz <= 3; dz++) {
                                    boolean ours = normDist(l, x + dx, z + dz) < 1.0;
                                    near |= ours && Math.abs(dx) <= PAST_SLACK && Math.abs(dz) <= PAST_SLACK;
                                    // Another island's or a satellite's edge rounds out onto open columns by a block
                                    // or two as well.
                                    other |= !ours && com.skylore.islands.worldgen.IslandLayout.layoutContaining(x + dx,
                                            z + dz) != null;
                                }
                            }
                            if (!other) {
                                past++;
                                m.check(near, "cap rock past the outline at " + x + "," + z + " on " + who(l));
                            }
                        }
                    }
                }
                if (pass == 0) {
                    maps.add(new boolean[][] {ground, null});
                } else {
                    maps.get(n)[1] = ground;
                }
            }
        }
        int checked = 0;
        // Misses at slack 2, 4 and 6 blocks, for the record; the test holds the cap to COVER_SLACK.
        int[] at = new int[3];
        for (int n = 0; n < cells.size(); n++) {
            boolean[] cap = maps.get(n)[0];
            boolean[] plain = maps.get(n)[1];
            int side = (int) Math.round(Math.sqrt(cap.length));
            for (int r = 1; r <= 3; r++) {
                for (int i = r; i < side - r; i++) {
                    for (int k = r; k < side - r; k++) {
                        boolean deep = true;
                        for (int di = -r; di <= r && deep; di++) {
                            for (int dk = -r; dk <= r && deep; dk++) {
                                deep = di * di + dk * dk > r * r || plain[(i + di) * side + k + dk];
                            }
                        }
                        if (!deep) {
                            continue;
                        }
                        if (!cap[i * side + k]) {
                            at[r - 1]++;
                        }
                        if (2 * r == COVER_SLACK) {
                            checked++;
                            m.check(cap[i * side + k], "no cap over plain ground at lattice " + i + "," + k + " of cell "
                                    + cells.get(n)[0] + "," + cells.get(n)[1]);
                        }
                    }
                }
            }
        }
        System.out.println("cap against the plain island: " + cells.size() + " islands, " + checked + " columns under "
                + "plain ground, misses at slack 2/4/6: " + at[0] + "/" + at[1] + "/" + at[2] + "; " + past
                + " rock columns past the outline, " + m.count() + " misses");
        m.assertNone();
    }

    /**
     * The island seen in game (seed 20261126, the pack's own config, which is the test config): along the south bay's
     * straight stretch the cap's face stands on the outline, its first rock at the underside's height within a block of
     * the first body column, not on the density corners' row at z 1360.
     */
    @Test
    void bayInGameFollowsTheOutline() {
        Misses m = new Misses();
        try {
            TerrainProbe.useSeed(SEEN_SEED);
            IslandLayout l = TerrainProbe.layoutOfCell(-38, 2);
            assertNotNull(l);
            assertEquals(IslandType.TOADSTOOL, IslandType.of(l), who(l));
            List<Integer> offs = new ArrayList<>();
            for (int x = -19252; x <= -19228; x++) {
                int edge = 1350;
                while (normDist(l, x, edge) >= 1.0) {
                    edge++;
                }
                int face = edge - 2;
                while (face < edge + 8 && !TerrainProbe.solid(x, l.altitude + ToadstoolIsland.GILL_DY, face)) {
                    face++;
                }
                offs.add(face - edge);
                m.check(face >= edge && face <= edge + 1, "face at z " + face + " against the outline's first column "
                        + edge + " at x " + x);
            }
            System.out.println("seen bay: face past the outline's first column " + summary(offs));
        } finally {
            TerrainProbe.useSeed(TerrainProbe.SEED);
        }
        m.assertNone();
    }

    /**
     * The rim shell holds no rock and changes nothing that stands on another island's columns, a satellite's, an
     * islet's or a bridge's: within its reach past every toadstool's outline, the blocks of every column something else
     * stands on are the same with the shell as without it, but for another toadstool's own columns within its own
     * shell's reach of its outline, which that shell shapes. Such columns are rare at the usual chance, so here every
     * island the other types leave eligible is a toadstool.
     */
    @Test
    void shellLeavesNeighboursAlone() {
        Misses m = new Misses();
        SkyloreConfig.setIslandTypeChanceOverride(IslandType.TOADSTOOL, 1);
        List<int[]> columns = new ArrayList<>();
        List<IslandLayout> owners = new ArrayList<>();
        java.util.Set<String> places = new java.util.HashSet<>();
        for (int cx = -HALF / 2; cx < HALF / 2; cx++) {
            for (int cz = -HALF / 2; cz < HALF / 2; cz++) {
                IslandLayout l = TerrainProbe.layoutOfCell(cx, cz);
                if (l == null || l.archetype < 0 || !IslandType.isToadstool(l)) {
                    continue;
                }
                long[] c = centre(l);
                int reach = (int) (l.baseRadius * com.skylore.islands.worldgen.IslandLayout.MAX_SHAPE_SCALE) + 40;
                for (int x = (int) c[0] - reach; x <= c[0] + reach; x += 2) {
                    for (int z = (int) c[1] - reach; z <= c[1] + reach; z += 2) {
                        double in = ToadstoolIsland.inDist(l, x, z);
                        if (in > 0.0 || in <= -SHELL_NEIGHBOURS || normDist(l, x, z) < 1.0) {
                            continue;
                        }
                        IslandLayout at = com.skylore.islands.worldgen.IslandLayout.layoutContaining(x, z);
                        if (at == null) {
                            continue;
                        }
                        // Near another toadstool's own outline its own shell shapes the column, and the comparison
                        // turns that off too; deeper in, the column is compared.
                        if (IslandType.of(at) == IslandType.TOADSTOOL) {
                            double own = ToadstoolIsland.inDist(at, x, z);
                            if (own > -SHELL_NEIGHBOURS && own <= OWN_SHELL_IN) {
                                continue;
                            }
                        }
                        columns.add(new int[] {x, z});
                        owners.add(l);
                        places.add(l.cellX + "," + l.cellZ + ">" + at.cellX + "," + at.cellZ);
                    }
                }
            }
        }
        m.check(places.size() >= 5, "places " + places);
        boolean[][] with = new boolean[columns.size()][];
        for (int pass = 0; pass < 2; pass++) {
            ToadstoolIsland.shellsOff = pass == 1;
            // A config change drops the cached columns, so the terrain is worked out again with or without the shell.
            SkyloreConfig.setIslandTypeChanceOverride(IslandType.TOADSTOOL, 1);
            try {
                for (int i = 0; i < columns.size(); i++) {
                    IslandLayout l = owners.get(i);
                    int lo = l.altitude - 40;
                    int hi = l.altitude + 30;
                    int x = columns.get(i)[0];
                    int z = columns.get(i)[1];
                    if (pass == 0) {
                        with[i] = new boolean[hi - lo + 1];
                    }
                    for (int y = lo; y <= hi; y++) {
                        boolean solid = TerrainProbe.solid(x, y, z);
                        if (pass == 0) {
                            with[i][y - lo] = solid;
                        } else {
                            m.check(with[i][y - lo] == solid, (solid ? "rock taken" : "rock added") + " by the shell at "
                                    + x + "," + y + "," + z + " past " + who(l));
                        }
                    }
                }
            } finally {
                ToadstoolIsland.shellsOff = false;
            }
        }
        System.out.println("toadstool shell neighbours: " + columns.size() + " columns, " + places.size() + " places");
        m.assertNone();
    }

    /** The sample, and the smallest and the largest toadstools in the test area, for the light tests. */
    private static List<IslandLayout> lightSample() {
        List<IslandLayout> out = new ArrayList<>(sample());
        IslandLayout least = null;
        IslandLayout most = null;
        for (IslandLayout l : toadstools()) {
            least = least == null || l.baseRadius < least.baseRadius ? l : least;
            most = most == null || l.baseRadius > most.baseRadius ? l : most;
        }
        for (IslandLayout l : new IslandLayout[] {least, most}) {
            if (!out.contains(l)) {
                out.add(l);
            }
        }
        return out;
    }

    /** The stalk's lights of {@code l}, as packed x, y, z, swept over its box. */
    private static List<int[]> lights(IslandLayout l) {
        int[] box = ToadstoolIsland.lightBox(l);
        List<int[]> out = new ArrayList<>();
        for (int x = box[0]; x <= box[3]; x++) {
            for (int z = box[2]; z <= box[5]; z++) {
                for (int y = box[1]; y <= box[4]; y++) {
                    if (ToadstoolIsland.lightAt(l, x, y, z)) {
                        out.add(new int[] {x, y, z});
                    }
                }
            }
        }
        return out;
    }

    /**
     * The stalk's and the bulb's skin is evenly lit: every air block a skin block faces (a side, the bulb's rounded
     * foot under it past the stalk's wall, the bulb's shoulder over it) is at most LIT_REACH blocks through air from a
     * light, walked breadth first through the terrain at block level, so the stalk's own body shadows. Skin is every
     * solid block under the cap's underside within the bulb's reach of the stalk, but the lip's where the lip comes
     * near.
     */
    @Test
    void stalkIsLit() {
        Misses m = new Misses();
        int[] levels = new int[16];
        int worst = 0;
        List<Integer> under = new ArrayList<>();
        List<Integer> footUnder = new ArrayList<>();
        int[][] sides = {{1, 0, 0}, {-1, 0, 0}, {0, 0, 1}, {0, 0, -1}};
        for (IslandLayout l : lightSample()) {
            Grid g = grid(l);
            int[] box = ToadstoolIsland.lightBox(l);
            int[] c = ToadstoolIsland.stalkCentre(l);
            double stalk = ToadstoolIsland.stalkRadius(l);
            double reach = ToadstoolIsland.bulbRadius(l) + 3.0;
            int x0 = box[0] - 8;
            int z0 = box[2] - 8;
            int y0 = box[1] - 3;
            int nx = box[3] + 8 - x0 + 1;
            int nz = box[5] + 8 - z0 + 1;
            int ny = l.altitude + ToadstoolIsland.GILL_DY + 2 - y0 + 1;
            boolean[] solid = new boolean[nx * ny * nz];
            int[] dist = new int[solid.length];
            java.util.Arrays.fill(dist, Integer.MAX_VALUE);
            for (int i = 0; i < nx; i++) {
                for (int k = 0; k < nz; k++) {
                    for (int j = 0; j < ny; j++) {
                        solid[(i * nz + k) * ny + j] = g.solid(x0 + i, y0 + j, z0 + k);
                    }
                }
            }
            ArrayDeque<Integer> queue = new ArrayDeque<>();
            for (int[] p : lights(l)) {
                int at = ((p[0] - x0) * nz + p[2] - z0) * ny + p[1] - y0;
                dist[at] = 0;
                queue.add(at);
            }
            while (!queue.isEmpty()) {
                int at = queue.poll();
                int j = at % ny;
                int k = at / ny % nz;
                int i = at / ny / nz;
                if (dist[at] >= 15) {
                    continue;
                }
                int[][] dirs = {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}};
                for (int[] d : dirs) {
                    int a = i + d[0];
                    int b = j + d[1];
                    int e = k + d[2];
                    if (a < 0 || b < 0 || e < 0 || a >= nx || b >= ny || e >= nz) {
                        continue;
                    }
                    int to = (a * nz + e) * ny + b;
                    if (!solid[to] && dist[to] > dist[at] + 1) {
                        dist[to] = dist[at] + 1;
                        queue.add(to);
                    }
                }
            }
            int top = l.altitude + ToadstoolIsland.GILL_DY - 1;
            int foot = l.altitude - ToadstoolIsland.stalkDepth(l);
            Map<Long, Double> edges = new HashMap<>();
            for (int i = 1; i < nx - 1; i++) {
                for (int k = 1; k < nz - 1; k++) {
                    int x = x0 + i;
                    int z = z0 + k;
                    double r = Math.hypot(x - c[0], z - c[1]);
                    if (r > reach || !own(l, x, z)) {
                        continue;
                    }
                    for (int j = 1; j < ny - 1; j++) {
                        int y = y0 + j;
                        if (y > top || !solid[(i * nz + k) * ny + j]) {
                            continue;
                        }
                        if (y >= l.altitude + ToadstoolIsland.GILL_DY - ToadstoolIsland.LIP_DROP - 2) {
                            long key = com.skylore.islands.worldgen.IslandLayout.packedXZ(x, z);
                            double edge = edges.computeIfAbsent(key, q -> toEdge(l, x, z, LIP_REACH));
                            if (edge < LIP_REACH) {
                                continue;
                            }
                        }
                        // The stalk's own foot, inside the wall and under its lowest designed block, faces down into
                        // the dark under the stalk: its underside, not the bulb's rounded foot.
                        if (r < stalk && y < foot || r < stalk - FOOT_IN && y <= foot + 1) {
                            for (int[] d : new int[][] {{1, 0, 0}, {-1, 0, 0}, {0, 0, 1}, {0, 0, -1}, {0, -1, 0}}) {
                                int at = ((i + d[0]) * nz + k + d[2]) * ny + j + d[1];
                                if (!solid[at]) {
                                    footUnder.add(15 - Math.min(15, dist[at]));
                                }
                            }
                            continue;
                        }
                        List<int[]> faces = new ArrayList<>();
                        for (int[] d : sides) {
                            faces.add(new int[] {i + d[0], j, k + d[2]});
                        }
                        if (r >= stalk) {
                            faces.add(new int[] {i, j - 1, k});
                        }
                        faces.add(new int[] {i, j + 1, k});
                        for (int[] f : faces) {
                            int at = (f[0] * nz + f[2]) * ny + f[1];
                            if (solid[at]) {
                                continue;
                            }
                            int d = dist[at];
                            worst = Math.max(worst, Math.min(d, 15));
                            levels[Math.max(0, 15 - Math.min(d, 15))]++;
                            m.check(d <= LIT_REACH, "skin face at " + (x0 + f[0]) + "," + (y0 + f[1]) + ","
                                    + (z0 + f[2]) + " " + d + " from a light on " + who(l));
                        }
                    }
                }
            }
            // The underside within 8 blocks of the stalk: the air block under the cap's lowest block.
            for (int i = 0; i < nx; i++) {
                for (int k = 0; k < nz; k++) {
                    int x = x0 + i;
                    int z = z0 + k;
                    double r = Math.hypot(x - c[0], z - c[1]);
                    if (r <= stalk + 1.0 || r > stalk + 8.0 || !own(l, x, z)) {
                        continue;
                    }
                    for (int j = ny - 1; j > 0; j--) {
                        if (solid[(i * nz + k) * ny + j] && !solid[(i * nz + k) * ny + j - 1]) {
                            under.add(15 - Math.min(15, dist[(i * nz + k) * ny + j - 1]));
                            break;
                        }
                    }
                }
            }
        }
        StringBuilder spread = new StringBuilder();
        for (int v = 15; v >= 0; v--) {
            if (levels[v] > 0) {
                spread.append(" ").append(v).append(":").append(levels[v]);
            }
        }
        System.out.println("toadstool skin faces by light level" + spread + "; worst distance " + worst
                + "; underside within 8 of the stalk " + summary(under) + "; the stalk's own foot underside "
                + summary(footUnder));
        m.assertNone();
    }

    /**
     * Every light stands in a block that is air at block level, on the island's own column, inside the stalk's box,
     * where the paint puts nothing; and how many each toadstool gets.
     */
    @Test
    void lightsStandInAir() {
        Misses m = new Misses();
        for (IslandLayout l : lightSample()) {
            Grid g = grid(l);
            int[] box = ToadstoolIsland.lightBox(l);
            List<int[]> ls = lights(l);
            m.check(ls.size() > 50, "lights " + ls.size() + " on " + who(l));
            for (int[] p : ls) {
                String at = " at " + p[0] + "," + p[1] + "," + p[2] + " on " + who(l);
                m.refute(g.solid(p[0], p[1], p[2]), "light in rock" + at);
                m.check(own(l, p[0], p[2]), "light off the island" + at);
                m.check(p[0] >= box[0] && p[0] <= box[3] && p[1] >= box[1] && p[1] <= box[4] && p[2] >= box[2]
                        && p[2] <= box[5], "light outside the box" + at);
            }
        }
        List<Integer> counts = new ArrayList<>();
        IslandLayout least = null;
        IslandLayout most = null;
        int leastN = 0;
        int mostN = 0;
        for (IslandLayout l : toadstools()) {
            int n = lights(l).size();
            counts.add(n);
            if (least == null || l.baseRadius < least.baseRadius) {
                least = l;
                leastN = n;
            }
            if (most == null || l.baseRadius > most.baseRadius) {
                most = l;
                mostN = n;
            }
        }
        System.out.println("toadstool lights per island " + summary(counts) + "; smallest island " + leastN
                + " (radius " + least.baseRadius + "), largest " + mostN + " (radius " + most.baseRadius + ")");
        m.assertNone();
    }

    /**
     * The lights are the same whichever order the chunks come in: swept chunk by chunk over the box forwards, then with
     * the shape built again from cold and swept backwards.
     */
    @Test
    void lightsSameWhateverChunkOrder() {
        Misses m = new Misses();
        for (IslandLayout l : lightSample()) {
            java.util.Set<Long> forward = sweepLights(l, true);
            l.typeShape = null;
            ToadstoolIsland.forgetShapes();
            java.util.Set<Long> back = sweepLights(l, false);
            m.check(!forward.isEmpty() && forward.equals(back), "lights differ on " + who(l));
        }
        m.assertNone();
    }

    /** The lights found sweeping the box chunk by chunk, in one order or its reverse. */
    private static java.util.Set<Long> sweepLights(IslandLayout l, boolean forwards) {
        int[] box = ToadstoolIsland.lightBox(l);
        List<int[]> chunks = new ArrayList<>();
        for (int cx = box[0] >> 4; cx <= box[3] >> 4; cx++) {
            for (int cz = box[2] >> 4; cz <= box[5] >> 4; cz++) {
                chunks.add(new int[] {cx, cz});
            }
        }
        if (!forwards) {
            java.util.Collections.reverse(chunks);
        }
        java.util.Set<Long> out = new java.util.HashSet<>();
        for (int[] ch : chunks) {
            for (int x = Math.max(box[0], ch[0] << 4); x <= Math.min(box[3], (ch[0] << 4) + 15); x++) {
                for (int z = Math.max(box[2], ch[1] << 4); z <= Math.min(box[5], (ch[1] << 4) + 15); z++) {
                    for (int y = box[1]; y <= box[4]; y++) {
                        if (ToadstoolIsland.lightAt(l, x, y, z)) {
                            out.add(((long) x << 40) ^ ((long) (y & 0xFFF) << 28) ^ (z & 0xFFFFFFFL));
                        }
                    }
                }
            }
        }
        return out;
    }

    /** The kept shape stays small: it holds no per-block arrays. */
    @Test
    void shapeStaysSmall() {
        long most = 0;
        long worst = 0;
        long total = 0;
        for (IslandLayout l : toadstools()) {
            l.typeShape = null;
        }
        ToadstoolIsland.forgetShapes();
        for (IslandLayout l : toadstools()) {
            long start = System.nanoTime();
            long bytes = ToadstoolIsland.retainedBytes(l);
            long took = System.nanoTime() - start;
            worst = Math.max(worst, took);
            total += took;
            most = Math.max(most, bytes);
        }
        System.out.printf("toadstool shapes: %d islands, mean build %.2f ms, worst %.2f ms, most kept %d bytes%n",
                toadstools().size(), total / 1e6 / toadstools().size(), worst / 1e6, most);
        assertTrue(most < 64 * 1024, "kept shape " + most + " bytes");
        assertFalse(toadstools().isEmpty());
    }
}
