package com.skylore.islands.mixin;

import net.minecraft.world.level.levelgen.structure.PoolElementStructurePiece;
import net.minecraft.world.level.levelgen.structure.pools.JigsawJunction;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.List;

/**
 * Vanilla {@code move} shifts a jigsaw piece's box and position but not its junctions. The beardifier shapes terrain
 * around every junction of a structure with terrain adaptation, at the junction's own coordinates, so when we move a
 * structure (sinking trial chambers into an island, see {@code StructureStubMover}) its beard stayed where the
 * structure was first generated: lids and dents in the island surface far above the sunk pieces. Junction
 * coordinates are absolute (source x, ground y, z); deltaY is relative and unchanged.
 */
@Mixin(PoolElementStructurePiece.class)
public abstract class PoolElementStructurePieceMixin {

    @Shadow @Final private List<JigsawJunction> junctions;

    @Inject(method = "move", at = @At("TAIL"))
    private void skylore$moveJunctions(int dx, int dy, int dz, CallbackInfo ci) {
        for (int i = 0; i < junctions.size(); i++) {
            JigsawJunction j = junctions.get(i);
            junctions.set(i, new JigsawJunction(j.getSourceX() + dx, j.getSourceGroundY() + dy, j.getSourceZ() + dz,
                    j.getDeltaY(), j.getDestProjection()));
        }
    }
}
