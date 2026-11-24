package com.skylore.islands.worldgen;

import com.skylore.islands.config.SkyloreConfig;
import com.skylore.islands.worldgen.density.CellularIslandDensityFunction.IslandLayout;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

import java.util.Arrays;
import java.util.BitSet;

/**
 * Where the lights of an island's dark enclosed space go (a geode's chamber, a honeycomb island's tunnels): glow
 * lichen, so every open block of the space standing on solid ground has block light and no monster spawns in there.
 *
 * <p>Worked out once per island from the terrain its chunks will have: the island's density at the terrain's corners
 * over a box round the space, interpolated as the noise generator does it. The space is flooded from the subclass's
 * start points through the open blocks it {@link #mayEnter}. Lichen goes first on a lattice over the space's lowest
 * ground, then, for each block of ground the lattice leaves dark, on the ground or wall near it where it lights the most
 * dark ground. Blocks {@link #reserve}d (what decoration places there first) never take a light.
 */
public abstract class DarkSpaceLights {
    /** Ints per light: x, y, z of the open block it goes in, and the kind. */
    public static final int LIGHT_STRIDE = 4;
    /** Glow lichen is LIGHT_LICHEN plus the {@link net.minecraft.core.Direction} ordinal of the face it sits on. */
    public static final int LIGHT_LICHEN = 0;
    /** A loose amethyst cluster standing on the ground. */
    public static final int LIGHT_CLUSTER = 6;

    /** Terrain corners are this far apart across and this far apart up. */
    static final int CELL_H = 4;
    static final int CELL_V = 8;
    /** The most blocks a box may hold: a build holds under 1.7 bytes a block. */
    static final long MAX_BLOCKS = 32L << 20;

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
    /** Side of the cube {@link #within} reaches round its start, and the cube index moves along each of fillAround's six. */
    private static final int WITHIN_MAX = LICHEN_LIGHT - 1;
    private static final int CUBE = 2 * WITHIN_MAX + 1;
    private static final int[] CUBE_MOVES = {CUBE * CUBE, -CUBE * CUBE, CUBE, -CUBE, 1, -1};

    /** Direction ordinals, as a lichen's face is stored: the face it sits on. */
    static final int DOWN = 0;
    static final int UP = 1;
    static final int NORTH = 2;
    static final int SOUTH = 3;
    static final int WEST = 4;
    static final int EAST = 5;

    final IslandLayout l;
    final int minX;
    final int minZ;
    final int minY;
    final int sizeX;
    final int sizeZ;
    final int sizeY;
    private final int cy0;
    private final int ncz;
    private final int ncy;
    private final double[] corners;
    /** Blocks whose solidity is worked out yet, and those of them that are solid. */
    private final BitSet known = new BitSet();
    private final BitSet solid = new BitSet();
    /** The space's open blocks, and those of them standing on solid ground. */
    final BitSet air = new BitSet();
    final BitSet ground = new BitSet();
    /** Blocks no light may take. */
    private final BitSet reserved = new BitSet();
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
    private int[] out = new int[64 * LIGHT_STRIDE];
    private int n;

    /**
     * Works out the terrain corners over the box of blocks {@code minX..minX + sizeX - 1} across x (and the same for z
     * and y). The box's sides are multiples of the corner spacing across. A box of over 32M blocks is left empty, so
     * the space gets no lights rather than holding more memory than a build may.
     */
    DarkSpaceLights(IslandLayout l, int minX, int minZ, int sizeX, int sizeZ, int minY, int sizeY) {
        this(l, minX, minZ, sizeX, sizeZ, minY, sizeY, MAX_BLOCKS);
    }

    /**
     * As the other constructor, with a box of over {@code maxBlocks} blocks left empty: nothing is inside it, so no
     * start opens and there are no lights.
     */
    DarkSpaceLights(IslandLayout l, int minX, int minZ, int sizeX, int sizeZ, int minY, int sizeY, long maxBlocks) {
        if ((long) sizeX * sizeZ * sizeY > maxBlocks) {
            sizeX = 0;
            sizeZ = 0;
            sizeY = 0;
        }
        this.l = l;
        this.minX = minX;
        this.minZ = minZ;
        this.sizeX = sizeX;
        this.sizeZ = sizeZ;
        this.minY = minY;
        this.sizeY = sizeY;
        int ncx = sizeX / CELL_H + 1;
        ncz = sizeZ / CELL_H + 1;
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
    }

    /** The open blocks the flood starts from, as (x, y, z) triples: it fills from each one still open and unflooded. */
    abstract int[] startPoints();

    /** True when the flood may take open block (x, y, z) of the box into the space. */
    abstract boolean mayEnter(int x, int y, int z);

    /** True when the solid block at (x, y, z) holds glow lichen on its faces; every block by default. */
    boolean holds(int x, int y, int z) {
        return true;
    }

    /** {@link #holds} for solid block {@code idx} of the box. */
    private boolean holdsAt(int idx) {
        int col = idx / sizeY;
        return holds(col / sizeZ + minX, idx % sizeY + minY, col % sizeZ + minZ);
    }

    /** Lights placed before the lattice; none by default. */
    void placeFirst() {
    }

    /** Keeps every light out of block (x, y, z): something decoration places goes there. */
    void reserve(int x, int y, int z) {
        if (inside(x, y, z)) {
            reserved.set(index(x, y, z));
        }
    }

    /** The lights as (x, y, z, kind) per light: the open block it goes in and what it is. */
    final int[] lights() {
        if (!flood()) {
            return new int[0];
        }
        placeFirst();
        placeLattice();
        fillDark();
        return Arrays.copyOf(out, n);
    }

    /** The block a light of {@code kind} is. */
    public static BlockState lightBlock(int kind) {
        return kind == LIGHT_CLUSTER
                ? Blocks.AMETHYST_CLUSTER.defaultBlockState()
                        .setValue(net.minecraft.world.level.block.AmethystClusterBlock.FACING, net.minecraft.core.Direction.UP)
                : Blocks.GLOW_LICHEN.defaultBlockState().setValue(net.minecraft.world.level.block.MultifaceBlock
                        .getFaceProperty(net.minecraft.core.Direction.values()[kind - LIGHT_LICHEN]), true);
    }

    /**
     * True where a light may go in place of {@code there}: open air, or the snow layer that a snowy biome's
     * freeze_top_layer lays on ground under open sky before the island decoration runs.
     */
    public static boolean lightFits(BlockState there) {
        return there.isAir() || there.is(Blocks.SNOW);
    }

    // ---- terrain ---------------------------------------------------------------------------------------------

    final boolean inside(int x, int y, int z) {
        return x >= minX && x < minX + sizeX && z >= minZ && z < minZ + sizeZ && y >= minY && y < minY + sizeY;
    }

    final int index(int x, int y, int z) {
        return ((x - minX) * sizeZ + (z - minZ)) * sizeY + (y - minY);
    }

    private double corner(int i, int j, int k) {
        return corners[(i * ncz + k) * ncy + j];
    }

    private static double lerp(double t, double a, double b) {
        return a + t * (b - a);
    }

    /** True for a solid block of the box, as the terrain's interpolated density has it. */
    final boolean isSolid(int idx) {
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

    /** True for a solid block at (x, y, z), which must be inside the box. */
    final boolean isSolid(int x, int y, int z) {
        return isSolid(index(x, y, z));
    }

    /**
     * Fills {@link #around} with the six blocks round {@code idx} (east, west, up, down, south, north), -1 for those
     * outside the box.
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
     * Fills {@link #air} with the open blocks reachable from the start points through blocks the space may enter, and
     * {@link #ground} with those over a solid block. False when no start point is open.
     */
    private boolean flood() {
        int[] starts = startPoints();
        boolean any = false;
        // A ring of the open blocks still to expand from (the fill's front, far smaller than the space), its length a
        // power of two.
        int[] queue = new int[4096];
        for (int s = 0; s < starts.length; s += 3) {
            if (!inside(starts[s], starts[s + 1], starts[s + 2])) {
                continue;
            }
            int start = index(starts[s], starts[s + 1], starts[s + 2]);
            if (air.get(start) || isSolid(start)) {
                continue;
            }
            any = true;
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
                    if (!mayEnter(col / sizeZ + minX, j % sizeY + minY, col % sizeZ + minZ)) {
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
        }
        if (!any) {
            return false;
        }
        for (int idx = air.nextSetBit(0); idx >= 0; idx = air.nextSetBit(idx + 1)) {
            if (idx % sizeY > 0 && isSolid(idx - 1)) {
                ground.set(idx);
            }
        }
        return true;
    }

    // ---- lights ----------------------------------------------------------------------------------------------

    /** True when space block {@code idx} can take a light standing on the ground. */
    final boolean canStand(int idx) {
        return ground.get(idx) && !reserved.get(idx) && !occupied.get(idx) && holdsAt(idx - 1);
    }

    /**
     * The face lichen in space block {@code idx} sits on: the ground under it, else a wall beside it, else the roof;
     * -1 where it can't go.
     */
    private int faceFor(int idx) {
        if (!air.get(idx) || reserved.get(idx) || occupied.get(idx)) {
            return -1;
        }
        fillAround(idx);
        if (holder(around[3])) {
            return DOWN;
        }
        if (holder(around[0])) {
            return EAST;
        }
        if (holder(around[1])) {
            return WEST;
        }
        if (holder(around[4])) {
            return SOUTH;
        }
        if (holder(around[5])) {
            return NORTH;
        }
        return holder(around[2]) ? UP : -1;
    }

    /** True for a block of the box ({@code idx} not -1) that is solid and holds lichen. */
    private boolean holder(int idx) {
        return idx >= 0 && isSolid(idx) && holdsAt(idx);
    }

    /** Places a light of {@code kind} in space block {@code idx}. */
    final void add(int idx, int kind) {
        if (n == out.length) {
            out = Arrays.copyOf(out, n * 2);
        }
        int col = idx / sizeY;
        out[n] = col / sizeZ + minX;
        out[n + 1] = idx % sizeY + minY;
        out[n + 2] = col % sizeZ + minZ;
        out[n + 3] = kind;
        n += LIGHT_STRIDE;
        occupied.set(idx);
        spread(idx, kind == LIGHT_CLUSTER ? CLUSTER_LIGHT : LICHEN_LIGHT);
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

    /** The lowest ground block of column (x, z), or -1 when the space has no ground there. */
    final int floorOf(int x, int z) {
        if (x < minX || x >= minX + sizeX || z < minZ || z >= minZ + sizeZ) {
            return -1;
        }
        int base = ((x - minX) * sizeZ + (z - minZ)) * sizeY;
        int idx = ground.nextSetBit(base);
        return idx >= 0 && idx < base + sizeY ? idx : -1;
    }

    /** Lichen on the lowest ground of every lattice column the space has ground in. */
    private void placeLattice() {
        long h = l.cellHash * 0xD6E8FEB86659FD93L + 0xA0761D6478BD642FL;
        h ^= h >>> 31;
        int offset = (int) Math.floorMod(h, (long) LATTICE);
        for (int z = minZ; z < minZ + sizeZ; z++) {
            for (int x = minX + Math.floorMod(LATTICE_SHEAR * z - offset - minX, LATTICE); x < minX + sizeX; x += LATTICE) {
                int idx = floorOf(x, z);
                if (idx >= 0 && canStand(idx)) {
                    add(idx, LIGHT_LICHEN + DOWN);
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
        add(best, LIGHT_LICHEN + bestFace);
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
