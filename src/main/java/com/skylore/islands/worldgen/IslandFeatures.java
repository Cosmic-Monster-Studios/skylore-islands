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

    /** Footprint packing: min x, min z, max x, max z (core bounds grown by the radius), radius, site offset. */
    static final int FOOTPRINT_STRIDE = 6;

    /** True for the types {@link #featureNear} reports: the ones you can't build or land on. */
    private static boolean isFootprintType(Type t) {
        return t == Type.SINKHOLE || t == Type.GORGE || t == Type.SPRING;
    }

    /** The SINKHOLE, GORGE and SPRING sites with their bounding boxes, so column queries skip the rest cheaply. */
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

    /** Task 5: 0 to 3 per land island. */
    private static void placePonds(Placer p, SplittableRandom rng) {
    }

    /** Task 9: 0 to 4 per land island. */
    private static void placeTors(Placer p, SplittableRandom rng) {
    }

    /** Task 11: derived from the RIVER sites that reach the rim. */
    private static void placeWaterfalls(Placer p, SplittableRandom rng) {
    }

    // ---- column queries -----------------------------------------------------------------------------------

    /** True on any SINKHOLE, GORGE or SPRING footprint, padded by {@link #FEATURE_COLUMN_PAD}. */
    public static boolean isFeatureColumn(int x, int z) {
        return featureNear(x, z, FEATURE_COLUMN_PAD);
    }

    /**
     * True when a SINKHOLE, GORGE or SPRING footprint comes within reach blocks of the column: for a thing of
     * radius R centred here, pass R plus any margin. Bounding boxes reject far sites before any path math.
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

        double normDist(double x, double z) {
            double dx = x - layout.centerX;
            double dz = z - layout.centerZ;
            return Math.sqrt(dx * dx + dz * dz) / effectiveRadius(dx, dz);
        }

        /** Along any ray from the centre, the disc's farthest point is on its edge, so the edge bounds normDist. */
        private double maxCircleNorm(double x, double z, double radius) {
            double r = radius + CIRCLE_SLACK;
            double max = 0.0;
            for (int i = 0; i < CIRCLE_SAMPLES; i++) {
                double a = i * (Math.PI * 2.0 / CIRCLE_SAMPLES);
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
