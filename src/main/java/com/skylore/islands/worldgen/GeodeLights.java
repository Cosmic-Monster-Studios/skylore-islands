package com.skylore.islands.worldgen;

import com.skylore.islands.config.SkyloreConfig;
import com.skylore.islands.worldgen.density.CellularIslandDensityFunction.IslandLayout;

import java.util.Arrays;
import java.util.BitSet;

/**
 * Where a geode chamber's lights go: glow lichen, so every open block over the chamber's ground (its floor, the ledges
 * up its walls, the floor under the cracks) has block light and no monster spawns in there, plus a few loose amethyst
 * clusters on the floor.
 *
 * <p>Worked out once per island from the terrain its chunks will have: the island's density at the terrain's corners
 * over the chamber's lower part, interpolated as the noise generator does it. Lichen goes first on a lattice over the
 * floor, then, for each block of ground the lattice leaves dark (along the walls, mostly), on the ground or wall near
 * it where it lights the most dark ground.
 */
final class GeodeLights {
    /** Terrain corners are this far apart across and this far apart up. */
    private static final int CELL_H = 4;
    private static final int CELL_V = 8;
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

    /** Light glow lichen and an amethyst cluster give. */
    private static final int LICHEN_LIGHT = 7;
    private static final int CLUSTER_LIGHT = 5;
    /**
     * The floor lattice: columns where x - LATTICE_SHEAR * z is a multiple of LATTICE, which puts each one's nearest
     * neighbours at (6, 7) and (7, -6). The diamonds of blocks six moves round them tile a flat floor exactly; where the
     * floor rises or falls a block, the dark blocks left are filled like the rest.
     */
    private static final int LATTICE = 85;
    private static final int LATTICE_SHEAR = 13;
    /** Lichen added for a dark block goes within six moves of it, so it lights it. */
    private static final int FILL_REACH = LICHEN_LIGHT - 1;
    /** Loose clusters per chamber: CLUSTERS_MIN to CLUSTERS_MIN + CLUSTERS_SPREAD - 1. */
    private static final int CLUSTERS_MIN = 3;
    private static final int CLUSTERS_SPREAD = 4;
    private static final int CLUSTER_TRIES = 200;
    /** Side of the cube {@link #within} reaches round its start, and the cube index moves along each of fillAround's six. */
    private static final int WITHIN_MAX = LICHEN_LIGHT - 1;
    private static final int CUBE = 2 * WITHIN_MAX + 1;
    private static final int[] CUBE_MOVES = {CUBE * CUBE, -CUBE * CUBE, CUBE, -CUBE, 1, -1};

    /** Direction ordinals, as a lichen's face is stored: the face it sits on. */
    private static final int DOWN = 0;
    private static final int UP = 1;
    private static final int NORTH = 2;
    private static final int SOUTH = 3;
    private static final int WEST = 4;
    private static final int EAST = 5;

    private final IslandLayout l;
    private final int minX;
    private final int minZ;
    private final int minY;
    private final int sizeX;
    private final int sizeZ;
    private final int sizeY;
    private final int cy0;
    private final int ncz;
    private final int ncy;
    private final double[] corners;
    /** The island's designed top thickness at each corner column. */
    private final double[] tops;
    /** Blocks whose solidity is worked out yet, and those of them that are solid. */
    private final BitSet known = new BitSet();
    private final BitSet solid = new BitSet();
    /** The chamber's open blocks, and those of them standing on solid ground. */
    private final BitSet air = new BitSet();
    private final BitSet ground = new BitSet();
    /** The open blocks round the budding amethyst, where its clusters grow. */
    private final BitSet clusterSpots = new BitSet();
    private final byte[] light;
    /** Blocks a light is placed in: a later light never takes one. */
    private final BitSet occupied = new BitSet();
    /**
     * Marks for {@link #within}, over the cube of blocks it can reach round its start (indexed by offset): a block is
     * seen when its mark is the current pass.
     */
    private final int[] cube = new int[CUBE * CUBE * CUBE];
    private int pass;
    private final int[] around = new int[6];
    private int[] out = new int[64 * GeodeIsland.LIGHT_STRIDE];
    private int n;

    private GeodeLights(IslandLayout l) {
        this.l = l;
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
        minX = lowX - CELL_H;
        minZ = lowZ - CELL_H;
        sizeX = highX - lowX + 2 * CELL_H;
        sizeZ = highZ - lowZ + 2 * CELL_H;
        minY = l.altitude + GeodeIsland.FLOOR_DY - BAND_BELOW;
        int ncx = sizeX / CELL_H + 1;
        ncz = sizeZ / CELL_H + 1;
        tops = new double[ncx * ncz];
        int height = BAND_HEIGHT;
        for (int i = 0; i < ncx; i++) {
            for (int k = 0; k < ncz; k++) {
                int x = minX + i * CELL_H;
                int z = minZ + k * CELL_H;
                tops[i * ncz + k] = GeodeIsland.topAt(l, x, z);
                if (GeodeIsland.isCrack(l, x, z)) {
                    height = Math.max(height, crackCeiling(tops[i * ncz + k]) + 1);
                }
            }
        }
        sizeY = Math.min(height, MAX_HEIGHT);
        cy0 = Math.floorDiv(minY, CELL_V) * CELL_V;
        ncy = (minY + sizeY - cy0) / CELL_V + 2;
        corners = new double[ncx * ncz * ncy];
        for (int i = 0; i < ncx; i++) {
            for (int k = 0; k < ncz; k++) {
                for (int j = 0; j < ncy; j++) {
                    corners[(i * ncz + k) * ncy + j] = IslandVolume.compute(minX + i * CELL_H, cy0 + j * CELL_V,
                            minZ + k * CELL_H, SkyloreConfig.cellSize(), SkyloreConfig.minIslandAltitude(),
                            SkyloreConfig.maxIslandAltitude(), SkyloreConfig.minIslandRadius(), SkyloreConfig.maxIslandRadius());
                }
            }
        }
        light = new byte[sizeX * sizeZ * sizeY];
        int[] b = GeodeIsland.buddingSites(l);
        int[][] offsets = {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}};
        for (int i = 0; i < b.length; i += 3) {
            for (int[] s : offsets) {
                if (inside(b[i] + s[0], b[i + 1] + s[1], b[i + 2] + s[2])) {
                    clusterSpots.set(index(b[i] + s[0], b[i + 1] + s[1], b[i + 2] + s[2]));
                }
            }
        }
    }

    /** The highest band height a crack column with designed top thickness {@code top} keeps air at. */
    private int crackCeiling(double top) {
        return l.altitude + (int) Math.floor(top - UNDER_TOP) + CEILING_SLACK - minY;
    }

    /** Builds started since the class loaded (test hook). */
    static final java.util.concurrent.atomic.AtomicInteger BUILDS = new java.util.concurrent.atomic.AtomicInteger();

    /** The lights of {@code l} as (x, y, z, kind) per light: the open block it goes in and what it is. */
    static int[] compute(IslandLayout l) {
        BUILDS.incrementAndGet();
        GeodeLights g = new GeodeLights(l);
        if (!g.floodChamber()) {
            return new int[0];
        }
        g.placeClusters();
        g.placeLattice();
        g.fillDark();
        return Arrays.copyOf(g.out, g.n);
    }

    // ---- terrain ---------------------------------------------------------------------------------------------

    private boolean inside(int x, int y, int z) {
        return x >= minX && x < minX + sizeX && z >= minZ && z < minZ + sizeZ && y >= minY && y < minY + sizeY;
    }

    private int index(int x, int y, int z) {
        return ((x - minX) * sizeZ + (z - minZ)) * sizeY + (y - minY);
    }

    private double corner(int i, int j, int k) {
        return corners[(i * ncz + k) * ncy + j];
    }

    private static double lerp(double t, double a, double b) {
        return a + t * (b - a);
    }

    /** True for a solid block of the band, as the terrain's interpolated density has it. */
    private boolean isSolid(int idx) {
        if (!known.get(idx)) {
            known.set(idx);
            int col = idx / sizeY;
            int dx = col / sizeZ;
            int dz = col % sizeZ;
            int y = idx % sizeY + minY;
            int i = dx / CELL_H;
            int k = dz / CELL_H;
            int j = Math.floorDiv(y - cy0, CELL_V);
            double tx = (dx - i * CELL_H) / (double) CELL_H;
            double tz = (dz - k * CELL_H) / (double) CELL_H;
            double ty = (y - cy0 - j * CELL_V) / (double) CELL_V;
            double bottom = lerp(tz, lerp(tx, corner(i, j, k), corner(i + 1, j, k)),
                    lerp(tx, corner(i, j, k + 1), corner(i + 1, j, k + 1)));
            double top = lerp(tz, lerp(tx, corner(i, j + 1, k), corner(i + 1, j + 1, k)),
                    lerp(tx, corner(i, j + 1, k + 1), corner(i + 1, j + 1, k + 1)));
            if (lerp(ty, bottom, top) > 0.0) {
                solid.set(idx);
            }
        }
        return solid.get(idx);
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
     * Fills {@link #around} with the six blocks round {@code idx} (east, west, up, down, south, north), -1 for those
     * outside the band.
     */
    private void fillAround(int idx) {
        int y = idx % sizeY;
        int col = idx / sizeY;
        int dx = col / sizeZ;
        int dz = col % sizeZ;
        around[0] = dx + 1 < sizeX ? idx + sizeZ * sizeY : -1;
        around[1] = dx > 0 ? idx - sizeZ * sizeY : -1;
        around[2] = y + 1 < sizeY ? idx + 1 : -1;
        around[3] = y > 0 ? idx - 1 : -1;
        around[4] = dz + 1 < sizeZ ? idx + sizeY : -1;
        around[5] = dz > 0 ? idx - sizeY : -1;
    }

    /**
     * Fills {@link #air} with the open blocks reachable from the chamber's middle, staying under the island's designed
     * top, and {@link #ground} with those over a solid block. Away from the cracks it stays in the band's lowest
     * BAND_HEIGHT blocks; in a crack's columns (the slit through the roof and the trench out across the ring) it goes up
     * to the dome's designed top less UNDER_TOP, so the floor under every crack is chamber floor too. False
     * when no open start is found near the middle.
     */
    private boolean floodChamber() {
        int start = startPoint();
        if (start < 0) {
            return false;
        }
        // Per column the band height the air stays under, plus one; 0 until asked.
        int[] ceilings = new int[sizeX * sizeZ];
        // A ring of the open blocks still to expand from (the fill's front, far smaller than the chamber), its length a
        // power of two.
        int[] queue = new int[4096];
        int head = 0;
        int count = 0;
        air.set(start);
        queue[count++] = start;
        while (count > 0) {
            int from = queue[head];
            head = (head + 1) & (queue.length - 1);
            count--;
            fillAround(from);
            for (int j : around) {
                if (j < 0 || air.get(j) || isSolid(j)) {
                    continue;
                }
                int col = j / sizeY;
                if (ceilings[col] == 0) {
                    int x = col / sizeZ + minX;
                    int z = col % sizeZ + minZ;
                    int ceiling = GeodeIsland.isCrack(l, x, z) ? crackCeiling(topAt(x - minX, z - minZ))
                            : Math.min(BAND_HEIGHT - 1, l.altitude + (int) Math.floor(topAt(x - minX, z - minZ) - UNDER_TOP) - minY);
                    ceilings[col] = Math.max(0, ceiling) + 1;
                }
                if (j % sizeY > ceilings[col] - 1) {
                    continue;
                }
                air.set(j);
                if (count == queue.length) {
                    int[] grown = new int[queue.length * 2];
                    for (int i = 0; i < count; i++) {
                        grown[i] = queue[(head + i) & (queue.length - 1)];
                    }
                    queue = grown;
                    head = 0;
                }
                queue[(head + count) & (queue.length - 1)] = j;
                count++;
            }
        }
        for (int idx = air.nextSetBit(0); idx >= 0; idx = air.nextSetBit(idx + 1)) {
            if (idx % sizeY > 0 && isSolid(idx - 1)) {
                ground.set(idx);
            }
        }
        return true;
    }

    /**
     * An open block of the band near the chamber's middle to fill from: the middle a few blocks over the floor, else the
     * nearest of a grid of nearby columns at a few heights (a budding block or a lump of floor can stand at the middle).
     * -1 when every one is rock or outside the band.
     */
    private int startPoint() {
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
                        if (inside(x, floorY + h, z) && !isSolid(index(x, floorY + h, z))) {
                            return index(x, floorY + h, z);
                        }
                    }
                }
            }
        }
        return -1;
    }

    // ---- lights ----------------------------------------------------------------------------------------------

    /** True when chamber block {@code idx} can take a light standing on the ground. */
    private boolean canStand(int idx) {
        return ground.get(idx) && !clusterSpots.get(idx) && !occupied.get(idx);
    }

    /**
     * The face lichen in chamber block {@code idx} sits on: the ground under it, else a wall beside it, else the roof;
     * -1 where it can't go.
     */
    private int faceFor(int idx) {
        if (!air.get(idx) || clusterSpots.get(idx) || occupied.get(idx)) {
            return -1;
        }
        fillAround(idx);
        if (around[3] >= 0 && isSolid(around[3])) {
            return DOWN;
        }
        if (around[0] >= 0 && isSolid(around[0])) {
            return EAST;
        }
        if (around[1] >= 0 && isSolid(around[1])) {
            return WEST;
        }
        if (around[4] >= 0 && isSolid(around[4])) {
            return SOUTH;
        }
        if (around[5] >= 0 && isSolid(around[5])) {
            return NORTH;
        }
        return around[2] >= 0 && isSolid(around[2]) ? UP : -1;
    }

    private void add(int idx, int kind) {
        if (n == out.length) {
            out = Arrays.copyOf(out, n * 2);
        }
        int col = idx / sizeY;
        out[n] = col / sizeZ + minX;
        out[n + 1] = idx % sizeY + minY;
        out[n + 2] = col % sizeZ + minZ;
        out[n + 3] = kind;
        n += GeodeIsland.LIGHT_STRIDE;
        occupied.set(idx);
        spread(idx, kind == GeodeIsland.LIGHT_CLUSTER ? CLUSTER_LIGHT : LICHEN_LIGHT);
    }

    /** Raises the light round {@code idx} from a source of {@code level} there, one less per move through open blocks. */
    private void spread(int idx, int level) {
        if (light[idx] >= level) {
            return;
        }
        light[idx] = (byte) level;
        int[] queue = new int[256];
        int tail = 0;
        queue[tail++] = idx;
        for (int head = 0; head < tail; head++) {
            int next = light[queue[head]] - 1;
            if (next <= 0) {
                continue;
            }
            fillAround(queue[head]);
            for (int j : around) {
                if (j >= 0 && light[j] < next && !isSolid(j)) {
                    light[j] = (byte) next;
                    if (tail == queue.length) {
                        queue = Arrays.copyOf(queue, tail * 2);
                    }
                    queue[tail++] = j;
                }
            }
        }
    }

    /** The lowest ground block of column (x, z), or -1 when the chamber has no ground there. */
    private int floorOf(int x, int z) {
        if (x < minX || x >= minX + sizeX || z < minZ || z >= minZ + sizeZ) {
            return -1;
        }
        int base = ((x - minX) * sizeZ + (z - minZ)) * sizeY;
        int idx = ground.nextSetBit(base);
        return idx >= 0 && idx < base + sizeY ? idx : -1;
    }

    /** A few loose amethyst clusters on the floor's own level, at hashed columns. */
    private void placeClusters() {
        long h = l.cellHash * 0x9FB21C651E98DF25L + 0xC13FA9A902A6328FL;
        h ^= h >>> 29;
        int want = CLUSTERS_MIN + (int) Math.floorMod(h, (long) CLUSTERS_SPREAD);
        int floorY = l.altitude + GeodeIsland.FLOOR_DY + 1;
        for (int t = 0, placed = 0; t < CLUSTER_TRIES && placed < want; t++) {
            h = h * 6364136223846793005L + 1442695040888963407L;
            int idx = floorOf(minX + (int) Math.floorMod(h >>> 20, (long) sizeX),
                    minZ + (int) Math.floorMod(h >>> 42, (long) sizeZ));
            if (idx >= 0 && idx % sizeY + minY == floorY && canStand(idx)) {
                add(idx, GeodeIsland.LIGHT_CLUSTER);
                placed++;
            }
        }
    }

    /** Lichen on the floor of every lattice column the chamber has ground in. */
    private void placeLattice() {
        long h = l.cellHash * 0xD6E8FEB86659FD93L + 0xA0761D6478BD642FL;
        h ^= h >>> 31;
        int offset = (int) Math.floorMod(h, (long) LATTICE);
        for (int z = minZ; z < minZ + sizeZ; z++) {
            for (int x = minX + Math.floorMod(LATTICE_SHEAR * z - offset - minX, LATTICE); x < minX + sizeX; x += LATTICE) {
                int idx = floorOf(x, z);
                if (idx >= 0 && canStand(idx)) {
                    add(idx, GeodeIsland.LIGHT_LICHEN + DOWN);
                }
            }
        }
    }

    /**
     * For each ground block still dark, in order, lichen within reach of it where it lights the most dark ground. Dark
     * blocks are tried first: one already lit sits nearer a light, so it lights less of the dark.
     */
    private void fillDark() {
        for (int idx = ground.nextSetBit(0); idx >= 0; idx = ground.nextSetBit(idx + 1)) {
            if (light[idx] == 0 && !lightUp(idx, true)) {
                lightUp(idx, false);
            }
        }
    }

    /** Lichen within reach of dark block {@code idx} where it lights the most dark ground; false when none can go. */
    private boolean lightUp(int idx, boolean darkOnly) {
        int best = -1;
        int bestFace = -1;
        int bestScore = -1;
        for (int c : within(idx, FILL_REACH)) {
            int face = darkOnly && light[c] > 0 ? -1 : faceFor(c);
            if (face < 0) {
                continue;
            }
            int score = darkGroundLitFrom(c);
            if (score > bestScore) {
                bestScore = score;
                best = c;
                bestFace = face;
            }
        }
        if (best < 0) {
            return false;
        }
        add(best, GeodeIsland.LIGHT_LICHEN + bestFace);
        return true;
    }

    /**
     * The open blocks within {@code moves} (at most WITHIN_MAX) moves of {@code idx} through open blocks, nearest first,
     * {@code idx} first.
     */
    private int[] within(int idx, int moves) {
        int[] found = new int[256];
        int[] at = new int[256];
        int[] depth = new int[256];
        int count = 0;
        pass++;
        int middle = (WITHIN_MAX * CUBE + WITHIN_MAX) * CUBE + WITHIN_MAX;
        cube[middle] = pass;
        found[count] = idx;
        at[count] = middle;
        depth[count++] = 0;
        for (int head = 0; head < count; head++) {
            if (depth[head] == moves) {
                continue;
            }
            fillAround(found[head]);
            for (int k = 0; k < 6; k++) {
                int j = around[k];
                int c = at[head] + CUBE_MOVES[k];
                if (j < 0 || cube[c] == pass || isSolid(j)) {
                    continue;
                }
                cube[c] = pass;
                if (count == found.length) {
                    found = Arrays.copyOf(found, count * 2);
                    at = Arrays.copyOf(at, count * 2);
                    depth = Arrays.copyOf(depth, count * 2);
                }
                found[count] = j;
                at[count] = c;
                depth[count++] = depth[head] + 1;
            }
        }
        return Arrays.copyOf(found, count);
    }

    /** How many dark ground blocks lichen in {@code idx} would light. */
    private int darkGroundLitFrom(int idx) {
        int score = 0;
        for (int j : within(idx, LICHEN_LIGHT - 1)) {
            if (light[j] == 0 && ground.get(j)) {
                score++;
            }
        }
        return score;
    }
}
