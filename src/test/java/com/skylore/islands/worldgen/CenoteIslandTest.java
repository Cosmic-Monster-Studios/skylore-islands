package com.skylore.islands.worldgen;

import com.skylore.islands.config.SkyloreConfig;
import com.skylore.islands.worldgen.density.CellularIslandDensityFunction.IslandLayout;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SmallDripleafBlock;
import net.minecraft.world.level.block.SupportType;
import net.minecraft.world.level.block.VineBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CenoteIslandTest {
    private static final int HALF = 100;
    /** Cenotes the block-level tests walk, spread over the radius range. */
    private static final int SAMPLE = 10;
    /** Headings from the pit's centre the wall tests walk out along. */
    private static final int RAYS = 32;
    /**
     * The ledge is 2 to 3 columns across, counted a block at a time along the line from the pit's centre; where that line
     * crosses the columns slantwise it meets one more or one fewer (on the sample 22 of 578 heights count 4 and 5 count
     * 1, of 2.5 blocks of walk).
     */
    private static final int ACROSS_LEAST = 1;
    private static final int ACROSS_MOST = 4;
    /** Sky light falls a level per block sideways: every floor block is within this many of a column open to the sky. */
    private static final int SKY_REACH = 6;

    private static final Set<Block> FLOOR_SOIL = Set.of(Blocks.MOSS_BLOCK, Blocks.CLAY, Blocks.DIRT, Blocks.GRASS_BLOCK,
            Blocks.ROOTED_DIRT, Blocks.COARSE_DIRT, Blocks.PODZOL, Blocks.MYCELIUM);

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

    private static List<IslandLayout> cenoteCache;
    private static List<IslandLayout> sampleCache;
    private static final Map<Long, Grid> GRIDS = new HashMap<>();
    private static final Map<Long, World> WORLDS = new HashMap<>();

    /** Every cenote in the test area, found once for the class. */
    private static List<IslandLayout> cenotes() {
        if (cenoteCache != null) {
            return cenoteCache;
        }
        List<IslandLayout> out = new ArrayList<>();
        TerrainProbe.findLayout(l -> {
            if (IslandType.isCenote(l)) {
                out.add(l);
            }
            return false;
        }, HALF);
        cenoteCache = out;
        return out;
    }

    /** SAMPLE cenotes with a pit, spread over the radius range, and every pit that moved or got a narrower mouth. */
    private static List<IslandLayout> sample() {
        if (sampleCache != null) {
            return sampleCache;
        }
        List<IslandLayout> all = new ArrayList<>();
        for (IslandLayout l : cenotes()) {
            if (CenoteIsland.shape(l).pit) {
                all.add(l);
            }
        }
        assertTrue(all.size() >= SAMPLE, "cenotes with a pit " + all.size());
        all.sort((a, b) -> Integer.compare(a.baseRadius, b.baseRadius));
        List<IslandLayout> out = new ArrayList<>();
        for (int i = 0; i < SAMPLE; i++) {
            out.add(all.get(i * (all.size() - 1) / (SAMPLE - 1)));
        }
        for (IslandLayout l : all) {
            CenoteIsland.Shape s = CenoteIsland.shape(l);
            if ((s.fit == CenoteIsland.FIT_MOVED || s.mouth < s.wantedMouth) && !out.contains(l)) {
                out.add(l);
            }
        }
        sampleCache = out;
        return out;
    }

    private static String who(IslandLayout l) {
        CenoteIsland.Shape s = CenoteIsland.shape(l);
        return "cell " + l.cellX + "," + l.cellZ + " radius " + l.baseRadius + " mouth " + s.mouth + " depth " + s.depth;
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

    /** The column {@code d} blocks from the pit's centre along heading {@code a}. */
    private static int[] at(CenoteIsland.Shape s, double a, double d) {
        return new int[] {(int) Math.round(s.ox + Math.cos(a) * d), (int) Math.round(s.oz + Math.sin(a) * d)};
    }

    // ---- terrain at block level ----------------------------------------------------------------------------------

    /**
     * The island's terrain at block level, as {@link TerrainProbe#density} reads it, with the density corners over the
     * box worked out once: every corner 4 apart across and 8 up, everything between them trilinear.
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

    /** The whole island's terrain, over its band. */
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

    /** The terrain round the pit only, from under its floor's rock up to {@code top}. */
    private static Grid pitGrid(IslandLayout l, int top) {
        CenoteIsland.Shape s = CenoteIsland.shape(l);
        int far = (int) Math.ceil(CenoteIsland.widest(s) + CenoteIsland.ROCK) + 8;
        return new Grid((int) s.ox - far, (int) s.oz - far, (int) s.ox + far, (int) s.oz + far,
                s.floorY - CenoteIsland.POOL_DEPTH - CenoteIsland.FLOOR_ROCK - 16, top);
    }

    /**
     * The finished world round a cenote as the game lays it: the terrain and the noise fill's floor patch, water and
     * cleared air ({@link RiverTest#fill}), the pit's paint, then the ledge placed into open blocks and the garden placed
     * site by site where each plant's own rule lets it stand, as decoration does.
     */
    private static final class World implements BlockGetter {
        final IslandLayout l;
        final CenoteIsland.Shape s;
        final Grid g;
        final Map<Long, BlockState> placed = new HashMap<>();
        final Map<Long, Integer> fills = new HashMap<>();
        final Set<Long> ledge = new HashSet<>();
        /** Garden sites placed, as offsets into {@link #sites}, and those refused. */
        final List<Integer> grown = new ArrayList<>();
        final List<Integer> refused = new ArrayList<>();
        final int[] sites;

        World(IslandLayout l, Grid g) {
            this.l = l;
            this.g = g;
            s = CenoteIsland.shape(l);
            sites = CenoteIsland.gardenSites(l);
            int[] box = CenoteIsland.decorBox(l);
            for (int x = box[0]; x <= box[3]; x++) {
                for (int z = box[2]; z <= box[5]; z++) {
                    for (int y = box[1]; y <= box[4]; y++) {
                        BlockState b = CenoteIsland.ledgeBlock(l, x, y, z);
                        if (b != null && getBlockState(new BlockPos(x, y, z)).isAir()) {
                            placed.put(BlockPos.asLong(x, y, z), b);
                            ledge.add(BlockPos.asLong(x, y, z));
                        }
                    }
                }
            }
            for (int i = 0; i < sites.length; i += CenoteIsland.SITE_STRIDE) {
                BlockPos pos = new BlockPos(sites[i], sites[i + 1], sites[i + 2]);
                BlockState plant = CenoteIsland.plant(l, sites, i);
                boolean small = sites[i + 3] == CenoteIsland.SMALL_DRIPLEAF;
                if (!getBlockState(pos).isAir() || small && !getBlockState(pos.above()).isAir()
                        || !survives(this, pos, plant)) {
                    refused.add(i);
                    continue;
                }
                placed.put(pos.asLong(), plant);
                if (small) {
                    placed.put(pos.above().asLong(), plant.setValue(SmallDripleafBlock.HALF, DoubleBlockHalf.UPPER));
                }
                grown.add(i);
            }
        }

        int fill(int x, int y, int z) {
            if (IslandWater.waterColumnAt(x, z) == null) {
                return ChunkGenColumnCache.FILL_NONE;
            }
            return fills.computeIfAbsent(BlockPos.asLong(x, y, z), k -> RiverTest.fill(x, y, z));
        }

        /** Rock in the game's terrain: the floor patch, or interpolated rock the noise fill leaves. */
        boolean rock(int x, int y, int z) {
            int f = fill(x, y, z);
            if (f == ChunkGenColumnCache.FILL_FLOOR) {
                return true;
            }
            return f != ChunkGenColumnCache.FILL_FLUID && f != ChunkGenColumnCache.FILL_AIR && g.solid(x, y, z);
        }

        boolean water(int x, int y, int z) {
            return fill(x, y, z) == ChunkGenColumnCache.FILL_FLUID;
        }

        /** Rock, or a block of the ledge. */
        boolean solid(int x, int y, int z) {
            return rock(x, y, z) || ledge.contains(BlockPos.asLong(x, y, z));
        }

        /** Nothing at all: not rock, water, ledge or plant. */
        boolean open(int x, int y, int z) {
            return !rock(x, y, z) && !water(x, y, z) && !placed.containsKey(BlockPos.asLong(x, y, z));
        }

        @Override
        public BlockEntity getBlockEntity(BlockPos pos) {
            return null;
        }

        @Override
        public BlockState getBlockState(BlockPos pos) {
            BlockState b = placed.get(pos.asLong());
            if (b != null) {
                return b;
            }
            int x = pos.getX();
            int y = pos.getY();
            int z = pos.getZ();
            if (water(x, y, z)) {
                return Blocks.WATER.defaultBlockState();
            }
            if (!rock(x, y, z)) {
                return Blocks.AIR.defaultBlockState();
            }
            CenoteIsland.Column col = CenoteIsland.pitColumn(l, x, z);
            if (col != null) {
                int depth = 0;
                while (depth < 4 && rock(x, y + depth + 1, z)) {
                    depth++;
                }
                BlockState paint = col.blockAt(x, y, z, depth);
                if (paint != null) {
                    return paint;
                }
            }
            return Blocks.STONE.defaultBlockState();
        }

        @Override
        public FluidState getFluidState(BlockPos pos) {
            return water(pos.getX(), pos.getY(), pos.getZ()) ? Fluids.WATER.getSource(false)
                    : Fluids.EMPTY.defaultFluidState();
        }

        @Override
        public int getHeight() {
            return TerrainProbe.MAX_Y - TerrainProbe.MIN_Y;
        }

        @Override
        public int getMinBuildHeight() {
            return TerrainProbe.MIN_Y;
        }
    }

    private static World world(IslandLayout l) {
        long key = com.skylore.islands.worldgen.IslandLayout.packedXZ(l.cellX, l.cellZ);
        return WORLDS.computeIfAbsent(key, k -> new World(l, pitGrid(l, l.altitude
                + com.skylore.islands.worldgen.IslandLayout.Y_PAD_ABOVE + 8)));
    }

    /**
     * True when {@code plant} may stand at {@code pos} in {@code w}, by vanilla's rule for it: a spore blossom under a
     * block sturdy at its centre and out of water; glow berries under such a block or under more of their run; a vine
     * with a face on rock or the same face on the vine over it; azaleas, dripleaf and carpet on soil (moss, clay or
     * dirt; anything for carpet).
     */
    private static boolean survives(BlockGetter w, BlockPos pos, BlockState plant) {
        BlockState above = w.getBlockState(pos.above());
        BlockState below = w.getBlockState(pos.below());
        if (plant.is(Blocks.SPORE_BLOSSOM)) {
            return above.isFaceSturdy(w, pos.above(), Direction.DOWN, SupportType.CENTER)
                    && w.getFluidState(pos).isEmpty();
        }
        if (plant.is(Blocks.CAVE_VINES) || plant.is(Blocks.CAVE_VINES_PLANT)) {
            return above.is(Blocks.CAVE_VINES_PLANT) || above.is(Blocks.CAVE_VINES)
                    || above.isFaceSturdy(w, pos.above(), Direction.DOWN);
        }
        if (plant.is(Blocks.VINE)) {
            if (plant.getValue(VineBlock.UP)) {
                return false;
            }
            int faces = 0;
            boolean held = true;
            for (Direction d : Direction.Plane.HORIZONTAL) {
                if (!plant.getValue(VineBlock.getPropertyForFace(d))) {
                    continue;
                }
                faces++;
                held &= VineBlock.isAcceptableNeighbour(w, pos.relative(d), d)
                        || above.is(Blocks.VINE) && above.getValue(VineBlock.getPropertyForFace(d));
            }
            return faces == 1 && held;
        }
        if (plant.is(Blocks.MOSS_CARPET)) {
            return !below.isAir();
        }
        if (plant.is(Blocks.SMALL_DRIPLEAF)) {
            return below.is(Blocks.MOSS_BLOCK) || below.is(Blocks.CLAY);
        }
        return FLOOR_SOIL.contains(below.getBlock());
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

    /** The first rock along heading {@code a} from the pit's centre at height y, as its column's distance; -1 for none. */
    private static double wallAt(World w, double a, int y) {
        for (double d = 0.0; d < 60.0; d += 0.25) {
            int[] c = at(w.s, a, d);
            if (w.rock(c[0], y, c[1])) {
                return w.s.rho(c[0], c[1]);
            }
        }
        return -1.0;
    }

    /** The floor's top block measured on the dry floor: the highest rock under the rim on a column past the rim. */
    private static int floorTop(World w) {
        CenoteIsland.Shape s = w.s;
        int top = Integer.MIN_VALUE;
        for (int i = 0; i < 8; i++) {
            int[] c = at(s, i * Math.PI / 4.0, s.poolR + CenoteIsland.RIM + 1.5);
            top = Math.max(top, w.g.rockTop(c[0], c[1], s.altitude + s.rimDy - 2));
        }
        return top;
    }

    // ---- tests -----------------------------------------------------------------------------------------------------

    /**
     * The pit at block level: the mouth 28 to 40 across in 8 directions just under the lowest rim; the floor 35 to 55
     * under the rim (2 blocks out from the mouth) at every heading; the wall standing out at most 6 past the mouth; at least 18 solid blocks under the
     * pool's bed.
     */
    @Test
    void pitWideAndDeep() {
        Misses m = new Misses();
        List<Integer> across = new ArrayList<>();
        List<Integer> depths = new ArrayList<>();
        List<Integer> overhangs = new ArrayList<>();
        List<Integer> under = new ArrayList<>();
        for (IslandLayout l : sample()) {
            World w = world(l);
            CenoteIsland.Shape s = w.s;
            String on = " on " + who(l);
            // The mouth: the narrowest the pit is across, along each line, over the six blocks under the lowest rim.
            int mouthY = l.altitude + s.rimDy - 1;
            double mouth = Double.MAX_VALUE;
            for (int i = 0; i < 4; i++) {
                double a = i * Math.PI / 4.0;
                double width = Double.MAX_VALUE;
                for (int y = mouthY - 5; y <= mouthY; y++) {
                    width = Math.min(width, wallAt(w, a, y) + wallAt(w, a + Math.PI, y) - 1.0);
                }
                // Whole blocks across: along a diagonal the columns' distances are not whole.
                long blocks = Math.round(width);
                across.add((int) blocks);
                m.check(blocks >= 28 && blocks <= 40, "mouth " + width + " across at heading " + i + on);
                mouth = Math.min(mouth, width / 2.0);
            }
            int floor = floorTop(w);
            m.check(floor == s.floorY, "floor at " + floor + " for " + s.floorY + on);
            for (int i = 0; i < 16; i++) {
                int[] c = at(s, i * Math.PI / 8.0, s.mouth + 2.0);
                int rim = w.g.surfaceY(c[0], c[1]);
                depths.add(rim - floor);
                m.check(rim - floor >= 35 && rim - floor <= 55, "rim " + (rim - floor) + " over the floor at " + c[0]
                        + "," + c[1] + on);
            }
            double widest = 0.0;
            for (int i = 0; i < 16; i++) {
                double a = i * Math.PI / 8.0;
                for (int y = floor + 2; y <= mouthY; y++) {
                    widest = Math.max(widest, wallAt(w, a, y));
                }
            }
            int over = (int) Math.ceil(widest - mouth - 0.5);
            overhangs.add(over);
            m.check(over <= 6, "wall stands " + over + " past the mouth" + on);
            for (int i = 0; i < 5; i++) {
                int[] c = i == 0 ? at(s, 0.0, 0.0) : at(s, i * Math.PI / 2.0, s.poolR - 1.0);
                int bed = s.floorY - CenoteIsland.POOL_DEPTH;
                m.check(w.rock(c[0], bed, c[1]), "no bed under the pool at " + c[0] + "," + c[1] + on);
                int n = 0;
                while (w.rock(c[0], bed - 1 - n, c[1])) {
                    n++;
                }
                under.add(n);
                m.check(n >= 18, n + " solid under the pool's bed at " + c[0] + "," + c[1] + on);
            }
        }
        System.out.println("cenote mouth across " + summary(across) + "; rim over floor " + summary(depths)
                + "; overhang " + summary(overhangs) + "; rock under the bed " + summary(under));
        m.assertNone();
    }

    /** Density this close to zero leaves a block on the edge of solid: rounding can tip it either way. */
    private static final double EDGE = 0.01;

    /**
     * The terrain model the ledge is fitted against agrees with the terrain the density corners give, block for block,
     * round the pit from under its floor to over its lip's headroom, out to where the body's noise starts reaching
     * blocks: the model works the pit's cut and the top's fade out from the shape alone, so a change to the density
     * that it does not follow shows here. The ledge asks it only for the wall and the lip, inside that reach. The two
     * may differ only on a block whose density lies within {@link #EDGE} of zero.
     */
    @Test
    void fittedTerrainMatchesTheCorners() {
        Misses m = new Misses();
        int edges = 0;
        for (IslandLayout l : sample()) {
            CenoteIsland.Shape s = CenoteIsland.shape(l);
            if (!s.pit) {
                continue;
            }
            CenoteIsland.Solid model = CenoteIsland.fittedTerrain(l);
            Grid g = world(l).g;
            // Noise is off within 6 blocks of the widest wall, and a block reads corners up to 3 blocks across from it.
            double calm = CenoteIsland.widest(s) + 3.0;
            int reach = (int) Math.ceil(calm);
            for (int x = (int) s.ox - reach; x <= (int) s.ox + reach; x++) {
                for (int z = (int) s.oz - reach; z <= (int) s.oz + reach; z++) {
                    if (s.rho(x, z) >= calm || !own(l, x, z)) {
                        continue;
                    }
                    for (int y = s.floorY - 2; y <= s.lipY + CenoteIsland.HEADROOM + 1; y++) {
                        boolean agree = model.at(x, y, z) == g.solid(x, y, z);
                        // A block whose density sits within EDGE of zero may come out either way between the two.
                        boolean edge = !agree && Math.abs(TerrainProbe.density(x, y, z)) < EDGE;
                        edges += edge ? 1 : 0;
                        m.check(agree || edge, "model " + model.at(x, y, z) + " at " + x + "," + y + "," + z + " on "
                                + who(l));
                    }
                }
            }
        }
        System.out.println("cenote fitted terrain: blocks apart on the solid edge " + edges);
        m.assertNone();
    }

    /**
     * Every column within the mouth's radius less 3 of the pit's centre is open from over the floor or the pool's water
     * up through the band's top: no rock and no ledge.
     */
    @Test
    void pitOpenToSky() {
        Misses m = new Misses();
        for (IslandLayout l : sample()) {
            World w = world(l);
            CenoteIsland.Shape s = w.s;
            int ceiling = l.altitude + com.skylore.islands.worldgen.IslandLayout.Y_PAD_ABOVE;
            int reach = s.mouth;
            for (int x = (int) s.ox - reach; x <= (int) s.ox + reach; x++) {
                for (int z = (int) s.oz - reach; z <= (int) s.oz + reach; z++) {
                    if (s.rho(x, z) >= s.mouth - 3) {
                        continue;
                    }
                    int y = s.floorY + 1;
                    while (w.water(x, y - 1, z)) {
                        y--;
                    }
                    int shut = Integer.MIN_VALUE;
                    for (; y <= ceiling && shut == Integer.MIN_VALUE; y++) {
                        shut = w.solid(x, y, z) || w.water(x, y, z) ? y : shut;
                    }
                    m.check(shut == Integer.MIN_VALUE, "shut at " + x + "," + shut + "," + z + " on " + who(l));
                }
            }
        }
        m.assertNone();
    }

    /**
     * Every column of the pit's floor (its top block, under open air, within 2 of the floor's) is within SKY_REACH blocks
     * (sideways, a block at a time) of a column open to the sky from the floor up, with the ledge in place.
     */
    @Test
    void floorNeverFarFromSky() {
        Misses m = new Misses();
        List<Integer> farthest = new ArrayList<>();
        for (IslandLayout l : sample()) {
            World w = world(l);
            CenoteIsland.Shape s = w.s;
            int ceiling = l.altitude + com.skylore.islands.worldgen.IslandLayout.Y_PAD_ABOVE;
            int reach = (int) Math.ceil(CenoteIsland.widest(s)) + 2;
            int n = 2 * reach + 1;
            int x0 = (int) Math.floor(s.ox) - reach;
            int z0 = (int) Math.floor(s.oz) - reach;
            boolean[] sky = new boolean[n * n];
            List<int[]> floor = new ArrayList<>();
            for (int i = 0; i < n; i++) {
                for (int k = 0; k < n; k++) {
                    int x = x0 + i;
                    int z = z0 + k;
                    int top = Integer.MIN_VALUE;
                    for (int y = s.floorY + 2; y >= s.floorY - CenoteIsland.POOL_DEPTH; y--) {
                        if (w.solid(x, y, z) || w.water(x, y, z)) {
                            top = y;
                            break;
                        }
                    }
                    if (top == Integer.MIN_VALUE || w.solid(x, top + 1, z)) {
                        continue;
                    }
                    floor.add(new int[] {i, k});
                    boolean open = true;
                    for (int y = top + 1; y <= ceiling && open; y++) {
                        open = !w.solid(x, y, z);
                    }
                    sky[i * n + k] = open;
                }
            }
            int worst = 0;
            for (int[] f : floor) {
                int best = Integer.MAX_VALUE;
                for (int i = 0; i < n; i++) {
                    for (int k = 0; k < n; k++) {
                        if (sky[i * n + k]) {
                            best = Math.min(best, Math.abs(i - f[0]) + Math.abs(k - f[1]));
                        }
                    }
                }
                worst = Math.max(worst, best);
                m.check(best <= SKY_REACH, "floor " + best + " from the sky at " + (x0 + f[0]) + "," + (z0 + f[1]) + " on "
                        + who(l));
            }
            farthest.add(worst);
            m.check(floor.size() > 300, "floor columns " + floor.size() + " on " + who(l));
        }
        System.out.println("cenote floor's farthest from an open column " + summary(farthest));
        m.assertNone();
    }

    /** Every block of the pool's water has water or stone beside it at its level, never air. */
    @Test
    void poolRimAllRound() {
        Misses m = new Misses();
        for (IslandLayout l : sample()) {
            World w = world(l);
            CenoteIsland.Shape s = w.s;
            int reach = (int) Math.ceil(s.poolR) + 4;
            int blocks = 0;
            for (int x = (int) s.ox - reach; x <= (int) s.ox + reach; x++) {
                for (int z = (int) s.oz - reach; z <= (int) s.oz + reach; z++) {
                    for (int y = s.floorY - CenoteIsland.POOL_DEPTH; y <= s.floorY; y++) {
                        if (!w.water(x, y, z)) {
                            continue;
                        }
                        blocks++;
                        for (Direction d : Direction.Plane.HORIZONTAL) {
                            int g = RiverTest.game(x + d.getStepX(), y, z + d.getStepZ());
                            m.check(g == RiverTest.SOURCE || g == RiverTest.STONE, "pool beside "
                                    + g + " at " + x + "," + y + "," + z + " on " + who(l));
                        }
                    }
                }
            }
            double want = Math.PI * s.poolR * s.poolR * 2;
            m.check(blocks > 0.8 * want, "pool " + blocks + " blocks for about " + (int) want + " on " + who(l));
        }
        m.assertNone();
    }

    /** The game's water ticks settle with no block wet that the pool did not start wet. */
    @Test
    void poolContained() {
        Misses m = new Misses();
        for (IslandLayout l : sample()) {
            CenoteIsland.Shape s = CenoteIsland.shape(l);
            FluidSim sim = new FluidSim((x, y, z) -> {
                int g = RiverTest.game(x, y, z);
                return g == RiverTest.STONE ? FluidSim.SOLID : g == RiverTest.SOURCE ? FluidSim.SOURCE : FluidSim.AIR;
            });
            List<int[]> start = new ArrayList<>();
            int reach = (int) Math.ceil(s.poolR) + 3;
            for (int x = (int) s.ox - reach; x <= (int) s.ox + reach; x++) {
                for (int z = (int) s.oz - reach; z <= (int) s.oz + reach; z++) {
                    for (int y = s.floorY - CenoteIsland.POOL_DEPTH; y <= s.floorY + 1; y++) {
                        if (RiverTest.water(RiverTest.game(x, y, z))) {
                            start.add(new int[] {x, y, z});
                        }
                    }
                }
            }
            m.check(!start.isEmpty(), "no water on " + who(l));
            FluidSim.Problem p = sim.run(start, 200_000);
            m.check(p == null, p + " on " + who(l));
        }
        m.assertNone();
    }

    /**
     * Along the ledge's treads: each next to the last (sharing a side) and within a block of its height; each standing on
     * rock or ledge with HEADROOM open blocks over it, and walkable 2 to 3 blocks across; the first within a block of the
     * lip's top, the last within a block of the floor.
     */
    @Test
    void ledgeWalkable() {
        Misses m = new Misses();
        List<Integer> lengths = new ArrayList<>();
        List<Integer> widths = new ArrayList<>();
        List<Integer> low = new ArrayList<>();
        for (IslandLayout l : sample()) {
            World w = world(l);
            CenoteIsland.Shape s = w.s;
            String on = " on " + who(l);
            int[] p = CenoteIsland.ledgePath(l);
            int n = p.length / 3;
            lengths.add(n);
            int near = 0;
            for (int i = 0; i < n; i++) {
                near += p[3 * i + 1] - s.floorY <= 6 ? 1 : 0;
            }
            low.add(near);
            m.check(n > s.depth, "treads " + n + on);
            int[] lip = CenoteIsland.mouthTop(l);
            int lipTop = w.g.surfaceY(lip[0], lip[2]);
            m.check(n > 0 && Math.abs(p[1] - lipTop) <= 1, "first tread " + p[1] + " for the lip " + lipTop + on);
            m.check(n > 0 && Math.abs(p[3 * n - 2] - s.floorY) <= 1, "last tread " + p[3 * n - 2] + " for the floor "
                    + s.floorY + on);
            for (int i = 0; i < n; i++) {
                int x = p[3 * i];
                int y = p[3 * i + 1];
                int z = p[3 * i + 2];
                String at = " at " + x + "," + y + "," + z + on;
                if (i > 0) {
                    int step = Math.abs(x - p[3 * i - 3]) + Math.abs(z - p[3 * i - 1]);
                    m.check(step == 1, "tread " + step + " from the last" + at);
                    m.check(Math.abs(y - p[3 * i - 2]) <= 1, "rise " + (y - p[3 * i - 2]) + at);
                }
                m.check(w.solid(x, y, z), "tread over nothing" + at);
                int[] box = CenoteIsland.decorBox(l);
                boolean onLedge = CenoteIsland.ledgeBlock(l, x, y, z) != null;
                for (int h = 1; h <= CenoteIsland.HEADROOM; h++) {
                    m.check(w.open(x, y + h, z), "no headroom " + h + " over the tread" + at);
                    // Over the ledge decoration clears leaves and plants, inside the box it sweeps; a tread on the
                    // floor's own ground by the ledge's foot is the floor's, which trees may stand on.
                    m.check(!onLedge || CenoteIsland.overWalk(l, x, y + h, z) && y + h <= box[4], "headroom " + h
                            + " not cleared over the tread" + at);
                }
            }
            // Across the ledge at each height between the floor and the rim: along the line from the pit's centre through
            // the middle of that height's treads, a block at a time, the columns standing at that height under HEADROOM
            // open blocks.
            Map<Integer, double[]> mids = new HashMap<>();
            for (int i = 0; i < n; i++) {
                double a = Math.atan2(p[3 * i + 2] - s.oz, p[3 * i] - s.ox);
                double[] v = mids.computeIfAbsent(p[3 * i + 1], q -> new double[2]);
                v[0] += Math.cos(a);
                v[1] += Math.sin(a);
            }
            for (Map.Entry<Integer, double[]> e : mids.entrySet()) {
                int y = e.getKey();
                if (y <= s.floorY + 1 || y >= l.altitude + s.rimDy - 1) {
                    continue;
                }
                double a = Math.atan2(e.getValue()[1], e.getValue()[0]);
                // The unbroken run of walkable columns that holds the ledge (out past the lip the island's own top can
                // lie at the same height).
                Set<Long> across = new HashSet<>();
                Set<Long> run = new HashSet<>();
                boolean ledge = false;
                for (double d = s.mouth - 6.0; d <= CenoteIsland.widest(s) + 4.0; d += 1.0) {
                    int[] c = at(s, a, d);
                    boolean walk = w.solid(c[0], y, c[1]);
                    for (int h = 1; h <= CenoteIsland.HEADROOM && walk; h++) {
                        walk = w.open(c[0], y + h, c[1]);
                    }
                    if (walk) {
                        run.add(BlockPos.asLong(c[0], y, c[1]));
                        ledge |= w.ledge.contains(BlockPos.asLong(c[0], y, c[1]));
                    } else {
                        if (ledge && run.size() > across.size()) {
                            across = new HashSet<>(run);
                        }
                        run.clear();
                        ledge = false;
                    }
                }
                if (ledge && run.size() > across.size()) {
                    across = run;
                }
                widths.add(across.size());
                m.check(across.size() >= ACROSS_LEAST && across.size() <= ACROSS_MOST, "ledge " + across.size()
                        + " across at " + y + on);
            }
        }
        Map<Integer, Integer> hist = new java.util.TreeMap<>();
        for (int v : widths) {
            hist.merge(v, 1, Integer::sum);
        }
        System.out.println("cenote ledge treads " + summary(lengths) + "; across " + summary(widths) + " " + hist
                + "; treads within 6 of the floor " + summary(low));
        m.assertNone();
    }

    /** Every block of the ledge connects through the ledge to the terrain's rock. */
    @Test
    void ledgeAttached() {
        Misses m = new Misses();
        for (IslandLayout l : sample()) {
            World w = world(l);
            Set<Long> held = new HashSet<>();
            ArrayDeque<Long> queue = new ArrayDeque<>();
            for (long p : w.ledge) {
                BlockPos b = BlockPos.of(p);
                for (Direction d : Direction.values()) {
                    BlockPos o = b.relative(d);
                    if (!w.ledge.contains(o.asLong()) && w.rock(o.getX(), o.getY(), o.getZ())) {
                        held.add(p);
                        queue.add(p);
                        break;
                    }
                }
            }
            while (!queue.isEmpty()) {
                BlockPos b = BlockPos.of(queue.poll());
                for (Direction d : Direction.values()) {
                    long o = b.relative(d).asLong();
                    if (w.ledge.contains(o) && held.add(o)) {
                        queue.add(o);
                    }
                }
            }
            m.check(!w.ledge.isEmpty(), "no ledge on " + who(l));
            for (long p : w.ledge) {
                if (!held.contains(p)) {
                    BlockPos b = BlockPos.of(p);
                    m.check(false, "loose ledge at " + b.getX() + "," + b.getY() + "," + b.getZ() + " on " + who(l));
                }
            }
        }
        m.assertNone();
    }

    /**
     * The garden: 4 to 8 spore blossoms, each under a block solid at block level; dripleaf only on rim columns beside the
     * pool; azaleas and carpet on the floor; every site in the pit on the island's own columns; no two sites on one
     * block; and every plant stands by its own rule in the finished world, all of them placed.
     */
    @Test
    void gardenOnTheFloor() {
        Misses m = new Misses();
        Map<Integer, List<Integer>> kinds = new HashMap<>();
        for (IslandLayout l : sample()) {
            World w = world(l);
            CenoteIsland.Shape s = w.s;
            String on = " on " + who(l);
            int[] sites = w.sites;
            int[] count = new int[8];
            Set<Long> blocks = new HashSet<>();
            for (int i = 0; i < sites.length; i += CenoteIsland.SITE_STRIDE) {
                int x = sites[i];
                int y = sites[i + 1];
                int z = sites[i + 2];
                int kind = sites[i + 3];
                count[kind]++;
                String at = " at " + x + "," + y + "," + z + on;
                m.check(blocks.add(BlockPos.asLong(x, y, z)), "two sites on one block" + at);
                m.check(own(l, x, z), "site off the island" + at);
                m.check(s.rho(x, z) < CenoteIsland.widest(s) + 1.0 && y >= s.floorY && y < l.altitude + s.rimDy,
                        "site outside the pit" + at);
                // The pool's water stands a block under the rim's top, beside the block a dripleaf stands on.
                boolean pool = false;
                for (Direction d : Direction.Plane.HORIZONTAL) {
                    pool |= w.water(x + d.getStepX(), y - 2, z + d.getStepZ());
                }
                switch (kind) {
                    case CenoteIsland.SPORE_BLOSSOM -> m.check(w.solid(x, y + 1, z), "spore blossom under nothing" + at);
                    case CenoteIsland.BIG_DRIPLEAF, CenoteIsland.SMALL_DRIPLEAF -> {
                        m.check(pool && w.rock(x, y - 1, z), "dripleaf off the pool's edge" + at);
                        m.refute(w.water(x, y - 1, z), "dripleaf in the water" + at);
                    }
                    case CenoteIsland.AZALEA, CenoteIsland.FLOWERING_AZALEA, CenoteIsland.MOSS_CARPET -> {
                        m.check(w.rock(x, y - 1, z) && y - 1 == s.floorY, "floor plant off the floor" + at);
                        m.refute(w.water(x, y - 1, z), "floor plant in the water" + at);
                    }
                    default -> {
                    }
                }
            }
            for (int i : w.refused) {
                m.check(false, "plant " + sites[i + 3] + " refused at " + sites[i] + "," + sites[i + 1] + ","
                        + sites[i + 2] + on);
            }
            // Everything placed still stands once the whole garden is in.
            for (int i : w.grown) {
                BlockPos pos = new BlockPos(sites[i], sites[i + 1], sites[i + 2]);
                m.check(survives(w, pos, w.getBlockState(pos)), "plant " + sites[i + 3] + " would not last at " + pos + on);
            }
            m.check(count[CenoteIsland.SPORE_BLOSSOM] >= 4 && count[CenoteIsland.SPORE_BLOSSOM] <= 8, "spore blossoms "
                    + count[CenoteIsland.SPORE_BLOSSOM] + on);
            for (int k = 0; k < 8; k++) {
                kinds.computeIfAbsent(k, q -> new ArrayList<>()).add(count[k]);
                if (k != CenoteIsland.AZALEA && k != CenoteIsland.FLOWERING_AZALEA) {
                    m.check(count[k] > 0, "no plant of kind " + k + on);
                }
            }
            m.check(count[CenoteIsland.AZALEA] + count[CenoteIsland.FLOWERING_AZALEA] > 0, "no azalea" + on);
        }
        StringBuilder b = new StringBuilder("cenote garden per island:");
        String[] names = {"azalea", "flowering azalea", "big dripleaf", "small dripleaf", "spore blossom",
            "glow berries", "vine", "moss carpet"};
        for (int k = 0; k < 8; k++) {
            b.append(' ').append(names[k]).append(' ').append(summary(kinds.get(k))).append(';');
        }
        System.out.println(b);
        m.assertNone();
    }

    /**
     * Drops every kept cenote shape (on the test's layouts, the terrain's and the shared builds), warms the other sample
     * islands' column and water caches, then has the game's water cache build {@code l}'s shape again while it fills
     * the chunk over the pit's centre (or, where that cache already held the centre's column, the uncached water it
     * fills from): the context a shape built cold in the game meets.
     */
    private static void rebuildInsideWaterFill(IslandLayout l, int px, int pz) {
        for (IslandLayout o : cenotes()) {
            o.typeShape = null;
        }
        com.skylore.islands.worldgen.IslandLayout.layoutContaining(px, pz).typeShape = null;
        TerrainProbe.layoutOfCell(l.cellX, l.cellZ).typeShape = null;
        CenoteIsland.forgetShapes();
        for (IslandLayout o : sample()) {
            if (o != l) {
                long[] c = centre(o);
                IslandWater.waterColumnAt((int) c[0], (int) c[1]);
                TerrainProbe.corner((int) c[0], o.altitude, (int) c[1]);
            }
        }
        ChunkGenColumnCache.ensureFor(px + 4096, pz);
        ChunkGenColumnCache.ensureFor(px, pz);
        IslandLayout filled = com.skylore.islands.worldgen.IslandLayout.layoutContaining(px, pz);
        if (filled.typeShape == null) {
            // The water cache already held the pit's centre: ask the water the cache fills from, uncached.
            IslandWater.computeWaterColumnUncached(px, pz, SkyloreConfig.cellSize(), SkyloreConfig.minIslandAltitude(),
                    SkyloreConfig.maxIslandAltitude(), SkyloreConfig.minIslandRadius(), SkyloreConfig.maxIslandRadius());
        }
        l.typeShape = null;
    }

    /** The ledge's blocks and the garden's sites, swept chunk by chunk over the box, forwards or backwards. */
    private static Map<String, Object> sweep(IslandLayout l, boolean forwards) {
        int[] box = CenoteIsland.decorBox(l);
        Map<String, Object> out = new HashMap<>();
        int x0 = box[0] >> 4;
        int x1 = box[3] >> 4;
        int z0 = box[2] >> 4;
        int z1 = box[5] >> 4;
        for (int i = 0; i <= x1 - x0; i++) {
            for (int k = 0; k <= z1 - z0; k++) {
                int chx = forwards ? x0 + i : x1 - i;
                int chz = forwards ? z0 + k : z1 - k;
                for (int x = Math.max(box[0], chx << 4); x <= Math.min(box[3], (chx << 4) + 15); x++) {
                    for (int z = Math.max(box[2], chz << 4); z <= Math.min(box[5], (chz << 4) + 15); z++) {
                        for (int y = box[1]; y <= box[4]; y++) {
                            BlockState b = CenoteIsland.ledgeBlock(l, x, y, z);
                            if (b != null) {
                                out.put("ledge " + x + "," + y + "," + z, b);
                            }
                        }
                    }
                }
                int[] g = CenoteIsland.gardenSites(l);
                for (int q = 0; q < g.length; q += CenoteIsland.SITE_STRIDE) {
                    if (g[q] >> 4 == chx && g[q + 2] >> 4 == chz) {
                        out.merge("site " + g[q] + "," + g[q + 1] + "," + g[q + 2], g[q + 3], (a, b) -> -1);
                    }
                }
            }
        }
        return out;
    }

    /**
     * The ledge and the garden come out the same from a shape built in the test and from one built afresh inside the
     * game's water cache filling a chunk over the pit, after other islands' caches were warmed, and swept chunk by chunk
     * the other way round: the same blocks, sites, treads, box and landing.
     */
    @Test
    void gardenSameWhateverChunkOrder() {
        Misses m = new Misses();
        for (IslandLayout l : sample()) {
            String on = " on " + who(l);
            CenoteIsland.Shape s = CenoteIsland.shape(l);
            int px = (int) Math.floor(s.ox);
            int pz = (int) Math.floor(s.oz);
            Map<String, Object> forward = sweep(l, true);
            int[] path = CenoteIsland.ledgePath(l);
            int[] sites = CenoteIsland.gardenSites(l);
            int[] box = CenoteIsland.decorBox(l);
            int[] top = CenoteIsland.mouthTop(l);
            rebuildInsideWaterFill(l, px, pz);
            IslandLayout filled = com.skylore.islands.worldgen.IslandLayout.layoutContaining(px, pz);
            m.check(filled.typeShape instanceof CenoteIsland.Shape, "shape not built by the water" + on);
            m.check(CenoteIsland.shape(l) != s, "shape not built again" + on);
            Map<String, Object> back = sweep(l, false);
            m.check(!forward.isEmpty() && forward.equals(back), "ledge or garden differs" + on);
            m.check(java.util.Arrays.equals(path, CenoteIsland.ledgePath(l)), "treads differ" + on);
            m.check(java.util.Arrays.equals(sites, CenoteIsland.gardenSites(l)), "sites differ" + on);
            m.check(java.util.Arrays.equals(box, CenoteIsland.decorBox(l)), "box differs" + on);
            m.check(java.util.Arrays.equals(top, CenoteIsland.mouthTop(l)), "landing differs" + on);
            int swept = 0;
            for (String k : back.keySet()) {
                swept += k.startsWith("site") ? 1 : 0;
            }
            m.check(swept * CenoteIsland.SITE_STRIDE == sites.length, "sites outside the sweep" + on);
            for (int i = 0; i < path.length; i += 3) {
                m.check(path[i] >= box[0] && path[i] <= box[3] && path[i + 2] >= box[2] && path[i + 2] <= box[5]
                        && path[i + 1] >= box[1] && path[i + 1] <= box[4], "tread outside the box" + on);
            }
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
            assertTrue(extent[0] <= 304, "top " + extent[0] + " on " + who(l));
            assertTrue(extent[0] <= l.altitude + com.skylore.islands.worldgen.IslandLayout.Y_PAD_ABOVE - 10,
                    "top " + extent[0] + " over the band on " + who(l));
            assertTrue(extent[1] >= Math.max(TerrainProbe.MIN_Y, floor + 12), "bottom " + extent[1] + " on " + who(l));
            assertTrue(extent[0] > l.altitude && extent[1] < l.altitude, "no body measured on " + who(l));
        }
    }

    /**
     * The pit's paint depends on the position alone: the same whatever order the columns are asked in, and the same from
     * a shape built afresh, cold, as from the one the test built.
     */
    @Test
    void paintIsPerBlock() {
        for (IslandLayout l : sample().subList(0, 3)) {
            CenoteIsland.Shape s = CenoteIsland.shape(l);
            Map<Long, BlockState> first = new HashMap<>();
            int reach = (int) Math.ceil(CenoteIsland.widest(s)) + 3;
            for (int pass = 0; pass < 2; pass++) {
                int checked = 0;
                for (int x = (int) s.ox - reach; x <= (int) s.ox + reach; x += 2) {
                    for (int z = (int) s.oz - reach; z <= (int) s.oz + reach; z += 2) {
                        CenoteIsland.Column col = CenoteIsland.pitColumn(l, x, z);
                        if (col == null) {
                            continue;
                        }
                        for (int y = col.bottomY(); y <= col.topY(); y += 3) {
                            for (int d = 0; d < 3; d++) {
                                BlockState b = col.blockAt(x, y, z, d);
                                CenoteIsland.Column other = CenoteIsland.pitColumn(l, x + 1, z - 2);
                                if (other != null) {
                                    other.blockAt(x + 1, y + 1, z - 2, d);
                                }
                                assertEquals(b, CenoteIsland.pitColumn(l, x, z).blockAt(x, y, z, d), x + "," + y + "," + z);
                                long key = BlockPos.asLong(x, y, z) * 4 + d;
                                if (pass == 0) {
                                    first.put(key, b);
                                } else {
                                    assertEquals(first.get(key), b, "rebuilt shape paints " + x + "," + y + "," + z);
                                }
                                checked += b != null ? 1 : 0;
                            }
                        }
                    }
                }
                assertTrue(checked > 300, "checked " + checked);
                for (IslandLayout o : cenotes()) {
                    o.typeShape = null;
                }
                CenoteIsland.forgetShapes();
                assertTrue(CenoteIsland.shape(l) != s, "shape not built again");
            }
        }
    }

    /**
     * The pit's belly stays off the outline: on every cenote, along RAYS headings, the last column of the island's own
     * body nearest the pit has the plain belly, as the terrain works it out for an ordinary column there. Prints the
     * nearest such column's distance past the widest wall.
     */
    @Test
    void bellyStaysOffTheOutline() {
        Misses m = new Misses();
        double nearest = Double.MAX_VALUE;
        for (IslandLayout l : cenotes()) {
            CenoteIsland.Shape s = CenoteIsland.shape(l);
            if (!s.pit) {
                continue;
            }
            for (int i = 0; i < RAYS; i++) {
                double a = i * 2.0 * Math.PI / RAYS;
                int[] last = null;
                for (double d = 0.0; d < 120.0; d += 0.5) {
                    int[] c = at(s, a, d);
                    if (!own(l, c[0], c[1]) || normDist(l, c[0], c[1]) >= 1.0) {
                        break;
                    }
                    last = c;
                }
                if (last == null) {
                    continue;
                }
                nearest = Math.min(nearest, s.rho(last[0], last[1]) - CenoteIsland.widest(s));
                IslandVolume.ColumnDensity cd = IslandVolume.columnDensityAt(last[0], last[1], SkyloreConfig.cellSize(),
                        SkyloreConfig.minIslandAltitude(), SkyloreConfig.maxIslandAltitude(),
                        SkyloreConfig.minIslandRadius(), SkyloreConfig.maxIslandRadius());
                IslandVolume.ColumnContrib mine = null;
                for (int k = 0; k < cd.contribCount; k++) {
                    IslandVolume.ColumnContrib c = cd.contribs[k];
                    if (c.onBody && c.altitude == l.altitude && c.archetype == l.archetype) {
                        mine = c;
                    }
                }
                String at = " at " + last[0] + "," + last[1] + " on " + who(l);
                m.check(mine != null, "no body" + at);
                if (mine == null) {
                    continue;
                }
                double plain = IslandVolume.bottomBase(l, mine.smoothHoriz, IslandVolume.surfaceNoise2D(last[0], last[1]));
                if (com.skylore.islands.worldgen.IslandLayout.isLargeLand(l)) {
                    plain += IslandVolume.spireDepth(last[0], last[1], mine.smoothHoriz, plain);
                }
                m.check(Math.abs(mine.bottomBase - plain) < 1e-6, "belly " + mine.bottomBase + " for the plain "
                        + plain + at);
            }
        }
        System.out.printf("cenote outline nearest past the widest wall %.1f%n", nearest);
        m.assertNone();
    }

    /**
     * Trees are kept off the columns under the ledge where its walk stands within 24 over the floor, a column either side
     * of it, and off the walk's columns by its head for its first 6 treads; they may grow on the floor 4 blocks in from
     * the walk and on the plain top 8 blocks out from the mouth.
     */
    @Test
    void noTreesUnderTheLedge() {
        Misses m = new Misses();
        for (IslandLayout l : sample()) {
            CenoteIsland.Shape s = CenoteIsland.shape(l);
            String on = " on " + who(l);
            int[] p = CenoteIsland.ledgePath(l);
            int floorSeen = 0;
            for (int i = 0; i < p.length; i += 3) {
                int x = p[i];
                int y = p[i + 1];
                int z = p[i + 2];
                boolean low = y <= s.floorY + CenoteIsland.TREE_REACH;
                if (!low && i / 3 >= CenoteIsland.TREE_HEAD) {
                    continue;
                }
                String at = " at " + x + "," + z + on;
                m.check(IslandType.treelessAt(x, z), "tree allowed under the walk" + at);
                double a = Math.atan2(z - s.oz, x - s.ox);
                double r = s.rho(x, z);
                if (low && CenoteIsland.ledgeBlock(l, x, y, z) != null) {
                    // The walk is about 2.5 blocks across; its columns either side of the tread's are under it too. (A
                    // tread on the floor's own ground by the ledge's foot is the floor's.)
                    for (double d : new double[] {r - 1.0, r + 1.0}) {
                        int[] c = at(s, a, d);
                        m.check(IslandType.treelessAt(c[0], c[1]), "tree allowed beside the walk at " + c[0] + ","
                                + c[1] + on);
                    }
                    int[] in = at(s, a, r - 1.25 - 4.0);
                    if (s.rho(in[0], in[1]) < s.mouth - 4 && own(l, in[0], in[1])) {
                        floorSeen++;
                        m.refute(IslandType.treelessAt(in[0], in[1]), "tree kept off the floor at " + in[0] + "," + in[1]
                                + on);
                    }
                }
            }
            m.check(floorSeen > 5, "floor columns in from the walk " + floorSeen + on);
            for (int i = 0; i < 32; i++) {
                int[] c = at(s, i * Math.PI / 16.0, s.mouth + 8.0);
                if (own(l, c[0], c[1])) {
                    m.refute(IslandType.treelessAt(c[0], c[1]), "tree kept off the top at " + c[0] + "," + c[1] + on);
                }
            }
        }
        m.assertNone();
    }

    /** The kept shape stays small: it holds no per-block arrays. */
    @Test
    void shapeStaysSmall() {
        long most = 0;
        long worst = 0;
        long total = 0;
        for (IslandLayout l : cenotes()) {
            l.typeShape = null;
        }
        CenoteIsland.forgetShapes();
        for (IslandLayout l : cenotes()) {
            long start = System.nanoTime();
            long bytes = CenoteIsland.retainedBytes(l);
            long took = System.nanoTime() - start;
            worst = Math.max(worst, took);
            total += took;
            most = Math.max(most, bytes);
        }
        System.out.printf("cenote shapes: %d islands, mean build %.2f ms, worst %.2f ms, most kept %d bytes%n",
                cenotes().size(), total / 1e6 / cenotes().size(), worst / 1e6, most);
        assertTrue(most < 64 * 1024, "kept shape " + most + " bytes");
        assertFalse(cenotes().isEmpty());
    }

    /**
     * A cenote's pit is fitted clear of every island whose rock may stand over its columns, those of the eight cells
     * round it and any further one reaching its cell, as the paddy, atoll and chained island take them: the list holds
     * each far island that reaches the cell. Prints how many cenotes have one.
     */
    @Test
    void pitFitTakesFarIslands() {
        int withFar = 0;
        for (IslandLayout l : cenotes()) {
            IslandLayout[] others = OutlineGrid.others(l);
            IslandLayout[] far = com.skylore.islands.worldgen.IslandLayout.farLayoutsForCell(l.cellX, l.cellZ,
                    SkyloreConfig.cellSize(), SkyloreConfig.minIslandAltitude(), SkyloreConfig.maxIslandAltitude(),
                    SkyloreConfig.minIslandRadius(), SkyloreConfig.maxIslandRadius());
            boolean any = false;
            for (IslandLayout f : far) {
                if (f.archetype < 0 || f.cellX == l.cellX && f.cellZ == l.cellZ) {
                    continue;
                }
                any = true;
                assertTrue(java.util.Arrays.asList(others).contains(f), "far island at cell " + f.cellX + "," + f.cellZ
                        + " left out on " + who(l));
            }
            withFar += any ? 1 : 0;
        }
        System.out.println("cenotes with a far island reaching their cell " + withFar + " of " + cenotes().size());
    }

    /**
     * On every cenote in the test area the fitted pit stays inside its island: at the widest wall's height and just over
     * the floor, along RAYS headings, the ROCK blocks out from the wall's face are all rock on the island's own columns.
     * A cenote without a pit keeps the plain top. Prints and pins how the pits were fitted.
     */
    @Test
    void everyPitFitsItsIsland() {
        Misses m = new Misses();
        int[] fits = new int[3];
        int smaller = 0;
        double leastRoom = Double.MAX_VALUE;
        int leastUnder = Integer.MAX_VALUE;
        int spread = 0;
        List<String> movedBy = new ArrayList<>();
        Map<Integer, Integer> mouths = new java.util.TreeMap<>();
        Map<Integer, Integer> depthsSeen = new java.util.TreeMap<>();
        for (IslandLayout l : cenotes()) {
            CenoteIsland.Shape s = CenoteIsland.shape(l);
            fits[s.fit]++;
            String on = " on " + who(l);
            if (!s.pit) {
                assertNull(CenoteIsland.pitColumn(l, s.cx, s.cz), "pit paint without a pit" + on);
                assertNull(CenoteIsland.waterColumn(l, s.cx, s.cz), "pool without a pit" + on);
                assertEquals(0, CenoteIsland.ledgePath(l).length, "ledge without a pit" + on);
                continue;
            }
            m.check(s.moved <= CenoteIsland.MOVE, "moved " + s.moved + on);
            if (s.fit == CenoteIsland.FIT_MOVED) {
                movedBy.add(String.format("%.1f", s.moved));
            }
            smaller += s.mouth < s.wantedMouth ? 1 : 0;
            mouths.merge(s.mouth, 1, Integer::sum);
            depthsSeen.merge(s.depth, 1, Integer::sum);
            m.check(s.mouth >= CenoteIsland.MOUTH_MIN && s.mouth <= CenoteIsland.MOUTH_MAX, "mouth" + on);
            // The reward and the walk's links, from the shape alone, on every pit.
            int[] sites = CenoteIsland.gardenSites(l);
            int spores = 0;
            for (int i = 0; i < sites.length; i += CenoteIsland.SITE_STRIDE) {
                spores += sites[i + 3] == CenoteIsland.SPORE_BLOSSOM ? 1 : 0;
            }
            m.check(spores >= CenoteIsland.SPORE_MIN && spores <= 8, "spore blossoms " + spores + on);
            int[] path = CenoteIsland.ledgePath(l);
            m.check(path.length > 0 && path[path.length - 2] - s.floorY <= 1, "ledge short of the floor" + on);
            for (int i = 3; i < path.length; i += 3) {
                int step = Math.abs(path[i] - path[i - 3]) + Math.abs(path[i + 2] - path[i - 1]);
                m.check(step == 1 && Math.abs(path[i + 1] - path[i - 2]) <= 1, "tread " + step + " across and "
                        + (path[i + 1] - path[i - 2]) + " up from the last at " + path[i] + "," + path[i + 1] + ","
                        + path[i + 2] + on);
            }
            m.check(s.depth >= CenoteIsland.DEPTH_MIN && s.depth <= CenoteIsland.DEPTH_MAX, "depth" + on);
            Grid g = pitGrid(l, Math.max(s.lipY, l.altitude + s.rimHighDy) + 16);
            int widestY = l.altitude + (int) Math.round(s.rimDy - s.depth / 1.8);
            for (int y : new int[] {widestY, s.floorY + 1}) {
                for (int i = 0; i < RAYS; i++) {
                    double a = i * 2.0 * Math.PI / RAYS;
                    double face = -1.0;
                    for (double d = 0.0; d < 40.0; d += 0.5) {
                        int[] c = at(s, a, d);
                        if (g.solid(c[0], y, c[1])) {
                            face = d;
                            break;
                        }
                    }
                    m.check(face >= 0.0, "no wall at " + y + " heading " + i + on);
                    int run = 0;
                    for (double d = face; d < face + 60.0; d += 0.5) {
                        int[] c = at(s, a, d);
                        if (!g.solid(c[0], y, c[1]) || !own(l, c[0], c[1])) {
                            break;
                        }
                        run = (int) Math.floor(d - face) + 1;
                    }
                    leastRoom = Math.min(leastRoom, run);
                    m.check(run >= CenoteIsland.ROCK, run + " rock past the wall at " + y + " heading " + i + on);
                }
            }
            // The floor 35 to 55 under the rim at every heading, at block level.
            int floor = Integer.MIN_VALUE;
            for (int i = 0; i < 8; i++) {
                int[] f = at(s, i * Math.PI / 4.0, s.poolR + CenoteIsland.RIM + 1.5);
                floor = Math.max(floor, g.rockTop(f[0], f[1], l.altitude + s.rimDy - 2));
            }
            int low = Integer.MAX_VALUE;
            int high = Integer.MIN_VALUE;
            for (int i = 0; i < 16; i++) {
                int[] r = at(s, i * Math.PI / 8.0, s.mouth + 2.0);
                int rim = g.surfaceY(r[0], r[1]);
                low = Math.min(low, rim);
                high = Math.max(high, rim);
                m.check(rim - floor >= CenoteIsland.DEPTH_MIN && rim - floor <= CenoteIsland.DEPTH_MAX, "rim "
                        + (rim - floor) + " over the floor at " + r[0] + "," + r[1] + on);
            }
            spread = Math.max(spread, high - low);
            int[] c = at(s, 0.0, 0.0);
            int bed = s.floorY - CenoteIsland.POOL_DEPTH;
            int n = 0;
            while (g.solid(c[0], bed - 1 - n, c[1])) {
                n++;
            }
            leastUnder = Math.min(leastUnder, n);
            m.check(n >= CenoteIsland.FLOOR_ROCK, n + " rock under the pool" + on);
        }
        System.out.printf("cenote fits over %d islands: centre %d, moved %d (by %s), smaller mouth %d, none %d;"
                + " mouths %s; depths %s; least rock past the wall %.0f, under the pool %d; widest rim spread %d%n",
                cenotes().size(), fits[CenoteIsland.FIT_CENTRE], fits[CenoteIsland.FIT_MOVED], movedBy, smaller,
                fits[CenoteIsland.FIT_NONE], mouths, depthsSeen, leastRoom, leastUnder, spread);
        m.assertNone();
        // The fit's choices on this seed, pinned so a change to it cannot quietly move or shrink pits.
        assertEquals(List.of(71, 2, 0), java.util.Arrays.stream(fits).boxed().toList(), "centre, moved, none");
        assertEquals(1, smaller, "mouths smaller than the hash asked");
    }
}
