package com.skylore.islands.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.skylore.islands.worldgen.FallWorks;
import com.skylore.islands.worldgen.IslandFeatures;
import com.skylore.islands.worldgen.IslandLayoutBinder;
import com.skylore.islands.worldgen.IslandScope;
import com.skylore.islands.worldgen.density.CellularIslandDensityFunction;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.levelgen.feature.SnowAndFreezeFeature;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Hot springs don't freeze: at generation time (freeze_top_layer) the water of a spring pool is never turned to ice,
 * so no snow settles on it either (snow needs the ice under it). Nor do a cascade island's lake or an atoll's lagoon,
 * nor their notches and pools, which feed and catch their falls. Asked only where vanilla would freeze, so the cost is
 * one cached column lookup per cold water column, nothing elsewhere. Random-tick freezing later is vanilla's.
 */
@Mixin(SnowAndFreezeFeature.class)
public abstract class SnowAndFreezeFeatureMixin {

    @WrapOperation(method = "place", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/biome/Biome;shouldFreeze(Lnet/minecraft/world/level/LevelReader;Lnet/minecraft/core/BlockPos;Z)Z"))
    private boolean skylore$keepHotSpringsOpen(Biome biome, LevelReader level, BlockPos pos, boolean mustBeAtEdge,
            Operation<Boolean> original) {
        if (!original.call(biome, level, pos, mustBeAtEdge)) {
            return false;
        }
        if (!(level instanceof WorldGenLevel world) || !IslandScope.isIslandLevel(world)) {
            return true;
        }
        // Decoration runs on a worker thread, whose layout binding is its own: bind for this level, put it back after.
        long saved = CellularIslandDensityFunction.layoutSalt();
        IslandLayoutBinder.bindFromLevel(world.getLevel());
        try {
            return !IslandFeatures.springPoolAt(pos.getX(), pos.getZ()) && !FallWorks.keepsOpenAt(pos.getX(), pos.getZ());
        } finally {
            CellularIslandDensityFunction.setLayoutSalt(saved);
        }
    }
}
