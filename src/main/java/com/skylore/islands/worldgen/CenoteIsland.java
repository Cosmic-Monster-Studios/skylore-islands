package com.skylore.islands.worldgen;

import com.skylore.islands.worldgen.density.CellularIslandDensityFunction.FastNoise;
import com.skylore.islands.worldgen.density.CellularIslandDensityFunction.IslandLayout;
import com.skylore.islands.worldgen.density.CellularIslandDensityFunction.WaterColumn;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.BigDripleafBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CaveVines;
import net.minecraft.world.level.block.GrowingPlantHeadBlock;
import net.minecraft.world.level.block.SmallDripleafBlock;
import net.minecraft.world.level.block.VineBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Set;
import java.util.SplittableRandom;

/**
 * Cenote islands: one wide pit near the centre, open to the sky, with a pool and a garden at its foot.
 *
 * <p>The pit is round, its mouth {@link #MOUTH_MIN} to {@link #MOUTH_MAX} blocks in radius, its floor 35 to 55 blocks
 * under the mouth's rim. Going down, its wall bellies out from the mouth by up to WIDEN along a sine and comes back to
 * the mouth's radius over the floor (see {@link #wallR}), so the upper wall overhangs by at most WIDEN and the floor lies
 * under open sky. The floor is flat, with a pool in the middle (0.55 of the floor's radius) inside a dry rim; the floor
 * is moss, the pool's bed clay, the wall mossy in patches. A rock ledge 2 to 3 columns wide winds down the wall from the
 * lip to the floor, a block down per 1.5 blocks of arc.
 * Moss carpet and azaleas grow on the floor, dripleaf on the rim at the water's edge, spore blossoms and glow berries
 * hang under the overhang and vines down the wall.
 *
 * <p>The warp stretches warped distances up to about three times in blocks, so the pit is fitted to the island in
 * blocks once ({@link Shape}): its centre and its mouth are chosen so that at least {@link #ROCK} blocks of the island
 * stand between its widest wall and the outline, read from the island's corner columns round its centre; an island with
 * no room for the narrowest mouth keeps the plain shape. The terrain reads the top from {@link #top} (through
 * {@link IslandSurface#baseTop}) and the pit from {@link #shapeColumn}; the game's water from {@link #waterColumn}; the
 * surface paint from {@link #pitColumn}; decoration places {@link #ledgeBlock} over {@link #decorBox} and the plants at
 * {@link #gardenSites}.
 *
 * <p>Everything here is a pure function of the layout and the block position.
 */
public final class CenoteIsland {
    /** The outline comes no nearer the centre than this, in warped blocks, so the pit and its rim fit inside it. */
    public static final double MIN_REACH = 52.0;

    /** The mouth's radius in blocks: as the hash asks, within these, no wider than the island allows. */
    static final int MOUTH_MIN = 14;
    static final int MOUTH_MAX = 20;
    /** The floor stands this far under the mouth's rim, all round. */
    static final int DEPTH_MIN = 35;
    static final int DEPTH_MAX = 55;
    /**
     * The rim's top blocks stand up to this much under the designed top: near the mouth the open pit's density pulls the
     * lip's top down. The floor is kept DEPTH_MIN under the rim as the terrain lays it.
     */
    private static final int LIP_ROUND = 1;
    /** The wall stands out from the mouth by at most this much, at {@code t = 1 / (2 * WIDEN_PHASE)} of the depth. */
    static final double WIDEN = 5.0;
    /**
     * The widening runs over this many half turns of a sine: a whole one brings the wall back to the mouth's radius over
     * the floor, so no floor block lies further under the overhang than the mouth's edge. The ledge's upper treads shade
     * a strip inside the mouth, and sky light carries only a few blocks in from the columns open to the sky.
     */
    private static final double WIDEN_PHASE = 1.0;
    /** The wall stands at the mouth's radius this far under the lowest rim and over the floor: one density cell. */
    private static final int WALL_FROM = 8;
    /** Blocks of the island kept between the widest wall and the outline, all round. */
    static final double ROCK = 14.0;
    /** A pit that does not fit at the centre column may move this far from it. */
    static final double MOVE = 24.0;
    /** The outline is looked for on the corner columns this far round the centre column. */
    private static final int SCAN = 72;
    /**
     * The outline lies somewhere between a corner column on the body and the next one off it: a corner off the body at
     * distance d stands for an edge as near as d less this.
     */
    static final double EDGE_SLACK = 5.0;
    /** Blocks of rock kept under the pool's bed, and a few more for the belly's fade. */
    static final int FLOOR_ROCK = 18;
    private static final int BELLY_SLACK = 4;

    /** The pool's radius, as a share of the floor's; the dry rim round it is RIM wide. */
    static final double POOL_SHARE = 0.55;
    static final int RIM = 2;
    /** The pool's bed is POOL_DEPTH under the floor's top block, its water a block under that block. */
    static final int POOL_DEPTH = 3;
    /** Over the pool the game keeps air up to this far over the floor's top block, so no rounded rock lids it. */
    private static final int POOL_AIR = 3;

    /** The wall's cut is linear over SOFT blocks either side of it, one corner spacing. */
    private static final double SOFT = 4.0;
    /** The floor is a plane this far over its top block. */
    private static final double PLANE = 0.5;
    /** Beside the pit, over its floor, the rock's density is at least this times the wall's side (as a mesa's canyon). */
    private static final double BESIDE = 0.5;
    /** The pit's cut reaches columns within this far past the mouth; noise is off within CALM of the widest wall. */
    private static final double REACH = 10.0;
    private static final double CALM = 6.0;
    /** The top dips DIP_MIN or one more blocks at the mouth, rising back to the plain top DIP_REACH blocks out. */
    private static final int DIP_MIN = 2;
    private static final double DIP_REACH = 6.0;

    /**
     * The ledge's walk is this wide out from the pit's centre, a block down per ARC blocks of arc along its middle: two or
     * three columns across, however its line crosses the columns.
     */
    private static final double WIDTH = 2.5;
    private static final double ARC = 1.5;
    /** The ledge runs this far into the wall from the designed face, so it meets the wall as the terrain draws it. */
    private static final double CARRY = 6.0;
    /** Open blocks kept over every tread. */
    static final int HEADROOM = 3;
    /**
     * Trees are kept off the columns under the walk where its top stands up to this far over the floor (the tallest tree
     * and the headroom over the walk), and off the walk's columns for its first TREE_HEAD levels by the lip.
     */
    static final int TREE_REACH = 24;
    static final int TREE_HEAD = 6;
    /** Trees are kept off this far either side of the walk, a column and a half for the columns' rounding. */
    private static final double TREE_SIDE = 1.5;
    /** The ledge is THICK_MIN thick at its inner edge, a block more per block in, up to THICK_MAX. */
    private static final int THICK_MIN = 2;
    private static final int THICK_MAX = 5;

    /** Garden kinds, as {@link #gardenSites} gives them. */
    public static final int AZALEA = 0;
    public static final int FLOWERING_AZALEA = 1;
    public static final int BIG_DRIPLEAF = 2;
    public static final int SMALL_DRIPLEAF = 3;
    public static final int SPORE_BLOSSOM = 4;
    public static final int GLOW_BERRIES = 5;
    public static final int VINE = 6;
    public static final int MOSS_CARPET = 7;
    /** {@link #gardenSites} packing: x, y, z and kind. */
    public static final int SITE_STRIDE = 4;
    /** SPORE_MIN to SPORE_MIN + SPORE_SPREAD - 1 spore blossoms. */
    static final int SPORE_MIN = 4;
    private static final int SPORE_SPREAD = 5;
    private static final int GARDEN_TRIES = 600;

    /** How the pit was fitted: at the centre column, moved from it, or none fits. */
    static final int FIT_CENTRE = 0;
    static final int FIT_MOVED = 1;
    static final int FIT_NONE = 2;

    /** The overworld's lowest block: the terrain's density corners stand every 8 blocks up from it. */
    private static final int CELL_BOTTOM = -64;
    private static final int CELL_H = 4;
    private static final int CELL_V = 8;

    private static final BlockState MOSS = Blocks.MOSS_BLOCK.defaultBlockState();
    private static final BlockState CLAY = Blocks.CLAY.defaultBlockState();
    private static final BlockState STONE = Blocks.STONE.defaultBlockState();
    private static final BlockState COBBLE = Blocks.COBBLESTONE.defaultBlockState();
    private static final BlockState MOSSY_COBBLE = Blocks.MOSSY_COBBLESTONE.defaultBlockState();

    private CenoteIsland() {
    }

    /** True when the outline stays at least {@link #MIN_REACH} from the centre at every heading. */
    public static boolean fits(IslandLayout l) {
        return IslandType.minReach(l) >= MIN_REACH;
    }

    // ---- shape -----------------------------------------------------------------------------------------------

    /**
     * What the island's pit, pool, ledge and garden depend on, worked out once per island. Never written after. The pit's
     * centre is the corner between four block columns, so a mouth of radius r is 2r blocks across; a block column's
     * distance from it is taken at the column's own coordinates, as the terrain's density is.
     */
    static final class Shape {
        final int altitude;
        /** The block column under the island's centre. */
        final int cx;
        final int cz;
        /** False when no pit fits: the island keeps the plain shape. */
        final boolean pit;
        /** How the pit was fitted (FIT_*), and how far its centre moved from the centre column. */
        final int fit;
        final double moved;
        /** The pit's centre. */
        final double ox;
        final double oz;
        /** The mouth's radius the hash asked for, and the one fitted. */
        final int wantedMouth;
        final int mouth;
        /** The top dips this much at the mouth. */
        final int dip;
        /** The rim's lowest and highest top block over the altitude, the floor's top block over it, and the depth. */
        final int rimDy;
        final int rimHighDy;
        final int floorDy;
        final int floorY;
        final int depth;
        /** The floor's and the pool's radius. */
        final double floorR;
        final double poolR;
        /** The belly reaches at least this far under the altitude on the pit's columns. */
        final double belly;
        /** The ledge: its winding (1 or -1), the heading of its head, its head's top block. */
        final int turn;
        final double head;
        final int lipY;
        /**
         * Per level k of the ledge (top block lipY - k), the angle from the head where it starts (one more entry: where
         * the last ends) and the wall it runs against: the nearest the terrain's wall comes over its headroom.
         */
        final float[] levelFrom;
        final float[] levelWall;
        /** The treads, x, y, z each, from the lip down; the garden's sites, SITE_STRIDE ints each. */
        final int[] path;
        final int[] garden;
        /** What decoration sweeps: min x, y, z, then max x, y, z. */
        final int[] box;
        /** Where the debug command lands: the lip's top block at the ledge's head (the centre's top without a pit). */
        final int[] mouthTop;

        Shape(IslandLayout l) {
            altitude = l.altitude;
            long[] c = com.skylore.islands.worldgen.IslandLayout.unwarp(l.centerX, l.centerZ);
            cx = (int) c[0];
            cz = (int) c[1];
            long k = mix(l.cellHash ^ 0x4F1BBCDCBFA53E0BL);
            wantedMouth = MOUTH_MIN + (int) Math.floorMod(k, (long) (MOUTH_MAX - MOUTH_MIN + 1));
            int wantedDepth = DEPTH_MIN + (int) Math.floorMod(k >>> 8, (long) (DEPTH_MAX - DEPTH_MIN + 1));
            dip = DIP_MIN + (int) ((k >>> 20) & 1);
            turn = ((k >>> 22) & 1) == 0 ? 1 : -1;
            head = ((k >>> 24) & 255) * (Math.PI * 2.0 / 256.0);

            // The edge, from the corner columns round the centre: those off the body or another island's.
            Corners corners = new Corners(l, cx, cz);
            double[] off = corners.offBody();
            double need = MOUTH_MIN + WIDEN + ROCK;
            double atCentre = edgeRoom(off, cx + 0.5, cz + 0.5);
            double bx = cx + 0.5;
            double bz = cz + 0.5;
            double best = atCentre;
            int how = FIT_CENTRE;
            if (atCentre < need) {
                how = FIT_MOVED;
                int reach = (int) MOVE;
                for (int x = cx - reach; x <= cx + reach; x++) {
                    for (int z = cz - reach; z <= cz + reach; z++) {
                        if (Math.hypot(x - cx, z - cz) > MOVE) {
                            continue;
                        }
                        double e = edgeRoom(off, x + 0.5, z + 0.5);
                        if (e > best) {
                            best = e;
                            bx = x + 0.5;
                            bz = z + 0.5;
                        }
                    }
                }
                if (best < need) {
                    how = FIT_NONE;
                }
            }
            fit = how;
            pit = how != FIT_NONE;
            ox = bx;
            oz = bz;
            moved = Math.hypot(bx - (cx + 0.5), bz - (cz + 0.5));
            if (!pit) {
                mouth = 0;
                rimDy = rimHighDy = floorDy = depth = 0;
                floorY = altitude;
                floorR = poolR = belly = 0.0;
                lipY = altitude;
                levelFrom = levelWall = new float[0];
                path = garden = new int[0];
                box = new int[] {cx, altitude, cz, cx - 1, altitude - 1, cz - 1};
                mouthTop = new int[] {cx, altitude + topBlock(corners.ground(this, cx, cz)), cz};
                return;
            }
            mouth = Math.min(wantedMouth, (int) Math.floor(best - WIDEN - ROCK));

            // The rim: the top block two out from the mouth, all round.
            int low = Integer.MAX_VALUE;
            int high = Integer.MIN_VALUE;
            for (int i = 0; i < 64; i++) {
                double a = i * Math.PI * 2.0 / 64;
                int x = (int) Math.round(ox + Math.cos(a) * (mouth + 2));
                int z = (int) Math.round(oz + Math.sin(a) * (mouth + 2));
                int t = topBlock(corners.ground(this, x, z));
                low = Math.min(low, t);
                high = Math.max(high, t);
            }
            rimDy = low;
            rimHighDy = high;
            // The floor: as deep as the hash asks under the lowest rim, kept 35 to 55 under every rim block (the highest
            // rim winning where the rim's spread allows no floor for both), and with the belly under it inside the band.
            int lowest = FLOOR_ROCK + BELLY_SLACK + POOL_DEPTH + (int) IslandVolume.FADE_BLOCKS + 12
                    - com.skylore.islands.worldgen.IslandLayout.Y_PAD_BELOW;
            int floor = Math.min(low - wantedDepth, low - DEPTH_MIN - LIP_ROUND);
            floor = Math.max(floor, high - DEPTH_MAX);
            floorDy = Math.max(floor, lowest);
            floorY = altitude + floorDy;
            depth = rimDy - floorDy;
            floorR = wallR(this, floorDy);
            poolR = POOL_SHARE * floorR;
            belly = POOL_DEPTH + FLOOR_ROCK + BELLY_SLACK - floorDy;

            // The ledge's head at the lip, and its levels down to the floor, each against the wall as the terrain draws it
            // over its headroom.
            Terrain terrain = new Terrain(this, corners);
            int hx = (int) Math.round(ox + Math.cos(head) * (mouth + 1));
            int hz = (int) Math.round(oz + Math.sin(head) * (mouth + 1));
            int top = altitude + topBlock(corners.ground(this, hx, hz)) + 1;
            while (!terrain.solid(hx, top, hz) && top > floorY) {
                top--;
            }
            lipY = top;
            mouthTop = new int[] {hx, lipY, hz};
            int levels = lipY - floorY + 1;
            levelFrom = new float[levels + 1];
            levelWall = new float[levels];
            double a = 0.0;
            for (int i = 0; i < levels; i++) {
                int y = lipY - i;
                double designed = Double.MAX_VALUE;
                for (int j = 1; j <= HEADROOM + 1; j++) {
                    designed = Math.min(designed, wallR(this, y + j - altitude));
                }
                double span = ARC / (designed - WIDTH / 2.0);
                double wall = designed;
                for (int q = 0; q <= 2; q++) {
                    wall = Math.min(wall, terrain.wallAlong(head + turn * (a + span * q / 2.0), y + 1,
                            y + HEADROOM + 1, designed));
                }
                // Never inside the mouth, which the terrain keeps open, but over the floor's edge the wall's foot fills in.
                levelWall[i] = (float) (y > floorY + WALL_FROM ? Math.max(mouth, wall) : wall);
                levelFrom[i] = (float) a;
                a += ARC / (levelWall[i] - WIDTH / 2.0);
            }
            levelFrom[levels] = (float) a;
            path = treads(this, terrain);

            int far = (int) Math.ceil(mouth + WIDEN + CARRY) + 2;
            box = new int[] {(int) Math.floor(ox) - far, floorY - POOL_DEPTH - 2, (int) Math.floor(oz) - far,
                    (int) Math.ceil(ox) + far, Math.max(lipY + HEADROOM, altitude + rimHighDy) + 2,
                    (int) Math.ceil(oz) + far};
            garden = new Garden(l, this, corners, terrain).sites();
        }

        /** About how many bytes the shape holds: its fields and its arrays. */
        long retainedBytes() {
            return 16 + 4L * 15 + 8L * 7 + 16 + 4L * levelFrom.length + 16 + 4L * levelWall.length + 16 + 4L * path.length
                    + 16 + 4L * garden.length + 16 + 4L * box.length + 16 + 4L * mouthTop.length;
        }

        /** Block column (x, z)'s distance from the pit's centre. */
        double rho(double x, double z) {
            return Math.hypot(x - ox, z - oz);
        }
    }

    /**
     * The least distance from (px, pz) to a corner column off the body ({@code off}, x and z pairs), less EDGE_SLACK:
     * about how far the outline is at the least.
     */
    private static double edgeRoom(double[] off, double px, double pz) {
        double least = (double) SCAN * SCAN;
        for (int i = 0; i < off.length; i += 2) {
            double dx = off[i] - px;
            double dz = off[i + 1] - pz;
            least = Math.min(least, dx * dx + dz * dz);
        }
        return Math.sqrt(least) - EDGE_SLACK;
    }

    /** The highest block whose density is positive under a top thickness of {@code top}: the largest y under it. */
    private static int topBlock(double top) {
        return (int) Math.ceil(top) - 1;
    }

    /**
     * The designed wall's distance from the pit's centre at dy over the altitude: the mouth's down to WALL_FROM under
     * the lowest rim and again over the last WALL_FROM above the floor, standing out between as
     * {@code mouth + WIDEN * sin(WIDEN_PHASE * pi * t)}, t the share of that stretch. A density corner a cell away would
     * otherwise pull the rim's blocks, or the floor's edge, out with the widening wall beyond it.
     */
    static double wallR(Shape s, double dy) {
        double t = (s.rimDy - WALL_FROM - dy) / (double) (s.depth - 2 * WALL_FROM);
        if (t <= 0.0) {
            return s.mouth;
        }
        return s.mouth + WIDEN * Math.sin(WIDEN_PHASE * Math.PI * Math.min(1.0, t));
    }

    /** The widest the wall stands from the pit's centre. */
    static double widest(Shape s) {
        return s.mouth + WIDEN;
    }

    /** The top's dip at block column (x, z): the full dip inside the mouth, easing back to none DIP_REACH out. */
    private static double dip(Shape s, double x, double z) {
        double f = 1.0 - (s.rho(x, z) - s.mouth) / DIP_REACH;
        if (f <= 0.0) {
            return 0.0;
        }
        f = Math.min(1.0, f);
        return s.dip * f * f * (3.0 - 2.0 * f);
    }

    /**
     * The island's ground near its centre as the terrain lays it, read while the shape is built and dropped with it: which
     * corner columns are off the body, and the plain top at the corner columns.
     */
    private static final class Corners {
        private final IslandLayout l;
        /**
         * The islands of the cells round this one and any further one that reaches its cell, whose rock may stand over
         * its columns.
         */
        private final IslandLayout[] others;
        private final int x0;
        private final int z0;
        private final int n;
        private final double[] plain;

        Corners(IslandLayout l, int cx, int cz) {
            this.l = l;
            others = OutlineGrid.others(l);
            x0 = Math.floorDiv(cx - SCAN, CELL_H) * CELL_H;
            z0 = Math.floorDiv(cz - SCAN, CELL_H) * CELL_H;
            n = 2 * SCAN / CELL_H + 3;
            plain = new double[n * n];
            java.util.Arrays.fill(plain, Double.NaN);
        }

        /** The corner columns off the body or held by another island, as x and z pairs. */
        double[] offBody() {
            double[] out = new double[64];
            int count = 0;
            for (int i = 0; i < n; i++) {
                for (int k = 0; k < n; k++) {
                    int x = x0 + CELL_H * i;
                    int z = z0 + CELL_H * k;
                    if (own(x, z)) {
                        continue;
                    }
                    if (count + 2 > out.length) {
                        out = java.util.Arrays.copyOf(out, out.length * 2);
                    }
                    out[count++] = x;
                    out[count++] = z;
                }
            }
            return java.util.Arrays.copyOf(out, count);
        }

        /**
         * True on a column of this island's body that no neighbour's body reaches over. Worked out from the outlines
         * alone: the shape may be built while the terrain or its caches are part way through a column, so it asks
         * neither.
         */
        boolean own(int x, int z) {
            if (OutlineGrid.normAt(l, x, z) >= 1.0) {
                return false;
            }
            for (IslandLayout o : others) {
                if (OutlineGrid.normAt(o, x, z) < 1.0) {
                    return false;
                }
            }
            return true;
        }

        /** The plain top at corner column (x, z). */
        double plainAt(int x, int z) {
            int i = (x - x0) / CELL_H;
            int k = (z - z0) / CELL_H;
            if (x < x0 || z < z0 || i >= n || k >= n) {
                return plainTop(l, x, z);
            }
            double v = plain[i * n + k];
            if (Double.isNaN(v)) {
                v = plainTop(l, x, z);
                plain[i * n + k] = v;
            }
            return v;
        }

        /** The designed top at corner column (x, z): the plain top dipped round the mouth. */
        double topAt(Shape s, int x, int z) {
            double t = plainAt(x, z);
            return s.pit ? t - dip(s, x, z) : t;
        }

        /** The top thickness at block column (x, z) as the terrain lays it: the corners' tops, interpolated across. */
        double ground(Shape s, int x, int z) {
            int gx = Math.floorDiv(x, CELL_H) * CELL_H;
            int gz = Math.floorDiv(z, CELL_H) * CELL_H;
            double tx = (x - gx) / (double) CELL_H;
            double tz = (z - gz) / (double) CELL_H;
            double t00 = topAt(s, gx, gz);
            double t01 = topAt(s, gx, gz + CELL_H);
            double near = t00 + tx * (topAt(s, gx + CELL_H, gz) - t00);
            double far = t01 + tx * (topAt(s, gx + CELL_H, gz + CELL_H) - t01);
            return near + tz * (far - near);
        }
    }

    /** The plain top with plain steps at block column (x, z), reading the warp and the noise itself. */
    private static double plainTop(IslandLayout l, int x, int z) {
        double n = OutlineGrid.normAt(l, x, z);
        return SpireIsland.plainTop(l, Math.cos(Math.min(1.0, n) * (Math.PI / 2.0)), IslandVolume.surfaceNoise2D(x, z),
                IslandSurface.topSurfaceNoise(x, z), x, z);
    }

    private static long mix(long h) {
        h *= 0xC2B2AE3D27D4EB4FL;
        h ^= h >>> 33;
        h *= 0xFF51AFD7ED558CCDL;
        return h ^ h >>> 33;
    }

    /** The shapes, shared by every thread. A shape depends on the layout alone, so it is kept across config changes. */
    private static final SharedIslandBuilds<Shape> SHARED = new SharedIslandBuilds<>(Shape::new, false);

    /** The island's shape, worked out once for every thread and kept on the layout. */
    static Shape shape(IslandLayout l) {
        if (l.typeShape instanceof Shape s) {
            return s;
        }
        Shape s = SHARED.get(l);
        l.typeShape = s;
        return s;
    }

    /** Drops the shared shapes, so the next ask works them out again (test hook). */
    static void forgetShapes() {
        SHARED.forget();
    }

    /** About how many bytes the island's kept shape holds. */
    static long retainedBytes(IslandLayout l) {
        return shape(l).retainedBytes();
    }

    // ---- terrain ---------------------------------------------------------------------------------------------

    /**
     * Top thickness of a cenote at block column (x, z): the plain top with plain steps, dipped DIP_MIN or one more
     * blocks at the mouth and easing back to the plain top DIP_REACH blocks out. The pit itself is cut by
     * {@link #shapeColumn}.
     */
    static double top(IslandLayout l, double smoothHoriz, double macroNoise, double topSurfaceNoise, int x, int z) {
        double plain = SpireIsland.plainTop(l, smoothHoriz, macroNoise, topSurfaceNoise, x, z);
        Shape s = shape(l);
        return s.pit ? plain - dip(s, x, z) : plain;
    }

    /**
     * The pit at body column (x, z) of {@code l}: within REACH of the mouth the column carries the {@link Pit} and full
     * density through its middle; within CALM of the widest wall no noise, so the wall and the floor stand on their
     * planes; and under the pit a belly deep enough for FLOOR_ROCK blocks under the pool's bed, whatever the plain belly
     * does there, giving way to the island's own between the widest wall and ROCK past it, so it never reaches the
     * outline (the fit keeps the outline at least ROCK out) as a sheer curtain.
     */
    static void shapeColumn(IslandVolume.ColumnContrib c, IslandLayout l, int x, int z) {
        Shape s = shape(l);
        if (!s.pit) {
            return;
        }
        double rho = s.rho(x, z);
        if (rho >= widest(s) + ROCK) {
            return;
        }
        double share = Math.min(1.0, (widest(s) + ROCK - rho) / ROCK);
        c.bottomBase = Math.max(c.bottomBase, s.belly * share);
        c.deepRamp = 1.0;
        if (rho < widest(s) + CALM) {
            c.setNoiseScale(0.0);
            c.maxBottom = c.bottomBase;
        } else {
            c.maxBottom = Math.max(c.maxBottom, c.bottomBase + IslandVolume.DETAIL_NOISE * c.smoothHoriz);
        }
        if (rho < s.mouth + REACH) {
            c.chamber = new Pit(s, rho);
        }
    }

    /**
     * The pit's density at a column {@code rho} from its centre, at dy over the altitude: its floor's height times its
     * wall's side, as a mesa's canyon, so the floor and the wall each stand on their plane at block level and the corner
     * between them nearly so. The wall's side is linear over SOFT blocks either side of the designed wall at that height.
     */
    static double pitDensity(Shape s, double rho, double dy) {
        double side = Math.max(-1.0, Math.min(1.0, (rho - wallR(s, dy)) / SOFT));
        double fade = IslandVolume.FADE_BLOCKS;
        double into = Math.min(dy - (s.floorDy + PLANE), fade) / fade;
        if (into > 0.0 && side > 0.0) {
            return Math.max(into, BESIDE) * side;
        }
        return into > 0.0 || side < 0.0 ? into * side : -into * side;
    }

    /**
     * One column of the pit: open from the floor up inside the wall, through the top and anything over it (an islet or
     * a satellite over the mouth is cut too). Under the floor's corner reach the plain body takes over.
     */
    static final class Pit extends GeodeIsland.Chamber {
        private final Shape s;
        private final double rho;

        Pit(Shape s, double rho) {
            this.s = s;
            this.rho = rho;
            carveHoriz = Double.POSITIVE_INFINITY;
            crackHoriz = Double.POSITIVE_INFINITY;
            crackFloorDy = Double.NEGATIVE_INFINITY;
            reachTopDy = Double.POSITIVE_INFINITY;
            reachBottomDy = s.floorDy + PLANE - IslandVolume.FADE_BLOCKS;
        }

        @Override
        public double carveAt(double dy) {
            return pitDensity(s, rho, dy);
        }

        @Override
        public double cut(double body, double dy) {
            return Math.min(body, pitDensity(s, rho, dy));
        }
    }

    // ---- water -----------------------------------------------------------------------------------------------

    /**
     * The water column at block column (x, z) of {@code l}, or null: the pool (its bed POOL_DEPTH under the floor's top
     * block, its water a block under that block, air kept over it) and the dry rim RIM wide round it, whose seabed is the
     * floor's top block, so noise fill lays stone up to it beside the water.
     */
    public static WaterColumn waterColumn(IslandLayout l, int x, int z) {
        Shape s = shape(l);
        if (!s.pit) {
            return null;
        }
        double rho = s.rho(x, z);
        if (rho >= s.poolR + RIM) {
            return null;
        }
        int bed = s.floorY - POOL_DEPTH;
        if (rho < s.poolR) {
            return new WaterColumn(bed, s.floorY - 1, false, bed - WaterColumn.FLOOR_PATCH_DEPTH, WaterColumn.NO_SPILL,
                    s.floorY + POOL_AIR);
        }
        return new WaterColumn(s.floorY, s.floorY - 1, false, bed - WaterColumn.FLOOR_PATCH_DEPTH, WaterColumn.NO_SPILL,
                WaterColumn.NO_SPILL);
    }

    /** True on the pool's columns. */
    static boolean inPool(Shape s, int x, int z) {
        return s.pit && s.rho(x, z) < s.poolR;
    }

    /** True on the dry rim's columns. */
    static boolean onRim(Shape s, int x, int z) {
        double rho = s.rho(x, z);
        return s.pit && rho >= s.poolR && rho < s.poolR + RIM;
    }

    // ---- paint -----------------------------------------------------------------------------------------------

    /** One column of the pit: the floor's moss, the pool's clay bed, the wall's moss in patches. */
    public static final class Column {
        private final Shape s;
        private final double rho;

        private Column(Shape s, double rho) {
            this.s = s;
            this.rho = rho;
        }

        /** The highest y the paint may change in the column. */
        public int topY() {
            return s.altitude + s.rimHighDy + 1;
        }

        /** The lowest y the paint may change in the column: the pool's bed, and the block under it. */
        public int bottomY() {
            return s.floorY - POOL_DEPTH - 1;
        }

        /**
         * The block at height y, {@code depth} blocks under the top block of its run of ground (0 for a block with air or
         * water over it): clay for the pool's bed and the block under it; moss for the floor's top two blocks, on the rim
         * too; moss in patches on the wall's face. Null to leave the block.
         */
        public BlockState blockAt(int x, int y, int z, int depth) {
            if (rho < s.poolR) {
                return y >= s.floorY - POOL_DEPTH - 1 && y <= s.floorY - POOL_DEPTH ? CLAY : null;
            }
            if (y <= s.floorY + 3 && y >= s.floorY - 2 && depth >= 0 && depth < 2 && rho < s.floorR + 1.0) {
                return MOSS;
            }
            if (y <= s.floorY) {
                return null;
            }
            double face = rho - wallR(s, y - s.altitude);
            if (face < -2.0 || face > 2.0) {
                return null;
            }
            return FastNoise.noise3D(x * 0.13, y * 0.13, z * 0.13, 1709) > 0.2 ? MOSS : null;
        }
    }

    /** The pit's column (x, z) of {@code l}, or null: a column of the pit, its wall or the rock just behind it. */
    public static Column pitColumn(IslandLayout l, int x, int z) {
        Shape s = shape(l);
        if (!s.pit) {
            return null;
        }
        double rho = s.rho(x, z);
        return rho < widest(s) + 2.0 ? new Column(s, rho) : null;
    }

    // ---- the ledge -------------------------------------------------------------------------------------------

    /** What decoration sweeps for the ledge and the garden: min x, y, z, then max x, y, z, every block included. */
    public static int[] decorBox(IslandLayout l) {
        return shape(l).box.clone();
    }

    /** The heading from the ledge's head to block column (x, z), in the ledge's winding, from 0 to 2 pi. */
    private static double along(Shape s, double x, double z) {
        double a = s.turn * (Math.atan2(z - s.oz, x - s.ox) - s.head);
        a %= Math.PI * 2.0;
        return a < 0.0 ? a + Math.PI * 2.0 : a;
    }

    /** The ledge's level whose stretch holds angle {@code a} from its head, or -1. */
    private static int levelAt(Shape s, double a) {
        float[] from = s.levelFrom;
        if (from.length == 0 || a < from[0] || a >= from[from.length - 1]) {
            return -1;
        }
        int lo = 0;
        int hi = from.length - 2;
        while (lo < hi) {
            int mid = (lo + hi + 1) >>> 1;
            if (from[mid] <= a) {
                lo = mid;
            } else {
                hi = mid - 1;
            }
        }
        return lo;
    }

    /**
     * The ledge's inner edge at level {@code k}: its width in from the wall it runs against, but never further in than
     * its width in from the mouth, which stays open to the sky; over the floor's edge, where the wall's foot fills in,
     * at least a block short of the wall.
     */
    private static double inner(Shape s, int k) {
        return Math.min(s.levelWall[k] - 1.0, Math.max(s.mouth - WIDTH, s.levelWall[k] - WIDTH));
    }

    /** How far into the wall level {@code k} of the ledge runs. */
    private static double outer(Shape s, int k) {
        int y = s.lipY - k;
        return Math.max(wallR(s, y - s.altitude), s.levelWall[k]) + CARRY;
    }

    /**
     * The ledge's levels over block column (x, z), as their top blocks: the column's own angle along the ledge and, where
     * the ledge winds past a whole turn, that angle a turn on; with {@code walk}, only where the column is short of the
     * wall, with open blocks over it. Integer.MIN_VALUE for none.
     */
    private static int[] treadTops(Shape s, int x, int z, boolean walk) {
        double a = along(s, x, z);
        double rho = s.rho(x, z);
        int[] out = {Integer.MIN_VALUE, Integer.MIN_VALUE};
        for (int w = 0; w < 2; w++) {
            int k = levelAt(s, a + w * Math.PI * 2.0);
            if (k >= 0 && rho >= inner(s, k) && rho < (walk ? s.levelWall[k] : outer(s, k))) {
                out[w] = s.lipY - k;
            }
        }
        return out;
    }

    /**
     * The ledge's block at (x, y, z), or null: on a level's stretch, from its inner edge into the wall, from its top block
     * down THICK_MIN blocks at the inner edge and a block more per block in; mossy cobblestone in patches on the top,
     * stone and cobblestone under it.
     */
    public static BlockState ledgeBlock(IslandLayout l, int x, int y, int z) {
        LedgeColumn c = ledgeColumn(l, x, z);
        return c == null ? null : c.blockAt(y);
    }

    /**
     * The top block of the ledge's level that holds block (x, y, z), or Integer.MIN_VALUE where the ledge is not. Asked
     * per block while the shape is built, so it works the levels out itself rather than through a {@link LedgeColumn}.
     */
    private static int ledgeTop(Shape s, int x, int y, int z) {
        if (!s.pit || x < s.box[0] || x > s.box[3] || z < s.box[2] || z > s.box[5]) {
            return Integer.MIN_VALUE;
        }
        double a = along(s, x, z);
        double rho = s.rho(x, z);
        for (int w = 0; w < 2; w++) {
            int k = levelHolding(s, a, rho, w);
            if (k < 0) {
                continue;
            }
            int topY = levelTopY(s, k, rho);
            if (y <= topY && y > topY - levelThick(s, k, rho)) {
                return topY;
            }
        }
        return Integer.MIN_VALUE;
    }

    /** The level whose stretch holds a column at heading {@code a} and {@code rho} on turn {@code w}, or -1. */
    private static int levelHolding(Shape s, double a, double rho, int w) {
        int k = levelAt(s, a + w * Math.PI * 2.0);
        return k >= 0 && rho >= inner(s, k) && rho < outer(s, k) ? k : -1;
    }

    /**
     * Level k's top block at {@code rho}: past the walk the ledge runs on into the wall a block lower, so it never widens
     * the walk where the wall stands back.
     */
    private static int levelTopY(Shape s, int k, double rho) {
        return s.lipY - k - (rho >= s.levelWall[k] ? 1 : 0);
    }

    /** Level k's thickness at {@code rho}: THICK_MIN at its inner edge and a block more per block in. */
    private static int levelThick(Shape s, int k, double rho) {
        return Math.min(THICK_MAX, THICK_MIN + (int) (rho - inner(s, k)));
    }

    /**
     * True for the HEADROOM blocks over the ledge's walk at (x, y, z): decoration clears leaves and plants from them, so
     * a tree that grew there before the ledge was laid leaves the walk open.
     */
    public static boolean overWalk(IslandLayout l, int x, int y, int z) {
        LedgeColumn c = ledgeColumn(l, x, z);
        return c != null && c.overWalk(y);
    }

    /**
     * The ledge at block column (x, z) of {@code l}, worked out once for every block of the column, or null off the
     * ledge's box: see {@link #ledgeBlock} and {@link #overWalk}, which ask it for one block.
     */
    public static LedgeColumn ledgeColumn(IslandLayout l, int x, int z) {
        return ledgeColumn(shape(l), l.cellHash, x, z);
    }

    private static LedgeColumn ledgeColumn(Shape s, long hash, int x, int z) {
        if (!s.pit || x < s.box[0] || x > s.box[3] || z < s.box[2] || z > s.box[5]) {
            return null;
        }
        double a = along(s, x, z);
        double rho = s.rho(x, z);
        int[] tops = {Integer.MIN_VALUE, Integer.MIN_VALUE};
        int[] thick = new int[2];
        for (int w = 0; w < 2; w++) {
            int k = levelHolding(s, a, rho, w);
            if (k >= 0) {
                tops[w] = levelTopY(s, k, rho);
                thick[w] = levelThick(s, k, rho);
            }
        }
        return new LedgeColumn(hash, x, z, tops, thick, treadTops(s, x, z, true));
    }

    /** The ledge's levels on one column, from {@link #ledgeColumn}: never written after. */
    public static final class LedgeColumn {
        private final long hash;
        private final int x;
        private final int z;
        /** Each of the ledge's two turns' level top block over the column, or Integer.MIN_VALUE, and its thickness. */
        private final int[] tops;
        private final int[] thick;
        /** The walk's tread tops over the column, as {@link #treadTops} gives them. */
        private final int[] treads;

        private LedgeColumn(long hash, int x, int z, int[] tops, int[] thick, int[] treads) {
            this.hash = hash;
            this.x = x;
            this.z = z;
            this.tops = tops;
            this.thick = thick;
            this.treads = treads;
        }

        /** The top block of the level holding height y, or Integer.MIN_VALUE where the ledge is not. */
        int topAt(int y) {
            for (int w = 0; w < 2; w++) {
                if (tops[w] != Integer.MIN_VALUE && y <= tops[w] && y > tops[w] - thick[w]) {
                    return tops[w];
                }
            }
            return Integer.MIN_VALUE;
        }

        /** {@link #ledgeBlock} at height y of the column. */
        public BlockState blockAt(int y) {
            int topY = topAt(y);
            if (topY == Integer.MIN_VALUE) {
                return null;
            }
            long roll = Math.floorMod(WallOres.hash(hash ^ 0x2545F4914F6CDD1DL, x, y, z), 100L);
            if (y == topY) {
                return roll < 45 ? MOSSY_COBBLE : STONE;
            }
            return roll < 35 ? COBBLE : STONE;
        }

        /** {@link #overWalk} at height y of the column. */
        public boolean overWalk(int y) {
            for (int top : treads) {
                if (top != Integer.MIN_VALUE && y > top && y <= top + HEADROOM) {
                    return true;
                }
            }
            return false;
        }
    }

    /**
     * True on a column trees are kept off: under the ledge's walk and a column either side of it, where the walk's top
     * stands within TREE_REACH over the floor, and the walk's columns by its head for its first TREE_HEAD levels. A tree grows
     * before the ledge is laid and a trunk there would stand in the walk, which keeps logs. Reads the kept shape only.
     */
    public static boolean underLedge(IslandLayout l, int x, int z) {
        Shape s = shape(l);
        if (!s.pit || x < s.box[0] || x > s.box[3] || z < s.box[2] || z > s.box[5]) {
            return false;
        }
        double a = along(s, x, z);
        double rho = s.rho(x, z);
        int last = s.levelWall.length - 1;
        double end = s.levelFrom[last + 1];
        for (int w = 0; w < 2; w++) {
            double at = a + w * Math.PI * 2.0;
            int k = levelAt(s, at);
            if (k < 0 && at >= end && at < end + ARC / (s.levelWall[last] - WIDTH)) {
                // Just past the foot, a column on: the ledge's last level.
                k = last;
            }
            if (k < 0) {
                continue;
            }
            // The column's own level and those either side of it, so a column by a change of level is kept off for both.
            for (int q = Math.max(0, k - 1); q <= Math.min(last, k + 1); q++) {
                boolean near = rho >= inner(s, q) - TREE_SIDE && rho < s.levelWall[q] + TREE_SIDE;
                if (near && (q < TREE_HEAD || s.lipY - q <= s.floorY + TREE_REACH)) {
                    return true;
                }
            }
        }
        return false;
    }

    /** The top block of the ledge's walk over column (x, z) nearest {@code y}, or Integer.MIN_VALUE. */
    private static int treadTopNear(Shape s, int x, int z, int y) {
        int[] tops = treadTops(s, x, z, true);
        int best = Integer.MIN_VALUE;
        for (int t : tops) {
            if (t != Integer.MIN_VALUE && (best == Integer.MIN_VALUE || Math.abs(t - y) < Math.abs(best - y))) {
                best = t;
            }
        }
        return best;
    }

    /**
     * The treads along the ledge's middle, from its head at the lip to its foot on the floor: each a column next to the
     * last (sharing a side), at its own level.
     */
    private static int[] treads(Shape s, Terrain terrain) {
        int[] out = new int[3 * 64];
        int n = 0;
        int lastX = Integer.MIN_VALUE;
        int lastZ = 0;
        int levels = s.levelWall.length;
        double end = s.levelFrom[levels];
        for (double a = 0.0; a < end; a += 0.02) {
            int k = levelAt(s, a);
            if (k < 0) {
                break;
            }
            double mid = (inner(s, k) + s.levelWall[k]) / 2.0;
            double h = s.head + s.turn * a;
            int x = (int) Math.round(s.ox + Math.cos(h) * mid);
            int z = (int) Math.round(s.oz + Math.sin(h) * mid);
            if (x == lastX && z == lastZ) {
                continue;
            }
            int y = treadTopNear(s, x, z, s.lipY - k);
            if (y == Integer.MIN_VALUE) {
                continue;
            }
            // Not next to the last tread (a diagonal move, or a jump where the wall moves at a change of level): pass
            // through columns that are treads too, or else ground to stand on with open blocks over it (by the floor,
            // where the walk narrows to the wall's foot), a column at a time towards this one.
            int lastY = n > 0 ? out[n - 2] : y;
            while (lastX != Integer.MIN_VALUE && Math.abs(x - lastX) + Math.abs(z - lastZ) > 1) {
                int sx = Integer.signum(x - lastX);
                int sz = Integer.signum(z - lastZ);
                boolean alongX = Math.abs(x - lastX) >= Math.abs(z - lastZ);
                int[] side = alongX ? new int[] {lastX + sx, lastZ, lastX, lastZ + sz}
                        : new int[] {lastX, lastZ + sz, lastX + sx, lastZ};
                int pick = 0;
                int t = Integer.MIN_VALUE;
                for (int q = 0; q < 4 && t == Integer.MIN_VALUE; q += 2) {
                    if (side[q] == lastX && side[q + 1] == lastZ) {
                        continue;
                    }
                    t = treadTopNear(s, side[q], side[q + 1], lastY);
                    for (int dy = 0; dy <= 2 && t == Integer.MIN_VALUE; dy++) {
                        int at = lastY + (dy == 2 ? 1 : -dy);
                        if (standing(terrain, side[q], at, side[q + 1])) {
                            t = at;
                        }
                    }
                    pick = q;
                }
                if (t == Integer.MIN_VALUE) {
                    pick = 0;
                    t = lastY;
                }
                if (n + 3 > out.length) {
                    out = java.util.Arrays.copyOf(out, out.length * 2);
                }
                lastX = side[pick];
                lastZ = side[pick + 1];
                lastY = t;
                out[n++] = lastX;
                out[n++] = lastY;
                out[n++] = lastZ;
            }
            if (n + 3 > out.length) {
                out = java.util.Arrays.copyOf(out, out.length * 2);
            }
            out[n++] = x;
            out[n++] = y;
            out[n++] = z;
            lastX = x;
            lastZ = z;
        }
        return java.util.Arrays.copyOf(out, n);
    }

    /** True where the terrain has rock at (x, y, z) with HEADROOM open blocks over it. */
    private static boolean standing(Terrain t, int x, int y, int z) {
        if (!t.solid(x, y, z)) {
            return false;
        }
        for (int h = 1; h <= HEADROOM; h++) {
            if (t.solid(x, y + h, z)) {
                return false;
            }
        }
        return true;
    }

    /** The ledge's treads as x, y, z, three ints each, from the lip down to the floor. */
    public static int[] ledgePath(IslandLayout l) {
        return shape(l).path.clone();
    }

    /** Where the debug command lands: the lip's top block at the ledge's head, {x, y, z}; the centre's top without a pit. */
    public static int[] mouthTop(IslandLayout l) {
        return shape(l).mouthTop.clone();
    }

    // ---- the terrain at block level ---------------------------------------------------------------------------

    /** Block solidity, as the shape's own terrain model answers it. */
    interface Solid {
        boolean at(int x, int y, int z);
    }

    /**
     * The terrain model the ledge is fitted against, built afresh for {@code l} as its shape builds it, so a test can
     * hold it against the terrain the density corners give.
     */
    static Solid fittedTerrain(IslandLayout l) {
        Shape s = shape(l);
        Terrain t = new Terrain(s, new Corners(l, s.cx, s.cz));
        return t::solid;
    }

    /**
     * The terrain round the pit at block level as the density corners lay it, read while the shape is built and dropped
     * with it. Inside CALM of the widest wall the body has no noise, so a corner's density is the pit's cut under the top's
     * fade, which this works out from the shape alone (the terrain itself cannot be asked while the shape is built).
     */
    private static final class Terrain {
        private final Shape s;
        private final Corners corners;
        private final HashMap<Long, Double> seen = new HashMap<>();

        Terrain(Shape s, Corners corners) {
            this.s = s;
            this.corners = corners;
        }

        private double corner(int x, int y, int z) {
            long key = net.minecraft.core.BlockPos.asLong(x, y, z);
            Double v = seen.get(key);
            if (v != null) {
                return v;
            }
            double dy = y - s.altitude;
            double top = corners.topAt(s, x, z);
            double fade = IslandVolume.FADE_BLOCKS;
            double d = Math.max(-1.0, Math.min(1.0, (top - dy) / fade));
            double rho = s.rho(x, z);
            if (rho < s.mouth + REACH && dy >= s.floorDy + PLANE - fade) {
                d = Math.min(d, pitDensity(s, rho, dy));
            }
            seen.put(key, d);
            return d;
        }

        /** True where the terrain's interpolated density is positive. */
        boolean solid(int x, int y, int z) {
            int x0 = Math.floorDiv(x, CELL_H) * CELL_H;
            int z0 = Math.floorDiv(z, CELL_H) * CELL_H;
            int y0 = CELL_BOTTOM + Math.floorDiv(y - CELL_BOTTOM, CELL_V) * CELL_V;
            double tx = (x - x0) / (double) CELL_H;
            double ty = (y - y0) / (double) CELL_V;
            double tz = (z - z0) / (double) CELL_H;
            double b = lerp(tz, lerp(tx, corner(x0, y0, z0), corner(x0 + CELL_H, y0, z0)),
                    lerp(tx, corner(x0, y0, z0 + CELL_H), corner(x0 + CELL_H, y0, z0 + CELL_H)));
            double t = lerp(tz, lerp(tx, corner(x0, y0 + CELL_V, z0), corner(x0 + CELL_H, y0 + CELL_V, z0)),
                    lerp(tx, corner(x0, y0 + CELL_V, z0 + CELL_H), corner(x0 + CELL_H, y0 + CELL_V, z0 + CELL_H)));
            return lerp(ty, b, t) > 0.0;
        }

        private static double lerp(double t, double a, double b) {
            return a + t * (b - a);
        }

        /**
         * How far from the pit's centre the wall stands along heading {@code a} between heights {@code from} and
         * {@code to}: the first column out from the mouth's inner part with rock at any of them, less half a block so the
         * columns short of it are open over that span. {@code fallback} where none is found within reach.
         */
        double wallAlong(double a, int from, int to, double fallback) {
            for (double d = s.mouth - 4.0; d < widest(s) + REACH; d += 0.25) {
                int x = (int) Math.round(s.ox + Math.cos(a) * d);
                int z = (int) Math.round(s.oz + Math.sin(a) * d);
                for (int y = from; y <= to; y++) {
                    if (solid(x, y, z)) {
                        return s.rho(x, z) - 0.5;
                    }
                }
            }
            return fallback;
        }
    }

    // ---- the garden ------------------------------------------------------------------------------------------

    /** The garden's sites, found while the shape is built. */
    private static final class Garden {
        private final Shape s;
        private final Corners corners;
        private final Terrain t;
        private final SplittableRandom r;
        private final Set<Long> taken = new HashSet<>();
        private int[] out = new int[SITE_STRIDE * 64];
        private int n;

        Garden(IslandLayout l, Shape s, Corners corners, Terrain t) {
            this.s = s;
            this.corners = corners;
            this.t = t;
            r = new SplittableRandom(l.cellHash ^ 0x1F83D9ABFB41BD6BL);
        }

        int[] sites() {
            floor();
            hanging(SPORE_BLOSSOM, SPORE_MIN + r.nextInt(SPORE_SPREAD), 1, 1);
            hanging(GLOW_BERRIES, 3 + r.nextInt(4), 2, 5);
            vines(6 + r.nextInt(7));
            return java.util.Arrays.copyOf(out, n);
        }

        private void add(int x, int y, int z, int kind) {
            if (n + SITE_STRIDE > out.length) {
                out = java.util.Arrays.copyOf(out, out.length * 2);
            }
            out[n++] = x;
            out[n++] = y;
            out[n++] = z;
            out[n++] = kind;
            taken.add(net.minecraft.core.BlockPos.asLong(x, y, z));
        }

        /** True where a plant may take block (x, y, z): open in the terrain, off the ledge and its headroom, not taken. */
        private boolean open(int x, int y, int z) {
            if (t.solid(x, y, z) || ledgeTop(s, x, y, z) != Integer.MIN_VALUE
                    || taken.contains(net.minecraft.core.BlockPos.asLong(x, y, z))) {
                return false;
            }
            for (int top : treadTops(s, x, z, false)) {
                if (top != Integer.MIN_VALUE && y > top && y <= top + HEADROOM + 1) {
                    return false;
                }
            }
            return corners.own(x, z);
        }

        /**
         * The floor's plants: dripleaf on rim columns beside the pool, big or small; azaleas and moss carpet on the dry
         * floor past the rim; each on a column whose top block is the floor's, with open blocks over it.
         */
        private void floor() {
            int reach = (int) Math.ceil(s.floorR) + 1;
            int azaleas = 4 + r.nextInt(5);
            int carpets = 10 + r.nextInt(11);
            java.util.List<int[]> dry = new java.util.ArrayList<>();
            for (int x = (int) Math.floor(s.ox) - reach; x <= (int) Math.ceil(s.ox) + reach; x++) {
                for (int z = (int) Math.floor(s.oz) - reach; z <= (int) Math.ceil(s.oz) + reach; z++) {
                    if (inPool(s, x, z) || s.rho(x, z) >= s.floorR - 1.0) {
                        continue;
                    }
                    int y = s.floorY + 1;
                    if (!onRim(s, x, z) && !t.solid(x, s.floorY, z) || !open(x, y, z) || !open(x, y + 1, z)) {
                        continue;
                    }
                    if (onRim(s, x, z)) {
                        boolean edge = inPool(s, x + 1, z) || inPool(s, x - 1, z) || inPool(s, x, z + 1)
                                || inPool(s, x, z - 1);
                        if (edge && r.nextInt(100) < 35) {
                            add(x, y, z, r.nextBoolean() ? BIG_DRIPLEAF : SMALL_DRIPLEAF);
                        }
                        continue;
                    }
                    dry.add(new int[] {x, z});
                }
            }
            for (int i = 0; i < azaleas + carpets && !dry.isEmpty(); i++) {
                int[] c = dry.remove(r.nextInt(dry.size()));
                int kind = i < azaleas ? (r.nextBoolean() ? AZALEA : FLOWERING_AZALEA) : MOSS_CARPET;
                add(c[0], s.floorY + 1, c[1], kind);
            }
        }

        /**
         * {@code want} runs of {@code kind}, {@code min} to {@code max} blocks long, each hanging from the underside of
         * the overhang over open blocks: a block of rock over its top, and its lowest block at least three over the floor.
         */
        private void hanging(int kind, int want, int min, int max) {
            int made = 0;
            for (int tries = 0; tries < GARDEN_TRIES && made < want; tries++) {
                double a = r.nextDouble() * Math.PI * 2.0;
                double share = 0.08 + r.nextDouble() * 0.5;
                int y0 = s.altitude + s.rimDy - (int) Math.round(share * s.depth);
                double wall = wallR(s, y0 - s.altitude);
                int[] site = null;
                for (double d = wall + 2.0; d >= wall - 2.0 && site == null; d -= 0.5) {
                    int x = (int) Math.round(s.ox + Math.cos(a) * d);
                    int z = (int) Math.round(s.oz + Math.sin(a) * d);
                    for (int y = y0 + 4; y >= y0 - 4; y--) {
                        if (t.solid(x, y + 1, z) && !t.solid(x, y, z) && !t.solid(x, y - 1, z)) {
                            site = new int[] {x, y, z};
                            break;
                        }
                    }
                }
                if (site == null) {
                    continue;
                }
                int length = min + r.nextInt(max - min + 1);
                int run = 0;
                while (run < length && site[1] - run > s.floorY + 3 && open(site[0], site[1] - run, site[2])
                        && open(site[0], site[1] - run - 1, site[2])) {
                    run++;
                }
                if (run < min) {
                    continue;
                }
                for (int i = 0; i < run; i++) {
                    add(site[0], site[1] - i, site[2], kind);
                }
                made++;
            }
        }

        /**
         * {@code want} vine runs down the wall, 4 to 12 long, each from a block under the rim whose side towards the wall
         * is rock, over open blocks, ending at least three over the floor.
         */
        private void vines(int want) {
            int made = 0;
            for (int tries = 0; tries < GARDEN_TRIES && made < want; tries++) {
                double a = r.nextDouble() * Math.PI * 2.0;
                int y0 = s.altitude + s.rimDy - 1 - r.nextInt(8);
                double wall = wallR(s, y0 - s.altitude);
                int[] site = null;
                for (double d = wall - 2.0; d <= wall + 2.0 && site == null; d += 0.5) {
                    int x = (int) Math.round(s.ox + Math.cos(a) * d);
                    int z = (int) Math.round(s.oz + Math.sin(a) * d);
                    Direction face = outward(s, x, z);
                    if (open(x, y0, z) && t.solid(x + face.getStepX(), y0, z + face.getStepZ())) {
                        site = new int[] {x, y0, z};
                    }
                }
                if (site == null) {
                    continue;
                }
                int length = 4 + r.nextInt(9);
                int run = 0;
                while (run < length && site[1] - run > s.floorY + 3 && open(site[0], site[1] - run, site[2])) {
                    run++;
                }
                if (run < 3) {
                    continue;
                }
                for (int i = 0; i < run; i++) {
                    add(site[0], site[1] - i, site[2], VINE);
                }
                made++;
            }
        }
    }

    /** The side of block column (x, z) facing away from the pit's centre, along the nearer axis. */
    private static Direction outward(Shape s, int x, int z) {
        double dx = x - s.ox;
        double dz = z - s.oz;
        if (Math.abs(dx) >= Math.abs(dz)) {
            return dx >= 0.0 ? Direction.EAST : Direction.WEST;
        }
        return dz >= 0.0 ? Direction.SOUTH : Direction.NORTH;
    }

    /**
     * The garden's sites as x, y, z and kind, SITE_STRIDE ints each: a run of glow berries or vines one site per block
     * from its top down, a small dripleaf by its lower block.
     */
    public static int[] gardenSites(IslandLayout l) {
        return shape(l).garden.clone();
    }

    /**
     * The plant for site {@code i} (an offset into {@code sites}, from {@link #gardenSites}): dripleaf facing the pool,
     * a small one by its lower half; glow berries grown full at the foot of their run; a vine held on its side towards
     * the wall.
     */
    public static BlockState plant(IslandLayout l, int[] sites, int i) {
        Shape s = shape(l);
        int x = sites[i];
        int y = sites[i + 1];
        int z = sites[i + 2];
        Direction in = outward(s, x, z).getOpposite();
        return switch (sites[i + 3]) {
            case AZALEA -> Blocks.AZALEA.defaultBlockState();
            case FLOWERING_AZALEA -> Blocks.FLOWERING_AZALEA.defaultBlockState();
            case BIG_DRIPLEAF -> Blocks.BIG_DRIPLEAF.defaultBlockState().setValue(BigDripleafBlock.FACING, in);
            case SMALL_DRIPLEAF -> Blocks.SMALL_DRIPLEAF.defaultBlockState().setValue(SmallDripleafBlock.FACING, in)
                    .setValue(SmallDripleafBlock.HALF, DoubleBlockHalf.LOWER);
            case SPORE_BLOSSOM -> Blocks.SPORE_BLOSSOM.defaultBlockState();
            case GLOW_BERRIES -> {
                boolean more = i + SITE_STRIDE < sites.length && sites[i + SITE_STRIDE + 3] == GLOW_BERRIES
                        && sites[i + SITE_STRIDE] == x && sites[i + SITE_STRIDE + 2] == z
                        && sites[i + SITE_STRIDE + 1] == y - 1;
                yield more ? Blocks.CAVE_VINES_PLANT.defaultBlockState().setValue(CaveVines.BERRIES, true)
                        : Blocks.CAVE_VINES.defaultBlockState().setValue(GrowingPlantHeadBlock.AGE,
                                GrowingPlantHeadBlock.MAX_AGE).setValue(CaveVines.BERRIES, true);
            }
            case VINE -> Blocks.VINE.defaultBlockState().setValue(VineBlock.getPropertyForFace(outward(s, x, z)), true);
            default -> Blocks.MOSS_CARPET.defaultBlockState();
        };
    }
}
