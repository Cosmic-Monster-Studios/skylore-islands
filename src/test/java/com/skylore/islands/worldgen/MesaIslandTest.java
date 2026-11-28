package com.skylore.islands.worldgen;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.skylore.islands.config.SkyloreConfig;
import com.skylore.islands.worldgen.density.CellularIslandDensityFunction.IslandLayout;
import net.minecraft.SharedConstants;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Block;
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
import static org.junit.jupiter.api.Assertions.assertTrue;

class MesaIslandTest {
    private static final int HALF = 100;
    /** Mesas the block-level tests walk, spread over the radius range. */
    private static final int SAMPLE = 10;
    /** Points round the outline the rim tests stop at. */
    private static final int RIM_POINTS = 32;
    /**
     * The canyon tests start this many blocks in from the outline: the last corner on the body and the first past it
     * round every edge off over the outer couple of blocks.
     */
    private static final double RIM_ROUNDING = 2.0;
    /** Blocks the cap's outer top and bottom edges may round off by at the column 2 in from the outline. */
    private static final int EDGE_ROUNDING = 1;
    /** Blocks the corner between the wall and the cap's underside may fill in at OVERHANG - 3 in. */
    private static final int ROOF_FILLET = 2;
    /** The rim shell reaches this far past the outline, plus its clearance round what else stands there. */
    private static final int SHELL_REACH = 8;
    /**
     * The shell's corners reach 4 blocks past the outline and a block takes its density from corners up to 3 blocks
     * from it, so the neighbour test compares columns this far out.
     */
    private static final int SHELL_NEIGHBOURS = 7;
    /** An island's own shell, with its body's factor, shapes its columns up to this far in from its outline. */
    private static final int OWN_SHELL_IN = 3;
    /** Beside the path within this far of the bay's edge the floor ramps between the canyon's and the bay's. */
    private static final double BAY_JUNCTION = 5.0;
    /** Rim points where the outline turns more than this over half a step to the next are left out: tips of lobes. */
    private static final double MAX_TURN = Math.toRadians(40.0);
    /** Blocks a probe k along the normal may be from k in from the outline (the rim column is about half a block in). */
    private static final double NORMAL_SLACK = 1.0;
    /** The wall tests stop at rim points where the body reaches this far past the wall line along the normal. */
    private static final double SOFT_DEPTH = 6.0;
    /** The wall tests stop at rim points with the island's own body this far in along the normal. */
    private static final int RIM_DEPTH = 16;
    /** Rim points with a probe this close to the canyon's centreline or the bay are left out of the wall tests. */
    private static final double MOUTH_CLEAR = 10.0;

    private static final Set<Block> TERRACOTTA = Set.of(Blocks.TERRACOTTA, Blocks.ORANGE_TERRACOTTA,
            Blocks.RED_TERRACOTTA, Blocks.YELLOW_TERRACOTTA, Blocks.WHITE_TERRACOTTA, Blocks.BROWN_TERRACOTTA,
            Blocks.LIGHT_GRAY_TERRACOTTA);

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

    private static List<IslandLayout> mesaCache;
    private static List<IslandLayout> sampleCache;
    private static final Map<Long, Grid> GRIDS = new HashMap<>();

    /** Every mesa in the test area, found once for the class. */
    private static List<IslandLayout> mesas() {
        if (mesaCache != null) {
            return mesaCache;
        }
        List<IslandLayout> out = new ArrayList<>();
        for (int cx = -HALF; cx < HALF; cx++) {
            for (int cz = -HALF; cz < HALF; cz++) {
                IslandLayout l = TerrainProbe.layoutOfCell(cx, cz);
                if (l != null && l.archetype >= 0 && IslandType.isMesa(l)) {
                    out.add(l);
                }
            }
        }
        mesaCache = out;
        return out;
    }

    private static List<IslandLayout> sample() {
        if (sampleCache != null) {
            return sampleCache;
        }
        List<IslandLayout> all = new ArrayList<>(mesas());
        assertTrue(all.size() >= SAMPLE, "mesas " + all.size());
        all.sort((a, b) -> Integer.compare(a.baseRadius, b.baseRadius));
        List<IslandLayout> out = new ArrayList<>();
        for (int i = 0; i < SAMPLE; i++) {
            out.add(all.get(i * (all.size() - 1) / (SAMPLE - 1)));
        }
        sampleCache = out;
        return out;
    }

    private static String who(IslandLayout l) {
        return "cell " + l.cellX + "," + l.cellZ + " radius " + l.baseRadius + " plateau " + MesaIsland.plateau(l);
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

    private static boolean own(IslandLayout l, int x, int z) {
        IslandLayout at = com.skylore.islands.worldgen.IslandLayout.layoutContaining(x, z);
        return at != null && at.cellX == l.cellX && at.cellZ == l.cellZ;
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

        int surfaceY(int x, int z) {
            return rockTop(x, z, topY());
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

    // ---- the rim ---------------------------------------------------------------------------------------------------

    /** A point on the outline: the outermost body column along a ray from the centre, and the inward normal there. */
    private record Rim(int x, int z, double nx, double nz) {
        /** The column about {@code k} blocks in from the outline along the normal. */
        int[] in(double k) {
            return new int[] {(int) Math.floor(x + 0.5 + nx * k), (int) Math.floor(z + 0.5 + nz * k)};
        }
    }

    /** The outermost body column along a ray at block angle {@code a} from the column under the centre. */
    private static double[] outermost(IslandLayout l, double a) {
        long[] c = centre(l);
        double[] out = null;
        for (double t = 0; t < 3.0 * l.baseRadius; t += 0.5) {
            int x = (int) Math.floor(c[0] + 0.5 + Math.cos(a) * t);
            int z = (int) Math.floor(c[1] + 0.5 + Math.sin(a) * t);
            if (normDist(l, x, z) < 1.0) {
                out = new double[] {x, z};
            }
        }
        return out;
    }

    /** The rim point at block angle {@code a}, its normal along normDist's gradient over a few blocks. */
    private static Rim rim(IslandLayout l, double a) {
        double[] p = outermost(l, a);
        int x = (int) p[0];
        int z = (int) p[1];
        int d = 3;
        double gx = normDist(l, x + d, z) - normDist(l, x - d, z);
        double gz = normDist(l, x, z + d) - normDist(l, x, z - d);
        double len = Math.max(1e-9, Math.hypot(gx, gz));
        return new Rim(x, z, -gx / len, -gz / len);
    }

    /**
     * The rim points of {@code l} the wall tests stop at: of {@link #RIM_POINTS} round the outline, those whose probes
     * keep MOUTH_CLEAR blocks from the canyon's centreline and the bay, with the island's own body for {@link #RIM_DEPTH}
     * blocks in along the normal (not on a sliver the warp leaves past a lobe).
     */
    private static List<Rim> rims(IslandLayout l) {
        List<Rim> out = new ArrayList<>();
        for (int p = 0; p < RIM_POINTS; p++) {
            Rim r = rim(l, p * 2.0 * Math.PI / RIM_POINTS);
            boolean ours = true;
            double deepest = 0.0;
            for (double k = 0; k <= RIM_DEPTH && ours; k += 1.0) {
                int[] at = r.in(k);
                ours = own(l, at[0], at[1]) && normDist(l, at[0], at[1]) < 1.0
                        && (k > MesaIsland.OVERHANG + 4
                                || !nearCanyon(l, at[0], at[1], MOUTH_CLEAR - MesaIsland.CANYON_HALF));
                deepest = Math.max(deepest, MesaIsland.inDist(l, at[0], at[1]));
            }
            // A lobe narrower than twice the overhang has no wall under its cap: the slot runs under all of it. At the tip
            // of a lobe, or where the warp bends the outline sharply, a step along the normal is not a step in.
            ours &= deepest >= MesaIsland.OVERHANG + SOFT_DEPTH;
            for (int k : new int[] {2, MesaIsland.OVERHANG - 3, MesaIsland.OVERHANG + 2}) {
                int[] at = r.in(k);
                ours &= Math.abs(MesaIsland.inDist(l, at[0], at[1]) - (k + 0.5)) <= NORMAL_SLACK;
            }
            // Where something else stands just past the outline (a satellite, an islet, a bridge, another island) the
            // shell stays off and the edge is the plain one against it.
            for (int k = 1; k <= SHELL_REACH && ours; k++) {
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

    private static int capUnder(IslandLayout l) {
        return l.altitude + MesaIsland.plateau(l) - MesaIsland.CAP;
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

    // ---- tests -----------------------------------------------------------------------------------------------------

    /** The top is level: within 3 blocks of the plateau over the body away from the rim and the canyon. */
    @Test
    void topIsFlat() {
        Misses m = new Misses();
        for (IslandLayout l : sample()) {
            int plateau = MesaIsland.plateau(l);
            m.check(plateau >= 30 && plateau <= 52, "plateau " + plateau + " on " + who(l));
            Grid g = grid(l);
            int[] n = new int[2];
            List<String> bad = new ArrayList<>();
            forBody(l, 4, (x, z) -> {
                if (normDist(l, x, z) >= 0.85 || nearCanyon(l, x, z, 6.0) || !own(l, x, z)) {
                    return;
                }
                // From just over the designed top: another island may stand over this one.
                int top = g.rockTop(x, z, l.altitude + plateau + 12);
                n[0]++;
                if (Math.abs(top - (l.altitude + plateau)) > 3) {
                    bad.add(x + "," + top + "," + z);
                }
            });
            m.check(n[0] > 100, "top columns " + n[0] + " on " + who(l));
            m.check(bad.isEmpty(), bad.size() + " of " + n[0] + " off the plateau " + (l.altitude + plateau) + " on "
                    + who(l) + ": " + bad.subList(0, Math.min(8, bad.size())));
        }
        m.assertNone();
    }

    /**
     * True within {@code blocks} of the canyon's or the bay's edge (or inside them). Columns sit at their own
     * coordinates in the shape's geometry, so the column holding a point of the path is the one it rounds to.
     */
    private static boolean nearCanyon(IslandLayout l, int x, int z, double blocks) {
        double[] path = MesaIsland.canyonPath(l);
        for (int i = 0; i < path.length; i += 2) {
            if (Math.hypot(x - path[i], z - path[i + 1]) < MesaIsland.CANYON_HALF + blocks) {
                return true;
            }
        }
        int[] bay = MesaIsland.bayFloor(l);
        return Math.hypot(x - bay[0], z - bay[2]) < MesaIsland.bayRadius(l) + blocks;
    }

    /**
     * At every rim point the wall stands sheer: the column OVERHANG + 2 in from the outline is rock without a gap from
     * the cap's underside down to 2 over the ledge, and the column OVERHANG - 3 in is open from 3 over the ledge up to
     * ROOF_FILLET blocks under the cap's designed underside: the corner between the wall and the cap fills in that far
     * between the density corners.
     */
    @Test
    void wallsSheerAllRound() {
        Misses m = new Misses();
        for (IslandLayout l : sample()) {
            Grid g = grid(l);
            int under = capUnder(l);
            for (Rim r : rims(l)) {
                int[] wall = r.in(MesaIsland.OVERHANG + 2);
                for (int y = under; y >= l.altitude + MesaIsland.LEDGE_DY + 2; y--) {
                    m.check(g.solid(wall[0], y, wall[1]), "gap in the wall at " + wall[0] + "," + y + "," + wall[1]
                            + " on " + who(l));
                }
                int[] open = r.in(MesaIsland.OVERHANG - 3);
                for (int y = l.altitude + MesaIsland.LEDGE_DY + 2; y <= under - ROOF_FILLET; y++) {
                    m.refute(g.solid(open[0], y, open[1]), "rock under the cap at " + open[0] + "," + y + ","
                            + open[1] + " on " + who(l));
                }
            }
        }
        m.assertNone();
    }

    /**
     * The cap juts out over the ledge all round: the column 2 in from the outline is rock through the cap's CAP blocks
     * but its top and lowest (EDGE_ROUNDING: the cap's outer edges round off by a block between the density corners)
     * and open 4 under it, and the open stretch under the cap, from the outline in to the wall at the slot's middle
     * height, is 4 to 8 blocks.
     */
    @Test
    void capOverhangs() {
        Misses m = new Misses();
        List<Integer> widths = new ArrayList<>();
        for (IslandLayout l : sample()) {
            Grid g = grid(l);
            int under = capUnder(l);
            int top = l.altitude + MesaIsland.plateau(l);
            int mid = (l.altitude + MesaIsland.LEDGE_DY + under) / 2;
            for (Rim r : rims(l)) {
                int[] lip = r.in(2);
                for (int y = under + 1 + EDGE_ROUNDING; y <= top - EDGE_ROUNDING; y++) {
                    m.check(g.solid(lip[0], y, lip[1]), "no cap at " + lip[0] + "," + y + "," + lip[1] + " on "
                            + who(l));
                }
                m.refute(g.solid(lip[0], under - 4, lip[1]), "rock under the lip at " + lip[0] + "," + (under - 4)
                        + "," + lip[1] + " on " + who(l));
                int width = 0;
                while (width < 20) {
                    int[] at = r.in(width);
                    if (g.solid(at[0], mid, at[1])) {
                        break;
                    }
                    width++;
                }
                widths.add(width);
                m.check(width >= 4 && width <= 8, "overhang " + width + " at " + r.x + "," + r.z + " on " + who(l));
            }
        }
        System.out.println("mesa overhang widths " + summary(widths));
        m.assertNone();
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

    /**
     * A ledge runs round the wall's foot at the ordinary rim: 2 to 4 blocks in from the outline (the columns 2 and 3 in
     * from the outermost body column) the ground is 0 to 6 over the altitude with at least 8 open blocks over it, and
     * walking the ledge all the way round almost every step changes the ground by at most a block.
     */
    @Test
    void ledgeRoundTheFoot() {
        Misses m = new Misses();
        List<Integer> grounds = new ArrayList<>();
        for (IslandLayout l : sample()) {
            Grid g = grid(l);
            int under = capUnder(l);
            int mid = (l.altitude + MesaIsland.LEDGE_DY + under) / 2;
            for (Rim r : rims(l)) {
                for (int k = 2; k <= 3; k++) {
                    int[] at = r.in(k);
                    int ground = g.rockTop(at[0], at[1], mid);
                    int open = 0;
                    while (open < 40 && !g.solid(at[0], ground + 1 + open, at[1])) {
                        open++;
                    }
                    String where = " at " + at[0] + "," + ground + "," + at[1] + " (" + k + " in) on " + who(l);
                    m.check(ground - l.altitude >= 0 && ground - l.altitude <= 6, "ledge ground " + (ground
                            - l.altitude) + " over the altitude" + where);
                    m.check(open >= 8, "only " + open + " open over the ledge" + where);
                    grounds.add(ground - l.altitude);
                }
            }
            // All the way round, 3 blocks in.
            int steps = 0;
            int level = 0;
            int[] last = null;
            int lastGround = 0;
            for (int p = 0; p < 1440; p++) {
                int[] at = rim(l, p * 2.0 * Math.PI / 1440).in(3);
                if (last != null && last[0] == at[0] && last[1] == at[1] || !own(l, at[0], at[1])) {
                    continue;
                }
                int ground = g.rockTop(at[0], at[1], mid);
                if (last != null) {
                    steps++;
                    level += Math.abs(ground - lastGround) <= 1 ? 1 : 0;
                }
                last = at;
                lastGround = ground;
            }
            m.check(steps > 100, "steps " + steps + " on " + who(l));
            m.check(level >= 0.95 * steps, "level steps " + level + " of " + steps + " round the ledge of " + who(l));
        }
        System.out.println("mesa ledge ground over the altitude " + summary(grounds));
        m.assertNone();
    }

    /**
     * Every solid block in the outer OVERHANG + 3 blocks is joined through solid blocks (six ways) to the island's core
     * further in: nothing of the cap or the ledge floats.
     */
    @Test
    void capHoldsTogetherAtBlockLevel() {
        Misses m = new Misses();
        int box = 9;
        int[][] dirs = {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}};
        for (IslandLayout l : sample()) {
            Grid g = grid(l);
            int hi = l.altitude + MesaIsland.plateau(l) + 4;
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
                                || MesaIsland.inDist(l, x, z) >= MesaIsland.OVERHANG + 7;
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
                        if (!own(l, x, z) || MesaIsland.inDist(l, x, z) > MesaIsland.OVERHANG + 3) {
                            continue;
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
     * Up the canyon from the mouth to its inner end almost every step changes the floor by at most a block and none by
     * more than two; at every step five columns across the path are open for 3 blocks over the floor; the inner end
     * comes out within 2 of the top.
     */
    @Test
    void canyonWalkable() {
        Misses m = new Misses();
        List<Integer> rises = new ArrayList<>();
        for (IslandLayout l : sample()) {
            Grid g = grid(l);
            double[] path = MesaIsland.canyonPath(l);
            int[] bay = MesaIsland.bayFloor(l);
            int steps = 0;
            int gentle = 0;
            int lastX = Integer.MIN_VALUE;
            int lastZ = 0;
            int lastY = 0;
            for (int i = 0; i < path.length; i += 2) {
                int x = (int) Math.round(path[i]);
                int z = (int) Math.round(path[i + 1]);
                if (x == lastX && z == lastZ || MesaIsland.inDist(l, x, z) < RIM_ROUNDING) {
                    continue;
                }
                int floor = g.surfaceY(x, z);
                if (lastX != Integer.MIN_VALUE) {
                    int rise = Math.abs(floor - lastY);
                    steps++;
                    gentle += rise <= 1 ? 1 : 0;
                    rises.add(rise);
                    m.check(rise <= 2, "step of " + rise + " at " + x + "," + floor + "," + z + " on " + who(l));
                }
                // Across the path: the path's own direction from its neighbours.
                int j0 = Math.max(0, i - 2);
                int j1 = Math.min(path.length - 2, i + 2);
                double dx = path[j1] - path[j0];
                double dz = path[j1 + 1] - path[j0 + 1];
                double len = Math.hypot(dx, dz);
                // The five columns across the path nearest its centreline.
                List<int[]> across = new ArrayList<>();
                for (double o = 0.0; across.size() < 5; o = o > 0.0 ? -o : -o + 0.25) {
                    int ax = (int) Math.round(path[i] - dz / len * o);
                    int az = (int) Math.round(path[i + 1] + dx / len * o);
                    boolean had = false;
                    for (int[] c : across) {
                        had |= c[0] == ax && c[1] == az;
                    }
                    if (!had) {
                        across.add(new int[] {ax, az, (int) Math.signum(o) * (int) Math.ceil(Math.abs(o))});
                    }
                }
                for (int[] c : across) {
                    int ax = c[0];
                    int az = c[1];
                    int k = c[2];
                    if (Math.hypot(ax - bay[0], az - bay[2]) < MesaIsland.bayRadius(l) + BAY_JUNCTION) {
                        // The bay's own level floor, which meets the climbing one beside the path.
                        continue;
                    }
                    // Across the bent path a column may stand a block or two up or down the climb.
                    int own = g.rockTop(ax, az, floor + 3);
                    String where = " at " + ax + "," + own + "," + az + " (" + k + " across from " + x + "," + floor
                            + "," + z + ") on " + who(l);
                    m.check(Math.abs(own - floor) <= 2, "floor across the canyon" + where);
                    for (int y = Math.max(own, floor) + 1; y <= Math.max(own, floor) + 3; y++) {
                        m.refute(g.solid(ax, y, az), "canyon closed at " + y + where);
                    }
                }
                lastX = x;
                lastZ = z;
                lastY = floor;
            }
            m.check(steps >= 30, "steps " + steps + " on " + who(l));
            m.check(gentle >= 0.95 * steps, "gentle steps " + gentle + " of " + steps + " on " + who(l));
            int top = l.altitude + MesaIsland.plateau(l);
            m.check(Math.abs(lastY - top) <= 2, "inner end " + lastY + " against the top " + top + " on " + who(l));
        }
        System.out.println("mesa canyon rises per step " + summary(rises));
        m.assertNone();
    }

    /**
     * Over every mesa in the test area, not only the sample: the canyon's floor climbs from the mouth's rise to the
     * plateau over at least as many blocks along the way as it rises, so it climbs a block at a time however the
     * search for a way in turned out.
     */
    @Test
    void canyonClimbableOnEveryMesa() {
        Misses m = new Misses();
        double least = Double.MAX_VALUE;
        for (IslandLayout l : mesas()) {
            MesaIsland.Shape s = MesaIsland.shape(l);
            double run = s.length - s.climbFrom;
            least = Math.min(least, run / Math.max(1, s.plateau - 2));
            m.check(run >= s.plateau - 2, "canyon runs " + run + " to rise " + (s.plateau - 2) + " on " + who(l));
        }
        System.out.println("mesa canyons over " + mesas().size() + " mesas: least run per rise " + least);
        m.assertNone();
    }

    /** Nothing stands over the canyon's floor on its centreline. */
    @Test
    void canyonOpenToSky() {
        Misses m = new Misses();
        for (IslandLayout l : sample()) {
            Grid g = grid(l);
            double[] path = MesaIsland.canyonPath(l);
            for (int i = 0; i < path.length; i += 2) {
                int x = (int) Math.round(path[i]);
                int z = (int) Math.round(path[i + 1]);
                if (normDist(l, x, z) >= 1.0) {
                    continue;
                }
                double floor = MesaIsland.canyonFloorDy(l, x, z);
                m.refute(Double.isNaN(floor), "path off the canyon at " + x + "," + z + " on " + who(l));
                int top = g.surfaceY(x, z);
                m.check(top <= l.altitude + floor + 1.5, "rock at " + top + " over the floor "
                        + (l.altitude + floor) + " at " + x + "," + z + " on " + who(l));
            }
        }
        m.assertNone();
    }

    /**
     * The canyon's floor at the mouth, its first path column past the rounded rim, is 0 to 5 over the altitude and
     * within a block of the ledge's ground beside it, as far in from the outline.
     */
    @Test
    void mouthOpensOntoTheLedge() {
        Misses m = new Misses();
        for (IslandLayout l : sample()) {
            Grid g = grid(l);
            double[] path = MesaIsland.canyonPath(l);
            int i = 0;
            while (MesaIsland.inDist(l, (int) Math.round(path[i]), (int) Math.round(path[i + 1])) < RIM_ROUNDING) {
                i += 2;
            }
            int x = (int) Math.round(path[i]);
            int z = (int) Math.round(path[i + 1]);
            double in = MesaIsland.inDist(l, x, z);
            int floor = g.surfaceY(x, z);
            String at = " at " + x + "," + floor + "," + z + " on " + who(l);
            m.check(floor - l.altitude >= 0 && floor - l.altitude <= 5, "mouth floor " + (floor - l.altitude) + at);
            // Beside it: the nearest columns of the ledge as far in from the outline, past the canyon's side.
            List<int[]> beside = new ArrayList<>();
            for (int dx = -24; dx <= 24; dx++) {
                for (int dz = -24; dz <= 24; dz++) {
                    int bx = x + dx;
                    int bz = z + dz;
                    double d = Math.hypot(dx, dz);
                    if (d >= MesaIsland.CANYON_HALF + 3 && own(l, bx, bz) && !MesaIsland.inCanyon(l, bx, bz)
                            && !nearCanyon(l, bx, bz, 2.0) && Math.abs(MesaIsland.inDist(l, bx, bz) - in) <= 0.75) {
                        beside.add(new int[] {bx, bz, (int) Math.round(d * 10)});
                    }
                }
            }
            beside.sort((p, q) -> Integer.compare(p[2], q[2]));
            // The ledge rises a block or two at the wall's foot, so of the nearest three the one most level with it.
            int seen = 0;
            int nearest = Integer.MAX_VALUE;
            String ledges = "";
            for (int[] b : beside.subList(0, Math.min(3, beside.size()))) {
                int ledge = g.rockTop(b[0], b[1], capUnder(l) - 1);
                nearest = Math.min(nearest, Math.abs(ledge - floor));
                ledges += " " + ledge + " at " + b[0] + "," + b[1];
                seen++;
            }
            m.check(seen == 0 || nearest <= 1, "mouth floor " + floor + " against the ledge" + ledges + at);
            m.check(seen >= 1, "no ledge beside the mouth" + at);
        }
        m.assertNone();
    }

    /**
     * Trees are kept off the canyon's and the bay's columns and a margin round them, and nowhere else: not off the top
     * 10 blocks from the canyon (the widest margin, round the mouth and the head, is 7), nor off any column of another
     * island but a stormcap's scorch.
     */
    @Test
    void noTreesInTheCanyon() {
        int others = 0;
        for (IslandLayout l : sample()) {
            double[] path = MesaIsland.canyonPath(l);
            for (int i = 0; i < path.length; i += 2) {
                int x = (int) Math.round(path[i]);
                int z = (int) Math.round(path[i + 1]);
                if (normDist(l, x, z) < 1.0 && own(l, x, z)) {
                    assertTrue(IslandType.treelessAt(x, z), "tree allowed in the canyon at " + x + "," + z + " on "
                            + who(l));
                }
            }
            int[] bay = MesaIsland.bayFloor(l);
            for (int dx = -3; dx <= 3; dx++) {
                for (int dz = -3; dz <= 3; dz++) {
                    assertTrue(IslandType.treelessAt(bay[0] + dx, bay[2] + dz), "tree allowed in the bay at "
                            + (bay[0] + dx) + "," + (bay[2] + dz) + " on " + who(l));
                }
            }
            int[] top = new int[1];
            forBody(l, 5, (x, z) -> {
                if (normDist(l, x, z) < 0.8 && !nearCanyon(l, x, z, 10.0) && own(l, x, z)) {
                    assertFalse(IslandType.treelessAt(x, z), "tree kept off the top at " + x + "," + z + " on " + who(l));
                    top[0]++;
                }
            });
            assertTrue(top[0] > 50, "top columns " + top[0] + " on " + who(l));
        }
        for (int type = IslandType.SHATTERED; type <= IslandType.LAST; type++) {
            // A stormcap keeps trees off its scorched middle, an archway off its arch, a cenote off the floor under
            // its ledge, a paddy off its terraces, an atoll off its lagoon, falls and ledges and a chained island off
            // its slots and ring bolts (StormcapIslandTest, ArchwayIslandTest, CenoteIslandTest, PaddyIslandTest,
            // AtollIslandTest and ChainedIslandTest cover them).
            if (type != IslandType.MESA && type != IslandType.STORMCAP && type != IslandType.ARCHWAY
                    && type != IslandType.CENOTE && type != IslandType.PADDY && type != IslandType.ATOLL
                    && type != IslandType.CHAINED) {
                for (int k = 0; k < 4; k++) {
                    IslandLayout o = typed(type, k);
                    if (o == null) {
                        continue;
                    }
                    long[] c = centre(o);
                    for (int dx = -40; dx <= 40; dx += 4) {
                        for (int dz = -40; dz <= 40; dz += 4) {
                            int x = (int) c[0] + dx;
                            int z = (int) c[1] + dz;
                            if (own(o, x, z)) {
                                assertFalse(IslandType.treelessAt(x, z), "tree kept off a " + IslandType.name(type)
                                        + " island at " + x + "," + z);
                                others++;
                            }
                        }
                    }
                }
            }
        }
        assertTrue(others > 1000, "other columns " + others);
    }

    /**
     * Trees stay off a margin round the canyon and the bay: every column of the island within 3 blocks of a canyon or
     * bay column is tree-free, and none further than 8.5 (the widest margin, 7, round the mouth and the head, one more,
     * and half a block: the margin runs from the canyon's side line, up to half a block past its last column) is.
     * Prints the share of the plateau's top that is tree-free with the margin and with the canyon and the bay alone.
     */
    @Test
    void treesClearOfTheCanyon() {
        Misses m = new Misses();
        int[] top = new int[3];
        for (IslandLayout l : sample()) {
            double[] path = MesaIsland.canyonPath(l);
            int[] bay = MesaIsland.bayFloor(l);
            int minX = bay[0];
            int maxX = bay[0];
            int minZ = bay[2];
            int maxZ = bay[2];
            for (int i = 0; i < path.length; i += 2) {
                minX = Math.min(minX, (int) path[i]);
                maxX = Math.max(maxX, (int) path[i]);
                minZ = Math.min(minZ, (int) path[i + 1]);
                maxZ = Math.max(maxZ, (int) path[i + 1]);
            }
            int pad = 24;
            Set<Long> open = new HashSet<>();
            for (int x = minX - pad; x <= maxX + pad; x++) {
                for (int z = minZ - pad; z <= maxZ + pad; z++) {
                    if (MesaIsland.inCanyon(l, x, z)) {
                        open.add(com.skylore.islands.worldgen.IslandLayout.packedXZ(x, z));
                    }
                }
            }
            for (int x = minX - pad + 10; x <= maxX + pad - 10; x++) {
                for (int z = minZ - pad + 10; z <= maxZ + pad - 10; z++) {
                    if (!own(l, x, z) || normDist(l, x, z) >= 1.0) {
                        continue;
                    }
                    double near = Double.POSITIVE_INFINITY;
                    for (int dx = -10; dx <= 10; dx++) {
                        for (int dz = -10; dz <= 10; dz++) {
                            if (open.contains(com.skylore.islands.worldgen.IslandLayout.packedXZ(x + dx, z + dz))) {
                                near = Math.min(near, Math.hypot(dx, dz));
                            }
                        }
                    }
                    boolean treeless = IslandType.treelessAt(x, z);
                    if (near <= 3.0) {
                        m.check(treeless, "tree allowed " + near + " from the canyon at " + x + "," + z + " on "
                                + who(l));
                    }
                    if (treeless) {
                        m.check(near <= 8.5, "tree kept off " + near + " from the canyon at " + x + "," + z + " on "
                                + who(l));
                    }
                }
            }
            forBody(l, 1, (x, z) -> {
                if (own(l, x, z) && MesaIsland.inDist(l, x, z) >= MesaIsland.OVERHANG
                        && !MesaIsland.inCanyon(l, x, z)) {
                    top[0]++;
                    top[1] += IslandType.treelessAt(x, z) ? 1 : 0;
                }
            });
        }
        System.out.printf("mesa plateau top tree-free: %.2f%% of %d columns (canyon and bay alone: 0%%)%n",
                100.0 * top[1] / top[0], top[0]);
        m.assertNone();
    }

    /**
     * The big oak seen at mesa "b"'s canyon mouth (seed 20261126, cell -19,8): every column its five-wide trunk stood
     * on is tree-free.
     */
    @Test
    void treesClearOfTheMouthSeen() {
        TerrainProbe.useSeed(20261126L);
        IslandLayout l = TerrainProbe.layoutOfCell(-19, 8);
        assertTrue(IslandType.isMesa(l), who(l));
        for (int x = -9671; x <= -9668; x++) {
            for (int z = 4408; z <= 4412; z++) {
                assertTrue(IslandType.treelessAt(x, z), "tree allowed at " + x + "," + z);
            }
        }
    }

    /**
     * Unpainted exposed blocks of a mesa's cap and cliff face in column (x, z), from over the ledge to under the top's
     * kept layers, through the interpolated terrain: {all exposed blocks, unpainted with the fringe, unpainted by the
     * island's own columns alone}. Null when the column is another island's, a satellite's, an islet's or a bridge's,
     * or holds no rock there.
     */
    private static int[] unpaintedFace(IslandLayout l, int x, int z, java.util.function.IntPredicate solidAt,
            java.util.function.IntPredicate openBeside, int top) {
        IslandLayout at = com.skylore.islands.worldgen.IslandLayout.layoutContaining(x, z);
        boolean ours = at != null && at.cellX == l.cellX && at.cellZ == l.cellZ && normDist(l, x, z) < 1.0;
        if (at != null && !ours) {
            return null;
        }
        MesaIsland.Column column = ours ? MesaIsland.wallColumn(l, x, z) : IslandTypeSurface.mesaFringe(x, z);
        int[] out = new int[3];
        for (int y = l.altitude + MesaIsland.LEDGE_DY; y <= top - MesaIsland.KEPT_TOP_LAYERS; y++) {
            if (!solidAt.test(y) || !openBeside.test(y)) {
                continue;
            }
            out[0]++;
            boolean painted = column != null && y >= column.bottomY() && y <= column.highestPainted(top);
            out[1] += painted ? 0 : 1;
            out[2] += painted && ours ? 0 : 1;
        }
        return out;
    }

    /**
     * Every exposed block of a mesa's cap and cliff face, from over the ledge to under the top's kept layers, gets a
     * band: also on the columns just past the outline, owned by nothing, where the terrain draws the cap's edge at an
     * outside corner. Walks every column within the shell's reach past the outline and the wall's paint depth in.
     */
    @Test
    void capFacePainted() {
        Misses m = new Misses();
        int[] total = new int[4];
        for (IslandLayout l : sample()) {
            Grid g = grid(l);
            long[] c = centre(l);
            int reach = (int) (l.baseRadius * com.skylore.islands.worldgen.IslandLayout.MAX_SHAPE_SCALE) + 12;
            int high = l.altitude + MesaIsland.plateau(l) + 12;
            for (int x = (int) c[0] - reach; x <= c[0] + reach; x++) {
                for (int z = (int) c[1] - reach; z <= c[1] + reach; z++) {
                    double in = MesaIsland.inDist(l, x, z);
                    if (in <= -4.0 || in >= MesaIsland.OVERHANG + 3) {
                        continue;
                    }
                    int cx = x;
                    int cz = z;
                    int top = g.rockTop(x, z, high);
                    if (top == Integer.MIN_VALUE) {
                        continue;
                    }
                    int[] miss = unpaintedFace(l, x, z, y -> g.solid(cx, y, cz),
                            y -> !g.solid(cx + 1, y, cz) || !g.solid(cx - 1, y, cz) || !g.solid(cx, y, cz + 1)
                                    || !g.solid(cx, y, cz - 1), top);
                    if (miss == null) {
                        continue;
                    }
                    for (int k = 0; k < 3; k++) {
                        total[k] += miss[k];
                    }
                    IslandLayout owner = com.skylore.islands.worldgen.IslandLayout.layoutContaining(x, z);
                    if (owner == null && miss[0] > 0) {
                        // A fringe face column: both gates the paint passes it through must let its chunk in.
                        int chunkX = x >> 4;
                        int chunkZ = z >> 4;
                        m.check(TypedReach.mayHoldTypedColumn(chunkX, chunkZ), "paint gate shuts the fringe at " + x
                                + "," + z + " on " + who(l));
                        m.check((IslandType.typesNearChunk(chunkX, chunkZ) & 1 << IslandType.MESA) != 0,
                                "no mesa near the fringe's chunk at " + x + "," + z + " on " + who(l));
                    }
                    if (miss[1] > 0 && besideOther(l, x, z)) {
                        // Left alone by rule: the rock there may be another island's, a satellite's, an islet's or a
                        // bridge's.
                        total[3] += miss[1];
                        continue;
                    }
                    m.check(miss[1] == 0, miss[1] + " unpainted face blocks at " + x + "," + z + " on " + who(l));
                }
            }
        }
        System.out.printf("mesa cap and cliff face: %d exposed blocks, unpainted %d (own columns alone: %d), of them %d"
                + " left beside another island, a satellite, an islet or a bridge%n", total[0], total[1], total[2],
                total[3]);
        // Left by the rule on the sample: one column beside the mesa's own satellite on cell -33,-1. More would mean
        // the fringe leaks beside satellites, islets or bridges.
        m.check(total[3] <= LEFT_BESIDE_OTHERS, total[3] + " face blocks left beside other rock");
        m.assertNone();
    }

    /** Face blocks the fringe paint may leave beside other rock over the sample: 2 today, at (-16793, -180). */
    private static final int LEFT_BESIDE_OTHERS = 2;

    /** True when a column within 2 of void column (x, z) is owned by anything but mesa {@code l}'s main body. */
    private static boolean besideOther(IslandLayout l, int x, int z) {
        for (int dx = -2; dx <= 2; dx++) {
            for (int dz = -2; dz <= 2; dz++) {
                IslandLayout n = com.skylore.islands.worldgen.IslandLayout.layoutContaining(x + dx, z + dz);
                if (n != null && (n.cellX != l.cellX || n.cellZ != l.cellZ || normDist(l, x + dx, z + dz) >= 1.0)) {
                    return true;
                }
            }
        }
        return false;
    }

    /** The bare corner columns seen on the caps of mesas "b" and "c" (seed 20261126) are painted. */
    @Test
    void capCornersSeenPainted() {
        Misses m = new Misses();
        TerrainProbe.useSeed(20261126L);
        int[][] seen = {{-9676, 4365}, {-9675, 4369}, {-9619, 4325}, {-9594, 4309}, {-9581, 4441}, {-9575, 4414},
                {-9532, 4355}, {3191, -12441}, {3192, -12438}, {3241, -12482}, {3264, -12350}, {3281, -12504},
                {3316, -12362}, {3405, -12520}, {3424, -12495}};
        // By the canyon's top bowl on "c": a block of the side's slope at the top of its column, which the paint left
        // as the surface laid it.
        IslandLayout c = com.skylore.islands.worldgen.IslandLayout.layoutContaining(3310, -12463);
        for (int[] q : new int[][] {{3374, 164, -12417}, {3393, 164, -12415}}) {
            MesaIsland.Column column = MesaIsland.wallColumn(c, q[0], q[2]);
            int top = TerrainProbe.surfaceY(q[0], q[2]);
            m.check(column != null && q[1] >= column.bottomY() && q[1] <= column.highestPainted(top),
                    "unpainted by the canyon at " + q[0] + "," + q[1] + "," + q[2]);
        }
        for (int[] q : seen) {
            IslandLayout l = q[0] < 0 ? TerrainProbe.layoutOfCell(-19, 8)
                    : com.skylore.islands.worldgen.IslandLayout.layoutContaining(3310, -12463);
            int x = q[0];
            int z = q[1];
            int top = TerrainProbe.surfaceY(x, z);
            m.check(top != Integer.MIN_VALUE, "no rock at " + x + "," + z);
            int[] miss = unpaintedFace(l, x, z, y -> TerrainProbe.solid(x, y, z),
                    y -> !TerrainProbe.solid(x + 1, y, z) || !TerrainProbe.solid(x - 1, y, z)
                            || !TerrainProbe.solid(x, y, z + 1) || !TerrainProbe.solid(x, y, z - 1), top);
            m.check(miss != null && miss[0] > 0, "nothing exposed at " + x + "," + z);
            m.check(miss != null && miss[1] == 0, (miss == null ? "?" : miss[1]) + " unpainted at " + x + "," + z);
        }
        m.assertNone();
    }

    /** The k-th island of a type in the test area, or null. */
    private static IslandLayout typed(int type, int k) {
        int seen = 0;
        for (int cx = -40; cx < 40; cx++) {
            for (int cz = -40; cz < 40; cz++) {
                IslandLayout l = TerrainProbe.layoutOfCell(cx, cz);
                if (l != null && l.archetype >= 0 && IslandType.of(l) == type && seen++ == k) {
                    return l;
                }
            }
        }
        return null;
    }

    /** One cache in the bay: on rock at block level, open over it up to the top, on the island's own column. */
    @Test
    void oneCacheInTheBay() throws Exception {
        Misses m = new Misses();
        assertEquals("skylore_islands:chests/mesa_cache", SkyCaches.MESA_CACHE_LOOT.location().toString());
        for (IslandLayout l : sample()) {
            Grid g = grid(l);
            int[] cache = MesaIsland.bayFloor(l);
            assertEquals(3, cache.length, who(l));
            String at = " at " + cache[0] + "," + cache[1] + "," + cache[2] + " on " + who(l);
            m.check(own(l, cache[0], cache[2]), "cache off the island" + at);
            m.check(g.solid(cache[0], cache[1], cache[2]), "no floor under the cache" + at);
            for (int y = cache[1] + 1; y <= l.altitude + MesaIsland.plateau(l) + 4; y++) {
                m.refute(g.solid(cache[0], y, cache[2]), "rock over the cache at " + y + at);
            }
            int climb = cache[1] - l.altitude;
            int plateau = MesaIsland.plateau(l);
            m.check(climb > plateau / 4 && climb < plateau * 3 / 4, "bay floor " + climb + " of " + plateau + at);
        }
        try (InputStream in = MesaIslandTest.class.getResourceAsStream(
                "/data/skylore_islands/loot_table/chests/mesa_cache.json")) {
            assertNotNull(in);
            JsonObject root = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
            assertEquals("minecraft:chest", root.get("type").getAsString());
            int items = 0;
            for (JsonElement pool : root.getAsJsonArray("pools")) {
                for (JsonElement entry : pool.getAsJsonObject().getAsJsonArray("entries")) {
                    JsonObject e = entry.getAsJsonObject();
                    if (e.get("type").getAsString().equals("minecraft:item")) {
                        String name = e.get("name").getAsString();
                        m.check(BuiltInRegistries.ITEM.containsKey(ResourceLocation.parse(name)), name);
                        items++;
                    }
                }
            }
            m.check(items >= 8, "items " + items);
        }
        m.assertNone();
    }

    /**
     * The walls' bands: six or more terracotta colours on each island, and the same block at the same height all round
     * it.
     */
    @Test
    void bandsLevel() {
        for (IslandLayout l : sample()) {
            Map<Integer, BlockState> byY = new HashMap<>();
            Set<Block> seen = new HashSet<>();
            int[] columns = new int[1];
            forBody(l, 2, (x, z) -> {
                MesaIsland.Column col = MesaIsland.wallColumn(l, x, z);
                if (col == null) {
                    return;
                }
                columns[0]++;
                for (int y = col.bottomY(); y <= col.topY(); y++) {
                    BlockState s = col.blockAt(x, y, z);
                    assertTrue(TERRACOTTA.contains(s.getBlock()), s + " on the wall at " + x + "," + y + "," + z);
                    BlockState had = byY.putIfAbsent(y, s);
                    assertTrue(had == null || had == s, "y " + y + " is both " + had + " and " + s + " on " + who(l));
                    seen.add(s.getBlock());
                }
            });
            assertTrue(columns[0] > 200, "wall columns " + columns[0] + " on " + who(l));
            assertTrue(seen.size() >= 6, "colours " + seen + " on " + who(l));
        }
    }

    /** Carvers stay out of the cap ring, and may still cut the island's middle. */
    @Test
    void carversKeepOffTheCap() {
        for (IslandLayout l : sample()) {
            int under = capUnder(l);
            int top = l.altitude + MesaIsland.plateau(l);
            for (Rim r : rims(l)) {
                for (int k = 0; k <= MesaIsland.OVERHANG + 3; k++) {
                    int[] at = r.in(k);
                    if (MesaIsland.inDist(l, at[0], at[1]) >= MesaIsland.OVERHANG + 3) {
                        continue;
                    }
                    for (int y = under + 1; y <= top; y += 2) {
                        assertTrue(IslandWater.shouldSkipCarver(at[0], y, at[1]), "carver in the cap at " + at[0] + ","
                                + y + "," + at[1] + " on " + who(l));
                    }
                }
            }
            long[] c = centre(l);
            if (!nearCanyon(l, (int) c[0], (int) c[1], 4.0)) {
                assertFalse(IslandWater.shouldSkipCarver((int) c[0], top - 20, (int) c[1]), "carver kept off the middle of "
                        + who(l));
            }
        }
    }

    /** No block over Y 304 or the band over the altitude, none under the band's lowest 12. */
    @Test
    void bodyInBand() {
        for (IslandLayout l : sample()) {
            Grid g = grid(l);
            int[] extent = {Integer.MIN_VALUE, Integer.MAX_VALUE};
            int floor = l.altitude - com.skylore.islands.worldgen.IslandLayout.Y_PAD_BELOW;
            forBody(l, 5, (x, z) -> {
                int top = g.surfaceY(x, z);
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

    /** A wall column's blocks depend on the position alone, and nothing inland is a wall column. */
    @Test
    void paintIsPerBlock() {
        for (IslandLayout l : sample().subList(0, 3)) {
            int[] checked = new int[1];
            forBody(l, 3, (x, z) -> {
                MesaIsland.Column col = MesaIsland.wallColumn(l, x, z);
                if (col == null) {
                    return;
                }
                for (int y = col.bottomY(); y <= col.topY(); y += 3) {
                    BlockState first = col.blockAt(x, y, z);
                    MesaIsland.Column other = MesaIsland.wallColumn(l, x + 1, z - 2);
                    if (other != null) {
                        other.blockAt(x + 1, y + 1, z - 2);
                    }
                    assertEquals(first, MesaIsland.wallColumn(l, x, z).blockAt(x, y, z), x + "," + y + "," + z);
                    checked[0]++;
                }
            });
            assertTrue(checked[0] > 500, "checked " + checked[0]);
            forBody(l, 7, (x, z) -> {
                if (MesaIsland.inDist(l, x, z) > 16.0 && !nearCanyon(l, x, z, 6.0)) {
                    assertTrue(MesaIsland.wallColumn(l, x, z) == null, "wall inland at " + x + "," + z);
                }
            });
        }
    }

    /**
     * A land bridge ends on the ledge: on mesas at the low end of a bridge, the bridge's last column before the outline
     * stands within 2 blocks of the ledge's ground beside it. Bridges are rare (a few dozen in the test area, none to a
     * mesa at the usual chance), so here every island the other types leave eligible is a mesa.
     */
    @Test
    void bridgesEndOnTheLedge() {
        Misses m = new Misses();
        SkyloreConfig.setIslandTypeChanceOverride(IslandType.MESA, 1);
        List<String> seen = new ArrayList<>();
        int bridges = 0;
        for (int cx = -HALF; cx < HALF; cx++) {
            for (int cz = -HALF; cz < HALF; cz++) {
                IslandLayout l = TerrainProbe.layoutOfCell(cx, cz);
                if (l == null || l.archetype < 0 || !IslandType.isMesa(l)) {
                    continue;
                }
                for (int ox = -1; ox <= 1; ox++) {
                    for (int oz = -1; oz <= 1; oz++) {
                        IslandLayout b = TerrainProbe.layoutOfCell(cx + ox, cz + oz);
                        if (ox == 0 && oz == 0 || b == null || b.archetype < 0 || b.altitude < l.altitude
                                || !com.skylore.islands.worldgen.IslandLayout.isLandBridge(l, b)) {
                            continue;
                        }
                        List<int[]> ends = bridgeEnds(l, b);
                        if (ends.isEmpty()) {
                            seen.add(who(l) + ": no bridge column at the outline");
                            continue;
                        }
                        int worst = 0;
                        for (int[] end : ends) {
                            int deck = rockUnder(end[0], end[1], capUnder(l) - 1, l.altitude - 30);
                            int ledge = rockUnder(end[2], end[3], capUnder(l) - 1, l.altitude - 30);
                            worst = Math.max(worst, Math.abs(deck - ledge));
                            m.check(Math.abs(deck - ledge) <= 2, "bridge deck " + deck + " at " + end[0] + "," + end[1]
                                    + " against the ledge " + ledge + " at " + end[2] + "," + end[3] + " on " + who(l));
                        }
                        seen.add(who(l) + ": " + ends.size() + " deck columns, worst " + worst + " off the ledge");
                        bridges++;
                    }
                }
            }
        }
        System.out.println("mesa bridges: " + seen);
        m.check(bridges >= 3, "bridged mesas " + bridges);
        m.assertNone();
    }

    /**
     * The rim shell holds no rock and changes nothing that stands on another island's columns, a satellite's, an
     * islet's or a bridge's: within its reach past every mesa's outline, the blocks of every column something else
     * stands on are the same with the shell as without it, but for another mesa's own columns within its own shell's
     * reach of its outline, which that shell shapes. Such columns are rare at the usual chance, so here every island
     * the other types leave eligible is a mesa.
     */
    @Test
    void shellLeavesNeighboursAlone() {
        Misses m = new Misses();
        SkyloreConfig.setIslandTypeChanceOverride(IslandType.MESA, 1);
        // Columns past a mesa's outline, in the shell's reach, that something else stands on, with the mesa.
        List<int[]> columns = new ArrayList<>();
        List<IslandLayout> owners = new ArrayList<>();
        Set<String> places = new HashSet<>();
        for (int cx = -HALF / 2; cx < HALF / 2; cx++) {
            for (int cz = -HALF / 2; cz < HALF / 2; cz++) {
                IslandLayout l = TerrainProbe.layoutOfCell(cx, cz);
                if (l == null || l.archetype < 0 || !IslandType.isMesa(l)) {
                    continue;
                }
                long[] c = centre(l);
                int reach = (int) (l.baseRadius * com.skylore.islands.worldgen.IslandLayout.MAX_SHAPE_SCALE) + 40;
                for (int x = (int) c[0] - reach; x <= c[0] + reach; x += 2) {
                    for (int z = (int) c[1] - reach; z <= c[1] + reach; z += 2) {
                        double in = MesaIsland.inDist(l, x, z);
                        if (in > 0.0 || in <= -SHELL_NEIGHBOURS || normDist(l, x, z) < 1.0) {
                            continue;
                        }
                        IslandLayout at = com.skylore.islands.worldgen.IslandLayout.layoutContaining(x, z);
                        if (at == null) {
                            continue;
                        }
                        // Near another mesa's own outline its own shell shapes the column, and the comparison turns
                        // that off too; deeper in, the column is compared.
                        if (IslandType.of(at) == IslandType.MESA) {
                            double own = MesaIsland.inDist(at, x, z);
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
            MesaIsland.shellsOff = pass == 1;
            // A config change drops the cached columns, so the terrain is worked out again with or without the shell.
            SkyloreConfig.setIslandTypeChanceOverride(IslandType.MESA, 1);
            try {
                for (int i = 0; i < columns.size(); i++) {
                    IslandLayout l = owners.get(i);
                    int lo = l.altitude - 40;
                    int hi = l.altitude + MesaIsland.plateau(l) + 20;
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
                MesaIsland.shellsOff = false;
            }
        }
        System.out.println("mesa shell neighbours: " + columns.size() + " columns, " + places.size() + " places");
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
     * The bridge a-b's last columns before mesa a's outline, along the middle half of its width: each a column off a's
     * body on the bridge with a body column of a beside it, as {x, z, beside x, beside z}.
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
                        || com.skylore.islands.worldgen.IslandLayout.distanceToSegment(wx, wz, a.centerX, a.centerZ, b.centerX,
                        b.centerZ) > com.skylore.islands.worldgen.IslandLayout.LAND_BRIDGE_HALF_WIDTH / 2) {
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

    /** The kept shape stays small: it holds no per-block arrays. */
    @Test
    void shapeStaysSmall() {
        long most = 0;
        long worst = 0;
        long total = 0;
        for (IslandLayout l : mesas()) {
            l.typeShape = null;
        }
        MesaIsland.forgetShapes();
        for (IslandLayout l : mesas()) {
            long start = System.nanoTime();
            long bytes = MesaIsland.retainedBytes(l);
            long took = System.nanoTime() - start;
            worst = Math.max(worst, took);
            total += took;
            most = Math.max(most, bytes);
        }
        System.out.printf("mesa shapes: %d islands, mean build %.2f ms, worst %.2f ms, most kept %d bytes%n",
                mesas().size(), total / 1e6 / mesas().size(), worst / 1e6, most);
        assertTrue(most < 64 * 1024, "kept shape " + most + " bytes");
    }
}
