package com.skylore.islands.worldgen;

import com.skylore.islands.worldgen.density.CellularIslandDensityFunction.IslandLayout;
import it.unimi.dsi.fastutil.longs.Long2ByteOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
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

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.SplittableRandom;

/**
 * Rooted islands: a giant tree crowns an ordinary island (the plain top with plain steps), its roots run over the
 * ground to the rim and hang in long strands under the island, and a hollow at the foot of its trunk holds a cache.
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
    /** The trunk rises MIN_TRUNK to MIN_TRUNK + TRUNK_SPREAD - 1 blocks over its base. */
    static final int MIN_TRUNK = 30;
    private static final int TRUNK_SPREAD = 21;
    /** The canopy rises at most this far over the trunk's top block. */
    static final int CANOPY_RISE = 10;
    /** The trunk's base sits this far under the lowest designed top round it, so it is buried in the ground. */
    private static final int BASE_SINK = 2;
    /** Canopy radius: CANOPY_SHARE of the island's radius, at most CANOPY_MAX. */
    private static final double CANOPY_MAX = 22.0;
    private static final double CANOPY_SHARE = 0.4;
    /** Branches: BRANCHES_MIN to BRANCHES_MIN + BRANCHES_SPREAD - 1, from the trunk's upper third. */
    private static final int BRANCHES_MIN = 4;
    private static final int BRANCHES_SPREAD = 4;
    /** A branch's leaf blob is BLOB_MIN to BLOB_MIN + 1.5 blocks in radius across (5 to 8 across). */
    private static final double BLOB_MIN = 2.5;
    /** Leaf blobs are this much as high as they are wide. */
    private static final double BLOB_FLAT = 0.6;
    /** Branch radius at the trunk and at its end: thick enough that every branch is all of a piece. */
    private static final double BRANCH_ROOT = 1.4;
    private static final double BRANCH_TIP = 1.0;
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
    /** The hollow is HOLLOW blocks wide, deep and high. */
    static final int HOLLOW = 3;
    /**
     * Columns this far out in front of the doorway carry no root on top, so the way in stays clear; where the ground
     * there falls away from the hollow's floor, mangrove roots make steps up to it, one block each.
     */
    private static final int DOOR_LANE = 6;
    /**
     * Placed trees and vegetation are kept off columns within this far past the canopy radius: past the foliage of any
     * vanilla tree (a dark oak's or a fancy oak's reaches 5 from its trunk) and most modded ones, so no other tree's
     * leaves meet ours and the canopy's edge comes out the same whatever order the chunks are decorated in. Springs and
     * lava lakes are kept off the same reach, so no fire or water gets into the tree.
     */
    static final int UNDER_CANOPY_PAD = 8;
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

    private RootedIsland() {
    }

    /** True when the island sits low enough for the shortest tree's canopy to stay under the world top. */
    public static boolean fits(IslandLayout l) {
        return l.altitude + IslandSurface.plainIslandHeight(l) + NOISE_MARGIN - BASE_SINK + MIN_TRUNK + CANOPY_RISE
                <= CEILING;
    }

    // ---- shape -----------------------------------------------------------------------------------------------

    /** The tree, the hollow and the root paths, worked out once per island. Never written after. */
    static final class Shape {
        final int altitude;
        /** The trunk: columns whose centres lie within tr of (tx, tz), logs from baseY up to topY. */
        final double tx;
        final double tz;
        final double tr;
        final int baseY;
        final int topY;
        final double canopyR;
        final int wood;
        /** The hollow: its centre column, the step out through its doorway, and its floor block. */
        final int hollowX;
        final int hollowZ;
        final int doorX;
        final int doorZ;
        final int floorY;
        /** Tree blocks by block position, then by chunk as x, y, z, kind. */
        final Long2ByteOpenHashMap tree = new Long2ByteOpenHashMap();
        final Long2ObjectOpenHashMap<int[]> treeByChunk = new Long2ObjectOpenHashMap<>();
        final int[] box;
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
            // Five across round a column's centre, or six across round a column's corner.
            boolean wide = r.nextBoolean();
            tx = wide ? cx : cx + 0.5;
            tz = wide ? cz : cz + 0.5;
            tr = wide ? 3.0 : 2.5;
            canopyR = canopyRadius(l.baseRadius);
            wood = r.nextInt(WOOD_KINDS);

            double lowest = Double.MAX_VALUE;
            for (int x = cx - 3; x <= cx + 3; x++) {
                for (int z = cz - 3; z <= cz + 3; z++) {
                    if (inTrunk(x, z)) {
                        lowest = Math.min(lowest, designedTop(l, x, z));
                    }
                }
            }
            baseY = altitude + (int) Math.floor(lowest) - BASE_SINK;
            int room = Math.min(CEILING, altitude + com.skylore.islands.worldgen.IslandLayout.Y_PAD_ABOVE) - CANOPY_RISE
                    - baseY + 1;
            topY = baseY + Math.min(MIN_TRUNK + r.nextInt(TRUNK_SPREAD), room) - 1;

            // The doorway faces one of the four sides; the hollow's centre sits so the wall it opens through is one thick.
            int side = r.nextInt(4);
            doorX = side == 0 ? 1 : side == 2 ? -1 : 0;
            doorZ = side == 1 ? 1 : side == 3 ? -1 : 0;
            hollowX = cx - (wide && doorX < 0 ? 1 : 0);
            hollowZ = cz - (wide && doorZ < 0 ? 1 : 0);
            floorY = hollowFloorY(l);

            double doorAngle = Math.atan2(doorZ, doorX);
            buildTree(l, r);
            box = boxOf();
            pathChains = buildPaths(l, r, doorAngle);
        }

        boolean inTrunk(int x, int z) {
            double dx = x + 0.5 - tx;
            double dz = z + 0.5 - tz;
            return dx * dx + dz * dz <= tr * tr;
        }

        /**
         * The hollow's floor block: over the highest designed ground in the hollow, its doorway and just outside, a block
         * up for the terrain's interpolation, which can stand a block over the designed top.
         */
        private int hollowFloorY(IslandLayout l) {
            int highest = Integer.MIN_VALUE;
            int lx = doorZ;
            int lz = doorX;
            for (int k = -1; k <= 3; k++) {
                for (int j = -1; j <= 1; j++) {
                    int x = hollowX + k * doorX + j * lx;
                    int z = hollowZ + k * doorZ + j * lz;
                    highest = Math.max(highest, (int) Math.ceil(altitude + designedTop(l, x, z)));
                }
            }
            return highest;
        }

        /** True when (x, y, z) is open air in the hollow or its doorway. */
        boolean inHollow(int x, int y, int z) {
            if (y <= floorY || y > floorY + HOLLOW) {
                return false;
            }
            int along = (x - hollowX) * doorX + (z - hollowZ) * doorZ;
            int across = (x - hollowX) * doorZ + (z - hollowZ) * doorX;
            return across >= -1 && across <= 1 && along >= -1 && along <= 2;
        }

        boolean isShroomlight(int x, int y, int z) {
            return x == hollowX && z == hollowZ && y == floorY + HOLLOW + 1;
        }

        /** The kind of tree block at (x, y, z), or -1 for none. */
        int kindAt(int x, int y, int z) {
            if (isShroomlight(x, y, z)) {
                return SHROOMLIGHT;
            }
            if (inHollow(x, y, z)) {
                return -1;
            }
            return tree.getOrDefault(BlockPos.asLong(x, y, z), (byte) -1);
        }

        private void buildTree(IslandLayout l, SplittableRandom r) {
            int height = topY - baseY + 1;
            for (int x = (int) Math.floor(tx - tr); x <= (int) Math.ceil(tx + tr); x++) {
                for (int z = (int) Math.floor(tz - tr); z <= (int) Math.ceil(tz + tr); z++) {
                    if (inTrunk(x, z)) {
                        for (int y = baseY; y <= topY; y++) {
                            tree.put(BlockPos.asLong(x, y, z), LOG_Y);
                        }
                    }
                }
            }
            int branches = BRANCHES_MIN + r.nextInt(BRANCHES_SPREAD);
            double turn = r.nextDouble() * Math.PI * 2.0;
            double spacing = Math.PI * 2.0 / branches;
            List<double[]> blobs = new ArrayList<>();
            for (int i = 0; i < branches; i++) {
                double angle = turn + i * spacing + (r.nextDouble() - 0.5) * 0.6 * spacing;
                double blob = BLOB_MIN + r.nextDouble() * 1.5;
                double reach = Math.max(tr + 4.0, canopyR - blob - r.nextDouble() * 2.5);
                int third = height / 3;
                double sy = baseY + height - third + r.nextInt(Math.max(1, third - 3)) + 0.5;
                sy = Math.min(sy, topY - 1.5);
                double rise = 2.0 + r.nextDouble() * 5.0;
                double ex = tx + Math.cos(angle) * reach;
                double ez = tz + Math.sin(angle) * reach;
                double ey = sy + rise;
                // An elbow a little over halfway out, so the branch arches up and levels off.
                double mx = tx + Math.cos(angle) * reach * 0.55;
                double mz = tz + Math.sin(angle) * reach * 0.55;
                double my = sy + rise * 0.8;
                double midR = BRANCH_ROOT + (BRANCH_TIP - BRANCH_ROOT) * 0.55;
                branch(tx, sy, tz, mx, my, mz, BRANCH_ROOT, midR);
                branch(mx, my, mz, ex, ey, ez, midR, BRANCH_TIP);
                blobs.add(new double[] {ex, ey, ez, blob});
                blobs.add(new double[] {mx, my + 1.0, mz, Math.max(2.0, blob * 0.6)});
            }
            double crown = Math.max(4.0, Math.min(7.0, canopyR * 0.35));
            blobs.add(new double[] {tx, topY + 1.5, tz, crown});
            for (double[] b : blobs) {
                leaves(b[0], b[1], b[2], b[3]);
            }
            keepOwnAndWhole(l);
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

        /** Leaves over an ellipsoid round (bx, by, bz), a across and BLOB_FLAT of that up, within the canopy. */
        private void leaves(double bx, double by, double bz, double a) {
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
                        if (across + dy * dy <= 1.0) {
                            tree.putIfAbsent(BlockPos.asLong(x, y, z), LEAVES);
                        }
                    }
                }
            }
        }

        /**
         * Drops the tree blocks off the island's own columns, then every block no longer joined to the trunk's base
         * through logs and leaves, and lists the rest by chunk.
         */
        private void keepOwnAndWhole(IslandLayout l) {
            Long2ByteOpenHashMap own = new Long2ByteOpenHashMap();
            Long2ByteOpenHashMap kept = new Long2ByteOpenHashMap();
            ArrayDeque<Long> queue = new ArrayDeque<>();
            long start = BlockPos.asLong((int) Math.floor(tx), baseY, (int) Math.floor(tz));
            if (tree.containsKey(start)) {
                kept.put(start, tree.get(start));
                queue.add(start);
            }
            while (!queue.isEmpty()) {
                long p = queue.poll();
                int x = BlockPos.getX(p);
                int y = BlockPos.getY(p);
                int z = BlockPos.getZ(p);
                for (Direction d : Direction.values()) {
                    int nx = x + d.getStepX();
                    int ny = y + d.getStepY();
                    int nz = z + d.getStepZ();
                    long n = BlockPos.asLong(nx, ny, nz);
                    if (kept.containsKey(n) || !tree.containsKey(n) || ny > CEILING) {
                        continue;
                    }
                    long col = com.skylore.islands.worldgen.IslandLayout.packedXZ(nx, nz);
                    byte o = own.get(col);
                    if (o == 0) {
                        o = (byte) (HoneycombIsland.ownColumn(l, nx, nz) ? 1 : 2);
                        own.put(col, o);
                    }
                    if (o != 1) {
                        continue;
                    }
                    kept.put(n, tree.get(n));
                    queue.add(n);
                }
            }
            tree.clear();
            tree.putAll(kept);
            Long2ObjectOpenHashMap<int[]> lists = new Long2ObjectOpenHashMap<>();
            Long2ObjectOpenHashMap<int[]> sizes = new Long2ObjectOpenHashMap<>();
            for (var e : tree.long2ByteEntrySet()) {
                add(lists, sizes, e.getLongKey(), e.getByteValue());
            }
            int sx = hollowX;
            int sy = floorY + HOLLOW + 1;
            int sz = hollowZ;
            long shroom = BlockPos.asLong(sx, sy, sz);
            if (!tree.containsKey(shroom)) {
                add(lists, sizes, shroom, SHROOMLIGHT);
            }
            for (var e : lists.long2ObjectEntrySet()) {
                treeByChunk.put(e.getLongKey(), Arrays.copyOf(e.getValue(), sizes.get(e.getLongKey())[0]));
            }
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
            for (int[] list : treeByChunk.values()) {
                for (int i = 0; i < list.length; i += 4) {
                    b[0] = Math.min(b[0], list[i]);
                    b[1] = Math.min(b[1], list[i + 1]);
                    b[2] = Math.min(b[2], list[i + 2]);
                    b[3] = Math.max(b[3], list[i]);
                    b[4] = Math.max(b[4], list[i + 1]);
                    b[5] = Math.max(b[5], list[i + 2]);
                }
            }
            return b;
        }

        /**
         * The root paths: each heads out from the trunk between two others, half a spacing off the doorway, and wanders a
         * little, as a chain of columns each beside the last, until the next column is off the island.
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
                        boolean viaX = !inTrunk(x, lastZ) || inTrunk(lastX, z);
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

        /** Adds column (x, z) to the chain unless it is the trunk's; false once the column is off the island. */
        private boolean step(IslandLayout l, List<Long> chain, int x, int z) {
            if (inTrunk(x, z)) {
                return true;
            }
            if (!HoneycombIsland.ownColumn(l, x, z)) {
                return false;
            }
            chain.add((long) x << 32 | (z & 0xFFFFFFFFL));
            return true;
        }

        /** True for the columns straight out in front of the doorway, DOOR_LANE deep. */
        boolean inDoorLane(int x, int z) {
            int along = (x - hollowX) * doorX + (z - hollowZ) * doorZ;
            int across = (x - hollowX) * doorZ + (z - hollowZ) * doorX;
            return across >= -1 && across <= 1 && along >= 3 && along <= 2 + DOOR_LANE;
        }

        /** The top of the step in front of the doorway at column (x, z): one under the floor per column out. */
        int stepTop(int x, int z) {
            if (!inDoorLane(x, z)) {
                return Integer.MIN_VALUE;
            }
            int along = (x - hollowX) * doorX + (z - hollowZ) * doorZ;
            return floorY - (along - 2);
        }
    }

    /** The canopy's radius on an island of this base radius. */
    static double canopyRadius(int baseRadius) {
        return Math.min(CANOPY_MAX, CANOPY_SHARE * baseRadius);
    }

    /**
     * The shapes, shared by every thread. A shape depends on the layout and the island outlines only, so it is kept
     * across other config changes, such as a type's chance.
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
     * True where no carver may cut on rooted island {@code l}: round the hollow and its doorway, from under the trunk's
     * foot up to the light over the hollow. A carver cave there would open the hollow's floor or doorway into the dark.
     */
    static boolean keepsCarversOut(IslandLayout l, int x, int y, int z) {
        Shape s = shape(l);
        if (y < Math.min(s.baseY, s.floorY) - CARVER_PAD || y > s.floorY + HOLLOW + 1) {
            return false;
        }
        int along = (x - s.hollowX) * s.doorX + (z - s.hollowZ) * s.doorZ;
        int across = (x - s.hollowX) * s.doorZ + (z - s.hollowZ) * s.doorX;
        return across >= -1 - CARVER_PAD && across <= 1 + CARVER_PAD && along >= -1 - CARVER_PAD && along <= 2 + CARVER_PAD;
    }

    /** Carvers are kept this many blocks clear of the hollow, its doorway and the trunk's foot under them. */
    private static final int CARVER_PAD = 3;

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
        int[] out = new int[list.length];
        int n = 0;
        for (int i = 0; i < list.length; i += 4) {
            if (s.kindAt(list[i], list[i + 1], list[i + 2]) < 0) {
                continue;
            }
            out[n] = list[i];
            out[n + 1] = list[i + 1];
            out[n + 2] = list[i + 2];
            out[n + 3] = s.isShroomlight(list[i], list[i + 1], list[i + 2]) ? SHROOMLIGHT : list[i + 3];
            n += 4;
        }
        return Arrays.copyOf(out, n);
    }

    /** The tree's bounds: min x, y, z, then max x, y, z, every block included. */
    public static int[] treeBox(IslandLayout l) {
        return shape(l).box.clone();
    }

    /** The canopy's radius in blocks round the trunk: at most 22 and 0.4 of the island's radius. */
    public static double canopyRadius(IslandLayout l) {
        return shape(l).canopyR;
    }

    /** Trunk: centre x, centre z (on a column's centre or corner), radius, base block y, top block y. */
    static double[] trunk(IslandLayout l) {
        Shape s = shape(l);
        return new double[] {s.tx, s.tz, s.tr, s.baseY, s.topY};
    }

    /**
     * True when block (x, y, z) lies within reach of the canopy and no deeper than UNDER_CANOPY_DEPTH under the designed
     * top, where no other tree or vegetation is placed.
     */
    public static boolean underCanopy(IslandLayout l, int x, int y, int z) {
        return underCanopy(l, x, z) && y >= l.altitude + designedTop(l, x, z) - UNDER_CANOPY_DEPTH;
    }

    /**
     * True when block column (x, z) lies within reach of the canopy, where no spring or lava lake is placed at any height
     * and no tree or vegetation near the top.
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
        return new int[] {s.hollowX - s.doorX, s.floorY, s.hollowZ - s.doorZ};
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
        int[] out = new int[3 * DOOR_LANE * 2];
        int n = 0;
        for (int along = 3; along <= 2 + DOOR_LANE; along++) {
            for (int across = -1; across <= 1; across++) {
                out[n++] = s.hollowX + along * s.doorX + across * s.doorZ;
                out[n++] = s.hollowZ + along * s.doorZ + across * s.doorX;
            }
        }
        return out;
    }

    /** The open blocks of the hollow and its doorway, as x, y, z. */
    public static int[] hollowBlocks(IslandLayout l) {
        Shape s = shape(l);
        int[] out = new int[3 * 4 * HOLLOW * 3];
        int n = 0;
        for (int along = -1; along <= 2; along++) {
            for (int across = -1; across <= 1; across++) {
                for (int y = s.floorY + 1; y <= s.floorY + HOLLOW; y++) {
                    out[n++] = s.hollowX + along * s.doorX + across * s.doorZ;
                    out[n++] = y;
                    out[n++] = s.hollowZ + along * s.doorZ + across * s.doorX;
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
