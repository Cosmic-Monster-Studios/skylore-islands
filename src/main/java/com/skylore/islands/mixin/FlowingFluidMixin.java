package com.skylore.islands.mixin;

import com.skylore.islands.api.IslandsApi;
import com.skylore.islands.worldgen.FallWorks;
import com.skylore.islands.worldgen.IslandFeatures;
import com.skylore.islands.worldgen.IslandScope;
import com.skylore.islands.worldgen.ChunkOccupancy;
import com.skylore.islands.worldgen.density.CellularIslandDensityFunction;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.ServerLevelAccessor;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FlowingFluid;
import net.minecraft.world.level.material.FluidState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Fluids must stay on islands. Flow into empty sky and long cliff sheets
 * cause huge fluid-tick lag. Short on-island waterfalls are still allowed, and so are the rim waterfalls'
 * lip columns (falling onto their catch pool on a ledge, which counts as island) and a cascade's or an atoll's fall
 * columns (down its face into the pool on its shelf or ledge). Every flowing fluid is held,
 * modded ones too (Biomes O' Plenty's blood springs pour off Nether islands otherwise); only the islands' own
 * waterfall fluid (water, lava on the Nether layout) may use the waterfall's lip columns.
 */
@Mixin(FlowingFluid.class)
public abstract class FlowingFluidMixin {

    @Inject(method = "spreadTo", at = @At("HEAD"), cancellable = true)
    private void skylore$containSkyWater(
            LevelAccessor level,
            BlockPos pos,
            BlockState blockState,
            Direction direction,
            FluidState fluidState,
            CallbackInfo ci
    ) {
        if (!IslandScope.isIslandLevel(level)) {
            return;
        }
        bindLayout(level);
        if (!hasIslandColumn(level, pos) && !IslandsApi.isAddedLand(level, pos.getX(), pos.getZ())) {
            ci.cancel();
            return;
        }
        // A rim waterfall's lip columns, over its catch pool, and a cascade's or an atoll's fall columns, over its
        // pool, are the only places water may fall into open air. Both types keep every Skylore feature off, so neither
        // has a rim waterfall of its own; their check comes last and costs other islands one type switch.
        if (direction == Direction.DOWN && blockState.isAir()
                && !CellularIslandDensityFunction.isInsideWaterBasin(pos.getX(), pos.getY(), pos.getZ())
                && !hasSupportWithin(level, pos, 3, fluidState)
                && !(fluidState.getType().isSame(CellularIslandDensityFunction.basinFluid().getFluidState().getType())
                        && (IslandFeatures.isWaterfallBlock(pos.getX(), pos.getY(), pos.getZ())
                                || FallWorks.isFallBlock(pos.getX(), pos.getY(), pos.getZ())))) {
            ci.cancel();
        }
    }

    @Inject(method = "tick", at = @At("HEAD"), cancellable = true)
    private void skylore$clearVoidWater(Level level, BlockPos pos, FluidState state, CallbackInfo ci) {
        if (state.isEmpty() || !IslandScope.isIslandLevel(level)) {
            return;
        }
        CellularIslandDensityFunction.bindFromLevel(level);
        if (!hasIslandColumn(level, pos) && !IslandsApi.isAddedLand(level, pos.getX(), pos.getZ())) {
            level.setBlock(pos, Blocks.AIR.defaultBlockState(), 3);
            ci.cancel();
        }
    }

    /** Per-chunk cached mask (VOID chunks are all-false); layout search only if the chunk isn't loaded. */
    private static boolean hasIslandColumn(LevelAccessor level, BlockPos pos) {
        int cx = pos.getX() >> 4;
        int cz = pos.getZ() >> 4;
        if (!level.hasChunk(cx, cz)) {
            return CellularIslandDensityFunction.hasIslandColumn(pos.getX(), pos.getZ());
        }
        return ChunkOccupancy.hasIslandColumn(level.getChunk(cx, cz), pos.getX(), pos.getZ());
    }

    private static void bindLayout(LevelAccessor level) {
        if (level instanceof Level lvl) {
            CellularIslandDensityFunction.bindFromLevel(lvl);
        } else if (level instanceof ServerLevelAccessor sla) {
            CellularIslandDensityFunction.bindFromLevel(sla.getLevel());
        }
    }

    private static boolean hasSupportWithin(LevelAccessor level, BlockPos pos, int maxDrop, FluidState fluidState) {
        BlockPos.MutableBlockPos cursor = pos.mutable();
        for (int i = 1; i <= maxDrop; i++) {
            cursor.set(pos.getX(), pos.getY() - i, pos.getZ());
            BlockState below = level.getBlockState(cursor);
            if (below.isSolid()) {
                return true;
            }
            // isSame, not is: the spreading state is flowing, a still pool below is the source fluid.
            if (!below.isAir() && below.getFluidState().getType().isSame(fluidState.getType())) {
                return true;
            }
        }
        return false;
    }
}
