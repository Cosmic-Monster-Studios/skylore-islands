package com.skylore.islands.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.skylore.islands.worldgen.ChunkOccupancy;
import com.skylore.islands.worldgen.IslandScope;
import com.skylore.islands.worldgen.Volcano;
import com.skylore.islands.worldgen.density.CellularIslandDensityFunction;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.levelgen.placement.PlacedFeature;
import net.minecraft.world.level.levelgen.placement.PlacementContext;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.function.Consumer;
import java.util.stream.Stream;

/**
 * Generation-only. Does not strip player blocks. Structures do not go through this method.
 */
@Mixin(PlacedFeature.class)
public abstract class PlacedFeatureMixin {

    /**
     * Whether this placed feature is one {@link Volcano#keepsOffCone} names: 0 not looked up yet, 1 no, 2 yes. Placed
     * features are rebuilt with each world's registries, so the answer never outlives the registry it came from.
     */
    @Unique
    private byte skylore$offCone;

    @Inject(method = "placeWithContext", at = @At("HEAD"), cancellable = true)
    private void skylore$skipVoidBiomeFeatures(
            PlacementContext context,
            RandomSource random,
            BlockPos pos,
            CallbackInfoReturnable<Boolean> cir
    ) {
        if (ChunkOccupancy.skipBiomeFeatures()) {
            cir.setReturnValue(false);
        }
    }

    /**
     * Surface lava lakes and geodes whose final position lies on a volcano's body are dropped there; every other
     * placed feature pays one byte read. The wrap sees the positions after every placement modifier has run.
     */
    @WrapOperation(method = "placeWithContext",
            at = @At(value = "INVOKE", target = "Ljava/util/stream/Stream;forEach(Ljava/util/function/Consumer;)V"),
            require = 0)
    private void skylore$keepPitsOffVolcanoes(
            Stream<BlockPos> positions,
            Consumer<? super BlockPos> place,
            Operation<Void> original,
            @Local(argsOnly = true) PlacementContext context
    ) {
        byte offCone = this.skylore$offCone;
        if (offCone == 0) {
            offCone = context.getLevel().registryAccess().registry(Registries.PLACED_FEATURE)
                    .map(r -> Volcano.keepsOffCone(r.getKey((PlacedFeature) (Object) this)))
                    .orElse(false) ? (byte) 2 : (byte) 1;
            this.skylore$offCone = offCone;
        }
        if (offCone == 2) {
            ServerLevel level = context.getLevel().getLevel();
            if (IslandScope.isIslandLevel(level)) {
                CellularIslandDensityFunction.bindFromLevel(level);
                positions = positions.filter(p -> !Volcano.onBodyAt(p.getX(), p.getZ()));
            }
        }
        original.call(positions, place);
    }
}
