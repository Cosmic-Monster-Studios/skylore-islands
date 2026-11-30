package com.skylore.islands.worldgen;

import com.skylore.islands.worldgen.density.CellularIslandDensityFunction.IslandLayout;
import com.skylore.islands.worldgen.density.CellularIslandDensityFunction.WaterColumn;

/**
 * A notch, its fall and the catch pool under it, as a typed island lays them out from the water above them: water at
 * {@link #topY} runs out along a notch to the face, falls down the columns just past it and lands in a round pool at
 * {@link #poolY}, each with a dry rim, as a rim waterfall's lip and catch pool are.
 *
 * <p>Everything is laid out in block space in a frame of (along, across) round an origin column and one of the four
 * axes: {@code along} runs out from the origin, {@code across} to its left. The notch holds water from just past
 * {@link #notchFrom} out to the face at {@code along = face}, {@link #NOTCH_HALF} columns either side of the axis, with
 * a dry side a column wide; the fall is the row past the face over the notch's width, and the pool lies past it, its
 * nearest edge on that row. The water columns ({@link #column}) give the game settled vanilla water: sources in the
 * notch and the pool, the fall's top cell flowing at the notch's level and falling cells under it standing on the
 * pool's sources, so the curtain sheds nothing; FlowingFluidMixin lets water fall into open air only in the fall
 * columns ({@link #isFallBlock}).
 */
public final class FallWorks {
    /** Water column parts. */
    static final int NONE = 0;
    static final int NOTCH = 3;
    static final int NOTCH_SIDE = 4;
    static final int FALL = 5;
    static final int POOL = 6;
    static final int POOL_RIM = 7;

    /** The notch, the fall and its curtain are 2 * NOTCH_HALF + 1 columns across. */
    static final int NOTCH_HALF = 1;
    /** The notch's water is this deep. */
    static final int NOTCH_DEPTH = 2;
    /** The pool's dry rim is this many columns wide. */
    static final int RIM = 2;
    /** The pool's water is this deep. */
    static final int POOL_DEPTH = 3;
    /** Air over the fall's spill, so the face's top edge never roofs it. */
    static final int FALL_AIR_ABOVE = 3;
    /** Air over the notch's water, so no bank ground roofs its edges. */
    private static final int NOTCH_AIR_ABOVE = 2;
    /** Air over the pool's water: the top block of the rock round it is cleared. */
    private static final int POOL_AIR_ABOVE = 2;

    /** The frame's origin column and its axis as a unit vector in x and z. */
    final int ox;
    final int oz;
    final int ax;
    final int az;
    /** The face's along: the last row before the fall. */
    final int face;
    /** The notch holds water past this along, out to the face. */
    final int notchFrom;
    /** The pool's middle along the axis and its radius. */
    final int poolA;
    final int poolR;
    /** The level of the water the notch runs out of, and of the pool's water. */
    final int topY;
    final int poolY;
    /** The lowest block the notch's dry sides lay stone down to, less one. */
    final int sideFloorY;

    FallWorks(int ox, int oz, int ax, int az, int face, int notchFrom, int poolA, int poolR, int topY, int poolY,
            int sideFloorY) {
        this.ox = ox;
        this.oz = oz;
        this.ax = ax;
        this.az = az;
        this.face = face;
        this.notchFrom = notchFrom;
        this.poolA = poolA;
        this.poolR = poolR;
        this.topY = topY;
        this.poolY = poolY;
        this.sideFloorY = sideFloorY;
    }

    int along(int x, int z) {
        return (x - ox) * ax + (z - oz) * az;
    }

    int across(int x, int z) {
        return -(x - ox) * az + (z - oz) * ax;
    }

    int x(int along, int across) {
        return ox + along * ax - across * az;
    }

    int z(int along, int across) {
        return oz + along * az + across * ax;
    }

    /** The part past the face at (along, across), along &gt; face: the fall, the pool, its rim or {@link #NONE}. */
    int below(int along, int across) {
        if (along == face + 1 && Math.abs(across) <= NOTCH_HALF) {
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

    /** The notch's part at (along, across), along &lt;= face and off the water it runs out of, or {@link #NONE}. */
    int notch(int along, int across) {
        if (along <= notchFrom || along > face) {
            return NONE;
        }
        int side = Math.abs(across);
        return side <= NOTCH_HALF ? NOTCH : side == NOTCH_HALF + 1 ? NOTCH_SIDE : NONE;
    }

    /** {@link #below} past the face, {@link #notch} up to it. */
    int part(int along, int across) {
        return along > face ? below(along, across) : notch(along, across);
    }

    /**
     * The water column of part {@code part}, or null: the notch's water; its dry side a block over the water it runs
     * out of; the fall (the pool's water, the spill at the notch's level, falling water between); the pool; its dry
     * rim. A dry side or rim holds no water: its seabed stands a block over the water level, so noise fill lays stone
     * up to it.
     */
    WaterColumn column(int part) {
        switch (part) {
            case NOTCH: {
                int bed = topY - NOTCH_DEPTH;
                return new WaterColumn(bed, topY, false, bed - WaterColumn.FLOOR_PATCH_DEPTH, WaterColumn.NO_SPILL,
                        topY + NOTCH_AIR_ABOVE);
            }
            case NOTCH_SIDE:
                return new WaterColumn(topY + 1, topY, false, sideFloorY, WaterColumn.NO_SPILL, WaterColumn.NO_SPILL);
            case FALL: {
                int bed = poolY - POOL_DEPTH;
                return new WaterColumn(bed, poolY, false, bed - WaterColumn.FLOOR_PATCH_DEPTH, topY,
                        topY + FALL_AIR_ABOVE, true);
            }
            case POOL: {
                int bed = poolY - POOL_DEPTH;
                return new WaterColumn(bed, poolY, false, bed - WaterColumn.FLOOR_PATCH_DEPTH, WaterColumn.NO_SPILL,
                        poolY + POOL_AIR_ABOVE, true);
            }
            case POOL_RIM:
                return new WaterColumn(poolY + 1, poolY, false, poolY - POOL_DEPTH - WaterColumn.FLOOR_PATCH_DEPTH,
                        WaterColumn.NO_SPILL, WaterColumn.NO_SPILL, true);
            default:
                return null;
        }
    }

    /** True for a block of a fall column over the pool, up to the spill (poolY &lt; y &lt;= topY). */
    boolean isFall(int x, int y, int z) {
        return y > poolY && y <= topY && along(x, z) > face && below(along(x, z), across(x, z)) == FALL;
    }

    /**
     * True for a block of a typed island's fall, over its pool and up to the spill: with the rim waterfalls' lips, the
     * only blocks FlowingFluidMixin lets water fall into open air. One cached layout lookup and a type switch for every
     * other island.
     */
    public static boolean isFallBlock(int x, int y, int z) {
        IslandLayout l = com.skylore.islands.worldgen.IslandLayout.layoutContaining(x, z);
        if (l == null) {
            return false;
        }
        return switch (IslandType.of(l)) {
            case IslandType.CASCADE -> CascadeIsland.isFall(l, x, y, z);
            case IslandType.ATOLL -> AtollIsland.isFall(l, x, y, z);
            default -> false;
        };
    }

    /**
     * True on a typed island's water columns whose water stays open in a cold biome (a cascade's lake, an atoll's
     * lagoon, their notches and pools, each fall's foot included): frozen, the water would stop feeding the fall. One
     * cached layout lookup and a type switch elsewhere.
     */
    public static boolean keepsOpenAt(int x, int z) {
        IslandLayout l = com.skylore.islands.worldgen.IslandLayout.layoutContaining(x, z);
        if (l == null) {
            return false;
        }
        return switch (IslandType.of(l)) {
            case IslandType.CASCADE -> CascadeIsland.keepsOpen(l, x, z);
            case IslandType.ATOLL -> AtollIsland.keepsOpen(l, x, z);
            default -> false;
        };
    }
}
