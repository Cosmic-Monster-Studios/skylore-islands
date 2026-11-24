package com.skylore.islands.worldgen;

import com.skylore.islands.config.SkyloreConfig;
import com.skylore.islands.worldgen.density.CellularIslandDensityFunction;
import com.skylore.islands.worldgen.density.CellularIslandDensityFunction.IslandLayout;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReferenceArray;
import java.util.function.Function;

/**
 * Per-island results that are slow to work out, shared by every thread as {@link ShatteredIsland} shares its pieces:
 * layouts live in each worker thread's own cache, so a result cached on the layout alone would be worked out again on
 * every thread. A result is deterministic in the layout, the layout stamp and the config generation. The first thread
 * to need one claims the slot and builds it; any other thread needing the same island meanwhile waits for that build
 * rather than repeating it. A build must not wait on another build of the same table. Direct-mapped: a collision
 * overwrites the slot, and threads already waiting keep the build they were waiting for.
 */
final class SharedIslandBuilds<T> {
    private static final int SLOTS = 256;

    private final AtomicReferenceArray<Entry<T>> slots = new AtomicReferenceArray<>(SLOTS);
    private final Function<IslandLayout, T> build;

    SharedIslandBuilds(Function<IslandLayout, T> build) {
        this(build, true);
    }

    /**
     * With {@code byGeneration} false, a build is kept across config changes that leave the layouts as they are (a
     * type's chance, say): for results that depend on the layout and the island band alone.
     */
    SharedIslandBuilds(Function<IslandLayout, T> build, boolean byGeneration) {
        this.build = build;
        this.byGeneration = byGeneration;
    }

    private final boolean byGeneration;

    /**
     * The world and every config value the layouts are made from (the chances a rooted island's altitude reads among
     * them), but not the config generation, which any change bumps (the cascade chance, say).
     */
    static long layoutStamp() {
        long h = CellularIslandDensityFunction.worldSeed() * 0x9E3779B97F4A7C15L ^ CellularIslandDensityFunction.layoutSalt();
        h = h * 31 + SkyloreConfig.cellSize();
        h = h * 31 + SkyloreConfig.minIslandAltitude();
        h = h * 31 + SkyloreConfig.maxIslandAltitude();
        h = h * 31 + SkyloreConfig.minIslandRadius();
        h = h * 31 + SkyloreConfig.maxIslandRadius();
        h = h * 31 + IslandType.altitudeKey();
        return h * 31 + SkyloreConfig.islandDensity();
    }

    /** The result for {@code l}: another thread's finished build, or a new one. */
    T get(IslandLayout l) {
        long stamp = byGeneration ? com.skylore.islands.worldgen.IslandLayout.columnStamp() * 31L + SkyloreConfig.generation()
                : layoutStamp();
        long h = (stamp ^ (((long) l.cellX << 32) ^ (l.cellZ & 0xFFFFFFFFL))) * 0x9E3779B97F4A7C15L;
        h ^= h >>> 29;
        int slot = (int) h & (SLOTS - 1);
        while (true) {
            Entry<T> e = slots.get(slot);
            if (e != null && e.matches(stamp, l)) {
                return e.built.join();
            }
            Entry<T> mine = new Entry<>(stamp, l);
            if (!slots.compareAndSet(slot, e, mine)) {
                continue;
            }
            T result;
            try {
                result = build.apply(l);
            } catch (RuntimeException | Error t) {
                mine.built.completeExceptionally(t);
                slots.compareAndSet(slot, mine, null);
                throw t;
            }
            mine.built.complete(result);
            return result;
        }
    }

    /** Drops every build, so the next {@link #get} builds again (test hook). */
    void forget() {
        for (int i = 0; i < SLOTS; i++) {
            slots.set(i, null);
        }
    }

    /** One layout's build, finished or under way, with everything that identifies the layout it is for. */
    private static final class Entry<T> {
        final long stamp;
        final int cellX;
        final int cellZ;
        final int centerX;
        final int centerZ;
        final int altitude;
        final int baseRadius;
        final int archetype;
        final long cellHash;
        final CompletableFuture<T> built = new CompletableFuture<>();

        Entry(long stamp, IslandLayout l) {
            this.stamp = stamp;
            cellX = l.cellX;
            cellZ = l.cellZ;
            centerX = l.centerX;
            centerZ = l.centerZ;
            altitude = l.altitude;
            baseRadius = l.baseRadius;
            archetype = l.archetype;
            cellHash = l.cellHash;
        }

        boolean matches(long stamp, IslandLayout l) {
            return this.stamp == stamp && cellX == l.cellX && cellZ == l.cellZ && centerX == l.centerX
                    && centerZ == l.centerZ && altitude == l.altitude && baseRadius == l.baseRadius
                    && archetype == l.archetype && cellHash == l.cellHash;
        }
    }
}
