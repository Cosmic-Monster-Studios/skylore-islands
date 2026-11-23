package com.skylore.islands.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.skylore.islands.worldgen.ChunkOccupancy;
import com.skylore.islands.worldgen.IslandScope;
import com.skylore.islands.worldgen.IslandType;
import com.skylore.islands.worldgen.Volcano;
import com.skylore.islands.worldgen.density.CellularIslandDensityFunction;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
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
     * {@link #skylore$offBodies} bits: looked up, kept off volcano cones, kept off shattered and geode bodies, kept off
     * frozen rims.
     */
    @Unique
    private static final byte SKYLORE$LOOKED_UP = 1;
    @Unique
    private static final byte SKYLORE$OFF_CONE = 2;
    @Unique
    private static final byte SKYLORE$OFF_TYPED = 4;
    @Unique
    private static final byte SKYLORE$OFF_RIM = 8;

    /**
     * Which island bodies this placed feature is kept off, as the bits above (0 not looked up yet). Placed features are
     * rebuilt with each world's registries, so the answer never outlives the registry it came from.
     */
    @Unique
    private byte skylore$offBodies;

    /** This placed feature's id, kept with {@link #skylore$offBodies} when it is kept off typed bodies. */
    @Unique
    private ResourceLocation skylore$id;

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
     * Surface lava lakes and geodes whose final position lies on a volcano's body are dropped there, and springs, lava
     * lakes and geodes on a shattered or geode island's body, and ice spikes on a frozen island's rim; every other placed
     * feature pays one byte read. The wrap sees the positions after every placement modifier has run.
     */
    @WrapOperation(method = "placeWithContext",
            at = @At(value = "INVOKE", target = "Ljava/util/stream/Stream;forEach(Ljava/util/function/Consumer;)V"),
            require = 0)
    private void skylore$keepPitsOffBodies(
            Stream<BlockPos> positions,
            Consumer<? super BlockPos> place,
            Operation<Void> original,
            @Local(argsOnly = true) PlacementContext context
    ) {
        byte off = this.skylore$offBodies;
        if (off == 0) {
            ResourceLocation id = context.getLevel().registryAccess().registry(Registries.PLACED_FEATURE)
                    .map(r -> r.getKey((PlacedFeature) (Object) this)).orElse(null);
            off = (byte) (SKYLORE$LOOKED_UP | (Volcano.keepsOffCone(id) ? SKYLORE$OFF_CONE : 0)
                    | (IslandType.listedOffBody(id) ? SKYLORE$OFF_TYPED : 0)
                    | (IslandType.keptOffFrozenRim(id) ? SKYLORE$OFF_RIM : 0));
            this.skylore$id = id;
            this.skylore$offBodies = off;
        }
        if (off != SKYLORE$LOOKED_UP) {
            ServerLevel level = context.getLevel().getLevel();
            if (IslandScope.isIslandLevel(level)) {
                CellularIslandDensityFunction.bindFromLevel(level);
                boolean cone = (off & SKYLORE$OFF_CONE) != 0;
                boolean typed = (off & SKYLORE$OFF_TYPED) != 0;
                boolean rim = (off & SKYLORE$OFF_RIM) != 0;
                ResourceLocation id = this.skylore$id;
                positions = positions.filter(p -> !(cone && Volcano.onBodyAt(p.getX(), p.getZ()))
                        && !(typed && IslandType.keepsOffBody(id, IslandType.bodyTypeAt(p.getX(), p.getZ())))
                        && !(rim && IslandType.frozenRimAt(p.getX(), p.getZ())));
            }
        }
        original.call(positions, place);
    }
}
