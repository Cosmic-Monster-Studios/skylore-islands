package com.skylore.islands.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.skylore.islands.worldgen.ChunkGenColumnCache;
import com.skylore.islands.worldgen.ChunkOccupancy;
import com.skylore.islands.worldgen.FrozenIsland;
import com.skylore.islands.worldgen.IslandLayout;
import com.skylore.islands.worldgen.IslandLayoutBinder;
import com.skylore.islands.worldgen.IslandScope;
import com.skylore.islands.worldgen.IslandTypeSurface;
import com.skylore.islands.worldgen.LongKeyedCache;
import com.skylore.islands.worldgen.Volcano;
import com.skylore.islands.worldgen.VolcanoSurface;
import com.skylore.islands.worldgen.density.CellularIslandDensityFunction;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.NoiseColumn;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeManager;
import net.minecraft.world.level.biome.BiomeResolver;
import net.minecraft.world.level.biome.Climate;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.GenerationStep;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.NoiseChunk;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseSettings;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.blending.Blender;
import org.apache.commons.lang3.mutable.MutableObject;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.OptionalInt;
import java.util.concurrent.CompletableFuture;
import java.util.function.Predicate;

/**
 * Skip carvers on ocean/lava bowls and empty void chunks. Bind Overworld vs Ignis layout
 * from this generator's default block so structure checks use the right island map.
 * Generators whose noise settings are not the Overworld or Nether ones (Ad Astra planets,
 * other mods' dimensions) are left exactly as vanilla builds them.
 */
@Mixin(NoiseBasedChunkGenerator.class)
public abstract class NoiseBasedChunkGeneratorMixin implements IslandLayoutBinder {

    @Unique
    @SuppressWarnings("unchecked")
    private static final ThreadLocal<LongKeyedCache<Integer>[]> BASE_HEIGHT_CACHE =
            ThreadLocal.withInitial(() -> new LongKeyedCache[]{new LongKeyedCache<Integer>(4096), new LongKeyedCache<Integer>(4096)});

    /** Whether this generator builds sky islands: Overworld or Nether noise settings only. */
    @Unique
    private boolean skylore$islands() {
        return IslandScope.isIslandSettings(((NoiseBasedChunkGenerator) (Object) this).generatorSettings());
    }

    @Override
    public void skylore$bindIslandLayout() {
        boolean nether = ((NoiseBasedChunkGenerator) (Object) this).generatorSettings().value().defaultBlock().is(Blocks.NETHERRACK);
        CellularIslandDensityFunction.setLayoutSalt(
                nether ? CellularIslandDensityFunction.NETHER_SALT : CellularIslandDensityFunction.OVERWORLD_SALT);
    }

    @WrapMethod(method = "applyCarvers")
    private void skylore$skipOceanIslandCarvers(
            WorldGenRegion region,
            long seed,
            RandomState random,
            BiomeManager biomes,
            StructureManager structures,
            ChunkAccess chunk,
            GenerationStep.Carving step,
            Operation<Void> original
    ) {
        boolean islands = skylore$islands();
        boolean previous = IslandScope.enter(islands);
        try {
            if (islands) {
                skylore$bindIslandLayout();
                ChunkPos pos = chunk.getPos();
                if (!CellularIslandDensityFunction.chunkMightContainIsland(pos.x, pos.z)
                        || CellularIslandDensityFunction.isOceanIslandColumn(pos.getMiddleBlockX(), pos.getMiddleBlockZ())
                        || CellularIslandDensityFunction.isOceanIslandColumn(pos.getMinBlockX(), pos.getMinBlockZ())
                        || CellularIslandDensityFunction.isOceanIslandColumn(pos.getMaxBlockX(), pos.getMaxBlockZ())
                        || CellularIslandDensityFunction.isOceanIslandColumn(pos.getMinBlockX(), pos.getMaxBlockZ())
                        || CellularIslandDensityFunction.isOceanIslandColumn(pos.getMaxBlockX(), pos.getMinBlockZ())) {
                    return;
                }
            }
            original.call(region, seed, random, biomes, structures, chunk, step);
        } finally {
            IslandScope.exit(previous);
        }
    }

    /** Height and column queries read per-block noise (NoiseChunkMixin); scope them to this generator. */
    @WrapMethod(method = "iterateNoiseColumn")
    private OptionalInt skylore$scopeNoiseColumn(
            LevelHeightAccessor height,
            RandomState random,
            int x,
            int z,
            MutableObject<NoiseColumn> column,
            Predicate<BlockState> stoppingState,
            Operation<OptionalInt> original
    ) {
        boolean previous = IslandScope.enter(skylore$islands());
        try {
            return original.call(height, random, x, z, column, stoppingState);
        } finally {
            IslandScope.exit(previous);
        }
    }

    /** The beardifier is built here and reads Structure#terrainAdaptation; scope it to this generator. */
    @WrapMethod(method = "createNoiseChunk")
    private NoiseChunk skylore$scopeNoiseChunk(
            ChunkAccess chunk,
            StructureManager structures,
            Blender blender,
            RandomState random,
            Operation<NoiseChunk> original
    ) {
        boolean previous = IslandScope.enter(skylore$islands());
        try {
            return original.call(chunk, structures, blender, random);
        } finally {
            IslandScope.exit(previous);
        }
    }

    @Inject(method = "getBaseHeight", at = @At("HEAD"), cancellable = true)
    private void skylore$skipVoidHeight(
            int x,
            int z,
            Heightmap.Types type,
            LevelHeightAccessor height,
            RandomState random,
            CallbackInfoReturnable<Integer> cir
    ) {
        if (!skylore$islands()) {
            return;
        }
        skylore$bindIslandLayout();
        if (!CellularIslandDensityFunction.hasIslandColumn(x, z)) {
            cir.setReturnValue(height.getMinBuildHeight());
            return;
        }
        Integer cached = skylore$baseHeightCache(height, random).get(skylore$baseHeightKey(x, z, type));
        if (cached != null) {
            cir.setReturnValue(cached);
        }
    }

    /** Vanilla builds a fresh one-column noise chunk per call; structure checks ask the same columns repeatedly. */
    @Inject(method = "getBaseHeight", at = @At("RETURN"))
    private void skylore$rememberHeight(
            int x,
            int z,
            Heightmap.Types type,
            LevelHeightAccessor height,
            RandomState random,
            CallbackInfoReturnable<Integer> cir
    ) {
        if (!skylore$islands()) {
            return;
        }
        skylore$baseHeightCache(height, random).put(skylore$baseHeightKey(x, z, type), cir.getReturnValue());
    }

    @Unique
    private static LongKeyedCache<Integer> skylore$baseHeightCache(LevelHeightAccessor height, RandomState random) {
        // One cache per dimension so a worker alternating Overworld and Nether chunks keeps both.
        LongKeyedCache<Integer> cache = BASE_HEIGHT_CACHE.get()[CellularIslandDensityFunction.usingNetherLayout() ? 1 : 0];
        long stamp = IslandLayout.columnStamp();
        stamp = stamp * 31 + System.identityHashCode(random);
        stamp = stamp * 31 + height.getMinBuildHeight();
        stamp = stamp * 31 + height.getHeight();
        cache.validate(stamp);
        return cache;
    }

    /** Exact for |x|, |z| below 2^25, which covers the 30M world border. */
    @Unique
    private static long skylore$baseHeightKey(int x, int z, Heightmap.Types type) {
        return ((long) (x & 0x3FFFFFF) << 29) | ((long) (z & 0x3FFFFFF) << 3) | type.ordinal();
    }

    /** Void chunks skipped noise fill, so there is no terrain for surface rules to touch. */
    @Inject(method = "buildSurface(Lnet/minecraft/server/level/WorldGenRegion;Lnet/minecraft/world/level/StructureManager;Lnet/minecraft/world/level/levelgen/RandomState;Lnet/minecraft/world/level/chunk/ChunkAccess;)V",
            at = @At("HEAD"), cancellable = true)
    private void skylore$skipVoidSurface(
            WorldGenRegion region,
            StructureManager structures,
            RandomState random,
            ChunkAccess chunk,
            CallbackInfo ci
    ) {
        if (!skylore$islands()) {
            return;
        }
        if (ChunkOccupancy.get(chunk).skipBiomeFeatures()) {
            ci.cancel();
        }
    }

    /** Volcano cones are bare rock and typed islands have their own blocks; paint them over what the surface rules left, after biome mods' rules have run. */
    @Inject(method = "buildSurface(Lnet/minecraft/server/level/WorldGenRegion;Lnet/minecraft/world/level/StructureManager;Lnet/minecraft/world/level/levelgen/RandomState;Lnet/minecraft/world/level/chunk/ChunkAccess;)V",
            at = @At("RETURN"))
    private void skylore$paintVolcano(
            WorldGenRegion region,
            StructureManager structures,
            RandomState random,
            ChunkAccess chunk,
            CallbackInfo ci
    ) {
        if (!skylore$islands()) {
            return;
        }
        if (ChunkOccupancy.get(chunk).skipBiomeFeatures()) {
            return;
        }
        skylore$bindIslandLayout();
        VolcanoSurface.paint(chunk);
        IslandTypeSurface.paint(chunk);
    }

    @Unique
    private static final ResourceKey<Biome> VOLCANO_BIOME =
            ResourceKey.create(Registries.BIOME, ResourceLocation.parse("biomesoplenty:volcano"));

    /** Biomes O' Plenty's volcano biome and the frozen island biome from this generator's own biome source; null when absent. Looked up once each. */
    @Unique
    private volatile Holder<Biome> skylore$volcanoBiome;
    @Unique
    private volatile boolean skylore$volcanoBiomeLooked;
    @Unique
    private volatile Holder<Biome> skylore$frozenBiome;
    @Unique
    private volatile boolean skylore$frozenBiomeLooked;

    @Unique
    private Holder<Biome> skylore$findBiome(ResourceKey<Biome> key) {
        for (Holder<Biome> holder : ((NoiseBasedChunkGenerator) (Object) this).getBiomeSource().possibleBiomes()) {
            if (holder.is(key)) {
                return holder;
            }
        }
        return null;
    }

    @Unique
    private Holder<Biome> skylore$volcanoBiome() {
        if (!skylore$volcanoBiomeLooked) {
            skylore$volcanoBiome = skylore$findBiome(VOLCANO_BIOME);
            skylore$volcanoBiomeLooked = true;
        }
        return skylore$volcanoBiome;
    }

    @Unique
    private Holder<Biome> skylore$frozenBiome() {
        if (!skylore$frozenBiomeLooked) {
            skylore$frozenBiome = skylore$findBiome(FrozenIsland.BIOME);
            skylore$frozenBiomeLooked = true;
        }
        return skylore$frozenBiome;
    }

    /**
     * Volcano cones take the volcano biome from Biomes O' Plenty when it is installed, and frozen islands take the ice
     * spikes biome, each independent of the other. The resolver is wrapped, not replaced, so every other column still
     * gets whatever the biome source and other mods' wraps decide. The biome is only looks, so if another mod has
     * replaced the call outright the wrap is skipped rather than stopping the game.
     */
    @WrapOperation(method = "doCreateBiomes",
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/world/level/chunk/ChunkAccess;fillBiomesFromNoise(Lnet/minecraft/world/level/biome/BiomeResolver;Lnet/minecraft/world/level/biome/Climate$Sampler;)V"),
            require = 0)
    private void skylore$volcanoBiomes(
            ChunkAccess chunk,
            BiomeResolver resolver,
            Climate.Sampler sampler,
            Operation<Void> original
    ) {
        if (skylore$islands()) {
            Holder<Biome> volcano = skylore$volcanoBiome();
            Holder<Biome> frozen = skylore$frozenBiome();
            if (volcano != null || frozen != null) {
                skylore$bindIslandLayout();
                ChunkPos pos = chunk.getPos();
                if (CellularIslandDensityFunction.chunkMightContainIsland(pos.x, pos.z)) {
                    long[] mask = new long[1];
                    long volcanoBits = volcano != null && Volcano.biomeMask(pos.x, pos.z, mask) ? mask[0] : 0L;
                    long frozenBits = frozen != null && FrozenIsland.biomeMask(pos.x, pos.z, mask) ? mask[0] : 0L;
                    if ((volcanoBits | frozenBits) != 0L) {
                        BiomeResolver inner = resolver;
                        original.call(chunk, (BiomeResolver) (qx, qy, qz, climate) -> {
                            long bit = 1L << ((qz & 3) * 4 + (qx & 3));
                            return (volcanoBits & bit) != 0L ? volcano
                                    : (frozenBits & bit) != 0L ? frozen : inner.getNoiseBiome(qx, qy, qz, climate);
                        }, sampler);
                        return;
                    }
                }
            }
        }
        original.call(chunk, resolver, sampler);
    }

    @Inject(method = "fillFromNoise", at = @At("HEAD"), cancellable = true)
    private void skylore$skipVoidNoiseFill(
            Blender blender,
            RandomState random,
            StructureManager structures,
            ChunkAccess chunk,
            CallbackInfoReturnable<CompletableFuture<ChunkAccess>> cir
    ) {
        if (!skylore$islands()) {
            return;
        }
        skylore$bindIslandLayout();
        ChunkPos pos = chunk.getPos();
        boolean inside = CellularIslandDensityFunction.chunkMightContainIsland(pos.x, pos.z);
        if (!inside) {
            ChunkOccupancy.stampVoid(chunk);
            cir.setReturnValue(CompletableFuture.completedFuture(chunk));
            return;
        }
        ChunkOccupancy.stampIsland(chunk);
    }

    /**
     * doFill runs on a background worker; set up that thread's salt and column cache there.
     * Cells above everything solid in the chunk are all air, so stop the fill below them.
     */
    @WrapMethod(method = "doFill")
    private ChunkAccess skylore$fillIslandBand(
            Blender blender,
            StructureManager structures,
            RandomState random,
            ChunkAccess chunk,
            int cellMinY,
            int cellCountY,
            Operation<ChunkAccess> original
    ) {
        boolean islands = skylore$islands();
        boolean previous = IslandScope.enter(islands);
        try {
            if (!islands) {
                return original.call(blender, structures, random, chunk, cellMinY, cellCountY);
            }
            skylore$bindIslandLayout();
            ChunkPos pos = chunk.getPos();
            ChunkGenColumnCache.ensureFor(pos.getMinBlockX(), pos.getMinBlockZ());
            NoiseSettings noise = ((NoiseBasedChunkGenerator) (Object) this).generatorSettings().value().noiseSettings();
            int topY = ChunkGenColumnCache.solidTopY(pos.getMinBlockX(), pos.getMinBlockZ(), noise.getCellWidth());
            int count = cellCountY;
            if (topY != Integer.MAX_VALUE) {
                count = Math.max(0, Math.min(cellCountY, Math.floorDiv(topY, noise.getCellHeight()) - cellMinY + 1));
            }
            return original.call(blender, structures, random, chunk, cellMinY, count);
        } finally {
            IslandScope.exit(previous);
        }
    }
}
