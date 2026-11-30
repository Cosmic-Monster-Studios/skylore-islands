package com.skylore.islands.worldgen;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * A small model of vanilla 1.21.1 water ticks ({@code FlowingFluid.tick}, {@code getNewLiquid}, {@code spread}) over
 * the blocks the game places, so river spills can be checked for source creep without the game.
 *
 * <p>Rules kept exactly: a non-source cell becomes a source with two or more horizontal source neighbours and a
 * solid block or a source directly below; otherwise it falls (amount 8) under water, or takes the largest
 * horizontal amount less one. Water spreads down into air; it spreads sideways only when it is a source, or when
 * the block below can't take water (solid), or with three source neighbours while falling. Water never replaces
 * water. The side spread is over-approximated: every horizontal air neighbour is wetted, not only the ones on the
 * shortest path to a drop, so a pass here is a pass in the game.
 */
final class FluidSim {

    static final int SOLID = -1;
    static final int AIR = 0;
    static final int SOURCE = 8;
    private static final int FALLING = 16;

    /** A flowing cell's code: its amount, plus FALLING. */
    static int flowing(int amount, boolean falling) {
        return amount | (falling ? FALLING : 0);
    }

    static boolean wet(int c) {
        return c > 0;
    }

    static boolean source(int c) {
        return c == SOURCE;
    }

    static int amount(int c) {
        return c & 15;
    }

    static boolean falling(int c) {
        return (c & FALLING) != 0;
    }

    /** What the game holds at a block before any tick: SOLID, AIR, SOURCE or a flowing code. */
    interface World {
        int at(int x, int y, int z);
    }

    private final World world;
    private final Map<Long, Integer> cells = new HashMap<>();
    private final Set<Long> initiallyWet = new HashSet<>();
    private static final int[][] SIDES = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};

    FluidSim(World world) {
        this.world = world;
    }

    private static long key(int x, int y, int z) {
        return ((long) (x & 0x3FFFFFF) << 38) | ((long) (z & 0x3FFFFFF) << 12) | (y & 0xFFF);
    }

    int get(int x, int y, int z) {
        long k = key(x, y, z);
        Integer c = cells.get(k);
        if (c == null) {
            c = world.at(x, y, z);
            cells.put(k, c);
            if (wet(c)) {
                initiallyWet.add(k);
            }
        }
        return c;
    }

    private void set(int x, int y, int z, int c) {
        get(x, y, z);
        cells.put(key(x, y, z), c);
    }

    int newLiquid(int x, int y, int z) {
        int max = 0;
        int sources = 0;
        for (int[] s : SIDES) {
            int c = get(x + s[0], y, z + s[1]);
            if (wet(c)) {
                if (source(c)) {
                    sources++;
                }
                max = Math.max(max, amount(c));
            }
        }
        if (sources >= 2) {
            int below = get(x, y - 1, z);
            if (below == SOLID || source(below)) {
                return SOURCE;
            }
        }
        if (wet(get(x, y + 1, z))) {
            return flowing(8, true);
        }
        int k = max - 1;
        return k <= 0 ? AIR : flowing(k, false);
    }

    /** One problem found by {@link #run}, or null. */
    record Problem(String what, int x, int y, int z) {
        /** True when water reached a block that was dry, as opposed to a placed cell that isn't settled. */
        boolean isLeak() {
            return what.startsWith("water spread");
        }

        @Override
        public String toString() {
            return what + " at " + x + "," + y + "," + z;
        }
    }

    /**
     * Ticks every wet start cell, then every cell a change touches, until nothing changes. Returns the first
     * placed flowing cell that is not a fixed point, or the first block that gets wet but wasn't, or a problem when
     * cells are still queued after maxTicks (the water hasn't settled, so it proves nothing), or null.
     */
    Problem run(Iterable<int[]> start, int maxTicks) {
        ArrayDeque<int[]> queue = new ArrayDeque<>();
        for (int[] p : start) {
            int c = get(p[0], p[1], p[2]);
            if (!wet(c)) {
                continue;
            }
            if (!source(c) && newLiquid(p[0], p[1], p[2]) != c) {
                return new Problem("placed flowing cell " + c + " is not a fixed point (ticks to "
                        + newLiquid(p[0], p[1], p[2]) + ")", p[0], p[1], p[2]);
            }
            queue.add(p);
        }
        int ticks = 0;
        while (!queue.isEmpty() && ticks++ < maxTicks) {
            int[] p = queue.poll();
            int x = p[0];
            int y = p[1];
            int z = p[2];
            int c = get(x, y, z);
            if (!wet(c)) {
                continue;
            }
            if (!source(c)) {
                int n = newLiquid(x, y, z);
                if (n != c) {
                    set(x, y, z, n);
                    touch(queue, x, y, z);
                    c = n;
                    if (!wet(c)) {
                        continue;
                    }
                }
            }
            int below = get(x, y - 1, z);
            boolean sides;
            if (below == AIR) {
                wetIfNew(queue, x, y - 1, z);
                sides = sourceNeighbours(x, y, z) >= 3;
            } else {
                // A water hole below (water, or air) stops a flowing cell spreading sideways.
                sides = source(c) || below == SOLID;
            }
            int spread = falling(c) ? 7 : amount(c) - 1;
            if (sides && spread > 0) {
                for (int[] s : SIDES) {
                    if (get(x + s[0], y, z + s[1]) == AIR) {
                        wetIfNew(queue, x + s[0], y, z + s[1]);
                    }
                }
            }
        }
        for (Map.Entry<Long, Integer> e : cells.entrySet()) {
            if (wet(e.getValue()) && !initiallyWet.contains(e.getKey())) {
                long k = e.getKey();
                int x = (int) (k >> 38);
                x = (x << 6) >> 6;
                int z = (int) ((k >> 12) & 0x3FFFFFF);
                z = (z << 6) >> 6;
                int y = (int) (k & 0xFFF);
                y = (y << 20) >> 20;
                return new Problem("water spread into a block that was dry (" + e.getValue() + ")", x, y, z);
            }
        }
        if (!queue.isEmpty()) {
            int[] p = queue.peek();
            return new Problem("not settled after " + maxTicks + " ticks, " + queue.size() + " cells still queued", p[0], p[1], p[2]);
        }
        return null;
    }

    private void wetIfNew(ArrayDeque<int[]> queue, int x, int y, int z) {
        int n = newLiquid(x, y, z);
        if (wet(n)) {
            set(x, y, z, n);
            touch(queue, x, y, z);
        }
    }

    private int sourceNeighbours(int x, int y, int z) {
        int n = 0;
        for (int[] s : SIDES) {
            if (source(get(x + s[0], y, z + s[1]))) {
                n++;
            }
        }
        return n;
    }

    private static void touch(ArrayDeque<int[]> queue, int x, int y, int z) {
        queue.add(new int[] {x, y, z});
        queue.add(new int[] {x, y - 1, z});
        queue.add(new int[] {x, y + 1, z});
        for (int[] s : SIDES) {
            queue.add(new int[] {x + s[0], y, z + s[1]});
        }
    }
}
