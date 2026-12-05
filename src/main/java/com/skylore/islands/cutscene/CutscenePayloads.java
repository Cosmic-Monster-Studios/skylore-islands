package com.skylore.islands.cutscene;

import com.skylore.islands.SkyloreIslands;
import io.netty.buffer.ByteBuf;
import net.minecraft.core.BlockPos;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

/** The two messages the cutscenes need: server tells the client what to play, the client says where it is. */
public final class CutscenePayloads {
    /**
     * OFFER: wait until no screen is open, then answer READY. BEGIN: play it for this species. SITE: the crash site
     * was found (it is still being searched for when the scene starts). STOP: there is nowhere to crash, drop it.
     */
    public static final int OFFER = 0;
    public static final int BEGIN = 1;
    public static final int SITE = 2;
    public static final int STOP = 3;
    /** Title cutscene: TITLE_OFFER plays it once no screen is open; TITLE_STOP drops it. */
    public static final int TITLE_OFFER = 4;
    public static final int TITLE_STOP = 5;
    /** After the crash: tell the player how to open the EZ Actions menu, if the client has EZ Actions. */
    public static final int ACTIONS_HINT = 6;

    /** READY: origin picked, start. SNAP: the sky change. IMPACT: the ship hits. END: done or skipped. */
    public static final int READY = 0;
    public static final int SNAP = 1;
    public static final int END = 2;
    public static final int IMPACT = 3;
    /** Title cutscene: TITLE_READY it started playing; TITLE_END it reached the cut or was skipped. */
    public static final int TITLE_READY = 4;
    public static final int TITLE_END = 5;

    /** Whether a message belongs to the title cutscene rather than the arrival one. */
    public static boolean isTitle(int kind) {
        return kind >= TITLE_OFFER;
    }

    /**
     * What the client does with a message. The client-side mod class sets it; common code naming the client's
     * cutscene player itself would drag client classes onto a dedicated server.
     */
    public static java.util.function.Consumer<ToClient> clientHandler = payload -> {};

    private CutscenePayloads() {}

    /** {@code start} is where the timeline begins, in seconds, and {@code hold} freezes it there; only the test command sets them. */
    public record ToClient(int kind, BlockPos stand, String species, boolean skippable, float start, boolean hold) implements CustomPacketPayload {
        public static final Type<ToClient> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(SkyloreIslands.MOD_ID, "cutscene_to_client"));
        public static final StreamCodec<ByteBuf, ToClient> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, ToClient::kind,
                BlockPos.STREAM_CODEC, ToClient::stand,
                ByteBufCodecs.STRING_UTF8, ToClient::species,
                ByteBufCodecs.BOOL, ToClient::skippable,
                ByteBufCodecs.FLOAT, ToClient::start,
                ByteBufCodecs.BOOL, ToClient::hold,
                ToClient::new);

        @Override
        public Type<ToClient> type() {
            return TYPE;
        }
    }

    public record ToServer(int kind) implements CustomPacketPayload {
        public static final Type<ToServer> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(SkyloreIslands.MOD_ID, "cutscene_to_server"));
        public static final StreamCodec<ByteBuf, ToServer> CODEC = ByteBufCodecs.VAR_INT.map(ToServer::new, ToServer::kind);

        @Override
        public Type<ToServer> type() {
            return TYPE;
        }
    }

    public static void register(RegisterPayloadHandlersEvent event) {
        PayloadRegistrar registrar = event.registrar("1").optional();
        registrar.playToClient(ToClient.TYPE, ToClient.CODEC,
                (payload, context) -> context.enqueueWork(() -> clientHandler.accept(payload)));
        registrar.playToServer(ToServer.TYPE, ToServer.CODEC,
                (payload, context) -> context.enqueueWork(() -> {
                    if (context.player() instanceof ServerPlayer player) {
                        if (isTitle(payload.kind())) {
                            TitleCutscene.receive(player, payload.kind());
                        } else {
                            ArrivalCutscene.receive(player, payload.kind());
                        }
                    }
                }));
    }
}
