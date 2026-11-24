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
    /** Rays with open sockets tried for room for the ribs, at most. */
    private static final int SKULL_TRIES = 4;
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
    /** A rib keeps at least this share of its length clear of the designed body, over the top or under the belly. */
    private static final double RIB_AIR = 0.4;
    /** Ribs stand at least this far apart along the spine where there is room. */
    private static final double RIB_SPACING = 6.5;
    /** A rib's widest point stays inside this share of the outline; so does all of it, coming back in. */
    private static final double RIB_EDGE_NORM = 0.92;
    /** Under the belly a rib's top runs this far under the underside's lowest rock: in the open, hugging it. */
    private static final double RIB_GAP = 0.0;
    /** A rib follows the underside only where it drops less than this many blocks per block. */
    private static final double RIB_STEEP = 1.5;
    /** The underside is searched for this far from the designed belly, up or down. */
    private static final int UNDER_SEARCH = 16;
    /** A rib's arc rises at most this far over the spine's axis before it bends down. */
    private static final double RIB_RISE = 12.0;
    /** A rib's widest point is at least this far out from the spine. */
    private static final double RIB_REACH_MIN = 8.0;
    /** Back under the belly a rib runs at least this far in, and at most this share of its reach (plus a block). */
    private static final double RIB_UNDER_MIN = 10.0;
    private static final double RIB_UNDER_MAX = 1.5;
    /** A rib ends this far up into the belly's rock. */
    private static final double RIB_EMBED = 3.0;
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
        /** True when the skull's sockets open and at least RIBS_MIN ribs come back into the body: else no fossil. */
        final boolean fits;
        /** The island's designed body and own columns while the shape is worked out; dropped after. */
        private Body b;

        Shape(IslandLayout l) {
            altitude = l.altitude;
            b = new Body(l);
            long h = mix(l.cellHash ^ 0x6C62272E07BB0142L);
            double side = (h & 1L) == 0 ? 1.0 : -1.0;
            roomA = ROOM_MIN + 0.5 * Math.floorMod(h >>> 24, 3L);
            double gap = SOCKET_GAP_MIN + ((h >>> 28) & 1L);
            int ribsWanted = RIBS_MIN + (int) Math.floorMod(h >>> 32, (long) RIBS_SPREAD);
            int tailLen = TAIL_MIN + (int) Math.floorMod(h >>> 40, (long) TAIL_SPREAD);
            double ribR = (h >>> 48 & 1L) == 0 ? RIB_THIN : RIB_THICK;
            long[] c = com.skylore.islands.worldgen.IslandLayout.unwarp(l.centerX, l.centerZ);

            // The skull and its sockets on a ray out from the middle, the sockets looking out along it, and the spine's
            // line through the skull, turned off the ray so the island's middle lies SPINE_OFFSETS of the skull's
            // distance to one side of it and the ribs reach out on the other. Rays are tried from the hash's heading
            // until one whose sockets open cleanly has a line with room for RIBS_MIN ribs that come back into the body,
            // the hash's side first; at most SKULL_TRIES rays with open sockets are tried.
            double heading = ((h >>> 8) & 0xFFFF) * (2.0 * Math.PI / 65536.0);
            double[] skull = null;
            Line best = null;
            for (int k = 0, tried = 0; k < HEADINGS && tried < SKULL_TRIES
                    && (best == null || best.ribs.size() < RIBS_MIN); k++) {
                double a = heading + k * HEADING_STEP;
                double[] found = skullOnRay(l, c[0], c[1], Math.cos(a), Math.sin(a), gap);
                if (found == null) {
                    continue;
                }
                tried++;
                double far = Math.hypot(found[0] - c[0], found[1] - c[1]);
                for (int j = 0; j < 2 * SPINE_OFFSETS.length && (best == null || best.ribs.size() < RIBS_MIN); j++) {
                    double sd = j < SPINE_OFFSETS.length ? side : -side;
                    double turn = -sd * Math.asin(far > 1.0 ? SPINE_OFFSETS[j % SPINE_OFFSETS.length] : 0.0);
                    Line line = line(l, found[0], found[1], found[3] * Math.cos(turn) - found[4] * Math.sin(turn),
                            found[3] * Math.sin(turn) + found[4] * Math.cos(turn), sd, tailLen, ribR, ribsWanted,
                            best == null ? RIBS_MIN : best.ribs.size() + 1);
                    if (best == null || line.ribs.size() > best.ribs.size()) {
                        best = line;
                        skull = found;
                    }
                }
            }
            boolean opens = skull != null;
            if (skull == null) {
                // No ray fits a skull: the island stays ordinary (see fits), the fields only need values.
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
                best = line(l, c[0], c[1], skull[3], skull[4], side, tailLen, ribR, 0, 0);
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
            fits = opens && ribCount >= RIBS_MIN;
            b = null;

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
        private Line line(IslandLayout l, double skullX, double skullZ, double tx, double tz, double side, int tailLen,
                double ribR, int ribsWanted, int minRibs) {
            Line out = new Line();
            out.ux = tx;
            out.uz = tz;
            out.vx = -tz * side;
            out.vz = tx * side;
            double headT = -(roomA + BONE_CLEAR + SPINE_R + 1.0);
            double tailT = Math.min(-tailReach(skullX, skullZ, -tx, -tz), headT - 2.0);
            int points = Math.max(2, (int) Math.ceil((headT - tailT) / 2.0) + 1);
            out.x = new double[points];
            out.y = new double[points];
            out.z = new double[points];
            out.tailFrom = points - 1;
            for (int k = 0; k < points; k++) {
                double t = headT - (headT - tailT) * k / (points - 1);
                double x = skullX + tx * t;
                double z = skullZ + tz * t;
                double y = l.altitude + smoothTop(x, z) - SPINE_DEPTH;
                double fromTail = t - tailT;
                if (fromTail < tailLen) {
                    out.tailFrom = Math.min(out.tailFrom, k);
                    double rise = smoothstep(1.0 - fromTail / tailLen);
                    double tip = l.altitude + topThick(x, z) + TAIL_ABOVE;
                    y += (tip - y) * rise;
                }
                out.x[k] = x;
                out.y[k] = Math.min(y, CEILING - SPINE_R - 1.0);
                out.z[k] = z;
            }
            double ribFrom = headT - 4.0;
            double ribTo = tailT + tailLen + 2.0;
            // Tried from the head back, a third of a spacing apart; after each rib the next try is a full spacing on, at
            // least RIB_SPACING and twice a rib's thickness, so each reads as a rib of its own. Given up once too few
            // tries are left to reach RIBS_MIN.
            out.ribs = new ArrayList<>();
            double spacing = Math.max(RIB_SPACING, 4.0 * ribR);
            for (double t = ribFrom; t >= ribTo && out.ribs.size() < ribsWanted; ) {
                if (out.ribs.size() + Math.floor((t - ribTo) / spacing) + 1 < Math.min(RIBS_MIN, minRibs)) {
                    break;
                }
                double f = (headT - t) / Math.max(1e-6, headT - tailT) * (points - 1);
                int k = Math.max(0, Math.min(points - 2, (int) Math.floor(f)));
                double w = Math.max(0.0, Math.min(1.0, f - k));
                double y = out.y[k] + (out.y[k + 1] - out.y[k]) * w;
                Segments arc = rib(l, skullX + tx * t, y, skullZ + tz * t, ribR, out.vx, out.vz);
                if (arc != null) {
                    out.ribs.add(arc);
                    t -= spacing;
                } else {
                    t -= RIB_SPACING / 3.0;
                }
            }
            return out;
        }

        /**
         * A rib from the spine's axis at (x, y, z), reaching out along (wx, wz), in the upright plane across the spine.
         * First a circular arc down through the body to its widest point, near the rim (RIB_EDGE_NORM of the outline) and
         * RIB_GAP past its radius under the belly there, where the arc turns straight down; then back in under the belly,
         * following it RIB_GAP past the rib's radius, until enough of the rib is in the open; then up into the belly,
         * ending RIB_EMBED into its rock. Where the arc would rise more than RIB_RISE over the spine, its widest point is
         * taken further in. Null when it can't come back in on the island's own columns, under the world top.
         */
        private Segments rib(IslandLayout l, double x, double y, double z, double r, double wx, double wz) {
            double gap = r + RIB_GAP;
            double full = march(x, z, wx, wz, RIB_EDGE_NORM) - r - 1.0;
            for (double reach = full; reach >= RIB_REACH_MIN; reach -= 2.0) {
                // First whether the arc stays low enough, from the one column (cheap); then the rest.
                double centre = underside(x + wx * reach, z + wz * reach);
                if (Double.isNaN(centre)) {
                    continue;
                }
                double roughDrop = y - (centre - gap);
                if (roughDrop > 0.0 && (reach - roughDrop) * (reach - roughDrop) / (2.0 * reach) > RIB_RISE) {
                    continue;
                }
                double under = underAcross(x + wx * reach, z + wz * reach, wz, -wx, r);
                double inner = underside(x + wx * (reach - 2.0), z + wz * (reach - 2.0));
                double outer = underside(x + wx * (reach + 2.0), z + wz * (reach + 2.0));
                // The widest point is where the rib comes straight down, the rib's thickness either side of it: the
                // underside there is about level, not a spire, a dip or the rim rising, or the arc's foot would hang far
                // under the rock beside it.
                if (Double.isNaN(under) || Double.isNaN(inner) || Double.isNaN(outer)
                        || Math.abs(inner - under) > 2.0 * RIB_STEEP || Math.abs(outer - under) > 2.0 * RIB_STEEP) {
                    continue;
                }
                double ey = under - gap;
                double drop = y - ey;
                if (drop <= 0.0) {
                    return null;
                }
                // The circle through the spine's axis with its widest point at (reach, ey): centre (c, ey).
                double c = (reach * reach - drop * drop) / (2.0 * reach);
                double rho = reach - c;
                if (rho - drop > RIB_RISE) {
                    continue;
                }
                return ribFrom(l, x, y, z, r, wx, wz, gap, c, rho, ey);
            }
            return null;
        }

        /** The rib for {@link #rib} once its arc is chosen: centre (c, ey) in the plane, radius rho. */
        private Segments ribFrom(IslandLayout l, double x, double y, double z, double r, double wx, double wz, double gap,
                double c, double rho, double ey) {
            Segments s = new Segments();
            double[] p = {x, y, z};
            int out = 0;
            int all = 0;
            double stride = 1.0 / rho;
            for (double phi = Math.atan2(y - ey, -c) - stride; ; phi -= stride) {
                double a = Math.max(0.0, phi);
                double off = c + rho * Math.cos(a);
                double nx = x + wx * off;
                double ny = ey + rho * Math.sin(a);
                double nz = z + wz * off;
                double[] d = body((int) Math.round(nx), (int) Math.round(nz));
                if (d == null || !ownAround(nx, nz, r) || ny + r > CEILING - 1
                        || ny - r < Math.max(l.altitude - com.skylore.islands.worldgen.IslandLayout.Y_PAD_BELOW
                                + BAND_MARGIN, WORLD_BOTTOM + 1)) {
                    return null;
                }
                all++;
                out += ny + r < l.altitude - d[2] - 1.0 || ny - r > l.altitude + d[1] + 1.0 ? 1 : 0;
                extend(s, p, nx, ny, nz, r, a == 0.0);
                if (a == 0.0) {
                    break;
                }
            }
            // Back in under the belly, then up into it.
            double reach = c + rho;
            int under = 0;
            int steepRun = 0;
            double last = underside(x + wx * reach, z + wz * reach);
            double low = Math.max(l.altitude - com.skylore.islands.worldgen.IslandLayout.Y_PAD_BELOW + BAND_MARGIN,
                    WORLD_BOTTOM + 1);
            for (double off = reach - 1.0; off > reach - RIB_UNDER_MAX * reach - 1.0; off -= 1.0) {
                double nx = x + wx * off;
                double nz = z + wz * off;
                double bottom = underAcross(nx, nz, wz, -wx, r);
                if (Double.isNaN(bottom) || !ownAround(nx, nz, r) || bottom - gap - r < low) {
                    return null;
                }
                // Where the underside drops steeply the rib, thick across it, would reach far under its rock: it passes
                // over a lone steep block, and turns up into the belly before a run of them.
                boolean steep = !Double.isNaN(last) && Math.abs(bottom - last) > RIB_STEEP;
                last = bottom;
                steepRun = steep ? steepRun + 1 : 0;
                if (!steep) {
                    all++;
                    // In the open where the column on the rib's axis has its rock no lower than where the rib hangs.
                    out += underside(nx, nz) >= bottom - 1.0 ? 1 : 0;
                    under++;
                    extend(s, p, nx, bottom - gap, nz, r, false);
                }
                // Up into the belly once enough is in the open.
                if (steepRun >= 2 || under >= RIB_UNDER_MIN && out >= RIB_AIR * all) {
                    if (under < RIB_UNDER_MIN || out < RIB_AIR * all) {
                        return null;
                    }
                    double ex = x + wx * (off - 2.0);
                    double ez = z + wz * (off - 2.0);
                    // Into the rock over the higher of here and there, so a spire's tip there doesn't draw it down.
                    double end = Math.max(underAcross(ex, ez, wz, -wx, r), last);
                    if (Double.isNaN(end) || !ownAround(ex, ez, r)) {
                        return null;
                    }
                    extend(s, p, ex, end + RIB_EMBED, ez, r, true);
                    return s;
                }
            }
            return null;
        }

        /** Adds a segment from the rib's last point {@code p} to (x, y, z) once it is long enough, or at the end. */
        private void extend(Segments s, double[] p, double x, double y, double z, double r, boolean last) {
            if (Math.abs(x - p[0]) + Math.abs(y - p[1]) + Math.abs(z - p[2]) >= 1.5 || last) {
                s.add(p[0], p[1], p[2], x, y, z, r, 0);
                p[0] = x;
                p[1] = y;
                p[2] = z;
            }
        }

        /**
         * The highest of the underside's lowest rock (see {@link #underside}) at block column (x, z) and the columns a
         * rib of radius {@code r} covers either side along unit (ax, az): a rib hung under it is close under the rock in
         * every column it crosses. NaN where any of them has none.
         */
        private double underAcross(double x, double z, double ax, double az, double r) {
            double e = r + 0.5;
            return Math.max(underside(x, z), Math.max(underside(x + ax * e, z + az * e), underside(x - ax * e, z - az * e)));
        }

        /**
         * The y of the lowest rock block of the island's underside at block column (x, z), as the terrain will have it:
         * the island's own body density (see {@link Body#density}) at the corners round it, interpolated as the noise
         * generator does, searched down from over the designed belly. NaN off the outline or where no underside is found.
         */
        private double underside(double x, double z) {
            int cx = (int) Math.round(x);
            int cz = (int) Math.round(z);
            return b.unders.computeIfAbsent(Body.columnKey(cx, cz), k -> findUnderside(cx, cz));
        }

        private double findUnderside(int cx, int cz) {
            double[] d = body(cx, cz);
            if (d == null) {
                return Double.NaN;
            }
            // From the designed underside, down through rock or up through the open to where they meet.
            int y = (int) Math.round(altitude - d[3]);
            int limit = UNDER_SEARCH;
            if (b.solid(cx, y, cz)) {
                while (limit-- > 0 && b.solid(cx, y - 1, cz)) {
                    y--;
                }
            } else {
                while (limit-- > 0 && !b.solid(cx, y, cz)) {
                    y++;
                }
            }
            if (limit < 0 || !b.solid(cx, y, cz)) {
                return Double.NaN;
            }
            for (int k = 2; k <= 6; k++) {
                if (b.solid(cx, y - k, cz)) {
                    return Double.NaN;
                }
            }
            return y;
        }

        /**
         * The skull on the ray from block column (cx, cz) along unit (rx, rz): tried at SKULL_NORM of the outline out,
         * then further in, until its room keeps WALL_INSIDE inside the outline, its column holds the room and its
         * sockets open out along the ray through the side or the belly {@code gap} apart. As {centre x, centre z, floor
         * y, rx, rz, then a, b and opening per socket}, or null when no place on the ray does.
         */
        private double[] skullOnRay(IslandLayout l, double cx0, double cz0, double rx, double rz, double gap) {
            double fwd = march(cx0, cz0, rx, rz, SKULL_NORM);
            for (double t = fwd; t > 0.0; t -= 3.0) {
                double cx = cx0 + rx * t;
                double cz = cz0 + rz * t;
                double[] here = body((int) Math.round(cx), (int) Math.round(cz));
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
                        double[] bb = body((int) Math.round(cx + d * Math.cos(a * Math.PI / 4.0)),
                                (int) Math.round(cz + d * Math.sin(a * Math.PI / 4.0)));
                        topMin = Math.min(topMin, bb == null ? Double.NEGATIVE_INFINITY : bb[1]);
                        bellyMin = Math.min(bellyMin, bb == null ? 0.0 : bb[2]);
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
                if (body(x, z) == null || !own(x, z)) {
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
                double exit = exitAlong(ax, ay, az, rx * flat, -fall * flat, rz * flat);
                if (exit < 0.0 || !underTheTop(ax, ay, az, rx * flat, -fall * flat, rz * flat, exit,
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
                double exit = exitAlong(ax, ay, az, dx, dy, dz);
                if (exit < 0.0 || !underTheTop(ax, ay, az, dx, dy, dz, exit, SOCKET_R, TOP_KEPT)) {
                    return null;
                }
                double ex = ax + dx * exit;
                double ey = ay + dy * exit;
                double ez = az + dz * exit;
                // The last block in the body is on the island's own column (the first past it may be off the outline).
                if (!own((int) Math.round(ex - dx), (int) Math.round(ez - dz))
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

        /** The designed body at block column (x, z) (see {@link #pureBody}), null off the outline. */
        private double[] body(int x, int z) {
            return b.at(x, z);
        }

        /**
         * True when block column (x, z) is on the island's main body and on no other island's body, satellite or islet:
         * read from the outlines alone (as {@link IslandCentre} reads them), never through the full column lookup,
         * which asks for the island's type while it is still being decided.
         */
        private boolean own(int x, int z) {
            return b.own(x, z);
        }

        /**
         * Whole blocks along horizontal unit (dx, dz) from column (x, z) that stay on the island's own body within
         * {@code norm} of its outline; 0 when the first block out already leaves it.
         */
        private double march(double x, double z, double dx, double dz, double norm) {
            double last = 0.0;
            for (int k = 1; k <= 600; k++) {
                int px = (int) Math.round(x + dx * k);
                int pz = (int) Math.round(z + dz * k);
                double[] d = body(px, pz);
                if (d == null || d[0] > norm || !own(px, pz)) {
                    break;
                }
                last = k;
            }
            return last;
        }

        /**
         * How far the spine runs from column (x, z) along horizontal unit (dx, dz): to the furthest block within
         * TAIL_NORM of the outline before it leaves the island's own body or passes SPINE_NORM (it may cross a waist).
         */
        private double tailReach(double x, double z, double dx, double dz) {
            double last = 0.0;
            for (int k = 1; k <= 600; k++) {
                int px = (int) Math.round(x + dx * k);
                int pz = (int) Math.round(z + dz * k);
                double[] d = body(px, pz);
                if (d == null || d[0] > SPINE_NORM || !own(px, pz)) {
                    break;
                }
                if (d[0] <= TAIL_NORM) {
                    last = k;
                }
            }
            return last;
        }

        private double topThick(double x, double z) {
            double[] d = body((int) Math.round(x), (int) Math.round(z));
            return d == null ? 0.0 : d[1];
        }

        /** The designed top thickness averaged over a cross four blocks round (x, z), so the steps don't jag the spine. */
        private double smoothTop(double x, double z) {
            return (topThick(x, z) + topThick(x + 4, z) + topThick(x - 4, z) + topThick(x, z + 4) + topThick(x, z - 4)) / 5.0;
        }

        /** True when the columns a bone of radius {@code r} round (x, z) covers are all the island's own. */
        private boolean ownAround(double x, double z, double r) {
            double e = r + 0.5;
            return own((int) Math.round(x), (int) Math.round(z)) && own((int) Math.round(x + e), (int) Math.round(z))
                    && own((int) Math.round(x - e), (int) Math.round(z)) && own((int) Math.round(x), (int) Math.round(z + e))
                    && own((int) Math.round(x), (int) Math.round(z - e));
        }

        /** As {@link HoneycombIsland#exitAlong}, over the fossil's own designed body. */
        private double exitAlong(double x, double y, double z, double dx, double dy, double dz) {
            for (int k = 1; k <= 200; k++) {
                double[] d = body((int) Math.round(x + dx * k), (int) Math.round(z + dz * k));
                double py = y + dy * k - altitude;
                if (d == null || py > d[1] || py < -d[3]) {
                    return k;
                }
            }
            return -1.0;
        }

        /** As {@link HoneycombIsland#underTheTop}, over the fossil's own designed body, the roof {@code kept} under the top. */
        private boolean underTheTop(double x, double y, double z, double dx, double dy, double dz, double exit, double rad,
                double kept) {
            double roof = rad / HoneycombIsland.VERTICAL + kept;
            for (int k = 0; k <= exit; k++) {
                double[] d = body((int) Math.round(x + dx * k), (int) Math.round(z + dz * k));
                if (d == null) {
                    return true;
                }
                if (y + dy * k - altitude + roof > d[1]) {
                    return false;
                }
            }
            return true;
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
     * The fossil island's designed body at block column (x, z): {normDist, top thickness, belly depth under the
     * altitude with its detail noise, the same with the stalactite spires}, or null off the outline. Worked out from
     * the fossil's own top and the plain belly, never through the type: the shape is worked out while the type is still
     * being decided.
     */
    static double[] pureBody(IslandLayout l, int x, int z) {
        double wx = x + com.skylore.islands.worldgen.IslandLayout.warpOffsetX(x, z);
        double wz = z + com.skylore.islands.worldgen.IslandLayout.warpOffsetZ(x, z);
        double dx = wx - l.centerX;
        double dz = wz - l.centerZ;
        double n = Math.hypot(dx, dz) / Volcano.effectiveRadius(l, Math.atan2(dz, dx));
        if (n >= 1.0) {
            return null;
        }
        double smooth = Math.cos(n * (Math.PI / 2.0));
        double macro = IslandVolume.surfaceNoise2D(x, z);
        double top = top(l, smooth, macro, IslandSurface.topSurfaceNoise(x, z), x, z);
        double raw = IslandVolume.bottomBase(l, smooth, macro);
        double spire = com.skylore.islands.worldgen.IslandLayout.isLargeLand(l)
                ? IslandVolume.spireDepth(x, z, smooth, raw) : 0.0;
        double belly = raw + com.skylore.islands.worldgen.density.CellularIslandDensityFunction.FastNoise.noise3D(x * 0.06,
                (l.altitude - raw) * 0.06, z * 0.06, 301) * IslandVolume.DETAIL_NOISE * smooth;
        return new double[] {n, top, belly, belly + spire};
    }

    /**
     * The other islands that may hold a column of {@code l}'s outline: those of the cells within reach of its centre and
     * the far ones reaching them, whose own reach meets {@code l}'s.
     */
    private static IslandLayout[] neighbours(IslandLayout l) {
        int cellSize = SkyloreConfig.cellSize();
        int minAlt = SkyloreConfig.minIslandAltitude();
        int maxAlt = SkyloreConfig.maxIslandAltitude();
        int minRad = SkyloreConfig.minIslandRadius();
        int maxRad = SkyloreConfig.maxIslandRadius();
        int reach = com.skylore.islands.worldgen.IslandLayout.maxHorizontalReach(maxRad);
        double mine = l.baseRadius * com.skylore.islands.worldgen.IslandLayout.MAX_SHAPE_SCALE;
        java.util.LinkedHashSet<IslandLayout> found = new java.util.LinkedHashSet<>();
        int span = reach / cellSize + 2;
        int cellX = Math.floorDiv(l.centerX, cellSize);
        int cellZ = Math.floorDiv(l.centerZ, cellSize);
        for (int ox = -span; ox <= span; ox++) {
            for (int oz = -span; oz <= span; oz++) {
                IslandLayout other = com.skylore.islands.worldgen.IslandLayout.layoutForCell(cellX + ox, cellZ + oz, cellSize,
                        minAlt, maxAlt, minRad, maxRad);
                if (other == null || other.cellX == l.cellX && other.cellZ == l.cellZ) {
                    continue;
                }
                double theirs = other.baseRadius * (other.mega ? com.skylore.islands.worldgen.IslandLayout.MEGA_RADIUS_SCALE
                        : com.skylore.islands.worldgen.IslandLayout.MAX_SHAPE_SCALE) * 1.45 + 60.0;
                if (Math.hypot(other.centerX - l.centerX, other.centerZ - l.centerZ) <= mine + theirs) {
                    found.add(other);
                }
            }
        }
        return found.toArray(new IslandLayout[0]);
    }

    /**
     * The designed body and own columns of one island, kept per column while its shape is worked out. Worked out from
     * the outlines alone, never through a type, so a shape that {@code fits} builds may use it (the cascade's does too).
     */
    static final class Body {
        private static final double[] OFF = new double[0];
        private final IslandLayout l;
        private final Map<Long, double[]> bodies = new HashMap<>();
        private final Map<Long, Boolean> owns = new HashMap<>();

        Body(IslandLayout l) {
            this.l = l;
        }

        /**
         * A map key for block column (x, z), mixed so its hash spreads: the plain packed key hashes to x ^ z, which puts
         * every diagonal of nearby columns in one bucket.
         */
        static long columnKey(int x, int z) {
            return (((long) x << 32) ^ (z & 0xFFFFFFFFL)) * 0x9E3779B97F4A7C15L;
        }

        double[] at(int x, int z) {
            double[] d = bodies.computeIfAbsent(columnKey(x, z), k -> {
                double[] p = pureBody(l, x, z);
                return p == null ? OFF : p;
            });
            return d == OFF ? null : d;
        }

        boolean own(int x, int z) {
            return owns.computeIfAbsent(columnKey(x, z), k -> ownHere(x, z));
        }

        /** The other islands whose outlines, satellites or islets may reach this island's: found once. */
        private IslandLayout[] others;

        private boolean ownHere(int x, int z) {
            double wx = x + com.skylore.islands.worldgen.IslandLayout.warpOffsetX(x, z);
            double wz = z + com.skylore.islands.worldgen.IslandLayout.warpOffsetZ(x, z);
            double dx = wx - l.centerX;
            double dz = wz - l.centerZ;
            if (Volcano.bodyNorm(l, dx, dz, Math.atan2(dz, dx)) < 0.0) {
                return false;
            }
            if (others == null) {
                others = neighbours(l);
            }
            for (IslandLayout other : others) {
                if (com.skylore.islands.worldgen.IslandLayout.columnOnIslandOrExtra(other, wx, wz)) {
                    return false;
                }
            }
            return true;
        }

        /** Corner densities per corner column, by row from the world's bottom; NaN where not yet worked out. */
        private final Map<Long, double[]> corners = new HashMap<>();
        private static final int ROWS = 64;
        /** The underside's lowest rock per column, as {@link Shape#underside} finds it. */
        final Map<Long, Double> unders = new HashMap<>();

        /**
         * The island's own body density at a terrain corner (x, z multiples of 4, y of 8 from the world's bottom), as
         * {@link IslandVolume} works it out for a fossil's body away from the skull (no features, no other islands):
         * -1 off the outline and past the body's fade.
         */
        double density(int x, int y, int z) {
            int row = (y - WORLD_BOTTOM) >> 3;
            if (row < 0 || row >= ROWS) {
                return -1.0;
            }
            double[] column = corners.computeIfAbsent(columnKey(x, z), k -> {
                double[] fresh = new double[ROWS];
                Arrays.fill(fresh, Double.NaN);
                return fresh;
            });
            if (!Double.isNaN(column[row])) {
                return column[row];
            }
            double v = -1.0;
            double[] d = at(x, z);
            if (d != null) {
                double smooth = Math.cos(d[0] * (Math.PI / 2.0));
                double bottomBase = d[3] - (d[2] - IslandVolume.bottomBase(l, smooth, IslandVolume.surfaceNoise2D(x, z)));
                double top = d[1];
                double dy = y - l.altitude;
                if (dy <= top + IslandVolume.FADE_BLOCKS && dy >= -(bottomBase + IslandVolume.DETAIL_NOISE * smooth)
                        - IslandVolume.FADE_BLOCKS) {
                    double noise = com.skylore.islands.worldgen.density.CellularIslandDensityFunction.FastNoise.noise3D(
                            x * 0.04, y * 0.04, z * 0.04, 501) * IslandVolume.BODY_NOISE;
                    if (dy > top) {
                        v = noise - (dy - top) / IslandVolume.FADE_BLOCKS;
                    } else {
                        double detail = com.skylore.islands.worldgen.density.CellularIslandDensityFunction.FastNoise.noise3D(
                                x * 0.06, y * 0.06, z * 0.06, 301) * IslandVolume.DETAIL_NOISE;
                        double bottom = bottomBase + detail * smooth;
                        if (dy >= -bottom) {
                            double vert = dy > 0.0 ? 1.0 - dy / Math.max(1.0, top) : 1.0 - (-dy) / Math.max(1.0, bottom);
                            double edge = Math.min(top - dy, dy + bottom);
                            v = Math.max(smooth * vert + noise, noise + (edge < IslandVolume.FADE_BLOCKS
                                    ? edge / IslandVolume.FADE_BLOCKS : IslandVolume.rimDeepRamp(d[0])));
                        } else {
                            v = noise - (-dy - bottom) / IslandVolume.FADE_BLOCKS;
                        }
                    }
                }
            }
            column[row] = v;
            return v;
        }

        /** True for rock of the island's own body at block (x, y, z), interpolated between corners as the terrain is. */
        boolean solid(int x, int y, int z) {
            int x0 = Math.floorDiv(x, 4) * 4;
            int z0 = Math.floorDiv(z, 4) * 4;
            int y0 = WORLD_BOTTOM + Math.floorDiv(y - WORLD_BOTTOM, 8) * 8;
            double tx = (x - x0) / 4.0;
            double tz = (z - z0) / 4.0;
            double ty = (y - y0) / 8.0;
            double bottom = lerp(tz, lerp(tx, density(x0, y0, z0), density(x0 + 4, y0, z0)),
                    lerp(tx, density(x0, y0, z0 + 4), density(x0 + 4, y0, z0 + 4)));
            double top = lerp(tz, lerp(tx, density(x0, y0 + 8, z0), density(x0 + 4, y0 + 8, z0)),
                    lerp(tx, density(x0, y0 + 8, z0 + 4), density(x0 + 4, y0 + 8, z0 + 4)));
            return lerp(ty, bottom, top) > 0.0;
        }

        private static double lerp(double t, double a, double b) {
            return a + t * (b - a);
        }
    }

    /** The designed top thickness at column (x, z), 0 off the body. */
    static double topAt(IslandLayout l, double x, double z) {
        double[] b = pureBody(l, (int) Math.round(x), (int) Math.round(z));
        return b == null ? 0.0 : b[1];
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

    /**
     * The shapes, shared by every thread. A shape depends on the layout and the island band only, so it is kept across
     * other config changes: it takes milliseconds to work out, and a changed chance would otherwise work every one out
     * again.
     */
    private static final SharedIslandBuilds<Shape> SHARED = new SharedIslandBuilds<>(Shape::new, false);

    /**
     * True where no carver may cut on fossil island {@code l}: every block the skull's light engine may enter (within
     * LIGHT_REACH of the room's or a socket's designed wall, inside the engine's box round the carve). The lights are
     * worked out from the terrain noise fill makes, so a carver cave there would be dark ground they never saw.
     */
    static boolean keepsCarversOut(IslandLayout l, int x, int y, int z) {
        Shape s = shape(l);
        int pad = 2 + DarkSpaceLights.CELL_H;
        return x >= s.carveMinX - pad && x <= s.carveMaxX + pad && z >= s.carveMinZ - pad && z <= s.carveMaxZ + pad
                && y >= s.carveMinY - 2 && y <= s.carveMaxY + 2 && s.skullDistance(x, y, z) <= LIGHT_REACH;
    }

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
     * True when a fossil fits island {@code l}: its skull's sockets open cleanly and at least RIBS_MIN ribs come back
     * into the body. The shape is worked out here, once for every thread and kept on the layout (a chance changed later
     * leaves it as it is), from the outlines and the island's own body alone, so it never asks for the island's type,
     * which is still being decided.
     */
    public static boolean fits(IslandLayout l) {
        if (l.typeShape instanceof Shape s) {
            return s.fits;
        }
        long key = (SharedIslandBuilds.layoutStamp() * 31L
                ^ (((long) l.cellX << 32) ^ (l.cellZ & 0xFFFFFFFFL))) * 0x9E3779B97F4A7C15L;
        Boolean known = FITS.get(key);
        if (known != null) {
            return known;
        }
        boolean fits = shape(l).fits;
        if (FITS.size() >= FITS_KEPT) {
            FITS.clear();
        }
        FITS.put(key, fits);
        return fits;
    }

    /**
     * Whether a fossil fits each island asked about lately, by world, layout config and cell: the type is worked out
     * again on every new layout object and every config change, and the answer depends on neither, so the shape is not
     * worked out again just for it once the shared one has been pushed out. Dropped whole past FITS_KEPT.
     */
    private static final java.util.concurrent.ConcurrentHashMap<Long, Boolean> FITS =
            new java.util.concurrent.ConcurrentHashMap<>();
    private static final int FITS_KEPT = 1 << 16;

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
        FITS.clear();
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
