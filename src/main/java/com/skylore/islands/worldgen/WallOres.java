package com.skylore.islands.worldgen;

import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/**
 * The ores scattered through the exposed rock walls of typed islands (a geode's chamber, a shattered island's cracks),
 * so the reward rules live in one place: about one wall block in {@link #ONE_IN} is an ore; gold only from
 * {@link #GOLD_FROM} blocks under the island's top, redstone and lapis from {@link #REDSTONE_FROM}; diamonds only in the
 * lowest fifth of the belly, where they are one wall block in {@code ONE_IN * 100 / DIAMOND_PICKS}.
 */
public final class WallOres {
    /** One wall block in this many is an ore. */
    static final int ONE_IN = 48;
    /** Ores by depth under the island's top, in blocks of real terrain. */
    static final int GOLD_FROM = 15;
    static final int REDSTONE_FROM = 25;
    /** Of every 100 ores in the lowest fifth, this many are diamond: one wall block in 1600. */
    private static final int DIAMOND_PICKS = 3;

    private WallOres() {
    }

    /**
     * The ore at wall block (x, y, z), or null for plain rock. {@code depth} is how far under the top of the terrain the
     * block lies, no deeper than the real top can be (callers take off the slack between their designed top and the
     * interpolated one); {@code lowestFifth} is true only in the lowest fifth of the island's belly.
     */
    static BlockState oreAt(long seed, int x, int y, int z, double depth, boolean lowestFifth) {
        long h = hash(seed ^ 0x5DEECE66DL, x, y, z);
        if (Math.floorMod(h, (long) ONE_IN) != 0) {
            return null;
        }
        if (lowestFifth && Math.floorMod(h >>> 40, 100L) < DIAMOND_PICKS) {
            return Blocks.DIAMOND_ORE.defaultBlockState();
        }
        int pick = (int) Math.floorMod(h >>> 20, 100L);
        if (depth >= REDSTONE_FROM && pick < 16) {
            return pick < 8 ? Blocks.REDSTONE_ORE.defaultBlockState() : Blocks.LAPIS_ORE.defaultBlockState();
        }
        if (depth >= GOLD_FROM && pick < 30) {
            return Blocks.GOLD_ORE.defaultBlockState();
        }
        return pick < 55 ? Blocks.COAL_ORE.defaultBlockState()
                : pick < 80 ? Blocks.IRON_ORE.defaultBlockState() : Blocks.COPPER_ORE.defaultBlockState();
    }

    private static long hash(long seed, int x, int y, int z) {
        long h = seed ^ (x * 0x9E3779B97F4A7C15L) ^ (y * 0xC2B2AE3D27D4EB4FL) ^ (z * 0x165667B19E3779F9L);
        h ^= h >>> 33;
        h *= 0xFF51AFD7ED558CCDL;
        h ^= h >>> 33;
        return h;
    }
}
