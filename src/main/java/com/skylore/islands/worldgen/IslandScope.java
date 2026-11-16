package com.skylore.islands.worldgen;

import net.minecraft.core.Holder;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.ServerLevelAccessor;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;

/**
 * Which dimensions get sky islands: the Overworld and the Nether, nothing else. Every other
 * dimension (Ad Astra planets and orbits, the End, other mods' worlds) must generate and behave
 * exactly as it would without this mod, so every island hook asks here first.
 *
 * <p>Generators are matched by their noise settings key, levels by their dimension key. Some
 * planets use stone as their default block, so the default block is not a safe test.
 *
 * <p>Hooks that get no generator or level (per-block noise, carvers, terrain adaptation) read a
 * per-thread flag instead. It defaults to on, which keeps the old Overworld behaviour on any path
 * that is not wrapped; the generator entry points switch it off for their own call when the
 * generator is not an island one and restore it afterwards.
 */
public final class IslandScope {
    private IslandScope() {}

    private static final ThreadLocal<boolean[]> ACTIVE = ThreadLocal.withInitial(() -> new boolean[]{true});

    public static boolean isIslandSettings(Holder<NoiseGeneratorSettings> settings) {
        return settings.is(NoiseGeneratorSettings.OVERWORLD) || settings.is(NoiseGeneratorSettings.NETHER);
    }

    public static boolean isIslandGenerator(ChunkGenerator generator) {
        return generator instanceof NoiseBasedChunkGenerator noise && isIslandSettings(noise.generatorSettings());
    }

    public static boolean isIslandDimension(ResourceKey<Level> dimension) {
        return Level.OVERWORLD.equals(dimension) || Level.NETHER.equals(dimension);
    }

    public static boolean isIslandLevel(Level level) {
        return level != null && isIslandDimension(level.dimension());
    }

    /** Unknown accessors (no backing level) count as not island, so they stay vanilla. */
    public static boolean isIslandLevel(LevelAccessor level) {
        if (level instanceof Level lvl) {
            return isIslandLevel(lvl);
        }
        if (level instanceof ServerLevelAccessor sla) {
            return isIslandLevel(sla.getLevel());
        }
        return false;
    }

    /** False only inside a generator call for a dimension without islands. */
    public static boolean active() {
        return ACTIVE.get()[0];
    }

    /** Sets the flag for the current call and returns the previous value for {@link #exit}. */
    public static boolean enter(boolean islands) {
        boolean[] state = ACTIVE.get();
        boolean previous = state[0];
        state[0] = islands;
        return previous;
    }

    public static void exit(boolean previous) {
        ACTIVE.get()[0] = previous;
    }
}
