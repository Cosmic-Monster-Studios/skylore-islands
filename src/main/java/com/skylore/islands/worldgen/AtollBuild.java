package com.skylore.islands.worldgen;

import com.skylore.islands.worldgen.density.CellularIslandDensityFunction.IslandLayout;
import com.skylore.islands.worldgen.density.CellularIslandDensityFunction.WaterColumn;

import java.util.Arrays;
import java.util.SplittableRandom;

/**
 * Works out, once per atoll while its {@link AtollIsland.Shape} is built, what the shape keeps besides its distance
 * grid and its hole: the crest's distance from the hole's centre along every heading (where the distance from the
 * hole's wall meets the distance in from the outline, smoothed round), the lagoon's half-width per heading (narrowed
 * where the banks would leave no ground outside them), the falls and their ledges, the life on the lagoon's bed, the
 * cache's spot and the debug command's landing. Everything here is dropped once the shape is built.
 */
final class AtollBuild {
    /** Headings the crest is traced along, round the hole's centre. */
    static final int HEADINGS = 256;
    /** The crest is averaged over this many headings either way. */
    private static final int SMOOTH = 4;
    /** The farthest the crest is looked for past the hole's wall. */
    private static final int MARCH = 400;
    /** The four axes outward from the hole's centre, as unit vectors in x and z. */
    private static final int[][] AXES = {{1, 0}, {0, 1}, {-1, 0}, {0, -1}};
    /** A ledge's far end stays this far short of the hole's far wall; two ledges stay this far apart. */
    private static final int HOLE_SPARE = 6;
    private static final int LEDGES_APART = 4;
    /** Life: PICKLE_MIN to PICKLE_MIN + PICKLE_SPREAD - 1 sea pickles, CORAL_MIN to + CORAL_SPREAD - 1 corals. */
    static final int PICKLE_MIN = 6;
    private static final int PICKLE_SPREAD = 7;
    static final int CORAL_MIN = 8;
    private static final int CORAL_SPREAD = 9;
    /** A block holds at most PICKLE_CLUSTER sea pickles, as vanilla's does. */
    private static final int PICKLE_CLUSTER = 4;
    /** Tries per life site; sites stay LIFE_APART apart and NOTCH_CLEAR columns off a notch's sides. */
    private static final int LIFE_TRIES = 60;
    private static final int LIFE_APART = 3;
    private static final int NOTCH_CLEAR = 4;

    private final IslandLayout l;
    private final AtollIsland.Shape s;
    private final long hash;
    private final float[] crest = new float[HEADINGS];
    private final byte[] half = new byte[HEADINGS];
    private int narrowed;

    AtollBuild(IslandLayout l, AtollIsland.Shape s, long hash) {
        this.l = l;
        this.s = s;
        this.hash = hash;
        float[] raw = new float[HEADINGS];
        for (int i = 0; i < HEADINGS; i++) {
            double a = i * 2.0 * Math.PI / HEADINGS;
            double cos = Math.cos(a);
            double sin = Math.sin(a);
            double before = -s.grid.inDist(s.hx + (int) Math.round(s.radius * cos),
                    s.hz + (int) Math.round(s.radius * sin));
            raw[i] = (float) (s.radius + 1);
            for (int r = s.radius + 1; r <= s.radius + MARCH; r++) {
                double gap = (r - s.radius) - s.grid.inDist(s.hx + (int) Math.round(r * cos),
                        s.hz + (int) Math.round(r * sin));
                if (gap >= 0.0) {
                    raw[i] = (float) (r - 1 + (before >= 0.0 ? 0.0 : -before / (gap - before)));
                    break;
                }
                before = gap;
            }
        }
        for (int i = 0; i < HEADINGS; i++) {
            double sum = 0.0;
            for (int k = -SMOOTH; k <= SMOOTH; k++) {
                sum += raw[Math.floorMod(i + k, HEADINGS)];
            }
            crest[i] = (float) (sum / (2 * SMOOTH + 1));
        }
    }

    /** The crest's distance from the hole's centre per heading. */
    float[] crest() {
        return crest;
    }

    /**
     * The lagoon's half-width in half blocks per heading: {@code base} where the lagoon, its banks and OUTSIDE_MIN
     * blocks of ring outside each fit between the hole's wall and the outline, narrowed half a block at a time down to
     * HALF2_LEAST where they do not.
     */
    byte[] half(int base) {
        for (int i = 0; i < HEADINGS; i++) {
            double a = i * 2.0 * Math.PI / HEADINGS;
            double inner = crest[i] - s.radius;
            int h = base;
            while (h > AtollIsland.HALF2_LEAST && (inner < h * 0.5 + AtollIsland.BANK_W + AtollIsland.OUTSIDE_MIN
                    || outsideAt(a, crest[i] + h * 0.5 + AtollIsland.BANK_W) < AtollIsland.OUTSIDE_MIN)) {
                h--;
            }
            narrowed += h < base ? 1 : 0;
            half[i] = (byte) h;
        }
        return half;
    }

    /** The distance in from the outline at {@code r} blocks from the hole's centre along heading {@code a}. */
    private double outsideAt(double a, double r) {
        return s.grid.inDist(s.hx + (int) Math.round(r * Math.cos(a)), s.hz + (int) Math.round(r * Math.sin(a)));
    }

    /** Headings where the lagoon was narrowed. */
    int narrowed() {
        return narrowed;
    }

    /**
     * The falls: on islands of radius TWO_FALLS_RADIUS and up, the two opposite axes that both fit with the shortest
     * notches between them; otherwise, or where no two fit, the one axis that fits with the shortest notch; none where
     * none fits. Ties go to the axes in an order the hash picks.
     */
    FallWorks[] falls() {
        int start = (int) ((hash >>> 12) & 3);
        FallWorks[] cand = new FallWorks[4];
        int[] run = new int[4];
        for (int k = 0; k < 4; k++) {
            FallWorks f = fall(k);
            if (fits(f)) {
                cand[k] = f;
                run[k] = f.face - f.notchFrom;
            }
        }
        if (l.baseRadius >= AtollIsland.TWO_FALLS_RADIUS) {
            int best = -1;
            for (int j = 0; j < 4; j++) {
                int k = (start + j) & 3;
                int o = (k + 2) & 3;
                if (k < o && cand[k] != null && cand[o] != null && apart(cand[k], cand[o])
                        && (best < 0 || run[k] + run[o] < run[best] + run[(best + 2) & 3])) {
                    best = k;
                }
            }
            if (best >= 0) {
                return new FallWorks[] {cand[best], cand[(best + 2) & 3]};
            }
        }
        int best = -1;
        for (int j = 0; j < 4; j++) {
            int k = (start + j) & 3;
            if (cand[k] != null && (best < 0 || run[k] < run[best])) {
                best = k;
            }
        }
        return best < 0 ? new FallWorks[0] : new FallWorks[] {cand[best]};
    }

    /**
     * The fall on axis {@code k}, heading into the hole from its wall: its frame round the hole's centre runs inward,
     * its face is the wall's row nearest {@code -radius} that falls on a column of terrain corners (so the face stands
     * plumb, as the cascade's does), its notch runs out of the lagoon's middle, and its drop and pool radius come from
     * the hash.
     */
    private FallWorks fall(int k) {
        int ax = -AXES[k][0];
        int az = -AXES[k][1];
        int share = -s.radius;
        int onCorner = ax != 0 ? -s.hx * ax : -s.hz * az;
        int face = share + Math.floorMod(onCorner - share + 2, DarkSpaceLights.CELL_H) - 2;
        double f = Math.floorMod(k * HEADINGS / 4, HEADINGS);
        int notchFrom = -(int) Math.round(crest[(int) f]);
        long h = AtollIsland.mix(hash + 0x9E3779B97F4A7C15L * (k + 1));
        int drop = AtollIsland.DROP_MIN + (int) Math.floorMod(h, (long) AtollIsland.DROP_SPREAD);
        int poolR = AtollIsland.POOL_R_MIN + (int) ((h >>> 8) & 1);
        int poolY = s.lagoonY - drop;
        return new FallWorks(s.hx, s.hz, ax, az, face, notchFrom, face + 1 + poolR, poolR, s.lagoonY, poolY,
                s.lagoonY - s.depth - WaterColumn.FLOOR_PATCH_DEPTH);
    }

    /**
     * True when fall {@code f} fits: its notch runs out of the lagoon to the wall, its ledge ends HOLE_SPARE short of
     * the hole's far wall, and its ledge, pool and rim and the ring behind its face stand on the island's own columns
     * (in at least a block from the outline). Every ledge column is in front of the face, where the hole's cut takes
     * everything over the ledge's floor, so each is open to the sky itself and no ring overhangs it.
     */
    private boolean fits(FallWorks f) {
        if (f.notchFrom >= f.face || f.poolA + s.ledgeR > s.radius - HOLE_SPARE) {
            return false;
        }
        int reach = (int) Math.ceil(s.ledgeR) + 1;
        for (int a = f.face - 12; a <= f.poolA + reach; a++) {
            for (int c = -reach; c <= reach; c++) {
                double da = a - f.poolA;
                boolean ledge = a > f.face && da * da + c * c < s.ledgeR * s.ledgeR;
                if (!ledge && a > f.face) {
                    continue;
                }
                int x = f.x(a, c);
                int z = f.z(a, c);
                if (s.grid.inDist(x, z) < 1.0) {
                    return false;
                }
            }
        }
        return true;
    }

    /** True when the ledges of opposite falls {@code f} and {@code g} stay LEDGES_APART apart across the hole. */
    private boolean apart(FallWorks f, FallWorks g) {
        return -(g.poolA + s.ledgeR) - (f.poolA + s.ledgeR) >= LEDGES_APART;
    }

    /**
     * The life sites, SITE_STRIDE ints each: PICKLE_MIN or more sea pickles shared out in clusters of 1 to 4 a block,
     * then CORAL_MIN or more corals, each a block or a fan, on lagoon columns whose four sides are lagoon too,
     * NOTCH_CLEAR off each notch and LIFE_APART apart, the block over the bed.
     */
    int[] life(AtollIsland.Shape s) {
        SplittableRandom r = new SplittableRandom(AtollIsland.mix(hash ^ 0x2545F4914F6CDD1DL));
        int pickles = PICKLE_MIN + r.nextInt(PICKLE_SPREAD);
        int corals = CORAL_MIN + r.nextInt(CORAL_SPREAD);
        int[] out = new int[(pickles + corals) * AtollIsland.SITE_STRIDE];
        int n = 0;
        int y = s.lagoonY - s.depth + 1;
        int left = pickles;
        int coralsLeft = corals;
        for (int tries = 0; (left > 0 || coralsLeft > 0) && tries < LIFE_TRIES * (pickles + corals); tries++) {
            int kind;
            int count;
            if (left > 0) {
                kind = AtollIsland.SEA_PICKLE;
                count = Math.min(left, 1 + r.nextInt(PICKLE_CLUSTER));
            } else {
                kind = r.nextBoolean() ? AtollIsland.CORAL_BLOCK : AtollIsland.CORAL_FAN;
                count = 1;
            }
            double a = r.nextDouble() * 2.0 * Math.PI;
            double f = a * (HEADINGS / (2.0 * Math.PI));
            double off = (r.nextDouble() * 2.0 - 1.0) * (s.halfAt(f) - 2.0);
            double rr = s.crestAt(f) + off;
            int x = s.hx + (int) Math.round(rr * Math.cos(a));
            int z = s.hz + (int) Math.round(rr * Math.sin(a));
            if (!lifeFits(s, x, z, out, n)) {
                continue;
            }
            out[n++] = x;
            out[n++] = y;
            out[n++] = z;
            out[n++] = kind;
            out[n++] = count;
            if (kind == AtollIsland.SEA_PICKLE) {
                left -= count;
            } else {
                coralsLeft--;
            }
        }
        return Arrays.copyOf(out, n);
    }

    private static boolean lifeFits(AtollIsland.Shape s, int x, int z, int[] taken, int n) {
        if (AtollIsland.part(s, x, z) != AtollIsland.LAGOON || AtollIsland.part(s, x + 1, z) != AtollIsland.LAGOON
                || AtollIsland.part(s, x - 1, z) != AtollIsland.LAGOON
                || AtollIsland.part(s, x, z + 1) != AtollIsland.LAGOON
                || AtollIsland.part(s, x, z - 1) != AtollIsland.LAGOON) {
            return false;
        }
        for (FallWorks f : s.falls) {
            int a = f.along(x, z);
            if (a > f.notchFrom - AtollIsland.HALF2_MIN / 2 - 4 - NOTCH_CLEAR && a <= f.face
                    && Math.abs(f.across(x, z)) <= FallWorks.NOTCH_HALF + 1 + NOTCH_CLEAR) {
                return false;
            }
        }
        for (int i = 0; i < n; i += AtollIsland.SITE_STRIDE) {
            if (Math.abs(taken[i] - x) < LIFE_APART && Math.abs(taken[i + 2] - z) < LIFE_APART) {
                return false;
            }
        }
        return true;
    }

    /**
     * The cache's spot {x, floorY, z}: on the lowest ledge, just past its pool's rim to one side (the hash picks
     * which), level with the pool's middle; empty without a fall.
     */
    int[] cache(AtollIsland.Shape s) {
        FallWorks low = null;
        for (FallWorks f : s.falls) {
            if (low == null || f.poolY < low.poolY) {
                low = f;
            }
        }
        if (low == null) {
            return new int[0];
        }
        int side = ((hash >>> 20) & 1) == 0 ? 1 : -1;
        int c = side * (low.poolR + FallWorks.RIM + 1);
        return new int[] {low.x(low.poolA, c), low.poolY + 1, low.z(low.poolA, c)};
    }

    /**
     * Where the debug command lands {x, y, z}: the top block of the outer bank's middle a quarter turn round from the
     * first fall (the first heading an eighth of a turn on from there that has one), over the ring.
     */
    int[] ringTop(AtollIsland.Shape s) {
        double from = s.falls.length == 0 ? 0.0
                : Math.atan2(-s.falls[0].az, -s.falls[0].ax) + Math.PI / 2.0;
        int[] first = null;
        for (int k = 0; k < 8; k++) {
            double a = from + k * Math.PI / 4.0;
            double f = a * (HEADINGS / (2.0 * Math.PI));
            f -= Math.floor(f / HEADINGS) * HEADINGS;
            double r = s.crestAt(f) + s.halfAt(f) + AtollIsland.BANK_W / 2.0;
            int x = s.hx + (int) Math.round(r * Math.cos(a));
            int z = s.hz + (int) Math.round(r * Math.sin(a));
            int[] at = {x, s.lagoonY + 1, z};
            if (first == null) {
                first = at;
            }
            if (AtollIsland.part(s, x, z) == AtollIsland.BANK) {
                return at;
            }
        }
        return first;
    }
}
