package com.skylore.islands.cutscene;

import com.skylore.islands.SkyloreIslands;
import com.skylore.islands.config.SkyloreConfig;
import com.skylore.islands.event.CrashIslandHandler;
import com.skylore.islands.mixin.ServerGamePacketListenerAccessor;
import com.skylore.islands.worldgen.CrashIslandSavedData;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.ModList;
import com.mojang.brigadier.arguments.FloatArgumentType;
import net.minecraft.commands.Commands;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;

import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Server side of the first-spawn cutscene: the ship flying through space, the sky snapping to Atmos and the crash.
 * The client runs the timeline; this only moves the player between the transit dimension and the island and
 * hands over to the normal crash arrival at the end. Every player gets their own showing, on servers too: each
 * waits out the space part at a transit spot of their own and can't be seen while parked over their island.
 */
public final class ArrivalCutscene {
    public static final ResourceKey<Level> TRANSIT = ResourceKey.create(Registries.DIMENSION,
            ResourceLocation.fromNamespaceAndPath(SkyloreIslands.MOD_ID, "transit"));
    public static final List<String> SPECIES = List.of("fortis", "enoki", "teknari", "beryl", "automaton", "tenebris", "laevis");

    /** Survives a logout mid-scene so the next login still lands the player properly. */
    private static final String ARRIVING_TAG = SkyloreIslands.MOD_ID + ":arriving";
    private static final Vec3 TRANSIT_ANCHOR = new Vec3(0.5, 128.0, 0.5);
    /** Blocks between two players' transit spots: further than players are ever drawn from. */
    private static final int TRANSIT_SPACING = 1024;
    private static final int MAX_PLAY_TICKS = 20 * 240;

    private static final Map<UUID, Session> SESSIONS = new HashMap<>();

    private ArrivalCutscene() {}

    /** Whether a brand-new crash arrival should get the cutscene instead of waking up straight away. */
    public static boolean eligible(ServerPlayer player) {
        MinecraftServer server = player.server;
        return SkyloreConfig.arrivalCutscene()
                && server.getLevel(TRANSIT) != null
                && player.connection.hasChannel(CutscenePayloads.ToClient.TYPE)
                && !CrashIslandSavedData.get(server.overworld()).sawCutscene(player.getUUID());
    }

    /**
     * Queues the cutscene. It is offered once the player has picked an origin (the server tick checks), and the
     * client then starts it once the picker has closed. Closing a screen alone isn't proof: the picker can open
     * late on a slow join, and the client would otherwise see "no screen" and start without a species.
     */
    public static void start(ServerPlayer player, BlockPos stand) {
        // stand is null while the crash site is still being searched for; siteFound() fills it in.
        Session session = new Session(stand);
        session.awaitingOrigin = true;
        SESSIONS.put(player.getUUID(), session);
        player.getPersistentData().putBoolean(ARRIVING_TAG, true);
        // Nausea would warp the calm opening.
        player.removeEffect(MobEffects.CONFUSION);
        offerIfChosen(player, session);
    }

    private static void offerIfChosen(ServerPlayer player, Session session) {
        if (session.awaitingOrigin && hasChosenOrigin(player)) {
            session.awaitingOrigin = false;
            send(player, CutscenePayloads.OFFER, session.stand, "");
        }
    }

    /** Whether the origin picker is done with: an origin is set, or there is no Origins to pick one. */
    static boolean hasChosenOrigin(ServerPlayer player) {
        if (!ModList.get().isLoaded("origins")) {
            return true;
        }
        String id = originFromApi(player);
        if (id != null) {
            return !id.endsWith(":empty");
        }
        // The API moved: fall back to finding a Skylore species in the player's saved data.
        return !species(player).isEmpty();
    }

    static void receive(ServerPlayer player, int kind) {
        Session session = SESSIONS.get(player.getUUID());
        if (session == null) {
            return;
        }
        switch (kind) {
            case CutscenePayloads.READY -> {
                if (session.stage != Stage.OFFERED) {
                    return;
                }
                ServerLevel transit = player.server.getLevel(TRANSIT);
                if (transit == null) {
                    finish(player);
                    return;
                }
                session.stage = Stage.SPACE;
                session.startTick = player.server.getTickCount();
                hold(player, true);
                session.slot = freeSlot();
                player.teleportTo(transit, TRANSIT_ANCHOR.x + session.slot * TRANSIT_SPACING, TRANSIT_ANCHOR.y, TRANSIT_ANCHOR.z, 0.0F, 0.0F);
                send(player, CutscenePayloads.BEGIN, session.stand, species(player));
            }
            case CutscenePayloads.SNAP -> {
                if (session.stage != Stage.SPACE) {
                    return;
                }
                session.stage = Stage.APPROACH;
                // Still searching (rare: it has the whole space part): the client holds at the snap until then.
                if (session.stand != null) {
                    snap(player, session.stand);
                }
            }
            case CutscenePayloads.IMPACT -> {
                if (session.stage == Stage.APPROACH) {
                    // The crater appears under the blast, not a moment before.
                    CrashIslandHandler.impact(player);
                }
            }
            case CutscenePayloads.END -> finish(player);
            default -> {}
        }
    }

    /** The lowest transit spot no playing session has, so two arrivals never share one. */
    private static int freeSlot() {
        int slot = 0;
        while (true) {
            int wanted = slot;
            if (SESSIONS.values().stream().noneMatch(s -> s.slot == wanted)) {
                return slot;
            }
            slot++;
        }
    }

    /** Parked on the crash site so its chunks stream in; the camera rides the ship on the client. */
    private static void snap(ServerPlayer player, BlockPos stand) {
        // Nobody else should see them hanging in the air before their ship has even hit.
        player.setInvisible(true);
        player.teleportTo(player.server.overworld(), stand.getX() + 0.5, stand.getY() + 0.5, stand.getZ() + 0.5,
                player.getYRot(), 0.0F);
    }

    /** Whether the arrival cutscene is queued, playing or still has to land this player. */
    public static boolean busy(ServerPlayer player) {
        return SESSIONS.containsKey(player.getUUID()) || player.getPersistentData().getBoolean(ARRIVING_TAG);
    }

    /** Whether a cutscene is playing that still waits for its crash site. */
    public static boolean awaitingSite(ServerPlayer player) {
        Session session = SESSIONS.get(player.getUUID());
        return session != null && session.stand == null;
    }

    /** The crash site search finished during the scene: tell the client, and make the snap if it was waiting. */
    public static void siteFound(ServerPlayer player, BlockPos stand) {
        Session session = SESSIONS.get(player.getUUID());
        if (session == null) {
            return;
        }
        session.stand = stand;
        send(player, CutscenePayloads.SITE, stand, "");
        if (session.stage == Stage.APPROACH) {
            snap(player, stand);
        }
    }

    /** No island left to crash on: stop the scene and put the player back on solid ground. */
    public static void abandon(ServerPlayer player) {
        if (SESSIONS.remove(player.getUUID()) == null) {
            return;
        }
        send(player, CutscenePayloads.STOP, BlockPos.ZERO, "");
        player.getPersistentData().remove(ARRIVING_TAG);
        hold(player, false);
        toOverworldSpawn(player);
    }

    private static void toOverworldSpawn(ServerPlayer player) {
        if (player.level().dimension() != Level.OVERWORLD) {
            BlockPos spawn = player.server.overworld().getSharedSpawnPos();
            player.teleportTo(player.server.overworld(), spawn.getX() + 0.5, spawn.getY(), spawn.getZ() + 0.5, player.getYRot(), 0.0F);
        }
    }

    private static void finish(ServerPlayer player) {
        Session session = SESSIONS.remove(player.getUUID());
        land(player, session != null && session.test);
        if (session != null && session.test && player.level().dimension() != Level.OVERWORLD) {
            // Test runs without a crash site of their own end where they started.
            BlockPos stand = session.stand;
            player.teleportTo(player.server.overworld(), stand.getX() + 0.5, stand.getY(), stand.getZ() + 0.5, player.getYRot(), 0.0F);
        }
    }

    /** {@code /skylore_islands cutscene}: replays the cutscene onto your own crash site, or onto where you stand. */
    @SubscribeEvent
    public static void onRegisterCommands(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal(SkyloreIslands.MOD_ID)
                .requires(source -> source.hasPermission(2))
                .then(Commands.literal("cutscene")
                        .executes(context -> replay(context.getSource().getPlayerOrException(), 0.0F, false))
                        .then(Commands.argument("from", FloatArgumentType.floatArg(0.0F, 200.0F))
                                .executes(context -> replay(context.getSource().getPlayerOrException(),
                                        FloatArgumentType.getFloat(context, "from"), false))
                                .then(Commands.literal("hold")
                                        .executes(context -> replay(context.getSource().getPlayerOrException(),
                                                FloatArgumentType.getFloat(context, "from"), true))))));
    }

    private static int replay(ServerPlayer player, float from, boolean hold) {
        BlockPos stand = CrashIslandSavedData.get(player.server.overworld()).standOf(player.getUUID());
        boolean test = stand == null;
        SESSIONS.put(player.getUUID(), new Session(test ? player.blockPosition() : stand));
        Session session = SESSIONS.get(player.getUUID());
        session.test = test;
        session.from = from;
        session.hold = hold;
        player.removeEffect(MobEffects.CONFUSION);
        player.getPersistentData().putBoolean(ARRIVING_TAG, true);
        send(player, CutscenePayloads.OFFER, session.stand, "");
        return 1;
    }

    /** Puts the player on their crash site with the normal wake-up, whatever stage they got to. */
    private static void land(ServerPlayer player, boolean test) {
        player.getPersistentData().remove(ARRIVING_TAG);
        hold(player, false);
        CrashIslandSavedData data = CrashIslandSavedData.get(player.server.overworld());
        data.markSawCutscene(player.getUUID());
        if (!test && data.standOf(player.getUUID()) == null) {
            // Skipped, or left, before the crash site was found: wait on solid ground. The search (or a new
            // one) then builds the site and wakes the player up on it, without the cutscene.
            toOverworldSpawn(player);
            CrashIslandHandler.redeliver(player);
            return;
        }
        CrashIslandHandler.arrive(player);
    }

    private static void hold(ServerPlayer player, boolean held) {
        player.setNoGravity(held);
        if (!held) {
            player.setInvisible(player.hasEffect(MobEffects.INVISIBILITY));
            // Hanging weightless counted as flying the whole time; without this a server with flight off kicks
            // the player ("floating too long") as soon as they weigh something again.
            ((ServerGamePacketListenerAccessor) player.connection).skylore$setAboveGroundTickCount(0);
        }
        player.setDeltaMovement(Vec3.ZERO);
        player.resetFallDistance();
    }

    private static void send(ServerPlayer player, int kind, BlockPos stand, String species) {
        Session session = SESSIONS.get(player.getUUID());
        PacketDistributor.sendToPlayer(player, new CutscenePayloads.ToClient(kind, stand == null ? BlockPos.ZERO : stand, species,
                SkyloreConfig.arrivalCutsceneSkippable(), session == null ? 0.0F : session.from, session != null && session.hold));
    }

    @SubscribeEvent
    public static void onServerTick(ServerTickEvent.Post event) {
        if (SESSIONS.isEmpty()) {
            return;
        }
        MinecraftServer server = event.getServer();
        for (UUID uuid : List.copyOf(SESSIONS.keySet())) {
            ServerPlayer player = server.getPlayerList().getPlayer(uuid);
            Session session = SESSIONS.get(uuid);
            if (player != null && session.awaitingOrigin && server.getTickCount() % 10 == 0) {
                offerIfChosen(player, session);
            }
            if (player == null || session.stage == Stage.OFFERED) {
                continue;
            }
            player.setDeltaMovement(Vec3.ZERO);
            player.resetFallDistance();
            if (server.getTickCount() - session.startTick > MAX_PLAY_TICKS) {
                SkyloreIslands.LOGGER.warn("Arrival cutscene for {} never finished; landing them.", player.getGameProfile().getName());
                finish(player);
            }
        }
    }

    @SubscribeEvent
    public static void onLoggedIn(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer player && player.getPersistentData().getBoolean(ARRIVING_TAG)) {
            // Left mid-scene: parked in the transit dimension or hovering over the island.
            land(player, false);
        }
    }

    @SubscribeEvent
    public static void onLoggedOut(PlayerEvent.PlayerLoggedOutEvent event) {
        SESSIONS.remove(event.getEntity().getUUID());
    }

    @SubscribeEvent
    public static void onDamage(LivingIncomingDamageEvent event) {
        if (event.getEntity() instanceof ServerPlayer player && SESSIONS.containsKey(player.getUUID())) {
            event.setCanceled(true);
        }
    }

    @SubscribeEvent
    public static void onServerStopped(ServerStoppedEvent event) {
        SESSIONS.clear();
    }

    /** The player's Skylore species path ("enoki"), or "" when Origins can't tell us. */
    static String species(ServerPlayer player) {
        String id = originFromApi(player);
        if (id == null) {
            String nbt = player.saveWithoutId(new CompoundTag()).toString();
            for (String species : SPECIES) {
                if (nbt.contains("\"skylore:" + species + "\"")) {
                    id = "skylore:" + species;
                    break;
                }
            }
        }
        if (id != null && id.startsWith("skylore:") && SPECIES.contains(id.substring(8))) {
            return id.substring(8);
        }
        return "";
    }

    /** Origins isn't a compile dependency, so ask it reflectively, the same two ways the pack's KubeJS does. */
    private static String originFromApi(ServerPlayer player) {
        try {
            Class<?> components = Class.forName("io.github.apace100.origins.registry.ModComponents");
            Class<?> layers = Class.forName("io.github.apace100.origins.origin.OriginLayers");
            Object layer = layers.getMethod("getLayer", ResourceLocation.class)
                    .invoke(null, ResourceLocation.fromNamespaceAndPath("origins", "origin"));
            Object key = components.getField("ORIGIN").get(null);
            Object component = key.getClass().getMethod("get", Object.class).invoke(key, player);
            return originId(component, layer);
        } catch (ReflectiveOperationException | LinkageError | RuntimeException ignored) {
        }
        try {
            Class<?> componentClass = Class.forName("io.github.apace100.origins.component.OriginComponent");
            Class<?> layers = Class.forName("io.github.apace100.origins.registry.OriginLayers");
            Object key = componentClass.getField("KEY").get(null);
            Object component = key.getClass().getMethod("get", Object.class).invoke(key, player);
            Object layer = layers.getMethod("getLayer", String.class).invoke(null, "origins:origin");
            return originId(component, layer);
        } catch (ReflectiveOperationException | LinkageError | RuntimeException ignored) {
        }
        return null;
    }

    private static String originId(Object component, Object layer) throws ReflectiveOperationException {
        if (component == null || layer == null) {
            return null;
        }
        for (Method method : component.getClass().getMethods()) {
            if (method.getName().equals("getOrigin") && method.getParameterCount() == 1) {
                Object origin = method.invoke(component, layer);
                return origin == null ? null : String.valueOf(origin.getClass().getMethod("getIdentifier").invoke(origin));
            }
        }
        return null;
    }

    private enum Stage { OFFERED, SPACE, APPROACH }

    private static final class Session {
        BlockPos stand;
        Stage stage = Stage.OFFERED;
        /** Not offered yet: still waiting for the player to pick an origin. */
        boolean awaitingOrigin;
        /** Which transit spot this player has; -1 until the space part starts. */
        int slot = -1;
        int startTick;
        boolean test;
        float from;
        boolean hold;

        Session(BlockPos stand) {
            this.stand = stand;
        }
    }
}
