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
     * frozen rims, kept off rooted canopies and the columns other types keep trees off, kept off rooted trees' whole
     * reach.
     */
    @Unique
    private static final byte SKYLORE$LOOKED_UP = 1;
    @Unique
    private static final byte SKYLORE$OFF_CONE = 2;
    @Unique
    private static final byte SKYLORE$OFF_TYPED = 4;
    @Unique
    private static final byte SKYLORE$OFF_RIM = 8;
    @Unique
    private static final byte SKYLORE$OFF_CANOPY = 16;
    @Unique
    private static final byte SKYLORE$OFF_TREE = 32;

    /**
     * Which island bodies this placed feature is kept off, as the bits above (0 not looked up yet). Placed features are
     * rebuilt with each world's registries, so the answer never outlives the registry it came from. The byte is the
     * whole answer: a thread that reads it non-zero needs nothing else from this object, and a byte write is atomic.
     */
    @Unique
    private byte skylore$offBodies;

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
     * lakes and geodes on a shattered or geode island's body, ice spikes on a frozen island's rim, trees and vegetation
     * near the top under a rooted island's canopy and on the columns other types keep trees off (a mesa's canyon, an
     * atoll's lagoon and the rest, see {@link IslandType#treelessAt}), and springs and lakes anywhere in a rooted
     * island's reach; every other placed feature pays one byte read. The wrap sees the positions after every placement
     * modifier has run. Springs and the rest kept off typed islands look positions up only in chunks near such an
     * island.
     */
    @WrapOperation(method = "placeWithContext",
            at = @At(value = "INVOKE", target = "Ljava/util/stream/Stream;forEach(Ljava/util/function/Consumer;)V"),
            require = 0)
    private void skylore$keepPitsOffBodies(
            Stream<BlockPos> positions,
            Consumer<? super BlockPos> place,
            Operation<Void> original,
            @Local(argsOnly = true) PlacementContext context,
            @Local(argsOnly = true) BlockPos origin
    ) {
        byte off = this.skylore$offBodies;
        if (off == 0) {
            ResourceLocation id = context.getLevel().registryAccess().registry(Registries.PLACED_FEATURE)
                    .map(r -> r.getKey((PlacedFeature) (Object) this)).orElse(null);
            off = (byte) (SKYLORE$LOOKED_UP | (Volcano.keepsOffCone(id) ? SKYLORE$OFF_CONE : 0)
                    | (IslandType.listedOffBody(id) ? SKYLORE$OFF_TYPED : 0)
                    | (IslandType.keptOffFrozenRim(id) ? SKYLORE$OFF_RIM : 0)
                    | (IslandType.keptOffCanopy(id) ? SKYLORE$OFF_CANOPY : 0)
                    | (IslandType.keptOffTree(id) ? SKYLORE$OFF_TREE : 0));
            this.skylore$offBodies = off;
        }
        if (off != SKYLORE$LOOKED_UP) {
            ServerLevel level = context.getLevel().getLevel();
            if (IslandScope.isIslandLevel(level)) {
                CellularIslandDensityFunction.bindFromLevel(level);
                boolean cone = (off & SKYLORE$OFF_CONE) != 0;
                boolean typed = (off & SKYLORE$OFF_TYPED) != 0;
                boolean rim = (off & SKYLORE$OFF_RIM) != 0;
                boolean canopy = (off & SKYLORE$OFF_CANOPY) != 0;
                boolean tree = (off & SKYLORE$OFF_TREE) != 0;
                boolean rootedNear = false;
                if (typed || rim || canopy || tree) {
                    int near = IslandType.typesNearChunk(origin.getX() >> 4, origin.getZ() >> 4);
                    typed &= (near & IslandType.LISTED_OFF_TYPES) != 0;
                    rim &= (near & 1 << IslandType.FROZEN) != 0;
                    canopy &= (near & IslandType.TREE_FREE_TYPES) != 0;
                    rootedNear = (near & 1 << IslandType.ROOTED) != 0;
                    tree &= rootedNear;
                }
                if (cone || typed || rim || canopy || tree) {
                    boolean offCone = cone;
                    boolean offTyped = typed;
                    boolean offRim = rim;
                    boolean offCanopy = canopy;
                    boolean offTree = tree;
                    boolean canopyNear = rootedNear;
                    positions = positions.filter(p -> !(offCone && Volcano.onBodyAt(p.getX(), p.getZ()))
                            && !(offTyped && IslandType.keepsListedFeaturesOff(IslandType.bodyTypeAt(p.getX(), p.getZ())))
                            && !(offRim && IslandType.frozenRimAt(p.getX(), p.getZ()))
                            && !(offCanopy && IslandType.keepsTreesOff(p.getX(), p.getY(), p.getZ(), canopyNear))
                            && !(offTree && IslandType.underCanopyAt(p.getX(), p.getZ())));
                }
            }
        }
        original.call(positions, place);
    }
}
