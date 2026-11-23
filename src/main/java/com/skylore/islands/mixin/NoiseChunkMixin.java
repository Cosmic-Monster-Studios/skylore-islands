package com.skylore.islands.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.skylore.islands.feature.IslandDecorFeature;
import com.skylore.islands.worldgen.ChunkGenColumnCache;
import com.skylore.islands.worldgen.IslandScope;
import com.skylore.islands.worldgen.Volcano;
import com.skylore.islands.worldgen.density.CellularIslandDensityFunction;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.NoiseChunk;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Fills sky ocean basins and crater lakes with water source blocks with per-block precision, and lays river
 * spills (flowing and falling water, see IslandFeatures).
 * Runs for every block of every filled chunk, so it is one cache lookup and no allocation.
 */
@Mixin(NoiseChunk.class)
public abstract class NoiseChunkMixin {

    @Shadow public abstract int blockX();
    @Shadow public abstract int blockY();
    @Shadow public abstract int blockZ();

    @ModifyReturnValue(method = "getInterpolatedState", at = @At("RETURN"))
    private BlockState skylore$fillWaterBasins(BlockState original) {
        if (original != null && !original.isAir() || !IslandScope.active()) {
            return original;
        }
        switch (ChunkGenColumnCache.basinFill(this.blockX(), this.blockY(), this.blockZ())) {
            case ChunkGenColumnCache.FILL_FLOOR:
                if (CellularIslandDensityFunction.usingNetherLayout()) {
                    return Blocks.NETHERRACK.defaultBlockState();
                }
                // A waterfall's cliff face: mixed rock, so it doesn't read as a uniform stone band.
                if (ChunkGenColumnCache.rockyFloor(this.blockX(), this.blockY(), this.blockZ())) {
                    return IslandDecorFeature.cliffRock(this.blockX(), this.blockY(), this.blockZ());
                }
                // A volcano's crater floor is basalt.
                CellularIslandDensityFunction.IslandLayout floorLayout = ChunkGenColumnCache.layoutAt(this.blockX(), this.blockZ());
                return floorLayout != null && Volcano.isVolcano(floorLayout)
                        ? Blocks.BASALT.defaultBlockState() : Blocks.STONE.defaultBlockState();
            case ChunkGenColumnCache.FILL_FLUID:
                return CellularIslandDensityFunction.basinFluidFor(ChunkGenColumnCache.layoutAt(this.blockX(), this.blockZ()));
            case ChunkGenColumnCache.FILL_SPILL:
                return CellularIslandDensityFunction.basinSpill();
            case ChunkGenColumnCache.FILL_FALL:
                return CellularIslandDensityFunction.basinFall();
            case ChunkGenColumnCache.FILL_AIR:
                return Blocks.AIR.defaultBlockState();
            default:
                return original;
        }
    }
}
