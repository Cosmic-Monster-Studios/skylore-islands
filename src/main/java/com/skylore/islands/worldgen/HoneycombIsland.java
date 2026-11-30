package com.skylore.islands.worldgen;

import com.skylore.islands.config.SkyloreConfig;
import com.skylore.islands.worldgen.density.CellularIslandDensityFunction.IslandLayout;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

import java.util.Arrays;

/**
 * Honeycomb islands: the body riddled with round tunnels, like a sponge. Tunnels join a few dozen pockets through the
 * body to one central chamber; a few dozen wide mouths open them on the sides and the underside, and a few rise through
 * the top, which otherwise keeps its ground. Tunnel walls are partly lined with honeycomb and a little honey, the outer
 * rock round each mouth carries an amber patch, bee nests sit in the side mouths and the chamber holds a cache.
 *
 * <p>Everything here is a pure function of the layout and the block position. The tunnels are capsules (segments with
 * a radius) in block space, worked out once per island ({@link Shape}); the terrain reads them per column through
 * {@link #tubesFor}, the paint through {@link #tubeColumn}. The nests, the cache and the lights are found once per
 * island from the terrain its chunks will have ({@link #nestSites}, {@link #chamberFloor}, {@link #lightSites}).
 */
public final class HoneycombIsland {
    /** Highest block a honeycomb island may reach. */
    private static final int CEILING = 304;

    /** Pockets besides the chamber: NODES_MIN on the smallest islands up to NODES_MIN + NODES_SPREAD on the largest. */
    private static final int NODES_MIN = 9;
    private static final int NODES_SPREAD = 14;
    private static final int NODES_FROM_RADIUS = 60;
    private static final double NODES_FULL_SPAN = 80.0;
    /** Pockets stand at least this far apart, centre to centre. */
    private static final double NODE_SPACING = 18.0;
    /** Pockets stand within this share of the outline out from the centre. */
    private static final double NODE_NORM = 0.7;
    /** A pocket's centre stands at least this far under the designed top. */
    private static final double NODE_UNDER_TOP = 17.0;
    /** A pocket's centre stands no deeper than this share of the belly under the altitude, nor NODE_MAX_DEPTH. */
    private static final double NODE_BELLY_SHARE = 0.5;
    private static final double NODE_MAX_DEPTH = 40.0;
    private static final int NODE_TRIES = 800;
    /** Pocket radius: POCKET_MIN or POCKET_MIN + 1. */
    private static final double POCKET_MIN = 5.0;

    /** The chamber: radius CHAMBER_MIN to CHAMBER_MIN + 2 across its floor, which is flat, its top block this over the altitude. */
    private static final int CHAMBER_MIN = 7;
    static final int CHAMBER_FLOOR_DY = 2;
    private static final double CHAMBER_DOME = 7.0;

    /**
     * Tunnel half-width across. Interpolated between corners 4 blocks apart across, a sloping tunnel any narrower comes
     * out under 5 blocks clear; its height is the rows' business (see {@link #VERTICAL}).
     */
    private static final double TUBE_RADIUS = 4.0;
    /** Mouth half-width across: MOUTH_MIN or MOUTH_MIN + 1. */
    private static final double MOUTH_MIN = 4.0;
    /** Mouths per island: MOUTHS_MIN to MOUTHS_MIN + MOUTHS_SPREAD - 1. */
    private static final int MOUTHS_MIN = 24;
    private static final int MOUTHS_SPREAD = 17;
    /** Mouths are tried this many times over their number, each kept only where it opens apart from the others. */
    private static final int MOUTH_TRIES = 64;
    /** A mouth heads out from its pocket within half this many radians either side of straight out from the middle. */
    private static final double MOUTH_SPREAD = 2.4;
    /** A side mouth falls this much per block outward, up to SIDE_FALL_MIN + SIDE_FALL_SPREAD. */
    private static final double SIDE_FALL_MIN = 0.15;
    private static final double SIDE_FALL_SPREAD = 0.45;
    /** A side mouth's roof stays this far under the designed top. */
    private static final double TOP_KEPT_ROCK = 2.0;
    /** A mouth opening through the belly keeps this far past its radius from any stalactite spire. */
    private static final double SPIRE_CLEAR = 3.0;
    /** Rock left between the openings of two mouths, at least. */
    private static final double MOUTH_GAP = 4.0;
    /** Underside mouths leave from pockets at least this far out (normDist), where the belly is thin. */
    private static final double UNDER_FROM_NORM = 0.4;
    /** Openings through the top: TOPS_MIN to TOPS_MIN + TOPS_SPREAD - 1. */
    private static final int TOPS_MIN = 2;
    private static final int TOPS_SPREAD = 3;
    /** A top opening runs this far past the designed surface. */
    private static final double PAST_SURFACE = 3.0;
    /**
     * A mouth runs this far past the designed surface: past the belly's detail noise, which can stand 5.5 blocks under
     * the designed belly, so no bump of it is left as a loose ring round the opening.
     */
    static final double MOUTH_PAST_SURFACE = IslandVolume.DETAIL_NOISE + 4.0;
    private static final int MAX_MOUTH_LENGTH = 200;
    /** The amber patch round a mouth: PATCH_MIN to PATCH_MIN + 3 blocks from where it opens. */
    private static final double PATCH_MIN = 6.0;

    /**
     * Carve softness in blocks per unit of density. The carve matters only within CARVE_REACH blocks of a tunnel's
     * wall: past it the carve is over every body density.
     */
    private static final double SOFT = 4.0;
    private static final double CARVE_REACH = 5.0;
    /** Rock thinner than about this many blocks between two tunnels opens up (see {@link Tubes#carveAt}). */
    private static final double MERGE = 4.0;
    /** The chamber's floor and roof softness, as a geode chamber's: the floor lands on its designed block. */
    private static final double FLOOR_SOFT = 16.0;
    private static final double ROOF_SOFT = 8.0;
    /** Tunnels and the chamber's walls up to this far into the rock carry the lining. */
    private static final double LINING = 2.0;
    /** Lining shares out of 100: honey blocks, then honeycomb blocks; the rest is left bare. */
    private static final int HONEY_SHARE = 5;
    private static final int HONEYCOMB_SHARE = 45;
    /** Patch shares out of 100: honeycomb blocks, yellow and orange terracotta; the rest is left as it is. */
    private static final int PATCH_HONEYCOMB = 40;
    private static final int PATCH_YELLOW = 15;
    private static final int PATCH_ORANGE = 15;
    /** The flood for the lights takes open blocks this far past a tunnel's or the chamber's designed wall. */
    private static final double LIGHT_REACH = 6.0;
    /**
     * Heights count at this share of a block in a tunnel's distance from its axis, so its section is an upright
     * ellipse. Density corners are 8 blocks apart up, and between two rows the section narrows linearly from the row
     * its axis is on; at this share it is still 5 blocks wide 3 blocks over and under its axis, 6 clear in all.
     */
    static final double VERTICAL = 0.6;
    /** Segments are listed per square of this many blocks across. */
    private static final int BUCKET = 16;

    /** What a segment is. */
    static final int TUNNEL = 0;
    static final int SIDE_MOUTH = 1;
    static final int UNDER_MOUTH = 2;
    static final int TOP_OPENING = 3;
    static final int POCKET = 4;

    private static final long LINING_SALT = 0x6A09E667F3BCC909L;
    private static final long PATCH_SALT = 0xBB67AE8584CAA73CL;

    private HoneycombIsland() {
    }

    // ---- shape -----------------------------------------------------------------------------------------------

    /** What the island's tunnels depend on, worked out once per island. Never written after, but for its decor. */
    static final class Shape {
        final int altitude;
        /** The chamber: centre column, floor's top block, radius. */
        final int chamberX;
        final int chamberZ;
        final int floorY;
        final double chamberR;
        /** Pocket centres, the chamber's first (a few blocks over its floor). */
        final int[] nodeX;
        final int[] nodeY;
        final int[] nodeZ;
        /** Tunnel links between pockets as index pairs. */
        final int[] links;
        /** Segments: ends a and b, radius, kind; for mouths the point where the designed surface is crossed and the patch's radius. */
        final double[] ax;
        final double[] ay;
        final double[] az;
        final double[] bx;
        final double[] by;
        final double[] bz;
        final double[] radius;
        final int[] kind;
        final double[] ex;
        final double[] ey;
        final double[] ez;
        final double[] patch;
        final int count;
        /** Bounds of every block a segment or the chamber carves, inclusive. */
        int minX = Integer.MAX_VALUE;
        int minY = Integer.MAX_VALUE;
        int minZ = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE;
        int maxY = Integer.MIN_VALUE;
        int maxZ = Integer.MIN_VALUE;
        /** Segment indices per BUCKET square that may reach a column of it. */
        private final int bucketX0;
        private final int bucketZ0;
        private final int bucketsX;
        private final int bucketsZ;
        private final int[][] buckets;
        /** The nests, the cache and the lights, found once from the terrain; null until asked. */
        volatile Decor decor;

        Shape(IslandLayout l) {
            altitude = l.altitude;
            long[] c = com.skylore.islands.worldgen.IslandLayout.unwarp(l.centerX, l.centerZ);
            chamberX = (int) c[0];
            chamberZ = (int) c[1];
            floorY = l.altitude + CHAMBER_FLOOR_DY;
            long h = mix(l.cellHash ^ 0x510E527FADE682D1L);
            chamberR = CHAMBER_MIN + Math.floorMod(h, 3L);

            // Pockets: hashed points in the body, apart from each other, under the top and over the belly.
            double t = Math.max(0.0, Math.min(1.0, (l.baseRadius - NODES_FROM_RADIUS) / NODES_FULL_SPAN));
            int want = 1 + NODES_MIN + (int) Math.round(NODES_SPREAD * t);
            int[] px = new int[want];
            int[] py = new int[want];
            int[] pz = new int[want];
            px[0] = chamberX;
            py[0] = floorY + 4;
            pz[0] = chamberZ;
            int nodes = 1;
            long r = mix(h ^ 0x9B05688C2B3E6C1FL);
            for (int tries = 0; tries < NODE_TRIES && nodes < want; tries++) {
                r = r * 6364136223846793005L + 1442695040888963407L;
                double angle = ((r >>> 16) & 0xFFFF) * (2.0 * Math.PI / 65536.0);
                double dist = Math.sqrt(((r >>> 32) & 0xFFFF) / 65536.0) * NODE_NORM * Volcano.effectiveRadius(l, angle);
                long[] b = com.skylore.islands.worldgen.IslandLayout.unwarp(l.centerX + dist * Math.cos(angle),
                        l.centerZ + dist * Math.sin(angle));
                // On the terrain's corner columns and rows, so a level tunnel between two pockets runs along them.
                int x = Math.floorDiv((int) b[0] + 2, 4) * 4;
                int z = Math.floorDiv((int) b[1] + 2, 4) * 4;
                double[] body = designedBody(l, x, z);
                if (body == null || body[0] > NODE_NORM + 0.05) {
                    continue;
                }
                double high = body[1] - NODE_UNDER_TOP;
                double low = -Math.min(NODE_BELLY_SHARE * body[2], NODE_MAX_DEPTH);
                int lowRow = (int) Math.ceil((l.altitude + low) / 8.0);
                int highRow = (int) Math.floor((l.altitude + high) / 8.0);
                if (highRow < lowRow) {
                    continue;
                }
                int y = 8 * (lowRow + (int) Math.floorMod(r >>> 48, (long) (highRow - lowRow + 1)));
                boolean apart = true;
                for (int i = 0; i < nodes && apart; i++) {
                    double dx = px[i] - x;
                    double dy = py[i] - y;
                    double dz = pz[i] - z;
                    apart = dx * dx + dy * dy + dz * dz >= NODE_SPACING * NODE_SPACING;
                }
                if (apart) {
                    px[nodes] = x;
                    py[nodes] = y;
                    pz[nodes] = z;
                    nodes++;
                }
            }
            nodeX = Arrays.copyOf(px, nodes);
            nodeY = Arrays.copyOf(py, nodes);
            nodeZ = Arrays.copyOf(pz, nodes);
            links = linksOf(nodeX, nodeY, nodeZ);

            Segments s = new Segments();
            // Tunnels; one into the chamber ends at a door in its wall, its floor a block over the chamber's.
            for (int i = 0; i < links.length; i += 2) {
                int a = links[i];
                int b = links[i + 1];
                double rad = TUBE_RADIUS;
                double[] pa = endOf(a, b, rad);
                double[] pb = endOf(b, a, rad);
                s.add(pa[0], pa[1], pa[2], pb[0], pb[1], pb[2], rad, TUNNEL);
            }
            for (int i = 1; i < nodes; i++) {
                double rad = POCKET_MIN + (mix(h ^ i * 0x632BE59BD9B4E019L) & 1);
                s.add(nodeX[i], nodeY[i], nodeZ[i], nodeX[i], nodeY[i], nodeZ[i], rad, POCKET);
            }

            // Mouths from the outer pockets, outward level with the pocket or down through the underside.
            Integer[] outer = new Integer[nodes - 1];
            double[] norm = new double[nodes];
            for (int i = 1; i < nodes; i++) {
                outer[i - 1] = i;
                double[] body = designedBody(l, nodeX[i], nodeZ[i]);
                norm[i] = body == null ? 1.0 : body[0];
            }
            Arrays.sort(outer, (p, q) -> Double.compare(norm[q], norm[p]));
            int sources = outer.length;
            long m = mix(h ^ 0x1F83D9ABFB41BD6BL);
            int mouths = MOUTHS_MIN + (int) Math.floorMod(m, (long) MOUTHS_SPREAD);
            for (int k = 0, made = 0; k < mouths * MOUTH_TRIES && made < mouths && outer.length > 0; k++) {
                m = m * 6364136223846793005L + 1442695040888963407L;
                int i = outer[k % sources];
                double out = Math.atan2(nodeZ[i] - chamberZ, nodeX[i] - chamberX);
                double heading = out + (((m >>> 20) & 0xFFFF) / 65536.0 - 0.5) * MOUTH_SPREAD;
                boolean under = k % 3 == 2 && norm[i] >= UNDER_FROM_NORM;
                double dx = Math.cos(heading);
                double dz = Math.sin(heading);
                double rad = MOUTH_MIN + Math.floorMod(m >>> 40, 2L);
                // A side mouth falls gently outward, so it opens through the side or the belly, not along the top.
                double fall = SIDE_FALL_MIN + ((m >>> 44) & 0xFF) / 255.0 * SIDE_FALL_SPREAD;
                double flat = 1.0 / Math.sqrt(1.0 + fall * fall);
                dx *= flat;
                dz *= flat;
                double dy = -fall * flat;
                if (under) {
                    dx = Math.cos(heading);
                    dz = Math.sin(heading);
                    double lean = ((m >>> 52) & 0xFF) / 255.0 * 0.6;
                    double len = Math.sqrt(1.0 + lean * lean);
                    dx *= lean / len;
                    dz *= lean / len;
                    dy = -1.0 / len;
                }
                double exit = exitAlong(l, nodeX[i], nodeY[i], nodeZ[i], dx, dy, dz);
                if (exit < 0.0) {
                    continue;
                }
                if (!under && !underTheTop(l, nodeX[i], nodeY[i], nodeZ[i], dx, dy, dz, exit, rad)) {
                    continue;
                }
                double ox = nodeX[i] + dx * exit;
                double oy = nodeY[i] + dy * exit;
                double oz = nodeZ[i] + dz * exit;
                if (!apartFromMouths(s, ox, oy, oz, rad) || oy < l.altitude && nearSpire(l, ox, oz, rad + SPIRE_CLEAR)) {
                    continue;
                }
                double end = exit + MOUTH_PAST_SURFACE;
                int at = s.add(nodeX[i], nodeY[i], nodeZ[i], nodeX[i] + dx * end, nodeY[i] + dy * end, nodeZ[i] + dz * end,
                        rad, under ? UNDER_MOUTH : SIDE_MOUTH);
                s.exit(at, ox, oy, oz, PATCH_MIN + Math.floorMod(m >>> 56, 4L));
                made++;
            }

            // Openings straight up through the top from the highest pockets.
            Integer[] high = new Integer[nodes - 1];
            for (int i = 1; i < nodes; i++) {
                high[i - 1] = i;
            }
            Arrays.sort(high, (p, q) -> Integer.compare(nodeY[q], nodeY[p]));
            int tops = Math.min(high.length, TOPS_MIN + (int) Math.floorMod(mix(h ^ 0x5BE0CD19137E2179L), (long) TOPS_SPREAD));
            for (int k = 0; k < tops; k++) {
                int i = high[k];
                double exit = exitAlong(l, nodeX[i], nodeY[i], nodeZ[i], 0.0, 1.0, 0.0);
                if (exit < 0.0) {
                    continue;
                }
                double rad = TUBE_RADIUS;
                s.add(nodeX[i], nodeY[i], nodeZ[i], nodeX[i], nodeY[i] + exit + PAST_SURFACE, nodeZ[i], rad, TOP_OPENING);
            }

            count = s.n;
            ax = Arrays.copyOf(s.ax, count);
            ay = Arrays.copyOf(s.ay, count);
            az = Arrays.copyOf(s.az, count);
            bx = Arrays.copyOf(s.bx, count);
            by = Arrays.copyOf(s.by, count);
            bz = Arrays.copyOf(s.bz, count);
            radius = Arrays.copyOf(s.radius, count);
            kind = Arrays.copyOf(s.kind, count);
            ex = Arrays.copyOf(s.ex, count);
            ey = Arrays.copyOf(s.ey, count);
            ez = Arrays.copyOf(s.ez, count);
            patch = Arrays.copyOf(s.patch, count);

            for (int i = 0; i < count; i++) {
                double up = radius[i] / VERTICAL;
                grow(Math.min(ax[i], bx[i]) - radius[i], Math.min(ay[i], by[i]) - up, Math.min(az[i], bz[i]) - radius[i]);
                grow(Math.max(ax[i], bx[i]) + radius[i], Math.max(ay[i], by[i]) + up, Math.max(az[i], bz[i]) + radius[i]);
            }
            grow(chamberX - chamberR, floorY, chamberZ - chamberR);
            grow(chamberX + chamberR, roofY(0.0), chamberZ + chamberR);

            // Buckets cover everything a segment's carve, lining or patch reaches, and the chamber's.
            double pad = Math.max(MOUTH_MIN + 2.0 + CARVE_REACH, PATCH_MIN + 3.0) + 1.0;
            bucketX0 = Math.floorDiv(minX - (int) pad, BUCKET);
            bucketZ0 = Math.floorDiv(minZ - (int) pad, BUCKET);
            bucketsX = Math.floorDiv(maxX + (int) pad, BUCKET) - bucketX0 + 1;
            bucketsZ = Math.floorDiv(maxZ + (int) pad, BUCKET) - bucketZ0 + 1;
            int[][] lists = new int[bucketsX * bucketsZ][];
            int[] sizes = new int[bucketsX * bucketsZ];
            for (int i = 0; i < count; i++) {
                double reach = Math.max(radius[i] + CARVE_REACH, kind[i] == SIDE_MOUTH || kind[i] == UNDER_MOUTH ? patch[i] : 0.0)
                        + 1.0;
                int x0 = Math.floorDiv((int) Math.floor(Math.min(ax[i], bx[i]) - reach), BUCKET) - bucketX0;
                int x1 = Math.floorDiv((int) Math.ceil(Math.max(ax[i], bx[i]) + reach), BUCKET) - bucketX0;
                int z0 = Math.floorDiv((int) Math.floor(Math.min(az[i], bz[i]) - reach), BUCKET) - bucketZ0;
                int z1 = Math.floorDiv((int) Math.ceil(Math.max(az[i], bz[i]) + reach), BUCKET) - bucketZ0;
                for (int bxi = Math.max(0, x0); bxi <= Math.min(bucketsX - 1, x1); bxi++) {
                    for (int bzi = Math.max(0, z0); bzi <= Math.min(bucketsZ - 1, z1); bzi++) {
                        int o = bxi * bucketsZ + bzi;
                        if (lists[o] == null) {
                            lists[o] = new int[4];
                        } else if (sizes[o] == lists[o].length) {
                            lists[o] = Arrays.copyOf(lists[o], sizes[o] * 2);
                        }
                        lists[o][sizes[o]++] = i;
                    }
                }
            }
            buckets = new int[lists.length][];
            for (int o = 0; o < lists.length; o++) {
                buckets[o] = lists[o] == null ? NONE : Arrays.copyOf(lists[o], sizes[o]);
            }
        }

        private void grow(double x, double y, double z) {
            minX = Math.min(minX, (int) Math.floor(x));
            minY = Math.min(minY, (int) Math.floor(y));
            minZ = Math.min(minZ, (int) Math.floor(z));
            maxX = Math.max(maxX, (int) Math.ceil(x));
            maxY = Math.max(maxY, (int) Math.ceil(y));
            maxZ = Math.max(maxZ, (int) Math.ceil(z));
        }

        /**
         * The end at pocket {@code a} of the tunnel from {@code a} to {@code b}, radius {@code rad}: the pocket's centre,
         * or for the chamber a door in its wall towards {@code b}, the tunnel's floor a block over the chamber's.
         */
        private double[] endOf(int a, int b, double rad) {
            if (a != 0) {
                return new double[] {nodeX[a], nodeY[a], nodeZ[a]};
            }
            double dx = nodeX[b] - chamberX;
            double dz = nodeZ[b] - chamberZ;
            double len = Math.max(1e-6, Math.sqrt(dx * dx + dz * dz));
            return new double[] {chamberX + dx / len * chamberR, floorY + rad / VERTICAL + 1.0, chamberZ + dz / len * chamberR};
        }

        /** The segments that may reach block column (x, z). */
        int[] near(int x, int z) {
            int i = Math.floorDiv(x, BUCKET) - bucketX0;
            int k = Math.floorDiv(z, BUCKET) - bucketZ0;
            return i < 0 || k < 0 || i >= bucketsX || k >= bucketsZ ? NONE : buckets[i * bucketsZ + k];
        }

        /**
         * The chamber roof's y at {@code h} blocks from its middle: a dome over a flat floor, CHAMBER_DOME over the
         * radius high in the middle. A row of density corners up to 8.5 blocks over the floor is then well under the
         * roof, so the floor's ramp is the carve at both rows round the floor and the floor lands on its block.
         */
        double roofY(double h) {
            double f = h / (chamberR + 3.0);
            return floorY + (chamberR + CHAMBER_DOME) * Math.sqrt(Math.max(0.0, 1.0 - f * f));
        }

        /**
         * Blocks from (x, y, z) to segment {@code i}'s axis, heights counted at VERTICAL of a block: a tunnel is taller
         * than it is wide, so it stays open wherever its axis falls between two rows of density corners.
         */
        double axisDistance(int i, double x, double y, double z) {
            return HoneycombIsland.axisDistance(ax[i], ay[i], az[i], bx[i], by[i], bz[i], x, y, z);
        }

        /** Horizontal blocks from column (x, z) to segment {@code i}'s axis as seen from above. */
        double columnDistance(int i, double x, double z) {
            double ux = bx[i] - ax[i];
            double uz = bz[i] - az[i];
            double len2 = ux * ux + uz * uz;
            double t = len2 <= 0.0 ? 0.0 : ((x - ax[i]) * ux + (z - az[i]) * uz) / len2;
            t = Math.max(0.0, Math.min(1.0, t));
            double dx = x - ax[i] - t * ux;
            double dz = z - az[i] - t * uz;
            return Math.sqrt(dx * dx + dz * dz);
        }

        /** Signed blocks out of the chamber at (x, y, z), negative inside: past its wall, under its floor or over its roof. */
        double chamberDistance(double x, double y, double z) {
            double hz = Math.hypot(x - chamberX, z - chamberZ);
            return Math.max(hz - chamberR, Math.max(floorY + 0.5 - y, y - roofY(hz)));
        }

        /** The chamber's carve at (x, y, z), as a geode chamber's: wall, floor and roof each at their own softness. */
        double chamberCarve(double x, double y, double z) {
            double hz = Math.hypot(x - chamberX, z - chamberZ);
            return Math.max((hz - chamberR) / SOFT, Math.max((floorY + 0.5 - y) / FLOOR_SOFT, (y - roofY(hz)) / ROOF_SOFT));
        }

        /** True when (x, y, z) is within {@code pad} blocks past a tunnel's or the chamber's designed wall. */
        boolean reaches(int x, int y, int z, double pad) {
            if (chamberDistance(x, y, z) <= pad) {
                return true;
            }
            for (int i : near(x, z)) {
                if (axisDistance(i, x, y, z) <= radius[i] + pad) {
                    return true;
                }
            }
            return false;
        }

        /** Signed blocks from (x, y, z) to the nearest tunnel's or the chamber's designed wall (negative inside). */
        double wallDistance(int[] segments, int n, boolean chamber, int x, int y, int z) {
            double wall = chamber ? chamberDistance(x, y, z) : Double.POSITIVE_INFINITY;
            for (int k = 0; k < n; k++) {
                int i = segments[k];
                wall = Math.min(wall, axisDistance(i, x, y, z) - radius[i]);
            }
            return wall;
        }
    }

    private static final int[] NONE = new int[0];

    /**
     * Blocks from (x, y, z) to the axis from (ax, ay, az) to (bx, by, bz), heights counted at VERTICAL of a block: a
     * tunnel is taller than it is wide, so it stays open wherever its axis falls between two rows of density corners.
     */
    static double axisDistance(double ax, double ay, double az, double bx, double by, double bz, double x,
            double y, double z) {
        double ux = bx - ax;
        double uy = (by - ay) * VERTICAL;
        double uz = bz - az;
        double py = (y - ay) * VERTICAL;
        double len2 = ux * ux + uy * uy + uz * uz;
        double t = len2 <= 0.0 ? 0.0 : ((x - ax) * ux + py * uy + (z - az) * uz) / len2;
        t = Math.max(0.0, Math.min(1.0, t));
        double dx = x - ax - t * ux;
        double dy = py - t * uy;
        double dz = z - az - t * uz;
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    /**
     * True when a mouth of radius {@code rad} opening at (x, y, z) leaves MOUTH_GAP blocks of rock between its opening
     * and every other mouth's: each is an opening of its own.
     */
    private static boolean apartFromMouths(Segments s, double x, double y, double z, double rad) {
        for (int i = 0; i < s.n; i++) {
            if (s.kind[i] != SIDE_MOUTH && s.kind[i] != UNDER_MOUTH) {
                continue;
            }
            double dx = x - s.ex[i];
            double dy = (y - s.ey[i]) * VERTICAL;
            double dz = z - s.ez[i];
            double apart = rad + s.radius[i] + MOUTH_GAP;
            if (dx * dx + dy * dy + dz * dz < apart * apart) {
                return false;
            }
        }
        return true;
    }

    /** A growing list of segments while the shape is built. */
    private static final class Segments {
        double[] ax = new double[64];
        double[] ay = new double[64];
        double[] az = new double[64];
        double[] bx = new double[64];
        double[] by = new double[64];
        double[] bz = new double[64];
        double[] radius = new double[64];
        int[] kind = new int[64];
        double[] ex = new double[64];
        double[] ey = new double[64];
        double[] ez = new double[64];
        double[] patch = new double[64];
        int n;

        int add(double x0, double y0, double z0, double x1, double y1, double z1, double r, int k) {
            if (n == ax.length) {
                int size = n * 2;
                ax = Arrays.copyOf(ax, size);
                ay = Arrays.copyOf(ay, size);
                az = Arrays.copyOf(az, size);
                bx = Arrays.copyOf(bx, size);
                by = Arrays.copyOf(by, size);
                bz = Arrays.copyOf(bz, size);
                radius = Arrays.copyOf(radius, size);
                kind = Arrays.copyOf(kind, size);
                ex = Arrays.copyOf(ex, size);
                ey = Arrays.copyOf(ey, size);
                ez = Arrays.copyOf(ez, size);
                patch = Arrays.copyOf(patch, size);
            }
            ax[n] = x0;
            ay[n] = y0;
            az[n] = z0;
            bx[n] = x1;
            by[n] = y1;
            bz[n] = z1;
            radius[n] = r;
            kind[n] = k;
            return n++;
        }

        void exit(int i, double x, double y, double z, double p) {
            ex[i] = x;
            ey[i] = y;
            ez[i] = z;
            patch[i] = p;
        }
    }

    /**
     * The tunnel links between pockets as index pairs: each pocket to its two nearest, then the nearest pairs joining
     * what is still apart, so every pocket reaches the chamber.
     */
    private static int[] linksOf(int[] x, int[] y, int[] z) {
        int n = x.length;
        boolean[][] linked = new boolean[n][n];
        int[] parent = new int[n];
        for (int i = 0; i < n; i++) {
            parent[i] = i;
        }
        int[] out = new int[4 * n];
        int count = 0;
        for (int i = 0; i < n; i++) {
            int first = -1;
            int second = -1;
            for (int j = 0; j < n; j++) {
                if (j == i) {
                    continue;
                }
                if (first < 0 || dist2(x, y, z, i, j) < dist2(x, y, z, i, first)) {
                    second = first;
                    first = j;
                } else if (second < 0 || dist2(x, y, z, i, j) < dist2(x, y, z, i, second)) {
                    second = j;
                }
            }
            for (int j : new int[] {first, second}) {
                if (j >= 0 && !linked[i][j]) {
                    linked[i][j] = linked[j][i] = true;
                    out[count++] = Math.min(i, j);
                    out[count++] = Math.max(i, j);
                    union(parent, i, j);
                }
            }
        }
        // The nearest pairs in order, each joining two groups still apart.
        long[] pairs = new long[n * (n - 1) / 2];
        int p = 0;
        for (int i = 0; i < n; i++) {
            for (int j = i + 1; j < n; j++) {
                pairs[p++] = dist2(x, y, z, i, j) << 20 | (long) i << 10 | j;
            }
        }
        Arrays.sort(pairs);
        for (long pair : pairs) {
            int i = (int) (pair >>> 10 & 1023);
            int j = (int) (pair & 1023);
            if (find(parent, i) != find(parent, j)) {
                union(parent, i, j);
                if (count == out.length) {
                    out = Arrays.copyOf(out, count * 2);
                }
                out[count++] = i;
                out[count++] = j;
            }
        }
        return Arrays.copyOf(out, count);
    }

    private static long dist2(int[] x, int[] y, int[] z, int i, int j) {
        long dx = x[i] - x[j];
        long dy = y[i] - y[j];
        long dz = z[i] - z[j];
        return dx * dx + dy * dy + dz * dz;
    }

    private static int find(int[] parent, int i) {
        while (parent[i] != i) {
            parent[i] = parent[parent[i]];
            i = parent[i];
        }
        return i;
    }

    private static void union(int[] parent, int i, int j) {
        parent[find(parent, i)] = find(parent, j);
    }

    /**
     * The designed body at block column (x, z): {normDist, top thickness, belly depth under the altitude}, or null off
     * the body.
     */
    static double[] designedBody(IslandLayout l, int x, int z) {
        double wx = x + com.skylore.islands.worldgen.IslandLayout.warpOffsetX(x, z);
        double wz = z + com.skylore.islands.worldgen.IslandLayout.warpOffsetZ(x, z);
        double dx = wx - l.centerX;
        double dz = wz - l.centerZ;
        double angle = Math.atan2(dz, dx);
        double n = Math.hypot(dx, dz) / Volcano.effectiveRadius(l, angle);
        if (n >= 1.0) {
            return null;
        }
        double smoothHoriz = Math.cos(n * (Math.PI / 2.0));
        double top = IslandSurface.baseTop(l, x, z, wx, wz, n, angle, smoothHoriz);
        double belly = IslandVolume.bottomBase(l, smoothHoriz, IslandVolume.surfaceNoise2D(x, z));
        if (com.skylore.islands.worldgen.IslandLayout.isLargeLand(l)) {
            belly += IslandVolume.spireDepth(x, z, smoothHoriz, belly);
        }
        return new double[] {n, top, belly};
    }

    /**
     * True when a side mouth of radius {@code rad} from (x, y, z) along (dx, dy, dz) opens through the side or the
     * belly at {@code exit} blocks, its roof staying TOP_KEPT_ROCK under the designed top all the way: it cuts no
     * trench along the top, and leaves no thin lip of rim over its opening to break off.
     */
    static boolean underTheTop(IslandLayout l, double x, double y, double z, double dx, double dy, double dz,
            double exit, double rad) {
        return underTheTop(l, x, y, z, dx, dy, dz, exit, rad, TOP_KEPT_ROCK);
    }

    /** {@link #underTheTop} with the roof kept {@code kept} blocks under the designed top. */
    static boolean underTheTop(IslandLayout l, double x, double y, double z, double dx, double dy, double dz,
            double exit, double rad, double kept) {
        double roof = rad / VERTICAL + kept;
        for (int k = 0; k <= exit; k++) {
            double[] body = designedBody(l, (int) Math.round(x + dx * k), (int) Math.round(z + dz * k));
            if (body == null) {
                return true;
            }
            double py = y + dy * k - l.altitude;
            if (py + roof > body[1]) {
                return false;
            }
        }
        return true;
    }

    /**
     * True when a stalactite spire hangs under the belly within {@code reach} blocks of column (x, z): a mouth opening
     * through the belly there would cut the spire loose.
     */
    static boolean nearSpire(IslandLayout l, double x, double z, double reach) {
        if (!com.skylore.islands.worldgen.IslandLayout.isLargeLand(l)) {
            return false;
        }
        for (double dx = -reach; dx <= reach; dx += 2.0) {
            for (double dz = -reach; dz <= reach; dz += 2.0) {
                if (dx * dx + dz * dz <= reach * reach
                        && IslandVolume.spireDepth((int) Math.round(x + dx), (int) Math.round(z + dz), 1.0, 0.0) > 0.0) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * Blocks along unit direction (dx, dy, dz) from (x, y, z) to where the designed body ends (off the outline, over
     * the top or under the belly), -1 when it doesn't within MAX_MOUTH_LENGTH.
     */
    static double exitAlong(IslandLayout l, double x, double y, double z, double dx, double dy, double dz) {
        for (int k = 1; k <= MAX_MOUTH_LENGTH; k++) {
            int px = (int) Math.round(x + dx * k);
            int pz = (int) Math.round(z + dz * k);
            double py = y + dy * k - l.altitude;
            double[] body = designedBody(l, px, pz);
            if (body == null || py > body[1] || py < -body[2]) {
                return k;
            }
        }
        return -1.0;
    }

    private static long mix(long h) {
        h *= 0xC2B2AE3D27D4EB4FL;
        h ^= h >>> 33;
        h *= 0xFF51AFD7ED558CCDL;
        return h ^ h >>> 33;
    }

    private static final SharedIslandBuilds<Shape> SHARED = new SharedIslandBuilds<>(Shape::new);

    /** The island's shape, worked out once for every thread and kept on the layout. */
    static Shape shape(IslandLayout l) {
        if (l.typeShape instanceof Shape s) {
            return s;
        }
        Shape s = SHARED.get(l);
        l.typeShape = s;
        return s;
    }

    // ---- terrain ---------------------------------------------------------------------------------------------

    /**
     * Top thickness of a honeycomb island at block column (x, z): the plain top with plain steps, under the world top.
     */
    static double top(IslandLayout l, double smoothHoriz, double macroNoise, double topSurfaceNoise, int x, int z) {
        return Math.min(SpireIsland.plainTop(l, smoothHoriz, macroNoise, topSurfaceNoise, x, z), CEILING - l.altitude);
    }

    /**
     * The tunnels in one column: the segments (and the chamber) whose carve reaches it. The carve is the lowest over
     * them of (distance to the axis - radius) / SOFT, the chamber's as a geode chamber's, never under -1.
     */
    public static final class Tubes extends GeodeIsland.Chamber {
        private final Shape s;
        private final int x;
        private final int z;
        private final int[] segments;
        private final int n;
        private final boolean chamber;

        private Tubes(Shape s, int x, int z, int[] segments, int n, boolean chamber) {
            this.s = s;
            this.x = x;
            this.z = z;
            this.segments = segments;
            this.n = n;
            this.chamber = chamber;
            carveHoriz = Double.POSITIVE_INFINITY;
            crackHoriz = Double.POSITIVE_INFINITY;
            crackFloorDy = Double.NEGATIVE_INFINITY;
            double low = Double.POSITIVE_INFINITY;
            double high = Double.NEGATIVE_INFINITY;
            for (int k = 0; k < n; k++) {
                int i = segments[k];
                double reach = (s.radius[i] + CARVE_REACH) / VERTICAL;
                low = Math.min(low, Math.min(s.ay[i], s.by[i]) - reach);
                high = Math.max(high, Math.max(s.ay[i], s.by[i]) + reach);
            }
            if (chamber) {
                low = Math.min(low, s.floorY - 1.2 * FLOOR_SOFT - 1.0);
                high = Math.max(high, s.roofY(0.0) + 1.2 * ROOF_SOFT + 1.0);
            }
            reachBottomDy = low - s.altitude;
            reachTopDy = high - s.altitude;
        }

        /**
         * The lowest of the tunnels' and the chamber's carves, blended where two come within MERGE blocks of each
         * other: a wall between them thinner than that opens up rather than standing as a thin rib, which the
         * interpolation would leave broken into loose crumbs.
         */
        @Override
        public double carveAt(double dy) {
            double y = s.altitude + dy;
            double best = chamber ? s.chamberCarve(x, y, z) : Double.POSITIVE_INFINITY;
            for (int k = 0; k < n; k++) {
                int i = segments[k];
                best = blend(best, (s.axisDistance(i, x, y, z) - s.radius[i]) / SOFT);
            }
            return Math.max(-1.0, best);
        }

        /**
         * The body's density with the tunnels cut in, blended as the tunnels are among themselves: a skin of rock thinner
         * than about MERGE blocks between a tunnel and the island's own surface opens up too, rather than leaving a
         * corner barely over zero among carved ones as a loose crumb.
         */
        @Override
        public double cut(double body, double dy) {
            return blend(body, carveAt(dy));
        }
    }

    /** Carves within this much (in density) of each other blend, MERGE blocks of wall at the carve's softness. */
    private static final double BLEND = MERGE / SOFT;

    /** The lower of two carves, lowered further where they are within BLEND of each other (a smooth minimum). */
    static double blend(double a, double b) {
        double h = Math.max(BLEND - Math.abs(a - b), 0.0) / BLEND;
        return Math.min(a, b) - h * h * BLEND * 0.25;
    }

    /** The tunnels whose carve reaches body column (x, z) of {@code l}, or null for a column they leave whole. */
    static Tubes tubesFor(IslandLayout l, int x, int z) {
        Shape s = shape(l);
        int[] near = s.near(x, z);
        int[] mine = null;
        int n = 0;
        for (int i : near) {
            if (s.columnDistance(i, x, z) <= s.radius[i] + CARVE_REACH) {
                if (mine == null) {
                    mine = new int[near.length];
                }
                mine[n++] = i;
            }
        }
        boolean chamber = Math.hypot(x - s.chamberX, z - s.chamberZ) <= s.chamberR + 1.2 * SOFT;
        return n == 0 && !chamber ? null : new Tubes(s, x, z, mine == null ? NONE : mine, n, chamber);
    }

    // ---- paint -----------------------------------------------------------------------------------------------

    /**
     * One block column of a honeycomb island near a tunnel, the chamber or a mouth, with what its paint depends on
     * worked out once: the lining on the walls, the amber patch round the mouths.
     */
    public static final class Column {
        private final IslandLayout l;
        private final Shape s;
        private int[] lining = NONE;
        private int liningCount;
        private boolean chamber;
        private int[] patches = NONE;
        private int patchCount;
        private int bottomY = Integer.MAX_VALUE;
        private int topY = Integer.MIN_VALUE;

        private Column(IslandLayout l, Shape s) {
            this.l = l;
            this.s = s;
        }

        /** The lowest y the paint may change in the column. */
        public int bottomY() {
            return bottomY;
        }

        /** The highest y the paint may change in the column. */
        public int topY() {
            return topY;
        }

        /**
         * The block for ground at (x, y, z), or null to leave it: within LINING of a tunnel's or the chamber's wall the
         * lining (honeycomb, a little honey, or bare), elsewhere within a mouth's patch the amber patch.
         */
        public BlockState blockAt(int x, int y, int z) {
            if (s.wallDistance(lining, liningCount, chamber, x, y, z) <= LINING) {
                int roll = (int) Math.floorMod(WallOres.hash(l.cellHash ^ LINING_SALT, x, y, z), 100L);
                return roll < HONEY_SHARE ? Blocks.HONEY_BLOCK.defaultBlockState()
                        : roll < HONEY_SHARE + HONEYCOMB_SHARE ? Blocks.HONEYCOMB_BLOCK.defaultBlockState() : null;
            }
            for (int k = 0; k < patchCount; k++) {
                int i = patches[k];
                double dx = x - s.ex[i];
                double dy = y - s.ey[i];
                double dz = z - s.ez[i];
                if (dx * dx + dy * dy + dz * dz <= s.patch[i] * s.patch[i]) {
                    int roll = (int) Math.floorMod(WallOres.hash(l.cellHash ^ PATCH_SALT, x, y, z), 100L);
                    return roll < PATCH_HONEYCOMB ? Blocks.HONEYCOMB_BLOCK.defaultBlockState()
                            : roll < PATCH_HONEYCOMB + PATCH_YELLOW ? Blocks.YELLOW_TERRACOTTA.defaultBlockState()
                            : roll < PATCH_HONEYCOMB + PATCH_YELLOW + PATCH_ORANGE ? Blocks.ORANGE_TERRACOTTA.defaultBlockState()
                            : null;
                }
            }
            return null;
        }
    }

    /** The column (x, z) of {@code l} the paint walks, or null where no tunnel, chamber or patch reaches it. */
    public static Column tubeColumn(IslandLayout l, int x, int z) {
        Shape s = shape(l);
        Column c = new Column(l, s);
        int[] near = s.near(x, z);
        for (int i : near) {
            double horiz = s.columnDistance(i, x, z);
            if (horiz <= s.radius[i] + LINING + 1.0) {
                if (c.lining == NONE) {
                    c.lining = new int[near.length];
                }
                c.lining[c.liningCount++] = i;
                double up = (s.radius[i] + LINING + 1.0) / VERTICAL;
                c.bottomY = Math.min(c.bottomY, (int) Math.floor(Math.min(s.ay[i], s.by[i]) - up));
                c.topY = Math.max(c.topY, (int) Math.ceil(Math.max(s.ay[i], s.by[i]) + up));
            }
            if ((s.kind[i] == SIDE_MOUTH || s.kind[i] == UNDER_MOUTH) && Math.hypot(x - s.ex[i], z - s.ez[i]) <= s.patch[i]) {
                if (c.patches == NONE) {
                    c.patches = new int[near.length];
                }
                c.patches[c.patchCount++] = i;
                c.bottomY = Math.min(c.bottomY, (int) Math.floor(s.ey[i] - s.patch[i]));
                c.topY = Math.max(c.topY, (int) Math.ceil(s.ey[i] + s.patch[i]));
            }
        }
        if (Math.hypot(x - s.chamberX, z - s.chamberZ) <= s.chamberR + LINING + 1.0) {
            c.chamber = true;
            c.bottomY = Math.min(c.bottomY, s.floorY - (int) LINING - 1);
            c.topY = Math.max(c.topY, (int) Math.ceil(s.roofY(0.0) + LINING + 1.0));
        }
        return c.bottomY > c.topY ? null : c;
    }

    /** True when the paint puts a honey block at (x, y, z) of {@code l}'s ground: glow lichen can't hold on to one. */
    static boolean isHoney(IslandLayout l, int x, int y, int z) {
        if (Math.floorMod(WallOres.hash(l.cellHash ^ LINING_SALT, x, y, z), 100L) >= HONEY_SHARE) {
            return false;
        }
        Shape s = shape(l);
        int[] near = s.near(x, z);
        boolean chamber = Math.hypot(x - s.chamberX, z - s.chamberZ) <= s.chamberR + LINING + 1.0;
        return s.wallDistance(near, near.length, chamber, x, y, z) <= LINING;
    }

    // ---- decor -----------------------------------------------------------------------------------------------

    /** Nests per island: NESTS_MIN to NESTS_MIN + NESTS_SPREAD - 1. */
    private static final int NESTS_MIN = 3;
    private static final int NESTS_SPREAD = 4;
    /** A nest sits within this many blocks in from where its side mouth opens. */
    static final int NEST_FROM_OPENING = 4;

    /** The nests, the cache and the lights of one island, found from the terrain. */
    static final class Decor {
        final int[] nests;
        final int[] cache;
        final int[] lights;

        Decor(int[] nests, int[] cache, int[] lights) {
            this.nests = nests;
            this.cache = cache;
            this.lights = lights;
        }
    }

    /** Builds started since the class loaded (test hook). */
    static final java.util.concurrent.atomic.AtomicInteger DECOR_BUILDS = new java.util.concurrent.atomic.AtomicInteger();

    private static final SharedIslandBuilds<Decor> SHARED_DECOR = new SharedIslandBuilds<>(HoneycombIsland::buildDecor);

    private static Decor decor(IslandLayout l) {
        Shape s = shape(l);
        Decor d = s.decor;
        if (d == null) {
            d = SHARED_DECOR.get(l);
            s.decor = d;
        }
        return d;
    }

    private static Decor buildDecor(IslandLayout l) {
        return decorWithin(l, DarkSpaceLights.MAX_BLOCKS);
    }

    /**
     * The decor of {@code l} found over a light box of at most {@code maxBlocks} blocks: an island whose tunnels need a
     * larger one gets no nests, cache or lights rather than a failed chunk.
     */
    static Decor decorWithin(IslandLayout l, long maxBlocks) {
        DECOR_BUILDS.incrementAndGet();
        Lights g = Lights.of(l, shape(l), maxBlocks);
        int[] nests = g.findNests();
        int[] cache = g.findCache();
        for (int i = 0; i < nests.length; i += 4) {
            g.reserve(nests[i], nests[i + 1], nests[i + 2]);
            net.minecraft.core.Direction f = net.minecraft.core.Direction.from2DDataValue(nests[i + 3]);
            g.reserve(nests[i] + f.getStepX(), nests[i + 1], nests[i + 2] + f.getStepZ());
        }
        if (cache.length > 0) {
            g.reserve(cache[0], cache[1] + 1, cache[2]);
        }
        return new Decor(nests, cache, g.lights());
    }

    /**
     * The island's bee nests as (x, y, z, facing) per nest, facing a {@link net.minecraft.core.Direction} 2D value: each
     * a block of a side mouth's wall, within NEST_FROM_OPENING blocks in from where it opens, facing the open block in
     * front of it, on the island's own columns.
     */
    public static int[] nestSites(IslandLayout l) {
        return decor(l).nests;
    }

    /** The chamber's cache spot as {x, floorY, z}: the floor block at block level, open over it; empty when none is found. */
    public static int[] chamberFloor(IslandLayout l) {
        return decor(l).cache;
    }

    /** The lights of the tunnels and the chamber as (x, y, z, kind) per light (see {@link DarkSpaceLights}). */
    public static int[] lightSites(IslandLayout l) {
        return decor(l).lights;
    }

    /** Drops the shared shapes and decor, so the next ask works them out again (test hook). */
    static void forgetShared() {
        SHARED.forget();
        SHARED_DECOR.forget();
    }

    /**
     * True where no carver may cut on honeycomb island {@code l}, whose own column (x, z) is: every block the light
     * engine may enter: within LIGHT_REACH of a tunnel's or the chamber's designed wall. The lights are worked out from
     * the terrain noise fill makes, so a carver cave there would be dark ground they never saw.
     */
    static boolean keepsCarversOut(IslandLayout l, int x, int y, int z) {
        Shape s = shape(l);
        // The bounds already take in each tunnel's radius; past them the reach runs LIGHT_REACH across, and up and
        // down LIGHT_REACH / VERTICAL, since heights count at VERTICAL of a block.
        int across = (int) Math.ceil(LIGHT_REACH) + 1;
        int up = (int) Math.ceil(LIGHT_REACH / VERTICAL) + 1;
        return x >= s.minX - across && x <= s.maxX + across && z >= s.minZ - across && z <= s.maxZ + across
                && y >= s.minY - up && y <= s.maxY + up && s.reaches(x, y, z, LIGHT_REACH);
    }

    /** True when block column (x, z) is one of {@code l}'s own (its main body, islets or satellites). */
    static boolean ownColumn(IslandLayout l, int x, int z) {
        IslandLayout at = com.skylore.islands.worldgen.IslandLayout.layoutContaining(x, z);
        return at != null && at.cellX == l.cellX && at.cellZ == l.cellZ;
    }

    /** Honey level and bees of the nest at (x, y, z): {honey 0 to 5, bees 2 or 3, a seed for the bees' time in the nest}. */
    public static long[] nestContents(IslandLayout l, int x, int y, int z) {
        long h = WallOres.hash(l.cellHash ^ 0x3C6EF372FE94F82DL, x, y, z);
        return new long[] {Math.floorMod(h, 6L), 2 + ((h >>> 8) & 1), mix(h)};
    }

    /** The light engine for the tunnels and the chamber, which also finds the nests and the cache from its terrain. */
    private static final class Lights extends DarkSpaceLights {
        private final Shape s;
        /** Per column of the box: 0 not yet asked, 1 the island's own, 2 not. */
        private final byte[] own;

        private Lights(IslandLayout l, Shape s, int minX, int minZ, int sizeX, int sizeZ, int minY, int sizeY,
                long maxBlocks) {
            super(l, minX, minZ, sizeX, sizeZ, minY, sizeY, maxBlocks);
            this.s = s;
            own = new byte[sizeX * sizeZ];
        }

        /** The engine over the tunnels' and the chamber's bounds, four blocks round, on the terrain's corner columns. */
        static Lights of(IslandLayout l, Shape s, long maxBlocks) {
            int minX = Math.floorDiv(s.minX - 4, CELL_H) * CELL_H;
            int minZ = Math.floorDiv(s.minZ - 4, CELL_H) * CELL_H;
            int maxX = Math.floorDiv(s.maxX + 4 + CELL_H, CELL_H) * CELL_H;
            int maxZ = Math.floorDiv(s.maxZ + 4 + CELL_H, CELL_H) * CELL_H;
            int minY = s.minY - 4;
            int maxY = Math.min(SkyloreConfig.maxIslandAltitude() + com.skylore.islands.worldgen.IslandLayout.Y_PAD_ABOVE,
                    s.maxY + 4);
            return new Lights(l, s, minX, minZ, maxX - minX, maxZ - minZ, minY, maxY - minY + 1, maxBlocks);
        }

        private boolean own(int x, int z) {
            int col = (x - minX) * sizeZ + (z - minZ);
            if (own[col] == 0) {
                own[col] = (byte) (ownColumn(l, x, z) ? 1 : 2);
            }
            return own[col] == 1;
        }

        @Override
        int[] startPoints() {
            int[] out = new int[s.nodeX.length * 3];
            for (int i = 0; i < s.nodeX.length; i++) {
                out[i * 3] = s.nodeX[i];
                out[i * 3 + 1] = i == 0 ? s.floorY + 2 : s.nodeY[i];
                out[i * 3 + 2] = s.nodeZ[i];
            }
            return out;
        }

        @Override
        boolean mayEnter(int x, int y, int z) {
            return own(x, z) && s.reaches(x, y, z, LIGHT_REACH);
        }

        @Override
        boolean holds(int x, int y, int z) {
            return !isHoney(l, x, y, z);
        }

        private boolean open(int x, int y, int z) {
            return inside(x, y, z) && !isSolid(x, y, z);
        }

        private boolean rock(int x, int y, int z) {
            return inside(x, y, z) && isSolid(x, y, z);
        }

        /**
         * Nests on side mouths' walls: for each side mouth in turn, from a point on its axis one to NEST_FROM_OPENING
         * blocks in from where it opens, sideways along x or z (whichever is more across the mouth) to the first rock
         * with an open block in front of it.
         */
        int[] findNests() {
            long h = mix(l.cellHash ^ 0x243F6A8885A308D3L);
            int want = NESTS_MIN + (int) Math.floorMod(h, (long) NESTS_SPREAD);
            int[] out = new int[want * 4];
            int found = 0;
            for (int pass = 0; pass < 2 && found < want; pass++) {
                for (int i = 0; i < s.count && found < want; i++) {
                    if (s.kind[i] != SIDE_MOUTH) {
                        continue;
                    }
                    double ux = s.bx[i] - s.ax[i];
                    double uz = s.bz[i] - s.az[i];
                    double len = Math.max(1e-6, Math.hypot(ux, uz));
                    ux /= len;
                    uz /= len;
                    int in = 1 + pass * 2;
                    double x0 = s.ex[i] - ux * in;
                    double z0 = s.ez[i] - uz * in;
                    int y0 = (int) Math.round(s.ey[i]);
                    long side = mix(h ^ i * 0x9E3779B97F4A7C15L);
                    int sign = (side & 1) == 0 ? 1 : -1;
                    for (int turn = 0; turn < 2 && found < want; turn++, sign = -sign) {
                        int[] nest = sideways(x0, y0, z0, -uz * sign, ux * sign, (int) s.radius[i] + 2);
                        if (nest != null && !taken(out, found, nest)) {
                            System.arraycopy(nest, 0, out, found * 4, 4);
                            found++;
                            break;
                        }
                    }
                }
            }
            return Arrays.copyOf(out, found * 4);
        }

        private static boolean taken(int[] out, int found, int[] nest) {
            for (int k = 0; k < found; k++) {
                if (Math.abs(out[k * 4] - nest[0]) + Math.abs(out[k * 4 + 1] - nest[1]) + Math.abs(out[k * 4 + 2] - nest[2]) < 2) {
                    return true;
                }
            }
            return false;
        }

        /**
         * From the open block at (x, y, z) across the mouth along unit (sx, 0, sz), at most {@code reach} blocks, the
         * first rock with an open block beside it towards where the march came from, as {x, y, z, facing}; null when
         * there is none or either block is off the island's own columns.
         */
        private int[] sideways(double x, int y, double z, double sx, double sz, int reach) {
            int px = (int) Math.round(x);
            int pz = (int) Math.round(z);
            if (!open(px, y, pz)) {
                return null;
            }
            for (int k = 1; k <= reach; k++) {
                int nx = (int) Math.round(x + sx * k);
                int nz = (int) Math.round(z + sz * k);
                if (!inside(nx, y, nz)) {
                    return null;
                }
                if (!isSolid(nx, y, nz)) {
                    px = nx;
                    pz = nz;
                    continue;
                }
                // The open block in front: the one the march came from if it is beside the rock, else the side of the
                // rock facing back along the march.
                int fx;
                int fz;
                if (Math.abs(px - nx) + Math.abs(pz - nz) == 1) {
                    fx = px;
                    fz = pz;
                } else if (Math.abs(sx) >= Math.abs(sz)) {
                    fx = nx - (int) Math.signum(sx);
                    fz = nz;
                } else {
                    fx = nx;
                    fz = nz - (int) Math.signum(sz);
                }
                if (!open(fx, y, fz) || !own(nx, nz) || !own(fx, fz)) {
                    return null;
                }
                net.minecraft.core.Direction facing = net.minecraft.core.Direction.fromDelta(fx - nx, 0, fz - nz);
                return new int[] {nx, y, nz, facing.get2DDataValue()};
            }
            return null;
        }

        /**
         * The cache's floor: the chamber's designed floor block in the column nearest its middle where the terrain has
         * it solid with two open blocks over it.
         */
        int[] findCache() {
            int reach = (int) s.chamberR - 2;
            for (int ring = 0; ring <= reach; ring++) {
                for (int dx = -ring; dx <= ring; dx++) {
                    for (int dz = -ring; dz <= ring; dz++) {
                        if (Math.max(Math.abs(dx), Math.abs(dz)) != ring) {
                            continue;
                        }
                        int x = s.chamberX + dx;
                        int z = s.chamberZ + dz;
                        if (rock(x, s.floorY, z) && open(x, s.floorY + 1, z) && open(x, s.floorY + 2, z) && own(x, z)) {
                            return new int[] {x, s.floorY, z};
                        }
                    }
                }
            }
            return NONE;
        }
    }

    /** The light sites of {@code l} whose column is inside chunk (chunkX, chunkZ). */
    public static int[] lightsInChunk(IslandLayout l, int chunkX, int chunkZ) {
        return inChunk(lightSites(l), DarkSpaceLights.LIGHT_STRIDE, chunkX, chunkZ);
    }

    /** The nests of {@code l} whose column is inside chunk (chunkX, chunkZ). */
    public static int[] nestsInChunk(IslandLayout l, int chunkX, int chunkZ) {
        return inChunk(nestSites(l), 4, chunkX, chunkZ);
    }

    private static int[] inChunk(int[] sites, int stride, int chunkX, int chunkZ) {
        int[] out = NONE;
        for (int i = 0; i < sites.length; i += stride) {
            if (sites[i] >> 4 == chunkX && sites[i + 2] >> 4 == chunkZ) {
                out = Arrays.copyOf(out, out.length + stride);
                System.arraycopy(sites, i, out, out.length - stride, stride);
            }
        }
        return out;
    }
}
