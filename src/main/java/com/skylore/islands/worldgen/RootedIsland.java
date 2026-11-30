package com.skylore.islands.worldgen;

import com.skylore.islands.worldgen.density.CellularIslandDensityFunction.IslandLayout;
import it.unimi.dsi.fastutil.longs.Long2ByteOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongArrayFIFOQueue;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.BushBlock;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.SplittableRandom;

/**
 * Rooted islands: a world tree crowns an ordinary island (the plain top with plain steps), its roots run over the
 * ground to the rim as buttresses near the trunk and hang in long strands under the island, and a hollow at the foot of
 * its trunk holds a cache.
 *
 * <p>Everything here is a pure function of the layout and the block position. The tree, the root paths and the hollow
 * are worked out once per island ({@link Shape}) from the layout and the island outlines alone. Paint lays moss and
 * rooted dirt round the trunk and on the paths; decoration places the tree, the roots and the cache, reading from the
 * chunk only where each column's ground and lowest block are.
 */
public final class RootedIsland {
    /** Highest block a rooted island's canopy may reach. */
    private static final int CEILING = 304;
    /**
     * Headroom for the surface noise over the plain top at the centre: the top noise (6.5) and half the macro noise
     * (10) at most, so the shortest trunk always fits.
     */
    private static final int NOISE_MARGIN = 17;
    /**
     * The trunk shows MIN_TRUNK to MIN_TRUNK + TRUNK_SPREAD - 1 blocks over the ground: counted from over the highest
     * ground round it (a block over the designed top, for the terrain's interpolation), as it is seen standing there.
     */
    static final int MIN_TRUNK = 70;
    static final int TRUNK_SPREAD = 41;
    /** The canopy rises at most this far over the trunk's top block. */
    static final int CANOPY_RISE = 14;
    /** The trunk's base sits this far under the lowest designed top round it, so it is buried in the ground. */
    private static final int BASE_SINK = 2;
    /**
     * Trunk radius in half blocks from TRUNK_R_MIN: round a column's corner 6 to 9 (12 to 18 across), round a column's
     * centre 6 to 8.5 (13 to 17 across).
     */
    private static final double TRUNK_R_MIN = 6.0;
    private static final int TRUNK_R_STEPS_CORNER = 7;
    private static final int TRUNK_R_STEPS_CENTRE = 6;
    /**
     * The trunk flares out over the FLARE_H blocks over the ground, by FLARE_MIN to FLARE_MIN + FLARE_SPREAD of its
     * radius at the ground and as much again all the way down; FLARE_LOBE of that comes and goes round the trunk in lobes,
     * so the foot reads as roots, not a cone. It eases off as the 1.5th power of the share of FLARE_H left, so it shows
     * over most of that height.
     */
    static final int FLARE_H = 12;
    private static final double FLARE_MIN = 0.3;
    private static final double FLARE_SPREAD = 0.2;
    private static final double FLARE_LOBE = 0.15;
    /** Leaves and logs stand only over columns whose designed top rises this far over the altitude: solid top ground. */
    private static final double TOP_MIN = 2.0;
    /** Canopy radius: CANOPY_SHARE of the island's radius, at most CANOPY_MAX. */
    static final double CANOPY_MAX = 48.0;
    static final double CANOPY_SHARE = 0.7;
    /** Branches: BRANCHES_MIN to BRANCHES_MIN + BRANCHES_SPREAD - 1, from the trunk's upper half. */
    private static final int BRANCHES_MIN = 6;
    private static final int BRANCHES_SPREAD = 5;
    /** A branch's leaf blob is BLOB_MIN to BLOB_MIN + BLOB_SPREAD blocks in radius (10 to 16 across). */
    private static final double BLOB_MIN = 5.0;
    private static final double BLOB_SPREAD = 3.0;
    /** Leaf blobs are this much as high as they are wide. */
    private static final double BLOB_FLAT = 0.55;
    /** Branch radius at the trunk and at its end: thick enough that every branch is all of a piece. */
    private static final double BRANCH_ROOT = 3.0;
    private static final double BRANCH_TIP = 1.5;
    /** One branch in FORK_ONE_IN splits once at its elbow. */
    private static final int FORK_ONE_IN = 2;
    /** The crown over the trunk's top: CROWN_SHARE of the canopy's radius, CROWN_MIN to CROWN_MAX, with lobes round it. */
    private static final double CROWN_SHARE = 0.28;
    private static final double CROWN_MIN = 8.0;
    private static final double CROWN_MAX = 13.0;
    /**
     * Leaves in a blob's outer shell (past RAGGED of its radius, squared) are left out one in RAGGED_ONE_IN, so the
     * canopy's edge comes out broken rather than smooth.
     */
    private static final double RAGGED = 0.7;
    private static final int RAGGED_ONE_IN = 3;
    /**
     * Buttress roots: fins of logs over each root path's first trunk radius + BUTTRESS_EXTRA columns, BUTTRESS_RISE of
     * the trunk's radius over the ground at the trunk and tapering to nothing, three columns wide over their first half.
     */
    private static final int BUTTRESS_EXTRA = 8;
    private static final double BUTTRESS_RISE = 1.0;
    /** Root paths: PATHS_MIN to PATHS_MIN + PATHS_SPREAD - 1. */
    private static final int PATHS_MIN = 5;
    private static final int PATHS_SPREAD = 4;
    /** A path is walked in steps of this many blocks. */
    private static final double STEP = 0.4;
    /** A path wanders this many radians either side of its heading. */
    private static final double PATH_WANDER = 0.22;
    /** Path columns past this share of the path's length carry roots under the rim. */
    private static final double OUTER_SHARE = 0.75;
    /** Strands: one column in STRAND_ONE_IN under the canopy or on a path, STRAND_MIN to STRAND_MIN + STRAND_SPREAD - 1 long. */
    private static final int STRAND_ONE_IN = 11;
    static final int STRAND_MIN = 15;
    private static final int STRAND_SPREAD = 26;
    /** Roots under a rim column of a path: RIM_ROOTS_MIN to RIM_ROOTS_MIN + 2. */
    private static final int RIM_ROOTS_MIN = 1;
    /** A strand's tip stays this far over the bottom of the island's band. */
    static final int BAND_SPARE = 4;
    /** The hollow is 2 * HOLLOW_HALF + 1 blocks wide and deep and HOLLOW blocks high. */
    static final int HOLLOW = 5;
    static final int HOLLOW_HALF = 2;
    /**
     * The doorway out of the hollow's front is 2 * DOOR_HALF + 1 wide and DOOR_H high, and runs on through the trunk's
     * wall, at least DOOR_MIN deep.
     */
    static final int DOOR_HALF = 1;
    static final int DOOR_H = 4;
    private static final int DOOR_MIN = 2;
    /**
     * The lane past the doorway carries no root on top, so the way in stays clear; where the ground there falls away from
     * the hollow's floor, mangrove roots make steps up to it, one block each, and the flare is cut away over them. The
     * lane runs on until its next step would meet the designed ground beyond it, LANE_MIN to LANE_MAX columns.
     */
    private static final int LANE_MIN = 6;
    private static final int LANE_MAX = 24;
    /**
     * Placed trees and vegetation are kept off columns within this far past the canopy radius on the island, and within
     * this far of a column of the tree past its outline: past the foliage of any vanilla tree (a dark oak's or a fancy
     * oak's reaches 5 from its trunk) and most modded ones, so no other tree's leaves meet ours and the canopy's edge
     * comes out the same whatever order the chunks are decorated in. Springs and lava lakes are kept off the whole circle
     * this far past the canopy radius, so no fire or water gets into the tree.
     */
    static final int UNDER_CANOPY_PAD = 8;
    /**
     * Past the island's outline, trees and vegetation are kept off from this far under the tree's lowest leaf up to its
     * top: the tallest modded trees growing from there could reach the leaves. Lower down, rock caps a neighbour's caves
     * and its underside hangs away from the tree, so their plants stay.
     */
    static final int TALL_TREE = 48;
    /**
     * Trees and vegetation are kept off only from this far under the designed top up: the caves and the underside below
     * keep their plants.
     */
    static final int UNDER_CANOPY_DEPTH = 8;
    /** Moss and rooted dirt shares (out of 100) of the top blocks at the trunk and at the canopy's edge. */
    private static final int MOSS_AT_TRUNK = 70;
    private static final int MOSS_AT_EDGE = 10;
    private static final int ROOTED_DIRT_SHARE = 15;
    /** Top layers the paint asks about: the top block and the one under it. */
    static final int TOP_LAYERS = 2;

    /** Tree block kinds. */
    static final byte LOG_Y = 0;
    static final byte LOG_X = 1;
    static final byte LOG_Z = 2;
    static final byte LEAVES = 3;
    static final byte SHROOMLIGHT = 4;

    /** Path column flags. */
    private static final byte PATH = 1;
    private static final byte OUTER = 2;
    private static final byte NO_TOP_ROOT = 4;

    private static final long SHAPE_SALT = 0x4F1BBCDCBFA53E0BL;
    private static final long STRAND_SALT = 0x6C8E9CF570932BD5L;
    private static final long PAINT_SALT = 0x2B7E151628AED2A6L;
    private static final long LEAF_SALT = 0x3C6EF372FE94F82BL;
    private static final Direction[] FACES = Direction.values();
    /** Bits a packed tree block gives its height over the tree's lowest block. */
    private static final int PACK_Y_BITS = 10;

    private RootedIsland() {
    }

    /**
     * The highest altitude at which the shortest tree's canopy stays under the world top, from the island's hash alone,
     * so a layout's altitude can be capped to it before the layout exists.
     */
    static int highestAltitude(IslandLayout l) {
        return CEILING - IslandSurface.plainIslandHeight(l) - NOISE_MARGIN - 1 - MIN_TRUNK - CANOPY_RISE;
    }

    /** True when the island sits low enough for the shortest tree's canopy to stay under the world top. */
    public static boolean fits(IslandLayout l) {
        return l.altitude <= highestAltitude(l);
    }

    /**
     * Top of a rooted island's Y band: over the tallest tree the island could carry, under the world top. The trunk's
     * top block and the canopy over it never pass it.
     */
    static int bandTopY(IslandLayout l) {
        return Math.min(CEILING, l.altitude + IslandSurface.plainIslandHeight(l) + NOISE_MARGIN + 1 + MIN_TRUNK
                + TRUNK_SPREAD - 1 + CANOPY_RISE);
    }

    // ---- shape -----------------------------------------------------------------------------------------------

    /** The tree, the hollow and the root paths, worked out once per island. Never written after. */
    static final class Shape {
        final int altitude;
        /** The trunk: columns whose centres lie within tr of (tx, tz), logs from baseY up to topY, flared at the foot. */
        final double tx;
        final double tz;
        final double tr;
        final double flare;
        final int lobes;
        final double lobePhase;
        final int baseY;
        /**
         * The first block over the highest ground round the trunk: the trunk shows from here up to topY, and flares over
         * the FLARE_H blocks from here up.
         */
        final int surfaceY;
        final int topY;
        /**
         * While the tree is built: whether a column is the island's own with solid top ground under it (1), or not (2).
         */
        private Long2ByteOpenHashMap overGround = new Long2ByteOpenHashMap();
        final double canopyR;
        final int wood;
        /**
         * The hollow: its centre column, the step out through its doorway, its floor block, and how far along from its
         * centre the doorway runs through the wall.
         */
        final int hollowX;
        final int hollowZ;
        final int doorX;
        final int doorZ;
        final int floorY;
        final int doorEnd;
        /** How far along from the hollow's centre the lane of steps in front of the doorway runs. */
        final int laneEnd;
        /** Lowest designed ground under the stair lane and round it, where carvers are kept out from. */
        final int laneGroundY;
        /** Tree blocks by block position while the tree is built; dropped once they are packed by chunk. */
        private Long2ByteOpenHashMap tree = new Long2ByteOpenHashMap();
        /**
         * Tree blocks by chunk, each one int packed by {@link #pack}, sorted, so a block is found by a binary search.
         * Four bytes a block, against some twenty for a map and plain lists.
         */
        final Long2ObjectOpenHashMap<int[]> treeByChunk = new Long2ObjectOpenHashMap<>();
        /** The y packed blocks count from: the tree's lowest block. Set once, while the tree is packed. */
        private int packY;
        /** How many tree blocks there are, the hollow's light included. */
        int blocks;
        final int[] box;
        /** The tree's lowest leaf block's y. */
        int lowLeafY;
        /**
         * Columns within UNDER_CANOPY_PAD of a column holding a tree block, one bit each, row by row over reachW columns
         * across from (reachX, reachZ).
         */
        private long[] reach;
        private int reachX;
        private int reachZ;
        private int reachW;
        private int reachD;
        /** Path columns and their flags; each path's columns in order from the trunk out; path columns by chunk. */
        final Long2ByteOpenHashMap paths = new Long2ByteOpenHashMap();
        final int[][] pathChains;
        final Long2ObjectOpenHashMap<int[]> pathsByChunk = new Long2ObjectOpenHashMap<>();

        Shape(IslandLayout l) {
            altitude = l.altitude;
            SplittableRandom r = new SplittableRandom(l.cellHash ^ SHAPE_SALT);
            long[] centre = com.skylore.islands.worldgen.IslandLayout.unwarp(l.centerX, l.centerZ);
            int cx = (int) centre[0];
            int cz = (int) centre[1];
            // Round a column's corner (an even count across) or round a column's centre (an odd count).
            boolean corner = r.nextBoolean();
            tx = corner ? cx : cx + 0.5;
            tz = corner ? cz : cz + 0.5;
            tr = TRUNK_R_MIN + 0.5 * r.nextInt(corner ? TRUNK_R_STEPS_CORNER : TRUNK_R_STEPS_CENTRE);
            flare = FLARE_MIN + r.nextDouble() * FLARE_SPREAD;
            lobes = 5 + r.nextInt(3);
            lobePhase = r.nextDouble() * Math.PI * 2.0;
            canopyR = canopyRadius(l.baseRadius);
            wood = r.nextInt(WOOD_KINDS);

            int reach = (int) Math.ceil(tr * (1.0 + flare)) + 1;
            double lowest = Double.MAX_VALUE;
            double highest = -Double.MAX_VALUE;
            for (int x = cx - reach; x <= cx + reach; x++) {
                for (int z = cz - reach; z <= cz + reach; z++) {
                    if (inFootprint(x, z)) {
                        double top = designedTop(l, x, z);
                        lowest = Math.min(lowest, top);
                        if (inTrunk(x, z)) {
                            highest = Math.max(highest, top);
                        }
                    }
                }
            }
            baseY = altitude + (int) Math.floor(lowest) - BASE_SINK;
            surfaceY = altitude + (int) Math.ceil(highest) + 1;
            int limit = Math.min(CEILING, Math.max(altitude + com.skylore.islands.worldgen.IslandLayout.Y_PAD_ABOVE,
                    bandTopY(l)));
            int room = limit - CANOPY_RISE - surfaceY + 1;
            topY = surfaceY + Math.min(MIN_TRUNK + r.nextInt(TRUNK_SPREAD), room) - 1;

            // The doorway faces one of the four sides. The hollow sits as far towards it as keeps the hollow and the
            // doorway's first DOOR_MIN columns inside the trunk, so the doorway is short and the shroomlight reaches it.
            int side = r.nextInt(4);
            doorX = side == 0 ? 1 : side == 2 ? -1 : 0;
            doorZ = side == 1 ? 1 : side == 3 ? -1 : 0;
            int c0x = cx - (corner && doorX < 0 ? 1 : 0);
            int c0z = cz - (corner && doorZ < 0 ? 1 : 0);
            int off = 0;
            for (int o = (int) tr; o > 0; o--) {
                if (roomFits(c0x + o * doorX, c0z + o * doorZ)) {
                    off = o;
                    break;
                }
            }
            hollowX = c0x + off * doorX;
            hollowZ = c0z + off * doorZ;
            int end = HOLLOW_HALF + DOOR_MIN;
            while (doorRowInTrunk(end + 1)) {
                end++;
            }
            doorEnd = end;
            floorY = hollowFloorY(l);
            int lane = LANE_MIN;
            while (lane < LANE_MAX && laneRowOwn(l, doorEnd + lane + 1) && floorY - lane > groundAt(l, doorEnd + lane + 1)) {
                lane++;
            }
            laneEnd = doorEnd + lane;
            int laneLow = floorY - lane;
            for (int along = doorEnd + 1; along <= laneEnd + CARVER_PAD; along++) {
                for (int across = -DOOR_HALF - CARVER_PAD; across <= DOOR_HALF + CARVER_PAD; across++) {
                    laneLow = Math.min(laneLow,
                            altitude + (int) Math.floor(designedTop(l, colX(along, across), colZ(along, across))));
                }
            }
            laneGroundY = laneLow;

            double doorAngle = Math.atan2(doorZ, doorX);
            buildTree(l, r);
            pathChains = buildPaths(l, r, doorAngle);
            buttresses(l);
            carveDoorway();
            keepOwnAndWhole(l);
            tree = null;
            overGround = null;
            corners = null;
            box = boxOf();
            buildReach();
        }

        /** Works out the lowest leaf and the columns within UNDER_CANOPY_PAD of the tree, from the kept blocks. */
        private void buildReach() {
            int pad = UNDER_CANOPY_PAD;
            reachX = box[0] - pad;
            reachZ = box[2] - pad;
            reachW = box[3] - box[0] + 1 + 2 * pad;
            reachD = box[5] - box[2] + 1 + 2 * pad;
            long[] cols = new long[(reachW * reachD + 63) >>> 6];
            int low = Integer.MAX_VALUE;
            for (var e : treeByChunk.long2ObjectEntrySet()) {
                int chunkX = (int) (e.getLongKey() >> 32);
                int chunkZ = (int) e.getLongKey();
                for (int packed : e.getValue()) {
                    int bit = (unpackZ(packed, chunkZ) - reachZ) * reachW + unpackX(packed, chunkX) - reachX;
                    cols[bit >>> 6] |= 1L << bit;
                    if ((packed & 7) == LEAVES) {
                        low = Math.min(low, unpackY(packed));
                    }
                }
            }
            lowLeafY = low == Integer.MAX_VALUE ? box[1] : low;
            reach = new long[cols.length];
            for (int k = pad; k < reachD - pad; k++) {
                for (int i = pad; i < reachW - pad; i++) {
                    int bit = k * reachW + i;
                    if ((cols[bit >>> 6] >>> bit & 1L) == 0) {
                        continue;
                    }
                    // Only a column at the tree's edge widens the reach: one with a column of no tree block beside it.
                    if (inner(cols, i, k)) {
                        set(reach, i, k);
                        continue;
                    }
                    for (int dk = -pad; dk <= pad; dk++) {
                        for (int di = -pad; di <= pad; di++) {
                            if (di * di + dk * dk <= pad * pad) {
                                set(reach, i + di, k + dk);
                            }
                        }
                    }
                }
            }
        }

        private boolean inner(long[] cols, int i, int k) {
            return has(cols, i + 1, k) && has(cols, i - 1, k) && has(cols, i, k + 1) && has(cols, i, k - 1);
        }

        private boolean has(long[] bits, int i, int k) {
            int bit = k * reachW + i;
            return (bits[bit >>> 6] >>> bit & 1L) != 0;
        }

        private void set(long[] bits, int i, int k) {
            int bit = k * reachW + i;
            bits[bit >>> 6] |= 1L << bit;
        }

        /** True when column (x, z) lies within UNDER_CANOPY_PAD of a column holding a tree block. */
        boolean nearTree(int x, int z) {
            int i = x - reachX;
            int k = z - reachZ;
            return i >= 0 && k >= 0 && i < reachW && k < reachD && has(reach, i, k);
        }

        /**
         * True when column (x, z) is the island's own and its designed top rises TOP_MIN over the altitude, so leaves and
         * logs there stand over solid top ground, never over the rim's thin edge or the void past it.
         */
        private boolean overGround(IslandLayout l, int x, int z) {
            long col = com.skylore.islands.worldgen.IslandLayout.packedXZ(x, z);
            byte o = overGround.get(col);
            if (o == 0) {
                o = (byte) (HoneycombIsland.ownColumn(l, x, z) && designedTop(l, x, z) >= TOP_MIN
                        && solidAt(x, altitude + 1, z) ? 1 : 2);
                overGround.put(col, o);
            }
            return o == 1;
        }

        /** While the tree is built: the island density at the terrain's corners, 4 apart across and 8 up. */
        private it.unimi.dsi.fastutil.longs.Long2DoubleOpenHashMap corners = new it.unimi.dsi.fastutil.longs.Long2DoubleOpenHashMap();

        /**
         * True when block (x, y, z) is solid terrain, interpolated between the density's corners as the noise generator
         * does it. The designed top can stand over columns the body leaves open, so the ground is read, not assumed.
         */
        private boolean solidAt(int x, int y, int z) {
            int x0 = Math.floorDiv(x, 4) * 4;
            int y0 = Math.floorDiv(y, 8) * 8;
            int z0 = Math.floorDiv(z, 4) * 4;
            double fx = (x - x0) / 4.0;
            double fy = (y - y0) / 8.0;
            double fz = (z - z0) / 4.0;
            double bottom = lerp(fz, lerp(fx, corner(x0, y0, z0), corner(x0 + 4, y0, z0)),
                    lerp(fx, corner(x0, y0, z0 + 4), corner(x0 + 4, y0, z0 + 4)));
            double top = lerp(fz, lerp(fx, corner(x0, y0 + 8, z0), corner(x0 + 4, y0 + 8, z0)),
                    lerp(fx, corner(x0, y0 + 8, z0 + 4), corner(x0 + 4, y0 + 8, z0 + 4)));
            return lerp(fy, bottom, top) > 0.0;
        }

        private double corner(int x, int y, int z) {
            long key = BlockPos.asLong(x, y, z);
            if (corners.containsKey(key)) {
                return corners.get(key);
            }
            double d = IslandVolume.compute(x, y, z, com.skylore.islands.config.SkyloreConfig.cellSize(),
                    com.skylore.islands.config.SkyloreConfig.minIslandAltitude(),
                    com.skylore.islands.config.SkyloreConfig.maxIslandAltitude(),
                    com.skylore.islands.config.SkyloreConfig.minIslandRadius(),
                    com.skylore.islands.config.SkyloreConfig.maxIslandRadius());
            corners.put(key, d);
            return d;
        }

        private static double lerp(double t, double a, double b) {
            return a + t * (b - a);
        }

        /**
         * How far out from the trunk's centre the island's solid top ground runs without a break round angle {@code a},
         * up to the canopy's radius.
         */
        private double extent(IslandLayout l, double a) {
            double d = tr;
            while (d < canopyR) {
                double next = d + 1.0;
                if (!overGround(l, (int) Math.floor(tx + Math.cos(a) * next), (int) Math.floor(tz + Math.sin(a) * next))) {
                    break;
                }
                d = next;
            }
            return Math.min(d, canopyR);
        }

        /**
         * Roughly what the kept shape holds in memory, in bytes: its arrays with their headers, and its maps' tables at
         * their capacity (a long key and a value each, the next power of two over a 0.75 load).
         */
        long retainedBytes() {
            long bytes = 0;
            for (int[] list : treeByChunk.values()) {
                bytes += 16 + 4L * list.length;
            }
            for (int[] list : pathsByChunk.values()) {
                bytes += 16 + 4L * list.length;
            }
            for (int[] chain : pathChains) {
                bytes += 16 + 4L * chain.length;
            }
            bytes += 16 + 8L * reach.length;
            bytes += table(treeByChunk.size()) * 12L + table(pathsByChunk.size()) * 12L + table(paths.size()) * 9L;
            return bytes;
        }

        private static long table(int size) {
            return Long.highestOneBit(Math.max(2, (long) Math.ceil(size / 0.75)) * 2 - 1);
        }

        /** One tree block as an int: its column inside its chunk, its height over packY and its kind, in that order. */
        private int pack(int x, int y, int z, int kind) {
            return ((x & 15) << 4 | (z & 15)) << PACK_Y_BITS + 3 | (y - packY) << 3 | kind;
        }

        boolean inTrunk(int x, int z) {
            double dx = x + 0.5 - tx;
            double dz = z + 0.5 - tz;
            return dx * dx + dz * dz <= tr * tr;
        }

        /** The flare's share of the trunk's radius at its base round angle {@code angle}, before easing off upwards. */
        private double flareAt(double angle) {
            return flare * (1.0 - FLARE_LOBE + FLARE_LOBE * Math.cos(lobes * angle + lobePhase));
        }

        /** True when column (x, z) is under the trunk's flared foot: within its radius at its base. */
        boolean inFootprint(int x, int z) {
            double dx = x + 0.5 - tx;
            double dz = z + 0.5 - tz;
            double r = tr * (1.0 + flareAt(Math.atan2(dz, dx)));
            return dx * dx + dz * dz <= r * r;
        }

        /** Block x of the column {@code along} out through the doorway and {@code across} to its side from the hollow's centre. */
        private int colX(int along, int across) {
            return hollowX + along * doorX + across * doorZ;
        }

        private int colZ(int along, int across) {
            return hollowZ + along * doorZ + across * doorX;
        }

        /** True when the hollow centred on (hx, hz) and its doorway's first DOOR_MIN columns lie inside the trunk. */
        private boolean roomFits(int hx, int hz) {
            for (int along = -HOLLOW_HALF; along <= HOLLOW_HALF + DOOR_MIN; along++) {
                int half = along <= HOLLOW_HALF ? HOLLOW_HALF : DOOR_HALF;
                for (int across = -half; across <= half; across++) {
                    if (!inTrunk(hx + along * doorX + across * doorZ, hz + along * doorZ + across * doorX)) {
                        return false;
                    }
                }
            }
            return true;
        }

        /** True when the doorway's row {@code along} out from the hollow's centre lies inside the trunk. */
        private boolean doorRowInTrunk(int along) {
            for (int across = -DOOR_HALF; across <= DOOR_HALF; across++) {
                if (!inTrunk(colX(along, across), colZ(along, across))) {
                    return false;
                }
            }
            return true;
        }

        /**
         * The hollow's floor block: over the highest designed ground in the hollow, its doorway and just outside, a block
         * up for the terrain's interpolation, which can stand a block over the designed top.
         */
        private int hollowFloorY(IslandLayout l) {
            int highest = Integer.MIN_VALUE;
            for (int along = -HOLLOW_HALF - 1; along <= doorEnd + 2; along++) {
                for (int across = -HOLLOW_HALF; across <= HOLLOW_HALF; across++) {
                    highest = Math.max(highest,
                            (int) Math.ceil(altitude + designedTop(l, colX(along, across), colZ(along, across))));
                }
            }
            return highest;
        }

        /** The lowest designed ground block across the lane's width, {@code along} out from the hollow's centre. */
        private int groundAt(IslandLayout l, int along) {
            int lowest = Integer.MAX_VALUE;
            for (int across = -DOOR_HALF; across <= DOOR_HALF; across++) {
                lowest = Math.min(lowest,
                        altitude + (int) Math.floor(designedTop(l, colX(along, across), colZ(along, across))));
            }
            return lowest;
        }

        /** True when every column across the lane's width, {@code along} out from the hollow's centre, is the island's own. */
        private boolean laneRowOwn(IslandLayout l, int along) {
            for (int across = -DOOR_HALF; across <= DOOR_HALF; across++) {
                if (!HoneycombIsland.ownColumn(l, colX(along, across), colZ(along, across))) {
                    return false;
                }
            }
            return true;
        }

        /** True when (x, y, z) is open air in the hollow or its doorway. */
        boolean inHollow(int x, int y, int z) {
            if (y <= floorY || y > floorY + HOLLOW) {
                return false;
            }
            int along = (x - hollowX) * doorX + (z - hollowZ) * doorZ;
            int across = (x - hollowX) * doorZ + (z - hollowZ) * doorX;
            if (along >= -HOLLOW_HALF && along <= HOLLOW_HALF) {
                return across >= -HOLLOW_HALF && across <= HOLLOW_HALF;
            }
            return along > HOLLOW_HALF && along <= doorEnd && across >= -DOOR_HALF && across <= DOOR_HALF
                    && y <= floorY + DOOR_H;
        }

        boolean isShroomlight(int x, int y, int z) {
            return x == hollowX && z == hollowZ && y == floorY + HOLLOW + 1;
        }

        /** The kind of tree block at (x, y, z), or -1 for none. */
        int kindAt(int x, int y, int z) {
            if (isShroomlight(x, y, z)) {
                return SHROOMLIGHT;
            }
            if (inHollow(x, y, z) || y < packY || y - packY >= 1 << PACK_Y_BITS) {
                return -1;
            }
            int[] list = treeByChunk.get(com.skylore.islands.worldgen.IslandLayout.packedXZ(x >> 4, z >> 4));
            if (list == null) {
                return -1;
            }
            // Packed blocks sort by place first, so the place alone (the int over its kind bits) is searched for.
            int want = pack(x, y, z, 0) >>> 3;
            int lo = 0;
            int hi = list.length - 1;
            while (lo <= hi) {
                int mid = (lo + hi) >>> 1;
                int at = list[mid] >>> 3;
                if (at < want) {
                    lo = mid + 1;
                } else if (at > want) {
                    hi = mid - 1;
                } else {
                    return list[mid] & 7;
                }
            }
            return -1;
        }

        /** Block x, y, z of a packed block in chunk (chunkX, chunkZ). */
        int unpackX(int packed, int chunkX) {
            return chunkX << 4 | packed >>> PACK_Y_BITS + 7 & 15;
        }

        int unpackY(int packed) {
            return packY + (packed >>> 3 & (1 << PACK_Y_BITS) - 1);
        }

        int unpackZ(int packed, int chunkZ) {
            return chunkZ << 4 | packed >>> PACK_Y_BITS + 3 & 15;
        }

        private void buildTree(IslandLayout l, SplittableRandom r) {
            int reach = (int) Math.ceil(tr * (1.0 + flare)) + 1;
            int fx = (int) Math.floor(tx);
            int fz = (int) Math.floor(tz);
            for (int x = fx - reach; x <= fx + reach; x++) {
                for (int z = fz - reach; z <= fz + reach; z++) {
                    double dx = x + 0.5 - tx;
                    double dz = z + 0.5 - tz;
                    double d = Math.sqrt(dx * dx + dz * dz);
                    int top;
                    if (d <= tr) {
                        top = topY;
                    } else {
                        // Under the flare: its radius is tr * (1 + f) up to the highest ground round the trunk, then
                        // eases to tr over FLARE_H blocks as the 1.5th power of the share left, so this column stands as
                        // high as that radius still reaches it. Lower ground round the foot shows more of it.
                        double f = flareAt(Math.atan2(dz, dx));
                        double need = (d / tr - 1.0) / f;
                        if (f <= 0.0 || need > 1.0) {
                            continue;
                        }
                        top = surfaceY - 1 + (int) Math.floor(FLARE_H * (1.0 - Math.pow(need, 2.0 / 3.0)));
                    }
                    for (int y = baseY; y <= top; y++) {
                        tree.put(BlockPos.asLong(x, y, z), LOG_Y);
                    }
                }
            }
            int branches = BRANCHES_MIN + r.nextInt(BRANCHES_SPREAD);
            double turn = r.nextDouble() * Math.PI * 2.0;
            double spacing = Math.PI * 2.0 / branches;
            double tierTurn = r.nextDouble();
            int lowest = surfaceY + (topY - surfaceY) / 2;
            int span = Math.max(1, topY - 4 - lowest);
            List<double[]> blobs = new ArrayList<>();
            for (int i = 0; i < branches; i++) {
                double angle = turn + i * spacing + (r.nextDouble() - 0.5) * 0.6 * spacing;
                double blob = BLOB_MIN + r.nextDouble() * BLOB_SPREAD;
                // Branches go out in tiers over the trunk's upper half, the low ones reaching furthest, so the canopy
                // comes out layered.
                double tier = (tierTurn + i * 0.618034) % 1.0;
                double sy = Math.min(lowest + tier * span + r.nextDouble() * 3.0, topY - 3.5) + 0.5;
                double want = (canopyR - blob * 0.4) * (1.0 - 0.15 * tier) - r.nextDouble() * 1.5;
                // Aimed inside the island's solid top ground that way, the leaf blob and all: the canopy reaches its
                // full radius only where the island runs that far.
                double room = extent(l, angle);
                blob = Math.min(blob, Math.max(3.5, (room - tr - 4.0) * 0.5));
                double reachOut = Math.max(tr + 4.0, Math.min(want, room - blob - 1.0));
                double rise = 4.0 + r.nextDouble() * 8.0;
                double ex = tx + Math.cos(angle) * reachOut;
                double ez = tz + Math.sin(angle) * reachOut;
                double ey = sy + rise;
                // An elbow a little over halfway out, so the branch arches up and levels off.
                double mx = tx + Math.cos(angle) * reachOut * 0.5;
                double mz = tz + Math.sin(angle) * reachOut * 0.5;
                double my = sy + rise * 0.75;
                double midR = BRANCH_ROOT + (BRANCH_TIP - BRANCH_ROOT) * 0.5;
                branch(tx, sy, tz, mx, my, mz, BRANCH_ROOT, midR);
                branch(mx, my, mz, ex, ey, ez, midR, BRANCH_TIP);
                blobs.add(new double[] {ex, ey, ez, blob});
                blobs.add(new double[] {mx, my + 1.5, mz, blob * 0.65});
                if (r.nextInt(FORK_ONE_IN) == 0) {
                    double fa = angle + (r.nextBoolean() ? 1 : -1) * (0.45 + r.nextDouble() * 0.3);
                    double fr = reachOut * (0.7 + r.nextDouble() * 0.15);
                    double forkRoom = extent(l, fa);
                    double forkBlob = Math.min(blob * 0.8, Math.max(3.0, (forkRoom - tr - 4.0) * 0.5));
                    fr = Math.max(tr + 4.0, Math.min(fr, forkRoom - forkBlob - 1.0));
                    double fx2 = tx + Math.cos(fa) * fr;
                    double fz2 = tz + Math.sin(fa) * fr;
                    double fy = my + rise * 0.4;
                    branch(mx, my, mz, fx2, fy, fz2, midR * 0.8, BRANCH_TIP);
                    blobs.add(new double[] {fx2, fy, fz2, forkBlob});
                }
            }
            double crown = Math.max(CROWN_MIN, Math.min(CROWN_MAX, canopyR * CROWN_SHARE));
            blobs.add(new double[] {tx, topY + 1.5, tz, crown});
            int lobesUp = 3 + r.nextInt(3);
            double lobeTurn = r.nextDouble() * Math.PI * 2.0;
            for (int i = 0; i < lobesUp; i++) {
                double a = lobeTurn + i * Math.PI * 2.0 / lobesUp + (r.nextDouble() - 0.5) * 0.5;
                double d = crown * (0.7 + r.nextDouble() * 0.2);
                blobs.add(new double[] {tx + Math.cos(a) * d, topY - 3.0 + r.nextDouble() * 4.0, tz + Math.sin(a) * d,
                        crown * (0.5 + r.nextDouble() * 0.15)});
            }
            long seed = SHAPE_SALT ^ LEAF_SALT ^ ((long) baseY << 40) ^ Double.doubleToLongBits(tx * 31.0 + tz);
            for (double[] b : blobs) {
                leaves(b[0], b[1], b[2], b[3], seed);
            }
        }

        /** Logs within a radius going from r0 to r1 of the segment from a to b, along its main axis. */
        private void branch(double ax, double ay, double az, double bx, double by, double bz, double r0, double r1) {
            double ux = bx - ax;
            double uy = by - ay;
            double uz = bz - az;
            double len2 = ux * ux + uy * uy + uz * uz;
            byte kind = Math.abs(uy) >= Math.max(Math.abs(ux), Math.abs(uz)) ? LOG_Y
                    : Math.abs(ux) >= Math.abs(uz) ? LOG_X : LOG_Z;
            double pad = Math.max(r0, r1) + 1;
            for (int x = (int) Math.floor(Math.min(ax, bx) - pad); x <= (int) Math.ceil(Math.max(ax, bx) + pad); x++) {
                for (int y = (int) Math.floor(Math.min(ay, by) - pad); y <= (int) Math.ceil(Math.max(ay, by) + pad); y++) {
                    for (int z = (int) Math.floor(Math.min(az, bz) - pad); z <= (int) Math.ceil(Math.max(az, bz) + pad); z++) {
                        double px = x + 0.5 - ax;
                        double py = y + 0.5 - ay;
                        double pz = z + 0.5 - az;
                        double t = len2 <= 0.0 ? 0.0 : Math.max(0.0, Math.min(1.0, (px * ux + py * uy + pz * uz) / len2));
                        double dx = px - t * ux;
                        double dy = py - t * uy;
                        double dz = pz - t * uz;
                        double radius = r0 + (r1 - r0) * t;
                        if (dx * dx + dy * dy + dz * dz <= radius * radius) {
                            long key = BlockPos.asLong(x, y, z);
                            byte had = tree.getOrDefault(key, (byte) -1);
                            if (had < 0 || had == LEAVES) {
                                tree.put(key, kind);
                            }
                        }
                    }
                }
            }
        }

        /**
         * Leaves over an ellipsoid round (bx, by, bz), a across and BLOB_FLAT of that up, within the canopy, its outer
         * shell broken by a per-block hash.
         */
        private void leaves(double bx, double by, double bz, double a, long seed) {
            double b = a * BLOB_FLAT;
            int top = Math.min(CEILING, topY + CANOPY_RISE);
            for (int x = (int) Math.floor(bx - a); x <= (int) Math.ceil(bx + a); x++) {
                for (int z = (int) Math.floor(bz - a); z <= (int) Math.ceil(bz + a); z++) {
                    double dx = (x + 0.5 - bx) / a;
                    double dz = (z + 0.5 - bz) / a;
                    double across = dx * dx + dz * dz;
                    if (across > 1.0 || Math.hypot(x + 0.5 - tx, z + 0.5 - tz) > canopyR) {
                        continue;
                    }
                    for (int y = (int) Math.floor(by - b); y <= Math.min(top, (int) Math.ceil(by + b)); y++) {
                        double dy = (y + 0.5 - by) / b;
                        double d = across + dy * dy;
                        if (d > 1.0 || d > RAGGED && Math.floorMod(WallOres.hash(seed, x, y, z), (long) RAGGED_ONE_IN) == 0) {
                            continue;
                        }
                        tree.putIfAbsent(BlockPos.asLong(x, y, z), LEAVES);
                    }
                }
            }
        }

        /**
         * Buttress roots over the first columns of each root path: a ridge of logs along the path from the ground up,
         * highest at the trunk's foot and sinking into the ground further out, three columns wide over its first half. The
         * doorway's way in is left clear.
         */
        private void buttresses(IslandLayout l) {
            int length = (int) Math.round(tr) + BUTTRESS_EXTRA;
            double rise = BUTTRESS_RISE * tr;
            for (int[] chain : pathChains) {
                int n = Math.min(length, chain.length / 2);
                for (int k = 0; k < n; k++) {
                    int x = chain[2 * k];
                    int z = chain[2 * k + 1];
                    double t = (double) k / length;
                    int h = (int) Math.round(rise * Math.pow(1.0 - t, 1.2));
                    if (h < 1) {
                        break;
                    }
                    boolean alongX = Math.abs(x + 0.5 - tx) >= Math.abs(z + 0.5 - tz);
                    byte kind = alongX ? LOG_X : LOG_Z;
                    int half = k < n / 2 ? 1 : 0;
                    for (int w = -half; w <= half; w++) {
                        int bx = alongX ? x : x + w;
                        int bz = alongX ? z + w : z;
                        int hh = h - Math.abs(w);
                        if (hh < 1 || inDoorCorridor(bx, bz)) {
                            continue;
                        }
                        int ground = altitude + (int) Math.floor(designedTop(l, bx, bz));
                        for (int y = Math.min(baseY, ground - 2); y <= ground + hh; y++) {
                            long key = BlockPos.asLong(bx, y, bz);
                            byte had = tree.getOrDefault(key, (byte) -1);
                            if (had < 0 || had == LEAVES) {
                                tree.put(key, kind);
                            }
                        }
                    }
                }
            }
        }

        /** True for columns in front of the hollow out to the end of the steps, two either side of the doorway's middle. */
        private boolean inDoorCorridor(int x, int z) {
            int along = (x - hollowX) * doorX + (z - hollowZ) * doorZ;
            int across = (x - hollowX) * doorZ + (z - hollowZ) * doorX;
            return across >= -HOLLOW_HALF && across <= HOLLOW_HALF && along >= -HOLLOW_HALF && along <= laneEnd;
        }

        /**
         * Drops the hollow's blocks, and cuts the flare away over the steps out of the doorway, so the way in is open
         * from each step up to the doorway's top.
         */
        private void carveDoorway() {
            for (int along = -HOLLOW_HALF; along <= doorEnd; along++) {
                for (int across = -HOLLOW_HALF; across <= HOLLOW_HALF; across++) {
                    int x = colX(along, across);
                    int z = colZ(along, across);
                    for (int y = floorY + 1; y <= floorY + HOLLOW; y++) {
                        if (inHollow(x, y, z)) {
                            tree.remove(BlockPos.asLong(x, y, z));
                        }
                    }
                }
            }
            for (int along = doorEnd + 1; along <= laneEnd; along++) {
                for (int across = -DOOR_HALF; across <= DOOR_HALF; across++) {
                    int x = colX(along, across);
                    int z = colZ(along, across);
                    for (int y = stepTop(x, z) + 1; y <= floorY + DOOR_H; y++) {
                        tree.remove(BlockPos.asLong(x, y, z));
                    }
                }
            }
        }

        /**
         * Drops the tree blocks off the island's solid top ground ({@link #overGround}), then every block no longer
         * joined to the trunk's base through logs and leaves, and packs the rest by chunk.
         */
        private void keepOwnAndWhole(IslandLayout l) {
            Long2ByteOpenHashMap kept = new Long2ByteOpenHashMap(tree.size());
            LongArrayFIFOQueue queue = new LongArrayFIFOQueue();
            long start = BlockPos.asLong((int) Math.floor(tx), baseY, (int) Math.floor(tz));
            if (tree.containsKey(start)) {
                kept.put(start, tree.get(start));
                queue.enqueue(start);
            }
            while (!queue.isEmpty()) {
                long p = queue.dequeueLong();
                int x = BlockPos.getX(p);
                int y = BlockPos.getY(p);
                int z = BlockPos.getZ(p);
                for (Direction d : FACES) {
                    int nx = x + d.getStepX();
                    int ny = y + d.getStepY();
                    int nz = z + d.getStepZ();
                    long n = BlockPos.asLong(nx, ny, nz);
                    if (kept.containsKey(n) || !tree.containsKey(n) || ny > CEILING) {
                        continue;
                    }
                    if (!overGround(l, nx, nz)) {
                        continue;
                    }
                    kept.put(n, tree.get(n));
                    queue.enqueue(n);
                }
            }
            long shroom = BlockPos.asLong(hollowX, floorY + HOLLOW + 1, hollowZ);
            kept.putIfAbsent(shroom, SHROOMLIGHT);
            int lowest = Integer.MAX_VALUE;
            Long2ObjectOpenHashMap<int[]> sizes = new Long2ObjectOpenHashMap<>();
            for (var e : kept.long2ByteEntrySet()) {
                long p = e.getLongKey();
                lowest = Math.min(lowest, BlockPos.getY(p));
                sizes.computeIfAbsent(com.skylore.islands.worldgen.IslandLayout.packedXZ(BlockPos.getX(p) >> 4,
                        BlockPos.getZ(p) >> 4), k -> new int[1])[0]++;
            }
            packY = lowest;
            for (var e : sizes.long2ObjectEntrySet()) {
                treeByChunk.put(e.getLongKey(), new int[e.getValue()[0]]);
                e.getValue()[0] = 0;
            }
            for (var e : kept.long2ByteEntrySet()) {
                long p = e.getLongKey();
                int x = BlockPos.getX(p);
                int y = BlockPos.getY(p);
                int z = BlockPos.getZ(p);
                long chunk = com.skylore.islands.worldgen.IslandLayout.packedXZ(x >> 4, z >> 4);
                treeByChunk.get(chunk)[sizes.get(chunk)[0]++] = pack(x, y, z, e.getByteValue());
            }
            for (int[] list : treeByChunk.values()) {
                Arrays.sort(list);
            }
            blocks = kept.size();
        }

        private static void add(Long2ObjectOpenHashMap<int[]> lists, Long2ObjectOpenHashMap<int[]> sizes, long pos,
                int kind) {
            int x = BlockPos.getX(pos);
            int y = BlockPos.getY(pos);
            int z = BlockPos.getZ(pos);
            long chunk = com.skylore.islands.worldgen.IslandLayout.packedXZ(x >> 4, z >> 4);
            int[] list = lists.get(chunk);
            int[] size = sizes.computeIfAbsent(chunk, k -> new int[1]);
            if (list == null || size[0] + 4 > list.length) {
                list = list == null ? new int[64] : Arrays.copyOf(list, list.length * 2);
                lists.put(chunk, list);
            }
            list[size[0]] = x;
            list[size[0] + 1] = y;
            list[size[0] + 2] = z;
            list[size[0] + 3] = kind;
            size[0] += 4;
        }

        private int[] boxOf() {
            int[] b = {Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE,
                    Integer.MIN_VALUE};
            for (var e : treeByChunk.long2ObjectEntrySet()) {
                int chunkX = (int) (e.getLongKey() >> 32);
                int chunkZ = (int) e.getLongKey();
                for (int packed : e.getValue()) {
                    int x = unpackX(packed, chunkX);
                    int y = unpackY(packed);
                    int z = unpackZ(packed, chunkZ);
                    b[0] = Math.min(b[0], x);
                    b[1] = Math.min(b[1], y);
                    b[2] = Math.min(b[2], z);
                    b[3] = Math.max(b[3], x);
                    b[4] = Math.max(b[4], y);
                    b[5] = Math.max(b[5], z);
                }
            }
            return b;
        }

        /**
         * The root paths: each heads out from the trunk between two others, half a spacing off the doorway, and wanders a
         * little, as a chain of columns each beside the last, from the trunk's flared foot until the next column is off
         * the island.
         */
        private int[][] buildPaths(IslandLayout l, SplittableRandom r, double doorAngle) {
            int count = PATHS_MIN + r.nextInt(PATHS_SPREAD);
            double spacing = Math.PI * 2.0 / count;
            int[][] chains = new int[count][];
            Long2ObjectOpenHashMap<int[]> sizes = new Long2ObjectOpenHashMap<>();
            for (int i = 0; i < count; i++) {
                double heading = doorAngle + spacing * (i + 0.5) + (r.nextDouble() - 0.5) * 0.4 * spacing;
                double wave = 6.0 + r.nextDouble() * 5.0;
                double phase = r.nextDouble() * Math.PI * 2.0;
                List<Long> chain = new ArrayList<>();
                double px = tx;
                double pz = tz;
                int lastX = (int) Math.floor(px);
                int lastZ = (int) Math.floor(pz);
                boolean open = true;
                // Steps shorter than a block, along a heading that wanders: no step crosses more than one column each way.
                for (double s = 0.0; open && s < 4000.0; s += STEP) {
                    double a = heading + PATH_WANDER * Math.sin(s / wave + phase);
                    px += STEP * Math.cos(a);
                    pz += STEP * Math.sin(a);
                    int x = (int) Math.floor(px);
                    int z = (int) Math.floor(pz);
                    if (x == lastX && z == lastZ) {
                        continue;
                    }
                    if (x != lastX && z != lastZ) {
                        // A diagonal move goes through a side column first, so the chain stays joined edge to edge.
                        boolean viaX = !inFootprint(x, lastZ) || inFootprint(lastX, z);
                        open = step(l, chain, viaX ? x : lastX, viaX ? lastZ : z);
                    }
                    if (open) {
                        open = step(l, chain, x, z);
                    }
                    lastX = x;
                    lastZ = z;
                }
                int[] cols = new int[chain.size() * 2];
                for (int k = 0; k < chain.size(); k++) {
                    long c = chain.get(k);
                    cols[2 * k] = (int) (c >> 32);
                    cols[2 * k + 1] = (int) c;
                    byte flags = PATH;
                    if (k >= OUTER_SHARE * chain.size()) {
                        flags |= OUTER;
                    }
                    if (inDoorLane(cols[2 * k], cols[2 * k + 1])) {
                        flags |= NO_TOP_ROOT;
                    }
                    long key = com.skylore.islands.worldgen.IslandLayout.packedXZ(cols[2 * k], cols[2 * k + 1]);
                    if (!paths.containsKey(key)) {
                        paths.put(key, flags);
                        add(pathsByChunk, sizes, BlockPos.asLong(cols[2 * k], 0, cols[2 * k + 1]), 0);
                    }
                }
                chains[i] = cols;
            }
            for (var e : pathsByChunk.long2ObjectEntrySet()) {
                e.setValue(Arrays.copyOf(e.getValue(), sizes.get(e.getLongKey())[0]));
            }
            return chains;
        }

        /**
         * Adds column (x, z) to the chain, unless the chain has yet to leave the trunk's foot and the column is under it;
         * false once the column is off the island. The foot is lobed, so a path that has left it may cross a lobe again,
         * and keeps those columns to stay joined.
         */
        private boolean step(IslandLayout l, List<Long> chain, int x, int z) {
            if (chain.isEmpty() && inFootprint(x, z)) {
                return true;
            }
            if (!HoneycombIsland.ownColumn(l, x, z)) {
                return false;
            }
            chain.add((long) x << 32 | (z & 0xFFFFFFFFL));
            return true;
        }

        /** True for the columns straight out in front of the doorway, out to the lane's end. */
        boolean inDoorLane(int x, int z) {
            int along = (x - hollowX) * doorX + (z - hollowZ) * doorZ;
            int across = (x - hollowX) * doorZ + (z - hollowZ) * doorX;
            return across >= -DOOR_HALF && across <= DOOR_HALF && along > doorEnd && along <= laneEnd;
        }

        /** The top of the step in front of the doorway at column (x, z): one under the floor per column out. */
        int stepTop(int x, int z) {
            if (!inDoorLane(x, z)) {
                return Integer.MIN_VALUE;
            }
            int along = (x - hollowX) * doorX + (z - hollowZ) * doorZ;
            return floorY - (along - doorEnd);
        }
    }

    /** The canopy's radius on an island of this base radius. */
    static double canopyRadius(int baseRadius) {
        return Math.min(CANOPY_MAX, CANOPY_SHARE * baseRadius);
    }

    /**
     * The shapes, shared by every thread. A shape depends on the layout, the island outlines and the terrain density on
     * its own columns. It is kept across other config changes, such as a type's chance: the density there can change
     * with a neighbour's type only where that neighbour's body overlaps the island, so a live chance change can leave a
     * leaf or two over a cave there, never over the void.
     */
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

    /**
     * True where no carver may cut on rooted island {@code l}, CARVER_PAD round each of these:
     * <ul>
     *   <li>the hollow and its doorway, from under the trunk's foot up to the light over the hollow;</li>
     *   <li>the stair lane out from the doorway to where it meets the ground, from the lowest ground under and round it
     *   up past the doorway's top.</li>
     * </ul>
     * A carver cave there would open the hollow's floor or doorway into the dark, or cut the ground from under the stair,
     * the only way in.
     */
    static boolean keepsCarversOut(IslandLayout l, int x, int y, int z) {
        Shape s = shape(l);
        int along = (x - s.hollowX) * s.doorX + (z - s.hollowZ) * s.doorZ;
        int across = (x - s.hollowX) * s.doorZ + (z - s.hollowZ) * s.doorX;
        if (along < -HOLLOW_HALF - CARVER_PAD || along > s.laneEnd + CARVER_PAD) {
            return false;
        }
        if (along <= s.doorEnd + CARVER_PAD && across >= -HOLLOW_HALF - CARVER_PAD && across <= HOLLOW_HALF + CARVER_PAD
                && y >= Math.min(s.baseY, s.floorY) - CARVER_PAD && y <= s.floorY + HOLLOW + 1 + CARVER_PAD) {
            return true;
        }
        return along > s.doorEnd && across >= -DOOR_HALF - CARVER_PAD && across <= DOOR_HALF + CARVER_PAD
                && y >= s.laneGroundY - CARVER_PAD && y <= s.floorY + DOOR_H + CARVER_PAD;
    }

    /** Carvers are kept this many blocks clear of the hollow, its doorway, the stair lane and the ground under them. */
    static final int CARVER_PAD = 3;

    /** Drops every shared shape, so the next ask builds again (test hook). */
    static void forgetShapes() {
        SHARED.forget();
    }

    /** The designed top thickness at column (x, z): the plain top with plain steps, under the world top. */
    static double designedTop(IslandLayout l, int x, int z) {
        return Math.min(SpireIsland.plainTopAt(l, x, z), CEILING - l.altitude);
    }

    // ---- terrain ---------------------------------------------------------------------------------------------

    /** Top thickness of a rooted island at block column (x, z): the plain top with plain steps, under the world top. */
    static double top(IslandLayout l, double smoothHoriz, double macroNoise, double topSurfaceNoise, int x, int z) {
        return Math.min(SpireIsland.plainTop(l, smoothHoriz, macroNoise, topSurfaceNoise, x, z), CEILING - l.altitude);
    }

    // ---- the tree --------------------------------------------------------------------------------------------

    /** The woods a tree may be made of: logs, and the leaves that go with them. */
    private static final int WOOD_KINDS = 4;

    private static final class Woods {
        static final Block[] LOGS = {Blocks.OAK_LOG, Blocks.DARK_OAK_LOG, Blocks.SPRUCE_LOG, Blocks.JUNGLE_LOG};
        static final Block[] LEAVES = {Blocks.OAK_LEAVES, Blocks.DARK_OAK_LEAVES, Blocks.SPRUCE_LEAVES,
                Blocks.JUNGLE_LEAVES};
    }

    /** The block of tree kind {@code kind} for island {@code l}: a log along its axis, leaves that never decay, the light. */
    public static BlockState stateFor(IslandLayout l, int kind) {
        int wood = shape(l).wood;
        return switch (kind) {
            case LOG_Y -> Woods.LOGS[wood].defaultBlockState().setValue(RotatedPillarBlock.AXIS, Direction.Axis.Y);
            case LOG_X -> Woods.LOGS[wood].defaultBlockState().setValue(RotatedPillarBlock.AXIS, Direction.Axis.X);
            case LOG_Z -> Woods.LOGS[wood].defaultBlockState().setValue(RotatedPillarBlock.AXIS, Direction.Axis.Z);
            case LEAVES -> Woods.LEAVES[wood].defaultBlockState().setValue(LeavesBlock.PERSISTENT, true)
                    .setValue(LeavesBlock.DISTANCE, 1);
            default -> Blocks.SHROOMLIGHT.defaultBlockState();
        };
    }

    /** The tree's block at (x, y, z) (a log, leaves or the hollow's light), or null. */
    public static BlockState treeBlock(IslandLayout l, int x, int y, int z) {
        int kind = shape(l).kindAt(x, y, z);
        return kind < 0 ? null : stateFor(l, kind);
    }

    /** The tree's blocks inside chunk (chunkX, chunkZ) as x, y, z, kind, the hollow left open. */
    public static int[] treeInChunk(IslandLayout l, int chunkX, int chunkZ) {
        Shape s = shape(l);
        int[] list = s.treeByChunk.get(com.skylore.islands.worldgen.IslandLayout.packedXZ(chunkX, chunkZ));
        if (list == null) {
            return new int[0];
        }
        int[] out = new int[list.length * 4];
        int n = 0;
        for (int packed : list) {
            int x = s.unpackX(packed, chunkX);
            int y = s.unpackY(packed);
            int z = s.unpackZ(packed, chunkZ);
            if (!s.isShroomlight(x, y, z) && s.inHollow(x, y, z)) {
                continue;
            }
            out[n] = x;
            out[n + 1] = y;
            out[n + 2] = z;
            out[n + 3] = s.isShroomlight(x, y, z) ? SHROOMLIGHT : packed & 7;
            n += 4;
        }
        return Arrays.copyOf(out, n);
    }

    /** The tree's bounds: min x, y, z, then max x, y, z, every block included. */
    public static int[] treeBox(IslandLayout l) {
        return shape(l).box.clone();
    }

    /** The canopy's radius in blocks round the trunk: at most 48 and 0.7 of the island's radius. */
    public static double canopyRadius(IslandLayout l) {
        return shape(l).canopyR;
    }

    /**
     * Trunk: centre x, centre z (on a column's centre or corner), radius, base block y, top block y, and the first block
     * over the highest ground round it.
     */
    static double[] trunk(IslandLayout l) {
        Shape s = shape(l);
        return new double[] {s.tx, s.tz, s.tr, s.baseY, s.topY, s.surfaceY};
    }

    /** True when block column (x, z) is under the trunk's flared foot. */
    static boolean inFootprint(IslandLayout l, int x, int z) {
        return shape(l).inFootprint(x, z);
    }

    /**
     * True when block (x, y, z) lies within reach of the canopy and no deeper than UNDER_CANOPY_DEPTH under the designed
     * top, where no other tree or vegetation is placed.
     */
    public static boolean underCanopy(IslandLayout l, int x, int y, int z) {
        return underCanopy(l, x, z) && y >= l.altitude + designedTop(l, x, z) - UNDER_CANOPY_DEPTH;
    }

    /**
     * True when block (x, y, z), on a column past the island's outline, could reach the tree: within UNDER_CANOPY_PAD of
     * a column holding a tree block, from TALL_TREE under the lowest leaf up to the tree's top. No other tree or
     * vegetation is placed there.
     */
    public static boolean reachesTree(IslandLayout l, int x, int y, int z) {
        Shape s = shape(l);
        return y >= s.lowLeafY - TALL_TREE && y <= s.box[4] && s.nearTree(x, z);
    }

    /**
     * True when block column (x, z) lies within reach of the canopy, where no spring or lava lake is placed at any height,
     * and, on the island's own columns, no tree or vegetation near the top.
     */
    public static boolean underCanopy(IslandLayout l, int x, int z) {
        Shape s = shape(l);
        double reach = s.canopyR + UNDER_CANOPY_PAD;
        double dx = x + 0.5 - s.tx;
        double dz = z + 0.5 - s.tz;
        return dx * dx + dz * dz <= reach * reach;
    }

    /** Where the cache goes: x, the hollow's floor block, z, at the back of the hollow. */
    public static int[] hollowFloor(IslandLayout l) {
        Shape s = shape(l);
        return new int[] {s.hollowX - HOLLOW_HALF * s.doorX, s.floorY, s.hollowZ - HOLLOW_HALF * s.doorZ};
    }

    /** True when (x, y, z) is open air in the hollow or its doorway. */
    public static boolean inHollow(IslandLayout l, int x, int y, int z) {
        return shape(l).inHollow(x, y, z);
    }

    /**
     * The highest block the steps up to the doorway fill at column (x, z), over the ground there: Integer.MIN_VALUE off
     * the lane in front of the doorway.
     */
    public static int stepTop(IslandLayout l, int x, int z) {
        return shape(l).stepTop(x, z);
    }

    /** The columns of the lane in front of the doorway, where steps may go, as x, z pairs. */
    public static int[] stepColumns(IslandLayout l) {
        Shape s = shape(l);
        int[] out = new int[(2 * DOOR_HALF + 1) * (s.laneEnd - s.doorEnd) * 2];
        int n = 0;
        for (int along = s.doorEnd + 1; along <= s.laneEnd; along++) {
            for (int across = -DOOR_HALF; across <= DOOR_HALF; across++) {
                out[n++] = s.hollowX + along * s.doorX + across * s.doorZ;
                out[n++] = s.hollowZ + along * s.doorZ + across * s.doorX;
            }
        }
        return out;
    }

    /** How many open blocks the hollow and its doorway hold. */
    static int hollowSize(IslandLayout l) {
        int wide = 2 * HOLLOW_HALF + 1;
        return wide * wide * HOLLOW + (2 * DOOR_HALF + 1) * (shape(l).doorEnd - HOLLOW_HALF) * DOOR_H;
    }

    /** The open blocks of the hollow and its doorway, as x, y, z. */
    public static int[] hollowBlocks(IslandLayout l) {
        Shape s = shape(l);
        int[] out = new int[hollowSize(l) * 3];
        int n = 0;
        for (int along = -HOLLOW_HALF; along <= s.doorEnd; along++) {
            for (int across = -HOLLOW_HALF; across <= HOLLOW_HALF; across++) {
                for (int y = s.floorY + 1; y <= s.floorY + HOLLOW; y++) {
                    int x = s.hollowX + along * s.doorX + across * s.doorZ;
                    int z = s.hollowZ + along * s.doorZ + across * s.doorX;
                    if (s.inHollow(x, y, z)) {
                        out[n++] = x;
                        out[n++] = y;
                        out[n++] = z;
                    }
                }
            }
        }
        return out;
    }

    /** The step out through the hollow's doorway: x and z, one of them 0. */
    static int[] doorStep(IslandLayout l) {
        Shape s = shape(l);
        return new int[] {s.doorX, s.doorZ};
    }

    /**
     * True when the tree may take a block holding {@code there}: air, a snow layer, leaves, or a plant of any mod, told by
     * what it is rather than by name (a bush, a replaceable block, or a block with nothing to stand on). Never fluid, a
     * block holding contents, or a block with a body, such as ground, a log or another mod's solid block.
     */
    public static boolean treeReplaces(BlockState there) {
        if (there.isAir() || there.is(Blocks.SNOW)) {
            return true;
        }
        if (!there.getFluidState().isEmpty() || there.hasBlockEntity()) {
            return false;
        }
        Block block = there.getBlock();
        return block instanceof LeavesBlock || there.is(BlockTags.LEAVES) || block instanceof BushBlock
                || there.canBeReplaced() || there.getCollisionShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO).isEmpty();
    }

    // ---- roots -----------------------------------------------------------------------------------------------

    /** True when block column (x, z) is on a root path. */
    public static boolean rootPathAt(IslandLayout l, int x, int z) {
        return shape(l).paths.containsKey(com.skylore.islands.worldgen.IslandLayout.packedXZ(x, z));
    }

    /** Each root path's columns in order from the trunk out, as x, z pairs. */
    static int[][] rootPaths(IslandLayout l) {
        return shape(l).pathChains;
    }

    /** True when a path column carries a mangrove root on its top block (all but those in front of the doorway). */
    public static boolean rootOnTop(IslandLayout l, int x, int z) {
        byte flags = shape(l).paths.get(com.skylore.islands.worldgen.IslandLayout.packedXZ(x, z));
        return (flags & PATH) != 0 && (flags & NO_TOP_ROOT) == 0;
    }

    /** The path columns inside chunk (chunkX, chunkZ), as x, 0, z, 0. */
    public static int[] pathsInChunk(IslandLayout l, int chunkX, int chunkZ) {
        int[] list = shape(l).pathsByChunk.get(com.skylore.islands.worldgen.IslandLayout.packedXZ(chunkX, chunkZ));
        return list == null ? new int[0] : list;
    }

    /**
     * The length of the strand hanging from block column (x, z)'s lowest block: 0 for most columns, else STRAND_MIN to
     * STRAND_MIN + STRAND_SPREAD - 1. Strands hang from one column in STRAND_ONE_IN under the canopy and along the paths.
     */
    public static int strandLength(IslandLayout l, int x, int z) {
        Shape s = shape(l);
        long h = mix(l.cellHash ^ STRAND_SALT ^ com.skylore.islands.worldgen.IslandLayout.packedXZ(x, z) * 0x9E3779B97F4A7C15L);
        if (Math.floorMod(h, (long) STRAND_ONE_IN) != 0) {
            return 0;
        }
        double dx = x + 0.5 - s.tx;
        double dz = z + 0.5 - s.tz;
        if (dx * dx + dz * dz > s.canopyR * s.canopyR
                && !s.paths.containsKey(com.skylore.islands.worldgen.IslandLayout.packedXZ(x, z))) {
            return 0;
        }
        if (!HoneycombIsland.ownColumn(l, x, z)) {
            return 0;
        }
        return STRAND_MIN + (int) Math.floorMod(h >>> 20, (long) STRAND_SPREAD);
    }

    /** Mangrove roots under a path column in its outer quarter, so the path runs over the rim and on under it: 1 to 3, else 0. */
    public static int rimRoots(IslandLayout l, int x, int z) {
        byte flags = shape(l).paths.get(com.skylore.islands.worldgen.IslandLayout.packedXZ(x, z));
        if ((flags & OUTER) == 0) {
            return 0;
        }
        long h = mix(l.cellHash ^ STRAND_SALT ^ com.skylore.islands.worldgen.IslandLayout.packedXZ(x, z));
        return RIM_ROOTS_MIN + (int) Math.floorMod(h, 3L);
    }

    /**
     * The lowest block of the roots hanging under column (x, z) from its lowest block at {@code lowestY}: a strand, else
     * the rim roots, kept over the bottom of the island's band and the world's floor. Returns {@code lowestY} when
     * nothing hangs there.
     */
    public static int rootsBottom(IslandLayout l, int x, int z, int lowestY, int worldMinY) {
        int strand = strandLength(l, x, z);
        int n = strand > 0 ? strand : rimRoots(l, x, z);
        if (n == 0) {
            return lowestY;
        }
        int floor = Math.max(l.altitude - com.skylore.islands.worldgen.IslandLayout.Y_PAD_BELOW + BAND_SPARE, worldMinY + 1);
        return Math.min(lowestY, Math.max(lowestY - n, floor));
    }

    /** The trunk's and the canopy's columns as a square: min x, min z, max x, max z, for finding strand columns. */
    public static int[] canopySquare(IslandLayout l) {
        Shape s = shape(l);
        return new int[] {(int) Math.floor(s.tx - s.canopyR), (int) Math.floor(s.tz - s.canopyR),
                (int) Math.ceil(s.tx + s.canopyR), (int) Math.ceil(s.tz + s.canopyR)};
    }

    // ---- paint -----------------------------------------------------------------------------------------------

    /**
     * The top layers round the tree: moss and rooted dirt under the canopy, thinning out towards its edge, and rooted dirt
     * on the root paths. {@code depth} 0 is the top block; null leaves the block as it is.
     */
    public static BlockState blockFor(IslandLayout l, int x, int y, int z, int depth) {
        Shape s = shape(l);
        if (s.paths.containsKey(com.skylore.islands.worldgen.IslandLayout.packedXZ(x, z))) {
            return Blocks.ROOTED_DIRT.defaultBlockState();
        }
        double dx = x + 0.5 - s.tx;
        double dz = z + 0.5 - s.tz;
        double d = Math.sqrt(dx * dx + dz * dz);
        if (d > s.canopyR) {
            return null;
        }
        int roll = (int) Math.floorMod(WallOres.hash(l.cellHash ^ PAINT_SALT, x, 0, z), 100L);
        if (depth > 0) {
            return roll < ROOTED_DIRT_SHARE * 2 ? Blocks.ROOTED_DIRT.defaultBlockState() : null;
        }
        double t = Math.max(0.0, (d - s.tr) / Math.max(1.0, s.canopyR - s.tr));
        int moss = (int) Math.round(MOSS_AT_TRUNK + (MOSS_AT_EDGE - MOSS_AT_TRUNK) * t);
        if (roll < moss) {
            return Blocks.MOSS_BLOCK.defaultBlockState();
        }
        if (roll < moss + ROOTED_DIRT_SHARE) {
            return Blocks.ROOTED_DIRT.defaultBlockState();
        }
        return null;
    }

    private static long mix(long h) {
        h *= 0xC2B2AE3D27D4EB4FL;
        h ^= h >>> 33;
        h *= 0xFF51AFD7ED558CCDL;
        return h ^ h >>> 33;
    }
}
