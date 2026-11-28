package com.skylore.islands.worldgen;

import com.skylore.islands.config.SkyloreConfig;
import com.skylore.islands.worldgen.density.CellularIslandDensityFunction;
import com.skylore.islands.worldgen.density.CellularIslandDensityFunction.IslandLayout;
import com.skylore.islands.worldgen.density.OceanBowlContinentalnessDensityFunction;

/**
 * Which special type, if any, an island has besides volcano and mushroom: shattered, spire, geode, frozen, capsized,
 * honeycomb, fossil, rooted, cascade, mesa, toadstool, stormcap, archway, cenote, paddy, atoll or chained. Rolls from
 * the island's own hash decide, so the answer never depends on query order and an island has at most one type.
 * Ordinary islands pay one cached int compare.
 */
public final class IslandType {
    public static final int NONE = 0;
    public static final int SHATTERED = 1;
    public static final int SPIRE = 2;
    public static final int GEODE = 3;
    public static final int FROZEN = 4;
    public static final int CAPSIZED = 5;
    public static final int HONEYCOMB = 6;
    public static final int FOSSIL = 7;
    public static final int ROOTED = 8;
    public static final int CASCADE = 9;
    public static final int MESA = 10;
    public static final int TOADSTOOL = 11;
    public static final int STORMCAP = 12;
    public static final int ARCHWAY = 13;
    public static final int CENOTE = 14;
    public static final int PADDY = 15;
    public static final int ATOLL = 16;
    public static final int CHAINED = 17;
    /** The highest type constant. */
    public static final int LAST = CHAINED;

    private static final String[] NAMES = {"none", "shattered", "spire", "geode", "frozen", "capsized", "honeycomb",
            "fossil", "rooted", "cascade", "mesa", "toadstool", "stormcap", "archway", "cenote", "paddy",
            "atoll", "chained"};

    private static final int MIN_RADIUS_SHATTERED = 70;
    private static final int MIN_RADIUS_SPIRE = 45;
    private static final int MIN_RADIUS_GEODE = 60;
    private static final int MAX_RADIUS_DOME = 120;
    private static final int MIN_RADIUS_CAPSIZED = 45;
    private static final int MAX_RADIUS_CAPSIZED = 110;
    private static final int MIN_RADIUS_HONEYCOMB = 60;
    private static final int MAX_RADIUS_HONEYCOMB = 140;
    private static final int MIN_RADIUS_FOSSIL = 70;
    private static final int MIN_RADIUS_ROOTED = 50;
    private static final int MAX_RADIUS_ROOTED = 130;
    private static final int MIN_RADIUS_CASCADE = 70;
    private static final int MIN_RADIUS_MESA = 55;
    private static final int MAX_RADIUS_MESA = 120;
    private static final int MIN_RADIUS_TOADSTOOL = 50;
    private static final int MAX_RADIUS_TOADSTOOL = 110;
    private static final int MIN_RADIUS_STORMCAP = 60;
    private static final int MAX_RADIUS_STORMCAP = 130;
    private static final int MIN_RADIUS_ARCHWAY = 70;
    private static final int MAX_RADIUS_ARCHWAY = 140;
    private static final int MIN_RADIUS_CENOTE = 80;
    private static final int MIN_RADIUS_PADDY = 80;
    private static final int MAX_RADIUS_PADDY = 160;
    private static final int MIN_RADIUS_ATOLL = 80;
    private static final int MAX_RADIUS_ATOLL = 170;
    private static final int MIN_RADIUS_CHAINED = 60;
    private static final int MAX_RADIUS_CHAINED = 89;

    /** Angles sampled round the outline for {@link #minReach}. */
    private static final int REACH_SAMPLES = 64;

    /** The state keeps the type plus one (up to 18) in these low bits; the config generation sits above them. */
    private static final int STATE_BITS = 5;

    private IslandType() {
    }

    /** The island's type, one of the constants above. */
    public static int of(IslandLayout l) {
        int state = l.islandTypeState;
        int generation = SkyloreConfig.generation();
        // A state from another generation (or none yet, 0) is worked out again: a chance may have changed.
        if (state >>> STATE_BITS != generation) {
            state = generation << STATE_BITS | (compute(l) + 1);
            l.islandTypeState = state;
        }
        return (state & (1 << STATE_BITS) - 1) - 1;
    }

    public static boolean isShattered(IslandLayout l) {
        return of(l) == SHATTERED;
    }

    public static boolean isSpire(IslandLayout l) {
        return of(l) == SPIRE;
    }

    public static boolean isGeode(IslandLayout l) {
        return of(l) == GEODE;
    }

    public static boolean isFrozen(IslandLayout l) {
        return of(l) == FROZEN;
    }

    public static boolean isCapsized(IslandLayout l) {
        return of(l) == CAPSIZED;
    }

    public static boolean isHoneycomb(IslandLayout l) {
        return of(l) == HONEYCOMB;
    }

    public static boolean isFossil(IslandLayout l) {
        return of(l) == FOSSIL;
    }

    public static boolean isRooted(IslandLayout l) {
        return of(l) == ROOTED;
    }

    public static boolean isCascade(IslandLayout l) {
        return of(l) == CASCADE;
    }

    public static boolean isMesa(IslandLayout l) {
        return of(l) == MESA;
    }

    public static boolean isToadstool(IslandLayout l) {
        return of(l) == TOADSTOOL;
    }

    public static boolean isStormcap(IslandLayout l) {
        return of(l) == STORMCAP;
    }

    public static boolean isArchway(IslandLayout l) {
        return of(l) == ARCHWAY;
    }

    public static boolean isCenote(IslandLayout l) {
        return of(l) == CENOTE;
    }

    public static boolean isPaddy(IslandLayout l) {
        return of(l) == PADDY;
    }

    public static boolean isAtoll(IslandLayout l) {
        return of(l) == ATOLL;
    }

    public static boolean isChained(IslandLayout l) {
        return of(l) == CHAINED;
    }

    /** True for the types that change the island's body, not only its blocks: every type but frozen. */
    public static boolean reshapesBody(IslandLayout l) {
        return reshapesBody(of(l));
    }

    /** True for the types that keep structures and the usual surface features off the island. */
    public static boolean keepsFeaturesOff(IslandLayout l) {
        return reshapesBody(of(l));
    }

    /** True for the types that keep every structure, vanilla and modded, off the island: every type but frozen. */
    public static boolean keepsStructuresOff(IslandLayout l) {
        return reshapesBody(of(l));
    }

    /** True when the island holding this block column keeps structures off (false over open void). */
    public static boolean structureBlockedAt(int x, int z) {
        IslandLayout l = com.skylore.islands.worldgen.IslandLayout.layoutContaining(x, z);
        return l != null && keepsStructuresOff(l);
    }

    /**
     * Placed features kept off shattered, geode, capsized, honeycomb, fossil, cascade, mesa, toadstool, stormcap,
     * archway, cenote, paddy, atoll and chained bodies: springs and lava lakes would pour into cracks, chambers, tunnels,
     * canyons, gaps, pits, terraces and holes or run off a slope, cliff or thin cap, and a vanilla geode would hollow the
     * shell. Besides these, any placed feature whose path names a spring, a geode, a pool or a lake (other mods'
     * included, such as Spectrum's topaz geode, fisharecool's surface mining pool and Biomes We've Gone's crag lake,
     * whose fluid would sit on a terrace, in a lagoon, run off a bank or a thin cap, or fill where a type's own
     * decoration then cannot place) is kept off too, but not a lake's plants (a path ending in "_vegetation").
     */
    private static final java.util.Set<String> OFF_BROKEN_BODY = java.util.Set.of(
            "minecraft:spring_water",
            "minecraft:spring_lava",
            "minecraft:spring_lava_frozen",
            "minecraft:lake_lava_underground",
            "minecraft:lake_lava_surface",
            "minecraft:amethyst_geode");

    /**
     * How far past its chunk {@link #typesNearChunk} looks: placement modifiers spread a feature's positions up to a
     * couple of chunks from the origin they are given, and nested placed features pass on positions of their own.
     */
    public static final int NEAR_CHUNK_PAD = 32;

    /** The last chunk {@link #typesNearChunk} answered on this thread: its key, its mask and its typed layouts. */
    private static final class NearChunk {
        long key = Long.MIN_VALUE;
        int mask;
        IslandLayout[] layouts = NO_LAYOUTS;
    }

    private static final IslandLayout[] NO_LAYOUTS = new IslandLayout[0];

    private static final ThreadLocal<NearChunk> NEAR_CHUNK = ThreadLocal.withInitial(NearChunk::new);
    private static final ThreadLocal<NearChunk> NEAR_COLUMN = ThreadLocal.withInitial(NearChunk::new);

    /**
     * Bit {@code 1 << type} set for the type of every typed island that may hold a column within
     * {@link #NEAR_CHUNK_PAD} of chunk (chunkX, chunkZ), its islets and satellites included; 0 for chunks away from
     * every typed island. Placed features use it to skip their per-position lookups there. The last chunk's answer is
     * kept, so every placement in a chunk but the first pays one compare.
     */
    public static int typesNearChunk(int chunkX, int chunkZ) {
        return nearChunk(NEAR_CHUNK, chunkX, chunkZ).mask;
    }

    /**
     * The typed islands that may hold a column within {@link #NEAR_CHUNK_PAD} of chunk (chunkX, chunkZ), from the same
     * kept answer as {@link #typesNearChunk}; empty for chunks away from every typed island.
     */
    public static IslandLayout[] typedNearChunk(int chunkX, int chunkZ) {
        return nearChunk(NEAR_CHUNK, chunkX, chunkZ).layouts;
    }

    private static NearChunk nearChunk(ThreadLocal<NearChunk> slots, int chunkX, int chunkZ) {
        long key = CellularIslandDensityFunction.worldSeed() ^ CellularIslandDensityFunction.layoutSalt()
                ^ com.skylore.islands.worldgen.IslandLayout.packedXZ(chunkX, chunkZ)
                ^ SkyloreConfig.generation() * 0x9E3779B97F4A7C15L;
        NearChunk slot = slots.get();
        if (slot.key != key) {
            computeNearChunk(slot, chunkX, chunkZ);
            slot.key = key;
        }
        return slot;
    }

    private static void computeNearChunk(NearChunk slot, int chunkX, int chunkZ) {
        int cellSize = SkyloreConfig.cellSize();
        int minAlt = SkyloreConfig.minIslandAltitude();
        int maxAlt = SkyloreConfig.maxIslandAltitude();
        int minRad = SkyloreConfig.minIslandRadius();
        int maxRad = SkyloreConfig.maxIslandRadius();
        int minX = (chunkX << 4) - NEAR_CHUNK_PAD;
        int minZ = (chunkZ << 4) - NEAR_CHUNK_PAD;
        int maxX = (chunkX << 4) + 15 + NEAR_CHUNK_PAD;
        int maxZ = (chunkZ << 4) + 15 + NEAR_CHUNK_PAD;
        int reach = com.skylore.islands.worldgen.IslandLayout.maxHorizontalReach(maxRad);
        int mask = 0;
        IslandLayout[] layouts = NO_LAYOUTS;
        for (int cx = Math.floorDiv(minX - reach, cellSize) - 1; cx <= Math.floorDiv(maxX + reach, cellSize) + 1; cx++) {
            for (int cz = Math.floorDiv(minZ - reach, cellSize) - 1; cz <= Math.floorDiv(maxZ + reach, cellSize) + 1; cz++) {
                IslandLayout l = com.skylore.islands.worldgen.IslandLayout.layoutForCell(cx, cz, cellSize, minAlt, maxAlt, minRad, maxRad);
                if (l == null) {
                    continue;
                }
                int type = of(l);
                if (type != NONE && com.skylore.islands.worldgen.IslandLayout.chunkHitsLayout(l, minX, minZ, maxX, maxZ)) {
                    mask |= 1 << type;
                    layouts = java.util.Arrays.copyOf(layouts, layouts.length + 1);
                    layouts[layouts.length - 1] = l;
                }
            }
        }
        slot.mask = mask;
        slot.layouts = layouts;
    }

    /**
     * Whether the placed feature with this id is one ever kept off a typed body: one of {@link #OFF_BROKEN_BODY}, or
     * any whose path names a spring, a geode, a pool or a lake, but not a path ending in "_vegetation" (a lake biome's
     * plants, such as Biomes We've Gone's crag lake vegetation, keep growing). Null (unregistered) never is.
     */
    public static boolean listedOffBody(net.minecraft.resources.ResourceLocation id) {
        if (id == null) {
            return false;
        }
        String path = id.getPath();
        return OFF_BROKEN_BODY.contains(id.toString()) || path.contains("spring") || path.contains("geode")
                || path.contains("pool") || path.contains("lake") && !path.endsWith("_vegetation");
    }

    /** Bit {@code 1 << type} for each type {@link #keepsListedFeaturesOff}. */
    public static final int LISTED_OFF_TYPES = 1 << SHATTERED | 1 << GEODE | 1 << CAPSIZED | 1 << HONEYCOMB | 1 << FOSSIL
            | 1 << CASCADE | 1 << MESA | 1 << TOADSTOOL | 1 << STORMCAP | 1 << ARCHWAY | 1 << CENOTE | 1 << PADDY
            | 1 << ATOLL | 1 << CHAINED;

    /**
     * True for the types whose bodies keep every {@link #listedOffBody} feature off: shattered, geode, capsized,
     * honeycomb, fossil, cascade, mesa, toadstool, stormcap, archway, cenote, paddy, atoll and chained. A rooted island
     * keeps them like an ordinary one.
     */
    public static boolean keepsListedFeaturesOff(int type) {
        return type >= 0 && (LISTED_OFF_TYPES >>> type & 1) != 0;
    }

    /**
     * Whether the placed feature with this id stays off a frozen island's rim (see {@link FrozenIsland#spikeHangs}): the
     * vanilla ice spike. The ice patch is a shallow disk that only swaps blocks already there, so it can stay.
     */
    public static boolean keptOffFrozenRim(net.minecraft.resources.ResourceLocation id) {
        return id != null && id.getNamespace().equals("minecraft") && id.getPath().equals("ice_spike");
    }

    /** True when block column (x, z) is on a frozen island's rim, where an ice spike would hang off the edge. */
    public static boolean frozenRimAt(int x, int z) {
        IslandLayout l = com.skylore.islands.worldgen.IslandLayout.layoutContaining(x, z);
        return l != null && of(l) == FROZEN && FrozenIsland.spikeHangs(l, x, z);
    }

    /**
     * What the path of a placed feature kept off a rooted island's canopy names: trees (vanilla's, Biomes O' Plenty's
     * "trees_*", Oh The Biomes We've Gone's "*_trees"), the tall birches of an old-growth birch forest, bamboo, huge
     * mushrooms, and the forests' and mushroom fields' "*_vegetation" mixes. By name, so other mods' are caught too.
     */
    private static final String[] TREE_NAMES = {"tree", "birch_tall", "bamboo", "huge_", "mushroom"};

    /** Whether the placed feature with this id stays off a rooted island's canopy (see {@link #TREE_NAMES}). */
    public static boolean keptOffCanopy(net.minecraft.resources.ResourceLocation id) {
        if (id == null) {
            return false;
        }
        String path = id.getPath();
        if (path.endsWith("_vegetation")) {
            return true;
        }
        for (String name : TREE_NAMES) {
            if (path.contains(name)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Whether the placed feature with this id stays off a rooted island's whole reach, at every height: springs, lava
     * lakes and any lake, so neither fire nor water gets into the tree.
     */
    public static boolean keptOffTree(net.minecraft.resources.ResourceLocation id) {
        if (id == null) {
            return false;
        }
        String path = id.getPath();
        return path.contains("spring") || path.contains("lava") || path.contains("lake");
    }

    /**
     * True when block (x, y, z) is under a rooted island's canopy, or within its reach past it: near the top on the
     * rooted island's own columns; on columns past its outline (another island's or void), which the canopy can reach on
     * an irregular island, only near the tree and high enough for a tree grown there to reach the leaves.
     */
    public static boolean underCanopyAt(int x, int y, int z) {
        return underCanopyAt(com.skylore.islands.worldgen.IslandLayout.layoutContaining(x, z), x, y, z);
    }

    /** {@link #underCanopyAt(int, int, int)} for the island {@code l} holding the column (null over void). */
    private static boolean underCanopyAt(IslandLayout l, int x, int y, int z) {
        if (l != null && of(l) == ROOTED && RootedIsland.underCanopy(l, x, z)) {
            return RootedIsland.underCanopy(l, x, y, z);
        }
        for (IslandLayout r : typedNearColumn(x >> 4, z >> 4)) {
            if (!same(l, r) && of(r) == ROOTED && RootedIsland.reachesTree(r, x, y, z)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Bit {@code 1 << type} for each type that keeps trees off some of its columns besides a rooted island's canopy:
     * {@link #treelessAt}. Placed features check those columns only in chunks near such an island.
     */
    public static final int TREE_FREE_TYPES = 1 << ROOTED | 1 << MESA | 1 << STORMCAP | 1 << ARCHWAY | 1 << CENOTE
            | 1 << PADDY | 1 << ATOLL | 1 << CHAINED;

    /**
     * True on a column trees are kept off, by the same name match as a rooted island's canopy: a mesa's canyon and bay
     * and a margin round them, where a tree would block the climb, a stormcap's scorched ground, bare but for its
     * charred trunks, an archway's arch and the ground round its feet, where a tree would stand in the stone, the floor
     * under a cenote's ledge and the walk by its head, where a trunk would stand in the walk, a paddy's terraces, whose
     * rings of water a canopy would hide, an atoll's lagoon, banks, notches, falls, pools and ledges, where a tree
     * would stand in the water or block it, and a chained island's slots and ring bolts, where a trunk would stand in
     * the walk. Decoration runs after trees, so a tree left there would stay. One cached layout lookup and a type
     * compare for every other column.
     */
    public static boolean treelessAt(int x, int z) {
        return treelessAt(com.skylore.islands.worldgen.IslandLayout.layoutContaining(x, z), x, z);
    }

    /** {@link #treelessAt(int, int)} for the island {@code l} holding the column (null over void). */
    private static boolean treelessAt(IslandLayout l, int x, int z) {
        if (l == null) {
            return false;
        }
        return switch (of(l)) {
            case MESA -> MesaIsland.keepsTreesOff(l, x, z);
            case STORMCAP -> StormcapIsland.scorchedAt(l, x, z);
            case ARCHWAY -> ArchwayIsland.onArch(l, x, z);
            case CENOTE -> CenoteIsland.underLedge(l, x, z);
            case PADDY -> PaddyIsland.onTerraces(l, x, z);
            case ATOLL -> AtollIsland.treeless(l, x, z);
            case CHAINED -> ChainedIsland.treeless(l, x, z);
            default -> false;
        };
    }

    /**
     * True when a tree or vegetation feature is kept off block (x, y, z): {@link #underCanopyAt(int, int, int)} when
     * {@code rootedNear} (a rooted island is near the feature's chunk; none can reach the block otherwise), or
     * {@link #treelessAt(int, int)}. Both answers come from one cached layout lookup.
     */
    public static boolean keepsTreesOff(int x, int y, int z, boolean rootedNear) {
        IslandLayout l = com.skylore.islands.worldgen.IslandLayout.layoutContaining(x, z);
        return rootedNear && underCanopyAt(l, x, y, z) || treelessAt(l, x, z);
    }

    /** True when block column (x, z) is under a rooted island's canopy or within its reach past it, whoever owns it. */
    public static boolean underCanopyAt(int x, int z) {
        IslandLayout l = com.skylore.islands.worldgen.IslandLayout.layoutContaining(x, z);
        return l != null && of(l) == ROOTED && RootedIsland.underCanopy(l, x, z) || underOtherCanopy(l, x, z);
    }

    /**
     * True when column (x, z) lies within the canopy's reach of a rooted island other than {@code own}, the island
     * holding the column (null over void). The typed islands near the column's chunk include every rooted island whose
     * reach gets there, since the reach stays inside an island's skip radius.
     */
    private static boolean underOtherCanopy(IslandLayout own, int x, int z) {
        for (IslandLayout l : typedNearColumn(x >> 4, z >> 4)) {
            if (!same(own, l) && of(l) == ROOTED && RootedIsland.underCanopy(l, x, z)) {
                return true;
            }
        }
        return false;
    }

    private static boolean same(IslandLayout own, IslandLayout l) {
        return own != null && l.cellX == own.cellX && l.cellZ == own.cellZ;
    }

    /**
     * The typed islands near the chunk of a placed position, kept in a slot of their own, so a position past its
     * origin's chunk leaves the origin's kept answer for the next placement.
     */
    private static IslandLayout[] typedNearColumn(int chunkX, int chunkZ) {
        return nearChunk(NEAR_COLUMN, chunkX, chunkZ).layouts;
    }

    /** The type of the island whose main body holds block column (x, z); NONE over open void, islets and satellites. */
    public static int bodyTypeAt(int x, int z) {
        IslandLayout l = com.skylore.islands.worldgen.IslandLayout.layoutContaining(x, z);
        if (l == null) {
            return NONE;
        }
        int type = of(l);
        return type != NONE && FrozenIsland.onBody(l, x, z) ? type : NONE;
    }

    /** True for the types whose body holds no through-arch or hanging shelf: every type but frozen. */
    public static boolean keepsArchAndShelfOff(IslandLayout l) {
        return reshapesBody(of(l));
    }

    /** The type's lower-case name ("shattered", "spire", ... "chained"), "none" for {@link #NONE}. */
    public static String name(int type) {
        return NAMES[type];
    }

    private static boolean reshapesBody(int type) {
        return type != NONE && type != FROZEN;
    }

    /** Bit {@code 1 << type} for each of the eight newest types, mesa to chained. */
    public static final int NEWER_TYPES = 1 << MESA | 1 << TOADSTOOL | 1 << STORMCAP | 1 << ARCHWAY | 1 << CENOTE
            | 1 << PADDY | 1 << ATOLL | 1 << CHAINED;

    /**
     * True when island {@code l} is of one of the eight newest types. Their rolls are tried first, from the hashes
     * alone, and the type is worked out only for an island one of them passes, so an island none passes costs no
     * fit of any type.
     */
    static boolean isNewer(IslandLayout l) {
        return mayBeNewer(l) && (NEWER_TYPES >>> of(l) & 1) != 0;
    }

    /**
     * False when no roll of the eight newest types can pass for island {@code l}: {@link #candidate}'s exclusions, and
     * each of the eight's radius bounds and slice of its hash, without any fit or any earlier type's roll.
     */
    private static boolean mayBeNewer(IslandLayout l) {
        if (l.mega || CellularIslandDensityFunction.usingNetherLayout()
                || !(l.archetype == 0 || l.archetype == 2 || l.archetype == 3)
                || (l.cellX == 0 && l.cellZ == 0)) {
            return false;
        }
        int radius = l.baseRadius;
        long h3 = mix(l.cellHash ^ 0xD6E8FEB86659FD93L);
        long h4 = mix(l.cellHash ^ 0xA0761D6478BD642FL);
        long h5 = mix(l.cellHash ^ 0xE7037ED1A0B428DBL);
        return radius >= MIN_RADIUS_MESA && radius <= MAX_RADIUS_MESA && passes(h3, 16, SkyloreConfig.mesaChance())
                || radius >= MIN_RADIUS_TOADSTOOL && radius <= MAX_RADIUS_TOADSTOOL
                        && passes(h3, 32, SkyloreConfig.toadstoolChance())
                || radius >= MIN_RADIUS_STORMCAP && radius <= MAX_RADIUS_STORMCAP
                        && passes(h3, 48, SkyloreConfig.stormcapChance())
                || radius >= MIN_RADIUS_ARCHWAY && radius <= MAX_RADIUS_ARCHWAY
                        && passes(h4, 0, SkyloreConfig.archwayChance())
                || radius >= MIN_RADIUS_CENOTE && passes(h4, 16, SkyloreConfig.cenoteChance())
                || radius >= MIN_RADIUS_PADDY && radius <= MAX_RADIUS_PADDY
                        && passes(h4, 32, SkyloreConfig.paddyChance())
                || radius >= MIN_RADIUS_ATOLL && radius <= MAX_RADIUS_ATOLL
                        && passes(h4, 48, SkyloreConfig.atollChance())
                || radius >= MIN_RADIUS_CHAINED && radius <= MAX_RADIUS_CHAINED
                        && passes(h5, 0, SkyloreConfig.chainedChance());
    }

    private static int compute(IslandLayout l) {
        int type = candidate(l);
        if (reshapesBody(type) && !IslandCentre.ownsItsCentre(l)) {
            return NONE;
        }
        return type;
    }

    /**
     * The type the island's rolls pick before the covered-centre check drops a body-reshaping one. The first type in
     * the order shattered, spire, geode, frozen that is eligible and whose own slice of the roll passes wins. An island
     * those four leave ordinary rolls again from a second and third hash, independent of the first, for capsized,
     * honeycomb, fossil, rooted and cascade in that order, so the first four keep exactly the islands they had. An
     * island those nine leave ordinary rolls for mesa, toadstool, stormcap and archway in that order, from the third
     * hash's spare slices and a fourth hash, so the nine keep exactly their islands too. An island those thirteen leave
     * ordinary rolls for cenote, paddy, atoll and chained in that order, from the fourth hash's spare slices and a fifth
     * hash, so the thirteen keep exactly their islands as well.
     */
    static int candidate(IslandLayout l) {
        if (l.mega || CellularIslandDensityFunction.usingNetherLayout()
                || !(l.archetype == 0 || l.archetype == 2 || l.archetype == 3)
                || (l.cellX == 0 && l.cellZ == 0)
                || OceanBowlContinentalnessDensityFunction.isMushroomIsland(l)
                || Volcano.hashRollPasses(l)) {
            return NONE;
        }
        long h = l.cellHash ^ 0x2545F4914F6CDD1DL;
        h *= 0xC2B2AE3D27D4EB4FL;
        h ^= h >>> 33;
        int radius = l.baseRadius;
        if (radius >= MIN_RADIUS_SHATTERED && passes(h, 0, SkyloreConfig.shatteredChance())) {
            return SHATTERED;
        }
        // The roll before fits: a spire's fit samples the warp round its foot.
        if (radius >= MIN_RADIUS_SPIRE && radius <= MAX_RADIUS_DOME && passes(h, 16, SkyloreConfig.spireChance())
                && SpireIsland.fits(l)) {
            return SPIRE;
        }
        if (radius >= MIN_RADIUS_GEODE && radius <= MAX_RADIUS_DOME && GeodeIsland.fits(l)
                && passes(h, 32, SkyloreConfig.geodeChance())) {
            return GEODE;
        }
        if (passes(h, 48, SkyloreConfig.frozenChance())) {
            return FROZEN;
        }
        long h2 = mix(l.cellHash ^ 0x9E3779B97F4A7C15L);
        // The rolls before fits, which are dearer than a radius check and a modulo.
        if (radius >= MIN_RADIUS_CAPSIZED && radius <= MAX_RADIUS_CAPSIZED && passes(h2, 0, SkyloreConfig.capsizedChance())
                && CapsizedIsland.fits(l)) {
            return CAPSIZED;
        }
        if (radius >= MIN_RADIUS_HONEYCOMB && radius <= MAX_RADIUS_HONEYCOMB && passes(h2, 16, SkyloreConfig.honeycombChance())) {
            return HONEYCOMB;
        }
        if (radius >= MIN_RADIUS_FOSSIL && passes(h2, 32, SkyloreConfig.fossilChance()) && FossilIsland.fits(l)) {
            return FOSSIL;
        }
        if (radius >= MIN_RADIUS_ROOTED && radius <= MAX_RADIUS_ROOTED && passes(h2, 48, SkyloreConfig.rootedChance())
                && RootedIsland.fits(l)) {
            return ROOTED;
        }
        long h3 = mix(l.cellHash ^ 0xD6E8FEB86659FD93L);
        if (radius >= MIN_RADIUS_CASCADE && passes(h3, 0, SkyloreConfig.cascadeChance()) && CascadeIsland.fits(l)) {
            return CASCADE;
        }
        if (radius >= MIN_RADIUS_MESA && radius <= MAX_RADIUS_MESA && passes(h3, 16, SkyloreConfig.mesaChance())
                && MesaIsland.fits(l)) {
            return MESA;
        }
        if (radius >= MIN_RADIUS_TOADSTOOL && radius <= MAX_RADIUS_TOADSTOOL && passes(h3, 32, SkyloreConfig.toadstoolChance())
                && ToadstoolIsland.fits(l)) {
            return TOADSTOOL;
        }
        if (radius >= MIN_RADIUS_STORMCAP && radius <= MAX_RADIUS_STORMCAP && passes(h3, 48, SkyloreConfig.stormcapChance())
                && StormcapIsland.fits(l)) {
            return STORMCAP;
        }
        long h4 = mix(l.cellHash ^ 0xA0761D6478BD642FL);
        if (radius >= MIN_RADIUS_ARCHWAY && radius <= MAX_RADIUS_ARCHWAY && passes(h4, 0, SkyloreConfig.archwayChance())
                && ArchwayIsland.fits(l)) {
            return ARCHWAY;
        }
        if (radius >= MIN_RADIUS_CENOTE && passes(h4, 16, SkyloreConfig.cenoteChance()) && CenoteIsland.fits(l)) {
            return CENOTE;
        }
        if (radius >= MIN_RADIUS_PADDY && radius <= MAX_RADIUS_PADDY && passes(h4, 32, SkyloreConfig.paddyChance())
                && PaddyIsland.fits(l)) {
            return PADDY;
        }
        if (radius >= MIN_RADIUS_ATOLL && radius <= MAX_RADIUS_ATOLL && passes(h4, 48, SkyloreConfig.atollChance())
                && AtollIsland.fits(l)) {
            return ATOLL;
        }
        long h5 = mix(l.cellHash ^ 0xE7037ED1A0B428DBL);
        if (radius >= MIN_RADIUS_CHAINED && radius <= MAX_RADIUS_CHAINED && passes(h5, 0, SkyloreConfig.chainedChance())
                && ChainedIsland.fits(l)) {
            return CHAINED;
        }
        return NONE;
    }

    /**
     * The least distance, in warped blocks from the centre, the island's outline reaches over {@link #REACH_SAMPLES}
     * angles: an outline comes in as near as about 0.45 of the base radius at some headings.
     */
    public static double minReach(IslandLayout l) {
        double reach = Double.MAX_VALUE;
        for (int i = 0; i < REACH_SAMPLES; i++) {
            reach = Math.min(reach, Volcano.effectiveRadius(l, i * 2.0 * Math.PI / REACH_SAMPLES));
        }
        return reach;
    }

    /**
     * The altitude a new layout keeps: its own, unless it is sure to be rooted and sits too high for the shortest tree,
     * when it comes down to the highest altitude that fits ({@link RootedIsland#highestAltitude}). Called while the
     * layout is being made, so it reads the hash, the outline and the chances only: the island must pass the same
     * exclusions as {@link #candidate}, no earlier type's roll may pass (whether or not that type would fit, since a
     * lower altitude could let it fit), the rooted roll must pass, and no other body may cover its centre (judged from
     * the neighbours' outlines). Then {@link #compute} gives ROOTED at the lowered altitude, and every other island is
     * left exactly as it was. An island too high for any altitude over {@code minAlt} keeps its own and stays unrooted.
     */
    static int rootedAltitude(IslandLayout l, int minAlt) {
        int cap = RootedIsland.highestAltitude(l);
        if (l.altitude <= cap || cap < minAlt || !rollsRootedAlone(l) || !IslandCentre.ownsItsCentreByOutline(l)) {
            return l.altitude;
        }
        return cap;
    }

    /** True when {@link #candidate}'s rolls pick rooted and no earlier type's roll passes, every fit left out. */
    static boolean rollsRootedAlone(IslandLayout l) {
        int radius = l.baseRadius;
        if (radius < MIN_RADIUS_ROOTED || radius > MAX_RADIUS_ROOTED) {
            return false;
        }
        if (l.mega || CellularIslandDensityFunction.usingNetherLayout()
                || !(l.archetype == 0 || l.archetype == 2 || l.archetype == 3)
                || (l.cellX == 0 && l.cellZ == 0)
                || OceanBowlContinentalnessDensityFunction.isMushroomIsland(l)
                || Volcano.hashRollPasses(l)) {
            return false;
        }
        long h2 = mix(l.cellHash ^ 0x9E3779B97F4A7C15L);
        if (!passes(h2, 48, SkyloreConfig.rootedChance())) {
            return false;
        }
        long h = l.cellHash ^ 0x2545F4914F6CDD1DL;
        h *= 0xC2B2AE3D27D4EB4FL;
        h ^= h >>> 33;
        return !(radius >= MIN_RADIUS_SHATTERED && passes(h, 0, SkyloreConfig.shatteredChance()))
                && !(radius >= MIN_RADIUS_SPIRE && radius <= MAX_RADIUS_DOME && passes(h, 16, SkyloreConfig.spireChance()))
                && !(radius >= MIN_RADIUS_GEODE && radius <= MAX_RADIUS_DOME && passes(h, 32, SkyloreConfig.geodeChance()))
                && !passes(h, 48, SkyloreConfig.frozenChance())
                && !(radius >= MIN_RADIUS_CAPSIZED && radius <= MAX_RADIUS_CAPSIZED
                        && passes(h2, 0, SkyloreConfig.capsizedChance()))
                && !(radius >= MIN_RADIUS_HONEYCOMB && radius <= MAX_RADIUS_HONEYCOMB
                        && passes(h2, 16, SkyloreConfig.honeycombChance()))
                && !(radius >= MIN_RADIUS_FOSSIL && passes(h2, 32, SkyloreConfig.fossilChance()));
    }

    /** The last {@link #altitudeKey} and the config generation it was worked out under. */
    private record AltitudeKey(int generation, long key) {
    }

    private static volatile AltitudeKey altitudeKey = new AltitudeKey(0, 0L);

    /**
     * Every config value {@link #rootedAltitude} reads besides the layout's own, as one number, worked out once per
     * config generation: caches keyed by the layout config take it in, since a layout's altitude depends on them.
     */
    static long altitudeKey() {
        int generation = SkyloreConfig.generation();
        AltitudeKey known = altitudeKey;
        if (known.generation() == generation) {
            return known.key();
        }
        long h = SkyloreConfig.mushroomIslandChance();
        int[] chances = {SkyloreConfig.volcanoChance(), SkyloreConfig.shatteredChance(), SkyloreConfig.spireChance(),
                SkyloreConfig.geodeChance(), SkyloreConfig.frozenChance(), SkyloreConfig.capsizedChance(),
                SkyloreConfig.honeycombChance(), SkyloreConfig.fossilChance(), SkyloreConfig.rootedChance()};
        for (int c : chances) {
            h = h * 31 + c;
        }
        altitudeKey = new AltitudeKey(generation, h);
        return h;
    }

    /** The same mix as the first roll's, for the rolls of the later types. */
    private static long mix(long h) {
        h *= 0xC2B2AE3D27D4EB4FL;
        return h ^ h >>> 33;
    }

    /** True when the 16-bit slice of {@code h} starting at bit {@code shift} is a multiple of {@code chance}. */
    private static boolean passes(long h, int shift, int chance) {
        return chance > 0 && Math.floorMod((h >>> shift) & 0xFFFF, (long) chance) == 0;
    }
}
