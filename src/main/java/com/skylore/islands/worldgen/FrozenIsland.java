package com.skylore.islands.worldgen;

import com.skylore.islands.config.SkyloreConfig;
import com.skylore.islands.worldgen.density.CellularIslandDensityFunction.IslandLayout;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Frozen islands: the usual body under a cap of snow block, packed ice on the steep ground and a few pockets of blue ice,
 * with packed ice icicles under the hanging spires. Every answer is a pure function of layout and block position (the
 * neighbour tops it compares come from the island's surface function, never from placed blocks), so chunks agree
 * along their borders. Only a top within reach of the island's own top and an underside within reach of its own
 * underside are painted: rock above that top or with its lowest block far from that underside belongs to another body
 * over the column, or is a thin run over an air gap.
 */
public final class FrozenIsland {
    /** The biome over a frozen island's main body. */
    public static final ResourceKey<Biome> BIOME =
            ResourceKey.create(Registries.BIOME, ResourceLocation.parse("minecraft:ice_spikes"));

    /** Layers painted down from the top block; the one under the top block and the next are snow block. */
    static final int TOP_LAYERS = 3;
    /** The interpolated top can stand this far over the designed one (see IslandVolume's FADE_TOP_SLACK). */
    static final int TOP_SLACK = 2;
    /** Underside blocks of packed ice painted up from the lowest one of a hanging spire at least this deep. */
    static final int ICICLE_HEIGHT = 6;
    /** The underside's detail noise moves it this far either way from the designed one, with a little to spare. */
    private static final double BOTTOM_SLACK = IslandVolume.DETAIL_NOISE + 2.0;
    /** A top this much higher than a neighbour column's is packed ice. */
    private static final double SLOPE_DROP = 3.0;
    /**
     * Blue ice pockets per island: POCKET_MIN to POCKET_MIN + POCKET_SPREAD - 1, each of radius 2 or 3, while their
     * blue ice, every layer counted, stays within BLUE_ICE_MAX blocks.
     */
    private static final int POCKET_MIN = 2;
    private static final int POCKET_SPREAD = 3;
    /** Layers of blue ice in a pocket, from the top block down. */
    private static final int POCKET_DEPTH = 2;
    private static final int BLUE_ICE_MAX = 120;
    /** Pockets sit between these multiples of the body's radius from the centre. */
    private static final double POCKET_INNER = 0.1;
    private static final double POCKET_OUTER = 0.6;
    /** Pocket centres are at least this far apart on one axis, so pockets never overlap. */
    private static final int POCKET_SPACING = 8;
    private static final int POCKET_TRIES = 60;
    private static final int[] NO_POCKETS = new int[0];
    /** How far a vanilla ice spike's cone reaches out from its origin, and the ground it needs under it. */
    private static final int SPIKE_REACH = 3;
    private static final double SPIKE_GROUND = 12.0;

    private static final int[][] NEIGHBOURS = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};

    private FrozenIsland() {
    }

    /**
     * The block that replaces the natural block (x, y, z) of a column of {@code l}'s main body, or null to leave it as
     * it is. {@code depthBelowTop} is 0 for the top block (negative when the caller asks about the underside), and
     * {@code heightAboveBottom} is 0 for the lowest block of the column (negative when the caller asks about the top).
     * Columns off the main body, islets and satellites included, are never painted, nor is a top over the island's own
     * ({@link Column#topY}) or an underside whose lowest block is out of reach of the island's own.
     */
    public static BlockState blockFor(IslandLayout l, int x, int y, int z, int depthBelowTop, int heightAboveBottom) {
        if (depthBelowTop >= TOP_LAYERS || depthBelowTop < 0 && heightAboveBottom < 0) {
            return null;
        }
        Column c = column(l, x, z);
        if (c == null) {
            return null;
        }
        if (depthBelowTop >= 0) {
            if (y + depthBelowTop > c.topY) {
                return null;
            }
            if (depthBelowTop > 0) {
                return depthBelowTop < POCKET_DEPTH && inPocket(l, x, z)
                        ? Blocks.BLUE_ICE.defaultBlockState() : Blocks.SNOW_BLOCK.defaultBlockState();
            }
            return topBlock(l, x, z, c.top);
        }
        return heightAboveBottom < ICICLE_HEIGHT && c.hangs() && c.bottomFits(y - heightAboveBottom)
                ? Blocks.PACKED_ICE.defaultBlockState() : null;
    }

    /** Where a column of the main body has its top and its underside, as the island's shape designs them. */
    static final class Column {
        long key;
        int generation;
        boolean offBody;
        /** The surface function: the top's height over the altitude. */
        double top;
        int topY;
        /** The underside's y, spire included, before the detail noise. */
        double bottom;
        double spireDepth;

        /** The highest y of the island's own top in this column: the designed top plus the fade's slack. */
        int topY() {
            return topY;
        }

        /** The designed underside, spire included, rounded to a block. */
        int bottomY() {
            return (int) Math.round(bottom);
        }

        /** How far a stalactite spire hangs under the column's plain underside; 0 for most columns. */
        double spireDepth() {
            return spireDepth;
        }

        /** True when a hanging spire here is deep enough to hold a whole icicle. */
        boolean hangs() {
            return spireDepth >= ICICLE_HEIGHT;
        }

        /**
         * True when a run of rock whose lowest block is at {@code y} can be the island's own underside: from the spire's
         * tip up to the plain underside over it, with the detail noise's slack either side. The terrain is interpolated
         * between corners four blocks apart, so a narrow spire hangs well short of its designed tip.
         */
        boolean bottomFits(int y) {
            return y >= bottom - BOTTOM_SLACK && y <= bottom + spireDepth + BOTTOM_SLACK;
        }
    }

    /** The last column asked for on this thread: paint asks for one column several times in a row. */
    private static final ThreadLocal<Object[]> LAST_COLUMN = ThreadLocal.withInitial(() -> new Object[2]);

    /** The column (x, z) of {@code l}'s main body, or null off the body. */
    static Column column(IslandLayout l, int x, int z) {
        Object[] last = LAST_COLUMN.get();
        long key = com.skylore.islands.worldgen.IslandLayout.packedXZ(x, z);
        int generation = SkyloreConfig.generation();
        if (last[0] == l && last[1] instanceof Column c && c.key == key && c.generation == generation) {
            return c.offBody ? null : c;
        }
        Column c = buildColumn(l, x, z);
        c.key = key;
        c.generation = generation;
        last[0] = l;
        last[1] = c;
        return c.offBody ? null : c;
    }

    private static Column buildColumn(IslandLayout l, int x, int z) {
        Column c = new Column();
        com.skylore.islands.worldgen.IslandLayout.WarpedPoint w = com.skylore.islands.worldgen.IslandLayout.warpedPoint(x, z, SkyloreConfig.cellSize());
        double dx = w.wx - l.centerX;
        double dz = w.wz - l.centerZ;
        double angle = Math.atan2(dz, dx);
        double n = Volcano.bodyNorm(l, dx, dz, angle);
        if (n < 0.0) {
            c.offBody = true;
            return c;
        }
        double smooth = Math.cos(n * (Math.PI / 2.0));
        c.top = IslandSurface.top(l, x, z, w.wx, w.wz, n, angle, smooth);
        c.topY = l.altitude + (int) Math.ceil(c.top) + TOP_SLACK;
        double bottomBase = IslandVolume.bottomBase(l, smooth, IslandVolume.surfaceNoise2D(x, z));
        // The terrain hangs spires under large islands only.
        c.spireDepth = com.skylore.islands.worldgen.IslandLayout.isLargeLand(l)
                ? IslandVolume.spireDepth(x, z, smooth, bottomBase) : 0.0;
        c.bottom = l.altitude - bottomBase - c.spireDepth;
        return c;
    }

    /** True when block column (x, z) lies on the main body of {@code l}, whatever its type. */
    static boolean onBody(IslandLayout l, int x, int z) {
        com.skylore.islands.worldgen.IslandLayout.WarpedPoint w = com.skylore.islands.worldgen.IslandLayout.warpedPoint(x, z, SkyloreConfig.cellSize());
        double dx = w.wx - l.centerX;
        double dz = w.wz - l.centerZ;
        return Volcano.bodyNorm(l, dx, dz, Math.atan2(dz, dx)) >= 0.0;
    }

    private static BlockState topBlock(IslandLayout l, int x, int z, double here) {
        if (inPocket(l, x, z)) {
            return Blocks.BLUE_ICE.defaultBlockState();
        }
        for (int[] o : NEIGHBOURS) {
            double there = topAt(l, x + o[0], z + o[1]);
            if (!Double.isNaN(there) && here - there >= SLOPE_DROP) {
                return Blocks.PACKED_ICE.defaultBlockState();
            }
        }
        return Blocks.SNOW_BLOCK.defaultBlockState();
    }

    /** True when the column lies in one of the island's blue ice pockets. */
    static boolean inPocket(IslandLayout l, int x, int z) {
        int[] p = pockets(l);
        for (int i = 0; i < p.length; i += 3) {
            int dx = x - p[i];
            int dz = z - p[i + 1];
            if (dx * dx + dz * dz <= p[i + 2] * p[i + 2]) {
                return true;
            }
        }
        return false;
    }

    /**
     * The island's blue ice pockets as (x, z, radius) block triples: two to four round patches of radius 2 or 3 (fewer
     * when more would take the blue ice past BLUE_ICE_MAX) that sit wholly on the main body, inset from the rim and
     * clear of each other. Chosen from the layout's own hash and cached
     * on it.
     */
    static int[] pockets(IslandLayout l) {
        int[] cached = l.frozenPockets;
        if (cached == null) {
            cached = computePockets(l);
            l.frozenPockets = cached;
        }
        return cached;
    }

    private static int[] computePockets(IslandLayout l) {
        long h = l.cellHash * 0x9E3779B97F4A7C15L + 0x7F4A7C159E3779B9L;
        h ^= h >>> 31;
        int want = POCKET_MIN + (int) Math.floorMod(h, (long) POCKET_SPREAD);
        int[] found = new int[want * 3];
        int count = 0;
        int blue = 0;
        for (int t = 0; t < POCKET_TRIES && count < want; t++) {
            h = h * 6364136223846793005L + 1442695040888963407L;
            double angle = ((h >>> 20) & 0xFFFF) / 65536.0 * 2.0 * Math.PI;
            double n = POCKET_INNER + ((h >>> 40) & 0xFFFF) / 65536.0 * (POCKET_OUTER - POCKET_INNER);
            int radius = 2 + (int) ((h >>> 12) & 1L);
            int pocketBlue = discColumns(radius) * POCKET_DEPTH;
            if (blue + pocketBlue > BLUE_ICE_MAX) {
                continue;
            }
            double r = n * Volcano.effectiveRadius(l, angle);
            long[] col = com.skylore.islands.worldgen.IslandLayout.unwarp(l.centerX + r * Math.cos(angle), l.centerZ + r * Math.sin(angle));
            int x = (int) col[0];
            int z = (int) col[1];
            if (pocketFits(l, x, z, radius, found, count)) {
                found[count * 3] = x;
                found[count * 3 + 1] = z;
                found[count * 3 + 2] = radius;
                count++;
                blue += pocketBlue;
            }
        }
        return count == 0 ? NO_POCKETS : count == want ? found : java.util.Arrays.copyOf(found, count * 3);
    }

    /** Block columns in a pocket of this radius. */
    private static int discColumns(int radius) {
        int columns = 0;
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dz = -radius; dz <= radius; dz++) {
                columns += dx * dx + dz * dz <= radius * radius ? 1 : 0;
            }
        }
        return columns;
    }

    private static boolean pocketFits(IslandLayout l, int x, int z, int radius, int[] found, int count) {
        for (int i = 0; i < count; i++) {
            if (Math.abs(found[i * 3] - x) < POCKET_SPACING && Math.abs(found[i * 3 + 1] - z) < POCKET_SPACING) {
                return false;
            }
        }
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dz = -radius; dz <= radius; dz++) {
                if (dx * dx + dz * dz <= radius * radius) {
                    if (!onBody(l, x + dx, z + dz)) {
                        return false;
                    }
                }
            }
        }
        return true;
    }

    /** The island's surface function at a column of its main body, NaN where the column is off the body. */
    private static double topAt(IslandLayout l, int x, int z) {
        com.skylore.islands.worldgen.IslandLayout.WarpedPoint w = com.skylore.islands.worldgen.IslandLayout.warpedPoint(x, z, SkyloreConfig.cellSize());
        double dx = w.wx - l.centerX;
        double dz = w.wz - l.centerZ;
        double angle = Math.atan2(dz, dx);
        double n = Volcano.bodyNorm(l, dx, dz, angle);
        if (n < 0.0) {
            return Double.NaN;
        }
        return IslandSurface.top(l, x, z, w.wx, w.wz, n, angle, Math.cos(n * (Math.PI / 2.0)));
    }

    /**
     * True when a vanilla ice spike rooted at column (x, z) could hang off the island. The spike's cone reaches
     * SPIKE_REACH blocks out from its origin, and its stalk runs packed ice straight down the 3x3 round the origin
     * through air, snow, ice and dirt until other rock stops it or it gets to y 50, so near the rim it hangs under the
     * island as a long column. A spike is kept only where the origin and the eight columns SPIKE_REACH away all sit on
     * the main body with at least SPIKE_GROUND blocks between its top and its underside (the 3 painted layers and the
     * surface rules' dirt, with rock left under them to stop the stalk).
     */
    static boolean spikeHangs(IslandLayout l, int x, int z) {
        for (int dx = -SPIKE_REACH; dx <= SPIKE_REACH; dx += SPIKE_REACH) {
            for (int dz = -SPIKE_REACH; dz <= SPIKE_REACH; dz += SPIKE_REACH) {
                if (!(thicknessAt(l, x + dx, z + dz) >= SPIKE_GROUND)) {
                    return true;
                }
            }
        }
        return false;
    }

    /** Blocks from the island's underside to its top at a column of the main body, NaN off the body. */
    private static double thicknessAt(IslandLayout l, int x, int z) {
        com.skylore.islands.worldgen.IslandLayout.WarpedPoint w = com.skylore.islands.worldgen.IslandLayout.warpedPoint(x, z, SkyloreConfig.cellSize());
        double dx = w.wx - l.centerX;
        double dz = w.wz - l.centerZ;
        double angle = Math.atan2(dz, dx);
        double n = Volcano.bodyNorm(l, dx, dz, angle);
        if (n < 0.0) {
            return Double.NaN;
        }
        double smooth = Math.cos(n * (Math.PI / 2.0));
        return IslandSurface.top(l, x, z, w.wx, w.wz, n, angle, smooth)
                + IslandVolume.bottomBase(l, smooth, IslandVolume.surfaceNoise2D(x, z));
    }

    /** True where the column of the island's main body has a stalactite hanging under it deep enough for an icicle. */
    static boolean hangingSpire(IslandLayout l, int x, int z) {
        Column c = column(l, x, z);
        return c != null && c.hangs();
    }

    /**
     * Fills {@code out[0]} (when given) with a 4x4 mask of the chunk's biome quart columns that sit on a frozen island's
     * main body, bit {@code (qz & 3) * 4 + (qx & 3)} for quart column (qx, qz), judged at the quart's centre block.
     * Returns whether any bit is set. Chunks away from every frozen island cost one cached layout lookup per quart column.
     */
    public static boolean biomeMask(int chunkX, int chunkZ, long[] out) {
        long mask = 0L;
        for (int j = 0; j < 4; j++) {
            for (int i = 0; i < 4; i++) {
                int x = (chunkX * 4 + i) * 4 + 2;
                int z = (chunkZ * 4 + j) * 4 + 2;
                IslandLayout l = com.skylore.islands.worldgen.IslandLayout.layoutContaining(x, z);
                if (l != null && IslandType.isFrozen(l) && onBody(l, x, z)) {
                    mask |= 1L << (j * 4 + i);
                }
            }
        }
        if (out != null) {
            out[0] = mask;
        }
        return mask != 0L;
    }
}
