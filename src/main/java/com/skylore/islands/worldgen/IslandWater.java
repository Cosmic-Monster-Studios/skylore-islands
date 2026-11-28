package com.skylore.islands.worldgen;

import com.skylore.islands.config.SkyloreConfig;
import com.skylore.islands.worldgen.density.CellularIslandDensityFunction;
import com.skylore.islands.worldgen.density.CellularIslandDensityFunction.ColumnSnapshot;
import com.skylore.islands.worldgen.density.CellularIslandDensityFunction.FastNoise;
import com.skylore.islands.worldgen.density.CellularIslandDensityFunction.WaterColumn;

/**
 * Basin, pond, river, and swamp water columns.
 */
public final class IslandWater {

    private static final ThreadLocal<LongKeyedCache<WaterColumn>> WATER_COLUMN_CACHE = ThreadLocal.withInitial(() -> new LongKeyedCache<>(2048));
    /** Template blocks arrive Y, then X, then Z; keep enough columns for a large structure piece. */
    private static final ThreadLocal<LongKeyedCache<ColumnSnapshot>> COLUMN_SNAPSHOT_CACHE = ThreadLocal.withInitial(() -> new LongKeyedCache<>(4096));
    private static final WaterColumn NO_WATER = new WaterColumn(0, 0, false);

    /** The types that give the game water columns of their own, as a mask of 1 &lt;&lt; type. */
    public static final int WATER_TYPES = 1 << IslandType.CASCADE | 1 << IslandType.CENOTE | 1 << IslandType.PADDY
            | 1 << IslandType.ATOLL;

    private IslandWater() {
    }

    public static boolean couldHaveWaterAtY(int y) {
        return y >= -32 && y <= 300;
    }

    public static boolean isInsideWaterBasin(int x, int y, int z) {
        return isInsideWaterBasin(x, y, z,
                SkyloreConfig.cellSize(),
                SkyloreConfig.minIslandAltitude(),
                SkyloreConfig.maxIslandAltitude(),
                SkyloreConfig.minIslandRadius(),
                SkyloreConfig.maxIslandRadius());
    }

    public static boolean isInsideWaterBasin(int x, int y, int z, int cellSize, int minAlt, int maxAlt, int minRad, int maxRad) {
        return basinColumnAt(x, y, z, cellSize, minAlt, maxAlt, minRad, maxRad) != null;
    }

    /**
     * The basin column whose fluid fills block (x, y, z), or null when the block is not basin fluid: what
     * {@link #isInsideWaterBasin} answers, plus the column, which says whether that fluid is lava.
     */
    public static WaterColumn basinColumnAt(int x, int y, int z) {
        return basinColumnAt(x, y, z,
                SkyloreConfig.cellSize(),
                SkyloreConfig.minIslandAltitude(),
                SkyloreConfig.maxIslandAltitude(),
                SkyloreConfig.minIslandRadius(),
                SkyloreConfig.maxIslandRadius());
    }

    private static WaterColumn basinColumnAt(int x, int y, int z, int cellSize, int minAlt, int maxAlt, int minRad, int maxRad) {
        if (!couldHaveWaterAtY(y)) {
            return null;
        }
        ColumnSnapshot snapshot = columnSnapshotAt(x, z, cellSize, minAlt, maxAlt, minRad, maxRad);
        WaterColumn column = snapshot.waterColumn;
        return column != null && y > column.seabedY && y <= column.waterLevel ? column : null;
    }

    public static boolean isInsideInteriorWaterBasin(int x, int y, int z) {
        return isInsideInteriorWaterBasin(x, y, z,
                SkyloreConfig.cellSize(),
                SkyloreConfig.minIslandAltitude(),
                SkyloreConfig.maxIslandAltitude(),
                SkyloreConfig.minIslandRadius(),
                SkyloreConfig.maxIslandRadius());
    }

    /** Interior basin water only — same rule NoiseChunkMixin used with four neighbor checks. */
    public static boolean isInsideInteriorWaterBasin(int x, int y, int z, int cellSize, int minAlt, int maxAlt, int minRad, int maxRad) {
        return interiorBasinColumnAt(x, y, z, cellSize, minAlt, maxAlt, minRad, maxRad) != null;
    }

    /** {@link #isInsideInteriorWaterBasin}'s column, or null: the column says whether the fluid is lava. */
    public static WaterColumn interiorBasinColumnAt(int x, int y, int z) {
        return interiorBasinColumnAt(x, y, z,
                SkyloreConfig.cellSize(),
                SkyloreConfig.minIslandAltitude(),
                SkyloreConfig.maxIslandAltitude(),
                SkyloreConfig.minIslandRadius(),
                SkyloreConfig.maxIslandRadius());
    }

    private static WaterColumn interiorBasinColumnAt(int x, int y, int z, int cellSize, int minAlt, int maxAlt, int minRad, int maxRad) {
        if (!couldHaveWaterAtY(y)) {
            return null;
        }
        ChunkGenColumnCache.ensureFor(x, z);
        WaterColumn column;
        if (ChunkGenColumnCache.isActiveFor(x, z)) {
            if (!ChunkGenColumnCache.waterInteriorAt(x, z) || ChunkGenColumnCache.layoutAt(x, z) == null) {
                return null;
            }
            column = ChunkGenColumnCache.waterAt(x, z);
        } else {
            ColumnSnapshot snapshot = columnSnapshotAt(x, z, cellSize, minAlt, maxAlt, minRad, maxRad);
            if (!snapshot.waterInterior) {
                return null;
            }
            column = snapshot.waterColumn;
        }
        return column != null && y > column.seabedY && y <= column.waterLevel ? column : null;
    }

    public static WaterColumn waterColumnAt(int x, int z) {
        return waterColumnAt(x, z,
                SkyloreConfig.cellSize(),
                SkyloreConfig.minIslandAltitude(),
                SkyloreConfig.maxIslandAltitude(),
                SkyloreConfig.minIslandRadius(),
                SkyloreConfig.maxIslandRadius());
    }

    public static WaterColumn waterColumnAt(int x, int z, int cellSize, int minAlt, int maxAlt, int minRad, int maxRad) {
        if (ChunkGenColumnCache.isActiveFor(x, z)) {
            return ChunkGenColumnCache.waterAt(x, z);
        }
        // Same answer the chunk cache would give, without building it for a one-off structure query.
        if (CellularIslandDensityFunction.chunkMightContainIsland(x >> 4, z >> 4) && !IslandLayout.hasIslandColumn(x, z)) {
            return null;
        }
        LongKeyedCache<WaterColumn> cache = WATER_COLUMN_CACHE.get();
        cache.validate(IslandLayout.columnStamp());
        long key = IslandLayout.packedXZ(x, z);
        WaterColumn hit = cache.get(key);
        if (hit != null) {
            return hit == NO_WATER ? null : hit;
        }
        WaterColumn column = computeWaterColumnUncached(x, z, cellSize, minAlt, maxAlt, minRad, maxRad);
        cache.put(key, column == null ? NO_WATER : column);
        return column;
    }

    public static long encodeWaterColumn(WaterColumn column) {
        if (column == null) {
            return Long.MIN_VALUE;
        }
        int packed = (column.seabedY + 2048) & 0xFFF;
        packed |= ((column.waterLevel + 2048) & 0xFFF) << 12;
        if (column.oceanBowl) {
            packed |= 1 << 24;
        }
        packed |= 1 << 25;
        if (column.lava) {
            packed |= 1 << 26;
        }
        return packed;
    }

    public static WaterColumn decodeWaterColumn(long packed) {
        if (packed == Long.MIN_VALUE || (packed & (1L << 25)) == 0) {
            return null;
        }
        int seabedY = (int) (packed & 0xFFF) - 2048;
        int waterLevel = (int) ((packed >> 12) & 0xFFF) - 2048;
        boolean oceanBowl = (packed & (1L << 24)) != 0;
        boolean lava = (packed & (1L << 26)) != 0;
        return new WaterColumn(seabedY, waterLevel, oceanBowl, seabedY - WaterColumn.FLOOR_PATCH_DEPTH, WaterColumn.NO_SPILL,
                WaterColumn.NO_SPILL, false, lava);
    }

    public static WaterColumn computeWaterColumnUncached(int x, int z, int cellSize, int minAlt, int maxAlt, int minRad, int maxRad) {
        IslandLayout.WarpedPoint warp = IslandLayout.warpedPoint(x, z, cellSize);
        double wx = warp.wx;
        double wz = warp.wz;
        int cellX = warp.cellX;
        int cellZ = warp.cellZ;

        // All nine lookups go through one fetch of the layout cache before any water query runs, so nothing those
        // queries look up can re-stamp the cache between them.
        LongKeyedCache<CellularIslandDensityFunction.IslandLayout> layouts = IslandLayout.layoutCache(cellSize, minAlt, maxAlt, minRad, maxRad);
        CellularIslandDensityFunction.IslandLayout[] inner = new CellularIslandDensityFunction.IslandLayout[IslandLayout.INNER_CELLS];
        int n = 0;
        for (int ox = -1; ox <= 1; ox++) {
            for (int oz = -1; oz <= 1; oz++) {
                CellularIslandDensityFunction.IslandLayout layout = IslandLayout.layoutForCell(layouts, cellX + ox, cellZ + oz, cellSize, minAlt, maxAlt, minRad, maxRad);
                if (layout != null) {
                    inner[n++] = layout;
                }
            }
        }
        for (int i = 0; i < n; i++) {
            WaterColumn water = waterColumnOnLayout(inner[i], x, z, wx, wz);
            if (water != null) {
                return water;
            }
        }
        for (CellularIslandDensityFunction.IslandLayout layout : IslandLayout.farLayoutsForCell(cellX, cellZ, cellSize, minAlt, maxAlt, minRad, maxRad)) {
            WaterColumn water = waterColumnOnLayout(layout, x, z, wx, wz);
            if (water != null) {
                return water;
            }
        }

        return null;
    }

    private static WaterColumn waterColumnOnLayout(CellularIslandDensityFunction.IslandLayout layout, int x, int z, double wx, double wz) {
        int archetype = layout.archetype;
        int baseRadius = layout.baseRadius;
        long cellHash = layout.cellHash;
        int altitude = layout.altitude;

        double dx = wx - layout.centerX;
        double dz = wz - layout.centerZ;
        double distSq = dx * dx + dz * dz;
        if (distSq > baseRadius * baseRadius * IslandLayout.MAX_SHAPE_SCALE_SQ) {
            // Off the body: only a rim waterfall's lip, catch pool and ring can hold water here.
            return IslandFeatures.waterfallWater(layout, x, z, wx, wz, distSq);
        }
        double dist = Math.sqrt(distSq);
        double angle = Math.atan2(dz, dx);

        double phase1 = ((cellHash >> 16) & 0xFF) * 0.025;
        double phase2 = ((cellHash >> 24) & 0xFF) * 0.025;

        double shapeMod = CellularIslandDensityFunction.getShapeMod(archetype, angle, phase1, phase2);
        double effectiveRadius = baseRadius * shapeMod;

        if (dist >= effectiveRadius) {
            return IslandFeatures.waterfallWater(layout, x, z, wx, wz, distSq);
        }

        double normDist = dist / effectiveRadius;
        double smoothHoriz = Math.cos(normDist * (Math.PI / 2.0));

        // Feature water (ponds, rivers) first: their columns sit inside land the swamp check would otherwise read.
        WaterColumn pond = IslandFeatures.waterColumn(layout, x, z, wx, wz);
        if (pond != null) {
            return pond;
        }
        // A cascade island's lake, fall and pool with their rims, a cenote's pool and its rim, a paddy's terraces, an
        // atoll's lagoon, falls and pools with their banks and rims: one compare for every other island.
        int type = IslandType.of(layout);
        if ((WATER_TYPES >> type & 1) != 0) {
            WaterColumn typed = switch (type) {
                case IslandType.CASCADE -> CascadeIsland.waterColumn(layout, x, z);
                case IslandType.CENOTE -> CenoteIsland.waterColumn(layout, x, z);
                case IslandType.PADDY -> PaddyIsland.waterColumn(layout, x, z);
                case IslandType.ATOLL -> AtollIsland.waterColumn(layout, x, z);
                default -> null;
            };
            if (typed != null) {
                return typed;
            }
        }
        if (Volcano.isLavaReach(layout, normDist, angle, effectiveRadius)) {
            // The crater's lava lake, level across the crater. Ground at or over that level is a bank (as a pond's
            // shore ring is): the floor patch seals the interpolation gaps beside the lava. The bank runs a little
            // past the rim, because the warp can put a rim column next to a crater column, and further out it takes in
            // any column that borders the crater where the warp folds.
            boolean crater = Volcano.isLavaColumn(layout, normDist, angle);
            boolean bank = crater || Volcano.isLavaBank(layout, normDist, angle);
            double baseTop = IslandSurface.baseTop(layout, x, z, wx, wz, normDist, angle, smoothHoriz);
            int seabedY = (int) Math.floor(altitude + baseTop);
            int lava = Volcano.lavaLevel(layout);
            // The warp can put a deep column beside a shallow one, so every patch here reaches down past the
            // crater floor: whatever the interpolation leaves open beside the lava gets sealed.
            int patchBottom = Math.min(lava - (int) Volcano.CRATER_DEPTH - WaterColumn.FLOOR_PATCH_DEPTH,
                    seabedY - WaterColumn.FLOOR_PATCH_DEPTH);
            if (!crater && seabedY < lava) {
                // Past the rim but under the lava. Where the warp folds, such a low flank column can stand right
                // beside a crater column; then its floor patch rises to the lava level as a basalt dam, so the lava
                // has a wall there and stays put. Anywhere else the flank is left as it is.
                return Volcano.besideCrater(layout, x, z)
                        ? new WaterColumn(lava, lava, false, patchBottom, WaterColumn.NO_SPILL, WaterColumn.NO_SPILL, false, true)
                        : null;
            }
            if (!bank && !Volcano.besideCrater(layout, x, z)) {
                return null;
            }
            return new WaterColumn(seabedY, lava, false, patchBottom, WaterColumn.NO_SPILL, WaterColumn.NO_SPILL, false, true);
        }
        if (archetype == 4 && normDist < 0.70) {
            double baseTop = IslandSurface.baseTop(layout, x, z, wx, wz, normDist, angle, smoothHoriz);
            int seabedY = (int) Math.floor(altitude + baseTop);
            return new WaterColumn(seabedY, altitude - 4, true);
        }
        if (archetype == 1 && normDist < 0.45) {
            double baseTop = IslandSurface.baseTop(layout, x, z, wx, wz, normDist, angle, smoothHoriz);
            int seabedY = (int) Math.floor(altitude + baseTop);
            return new WaterColumn(seabedY, altitude - 4, false);
        }
        if (archetype == 5 && normDist < 0.60) {
            double swampNoise = FastNoise.noise2D(wx * 0.04, wz * 0.04, 801);
            if (swampNoise < -0.15) {
                double baseTop = IslandSurface.baseTop(layout, x, z, wx, wz, normDist, angle, smoothHoriz);
                double poolDepth = 3.0 * (-0.15 - swampNoise) * (1.0 - normDist / 0.60);
                int poolBed = (int) Math.floor(altitude + baseTop - poolDepth);
                int poolWater = (int) Math.floor(altitude + baseTop);
                return new WaterColumn(poolBed, poolWater, false);
            }
        }
        return null;
    }

    public static ColumnSnapshot columnSnapshotAt(int x, int z, int cellSize, int minAlt, int maxAlt, int minRad, int maxRad) {
        LongKeyedCache<ColumnSnapshot> cache = COLUMN_SNAPSHOT_CACHE.get();
        cache.validate(LongKeyedCache.stamp(CellularIslandDensityFunction.worldSeed(), CellularIslandDensityFunction.layoutSalt(),
                cellSize, minAlt, maxAlt, minRad, maxRad, SkyloreConfig.islandDensity()));
        long key = IslandLayout.packedXZ(x, z);
        ColumnSnapshot hit = cache.get(key);
        if (hit != null) {
            return hit;
        }

        CellularIslandDensityFunction.IslandLayout layout = IslandLayout.findLayoutContainingUncached(x, z, cellSize, minAlt, maxAlt, minRad, maxRad);
        WaterColumn waterColumn = computeWaterColumnUncached(x, z, cellSize, minAlt, maxAlt, minRad, maxRad);
        boolean waterInterior = waterColumn != null
                && IslandLayout.hasIslandColumn(x + 1, z)
                && IslandLayout.hasIslandColumn(x - 1, z)
                && IslandLayout.hasIslandColumn(x, z + 1)
                && IslandLayout.hasIslandColumn(x, z - 1);
        ColumnSnapshot snapshot = new ColumnSnapshot(layout, waterColumn, waterInterior);
        cache.put(key, snapshot);
        return snapshot;
    }

    /** The types with a dark space or waterworks carvers stay out of, as a mask of 1 &lt;&lt; type. */
    private static final int CARVER_GUARDED_TYPES = 1 << IslandType.HONEYCOMB | 1 << IslandType.FOSSIL
            | 1 << IslandType.ROOTED | 1 << IslandType.CASCADE | 1 << IslandType.MESA | 1 << IslandType.TOADSTOOL
            | 1 << IslandType.STORMCAP | 1 << IslandType.ARCHWAY | 1 << IslandType.ATOLL | 1 << IslandType.CHAINED;

    /**
     * Caves and canyons must not cut ocean bowls or other sky water, nor the shell that holds it: a water column's
     * floor patch, its water, and any fall between its water and its spill (a river's, a rim waterfall's lip, a
     * cascade's fall). Nor may they open a designed dark space (a honeycomb's tunnels, a fossil's skull, a cascade's
     * cave, a rooted island's hollow) into a cave its lights never saw, nor hole a mesa's cap, wall or ledge, a
     * toadstool's cap, the rock under a stormcap's spire, the ground under an archway's feet, an atoll's notches,
     * ledges and the rock behind its falls or a chained island's anchors. Every other island pays one type compare
     * here.
     */
    public static boolean shouldSkipCarver(int x, int y, int z) {
        CellularIslandDensityFunction.IslandLayout layout = IslandLayout.layoutContaining(x, z);
        if (layout != null) {
            if (layout.archetype == 4) {
                return true;
            }
            int type = IslandType.of(layout);
            if ((CARVER_GUARDED_TYPES >> type & 1) != 0 && keepsCarversOut(layout, type, x, y, z)) {
                return true;
            }
        }
        if (!couldHaveWaterAtY(y)) {
            return false;
        }
        WaterColumn column = columnSnapshotAt(x, z, SkyloreConfig.cellSize(), SkyloreConfig.minIslandAltitude(),
                SkyloreConfig.maxIslandAltitude(), SkyloreConfig.minIslandRadius(), SkyloreConfig.maxIslandRadius()).waterColumn;
        return column != null && y > column.floorBottomY
                && y <= Math.max(Math.max(column.seabedY, column.waterLevel), column.spillY);
    }

    private static boolean keepsCarversOut(CellularIslandDensityFunction.IslandLayout layout, int type, int x, int y, int z) {
        return switch (type) {
            case IslandType.HONEYCOMB -> HoneycombIsland.keepsCarversOut(layout, x, y, z);
            case IslandType.FOSSIL -> FossilIsland.keepsCarversOut(layout, x, y, z);
            case IslandType.ROOTED -> RootedIsland.keepsCarversOut(layout, x, y, z);
            case IslandType.CASCADE -> CascadeIsland.keepsCarversOut(layout, x, y, z);
            case IslandType.MESA -> MesaIsland.keepsCarversOut(layout, x, y, z);
            case IslandType.TOADSTOOL -> ToadstoolIsland.keepsCarversOut(layout, x, y, z);
            case IslandType.STORMCAP -> StormcapIsland.keepsCarversOut(layout, x, y, z);
            case IslandType.ARCHWAY -> ArchwayIsland.keepsCarversOut(layout, x, y, z);
            case IslandType.ATOLL -> AtollIsland.keepsCarversOut(layout, x, y, z);
            case IslandType.CHAINED -> ChainedIsland.keepsCarversOut(layout, x, y, z);
            default -> false;
        };
    }

    /**
     * Continentalness helper: ocean bowl, caldera, and swamp footprints that need ocean biome sampling.
     */
    public static boolean isInsideOceanBiomeFootprint(int x, int z, int cellSize, int minAlt, int maxAlt, int minRad, int maxRad) {
        IslandLayout.WarpedPoint warp = IslandLayout.warpedPoint(x, z, cellSize);
        double wx = warp.wx;
        double wz = warp.wz;
        int cellX = warp.cellX;
        int cellZ = warp.cellZ;

        for (int ox = -1; ox <= 1; ox++) {
            for (int oz = -1; oz <= 1; oz++) {
                CellularIslandDensityFunction.IslandLayout layout = IslandLayout.layoutForCell(cellX + ox, cellZ + oz, cellSize, minAlt, maxAlt, minRad, maxRad);
                if (layout != null && insideOceanBiomeFootprint(layout, wx, wz)) {
                    return true;
                }
            }
        }
        for (CellularIslandDensityFunction.IslandLayout layout : IslandLayout.farLayoutsForCell(cellX, cellZ, cellSize, minAlt, maxAlt, minRad, maxRad)) {
            if (insideOceanBiomeFootprint(layout, wx, wz)) {
                return true;
            }
        }

        return false;
    }

    private static boolean insideOceanBiomeFootprint(CellularIslandDensityFunction.IslandLayout layout, double wx, double wz) {
        int archetype = layout.archetype;
        if (archetype != 4 && archetype != 1 && archetype != 5) {
            return false;
        }

        double dx = wx - layout.centerX;
        double dz = wz - layout.centerZ;
        double distSq = dx * dx + dz * dz;
        if (distSq > layout.baseRadius * layout.baseRadius * IslandLayout.MAX_SHAPE_SCALE_SQ) {
            return false;
        }
        double dist = Math.sqrt(distSq);
        double angle = Math.atan2(dz, dx);

        double phase1 = ((layout.cellHash >> 16) & 0xFF) * 0.025;
        double phase2 = ((layout.cellHash >> 24) & 0xFF) * 0.025;

        double shapeMod = CellularIslandDensityFunction.getShapeMod(archetype, angle, phase1, phase2);
        double effectiveRadius = layout.baseRadius * shapeMod;

        if (dist < effectiveRadius) {
            double normDist = dist / effectiveRadius;
            if (archetype == 4 && normDist < 0.70) {
                return true;
            } else if (archetype == 1 && normDist < 0.45) {
                return true;
            } else if (archetype == 5 && normDist < 0.60) {
                return true;
            }
        }
        return false;
    }

    public static boolean isOceanBiomeFootprintOnLayout(int x, int z, CellularIslandDensityFunction.IslandLayout layout, int cellSize) {
        int archetype = layout.archetype;
        if (archetype != 4 && archetype != 1 && archetype != 5) {
            return false;
        }

        IslandLayout.WarpedPoint warp = IslandLayout.warpedPoint(x, z, cellSize);
        double dx = warp.wx - layout.centerX;
        double dz = warp.wz - layout.centerZ;
        double distSq = dx * dx + dz * dz;
        if (distSq > layout.baseRadius * layout.baseRadius * IslandLayout.MAX_SHAPE_SCALE_SQ) {
            return false;
        }

        double dist = Math.sqrt(distSq);
        double angle = Math.atan2(dz, dx);
        double phase1 = ((layout.cellHash >> 16) & 0xFF) * 0.025;
        double phase2 = ((layout.cellHash >> 24) & 0xFF) * 0.025;
        double shapeMod = CellularIslandDensityFunction.getShapeMod(archetype, angle, phase1, phase2);
        double effectiveRadius = layout.baseRadius * shapeMod;
        if (dist >= effectiveRadius) {
            return false;
        }

        double normDist = dist / effectiveRadius;
        if (archetype == 4) {
            return normDist < 0.70;
        } else if (archetype == 1) {
            return normDist < 0.45;
        } else {
            return normDist < 0.60;
        }
    }
}
