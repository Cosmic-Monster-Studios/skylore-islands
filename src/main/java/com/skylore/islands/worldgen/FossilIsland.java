package com.skylore.islands.worldgen;

import com.skylore.islands.SkyloreIslands;
import com.skylore.islands.config.SkyloreConfig;
import com.skylore.islands.worldgen.density.CellularIslandDensityFunction.IslandLayout;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.loot.LootTable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Fossil islands: a giant skeleton buried in the island. Its spine runs under the top along one side and its tail
 * breaks out of the ground near the far end; six to ten ribs curve from the spine out through the underside near the
 * rim and back in under the belly. At the spine's head a skull chamber, lined with bone, opens to the side through two
 * eye sockets; its floor is partly gravel, with a few blocks of suspicious gravel to brush.
 *
 * <p>Everything here is a pure function of the layout and the block position. The skull and the bones are worked out
 * once per island ({@link Shape}); the terrain reads the skull per column through {@link #skullFor}, the paint
 * through {@link #fossilColumn}. Bones in rock are painted, bones in the open placed by decoration from
 * {@link #bonesInChunk}; the gravel sites and lights are found once per island from the terrain its chunks will have.
 */
public final class FossilIsland {
    /** The suspicious gravel in the skull chamber: one roll each from this table when brushed. */
    public static final ResourceKey<LootTable> FOSSIL_SKULL_LOOT = ResourceKey.create(Registries.LOOT_TABLE,
            ResourceLocation.fromNamespaceAndPath(SkyloreIslands.MOD_ID, "archaeology/fossil_skull"));

    /** Highest block a fossil island may reach. */
    static final int CEILING = 304;
    /** The world's lowest block: no bone goes lower than a block over it. */
    static final int WORLD_BOTTOM = -64;
    /** No bone goes lower than this far over the island's band floor (altitude - Y_PAD_BELOW). */
    static final int BAND_MARGIN = 4;

    // ---- the skull ---------------------------------------------------------------------------------------------

    /** The skull is first tried this share of the outline out along its ray, then further in down to SKULL_NORM_MIN. */
    private static final double SKULL_NORM = 0.7;
    private static final double SKULL_NORM_MIN = 0.4;
    /** The room's half-width: ROOM_MIN, ROOM_MIN + 0.5 or ROOM_MIN + 1 (9 to 11 across). */
    private static final double ROOM_MIN = 4.5;
    /** The room's height over its floor in the middle; its roof drops a little towards the walls. */
    static final double ROOM_HIGH = 9.0;
    /** The room's outer wall keeps this far inside the outline. */
    private static final double WALL_INSIDE = 4.0;
    /**
     * The floor's top block sits this far over a row of density corners (rows are 8 apart, from y 0). The row over the
     * floor is then 4.5 blocks over its face, where the floor's ramp is still the carve, so the floor lands exactly on
     * its block; and that row is far enough under the roof that the room keeps at least 7 blocks clear.
     */
    private static final int FLOOR_PHASE = 3;
    /** Rock left under the room's floor down to the belly, at least. */
    private static final double FLOOR_ROCK = 10.0;
    /** Under the floor down to this far (past the row of density corners under it) the body is held up to the carve. */
    private static final double FLOOR_HOLD = 4.0;
    /**
     * A socket's roof stays this far under the designed top: a full row of density corners apart (rows are 8 apart, and
     * between a carved row and one at the surface the interpolation leaves no rock), so the eyes stay holes in the side
     * rather than trenches open to the sky.
     */
    private static final double TOP_KEPT = 8.0;

    /**
     * Socket half-width across. Interpolated between corners 4 blocks apart across, any narrower comes out under 5
     * blocks clear somewhere; heights count at {@link HoneycombIsland#VERTICAL}, so a socket is about 13 high.
     */
    static final double SOCKET_R = 4.0;
    /** The sockets leave the room this far either side of its ray. */
    private static final double SOCKET_IN = 2.0;
    /**
     * The sockets' axes start this far past the room's wall, so their carve leaves the floor's ramp in the room's middle
     * alone and the floor lands on its block there; their round ends still open well into the room.
     */
    private static final double SOCKET_FRONT = 0.5;
    /** The sockets splay to open SOCKET_GAP_MIN or one more apart edge to edge, and are kept within the low and high gap. */
    private static final double SOCKET_GAP_MIN = 5.0;
    private static final double SOCKET_GAP_LOW = 4.0;
    private static final double SOCKET_GAP_HIGH = 6.5;
    /** How far a socket falls per block outward, tried in this order: it opens through the side or the belly near the rim. */
    private static final double[] SOCKET_FALLS = {0.15, 0.3, 0.45, 0.6, 0.8, 1.0};
    /** Each socket splays at most this many radians off the ray. */
    private static final double SPLAY_MAX = 0.9;
    /** Rays from the middle tried for the skull, each this many radians round from the last. */
    private static final int HEADINGS = 16;
    private static final double HEADING_STEP = 2.0 * Math.PI * 7.0 / 16.0;

    /** Carve softness in blocks per unit of density, as a honeycomb island's tunnels. */
    private static final double SOFT = 4.0;
    private static final double FLOOR_SOFT = 16.0;
    private static final double ROOF_SOFT = 8.0;
    /** The carve matters only within this many blocks of a socket's wall. */
    private static final double CARVE_REACH = 5.0;
    /** Ground this far into the rock from the skull's room or sockets is bone. */
    private static final double LINING = 3.0;
    /** Share out of 100 of the floor's top blocks painted gravel (the rest bone). */
    private static final int GRAVEL_SHARE = 40;
    /** Suspicious gravel per island: GRAVEL_MIN to GRAVEL_MIN + GRAVEL_SPREAD - 1. */
    private static final int GRAVEL_MIN = 6;
    private static final int GRAVEL_SPREAD = 7;
    /** The flood for the lights takes open blocks this far past the room's or a socket's designed wall. */
    static final double LIGHT_REACH = 6.0;

    // ---- the bones ---------------------------------------------------------------------------------------------

    /** Blocks within this of the spine's axis are bone (5 across). */
    static final double SPINE_R = 2.5;
    /** The spine's axis runs this far under the designed top, smoothed over the steps. */
    static final double SPINE_DEPTH = 7.0;
    /** The tail rises out of the ground over its last TAIL_MIN to TAIL_MIN + TAIL_SPREAD - 1 blocks. */
    private static final int TAIL_MIN = 15;
    private static final int TAIL_SPREAD = 11;
    /** The tail's tip stands this far over the designed top. */
    private static final double TAIL_ABOVE = 5.0;
    /** The tail ends this share of the outline out on the far side from the skull. */
    private static final double TAIL_NORM = 0.72;
    /** The spine never passes further out than this share of the outline. */
    private static final double SPINE_NORM = 0.86;
    /** Ribs per island: RIBS_MIN to RIBS_MIN + RIBS_SPREAD - 1, closer together where the spine is short. */
    static final int RIBS_MIN = 6;
    private static final int RIBS_SPREAD = 5;
    /** The spine passes the island's middle at these shares of the skull's distance from it, tried in order. */
    private static final double[] SPINE_OFFSETS = {0.6, 0.45, 0.3, 0.15, 0.0};
    /** Rib radius: thin or thick by hash, about 3 or 5 blocks across. */
    static final double RIB_THIN = 1.75;
    static final double RIB_THICK = 2.3;
    /** A rib keeps at least this share of its length out of the designed body, over the top or under the belly. */
    private static final double RIB_AIR = 0.4;
    /** Ribs stand at least this far apart along the spine where there is room. */
    private static final double RIB_SPACING = 6.5;
    /** A rib's widest point stays inside this share of the outline. */
    private static final double RIB_EDGE_NORM = 0.92;
    /**
     * How far inward of the spine a rib's circle is centred, as shares of its reach, tried in this order: at 1 it leaves
     * the spine 30 degrees down and bends deep enough to get under the belly however deep the belly is.
     */
    private static final double[] RIB_TILTS = {1.0, 0.5, 1.5, 0.0};
    /** A rib ends this far back into the belly. */
    private static final double RIB_EMBED = 2.0;
    /** Bones keep this far from the room's and sockets' designed walls: out of the lit space, out of the light flood. */
    private static final double BONE_CLEAR = LIGHT_REACH + 2.0;
    /** Ground this far past a bone's surface is calcite or dripstone, by hash. */
    private static final double HALO = 2.5;
    private static final int HALO_CALCITE = 45;
    private static final int HALO_DRIPSTONE = 35;
    /** Bone segments are listed per square of this many blocks across. */
    private static final int BUCKET = 16;

    /** What a bone segment is part of: the spine, or rib 0, 1, ... */
    static final int SPINE = -1;
    /** {@link #boneKindAt} for a block that is no bone. */
    static final int NO_BONE = -2;

    private static final long GRAVEL_SALT = 0x2B7E151628AED2A6L;
    private static final long HALO_SALT = 0x9F4A7C15E3779B97L;
    private static final long LOOT_SALT = 0x452821E638D01377L;

    private static final int[] NONE = new int[0];

    private FossilIsland() {
    }

    // ---- shape -----------------------------------------------------------------------------------------------

    /** The skull, its sockets and the bones, worked out once per island. Never written after, but for its decor. */
    static final class Shape {
        final int altitude;
        /** The spine's heading (unit, block space), from the tail towards the skull. */
        final double ux;
        final double uz;
        /** Unit across the heading towards the ribs' side. */
        final double vx;
        final double vz;
        /** The way the skull looks (unit, block space): out along the ray it sits on, where the sockets open. */
        final double hx;
        final double hz;
        /** The room: centre column, floor's top block, half-width. */
        final double skullX;
        final double skullZ;
        final int floorY;
        final double roomA;
        /** The two sockets: from inside the room (a) out past where they open (b), and where they open (e). */
        final double[] sax = new double[2];
        final double[] say = new double[2];
        final double[] saz = new double[2];
        final double[] sbx = new double[2];
        final double[] sby = new double[2];
        final double[] sbz = new double[2];
        final double[] sex = new double[2];
        final double[] sey = new double[2];
        final double[] sez = new double[2];
        /** The spine's axis as a polyline, head first, and where its tail starts to rise. */
        final double[] spineX;
        final double[] spineY;
        final double[] spineZ;
        final int tailFrom;
        /** Bone segments: ends a and b, radius, and SPINE or the rib's index. */
        final double[] bax;
        final double[] bay;
        final double[] baz;
        final double[] bbx;
        final double[] bby;
        final double[] bbz;
        final double[] brad;
        final int[] bpart;
        final int boneCount;
        final int ribCount;
        /** Bounds of every block the room's or the sockets' carve reaches, inclusive. */
        final int carveMinX;
        final int carveMinY;
        final int carveMinZ;
        final int carveMaxX;
        final int carveMaxY;
        final int carveMaxZ;
        /** Bounds of every bone block, inclusive. */
        final int boneMinX;
        final int boneMinY;
        final int boneMinZ;
        final int boneMaxX;
        final int boneMaxY;
        final int boneMaxZ;
        /** Bone segment indices per BUCKET square that may reach a column of it (with the halo). */
        private final int bucketX0;
        private final int bucketZ0;
        private final int bucketsX;
        private final int bucketsZ;
        private final int[][] buckets;
        /** The same per BUCKET cube, for asks about one block: a rib hanging under the belly crosses many in a column. */
        private final int cubeY0;
        private final int cubesY;
        private final int[][] cubes;
        /** The gravel sites, the lights and the bones by chunk, found once; null until asked. */
        volatile Decor decor;

        Shape(IslandLayout l) {
            altitude = l.altitude;
            long h = mix(l.cellHash ^ 0x6C62272E07BB0142L);
            double side = (h & 1L) == 0 ? 1.0 : -1.0;
            roomA = ROOM_MIN + 0.5 * Math.floorMod(h >>> 24, 3L);
            double gap = SOCKET_GAP_MIN + ((h >>> 28) & 1L);
            int ribsWanted = RIBS_MIN + (int) Math.floorMod(h >>> 32, (long) RIBS_SPREAD);
            int tailLen = TAIL_MIN + (int) Math.floorMod(h >>> 40, (long) TAIL_SPREAD);
            double ribR = (h >>> 48 & 1L) == 0 ? RIB_THIN : RIB_THICK;
            long[] c = com.skylore.islands.worldgen.IslandLayout.unwarp(l.centerX, l.centerZ);

            // The skull and its sockets: on a ray out from the middle, the sockets looking out along it; the first of
            // HEADINGS rays from the hash whose sockets open cleanly.
            double heading = ((h >>> 8) & 0xFFFF) * (2.0 * Math.PI / 65536.0);
            double[] skull = null;
            for (int k = 0; k < HEADINGS && skull == null; k++) {
                double a = heading + k * HEADING_STEP;
                skull = skullOnRay(l, c[0], c[1], Math.cos(a), Math.sin(a), gap);
            }
            if (skull == null) {
                // No ray fits a skull: an island this odd keeps a sealed room at its middle with no sockets.
                int floor = Math.floorDiv(l.altitude - FLOOR_PHASE, 8) * 8 + FLOOR_PHASE;
                skull = new double[5 + 18];
                skull[0] = c[0];
                skull[1] = c[1];
                skull[2] = floor;
                skull[3] = Math.cos(heading);
                skull[4] = Math.sin(heading);
                for (int o = 0; o < 18; o += 3) {
                    skull[5 + o] = c[0];
                    skull[5 + o + 1] = floor + 4.0;
                    skull[5 + o + 2] = c[1];
                }
            }
            skullX = skull[0];
            skullZ = skull[1];
            floorY = (int) skull[2];
            hx = skull[3];
            hz = skull[4];
            for (int i = 0; i < 2; i++) {
                int o = 5 + i * 9;
                sax[i] = skull[o];
                say[i] = skull[o + 1];
                saz[i] = skull[o + 2];
                sbx[i] = skull[o + 3];
                sby[i] = skull[o + 4];
                sbz[i] = skull[o + 5];
                sex[i] = skull[o + 6];
                sey[i] = skull[o + 7];
                sez[i] = skull[o + 8];
            }

            // The spine's line through the skull, turned off the ray so the island's middle lies SPINE_OFFSETS of the
            // skull's distance to one side of it and the ribs reach out on the other: the first, furthest over, that
            // leaves room for RIBS_MIN ribs that break out of the body, else the one with the most.
            double far = Math.hypot(skullX - c[0], skullZ - c[1]);
            Line best = null;
            for (double share : SPINE_OFFSETS) {
                double turn = -side * Math.asin(far > 1.0 ? share : 0.0);
                Line line = line(l, hx * Math.cos(turn) - hz * Math.sin(turn), hx * Math.sin(turn) + hz * Math.cos(turn),
                        side, tailLen, ribR, ribsWanted);
                if (best == null || line.ribs.size() > best.ribs.size()) {
                    best = line;
                }
                if (line.ribs.size() >= RIBS_MIN) {
                    break;
                }
            }
            ux = best.ux;
            uz = best.uz;
            vx = best.vx;
            vz = best.vz;
            spineX = best.x;
            spineY = best.y;
            spineZ = best.z;
            tailFrom = best.tailFrom;
            Segments s = new Segments();
            for (int k = 0; k + 1 < spineX.length; k++) {
                s.add(spineX[k], spineY[k], spineZ[k], spineX[k + 1], spineY[k + 1], spineZ[k + 1], SPINE_R, SPINE);
            }
            for (int k = 0; k < best.ribs.size(); k++) {
                Segments arc = best.ribs.get(k);
                for (int i = 0; i < arc.n; i++) {
                    s.add(arc.ax[i], arc.ay[i], arc.az[i], arc.bx[i], arc.by[i], arc.bz[i], arc.r[i], k);
                }
            }
            ribCount = best.ribs.size();

            boneCount = s.n;
            bax = Arrays.copyOf(s.ax, boneCount);
            bay = Arrays.copyOf(s.ay, boneCount);
            baz = Arrays.copyOf(s.az, boneCount);
            bbx = Arrays.copyOf(s.bx, boneCount);
            bby = Arrays.copyOf(s.by, boneCount);
            bbz = Arrays.copyOf(s.bz, boneCount);
            brad = Arrays.copyOf(s.r, boneCount);
            bpart = Arrays.copyOf(s.part, boneCount);

            // Bounds of the carve.
            double reach = SOCKET_R + CARVE_REACH;
            double up = reach / HoneycombIsland.VERTICAL;
            double minX = skullX - roomA - 1.2 * SOFT;
            double maxX = skullX + roomA + 1.2 * SOFT;
            double minZ = skullZ - roomA - 1.2 * SOFT;
            double maxZ = skullZ + roomA + 1.2 * SOFT;
            double minY = floorY - 1.2 * FLOOR_SOFT - 1.0;
            double maxY = floorY + ROOM_HIGH + 1.2 * ROOF_SOFT + 1.0;
            for (int i = 0; i < 2; i++) {
                minX = Math.min(minX, Math.min(sax[i], sbx[i]) - reach);
                maxX = Math.max(maxX, Math.max(sax[i], sbx[i]) + reach);
                minZ = Math.min(minZ, Math.min(saz[i], sbz[i]) - reach);
                maxZ = Math.max(maxZ, Math.max(saz[i], sbz[i]) + reach);
                minY = Math.min(minY, Math.min(say[i], sby[i]) - up);
                maxY = Math.max(maxY, Math.max(say[i], sby[i]) + up);
            }
            carveMinX = (int) Math.floor(minX);
            carveMaxX = (int) Math.ceil(maxX);
            carveMinZ = (int) Math.floor(minZ);
            carveMaxZ = (int) Math.ceil(maxZ);
            carveMinY = (int) Math.floor(minY);
            carveMaxY = (int) Math.ceil(maxY);

            // Bounds of the bones.
            int bx0 = Integer.MAX_VALUE;
            int by0 = Integer.MAX_VALUE;
            int bz0 = Integer.MAX_VALUE;
            int bx1 = Integer.MIN_VALUE;
            int by1 = Integer.MIN_VALUE;
            int bz1 = Integer.MIN_VALUE;
            for (int i = 0; i < boneCount; i++) {
                bx0 = Math.min(bx0, (int) Math.floor(Math.min(bax[i], bbx[i]) - brad[i]));
                by0 = Math.min(by0, (int) Math.floor(Math.min(bay[i], bby[i]) - brad[i]));
                bz0 = Math.min(bz0, (int) Math.floor(Math.min(baz[i], bbz[i]) - brad[i]));
                bx1 = Math.max(bx1, (int) Math.ceil(Math.max(bax[i], bbx[i]) + brad[i]));
                by1 = Math.max(by1, (int) Math.ceil(Math.max(bay[i], bby[i]) + brad[i]));
                bz1 = Math.max(bz1, (int) Math.ceil(Math.max(baz[i], bbz[i]) + brad[i]));
            }
            boneMinX = bx0;
            boneMinY = by0;
            boneMinZ = bz0;
            boneMaxX = bx1;
            boneMaxY = by1;
            boneMaxZ = bz1;

            // Buckets cover everything a bone or its halo reaches.
            int pad = (int) Math.ceil(SPINE_R + HALO) + 1;
            bucketX0 = Math.floorDiv(Math.min(boneMinX, (int) Math.floor(skullX)) - pad, BUCKET);
            bucketZ0 = Math.floorDiv(Math.min(boneMinZ, (int) Math.floor(skullZ)) - pad, BUCKET);
            bucketsX = Math.floorDiv(Math.max(boneMaxX, (int) Math.ceil(skullX)) + pad, BUCKET) - bucketX0 + 1;
            bucketsZ = Math.floorDiv(Math.max(boneMaxZ, (int) Math.ceil(skullZ)) + pad, BUCKET) - bucketZ0 + 1;
            int[][] lists = new int[bucketsX * bucketsZ][];
            int[] sizes = new int[bucketsX * bucketsZ];
            for (int i = 0; i < boneCount; i++) {
                double r = brad[i] + HALO + 1.0;
                int x0 = Math.floorDiv((int) Math.floor(Math.min(bax[i], bbx[i]) - r), BUCKET) - bucketX0;
                int x1 = Math.floorDiv((int) Math.ceil(Math.max(bax[i], bbx[i]) + r), BUCKET) - bucketX0;
                int z0 = Math.floorDiv((int) Math.floor(Math.min(baz[i], bbz[i]) - r), BUCKET) - bucketZ0;
                int z1 = Math.floorDiv((int) Math.ceil(Math.max(baz[i], bbz[i]) + r), BUCKET) - bucketZ0;
                for (int bi = Math.max(0, x0); bi <= Math.min(bucketsX - 1, x1); bi++) {
                    for (int bk = Math.max(0, z0); bk <= Math.min(bucketsZ - 1, z1); bk++) {
                        int o = bi * bucketsZ + bk;
                        if (lists[o] == null) {
                            lists[o] = new int[4];
                        } else if (sizes[o] == lists[o].length) {
                            lists[o] = Arrays.copyOf(lists[o], sizes[o] * 2);
                        }
                        lists[o][sizes[o]++] = i;
                    }
                }
            }
            buckets = new int[lists.length][];
            for (int o = 0; o < lists.length; o++) {
                buckets[o] = lists[o] == null ? NONE : Arrays.copyOf(lists[o], sizes[o]);
            }
            cubeY0 = Math.floorDiv(boneMinY - pad, BUCKET);
            cubesY = Math.floorDiv(boneMaxY + pad, BUCKET) - cubeY0 + 1;
            int[][] cubeLists = new int[bucketsX * bucketsZ * cubesY][];
            int[] cubeSizes = new int[cubeLists.length];
            for (int i = 0; i < boneCount; i++) {
                double r = brad[i] + HALO + 1.0;
                int x0 = Math.floorDiv((int) Math.floor(Math.min(bax[i], bbx[i]) - r), BUCKET) - bucketX0;
                int x1 = Math.floorDiv((int) Math.ceil(Math.max(bax[i], bbx[i]) + r), BUCKET) - bucketX0;
                int y0 = Math.floorDiv((int) Math.floor(Math.min(bay[i], bby[i]) - r), BUCKET) - cubeY0;
                int y1 = Math.floorDiv((int) Math.ceil(Math.max(bay[i], bby[i]) + r), BUCKET) - cubeY0;
                int z0 = Math.floorDiv((int) Math.floor(Math.min(baz[i], bbz[i]) - r), BUCKET) - bucketZ0;
                int z1 = Math.floorDiv((int) Math.ceil(Math.max(baz[i], bbz[i]) + r), BUCKET) - bucketZ0;
                for (int bi = Math.max(0, x0); bi <= Math.min(bucketsX - 1, x1); bi++) {
                    for (int bk = Math.max(0, z0); bk <= Math.min(bucketsZ - 1, z1); bk++) {
                        for (int bj = Math.max(0, y0); bj <= Math.min(cubesY - 1, y1); bj++) {
                            int o = (bi * bucketsZ + bk) * cubesY + bj;
                            if (cubeLists[o] == null) {
                                cubeLists[o] = new int[4];
                            } else if (cubeSizes[o] == cubeLists[o].length) {
                                cubeLists[o] = Arrays.copyOf(cubeLists[o], cubeSizes[o] * 2);
                            }
                            cubeLists[o][cubeSizes[o]++] = i;
                        }
                    }
                }
            }
            cubes = new int[cubeLists.length][];
            for (int o = 0; o < cubeLists.length; o++) {
                cubes[o] = cubeLists[o] == null ? NONE : Arrays.copyOf(cubeLists[o], cubeSizes[o]);
            }
        }

        /**
         * The spine along unit (tx, tz) through the skull and its ribs on {@code side}: the spine from behind the room,
         * out of the light's reach, back to TAIL_NORM of the outline, SPINE_DEPTH under the top, its tail rising out of
         * the ground over its last {@code tailLen} blocks; ribs tried every third of a spacing between the spine's head and
         * where its tail rises, and of those that break out of the body as many as wanted, at least RIB_SPACING apart
         * where there are enough, closer where not.
         */
        private Line line(IslandLayout l, double tx, double tz, double side, int tailLen, double ribR, int ribsWanted) {
            Line out = new Line();
            out.ux = tx;
            out.uz = tz;
            out.vx = -tz * side;
            out.vz = tx * side;
            double headT = -(roomA + BONE_CLEAR + SPINE_R + 1.0);
            double tailT = Math.min(-tailReach(l, skullX, skullZ, -tx, -tz), headT - 2.0);
            int points = Math.max(2, (int) Math.ceil((headT - tailT) / 2.0) + 1);
            out.x = new double[points];
            out.y = new double[points];
            out.z = new double[points];
            out.tailFrom = points - 1;
            for (int k = 0; k < points; k++) {
                double t = headT - (headT - tailT) * k / (points - 1);
                double x = skullX + tx * t;
                double z = skullZ + tz * t;
                double y = l.altitude + smoothTop(l, x, z) - SPINE_DEPTH;
                double fromTail = t - tailT;
                if (fromTail < tailLen) {
                    out.tailFrom = Math.min(out.tailFrom, k);
                    double rise = smoothstep(1.0 - fromTail / tailLen);
                    double tip = l.altitude + topAt(l, x, z) + TAIL_ABOVE;
                    y += (tip - y) * rise;
                }
                out.x[k] = x;
                out.y[k] = Math.min(y, CEILING - SPINE_R - 1.0);
                out.z[k] = z;
            }
            double ribFrom = headT - 4.0;
            double ribTo = tailT + tailLen + 2.0;
            List<Double> at = new ArrayList<>();
            List<Segments> arcs = new ArrayList<>();
            for (double t = ribFrom; t >= ribTo; t -= RIB_SPACING / 3.0) {
                double f = (headT - t) / Math.max(1e-6, headT - tailT) * (points - 1);
                int k = Math.max(0, Math.min(points - 2, (int) Math.floor(f)));
                double w = Math.max(0.0, Math.min(1.0, f - k));
                double y = out.y[k] + (out.y[k + 1] - out.y[k]) * w;
                Segments arc = null;
                for (int k2 = 0; k2 < RIB_TILTS.length && arc == null; k2++) {
                    arc = rib(l, skullX + tx * t, y, skullZ + tz * t, ribR, out.vx, out.vz, RIB_TILTS[k2]);
                }
                if (arc != null) {
                    at.add(t);
                    arcs.add(arc);
                }
            }
            List<Integer> chosen = new ArrayList<>();
            for (double spacing : new double[] {RIB_SPACING, RIB_SPACING * 0.75, 0.0}) {
                chosen.clear();
                double last = Double.POSITIVE_INFINITY;
                for (int k = 0; k < at.size() && chosen.size() < ribsWanted; k++) {
                    if (last - at.get(k) >= spacing) {
                        chosen.add(k);
                        last = at.get(k);
                    }
                }
                if (chosen.size() >= RIBS_MIN) {
                    break;
                }
            }
            out.ribs = new ArrayList<>();
            for (int k : chosen) {
                out.ribs.add(arcs.get(k));
            }
            return out;
        }

        /**
         * A rib from the spine's axis at (x, y, z), reaching out along (wx, wz): a circle in the upright plane across the
         * spine through the spine's axis, out to RIB_EDGE_NORM of the outline at its widest. Its centre lies {@code tilt}
         * times that reach inward of the spine and under it, so the rib leaves the spine sloping down (level for tilt 0)
         * and bends deep enough to get out under the belly near the rim; it then curves back in under the belly and ends
         * RIB_EMBED into the rock (or over the band floor, or once round). Cut off at the first point off the island's own
         * columns. Null when it never gets under the belly or keeps less than RIB_AIR of its length out of the body.
         */
        private Segments rib(IslandLayout l, double x, double y, double z, double r, double wx, double wz, double tilt) {
            double reach = march(l, x, z, wx, wz, RIB_EDGE_NORM) - r - 1.0;
            if (reach < 6.0) {
                return null;
            }
            double c = -tilt * reach;
            double rho = reach - c;
            double k = Math.sqrt(rho * rho - c * c);
            double cy = y - k;
            double low = Math.max(l.altitude - com.skylore.islands.worldgen.IslandLayout.Y_PAD_BELOW + BAND_MARGIN,
                    WORLD_BOTTOM + 1) + r + 1.0;
            Segments s = new Segments();
            double stride = 1.0 / rho;
            double start = Math.atan2(k, -c);
            double px = x;
            double py = y;
            double pz = z;
            boolean below = false;
            int out = 0;
            int all = 0;
            for (double phi = start - stride; phi >= start - 1.5 * Math.PI; phi -= stride) {
                double off = c + rho * Math.cos(phi);
                double nx = x + wx * off;
                double ny = cy + rho * Math.sin(phi);
                double nz = z + wz * off;
                if (ny < low || !ownAround(l, nx, nz, r)) {
                    break;
                }
                double[] body = HoneycombIsland.designedBody(l, (int) Math.round(nx), (int) Math.round(nz));
                if (body == null) {
                    break;
                }
                double bottom = l.altitude - body[2];
                boolean done = false;
                if (ny < bottom) {
                    below = true;
                } else if (below && ny >= bottom + RIB_EMBED && ny <= l.altitude + body[1]) {
                    done = true;
                }
                all++;
                out += ny < bottom || ny > l.altitude + body[1] ? 1 : 0;
                if (Math.abs(nx - px) + Math.abs(ny - py) + Math.abs(nz - pz) >= 1.5 || done) {
                    s.add(px, py, pz, nx, ny, nz, r, 0);
                    px = nx;
                    py = ny;
                    pz = nz;
                }
                if (done) {
                    break;
                }
            }
            return below && out >= RIB_AIR * all ? s : null;
        }

        /**
         * The skull on the ray from block column (cx, cz) along unit (rx, rz): tried at SKULL_NORM of the outline out,
         * then further in, until its room keeps WALL_INSIDE inside the outline, its column holds the room and its
         * sockets open out along the ray through the side or the belly {@code gap} apart. As {centre x, centre z, floor
         * y, rx, rz, then a, b and opening per socket}, or null when no place on the ray does.
         */
        private double[] skullOnRay(IslandLayout l, double cx0, double cz0, double rx, double rz, double gap) {
            double fwd = march(l, cx0, cz0, rx, rz, SKULL_NORM);
            for (double t = fwd; t > 0.0; t -= 3.0) {
                double cx = cx0 + rx * t;
                double cz = cz0 + rz * t;
                double[] here = HoneycombIsland.designedBody(l, (int) Math.round(cx), (int) Math.round(cz));
                if (here == null || here[0] < SKULL_NORM_MIN) {
                    break;
                }
                if (!wallInside(l, cx, cz)) {
                    continue;
                }
                // The thinnest the column gets over the room's footprint, top and belly.
                double topMin = Double.POSITIVE_INFINITY;
                double bellyMin = Double.POSITIVE_INFINITY;
                for (int a = 0; a < 8; a++) {
                    for (double d : new double[] {0.0, roomA, roomA + 2.0}) {
                        double[] b = HoneycombIsland.designedBody(l, (int) Math.round(cx + d * Math.cos(a * Math.PI / 4.0)),
                                (int) Math.round(cz + d * Math.sin(a * Math.PI / 4.0)));
                        topMin = Math.min(topMin, b == null ? Double.NEGATIVE_INFINITY : b[1]);
                        bellyMin = Math.min(bellyMin, b == null ? 0.0 : b[2]);
                    }
                }
                // The sockets' roofs stay under the top from the room on, so the floor sits under that.
                double highest = l.altitude + topMin - 2.0 * SOCKET_R / HoneycombIsland.VERTICAL - 0.5 - TOP_KEPT;
                if (highest == Double.NEGATIVE_INFINITY) {
                    continue;
                }
                int floor = Math.floorDiv((int) Math.floor(highest) - FLOOR_PHASE, 8) * 8 + FLOOR_PHASE;
                if (floor - FLOOR_ROCK < l.altitude - bellyMin) {
                    continue;
                }
                double[] sockets = sockets(l, cx, cz, floor, rx, rz, gap);
                if (sockets != null) {
                    double[] out = new double[5 + 18];
                    out[0] = cx;
                    out[1] = cz;
                    out[2] = floor;
                    out[3] = rx;
                    out[4] = rz;
                    System.arraycopy(sockets, 0, out, 5, 18);
                    return out;
                }
            }
            return null;
        }

        /** True when every point WALL_INSIDE past the room's wall round (cx, cz) is on the island's own body. */
        private boolean wallInside(IslandLayout l, double cx, double cz) {
            for (int a = 0; a < 16; a++) {
                double d = roomA + WALL_INSIDE;
                int x = (int) Math.round(cx + d * Math.cos(a * Math.PI / 8.0));
                int z = (int) Math.round(cz + d * Math.sin(a * Math.PI / 8.0));
                if (HoneycombIsland.designedBody(l, x, z) == null || !HoneycombIsland.ownColumn(l, x, z)) {
                    return false;
                }
            }
            return true;
        }

        /**
         * The two sockets from the room at (cx, cz) with floor {@code floor}, looking out along (rx, rz): leaving its front
         * either side of the ray, falling outward at the gentlest of SOCKET_FALLS that keeps their roofs under the top,
         * splayed so they open about {@code gap} apart edge to edge. As a, b, opening per socket, or null when no fall
         * does.
         */
        private double[] sockets(IslandLayout l, double cx, double cz, int floor, double rx, double rz, double gap) {
            double ay = floor + 0.5 + SOCKET_R / HoneycombIsland.VERTICAL;
            double ax = cx + rx * (roomA + SOCKET_FRONT);
            double az = cz + rz * (roomA + SOCKET_FRONT);
            for (double fall : SOCKET_FALLS) {
                double flat = 1.0 / Math.sqrt(1.0 + fall * fall);
                // Along the ray first: where it opens, to splay the two so they open apart by about the gap.
                double exit = HoneycombIsland.exitAlong(l, ax, ay, az, rx * flat, -fall * flat, rz * flat);
                if (exit < 0.0 || !HoneycombIsland.underTheTop(l, ax, ay, az, rx * flat, -fall * flat, rz * flat, exit,
                        SOCKET_R, TOP_KEPT)) {
                    continue;
                }
                double run = Math.max(1.0, exit * flat);
                double splay = Math.asin(Math.min(Math.sin(SPLAY_MAX), (gap + 2.0 * SOCKET_R - 2.0 * SOCKET_IN) / (2.0 * run)));
                for (int k = 0; k < 3; k++) {
                    double[] pair = socketPair(l, ax, ay, az, rx, rz, fall, splay);
                    if (pair == null) {
                        break;
                    }
                    double g = Math.hypot(pair[6] - pair[15], pair[8] - pair[17]) - 2.0 * SOCKET_R;
                    if (g >= SOCKET_GAP_LOW && g <= SOCKET_GAP_HIGH) {
                        return pair;
                    }
                    double want = gap + 2.0 * SOCKET_R - 2.0 * SOCKET_IN;
                    double have = Math.max(0.5, g + 2.0 * SOCKET_R - 2.0 * SOCKET_IN);
                    splay = Math.asin(Math.max(0.0, Math.min(Math.sin(SPLAY_MAX), Math.sin(splay) * want / have)));
                }
            }
            return null;
        }

        /** Both sockets from (ax, ay, az) for one fall and splay off (rx, rz), or null when either fails to open cleanly. */
        private double[] socketPair(IslandLayout l, double ax0, double ay, double az0, double rx, double rz, double fall,
                double splay) {
            double[] out = new double[18];
            for (int i = 0; i < 2; i++) {
                double sign = i == 0 ? 1.0 : -1.0;
                double ax = ax0 - rz * sign * SOCKET_IN;
                double az = az0 + rx * sign * SOCKET_IN;
                double a = sign * splay;
                double hx = rx * Math.cos(a) - rz * Math.sin(a);
                double hz = rx * Math.sin(a) + rz * Math.cos(a);
                double flat = 1.0 / Math.sqrt(1.0 + fall * fall);
                double dx = hx * flat;
                double dy = -fall * flat;
                double dz = hz * flat;
                double exit = HoneycombIsland.exitAlong(l, ax, ay, az, dx, dy, dz);
                if (exit < 0.0 || !HoneycombIsland.underTheTop(l, ax, ay, az, dx, dy, dz, exit, SOCKET_R, TOP_KEPT)) {
                    return null;
                }
                double ex = ax + dx * exit;
                double ey = ay + dy * exit;
                double ez = az + dz * exit;
                // The last block in the body is on the island's own column (the first past it may be off the outline).
                if (!HoneycombIsland.ownColumn(l, (int) Math.round(ex - dx), (int) Math.round(ez - dz))
                        || ey < l.altitude && HoneycombIsland.nearSpire(l, ex, ez, SOCKET_R + 3.0)) {
                    return null;
                }
                double end = exit + HoneycombIsland.MOUTH_PAST_SURFACE;
                int o = i * 9;
                out[o] = ax;
                out[o + 1] = ay;
                out[o + 2] = az;
                out[o + 3] = ax + dx * end;
                out[o + 4] = ay + dy * end;
                out[o + 5] = az + dz * end;
                out[o + 6] = ex;
                out[o + 7] = ey;
                out[o + 8] = ez;
            }
            return out;
        }

        /** The segments that may reach block column (x, z) or its halo. */
        int[] near(int x, int z) {
            int i = Math.floorDiv(x, BUCKET) - bucketX0;
            int k = Math.floorDiv(z, BUCKET) - bucketZ0;
            return i < 0 || k < 0 || i >= bucketsX || k >= bucketsZ ? NONE : buckets[i * bucketsZ + k];
        }

        /** The segments that may reach block (x, y, z) or its halo. */
        int[] near(int x, int y, int z) {
            int i = Math.floorDiv(x, BUCKET) - bucketX0;
            int k = Math.floorDiv(z, BUCKET) - bucketZ0;
            int j = Math.floorDiv(y, BUCKET) - cubeY0;
            return i < 0 || k < 0 || j < 0 || i >= bucketsX || k >= bucketsZ || j >= cubesY ? NONE
                    : cubes[(i * bucketsZ + k) * cubesY + j];
        }

        /** The room roof's y at {@code h} blocks from its middle: ROOM_HIGH over the floor, dropping near the walls. */
        double roofY(double h) {
            double f = h / (roomA + 3.0);
            return floorY + ROOM_HIGH * Math.sqrt(Math.max(0.0, 1.0 - f * f * f * f));
        }

        /** Signed blocks out of the room at (x, y, z), negative inside: past its wall, under its floor or over its roof. */
        double roomDistance(double x, double y, double z) {
            double hz = Math.hypot(x - skullX, z - skullZ);
            return Math.max(hz - roomA, Math.max(floorY + 0.5 - y, y - roofY(hz)));
        }

        /** The room's carve at (x, y, z), as a geode chamber's: wall, floor and roof each at their own softness. */
        double roomCarve(double x, double y, double z) {
            double hz = Math.hypot(x - skullX, z - skullZ);
            return Math.max((hz - roomA) / SOFT, Math.max((floorY + 0.5 - y) / FLOOR_SOFT, (y - roofY(hz)) / ROOF_SOFT));
        }

        /** Blocks from (x, y, z) to socket {@code i}'s axis, heights counted at VERTICAL of a block. */
        double socketDistance(int i, double x, double y, double z) {
            return HoneycombIsland.axisDistance(sax[i], say[i], saz[i], sbx[i], sby[i], sbz[i], x, y, z);
        }

        /** Horizontal blocks from column (x, z) to socket {@code i}'s axis as seen from above. */
        double socketColumnDistance(int i, double x, double z) {
            return segmentColumnDistance(sax[i], saz[i], sbx[i], sbz[i], x, z);
        }

        /** Signed blocks from (x, y, z) to the nearest wall of the room or a socket (negative inside). */
        double skullDistance(double x, double y, double z) {
            double d = roomDistance(x, y, z);
            for (int i = 0; i < 2; i++) {
                d = Math.min(d, socketDistance(i, x, y, z) - SOCKET_R);
            }
            return d;
        }

        /** Blocks from (x, y, z) to bone segment {@code i}'s axis. */
        double boneDistance(int i, double x, double y, double z) {
            return segmentDistance(bax[i], bay[i], baz[i], bbx[i], bby[i], bbz[i], x, y, z);
        }

        /** Horizontal blocks from column (x, z) to bone segment {@code i}'s axis as seen from above. */
        double boneColumnDistance(int i, double x, double z) {
            return segmentColumnDistance(bax[i], baz[i], bbx[i], bbz[i], x, z);
        }

        /** The segment of the bone holding block (x, y, z), -1 for none: within its radius, clear of the skull. */
        int boneSegmentAt(int x, int y, int z) {
            if (x < boneMinX || x > boneMaxX || y < boneMinY || y > boneMaxY || z < boneMinZ || z > boneMaxZ) {
                return -1;
            }
            int best = -1;
            double bestGap = 0.0;
            for (int i : near(x, y, z)) {
                double gap = boneDistance(i, x, y, z) - brad[i];
                if (gap <= 0.0 && (best < 0 || gap < bestGap)) {
                    best = i;
                    bestGap = gap;
                }
            }
            if (best >= 0 && skullDistance(x, y, z) <= BONE_CLEAR) {
                return -1;
            }
            return best;
        }
    }

    /** One way the spine and its ribs may lie, as {@link Shape#line} works it out. */
    private static final class Line {
        double ux;
        double uz;
        double vx;
        double vz;
        double[] x;
        double[] y;
        double[] z;
        int tailFrom;
        List<Segments> ribs;
    }

    /** A growing list of bone segments while the shape is built. */
    private static final class Segments {
        double[] ax = new double[64];
        double[] ay = new double[64];
        double[] az = new double[64];
        double[] bx = new double[64];
        double[] by = new double[64];
        double[] bz = new double[64];
        double[] r = new double[64];
        int[] part = new int[64];
        int n;

        void add(double x0, double y0, double z0, double x1, double y1, double z1, double rad, int p) {
            if (n == ax.length) {
                int size = n * 2;
                ax = Arrays.copyOf(ax, size);
                ay = Arrays.copyOf(ay, size);
                az = Arrays.copyOf(az, size);
                bx = Arrays.copyOf(bx, size);
                by = Arrays.copyOf(by, size);
                bz = Arrays.copyOf(bz, size);
                r = Arrays.copyOf(r, size);
                part = Arrays.copyOf(part, size);
            }
            ax[n] = x0;
            ay[n] = y0;
            az[n] = z0;
            bx[n] = x1;
            by[n] = y1;
            bz[n] = z1;
            r[n] = rad;
            part[n] = p;
            n++;
        }
    }

    // ---- helpers ---------------------------------------------------------------------------------------------

    /**
     * Whole blocks along horizontal unit (dx, dz) from column (x, z) that stay on the island's own body within
     * {@code norm} of its outline; 0 when the first block out already leaves it.
     */
    static double march(IslandLayout l, double x, double z, double dx, double dz, double norm) {
        double last = 0.0;
        for (int k = 1; k <= 600; k++) {
            int px = (int) Math.round(x + dx * k);
            int pz = (int) Math.round(z + dz * k);
            double[] body = HoneycombIsland.designedBody(l, px, pz);
            if (body == null || body[0] > norm || !HoneycombIsland.ownColumn(l, px, pz)) {
                break;
            }
            last = k;
        }
        return last;
    }

    /**
     * How far the spine runs from column (x, z) along horizontal unit (dx, dz): to the furthest block within TAIL_NORM
     * of the outline before it leaves the island's own body or passes SPINE_NORM (it may cross a narrower waist).
     */
    private static double tailReach(IslandLayout l, double x, double z, double dx, double dz) {
        double last = 0.0;
        for (int k = 1; k <= 600; k++) {
            int px = (int) Math.round(x + dx * k);
            int pz = (int) Math.round(z + dz * k);
            double[] body = HoneycombIsland.designedBody(l, px, pz);
            if (body == null || body[0] > SPINE_NORM || !HoneycombIsland.ownColumn(l, px, pz)) {
                break;
            }
            if (body[0] <= TAIL_NORM) {
                last = k;
            }
        }
        return last;
    }

    /** The designed top thickness at column (x, z), 0 off the body. */
    static double topAt(IslandLayout l, double x, double z) {
        double[] b = HoneycombIsland.designedBody(l, (int) Math.round(x), (int) Math.round(z));
        return b == null ? 0.0 : b[1];
    }

    /** The designed top thickness averaged over a cross four blocks round (x, z), so the steps don't jag the spine. */
    private static double smoothTop(IslandLayout l, double x, double z) {
        return (topAt(l, x, z) + topAt(l, x + 4, z) + topAt(l, x - 4, z) + topAt(l, x, z + 4) + topAt(l, x, z - 4)) / 5.0;
    }

    /** True when the columns a bone of radius {@code r} round (x, z) covers are all the island's own. */
    private static boolean ownAround(IslandLayout l, double x, double z, double r) {
        double e = r + 0.5;
        return HoneycombIsland.ownColumn(l, (int) Math.round(x), (int) Math.round(z))
                && HoneycombIsland.ownColumn(l, (int) Math.round(x + e), (int) Math.round(z))
                && HoneycombIsland.ownColumn(l, (int) Math.round(x - e), (int) Math.round(z))
                && HoneycombIsland.ownColumn(l, (int) Math.round(x), (int) Math.round(z + e))
                && HoneycombIsland.ownColumn(l, (int) Math.round(x), (int) Math.round(z - e));
    }

    private static double smoothstep(double t) {
        t = Math.max(0.0, Math.min(1.0, t));
        return t * t * (3.0 - 2.0 * t);
    }

    /** Blocks from (x, y, z) to the segment from (ax, ay, az) to (bx, by, bz). */
    static double segmentDistance(double ax, double ay, double az, double bx, double by, double bz, double x, double y,
            double z) {
        double ux = bx - ax;
        double uy = by - ay;
        double uz = bz - az;
        double len2 = ux * ux + uy * uy + uz * uz;
        double t = len2 <= 0.0 ? 0.0 : ((x - ax) * ux + (y - ay) * uy + (z - az) * uz) / len2;
        t = Math.max(0.0, Math.min(1.0, t));
        double dx = x - ax - t * ux;
        double dy = y - ay - t * uy;
        double dz = z - az - t * uz;
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    /** Horizontal blocks from column (x, z) to the segment from (ax, az) to (bx, bz) as seen from above. */
    static double segmentColumnDistance(double ax, double az, double bx, double bz, double x, double z) {
        double ux = bx - ax;
        double uz = bz - az;
        double len2 = ux * ux + uz * uz;
        double t = len2 <= 0.0 ? 0.0 : ((x - ax) * ux + (z - az) * uz) / len2;
        t = Math.max(0.0, Math.min(1.0, t));
        double dx = x - ax - t * ux;
        double dz = z - az - t * uz;
        return Math.sqrt(dx * dx + dz * dz);
    }

    private static long mix(long h) {
        h *= 0xC2B2AE3D27D4EB4FL;
        h ^= h >>> 33;
        h *= 0xFF51AFD7ED558CCDL;
        return h ^ h >>> 33;
    }

    private static final SharedIslandBuilds<Shape> SHARED = new SharedIslandBuilds<>(Shape::new);

    /**
     * The island's shape, worked out once for every thread and kept on the layout. The first ask may come from inside
     * the terrain's column walk, which is still reading this thread's list of nearby islands; working the shape out
     * looks up island columns, which refills that list, so it is put back as it was afterwards.
     */
    static Shape shape(IslandLayout l) {
        if (l.typeShape instanceof Shape s) {
            return s;
        }
        IslandLayout[] nearby = com.skylore.islands.worldgen.IslandLayout.NEARBY_LAYOUTS.get();
        IslandLayout[] nearbyKept = nearby.clone();
        long[] metaKept = com.skylore.islands.worldgen.IslandLayout.NEARBY_META.get().clone();
        long[] footprintKept = com.skylore.islands.worldgen.IslandLayout.FOOTPRINT_CACHE.get().clone();
        Shape s;
        try {
            s = SHARED.get(l);
        } finally {
            System.arraycopy(nearbyKept, 0, nearby, 0, nearbyKept.length);
            com.skylore.islands.worldgen.IslandLayout.NEARBY_LAYOUTS.set(nearby);
            System.arraycopy(metaKept, 0, com.skylore.islands.worldgen.IslandLayout.NEARBY_META.get(), 0, metaKept.length);
            System.arraycopy(footprintKept, 0, com.skylore.islands.worldgen.IslandLayout.FOOTPRINT_CACHE.get(), 0,
                    footprintKept.length);
        }
        l.typeShape = s;
        return s;
    }

    // ---- terrain ---------------------------------------------------------------------------------------------

    /** Top thickness of a fossil island at block column (x, z): the plain top with plain steps, under the world top. */
    static double top(IslandLayout l, double smoothHoriz, double macroNoise, double topSurfaceNoise, int x, int z) {
        return Math.min(SpireIsland.plainTop(l, smoothHoriz, macroNoise, topSurfaceNoise, x, z), CEILING - l.altitude);
    }

    /**
     * The skull's carve in one column: the room's (as a geode chamber's, its floor flat) and each socket's whose carve
     * reaches it, (distance to the axis - radius) / SOFT, blended where two meet, never under -1.
     */
    public static final class Skull extends GeodeIsland.Chamber {
        private final Shape s;
        private final int x;
        private final int z;
        private final boolean room;
        private final boolean socket0;
        private final boolean socket1;

        private Skull(Shape s, int x, int z, boolean room, boolean socket0, boolean socket1) {
            this.s = s;
            this.x = x;
            this.z = z;
            this.room = room;
            this.socket0 = socket0;
            this.socket1 = socket1;
            carveHoriz = Double.POSITIVE_INFINITY;
            crackHoriz = Double.POSITIVE_INFINITY;
            crackFloorDy = Double.NEGATIVE_INFINITY;
            double low = Double.POSITIVE_INFINITY;
            double high = Double.NEGATIVE_INFINITY;
            double reach = (SOCKET_R + CARVE_REACH) / HoneycombIsland.VERTICAL;
            for (int i = 0; i < 2; i++) {
                if (i == 0 ? socket0 : socket1) {
                    low = Math.min(low, Math.min(s.say[i], s.sby[i]) - reach);
                    high = Math.max(high, Math.max(s.say[i], s.sby[i]) + reach);
                }
            }
            if (room) {
                low = Math.min(low, s.floorY - 1.2 * FLOOR_SOFT - 1.0);
                high = Math.max(high, s.roofY(0.0) + 1.2 * ROOF_SOFT + 1.0);
            }
            reachBottomDy = low - s.altitude;
            reachTopDy = high - s.altitude;
        }

        /** The sockets' carve at y, blended where the two meet; +infinity on a column neither reaches. */
        private double sockets(double y) {
            double best = Double.POSITIVE_INFINITY;
            if (socket0) {
                best = (s.socketDistance(0, x, y, z) - SOCKET_R) / SOFT;
            }
            if (socket1) {
                best = HoneycombIsland.blend(best, (s.socketDistance(1, x, y, z) - SOCKET_R) / SOFT);
            }
            return best;
        }

        /**
         * The lower of the room's and the sockets' carves. The sockets' round ends open well into the room, so no wall
         * stands between them to blend away; a blend there would drag the floor's shallow ramp down off its block.
         */
        @Override
        public double carveAt(double dy) {
            double y = s.altitude + dy;
            double room = this.room ? s.roomCarve(x, y, z) : Double.POSITIVE_INFINITY;
            return Math.max(-1.0, Math.min(room, sockets(y)));
        }

        /**
         * The body's density with the skull cut in. The sockets blend with the body too, so a thin skin of rock round
         * where they open opens up rather than leaving crumbs; the room does not. Just under the room's floor the body is
         * held at least at the room's carve: half way out the body is thin, about as low as the floor's ramp, and would
         * otherwise drag the floor down off its block.
         */
        @Override
        public double cut(double body, double dy) {
            double y = s.altitude + dy;
            double carve = carveAt(dy);
            if (room && y >= s.floorY - FLOOR_HOLD && y <= s.floorY + 0.5) {
                body = Math.max(body, carve);
            }
            return Math.min(carve, HoneycombIsland.blend(body, Math.max(-1.0, sockets(y))));
        }
    }

    /** The skull's carve reaching body column (x, z) of {@code l}, or null for a column it leaves whole. */
    static Skull skullFor(IslandLayout l, int x, int z) {
        Shape s = shape(l);
        if (x < s.carveMinX || x > s.carveMaxX || z < s.carveMinZ || z > s.carveMaxZ) {
            return null;
        }
        boolean room = Math.hypot(x - s.skullX, z - s.skullZ) <= s.roomA + 1.2 * SOFT;
        boolean s0 = s.socketColumnDistance(0, x, z) <= SOCKET_R + CARVE_REACH;
        boolean s1 = s.socketColumnDistance(1, x, z) <= SOCKET_R + CARVE_REACH;
        return room || s0 || s1 ? new Skull(s, x, z, room, s0, s1) : null;
    }

    // ---- bones -----------------------------------------------------------------------------------------------

    /** SPINE, the rib's index for a block of a rib, or NO_BONE: what bone block (x, y, z) of {@code l} is part of. */
    static int boneKindAt(IslandLayout l, int x, int y, int z) {
        Shape s = shape(l);
        int i = s.boneSegmentAt(x, y, z);
        return i < 0 ? NO_BONE : s.bpart[i];
    }

    /** The bone block at (x, y, z) of {@code l}, its axis along the bone, or null for none. */
    public static BlockState boneAt(IslandLayout l, int x, int y, int z) {
        Shape s = shape(l);
        int i = s.boneSegmentAt(x, y, z);
        return i < 0 ? null : bone(s, i);
    }

    private static BlockState bone(Shape s, int i) {
        return Blocks.BONE_BLOCK.defaultBlockState().setValue(RotatedPillarBlock.AXIS, axisOf(s, i));
    }

    private static Direction.Axis axisOf(Shape s, int i) {
        double dx = Math.abs(s.bbx[i] - s.bax[i]);
        double dy = Math.abs(s.bby[i] - s.bay[i]);
        double dz = Math.abs(s.bbz[i] - s.baz[i]);
        return dy >= dx && dy >= dz ? Direction.Axis.Y : dx >= dz ? Direction.Axis.X : Direction.Axis.Z;
    }

    /** The bounds of every bone block of {@code l}: {min x, min y, min z, max x, max y, max z}, inclusive. */
    public static int[] boneBox(IslandLayout l) {
        Shape s = shape(l);
        return new int[] {s.boneMinX, s.boneMinY, s.boneMinZ, s.boneMaxX, s.boneMaxY, s.boneMaxZ};
    }

    /**
     * Blocks a bone placed by decoration may take besides air and a snow layer: the island's own ground and rock,
     * vanilla only, the fossil's own paint included. Never fluid, never another mod's block, never suspicious gravel.
     */
    private static final Set<Block> BONE_REPLACES = Set.of(Blocks.STONE, Blocks.GRANITE, Blocks.DIORITE, Blocks.ANDESITE,
            Blocks.TUFF, Blocks.DEEPSLATE, Blocks.CALCITE, Blocks.DRIPSTONE_BLOCK, Blocks.DIRT, Blocks.COARSE_DIRT,
            Blocks.ROOTED_DIRT, Blocks.GRASS_BLOCK, Blocks.PODZOL, Blocks.MYCELIUM, Blocks.MOSS_BLOCK, Blocks.MUD,
            Blocks.CLAY, Blocks.SAND, Blocks.RED_SAND, Blocks.SANDSTONE, Blocks.RED_SANDSTONE, Blocks.GRAVEL,
            Blocks.SNOW_BLOCK, Blocks.COBBLESTONE, Blocks.MOSSY_COBBLESTONE, Blocks.SMOOTH_BASALT, Blocks.TERRACOTTA,
            Blocks.WHITE_TERRACOTTA, Blocks.ORANGE_TERRACOTTA, Blocks.YELLOW_TERRACOTTA, Blocks.BROWN_TERRACOTTA,
            Blocks.RED_TERRACOTTA, Blocks.LIGHT_GRAY_TERRACOTTA);

    /** True where decoration may put a bone in place of {@code there}: air, a snow layer, or the island's own ground. */
    public static boolean boneReplaces(BlockState there) {
        return there.isAir() || there.is(Blocks.SNOW) || BONE_REPLACES.contains(there.getBlock());
    }

    // ---- paint -----------------------------------------------------------------------------------------------

    /**
     * One block column of a fossil island near the skull or a bone, with what its paint depends on worked out once:
     * the bone lining round the skull, gravel on its floor, bones in the rock and the calcite and dripstone round them.
     */
    public static final class Column {
        private final IslandLayout l;
        private final Shape s;
        private final boolean skull;
        private final boolean bones;
        private final int bottomY;
        private final int topY;

        private Column(IslandLayout l, Shape s, boolean skull, boolean bones, int bottomY, int topY) {
            this.l = l;
            this.s = s;
            this.skull = skull;
            this.bones = bones;
            this.bottomY = bottomY;
            this.topY = topY;
        }

        /** The lowest y the paint may change in the column. */
        public int bottomY() {
            return bottomY;
        }

        /** The highest y the paint may change in the column. */
        public int topY() {
            return topY;
        }

        /**
         * The block for ground at (x, y, z), or null to leave it: within LINING of the skull's room or sockets bone
         * (gravel on GRAVEL_SHARE of the room floor's top blocks), else a bone's own block, else within HALO of a bone
         * calcite or dripstone by hash.
         */
        public BlockState blockAt(int x, int y, int z) {
            if (skull && s.skullDistance(x, y, z) <= LINING) {
                if (y == s.floorY && Math.hypot(x - s.skullX, z - s.skullZ) <= s.roomA - 1.0
                        && Math.floorMod(WallOres.hash(l.cellHash ^ GRAVEL_SALT, x, y, z), 100L) < GRAVEL_SHARE) {
                    return Blocks.GRAVEL.defaultBlockState();
                }
                return Blocks.BONE_BLOCK.defaultBlockState();
            }
            if (!bones) {
                return null;
            }
            int i = s.boneSegmentAt(x, y, z);
            if (i >= 0) {
                return bone(s, i);
            }
            double gap = Double.POSITIVE_INFINITY;
            for (int k : s.near(x, y, z)) {
                gap = Math.min(gap, s.boneDistance(k, x, y, z) - s.brad[k]);
            }
            if (gap > HALO) {
                return null;
            }
            int roll = (int) Math.floorMod(WallOres.hash(l.cellHash ^ HALO_SALT, x, y, z), 100L);
            return roll < HALO_CALCITE ? Blocks.CALCITE.defaultBlockState()
                    : roll < HALO_CALCITE + HALO_DRIPSTONE ? Blocks.DRIPSTONE_BLOCK.defaultBlockState() : null;
        }
    }

    /** The column (x, z) of {@code l} the paint walks, or null where neither the skull nor a bone reaches it. */
    public static Column fossilColumn(IslandLayout l, int x, int z) {
        Shape s = shape(l);
        int bottom = Integer.MAX_VALUE;
        int top = Integer.MIN_VALUE;
        boolean skull = false;
        if (Math.hypot(x - s.skullX, z - s.skullZ) <= s.roomA + LINING + 1.0) {
            skull = true;
            bottom = s.floorY - (int) LINING - 1;
            top = (int) Math.ceil(s.roofY(0.0) + LINING + 1.0);
        }
        for (int i = 0; i < 2; i++) {
            if (s.socketColumnDistance(i, x, z) <= SOCKET_R + LINING + 1.0) {
                skull = true;
                double up = (SOCKET_R + LINING + 1.0) / HoneycombIsland.VERTICAL;
                bottom = Math.min(bottom, (int) Math.floor(Math.min(s.say[i], s.sby[i]) - up));
                top = Math.max(top, (int) Math.ceil(Math.max(s.say[i], s.sby[i]) + up));
            }
        }
        boolean bones = false;
        for (int i : s.near(x, z)) {
            double r = s.brad[i] + HALO + 1.0;
            if (s.boneColumnDistance(i, x, z) <= r) {
                bones = true;
                bottom = Math.min(bottom, (int) Math.floor(Math.min(s.bay[i], s.bby[i]) - r));
                top = Math.max(top, (int) Math.ceil(Math.max(s.bay[i], s.bby[i]) + r));
            }
        }
        return bottom > top ? null : new Column(l, s, skull, bones, bottom, Math.min(top, CEILING));
    }

    // ---- decor -----------------------------------------------------------------------------------------------

    /** The gravel sites, the lights and the bones by chunk of one island. */
    static final class Decor {
        final int[] gravel;
        final int[] lights;
        /** Per chunk (packed x, z): (x, y, z, axis ordinal) per bone block. */
        final Map<Long, int[]> bones;

        Decor(int[] gravel, int[] lights, Map<Long, int[]> bones) {
            this.gravel = gravel;
            this.lights = lights;
            this.bones = bones;
        }
    }

    /** Builds started since the class loaded (test hook). */
    static final java.util.concurrent.atomic.AtomicInteger DECOR_BUILDS = new java.util.concurrent.atomic.AtomicInteger();

    private static final SharedIslandBuilds<Decor> SHARED_DECOR = new SharedIslandBuilds<>(FossilIsland::buildDecor);

    private static Decor decor(IslandLayout l) {
        Shape s = shape(l);
        Decor d = s.decor;
        if (d == null) {
            d = SHARED_DECOR.get(l);
            s.decor = d;
        }
        return d;
    }

    private static Decor buildDecor(IslandLayout l) {
        return decorWithin(l, DarkSpaceLights.MAX_BLOCKS);
    }

    /**
     * The decor of {@code l} with a light box of at most {@code maxBlocks} blocks: an island whose skull needs a larger
     * one gets no gravel sites or lights rather than a failed chunk; its bones are kept.
     */
    static Decor decorWithin(IslandLayout l, long maxBlocks) {
        DECOR_BUILDS.incrementAndGet();
        Shape s = shape(l);
        Lights g = Lights.of(l, s, maxBlocks);
        int[] gravel = g.findGravel();
        for (int i = 0; i < gravel.length; i += 3) {
            g.reserve(gravel[i], gravel[i + 1], gravel[i + 2]);
            g.reserve(gravel[i], gravel[i + 1] + 1, gravel[i + 2]);
        }
        return new Decor(gravel, g.lights(), bonesByChunk(s));
    }

    /** Every bone block of the shape, by chunk: each block counted once, for the segment nearest it. */
    private static Map<Long, int[]> bonesByChunk(Shape s) {
        int[] all = new int[4096];
        int n = 0;
        for (int i = 0; i < s.boneCount; i++) {
            double r = s.brad[i];
            int x0 = (int) Math.floor(Math.min(s.bax[i], s.bbx[i]) - r);
            int x1 = (int) Math.ceil(Math.max(s.bax[i], s.bbx[i]) + r);
            int y0 = (int) Math.floor(Math.min(s.bay[i], s.bby[i]) - r);
            int y1 = (int) Math.ceil(Math.max(s.bay[i], s.bby[i]) + r);
            int z0 = (int) Math.floor(Math.min(s.baz[i], s.bbz[i]) - r);
            int z1 = (int) Math.ceil(Math.max(s.baz[i], s.bbz[i]) + r);
            int axis = axisOf(s, i).ordinal();
            for (int x = x0; x <= x1; x++) {
                for (int z = z0; z <= z1; z++) {
                    for (int y = y0; y <= y1; y++) {
                        if (s.boneDistance(i, x, y, z) > r || s.boneSegmentAt(x, y, z) != i) {
                            continue;
                        }
                        if (n == all.length) {
                            all = Arrays.copyOf(all, n * 2);
                        }
                        all[n] = x;
                        all[n + 1] = y;
                        all[n + 2] = z;
                        all[n + 3] = axis;
                        n += 4;
                    }
                }
            }
        }
        // Split by chunk: count each chunk's blocks, then copy them out.
        Map<Long, int[]> out = new HashMap<>();
        Map<Long, Integer> counts = new HashMap<>();
        for (int o = 0; o < n; o += 4) {
            counts.merge(com.skylore.islands.worldgen.IslandLayout.packedXZ(all[o] >> 4, all[o + 2] >> 4), 4, Integer::sum);
        }
        Map<Long, Integer> filled = new HashMap<>();
        for (Map.Entry<Long, Integer> e : counts.entrySet()) {
            out.put(e.getKey(), new int[e.getValue()]);
            filled.put(e.getKey(), 0);
        }
        long lastKey = Long.MIN_VALUE;
        int[] list = null;
        int at = 0;
        for (int o = 0; o < n; o += 4) {
            long key = com.skylore.islands.worldgen.IslandLayout.packedXZ(all[o] >> 4, all[o + 2] >> 4);
            if (key != lastKey) {
                if (list != null) {
                    filled.put(lastKey, at);
                }
                list = out.get(key);
                at = filled.get(key);
                lastKey = key;
            }
            System.arraycopy(all, o, list, at, 4);
            at += 4;
        }
        return out;
    }

    /** The suspicious gravel sites of {@code l} as (x, y, z) triples: floor blocks of the room, solid under them. */
    public static int[] gravelSites(IslandLayout l) {
        return decor(l).gravel;
    }

    /** The lights of the skull's room and sockets as (x, y, z, kind) per light (see {@link DarkSpaceLights}). */
    public static int[] lightSites(IslandLayout l) {
        return decor(l).lights;
    }

    /** The bone blocks of {@code l} inside chunk (chunkX, chunkZ) as (x, y, z, axis ordinal) per block. */
    public static int[] bonesInChunk(IslandLayout l, int chunkX, int chunkZ) {
        int[] b = decor(l).bones.get(com.skylore.islands.worldgen.IslandLayout.packedXZ(chunkX, chunkZ));
        return b == null ? NONE : b;
    }

    /** The gravel sites of {@code l} inside chunk (chunkX, chunkZ). */
    public static int[] gravelInChunk(IslandLayout l, int chunkX, int chunkZ) {
        return inChunk(gravelSites(l), 3, chunkX, chunkZ);
    }

    /** The light sites of {@code l} whose column is inside chunk (chunkX, chunkZ). */
    public static int[] lightsInChunk(IslandLayout l, int chunkX, int chunkZ) {
        return inChunk(lightSites(l), DarkSpaceLights.LIGHT_STRIDE, chunkX, chunkZ);
    }

    /** The loot seed of the suspicious gravel at (x, y, z) of {@code l}. */
    public static long lootSeed(IslandLayout l, int x, int y, int z) {
        return WallOres.hash(l.cellHash ^ LOOT_SALT, x, y, z);
    }

    private static int[] inChunk(int[] sites, int stride, int chunkX, int chunkZ) {
        int[] out = NONE;
        for (int i = 0; i < sites.length; i += stride) {
            if (sites[i] >> 4 == chunkX && sites[i + 2] >> 4 == chunkZ) {
                out = Arrays.copyOf(out, out.length + stride);
                System.arraycopy(sites, i, out, out.length - stride, stride);
            }
        }
        return out;
    }

    /** Drops the shared shapes and decor, so the next ask works them out again (test hook). */
    static void forgetShared() {
        SHARED.forget();
        SHARED_DECOR.forget();
    }

    /** The light engine for the room and the sockets, which also finds the gravel sites from its terrain. */
    private static final class Lights extends DarkSpaceLights {
        private final Shape s;
        /** Per column of the box: 0 not yet asked, 1 the island's own, 2 not. */
        private final byte[] own;

        private Lights(IslandLayout l, Shape s, int minX, int minZ, int sizeX, int sizeZ, int minY, int sizeY,
                long maxBlocks) {
            super(l, minX, minZ, sizeX, sizeZ, minY, sizeY, maxBlocks);
            this.s = s;
            own = new byte[this.sizeX * this.sizeZ];
        }

        /** The engine over the carve's bounds, two blocks round, on the terrain's corner columns. */
        static Lights of(IslandLayout l, Shape s, long maxBlocks) {
            int minX = Math.floorDiv(s.carveMinX - 2, CELL_H) * CELL_H;
            int minZ = Math.floorDiv(s.carveMinZ - 2, CELL_H) * CELL_H;
            int maxX = Math.floorDiv(s.carveMaxX + 2 + CELL_H, CELL_H) * CELL_H;
            int maxZ = Math.floorDiv(s.carveMaxZ + 2 + CELL_H, CELL_H) * CELL_H;
            int minY = s.carveMinY - 2;
            int maxY = Math.min(SkyloreConfig.maxIslandAltitude() + com.skylore.islands.worldgen.IslandLayout.Y_PAD_ABOVE,
                    s.carveMaxY + 2);
            return new Lights(l, s, minX, minZ, maxX - minX, maxZ - minZ, minY, maxY - minY + 1, maxBlocks);
        }

        private boolean own(int x, int z) {
            int col = (x - minX) * sizeZ + (z - minZ);
            if (own[col] == 0) {
                own[col] = (byte) (HoneycombIsland.ownColumn(l, x, z) ? 1 : 2);
            }
            return own[col] == 1;
        }

        @Override
        int[] startPoints() {
            return new int[] {(int) Math.floor(s.skullX), s.floorY + 2, (int) Math.floor(s.skullZ),
                    (int) Math.round(s.sax[0]), (int) Math.round(s.say[0]), (int) Math.round(s.saz[0]),
                    (int) Math.round(s.sax[1]), (int) Math.round(s.say[1]), (int) Math.round(s.saz[1])};
        }

        @Override
        boolean mayEnter(int x, int y, int z) {
            return own(x, z) && s.skullDistance(x, y, z) <= LIGHT_REACH;
        }

        private boolean open(int x, int y, int z) {
            return inside(x, y, z) && !isSolid(x, y, z);
        }

        private boolean rock(int x, int y, int z) {
            return inside(x, y, z) && isSolid(x, y, z);
        }

        /**
         * The suspicious gravel: GRAVEL_MIN to GRAVEL_MIN + GRAVEL_SPREAD - 1 of the room's floor blocks a block in from
         * its wall where the terrain has the floor on its designed block, rock under it and two open blocks over it,
         * picked by hash.
         */
        int[] findGravel() {
            long h = mix(l.cellHash ^ 0x3243F6A8885A308DL);
            int want = GRAVEL_MIN + (int) Math.floorMod(h, (long) GRAVEL_SPREAD);
            int reach = (int) Math.ceil(s.roomA);
            int y = s.floorY;
            long[] found = new long[(2 * reach + 1) * (2 * reach + 1)];
            int n = 0;
            for (int x = (int) Math.floor(s.skullX) - reach; x <= s.skullX + reach; x++) {
                for (int z = (int) Math.floor(s.skullZ) - reach; z <= s.skullZ + reach; z++) {
                    if (Math.hypot(x - s.skullX, z - s.skullZ) > s.roomA - 1.0 || !rock(x, y, z) || !rock(x, y - 1, z)
                            || !open(x, y + 1, z) || !open(x, y + 2, z) || !own(x, z)) {
                        continue;
                    }
                    // Hash in the high bits, the column's offset in the low ones, so a sort picks by hash.
                    long rank = WallOres.hash(h, x, y, z) & ~0xFFFFL;
                    found[n++] = rank | (long) (x - (int) Math.floor(s.skullX) + reach) << 8
                            | (z - (int) Math.floor(s.skullZ) + reach);
                }
            }
            Arrays.sort(found, 0, n);
            int count = Math.min(want, n);
            int[] out = new int[count * 3];
            for (int k = 0; k < count; k++) {
                out[k * 3] = (int) (found[k] >>> 8 & 0xFF) + (int) Math.floor(s.skullX) - reach;
                out[k * 3 + 1] = y;
                out[k * 3 + 2] = (int) (found[k] & 0xFF) + (int) Math.floor(s.skullZ) - reach;
            }
            return out;
        }
    }
}
