package com.skylore.islands.worldgen;

import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.level.ChunkPos;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Finds a player's crash site over several ticks. Each candidate's area is asked for with chunk tickets and
 * generates on the worker threads; the spot is only checked once all of it is in. Loading it all at once on the
 * server thread froze the game for 7 to 12 seconds on a new world's first join.
 */
public final class CrashSiteSearch {
    /** Full-status tickets, not ticking ones: the area only has to exist, not run. */
    private static final TicketType<ChunkPos> TICKET = TicketType.create("skylore_islands:crash_site", Comparator.comparingLong(ChunkPos::toLong));
    /** A candidate whose area never finishes loading is passed over. */
    private static final int CANDIDATE_TIMEOUT_TICKS = 20 * 30;

    /** One spot to try: its island cell and the crater's centre column. */
    public record Candidate(int cellX, int cellZ, int x, int z) {}

    public record Found(int cellX, int cellZ, BlockPos site) {}

    private static final Map<UUID, Search> SEARCHES = new HashMap<>();
    /** Areas still held loaded for found sites, by cell, until the crater is blasted. */
    private static final Map<Long, Held> HELD = new HashMap<>();

    private record Held(ServerLevel level, List<ChunkPos> area) {}

    private CrashSiteSearch() {}

    /**
     * Starts searching for {@code player}: {@code next} hands out candidates (null when there are none left),
     * {@code found} gets the first good one, {@code exhausted} runs when none was.
     */
    public static void start(ServerPlayer player, ServerLevel level, Supplier<Candidate> next, Consumer<Found> found, Runnable exhausted) {
        cancel(player.getUUID());
        SEARCHES.put(player.getUUID(), new Search(level, next, found, exhausted));
    }

    public static boolean searching(UUID player) {
        return SEARCHES.containsKey(player);
    }

    /** Whether another search is trying this cell right now, so two players don't land on one island. */
    public static boolean trying(int cellX, int cellZ) {
        for (Search search : SEARCHES.values()) {
            if (search.candidate != null && search.candidate.cellX == cellX && search.candidate.cellZ == cellZ) {
                return true;
            }
        }
        return false;
    }

    /** Lets a found site's area unload, once its crater is built. */
    public static void release(int cellX, int cellZ) {
        Held held = HELD.remove(CrashIslandSavedData.pack(cellX, cellZ));
        if (held != null) {
            removeTickets(held.level, held.area);
        }
    }

    private static void cancel(UUID player) {
        Search search = SEARCHES.remove(player);
        if (search != null) {
            search.drop();
        }
    }

    @SubscribeEvent
    public static void onServerTick(ServerTickEvent.Post event) {
        if (SEARCHES.isEmpty()) {
            return;
        }
        MinecraftServer server = event.getServer();
        for (UUID uuid : List.copyOf(SEARCHES.keySet())) {
            Search search = SEARCHES.get(uuid);
            if (server.getPlayerList().getPlayer(uuid) == null) {
                // Logged out mid-search: the next login starts over.
                cancel(uuid);
            } else if (search.step()) {
                SEARCHES.remove(uuid);
            }
        }
    }

    @SubscribeEvent
    public static void onServerStopped(ServerStoppedEvent event) {
        // The tickets go with the server.
        SEARCHES.clear();
        HELD.clear();
    }

    private static void addTickets(ServerLevel level, List<ChunkPos> area) {
        ServerChunkCache chunks = level.getChunkSource();
        for (ChunkPos chunk : area) {
            chunks.addRegionTicket(TICKET, chunk, 0, chunk);
        }
    }

    private static void removeTickets(ServerLevel level, List<ChunkPos> area) {
        ServerChunkCache chunks = level.getChunkSource();
        for (ChunkPos chunk : area) {
            chunks.removeRegionTicket(TICKET, chunk, 0, chunk);
        }
    }

    private static final class Search {
        final ServerLevel level;
        final Supplier<Candidate> next;
        final Consumer<Found> found;
        final Runnable exhausted;
        Candidate candidate;
        List<ChunkPos> area;
        int waited;

        Search(ServerLevel level, Supplier<Candidate> next, Consumer<Found> found, Runnable exhausted) {
            this.level = level;
            this.next = next;
            this.found = found;
            this.exhausted = exhausted;
        }

        /** One tick of work. True when the search is over, one way or the other. */
        boolean step() {
            if (candidate == null) {
                candidate = next.get();
                if (candidate == null) {
                    exhausted.run();
                    return true;
                }
                area = CrashSiteBuilder.areaChunks(candidate.x, candidate.z);
                addTickets(level, area);
                waited = 0;
                return false;
            }
            if (++waited > CANDIDATE_TIMEOUT_TICKS) {
                drop();
                return false;
            }
            for (ChunkPos chunk : area) {
                if (level.getChunkSource().getChunkNow(chunk.x, chunk.z) == null) {
                    return false;
                }
            }
            BlockPos site = CrashSiteBuilder.checkSite(level, candidate.x, candidate.z);
            if (site == null) {
                drop();
                return false;
            }
            // Keep the area in until the crater goes in (on impact, or straight away without the cutscene).
            HELD.put(CrashIslandSavedData.pack(candidate.cellX, candidate.cellZ), new Held(level, area));
            Found result = new Found(candidate.cellX, candidate.cellZ, site);
            candidate = null;
            found.accept(result);
            return true;
        }

        /** Gives up on the current candidate and lets its area go. */
        void drop() {
            if (candidate != null) {
                removeTickets(level, area);
                candidate = null;
            }
        }
    }
}
