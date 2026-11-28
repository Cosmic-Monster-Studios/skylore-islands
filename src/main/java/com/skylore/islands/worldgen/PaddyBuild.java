package com.skylore.islands.worldgen;

import com.skylore.islands.config.SkyloreConfig;
import com.skylore.islands.worldgen.density.CellularIslandDensityFunction.IslandLayout;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.SplittableRandom;

/**
 * Works out, once per paddy island while its {@link PaddyIsland.Shape} is built, what the shape keeps besides its
 * distance grid: every column inside the rim is put in its band exactly as the per-column paths put it, the columns
 * past the dykes are joined into pieces (those of one band that touch: one body of water each), and from the pieces
 * come the dry ground, the notches and the plant sites. Everything here is dropped once the shape is built.
 */
final class PaddyBuild {
    /** The four sides of a column. */
    private static final int[][] SIDES = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
    /** Two notches of one piece stand at least this far apart; any two notches' columns at least NOTCH_CLEAR. */
    private static final int NOTCH_APART = 12;
    private static final int NOTCH_CLEAR = 3;
    /** A piece gets a second notch, if the hash asks, only with at least this many columns of water. */
    private static final int SECOND_NOTCH_WATER = 200;
    /** CANE_MIN to CANE_MIN + CANE_SPREAD - 1 sugar canes, LILY_MIN to LILY_MIN + LILY_SPREAD - 1 lily pads. */
    static final int CANE_MIN = 30;
    private static final int CANE_SPREAD = 31;
    static final int LILY_MIN = 20;
    private static final int LILY_SPREAD = 21;

    private final IslandLayout l;
    private final PaddyIsland.Shape s;
    /** The columns looked at: from (x0, z0), nx by nz. */
    private final int x0;
    private final int z0;
    private final int nx;
    private final int nz;
    /**
     * Each column's band (-1 on the rim or off), whether it is a dyke column, how far in its band, and its piece (-1 on
     * a dyke).
     */
    private final byte[] band;
    private final boolean[] dyke;
    private final float[] into;
    private final int[] piece;
    private int pieceCount;
    private int[] pieceBand;
    private float[] pieceDeep;
    private int[] pieceWater;
    private boolean[] pieceDry;
    /** Columns kept clear of plants: the notches' and those round them. */
    private final boolean[] taken;
    private final List<int[]> chosen = new ArrayList<>();
    private int[] notches = new int[0];
    private int undrained;

    PaddyBuild(IslandLayout l, PaddyIsland.Shape s, int[] box) {
        this.l = l;
        this.s = s;
        x0 = box[0];
        z0 = box[1];
        nx = box[2] - box[0] + 1;
        nz = box[3] - box[1] + 1;
        int n = nx * nz;
        band = new byte[n];
        dyke = new boolean[n];
        into = new float[n];
        piece = new int[n];
        taken = new boolean[n];
        for (int i = 0; i < nx; i++) {
            for (int k = 0; k < nz; k++) {
                int at = i * nz + k;
                int x = x0 + i;
                int z = z0 + k;
                double d = s.grid.inDist(x, z);
                if (d < PaddyIsland.RIM_IN) {
                    band[at] = -1;
                    continue;
                }
                double ep = PaddyIsland.depth(s, x, z, d);
                double t = PaddyIsland.into(s, ep);
                band[at] = (byte) PaddyIsland.bandAt(s, ep);
                dyke[at] = t < PaddyIsland.DYKE_W;
                into[at] = (float) t;
            }
        }
        findPieces();
        chooseNotches();
    }

    /**
     * The islands whose rock may stand over this one's columns: those of the eight cells round it and any further one
     * that reaches its cell. Read from the layouts alone, since the shape may be built part way through a column.
     */
    static IslandLayout[] others(IslandLayout l) {
        int cell = SkyloreConfig.cellSize();
        int minAlt = SkyloreConfig.minIslandAltitude();
        int maxAlt = SkyloreConfig.maxIslandAltitude();
        int minRad = SkyloreConfig.minIslandRadius();
        int maxRad = SkyloreConfig.maxIslandRadius();
        List<IslandLayout> out = new ArrayList<>();
        for (int i = -1; i <= 1; i++) {
            for (int k = -1; k <= 1; k++) {
                if (i == 0 && k == 0) {
                    continue;
                }
                IslandLayout o = com.skylore.islands.worldgen.IslandLayout.layoutForCell(l.cellX + i, l.cellZ + k, cell,
                        minAlt, maxAlt, minRad, maxRad);
                if (o != null && o.archetype >= 0) {
                    out.add(o);
                }
            }
        }
        IslandLayout[] far = com.skylore.islands.worldgen.IslandLayout.farLayoutsForCell(l.cellX, l.cellZ, cell, minAlt,
                maxAlt, minRad, maxRad);
        for (IslandLayout o : far) {
            if (o.archetype >= 0 && (o.cellX != l.cellX || o.cellZ != l.cellZ)) {
                out.add(o);
            }
        }
        return out.toArray(new IslandLayout[0]);
    }

    private boolean inside(int i, int k) {
        return i >= 0 && k >= 0 && i < nx && k < nz;
    }

    /** The column's band, -1 outside the columns looked at. */
    private int bandOf(int i, int k) {
        return inside(i, k) ? band[i * nz + k] : -1;
    }

    /** True on a dyke column of band {@code b}. */
    private boolean dykeOf(int i, int k, int b) {
        return bandOf(i, k) == b && dyke[i * nz + k];
    }

    /** True on a column of water: inside the rim, past its band's dyke, in a piece that holds water. */
    private boolean wet(int at) {
        return piece[at] >= 0 && !pieceDry[piece[at]];
    }

    /**
     * Joins the columns past the dykes of each band that touch into pieces, and finds each piece's deepest column and
     * its size. A piece whose water would be under MIN_WATER wide everywhere is dry.
     */
    private void findPieces() {
        Arrays.fill(piece, -1);
        int[] queue = new int[band.length];
        int[] bands = new int[64];
        float[] deep = new float[64];
        int[] water = new int[64];
        for (int start = 0; start < band.length; start++) {
            if (band[start] < 0 || dyke[start] || piece[start] >= 0) {
                continue;
            }
            int id = pieceCount++;
            if (id == bands.length) {
                bands = Arrays.copyOf(bands, id * 2);
                deep = Arrays.copyOf(deep, id * 2);
                water = Arrays.copyOf(water, id * 2);
            }
            bands[id] = band[start];
            int head = 0;
            int tail = 0;
            queue[tail++] = start;
            piece[start] = id;
            while (head < tail) {
                int at = queue[head++];
                deep[id] = Math.max(deep[id], into[at]);
                water[id]++;
                int i = at / nz;
                int k = at % nz;
                for (int[] side : SIDES) {
                    int ni = i + side[0];
                    int nk = k + side[1];
                    if (!inside(ni, nk)) {
                        continue;
                    }
                    int next = ni * nz + nk;
                    if (piece[next] < 0 && band[next] == band[start] && !dyke[next]) {
                        piece[next] = id;
                        queue[tail++] = next;
                    }
                }
            }
        }
        pieceBand = Arrays.copyOf(bands, pieceCount);
        pieceDeep = Arrays.copyOf(deep, pieceCount);
        pieceWater = Arrays.copyOf(water, pieceCount);
        pieceDry = new boolean[pieceCount];
        for (int p = 0; p < pieceCount; p++) {
            pieceDry[p] = pieceDeep[p] < PaddyIsland.DYKE_W + PaddyIsland.MIN_WATER;
        }
    }

    /**
     * Whether a notch may run from water column (i, k) in direction (dx, dz): the next two columns its own
     * band's dyke, with that dyke on both sides of each (so the notch is a column wide, with rock either side), and the
     * column past them water of the band below, in a piece that holds water.
     */
    private boolean notchFits(int i, int k, int dx, int dz) {
        int b = band[i * nz + k];
        for (int a = 1; a <= 2; a++) {
            int ci = i + dx * a;
            int ck = k + dz * a;
            if (!dykeOf(ci, ck, b) || !dykeOf(ci + dz, ck + dx, b) || !dykeOf(ci - dz, ck - dx, b)) {
                return false;
            }
        }
        int fi = i + 3 * dx;
        int fk = k + 3 * dz;
        return bandOf(fi, fk) == b + 1 && wet(fi * nz + fk);
    }

    /** True when every column of a notch from (i, k) along (dx, dz) stands NOTCH_CLEAR from every notch chosen. */
    private boolean clearOfChosen(int i, int k, int dx, int dz) {
        for (int[] c : chosen) {
            for (int a = 0; a <= 3; a++) {
                for (int q = 0; q <= 3; q++) {
                    int gx = Math.abs(i + a * dx - (c[0] + q * c[2]));
                    int gz = Math.abs(k + a * dz - (c[1] + q * c[3]));
                    if (Math.max(gx, gz) < NOTCH_CLEAR) {
                        return false;
                    }
                }
            }
        }
        return true;
    }

    /**
     * Gives each piece that holds water, but the lowest band's, one notch, or two when the hash asks and it is big:
     * the first where the hash points among the places a notch fits, the second the one furthest from it, at least
     * NOTCH_APART away. A piece with no place is made dry (and counted as undrained).
     */
    private void chooseNotches() {
        List<List<int[]>> fits = new ArrayList<>();
        for (int p = 0; p < pieceCount; p++) {
            fits.add(new ArrayList<>());
        }
        for (int i = 0; i < nx; i++) {
            for (int k = 0; k < nz; k++) {
                int at = i * nz + k;
                if (!wet(at) || band[at] >= s.terraces) {
                    continue;
                }
                for (int[] side : SIDES) {
                    if (notchFits(i, k, side[0], side[1])) {
                        fits.get(piece[at]).add(new int[] {i, k, side[0], side[1]});
                    }
                }
            }
        }
        List<Integer> out = new ArrayList<>();
        // From the lowest band up, so the band below a piece has lost any piece it will lose before the piece's
        // notches are chosen.
        for (int band = s.terraces - 1; band >= 0; band--) {
            for (int p = 0; p < pieceCount; p++) {
                if (pieceBand[p] == band && !pieceDry[p]) {
                    drain(p, fits.get(p), out);
                }
            }
        }
        notches = out.stream().mapToInt(Integer::intValue).toArray();
    }

    /**
     * Gives piece {@code p} its notches among {@code places}, those still landing in water; with none, the piece is
     * made dry ground, so no water is ever left without a way down.
     */
    private void drain(int p, List<int[]> places, List<Integer> out) {
        List<int[]> live = new ArrayList<>();
        for (int[] c : places) {
            if (wet((c[0] + 3 * c[2]) * nz + c[1] + 3 * c[3])) {
                live.add(c);
            }
        }
        places = live;
        long h = mix(l.cellHash ^ 0x6A09E667F3BCC909L ^ (long) p * 0x9E3779B97F4A7C15L);
        int[] first = null;
        for (int q = 0; q < places.size() && first == null; q++) {
            int[] c = places.get((int) Math.floorMod(h + q, (long) places.size()));
            if (clearOfChosen(c[0], c[1], c[2], c[3])) {
                first = c;
            }
        }
        if (first == null) {
            undrained++;
            pieceDry[p] = true;
            return;
        }
        choose(first, out);
        if (((h >>> 40) & 1) == 0 || pieceWater[p] < SECOND_NOTCH_WATER) {
            return;
        }
        int[] second = null;
        int far = NOTCH_APART - 1;
        for (int[] c : places) {
            int apart = Math.max(Math.abs(c[0] - first[0]), Math.abs(c[1] - first[1]));
            if (apart > far && clearOfChosen(c[0], c[1], c[2], c[3])) {
                far = apart;
                second = c;
            }
        }
        if (second != null) {
            choose(second, out);
        }
    }

    /** Takes notch {@code c} (water column i, k, direction dx, dz): its columns and those round them stay clear. */
    private void choose(int[] c, List<Integer> out) {
        chosen.add(c);
        int i = c[0];
        int k = c[1];
        out.add(x0 + i + c[2]);
        out.add(z0 + k + c[3]);
        out.add(c[2]);
        out.add(c[3]);
        out.add((int) band[i * nz + k]);
        for (int a = 0; a <= 3; a++) {
            for (int di = -1; di <= 1; di++) {
                for (int dk = -1; dk <= 1; dk++) {
                    int ti = i + a * c[2] + di;
                    int tk = k + a * c[3] + dk;
                    if (inside(ti, tk)) {
                        taken[ti * nz + tk] = true;
                    }
                }
            }
        }
    }

    int[] notches() {
        return notches;
    }

    /** The notch columns' keys (two per notch, then the fall's), sorted. */
    int[] notchKeys() {
        int[] keys = new int[chosen.size() * 3];
        int n = 0;
        for (int[] c : chosen) {
            for (int a = 1; a <= 3; a++) {
                keys[n++] = s.key(x0 + c[0] + a * c[2], z0 + c[1] + a * c[3]);
            }
        }
        Arrays.sort(keys);
        return keys;
    }

    /** Each notch key's part, in the order of {@link #notchKeys}. */
    byte[] notchParts() {
        int[] keys = notchKeys();
        byte[] parts = new byte[keys.length];
        for (int[] c : chosen) {
            for (int a = 1; a <= 3; a++) {
                int key = s.key(x0 + c[0] + a * c[2], z0 + c[1] + a * c[3]);
                parts[Arrays.binarySearch(keys, key)] = (byte) (a == 3 ? PaddyIsland.FALL : PaddyIsland.NOTCH);
            }
        }
        return parts;
    }

    /** The keys of the columns of dry pieces past their dykes, sorted. */
    int[] dryKeys() {
        int[] keys = new int[64];
        int n = 0;
        for (int at = 0; at < band.length; at++) {
            if (piece[at] >= 0 && pieceDry[piece[at]]) {
                if (n == keys.length) {
                    keys = Arrays.copyOf(keys, n * 2);
                }
                keys[n++] = s.key(x0 + at / nz, z0 + at % nz);
            }
        }
        keys = Arrays.copyOf(keys, n);
        Arrays.sort(keys);
        return keys;
    }

    /**
     * The plant sites: sugar cane on dyke columns of pieces with water beside a column of that water, lily pads over
     * the water, none on or beside a notch or its fall, as many of each as the hash asks for (or as there are places),
     * picked among the places by the island's own random.
     */
    int[] plants() {
        List<Integer> cane = new ArrayList<>();
        List<Integer> lily = new ArrayList<>();
        for (int i = 0; i < nx; i++) {
            for (int k = 0; k < nz; k++) {
                int at = i * nz + k;
                if (band[at] < 0 || taken[at]) {
                    continue;
                }
                if (!dyke[at]) {
                    if (wet(at)) {
                        lily.add(at);
                    }
                    continue;
                }
                for (int[] side : SIDES) {
                    int ni = i + side[0];
                    int nk = k + side[1];
                    if (inside(ni, nk) && band[ni * nz + nk] == band[at] && wet(ni * nz + nk)) {
                        cane.add(at);
                        break;
                    }
                }
            }
        }
        SplittableRandom r = new SplittableRandom(l.cellHash ^ 0x510E527FADE682D1L);
        List<Integer> out = new ArrayList<>();
        pick(cane, CANE_MIN + r.nextInt(CANE_SPREAD), PaddyIsland.CANE, r, out);
        pick(lily, LILY_MIN + r.nextInt(LILY_SPREAD), PaddyIsland.LILY_PAD, r, out);
        return out.stream().mapToInt(Integer::intValue).toArray();
    }

    /** Up to {@code want} of {@code places}, picked at random, each as a site a block over its band's level. */
    private void pick(List<Integer> places, int want, int kind, SplittableRandom r, List<Integer> out) {
        for (int q = 0; q < want && q < places.size(); q++) {
            int j = q + r.nextInt(places.size() - q);
            int at = places.get(j);
            places.set(j, places.get(q));
            places.set(q, at);
            out.add(x0 + at / nz);
            out.add(PaddyIsland.level(s, band[at]) + 1);
            out.add(z0 + at % nz);
            out.add(kind);
        }
    }

    int wetPieces() {
        int n = 0;
        for (int p = 0; p < pieceCount; p++) {
            n += pieceDry[p] ? 0 : 1;
        }
        return n;
    }

    /** How many bands hold water in more than one piece. */
    int splitBands() {
        int[] per = new int[s.terraces + 1];
        for (int p = 0; p < pieceCount; p++) {
            if (!pieceDry[p]) {
                per[pieceBand[p]]++;
            }
        }
        int n = 0;
        for (int c : per) {
            n += c > 1 ? 1 : 0;
        }
        return n;
    }

    int dryPieces() {
        return pieceCount - wetPieces();
    }

    int undrained() {
        return undrained;
    }

    private static long mix(long h) {
        h *= 0xC2B2AE3D27D4EB4FL;
        h ^= h >>> 33;
        h *= 0xFF51AFD7ED558CCDL;
        return h ^ h >>> 33;
    }
}
