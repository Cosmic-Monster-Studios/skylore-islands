package com.skylore.islands.feature;

import com.mojang.serialization.Codec;
import com.skylore.islands.worldgen.ArchwayIsland;
import com.skylore.islands.worldgen.AtollIsland;
import com.skylore.islands.worldgen.CascadeIsland;
import com.skylore.islands.worldgen.CenoteIsland;
import com.skylore.islands.worldgen.ChainedIsland;
import com.skylore.islands.worldgen.DarkSpaceLights;
import com.skylore.islands.worldgen.FossilIsland;
import com.skylore.islands.worldgen.GeodeIsland;
import com.skylore.islands.worldgen.HoneycombIsland;
import com.skylore.islands.worldgen.IslandFeatures;
import com.skylore.islands.worldgen.IslandLayoutBinder;
import com.skylore.islands.worldgen.IslandScope;
import com.skylore.islands.worldgen.IslandType;
import com.skylore.islands.worldgen.MesaIsland;
import com.skylore.islands.worldgen.PaddyIsland;
import com.skylore.islands.worldgen.RootedIsland;
import com.skylore.islands.worldgen.SkyCaches;
import com.skylore.islands.worldgen.StormcapIsland;
import com.skylore.islands.worldgen.ToadstoolIsland;
import com.skylore.islands.worldgen.Volcano;
import com.skylore.islands.worldgen.VolcanoSurface;
import com.skylore.islands.worldgen.density.CellularIslandDensityFunction;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.BeehiveBlock;
import net.minecraft.world.level.block.BigDripleafBlock;
import net.minecraft.world.level.block.CaveVines;
import net.minecraft.world.level.block.GrowingPlantHeadBlock;
import net.minecraft.world.level.block.LightBlock;
import net.minecraft.world.level.block.SmallDripleafBlock;
import net.minecraft.world.level.block.BushBlock;
import net.minecraft.world.level.block.CampfireBlock;
import net.minecraft.world.level.block.DoublePlantBlock;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.entity.BeehiveBlockEntity;
import net.minecraft.world.level.block.entity.BrushableBlockEntity;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.feature.Feature;
import net.minecraft.world.level.levelgen.feature.FeaturePlaceContext;
import net.minecraft.world.level.levelgen.feature.configurations.NoneFeatureConfiguration;

import java.util.Arrays;
import java.util.SplittableRandom;

/**
 * One lightweight decoration feature for the things that are placed block by block at chunk generation rather than
 * shaped by the density: rock tors, calcite spring rims, and waterfall water later. It runs once per chunk
 * ({@code top_layer_modification}, no placement modifiers), asks {@link IslandFeatures#sitesTouchingChunk} which
 * sites reach the chunk, and returns false at once when there are none, which is most chunks.
 *
 * <p>Rules every decoration kind follows:
 * <ul>
 * <li><b>Write only inside the chunk being decorated.</b> A site that spans chunks is finished by each chunk's own
 *     pass, so nothing relies on pass order or on the 3x3 write limit.</li>
 * <li><b>Be a pure function of the site and the block position</b> (hashes of the position and the site's seed,
 *     never the shared world random), so the halves in two chunks line up.</li>
 * <li><b>Read only what the passes can't change.</b> A neighbouring chunk's pass may already have written its half,
 *     so heights come from the ground under the frozen WORLD_SURFACE_WG heightmap ({@link #groundBelow}), never from
 *     anything above it. A pass that replaces a ground block in place leaves that ground's height as it was, and a
 *     column whose ground block is gone (carved) counts as no ground at all.</li>
 * </ul>
 *
 * <p>To add a kind: give its generator in {@code IslandFeatures} a site type stored in block space (HEADING = x,
 * EXTRA_B = z of the centre column, EXTRA_A a seed), list the type in {@link IslandFeatures#isDecorType}, widen
 * {@link IslandFeatures#DECOR_PAD} or the reach used by {@code sitesTouchingChunk} if its footprint is larger, and add
 * a {@code case} in {@link #placeSite}.
 */
public class IslandDecorFeature extends Feature<NoneFeatureConfiguration> {

    public IslandDecorFeature(Codec<NoneFeatureConfiguration> codec) {
        super(codec);
    }

    @Override
    public boolean place(FeaturePlaceContext<NoneFeatureConfiguration> context) {
        WorldGenLevel level = context.level();
        if (!IslandScope.isIslandLevel(level)) {
            return false;
        }
        ServerLevel server = level.getLevel();
        // Decoration runs on a worker thread, whose layout binding is its own: bind for this level, put it back after.
        long saved = CellularIslandDensityFunction.layoutSalt();
        IslandLayoutBinder.bindFromLevel(server);
        try {
            BlockPos origin = context.origin();
            int chunkMinX = origin.getX() & ~15;
            int chunkMinZ = origin.getZ() & ~15;
            double[] sites = IslandFeatures.sitesTouchingChunk(chunkMinX >> 4, chunkMinZ >> 4);
            boolean nether = Level.NETHER.equals(server.dimension());
            boolean vents = !nether && placeVents(level, chunkMinX, chunkMinZ);
            vents |= !nether && placeGeodeDecor(level, chunkMinX, chunkMinZ);
            vents |= !nether && placeTypedDecor(level, chunkMinX, chunkMinZ);
            if (sites.length == 0) {
                return vents;
            }
            // Each site is placed by its own pass over its own columns; a column two records share (a rim between two
            // pools) gets the same block from both, so the order doesn't matter.
            boolean placed = vents;
            for (int o = 0; o < sites.length; o += IslandFeatures.STRIDE) {
                placed |= placeSite(level, chunkMinX, chunkMinZ, sites, o, nether);
            }
            return placed;
        } finally {
            CellularIslandDensityFunction.setLayoutSalt(saved);
        }
    }

    /** Places the part of one site inside the chunk. The one place that knows every decoration kind. */
    private static boolean placeSite(WorldGenLevel level, int chunkMinX, int chunkMinZ, double[] s, int o, boolean nether) {
        return switch (IslandFeatures.Type.of(s[o + IslandFeatures.TYPE])) {
            case TOR -> placeTor(level, chunkMinX, chunkMinZ, (int) s[o + IslandFeatures.HEADING],
                    (int) s[o + IslandFeatures.EXTRA_B], (int) s[o + IslandFeatures.EXTRA_A], nether);
            case SPRING -> placeSpringRim(level, chunkMinX, chunkMinZ, s, o, nether);
            default -> false;
        };
    }

    // ---- geode clusters --------------------------------------------------------------------------------------

    /** The clusters and the lights of the geodes reaching this chunk. Nothing to do, after five lookups, for most chunks. */
    private static boolean placeGeodeDecor(WorldGenLevel level, int chunkMinX, int chunkMinZ) {
        CellularIslandDensityFunction.IslandLayout[] geodes = GeodeIsland.geodesNearChunk(chunkMinX >> 4, chunkMinZ >> 4);
        if (geodes.length == 0) {
            return false;
        }
        boolean placed = placeGeodeClusters(level, geodes, chunkMinX, chunkMinZ);
        return placeGeodeLights(level, geodes, chunkMinX, chunkMinZ) | placed;
    }

    /**
     * Amethyst clusters and buds on the open faces of the budding amethyst in {@code geodes}, as
     * {@link GeodeIsland#clusterFor} picks them. A budding block just outside the chunk still gets the clusters that
     * fall inside it, and a cluster only goes where the budding block really is one and the face is open.
     */
    private static boolean placeGeodeClusters(WorldGenLevel level, CellularIslandDensityFunction.IslandLayout[] geodes,
            int chunkMinX, int chunkMinZ) {
        int[] budding = GeodeIsland.buddingNearChunk(geodes, chunkMinX >> 4, chunkMinZ >> 4);
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        boolean placed = false;
        for (int i = 0; i < budding.length; i += 3) {
            int x = budding[i];
            int y = budding[i + 1];
            int z = budding[i + 2];
            CellularIslandDensityFunction.IslandLayout l = com.skylore.islands.worldgen.IslandLayout.layoutContaining(x, z);
            if (l == null || !level.getBlockState(pos.set(x, y, z)).is(Blocks.BUDDING_AMETHYST)) {
                continue;
            }
            for (Direction face : Direction.values()) {
                int cx = x + face.getStepX();
                int cz = z + face.getStepZ();
                if ((cx & ~15) != chunkMinX || (cz & ~15) != chunkMinZ) {
                    continue;
                }
                BlockState cluster = GeodeIsland.clusterFor(l, x, y, z, face);
                if (cluster != null && level.getBlockState(pos.set(cx, y + face.getStepY(), cz)).isAir()) {
                    level.setBlock(pos, cluster, 2);
                    placed = true;
                }
            }
        }
        return placed;
    }

    /**
     * The chamber lights of {@code geodes} inside this chunk (see {@link GeodeIsland#lightSites}): each goes in only where
     * its block is still open and the face it sits on is solid, so a light never floats or replaces anything. Their
     * blocks lie apart from the clusters', so the order of the two doesn't matter.
     */
    private static boolean placeGeodeLights(WorldGenLevel level, CellularIslandDensityFunction.IslandLayout[] geodes,
            int chunkMinX, int chunkMinZ) {
        int[] lights = GeodeIsland.lightsInChunk(geodes, chunkMinX >> 4, chunkMinZ >> 4);
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        boolean placed = false;
        for (int i = 0; i < lights.length; i += GeodeIsland.LIGHT_STRIDE) {
            BlockState light = GeodeIsland.lightBlock(lights[i + 3]);
            pos.set(lights[i], lights[i + 1], lights[i + 2]);
            if (GeodeIsland.lightFits(level.getBlockState(pos)) && light.canSurvive(level, pos)) {
                level.setBlock(pos, light, 2);
                placed = true;
            }
        }
        return placed;
    }

    // ---- typed islands ---------------------------------------------------------------------------------------

    /** Bit {@code 1 << type} for each type whose islands this feature decorates here. */
    private static final int DECOR_TYPES = 1 << IslandType.HONEYCOMB | 1 << IslandType.FOSSIL | 1 << IslandType.ROOTED
            | 1 << IslandType.CASCADE | 1 << IslandType.MESA | 1 << IslandType.STORMCAP | 1 << IslandType.ARCHWAY
            | 1 << IslandType.CENOTE | 1 << IslandType.TOADSTOOL | 1 << IslandType.PADDY | 1 << IslandType.ATOLL
            | 1 << IslandType.CHAINED;

    /**
     * The decoration of the typed islands reaching this chunk, each by its own type. Nothing to do, after one compare,
     * for chunks away from them.
     */
    private static boolean placeTypedDecor(WorldGenLevel level, int chunkMinX, int chunkMinZ) {
        int chunkX = chunkMinX >> 4;
        int chunkZ = chunkMinZ >> 4;
        if ((IslandType.typesNearChunk(chunkX, chunkZ) & DECOR_TYPES) == 0) {
            return false;
        }
        boolean placed = false;
        for (CellularIslandDensityFunction.IslandLayout l : IslandType.typedNearChunk(chunkX, chunkZ)) {
            placed |= switch (IslandType.of(l)) {
                case IslandType.HONEYCOMB -> placeHoneycomb(level, l, chunkX, chunkZ);
                case IslandType.FOSSIL -> placeFossil(level, l, chunkX, chunkZ);
                case IslandType.ROOTED -> placeRooted(level, l, chunkX, chunkZ);
                case IslandType.CASCADE -> placeCascade(level, l, chunkX, chunkZ);
                case IslandType.MESA -> placeMesa(level, l, chunkX, chunkZ);
                case IslandType.STORMCAP -> placeStormcap(level, l, chunkX, chunkZ);
                case IslandType.ARCHWAY -> placeArchway(level, l, chunkX, chunkZ);
                case IslandType.CENOTE -> placeCenote(level, l, chunkX, chunkZ);
                case IslandType.TOADSTOOL -> placeToadstool(level, l, chunkX, chunkZ);
                case IslandType.PADDY -> placePaddy(level, l, chunkX, chunkZ);
                case IslandType.ATOLL -> placeAtoll(level, l, chunkX, chunkZ);
                case IslandType.CHAINED -> placeChained(level, l, chunkX, chunkZ);
                default -> false;
            };
        }
        return placed;
    }

    /**
     * A honeycomb island's nests, cache and lights inside this chunk, in that order: the lights were worked out to keep
     * clear of the nests and the cache. A nest takes only a wall block (never fluid) with an open block in front.
     */
    private static boolean placeHoneycomb(WorldGenLevel level, CellularIslandDensityFunction.IslandLayout l, int chunkX,
            int chunkZ) {
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        boolean placed = false;
        int[] nests = HoneycombIsland.nestsInChunk(l, chunkX, chunkZ);
        for (int i = 0; i < nests.length; i += 4) {
            Direction facing = Direction.from2DDataValue(nests[i + 3]);
            BlockState wall = level.getBlockState(pos.set(nests[i], nests[i + 1], nests[i + 2]));
            if (wall.isAir() || !wall.getFluidState().isEmpty()
                    || !DarkSpaceLights.lightFits(level.getBlockState(pos.relative(facing)))) {
                continue;
            }
            pos.set(nests[i], nests[i + 1], nests[i + 2]);
            long[] contents = HoneycombIsland.nestContents(l, nests[i], nests[i + 1], nests[i + 2]);
            level.setBlock(pos, Blocks.BEE_NEST.defaultBlockState().setValue(BeehiveBlock.FACING, facing)
                    .setValue(BeehiveBlock.HONEY_LEVEL, (int) contents[0]), 2);
            if (level.getBlockEntity(pos) instanceof BeehiveBlockEntity hive) {
                SplittableRandom random = new SplittableRandom(contents[2]);
                for (int b = 0; b < contents[1]; b++) {
                    hive.storeBee(BeehiveBlockEntity.Occupant.create(random.nextInt(599)));
                }
            }
            placed = true;
        }
        int[] cache = HoneycombIsland.chamberFloor(l);
        if (cache.length > 0 && cache[0] >> 4 == chunkX && cache[2] >> 4 == chunkZ) {
            SkyCaches.placeOpen(level, l, cache[0], cache[1], cache[2], SkyCaches.KIND_HONEYCOMB,
                    SkyCaches.HONEYCOMB_CACHE_LOOT);
            placed = true;
        }
        int[] lights = HoneycombIsland.lightsInChunk(l, chunkX, chunkZ);
        for (int i = 0; i < lights.length; i += DarkSpaceLights.LIGHT_STRIDE) {
            BlockState light = DarkSpaceLights.lightBlock(lights[i + 3]);
            pos.set(lights[i], lights[i + 1], lights[i + 2]);
            if (DarkSpaceLights.lightFits(level.getBlockState(pos)) && light.canSurvive(level, pos)) {
                level.setBlock(pos, light, 2);
                placed = true;
            }
        }
        return placed;
    }

    /**
     * A fossil island's bones in the open, suspicious gravel and lights inside this chunk, in that order: the bones keep
     * clear of the skull, and the lights were worked out to keep off the gravel. A bone takes only air, a snow layer or
     * the island's own ground (never fluid or another mod's block); suspicious gravel takes only the room's floor block
     * and only over a solid block, so it cannot fall.
     */
    private static boolean placeFossil(WorldGenLevel level, CellularIslandDensityFunction.IslandLayout l, int chunkX,
            int chunkZ) {
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        boolean placed = false;
        int[] bones = FossilIsland.bonesInChunk(l, chunkX, chunkZ);
        for (int i = 0; i < bones.length; i += 4) {
            pos.set(bones[i], bones[i + 1], bones[i + 2]);
            BlockState there = level.getBlockState(pos);
            if (!FossilIsland.boneReplaces(there)) {
                continue;
            }
            level.setBlock(pos, Blocks.BONE_BLOCK.defaultBlockState().setValue(RotatedPillarBlock.AXIS,
                    Direction.Axis.values()[bones[i + 3]]), 2);
            placed = true;
        }
        int[] gravel = FossilIsland.gravelInChunk(l, chunkX, chunkZ);
        for (int i = 0; i < gravel.length; i += 3) {
            pos.set(gravel[i], gravel[i + 1], gravel[i + 2]);
            BlockState there = level.getBlockState(pos);
            if (!(there.is(Blocks.BONE_BLOCK) || there.is(Blocks.GRAVEL) || FossilIsland.boneReplaces(there))
                    || there.isAir() || there.is(Blocks.SNOW)
                    || !level.getBlockState(pos.below()).isFaceSturdy(level, pos.below(), Direction.UP)) {
                continue;
            }
            level.setBlock(pos, Blocks.SUSPICIOUS_GRAVEL.defaultBlockState(), 2);
            if (level.getBlockEntity(pos) instanceof BrushableBlockEntity brushable) {
                brushable.setLootTable(FossilIsland.FOSSIL_SKULL_LOOT, FossilIsland.lootSeed(l, gravel[i], gravel[i + 1],
                        gravel[i + 2]));
            }
            placed = true;
        }
        int[] lights = FossilIsland.lightsInChunk(l, chunkX, chunkZ);
        for (int i = 0; i < lights.length; i += DarkSpaceLights.LIGHT_STRIDE) {
            BlockState light = DarkSpaceLights.lightBlock(lights[i + 3]);
            pos.set(lights[i], lights[i + 1], lights[i + 2]);
            if (DarkSpaceLights.lightFits(level.getBlockState(pos)) && light.canSurvive(level, pos)) {
                level.setBlock(pos, light, 2);
                placed = true;
            }
        }
        return placed;
    }

    /**
     * A rooted island's tree, roots and cache inside this chunk, in that order. The tree takes only air, snow layers,
     * leaves and vanilla plants, and its hollow is cleared of plants. Each path column gets a mangrove root on its top
     * block, and roots under its lowest block on the rim; strands of mangrove roots tipped with hanging roots hang from
     * the lowest block of their columns, through air only. Mangrove roots step up from the ground to the hollow's doorway.
     * Heights come from the chunk: the ground under the surface heightmap and each column's lowest block.
     */
    private static boolean placeRooted(WorldGenLevel level, CellularIslandDensityFunction.IslandLayout l, int chunkX,
            int chunkZ) {
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        boolean placed = false;
        int[] tree = RootedIsland.treeInChunk(l, chunkX, chunkZ);
        for (int i = 0; i < tree.length; i += 4) {
            pos.set(tree[i], tree[i + 1], tree[i + 2]);
            BlockState there = level.getBlockState(pos);
            if (RootedIsland.treeReplaces(there)) {
                replacePlant(level, pos, there, RootedIsland.stateFor(l, tree[i + 3]));
                placed = true;
            }
        }
        int[] hollow = RootedIsland.hollowBlocks(l);
        for (int i = 0; i < hollow.length; i += 3) {
            if (hollow[i] >> 4 != chunkX || hollow[i + 2] >> 4 != chunkZ) {
                continue;
            }
            pos.set(hollow[i], hollow[i + 1], hollow[i + 2]);
            BlockState there = level.getBlockState(pos);
            if (!there.isAir() && RootedIsland.treeReplaces(there)) {
                replacePlant(level, pos, there, Blocks.AIR.defaultBlockState());
            }
        }
        BlockState root = Blocks.MANGROVE_ROOTS.defaultBlockState();
        int[] steps = RootedIsland.stepColumns(l);
        for (int i = 0; i < steps.length; i += 2) {
            int x = steps[i];
            int z = steps[i + 1];
            if (x >> 4 != chunkX || z >> 4 != chunkZ) {
                continue;
            }
            int ground = groundBelow(level, x, z, pos);
            if (ground == Integer.MIN_VALUE) {
                continue;
            }
            for (int y = ground + 1; y <= RootedIsland.stepTop(l, x, z); y++) {
                BlockState there = level.getBlockState(pos.set(x, y, z));
                if (!RootedIsland.treeReplaces(there)) {
                    break;
                }
                replacePlant(level, pos, there, root);
                placed = true;
            }
        }
        int[] paths = RootedIsland.pathsInChunk(l, chunkX, chunkZ);
        for (int i = 0; i < paths.length; i += 4) {
            int x = paths[i];
            int z = paths[i + 2];
            if (RootedIsland.rootOnTop(l, x, z)) {
                int ground = groundBelow(level, x, z, pos);
                if (ground != Integer.MIN_VALUE) {
                    BlockState there = level.getBlockState(pos.set(x, ground + 1, z));
                    if (RootedIsland.treeReplaces(there)) {
                        replacePlant(level, pos, there, root);
                        placed = true;
                    }
                }
            }
            placed |= hangRoots(level, l, x, z, pos);
        }
        int[] square = RootedIsland.canopySquare(l);
        int minX = Math.max(square[0], chunkX << 4);
        int minZ = Math.max(square[1], chunkZ << 4);
        int maxX = Math.min(square[2], (chunkX << 4) + 15);
        int maxZ = Math.min(square[3], (chunkZ << 4) + 15);
        for (int x = minX; x <= maxX; x++) {
            for (int z = minZ; z <= maxZ; z++) {
                // Path columns hung theirs above.
                if (!RootedIsland.rootPathAt(l, x, z)) {
                    placed |= hangRoots(level, l, x, z, pos);
                }
            }
        }
        int[] cache = RootedIsland.hollowFloor(l);
        if (cache[0] >> 4 == chunkX && cache[2] >> 4 == chunkZ) {
            SkyCaches.placeOpen(level, l, cache[0], cache[1], cache[2], SkyCaches.KIND_ROOTED, SkyCaches.ROOTED_CACHE_LOOT);
            placed = true;
        }
        return placed;
    }

    /**
     * A mesa's cache, on the floor of the bay halfway up its canyon, when this chunk holds it. The bay is open to the
     * sky, so a plant or snow layer may stand on the floor: a plant is cleared first (taking a double plant's other half
     * with it), a snow layer the cache takes itself, and anything else (fluid, another mod's block) leaves the cache out.
     */
    private static boolean placeMesa(WorldGenLevel level, CellularIslandDensityFunction.IslandLayout l, int chunkX,
            int chunkZ) {
        int[] cache = MesaIsland.bayFloor(l);
        if (cache[0] >> 4 != chunkX || cache[2] >> 4 != chunkZ) {
            return false;
        }
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos(cache[0], cache[1] + 1, cache[2]);
        BlockState there = level.getBlockState(pos);
        if (!there.isAir() && !there.is(Blocks.SNOW) && RootedIsland.treeReplaces(there)) {
            replacePlant(level, pos, there, Blocks.AIR.defaultBlockState());
        }
        SkyCaches.placeOpen(level, l, cache[0], cache[1], cache[2], SkyCaches.KIND_MESA, SkyCaches.MESA_CACHE_LOOT);
        return true;
    }

    /**
     * A stormcap's spire and charred trunks inside this chunk. Each is a block per position over its box, swept over the
     * part of the box in this chunk, so a trunk's stub in the next chunk is placed there whichever chunk comes first. A
     * block is placed only over air, a snow layer, a plant or the island's ground (see {@link StormcapIsland#replaces}),
     * a plant cleared with its other half.
     */
    private static boolean placeStormcap(WorldGenLevel level, CellularIslandDensityFunction.IslandLayout l, int chunkX,
            int chunkZ) {
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        boolean placed = placeBox(level, l, StormcapIsland.spireBox(l), 0, chunkX, chunkZ, pos, true);
        int[] trunks = StormcapIsland.trunkBoxes(l);
        for (int o = 0; o < trunks.length; o += 6) {
            placed |= placeBox(level, l, trunks, o, chunkX, chunkZ, pos, false);
        }
        return placed;
    }

    /** The spire's blocks ({@code spire}) or the trunks' over box {@code o} of {@code boxes}, inside this chunk. */
    private static boolean placeBox(WorldGenLevel level, CellularIslandDensityFunction.IslandLayout l, int[] boxes, int o,
            int chunkX, int chunkZ, BlockPos.MutableBlockPos pos, boolean spire) {
        int minX = Math.max(boxes[o], chunkX << 4);
        int minZ = Math.max(boxes[o + 2], chunkZ << 4);
        int maxX = Math.min(boxes[o + 3], (chunkX << 4) + 15);
        int maxZ = Math.min(boxes[o + 5], (chunkZ << 4) + 15);
        boolean placed = false;
        for (int x = minX; x <= maxX; x++) {
            for (int z = minZ; z <= maxZ; z++) {
                for (int y = boxes[o + 1]; y <= boxes[o + 4]; y++) {
                    BlockState state = spire ? StormcapIsland.spireBlock(l, x, y, z) : StormcapIsland.trunkBlock(l, x, y, z);
                    if (state == null) {
                        continue;
                    }
                    pos.set(x, y, z);
                    BlockState there = level.getBlockState(pos);
                    if (StormcapIsland.replaces(there)) {
                        replacePlant(level, pos, there, state);
                        placed = true;
                    }
                }
            }
        }
        return placed;
    }

    /**
     * An archway's arch, vines and cache inside this chunk, in that order. The arch is a block per position over its box,
     * swept over the part of the box in this chunk, so each chunk places its own blocks whichever comes first, those
     * wholly over the gap included. A block of the arch is placed only over air, a snow layer, a plant or the island's
     * ground (see {@link ArchwayIsland#replaces}), a plant cleared with its other half, and the open blocks over its walk
     * are cleared of leaves, vines and plants ({@link ArchwayIsland#clears}), so a tree grown there before the arch leaves
     * the walk open (a log stays); a vine only into air, each run stopping at the first block that is not, so no vine
     * hangs under a gap in its run; the cache on the crown.
     */
    private static boolean placeArchway(WorldGenLevel level, CellularIslandDensityFunction.IslandLayout l, int chunkX,
            int chunkZ) {
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        boolean placed = false;
        int[] box = ArchwayIsland.archBox(l);
        int minX = Math.max(box[0], chunkX << 4);
        int minZ = Math.max(box[2], chunkZ << 4);
        int maxX = Math.min(box[3], (chunkX << 4) + 15);
        int maxZ = Math.min(box[5], (chunkZ << 4) + 15);
        for (int x = minX; x <= maxX; x++) {
            for (int z = minZ; z <= maxZ; z++) {
                for (int y = box[1]; y <= box[4] + ArchwayIsland.HEADROOM; y++) {
                    BlockState state = ArchwayIsland.archBlock(l, x, y, z);
                    if (state == null && !ArchwayIsland.clearedAt(l, x, y, z)) {
                        continue;
                    }
                    pos.set(x, y, z);
                    BlockState there = level.getBlockState(pos);
                    if (state != null && ArchwayIsland.replaces(there)) {
                        replacePlant(level, pos, there, state);
                        placed = true;
                    } else if (state == null && ArchwayIsland.clears(there)) {
                        replacePlant(level, pos, there, Blocks.AIR.defaultBlockState());
                        placed = true;
                    }
                }
            }
        }
        int[] vines = ArchwayIsland.vineSites(l);
        for (int i = 0; i < vines.length; i += ArchwayIsland.VINE_STRIDE) {
            if (vines[i] >> 4 != chunkX || vines[i + 2] >> 4 != chunkZ) {
                continue;
            }
            BlockState vine = ArchwayIsland.vine(vines[i + 3]);
            for (int k = 0; k < vines[i + 4]; k++) {
                pos.set(vines[i], vines[i + 1] - k, vines[i + 2]);
                if (!level.getBlockState(pos).isAir()) {
                    break;
                }
                level.setBlock(pos, vine, 2);
                placed = true;
            }
        }
        int[] crown = ArchwayIsland.crownTop(l);
        if (crown[0] >> 4 == chunkX && crown[2] >> 4 == chunkZ) {
            SkyCaches.placeOpen(level, l, crown[0], crown[1], crown[2], SkyCaches.KIND_ARCHWAY,
                    SkyCaches.ARCHWAY_CACHE_LOOT);
            placed = true;
        }
        return placed;
    }

    /**
     * A cenote's ledge and garden inside this chunk, in that order. The ledge is a block per position over its box, swept
     * over the part of the box in this chunk, so each chunk places its own blocks whichever comes first; a block of it
     * takes only air, a snow layer, a plant or leaves (see {@link RootedIsland#treeReplaces}), never a log, the floor or
     * the wall, and the open blocks over its walk are cleared of leaves and plants in the same way, so a tree grown there
     * before the ledge leaves the walk open (a log stays). Then each plant of the garden in this chunk, from the
     * top of each run down, where the block is free in the same way and the plant's own rule lets it stand there, a small
     * dripleaf only with room for its upper half.
     */
    private static boolean placeCenote(WorldGenLevel level, CellularIslandDensityFunction.IslandLayout l, int chunkX,
            int chunkZ) {
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        boolean placed = false;
        int[] box = CenoteIsland.decorBox(l);
        int minX = Math.max(box[0], chunkX << 4);
        int minZ = Math.max(box[2], chunkZ << 4);
        int maxX = Math.min(box[3], (chunkX << 4) + 15);
        int maxZ = Math.min(box[5], (chunkZ << 4) + 15);
        for (int x = minX; x <= maxX; x++) {
            for (int z = minZ; z <= maxZ; z++) {
                CenoteIsland.LedgeColumn column = CenoteIsland.ledgeColumn(l, x, z);
                if (column == null) {
                    continue;
                }
                for (int y = box[1]; y <= box[4]; y++) {
                    BlockState state = column.blockAt(y);
                    if (state == null && !column.overWalk(y)) {
                        continue;
                    }
                    pos.set(x, y, z);
                    BlockState there = level.getBlockState(pos);
                    if (state != null && RootedIsland.treeReplaces(there)) {
                        replacePlant(level, pos, there, state);
                        placed = true;
                    } else if (state == null && !there.isAir() && RootedIsland.treeReplaces(there)) {
                        replacePlant(level, pos, there, Blocks.AIR.defaultBlockState());
                        placed = true;
                    }
                }
            }
        }
        int[] sites = CenoteIsland.gardenSites(l);
        for (int i = 0; i < sites.length; i += CenoteIsland.SITE_STRIDE) {
            if (sites[i] >> 4 != chunkX || sites[i + 2] >> 4 != chunkZ) {
                continue;
            }
            pos.set(sites[i], sites[i + 1], sites[i + 2]);
            BlockState there = level.getBlockState(pos);
            BlockState plant = CenoteIsland.plant(l, sites, i);
            if (!RootedIsland.treeReplaces(there) || !plant.canSurvive(level, pos)) {
                continue;
            }
            if (sites[i + 3] == CenoteIsland.SMALL_DRIPLEAF) {
                BlockState above = level.getBlockState(pos.above());
                if (!RootedIsland.treeReplaces(above)) {
                    continue;
                }
                replacePlant(level, pos, there, plant);
                pos.move(Direction.UP);
                replacePlant(level, pos, above, plant.setValue(SmallDripleafBlock.HALF, DoubleBlockHalf.UPPER));
            } else {
                replacePlant(level, pos, there, plant);
            }
            placed = true;
        }
        return placed;
    }

    /**
     * A paddy's sugar cane and lily pads inside this chunk. A cane takes its dyke's top block (the island's ground, or
     * a snow layer or plant there) where vanilla's rule lets it stand, on the dirt under it beside the water, and grows
     * 1 to 3 tall through open blocks or plants; a plant left over its top, which would stand on the cane, is cleared.
     * A lily pad takes the open block (or a snow layer or plant) over the water where it can stand. Never fluid.
     */
    private static boolean placePaddy(WorldGenLevel level, CellularIslandDensityFunction.IslandLayout l, int chunkX,
            int chunkZ) {
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        boolean placed = false;
        int[] sites = PaddyIsland.plantSites(l);
        for (int i = 0; i < sites.length; i += PaddyIsland.SITE_STRIDE) {
            if (sites[i] >> 4 != chunkX || sites[i + 2] >> 4 != chunkZ) {
                continue;
            }
            pos.set(sites[i], sites[i + 1], sites[i + 2]);
            BlockState there = level.getBlockState(pos);
            BlockState plant = PaddyIsland.plant(sites[i + 3]);
            if (sites[i + 3] == PaddyIsland.LILY_PAD) {
                if (RootedIsland.treeReplaces(there) && plant.canSurvive(level, pos)) {
                    replacePlant(level, pos, there, plant);
                    placed = true;
                }
                continue;
            }
            if (!StormcapIsland.replaces(there) || !plant.canSurvive(level, pos)) {
                continue;
            }
            int tall = PaddyIsland.caneHeight(l, sites[i], sites[i + 2]);
            for (int k = 0; k < tall; k++) {
                if (k > 0 && !RootedIsland.treeReplaces(there)) {
                    break;
                }
                replacePlant(level, pos, there, plant);
                placed = true;
                pos.move(Direction.UP);
                there = level.getBlockState(pos);
            }
            if (there.getBlock() instanceof BushBlock) {
                replacePlant(level, pos, there, Blocks.AIR.defaultBlockState());
            }
        }
        return placed;
    }

    /**
     * An atoll's sea pickles and corals, then its cache, inside this chunk. Life takes the place of a lagoon's water
     * source block (the one case where a placed block takes water's place), only on sand, with water over it or beside
     * it, and only where the block can stand. The cache takes an open block (or a snow layer or plant there) over its
     * ledge's floor.
     */
    private static boolean placeAtoll(WorldGenLevel level, CellularIslandDensityFunction.IslandLayout l, int chunkX,
            int chunkZ) {
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        boolean placed = false;
        int[] sites = AtollIsland.lifeSites(l);
        for (int i = 0; i < sites.length; i += AtollIsland.SITE_STRIDE) {
            if (sites[i] >> 4 != chunkX || sites[i + 2] >> 4 != chunkZ) {
                continue;
            }
            pos.set(sites[i], sites[i + 1], sites[i + 2]);
            BlockState there = level.getBlockState(pos);
            if (!there.is(Blocks.WATER) || !there.getFluidState().isSource()
                    || !level.getBlockState(pos.below()).is(Blocks.SAND)) {
                continue;
            }
            boolean wet = level.getBlockState(pos.above()).getFluidState().is(FluidTags.WATER);
            for (Direction d : Direction.Plane.HORIZONTAL) {
                wet |= level.getBlockState(pos.relative(d)).getFluidState().is(FluidTags.WATER);
            }
            BlockState life = AtollIsland.lifeBlock(l, sites[i], sites[i + 1], sites[i + 2], sites[i + 3],
                    sites[i + 4]);
            if (wet && life.canSurvive(level, pos)) {
                level.setBlock(pos, life, 2);
                placed = true;
            }
        }
        int[] cache = AtollIsland.ledgeFloor(l);
        if (cache.length == 3 && cache[0] >> 4 == chunkX && cache[2] >> 4 == chunkZ) {
            pos.set(cache[0], cache[1] + 1, cache[2]);
            BlockState there = level.getBlockState(pos);
            if (!there.isAir() && !there.is(Blocks.SNOW) && RootedIsland.treeReplaces(there)) {
                replacePlant(level, pos, there, Blocks.AIR.defaultBlockState());
            }
            SkyCaches.placeOpen(level, l, cache[0], cache[1], cache[2], SkyCaches.KIND_ATOLL,
                    SkyCaches.ATOLL_CACHE_LOOT);
            placed = true;
        }
        return placed;
    }

    /**
     * A chained island's chains with their ring bolts, the walk's lights, the plate and posts, the lanterns and the
     * cache inside this chunk, in that order. The chains, plate and posts are blocks per position over their boxes,
     * swept over the part of each box in this chunk, so each chunk places its own blocks whichever comes first. A block
     * of them is placed only over air, a snow layer, a plant or the island's ground or rock (see
     * {@link ChainedIsland#replaces}), a carried one (the foot, the plates and the posts reaching down to their rock)
     * only into air under the same block ({@link #hangs}); the open blocks over the walk in the slot and over the bolts
     * are cleared of leaves, vines and plants ({@link ChainedIsland#clears}), so a tree grown there leaves the walk
     * open (a log stays). The walk's invisible lights and the lanterns go only into air, the cache onto the lowest
     * anchor's plate.
     */
    private static boolean placeChained(WorldGenLevel level, CellularIslandDensityFunction.IslandLayout l, int chunkX,
            int chunkZ) {
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        boolean placed = false;
        BlockState light = Blocks.LIGHT.defaultBlockState().setValue(LightBlock.LEVEL, ChainedIsland.LIGHT_LEVEL);
        for (int i = 0; i < ChainedIsland.anchorCount(l); i++) {
            int[] box = ChainedIsland.chainBox(l, i);
            int minX = Math.max(box[0], chunkX << 4);
            int minZ = Math.max(box[2], chunkZ << 4);
            int maxX = Math.min(box[3], (chunkX << 4) + 15);
            int maxZ = Math.min(box[5], (chunkZ << 4) + 15);
            for (int x = minX; x <= maxX; x++) {
                for (int z = minZ; z <= maxZ; z++) {
                    for (int y = box[4]; y >= box[1]; y--) {
                        BlockState state = ChainedIsland.chainBlock(l, x, y, z);
                        boolean lit = state == null && ChainedIsland.lightAt(l, x, y, z);
                        if (state == null && !lit && !ChainedIsland.clearedAt(l, x, y, z)) {
                            continue;
                        }
                        pos.set(x, y, z);
                        BlockState there = level.getBlockState(pos);
                        if (state != null) {
                            if (ChainedIsland.carriedAt(l, x, y, z) ? hangs(level, pos, there, state)
                                    : ChainedIsland.replaces(there)) {
                                replacePlant(level, pos, there, state);
                                placed = true;
                            }
                        } else if (lit) {
                            if (there.isAir()) {
                                level.setBlock(pos, light, 2);
                                placed = true;
                            }
                        } else if (ChainedIsland.clears(there)) {
                            replacePlant(level, pos, there, Blocks.AIR.defaultBlockState());
                            placed = true;
                        }
                    }
                }
            }
        }
        int[] box = ChainedIsland.fixtureBox(l);
        if (box.length == 6) {
            int minX = Math.max(box[0], chunkX << 4);
            int minZ = Math.max(box[2], chunkZ << 4);
            int maxX = Math.min(box[3], (chunkX << 4) + 15);
            int maxZ = Math.min(box[5], (chunkZ << 4) + 15);
            for (int x = minX; x <= maxX; x++) {
                for (int z = minZ; z <= maxZ; z++) {
                    for (int y = box[4]; y >= box[1]; y--) {
                        BlockState state = ChainedIsland.fixtureBlock(l, x, y, z);
                        if (state == null) {
                            continue;
                        }
                        pos.set(x, y, z);
                        BlockState there = level.getBlockState(pos);
                        if (ChainedIsland.carriedAt(l, x, y, z) ? hangs(level, pos, there, state)
                                : ChainedIsland.replaces(there)) {
                            replacePlant(level, pos, there, state);
                            placed = true;
                        }
                    }
                }
            }
        }
        int[] lanterns = ChainedIsland.lanternSites(l);
        for (int i = 0; i < lanterns.length; i += 3) {
            if (lanterns[i] >> 4 != chunkX || lanterns[i + 2] >> 4 != chunkZ) {
                continue;
            }
            pos.set(lanterns[i], lanterns[i + 1], lanterns[i + 2]);
            if (level.getBlockState(pos).isAir()) {
                level.setBlock(pos, ChainedIsland.LANTERN, 2);
                placed = true;
            }
        }
        int[] cache = ChainedIsland.cacheSite(l);
        if (cache.length == 3 && cache[0] >> 4 == chunkX && cache[2] >> 4 == chunkZ) {
            SkyCaches.placeOpen(level, l, cache[0], cache[1], cache[2], SkyCaches.KIND_CHAINED,
                    SkyCaches.CHAINED_CACHE_LOOT);
            placed = true;
        }
        return placed;
    }

    /**
     * True where a carried block of a chained island's foot, plates or posts goes: an open block with the same block
     * already over it, so the carried blocks reach down from the part they carry until they meet the rock, never past
     * it. The columns are swept from the top down.
     */
    private static boolean hangs(WorldGenLevel level, BlockPos.MutableBlockPos pos, BlockState there,
            BlockState state) {
        return there.isAir() && level.getBlockState(pos.above()).is(state.getBlock());
    }

    /**
     * A toadstool's stalk lights inside this chunk: invisible light blocks swept over the part of the stalk's box in
     * this chunk, so each chunk places its own whichever comes first, each only into air.
     */
    private static boolean placeToadstool(WorldGenLevel level, CellularIslandDensityFunction.IslandLayout l, int chunkX,
            int chunkZ) {
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        boolean placed = false;
        int[] box = ToadstoolIsland.lightBox(l);
        int minX = Math.max(box[0], chunkX << 4);
        int minZ = Math.max(box[2], chunkZ << 4);
        int maxX = Math.min(box[3], (chunkX << 4) + 15);
        int maxZ = Math.min(box[5], (chunkZ << 4) + 15);
        BlockState light = Blocks.LIGHT.defaultBlockState().setValue(LightBlock.LEVEL, ToadstoolIsland.LIGHT_LEVEL);
        for (int x = minX; x <= maxX; x++) {
            for (int z = minZ; z <= maxZ; z++) {
                for (int y = box[1]; y <= box[4]; y++) {
                    if (ToadstoolIsland.lightAt(l, x, y, z) && level.getBlockState(pos.set(x, y, z)).isAir()) {
                        level.setBlock(pos, light, 2);
                        placed = true;
                    }
                }
            }
        }
        return placed;
    }

    /**
     * A cascade island's cave inside this chunk: dripleaf on the floor, cave vines with glow berries from the roof, the
     * cache at the back and the lights, in that order (the lights were worked out to keep off the others' blocks). Each
     * takes only air, a snow layer or a plant, never fluid or another mod's block, and only where it can stand.
     */
    private static boolean placeCascade(WorldGenLevel level, CellularIslandDensityFunction.IslandLayout l, int chunkX,
            int chunkZ) {
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        boolean placed = false;
        int[] leaves = CascadeIsland.dripleafInChunk(l, chunkX, chunkZ);
        for (int i = 0; i < leaves.length; i += 4) {
            pos.set(leaves[i], leaves[i + 1], leaves[i + 2]);
            BlockState there = level.getBlockState(pos);
            if (!RootedIsland.treeReplaces(there)) {
                continue;
            }
            Direction facing = Direction.from2DDataValue(CascadeIsland.dripleafFacing(l, leaves[i], leaves[i + 1], leaves[i + 2]));
            if (leaves[i + 3] == CascadeIsland.BIG_DRIPLEAF) {
                BlockState big = Blocks.BIG_DRIPLEAF.defaultBlockState().setValue(BigDripleafBlock.FACING, facing);
                if (big.canSurvive(level, pos)) {
                    replacePlant(level, pos, there, big);
                    placed = true;
                }
                continue;
            }
            BlockState lower = Blocks.SMALL_DRIPLEAF.defaultBlockState().setValue(SmallDripleafBlock.FACING, facing)
                    .setValue(SmallDripleafBlock.HALF, DoubleBlockHalf.LOWER);
            BlockState above = level.getBlockState(pos.above());
            if (!RootedIsland.treeReplaces(above) || !lower.canSurvive(level, pos)) {
                continue;
            }
            replacePlant(level, pos, there, lower);
            pos.move(Direction.UP);
            replacePlant(level, pos, above, lower.setValue(SmallDripleafBlock.HALF, DoubleBlockHalf.UPPER));
            placed = true;
        }
        int[] vines = CascadeIsland.vinesInChunk(l, chunkX, chunkZ);
        for (int i = 0; i < vines.length; i += 4) {
            int length = vines[i + 3];
            for (int k = 0; k < length; k++) {
                pos.set(vines[i], vines[i + 1] - k, vines[i + 2]);
                BlockState there = level.getBlockState(pos);
                if (!RootedIsland.treeReplaces(there)) {
                    break;
                }
                // Fully grown at the tip, so it never grows down into the walk.
                BlockState vine = k == length - 1
                        ? Blocks.CAVE_VINES.defaultBlockState().setValue(GrowingPlantHeadBlock.AGE, GrowingPlantHeadBlock.MAX_AGE)
                                .setValue(CaveVines.BERRIES, true)
                        : Blocks.CAVE_VINES_PLANT.defaultBlockState().setValue(CaveVines.BERRIES, true);
                if (k == 0 && !vine.canSurvive(level, pos)) {
                    break;
                }
                replacePlant(level, pos, there, vine);
                placed = true;
            }
        }
        int[] cache = CascadeIsland.caveFloor(l);
        if (cache.length > 0 && cache[0] >> 4 == chunkX && cache[2] >> 4 == chunkZ) {
            SkyCaches.placeOpen(level, l, cache[0], cache[1], cache[2], SkyCaches.KIND_CASCADE, SkyCaches.CASCADE_CACHE_LOOT);
            placed = true;
        }
        int[] lights = CascadeIsland.lightsInChunk(l, chunkX, chunkZ);
        for (int i = 0; i < lights.length; i += DarkSpaceLights.LIGHT_STRIDE) {
            BlockState light = DarkSpaceLights.lightBlock(lights[i + 3]);
            pos.set(lights[i], lights[i + 1], lights[i + 2]);
            if (DarkSpaceLights.lightFits(level.getBlockState(pos)) && light.canSurvive(level, pos)) {
                level.setBlock(pos, light, 2);
                placed = true;
            }
        }
        return placed;
    }

    /**
     * The strand or rim roots under column (x, z), if it has any: mangrove roots down from its lowest block, which must
     * be sturdy underneath and dry, through open air only, a strand tipped with hanging roots.
     */
    private static boolean hangRoots(WorldGenLevel level, CellularIslandDensityFunction.IslandLayout l, int x, int z,
            BlockPos.MutableBlockPos pos) {
        int strand = RootedIsland.strandLength(l, x, z);
        if (strand == 0 && RootedIsland.rimRoots(l, x, z) == 0) {
            return false;
        }
        int lowest = lowestBlock(level, x, z,
                l.altitude - com.skylore.islands.worldgen.IslandLayout.Y_PAD_BELOW,
                l.altitude + com.skylore.islands.worldgen.IslandLayout.Y_PAD_ABOVE, pos);
        if (lowest == Integer.MIN_VALUE) {
            return false;
        }
        BlockState anchor = level.getBlockState(pos.set(x, lowest, z));
        if (!anchor.getFluidState().isEmpty() || !anchor.isFaceSturdy(level, pos, Direction.DOWN)) {
            return false;
        }
        int bottom = RootedIsland.rootsBottom(l, x, z, lowest, level.getMinBuildHeight());
        boolean placed = false;
        for (int y = lowest - 1; y >= bottom; y--) {
            if (!level.getBlockState(pos.set(x, y, z)).isAir()) {
                break;
            }
            level.setBlock(pos, (strand > 0 && y == bottom ? Blocks.HANGING_ROOTS : Blocks.MANGROVE_ROOTS).defaultBlockState(), 2);
            placed = true;
        }
        return placed;
    }

    /** The lowest block of column (x, z) from {@code from} up to {@code to}, skipping sections of air only. */
    private static int lowestBlock(WorldGenLevel level, int x, int z, int from, int to, BlockPos.MutableBlockPos pos) {
        ChunkAccess chunk = level.getChunk(x >> 4, z >> 4);
        int y = Math.max(from, level.getMinBuildHeight());
        int top = Math.min(to, level.getMaxBuildHeight() - 1);
        while (y <= top) {
            int section = chunk.getSectionIndex(y);
            if (chunk.getSection(section).hasOnlyAir()) {
                y = SectionPos.sectionToBlockCoord(chunk.getSectionYFromSectionIndex(section) + 1);
                continue;
            }
            if (!chunk.getBlockState(pos.set(x, y, z)).isAir()) {
                return y;
            }
            y++;
        }
        return Integer.MIN_VALUE;
    }

    /** Puts {@code with} where {@code there} stood, taking the other half of a double plant with it. */
    private static void replacePlant(WorldGenLevel level, BlockPos.MutableBlockPos pos, BlockState there, BlockState with) {
        level.setBlock(pos, with, 2);
        if (there.hasProperty(DoublePlantBlock.HALF)) {
            BlockPos other = pos.above(there.getValue(DoublePlantBlock.HALF) == DoubleBlockHalf.LOWER ? 1 : -1);
            if (level.getBlockState(other).is(there.getBlock())) {
                level.setBlock(other, Blocks.AIR.defaultBlockState(), 2);
            }
        }
    }

    // ---- volcano smoke vents --------------------------------------------------------------------------------

    /**
     * Smoke vents for the volcanoes reaching this chunk: a hay bale two under the top of the ground, a lit signal
     * campfire one under it and air in the top block, so the smoke rises out of a one-block shaft in the rim. A vent
     * is skipped where the column isn't rock or ground. Only columns inside the chunk are written.
     */
    private static boolean placeVents(WorldGenLevel level, int chunkMinX, int chunkMinZ) {
        int[] vents = Volcano.ventsInChunk(chunkMinX >> 4, chunkMinZ >> 4);
        if (vents.length == 0) {
            return false;
        }
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        BlockState hay = Blocks.HAY_BLOCK.defaultBlockState();
        BlockState fire = Blocks.CAMPFIRE.defaultBlockState()
                .setValue(CampfireBlock.LIT, true).setValue(CampfireBlock.SIGNAL_FIRE, true)
                .setValue(CampfireBlock.WATERLOGGED, false);
        boolean placed = false;
        for (int i = 0; i < vents.length; i += 2) {
            int x = vents[i];
            int z = vents[i + 1];
            int top = groundBelow(level, x, z, pos);
            if (top == Integer.MIN_VALUE || !isVentGround(level.getBlockState(pos.set(x, top, z)))
                    || !isVentGround(level.getBlockState(pos.set(x, top - 1, z)))
                    || !isVentGround(level.getBlockState(pos.set(x, top - 2, z)))) {
                continue;
            }
            // Never show the bale or the fire on a downhill face: every side of both must be solid.
            if (!solidSides(level, x, top - 1, z, pos) || !solidSides(level, x, top - 2, z, pos)) {
                continue;
            }
            // Open sky above: smoke needs a clear column. A plant there goes with the block it stood on.
            BlockState above = level.getBlockState(pos.set(x, top + 1, z));
            if (!above.isAir()) {
                if (!above.canBeReplaced() && !(above.getBlock() instanceof BushBlock)) {
                    continue;
                }
                if (above.getBlock() instanceof DoublePlantBlock && above.hasProperty(DoublePlantBlock.HALF)
                        && above.getValue(DoublePlantBlock.HALF) == DoubleBlockHalf.LOWER) {
                    level.setBlock(pos.set(x, top + 2, z), Blocks.AIR.defaultBlockState(), 2);
                }
                level.setBlock(pos.set(x, top + 1, z), Blocks.AIR.defaultBlockState(), 2);
            }
            level.setBlock(pos.set(x, top - 2, z), hay, 2);
            level.setBlock(pos.set(x, top - 1, z), fire, 2);
            level.setBlock(pos.set(x, top, z), Blocks.AIR.defaultBlockState(), 2);
            placed = true;
        }
        return placed;
    }

    private static boolean solidSides(WorldGenLevel level, int x, int y, int z, BlockPos.MutableBlockPos pos) {
        for (int d = 0; d < 4; d++) {
            int nx = x + (d == 0 ? 1 : d == 1 ? -1 : 0);
            int nz = z + (d == 2 ? 1 : d == 3 ? -1 : 0);
            BlockState at = level.getBlockState(pos.set(nx, y, nz));
            if (!at.isSolid() || !at.getFluidState().isEmpty()) {
                return false;
            }
        }
        return true;
    }

    /** Natural rock or ground, including what the volcano's surface paint puts on the cone. */
    private static boolean isVentGround(BlockState state) {
        return state.is(BlockTags.DIRT) || state.is(BlockTags.BASE_STONE_OVERWORLD) || state.is(Blocks.GRAVEL)
                || state.is(Blocks.SAND) || state.is(Blocks.BASALT) || state.is(Blocks.SMOOTH_BASALT)
                || state.is(Blocks.MAGMA_BLOCK) || state.is(Blocks.BLACKSTONE) || state.is(VolcanoSurface.blackSand().getBlock());
    }

    // ---- tors ---------------------------------------------------------------------------------------------

    /** Ring of ground samples around a tor, just outside its reach: no tor block is ever written there. */
    private static final int RING_POINTS = 8;
    private static final int RING_MIN_VALID = 4;
    /** Columns whose ground is further under the tor's reference than this are left alone, not pillared. */
    private static final int MAX_PILLAR = 6;

    private static boolean placeTor(WorldGenLevel level, int chunkMinX, int chunkMinZ, int bx, int bz, int seed, boolean nether) {
        int reach = (int) Math.ceil(IslandFeatures.TOR_REACH);
        int minX = Math.max(chunkMinX, bx - reach);
        int maxX = Math.min(chunkMinX + 15, bx + reach);
        int minZ = Math.max(chunkMinZ, bz - reach);
        int maxZ = Math.min(chunkMinZ + 15, bz + reach);
        if (minX > maxX || minZ > maxZ) {
            return false;
        }
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        Tor tor = planTor(seed, bx, bz, (x, z) -> groundBelow(level, x, z, pos));
        if (tor == null) {
            return false;
        }
        BlockState[] palette = torPalette(nether);
        BlockState moss = nether ? null : Blocks.MOSS_CARPET.defaultBlockState();
        int maxY = level.getMaxBuildHeight() - 1;
        int[] columnGround = new int[1];
        TorSink sink = new TorSink() {
            @Override
            public boolean rock(int x, int y, int z, int paletteIndex) {
                pos.set(x, y, z);
                BlockState at = level.getBlockState(pos);
                // The column's ground block is always replaced; above it only air and plants give way (flowers and
                // bushes too, which aren't replaceable but would leave holes in a boulder).
                if (y > columnGround[0] && !at.isAir() && !at.canBeReplaced() && !(at.getBlock() instanceof BushBlock)) {
                    return false;
                }
                level.setBlock(pos, palette[paletteIndex], 2);
                if (at.getBlock() instanceof DoublePlantBlock && at.hasProperty(DoublePlantBlock.HALF)) {
                    // Rock took one half of a tall plant: clear the other half (same column, so inside the region
                    // this pass may write) rather than leave it floating or stranded.
                    boolean lower = at.getValue(DoublePlantBlock.HALF) == DoubleBlockHalf.LOWER;
                    BlockPos.MutableBlockPos other = new BlockPos.MutableBlockPos(x, lower ? y + 1 : y - 1, z);
                    BlockState o = level.getBlockState(other);
                    if (o.is(at.getBlock()) && o.hasProperty(DoublePlantBlock.HALF)
                            && o.getValue(DoublePlantBlock.HALF) != at.getValue(DoublePlantBlock.HALF)) {
                        level.setBlock(other, Blocks.AIR.defaultBlockState(), 2);
                    }
                }
                return true;
            }

            @Override
            public void moss(int x, int y, int z) {
                if (moss != null && level.getBlockState(pos.set(x, y, z)).isAir()) {
                    level.setBlock(pos, moss, 2);
                }
            }
        };
        boolean placed = false;
        for (int x = minX; x <= maxX; x++) {
            for (int z = minZ; z <= maxZ; z++) {
                if (tor.topOffset(x - bx, z - bz) == Integer.MIN_VALUE || IslandFeatures.isFeatureColumn(x, z)) {
                    continue;
                }
                int surface = groundBelow(level, x, z, pos);
                if (surface == Integer.MIN_VALUE) {
                    continue;
                }
                columnGround[0] = surface;
                placed |= placeTorColumn(tor, x, z, surface, maxY, palette.length, sink);
            }
        }
        return placed;
    }

    /** The y of the ground block at a world column, or MIN_VALUE where there is none (fluid, void). */
    @FunctionalInterface
    public interface Ground {
        int at(int x, int z);
    }

    /** Where a placed tor's blocks go: rock answers whether it was written (something solid may stand there). */
    public interface TorSink {
        boolean rock(int x, int y, int z, int paletteIndex);

        void moss(int x, int y, int z);
    }

    /**
     * The tor of this seed set on the ground around (bx, bz): the plane fitted to the ring just outside its reach, or
     * null when too few ring columns are ground. Reads only ground, so every chunk's pass plans the same tor.
     */
    public static Tor planTor(int seed, int bx, int bz, Ground ground) {
        int ringRadius = (int) Math.ceil(IslandFeatures.TOR_REACH) + 1;
        int[] heights = new int[RING_POINTS];
        boolean[] valid = new boolean[RING_POINTS];
        for (int i = 0; i < RING_POINTS; i++) {
            double a = i * (Math.PI * 2.0 / RING_POINTS);
            int h = ground.at(bx + (int) Math.round(Math.cos(a) * ringRadius), bz + (int) Math.round(Math.sin(a) * ringRadius));
            if (h != Integer.MIN_VALUE) {
                heights[i] = h;
                valid[i] = true;
            }
        }
        double[] plane = fitGround(heights, valid, ringRadius);
        if (plane == null) {
            return null;
        }
        Tor tor = Tor.of(seed);
        // Each boulder on the ground rests on the highest ground under it (its centre and four points around it), so a
        // terrace step or a hump inside the ring doesn't swallow it, and a dip doesn't leave it hanging. The ground is
        // the terrain before any feature ran (groundBelow), so every pass gets the same lifts.
        int[] lifts = new int[tor.count];
        for (int i = 0; i < tor.count; i++) {
            if (tor.stacked[i]) {
                continue;
            }
            int best = Integer.MIN_VALUE;
            double r = tor.radius[i] * LIFT_SAMPLE;
            for (int k = 0; k < 5; k++) {
                int dx = (int) Math.round(tor.offsetX[i] + (k == 1 ? r : k == 2 ? -r : 0.0));
                int dz = (int) Math.round(tor.offsetZ[i] + (k == 3 ? r : k == 4 ? -r : 0.0));
                int h = ground.at(bx + dx, bz + dz);
                if (h != Integer.MIN_VALUE) {
                    best = Math.max(best, h - (int) Math.round(plane[0] + plane[1] * dx + plane[2] * dz));
                }
            }
            lifts[i] = best == Integer.MIN_VALUE ? 0 : Math.max(Tor.MIN_LIFT, Math.min(Tor.MAX_LIFT, best));
        }
        tor.place(bx, bz, plane, lifts);
        return tor;
    }

    /** Where a boulder's ground is sampled around its centre, as a share of its radius. */
    private static final double LIFT_SAMPLE = 0.6;

    /**
     * Writes one column of a planned tor whose ground block is at surface: rock from the ground block up, and a moss
     * carpet on some exposed tops. True when any rock was written.
     */
    public static boolean placeTorColumn(Tor tor, int x, int z, int surface, int maxY, int paletteLength, TorSink sink) {
        int dx = x - tor.bx;
        int dz = z - tor.bz;
        int top = tor.topOffset(dx, dz);
        if (top == Integer.MIN_VALUE) {
            return false;
        }
        int ground = (int) Math.round(tor.plane[0] + tor.plane[1] * dx + tor.plane[2] * dz);
        // A boulder resting on the ground is solid from the column's own ground up to the top of its run of rock, so
        // it has no gap under it on a slope or over a lower step. Rock higher up (a boulder stacked off-centre on
        // another) is placed as it is, so its overhang stays an overhang. Columns whose ground lies too far under the
        // rock are left alone rather than pillared.
        int fillBottom = tor.fillBottom(dx, dz);
        int fillTop = tor.fillTop(dx, fillBottom, dz);
        if (ground + (fillBottom == Integer.MIN_VALUE ? 0 : fillBottom) - surface > MAX_PILLAR) {
            return false;
        }
        int topY = Math.min(ground + top, maxY);
        boolean placed = false;
        int last = Integer.MIN_VALUE;
        for (int y = surface; y <= topY; y++) {
            int dy = y - ground;
            boolean rock = dy <= fillTop || tor.contains(dx, dy, dz);
            if (rock && sink.rock(x, y, z, tor.blockIndex(dx, dy, dz, x, y, z, paletteLength))) {
                placed = true;
                last = y;
            }
        }
        if (last == topY && last < maxY && tor.mossOnTop(dx, top, dz, x, z)) {
            sink.moss(x, last + 1, z);
        }
        return placed;
    }

    /** How far under the heightmap a column's ground block is looked for. */
    private static final int MAX_GROUND_WALK = 40;

    /**
     * The y of the column's ground block, or MIN_VALUE when it is fluid, carved open, void, or not found: down from
     * WORLD_SURFACE_WG through leaves, logs and replaceable plants. That heightmap is the terrain as the surface step left it: from
     * the carvers on, a chunk keeps only the final heightmaps up to date, so nothing a structure or feature (a tree, a
     * tor) placed is in it. Every pass therefore reads the same ground under a column, whatever was decorated before,
     * and a tor that replaced the ground block reads as that same y. Trees and structures standing on the ground stay
     * where they are: a tor's rock above the ground block only takes air and plants.
     */
    private static int groundBelow(WorldGenLevel level, int x, int z, BlockPos.MutableBlockPos pos) {
        int min = level.getMinBuildHeight();
        int y = level.getHeight(Heightmap.Types.WORLD_SURFACE_WG, x, z) - 1;
        for (int k = 0; k < MAX_GROUND_WALK && y > min; k++, y--) {
            BlockState at = level.getBlockState(pos.set(x, y, z));
            // The heightmap's top block was solid when the surface step left it: air there means a carver opened the
            // column, and the floor below may hold another pass's rock, so it is no ground for planning or writing.
            if (!at.getFluidState().isEmpty() || k == 0 && at.isAir()) {
                return Integer.MIN_VALUE;
            }
            if (at.isAir() || at.is(BlockTags.LEAVES) || at.is(BlockTags.LOGS) || at.canBeReplaced()) {
                continue;
            }
            return y;
        }
        return Integer.MIN_VALUE;
    }

    /** Steepest ground slope a tor follows, in blocks per block. */
    static final double MAX_GROUND_SLOPE = 1.0;

    /**
     * Least-squares plane through the valid ring heights (RING_POINTS evenly spaced at ringRadius): {y at the centre,
     * slope x, slope z}, the slope clamped to {@link #MAX_GROUND_SLOPE} and the centre held within 2 of the median (a
     * roof or a hole at one ring point doesn't tilt the tor much). Null with fewer than RING_MIN_VALID points.
     */
    public static double[] fitGround(int[] heights, boolean[] valid, int ringRadius) {
        double n = 0, sx = 0, sz = 0, sxx = 0, szz = 0, sxz = 0, sh = 0, sxh = 0, szh = 0;
        int[] sorted = new int[RING_POINTS];
        int count = 0;
        for (int i = 0; i < RING_POINTS; i++) {
            if (!valid[i]) {
                continue;
            }
            double a = i * (Math.PI * 2.0 / RING_POINTS);
            double x = Math.round(Math.cos(a) * ringRadius);
            double z = Math.round(Math.sin(a) * ringRadius);
            double h = heights[i];
            n++;
            sx += x;
            sz += z;
            sxx += x * x;
            szz += z * z;
            sxz += x * z;
            sh += h;
            sxh += x * h;
            szh += z * h;
            sorted[count++] = heights[i];
        }
        if (count < RING_MIN_VALID) {
            return null;
        }
        Arrays.sort(sorted, 0, count);
        double median = sorted[(count - 1) / 2];
        // Normal equations [n sx sz; sx sxx sxz; sz sxz szz] (c, gx, gz) = (sh, sxh, szh), by Cramer's rule.
        double det = n * (sxx * szz - sxz * sxz) - sx * (sx * szz - sxz * sz) + sz * (sx * sxz - sxx * sz);
        double c = median;
        double gx = 0.0;
        double gz = 0.0;
        if (Math.abs(det) > 1e-9) {
            c = (sh * (sxx * szz - sxz * sxz) - sx * (sxh * szz - sxz * szh) + sz * (sxh * sxz - sxx * szh)) / det;
            gx = (n * (sxh * szz - sxz * szh) - sh * (sx * szz - sxz * sz) + sz * (sx * szh - sxh * sz)) / det;
            gz = (n * (sxx * szh - sxh * sxz) - sx * (sx * szh - sxh * sz) + sh * (sx * sxz - sxx * sz)) / det;
        }
        double g = Math.hypot(gx, gz);
        if (g > MAX_GROUND_SLOPE) {
            gx *= MAX_GROUND_SLOPE / g;
            gz *= MAX_GROUND_SLOPE / g;
        }
        c = Math.max(median - 2.0, Math.min(median + 2.0, c));
        return new double[] {c, gx, gz};
    }

    /**
     * A tor: a low cluster of 2 to 5 rounded boulders of different sizes. The first and largest sits on the
     * ground; the others are strung around one side of it, each either resting on the ground beside it, mostly with a
     * gap between them, or stacked off-centre on an earlier boulder, and every boulder leans a little (its horizontal
     * centre drifts with height). The cluster is then centred in the reach. Boulders are rounded ellipsoids with a
     * roughened surface, each of its own rock, and sit with only their base in the ground, so every one stands clear of
     * it. Everything derives from the seed. Heights are relative to the ground plane under each column (dy 0 is the
     * ground block); once planned ({@link #planTor}) each boulder is also lifted or lowered onto the ground under it.
     */
    public static final class Tor {
        public static final int MIN_BOULDERS = 2;
        public static final int MAX_BOULDERS = 5;
        /** The ground boulder's horizontal radius, and the others'. */
        public static final double BASE_MIN_RADIUS = 2.2;
        public static final double BASE_MAX_RADIUS = 2.9;
        public static final double MIN_RADIUS = 1.5;
        public static final double MAX_RADIUS = 2.2;
        /** Vertical semi-axis as a share of the horizontal radius: rounded, a little squat. */
        private static final double MIN_SQUASH = 0.8;
        private static final double MAX_SQUASH = 1.0;
        /** How far a resting boulder's base reaches under its ground block's top (the block is 1 high). */
        private static final double SINK = 0.4;
        /** Chance that a boulder after the first is stacked on an earlier one rather than resting on the ground. */
        private static final double STACK_CHANCE = 0.25;
        /** Highest a stacked boulder's top may stand over the ground block, before fuzz. */
        private static final double MAX_TOP = 7.3;
        /** A stacked boulder is this much smaller than a resting one would be. */
        private static final double STACK_SCALE = 0.75;
        /** Chance that a boulder resting on the ground stands clear of the first, with a gap of 1 to 2.2 blocks. */
        private static final double GAP_CHANCE = 0.75;
        /** The boulders after the first spread over this arc of directions around it. */
        private static final double ARC = Math.toRadians(200.0);
        /** Horizontal drift of a boulder's centre per block of height, either way: the lean. */
        private static final double MAX_LEAN = 0.2;
        /** How far a block's distance may stray from the ellipsoid's, as a fraction: roughens the surface. */
        private static final double FUZZ = 0.12;
        /** A boulder's footprint stays this far inside TOR_REACH. */
        private static final double REACH_MARGIN = 0.3;
        /** How far planning may lift a boulder onto higher ground under it, or lower it into a dip. */
        static final int MAX_LIFT = 3;
        static final int MIN_LIFT = -2;
        /** Highest dy any unlifted tor reaches: the scan limit before lifts. */
        static final int MAX_SCAN = 10;

        public final int seed;
        public final int count;
        public final double[] offsetX;
        public final double[] offsetZ;
        public final double[] radius;
        public final double[] semiY;
        public final double[] centreY;
        public final double[] leanX;
        public final double[] leanZ;
        /** Each boulder's chance of a moss carpet on an exposed top. */
        public final double[] moss;
        /**
         * Each boulder's main rock and its second rock (palette indices): boulders differ from one another. The second
         * rock is the other basalt for a basalt or smooth-basalt boulder, and the boulder's own rock for a calcite one
         * (which is pure): calcite never speckles through dark basalt, nor basalt through calcite.
         */
        public final int[] rock;
        public final int[] second;
        public final boolean[] stacked;
        /** The boulder a stacked boulder rests on (its own index for a boulder on the ground). */
        public final int[] restsOn;
        /** The tallest column's top over the ground block, before lifts. */
        public final int height;
        /** Where the tor stands, once planned ({@link #planTor}): its centre column and ground plane. */
        public int bx;
        public int bz;
        public double[] plane;
        /** Each boulder's lift onto the ground under it, once planned; a stacked boulder shares its support's. */
        public final int[] lift;
        private int scanTop = MAX_SCAN;
        private int scanBottom = -1;

        private Tor(int seed) {
            this.seed = seed;
            SplittableRandom r = new SplittableRandom(seed * 0x9E3779B97F4A7C15L + 0x7043L);
            count = MIN_BOULDERS + r.nextInt(MAX_BOULDERS - MIN_BOULDERS + 1);
            offsetX = new double[count];
            offsetZ = new double[count];
            radius = new double[count];
            semiY = new double[count];
            centreY = new double[count];
            leanX = new double[count];
            leanZ = new double[count];
            moss = new double[count];
            rock = new int[count];
            second = new int[count];
            stacked = new boolean[count];
            restsOn = new int[count];
            lift = new int[count];
            double spin = r.nextDouble() * (Math.PI * 2.0);
            for (int i = 0; i < count; i++) {
                double rx = i == 0 ? BASE_MIN_RADIUS + r.nextDouble() * (BASE_MAX_RADIUS - BASE_MIN_RADIUS)
                        : MIN_RADIUS + r.nextDouble() * (MAX_RADIUS - MIN_RADIUS);
                double squash = MIN_SQUASH + r.nextDouble() * (MAX_SQUASH - MIN_SQUASH);
                // Strung over one side of the first boulder, so the cluster can be centred with room for gaps.
                double a = spin + (count > 2 ? (i - 1) / (double) (count - 2) - 0.5 : 0.0) * ARC + (r.nextDouble() - 0.5) * 0.5;
                boolean stack = i > 0 && r.nextDouble() < STACK_CHANCE;
                double u = r.nextDouble();
                boolean gap = r.nextDouble() < GAP_CHANCE;
                int on = i > 0 ? r.nextInt(i) : 0;
                double la = r.nextDouble() * (Math.PI * 2.0);
                double lean = r.nextDouble() * MAX_LEAN;
                moss[i] = 0.1 + 0.4 * r.nextDouble();
                double kind = r.nextDouble();
                rock[i] = kind < 0.5 ? 0 : kind < 0.75 ? 1 : 2;
                // Still drawn (and dropped) so the draws after it, and with them every tor's shape, stay as they were.
                r.nextInt(2);
                second[i] = rock[i] == 1 ? 1 : 2 - rock[i];
                if (stack) {
                    rx *= STACK_SCALE;
                }
                double ry = rx * squash;
                radius[i] = rx;
                semiY[i] = ry;
                leanX[i] = Math.cos(la) * lean;
                leanZ[i] = Math.sin(la) * lean;
                restsOn[i] = i;
                // Resting on the ground: the base reaches SINK under the ground block's top (dy 0.5).
                double groundCentre = ry + 0.5 - SINK - 1.0;
                if (i == 0) {
                    centreY[i] = groundCentre;
                    continue;
                }
                if (stack) {
                    // Off-centre on boulder `on`, sunk a little into its top.
                    double off = (0.3 + 0.4 * u) * radius[on];
                    offsetX[i] = offsetX[on] + Math.cos(a) * off;
                    offsetZ[i] = offsetZ[on] + Math.sin(a) * off;
                    double f = off / radius[on];
                    // Sunk deeper where it would top MAX_TOP: tors stay low.
                    centreY[i] = Math.min(centreY[on] + semiY[on] * Math.sqrt(Math.max(0.0, 1.0 - f * f)) + ry * 0.45, MAX_TOP - ry);
                    stacked[i] = true;
                    restsOn[i] = on;
                } else {
                    // Beside the first boulder: mostly 1 to 2.2 blocks clear of it, otherwise just touching or overlapping.
                    double d = radius[0] + rx + (gap ? 1.0 + 1.2 * u : -1.0 + 1.0 * u);
                    offsetX[i] = Math.cos(a) * d;
                    offsetZ[i] = Math.sin(a) * d;
                    centreY[i] = groundCentre;
                }
            }
            centre();
            int h = Integer.MIN_VALUE;
            int reach = (int) Math.ceil(IslandFeatures.TOR_REACH);
            for (int dx = -reach; dx <= reach; dx++) {
                for (int dz = -reach; dz <= reach; dz++) {
                    h = Math.max(h, topOffset(dx, dz));
                }
            }
            height = h;
        }

        /**
         * Moves the cluster so its footprint's bounding box is centred on the centre column, then pulls in any boulder
         * still reaching past TOR_REACH (its stacked boulders with it).
         */
        private void centre() {
            double minX = Double.MAX_VALUE;
            double maxX = -Double.MAX_VALUE;
            double minZ = Double.MAX_VALUE;
            double maxZ = -Double.MAX_VALUE;
            for (int i = 0; i < count; i++) {
                minX = Math.min(minX, offsetX[i] - radius[i]);
                maxX = Math.max(maxX, offsetX[i] + radius[i]);
                minZ = Math.min(minZ, offsetZ[i] - radius[i]);
                maxZ = Math.max(maxZ, offsetZ[i] + radius[i]);
            }
            double cx = (minX + maxX) * 0.5;
            double cz = (minZ + maxZ) * 0.5;
            double limit = IslandFeatures.TOR_REACH - REACH_MARGIN;
            for (int i = 0; i < count; i++) {
                offsetX[i] -= cx;
                offsetZ[i] -= cz;
            }
            for (int i = 0; i < count; i++) {
                if (stacked[i]) {
                    // Keeps its place on its support, which moved before it (supports come first).
                    continue;
                }
                double d = Math.hypot(offsetX[i], offsetZ[i]);
                if (d + radius[i] > limit) {
                    double k = Math.max(0.0, limit - radius[i]) / Math.max(1e-9, d);
                    double mx = offsetX[i] * (k - 1.0);
                    double mz = offsetZ[i] * (k - 1.0);
                    for (int j = i; j < count; j++) {
                        if (j == i || stacked[j] && supportedBy(j, i)) {
                            offsetX[j] += mx;
                            offsetZ[j] += mz;
                        }
                    }
                }
            }
        }

        /** Whether boulder j rests, directly or through other stacked boulders, on boulder i. */
        private boolean supportedBy(int j, int i) {
            while (restsOn[j] != j) {
                j = restsOn[j];
                if (j == i) {
                    return true;
                }
            }
            return false;
        }

        public static Tor of(int seed) {
            return new Tor(seed);
        }

        void place(int bx, int bz, double[] plane, int[] groundLift) {
            this.bx = bx;
            this.bz = bz;
            this.plane = plane;
            int lo = 0;
            int hi = 0;
            for (int i = 0; i < count; i++) {
                lift[i] = stacked[i] ? lift[restsOn[i]] : groundLift[i];
                lo = Math.min(lo, lift[i]);
                hi = Math.max(hi, lift[i]);
            }
            scanTop = MAX_SCAN + hi;
            scanBottom = -1 + lo;
        }

        /** The boulder holding the block at this offset (dy over the ground plane), or -1 when it is air. */
        public int boulderAt(int dx, int dy, int dz) {
            double fuzz = 1.0 + FUZZ * (unit(seed, dx, dy, dz) - 0.5);
            for (int i = 0; i < count; i++) {
                double up = dy - lift[i] - centreY[i];
                double ex = (dx - offsetX[i] - leanX[i] * up) / radius[i];
                double ez = (dz - offsetZ[i] - leanZ[i] * up) / radius[i];
                double ey = up / semiY[i];
                if (ex * ex + ez * ez + ey * ey <= fuzz) {
                    return i;
                }
            }
            return -1;
        }

        /** Whether the block at this offset from the centre column, dy over the ground plane, is rock. */
        public boolean contains(int dx, int dy, int dz) {
            return dx * dx + dz * dz <= IslandFeatures.TOR_REACH * IslandFeatures.TOR_REACH && boulderAt(dx, dy, dz) >= 0;
        }

        /** The highest dy that is rock in the column at this offset, or MIN_VALUE when the column holds none. */
        public int topOffset(int dx, int dz) {
            for (int dy = scanTop; dy >= scanBottom; dy--) {
                if (contains(dx, dy, dz)) {
                    return dy;
                }
            }
            return Integer.MIN_VALUE;
        }

        /**
         * The lowest dy in the column held by a boulder resting on the ground, or MIN_VALUE when none is (the column
         * holds only a stacked boulder's overhang, or nothing). The column is solid from its ground up to the top of
         * the run of rock that starts there ({@link #fillTop}), so a boulder over a dip or a lower step has no gap
         * under it.
         */
        public int fillBottom(int dx, int dz) {
            for (int dy = scanBottom; dy <= scanTop; dy++) {
                int b = contains(dx, dy, dz) ? boulderAt(dx, dy, dz) : -1;
                if (b >= 0 && !stacked[b]) {
                    return dy;
                }
            }
            return Integer.MIN_VALUE;
        }

        /** The top of the run of rock starting at bottom, the column's {@link #fillBottom}, or MIN_VALUE when that is. */
        public int fillTop(int dx, int bottom, int dz) {
            int dy = bottom;
            if (dy == Integer.MIN_VALUE) {
                return dy;
            }
            while (dy + 1 <= scanTop && contains(dx, dy + 1, dz)) {
                dy++;
            }
            return dy;
        }

        /**
         * Which palette entry the block at offset (dx, dy, dz), world (x, y, z), gets, so each boulder reads as one
         * rock: a calcite boulder is all calcite; a smooth basalt or basalt boulder is 85% its own rock and 15% the
         * other basalt, never calcite (two-rock palettes: main 75%, the other 25%). Hashed from the position and the
         * seed, nothing shared. Blocks filled under a boulder (no boulder holds them) take the mix of the boulder that owns the lowest rock of their column.
         */
        public int blockIndex(int dx, int dy, int dz, int x, int y, int z, int paletteLength) {
            int b = boulderAt(dx, dy, dz);
            if (b < 0) {
                // Fill under a boulder: the rock of the boulder it holds up (the one owning the column's lowest rock).
                int low = fillBottom(dx, dz);
                b = Math.max(0, low == Integer.MIN_VALUE ? -1 : boulderAt(dx, low, dz));
            }
            double u = (hash(seed ^ 0x51ED270B, x, y, z) >>> 11) * 0x1.0p-53;
            if (paletteLength < 3) {
                int main = rock[b] % 2;
                return u < 0.75 ? main : 1 - main;
            }
            return u < 0.85 ? rock[b] : second[b];
        }

        /** Whether the exposed top of the column at offset (dx, dz), its top rock at dy top, gets a moss carpet. */
        public boolean mossOnTop(int dx, int top, int dz, int x, int z) {
            int b = Math.max(0, boulderAt(dx, top, dz));
            return (hash(seed ^ 0x6D055C11, x, 0, z) >>> 11) * 0x1.0p-53 < moss[b];
        }

        @Override
        public String toString() {
            return "Tor" + seed + Arrays.toString(offsetX) + Arrays.toString(offsetZ) + Arrays.toString(radius)
                    + Arrays.toString(semiY) + Arrays.toString(centreY);
        }
    }

    // ---- spring rims --------------------------------------------------------------------------------------

    /** A rim's top block is replaced only within this far of its pool's level (the berm stands at level + 1). */
    private static final int RIM_BELOW = 2;
    private static final int RIM_ABOVE = 4;

    /**
     * Turns the top solid block of every rim column ({@link IslandFeatures#springRimAt}: the rim band and the saddles
     * between pools) near one pool (a per-pool record from sitesTouchingChunk) inside the chunk into calcite (smooth
     * basalt in the Nether), clearing plants that stood on it. Every rim column lies within
     * {@link IslandFeatures#SPRING_DECOR_REACH} of some pool's centre, inside the record padding. Reads and writes only
     * the column it is on, so nothing outside the chunk is read, and the result is the same whichever pass or record
     * runs first: the top solid block of a rim column is the same before and after the replacement.
     */
    private static boolean placeSpringRim(WorldGenLevel level, int chunkMinX, int chunkMinZ, double[] rec, int o, boolean nether) {
        int bx = (int) rec[o + IslandFeatures.HEADING];
        int bz = (int) rec[o + IslandFeatures.EXTRA_B];
        int poolLevel = (int) rec[o + IslandFeatures.LEVEL];
        int reach = (int) Math.ceil(IslandFeatures.SPRING_DECOR_REACH);
        int minX = Math.max(chunkMinX, bx - reach);
        int maxX = Math.min(chunkMinX + 15, bx + reach);
        int minZ = Math.max(chunkMinZ, bz - reach);
        int maxZ = Math.min(chunkMinZ + 15, bz + reach);
        if (minX > maxX || minZ > maxZ) {
            return false;
        }
        BlockState rim = rimBlock(nether);
        BlockState air = Blocks.AIR.defaultBlockState();
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        boolean placed = false;
        for (int x = minX; x <= maxX; x++) {
            for (int z = minZ; z <= maxZ; z++) {
                if (!IslandFeatures.springRimAt(x, z)) {
                    continue;
                }
                int surface = level.getHeight(Heightmap.Types.WORLD_SURFACE_WG, x, z) - 1;
                int y = surface;
                // Down through plants and snow to the top solid block.
                while (y > poolLevel - RIM_BELOW) {
                    BlockState at = level.getBlockState(pos.set(x, y, z));
                    if (!at.canBeReplaced() || !at.getFluidState().isEmpty()) {
                        break;
                    }
                    y--;
                }
                if (y <= poolLevel - RIM_BELOW || y > poolLevel + RIM_ABOVE) {
                    continue;
                }
                BlockState top = level.getBlockState(pos.set(x, y, z));
                if (top.isAir() || !top.getFluidState().isEmpty() || top.is(BlockTags.LEAVES) || top.is(BlockTags.LOGS)) {
                    continue;
                }
                level.setBlock(pos, rim, 2);
                for (int above = y + 1; above <= surface; above++) {
                    level.setBlock(pos.set(x, above, z), air, 2);
                }
                placed = true;
            }
        }
        return placed;
    }

    /** Spring rim stone: calcite in the overworld, smooth basalt in the Nether. */
    public static BlockState rimBlock(boolean nether) {
        return nether ? Blocks.SMOOTH_BASALT.defaultBlockState() : Blocks.CALCITE.defaultBlockState();
    }

    // ---- blocks -------------------------------------------------------------------------------------------

    private static volatile BlockState[] overworldPalette;
    private static volatile BlockState[] netherPalette;

    /**
     * Tor rock: overworld smooth basalt (grey), calcite (pale) and basalt (dark, streaked), index 0, 1, 2, one rock
     * per boulder ({@link Tor#blockIndex}: calcite pure, the two basalts speckled with each other), with moss carpet accents on top; Nether blackstone and basalt. Built on first
     * use, so nothing touches the block registry at class load.
     *
     * <p>Natural-looking rock that almost nothing in the pack's decoration targets. A neighbouring chunk's decoration can run
     * after a tor's own chunk and still write into it (the 3x3 write region), and the pack's Geophilic disks there
     * target {@code #minecraft:base_stone_overworld} (stone, granite, diorite, andesite, tuff, deepslate),
     * {@code #minecraft:moss_replaceable} (that plus dirt) and {@code #minecraft:dirt} (which holds moss blocks): its
     * forest coarse-dirt patches turned a stone tor's top into coarse dirt in game, and ores target the same
     * stone. Calcite, smooth basalt and basalt are in none of those tags (checked against the pack's tag files and
     * configured features). Only Biomes O' Plenty targets any of them: its volcano disks (basalt and smooth basalt,
     * besides stone and most ground blocks), whose basalt and black sand would suit a tor there anyway; its hot_springs
     * disks around water (calcite and smooth basalt, turned to smooth basalt, thermal calcite or packed mud), which can
     * patch a tor or a spring's calcite rim near a chunk border; and the mediterranean forest's calcite disk.
     * Cobblestone read as a man-made pile in game, and dripstone block, in this pack's textures, as coarse dirt.
     */
    public static BlockState[] torPalette(boolean nether) {
        if (nether) {
            BlockState[] p = netherPalette;
            if (p == null) {
                netherPalette = p = new BlockState[] {Blocks.BLACKSTONE.defaultBlockState(), Blocks.BASALT.defaultBlockState()};
            }
            return p;
        }
        BlockState[] p = overworldPalette;
        if (p == null) {
            overworldPalette = p = new BlockState[] {Blocks.SMOOTH_BASALT.defaultBlockState(),
                    Blocks.CALCITE.defaultBlockState(), Blocks.BASALT.defaultBlockState()};
        }
        return p;
    }

    private static volatile BlockState[] cliffPalette;

    /**
     * Rock for a waterfall's cliff face (noise fill's rocky floor patch): stone 40%, andesite 30%, tuff 15%, mossy
     * cobblestone 15%, hashed from the position.
     */
    public static BlockState cliffRock(int x, int y, int z) {
        BlockState[] p = cliffPalette;
        if (p == null) {
            BlockState stone = Blocks.STONE.defaultBlockState();
            BlockState andesite = Blocks.ANDESITE.defaultBlockState();
            BlockState tuff = Blocks.TUFF.defaultBlockState();
            BlockState mossy = Blocks.MOSSY_COBBLESTONE.defaultBlockState();
            p = new BlockState[20];
            for (int i = 0; i < 20; i++) {
                p[i] = i < 8 ? stone : i < 14 ? andesite : i < 17 ? tuff : mossy;
            }
            cliffPalette = p;
        }
        return p[(int) ((hash(0x2C1B3C6D, x, y, z) >>> 33) % p.length)];
    }

    private static double unit(int seed, int x, int y, int z) {
        return (hash(seed, x, y, z) >>> 11) * 0x1.0p-53;
    }

    private static long hash(int seed, int x, int y, int z) {
        long h = seed * 0x9E3779B97F4A7C15L ^ x * 0xC2B2AE3D27D4EB4FL ^ y * 0x165667B19E3779F9L ^ z * 0x27D4EB2F165667C5L;
        h ^= h >>> 32;
        h *= 0xD6E8FEB86659FD93L;
        h ^= h >>> 32;
        h *= 0xD6E8FEB86659FD93L;
        h ^= h >>> 32;
        return h;
    }
}
