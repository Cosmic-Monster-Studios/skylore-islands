package com.skylore.islands.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.skylore.islands.gameplay.IgnisLanding;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;

/**
 * Ad Astra places the arriving player and their lander at {@code pos} in ModUtils.land, the one
 * call every planet landing goes through. In the Nether, move that spot over the nearest island.
 * Skipped when Ad Astra is not installed; other dimensions pass straight through.
 */
@Pseudo
@Mixin(targets = "earth.terrarium.adastra.common.utils.ModUtils", remap = false)
public abstract class AdAstraLandingMixin {

    @WrapMethod(method = "land", require = 0)
    private static void skylore$landOnIsland(ServerPlayer player, ServerLevel level, Vec3 pos, Operation<Void> original) {
        original.call(player, level, IgnisLanding.adjust(level, pos));
    }
}
