package com.skylore.islands.worldgen;

import com.skylore.islands.worldgen.density.CellularIslandDensityFunction.IslandLayout;

/**
 * Where a geode chamber's lights go (see {@link DarkSpaceLights}): glow lichen over every open block on the chamber's
 * ground (its floor, the ledges up its walls, the floor under the cracks), plus a few loose amethyst clusters on the
 * floor, placed before the lattice.
 *
 * <p>The box is the chamber's lower part: the band from just under the floor up to BAND_HEIGHT, higher in the cracks'
 * columns. The space is the chamber's air under its roof, flooded from one open block near the chamber's middle.
 */
final class GeodeLights extends DarkSpaceLights {
    /**
     * The band worked out starts this far under the floor's top block. Away from the cracks the chamber's air is taken
     * this many blocks high (its ground reaches about 20); in a crack's columns it goes up to the dome's designed top
     * less UNDER_TOP, so the band is as high as the highest of those, up to MAX_HEIGHT.
     */
    private static final int BAND_BELOW = 2;
    private static final int BAND_HEIGHT = 40;
    static final int MAX_HEIGHT = 112;
    /** Columns further than this past the chamber's designed wall (in warped blocks) are left out, cracks apart. */
    private static final double BOX_PAD = 16.0;
    /**
     * The band is at most this many blocks across each way, round the chamber's middle, so a build holds at most about
     * 27 MB (under 1.7 bytes a block) however large islands are configured. A chamber and its cracks wider than that (an
     * island radius past about 190 for the cracks' far ends, 290 for the chamber) get lights over this square only.
     */
    static final int MAX_SIDE = 384;
    /** A crack column's air reaches this much over its designed ceiling, for the interpolated top between corners. */
    private static final int CEILING_SLACK = 2;
    /** Start points tried round the chamber's middle: this many blocks apart, out to this far, and these heights. */
    private static final int START_SPACING = 4;
    private static final int START_REACH = 16;
    private static final int[] START_HEIGHTS = {4, 2, 6, 8, 10};
    /**
     * The chamber's air stays this far under the island's designed top, so it never climbs a crack's slit out over the
     * dome; the roof is ROOF_DEPTH under the top.
     */
    private static final double UNDER_TOP = GeodeIsland.ROOF_DEPTH / 2.0;

    /** Loose clusters per chamber: CLUSTERS_MIN to CLUSTERS_MIN + CLUSTERS_SPREAD - 1. */
    private static final int CLUSTERS_MIN = 3;
    private static final int CLUSTERS_SPREAD = 4;
    private static final int CLUSTER_TRIES = 200;

    private final int ncz;
    /** The island's designed top thickness at each corner column. */
    private final double[] tops;
    /** Per column the band height the air stays under, plus one; 0 until asked. */
    private final int[] ceilings;

    /** The band's place and size, and the corner columns' designed tops, worked out before the terrain is. */
    private static final class Band {
        int minX;
        int minZ;
        int sizeX;
        int sizeZ;
        int minY;
        int sizeY;
        int ncz;
        double[] tops;
    }

    private GeodeLights(IslandLayout l, Band b) {
        super(l, b.minX, b.minZ, b.sizeX, b.sizeZ, b.minY, b.sizeY);
        ncz = b.ncz;
        tops = b.tops;
        ceilings = new int[sizeX * sizeZ];
        int[] budding = GeodeIsland.buddingSites(l);
        int[][] offsets = {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}};
        for (int i = 0; i < budding.length; i += 3) {
            for (int[] s : offsets) {
                reserve(budding[i] + s[0], budding[i + 1] + s[1], budding[i + 2] + s[2]);
            }
        }
    }

    private static Band band(IslandLayout l) {
        Band b = new Band();
        long[] centre = com.skylore.islands.worldgen.IslandLayout.unwarp(l.centerX, l.centerZ);
        double reach = 0.0;
        for (int a = 0; a < 64; a++) {
            reach = Math.max(reach, Volcano.effectiveRadius(l, a * Math.PI / 32.0));
        }
        // The chamber's and the cracks' columns, found on the corner grid: the warp may move them anywhere within its
        // slack, and the cracks run out to the island's edge.
        int r = Math.min(MAX_SIDE / 2, (int) Math.ceil(reach + com.skylore.islands.worldgen.IslandLayout.WARP_SLACK));
        int lowX = Integer.MAX_VALUE;
        int lowZ = Integer.MAX_VALUE;
        int highX = Integer.MIN_VALUE;
        int highZ = Integer.MIN_VALUE;
        int gx0 = Math.floorDiv((int) centre[0] - r, CELL_H) * CELL_H;
        int gz0 = Math.floorDiv((int) centre[1] - r, CELL_H) * CELL_H;
        for (int x = gx0; x <= centre[0] + r; x += CELL_H) {
            for (int z = gz0; z <= centre[1] + r; z += CELL_H) {
                double wall = GeodeIsland.wallAt(l, x, z);
                if (wall < BOX_PAD || GeodeIsland.isCrack(l, x, z)) {
                    lowX = Math.min(lowX, x);
                    lowZ = Math.min(lowZ, z);
                    highX = Math.max(highX, x);
                    highZ = Math.max(highZ, z);
                }
            }
        }
        int cx = Math.floorDiv((int) centre[0], CELL_H) * CELL_H;
        int cz = Math.floorDiv((int) centre[1], CELL_H) * CELL_H;
        if (lowX > highX) {
            lowX = highX = cx;
            lowZ = highZ = cz;
        }
        lowX = Math.max(lowX, cx - MAX_SIDE / 2 + CELL_H);
        lowZ = Math.max(lowZ, cz - MAX_SIDE / 2 + CELL_H);
        highX = Math.min(highX, cx + MAX_SIDE / 2 - CELL_H);
        highZ = Math.min(highZ, cz + MAX_SIDE / 2 - CELL_H);
        b.minX = lowX - CELL_H;
        b.minZ = lowZ - CELL_H;
        b.sizeX = highX - lowX + 2 * CELL_H;
        b.sizeZ = highZ - lowZ + 2 * CELL_H;
        b.minY = l.altitude + GeodeIsland.FLOOR_DY - BAND_BELOW;
        int ncx = b.sizeX / CELL_H + 1;
        b.ncz = b.sizeZ / CELL_H + 1;
        b.tops = new double[ncx * b.ncz];
        int height = BAND_HEIGHT;
        for (int i = 0; i < ncx; i++) {
            for (int k = 0; k < b.ncz; k++) {
                int x = b.minX + i * CELL_H;
                int z = b.minZ + k * CELL_H;
                b.tops[i * b.ncz + k] = GeodeIsland.topAt(l, x, z);
                if (GeodeIsland.isCrack(l, x, z)) {
                    height = Math.max(height, crackCeiling(l, b.minY, b.tops[i * b.ncz + k]) + 1);
                }
            }
        }
        b.sizeY = Math.min(height, MAX_HEIGHT);
        return b;
    }

    /** The highest band height a crack column with designed top thickness {@code top} keeps air at. */
    private static int crackCeiling(IslandLayout l, int minY, double top) {
        return l.altitude + (int) Math.floor(top - UNDER_TOP) + CEILING_SLACK - minY;
    }

    /** Builds started since the class loaded (test hook). */
    static final java.util.concurrent.atomic.AtomicInteger BUILDS = new java.util.concurrent.atomic.AtomicInteger();

    /** The lights of {@code l} as (x, y, z, kind) per light: the open block it goes in and what it is. */
    static int[] compute(IslandLayout l) {
        BUILDS.incrementAndGet();
        return new GeodeLights(l, band(l)).lights();
    }

    private static double lerp(double t, double a, double b) {
        return a + t * (b - a);
    }

    /** The designed top thickness at band column (dx, dz), interpolated between the corner columns. */
    private double topAt(int dx, int dz) {
        int i = dx / CELL_H;
        int k = dz / CELL_H;
        double tx = (dx - i * CELL_H) / (double) CELL_H;
        double tz = (dz - k * CELL_H) / (double) CELL_H;
        return lerp(tz, lerp(tx, tops[i * ncz + k], tops[(i + 1) * ncz + k]),
                lerp(tx, tops[i * ncz + k + 1], tops[(i + 1) * ncz + k + 1]));
    }

    /**
     * The chamber's air stays under the island's designed top less UNDER_TOP. Away from the cracks it stays in the
     * band's lowest BAND_HEIGHT blocks; in a crack's columns (the slit through the roof and the trench out across the
     * ring) it goes up to the dome's designed top less UNDER_TOP, so the floor under every crack is chamber floor too.
     */
    @Override
    boolean mayEnter(int x, int y, int z) {
        int col = (x - minX) * sizeZ + (z - minZ);
        if (ceilings[col] == 0) {
            int ceiling = GeodeIsland.isCrack(l, x, z) ? crackCeiling(l, minY, topAt(x - minX, z - minZ))
                    : Math.min(BAND_HEIGHT - 1, l.altitude + (int) Math.floor(topAt(x - minX, z - minZ) - UNDER_TOP) - minY);
            ceilings[col] = Math.max(0, ceiling) + 1;
        }
        return y - minY <= ceilings[col] - 1;
    }

    /**
     * An open block of the band near the chamber's middle to fill from: the middle a few blocks over the floor, else the
     * nearest of a grid of nearby columns at a few heights (a budding block or a lump of floor can stand at the middle).
     * None when every one is rock or outside the band.
     */
    @Override
    int[] startPoints() {
        long[] centre = com.skylore.islands.worldgen.IslandLayout.unwarp(l.centerX, l.centerZ);
        int floorY = l.altitude + GeodeIsland.FLOOR_DY;
        for (int ring = 0; ring <= START_REACH; ring += START_SPACING) {
            for (int dx = -ring; dx <= ring; dx += START_SPACING) {
                for (int dz = -ring; dz <= ring; dz += START_SPACING) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) != ring) {
                        continue;
                    }
                    for (int h : START_HEIGHTS) {
                        int x = (int) centre[0] + dx;
                        int z = (int) centre[1] + dz;
                        if (inside(x, floorY + h, z) && !isSolid(x, floorY + h, z)) {
                            return new int[] {x, floorY + h, z};
                        }
                    }
                }
            }
        }
        return new int[0];
    }

    /** A few loose amethyst clusters on the floor's own level, at hashed columns. */
    @Override
    void placeFirst() {
        long h = l.cellHash * 0x9FB21C651E98DF25L + 0xC13FA9A902A6328FL;
        h ^= h >>> 29;
        int want = CLUSTERS_MIN + (int) Math.floorMod(h, (long) CLUSTERS_SPREAD);
        int floorY = l.altitude + GeodeIsland.FLOOR_DY + 1;
        for (int t = 0, placed = 0; t < CLUSTER_TRIES && placed < want; t++) {
            h = h * 6364136223846793005L + 1442695040888963407L;
            int idx = floorOf(minX + (int) Math.floorMod(h >>> 20, (long) sizeX),
                    minZ + (int) Math.floorMod(h >>> 42, (long) sizeZ));
            if (idx >= 0 && idx % sizeY + minY == floorY && canStand(idx)) {
                add(idx, LIGHT_CLUSTER);
                placed++;
            }
        }
    }
}
