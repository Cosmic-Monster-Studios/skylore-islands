package com.skylore.islands.worldgen;

import com.skylore.islands.worldgen.density.CellularIslandDensityFunction.IslandLayout;

/**
 * Spire islands: a tall rock column in the middle of the island with a small flat top, standing on a skirt of ordinary
 * ground, and a ledge winding up its sides from the skirt to the top.
 *
 * <p>The column is drawn in block space round the block column under the island's warped centre, so its top is round
 * whatever the warp does there. It is a height field (through {@link IslandSurface#baseTop}): a flat summit of radius
 * {@link #topRadius}, widening with a concave profile to the core's foot. The ledge cannot be part of a
 * height field, since its turns stack over each other on the steep upper column, so it is a helical slab added by
 * {@link #fillLedges} as satellite-like bodies, each with a flat top and {@link #LEDGE_TOP} + {@link #LEDGE_BOTTOM}
 * blocks of rock under it. Terrain is interpolated from corners 8 blocks apart vertically and the fades are 1/8 a block,
 * so a slab at least 16 thick keeps its top exactly where it is designed, and turns at least {@link #MIN_PITCH} apart
 * keep a gap of 14 blocks or more between them, which interpolation cannot close.
 *
 * <p>Everything here is a pure function of the layout and the block position.
 */
public final class SpireIsland {
    /** The column's top stands at least this far over the plain island top. */
    static final int MIN_RISE = 80;
    /** Rise of the column over the plain island top before the ceiling cap: HEIGHT_MIN to HEIGHT_MIN + HEIGHT_SPREAD - 1. */
    private static final int HEIGHT_MIN = 90;
    private static final int HEIGHT_SPREAD = 41;
    /** Highest block a spire may reach. */
    static final int CEILING = 304;
    /** Headroom for surface noise over the plain top and the column. */
    private static final int NOISE_MARGIN = 8;
    /** The summit stays this far under the ceiling, room for the interpolated top and the cache's lantern post. */
    private static final int TOP_MARGIN = 4;

    /**
     * Radius of the flat summit: TOP_RADIUS_MIN to TOP_RADIUS_MIN + 1.5 in half blocks from the hash, less where the foot
     * is tight. Interpolation rounds the summit's edge about a block inward, leaving a top 15 to 23 blocks across.
     */
    private static final double TOP_RADIUS_MIN = 9.5;
    private static final int TOP_RADIUS_STEPS = 4;
    /** The core's flank widens at least this much from the summit's edge to its foot. */
    private static final double MIN_FLARE = 3.0;
    /** The column's foot (core and ledge) reaches at most this share of the island's base radius. */
    private static final double FOOT_SHARE = 0.4;
    /**
     * Past this normDist the island is skirt: plain ground. The foot keeps FOOT_MARGIN blocks inside it, where
     * interpolation could still smear the column's edge out.
     */
    static final double SKIRT_NORM = 0.45;
    private static final double FOOT_MARGIN = 3.0;
    /** Directions the skirt's edge is sampled in when fitting the foot. */
    private static final int FIT_DIRECTIONS = 64;
    /** Concave flank: the core rises (1 - s)^PROFILE_POW of the way from the plain top to the summit, s 0 at the summit's edge. */
    private static final double PROFILE_POW = 2.5;

    /** The ledge stands this far out from the column's wall and reaches this far into it. */
    static final double LEDGE_OUT = 7.0;
    private static final double LEDGE_IN = 1.0;
    /** The ledge slab: a linear ramp over and under its base, so its top face is exact under interpolation. */
    private static final double LEDGE_TOP = 8.0;
    private static final double LEDGE_BOTTOM = 8.0;
    /** The ledge rises about PITCH a turn, and never less than MIN_PITCH, so stacked turns keep a gap. */
    private static final double PITCH = 36.0;
    static final double MIN_PITCH = 30.0;
    /** Surface noise on the summit is scaled by this, so its top block is the designed one. */
    private static final double SUMMIT_NOISE = 0.25;
    /** The summit's top face sits this far over its top block, so the calmed noise cannot move that block. */
    private static final double SUMMIT_FACE = 0.5;

    /** {@link #shape} packing. */
    private static final int S_X = 0;
    private static final int S_Z = 1;
    private static final int S_TOP_R = 2;
    private static final int S_FOOT = 3;
    private static final int S_CORE = 4;
    private static final int S_SUMMIT = 5;
    private static final int S_BASE = 6;
    private static final int S_PHASE = 7;
    private static final int S_TURNS = 8;
    private static final int S_LEDGE_FROM = 9;
    private static final int S_LEDGE_TO = 10;
    private static final int S_VALID = 11;
    private static final int S_SIZE = 12;

    private static final double TAU = Math.PI * 2.0;

    private SpireIsland() {
    }

    /**
     * True when the island can hold a spire: low enough for a column {@link #MIN_RISE} high to stay under the world
     * top, and with room inside the skirt's edge for the smallest summit and its ledge.
     */
    public static boolean fits(IslandLayout l) {
        return l.altitude + IslandSurface.plainIslandHeight(l) + MIN_RISE + NOISE_MARGIN <= CEILING
                && shape(l)[S_VALID] != 0.0;
    }

    /** The summit's rise over the plain island top: from the hash in 90 to 130, capped by the ceiling. */
    public static int height(IslandLayout l) {
        return (int) shape(l)[S_SUMMIT] - IslandSurface.plainIslandHeight(l);
    }

    /** Block x, y, z of the summit's centre: the top block, where the spire's cache is buried. */
    public static int[] topCentre(IslandLayout l) {
        double[] s = shape(l);
        return new int[] {(int) s[S_X], l.altitude + (int) s[S_SUMMIT], (int) s[S_Z]};
    }

    /** Radius of the flat summit in blocks. */
    static double topRadius(IslandLayout l) {
        return shape(l)[S_TOP_R];
    }

    /** Radius of the column's foot, ledge included, in blocks; past it the island is skirt. */
    static double footRadius(IslandLayout l) {
        return shape(l)[S_FOOT];
    }

    /** Highest y any part of the spire's density reaches: the summit, its fade and the slack over it. */
    static int reachTopY(IslandLayout l) {
        return l.altitude + (int) shape(l)[S_SUMMIT] + (int) IslandVolume.FADE_BLOCKS + 2;
    }

    // ---- shape -----------------------------------------------------------------------------------------------

    /** The plain island top a spire's skirt keeps: no ridge, twin peak or terrace, plain steps. */
    static double plainTop(IslandLayout l, double smoothHoriz, double macroNoise, double topSurfaceNoise, int x, int z) {
        double top = IslandSurface.plainIslandHeight(l) * Math.pow(smoothHoriz, 0.7)
                + (topSurfaceNoise + macroNoise * 0.5) * smoothHoriz;
        if (top <= 0.0) {
            return top;
        }
        return TerrainSteps.apply(top, TerrainSteps.stepHeightAt(x, z),
                TerrainSteps.strengthAt(x, z, 1.0 - smoothHoriz * smoothHoriz, false));
    }

    /**
     * Top thickness of a spire island at block column (x, z): {@code plainTop} on the skirt, rising to the flat summit
     * over the core's flank.
     */
    static double top(IslandLayout l, double normDist, double angle, int x, int z, double plainTop) {
        double[] s = shape(l);
        double dx = x - s[S_X];
        double dz = z - s[S_Z];
        double d2 = dx * dx + dz * dz;
        double core = s[S_CORE];
        if (d2 >= core * core || normDist >= SKIRT_NORM) {
            return plainTop;
        }
        double t = (Math.sqrt(d2) - s[S_TOP_R]) / (core - s[S_TOP_R]);
        double rise = t <= 0.0 ? 1.0 : Math.pow(1.0 - t, PROFILE_POW);
        return plainTop + (s[S_SUMMIT] + SUMMIT_FACE - plainTop) * rise;
    }

    /** True for block columns of the column itself (core and ledge), where IslandVolume fills the body solid. */
    static boolean inColumn(IslandLayout l, int x, int z) {
        double[] s = shape(l);
        double dx = x - s[S_X];
        double dz = z - s[S_Z];
        return dx * dx + dz * dz < s[S_FOOT] * s[S_FOOT];
    }

    /** Scale on the body's surface noise at (x, z): calm on the summit, 1 elsewhere. */
    static double noiseScale(IslandLayout l, int x, int z) {
        double[] s = shape(l);
        double dx = x - s[S_X];
        double dz = z - s[S_Z];
        double r = s[S_TOP_R] + 2.0;
        return dx * dx + dz * dz < r * r ? SUMMIT_NOISE : 1.0;
    }

    /** Radius of the core's wall at {@code dy} over the altitude, by the profile with the plain top at the ledge's base. */
    private static double wallRadius(double[] s, double dy) {
        double f = (dy - s[S_BASE]) / (s[S_SUMMIT] - s[S_BASE]);
        f = Math.max(0.0, Math.min(1.0, f));
        return s[S_TOP_R] + (s[S_CORE] - s[S_TOP_R]) * (1.0 - Math.pow(f, 1.0 / PROFILE_POW));
    }

    /**
     * The ledge's top dy over the altitude at each turn reaching block column (x, z), written into {@code out}; returns
     * how many. The ledge is a helix starting at the core's foot at the hash's phase and rising evenly by angle to a
     * block under the summit; at each turn it hugs the core's wall at its own height.
     */
    private static int ledgeTops(double[] s, int x, int z, double[] out) {
        double dx = x - s[S_X];
        double dz = z - s[S_Z];
        double d2 = dx * dx + dz * dz;
        double inner = s[S_TOP_R] - LEDGE_IN;
        if (d2 >= s[S_FOOT] * s[S_FOOT] || d2 < inner * inner) {
            return 0;
        }
        double d = Math.sqrt(d2);
        double turns = s[S_TURNS];
        double from = s[S_LEDGE_FROM];
        double rise = s[S_LEDGE_TO] - from;
        double theta = Math.atan2(dz, dx) - s[S_PHASE];
        theta -= Math.floor(theta / TAU) * TAU;
        int n = 0;
        for (int k = 0; k < turns; k++) {
            double phi = theta + TAU * k;
            if (phi > TAU * turns) {
                break;
            }
            double dy = from + rise * phi / (TAU * turns);
            double wall = wallRadius(s, dy);
            if (d >= wall - LEDGE_IN && d <= wall + LEDGE_OUT && n < out.length) {
                out[n++] = dy;
            }
        }
        return n;
    }

    /** True when the spire's ledge reaches block column (x, z). */
    public static boolean ledgeAt(IslandLayout l, int x, int z) {
        double[] s = shape(l);
        return s[S_VALID] != 0.0 && ledgeTops(s, x, z, new double[(int) s[S_TURNS] + 1]) > 0;
    }

    /** Adds the ledge's slabs reaching block column (x, z) to the column's bodies, as many as there are slots for. */
    static void fillLedges(IslandVolume.ColumnContrib contrib, IslandLayout l, int x, int z) {
        double[] s = shape(l);
        double[] tops = new double[(int) s[S_TURNS] + 1];
        int n = ledgeTops(s, x, z, tops);
        for (int i = 0; i < n && contrib.satCount < contrib.sats.length; i++) {
            IslandVolume.ColumnSat sat = new IslandVolume.ColumnSat();
            sat.smooth = 1.0;
            sat.top = LEDGE_TOP;
            sat.bot = LEDGE_BOTTOM;
            sat.yOffset = tops[i] - LEDGE_TOP;
            contrib.sats[contrib.satCount++] = sat;
        }
    }

    /** The spire's geometry, worked out once per layout (see the S_ packing); S_VALID is 0 when the island has no room. */
    static double[] shape(IslandLayout l) {
        double[] s = l.spireShape;
        if (s == null) {
            s = computeShape(l);
            l.spireShape = s;
        }
        return s;
    }

    private static double[] computeShape(IslandLayout l) {
        double[] s = new double[S_SIZE];
        long[] c = com.skylore.islands.worldgen.IslandLayout.unwarp(l.centerX, l.centerZ);
        s[S_X] = c[0];
        s[S_Z] = c[1];
        long h = l.cellHash * 0x9E3779B97F4A7C15L;
        h ^= h >>> 31;
        h *= 0xBF58476D1CE4E5B9L;
        h ^= h >>> 29;

        double foot = Math.min(FOOT_SHARE * l.baseRadius, skirtEdge(l, c[0], c[1]) - FOOT_MARGIN);
        double topRadius = Math.min(TOP_RADIUS_MIN + 0.5 * Math.floorMod(h, TOP_RADIUS_STEPS), foot - LEDGE_OUT - MIN_FLARE);
        s[S_TOP_R] = topRadius;
        s[S_FOOT] = foot;
        s[S_CORE] = foot - LEDGE_OUT;

        int plain = IslandSurface.plainIslandHeight(l);
        int height = Math.min(HEIGHT_MIN + (int) Math.floorMod(h >>> 8, HEIGHT_SPREAD), CEILING - TOP_MARGIN - l.altitude - plain);
        s[S_SUMMIT] = plain + height;
        s[S_PHASE] = ((h >>> 20) & 1023) * (TAU / 1024.0);

        // The ledge starts a block over the ground where it leaves the skirt, at the core's foot.
        int startX = (int) Math.round(c[0] + s[S_CORE] * Math.cos(s[S_PHASE]));
        int startZ = (int) Math.round(c[1] + s[S_CORE] * Math.sin(s[S_PHASE]));
        s[S_BASE] = plainTopAt(l, startX, startZ);
        s[S_LEDGE_FROM] = s[S_BASE] + 1.0;
        s[S_LEDGE_TO] = s[S_SUMMIT] - 1.0;
        double rise = s[S_LEDGE_TO] - s[S_LEDGE_FROM];
        int turns = Math.max(2, (int) Math.round(rise / PITCH));
        while (turns > 1 && rise / turns < MIN_PITCH) {
            turns--;
        }
        s[S_TURNS] = turns;
        s[S_VALID] = topRadius >= TOP_RADIUS_MIN && height >= MIN_RISE ? 1.0 : 0.0;
        return s;
    }

    /**
     * Largest block radius round (cx, cz) whose disc stays inside normDist {@link #SKIRT_NORM}, sampled in
     * {@link #FIT_DIRECTIONS} directions.
     */
    private static double skirtEdge(IslandLayout l, long cx, long cz) {
        int limit = (int) Math.ceil(FOOT_SHARE * l.baseRadius + FOOT_MARGIN);
        int best = limit;
        for (int a = 0; a < FIT_DIRECTIONS; a++) {
            double t = a * (TAU / FIT_DIRECTIONS);
            double ux = Math.cos(t);
            double uz = Math.sin(t);
            for (int r = 1; r <= best; r++) {
                int x = (int) Math.round(cx + r * ux);
                int z = (int) Math.round(cz + r * uz);
                if (normDistAt(l, x, z) >= SKIRT_NORM) {
                    best = r - 1;
                    break;
                }
            }
        }
        return best;
    }

    private static double normDistAt(IslandLayout l, int x, int z) {
        double wx = x + com.skylore.islands.worldgen.IslandLayout.warpOffsetX(x, z);
        double wz = z + com.skylore.islands.worldgen.IslandLayout.warpOffsetZ(x, z);
        double dx = wx - l.centerX;
        double dz = wz - l.centerZ;
        return Math.hypot(dx, dz) / Volcano.effectiveRadius(l, Math.atan2(dz, dx));
    }

    /** {@link #plainTop} at a block column, reading the warp directly. */
    private static double plainTopAt(IslandLayout l, int x, int z) {
        double n = Math.min(1.0, normDistAt(l, x, z));
        return plainTop(l, Math.cos(n * (Math.PI / 2.0)), IslandVolume.surfaceNoise2D(x, z), IslandSurface.topSurfaceNoise(x, z), x, z);
    }
}
