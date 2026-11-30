package com.skylore.islands.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.skylore.islands.worldgen.IslandScope;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.levelgen.feature.FeaturePlaceContext;
import net.minecraft.world.level.levelgen.feature.OreFeature;
import net.minecraft.world.level.levelgen.feature.configurations.OreConfiguration;
import org.spongepowered.asm.mixin.Mixin;

/**
 * Vanilla: shouldSkipAirCheck == true means SKIP the air test and place anyway.
 * Returning true here made surface ores worse. Always return false so canPlaceOre
 * requires !isAdjacentToAir (same as discardChanceOnAirExposure = 1.0).
 * Runs for every ore block attempt, so it skips the original (and its random roll) with no
 * callback allocation. Only for island generators: ores elsewhere keep vanilla air exposure.
 */
@Mixin(OreFeature.class)
public abstract class OreFeatureMixin {

    @WrapMethod(method = "place")
    private boolean skylore$scopeOrePlacement(FeaturePlaceContext<OreConfiguration> context, Operation<Boolean> original) {
        boolean previous = IslandScope.enter(IslandScope.isIslandGenerator(context.chunkGenerator()));
        try {
            return original.call(context);
        } finally {
            IslandScope.exit(previous);
        }
    }

    @WrapMethod(method = "shouldSkipAirCheck")
    private static boolean skylore$neverSkipAirExposure(RandomSource random, float discardChanceOnAirExposure, Operation<Boolean> original) {
        if (!IslandScope.active()) {
            return original.call(random, discardChanceOnAirExposure);
        }
        return false;
    }
}
