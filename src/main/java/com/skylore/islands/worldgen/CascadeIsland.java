package com.skylore.islands.worldgen;

import com.skylore.islands.config.SkyloreConfig;
import com.skylore.islands.worldgen.density.CellularIslandDensityFunction.IslandLayout;
import com.skylore.islands.worldgen.density.CellularIslandDensityFunction.WaterColumn;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

import java.util.Arrays;

/**
 * Cascade islands: a lake on the island spills over a notch and down a tall face into a pool on a lower shelf, with a
 * cave in the face behind the falling water.
 *
 * <p>Everything here is a pure function of the layout and the block position. The shape ({@link Shape}) is worked out
 * once per island in block space round the unwarped centre, along one of the four axes ({@code along} out from the
 * centre, {@code across} to its left): the face stands at {@code along = F}, the shelf runs out from it to the outline
 * between two side walls, the lake lies behind the face with its notch running out to it, and the fall drops down the
 * three columns just past the notch into the pool at the face's foot. Terrain shapes the bulk ({@link #top} lowers the
 * shelf and sinks the lake, {@link #shapeColumn} makes the face and side walls sheer and cuts the cave); the water
 * columns ({@link #waterColumn}) own every block containment depends on: the lake's and pool's water, their dry rims
 * (a floor patch over the water level, which noise fill turns into stone) and the fall between them, as a rim
 * waterfall's lip and catch pool are.
 *
 * <p>The water is ordinary vanilla water already settled when the chunk is made: sources in the lake, the notch and the
 * pool, each with water or stone on all four sides; the fall's top cell flowing (amount 7) beside the notch's last
 * sources and falling cells under it, standing on the pool's sources. Falling water over water spreads neither down nor
 * sideways, so the curtain sheds nothing off the face, and FlowingFluidMixin lets water fall into open air only in the
 * three fall columns ({@link #isFallBlock}).
 */
public final class CascadeIsland {
    /** Highest block a cascade island may reach. */
    private static final int CEILING = 304;
    /** The pool lies at least this far under the lake, at most MIN_DROP + DROP_SPREAD - 1. */
    static final int MIN_DROP = 30;
    private static final int DROP_SPREAD = 31;
    /** The lake's surface sits this share of the plain island top over the altitude. */
    private static final double LAKE_SHARE = 0.6;
    /**
     * The face stands this share of the outline's reach along the axis out from the centre, moved by up to two blocks
     * so its last row of body falls on a column of terrain corners (see {@link Cliff}).
     */
    static final double FACE_SHARE = 0.55;
    /** Lake radius: LAKE_R_MIN to LAKE_R_MIN + LAKE_R_SPREAD - 1. */
    private static final int LAKE_R_MIN = 8;
    private static final int LAKE_R_SPREAD = 5;
    /** The lake is LAKE_DEPTH deep in the middle, 1 at its edge. */
    static final int LAKE_DEPTH = 4;
    /** The lake's edge stands this far behind the face: the notch runs from it out to the face. */
    private static final int NOTCH_RUN = 5;
    /** The notch, the fall and its curtain are 2 * NOTCH_HALF + 1 columns across. */
    static final int NOTCH_HALF = 1;
    /** The notch's water is this deep. */
    static final int NOTCH_DEPTH = 2;
    /** The lake's and the pool's dry rims are this many columns wide. */
    static final int RIM = 2;
    /**
     * The banks round the lake stand this far over its water, rising or falling from there at BANK_SLOPE, and blend
     * back into the plain top over BANK_REACH blocks past the lake's rim.
     */
    private static final int BANK_RISE = 2;
    private static final double BANK_SLOPE = 0.6;
    private static final double BANK_REACH = 14.0;
    /** The shelf's half-width between its side walls: SHELF_HALF_MIN to SHELF_HALF_MIN + SHELF_HALF_SPREAD - 1. */
    private static final int SHELF_HALF_MIN = 10;
    private static final int SHELF_HALF_SPREAD = 5;
    /** Pool radius: POOL_R_MIN to POOL_R_MIN + POOL_R_SPREAD - 1. */
    private static final int POOL_R_MIN = 5;
    private static final int POOL_R_SPREAD = 2;
    /** The pool's water is this deep. */
    static final int POOL_DEPTH = 3;
    /** Air over the fall's spill, so the face's top edge never roofs it. */
    private static final int FALL_AIR_ABOVE = 3;
    /** Air over the lake's and the notch's water, so no bank ground roofs their edges. */
    private static final int LAKE_AIR_ABOVE = 2;
    /** Air over the pool's water: the shelf's top block over it is cleared. */
    private static final int POOL_AIR_ABOVE = 2;
    /** The shelf's belly reaches at least this far under the pool's bed round the pool. */
    static final int BELLY_UNDER_POOL = 16;
    /** Away from the pool the shelf thins to SHELF_MIN_THICK over SHELF_TAPER blocks. */
    private static final int SHELF_MIN_THICK = 10;
    private static final double SHELF_TAPER = 10.0;
    /** The face and side walls hold the body's density down within FACE_SOFT blocks inside them (see {@link Cliff}). */
    private static final double FACE_SOFT = 4.0;

    /**
     * The cave and the walkway in front of it are one room, from along F - ROOM_DEPTH + 1 to F (the walkway is its
     * front WALKWAY_DEPTH rows, behind the curtain), open out through the face. Its floor block is the pool's level
     * plus one. The room is designed ROOM_HALF columns either side and ROOM_HEIGHT blocks high: interpolated over
     * corners 4 across and 8 up, a box's corners pull in, and this size keeps the floor exactly on its block over the
     * middle seven columns at every corner phase, at least 9 columns clear across and 12 high there.
     */
    static final int ROOM_DEPTH = 12;
    static final int WALKWAY_DEPTH = 4;
    static final int ROOM_HALF = 6;
    static final int ROOM_HEIGHT = 12;
    /** The room's back wall stands this much further back than its depth, for the same reason. */
    private static final int ROOM_BACK_SPARE = 3;
    /** Blocks per unit of the room's carve across its walls and up through its floor and roof. */
    private static final double ROOM_WALL_SOFT = 1.0;
    private static final double ROOM_FLOOR_SOFT = 8.0;

    /** Water column parts. */
    static final int NONE = 0;
    static final int LAKE = 1;
    static final int BANK = 2;
    static final int NOTCH = 3;
    static final int NOTCH_SIDE = 4;
    static final int FALL = 5;
    static final int POOL = 6;
    static final int POOL_RIM = 7;

    /** The four axes, as unit vectors in x and z. */
    private static final int[][] AXES = {{1, 0}, {0, 1}, {-1, 0}, {0, -1}};

    private static final long SHAPE_SALT = 0x1B873593A54FF53AL;
    private static final long PAINT_SALT = 0x5BE0CD19137E2179L;
    private static final long DECOR_SALT = 0x6A09E667BB67AE85L;
    private static final int[] NO_INTS = new int[0];

    private CascadeIsland() {
    }

    /** The highest Y a water column holds water or air at ({@link IslandWater#couldHaveWaterAtY}). */
    private static final int WATER_CEILING = 300;

    /**
     * True when the island sits high enough for the pool, at the shortest drop, to stay above the lowest islands, low
     * enough for the lake and the air over its fall to stay under the highest water a column holds, and its shape fits
     * on one of the four axes: every water, rim and cave column on the island's own columns (by the
     * outlines alone, never through the type, which is still being decided) with own columns round each.
     */
    public static boolean fits(IslandLayout l) {
        int lakeY = l.altitude + lakeDy(l);
        if (lakeY - MIN_DROP < SkyloreConfig.minIslandAltitude() || lakeY + FALL_AIR_ABOVE > WATER_CEILING) {
            return false;
        }
        if (l.typeShape instanceof Shape s) {
            return s.valid;
        }
        long key = (SharedIslandBuilds.layoutStamp() * 31L
                ^ (((long) l.cellX << 32) ^ (l.cellZ & 0xFFFFFFFFL))) * 0x9E3779B97F4A7C15L;
        Boolean known = FITS.get(key);
        if (known != null) {
            return known;
        }
        boolean fits = shape(l).valid;
        if (FITS.size() >= FITS_KEPT) {
            FITS.clear();
        }
        FITS.put(key, fits);
        return fits;
    }

    /** Whether a shape fits each island asked about lately, by world, layout config and cell (see FossilIsland's). */
    private static final java.util.concurrent.ConcurrentHashMap<Long, Boolean> FITS =
            new java.util.concurrent.ConcurrentHashMap<>();
    private static final int FITS_KEPT = 1 << 16;

    /** Height of the lake's surface over the altitude. */
    static int lakeDy(IslandLayout l) {
        return (int) Math.round(LAKE_SHARE * IslandSurface.plainIslandHeight(l));
    }

    // ---- shape -----------------------------------------------------------------------------------------------

    /** The island's shape, worked out once per island from the layout and the outlines. Never written after. */
    static final class Shape {
        /** False when no axis fits the shape: the island keeps its plain top and holds no water of its own. */
        boolean valid;
        final int altitude;
        /** The block column under the centre, and the axis as unit vectors in x and z. */
        final int cx;
        final int cz;
        int ax;
        int az;
        /** The face's along: the last body row before the shelf. */
        int face;
        final int lakeY;
        final int poolY;
        final int lakeR;
        /** The lake's middle, along the axis. */
        int lakeA;
        final int shelfHalf;
        final int poolR;
        /** The pool's middle, along the axis. */
        int poolA;
        /** Bounds of every water and rim column, in (along, across). */
        int minAlong;
        int maxAlong;
        int maxAcross;

        Shape(IslandLayout l) {
            altitude = l.altitude;
            long[] c = com.skylore.islands.worldgen.IslandLayout.unwarp(l.centerX, l.centerZ);
            cx = (int) c[0];
            cz = (int) c[1];
            long h = mix(l.cellHash ^ SHAPE_SALT);
            lakeY = l.altitude + lakeDy(l);
            int drop = Math.min(MIN_DROP + (int) Math.floorMod(h >>> 8, (long) DROP_SPREAD),
                    lakeY - SkyloreConfig.minIslandAltitude());
            poolY = lakeY - drop;
            lakeR = LAKE_R_MIN + (int) Math.floorMod(h >>> 16, (long) LAKE_R_SPREAD);
            shelfHalf = SHELF_HALF_MIN + (int) Math.floorMod(h >>> 24, (long) SHELF_HALF_SPREAD);
            poolR = POOL_R_MIN + (int) Math.floorMod(h >>> 32, (long) POOL_R_SPREAD);
            int start = (int) ((h >>> 40) & 3);
            FossilIsland.Body body = new FossilIsland.Body(l);
            for (int k = 0; k < 4 && !valid; k++) {
                int[] axis = AXES[(start + k) & 3];
                ax = axis[0];
                az = axis[1];
                int share = (int) Math.round(FACE_SHARE * Volcano.effectiveRadius(l, Math.atan2(az, ax)));
                // The face's row on a corner column: x (or z) a multiple of the corner spacing.
                int onCorner = ax != 0 ? -cx * ax : -cz * az;
                face = share + Math.floorMod(onCorner - share + 2, DarkSpaceLights.CELL_H) - 2;
                lakeA = face - NOTCH_RUN - lakeR;
                poolA = face + 1 + poolR;
                minAlong = lakeA - lakeR - RIM - 1;
                maxAlong = poolA + poolR + RIM + 1;
                maxAcross = Math.max(Math.max(lakeR, poolR) + RIM + 1, NOTCH_HALF + 2);
                valid = fitsHere(body);
            }
        }

        /** True when every water, rim and room column is on the island's own columns, with own columns round each. */
        private boolean fitsHere(FossilIsland.Body body) {
            int reach = Math.max(maxAcross, ROOM_HALF + 2);
            for (int along = Math.min(minAlong, face - ROOM_DEPTH - ROOM_BACK_SPARE - 2); along <= maxAlong; along++) {
                for (int across = -reach; across <= reach; across++) {
                    boolean water = part(along, across) != NONE;
                    boolean room = inRoomReach(along, across);
                    if (!water && !room) {
                        continue;
                    }
                    int x = x(along, across);
                    int z = z(along, across);
                    if (!body.own(x, z)) {
                        return false;
                    }
                    if (water && !(body.own(x + 1, z) && body.own(x - 1, z) && body.own(x, z + 1) && body.own(x, z - 1))) {
                        return false;
                    }
                    if (room && along <= face) {
                        // Rock under the room's floor: the belly reaches well under it.
                        double[] d = body.at(x, z);
                        if (d == null || altitude - d[2] > poolY - 8) {
                            return false;
                        }
                    }
                }
            }
            return true;
        }

        int along(int x, int z) {
            return (x - cx) * ax + (z - cz) * az;
        }

        int across(int x, int z) {
            return -(x - cx) * az + (z - cz) * ax;
        }

        int x(int along, int across) {
            return cx + along * ax - across * az;
        }

        int z(int along, int across) {
            return cz + along * az + across * ax;
        }

        /** Signed blocks from the shelf's walls (the face and the two side walls): negative on the shelf. */
        double slot(int along, int across) {
            return Math.max(face + 0.5 - along, Math.abs(across) - (shelfHalf - 0.5));
        }

        /** Which water column part (along, across) is, {@link #NONE} for none. */
        int part(int along, int across) {
            if (along < minAlong || along > maxAlong || Math.abs(across) > maxAcross) {
                return NONE;
            }
            int side = Math.abs(across);
            if (along > face) {
                if (along == face + 1 && side <= NOTCH_HALF) {
                    return FALL;
                }
                int da = along - poolA;
                double d2 = da * da + across * across;
                double pool = poolR + 0.5;
                if (d2 < pool * pool) {
                    return POOL;
                }
                return d2 < (pool + RIM) * (pool + RIM) ? POOL_RIM : NONE;
            }
            int la = along - lakeA;
            double l2 = la * la + across * across;
            double lake = lakeR + 0.5;
            if (l2 < lake * lake) {
                return LAKE;
            }
            if (along > lakeA && side <= NOTCH_HALF) {
                return NOTCH;
            }
            if (along > lakeA && side == NOTCH_HALF + 1) {
                return NOTCH_SIDE;
            }
            return l2 < (lake + RIM) * (lake + RIM) ? BANK : NONE;
        }

        /** The lake's bed block at (along, across): LAKE_DEPTH under the water in the middle, 1 at the edge. */
        int lakeBed(int along, int across) {
            double t = Math.hypot(along - lakeA, across) / (lakeR + 0.5);
            return lakeY - Math.max(1, (int) Math.round(LAKE_DEPTH * (1.0 - t * t)));
        }

        /** True on the room's designed columns, its back spare included. */
        boolean inRoom(int along, int across) {
            return along <= face && along > face - ROOM_DEPTH - ROOM_BACK_SPARE && Math.abs(across) <= ROOM_HALF;
        }

        /** True where the room's carve reaches the column: past its walls by a block, and out over the shelf. */
        boolean inRoomReach(int along, int across) {
            return along <= face + 4 && along >= face - ROOM_DEPTH - ROOM_BACK_SPARE - 1 && Math.abs(across) <= ROOM_HALF + 2;
        }

        /** The floor block of the room. */
        int floorY() {
            return poolY + 1;
        }

        /** Depth under the altitude the shelf's belly reaches at (along, across). */
        double shelfBelly(int along, int across) {
            double fromPool = Math.hypot(along - poolA, across) - (poolR + 0.5 + RIM);
            double t = Math.max(0.0, Math.min(1.0, fromPool / SHELF_TAPER));
            double underPool = poolY - POOL_DEPTH - BELLY_UNDER_POOL;
            double thin = poolY + 1 - SHELF_MIN_THICK;
            return altitude - (underPool + (thin - underPool) * t * t * (3.0 - 2.0 * t));
        }
    }

    private static long mix(long h) {
        h *= 0xC2B2AE3D27D4EB4FL;
        h ^= h >>> 33;
        h *= 0xFF51AFD7ED558CCDL;
        return h ^ h >>> 33;
    }

    /**
     * The shapes, shared by every thread. A shape depends on the layout and the island band only (the outlines of this
     * island and its neighbours), so it is kept across other config changes.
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

    /** Drops the shared shapes and decor, so the next ask works them out again (test hook). */
    static void forgetShared() {
        SHARED.forget();
        SHARED_DECOR.forget();
        FITS.clear();
    }

    // ---- terrain ---------------------------------------------------------------------------------------------

    /**
     * Top thickness of a cascade island at block column (x, z): the plain top with plain steps, under the world top;
     * round the lake, banks BANK_RISE over its water sloping at BANK_SLOPE and blended back into the plain top within
     * BANK_REACH; the lake and the notch sunk to their beds; the shelf, the pool included, at the pool's level plus one
     * (the water columns fill the pool).
     */
    static double top(IslandLayout l, double smoothHoriz, double macroNoise, double topSurfaceNoise, int x, int z) {
        double plain = Math.min(SpireIsland.plainTop(l, smoothHoriz, macroNoise, topSurfaceNoise, x, z),
                CEILING - l.altitude);
        Shape s = shape(l);
        if (!s.valid) {
            return plain;
        }
        int along = s.along(x, z);
        int across = s.across(x, z);
        if (s.slot(along, across) < 0.0) {
            // Half a block over the floor block, so the shelf's top block is its own at block level.
            return s.poolY + 1.5 - s.altitude;
        }
        int part = s.part(along, across);
        if (part == LAKE) {
            return s.lakeBed(along, across) - s.altitude;
        }
        if (part == NOTCH) {
            return s.lakeY - NOTCH_DEPTH - s.altitude;
        }
        double out = Math.max(0.0, Math.hypot(along - s.lakeA, across) - (s.lakeR + 0.5 + RIM));
        if (out >= BANK_REACH) {
            return plain;
        }
        double bank = s.lakeY + BANK_RISE - s.altitude;
        double near = Math.max(Math.min(plain, bank + BANK_SLOPE * out), bank - BANK_SLOPE * out);
        double t = out / BANK_REACH;
        return near + (plain - near) * t * t * (3.0 - 2.0 * t);
    }

    /**
     * The shelf's body and the face, side walls and room cut into the body at block column (x, z) of {@code l}: shelf
     * columns are a plain slab (no noise, full density through the middle) with a belly at least BELLY_UNDER_POOL under
     * the pool's bed round the pool; the columns within FACE_SOFT of the walls and the room's columns carry
     * {@link Cliff}.
     */
    static void shapeColumn(IslandVolume.ColumnContrib c, IslandLayout l, int x, int z) {
        Shape s = shape(l);
        if (!s.valid) {
            return;
        }
        int along = s.along(x, z);
        int across = s.across(x, z);
        double slot = s.slot(along, across);
        boolean room = s.inRoomReach(along, across);
        if (slot >= FACE_SOFT && !room) {
            return;
        }
        c.deepRamp = 1.0;
        if (slot < 0.0) {
            // A slab whose density is the distance to its top or belly over the fade: its top falls exactly on its
            // plane between corners, the same at every one.
            c.smoothHoriz = 0.0;
            c.setNoiseScale(0.0);
            c.bottomBase = Math.max(c.bottomBase, s.shelfBelly(along, across));
            c.maxBottom = c.bottomBase;
        }
        c.chamber = new Cliff(s, along, across, slot, room);
    }

    /**
     * The cut in one column near the shelf's walls or in the room. Over the shelf's top, past the fade over its slab,
     * every shelf corner is -1; a body corner {@code s} blocks in from a wall's plane (s under FACE_SOFT) is held to
     * s / (FACE_SOFT - s), which puts the interpolated wall on its plane between it and the shelf corner FACE_SOFT
     * further out. The face's last body row is a corner column (s = 1/2), so the face stands plumb at its plane at every
     * height and never leans out over the fall or the pool; the side walls, wherever their corners fall, stand at their
     * plane or up to two blocks back in the body. The room is a box: the highest of its floor's, roof's and walls'
     * planes, each the signed distance over its softness. An islet over the column is left whole.
     */
    static final class Cliff extends GeodeIsland.Chamber {
        private final double faceCut;
        private final double shelfTopDy;
        /** The room's walls in this column (back and sides), +infinity off the room. */
        private final double roomWalls;
        private final double floorDy;
        private final double roofDy;

        Cliff(Shape s, int along, int across, double slot, boolean room) {
            faceCut = slot > 0.0 && slot < FACE_SOFT ? slot / (FACE_SOFT - slot) : Double.POSITIVE_INFINITY;
            shelfTopDy = s.poolY + 1.5 - s.altitude;
            floorDy = s.poolY + 1.5 - s.altitude;
            roofDy = floorDy + ROOM_HEIGHT;
            roomWalls = room ? Math.max(Math.abs(across) - (ROOM_HALF + 0.5),
                    (s.face - ROOM_DEPTH - ROOM_BACK_SPARE + 0.5) - along) / ROOM_WALL_SOFT : Double.POSITIVE_INFINITY;
            carveHoriz = Double.POSITIVE_INFINITY;
            crackHoriz = Double.POSITIVE_INFINITY;
            crackFloorDy = Double.NEGATIVE_INFINITY;
            reachTopDy = Double.POSITIVE_INFINITY;
            reachBottomDy = Math.min(shelfTopDy, floorDy - ROOM_FLOOR_SOFT) - 1.0;
        }

        private double room(double dy) {
            if (roomWalls == Double.POSITIVE_INFINITY) {
                return Double.POSITIVE_INFINITY;
            }
            double r = Math.max(Math.max((floorDy - dy) / ROOM_FLOOR_SOFT, (dy - roofDy) / ROOM_FLOOR_SOFT), roomWalls);
            return Math.max(-1.0, Math.min(1.0, r));
        }

        @Override
        public double carveAt(double dy) {
            return room(dy);
        }

        @Override
        public double cut(double body, double dy) {
            double v = dy > shelfTopDy ? Math.min(body, faceCut) : body;
            return Math.min(v, room(dy));
        }
    }

    /**
     * The water column at block column (x, z) of {@code l}, or null: the lake's and the notch's water, their dry banks,
     * the fall (the pool's water, the spill at the lake's level, falling water between), the pool and its dry rim. Rims
     * and banks hold no water: their seabed stands a block over the water level, so noise fill lays stone up to it.
     */
    public static WaterColumn waterColumn(IslandLayout l, int x, int z) {
        Shape s = shape(l);
        if (!s.valid) {
            return null;
        }
        int along = s.along(x, z);
        int across = s.across(x, z);
        switch (s.part(along, across)) {
            case LAKE: {
                int bed = s.lakeBed(along, across);
                return new WaterColumn(bed, s.lakeY, false, bed - WaterColumn.FLOOR_PATCH_DEPTH, WaterColumn.NO_SPILL,
                        s.lakeY + LAKE_AIR_ABOVE);
            }
            case NOTCH: {
                int bed = s.lakeY - NOTCH_DEPTH;
                return new WaterColumn(bed, s.lakeY, false, bed - WaterColumn.FLOOR_PATCH_DEPTH, WaterColumn.NO_SPILL,
                        s.lakeY + LAKE_AIR_ABOVE);
            }
            case BANK:
            case NOTCH_SIDE:
                return new WaterColumn(s.lakeY + 1, s.lakeY, false, s.lakeY - LAKE_DEPTH - WaterColumn.FLOOR_PATCH_DEPTH,
                        WaterColumn.NO_SPILL, WaterColumn.NO_SPILL);
            case FALL: {
                int bed = s.poolY - POOL_DEPTH;
                return new WaterColumn(bed, s.poolY, false, bed - WaterColumn.FLOOR_PATCH_DEPTH, s.lakeY,
                        s.lakeY + FALL_AIR_ABOVE, true);
            }
            case POOL: {
                int bed = s.poolY - POOL_DEPTH;
                return new WaterColumn(bed, s.poolY, false, bed - WaterColumn.FLOOR_PATCH_DEPTH, WaterColumn.NO_SPILL,
                        s.poolY + POOL_AIR_ABOVE, true);
            }
            case POOL_RIM:
                return new WaterColumn(s.poolY + 1, s.poolY, false, s.poolY - POOL_DEPTH - WaterColumn.FLOOR_PATCH_DEPTH,
                        WaterColumn.NO_SPILL, WaterColumn.NO_SPILL, true);
            default:
                return null;
        }
    }

    /** True for a block of a fall column over the pool, up to the spill (poolY &lt; y &lt;= lakeY). */
    static boolean isFall(IslandLayout l, int x, int y, int z) {
        Shape s = shape(l);
        return s.valid && y > s.poolY && y <= s.lakeY && s.part(s.along(x, z), s.across(x, z)) == FALL;
    }

    /**
     * True where no carver may cut on cascade island {@code l}, besides the water columns' own shell (which
     * {@link IslandWater#shouldSkipCarver} keeps whole on every island): every block the room's light engine may enter,
     * down to the pool's floor patch, and the rock behind the fall, from the room's floor up under the notch to the
     * lake's level. A carver cave in the room would be dark ground the lights never saw; one through the rock behind
     * the fall would drain the notch into it.
     */
    static boolean keepsCarversOut(IslandLayout l, int x, int y, int z) {
        Shape s = shape(l);
        if (!s.valid || y < s.poolY - POOL_DEPTH - WaterColumn.FLOOR_PATCH_DEPTH || y > s.lakeY) {
            return false;
        }
        int along = s.along(x, z);
        if (along > s.face) {
            return false;
        }
        int side = Math.abs(s.across(x, z));
        if (along >= s.face - NOTCH_RUN - 1 && side <= NOTCH_HALF + 2) {
            return true;
        }
        return along >= s.face - ROOM_DEPTH - ROOM_BACK_SPARE - 1 && side <= ROOM_HALF + LIGHT_REACH_PAST
                && y <= s.floorY() + ROOM_HEIGHT + LIGHT_REACH_PAST + 2;
    }

    /**
     * True for a block of a cascade island's fall, over the pool and up to the spill: with the rim waterfalls' lips,
     * the only blocks FlowingFluidMixin lets water fall into open air. One cached layout lookup and a type compare for
     * every other island.
     */
    public static boolean isFallBlock(int x, int y, int z) {
        IslandLayout l = com.skylore.islands.worldgen.IslandLayout.layoutContaining(x, z);
        return l != null && IslandType.of(l) == IslandType.CASCADE && isFall(l, x, y, z);
    }

    /**
     * True on a cascade island's lake, notch and pool columns (the fall's foot included), whose water stays open in a
     * cold biome: frozen, the lake would stop feeding the fall. One cached layout lookup and a type compare elsewhere.
     */
    public static boolean keepsOpenAt(int x, int z) {
        IslandLayout l = com.skylore.islands.worldgen.IslandLayout.layoutContaining(x, z);
        if (l == null || IslandType.of(l) != IslandType.CASCADE) {
            return false;
        }
        Shape s = shape(l);
        if (!s.valid) {
            return false;
        }
        int part = s.part(s.along(x, z), s.across(x, z));
        return part == LAKE || part == NOTCH || part == POOL || part == FALL;
    }

    // ---- paint -----------------------------------------------------------------------------------------------

    /** Share (out of 100) of the cave's wall and roof blocks that are moss. */
    private static final int MOSS_SHARE = 75;

    /** One column of a cascade island's cave, for the paint: a clay floor, moss on the walls and roof. */
    public static final class Column {
        private final IslandLayout l;
        private final Shape s;
        private final boolean floor;

        private Column(IslandLayout l, Shape s, boolean floor) {
            this.l = l;
            this.s = s;
            this.floor = floor;
        }

        /** The lowest y the paint may change in the column. */
        public int bottomY() {
            return s.poolY;
        }

        /** The highest y the paint may change in the column. */
        public int topY() {
            return s.poolY + 1 + ROOM_HEIGHT + 2;
        }

        /** The block for ground at (x, y, z), or null to leave it: clay for the floor, mostly moss over it. */
        public BlockState blockAt(int x, int y, int z) {
            if (y <= s.floorY()) {
                return floor ? Blocks.CLAY.defaultBlockState() : null;
            }
            return Math.floorMod(WallOres.hash(l.cellHash ^ PAINT_SALT, x, y, z), 100L) < MOSS_SHARE
                    ? Blocks.MOSS_BLOCK.defaultBlockState() : null;
        }
    }

    /** The cave's column (x, z) of {@code l} the paint walks (the room behind the walkway and its walls), or null. */
    public static Column caveColumn(IslandLayout l, int x, int z) {
        Shape s = shape(l);
        if (!s.valid) {
            return null;
        }
        int along = s.along(x, z);
        int across = s.across(x, z);
        if (along > s.face - WALKWAY_DEPTH || along < s.face - ROOM_DEPTH - ROOM_BACK_SPARE - 1
                || Math.abs(across) > ROOM_HALF + 1) {
            return null;
        }
        return new Column(l, s, s.inRoom(along, across));
    }

    // ---- decor -----------------------------------------------------------------------------------------------

    /** Dripleaf kinds. */
    public static final int BIG_DRIPLEAF = 0;
    public static final int SMALL_DRIPLEAF = 1;
    /** One floor block of the cave in DRIPLEAF_ONE_IN takes a dripleaf, one ceiling block in VINE_ONE_IN a vine. */
    private static final int DRIPLEAF_ONE_IN = 4;
    private static final int VINE_ONE_IN = 5;
    /** Vines hang 1 to VINE_MAX blocks and keep VINE_CLEAR blocks of air under them. */
    private static final int VINE_MAX = 3;
    private static final int VINE_CLEAR = 3;

    /** The cache, the dripleaf, the vines and the lights of one island, found from the terrain. */
    static final class Decor {
        /** {x, floorY, z}, empty when none is found. */
        final int[] cache;
        /** (x, y, z, kind) per dripleaf, y the block it stands in. */
        final int[] dripleaf;
        /** (x, topY, z, length) per vine. */
        final int[] vines;
        final int[] lights;

        Decor(int[] cache, int[] dripleaf, int[] vines, int[] lights) {
            this.cache = cache;
            this.dripleaf = dripleaf;
            this.vines = vines;
            this.lights = lights;
        }
    }

    /** Builds started since the class loaded (test hook). */
    static final java.util.concurrent.atomic.AtomicInteger DECOR_BUILDS = new java.util.concurrent.atomic.AtomicInteger();

    /** The decor, read from the terrain, so keyed by the config generation too. */
    private static final SharedIslandBuilds<Decor> SHARED_DECOR = new SharedIslandBuilds<>(CascadeIsland::buildDecor);

    private static final Decor NO_DECOR = new Decor(NO_INTS, NO_INTS, NO_INTS, NO_INTS);

    private static Decor decor(IslandLayout l) {
        return SHARED_DECOR.get(l);
    }

    private static Decor buildDecor(IslandLayout l) {
        DECOR_BUILDS.incrementAndGet();
        Shape s = shape(l);
        if (!s.valid) {
            return NO_DECOR;
        }
        Lights g = Lights.of(l, s);
        int[] lights = g.lights();
        return new Decor(g.cache, g.dripleaf, g.vines, lights);
    }

    /** The cache's spot as {x, floorY, z}: the cave's floor at its back, open over it; empty when none is found. */
    public static int[] caveFloor(IslandLayout l) {
        return decor(l).cache;
    }

    /** The cave's and the walkway's lights as (x, y, z, kind) per light (see {@link DarkSpaceLights}). */
    public static int[] lightSites(IslandLayout l) {
        return decor(l).lights;
    }

    /** The dripleaf as (x, y, z, kind) per plant. */
    public static int[] dripleafSites(IslandLayout l) {
        return decor(l).dripleaf;
    }

    /** The vines as (x, topY, z, length) per vine. */
    public static int[] vineSites(IslandLayout l) {
        return decor(l).vines;
    }

    public static int[] lightsInChunk(IslandLayout l, int chunkX, int chunkZ) {
        return inChunk(lightSites(l), DarkSpaceLights.LIGHT_STRIDE, chunkX, chunkZ);
    }

    public static int[] dripleafInChunk(IslandLayout l, int chunkX, int chunkZ) {
        return inChunk(dripleafSites(l), 4, chunkX, chunkZ);
    }

    public static int[] vinesInChunk(IslandLayout l, int chunkX, int chunkZ) {
        return inChunk(vineSites(l), 4, chunkX, chunkZ);
    }

    /** A dripleaf's facing, a {@link net.minecraft.core.Direction} 2D value, by hash. */
    public static int dripleafFacing(IslandLayout l, int x, int y, int z) {
        return (int) Math.floorMod(WallOres.hash(l.cellHash ^ DECOR_SALT ^ 0x55L, x, y, z), 4L);
    }

    private static int[] inChunk(int[] sites, int stride, int chunkX, int chunkZ) {
        int[] out = NO_INTS;
        for (int i = 0; i < sites.length; i += stride) {
            if (sites[i] >> 4 == chunkX && sites[i + 2] >> 4 == chunkZ) {
                out = Arrays.copyOf(out, out.length + stride);
                System.arraycopy(sites, i, out, out.length - stride, stride);
            }
        }
        return out;
    }

    /**
     * The light engine's space reaches this far past the room's side walls and roof: on the face's row, where the face
     * holds the walls' corners down, the mouth bulges out a couple of blocks at mid-height and arches a few higher.
     */
    private static final int LIGHT_REACH_PAST = 4;

    /**
     * The light engine for the room, which also picks the cache, the dripleaf and the vines from its terrain before the
     * lights go in, so no light takes one of their blocks. The room's space is what the flood reaches behind the face.
     */
    private static final class Lights extends DarkSpaceLights {
        private final Shape s;
        int[] cache = NO_INTS;
        int[] dripleaf = NO_INTS;
        int[] vines = NO_INTS;

        private Lights(IslandLayout l, Shape s, int minX, int minZ, int sizeX, int sizeZ, int minY, int sizeY) {
            super(l, minX, minZ, sizeX, sizeZ, minY, sizeY);
            this.s = s;
        }

        /** The engine over the room and a few blocks round it, on the terrain's corner columns. */
        static Lights of(IslandLayout l, Shape s) {
            int minA = s.face - ROOM_DEPTH - ROOM_BACK_SPARE - 3;
            int maxA = s.face + 1;
            int half = ROOM_HALF + LIGHT_REACH_PAST + 1;
            int x0 = Math.min(s.x(minA, -half), s.x(maxA, half));
            int x1 = Math.max(s.x(minA, -half), s.x(maxA, half));
            int z0 = Math.min(s.z(minA, -half), s.z(maxA, half));
            int z1 = Math.max(s.z(minA, -half), s.z(maxA, half));
            int minX = Math.floorDiv(x0, CELL_H) * CELL_H;
            int minZ = Math.floorDiv(z0, CELL_H) * CELL_H;
            int maxX = Math.floorDiv(x1 + CELL_H, CELL_H) * CELL_H;
            int maxZ = Math.floorDiv(z1 + CELL_H, CELL_H) * CELL_H;
            int minY = s.poolY - 2;
            int maxY = s.floorY() + ROOM_HEIGHT + LIGHT_REACH_PAST + 4;
            return new Lights(l, s, minX, minZ, maxX - minX, maxZ - minZ, minY, maxY - minY + 1);
        }

        @Override
        int[] startPoints() {
            int y = s.floorY() + 2;
            return new int[] {s.x(s.face - ROOM_DEPTH / 2, 0), y, s.z(s.face - ROOM_DEPTH / 2, 0),
                    s.x(s.face - 1, 0), y, s.z(s.face - 1, 0)};
        }

        @Override
        boolean mayEnter(int x, int y, int z) {
            int along = s.along(x, z);
            return along <= s.face && along >= s.face - ROOM_DEPTH - ROOM_BACK_SPARE - 1
                    && Math.abs(s.across(x, z)) <= ROOM_HALF + LIGHT_REACH_PAST
                    && y >= s.poolY && y <= s.floorY() + ROOM_HEIGHT + LIGHT_REACH_PAST + 2;
        }

        private int xOf(int idx) {
            return idx / sizeY / sizeZ + minX;
        }

        private int zOf(int idx) {
            return idx / sizeY % sizeZ + minZ;
        }

        private int yOf(int idx) {
            return idx % sizeY + minY;
        }

        /** True for a block of the cave behind the walkway. */
        private boolean inCave(int idx) {
            int along = s.along(xOf(idx), zOf(idx));
            return along <= s.face - WALKWAY_DEPTH;
        }

        @Override
        void placeFirst() {
            findCache();
            long seed = l.cellHash ^ DECOR_SALT;
            int[] leaves = new int[64];
            int nLeaves = 0;
            for (int idx = ground.nextSetBit(0); idx >= 0; idx = ground.nextSetBit(idx + 1)) {
                int x = xOf(idx);
                int y = yOf(idx);
                int z = zOf(idx);
                if (!inCave(idx) || Math.abs(s.across(x, z)) < 2 || cache.length > 0 && x == cache[0] && z == cache[2]
                        || Math.floorMod(WallOres.hash(seed, x, y, z), (long) DRIPLEAF_ONE_IN) != 0) {
                    continue;
                }
                int kind = ((WallOres.hash(seed ^ 0x1L, x, y, z) >>> 4) & 1) == 0 ? BIG_DRIPLEAF : SMALL_DRIPLEAF;
                if (kind == SMALL_DRIPLEAF && !(inside(x, y + 1, z) && air.get(idx + 1))) {
                    kind = BIG_DRIPLEAF;
                }
                reserve(x, y, z);
                if (kind == SMALL_DRIPLEAF) {
                    reserve(x, y + 1, z);
                }
                if (nLeaves == leaves.length) {
                    leaves = Arrays.copyOf(leaves, nLeaves * 2);
                }
                leaves[nLeaves++] = x;
                leaves[nLeaves++] = y;
                leaves[nLeaves++] = z;
                leaves[nLeaves++] = kind;
            }
            dripleaf = Arrays.copyOf(leaves, nLeaves);
            int[] hung = new int[64];
            int nHung = 0;
            for (int idx = air.nextSetBit(0); idx >= 0; idx = air.nextSetBit(idx + 1)) {
                int x = xOf(idx);
                int y = yOf(idx);
                int z = zOf(idx);
                if (!inCave(idx) || !inside(x, y + 1, z) || !isSolid(x, y + 1, z)
                        || Math.floorMod(WallOres.hash(seed ^ 0x2L, x, y, z), (long) VINE_ONE_IN) != 0) {
                    continue;
                }
                int length = 1 + (int) Math.floorMod(WallOres.hash(seed ^ 0x3L, x, y, z), (long) VINE_MAX);
                // Air all the way down the vine and VINE_CLEAR blocks under it, none of it taken.
                boolean clear = true;
                for (int k = 0; k < length + VINE_CLEAR && clear; k++) {
                    clear = inside(x, y - k, z) && air.get(idx - k) && !taken(x, y - k, z, leaves, nLeaves);
                }
                if (!clear) {
                    continue;
                }
                for (int k = 0; k < length; k++) {
                    reserve(x, y - k, z);
                }
                if (nHung == hung.length) {
                    hung = Arrays.copyOf(hung, nHung * 2);
                }
                hung[nHung++] = x;
                hung[nHung++] = y;
                hung[nHung++] = z;
                hung[nHung++] = length;
            }
            vines = Arrays.copyOf(hung, nHung);
        }

        private boolean taken(int x, int y, int z, int[] leaves, int n) {
            if (cache.length > 0 && x == cache[0] && y == cache[1] + 1 && z == cache[2]) {
                return true;
            }
            for (int i = 0; i < n; i += 4) {
                if (leaves[i] == x && leaves[i + 2] == z && (y == leaves[i + 1]
                        || leaves[i + 3] == SMALL_DRIPLEAF && y == leaves[i + 1] + 1)) {
                    return true;
                }
            }
            return false;
        }

        /** The cache: on the ground of the column nearest the middle of the cave's back where the room has ground. */
        private void findCache() {
            int back = s.face - ROOM_DEPTH + 1;
            for (int ring = 0; ring <= 4; ring++) {
                for (int da = 0; da <= ring; da++) {
                    for (int dc = -ring; dc <= ring; dc++) {
                        if (Math.max(da, Math.abs(dc)) != ring) {
                            continue;
                        }
                        int x = s.x(back + da, dc);
                        int z = s.z(back + da, dc);
                        int idx = floorOf(x, z);
                        if (idx >= 0 && inside(x, yOf(idx) + 1, z) && air.get(idx + 1)) {
                            cache = new int[] {x, yOf(idx) - 1, z};
                            reserve(x, yOf(idx), z);
                            return;
                        }
                    }
                }
            }
        }
    }
}
