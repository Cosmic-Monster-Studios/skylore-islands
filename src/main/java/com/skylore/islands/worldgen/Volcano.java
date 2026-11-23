package com.skylore.islands.worldgen;

import com.skylore.islands.config.SkyloreConfig;
import com.skylore.islands.worldgen.density.CellularIslandDensityFunction;
import com.skylore.islands.worldgen.density.CellularIslandDensityFunction.IslandLayout;
import com.skylore.islands.worldgen.density.OceanBowlContinentalnessDensityFunction;

/**
 * Which islands are volcanoes, chosen from each island's own hash so the answer never depends on query order.
 * Only large regular Overworld islands qualify, and only when the cone fits under the world top.
 */
public final class Volcano {
    private static final int NO = 1;
    private static final int YES = 2;

    /** Cones lower than this read as a bump, not a volcano. */
    private static final double MIN_RISE = 15.0;
    private static final double MAX_RISE = 60.0;
    private static final double MIN_BASE_RISE = 25.0;
    private static final int MIN_BASE_RADIUS = 70;
    /** Highest block a volcano may reach. */
    private static final int CEILING = 304;
    /**
     * Headroom for surface noise on top of the plain island height and the rise when capping the rise. Past the calm
     * band round the rim the noise can add up to 16.5, more than this, so {@link #underCeiling} clamps the top as well:
     * a larger margin here would take the cone from high islands that have room for one.
     */
    static final int NOISE_MARGIN = 8;

    /** How far the crater floor at the centre sits below the rim. */
    public static final double CRATER_DEPTH = 10.0;
    /** Crater rim radius as a share of the island radius, before the wobble. */
    private static final double CRATER_NORM = 1.0 / 6.0;
    /** Largest relative change of the rim radius, so the crater is not a perfect circle. */
    private static final double CRATER_WOBBLE = 0.15;
    /**
     * Surface noise is off in the crater and at the rim and blends back in out to this multiple of the rim
     * radius, so the rim stands level enough for the floor to sit a steady depth below its lowest point.
     */
    private static final double RIM_CALM = 1.3;

    /** Angles sampled around the rim to find its lowest point. */
    static final int RIM_SAMPLES = 48;

    /** Vents placed per volcano: VENT_MIN to VENT_MIN + VENT_SPREAD - 1. */
    private static final int VENT_MIN = 3;
    private static final int VENT_SPREAD = 4;
    /** Vents stand on the rim band between these multiples of the rim radius. */
    private static final double VENT_INNER = 1.05;
    private static final double VENT_OUTER = 1.5;
    /** Blocks of dry ground kept between a vent and any lava column, and between two vents. */
    private static final int VENT_LAVA_GAP = 3;
    private static final int VENT_SPACING = 4;
    /** Candidate positions tried per volcano before settling for the vents found. */
    private static final int VENT_TRIES = 1500;

    /** The lava's bank reaches this multiple of the rim radius, wider than the warp can shift a column. */
    private static final double BANK_REACH = 1.35;
    /**
     * Blocks past the rim, in warped space, within which a block column can still stand next to a crater column: one
     * block step moves the warped point by a little over 3 blocks at most (measured over millions of columns), so this
     * leaves room to spare for a neighbour inside the rim. {@link #isLavaReach} covers that band.
     */
    private static final double DAM_BLOCKS = 6.0;

    private Volcano() {
    }

    public static boolean isVolcano(IslandLayout l) {
        int state = l.volcanoState;
        int generation = SkyloreConfig.generation();
        // A state from another generation (or none yet, 0) is worked out again: volcanoChance may have changed.
        if (state >>> 2 != generation) {
            state = generation << 2 | (compute(l) ? YES : NO);
            l.volcanoState = state;
        }
        return (state & 3) == YES;
    }

    /** Height the cone adds over the island's plain top, 0 when the island is not a volcano. */
    public static double rise(IslandLayout l) {
        return isVolcano(l) ? riseOf(l) : 0.0;
    }

    /** Crater rim position as normDist at this angle: about a sixth of the radius, wobbling by up to 15%. */
    public static double craterNorm(IslandLayout l, double angle) {
        long h = l.cellHash;
        double p1 = ((h >>> 40) & 0xFF) * (Math.PI / 128.0);
        double p2 = ((h >>> 48) & 0xFF) * (Math.PI / 128.0);
        // Whole-number frequencies keep the rim closed across the angle wrap; the weights sum to 1.
        double wobble = 0.6 * Math.sin(3.0 * angle + p1) + 0.4 * Math.sin(5.0 * angle + p2);
        return CRATER_NORM * (1.0 + CRATER_WOBBLE * wobble);
    }

    /**
     * Top thickness of a volcano island before steps: the plain top plus a cone whose concave flanks are
     * steepest at the rim, and inside the rim a bowl {@link #CRATER_DEPTH} deep. {@code detail} is the plain
     * top's surface noise, which fades out toward the rim. Only call for layouts where {@link #isVolcano} is true.
     */
    public static double coneTop(IslandLayout l, double c, double normDist, double angle, double smoothHoriz, double detail) {
        double height = IslandSurface.plainIslandHeight(l);
        double rise = riseOf(l);
        if (normDist >= c) {
            double calm = RIM_CALM * c;
            double damp = 1.0;
            if (normDist < calm) {
                // Smoothstep: no noise at the rim, full noise at the band's edge, no kink at either end.
                double t = (normDist - c) / (calm - c);
                damp = t * t * (3.0 - 2.0 * t);
            }
            double f = (1.0 - normDist) / (1.0 - c);
            return height * Math.pow(smoothHoriz, 0.7) + detail * damp * smoothHoriz + rise * f * Math.sqrt(f);
        }
        double rimTop = rimTop(l, c);
        double r = normDist / c;
        return rimTop - CRATER_DEPTH * (1.0 - r * r);
    }

    /**
     * The volcano top clamped so the highest block stays at or under 304. Only noise peaks on the highest cones ever
     * reach the clamp. Only call for layouts where {@link #isVolcano} is true.
     */
    public static double underCeiling(IslandLayout l, double top) {
        return Math.min(top, CEILING - l.altitude);
    }

    /** Top thickness at the rim, where surface noise and steps are both off: the plain top there plus the full rise. */
    private static double rimTop(IslandLayout l, double c) {
        return IslandSurface.plainIslandHeight(l) * Math.pow(Math.cos(c * (Math.PI / 2.0)), 0.7) + riseOf(l);
    }

    /** True for columns inside the crater rim of a volcano, where the lava lake sits. */
    public static boolean isLavaColumn(IslandLayout l, double normDist, double angle) {
        return isVolcano(l) && normDist < craterNorm(l, angle);
    }

    /** The crater and a margin past its rim: the columns whose water column {@link #isLavaColumn} and the lava's bank cover. */
    public static boolean isLavaBank(IslandLayout l, double normDist, double angle) {
        return isVolcano(l) && normDist < BANK_REACH * craterNorm(l, angle);
    }

    /**
     * The columns that may border the lava: the bank, and out to {@link #DAM_BLOCKS} blocks past the rim, where a
     * steep stretch of the warp can still put a flank column beside a crater column. {@code effectiveRadius} is the
     * island's radius at this angle, as {@link #effectiveRadius} gives it.
     */
    public static boolean isLavaReach(IslandLayout l, double normDist, double angle, double effectiveRadius) {
        if (!isVolcano(l)) {
            return false;
        }
        double c = craterNorm(l, angle);
        return normDist < Math.max(BANK_REACH * c, c + DAM_BLOCKS / effectiveRadius);
    }

    /**
     * True when one of the four block columns beside (x, z) lies inside the crater rim in warped space. Reads the warp
     * offsets directly, so the caller's cached warp point stays put. Only call for layouts where {@link #isVolcano} is
     * true.
     */
    public static boolean besideCrater(IslandLayout l, int x, int z) {
        for (int k = 0; k < 4; k++) {
            int nx = x + (k == 0 ? 1 : k == 1 ? -1 : 0);
            int nz = z + (k == 2 ? 1 : k == 3 ? -1 : 0);
            double dx = nx + com.skylore.islands.worldgen.IslandLayout.warpOffsetX(nx, nz) - l.centerX;
            double dz = nz + com.skylore.islands.worldgen.IslandLayout.warpOffsetZ(nx, nz) - l.centerZ;
            double angle = Math.atan2(dz, dx);
            double n = bodyNorm(l, dx, dz, angle);
            if (n >= 0.0 && n < craterNorm(l, angle)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Absolute Y of the lava surface: three blocks under the lowest rim point, and no more than seven over the
     * crater's centre. Computed once per layout. Only call for layouts where {@link #isVolcano} is true.
     */
    public static int lavaLevel(IslandLayout l) {
        int level = l.volcanoLavaLevel;
        if (level == Integer.MIN_VALUE) {
            double lowestRim = Double.POSITIVE_INFINITY;
            for (int k = 0; k < RIM_SAMPLES; k++) {
                double a = -Math.PI + k * (2.0 * Math.PI / RIM_SAMPLES);
                lowestRim = Math.min(lowestRim, rimTop(l, craterNorm(l, a)));
            }
            double centre = rimTop(l, craterNorm(l, 0.0)) - CRATER_DEPTH;
            level = Math.min((int) Math.floor(l.altitude + lowestRim) - 3, (int) Math.floor(l.altitude + centre) + 7);
            l.volcanoLavaLevel = level;
        }
        return level;
    }

    /**
     * True when the column is within {@code reach} blocks of a volcano's crater and its bank: inside the rim radius
     * (at this angle) times {@link #BANK_REACH}, plus reach. Finds the island's layout itself and answers false at
     * once when the column is not on a volcano.
     */
    public static boolean craterNear(int x, int z, double reach) {
        IslandLayout l = com.skylore.islands.worldgen.IslandLayout.layoutContaining(x, z);
        if (l == null || !isVolcano(l)) {
            return false;
        }
        com.skylore.islands.worldgen.IslandLayout.WarpedPoint w = com.skylore.islands.worldgen.IslandLayout.warpedPoint(x, z, SkyloreConfig.cellSize());
        double dx = w.wx - l.centerX;
        double dz = w.wz - l.centerZ;
        double angle = Math.atan2(dz, dx);
        double effective = effectiveRadius(l, angle);
        double rim = craterNorm(l, angle) * effective;
        return Math.hypot(dx, dz) < rim * BANK_REACH + reach;
    }

    /**
     * True when the column lies on the island's main body (normDist under 1) and the island is a volcano. Islets and
     * satellites orbit outside the body, so they answer false, as does every non-volcano island.
     */
    public static boolean onConeBody(IslandLayout l, int x, int z) {
        return coneNorm(l, x, z) >= 0.0;
    }

    /**
     * True when block column (x, z) lies on a volcano's main body. One cached layout lookup for any other column.
     */
    public static boolean onBodyAt(int x, int z) {
        IslandLayout l = com.skylore.islands.worldgen.IslandLayout.layoutContaining(x, z);
        return l != null && onConeBody(l, x, z);
    }

    /** True when warped point (wx, wz) lies on this island's main body and the island is a volcano. */
    public static boolean onBodyWarped(IslandLayout l, double wx, double wz) {
        if (!isVolcano(l)) {
            return false;
        }
        double dx = wx - l.centerX;
        double dz = wz - l.centerZ;
        return bodyNorm(l, dx, dz, Math.atan2(dz, dx)) >= 0.0;
    }

    /**
     * Placed features kept off a volcano's body even though its biome brings them: surface lava lakes (Biomes O'
     * Plenty's volcano biome adds ten tries a chunk) and amethyst geodes, which pit the cone and bare white calcite so
     * the one crater no longer stands out.
     */
    private static final java.util.Set<String> OFF_CONE = java.util.Set.of(
            "biomesoplenty:lake_lava_surface_extra",
            "minecraft:lake_lava_surface",
            "minecraft:amethyst_geode");

    /** Whether the placed feature with this id stays off volcano bodies; null (an unregistered feature) never does. */
    public static boolean keepsOffCone(net.minecraft.resources.ResourceLocation id) {
        return id != null && OFF_CONE.contains(id.toString());
    }

    /** Island radius at this angle in warped space: the base radius shaped by the archetype's outline. */
    static double effectiveRadius(IslandLayout l, double angle) {
        double phase1 = ((l.cellHash >> 16) & 0xFF) * 0.025;
        double phase2 = ((l.cellHash >> 24) & 0xFF) * 0.025;
        return l.baseRadius * CellularIslandDensityFunction.getShapeMod(l.archetype, angle, phase1, phase2);
    }

    /** normDist of a column on a volcano's main body, or -1 when the column is off the body or the island is no volcano. */
    static double coneNorm(IslandLayout l, int x, int z) {
        if (!isVolcano(l)) {
            return -1.0;
        }
        com.skylore.islands.worldgen.IslandLayout.WarpedPoint w = com.skylore.islands.worldgen.IslandLayout.warpedPoint(x, z, SkyloreConfig.cellSize());
        double dx = w.wx - l.centerX;
        double dz = w.wz - l.centerZ;
        return bodyNorm(l, dx, dz, Math.atan2(dz, dx));
    }

    /** normDist of the warped offset (dx, dz) from the centre at {@code angle}, or -1 when it lies outside the main body. */
    static double bodyNorm(IslandLayout l, double dx, double dz, double angle) {
        double effective = effectiveRadius(l, angle);
        double dist = Math.hypot(dx, dz);
        return dist < effective ? dist / effective : -1.0;
    }

    /** Angle of a column around the island centre in warped space, as the body shape and the crater rim use it. */
    static double coneAngle(IslandLayout l, int x, int z) {
        com.skylore.islands.worldgen.IslandLayout.WarpedPoint w = com.skylore.islands.worldgen.IslandLayout.warpedPoint(x, z, SkyloreConfig.cellSize());
        return Math.atan2(w.wz - l.centerZ, w.wx - l.centerX);
    }

    /**
     * Fills {@code out[0]} (when given) with a 4x4 mask of the chunk's biome quart columns that sit on a volcano's
     * main body, bit {@code (qz & 3) * 4 + (qx & 3)} for quart column (qx, qz), judged at the quart's centre block.
     * Returns whether any bit is set. Chunks away from every volcano cost one cached layout lookup per quart column.
     */
    public static boolean biomeMask(int chunkX, int chunkZ, long[] out) {
        long mask = 0L;
        int cellSize = SkyloreConfig.cellSize();
        for (int j = 0; j < 4; j++) {
            for (int i = 0; i < 4; i++) {
                int x = (chunkX * 4 + i) * 4 + 2;
                int z = (chunkZ * 4 + j) * 4 + 2;
                IslandLayout l = com.skylore.islands.worldgen.IslandLayout.layoutContaining(x, z);
                if (l != null && isVolcano(l)) {
                    com.skylore.islands.worldgen.IslandLayout.WarpedPoint w = com.skylore.islands.worldgen.IslandLayout.warpedPoint(x, z, cellSize);
                    double dx = w.wx - l.centerX;
                    double dz = w.wz - l.centerZ;
                    if (bodyNorm(l, dx, dz, Math.atan2(dz, dx)) >= 0.0) {
                        mask |= 1L << (j * 4 + i);
                    }
                }
            }
        }
        if (out != null) {
            out[0] = mask;
        }
        return mask != 0L;
    }

    private static boolean compute(IslandLayout l) {
        int chance = SkyloreConfig.volcanoChance();
        if (chance <= 0 || l.mega || CellularIslandDensityFunction.usingNetherLayout() || l.baseRadius < MIN_BASE_RADIUS
                || !(l.archetype == 0 || l.archetype == 2 || l.archetype == 3)
                || (l.cellX == 0 && l.cellZ == 0)
                || OceanBowlContinentalnessDensityFunction.isMushroomIsland(l)) {
            return false;
        }
        long h = l.cellHash ^ 0x5DEECE66DL;
        h *= 0xC2B2AE3D27D4EB4FL;
        h ^= h >>> 33;
        return Math.floorMod(h, (long) chance) == 0 && riseOf(l) >= MIN_RISE && ownsItsCentre(l);
    }

    /**
     * True unless another island's main body covers the block column at this island's centre: then that body buries the
     * crater, so the island is no volcano. Another island's islets and satellites don't count; they are small, and the
     * crater's water columns carry their own lava flag wherever another island reaches in.
     *
     * <p>Only the bodies' outlines are read (the 3x3 layouts around the column, then the far ones that reach it), never
     * the full column lookup: its waterfall ledges read feature sites, whose build asks whether the island is a volcano,
     * so it would come back here before an answer exists, and its shared per-thread arrays may be mid-use further up.
     */
    private static boolean ownsItsCentre(IslandLayout l) {
        int cellSize = SkyloreConfig.cellSize();
        int minAlt = SkyloreConfig.minIslandAltitude();
        int maxAlt = SkyloreConfig.maxIslandAltitude();
        int minRad = SkyloreConfig.minIslandRadius();
        int maxRad = SkyloreConfig.maxIslandRadius();
        long[] col = com.skylore.islands.worldgen.IslandLayout.unwarp(l.centerX, l.centerZ);
        int x = (int) col[0];
        int z = (int) col[1];
        double wx = x + com.skylore.islands.worldgen.IslandLayout.warpOffsetX(x, z);
        double wz = z + com.skylore.islands.worldgen.IslandLayout.warpOffsetZ(x, z);
        int cellX = Math.floorDiv((int) wx, cellSize);
        int cellZ = Math.floorDiv((int) wz, cellSize);
        for (int ox = -1; ox <= 1; ox++) {
            for (int oz = -1; oz <= 1; oz++) {
                IslandLayout other = com.skylore.islands.worldgen.IslandLayout.layoutForCell(cellX + ox, cellZ + oz,
                        cellSize, minAlt, maxAlt, minRad, maxRad);
                if (other != null && bodyCovers(other, l, wx, wz)) {
                    return false;
                }
            }
        }
        for (IslandLayout other : com.skylore.islands.worldgen.IslandLayout.farLayoutsForCell(cellX, cellZ,
                cellSize, minAlt, maxAlt, minRad, maxRad)) {
            if (bodyCovers(other, l, wx, wz)) {
                return false;
            }
        }
        return true;
    }

    /** True when {@code other}, a different island from {@code l}, has warped point (wx, wz) on its main body. */
    private static boolean bodyCovers(IslandLayout other, IslandLayout l, double wx, double wz) {
        if (other.cellX == l.cellX && other.cellZ == l.cellZ) {
            return false;
        }
        double dx = wx - other.centerX;
        double dz = wz - other.centerZ;
        return bodyNorm(other, dx, dz, Math.atan2(dz, dx)) >= 0.0;
    }

    static double riseOf(IslandLayout l) {
        double want = Math.max(MIN_BASE_RISE, Math.min(MAX_RISE, 0.35 * l.baseRadius));
        int islandHeight = IslandSurface.plainIslandHeight(l);
        double cap = CEILING - l.altitude - islandHeight - NOISE_MARGIN;
        return Math.min(want, cap);
    }

    /**
     * Smoke vents of a volcano as packed (x, z) block columns, three to six of them, on the rim band outside the lava
     * with at least {@link #VENT_LAVA_GAP} blocks of dry ground to every lava column. Chosen from the layout's own hash
     * and cached on it. Empty for layouts that are not volcanoes.
     */
    public static int[] vents(IslandLayout l) {
        if (!isVolcano(l)) {
            return NO_VENTS;
        }
        // Where the vents go depends on the layout alone, so the cached array outlives a config change.
        int[] cached = l.volcanoVents;
        if (cached == null) {
            cached = computeVents(l);
            l.volcanoVents = cached;
        }
        return cached;
    }

    /**
     * Vent columns of every volcano inside the chunk (packed x, z), empty for a chunk away from all volcanoes.
     * Looks at the layouts at the chunk's four corners and centre, as the surface paint does, and answers at once
     * when none is a volcano.
     */
    public static int[] ventsInChunk(int chunkX, int chunkZ) {
        int x0 = chunkX * 16;
        int z0 = chunkZ * 16;
        IslandLayout[] found = null;
        int n = 0;
        for (int k = 0; k < 5; k++) {
            int x = k == 4 ? x0 + 8 : x0 + (k & 1) * 15;
            int z = k == 4 ? z0 + 8 : z0 + (k >> 1) * 15;
            IslandLayout l = com.skylore.islands.worldgen.IslandLayout.layoutContaining(x, z);
            if (l == null || !isVolcano(l)) {
                continue;
            }
            if (found == null) {
                found = new IslandLayout[5];
            }
            boolean seen = false;
            for (int i = 0; i < n; i++) {
                seen |= found[i] == l;
            }
            if (!seen) {
                found[n++] = l;
            }
        }
        if (n == 0) {
            return NO_VENTS;
        }
        int[] out = NO_VENTS;
        for (int k = 0; k < n; k++) {
            int[] v = vents(found[k]);
            for (int i = 0; i < v.length; i += 2) {
                if (Math.floorDiv(v[i], 16) == chunkX && Math.floorDiv(v[i + 1], 16) == chunkZ) {
                    out = java.util.Arrays.copyOf(out, out.length + 2);
                    out[out.length - 2] = v[i];
                    out[out.length - 1] = v[i + 1];
                }
            }
        }
        return out;
    }

    private static final int[] NO_VENTS = new int[0];

    private static int[] computeVents(IslandLayout l) {
        long h = l.cellHash * 0x9E3779B97F4A7C15L + 0x2545F4914F6CDD1DL;
        h ^= h >>> 31;
        int want = VENT_MIN + (int) Math.floorMod(h, (long) VENT_SPREAD);
        int[] found = new int[want * 2];
        int count = 0;
        double sector = 2.0 * Math.PI / want;
        double startAngle = ((h >>> 8) & 0xFFFF) / 65536.0 * 2.0 * Math.PI;
        for (int t = 0; t < VENT_TRIES && count < want; t++) {
            h = h * 6364136223846793005L + 1442695040888963407L;
            // Walk the sectors in turn, each try jittering within its own sector and across the band.
            int s = (count + t / 60) % want;
            double angle = startAngle + (s + ((h >>> 20) & 0xFFFF) / 65536.0) * sector;
            double n = VENT_INNER + ((h >>> 40) & 0xFFFF) / 65536.0 * (VENT_OUTER - VENT_INNER);
            double r = n * craterNorm(l, angle) * effectiveRadius(l, angle);
            // The rim band is laid out in warped space; the block column nearest it is then checked as it stands.
            long[] col = com.skylore.islands.worldgen.IslandLayout.unwarp(l.centerX + r * Math.cos(angle), l.centerZ + r * Math.sin(angle));
            int x = (int) col[0];
            int z = (int) col[1];
            if (ventFits(l, x, z, found, count)) {
                found[count * 2] = x;
                found[count * 2 + 1] = z;
                count++;
            }
        }
        return count == want ? found : java.util.Arrays.copyOf(found, count * 2);
    }

    private static boolean ventFits(IslandLayout l, int x, int z, int[] found, int count) {
        IslandLayout owner = com.skylore.islands.worldgen.IslandLayout.layoutContaining(x, z);
        if (owner == null || owner.cellX != l.cellX || owner.cellZ != l.cellZ) {
            return false;
        }
        double n = coneNorm(l, x, z);
        if (n < 0.0) {
            return false;
        }
        double c = craterNorm(l, coneAngle(l, x, z));
        if (n < c * VENT_INNER || n > c * VENT_OUTER) {
            return false;
        }
        for (int i = 0; i < count; i++) {
            if (Math.abs(found[i * 2] - x) < VENT_SPACING && Math.abs(found[i * 2 + 1] - z) < VENT_SPACING) {
                return false;
            }
        }
        for (int dx = -VENT_LAVA_GAP; dx <= VENT_LAVA_GAP; dx++) {
            for (int dz = -VENT_LAVA_GAP; dz <= VENT_LAVA_GAP; dz++) {
                if (dx * dx + dz * dz <= VENT_LAVA_GAP * VENT_LAVA_GAP) {
                    double m = coneNorm(l, x + dx, z + dz);
                    if (m >= 0.0 && m < craterNorm(l, coneAngle(l, x + dx, z + dz))) {
                        return false;
                    }
                }
            }
        }
        return true;
    }
}
