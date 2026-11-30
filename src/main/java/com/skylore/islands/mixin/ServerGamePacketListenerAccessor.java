package com.skylore.islands.mixin;

import net.minecraft.server.network.ServerGamePacketListenerImpl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/**
 * Lets the arrival cutscene clear the server's "floating" count. A player held weightless in the transit
 * dimension runs it up without limit, and a server with flight off kicks them the moment gravity comes back.
 */
@Mixin(ServerGamePacketListenerImpl.class)
public interface ServerGamePacketListenerAccessor {
    @Accessor("aboveGroundTickCount")
    void skylore$setAboveGroundTickCount(int ticks);
}
