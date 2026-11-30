package com.skylore.islands.worldgen;

import com.skylore.islands.config.SkyloreConfig;
import com.skylore.islands.worldgen.density.CellularIslandDensityFunction.FastNoise;
import com.skylore.islands.worldgen.density.CellularIslandDensityFunction.IslandLayout;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Geode islands: a rounded dome of smooth basalt and tuff over the middle of the island, a ring of ordinary ground
 * around it, and inside the dome a hollow chamber lined like a vanilla geode (amethyst, then calcite, then smooth
 * basalt) with a few budding amethyst blocks on its floor. One or two cracks cut through the shell from the chamber's
 * roof out across the ring, so players can walk in and light falls through.
 *
 * <p>Everything here is a pure function of the layout and the block position. The terrain density reads the dome top
 * from {@link #top} (through {@link IslandSurface#baseTop}) and the chamber from {@link #carve}; the surface paint
 * reads the blocks from {@link #blockFor} and {@link #surfaceBlock}.
 */
public final class GeodeIsland {
    /** The dome covers this share of the island's base radius. */
    static final double DOME_SHARE = 0.7;
    /** The dome is this share as high as it is wide at its foot. */
    static final double DOME_FLATNESS = 0.5;
    /** Highest block a geode dome may reach. */
    private static final int CEILING = 304;
    /** Headroom for surface noise over the plain top and the dome. */
    private static final int NOISE_MARGIN = 8;

    /** Surface noise on the dome is scaled by this, blending back to full over the outer quarter of the dome. */
    private static final double DOME_CALM = 0.4;
    /** The chamber reaches out to this normDist (the dome's foot is at {@link #DOME_SHARE}). */
    static final double CHAMBER_NORM = 0.5;
    /** The chamber floor's top block sits this far above the altitude; the floor is flat. */
    static final int FLOOR_DY = 2;
    /** The chamber's roof lies this many blocks under the dome's top (more on a slope, see {@link #ROOF_SIDE}). */
    static final double ROOF_DEPTH = 10.0;
    /**
     * The roof also stays under the top of every column within this many blocks (see {@link #lowestTopAround}), so the
     * shell is as thick across a sloping flank.
     */
    private static final int ROOF_SIDE = 6;

    /**
     * Carve softness in blocks per unit of density. Terrain is interpolated from corners 4 blocks apart and 8 high, so
     * each face has a straight ramp at least one cell long on its air side, and the floor's ramp is shallow enough that
     * the body never clips it under the floor (the floor lands on its block exactly away from the walls).
     */
    private static final double WALL_SOFT = 4.0;
    private static final double FLOOR_SOFT = 16.0;
    private static final double ROOF_SOFT = 8.0;
    private static final double CRACK_SOFT = 4.0;
    /** Past this carve value the body is lower anyway (it is at most about 1.14), so the carve is skipped. */
    private static final double CARVE_REACH = 1.2;

    /** Cracks per island: 1 or 2. The open slit is CRACK_HALF to CRACK_HALF + 1 blocks either side of its line. */
    private static final double CRACK_HALF = 3.0;
    /** {@link #isCrack} reaches this far past the open slit, where interpolation can still open the wall. */
    private static final double CRACK_PAD = 4.0;
    /** A crack starts this share of the chamber's radius out from the centre and ends this share of the island's. */
    private static final double CRACK_INNER = 0.35;
    private static final double CRACK_OUTER = 0.95;
    /** Outside the chamber the crack's floor rises this many blocks per block outward, up to the ring's ground. */
    private static final double CRACK_RAMP = 0.5;
    private static final int CRACK_STRIDE = 6;
    private static final int CK_COS = 0;
    private static final int CK_SIN = 1;
    private static final int CK_HALF = 2;
    private static final int CK_INNER = 3;
    private static final int CK_OUTER = 4;
    private static final int CK_EDGE = 5;

    /** Shell layers by distance into the rock from the chamber's surface as the terrain draws it, in blocks. */
    private static final double AMETHYST_TO = 3.0;
    private static final double CALCITE_TO = 5.0;
    private static final double OUTER_TO = 7.0;
    /** The interpolated top can stand this far over the designed one (see IslandVolume's FADE_TOP_SLACK). */
    private static final int TOP_SLACK = 2;
    /** Layers painted down from the top block of a dome column. */
    static final int TOP_LAYERS = 6;

    /** Budding amethyst per island: BUDDING_MIN to BUDDING_MIN + BUDDING_SPREAD - 1, all on the chamber floor. */
    private static final int BUDDING_MIN = 6;
    private static final int BUDDING_SPREAD = 11;
    /** Budding blocks keep this far inside the chamber's walls and cracks, where the floor is exactly on its block. */
    private static final double BUDDING_CLEAR = 8.0;
    private static final int BUDDING_SPACING = 3;
    /**
     * The terrain corners round a budding block keep this far inside the walls and cracks, with this much room under the
     * roof: 8.5 blocks over the floor (the next corner up) the floor's ramp is at -8.5 / FLOOR_SOFT, which the wall and
     * the roof must stay under.
     */
    private static final double BUDDING_WALL = 3.0;
    private static final double BUDDING_ROOM = 14.0;
    private static final int BUDDING_TRIES = 400;
    /** Moss carpet covers dome ground where this noise is over MOSS_FROM, then every other block or so. */
    private static final double MOSS_FROM = 0.35;

    private static final int[] NO_SITES = new int[0];

    private GeodeIsland() {
    }

    /** Radius of the dome at its foot. */
    static double domeRadius(IslandLayout l) {
        return DOME_SHARE * l.baseRadius;
    }

    /** Height of the dome over the island's plain top. */
    static double domeHeight(IslandLayout l) {
        return DOME_FLATNESS * domeRadius(l);
    }

    /** True when the island sits low enough for its dome to stay under the world top. */
    public static boolean fits(IslandLayout l) {
        return l.altitude + IslandSurface.plainIslandHeight(l) + domeHeight(l) + NOISE_MARGIN <= CEILING;
    }

    // ---- shape -----------------------------------------------------------------------------------------------

    /** Dome rise at t = normDist / DOME_SHARE: 1 at the centre, 0 at the foot, flat at both ends. */
    private static double cap(double t) {
        return t >= 1.0 ? 0.0 : 1.0 - t * t * (3.0 - 2.0 * t);
    }

    private static double smoothstep(double t) {
        t = Math.max(0.0, Math.min(1.0, t));
        return t * t * (3.0 - 2.0 * t);
    }

    /**
     * Top thickness of a geode island: the plain top with calmed noise and the dome on the middle part, the plain top
     * with steps (fading in from the dome's foot) on the ring. Ridges, twin peaks and the like never show.
     */
    static double top(IslandLayout l, double normDist, double smoothHoriz, double macroNoise, double topSurfaceNoise,
            int x, int z) {
        double t = normDist / DOME_SHARE;
        double calm = t >= 1.0 ? 1.0 : DOME_CALM + (1.0 - DOME_CALM) * smoothstep((t - 0.75) / 0.25);
        double top = IslandSurface.plainIslandHeight(l) * Math.pow(smoothHoriz, 0.7)
                + (topSurfaceNoise + macroNoise * 0.5) * smoothHoriz * calm;
        if (t < 1.0) {
            top += domeHeight(l) * cap(t);
        } else {
            top = IslandSurface.applySteps(l, x, z, top, smoothHoriz, smoothstep((t - 1.0) / 0.15));
        }
        return Math.min(top, CEILING - l.altitude);
    }

    /** Block-space offsets round a column whose tops the roof stays under: two rings of eight. */
    private static final int[][] ROOF_RING = ringOffsets();

    private static int[][] ringOffsets() {
        int[][] out = new int[16][];
        int i = 0;
        for (int r : new int[] {ROOF_SIDE / 2, ROOF_SIDE}) {
            for (int a = 0; a < 8; a++) {
                double t = a * Math.PI / 4.0;
                out[i++] = new int[] {(int) Math.round(r * Math.cos(t)), (int) Math.round(r * Math.sin(t))};
            }
        }
        return out;
    }

    /**
     * The lowest top of the columns within ROOF_SIDE blocks of (x, z), the column's own included. The island's outline
     * and dome are drawn in warped space, and where the warp squeezes the dome its flank can drop twenty blocks between
     * neighbouring columns; a roof hung under the column's own top only would be paper-thin there.
     */
    private static double lowestTopAround(IslandLayout l, int x, int z, double top) {
        double low = top;
        for (int[] o : ROOF_RING) {
            low = Math.min(low, topAt(l, x + o[0], z + o[1]));
        }
        return low;
    }

    /** The island's top thickness at a block column (0 off the main body). Reads the warp directly, leaving its cache. */
    static double topAt(IslandLayout l, int x, int z) {
        double wx = x + com.skylore.islands.worldgen.IslandLayout.warpOffsetX(x, z);
        double wz = z + com.skylore.islands.worldgen.IslandLayout.warpOffsetZ(x, z);
        double dx = wx - l.centerX;
        double dz = wz - l.centerZ;
        double angle = Math.atan2(dz, dx);
        double n = Math.hypot(dx, dz) / Volcano.effectiveRadius(l, angle);
        return n >= 1.0 ? 0.0 : IslandSurface.baseTop(l, x, z, wx, wz, n, angle, Math.cos(n * (Math.PI / 2.0)));
    }

    /**
     * One column's chamber and crack: the {@link IslandFeatures.CarveOut} part is the chamber (floor's top block dy,
     * ceiling dy, signed blocks of warped space past the chamber's side wall), the rest the nearest crack. Other types
     * put their own cut on a column by extending it: a capsized island's face ({@link CapsizedIsland.Face}), a
     * honeycomb island's tunnels ({@link HoneycombIsland.Tubes}).
     */
    public static class Chamber extends IslandFeatures.CarveOut {
        /** Signed blocks out of the nearest crack's open slit (negative inside), +infinity away from every crack. */
        public double crackHoriz = Double.POSITIVE_INFINITY;
        /** dy of the top block of the crack's floor here. */
        public double crackFloorDy;
        /** The carve matters for reachBottomDy &lt;= dy &lt;= reachTopDy only; elsewhere the body is lower anyway. */
        public double reachTopDy = Double.NEGATIVE_INFINITY;
        public double reachBottomDy = Double.POSITIVE_INFINITY;

        /**
         * The carve's density at dy above the altitude, to be taken as min with a satellite's or islet's over the
         * column: the chamber and crack's {@link GeodeIsland#carve} unless a subclass cuts its own way.
         */
        public double carveAt(double dy) {
            return carve(this, dy);
        }

        /** The body's density {@code body} at dy with this column's cut in it: the lower of the two, unless overridden. */
        public double cut(double body, double dy) {
            return Math.min(body, carveAt(dy));
        }
    }

    /**
     * Fills {@code out} for block column (x, z) of {@code l}. Returns false (leaving {@code out} as it was) when the
     * column is off the island's main body.
     */
    public static boolean chamber(IslandLayout l, int x, int z, Chamber out) {
        com.skylore.islands.worldgen.IslandLayout.WarpedPoint w =
                com.skylore.islands.worldgen.IslandLayout.warpedPoint(x, z, SkyloreConfig.cellSize());
        double dx = w.wx - l.centerX;
        double dz = w.wz - l.centerZ;
        double angle = Math.atan2(dz, dx);
        double eff = Volcano.effectiveRadius(l, angle);
        double n = Math.hypot(dx, dz) / eff;
        if (n >= 1.0) {
            return false;
        }
        double top = IslandSurface.baseTop(l, x, z, w.wx, w.wz, n, angle, Math.cos(n * (Math.PI / 2.0)));
        fill(l, x, z, n, eff, top, out);
        return true;
    }

    /**
     * The chamber for body column (x, z) whose normDist, effective radius and top thickness the caller already has, or
     * null when neither the chamber nor a crack reaches it.
     */
    static Chamber chamberFor(IslandLayout l, int x, int z, double normDist, double effectiveRadius, double top) {
        if ((normDist - CHAMBER_NORM) * effectiveRadius > CARVE_REACH * WALL_SOFT
                && crackHoriz(l, x, z, null) > CARVE_REACH * CRACK_SOFT) {
            return null;
        }
        Chamber c = new Chamber();
        fill(l, x, z, normDist, effectiveRadius, top, c);
        return c;
    }

    private static void fill(IslandLayout l, int x, int z, double n, double eff, double top, Chamber out) {
        out.carveBottomDy = FLOOR_DY;
        out.carveHoriz = (n - CHAMBER_NORM) * eff;
        double[] floor = new double[1];
        out.crackHoriz = crackHoriz(l, x, z, floor);
        out.crackFloorDy = floor[0];
        boolean chamberNear = out.carveHoriz < CARVE_REACH * WALL_SOFT;
        boolean crackNear = out.crackHoriz < CARVE_REACH * CRACK_SOFT;
        out.carveTopDy = lowestTopAround(l, x, z, top) - ROOF_DEPTH;
        double floorReach = CARVE_REACH * FLOOR_SOFT + 0.5;
        out.reachTopDy = crackNear ? Double.POSITIVE_INFINITY
                : chamberNear ? out.carveTopDy + CARVE_REACH * ROOF_SOFT : Double.NEGATIVE_INFINITY;
        out.reachBottomDy = Math.min(chamberNear ? FLOOR_DY - floorReach : Double.POSITIVE_INFINITY,
                crackNear ? out.crackFloorDy - floorReach : Double.POSITIVE_INFINITY);
    }

    /**
     * The chamber's density at dy above the altitude, to be taken as min with the body's: negative in the chamber and
     * the cracks, rising through every face at one over its softness, never under -1 so it cannot drag a thin wall
     * under zero.
     */
    static double carve(Chamber c, double dy) {
        double room = Math.max(c.carveHoriz / WALL_SOFT,
                Math.max((c.carveBottomDy + 0.5 - dy) / FLOOR_SOFT, (dy - c.carveTopDy) / ROOF_SOFT));
        double crack = Math.max(c.crackHoriz / CRACK_SOFT, (c.crackFloorDy + 0.5 - dy) / FLOOR_SOFT);
        return Math.max(-1.0, Math.min(room, crack));
    }

    /**
     * A carve with no chamber and no floor, only a crack's sides through every height: {@link #carve} is then
     * max(-1, edge / CRACK_SOFT), {@code edge} being signed blocks out of the crack. A shattered island's cracks use it.
     */
    static Chamber crackOnly(double edge) {
        Chamber c = new Chamber();
        c.carveHoriz = Double.POSITIVE_INFINITY;
        c.crackHoriz = edge;
        c.crackFloorDy = Double.NEGATIVE_INFINITY;
        c.reachTopDy = Double.POSITIVE_INFINITY;
        c.reachBottomDy = Double.NEGATIVE_INFINITY;
        return c;
    }

    // ---- cracks ----------------------------------------------------------------------------------------------

    /**
     * The island's cracks: the block column under the island's centre (x, z), then CRACK_STRIDE doubles per crack
     * (heading cos and sin, half width, inner and outer end along the heading and the chamber's edge there). Cracks are
     * straight in block space, so the warp cannot pinch a slit shut. Chosen from the layout's hash and cached on it.
     */
    static double[] cracks(IslandLayout l) {
        double[] cached = l.geodeCracks;
        if (cached == null) {
            cached = computeCracks(l);
            l.geodeCracks = cached;
        }
        return cached;
    }

    private static double[] computeCracks(IslandLayout l) {
        long h = l.cellHash * 0xD1B54A32D192ED03L + 0x8CB92BA72F3D8DD7L;
        h ^= h >>> 29;
        int count = 1 + (int) ((h >>> 7) & 1L);
        double[] out = new double[2 + count * CRACK_STRIDE];
        long[] centre = com.skylore.islands.worldgen.IslandLayout.unwarp(l.centerX, l.centerZ);
        out[0] = centre[0];
        out[1] = centre[1];
        double heading = ((h >>> 12) & 0xFFFF) / 65536.0 * 2.0 * Math.PI;
        for (int i = 0; i < count; i++) {
            if (i == 1) {
                // Roughly across the dome from the first, so the two never meet.
                heading += Math.PI + (((h >>> 30) & 0xFF) / 255.0 - 0.5) * 1.2;
            }
            double eff = Volcano.effectiveRadius(l, heading);
            int o = 2 + i * CRACK_STRIDE;
            out[o + CK_COS] = Math.cos(heading);
            out[o + CK_SIN] = Math.sin(heading);
            out[o + CK_HALF] = CRACK_HALF + ((h >>> (40 + i)) & 1L);
            out[o + CK_EDGE] = CHAMBER_NORM * eff;
            out[o + CK_INNER] = CRACK_INNER * CHAMBER_NORM * eff;
            out[o + CK_OUTER] = CRACK_OUTER * eff;
        }
        return out;
    }

    /**
     * Signed blocks out of the nearest crack's open slit at block column (x, z) (negative inside), +infinity away from
     * every crack. Fills {@code floorDy[0]} (when given) with that crack's floor dy there.
     */
    private static double crackHoriz(IslandLayout l, int x, int z, double[] floorDy) {
        double[] c = cracks(l);
        double dx = x - c[0];
        double dz = z - c[1];
        double best = Double.POSITIVE_INFINITY;
        for (int o = 2; o < c.length; o += CRACK_STRIDE) {
            double along = dx * c[o + CK_COS] + dz * c[o + CK_SIN];
            double perp = Math.abs(dz * c[o + CK_COS] - dx * c[o + CK_SIN]);
            double horiz = Math.max(perp - c[o + CK_HALF], Math.max(c[o + CK_INNER] - along, along - c[o + CK_OUTER]));
            if (horiz < best) {
                best = horiz;
                if (floorDy != null) {
                    floorDy[0] = FLOOR_DY + Math.max(0.0, along - c[o + CK_EDGE]) * CRACK_RAMP;
                }
            }
        }
        return best;
    }

    /** True for the columns a crack opens: its slit plus CRACK_PAD blocks round it. */
    public static boolean isCrack(IslandLayout l, int x, int z) {
        return crackHoriz(l, x, z, null) <= CRACK_PAD;
    }

    // ---- budding amethyst ------------------------------------------------------------------------------------

    /** Number of budding amethyst blocks the island has. */
    public static int buddingCount(IslandLayout l) {
        return buddingSites(l).length / 3;
    }

    /**
     * The island's budding amethyst blocks as (x, y, z) triples: on the chamber floor's top block, well inside its walls
     * and clear of the cracks. Chosen from the layout's hash and cached on it.
     */
    public static int[] buddingSites(IslandLayout l) {
        int[] cached = l.geodeBudding;
        if (cached == null) {
            cached = computeBudding(l);
            l.geodeBudding = cached;
        }
        return cached;
    }

    /**
     * True when the four terrain corners round (x, z) have the chamber clear of walls, cracks and roof by enough that
     * the floor's ramp is the carve at both corner heights there, so the interpolated floor is the designed floor to
     * the block.
     */
    private static boolean openFloorAround(IslandLayout l, int x, int z) {
        int x0 = Math.floorDiv(x, CELL) * CELL;
        int z0 = Math.floorDiv(z, CELL) * CELL;
        for (int i = 0; i <= 1; i++) {
            for (int k = 0; k <= 1; k++) {
                Chamber c = cornerChamber(l, x0 + i * CELL, z0 + k * CELL);
                if (c == null || c.carveHoriz > -BUDDING_WALL || c.crackHoriz < BUDDING_WALL
                        || c.carveTopDy - FLOOR_DY < BUDDING_ROOM) {
                    return false;
                }
            }
        }
        return true;
    }

    private static int[] computeBudding(IslandLayout l) {
        long h = l.cellHash * 0xBF58476D1CE4E5B9L + 0x94D049BB133111EBL;
        h ^= h >>> 31;
        int want = BUDDING_MIN + (int) Math.floorMod(h, (long) BUDDING_SPREAD);
        int[] found = new int[want * 3];
        int count = 0;
        Chamber c = new Chamber();
        for (int t = 0; t < BUDDING_TRIES && count < want; t++) {
            h = h * 6364136223846793005L + 1442695040888963407L;
            double angle = ((h >>> 20) & 0xFFFF) / 65536.0 * 2.0 * Math.PI;
            double r = Math.sqrt(((h >>> 40) & 0xFFFF) / 65536.0) * CHAMBER_NORM * Volcano.effectiveRadius(l, angle);
            long[] col = com.skylore.islands.worldgen.IslandLayout.unwarp(l.centerX + r * Math.cos(angle), l.centerZ + r * Math.sin(angle));
            int x = (int) col[0];
            int z = (int) col[1];
            if (!chamber(l, x, z, c) || c.carveHoriz > -BUDDING_CLEAR || c.crackHoriz < BUDDING_CLEAR
                    || !openFloorAround(l, x, z)) {
                continue;
            }
            boolean apart = true;
            for (int i = 0; i < count && apart; i++) {
                apart = Math.abs(found[i * 3] - x) >= BUDDING_SPACING || Math.abs(found[i * 3 + 2] - z) >= BUDDING_SPACING;
            }
            if (apart) {
                found[count * 3] = x;
                found[count * 3 + 1] = l.altitude + FLOOR_DY;
                found[count * 3 + 2] = z;
                count++;
            }
        }
        return count == 0 ? NO_SITES : count == want ? found : java.util.Arrays.copyOf(found, count * 3);
    }

    private static final IslandLayout[] NO_GEODES = new IslandLayout[0];

    /**
     * The geodes reaching chunk (chunkX, chunkZ), one block past its border included. Empty, after five cached layout
     * lookups, for most chunks.
     */
    public static IslandLayout[] geodesNearChunk(int chunkX, int chunkZ) {
        int x0 = chunkX * 16;
        int z0 = chunkZ * 16;
        IslandLayout[] out = NO_GEODES;
        int[][] probes = {{x0 - 1, z0 - 1}, {x0 + 16, z0 - 1}, {x0 - 1, z0 + 16}, {x0 + 16, z0 + 16}, {x0 + 8, z0 + 8}};
        for (int[] p : probes) {
            IslandLayout l = com.skylore.islands.worldgen.IslandLayout.layoutContaining(p[0], p[1]);
            if (l == null || !IslandType.isGeode(l) || java.util.Arrays.asList(out).contains(l)) {
                continue;
            }
            out = java.util.Arrays.copyOf(out, out.length + 1);
            out[out.length - 1] = l;
        }
        return out;
    }

    /**
     * The budding blocks (x, y, z triples) of {@code geodes} reaching chunk (chunkX, chunkZ), one block past its border
     * included so their clusters inside the chunk are found.
     */
    public static int[] buddingNearChunk(IslandLayout[] geodes, int chunkX, int chunkZ) {
        int x0 = chunkX * 16;
        int z0 = chunkZ * 16;
        int[] out = NO_SITES;
        for (IslandLayout l : geodes) {
            int[] s = buddingSites(l);
            for (int i = 0; i < s.length; i += 3) {
                if (s[i] >= x0 - 1 && s[i] <= x0 + 16 && s[i + 2] >= z0 - 1 && s[i + 2] <= z0 + 16) {
                    out = java.util.Arrays.copyOf(out, out.length + 3);
                    System.arraycopy(s, i, out, out.length - 3, 3);
                }
            }
        }
        return out;
    }

    private static boolean isBudding(IslandLayout l, int x, int y, int z) {
        if (y != l.altitude + FLOOR_DY) {
            return false;
        }
        int[] s = buddingSites(l);
        for (int i = 0; i < s.length; i += 3) {
            if (s[i] == x && s[i + 2] == z) {
                return true;
            }
        }
        return false;
    }

    // ---- lights ----------------------------------------------------------------------------------------------

    /** Ints per light (see {@link DarkSpaceLights#LIGHT_STRIDE}). */
    public static final int LIGHT_STRIDE = DarkSpaceLights.LIGHT_STRIDE;
    /** Glow lichen is LIGHT_LICHEN plus the {@link net.minecraft.core.Direction} ordinal of the face it sits on. */
    public static final int LIGHT_LICHEN = DarkSpaceLights.LIGHT_LICHEN;
    /** A loose amethyst cluster standing on the ground. */
    public static final int LIGHT_CLUSTER = DarkSpaceLights.LIGHT_CLUSTER;

    /**
     * The island's chamber lights as (x, y, z, kind) per light, each in an open block of the chamber beside the solid
     * face it sits on (see {@link GeodeLights}). Chosen from the layout, worked out once for every thread (it takes
     * 15 to 35 ms) and cached on the layout.
     */
    public static int[] lightSites(IslandLayout l) {
        int[] cached = l.geodeLights;
        if (cached == null) {
            cached = SHARED_LIGHTS.get(l);
            l.geodeLights = cached;
        }
        return cached;
    }

    private static final SharedIslandBuilds<int[]> SHARED_LIGHTS = new SharedIslandBuilds<>(GeodeLights::compute);

    /** Drops the shared lights, so the next {@link #lightSites} on a layout without them works them out (test hook). */
    static void forgetSharedLights() {
        SHARED_LIGHTS.forget();
    }

    /** The block a light of {@code kind} is (see {@link DarkSpaceLights#lightBlock}). */
    public static BlockState lightBlock(int kind) {
        return DarkSpaceLights.lightBlock(kind);
    }

    /** True where a light may go in place of {@code there} (see {@link DarkSpaceLights#lightFits}). */
    public static boolean lightFits(BlockState there) {
        return DarkSpaceLights.lightFits(there);
    }

    /** The light sites of {@code geodes} whose column is inside chunk (chunkX, chunkZ). */
    public static int[] lightsInChunk(IslandLayout[] geodes, int chunkX, int chunkZ) {
        int[] out = NO_SITES;
        for (IslandLayout l : geodes) {
            int[] s = lightSites(l);
            for (int i = 0; i < s.length; i += LIGHT_STRIDE) {
                if (s[i] >> 4 == chunkX && s[i + 2] >> 4 == chunkZ) {
                    out = java.util.Arrays.copyOf(out, out.length + LIGHT_STRIDE);
                    System.arraycopy(s, i, out, out.length - LIGHT_STRIDE, LIGHT_STRIDE);
                }
            }
        }
        return out;
    }

    // ---- blocks ----------------------------------------------------------------------------------------------

    /** Horizontal spacing of the terrain's density corners; between them the terrain is interpolated. */
    private static final int CELL = 4;

    /** The chambers of recently asked terrain corners, per thread: each corner serves the sixteen columns round it. */
    private static final ThreadLocal<CornerCache> CORNERS = ThreadLocal.withInitial(CornerCache::new);

    private static final class CornerCache {
        static final int SIZE = 256;
        final IslandLayout[] layouts = new IslandLayout[SIZE];
        final long[] keys = new long[SIZE];
        final int[] generations = new int[SIZE];
        final Chamber[] chambers = new Chamber[SIZE];
    }

    /** The chamber at terrain corner (x, z), null off the island's main body. */
    private static Chamber cornerChamber(IslandLayout l, int x, int z) {
        CornerCache cache = CORNERS.get();
        long key = com.skylore.islands.worldgen.IslandLayout.packedXZ(x, z);
        int slot = (int) ((key * 0x9E3779B97F4A7C15L) >>> 56);
        int generation = SkyloreConfig.generation();
        if (cache.layouts[slot] == l && cache.keys[slot] == key && cache.generations[slot] == generation) {
            return cache.chambers[slot];
        }
        Chamber c = new Chamber();
        if (!chamber(l, x, z, c)) {
            c = null;
        }
        cache.layouts[slot] = l;
        cache.keys[slot] = key;
        cache.generations[slot] = generation;
        cache.chambers[slot] = c;
        return c;
    }

    /**
     * One block column of a geode island with everything its blocks depend on worked out once, so a column can be
     * painted without redoing the geometry per block.
     */
    public static final class Column {
        final IslandLayout l;
        final Chamber chamber = new Chamber();
        double normDist;
        double top;
        /**
         * The chamber's side wall (signed blocks from it, in block space) and ceiling dy as the terrain draws them:
         * interpolated from the four density corners round the column, like the terrain itself, so the layers follow
         * the wall the player sees rather than the designed one, which the warp and the interpolation move.
         */
        double wall;
        double ceiling;
        /** Height over the ceiling divided by this is the distance from a sloping roof. */
        double roofSlope = 1.0;
        long key;
        int generation;
        boolean offBody;

        Column(IslandLayout l) {
            this.l = l;
        }

        /** Signed blocks into the rock from the chamber's surface (negative inside the chamber). */
        double depthIntoShell(int y) {
            double dy = y - l.altitude;
            return Math.max(wall, Math.max(chamber.carveBottomDy + 0.5 - dy, (dy - ceiling) / roofSlope));
        }

        /** True when y is over the chamber's roof rather than beside its wall or under its floor. */
        boolean isRoof(int y) {
            double dy = y - l.altitude;
            return (dy - ceiling) / roofSlope >= Math.max(wall, chamber.carveBottomDy + 0.5 - dy);
        }

        /** True when the column is in the chamber's lining at all. */
        boolean lined() {
            return wall <= OUTER_TO;
        }

        /** The highest y of this island's own rock in the column: the designed top plus the fade's slack. */
        int topY() {
            return l.altitude + (int) Math.ceil(top) + TOP_SLACK;
        }

        /** The lowest y the lining reaches in this column. */
        int liningBottomY() {
            return l.altitude + FLOOR_DY - (int) Math.ceil(OUTER_TO);
        }

        /** The shell block at y, or null to leave the block as it is. See {@link GeodeIsland#blockFor}. */
        public BlockState blockAt(int x, int y, int z) {
            // Nothing over the dome's top: rock up there is another island's overhang.
            if (!lined() || y > topY()) {
                return null;
            }
            double d = depthIntoShell(y);
            if (d <= AMETHYST_TO) {
                if (isBudding(l, x, y, z)) {
                    return Blocks.BUDDING_AMETHYST.defaultBlockState();
                }
                BlockState ore = oreAt(x, y, z);
                return ore != null ? ore : Blocks.AMETHYST_BLOCK.defaultBlockState();
            }
            if (d <= CALCITE_TO) {
                return Blocks.CALCITE.defaultBlockState();
            }
            // The roof is basalt right up to the top; the walls and the floor have a band of it, then plain rock.
            return isRoof(y) || d <= OUTER_TO ? outerRock(x, y, z) : null;
        }

        private BlockState oreAt(int x, int y, int z) {
            // A crack opens its columns to the sky, so their walls count as shallow whatever the dome's top. The chamber
            // sits far above the belly's lowest fifth.
            double depth = chamber.crackHoriz <= CRACK_PAD ? 0.0 : top - (y - l.altitude);
            return WallOres.oreAt(l.cellHash, x, y, z, depth - TOP_SLACK, false);
        }
    }

    /** The last column asked for on this thread: paint asks for one column several times in a row. */
    private static final ThreadLocal<Object[]> LAST_COLUMN = ThreadLocal.withInitial(() -> new Object[2]);

    /** The column (x, z) of {@code l}'s main body, or null off the body. */
    public static Column column(IslandLayout l, int x, int z) {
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
        Column c = new Column(l);
        com.skylore.islands.worldgen.IslandLayout.WarpedPoint w =
                com.skylore.islands.worldgen.IslandLayout.warpedPoint(x, z, SkyloreConfig.cellSize());
        double dx = w.wx - l.centerX;
        double dz = w.wz - l.centerZ;
        double angle = Math.atan2(dz, dx);
        double eff = Volcano.effectiveRadius(l, angle);
        double n = Math.hypot(dx, dz) / eff;
        if (n >= 1.0) {
            c.offBody = true;
            return c;
        }
        c.normDist = n;
        c.top = IslandSurface.baseTop(l, x, z, w.wx, w.wz, n, angle, Math.cos(n * (Math.PI / 2.0)));
        fill(l, x, z, n, eff, c.top, c.chamber);
        c.wall = c.chamber.carveHoriz;
        c.ceiling = c.chamber.carveTopDy;
        if (c.wall > OUTER_TO + 4.0 * CELL) {
            // Far from the chamber, no corner round the column comes near it either.
            return c;
        }
        int x0 = Math.floorDiv(x, CELL) * CELL;
        int z0 = Math.floorDiv(z, CELL) * CELL;
        Chamber c00 = cornerChamber(l, x0, z0);
        Chamber c10 = cornerChamber(l, x0 + CELL, z0);
        Chamber c01 = cornerChamber(l, x0, z0 + CELL);
        Chamber c11 = cornerChamber(l, x0 + CELL, z0 + CELL);
        if (c00 != null && c10 != null && c01 != null && c11 != null) {
            double tx = (x - x0) / (double) CELL;
            double tz = (z - z0) / (double) CELL;
            c.ceiling = bilerp(tx, tz, c00.carveTopDy, c10.carveTopDy, c01.carveTopDy, c11.carveTopDy);
            double cx = ((c10.carveTopDy - c00.carveTopDy) * (1.0 - tz) + (c11.carveTopDy - c01.carveTopDy) * tz) / CELL;
            double cz = ((c01.carveTopDy - c00.carveTopDy) * (1.0 - tx) + (c11.carveTopDy - c10.carveTopDy) * tx) / CELL;
            c.roofSlope = Math.sqrt(1.0 + cx * cx + cz * cz);
            // The side wall interpolated as the terrain is: its zero is about where the wall really stands. Divided by
            // how fast the wall's distance grows per block here, it is the distance from it in blocks, however the warp
            // stretches the island.
            double v = bilerp(tx, tz, c00.carveHoriz, c10.carveHoriz, c01.carveHoriz, c11.carveHoriz);
            double gx = (wallAt(l, x + 1, z) - wallAt(l, x - 1, z)) * 0.5;
            double gz = (wallAt(l, x, z + 1) - wallAt(l, x, z - 1)) * 0.5;
            double slope = Math.hypot(gx, gz);
            c.wall = slope > 1e-6 ? v / slope : v;
        }
        return c;
    }

    /** {@link Chamber#carveHoriz} at block column (x, z): warped blocks past the chamber's side wall. */
    static double wallAt(IslandLayout l, int x, int z) {
        double dx = x + com.skylore.islands.worldgen.IslandLayout.warpOffsetX(x, z) - l.centerX;
        double dz = z + com.skylore.islands.worldgen.IslandLayout.warpOffsetZ(x, z) - l.centerZ;
        return Math.hypot(dx, dz) - CHAMBER_NORM * Volcano.effectiveRadius(l, Math.atan2(dz, dx));
    }

    private static double bilerp(double tx, double tz, double a00, double a10, double a01, double a11) {
        double a = a00 + tx * (a10 - a00);
        double b = a01 + tx * (a11 - a01);
        return a + tz * (b - a);
    }

    /**
     * The block of the chamber's shell at (x, y, z), or null to leave the block as it is. Going out from the chamber:
     * amethyst (with the budding blocks and a few ores in it), calcite, then smooth basalt and tuff, which carries on to
     * the dome's top over the chamber's roof. The amethyst band starts on the chamber's side of the designed surface,
     * so whatever rock the interpolated terrain leaves there is lined too.
     */
    public static BlockState blockFor(IslandLayout l, int x, int y, int z) {
        Column c = column(l, x, z);
        return c == null ? null : c.blockAt(x, y, z);
    }

    /**
     * A top layer of a column ({@code depth} 0 for the top block): the shell's block where the lining reaches it, smooth
     * basalt or tuff elsewhere on the dome down to {@link #TOP_LAYERS}, null off the dome (the ring keeps its ground).
     */
    public static BlockState surfaceBlock(IslandLayout l, int x, int y, int z, int depth) {
        Column c = column(l, x, z);
        if (c == null || y > c.topY()) {
            return null;
        }
        // In a crack the top is the crack's or the chamber's floor, where the lining shows. Elsewhere the top is the
        // dome's outside: its own rock, keeping the lining only right over the ceiling, where a top layer may also be
        // the roof's inner face.
        boolean crack = c.chamber.crackHoriz <= CRACK_PAD;
        if (c.lined() && (crack || c.wall < 0.0 && y - l.altitude - c.ceiling <= AMETHYST_TO)) {
            BlockState shell = c.blockAt(x, y, z);
            if (shell != null) {
                return shell;
            }
        }
        return depth < TOP_LAYERS && onDome(c.normDist, x, z) ? outerRock(x, y, z) : null;
    }

    /** Moss carpet for the top of a dome column in a moss patch, null elsewhere. */
    public static BlockState coverFor(IslandLayout l, int x, int z) {
        double patch = FastNoise.noise2D(x * 0.07, z * 0.07, 1307);
        if (patch < MOSS_FROM || Math.floorMod(hash(l.cellHash, x, 0, z), 5L) < 2) {
            return null;
        }
        Column c = column(l, x, z);
        return c != null && onDome(c.normDist, x, z) && c.chamber.crackHoriz > CRACK_PAD
                ? Blocks.MOSS_CARPET.defaultBlockState() : null;
    }

    /** The dome's paint reaches a little past or short of its foot, so the edge isn't a perfect circle. */
    private static boolean onDome(double normDist, int x, int z) {
        return normDist <= DOME_SHARE + 0.03 * FastNoise.noise2D(x * 0.1, z * 0.1, 1301);
    }

    /** Smooth basalt with patches of tuff. */
    private static BlockState outerRock(int x, int y, int z) {
        return FastNoise.noise3D(x * 0.09, y * 0.09, z * 0.09, 1303) > 0.3
                ? Blocks.TUFF.defaultBlockState() : Blocks.SMOOTH_BASALT.defaultBlockState();
    }

    /**
     * The amethyst cluster or bud growing on {@code face} of the budding block at (x, y, z), or null for a bare face (and
     * for every face of a block that isn't one of the island's budding blocks). Most upward faces carry one, some side
     * faces, few downward ones.
     */
    public static BlockState clusterFor(IslandLayout l, int x, int y, int z, net.minecraft.core.Direction face) {
        if (!isBudding(l, x, y, z)) {
            return null;
        }
        long h = hash(l.cellHash ^ 0x3C6EF372FE94F82BL, x * 8 + face.ordinal(), y, z);
        int roll = (int) Math.floorMod(h, 100L);
        int chance = face == net.minecraft.core.Direction.UP ? 80 : face == net.minecraft.core.Direction.DOWN ? 20 : 40;
        if (roll >= chance) {
            return null;
        }
        int size = (int) Math.floorMod(h >>> 24, 10L);
        net.minecraft.world.level.block.Block block = size < 5 ? Blocks.AMETHYST_CLUSTER
                : size < 7 ? Blocks.LARGE_AMETHYST_BUD : size < 9 ? Blocks.MEDIUM_AMETHYST_BUD : Blocks.SMALL_AMETHYST_BUD;
        return block.defaultBlockState().setValue(net.minecraft.world.level.block.AmethystClusterBlock.FACING, face);
    }

    private static long hash(long seed, int x, int y, int z) {
        long h = seed ^ (x * 0x9E3779B97F4A7C15L) ^ (y * 0xC2B2AE3D27D4EB4FL) ^ (z * 0x165667B19E3779F9L);
        h ^= h >>> 33;
        h *= 0xFF51AFD7ED558CCDL;
        h ^= h >>> 33;
        return h;
    }
}
