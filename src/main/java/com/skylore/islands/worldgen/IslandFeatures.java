package com.skylore.islands.worldgen;

import com.skylore.islands.config.SkyloreConfig;
import com.skylore.islands.worldgen.density.CellularIslandDensityFunction;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.SplittableRandom;

/**
 * Per-island feature sites (ponds, rivers, hot springs, waterfalls, sinkholes, tors, gorges), planned once per
 * layout from its cell hash and stored on {@link CellularIslandDensityFunction.IslandLayout#features}.
 *
 * <p>Sites live in warped layout space, like islets: x and z are compared against
 * {@link IslandLayout#warpedPoint}, never against block coordinates. Each site packs {@link #STRIDE} doubles:
 * type ordinal, x, z, radius, level, heading, extraA, extraB. RIVER and GORGE keep a polyline in
 * {@link #paths} (flat x0, z0, x1, z1, ...), indexed by extraA, and their radius is the channel half-width.
 *
 * <p>Every candidate goes through one {@link Placer}, which applies the shared rules: no sites on bowl
 * archetypes (1, 4, 5), none in the arch band or the hanging-shelf zone, the anchor circle inside normDist
 * {@link #FOOTPRINT_MAX_NORM} (waterfall ledges excepted), the anchor centre inside the caller's normDist range,
 * and at least {@link #SITE_GAP} blocks between any two sites.
 *
 * <p>Rules for generators added by later tasks:
 * <ul>
 * <li>Building must not look up columns ({@code layoutContaining}, {@code nearbyLayoutsForColumn}): it can
 *     run while a caller is walking the shared thread-local nearby-layouts array.</li>
 * <li>Sample {@link IslandSurface#baseTop} only, never {@link IslandSurface#top}: once features shape the
 *     surface, {@code top} reads these sites and would recurse into the build.</li>
 * <li>Draw only from the generator's own split of the layout random, so adding a type never reshuffles
 *     the others.</li>
 * </ul>
 */
public final class IslandFeatures {

    /** Stored by ordinal in the site array, so the order is fixed. */
    public enum Type {
        POND, RIVER, SPRING, WATERFALL, SINKHOLE, TOR, GORGE;

        private static final Type[] VALUES = values();

        public static Type of(double ordinal) {
            return VALUES[(int) ordinal];
        }

        public boolean hasPath() {
            return this == RIVER || this == GORGE;
        }
    }

    /** Why the placer turned a candidate down. */
    public enum Reject {
        BOWL_ARCHETYPE, ARCH_BAND, SHELF_ZONE, NORM_RANGE, OUTSIDE_FOOTPRINT, OVERLAP
    }

    public static final int STRIDE = 8;
    public static final int TYPE = 0;
    public static final int X = 1;
    public static final int Z = 2;
    public static final int RADIUS = 3;
    public static final int LEVEL = 4;
    public static final int HEADING = 5;
    public static final int EXTRA_A = 6;
    public static final int EXTRA_B = 7;

    /** Blocks kept clear between any two sites, on top of both radii. */
    public static final double SITE_GAP = 8.0;
    /** Every site's anchor circle stays inside this normDist, except waterfall ledges. */
    public static final double FOOTPRINT_MAX_NORM = 0.85;
    /** Normdist range for the centre of a water feature. */
    public static final double WATER_MIN_NORM = 0.15;
    public static final double WATER_MAX_NORM = 0.6;
    /** Half-width of the band kept clear around the arch heading (the arch itself is 9). */
    public static final double ARCH_BAND_HALF_WIDTH = 14.0;
    /** Along-heading span of the arch as a fraction of the effective radius, as in {@link IslandVolume#isArchColumn}. */
    public static final double ARCH_ALONG_MIN = 0.52;
    public static final double ARCH_ALONG_MAX = 0.82;
    /** The hanging shelf covers normDist below this. */
    public static final double SHELF_NORM = 0.5;
    /** {@link #isFeatureColumn} pads sinkhole, gorge and spring footprints by this much. */
    public static final double FEATURE_COLUMN_PAD = 3.0;
    /** Default search radius in cells for {@link #nearest}. */
    public static final int NEAREST_CELLS = 8;
    /** Candidate positions a generator tries per rolled feature before giving the roll up. */
    static final int FEATURE_TRIES = 6;

    // Ponds. The island warp stretches distances by 0.3x to 2x over a pond's width, so a pond is drawn in block
    // space around its centre column: HEADING and EXTRA_B hold that column's x and z, EXTRA_A the base radius.
    // X and Z are the column's warped position. RADIUS is the warped distance covering the pond out to the end
    // of its bank floor (r * 1.2 + POND_BANK in blocks): everything containment relies on, so the placer's rules
    // keep other sites off it. The fade beyond the bank (out to POND_REACH) is not covered; pondTooClose keeps
    // ponds' whole reaches apart. Depth and outline phase are hashed from the column.
    public static final double POND_MIN_RADIUS = 6.0;
    public static final double POND_MAX_RADIUS = 14.0;
    /** The outline swings this fraction either side of the base radius. */
    public static final double POND_WOBBLE = 0.2;
    public static final double POND_MIN_DEPTH = 2.0;
    public static final double POND_MAX_DEPTH = 5.0;
    /** Rim points, at this multiple of the outline, set the level one block under the lowest. */
    public static final double POND_RIM = 1.15;
    public static final int POND_RIM_POINTS = 24;
    /** Dry columns this far past the shore still get a water column, for its floor patch. */
    public static final double POND_SHORE_RING = 2.0;
    /** Past the shore the ground stays at least a block over the level for this far, then falls away. */
    public static final double POND_BANK = 4.0;
    public static final double POND_BANK_FALL = 1.0;
    /** Ground higher than the bank is cut back to this slope (blocks up per block out). */
    public static final double POND_CUT_SLOPE = 2.0;
    /** All shaping ends this far past the shore, fading back to natural ground over the last POND_FADE blocks. */
    public static final double POND_REACH = 8.0;
    public static final double POND_FADE = 3.0;
    /** Where the fade starts, natural ground may sit this far under the bank floor or over the cut. */
    private static final double POND_DAM_SLACK = 2.5;
    private static final double POND_CUT_SLACK = 3.5;
    /** 3D noise scale near a pond: POND_DAMP inside POND_DAMP_INNER radii, back to 1 at POND_DAMP_OUTER radii. */
    public static final double POND_DAMP = 0.25;
    public static final double POND_DAMP_INNER = 1.6;
    public static final double POND_DAMP_OUTER = 2.2;
    private static final int POND_MAX_ROLL = 3;
    /** How much the warp typically widens a pond's warped cover over its block radius (measured, about 1.6). */
    private static final double POND_TYPICAL_STRETCH = 1.6;
    private static final int POND_NOISE_SEED = 1201;
    /** Radius of the circle the outline noise is read around: about three lobes per pond. */
    private static final double POND_WOBBLE_FREQ = 1.3;
    /** noise2D seldom leaves +-0.7, so it is stretched to use the whole wobble. */
    private static final double POND_NOISE_SPAN = 0.7;

    private static final long SITE_SALT = 0x5EEDF00DL;
    private static final double[] NO_SITES = new double[0];
    private static final double[][] NO_PATHS = new double[0][];
    /** Points sampled on a circle's edge; the edge is pushed out half a block to cover the chords between them. */
    private static final int CIRCLE_SAMPLES = 32;
    private static final double CIRCLE_SLACK = 0.5;
    /** Spacing of the samples taken along a path for the arch and shelf rules. */
    private static final double PATH_STEP = 1.0;

    private IslandFeatures() {
    }

    // ---- sites --------------------------------------------------------------------------------------------

    /** The layout's packed sites, built on first call. Never null; empty for bowls and absent layouts. */
    public static double[] sites(CellularIslandDensityFunction.IslandLayout l) {
        double[] f = l.features;
        if (f != null) {
            return f;
        }
        build(l);
        return l.features;
    }

    /** Polylines of the layout's path sites, indexed by a site's {@link #EXTRA_A}. Never null. */
    public static double[][] paths(CellularIslandDensityFunction.IslandLayout l) {
        sites(l);
        double[][] p = l.featurePaths;
        return p == null ? NO_PATHS : p;
    }

    /** Whether a layout may carry this type at all; the per-type rates are measured over these layouts. */
    public static boolean eligible(Type t, CellularIslandDensityFunction.IslandLayout l) {
        if (l == null || l.archetype < 0 || IslandLayout.isBowlArchetype(l.archetype)) {
            return false;
        }
        return switch (t) {
            case POND, SPRING, TOR -> true;
            case SINKHOLE -> IslandLayout.isLargeLand(l);
            case GORGE -> IslandLayout.isLargeLand(l) || l.mega;
            // Ruling R2: rivers and the through-arch stay mutually exclusive.
            case RIVER, WATERFALL -> l.baseRadius >= 75 && !IslandVolume.hasThroughArch(l);
        };
    }

    private static void build(CellularIslandDensityFunction.IslandLayout l) {
        if (l.archetype < 0 || IslandLayout.isBowlArchetype(l.archetype)) {
            publish(l, NO_SITES, NO_PATHS);
            return;
        }
        SplittableRandom rng = new SplittableRandom(l.cellHash ^ SITE_SALT);
        // One split per type, all taken up front in a fixed order, so a type's draws never shift another's.
        SplittableRandom gorgeRng = rng.split();
        SplittableRandom riverRng = rng.split();
        SplittableRandom sinkholeRng = rng.split();
        SplittableRandom springRng = rng.split();
        SplittableRandom pondRng = rng.split();
        SplittableRandom torRng = rng.split();
        SplittableRandom waterfallRng = rng.split();

        // Big features first: later, smaller ones fit around them.
        Placer p = new Placer(l);
        placeGorges(p, gorgeRng);
        placeRivers(p, riverRng);
        placeSinkholes(p, sinkholeRng);
        placeSprings(p, springRng);
        placePonds(p, pondRng);
        placeTors(p, torRng);
        placeWaterfalls(p, waterfallRng);

        publish(l, p.sites(), p.paths());
    }

    /**
     * Stores sites on the layout with their paths and footprint index. Paths and footprints are written before
     * the volatile {@code features}, so a reader that sees features also sees the rest.
     */
    static void publish(CellularIslandDensityFunction.IslandLayout l, double[] sites, double[][] paths) {
        l.featurePaths = paths.length == 0 ? NO_PATHS : paths;
        l.featureFootprints = footprints(sites, paths);
        l.features = sites.length == 0 ? NO_SITES : sites;
    }

    /**
     * Footprint packing: min x, min z, max x, max z (core bounds grown by the radius), radius, site offset. Warped
     * coordinates, except for POND entries, which are in blocks like the pond itself: centre column, and the
     * outline at its widest plus the bank as radius.
     */
    static final int FOOTPRINT_STRIDE = 6;

    /**
     * True for the types {@link #featureNear} reports: the ones you can't build, land or dig on. A pond counts
     * out to its bank, because cutting into the bank lets the water out.
     */
    private static boolean isFootprintType(Type t) {
        return t == Type.SINKHOLE || t == Type.GORGE || t == Type.SPRING || t == Type.POND;
    }

    /** The footprint-type sites with their bounding boxes, so column queries skip the rest cheaply. */
    private static double[] footprints(double[] s, double[][] paths) {
        int n = 0;
        for (int o = 0; o < s.length; o += STRIDE) {
            if (isFootprintType(Type.of(s[o + TYPE]))) {
                n++;
            }
        }
        if (n == 0) {
            return NO_SITES;
        }
        double[] out = new double[n * FOOTPRINT_STRIDE];
        int f = 0;
        for (int o = 0; o < s.length; o += STRIDE) {
            if (!isFootprintType(Type.of(s[o + TYPE]))) {
                continue;
            }
            if (Type.of(s[o + TYPE]) == Type.POND) {
                double r = pondBankRadius(s[o + EXTRA_A]);
                out[f] = s[o + HEADING] - r;
                out[f + 1] = s[o + EXTRA_B] - r;
                out[f + 2] = s[o + HEADING] + r;
                out[f + 3] = s[o + EXTRA_B] + r;
                out[f + 4] = r;
                out[f + 5] = o;
                f += FOOTPRINT_STRIDE;
                continue;
            }
            double r = s[o + RADIUS];
            double[] path = pathOf(s, o, paths);
            double minX = s[o + X];
            double minZ = s[o + Z];
            double maxX = minX;
            double maxZ = minZ;
            if (path != null) {
                for (int i = 0; i + 1 < path.length; i += 2) {
                    minX = Math.min(minX, path[i]);
                    maxX = Math.max(maxX, path[i]);
                    minZ = Math.min(minZ, path[i + 1]);
                    maxZ = Math.max(maxZ, path[i + 1]);
                }
            }
            out[f] = minX - r;
            out[f + 1] = minZ - r;
            out[f + 2] = maxX + r;
            out[f + 3] = maxZ + r;
            out[f + 4] = r;
            out[f + 5] = o;
            f += FOOTPRINT_STRIDE;
        }
        return out;
    }

    /** Task 8: 1 in 6 of {@code isLargeLand || mega}. */
    private static void placeGorges(Placer p, SplittableRandom rng) {
    }

    /** Task 6: 1 in 2 of {@code baseRadius >= 75}, never with a through-arch. */
    private static void placeRivers(Placer p, SplittableRandom rng) {
    }

    /** Task 7: 1 in 5 of {@code isLargeLand}. */
    private static void placeSinkholes(Placer p, SplittableRandom rng) {
    }

    /** Task 10: 1 in 6 land islands. */
    private static void placeSprings(Placer p, SplittableRandom rng) {
    }

    /**
     * 0 to 3 ponds per land island, each roll trying up to {@link #FEATURE_TRIES} positions. A candidate is drawn
     * in warped space, moved onto its nearest column, and must then pass the shared rules with a radius covering
     * its whole shaping, and the terrain check in {@link #pondLevel}, which sets its water level.
     */
    private static void placePonds(Placer p, SplittableRandom rng) {
        CellularIslandDensityFunction.IslandLayout l = p.layout;
        int rolls = rng.nextInt(POND_MAX_ROLL + 1);
        for (int i = 0; i < rolls; i++) {
            for (int t = 0; t < FEATURE_TRIES; t++) {
                double r = POND_MIN_RADIUS + rng.nextDouble() * (POND_MAX_RADIUS - POND_MIN_RADIUS);
                double reach = pondReach(r);
                double a = rng.nextDouble() * (Math.PI * 2.0);
                double eff = p.effectiveRadius(Math.cos(a), Math.sin(a));
                // Draw only where the footprint can fit; the placer still checks it exactly.
                // The disc's far side meets the island edge where the outline is narrowest nearby, not at this angle.
                double cover = POND_TYPICAL_STRETCH * (r * (1.0 + POND_WOBBLE) + POND_BANK) + 2.0;
                double nearMin = eff;
                for (int k = -4; k <= 4; k++) {
                    double b = a + k * 0.15;
                    nearMin = Math.min(nearMin, p.effectiveRadius(Math.cos(b), Math.sin(b)));
                }
                double maxNorm = Math.min(WATER_MAX_NORM, (FOOTPRINT_MAX_NORM * nearMin - cover) / eff);
                if (maxNorm <= WATER_MIN_NORM) {
                    continue;
                }
                double n = WATER_MIN_NORM + rng.nextDouble() * (maxNorm - WATER_MIN_NORM);
                double x = l.centerX + Math.cos(a) * n * eff;
                double z = l.centerZ + Math.sin(a) * n * eff;
                // Cheap rules first, before the unwarp.
                if (p.check(Type.POND, x, z, reach * 0.5, WATER_MIN_NORM, WATER_MAX_NORM, null) != null) {
                    continue;
                }
                long[] c = IslandLayout.unwarp(x, z);
                int bx = (int) c[0];
                int bz = (int) c[1];
                double wx = bx + IslandLayout.warpOffsetX(bx, bz);
                double wz = bz + IslandLayout.warpOffsetZ(bx, bz);
                double radius = warpedCover(bx, bz, wx, wz, pondBankRadius(r));
                if (p.check(Type.POND, wx, wz, radius, WATER_MIN_NORM, WATER_MAX_NORM, null) != null) {
                    continue;
                }
                if (pondTooClose(p, bx, bz, reach) || touchesOtherIsland(l, bx, bz, wx, wz, warpedCover(bx, bz, wx, wz, reach), reach)) {
                    continue;
                }
                double level = pondLevel(p, bx, bz, r);
                if (Double.isNaN(level)) {
                    continue;
                }
                if (p.tryPlace(Type.POND, wx, wz, radius, WATER_MIN_NORM, WATER_MAX_NORM, level, bx, r, bz, null)) {
                    break;
                }
            }
        }
    }

    /** True when this pond's shaping would meet an earlier pond's: both reaches, in blocks, must stay apart. */
    private static boolean pondTooClose(Placer p, int bx, int bz, double reach) {
        double[] s = p.sites;
        for (int o = 0; o < p.count * STRIDE; o += STRIDE) {
            if ((int) s[o + TYPE] != Type.POND.ordinal()) {
                continue;
            }
            double need = reach + pondReach(s[o + EXTRA_A]);
            double dx = bx - s[o + HEADING];
            double dz = bz - s[o + EXTRA_B];
            if (dx * dx + dz * dz < need * need) {
                return true;
            }
        }
        return false;
    }

    /**
     * True when another island's body, satellites or islets cover any sampled column of the block disc of radius
     * reach around (bx, bz). Islands can overlap at different heights and a column holds one water column, so
     * ponds keep clear. Looks up layouts by cell only, never by column, so it is safe during a build.
     */
    private static boolean touchesOtherIsland(CellularIslandDensityFunction.IslandLayout l, int bx, int bz,
            double wx, double wz, double warpedRadius, double reach) {
        int cellSize = SkyloreConfig.cellSize();
        int minAlt = SkyloreConfig.minIslandAltitude();
        int maxAlt = SkyloreConfig.maxIslandAltitude();
        int minRad = SkyloreConfig.minIslandRadius();
        int maxRad = SkyloreConfig.maxIslandRadius();
        int cellX = Math.floorDiv((int) wx, cellSize);
        int cellZ = Math.floorDiv((int) wz, cellSize);
        for (int ox = -1; ox <= 1; ox++) {
            for (int oz = -1; oz <= 1; oz++) {
                CellularIslandDensityFunction.IslandLayout other = IslandLayout.layoutForCell(cellX + ox, cellZ + oz,
                        cellSize, minAlt, maxAlt, minRad, maxRad);
                if (covers(other, l, bx, bz, wx, wz, warpedRadius, reach)) {
                    return true;
                }
            }
        }
        for (CellularIslandDensityFunction.IslandLayout other : IslandLayout.farLayoutsForCell(cellX, cellZ,
                cellSize, minAlt, maxAlt, minRad, maxRad)) {
            if (covers(other, l, bx, bz, wx, wz, warpedRadius, reach)) {
                return true;
            }
        }
        return false;
    }

    private static boolean covers(CellularIslandDensityFunction.IslandLayout other, CellularIslandDensityFunction.IslandLayout self,
            int bx, int bz, double wx, double wz, double warpedRadius, double reach) {
        if (other == null || other == self || (other.cellX == self.cellX && other.cellZ == self.cellZ)) {
            return false;
        }
        double far = IslandLayout.layoutSkipRadius(other) + warpedRadius;
        double dx = wx - other.centerX;
        double dz = wz - other.centerZ;
        if (dx * dx + dz * dz >= far * far) {
            return false;
        }
        // Rings every few blocks out to the reach, about 3 blocks apart along each ring.
        for (double rr = 0.0; rr <= reach + 2.0; rr += 3.0) {
            int n = Math.max(1, (int) Math.ceil(rr * Math.PI * 2.0 / 3.0));
            for (int i = 0; i < n; i++) {
                double a = i * (Math.PI * 2.0 / n);
                int px = (int) Math.round(bx + Math.cos(a) * rr);
                int pz = (int) Math.round(bz + Math.sin(a) * rr);
                if (IslandLayout.columnOnIslandOrExtra(other, px + IslandLayout.warpOffsetX(px, pz), pz + IslandLayout.warpOffsetZ(px, pz))) {
                    return true;
                }
            }
        }
        return false;
    }

    /** Block distance from a pond's centre to the end of its bank floor, whatever the outline does. */
    static double pondBankRadius(double r) {
        return r * (1.0 + POND_WOBBLE) + POND_BANK;
    }

    /** Block distance from a pond's centre at which all its shaping has ended, whatever the outline does. */
    static double pondReach(double r) {
        return r * (1.0 + POND_WOBBLE) + POND_REACH;
    }

    /** The largest warped distance from (wx, wz) to the block circle of radius reach around (bx, bz), plus slack. */
    private static double warpedCover(int bx, int bz, double wx, double wz, double reach) {
        double max = 0.0;
        for (int i = 0; i < CIRCLE_SAMPLES; i++) {
            double a = i * (Math.PI * 2.0 / CIRCLE_SAMPLES);
            int px = (int) Math.round(bx + Math.cos(a) * reach);
            int pz = (int) Math.round(bz + Math.sin(a) * reach);
            max = Math.max(max, Math.hypot(px + IslandLayout.warpOffsetX(px, pz) - wx, pz + IslandLayout.warpOffsetZ(px, pz) - wz));
        }
        // Rounding to whole columns and the gaps between samples.
        return max + 2.0;
    }

    /**
     * The pond's water level, or NaN when the ground there would need a tall dam or cut. The level is one block
     * under the lowest of {@link #POND_RIM_POINTS} rim points at {@link #POND_RIM} times the outline. Points are
     * offsets in blocks from the centre column, so one unwarp (the caller's) serves them all.
     */
    private static double pondLevel(Placer p, int bx, int bz, double r) {
        CellularIslandDensityFunction.IslandLayout l = p.layout;
        double phase = pondPhase(bx, bz);
        double depth = pondDepth(bx, bz);
        double rimMin = Double.MAX_VALUE;
        for (int i = 0; i < POND_RIM_POINTS; i++) {
            double a = i * (Math.PI * 2.0 / POND_RIM_POINTS);
            double cos = Math.cos(a);
            double sin = Math.sin(a);
            double d = POND_RIM * pondOutline(r, phase, cos, sin);
            rimMin = Math.min(rimMin, l.altitude + p.baseTopAt(bx + cos * d, bz + sin * d));
        }
        if (rimMin == Double.NEGATIVE_INFINITY) {
            return Double.NaN;
        }
        double level = Math.floor(rimMin) - 1.0;
        double ld = level - l.altitude;
        // Where the fade starts, natural ground must sit near the bank limits, so the fade back to it stays gentle
        // and the bank, not the fade, decides the shape.
        double fadeFrom = POND_REACH - POND_FADE;
        double lo = ld + 1.0 - POND_BANK_FALL * (fadeFrom - POND_BANK);
        double hi = ld + 1.0 + POND_CUT_SLOPE * fadeFrom;
        for (int i = 0; i < 32; i++) {
            double a = i * (Math.PI * 2.0 / 32);
            double cos = Math.cos(a);
            double sin = Math.sin(a);
            double d = pondOutline(r, phase, cos, sin) + fadeFrom;
            double t = p.baseTopAt(bx + cos * d, bz + sin * d);
            if (t < lo - POND_DAM_SLACK || t > hi + POND_CUT_SLACK) {
                return Double.NaN;
            }
        }
        // Inside, natural ground may dip a little under the bed but no further: deep holes would undercut the bank.
        for (int i = 0; i <= 12; i++) {
            double a = i * (Math.PI * 2.0 / 12);
            double f = i == 12 ? 0.0 : 0.5;
            double d = f * pondOutline(r, phase, Math.cos(a), Math.sin(a));
            if (p.baseTopAt(bx + Math.cos(a) * d, bz + Math.sin(a) * d) < ld - depth * (1.0 - f * f) - 2.0) {
                return Double.NaN;
            }
        }
        if (p.crossesNoiseRiver(bx, bz, pondReach(r))) {
            return Double.NaN;
        }
        return level;
    }

    // ---- pond shape ---------------------------------------------------------------------------------------

    /** Centre depth of a pond in [2, 5], hashed from its centre column. */
    static double pondDepth(double[] s, int o) {
        return pondDepth((int) s[o + HEADING], (int) s[o + EXTRA_B]);
    }

    private static double pondDepth(int bx, int bz) {
        return POND_MIN_DEPTH + columnHash(bx, bz, 0x9E3779B97F4A7C15L) * (POND_MAX_DEPTH - POND_MIN_DEPTH);
    }

    private static double pondPhase(int bx, int bz) {
        return columnHash(bx, bz, 0xC2B2AE3D27D4EB4FL) * 256.0;
    }

    /** A uniform value in [0, 1) from a column and a salt. */
    private static double columnHash(int x, int z, long salt) {
        long h = (x * 0x632BE59BD9B4E019L) ^ (z * 0x8CB92BA72F3D8DD7L) ^ salt;
        h ^= h >>> 33;
        h *= 0xFF51AFD7ED558CCDL;
        h ^= h >>> 33;
        h *= 0xC4CEB9FE1A85EC53L;
        h ^= h >>> 33;
        return (h >>> 11) * 0x1.0p-53;
    }

    /**
     * Outline radius of a pond toward the unit direction (cos, sin), in blocks: the base radius wobbled by up to
     * {@link #POND_WOBBLE} with 2D noise read around a circle, so the outline closes on itself.
     */
    static double pondOutline(double[] s, int o, double cos, double sin) {
        return pondOutline(s[o + EXTRA_A], pondPhase((int) s[o + HEADING], (int) s[o + EXTRA_B]), cos, sin);
    }

    private static double pondOutline(double r, double phase, double cos, double sin) {
        double n = CellularIslandDensityFunction.FastNoise.noise2D(cos * POND_WOBBLE_FREQ + phase,
                sin * POND_WOBBLE_FREQ + phase, POND_NOISE_SEED) / POND_NOISE_SPAN;
        return r * (1.0 + POND_WOBBLE * Math.max(-1.0, Math.min(1.0, n)));
    }

    /**
     * The surface thickness at column (x, z) with ponds cut in, for {@link IslandSurface#top}. Inside the outline
     * the bed sits below the water level by depth * (1 - (d/r)^2), never above the natural ground. Past the shore
     * the ground is held between a floor one block over the level (falling away after {@link #POND_BANK}) and a
     * bank that climbs {@link #POND_CUT_SLOPE} blocks per block, then fades back to natural ground by
     * {@link #POND_REACH}. Ponds work in block space (see the pond constants) and read x and z; the warped point
     * is there for features that live in warped space.
     */
    public static double surfaceAdjust(CellularIslandDensityFunction.IslandLayout l, int x, int z, double wx, double wz,
            double top) {
        double[] s = sites(l);
        if (s.length == 0) {
            return top;
        }
        for (int o = 0; o < s.length; o += STRIDE) {
            if ((int) s[o + TYPE] != Type.POND.ordinal()) {
                continue;
            }
            double dx = x - s[o + HEADING];
            double dz = z - s[o + EXTRA_B];
            double dSq = dx * dx + dz * dz;
            double reach = pondReach(s[o + EXTRA_A]);
            if (dSq >= reach * reach) {
                continue;
            }
            // pondTooClose keeps whole reaches of different ponds apart, so no two ponds shape one column.
            return shapePond(s, o, l.altitude, dx, dz, Math.sqrt(dSq), top);
        }
        return top;
    }

    private static double shapePond(double[] s, int o, int altitude, double dx, double dz, double d, double top) {
        double cos = d > 1e-9 ? dx / d : 1.0;
        double sin = d > 1e-9 ? dz / d : 0.0;
        double rw = pondOutline(s, o, cos, sin);
        double ld = s[o + LEVEL] - altitude;
        double out = d - rw;
        if (out < 0.0) {
            double f = d / rw;
            return Math.min(top, ld - pondDepth(s, o) * (1.0 - f * f));
        }
        if (out >= POND_REACH) {
            return top;
        }
        double lo = ld + 1.0 - POND_BANK_FALL * Math.max(0.0, out - POND_BANK);
        double hi = ld + 1.0 + POND_CUT_SLOPE * out;
        double shaped = Math.max(lo, Math.min(hi, top));
        double fadeFrom = POND_REACH - POND_FADE;
        if (out <= fadeFrom) {
            return shaped;
        }
        double t = (out - fadeFrom) / POND_FADE;
        t = t * t * (3.0 - 2.0 * t);
        return shaped + (top - shaped) * t;
    }

    /**
     * The pond water column here, or null. Columns inside the outline hold water from their bed up to the level.
     * Dry columns up to {@link #POND_SHORE_RING} past the shore also get a column, with the bed at most one block
     * over the level: noise fill lays its floor patch under every water column, which seals the shore wherever
     * interpolation would leave the bank a block short. Consulted before river and swamp water.
     */
    public static CellularIslandDensityFunction.WaterColumn waterColumn(CellularIslandDensityFunction.IslandLayout l,
            int x, int z, double wx, double wz) {
        double[] s = sites(l);
        if (s.length == 0) {
            return null;
        }
        for (int o = 0; o < s.length; o += STRIDE) {
            if ((int) s[o + TYPE] != Type.POND.ordinal()) {
                continue;
            }
            double dx = x - s[o + HEADING];
            double dz = z - s[o + EXTRA_B];
            double dSq = dx * dx + dz * dz;
            double reach = s[o + EXTRA_A] * (1.0 + POND_WOBBLE) + POND_SHORE_RING;
            if (dSq >= reach * reach) {
                continue;
            }
            double d = Math.sqrt(dSq);
            double rw = pondOutline(s, o, d > 1e-9 ? dx / d : 1.0, d > 1e-9 ? dz / d : 0.0);
            if (d - rw >= POND_SHORE_RING) {
                return null;
            }
            double ldx = wx - l.centerX;
            double ldz = wz - l.centerZ;
            double dist = Math.sqrt(ldx * ldx + ldz * ldz);
            double angle = Math.atan2(ldz, ldx);
            double eff = l.baseRadius * IslandVolume.getShapeMod(l.archetype, angle,
                    ((l.cellHash >> 16) & 0xFF) * 0.025, ((l.cellHash >> 24) & 0xFF) * 0.025);
            if (dist >= eff) {
                return null;
            }
            double normDist = dist / eff;
            double top = IslandSurface.top(l, x, z, wx, wz, normDist, angle, Math.cos(normDist * (Math.PI / 2.0)));
            int level = (int) s[o + LEVEL];
            int bed = Math.min((int) Math.floor(l.altitude + top), level + 1);
            return new CellularIslandDensityFunction.WaterColumn(bed, level, false);
        }
        return null;
    }

    /**
     * Scale for the 3D detail noise at column (x, z), 1 being full noise: {@link #POND_DAMP} within
     * {@link #POND_DAMP_INNER} pond radii of a pond centre, ramping back to 1 at {@link #POND_DAMP_OUTER} radii.
     */
    public static double noiseDamping(CellularIslandDensityFunction.IslandLayout l, int x, int z, double wx, double wz) {
        double[] s = sites(l);
        if (s.length == 0) {
            return 1.0;
        }
        double scale = 1.0;
        for (int o = 0; o < s.length; o += STRIDE) {
            if ((int) s[o + TYPE] != Type.POND.ordinal()) {
                continue;
            }
            double r = s[o + EXTRA_A];
            double outer = POND_DAMP_OUTER * r;
            double dx = x - s[o + HEADING];
            double dz = z - s[o + EXTRA_B];
            double dSq = dx * dx + dz * dz;
            if (dSq >= outer * outer) {
                continue;
            }
            double inner = POND_DAMP_INNER * r;
            double d = Math.sqrt(dSq);
            double here = d <= inner ? POND_DAMP : POND_DAMP + (1.0 - POND_DAMP) * (d - inner) / (outer - inner);
            scale = Math.min(scale, here);
        }
        return scale;
    }

    /** Task 9: 0 to 4 per land island. */
    private static void placeTors(Placer p, SplittableRandom rng) {
    }

    /** Task 11: derived from the RIVER sites that reach the rim. */
    private static void placeWaterfalls(Placer p, SplittableRandom rng) {
    }

    // ---- column queries -----------------------------------------------------------------------------------

    /** True on any SINKHOLE, GORGE, SPRING or POND footprint, padded by {@link #FEATURE_COLUMN_PAD}. */
    public static boolean isFeatureColumn(int x, int z) {
        return featureNear(x, z, FEATURE_COLUMN_PAD);
    }

    /**
     * True when a SINKHOLE, GORGE, SPRING or POND footprint comes within reach blocks of the column: for a thing
     * of radius R centred here, pass R plus any margin. Bounding boxes reject far sites before any path math.
     * Ponds are measured in blocks, out to their bank.
     */
    public static boolean featureNear(int x, int z, double reach) {
        CellularIslandDensityFunction.IslandLayout l = IslandLayout.layoutContaining(x, z);
        if (l == null) {
            return false;
        }
        double[] s = sites(l);
        if (s.length == 0) {
            return false;
        }
        // Read after the volatile features, so the footprints and paths written before it are visible.
        double[] fp = l.featureFootprints;
        if (fp == null || fp.length == 0) {
            return false;
        }
        IslandLayout.WarpedPoint w = IslandLayout.warpedPoint(x, z, SkyloreConfig.cellSize());
        double wx = w.wx;
        double wz = w.wz;
        double[][] paths = l.featurePaths;
        for (int f = 0; f < fp.length; f += FOOTPRINT_STRIDE) {
            int o = (int) fp[f + 5];
            if (Type.of(s[o + TYPE]) == Type.POND) {
                if (x > fp[f] - reach && z > fp[f + 1] - reach && x < fp[f + 2] + reach && z < fp[f + 3] + reach
                        && Math.hypot(x - s[o + HEADING], z - s[o + EXTRA_B]) < fp[f + 4] + reach) {
                    return true;
                }
                continue;
            }
            if (wx <= fp[f] - reach || wz <= fp[f + 1] - reach || wx >= fp[f + 2] + reach || wz >= fp[f + 3] + reach) {
                continue;
            }
            if (coreDistance(s, (int) fp[f + 5], paths, wx, wz) < fp[f + 4] + reach) {
                return true;
            }
        }
        return false;
    }

    /**
     * The nearest site of this type within cellRadius cells, as {block x, surface y, block z}, or null. The
     * surface is {@link IslandVolume#solidTopY} at the site's column. Distances are compared in warped space; only the winner is unwarped.
     * The layout salt must already be bound for the level being searched.
     */
    public static int[] nearest(Type t, int x, int z, int cellRadius) {
        int cellSize = SkyloreConfig.cellSize();
        int minAlt = SkyloreConfig.minIslandAltitude();
        int maxAlt = SkyloreConfig.maxIslandAltitude();
        int minRad = SkyloreConfig.minIslandRadius();
        int maxRad = SkyloreConfig.maxIslandRadius();
        IslandLayout.WarpedPoint from = IslandLayout.warpedPoint(x, z, cellSize);
        double bestSq = Double.MAX_VALUE;
        double bestX = 0;
        double bestZ = 0;
        CellularIslandDensityFunction.IslandLayout bestLayout = null;
        for (int ox = -cellRadius; ox <= cellRadius; ox++) {
            for (int oz = -cellRadius; oz <= cellRadius; oz++) {
                CellularIslandDensityFunction.IslandLayout l = IslandLayout.layoutForCell(from.cellX + ox, from.cellZ + oz,
                        cellSize, minAlt, maxAlt, minRad, maxRad);
                if (l == null) {
                    continue;
                }
                double[] s = sites(l);
                for (int o = 0; o < s.length; o += STRIDE) {
                    if ((int) s[o + TYPE] != t.ordinal()) {
                        continue;
                    }
                    double dx = s[o + X] - from.wx;
                    double dz = s[o + Z] - from.wz;
                    double dSq = dx * dx + dz * dz;
                    if (dSq < bestSq) {
                        bestSq = dSq;
                        bestX = s[o + X];
                        bestZ = s[o + Z];
                        bestLayout = l;
                    }
                }
            }
        }
        if (bestLayout == null) {
            return null;
        }
        long[] col = IslandLayout.unwarp(bestX, bestZ);
        int bx = (int) col[0];
        int bz = (int) col[1];
        int top = IslandVolume.solidTopY(bx, bz);
        int surface = top == Integer.MIN_VALUE ? bestLayout.altitude + 40 : top;
        return new int[] {bx, surface, bz};
    }

    /** Distance from (wx, wz) to the site's centre, or to its polyline for a path site. */
    private static double coreDistance(double[] s, int o, double[][] paths, double wx, double wz) {
        double[] path = pathOf(s, o, paths);
        if (path == null) {
            return Math.hypot(wx - s[o + X], wz - s[o + Z]);
        }
        return polylineDistance(path, wx, wz);
    }

    private static double[] pathOf(double[] s, int o, double[][] paths) {
        if (paths == null || !Type.of(s[o + TYPE]).hasPath()) {
            return null;
        }
        int i = (int) s[o + EXTRA_A];
        return i >= 0 && i < paths.length ? paths[i] : null;
    }

    static double polylineDistance(double[] path, double wx, double wz) {
        if (path.length == 2) {
            return Math.hypot(wx - path[0], wz - path[1]);
        }
        double best = Double.MAX_VALUE;
        for (int i = 0; i + 3 < path.length; i += 2) {
            best = Math.min(best, IslandLayout.distanceToSegment(wx, wz, path[i], path[i + 1], path[i + 2], path[i + 3]));
        }
        return best;
    }

    /** Smallest distance between two polylines (a single point is a one-point polyline). */
    static double polylineGap(double[] a, double[] b) {
        if (a.length == 2) {
            return polylineDistance(b, a[0], a[1]);
        }
        if (b.length == 2) {
            return polylineDistance(a, b[0], b[1]);
        }
        double best = Double.MAX_VALUE;
        for (int i = 0; i + 3 < a.length; i += 2) {
            for (int j = 0; j + 3 < b.length; j += 2) {
                best = Math.min(best, segmentGap(a[i], a[i + 1], a[i + 2], a[i + 3], b[j], b[j + 1], b[j + 2], b[j + 3]));
            }
        }
        return best;
    }

    private static double segmentGap(double ax, double az, double bx, double bz,
            double cx, double cz, double dx, double dz) {
        if (segmentsCross(ax, az, bx, bz, cx, cz, dx, dz)) {
            return 0.0;
        }
        return Math.min(
                Math.min(IslandLayout.distanceToSegment(ax, az, cx, cz, dx, dz), IslandLayout.distanceToSegment(bx, bz, cx, cz, dx, dz)),
                Math.min(IslandLayout.distanceToSegment(cx, cz, ax, az, bx, bz), IslandLayout.distanceToSegment(dx, dz, ax, az, bx, bz)));
    }

    private static boolean segmentsCross(double ax, double az, double bx, double bz,
            double cx, double cz, double dx, double dz) {
        double d1 = cross(cx, cz, dx, dz, ax, az);
        double d2 = cross(cx, cz, dx, dz, bx, bz);
        double d3 = cross(ax, az, bx, bz, cx, cz);
        double d4 = cross(ax, az, bx, bz, dx, dz);
        return ((d1 > 0 && d2 < 0) || (d1 < 0 && d2 > 0)) && ((d3 > 0 && d4 < 0) || (d3 < 0 && d4 > 0));
    }

    private static double cross(double ax, double az, double bx, double bz, double px, double pz) {
        return (bx - ax) * (pz - az) - (bz - az) * (px - ax);
    }

    // ---- placement ----------------------------------------------------------------------------------------

    static Placer newPlacer(CellularIslandDensityFunction.IslandLayout l) {
        return new Placer(l);
    }

    /**
     * Collects accepted sites for one layout, applying every shared rule. Generators and the rule tests both
     * place through this, so the tests exercise the same code the terrain uses.
     */
    static final class Placer {
        final CellularIslandDensityFunction.IslandLayout layout;
        private final boolean bowl;
        private final boolean arch;
        private final boolean shelf;
        private final double phase1;
        private final double phase2;
        private final double headingX;
        private final double headingZ;
        /** Arch band along the heading, padded and widened to the smallest and largest effective radius. */
        private final double archAlongMin;
        private final double archAlongMax;
        /** Largest effective radius over all angles, for a cheap first pass on the shelf rule. */
        private final double maxEffective;
        private double[] sites = new double[STRIDE * 4];
        private int count;
        /** Each accepted site's core: its centre as a one-point polyline, or its path. */
        private final ArrayList<double[]> cores = new ArrayList<>();
        private final ArrayList<double[]> paths = new ArrayList<>(0);
        private Reject lastReject;

        Placer(CellularIslandDensityFunction.IslandLayout l) {
            this.layout = l;
            this.bowl = l.archetype < 0 || IslandLayout.isBowlArchetype(l.archetype);
            this.arch = !bowl && IslandVolume.hasThroughArch(l);
            this.shelf = !bowl && IslandVolume.hasHangingShelf(l);
            this.phase1 = ((l.cellHash >> 16) & 0xFF) * 0.025;
            this.phase2 = ((l.cellHash >> 24) & 0xFF) * 0.025;
            double heading = ((l.cellHash >> 20) & 255) * (Math.PI * 2.0 / 256.0);
            this.headingX = Math.cos(heading);
            this.headingZ = Math.sin(heading);
            double minMod = Double.MAX_VALUE;
            double maxMod = 0.0;
            if (!bowl) {
                for (int i = 0; i < 128; i++) {
                    double mod = IslandVolume.getShapeMod(l.archetype, i * (Math.PI * 2.0 / 128.0), phase1, phase2);
                    minMod = Math.min(minMod, mod);
                    maxMod = Math.max(maxMod, mod);
                }
            }
            // 1% either way covers the gaps between the 128 sampled angles.
            this.archAlongMin = ARCH_ALONG_MIN * l.baseRadius * minMod * 0.99 - ARCH_BAND_HALF_WIDTH;
            this.archAlongMax = ARCH_ALONG_MAX * l.baseRadius * maxMod * 1.01 + ARCH_BAND_HALF_WIDTH;
            this.maxEffective = l.baseRadius * maxMod * 1.01;
        }

        /**
         * Adds the site if every rule passes. The centre's normDist must lie in [minNorm, maxNorm]. A path site
         * passes its polyline (flat x, z pairs, x and z normally being one of its points) and gets the path's
         * index in extraA; radius is then the half-width along the whole path.
         */
        boolean tryPlace(Type type, double x, double z, double radius, double minNorm, double maxNorm,
                double level, double heading, double extraA, double extraB, double[] path) {
            lastReject = check(type, x, z, radius, minNorm, maxNorm, path);
            if (lastReject != null) {
                return false;
            }
            double[] core = path != null ? path.clone() : new double[] {x, z};
            if (path != null) {
                extraA = paths.size();
                paths.add(core);
            }
            if ((count + 1) * STRIDE > sites.length) {
                sites = Arrays.copyOf(sites, sites.length * 2);
            }
            int o = count * STRIDE;
            sites[o + TYPE] = type.ordinal();
            sites[o + X] = x;
            sites[o + Z] = z;
            sites[o + RADIUS] = radius;
            sites[o + LEVEL] = level;
            sites[o + HEADING] = heading;
            sites[o + EXTRA_A] = extraA;
            sites[o + EXTRA_B] = extraB;
            cores.add(core);
            count++;
            return true;
        }

        /** Why the last {@link #tryPlace} failed, or null if it succeeded. */
        Reject lastReject() {
            return lastReject;
        }

        int count() {
            return count;
        }

        double[] sites() {
            return Arrays.copyOf(sites, count * STRIDE);
        }

        double[][] paths() {
            return paths.toArray(new double[0][]);
        }

        Reject check(Type type, double x, double z, double radius, double minNorm, double maxNorm, double[] path) {
            if (bowl) {
                return Reject.BOWL_ARCHETYPE;
            }
            if (arch && touchesArchBand(x, z, radius, path)) {
                return Reject.ARCH_BAND;
            }
            if (shelf && touchesShelf(x, z, radius, path)) {
                return Reject.SHELF_ZONE;
            }
            double n = normDist(x, z);
            if (n < minNorm || n > maxNorm) {
                return Reject.NORM_RANGE;
            }
            if (type != Type.WATERFALL && maxCircleNorm(x, z, radius) > FOOTPRINT_MAX_NORM) {
                return Reject.OUTSIDE_FOOTPRINT;
            }
            double[] core = path != null ? path : new double[] {x, z};
            for (int i = 0; i < count; i++) {
                Type other = Type.of(sites[i * STRIDE + TYPE]);
                if (riverAndItsFall(type, other)) {
                    continue;
                }
                double need = radius + sites[i * STRIDE + RADIUS] + SITE_GAP;
                if (polylineGap(core, cores.get(i)) < need) {
                    return Reject.OVERLAP;
                }
            }
            return null;
        }

        /** A waterfall ledge sits on its river's mouth by design. */
        private static boolean riverAndItsFall(Type a, Type b) {
            return (a == Type.WATERFALL && b == Type.RIVER) || (a == Type.RIVER && b == Type.WATERFALL);
        }

        private double effectiveRadius(double dx, double dz) {
            return layout.baseRadius * IslandVolume.getShapeMod(layout.archetype, Math.atan2(dz, dx), phase1, phase2);
        }

        /**
         * {@link IslandSurface#baseTop} at the column nearest block point (x, z), or negative infinity off the
         * island body. Reads only noise, never column caches, so it is safe during a build.
         */
        double baseTopAt(double x, double z) {
            int bx = (int) Math.floor(x + 0.5);
            int bz = (int) Math.floor(z + 0.5);
            double wx = bx + IslandLayout.warpOffsetX(bx, bz);
            double wz = bz + IslandLayout.warpOffsetZ(bx, bz);
            double dx = wx - layout.centerX;
            double dz = wz - layout.centerZ;
            double dist = Math.sqrt(dx * dx + dz * dz);
            double angle = Math.atan2(dz, dx);
            double eff = layout.baseRadius * IslandVolume.getShapeMod(layout.archetype, angle, phase1, phase2);
            if (dist >= eff) {
                return Double.NEGATIVE_INFINITY;
            }
            double n = dist / eff;
            return IslandSurface.baseTop(layout, bx, bz, wx, wz, n, angle, Math.cos(n * (Math.PI / 2.0)));
        }

        /**
         * True when the noise river {@link IslandSurface#top} still carves on river islands comes within reach
         * blocks of column (x, z), sampled every 3 blocks with a wider threshold than the carve to cover the gaps.
         */
        boolean crossesNoiseRiver(int x, int z, double reach) {
            int a = layout.archetype;
            if (a == 1 || a == 4 || a == 5 || !IslandVolume.islandHasRiver(layout)) {
                return false;
            }
            for (double ox = -reach; ox <= reach; ox += 3.0) {
                for (double oz = -reach; oz <= reach; oz += 3.0) {
                    if (ox * ox + oz * oz > reach * reach) {
                        continue;
                    }
                    int bx = (int) Math.round(x + ox);
                    int bz = (int) Math.round(z + oz);
                    double wx = bx + IslandLayout.warpOffsetX(bx, bz);
                    double wz = bz + IslandLayout.warpOffsetZ(bx, bz);
                    if (normDist(wx, wz) >= 0.6) {
                        continue;
                    }
                    double n = Math.abs(CellularIslandDensityFunction.FastNoise.noise2D(wx * 0.012 + 500, wz * 0.012 + 500, 701));
                    if (n < 0.12) {
                        return true;
                    }
                }
            }
            return false;
        }

        double normDist(double x, double z) {
            double dx = x - layout.centerX;
            double dz = z - layout.centerZ;
            return Math.sqrt(dx * dx + dz * dz) / effectiveRadius(dx, dz);
        }

        /** Along any ray from the centre, the disc's farthest point is on its edge, so the edge bounds normDist. */
        private double maxCircleNorm(double x, double z, double radius) {
            double r = radius + CIRCLE_SLACK;
            double max = 0.0;
            // At least one sample per 2 blocks of edge, so wide sites cannot slip past a lobe between samples.
            int samples = Math.max(CIRCLE_SAMPLES, (int) Math.ceil(r * Math.PI));
            for (int i = 0; i < samples; i++) {
                double a = i * (Math.PI * 2.0 / samples);
                max = Math.max(max, normDist(x + Math.cos(a) * r, z + Math.sin(a) * r));
            }
            return max;
        }

        /** The disc's nearest point to the centre is on its edge, unless the disc covers the centre. */
        private boolean discInShelf(double x, double z, double radius) {
            double r = radius + CIRCLE_SLACK;
            double d = Math.hypot(x - layout.centerX, z - layout.centerZ);
            if (d <= r) {
                return true;
            }
            if (d - r >= SHELF_NORM * maxEffective) {
                return false;
            }
            for (int i = 0; i < CIRCLE_SAMPLES; i++) {
                double a = i * (Math.PI * 2.0 / CIRCLE_SAMPLES);
                if (normDist(x + Math.cos(a) * r, z + Math.sin(a) * r) < SHELF_NORM) {
                    return true;
                }
            }
            return false;
        }

        private boolean touchesShelf(double x, double z, double radius, double[] path) {
            if (path == null) {
                return discInShelf(x, z, radius);
            }
            return anyPathSample(path, radius, this::discInShelf);
        }

        /**
         * The arch band as a rectangle in heading coordinates: within {@link #ARCH_BAND_HALF_WIDTH} of the heading
         * line, over the arch's along span on either side of the centre, widened to cover every effective radius.
         */
        private boolean discInArchBand(double x, double z, double radius) {
            double dx = x - layout.centerX;
            double dz = z - layout.centerZ;
            double along = Math.abs(dx * headingX + dz * headingZ);
            double perp = Math.abs(-dx * headingZ + dz * headingX);
            double ga = Math.max(0.0, Math.max(archAlongMin - along, along - archAlongMax));
            double gp = Math.max(0.0, perp - ARCH_BAND_HALF_WIDTH);
            return ga * ga + gp * gp < radius * radius || (ga == 0.0 && gp == 0.0);
        }

        private boolean touchesArchBand(double x, double z, double radius, double[] path) {
            if (path == null) {
                return discInArchBand(x, z, radius);
            }
            // Samples are PATH_STEP apart, so pad by half a step to cover the gaps.
            return anyPathSample(path, radius + PATH_STEP * 0.5, this::discInArchBand);
        }

        private interface DiscTest {
            boolean test(double x, double z, double radius);
        }

        private static boolean anyPathSample(double[] path, double radius, DiscTest test) {
            if (path.length == 2) {
                return test.test(path[0], path[1], radius);
            }
            for (int i = 0; i + 3 < path.length; i += 2) {
                double len = Math.hypot(path[i + 2] - path[i], path[i + 3] - path[i + 1]);
                int steps = Math.max(1, (int) Math.ceil(len / PATH_STEP));
                for (int s = 0; s <= steps; s++) {
                    double f = s / (double) steps;
                    if (test.test(path[i] + (path[i + 2] - path[i]) * f, path[i + 1] + (path[i + 3] - path[i + 1]) * f, radius)) {
                        return true;
                    }
                }
            }
            return false;
        }
    }
}
