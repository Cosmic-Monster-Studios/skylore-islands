package com.skylore.islands.worldgen;

import com.skylore.islands.config.SkyloreConfig;
import com.skylore.islands.worldgen.density.CellularIslandDensityFunction.IslandLayout;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class StormcapIslandTest {
    private static final int HALF = 100;
    /** Stormcaps the block-level tests walk, spread over the radius range. */
    private static final int SAMPLE = 10;
    /**
     * And these, whose scorch normDist put furthest off centre: along some heading it reached 0.21 to 0.25 of the way to
     * the edge, or 0.76 to 0.99.
     */
    private static final int[][] UNEVEN = {{-34, -18}, {-45, -68}, {65, 72}, {-81, -23}, {16, 36}};
    /** Headings from the centre the scorch's edge test walks out along. */
    private static final int RAYS = 32;
    /** The summit stands within this many blocks of altitude + peak, and at least HORN_OVER over the plain top. */
    private static final int PEAK_SLACK = 4;
    private static final int HORN_OVER = 25;
    /**
     * Past block share OUTER the top is within OUTER_SLACK of the plain top with plain steps. The density corners at the
     * horn's foot can still lift a column just past it by 3 where the reach is short.
     */
    private static final double OUTER = 0.6;
    private static final int OUTER_SLACK = 3;
    /** The summit under the spire's foot is within FOOT_SLACK of the foot. */
    private static final int FOOT_SLACK = 2;
    /** Trees are allowed again this many blocks past the scorch's edge. */
    private static final int TREES_BACK = 8;
    /** Headings from the centre column the scorch's reach is measured along. */
    private static final int HEADINGS = 16;
    /** The scorch covers this share of the body's columns, and reaches this share of the way to the edge on a heading. */
    private static final int LEAST_SHARE = 15;
    private static final int MOST_SHARE = 45;
    private static final double LEAST_REACH = 0.4;
    private static final double MOST_REACH = 0.7;
    /**
     * The scorch covers block share under SCORCHED_INSIDE and nothing past BARE_OUTSIDE (0.55 moved 0.05 either way). The
     * kept reaches are joined straight between headings, a chord a little inside a bulging outline, so the edge can come
     * in a hair under 0.5 (one column of about 1.2 million at 0.497 on the sample). Where a reach is short the horn's
     * foot stands at least 13.5 blocks out, and the ground it raises is scorched too: a little past 0.6 on such a
     * heading (one column at 0.610).
     */
    private static final double SCORCHED_INSIDE = 0.49;
    private static final double BARE_OUTSIDE = 0.62;
    /** A notch: lines out NOTCH_TURN either side of a column leave the body more than NOTCH_GAP apart. */
    private static final double NOTCH_TURN = Math.toRadians(1.5);
    private static final double NOTCH_GAP = 0.25;
    /** The game world seed of a stormcap seen in game, its peak at SEEN_X, SEEN_Z. */
    private static final long SEEN_SEED = 20261126L;
    private static final int SEEN_X = 2767;
    private static final int SEEN_Z = -5418;
    /** The seen island's scorch after the fix: every heading this share of the way out, north and south these far. */
    private static final double SEEN_LEAST = 0.45;
    private static final double SEEN_MOST = 0.65;
    private static final double SEEN_NORTH = 83.5;
    private static final double SEEN_SOUTH = 37.0;
    private static final double SEEN_SLACK = 3.0;

    private static final Set<Block> SCORCH = Set.of(Blocks.BASALT, Blocks.BLACKSTONE, Blocks.TUFF, Blocks.GRAVEL,
            Blocks.COARSE_DIRT);
    private static final List<Block> COPPER = List.of(Blocks.OXIDIZED_COPPER, Blocks.WEATHERED_COPPER,
            Blocks.EXPOSED_COPPER, Blocks.COPPER_BLOCK);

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

    private static List<IslandLayout> stormcapCache;
    private static List<IslandLayout> sampleCache;
    private static final Map<Long, Grid> GRIDS = new HashMap<>();

    /** Every stormcap in the test area, found once for the class. */
    private static List<IslandLayout> stormcaps() {
        if (stormcapCache != null) {
            return stormcapCache;
        }
        List<IslandLayout> out = new ArrayList<>();
        TerrainProbe.findLayout(l -> {
            if (IslandType.isStormcap(l)) {
                out.add(l);
            }
            return false;
        }, HALF);
        stormcapCache = out;
        return out;
    }

    private static List<IslandLayout> sample() {
        if (sampleCache != null) {
            return sampleCache;
        }
        List<IslandLayout> all = new ArrayList<>(stormcaps());
        assertTrue(all.size() >= SAMPLE, "stormcaps " + all.size());
        all.sort((a, b) -> Integer.compare(a.baseRadius, b.baseRadius));
        List<IslandLayout> out = new ArrayList<>();
        for (int i = 0; i < SAMPLE; i++) {
            out.add(all.get(i * (all.size() - 1) / (SAMPLE - 1)));
        }
        for (int[] cell : UNEVEN) {
            IslandLayout l = TerrainProbe.layoutOfCell(cell[0], cell[1]);
            assertTrue(l != null && IslandType.isStormcap(l), "no stormcap in cell " + cell[0] + "," + cell[1]);
            out.add(l);
        }
        sampleCache = out;
        return out;
    }

    private static String who(IslandLayout l) {
        return "cell " + l.cellX + "," + l.cellZ + " radius " + l.baseRadius + " peak " + StormcapIsland.peak(l);
    }

    private static double normDist(IslandLayout l, int x, int z) {
        double wx = x + com.skylore.islands.worldgen.IslandLayout.warpOffsetX(x, z);
        double wz = z + com.skylore.islands.worldgen.IslandLayout.warpOffsetZ(x, z);
        double dx = wx - l.centerX;
        double dz = wz - l.centerZ;
        return Math.hypot(dx, dz) / Volcano.effectiveRadius(l, Math.atan2(dz, dx));
    }

    /** True on the island's body: inside its outline. */
    private static boolean body(IslandLayout l, int x, int z) {
        return normDist(l, x, z) < 1.0;
    }

    /**
     * The block distance from the centre column along the heading {@code a} to the first column off the body, and the
     * last scorched block distance before it, as {edge, scorch}.
     */
    private static double[] alongHeading(IslandLayout l, double a) {
        long[] c = centre(l);
        double scorch = 0.0;
        for (double t = 0.5; ; t += 0.5) {
            int x = (int) Math.floor(c[0] + 0.5 + Math.cos(a) * t);
            int z = (int) Math.floor(c[1] + 0.5 + Math.sin(a) * t);
            if (!body(l, x, z)) {
                return new double[] {t, scorch};
            }
            if (StormcapIsland.scorchedAt(l, x, z)) {
                scorch = t;
            }
        }
    }

    /**
     * Column (x, z)'s block share, walked out along its own heading: its block distance from the centre column over the
     * block distance to the first column off the body along the same line.
     */
    private static double blockShare(IslandLayout l, int x, int z) {
        long[] c = centre(l);
        double r = Math.hypot(x - c[0], z - c[1]);
        if (r == 0.0) {
            return 0.0;
        }
        return r / alongHeading(l, Math.atan2(z - c[1], x - c[0]))[0];
    }

    /**
     * True when column (x, z) lies by a notch in the outline: the lines out from the centre column NOTCH_TURN either
     * side of the column's leave the body more than NOTCH_GAP apart (as a share of the nearer), so its block share
     * depends on which line it is read along.
     */
    private static boolean byNotch(IslandLayout l, int x, int z) {
        long[] c = centre(l);
        double a = Math.atan2(z - c[1], x - c[0]);
        double lo = Double.POSITIVE_INFINITY;
        double hi = 0.0;
        for (int side = -1; side <= 1; side++) {
            double edge = alongHeading(l, a + side * NOTCH_TURN)[0];
            lo = Math.min(lo, edge);
            hi = Math.max(hi, edge);
        }
        return hi > lo * (1.0 + NOTCH_GAP);
    }

    /** The scorched share of the body's own columns, in percent, every other column. */
    private static int scorchedShare(IslandLayout l) {
        int[] n = new int[2];
        forBody(l, 2, (x, z) -> {
            if (own(l, x, z)) {
                n[1]++;
                n[0] += StormcapIsland.scorchedAt(l, x, z) ? 1 : 0;
            }
        });
        return 100 * n[0] / Math.max(1, n[1]);
    }

    private static long[] centre(IslandLayout l) {
        return com.skylore.islands.worldgen.IslandLayout.unwarp(l.centerX, l.centerZ);
    }

    private static boolean own(IslandLayout l, int x, int z) {
        IslandLayout at = com.skylore.islands.worldgen.IslandLayout.layoutContaining(x, z);
        return at != null && at.cellX == l.cellX && at.cellZ == l.cellZ;
    }

    /** The plain top with plain steps at column (x, z), as a surface y. */
    private static int plainY(IslandLayout l, int x, int z) {
        return l.altitude + (int) Math.floor(SpireIsland.plainTopAt(l, x, z));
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

        /** Highest solid y of the column. */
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
     * The horn stands over the plain top: at the centre column the surface is within PEAK_SLACK of altitude + peak and
     * at least HORN_OVER over the plain top there; the peak is 64 to 86 over the altitude; the lightning rod, the
     * highest block, is under Y 304.
     */
    @Test
    void hornStandsOverThePlainTop() {
        Misses m = new Misses();
        List<Integer> over = new ArrayList<>();
        for (IslandLayout l : sample()) {
            Grid g = grid(l);
            long[] c = centre(l);
            int x = (int) c[0];
            int z = (int) c[1];
            int peak = StormcapIsland.peak(l);
            String at = " on " + who(l);
            m.check(peak >= 64 && peak <= 86, "peak " + peak + at);
            int top = g.surfaceY(x, z);
            m.check(Math.abs(top - (l.altitude + peak)) <= PEAK_SLACK, "centre at " + top + " for "
                    + (l.altitude + peak) + at);
            int rise = top - plainY(l, x, z);
            over.add(rise);
            m.check(rise >= HORN_OVER, "centre " + rise + " over the plain top" + at);
            int[] box = StormcapIsland.spireBox(l);
            m.check(box[4] <= 304, "rod at " + box[4] + at);
            m.check(StormcapIsland.spireBlock(l, x, box[4], z) == Blocks.LIGHTNING_ROD.defaultBlockState(),
                    "no rod on top" + at);
        }
        System.out.println("stormcap centre over the plain top " + summary(over));
        m.assertNone();
    }

    /**
     * Past block share OUTER the island keeps the plain top with plain steps: the surface is within OUTER_SLACK of the
     * surface the same island has with the horn left off, both at block level.
     */
    @Test
    void outerHalfIsPlain() {
        Misses m = new Misses();
        for (IslandLayout l : sample()) {
            Grid g = grid(l);
            Grid plain;
            StormcapIsland.hornsOff = true;
            // A config change drops the cached columns, so the terrain is worked out again without the horn.
            SkyloreConfig.setIslandTypeChanceOverride(IslandType.STORMCAP, null);
            try {
                long[] c = centre(l);
                int reach = (int) (l.baseRadius * com.skylore.islands.worldgen.IslandLayout.MAX_SHAPE_SCALE) + 24;
                plain = new Grid((int) c[0] - reach, (int) c[1] - reach, (int) c[0] + reach, (int) c[1] + reach,
                        l.altitude - 8, l.altitude + com.skylore.islands.worldgen.IslandLayout.Y_PAD_ABOVE);
            } finally {
                StormcapIsland.hornsOff = false;
                SkyloreConfig.setIslandTypeChanceOverride(IslandType.STORMCAP, null);
            }
            int[] seen = new int[1];
            forBody(l, 3, (x, z) -> {
                if (!own(l, x, z) || blockShare(l, x, z) <= OUTER) {
                    return;
                }
                int top = g.rockTop(x, z, plain.topY());
                int want = plain.surfaceY(x, z);
                if (want == Integer.MIN_VALUE || want < l.altitude) {
                    // No ground on the column without the horn either: the rim's last blocks, or a hole.
                    m.check(top == Integer.MIN_VALUE || top < l.altitude, "ground " + top + " over none at " + x + ","
                            + z + " on " + who(l));
                    return;
                }
                seen[0]++;
                m.check(Math.abs(top - want) <= OUTER_SLACK, "top " + top + " for " + want + " at " + x + "," + z
                        + " on " + who(l));
            });
            m.check(seen[0] > 200, "outer columns " + seen[0] + " on " + who(l));
        }
        m.assertNone();
    }

    /** The 5 by 5 columns under the spire's foot are solid at block level within FOOT_SLACK of the foot. */
    @Test
    void summitHoldsTheSpire() {
        Misses m = new Misses();
        for (IslandLayout l : sample()) {
            Grid g = grid(l);
            int[] foot = StormcapIsland.spireFoot(l);
            for (int dx = -2; dx <= 2; dx++) {
                for (int dz = -2; dz <= 2; dz++) {
                    int top = g.surfaceY(foot[0] + dx, foot[2] + dz);
                    m.check(Math.abs(top - foot[1]) <= FOOT_SLACK, "summit " + top + " under the foot " + foot[1]
                            + " at " + (foot[0] + dx) + "," + (foot[2] + dz) + " on " + who(l));
                }
            }
        }
        m.assertNone();
    }

    /**
     * The spire over its box: a tuff brick collar COLLAR tall over the foot (and down into the summit); then 12 to 20
     * rows of unwaxed copper, oxidised, weathered, exposed, plain from the foot up; a lightning rod as the one top block;
     * 40 to 80 copper blocks; the same blocks whichever order the chunks over the box are swept in.
     */
    @Test
    void spireOnTheSummit() {
        Misses m = new Misses();
        List<Integer> counts = new ArrayList<>();
        for (IslandLayout l : sample()) {
            String at = " on " + who(l);
            int[] box = StormcapIsland.spireBox(l);
            int[] foot = StormcapIsland.spireFoot(l);
            Map<Long, BlockState> forward = new HashMap<>();
            for (int x = box[0]; x <= box[3]; x++) {
                for (int z = box[2]; z <= box[5]; z++) {
                    for (int y = box[1]; y <= box[4]; y++) {
                        BlockState b = StormcapIsland.spireBlock(l, x, y, z);
                        if (b != null) {
                            forward.put(net.minecraft.core.BlockPos.asLong(x, y, z), b);
                        }
                    }
                }
            }
            // The same box swept chunk by chunk from the far corner, asking other islands in between.
            Map<Long, BlockState> back = new HashMap<>();
            for (int chx = box[3] >> 4; chx >= box[0] >> 4; chx--) {
                for (int chz = box[5] >> 4; chz >= box[2] >> 4; chz--) {
                    for (IslandLayout o : sample()) {
                        StormcapIsland.spireBlock(o, chx << 4, foot[1], chz << 4);
                    }
                    for (int x = Math.min(box[3], (chx << 4) + 15); x >= Math.max(box[0], chx << 4); x--) {
                        for (int z = Math.min(box[5], (chz << 4) + 15); z >= Math.max(box[2], chz << 4); z--) {
                            for (int y = box[4]; y >= box[1]; y--) {
                                BlockState b = StormcapIsland.spireBlock(l, x, y, z);
                                if (b != null) {
                                    back.put(net.minecraft.core.BlockPos.asLong(x, y, z), b);
                                }
                            }
                        }
                    }
                }
            }
            m.check(forward.equals(back), "spire differs by chunk order" + at);
            for (int y = foot[1] + 1; y <= foot[1] + StormcapIsland.COLLAR; y++) {
                for (int dx = -2; dx <= 2; dx++) {
                    for (int dz = -2; dz <= 2; dz++) {
                        BlockState b = StormcapIsland.spireBlock(l, foot[0] + dx, y, foot[2] + dz);
                        m.check(b != null && b.is(Blocks.TUFF_BRICKS), "collar " + b + " at " + y + at);
                    }
                }
            }
            int copper = 0;
            int rows = 0;
            int lastStage = 0;
            int y = foot[1] + StormcapIsland.COLLAR + 1;
            while (true) {
                BlockState axis = StormcapIsland.spireBlock(l, foot[0], y, foot[2]);
                int stage = axis == null ? -1 : COPPER.indexOf(axis.getBlock());
                if (stage < 0) {
                    break;
                }
                m.check(stage >= lastStage, "copper " + axis + " over a cleaner block at " + y + at);
                lastStage = stage;
                rows++;
                for (int dx = -2; dx <= 2; dx++) {
                    for (int dz = -2; dz <= 2; dz++) {
                        BlockState b = StormcapIsland.spireBlock(l, foot[0] + dx, y, foot[2] + dz);
                        if (b != null) {
                            m.check(COPPER.indexOf(b.getBlock()) == stage, "row of mixed copper at " + y + at);
                            copper++;
                        }
                    }
                }
                y++;
            }
            m.check(lastStage == COPPER.size() - 1, "tip is not plain copper" + at);
            m.check(StormcapIsland.spireBlock(l, foot[0], foot[1] + StormcapIsland.COLLAR + 1, foot[2])
                    .is(Blocks.OXIDIZED_COPPER), "foot is not oxidised" + at);
            m.check(rows >= 12 && rows <= 20, "spire " + rows + " tall" + at);
            m.check(copper >= 40 && copper <= 80, "copper " + copper + at);
            counts.add(copper);
            BlockState rod = StormcapIsland.spireBlock(l, foot[0], y, foot[2]);
            m.check(rod == Blocks.LIGHTNING_ROD.defaultBlockState(), "top block " + rod + at);
            m.check(y == box[4], "rod at " + y + ", the box's top " + box[4] + at);
            int rods = 0;
            for (BlockState b : forward.values()) {
                rods += b.is(Blocks.LIGHTNING_ROD) ? 1 : 0;
            }
            m.check(rods == 1, "rods " + rods + at);
        }
        System.out.println("stormcap copper per spire " + summary(counts));
        m.assertNone();
    }

    /**
     * The scorch's paint: where {@code scorchedAt}, the top layers are basalt, blackstone, tuff, gravel or coarse dirt,
     * gravel only on the top block, and turned to another scorch block where nothing solid is under it; nothing
     * painted off the scorch. The scorch covers block share
     * under SCORCHED_INSIDE and nothing past BARE_OUTSIDE, but by a notch (see {@link #byNotch}), where a column's line
     * out and its neighbours' leave the body far apart.
     */
    @Test
    void scorchPaint() {
        Misses m = new Misses();
        List<Integer> shares = new ArrayList<>();
        long[] skipped = new long[2];
        for (IslandLayout l : sample()) {
            Grid g = grid(l);
            int[] n = new int[3];
            forBody(l, 2, (x, z) -> {
                if (!own(l, x, z)) {
                    return;
                }
                n[1]++;
                double nd = blockShare(l, x, z);
                boolean scorched = StormcapIsland.scorchedAt(l, x, z);
                String at = " at " + x + "," + z + " on " + who(l);
                if (byNotch(l, x, z)) {
                    n[2]++;
                } else if (nd < SCORCHED_INSIDE) {
                    m.check(scorched, "unscorched at block share " + nd + at);
                } else if (nd > BARE_OUTSIDE) {
                    m.refute(scorched, "scorched at block share " + nd + at);
                }
                int top = g.surfaceY(x, z);
                if (!scorched) {
                    for (int d = 0; d < StormcapIsland.HORN_LAYERS; d++) {
                        m.check(StormcapIsland.blockFor(l, x, top - d, z, d) == null, "painted off the scorch" + at);
                    }
                    return;
                }
                n[0]++;
                for (int d = 0; d < StormcapIsland.TOP_LAYERS; d++) {
                    BlockState b = StormcapIsland.blockFor(l, x, top - d, z, d);
                    m.check(b != null && SCORCH.contains(b.getBlock()), "paint " + b + " at depth " + d + at);
                    if (b != null && b.is(Blocks.GRAVEL)) {
                        // Gravel stays only over ground the paint makes solid; over air or fluid it would fall.
                        StormcapIsland.Column c = StormcapIsland.scorchColumn(l, x, z);
                        BlockState held = c.onGround(x, top - d, z, d, true);
                        BlockState loose = c.onGround(x, top - d, z, d, false);
                        m.check(held.is(Blocks.GRAVEL), "gravel dropped over ground: " + held + at);
                        m.check(!loose.is(Blocks.GRAVEL) && SCORCH.contains(loose.getBlock()),
                                "gravel over nothing: " + loose + at);
                    }
                }
            });
            shares.add(100 * n[0] / Math.max(1, n[1]));
            skipped[0] += n[2];
            skipped[1] += n[1];
        }
        System.out.println("stormcap scorched share of the island, percent " + summary(shares) + "; columns by a notch "
                + skipped[0] + " of " + skipped[1]);
        m.assertNone();
    }

    /**
     * Trees are kept off the scorched columns, and allowed again TREES_BACK blocks past the scorch's edge along each
     * heading from the centre.
     */
    @Test
    void noTreesOnTheScorch() {
        Misses m = new Misses();
        for (IslandLayout l : sample()) {
            long[] c = centre(l);
            forBody(l, 4, (x, z) -> {
                if (own(l, x, z) && StormcapIsland.scorchedAt(l, x, z)) {
                    m.check(IslandType.treelessAt(x, z), "tree allowed on the scorch at " + x + "," + z + " on "
                            + who(l));
                }
            });
            int back = 0;
            for (int a = 0; a < RAYS; a++) {
                double ang = a * 2.0 * Math.PI / RAYS;
                double last = -1.0;
                for (double t = 0; t < 3.0 * l.baseRadius; t += 0.5) {
                    int x = (int) Math.floor(c[0] + 0.5 + Math.cos(ang) * t);
                    int z = (int) Math.floor(c[1] + 0.5 + Math.sin(ang) * t);
                    if (StormcapIsland.scorchedAt(l, x, z)) {
                        last = t;
                    }
                }
                double t = last + TREES_BACK;
                int x = (int) Math.floor(c[0] + 0.5 + Math.cos(ang) * t);
                int z = (int) Math.floor(c[1] + 0.5 + Math.sin(ang) * t);
                if (own(l, x, z) && normDist(l, x, z) < 1.0) {
                    back++;
                    m.refute(IslandType.treelessAt(x, z), "tree kept off past the scorch at " + x + "," + z + " on "
                            + who(l));
                }
            }
            m.check(back >= RAYS / 2, "headings past the scorch " + back + " on " + who(l));
        }
        m.assertNone();
    }

    /**
     * 8 to 16 trunks, each on a scorched column of the island at block share 0.3 to 0.55, at least 12 blocks from the
     * spire's axis (on every stormcap in the test area); on the sample, 3 to 7 logs over the ground at block level and
     * standing on solid there, dark oak logs only, with 0 to 2 stubs.
     */
    @Test
    void trunksOnScorchedGround() {
        Misses m = new Misses();
        List<Integer> heights = new ArrayList<>();
        List<Integer> trunks = new ArrayList<>();
        // Where the sites are, on every stormcap in the test area.
        for (IslandLayout l : stormcaps()) {
            int[] sites = StormcapIsland.trunkSites(l);
            int[] foot = StormcapIsland.spireFoot(l);
            int count = sites.length / 3;
            trunks.add(count);
            m.check(count >= 8 && count <= 16, "trunks " + count + " on " + who(l));
            for (int i = 0; i < count; i++) {
                int x = sites[3 * i];
                int z = sites[3 * i + 1];
                String at = " at " + x + "," + z + " on " + who(l);
                double nd = blockShare(l, x, z);
                m.check(own(l, x, z), "trunk off the island" + at);
                m.check(StormcapIsland.scorchedAt(l, x, z), "trunk off the scorch" + at);
                m.check(nd >= 0.3 && nd <= 0.55, "trunk at block share " + nd + at);
                m.check(Math.hypot(x - foot[0], z - foot[2]) >= 12.0, "trunk near the spire" + at);
            }
        }
        // The trunks at block level, on the sample.
        for (IslandLayout l : sample()) {
            Grid g = grid(l);
            int[] sites = StormcapIsland.trunkSites(l);
            int[] boxes = StormcapIsland.trunkBoxes(l);
            for (int i = 0; i < sites.length / 3; i++) {
                int x = sites[3 * i];
                int z = sites[3 * i + 1];
                String at = " at " + x + "," + z + " on " + who(l);
                int low = Integer.MAX_VALUE;
                int high = Integer.MIN_VALUE;
                int stubs = 0;
                for (int bx = boxes[6 * i]; bx <= boxes[6 * i + 3]; bx++) {
                    for (int bz = boxes[6 * i + 2]; bz <= boxes[6 * i + 5]; bz++) {
                        for (int y = boxes[6 * i + 1]; y <= boxes[6 * i + 4]; y++) {
                            BlockState b = StormcapIsland.trunkBlock(l, bx, y, bz);
                            if (b == null) {
                                continue;
                            }
                            m.check(b.is(Blocks.DARK_OAK_LOG), "trunk of " + b + at);
                            if (bx == x && bz == z) {
                                low = Math.min(low, y);
                                high = Math.max(high, y);
                            } else {
                                stubs++;
                            }
                        }
                    }
                }
                m.check(stubs <= 2, "stubs " + stubs + at);
                int ground = g.rockTop(x, z, high);
                // The logs fill the ground they are sunk into; the ground is the terrain's own.
                int surface = g.surfaceY(x, z);
                heights.add(high - surface);
                m.check(high - surface >= 3 && high - surface <= 7, "trunk " + (high - surface) + " over the ground"
                        + at);
                m.check(ground != Integer.MIN_VALUE && g.solid(x, low - 1, z), "trunk foot " + low + " over air" + at);
            }
        }
        System.out.println("stormcap trunks per island " + summary(trunks) + "; logs over the ground " + summary(heights));
        m.assertNone();
    }

    /** The scorch covers LEAST_SHARE to MOST_SHARE percent of the body's columns on every stormcap. */
    @Test
    void scorchCoversAboutAThird() {
        Misses m = new Misses();
        List<Integer> shares = new ArrayList<>();
        for (IslandLayout l : stormcaps()) {
            int share = scorchedShare(l);
            shares.add(share);
            m.check(share >= LEAST_SHARE && share <= MOST_SHARE, "scorched " + share + "% on " + who(l));
        }
        System.out.println("stormcap scorched share, percent, every stormcap " + summary(shares));
        m.assertNone();
    }

    /**
     * Along each of HEADINGS headings from the centre column, the scorch's edge lies LEAST_REACH to MOST_REACH of the way
     * to the body's edge, on every stormcap: the peak stands in the middle of the scorch.
     */
    @Test
    void scorchEvenRoundThePeak() {
        Misses m = new Misses();
        List<Integer> hundredths = new ArrayList<>();
        for (IslandLayout l : stormcaps()) {
            for (int a = 0; a < HEADINGS; a++) {
                double[] e = alongHeading(l, a * 2.0 * Math.PI / HEADINGS);
                double share = e[1] / e[0];
                hundredths.add((int) Math.round(100 * share));
                m.check(share >= LEAST_REACH && share <= MOST_REACH, "scorch reaches " + e[1] + " of " + e[0]
                        + " at heading " + a + " on " + who(l));
            }
        }
        System.out.println("stormcap scorch's reach over the body's, hundredths " + summary(hundredths));
        m.assertNone();
    }

    /**
     * The stormcap seen in game (seed SEEN_SEED, peak at SEEN_X, SEEN_Z) had its scorch reach 105 blocks north of the
     * peak and 31 south, 0.44 to 0.80 of the way to the edge over the headings, normDist putting the peak near one end.
     * Now every heading's reach is SEEN_LEAST to SEEN_MOST of the way out, north and south within SEEN_SLACK blocks of
     * SEEN_NORTH and SEEN_SOUTH, and the scorch covers LEAST_SHARE to MOST_SHARE of the body.
     */
    @Test
    void seenStormcapScorchedEvenly() {
        try {
            TerrainProbe.useSeed(SEEN_SEED);
            IslandLayout l = com.skylore.islands.worldgen.IslandLayout.layoutContaining(SEEN_X, SEEN_Z);
            assertTrue(l != null && IslandType.isStormcap(l), "no stormcap at the seen peak");
            int[] foot = StormcapIsland.spireFoot(l);
            assertEquals(SEEN_X, foot[0]);
            assertEquals(SEEN_Z, foot[2]);
            double[] north = alongHeading(l, -Math.PI / 2.0);
            double[] south = alongHeading(l, Math.PI / 2.0);
            int share = scorchedShare(l);
            double lo = 1.0;
            double hi = 0.0;
            for (int a = 0; a < HEADINGS; a++) {
                double[] e = alongHeading(l, a * 2.0 * Math.PI / HEADINGS);
                lo = Math.min(lo, e[1] / e[0]);
                hi = Math.max(hi, e[1] / e[0]);
            }
            System.out.printf("seen stormcap: scorched %d%%, north %.1f of %.1f, south %.1f of %.1f, headings %.2f to "
                    + "%.2f%n", share, north[1], north[0], south[1], south[0], lo, hi);
            assertTrue(share >= LEAST_SHARE && share <= MOST_SHARE, "scorched " + share + "%");
            assertTrue(lo >= SEEN_LEAST && hi <= SEEN_MOST, "headings " + lo + " to " + hi);
            assertEquals(SEEN_NORTH, north[1], SEEN_SLACK, "north reach");
            assertEquals(SEEN_SOUTH, south[1], SEEN_SLACK, "south reach");
        } finally {
            TerrainProbe.useSeed(TerrainProbe.SEED);
        }
    }

    /**
     * Every body column whose designed top the horn lifts more than a block over the plain top is scorched, kept free
     * of trees and painted the horn's depth, on every stormcap.
     */
    @Test
    void raisedGroundIsScorched() {
        Misses m = new Misses();
        int[] raised = new int[1];
        for (IslandLayout l : stormcaps()) {
            forBody(l, 2, (x, z) -> {
                double n = normDist(l, x, z);
                double plain = SpireIsland.plainTopAt(l, x, z);
                double top = StormcapIsland.top(l, Math.cos(Math.min(1.0, n) * (Math.PI / 2.0)),
                        IslandVolume.surfaceNoise2D(x, z), IslandSurface.topSurfaceNoise(x, z), x, z);
                if (top - plain <= 1.0 || !own(l, x, z)) {
                    return;
                }
                raised[0]++;
                String at = " at " + x + "," + z + " lifted " + Math.round(top - plain) + " on " + who(l);
                m.check(StormcapIsland.scorchedAt(l, x, z), "raised ground unscorched" + at);
                m.check(IslandType.treelessAt(x, z), "trees allowed on raised ground" + at);
                StormcapIsland.Column c = StormcapIsland.scorchColumn(l, x, z);
                m.check(c != null && c.layers() == StormcapIsland.HORN_LAYERS, "raised ground painted "
                        + (c == null ? 0 : c.layers()) + " deep" + at);
            });
        }
        System.out.println("stormcap raised columns " + raised[0]);
        m.assertNone();
    }

    /**
     * The horn skips reading the column's heading past the farthest foot on the island, and comes out the same: its
     * share equals the share read from the heading on every body column of every stormcap.
     */
    @Test
    void hornSameWithoutTheHeadingOutside() {
        long[] n = new long[2];
        for (IslandLayout l : stormcaps()) {
            forBody(l, 1, (x, z) -> {
                double fast = StormcapIsland.hornShare(l, x, z);
                double full = StormcapIsland.hornShareAlong(l, x, z);
                assertEquals(full, fast, 0.0, "horn at " + x + "," + z + " on " + who(l));
                n[0]++;
                n[1] += full > 0.0 ? 1 : 0;
            });
        }
        System.out.println("stormcap horn compared on " + n[0] + " columns, " + n[1] + " raised");
    }

    /** Carvers stay out of the rock under the spire, the 9 by 9 columns from 16 under the foot up, and may cut deeper. */
    @Test
    void carversKeepOffTheSummit() {
        Misses m = new Misses();
        for (IslandLayout l : sample()) {
            int[] foot = StormcapIsland.spireFoot(l);
            for (int dx = -4; dx <= 4; dx++) {
                for (int dz = -4; dz <= 4; dz++) {
                    for (int y = foot[1] - 15; y <= foot[1]; y++) {
                        m.check(IslandWater.shouldSkipCarver(foot[0] + dx, y, foot[2] + dz), "carver under the spire at "
                                + (foot[0] + dx) + "," + y + "," + (foot[2] + dz) + " on " + who(l));
                    }
                }
            }
            m.refute(IslandWater.shouldSkipCarver(foot[0], l.altitude, foot[2]), "carver kept off the body of " + who(l));
        }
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
                int top = g.surfaceY(x, z);
                extent[0] = Math.max(extent[0], top);
                for (int y = Math.max(TerrainProbe.MIN_Y, floor - 4); y < top; y++) {
                    if (g.solid(x, y, z)) {
                        extent[1] = Math.min(extent[1], y);
                        break;
                    }
                }
            });
            int rod = StormcapIsland.spireBox(l)[4];
            assertTrue(Math.max(extent[0], rod) <= 304, "top " + extent[0] + ", rod " + rod + " on " + who(l));
            assertTrue(Math.max(extent[0], rod) <= l.altitude + com.skylore.islands.worldgen.IslandLayout.Y_PAD_ABOVE - 10,
                    "top " + extent[0] + ", rod " + rod + " over the band on " + who(l));
            assertTrue(extent[1] >= Math.max(TerrainProbe.MIN_Y, floor + 12), "bottom " + extent[1] + " on " + who(l));
        }
    }

    /** The scorch's blocks depend on the position alone, whatever order the columns are asked in. */
    @Test
    void paintIsPerBlock() {
        for (IslandLayout l : sample().subList(0, 3)) {
            int[] checked = new int[1];
            forBody(l, 3, (x, z) -> {
                for (int d = 0; d < StormcapIsland.HORN_LAYERS; d++) {
                    int y = l.altitude + 40 - d;
                    BlockState first = StormcapIsland.blockFor(l, x, y, z, d);
                    StormcapIsland.blockFor(l, x + 1, y + 1, z - 2, d);
                    assertEquals(first, StormcapIsland.blockFor(l, x, y, z, d), x + "," + y + "," + z);
                    if (first != null) {
                        checked[0]++;
                    }
                }
            });
            assertTrue(checked[0] > 500, "checked " + checked[0]);
        }
    }

    /** The kept shape stays small: it holds no per-block arrays. */
    @Test
    void shapeStaysSmall() {
        long most = 0;
        long worst = 0;
        long total = 0;
        for (IslandLayout l : stormcaps()) {
            l.typeShape = null;
        }
        StormcapIsland.forgetShapes();
        for (IslandLayout l : stormcaps()) {
            long start = System.nanoTime();
            long bytes = StormcapIsland.retainedBytes(l);
            long took = System.nanoTime() - start;
            worst = Math.max(worst, took);
            total += took;
            most = Math.max(most, bytes);
        }
        System.out.printf("stormcap shapes: %d islands, mean build %.2f ms, worst %.2f ms, most kept %d bytes%n",
                stormcaps().size(), total / 1e6 / stormcaps().size(), worst / 1e6, most);
        assertTrue(most < 64 * 1024, "kept shape " + most + " bytes");
        assertFalse(stormcaps().isEmpty());
    }
}
