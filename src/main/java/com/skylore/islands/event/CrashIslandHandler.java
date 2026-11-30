package com.skylore.islands.event;

import com.skylore.islands.SkyloreIslands;
import com.skylore.islands.api.CrashSiteBuiltEvent;
import com.skylore.islands.api.IslandCell;
import com.skylore.islands.config.SkyloreConfig;
import com.skylore.islands.cutscene.ArrivalCutscene;
import com.skylore.islands.gameplay.CrashArrival;
import com.skylore.islands.gameplay.PlayerTasks;
import com.skylore.islands.worldgen.CrashIslandSavedData;
import com.skylore.islands.worldgen.CrashSiteBuilder;
import com.skylore.islands.worldgen.CrashSiteSearch;
import com.skylore.islands.worldgen.IslandLayout;
import com.skylore.islands.worldgen.IslandLayoutBinder;
import com.skylore.islands.worldgen.IslandType;
import com.skylore.islands.worldgen.Volcano;
import com.skylore.islands.worldgen.density.CellularIslandDensityFunction;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.function.Supplier;


/**
 * Crash-lands each new player on their own forested island: a blasted crater, a wrecked ship and a black box.
 */
public class CrashIslandHandler {
    private static final int MAX_ALLOC_TRIES = 4096;
    /** Spots whose area gets loaded and checked for real trees, per player. */
    private static final int MAX_BUILD_ATTEMPTS = 36;
    /** Spots tried on one island before moving on to another, so a treeless island can't use up the search. */
    private static final int SPOTS_PER_ISLAND = 3;
    private static final int LOGIN_DELAY_TICKS = 20;
    private static final int RESPAWN_DELAY_TICKS = 5;

    @SubscribeEvent
    public static void onLoggedIn(PlayerEvent.PlayerLoggedInEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        if (!SkyloreConfig.crashIslandsEnabled() || player.level().dimension() != Level.OVERWORLD) {
            return;
        }
        CrashIslandSavedData data = CrashIslandSavedData.get(overworld(player));
        int[] assigned = data.assignedCell(player.getUUID());
        if (assigned == null) {
            schedule(player, LOGIN_DELAY_TICKS, true);
        } else if (!data.isBuilt(assigned[0], assigned[1])) {
            schedule(player, LOGIN_DELAY_TICKS, false);
        }
        // Already housed: leave the player where they logged out.
    }

    @SubscribeEvent
    public static void onRespawn(PlayerEvent.PlayerRespawnEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        if (!SkyloreConfig.crashIslandsEnabled() || player.level().dimension() != Level.OVERWORLD) {
            return;
        }
        // A bed, anchor or the stored crash-island spawn wins; only fall back when none is left.
        if (player.getRespawnPosition() != null) {
            return;
        }
        schedule(player, RESPAWN_DELAY_TICKS, false);
    }

    /** Lands a player who still has no crash site (they skipped or left the cutscene before it was found). */
    public static void redeliver(ServerPlayer player) {
        if (SkyloreConfig.crashIslandsEnabled()) {
            schedule(player, RESPAWN_DELAY_TICKS, true);
        }
    }

    private static void schedule(ServerPlayer player, int delay, boolean announce) {
        PlayerTasks.schedule(player, delay, live -> deliver(live, announce));
    }

    private static void deliver(ServerPlayer player, boolean announce) {
        if (player.level().dimension() != Level.OVERWORLD || CrashSiteSearch.searching(player.getUUID())) {
            return;
        }
        ServerLevel level = player.serverLevel();
        IslandLayoutBinder.bindFromLevel(level);
        CrashIslandSavedData data = CrashIslandSavedData.get(overworld(player));
        int[] assigned = data.assignedCell(player.getUUID());
        if (assigned != null && data.isBuilt(assigned[0], assigned[1])) {
            // A crash whose cutscene never got to the impact (the game stopped mid-scene): blast it now.
            blastPending(player, level, data, assigned[0], assigned[1]);
            BlockPos site = data.site(assigned[0], assigned[1]);
            Vec3 stand = site != null
                    ? CrashSiteBuilder.standAt(level, site)
                    : CrashSiteBuilder.legacyStand(level, assigned[0], assigned[1]);
            BlockPos spawn = BlockPos.containing(stand);
            if (announce || player.getRespawnPosition() == null) {
                // forced: vanilla clears non-forced spawns that have no bed/anchor block.
                player.setRespawnPosition(Level.OVERWORLD, spawn, player.getYRot(), true, false);
            }
            player.teleportTo(stand.x, stand.y, stand.z);
            return;
        }
        if (assigned != null) {
            data.release(player.getUUID());
        }
        // The search takes several seconds of background chunk generation. With the cutscene it runs during the
        // space part; otherwise the player waits where they spawned, with the game still running.
        if (ArrivalCutscene.eligible(player)) {
            ArrivalCutscene.start(player, null);
        }
        CrashSiteSearch.start(player, level, candidates(level, data),
                found -> {
                    ServerPlayer live = player.server.getPlayerList().getPlayer(player.getUUID());
                    if (live == null) {
                        CrashSiteSearch.release(found.cellX(), found.cellZ());
                    } else {
                        land(live, level, data, found);
                    }
                },
                () -> {
                    ArrivalCutscene.abandon(player);
                    player.sendSystemMessage(Component.literal("No forested island found to crash on."));
                });
    }

    /** A fresh crash site was found: claim it, then play the cutscene or wake the player up on it. */
    private static void land(ServerPlayer player, ServerLevel level, CrashIslandSavedData data, CrashSiteSearch.Found found) {
        // With the arrival cutscene the crater can't be there before the ship hits: blast it on impact.
        boolean deferred = ArrivalCutscene.awaitingSite(player);
        BlockPos at = found.site();
        data.assign(player.getUUID(), found.cellX(), found.cellZ());
        if (deferred) {
            data.markPending(found.cellX(), found.cellZ(), at);
        } else {
            at = CrashSiteBuilder.buildAt(level, at, siteSeed(found.cellX(), found.cellZ()));
            CrashSiteSearch.release(found.cellX(), found.cellZ());
            data.markBuilt(found.cellX(), found.cellZ(), at);
            announce(player);
        }
        Vec3 stand = CrashSiteBuilder.standAt(level, at);
        BlockPos spawn = BlockPos.containing(stand);
        player.setRespawnPosition(Level.OVERWORLD, spawn, player.getYRot(), true, false);
        SkyloreIslands.LOGGER.info("Crash site for {} -> {}", player.getGameProfile().getName(), spawn);
        if (deferred) {
            // The cutscene ends in arrive(), which does the teleport and wake-up below.
            ArrivalCutscene.siteFound(player, spawn);
            return;
        }
        player.teleportTo(stand.x, stand.y, stand.z);
        CrashArrival.wakeUp(player);
        NeoForge.EVENT_BUS.post(new CrashSiteBuiltEvent(player, new IslandCell(found.cellX(), found.cellZ()), spawn));
    }

    /** The moment the cutscene's ship hits: blast the player's crater if it isn't there yet. */
    public static void impact(ServerPlayer player) {
        ServerLevel level = overworld(player);
        CrashIslandSavedData data = CrashIslandSavedData.get(level);
        int[] assigned = data.assignedCell(player.getUUID());
        if (assigned != null) {
            blastPending(player, level, data, assigned[0], assigned[1]);
        }
    }

    /** Tells everyone on the server (and its log) that a new player has come down. Never says where. */
    private static void announce(ServerPlayer player) {
        player.server.getPlayerList().broadcastSystemMessage(
                Component.literal("[BLACK BOX] ").withStyle(ChatFormatting.DARK_AQUA)
                        .append(Component.translatableWithFallback("message.skylore_islands.crash",
                                "Distress beacon: %s has crashed on Atmos.", player.getDisplayName()).withStyle(ChatFormatting.GRAY)),
                false);
    }

    private static void blastPending(ServerPlayer player, ServerLevel level, CrashIslandSavedData data, int cellX, int cellZ) {
        if (!data.isPending(cellX, cellZ)) {
            return;
        }
        announce(player);
        BlockPos site = data.site(cellX, cellZ);
        BlockPos stand = CrashSiteBuilder.buildAt(level, site, siteSeed(cellX, cellZ));
        CrashSiteSearch.release(cellX, cellZ);
        data.markBlasted(cellX, cellZ, stand);
        CRATER_CENTERS.put(CrashIslandSavedData.pack(cellX, cellZ), site);
    }

    /** Where each freshly blasted crater's middle (and the wreck) is, so the player can wake up facing it. */
    private static final java.util.Map<Long, BlockPos> CRATER_CENTERS = new java.util.HashMap<>();

    private static long siteSeed(int cellX, int cellZ) {
        return CellularIslandDensityFunction.worldSeed() ^ (CrashIslandSavedData.pack(cellX, cellZ) * 0x9E3779B97F4A7C15L);
    }

    /** Lands a player on their crash site with the fresh-arrival wake-up, after the cutscene. */
    public static void arrive(ServerPlayer player) {
        ServerLevel level = overworld(player);
        CrashIslandSavedData data = CrashIslandSavedData.get(level);
        int[] assigned = data.assignedCell(player.getUUID());
        if (assigned == null) {
            return;
        }
        // Skipped (or left) before the impact: the crater goes in now.
        blastPending(player, level, data, assigned[0], assigned[1]);
        BlockPos site = data.standOf(player.getUUID());
        if (site == null) {
            return;
        }
        Vec3 stand = CrashSiteBuilder.standAt(level, site);
        // Come to looking at the wreck rather than at the crater wall.
        float yaw = player.getYRot();
        BlockPos center = CRATER_CENTERS.remove(CrashIslandSavedData.pack(assigned[0], assigned[1]));
        if (center != null && (center.getX() != Mth.floor(stand.x) || center.getZ() != Mth.floor(stand.z))) {
            yaw = (float) Math.toDegrees(Math.atan2(-(center.getX() + 0.5 - stand.x), center.getZ() + 0.5 - stand.z));
        }
        player.teleportTo(level, stand.x, stand.y, stand.z, yaw, 10.0F);
        // The stand moved down into the crater since the spot was picked.
        player.setRespawnPosition(Level.OVERWORLD, BlockPos.containing(stand), yaw, true, false);
        CrashArrival.wakeUp(player);
        NeoForge.EVENT_BUS.post(new CrashSiteBuiltEvent(player, new IslandCell(assigned[0], assigned[1]), BlockPos.containing(stand)));
    }

    /**
     * Hands out crash-site candidates on islands drawn at random from the band between the configured minimum
     * and maximum distance from the world spawn point: unclaimed forested islands nobody is on, a few columns
     * each, up to {@link #MAX_BUILD_ATTEMPTS} spots in all. Null when none turned up.
     */
    private static Supplier<CrashSiteSearch.Candidate> candidates(ServerLevel level, CrashIslandSavedData data) {
        boolean skipOrigin = SkyloreConfig.crashIslandSkipOriginCell();
        int cellSize = SkyloreConfig.cellSize();
        int minAlt = SkyloreConfig.minIslandAltitude();
        int maxAlt = SkyloreConfig.maxIslandAltitude();
        int minRad = SkyloreConfig.minIslandRadius();
        int maxRad = SkyloreConfig.maxIslandRadius();
        BlockPos spawn = level.getSharedSpawnPos();
        int minDistance = SkyloreConfig.crashMinDistance();
        int maxDistance = SkyloreConfig.crashMaxDistance();
        RandomSource random = RandomSource.create();
        Deque<CrashSiteSearch.Candidate> queued = new ArrayDeque<>();
        int[] tries = {0};
        int[] handed = {0};
        return () -> {
            while (queued.isEmpty() && tries[0] < MAX_ALLOC_TRIES) {
                tries[0]++;
                // Any direction, any distance in the band; then whichever island's cell that point falls in.
                double angle = random.nextDouble() * Math.PI * 2.0;
                double distance = minDistance + random.nextDouble() * (maxDistance - minDistance);
                int[] cell = CellularIslandDensityFunction.cellOfWarped(
                        spawn.getX() + (int) Math.round(Math.cos(angle) * distance),
                        spawn.getZ() + (int) Math.round(Math.sin(angle) * distance), cellSize);
                int cellX = cell[0];
                int cellZ = cell[1];
                if ((skipOrigin && cellX == 0 && cellZ == 0) || data.isClaimed(cellX, cellZ) || CrashSiteSearch.trying(cellX, cellZ)) {
                    continue;
                }
                CellularIslandDensityFunction.IslandLayout layout = CellularIslandDensityFunction.layoutForCell(
                        cellX, cellZ, cellSize, minAlt, maxAlt, minRad, maxRad);
                if (unsuitableForCrash(layout) || layout.baseRadius < SkyloreConfig.crashMinIslandRadius()) {
                    continue;
                }
                double fromSpawn = Math.hypot(layout.centerX - spawn.getX(), layout.centerZ - spawn.getZ());
                if (fromSpawn < minDistance || fromSpawn > maxDistance || occupied(level, cellX, cellZ, cellSize)) {
                    continue;
                }
                for (int[] site : CrashSiteBuilder.candidateSites(level, layout, siteSeed(cellX, cellZ))) {
                    if (queued.size() >= SPOTS_PER_ISLAND) {
                        break;
                    }
                    queued.add(new CrashSiteSearch.Candidate(cellX, cellZ, site[0], site[1]));
                }
            }
            if (queued.isEmpty() || handed[0]++ >= MAX_BUILD_ATTEMPTS) {
                return null;
            }
            // A cell another player claimed, or started trying, meanwhile is skipped.
            CrashSiteSearch.Candidate next = queued.poll();
            while (next != null && (data.isClaimed(next.cellX(), next.cellZ()) || CrashSiteSearch.trying(next.cellX(), next.cellZ()))) {
                next = queued.poll();
            }
            return next;
        };
    }

    /** Bowl islands, volcanoes and the shattered, spire, geode and frozen types never take a crash site. */
    public static boolean unsuitableForCrash(CellularIslandDensityFunction.IslandLayout layout) {
        return layout == null || IslandLayout.isBowlArchetype(layout.archetype) || Volcano.isVolcano(layout)
                || IslandType.of(layout) != IslandType.NONE;
    }

    /** Whether a player is on this island right now, or respawns on it: nobody's home gets a crater. */
    private static boolean occupied(ServerLevel level, int cellX, int cellZ, int cellSize) {
        for (ServerPlayer other : level.getServer().getPlayerList().getPlayers()) {
            if (other.level() == level && inCell(other.blockPosition(), cellX, cellZ, cellSize)) {
                return true;
            }
            BlockPos respawn = other.getRespawnPosition();
            if (respawn != null && other.getRespawnDimension() == level.dimension() && inCell(respawn, cellX, cellZ, cellSize)) {
                return true;
            }
        }
        return false;
    }

    private static boolean inCell(BlockPos pos, int cellX, int cellZ, int cellSize) {
        int[] cell = CellularIslandDensityFunction.cellOfWarped(pos.getX(), pos.getZ(), cellSize);
        return cell[0] == cellX && cell[1] == cellZ;
    }

    private static ServerLevel overworld(ServerPlayer player) {
        ServerLevel overworld = player.server.getLevel(Level.OVERWORLD);
        return overworld != null ? overworld : player.serverLevel();
    }
}
