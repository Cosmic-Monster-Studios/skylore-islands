package com.skylore.islands.worldgen;

import com.skylore.islands.config.SkyloreConfig;
import com.skylore.islands.worldgen.density.CellularIslandDensityFunction;
import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.PoolElementStructurePiece;
import net.minecraft.world.level.levelgen.structure.StructurePiece;
import net.minecraft.world.level.levelgen.structure.pools.StructureTemplatePool;
import net.minecraft.world.level.levelgen.structure.structures.JigsawStructure;

import java.util.List;
import java.util.Set;

/**
 * Size class and placement rules for structures on sky islands.
 * Small/medium structures may sit on any island. Huge footprints only generate on mega continents.
 * Open void is only for structures in {@code #skylore_islands:void_craft} and crash-island paste.
 * Jigsaw structures in that tag float: they start in open sky, clear of every island, and nowhere
 * else. Dungeons, airships, and boats that are not in the tag sit on islands.
 */
public final class StructureIslandPolicy {
    private StructureIslandPolicy() {}

    /** Jigsaw max_distance_from_center at or above this is treated as huge even without a name match. */
    public static final int HUGE_JIGSAW_DISTANCE = 112;

    /** Airships / boats are pinned around this Y in open void. */
    public static final int AIRBORNE_START_Y = 170;

    /** Void stubs below this are treated as vanilla-height stragglers, not flying craft. */
    public static final int AIRBORNE_MIN_Y = 140;

    /** Open-void blocks this far below the airship band are still part of a flying hull. */
    public static final int VOID_HULL_MIN_Y = 110;

    /** How far below island altitude a ground/buried piece may sit (foundations, mines, bowls). */
    public static final int SURFACE_SLACK = 48;

    /** Extra horizontal reach past the island rim for overhanging wings / eaves. */
    public static final int OVERHANG_BLOCKS = 160;

    /** Clear sky a floating structure needs past its own reach, so no piece ends up inside an island rim. */
    public static final int OPEN_SKY_MARGIN = 16;

    /** Column spacing when checking that sky is clear. Tighter than the smallest islets. */
    private static final int OPEN_SKY_STEP = 8;

    public static final TagKey<Structure> VOID_CRAFT_TAG = TagKey.create(
            Registries.STRUCTURE, ResourceLocation.fromNamespaceAndPath("skylore_islands", "void_craft"));
    public static final TagKey<Structure> MEGA_ONLY_TAG = TagKey.create(
            Registries.STRUCTURE, ResourceLocation.fromNamespaceAndPath("skylore_islands", "mega_only"));

    private static final ThreadLocal<Boolean> ALLOW_VOID_PLACEMENT = ThreadLocal.withInitial(() -> false);
    /** Set by jigsaw adapter when a void-craft stub is produced; consumed by StructureMixin. */
    private static final ThreadLocal<Boolean> VOID_CRAFT_STUB = ThreadLocal.withInitial(() -> false);
    private static final ThreadLocal<IslandLayout.LayoutSlot> NEAR_ISLAND_CACHE = ThreadLocal.withInitial(IslandLayout.LayoutSlot::new);

    /** Overall box of the structure start currently being placed on this thread, or null. */
    private static final ThreadLocal<BoundingBox> PLACING = new ThreadLocal<>();

    /** Whether the structure start being placed on this thread floats in open sky. */
    private static final ThreadLocal<Boolean> PLACING_FLOATING = ThreadLocal.withInitial(() -> false);

    public static void beginStructurePlacement(BoundingBox box, boolean floating) {
        PLACING.set(box);
        PLACING_FLOATING.set(floating);
    }

    public static void endStructurePlacement() {
        PLACING.remove();
        PLACING_FLOATING.remove();
    }

    public static BoundingBox activePlacementBox() {
        return PLACING.get();
    }

    public static void allowVoidPlacement(boolean on) {
        ALLOW_VOID_PLACEMENT.set(on);
    }

    public static void markVoidCraftStub(boolean on) {
        VOID_CRAFT_STUB.set(on);
    }

    public static void clearVoidCraftStub() {
        VOID_CRAFT_STUB.remove();
    }

    public static boolean isAirbornePool(String poolName) {
        return contains(poolName, "airship", "blimp", "corsair", "sky_village", "flying", "zeppelin",
                "air_balloon", "sky_structure", "skyship", "air_ship", "skyvillage", "castle_in_the_sky", "balloon");
    }

    /** Watercraft that may float in open void instead of sitting on land. Not vanilla shipwrecks (those stay in bowls). */
    public static boolean isVoidCraftPool(String poolName) {
        return contains(poolName, "boat", "raft", "barge", "galleon", "schooner", "skiff", "rowboat");
    }

    public static boolean isVoidTolerantPool(String poolName) {
        return isAirbornePool(poolName) || isVoidCraftPool(poolName);
    }

    public static boolean isHugeJigsaw(String poolName, int maxDistanceFromCenter) {
        if (isVoidTolerantPool(poolName)) {
            return false;
        }
        if (maxDistanceFromCenter >= HUGE_JIGSAW_DISTANCE) {
            return true;
        }
        return isHugePoolName(poolName);
    }

    public static boolean isHugePoolName(String poolName) {
        if (poolName == null || poolName.isEmpty()) {
            return false;
        }
        if (poolName.startsWith("cataclysm:") || poolName.contains(":cataclysm/") || poolName.contains("cataclysm:")) {
            return true;
        }
        return contains(poolName,
                "mechanical_nest",
                "heavenly_challenger",
                "heavenly_conqueror",
                "heavenly_rider",
                "aviary",
                "mining_complex",
                "mining_system",
                "scorched_mines",
                "keep_kayra",
                "thornborn",
                "wailing_halls",
                "shiraz",
                "cerene",
                "illager_fort",
                "plague_asylum",
                "asylum",
                "foundry",
                "mansion",
                "woodland",
                "citadel",
                "acropolis",
                "colosseum",
                "coliseum",
                "ancient_factory",
                "ancient_city",
                "betterstronghold",
                "better_stronghold",
                "burning_arena",
                "bastion",
                "sunken_city");
    }

    public static boolean isMegaIslandAt(int blockX, int blockZ) {
        CellularIslandDensityFunction.IslandLayout layout = CellularIslandDensityFunction.layoutContaining(blockX, blockZ);
        return layout != null && layout.mega;
    }

    /** Huge ground structures skip this chunk unless it sits on a mega continent. */
    public static boolean rejectHugeHere(String poolName, int maxDistanceFromCenter, int blockX, int blockZ) {
        return isHugeJigsaw(poolName, maxDistanceFromCenter) && !isMegaIslandAt(blockX, blockZ);
    }

    public static boolean rejectHugeHere(String poolName, int maxDistanceFromCenter, int blockX, int blockZ,
            Structure structure, RegistryAccess access) {
        if (isMegaOnly(structure, access) && !isMegaIslandAt(blockX, blockZ)) {
            return true;
        }
        return rejectHugeHere(poolName, maxDistanceFromCenter, blockX, blockZ);
    }

    public static boolean isVoidCraft(Structure structure, RegistryAccess access) {
        return holderIn(structure, access, VOID_CRAFT_TAG);
    }

    public static boolean isMegaOnly(Structure structure, RegistryAccess access) {
        return holderIn(structure, access, MEGA_ONLY_TAG);
    }

    /**
     * Structures that start in open sky and nowhere else: jigsaws in the void-craft tag. Other
     * void craft (a house cantilevered off a rim) still starts on an island.
     */
    public static boolean floatsInOpenSky(Structure structure, RegistryAccess access) {
        return structure instanceof JigsawStructure && isVoidCraft(structure, access);
    }

    public static boolean floatsInOpenSky(Holder<Structure> structure) {
        return structure.is(VOID_CRAFT_TAG) && structure.value() instanceof JigsawStructure;
    }

    /**
     * Whether a floating structure reaching {@code reach} blocks from this column in every
     * direction stays clear of all islands. Layout lookups only, so it is cheap enough to run
     * before any piece is laid out.
     */
    public static boolean hasOpenSky(int blockX, int blockZ, int reach) {
        if (CellularIslandDensityFunction.hasIslandColumn(blockX, blockZ)) {
            return false;
        }
        int span = Math.max(0, reach) + OPEN_SKY_MARGIN;
        for (int dx = -span; dx <= span; dx += OPEN_SKY_STEP) {
            for (int dz = -span; dz <= span; dz += OPEN_SKY_STEP) {
                if (CellularIslandDensityFunction.hasIslandColumn(blockX + dx, blockZ + dz)) {
                    return false;
                }
            }
        }
        return true;
    }

    /** Tag only. Name heuristics must not send airships/boats into open void. */
    public static boolean isVoidTolerant(Structure structure, RegistryAccess access, String poolName) {
        return isVoidCraft(structure, access);
    }

    public static boolean isVoidTolerantId(String id) {
        return isVoidTolerantPool(id);
    }

    private static String structureId(Structure structure, RegistryAccess access) {
        if (structure == null || access == null) {
            return "";
        }
        Registry<Structure> registry = access.registryOrThrow(Registries.STRUCTURE);
        return registry.getResourceKey(structure)
                .map(key -> key.location().toString().toLowerCase())
                .orElse("");
    }

    private static boolean holderIn(Structure structure, RegistryAccess access, TagKey<Structure> tag) {
        if (structure == null || access == null) {
            return false;
        }
        Registry<Structure> registry = access.registryOrThrow(Registries.STRUCTURE);
        return registry.getResourceKey(structure)
                .flatMap(registry::getHolder)
                .map(holder -> holder.is(tag))
                .orElse(false);
    }

    /**
     * Structure types that never generate on an island: they write their terrain straight into the chunk
     * ({@code ChunkAccess.setBlockState}), past every piece filter, and dig deeper than an island is thick.
     * Biomes We've Gone's large lake (its {@code large_cold_lake} structure) is 20 to 30 across and 96 to 128 deep.
     * Matched by id, so nothing here needs the mod to be loaded.
     */
    private static final Set<String> NEVER_ON_ISLANDS_TYPES = Set.of("biomeswevegone:large_lake");

    /** True for a structure whose type is in {@link #NEVER_ON_ISLANDS_TYPES}. */
    public static boolean neverOnIslands(Structure structure) {
        if (structure == null) {
            return false;
        }
        ResourceLocation type = BuiltInRegistries.STRUCTURE_TYPE.getKey(structure.type());
        return type != null && isNeverOnIslandsType(type.toString());
    }

    static boolean isNeverOnIslandsType(String typeId) {
        return NEVER_ON_ISLANDS_TYPES.contains(typeId);
    }

    /**
     * Whether a generation stub may exist here. Ground structures must be on an island
     * (surface, buried in stone, or in a water bowl). Open void is only for tagged void craft.
     */
    public static boolean allowsGenerationStub(int x, int y, int z, int surfaceY) {
        return allowsGenerationStub(x, y, z, surfaceY, null, null);
    }

    public static boolean allowsGenerationStub(int x, int y, int z, int surfaceY,
            Structure structure, RegistryAccess access) {
        CellularIslandDensityFunction.IslandLayout layout = CellularIslandDensityFunction.layoutContaining(x, z);
        if (layout == null) {
            // Fail closed: high Y alone is not enough (mods often use absolute Y ~150+).
            boolean voidCraft = isVoidCraft(structure, access) || Boolean.TRUE.equals(VOID_CRAFT_STUB.get());
            return y >= AIRBORNE_MIN_Y && voidCraft;
        }
        if (neverOnIslands(structure)) {
            return false;
        }
        if (y >= surfaceY - SURFACE_SLACK || y >= layout.altitude - SURFACE_SLACK) {
            return true;
        }
        if (CellularIslandDensityFunction.isInsideIslandStone(x, y, z)) {
            return true;
        }
        CellularIslandDensityFunction.WaterColumn water = CellularIslandDensityFunction.waterColumnAt(x, z);
        return water != null && y >= water.seabedY - 4;
    }

    /**
     * Block-level filter: keep on-island buildings and nest overhangs, strip lamp posts
     * dangling under the plug and vanilla-Y fragments in open void.
     * Does not use a 2D column-only allow (that sliced Mechanical Nest wings).
     * Open-void hull blocks are only allowed while a floating structure is being placed or a
     * void-craft / crash-island paste is active.
     */
    public static boolean allowsPlacement(int x, int y, int z) {
        if (Boolean.TRUE.equals(ALLOW_VOID_PLACEMENT.get())) {
            return true;
        }

        CellularIslandDensityFunction.IslandLayout layout = CellularIslandDensityFunction.layoutContaining(x, z);
        if (layout != null) {
            if (y >= layout.altitude - SURFACE_SLACK) {
                return true;
            }
            if (CellularIslandDensityFunction.isInsideIslandStone(x, y, z)) {
                return true;
            }
            CellularIslandDensityFunction.WaterColumn water = CellularIslandDensityFunction.waterColumnAt(x, z);
            if (water != null && y >= water.seabedY - 4 && y <= water.waterLevel + 16) {
                return true;
            }
            // A building on a lower island can reach under the rim of a higher one.
            return overhangsAnIsland(x, y, z);
        }

        // Open-void hulls only for a floating structure, a tagged void-craft stub or a crash-island paste.
        // The stub flag is gone by the time blocks are placed, so floating structures carry their own.
        if (y >= VOID_HULL_MIN_Y
                && (Boolean.TRUE.equals(PLACING_FLOATING.get())
                || Boolean.TRUE.equals(VOID_CRAFT_STUB.get()) || Boolean.TRUE.equals(ALLOW_VOID_PLACEMENT.get()))) {
            return true;
        }

        // Near-island overhangs (Mechanical Nest wings, eaves) below the hull band.
        CellularIslandDensityFunction.IslandLayout nearby = nearbyIsland(x, z);
        if (nearby != null && y >= nearby.altitude - SURFACE_SLACK) {
            long dx = x - nearby.centerX;
            long dz = z - nearby.centerZ;
            long maxDist = nearby.baseRadius + OVERHANG_BLOCKS;
            if (dx * dx + dz * dz <= maxDist * maxDist) {
                return true;
            }
        }
        return overhangsAnIsland(x, y, z);
    }

    /** How far from an island's real edge a building may hang over the void, sampled in these steps. */
    private static final int[] OVERHANG_RINGS = {16, 32, 48, 64};
    private static final Integer NO_ISLAND_IN_REACH = Integer.MAX_VALUE;
    private static final ThreadLocal<LongKeyedCache<Integer>> LOWEST_IN_REACH = ThreadLocal.withInitial(() -> new LongKeyedCache<>(4096));

    /**
     * True when the block hangs off an island next to it. Measured from land that is really there, because an island's
     * rim reaches well past its base radius and a mega island's centre can be two cells away.
     */
    private static boolean overhangsAnIsland(int x, int y, int z) {
        LongKeyedCache<Integer> cache = LOWEST_IN_REACH.get();
        cache.validate(IslandLayout.columnStamp());
        long key = ((long) x << 32) ^ (z & 0xffffffffL);
        Integer lowest = cache.get(key);
        if (lowest == null) {
            lowest = lowestIslandInReach(x, z);
            cache.put(key, lowest);
        }
        return !lowest.equals(NO_ISLAND_IN_REACH) && y >= lowest - SURFACE_SLACK;
    }

    private static Integer lowestIslandInReach(int x, int z) {
        int lowest = NO_ISLAND_IN_REACH;
        for (int r : OVERHANG_RINGS) {
            for (int ox = -1; ox <= 1; ox++) {
                for (int oz = -1; oz <= 1; oz++) {
                    CellularIslandDensityFunction.IslandLayout layout = ox == 0 && oz == 0 ? null
                            : CellularIslandDensityFunction.layoutContaining(x + ox * r, z + oz * r);
                    if (layout != null) {
                        lowest = Math.min(lowest, layout.altitude);
                    }
                }
            }
        }
        return lowest;
    }

    /** Largest share of a structure's footprint that may sit over open void. */
    public static final double MAX_VOID_FOOTPRINT = 0.05;
    /** Footprint sample spacing in blocks. */
    private static final int FOOTPRINT_STEP = 6;

    /** Real ground height at a column; the world floor for open void. */
    @FunctionalInterface
    public interface SurfaceSampler {
        int surfaceAt(int x, int z);
    }

    /**
     * Share of the pieces' footprint columns with no ground under them. Pieces are sampled, not the
     * overall box, so L-shaped and spread-out structures are not penalised for empty box corners.
     * Uses the generated surface rather than the island outline: the outline reaches past where the
     * rim terrain thins out, so a structure could hang over sky while still "inside" it.
     */
    public static double voidFootprintShare(List<StructurePiece> pieces, SurfaceSampler surface, int floorY) {
        int samples = 0;
        int voids = 0;
        for (StructurePiece piece : pieces) {
            BoundingBox box = piece.getBoundingBox();
            for (int x = box.minX(); x <= box.maxX(); x += FOOTPRINT_STEP) {
                for (int z = box.minZ(); z <= box.maxZ(); z += FOOTPRINT_STEP) {
                    samples++;
                    if (surface.surfaceAt(x, z) <= floorY) {
                        voids++;
                    }
                }
            }
            // Always include the far corner so thin pieces along an edge are seen.
            samples++;
            if (surface.surfaceAt(box.maxX(), box.maxZ()) <= floorY) {
                voids++;
            }
        }
        return samples == 0 ? 0.0 : (double) voids / samples;
    }

    /** A piece counts as standing in the island's surface layer when its box reaches from this far under the ground... */
    public static final int FEATURE_BAND_BELOW = 8;
    /** ...to this far over it (a piece wholly higher, like a fortress bridge, doesn't). */
    public static final int FEATURE_BAND_ABOVE = 2;
    /** Blocks kept between a piece's box and a feature's footprint. */
    public static final double FEATURE_MARGIN = 2.0;

    /**
     * True when any piece meets an island feature. A piece standing in the island's surface layer is rejected on any
     * feature footprint: a pond or river out to its bank (a waterfall's catch pool too), a spring chain, a sinkhole's
     * lip, a gorge's cut ({@link IslandFeatures#featureNear}, the footprint index) or a tor's reach
     * ({@link IslandFeatures#torNear}, outside that index), and on a waterfall's ledge. A piece buried deeper is
     * rejected only where its box reaches the volume of a feature that cuts that deep: a sinkhole's shaft, a gorge, a
     * river valley's bed or a waterfall's ledge ({@link IslandFeatures#deepFeatureNear}); a sinkhole cuts 20 to 35
     * blocks down and a gorge 12 to 25, so a buried chamber beside one would open into its wall. A piece wholly above
     * the surface layer (a bridge) passes.
     * <p>
     * The surface layer reaches from FEATURE_BAND_BELOW under the lowest ground to FEATURE_BAND_ABOVE over the highest,
     * sampled at the piece's centre and four corners: a centre over a sinkhole, gorge floor or river valley alone would
     * make a piece on the rim look like it floats above the ground. Off the island only when every sample is void. The
     * footprint queries run first, and the five ground samples (a full noise column each in game) only for a piece a
     * feature comes near, at the structure start, never per block. The layout salt must be bound for the level.
     */
    public static boolean piecesMeetFeature(List<StructurePiece> pieces, SurfaceSampler surface, int floorY) {
        for (StructurePiece piece : pieces) {
            BoundingBox box = piece.getBoundingBox();
            double reach = boxReach(box.minX(), box.minZ(), box.maxX(), box.maxZ());
            int cx = (box.minX() + box.maxX()) >> 1;
            int cz = (box.minZ() + box.maxZ()) >> 1;
            boolean surfaceFeature = IslandFeatures.featureNear(cx, cz, reach) || IslandFeatures.torNear(cx, cz, reach)
                    || Volcano.craterNear(cx, cz, reach);
            boolean deepFeature = !surfaceFeature && IslandFeatures.deepFeatureNear(cx, cz, reach, box.minY(), box.maxY());
            if (!surfaceFeature && !deepFeature) {
                continue;
            }
            int low = Integer.MAX_VALUE;
            int high = Integer.MIN_VALUE;
            int[] xs = {cx, box.minX(), box.maxX(), box.minX(), box.maxX()};
            int[] zs = {cz, box.minZ(), box.minZ(), box.maxZ(), box.maxZ()};
            for (int i = 0; i < xs.length; i++) {
                int g = surface.surfaceAt(xs[i], zs[i]);
                if (g > floorY) {
                    low = Math.min(low, g);
                    high = Math.max(high, g);
                }
            }
            if (high == Integer.MIN_VALUE || box.minY() > high + FEATURE_BAND_ABOVE) {
                continue;
            }
            if (box.maxY() >= low - FEATURE_BAND_BELOW
                    || deepFeature || IslandFeatures.deepFeatureNear(cx, cz, reach, box.minY(), box.maxY())) {
                return true;
            }
        }
        return false;
    }

    /**
     * True when a feature footprint comes within {@link #FEATURE_MARGIN} of the block box (inclusive bounds), measured
     * from the box's centre column with half its diagonal as reach: a circle around the box, so never less than the box.
     */
    public static boolean boxMeetsFeature(int minX, int minZ, int maxX, int maxZ) {
        double reach = boxReach(minX, minZ, maxX, maxZ);
        int cx = (minX + maxX) >> 1;
        int cz = (minZ + maxZ) >> 1;
        return IslandFeatures.featureNear(cx, cz, reach) || IslandFeatures.torNear(cx, cz, reach)
                || Volcano.craterNear(cx, cz, reach);
    }

    /**
     * Whether a structure start stands on a shattered, spire or geode island: the start column, then the box that
     * holds every piece (its centre and corners), checked once per start. Floating void-craft starts are exempt on
     * purpose: they are only placed where {@link #hasOpenSky} finds no island column within their reach, so they
     * never meet any island, these three included.
     */
    public static boolean startOnBlockedIsland(int startX, int startZ, List<StructurePiece> pieces) {
        if (IslandType.structureBlockedAt(startX, startZ)) {
            return true;
        }
        int minX = Integer.MAX_VALUE;
        int minZ = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE;
        int maxZ = Integer.MIN_VALUE;
        for (StructurePiece piece : pieces) {
            BoundingBox box = piece.getBoundingBox();
            minX = Math.min(minX, box.minX());
            minZ = Math.min(minZ, box.minZ());
            maxX = Math.max(maxX, box.maxX());
            maxZ = Math.max(maxZ, box.maxZ());
        }
        return minX <= maxX && boxOnBlockedIsland(minX, minZ, maxX, maxZ);
    }

    /**
     * True when the box's centre or any corner column sits on a shattered, spire or geode island, which keep every
     * structure off.
     */
    public static boolean boxOnBlockedIsland(int minX, int minZ, int maxX, int maxZ) {
        return IslandType.structureBlockedAt((minX + maxX) >> 1, (minZ + maxZ) >> 1)
                || IslandType.structureBlockedAt(minX, minZ) || IslandType.structureBlockedAt(maxX, minZ)
                || IslandType.structureBlockedAt(minX, maxZ) || IslandType.structureBlockedAt(maxX, maxZ);
    }

    /** Half the box's diagonal plus {@link #FEATURE_MARGIN}: the reach of a circle around the box from its centre column. */
    private static double boxReach(int minX, int minZ, int maxX, int maxZ) {
        return Math.hypot(maxX - minX + 1, maxZ - minZ + 1) * 0.5 + FEATURE_MARGIN;
    }

    /** Sink at most this far when settling a floating structure onto the ground. */
    public static final int MAX_SETTLE = 40;

    /**
     * How far to lower a rigid jigsaw structure so its base meets the ground instead of floating over
     * the low side of uneven terrain. Our jigsaw adapter anchors at the highest nearby surface and the
     * beard fill is off (it grew legs into the void), so wide rigid builds hovered. Settles onto the
     * lower quartile of the ground under the pieces; returns 0 when nothing should move.
     */
    public static int settleDepth(List<StructurePiece> pieces, SurfaceSampler surface, int floorY) {
        int minY = Integer.MAX_VALUE;
        List<Integer> heights = new java.util.ArrayList<>();
        for (StructurePiece piece : pieces) {
            if (!(piece instanceof PoolElementStructurePiece pool)
                    || pool.getElement().getProjection() != StructureTemplatePool.Projection.RIGID) {
                // Terrain-following pieces (village roads and houses) already sit on the ground.
                return 0;
            }
            BoundingBox box = piece.getBoundingBox();
            minY = Math.min(minY, box.minY());
            for (int x = box.minX(); x <= box.maxX(); x += FOOTPRINT_STEP) {
                for (int z = box.minZ(); z <= box.maxZ(); z += FOOTPRINT_STEP) {
                    int y = surface.surfaceAt(x, z);
                    if (y > floorY) {
                        heights.add(y);
                    }
                }
            }
        }
        if (heights.isEmpty()) {
            return 0;
        }
        java.util.Collections.sort(heights);
        int ground = heights.get(heights.size() / 4);
        int gap = minY - ground;
        return gap > 2 ? Math.min(gap, MAX_SETTLE) : 0;
    }

    private static CellularIslandDensityFunction.IslandLayout nearbyIsland(int x, int z) {
        long key = CellularIslandDensityFunction.worldSeed() ^ CellularIslandDensityFunction.layoutSalt()
                ^ ChunkPos.asLong(x >> 4, z >> 4);
        IslandLayout.LayoutSlot cache = NEAR_ISLAND_CACHE.get();
        if (cache.key == key) {
            return cache.layout;
        }
        CellularIslandDensityFunction.IslandLayout found = scanAdjacentCells(x, z);
        cache.key = key;
        cache.layout = found;
        return found;
    }

    private static CellularIslandDensityFunction.IslandLayout scanAdjacentCells(int x, int z) {
        int cellSize = SkyloreConfig.cellSize();
        int[] cell = CellularIslandDensityFunction.cellOfWarped(x, z, cellSize);
        int minAlt = SkyloreConfig.minIslandAltitude();
        int maxAlt = SkyloreConfig.maxIslandAltitude();
        int minRad = SkyloreConfig.minIslandRadius();
        int maxRad = SkyloreConfig.maxIslandRadius();
        CellularIslandDensityFunction.IslandLayout best = null;
        double bestDist = Double.MAX_VALUE;
        for (int ox = -1; ox <= 1; ox++) {
            for (int oz = -1; oz <= 1; oz++) {
                CellularIslandDensityFunction.IslandLayout layout = CellularIslandDensityFunction.layoutForCell(
                        cell[0] + ox, cell[1] + oz, cellSize, minAlt, maxAlt, minRad, maxRad);
                if (layout == null) {
                    continue;
                }
                double dx = (double) layout.centerX - x;
                double dz = (double) layout.centerZ - z;
                double dist = dx * dx + dz * dz;
                if (dist < bestDist) {
                    bestDist = dist;
                    best = layout;
                }
            }
        }
        return best;
    }

    private static boolean contains(String haystack, String... needles) {
        if (haystack == null || haystack.isEmpty()) {
            return false;
        }
        for (String needle : needles) {
            if (haystack.contains(needle)) {
                return true;
            }
        }
        return false;
    }
}
