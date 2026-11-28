package com.skylore.islands.worldgen;

import com.skylore.islands.config.SkyloreConfig;
import com.skylore.islands.worldgen.density.CellularIslandDensityFunction;
import com.skylore.islands.worldgen.density.CellularIslandDensityFunction.IslandLayout;

/**
 * Where typed islands (see {@link IslandType}) can hold columns, chunk by chunk: the typed paint skips chunks no typed
 * island reaches, and the chunk check looks again at chunks its samples miss but an island of the eight newest types
 * may reach. Reads layouts and their types, and makes no column lookups, so it never asks the chunk check or the
 * column cache; working an island's type out can build the kept shape an older type's fit needs (a spire's, a
 * fossil's or a cascade's).
 */
final class TypedReach {
    private TypedReach() {
    }

    /**
     * Where the typed islands near one cell can hold columns, kept per thread. A column belongs to an island when its
     * warped point lies on the island's body, a satellite or an islet, or on a land bridge from it, or when the column
     * itself lies on one of the island's waterfall ledges; a column's warped point lies within
     * {@link com.skylore.islands.worldgen.IslandLayout#WARP_SLACK} of the column on each axis.
     */
    private static final class NearCell {
        long key = Long.MIN_VALUE;
        /** Typed bodies, in warped coordinates. */
        Body[] bodies = new Body[0];
        int bodyCount;
        /** Typed satellites and islets as x, z, radius, in warped coordinates. */
        double[] discs = new double[0];
        int discCount;
        /** Typed waterfall ledges as x, z, radius, in block coordinates. */
        double[] ledges = new double[0];
        int ledgeCount;
        /** Land bridges with a typed end, as x, z of one end then the other, in warped coordinates. */
        double[] bridges = new double[0];
        int bridgeCount;
    }

    /**
     * A typed island's body: its centre, radius and, for each of {@link #SECTORS} headings round it, the most its
     * outline's shape factor reaches over that sector, so a chunk is tested against the outline's reach on its own
     * headings rather than the widest the shape could be on any.
     */
    private record Body(double x, double z, double radius, double[] reach) {
    }

    private static final int SECTORS = 256;
    private static final double SECTOR = Math.PI * 2.0 / SECTORS;
    /** Shape factor samples per sector, its two ends included. */
    private static final int SECTOR_SAMPLES = 5;
    /**
     * The steepest any archetype's shape factor turns, per radian of heading (archetype 0: 3 x 0.30 + 5 x 0.18 + 2 x
     * 0.10), so the factor between two samples is at most this times half their spacing over the larger.
     */
    private static final double SHAPE_SLOPE = 2.0;

    /**
     * Cells kept per thread. A generation thread takes chunks from the whole ring round a player, which at a view
     * distance of 32 spans 3 by 3 cells; with fewer kept than that, chunks in turn from different cells would walk
     * the cells round each again and again (a fifth of the chunks with 4 kept, in a simulated spiral order).
     */
    private static final int KEPT_CELLS = 16;

    /** The cells kept for every typed island, which the typed paint asks about. */
    private static final ThreadLocal<NearCell[]> NEAR_CELLS = ThreadLocal.withInitial(TypedReach::keptCells);
    /** The cells kept for the islands of the eight newest types only, which the chunk check asks about. */
    private static final ThreadLocal<NearCell[]> NEAR_CELLS_NEWER = ThreadLocal.withInitial(TypedReach::keptCells);

    private static NearCell[] keptCells() {
        NearCell[] cells = new NearCell[KEPT_CELLS];
        for (int i = 0; i < KEPT_CELLS; i++) {
            cells[i] = new NearCell();
        }
        return cells;
    }

    /**
     * False only when no column of chunk (chunkX, chunkZ) can belong to a typed island: none of the typed islands'
     * bodies, on the chunk's own headings, nor their satellites, islets, ledges or land bridges comes within the warp's
     * reach of the chunk. The typed islands near the chunk's cell are kept per thread, so a chunk away from all of
     * them pays a thread-local read and a compare, and one near them a few box tests more.
     */
    static boolean mayHoldTypedColumn(int chunkX, int chunkZ) {
        return mayHold(NEAR_CELLS.get(), false, chunkX, chunkZ);
    }

    /**
     * {@link #mayHoldTypedColumn} for the islands of the eight newest types alone (mesa to chained, see
     * {@link IslandType#NEWER_TYPES}), their satellites, islets and ledges, and land bridges with one of them at an
     * end. Kept apart from the paint's cells, so the chunk check pays for none of the older types.
     */
    static boolean mayHoldNewerColumn(int chunkX, int chunkZ) {
        return mayHold(NEAR_CELLS_NEWER.get(), true, chunkX, chunkZ);
    }

    /**
     * True when warped point (wx, wz) of a column in chunk (chunkX, chunkZ) lies on a land bridge with an island of
     * the eight newest types at an end, from the cells {@link #mayHoldNewerColumn} keeps: a bridge column belongs to
     * whichever end the lookup meets first, which may be the other one.
     */
    /**
     * True when a land bridge with an island of the eight newest types at an end reaches chunk (chunkX, chunkZ)'s
     * cell.
     */
    static boolean newerBridgesNear(int chunkX, int chunkZ) {
        return nearCell(NEAR_CELLS_NEWER.get(), true, chunkX, chunkZ).bridgeCount > 0;
    }

    static boolean onNewerBridge(int chunkX, int chunkZ, double wx, double wz) {
        NearCell near = nearCell(NEAR_CELLS_NEWER.get(), true, chunkX, chunkZ);
        double half = com.skylore.islands.worldgen.IslandLayout.LAND_BRIDGE_HALF_WIDTH;
        double[] b = near.bridges;
        for (int o = 0; o < near.bridgeCount * 4; o += 4) {
            if (com.skylore.islands.worldgen.IslandLayout.distanceToSegment(wx, wz, b[o], b[o + 1], b[o + 2], b[o + 3])
                    <= half) {
                return true;
            }
        }
        return false;
    }

    private static boolean mayHold(NearCell[] cells, boolean newerOnly, int chunkX, int chunkZ) {
        return mayHoldRest(nearCell(cells, newerOnly, chunkX, chunkZ), chunkX << 4, chunkZ << 4);
    }

    /** The kept cell of {@code cells} for chunk (chunkX, chunkZ)'s cell, filled now if it is not kept. */
    private static NearCell nearCell(NearCell[] cells, boolean newerOnly, int chunkX, int chunkZ) {
        int cellSize = SkyloreConfig.cellSize();
        int cellX = Math.floorDiv(chunkX << 4, cellSize);
        int cellZ = Math.floorDiv(chunkZ << 4, cellSize);
        long key = CellularIslandDensityFunction.worldSeed() ^ CellularIslandDensityFunction.layoutSalt()
                ^ com.skylore.islands.worldgen.IslandLayout.packedXZ(cellX, cellZ)
                ^ SkyloreConfig.generation() * 0x9E3779B97F4A7C15L;
        NearCell near = cells[0];
        if (near.key != key) {
            // Most recent first: a cell found further down moves to the front, a new one takes the last slot's place.
            int at = 1;
            while (at < KEPT_CELLS && cells[at].key != key) {
                at++;
            }
            if (at == KEPT_CELLS) {
                at = KEPT_CELLS - 1;
                near = cells[at];
                near.key = Long.MIN_VALUE;
                fillNearCell(near, cellX, cellZ, cellSize, newerOnly);
                near.key = key;
            } else {
                near = cells[at];
            }
            System.arraycopy(cells, 0, cells, 1, at);
            cells[0] = near;
        }
        return near;
    }

    /** The rest of {@link #mayHold}, on the kept cell. */
    private static boolean mayHoldRest(NearCell near, int minX, int minZ) {
        if (near.bodyCount == 0 && near.discCount == 0 && near.ledgeCount == 0 && near.bridgeCount == 0) {
            return false;
        }
        if (discReaches(near.ledges, near.ledgeCount, minX, minZ, minX + 15, minZ + 15)) {
            return true;
        }
        // First against the warp's whole reach, then against the warp worked out at the middle of the chunk, then of
        // its quarters and theirs: the warp moves by at most WARP_SLOPE a block from where it was worked out.
        double pad = com.skylore.islands.worldgen.IslandLayout.WARP_SLACK;
        return warpedPartsMeet(near, minX - pad, minZ - pad, minX + 15 + pad, minZ + 15 + pad)
                && squareMeets(near, minX, minZ, 16);
    }

    /** Smallest square of columns {@link #squareMeets} works the warp out for. */
    private static final int LEAST_SQUARE = 4;

    /**
     * True when a typed part may hold a column of the {@code size}-wide square of columns at (minX, minZ): tested with
     * the warp at the square's middle column, then, while that leaves it open and the square is wider than
     * {@link #LEAST_SQUARE}, quarter by quarter.
     */
    private static boolean squareMeets(NearCell near, int minX, int minZ, int size) {
        int half = size / 2;
        double spread = WARP_SLOPE * Math.sqrt(2.0 * half * half);
        double offX = com.skylore.islands.worldgen.IslandLayout.warpOffsetX(minX + half, minZ + half);
        double offZ = com.skylore.islands.worldgen.IslandLayout.warpOffsetZ(minX + half, minZ + half);
        if (!warpedPartsMeet(near, minX + offX - spread, minZ + offZ - spread, minX + size - 1 + offX + spread,
                minZ + size - 1 + offZ + spread)) {
            return false;
        }
        if (size <= LEAST_SQUARE) {
            return true;
        }
        return squareMeets(near, minX, minZ, half) || squareMeets(near, minX + half, minZ, half)
                || squareMeets(near, minX, minZ + half, half) || squareMeets(near, minX + half, minZ + half, half);
    }

    /**
     * Most the block warp's offset on either axis changes per block of distance: its broad part's amplitude times its
     * frequency plus its fine part's, times {@link #NOISE_SLOPE}.
     */
    static final double WARP_SLOPE = (com.skylore.islands.worldgen.IslandLayout.BROAD_WARP * 0.008
            + com.skylore.islands.worldgen.IslandLayout.FINE_WARP * 0.03) * TypedReach.NOISE_SLOPE;
    /**
     * Most the warp's noise changes per unit of its input, in any direction: 2.75 over every gradient choice at the
     * four corners of a lattice square, sampled every 1/400 across it, with room for what falls between samples.
     */
    static final double NOISE_SLOPE = 2.8;

    /** True when a typed body, satellite, islet or land bridge in warped coordinates meets the box. */
    private static boolean warpedPartsMeet(NearCell near, double loX, double loZ, double hiX, double hiZ) {
        for (int i = 0; i < near.bodyCount; i++) {
            if (bodyReaches(near.bodies[i], loX, loZ, hiX, hiZ)) {
                return true;
            }
        }
        if (discReaches(near.discs, near.discCount, loX, loZ, hiX, hiZ)) {
            return true;
        }
        double half = com.skylore.islands.worldgen.IslandLayout.LAND_BRIDGE_HALF_WIDTH;
        double[] b = near.bridges;
        for (int o = 0; o < near.bridgeCount * 4; o += 4) {
            if (segmentHitsBox(b[o], b[o + 1], b[o + 2], b[o + 3], loX - half, loZ - half, hiX + half, hiZ + half)) {
                return true;
            }
        }
        return false;
    }

    /** True when any of the {@code count} discs (x, z, radius) meets box [minX, maxX] x [minZ, maxZ]. */
    private static boolean discReaches(double[] d, int count, double minX, double minZ, double maxX, double maxZ) {
        for (int o = 0; o < count * 3; o += 3) {
            double dx = d[o] - Math.max(minX, Math.min(d[o], maxX));
            double dz = d[o + 1] - Math.max(minZ, Math.min(d[o + 1], maxZ));
            if (dx * dx + dz * dz < d[o + 2] * d[o + 2]) {
                return true;
            }
        }
        return false;
    }

    /**
     * True when the body's outline may take in a point of box [minX, maxX] x [minZ, maxZ]: the box's nearest point
     * lies within the radius times the most the shape factor reaches over the headings the box spans.
     */
    private static boolean bodyReaches(Body body, double minX, double minZ, double maxX, double maxZ) {
        double nx = Math.max(minX, Math.min(body.x(), maxX)) - body.x();
        double nz = Math.max(minZ, Math.min(body.z(), maxZ)) - body.z();
        double nearSq = nx * nx + nz * nz;
        double widest = body.radius() * com.skylore.islands.worldgen.IslandLayout.MAX_SHAPE_SCALE;
        if (nearSq >= widest * widest) {
            return false;
        }
        if (nearSq == 0.0) {
            return true;
        }
        // The box does not hold the centre, so it spans less than half a turn of headings round it.
        double mid = Math.atan2((minZ + maxZ) * 0.5 - body.z(), (minX + maxX) * 0.5 - body.x());
        double lo = 0.0;
        double hi = 0.0;
        for (int corner = 0; corner < 4; corner++) {
            double cx = (corner & 1) == 0 ? minX : maxX;
            double cz = (corner & 2) == 0 ? minZ : maxZ;
            double off = Math.atan2(cz - body.z(), cx - body.x()) - mid;
            off -= Math.PI * 2.0 * Math.floor((off + Math.PI) / (Math.PI * 2.0));
            lo = Math.min(lo, off);
            hi = Math.max(hi, off);
        }
        int from = (int) Math.floor((mid + lo) / SECTOR);
        int to = (int) Math.floor((mid + hi) / SECTOR);
        double reach = 0.0;
        for (int k = from; k <= to; k++) {
            reach = Math.max(reach, body.reach()[Math.floorMod(k, SECTORS)]);
        }
        double r = body.radius() * reach;
        return nearSq < r * r;
    }

    /** True when segment (ax, az)-(bx, bz) meets the box, by clipping it to each axis's slab in turn. */
    private static boolean segmentHitsBox(double ax, double az, double bx, double bz, double minX, double minZ,
            double maxX, double maxZ) {
        double[] start = {ax, az};
        double[] delta = {bx - ax, bz - az};
        double[] lo = {minX, minZ};
        double[] hi = {maxX, maxZ};
        double from = 0.0;
        double to = 1.0;
        for (int axis = 0; axis < 2; axis++) {
            if (delta[axis] == 0.0) {
                if (start[axis] < lo[axis] || start[axis] > hi[axis]) {
                    return false;
                }
                continue;
            }
            double t1 = (lo[axis] - start[axis]) / delta[axis];
            double t2 = (hi[axis] - start[axis]) / delta[axis];
            from = Math.max(from, Math.min(t1, t2));
            to = Math.min(to, Math.max(t1, t2));
            if (from > to) {
                return false;
            }
        }
        return true;
    }

    /**
     * Keeps the bodies, satellites, islets and ledges of every typed island, and every land bridge with a typed end,
     * that reach cell (cellX, cellZ) or the warp's reach round it. Walks the cells within an island's greatest reach,
     * as the chunk tests do, and for land bridges the cells a bridge's far island can stand in past them.
     */
    private static void fillNearCell(NearCell near, int cellX, int cellZ, int cellSize, boolean newerOnly) {
        int minAlt = SkyloreConfig.minIslandAltitude();
        int maxAlt = SkyloreConfig.maxIslandAltitude();
        int minRad = SkyloreConfig.minIslandRadius();
        int maxRad = SkyloreConfig.maxIslandRadius();
        double pad = com.skylore.islands.worldgen.IslandLayout.WARP_SLACK + 16.0;
        double minX = (double) cellX * cellSize - pad;
        double minZ = (double) cellZ * cellSize - pad;
        double maxX = (double) cellX * cellSize + cellSize + pad;
        double maxZ = (double) cellZ * cellSize + cellSize + pad;
        double half = com.skylore.islands.worldgen.IslandLayout.LAND_BRIDGE_HALF_WIDTH;
        near.bodyCount = 0;
        near.discCount = 0;
        near.ledgeCount = 0;
        near.bridgeCount = 0;
        int reach = com.skylore.islands.worldgen.IslandLayout.maxHorizontalReach(maxRad)
                + (int) Math.ceil(IslandFeatures.LEDGE_WARPED_REACH);
        int fromX = Math.floorDiv((int) minX - reach, cellSize) - 1;
        int toX = Math.floorDiv((int) maxX + reach, cellSize) + 1;
        int fromZ = Math.floorDiv((int) minZ - reach, cellSize) - 1;
        int toZ = Math.floorDiv((int) maxZ + reach, cellSize) + 1;
        // A land bridge's two islands can stand this many cells apart; one of them stands within the walk whenever the
        // bridge reaches the box, so the typed ends are looked for this much further out.
        int apart = (int) Math.ceil((2.0 * maxRad * com.skylore.islands.worldgen.IslandLayout.MEGA_RADIUS_SCALE
                + com.skylore.islands.worldgen.IslandLayout.LAND_BRIDGE_GAP_SLACK) / cellSize) + 1;
        for (int cx = fromX - apart; cx <= toX + apart; cx++) {
            for (int cz = fromZ - apart; cz <= toZ + apart; cz++) {
                IslandLayout l = com.skylore.islands.worldgen.IslandLayout.layoutForCell(cx, cz, cellSize, minAlt,
                        maxAlt, minRad, maxRad);
                if (l == null || (newerOnly ? !IslandType.isNewer(l) : IslandType.of(l) == IslandType.NONE)) {
                    continue;
                }
                if (cx >= fromX && cx <= toX && cz >= fromZ && cz <= toZ) {
                    keepTyped(near, l, minX, minZ, maxX, maxZ);
                }
                for (int ox = -apart; ox <= apart; ox++) {
                    for (int oz = -apart; oz <= apart; oz++) {
                        if (ox == 0 && oz == 0) {
                            continue;
                        }
                        IslandLayout b = com.skylore.islands.worldgen.IslandLayout.layoutForCell(cx + ox, cz + oz,
                                cellSize, minAlt, maxAlt, minRad, maxRad);
                        if (b == null || !com.skylore.islands.worldgen.IslandLayout.isLandBridge(l, b)
                                || !segmentHitsBox(l.centerX, l.centerZ, b.centerX, b.centerZ, minX - half,
                                        minZ - half, maxX + half, maxZ + half)) {
                            continue;
                        }
                        if (near.bridges.length < (near.bridgeCount + 1) * 4) {
                            near.bridges = java.util.Arrays.copyOf(near.bridges, near.bridges.length * 2 + 16);
                        }
                        int o = near.bridgeCount++ * 4;
                        near.bridges[o] = l.centerX;
                        near.bridges[o + 1] = l.centerZ;
                        near.bridges[o + 2] = b.centerX;
                        near.bridges[o + 3] = b.centerZ;
                    }
                }
            }
        }
    }

    /** Keeps typed island {@code l}'s body, satellites, islets and ledges that reach the box. */
    private static void keepTyped(NearCell near, IslandLayout l, double minX, double minZ, double maxX, double maxZ) {
        double widest = l.baseRadius * com.skylore.islands.worldgen.IslandLayout.MAX_SHAPE_SCALE;
        if (discMeets(l.centerX, l.centerZ, widest, minX, minZ, maxX, maxZ)) {
            double phase1 = ((l.cellHash >> 16) & 0xFF) * 0.025;
            double phase2 = ((l.cellHash >> 24) & 0xFF) * 0.025;
            double spacing = SECTOR / (SECTOR_SAMPLES - 1);
            double[] reach = new double[SECTORS];
            for (int k = 0; k < SECTORS; k++) {
                double most = 0.0;
                for (int i = 0; i < SECTOR_SAMPLES; i++) {
                    most = Math.max(most,
                            IslandVolume.getShapeMod(l.archetype, k * SECTOR + i * spacing, phase1, phase2));
                }
                reach[k] = most + SHAPE_SLOPE * spacing * 0.5;
            }
            if (near.bodies.length == near.bodyCount) {
                near.bodies = java.util.Arrays.copyOf(near.bodies, near.bodies.length * 2 + 4);
            }
            near.bodies[near.bodyCount++] = new Body(l.centerX, l.centerZ, l.baseRadius, reach);
        }
        if (com.skylore.islands.worldgen.IslandLayout.hasSatellites(l)) {
            double[] sats = l.satellites;
            for (int o = 0; o < sats.length; o += com.skylore.islands.worldgen.IslandLayout.SATELLITE_STRIDE) {
                keepDisc(near, false, sats[o], sats[o + 1], sats[o + 2], minX, minZ, maxX, maxZ);
            }
        }
        double[] islets = l.islets;
        for (int o = 0; o < islets.length; o += com.skylore.islands.worldgen.IslandLayout.ISLET_STRIDE) {
            keepDisc(near, false, islets[o], islets[o + 1], islets[o + 2], minX, minZ, maxX, maxZ);
        }
        // A ledge column's warped point lies within the ledge reach of the widest shape, so the column within the warp
        // past that; the ledges are only built for an island that close.
        double ledgeReach = widest + IslandFeatures.LEDGE_WARPED_REACH
                + 2.0 * com.skylore.islands.worldgen.IslandLayout.WARP_SLACK;
        if (l.baseRadius >= 75 && discMeets(l.centerX, l.centerZ, ledgeReach, minX, minZ, maxX, maxZ)
                && IslandFeatures.eligible(IslandFeatures.Type.WATERFALL, l)) {
            double[] g = IslandFeatures.ledgesOf(l);
            for (int o = 0; o < g.length; o += IslandFeatures.LEDGE_STRIDE) {
                keepDisc(near, true, g[o + IslandFeatures.LG_X], g[o + IslandFeatures.LG_Z],
                        g[o + IslandFeatures.LG_R] + IslandFeatures.LEDGE_ISLAND_GROW, minX, minZ, maxX, maxZ);
            }
        }
    }

    /** Keeps disc (x, z, r) among the ledges or the other discs when it meets the box. */
    private static void keepDisc(NearCell near, boolean ledge, double x, double z, double r, double minX, double minZ,
            double maxX, double maxZ) {
        if (!discMeets(x, z, r, minX, minZ, maxX, maxZ)) {
            return;
        }
        double[] d = ledge ? near.ledges : near.discs;
        int n = ledge ? near.ledgeCount : near.discCount;
        if (d.length < (n + 1) * 3) {
            d = java.util.Arrays.copyOf(d, d.length * 2 + 12);
        }
        d[n * 3] = x;
        d[n * 3 + 1] = z;
        d[n * 3 + 2] = r;
        if (ledge) {
            near.ledges = d;
            near.ledgeCount = n + 1;
        } else {
            near.discs = d;
            near.discCount = n + 1;
        }
    }

    private static boolean discMeets(double x, double z, double r, double minX, double minZ, double maxX, double maxZ) {
        double dx = x - Math.max(minX, Math.min(x, maxX));
        double dz = z - Math.max(minZ, Math.min(z, maxZ));
        return dx * dx + dz * dz < r * r;
    }

}
