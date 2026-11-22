package com.skylore.islands.cutscene;

import com.mojang.authlib.GameProfile;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.skylore.islands.SkyloreIslands;
import com.skylore.islands.config.SkyloreConfig;
import com.skylore.islands.mixin.ServerGamePacketListenerAccessor;
import com.skylore.islands.worldgen.CrashIslandSavedData;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Server side of the title cutscene: the camera pulls back from the player while the title music builds, the title
 * card comes up, and on the music's last hit the view snaps back to the player. The client runs all of it; this
 * keeps the queue (so offline players get it at their next login), holds the player still and unhurt while it
 * plays, and lets them go when the client says it's over. Who gets it and when is up to the pack, through
 * {@code /skylore_islands title <player-or-uuid>}.
 */
public final class TitleCutscene {
    /** Set while the player is held for the scene, so a logout mid-scene can't leave them weightless. */
    private static final String HELD_TAG = SkyloreIslands.MOD_ID + ":title_held";
    /** The scene is 38.4 s; anything far past that means the client went quiet. */
    private static final int MAX_PLAY_TICKS = 20 * 60;
    private static final int RETRY_TICKS = 20;

    private static final Map<UUID, Session> SESSIONS = new HashMap<>();

    private TitleCutscene() {}

    /** Whether this player's title scene has been offered to their client or is playing. */
    public static boolean active(ServerPlayer player) {
        return SESSIONS.containsKey(player.getUUID());
    }

    @SubscribeEvent
    public static void onRegisterCommands(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal(SkyloreIslands.MOD_ID)
                .requires(source -> source.hasPermission(2))
                .then(Commands.literal("title")
                        .then(Commands.argument("target", StringArgumentType.word())
                                .executes(context -> title(context.getSource(), StringArgumentType.getString(context, "target"))))));
    }

    private static int title(CommandSourceStack source, String target) {
        if (!SkyloreConfig.titleCutscene()) {
            source.sendFailure(Component.literal("The title cutscene is turned off (crash_islands.titleCutscene in skylore_islands-server.toml)."));
            return 0;
        }
        MinecraftServer server = source.getServer();
        UUID uuid = parseUuid(target);
        ServerPlayer player = uuid != null ? server.getPlayerList().getPlayer(uuid) : server.getPlayerList().getPlayerByName(target);
        if (player != null) {
            uuid = player.getUUID();
        } else if (uuid == null) {
            source.sendFailure(Component.literal("No player named " + target + " is online, and it isn't a UUID."));
            return 0;
        }
        CrashIslandSavedData.get(server.overworld()).queueTitle(uuid);
        String name = player != null ? player.getGameProfile().getName() : nameOf(server, uuid);
        if (player != null) {
            tryStart(player);
            source.sendSuccess(() -> Component.literal("Playing the title cutscene for " + name + "."), false);
        } else {
            source.sendSuccess(() -> Component.literal("Queued the title cutscene for " + name + "; it plays at their next login."), false);
        }
        return 1;
    }

    private static UUID parseUuid(String text) {
        if (text.length() != 36) {
            return null;
        }
        try {
            return UUID.fromString(text);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static String nameOf(MinecraftServer server, UUID uuid) {
        var cache = server.getProfileCache();
        return cache == null ? uuid.toString() : cache.get(uuid).map(GameProfile::getName).orElse(uuid.toString());
    }

    /** Offers the scene if this player is owed it and nothing else is in the way. */
    private static void tryStart(ServerPlayer player) {
        if (!SkyloreConfig.titleCutscene() || active(player) || ArrivalCutscene.busy(player)) {
            return;
        }
        CrashIslandSavedData data = CrashIslandSavedData.get(player.server.overworld());
        if (!data.titlePending(player.getUUID())) {
            return;
        }
        if (!player.connection.hasChannel(CutscenePayloads.ToClient.TYPE)) {
            // A client without this mod can't play it, and would otherwise be asked again forever.
            SkyloreIslands.LOGGER.warn("{} can't play the title cutscene (no Skylore Islands on their client); dropping it.",
                    player.getGameProfile().getName());
            data.clearTitle(player.getUUID());
            return;
        }
        SESSIONS.put(player.getUUID(), new Session());
        send(player, CutscenePayloads.TITLE_OFFER);
    }

    static void receive(ServerPlayer player, int kind) {
        Session session = SESSIONS.get(player.getUUID());
        if (session == null) {
            return;
        }
        if (kind == CutscenePayloads.TITLE_READY && !session.playing) {
            session.playing = true;
            session.startTick = player.server.getTickCount();
            hold(player, true);
        } else if (kind == CutscenePayloads.TITLE_END) {
            finish(player);
        }
    }

    /** Seen through, or skipped: let go of the player and cross them off. */
    private static void finish(ServerPlayer player) {
        SESSIONS.remove(player.getUUID());
        hold(player, false);
        CrashIslandSavedData.get(player.server.overworld()).clearTitle(player.getUUID());
    }

    private static void hold(ServerPlayer player, boolean held) {
        if (held) {
            player.getPersistentData().putBoolean(HELD_TAG, true);
        } else {
            if (!player.getPersistentData().getBoolean(HELD_TAG)) {
                return;
            }
            player.getPersistentData().remove(HELD_TAG);
            // Hanging still counted as flying the whole time; without this a server with flight off kicks the
            // player ("floating too long") the moment they weigh something again.
            ((ServerGamePacketListenerAccessor) player.connection).skylore$setAboveGroundTickCount(0);
        }
        player.setNoGravity(held);
        player.setDeltaMovement(Vec3.ZERO);
        player.resetFallDistance();
    }

    private static void send(ServerPlayer player, int kind) {
        PacketDistributor.sendToPlayer(player, new CutscenePayloads.ToClient(kind, player.blockPosition(), "",
                SkyloreConfig.titleCutsceneSkippable(), 0.0F, false));
    }

    @SubscribeEvent
    public static void onServerTick(ServerTickEvent.Post event) {
        MinecraftServer server = event.getServer();
        if (server.getTickCount() % RETRY_TICKS == 0 && SkyloreConfig.titleCutscene()) {
            // Covers logins, waiting out the arrival cutscene, and the option being turned back on.
            for (ServerPlayer player : server.getPlayerList().getPlayers()) {
                tryStart(player);
            }
        }
        for (Map.Entry<UUID, Session> entry : Map.copyOf(SESSIONS).entrySet()) {
            Session session = entry.getValue();
            ServerPlayer player = server.getPlayerList().getPlayer(entry.getKey());
            if (player == null || !session.playing) {
                continue;
            }
            player.setDeltaMovement(Vec3.ZERO);
            player.resetFallDistance();
            if (server.getTickCount() - session.startTick > MAX_PLAY_TICKS) {
                SkyloreIslands.LOGGER.warn("Title cutscene for {} never finished; letting them go.", player.getGameProfile().getName());
                finish(player);
            }
        }
    }

    @SubscribeEvent
    public static void onLoggedIn(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            // Left mid-scene: they're still owed it (the tick offers it again), but not still weightless.
            hold(player, false);
        }
    }

    @SubscribeEvent
    public static void onLoggedOut(PlayerEvent.PlayerLoggedOutEvent event) {
        SESSIONS.remove(event.getEntity().getUUID());
    }

    @SubscribeEvent
    public static void onDamage(LivingIncomingDamageEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            Session session = SESSIONS.get(player.getUUID());
            if (session != null && session.playing) {
                event.setCanceled(true);
            }
        }
    }

    @SubscribeEvent
    public static void onServerStopped(ServerStoppedEvent event) {
        SESSIONS.clear();
    }

    private static final class Session {
        boolean playing;
        int startTick;
    }
}
