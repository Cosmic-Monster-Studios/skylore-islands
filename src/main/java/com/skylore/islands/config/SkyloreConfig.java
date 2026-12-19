package com.skylore.islands.config;

import net.neoforged.neoforge.common.ModConfigSpec;
import org.apache.commons.lang3.tuple.Pair;

public class SkyloreConfig {
    public static class Server {
        public final ModConfigSpec.IntValue cellSize;
        public final ModConfigSpec.IntValue islandDensity;
        public final ModConfigSpec.IntValue minIslandAltitude;
        public final ModConfigSpec.IntValue maxIslandAltitude;
        public final ModConfigSpec.IntValue minIslandRadius;
        public final ModConfigSpec.IntValue maxIslandRadius;

        public final ModConfigSpec.BooleanValue crashIslandsEnabled;
        public final ModConfigSpec.BooleanValue arrivalCutscene;
        public final ModConfigSpec.BooleanValue arrivalCutsceneSkippable;
        public final ModConfigSpec.BooleanValue titleCutscene;
        public final ModConfigSpec.BooleanValue titleCutsceneSkippable;
        public final ModConfigSpec.BooleanValue hudHintEnabled;
        public final ModConfigSpec.ConfigValue<String> hudHintTitle;
        public final ModConfigSpec.ConfigValue<String> hudHintSubtitle;
        public final ModConfigSpec.ConfigValue<String> hudHintActionBar;
        public final ModConfigSpec.BooleanValue crashIslandSkipOriginCell;
        public final ModConfigSpec.IntValue crashCraterRadius;
        public final ModConfigSpec.IntValue crashMinTreeLogs;
        public final ModConfigSpec.IntValue crashMinIslandRadius;
        public final ModConfigSpec.IntValue crashMinDistance;
        public final ModConfigSpec.IntValue crashMaxDistance;

        public final ModConfigSpec.IntValue skyCacheChance;
        public final ModConfigSpec.BooleanValue skyCacheInNether;

        public final ModConfigSpec.BooleanValue relocateStructures;
        public final ModConfigSpec.IntValue mushroomIslandChance;
        public final ModConfigSpec.IntValue volcanoChance;
        public final ModConfigSpec.IntValue shatteredChance;
        public final ModConfigSpec.IntValue spireChance;
        public final ModConfigSpec.IntValue geodeChance;
        public final ModConfigSpec.IntValue frozenChance;
        public final ModConfigSpec.IntValue capsizedChance;
        public final ModConfigSpec.IntValue honeycombChance;
        public final ModConfigSpec.IntValue fossilChance;
        public final ModConfigSpec.IntValue rootedChance;
        public final ModConfigSpec.IntValue cascadeChance;
        public final ModConfigSpec.IntValue mesaChance;
        public final ModConfigSpec.IntValue toadstoolChance;
        public final ModConfigSpec.IntValue stormcapChance;
        public final ModConfigSpec.IntValue archwayChance;
        public final ModConfigSpec.IntValue cenoteChance;
        public final ModConfigSpec.IntValue paddyChance;
        public final ModConfigSpec.IntValue atollChance;
        public final ModConfigSpec.IntValue chainedChance;

        public final ModConfigSpec.BooleanValue voidFallProtection;
        public final ModConfigSpec.IntValue voidFallRescueY;

        public Server(ModConfigSpec.Builder builder) {
            builder.push("general");

            cellSize = builder
                    .comment("Island spacing in blocks (cell grid). Larger = more void between islands. Default 384 (~150-700 blocks between islands).")
                    .defineInRange("cellSize", 384, 256, 16384);

            islandDensity = builder
                    .comment("How often cells get islands, 0-100. 0 = spawn island only. 50 = isolated islands. 70 = denser with some clumps (default).")
                    .defineInRange("islandDensity", 70, 0, 100);

            minIslandAltitude = builder
                    .comment("Lowest island surface Y. Default is 20 so undersides can reach vanilla deep ores.")
                    .defineInRange("minIslandAltitude", 20, -16, 200);

            maxIslandAltitude = builder
                    .comment("Highest island elevation Y level. Default is 260.")
                    .defineInRange("maxIslandAltitude", 260, 100, 320);

            minIslandRadius = builder
                    .comment("Minimum island base radius in blocks. Default is 45.")
                    .defineInRange("minIslandRadius", 45, 20, 512);

            maxIslandRadius = builder
                    .comment("Maximum standard island base radius in blocks. Default is 170.")
                    .defineInRange("maxIslandRadius", 170, 50, 1024);

            builder.pop();

            builder.push("crash_islands");
            crashIslandsEnabled = builder
                    .comment("Crash-land each new player on their own forested island on first Overworld join. Off by default; packs turn it on.")
                    .define("enabled", false);
            crashIslandSkipOriginCell = builder
                    .comment("Never crash a player on the island at the world spawn point (cell 0,0).")
                    .define("skipOriginCell", true);
            crashCraterRadius = builder
                    .comment("Impact crater radius in blocks.")
                    .defineInRange("craterRadius", 12, 6, 32);
            crashMinTreeLogs = builder
                    .comment("Log blocks that must be within 24 blocks of a crash site, so players start near trees.")
                    .defineInRange("minTreeLogs", 12, 0, 1000);
            crashMinIslandRadius = builder
                    .comment("Smallest island base radius that can hold a crash site.")
                    .defineInRange("minIslandRadius", 40, 20, 512);
            crashMinDistance = builder
                    .comment("Each new player crashes on a randomly chosen island at least this many blocks from the world spawn point.")
                    .defineInRange("minDistance", 3000, 0, 1000000);
            crashMaxDistance = builder
                    .comment("...and at most this many blocks from it.")
                    .defineInRange("maxDistance", 10000, 500, 1000000);
            arrivalCutscene = builder
                    .comment("Play the ship-crash cutscene before a new player wakes at their crash site. Each player sees their own, on servers too.")
                    .define("arrivalCutscene", true);
            arrivalCutsceneSkippable = builder
                    .comment("Let players hold Space to skip the arrival cutscene.")
                    .define("arrivalCutsceneSkippable", true);
            titleCutscene = builder
                    .comment("Allow the title cutscene (/skylore_islands title <player>): a pull back from the player with the title card. Off by default; packs turn it on.")
                    .define("titleCutscene", false);
            titleCutsceneSkippable = builder
                    .comment("Let players hold Space to skip the title cutscene.")
                    .define("titleCutsceneSkippable", true);

            builder.push("hud_hint");
            hudHintEnabled = builder
                    .comment("After SIGNAL LOST clears, show a new arrival one more title with a rising chime, for a pack to say which key opens its menu.",
                            "Each player gets it once and is then given the tag skylore_islands.hud_hint_shown. Off by default; packs turn it on.")
                    .define("enabled", false);
            hudHintTitle = builder
                    .comment("The hint's title line.")
                    .define("title", "AR LINK RESTORED");
            hudHintSubtitle = builder
                    .comment("The line under the title. Empty for none.")
                    .define("subtitle", "");
            hudHintActionBar = builder
                    .comment("The line above the hotbar, which stays up while the title fades. Empty for none.")
                    .define("actionBar", "");
            builder.pop();
            builder.pop();

            builder.push("treasure");
            skyCacheChance = builder
                    .comment("One in this many islets and satellites hides a buried Sky Cache. 0 disables them. Applies to newly generated chunks.")
                    .defineInRange("skyCacheChance", 40, 0, 100000);
            skyCacheInNether = builder
                    .comment("Whether Sky Caches also generate on islets in the Nether.")
                    .define("skyCacheInNether", false);
            builder.pop();

            builder.push("worldgen");
            relocateStructures = builder
                    .comment("Move structure spawn attempts that land in open void onto the nearest island in the same placement region. Without it most structures are about 10x rarer than vanilla. Applies to newly generated chunks.")
                    .define("relocateStructures", true);
            mushroomIslandChance = builder
                    .comment("One in this many regular Overworld islands gets mushroom fields climate. 0 disables mushroom islands. Applies to newly generated chunks.")
                    .defineInRange("mushroomIslandChance", DEFAULT_MUSHROOM_ISLAND_CHANCE, 0, 100000);
            volcanoChance = builder
                    .comment("One in this many large regular Overworld islands is a volcano with a crater lava lake. 0 disables volcanoes. Applies to newly generated chunks.")
                    .defineInRange("volcanoChance", DEFAULT_VOLCANO_CHANCE, 0, 100000);
            shatteredChance = builder
                    .comment("One in this many large regular Overworld islands is shattered: broken into pieces with ore in the cracks. 0 disables shattered islands. Applies to newly generated chunks.")
                    .defineInRange("shatteredChance", DEFAULT_SHATTERED_CHANCE, 0, 100000);
            spireChance = builder
                    .comment("One in this many regular Overworld islands with room for one is a spire: a tall rock column with a cache on top. 0 disables spire islands. Applies to newly generated chunks.")
                    .defineInRange("spireChance", DEFAULT_SPIRE_CHANCE, 0, 100000);
            geodeChance = builder
                    .comment("One in this many regular Overworld islands is a geode: a basalt dome around an amethyst chamber. 0 disables geode islands. Applies to newly generated chunks.")
                    .defineInRange("geodeChance", DEFAULT_GEODE_CHANCE, 0, 100000);
            frozenChance = builder
                    .comment("One in this many regular Overworld islands is frozen: snow and ice over a cold biome. 0 disables frozen islands. Applies to newly generated chunks.")
                    .defineInRange("frozenChance", DEFAULT_FROZEN_CHANCE, 0, 100000);
            capsizedChance = builder
                    .comment("One in this many regular Overworld islands with room for one is capsized: tilted into a long slope that ends in a banded cliff with an ore seam. 0 disables capsized islands. Applies to newly generated chunks.")
                    .defineInRange("capsizedChance", DEFAULT_CAPSIZED_CHANCE, 0, 100000);
            honeycombChance = builder
                    .comment("One in this many regular Overworld islands is a honeycomb: tunnelled through with bee nests and a cache inside. 0 disables honeycomb islands. Applies to newly generated chunks.")
                    .defineInRange("honeycombChance", DEFAULT_HONEYCOMB_CHANCE, 0, 100000);
            fossilChance = builder
                    .comment("One in this many large regular Overworld islands is a fossil: a giant skeleton with suspicious gravel to dig. 0 disables fossil islands. Applies to newly generated chunks.")
                    .defineInRange("fossilChance", DEFAULT_FOSSIL_CHANCE, 0, 100000);
            rootedChance = builder
                    .comment("One in this many regular Overworld islands with room for one is rooted: a giant tree with roots hanging under the island and a cache in its hollow. 0 disables rooted islands. Applies to newly generated chunks.")
                    .defineInRange("rootedChance", DEFAULT_ROOTED_CHANCE, 0, 100000);
            cascadeChance = builder
                    .comment("One in this many large regular Overworld islands with room for one is a cascade: a lake spilling down a cliff into a pool, with a cave behind the fall. 0 disables cascade islands. Applies to newly generated chunks.")
                    .defineInRange("cascadeChance", DEFAULT_CASCADE_CHANCE, 0, 100000);
            mesaChance = builder
                    .comment("One in this many regular Overworld islands with room for one is a mesa: a flat-topped table of banded terracotta with a slot canyon climbing to the top and a cache halfway up. 0 disables mesa islands. Applies to newly generated chunks.")
                    .defineInRange("mesaChance", DEFAULT_MESA_CHANCE, 0, 100000);
            toadstoolChance = builder
                    .comment("One in this many regular Overworld islands with room for one is a toadstool: a wide mushroom cap on a narrow stalk, its underside lit with shroomlight. 0 disables toadstool islands. Applies to newly generated chunks.")
                    .defineInRange("toadstoolChance", DEFAULT_TOADSTOOL_CHANCE, 0, 100000);
            stormcapChance = builder
                    .comment("One in this many regular Overworld islands with room for one is a stormcap: a scorched horn crowned with a copper spire and a lightning rod. 0 disables stormcap islands. Applies to newly generated chunks.")
                    .defineInRange("stormcapChance", DEFAULT_STORMCAP_CHANCE, 0, 100000);
            archwayChance = builder
                    .comment("One in this many large regular Overworld islands with room for one is an archway: split in two by a gap, with a stone arch spanning it and a cache on the crown. 0 disables archway islands. Applies to newly generated chunks.")
                    .defineInRange("archwayChance", DEFAULT_ARCHWAY_CHANCE, 0, 100000);
            cenoteChance = builder
                    .comment("One in this many large regular Overworld islands with room for one is a cenote: a wide pit open to the sky in the middle, with a pool and a garden of moss, dripleaf and spore blossoms at its foot. 0 disables cenote islands. Applies to newly generated chunks.")
                    .defineInRange("cenoteChance", DEFAULT_CENOTE_CHANCE, 0, 100000);
            paddyChance = builder
                    .comment("One in this many large regular Overworld islands with room for one is a paddy: its top cut into flooded terraces round a summit pond, with clay beds, sugar cane and lily pads. 0 disables paddy islands. Applies to newly generated chunks.")
                    .defineInRange("paddyChance", DEFAULT_PADDY_CHANCE, 0, 100000);
            atollChance = builder
                    .comment("One in this many large regular Overworld islands with room for one is an atoll: a ring round a hole straight through it, a lagoon on its crest spilling into a pool on a ledge in the hole, with sea pickles, coral and a cache. 0 disables atoll islands. Applies to newly generated chunks.")
                    .defineInRange("atollChance", DEFAULT_ATOLL_CHANCE, 0, 100000);
            chainedChance = builder
                    .comment("One in this many mid-sized regular Overworld islands with room for one is chained: a thin island tethered by huge chains to anchor rocks hanging under it, with a cache on the lowest anchor. 0 disables chained islands. Applies to newly generated chunks.")
                    .defineInRange("chainedChance", DEFAULT_CHAINED_CHANCE, 0, 100000);
            builder.pop();

            builder.push("gameplay");
            voidFallProtection = builder
                    .comment("Whether falling into the void below islands automatically rescues the player. Off by default; packs turn it on.")
                    .define("voidFallProtection", false);
            voidFallRescueY = builder
                    .comment("The Y level threshold in the Overworld where void fall rescue triggers.")
                    .defineInRange("voidFallRescueY", -40, -64, 0);
            builder.pop();
        }
    }

    public static final ModConfigSpec SERVER_SPEC;
    public static final Server SERVER;

    public static final int DEFAULT_CELL_SIZE = 384;
    public static final int DEFAULT_ISLAND_DENSITY = 70;
    public static final int DEFAULT_MIN_ALTITUDE = 20;
    public static final int DEFAULT_MAX_ALTITUDE = 260;
    public static final int DEFAULT_MIN_RADIUS = 45;
    public static final int DEFAULT_MAX_RADIUS = 170;
    public static final boolean DEFAULT_CRASH_ISLANDS_ENABLED = false;
    public static final boolean DEFAULT_CRASH_ISLAND_SKIP_ORIGIN = true;
    public static final int DEFAULT_CRASH_CRATER_RADIUS = 12;
    public static final int DEFAULT_CRASH_MIN_TREE_LOGS = 12;
    public static final int DEFAULT_CRASH_MIN_ISLAND_RADIUS = 40;
    public static final int DEFAULT_SKY_CACHE_CHANCE = 40;
    public static final int DEFAULT_MUSHROOM_ISLAND_CHANCE = 60;
    public static final int DEFAULT_VOLCANO_CHANCE = 30;
    public static final int DEFAULT_SHATTERED_CHANCE = 48;
    public static final int DEFAULT_SPIRE_CHANCE = 14;
    public static final int DEFAULT_GEODE_CHANCE = 42;
    public static final int DEFAULT_FROZEN_CHANCE = 52;
    public static final int DEFAULT_CAPSIZED_CHANCE = 16;
    public static final int DEFAULT_HONEYCOMB_CHANCE = 21;
    public static final int DEFAULT_FOSSIL_CHANCE = 22;
    public static final int DEFAULT_ROOTED_CHANCE = 22;
    public static final int DEFAULT_CASCADE_CHANCE = 28;
    public static final int DEFAULT_MESA_CHANCE = 43;
    public static final int DEFAULT_TOADSTOOL_CHANCE = 22;
    public static final int DEFAULT_STORMCAP_CHANCE = 29;
    public static final int DEFAULT_ARCHWAY_CHANCE = 38;
    public static final int DEFAULT_CENOTE_CHANCE = 42;
    public static final int DEFAULT_PADDY_CHANCE = 28;
    public static final int DEFAULT_ATOLL_CHANCE = 26;
    public static final int DEFAULT_CHAINED_CHANCE = 15;

    /** TEST ONLY: replaces {@link #volcanoChance()} when non-null. */
    private static Integer volcanoChanceOverride;

    /** TEST ONLY: null clears. */
    public static void setVolcanoChanceOverride(Integer chanceOrNull) {
        volcanoChanceOverride = chanceOrNull;
        configChanged();
    }

    /** TEST ONLY: replaces the island type chances (index = IslandType constant, 1 to 17) where non-null. */
    private static final Integer[] islandTypeChanceOverride = new Integer[18];

    /** TEST ONLY: null clears. {@code type} is an {@code IslandType} constant from SHATTERED on. */
    public static void setIslandTypeChanceOverride(int type, Integer chanceOrNull) {
        islandTypeChanceOverride[type] = chanceOrNull;
        configChanged();
    }

    /**
     * Counts config loads, reloads and unloads. Answers worked out from config values that no cache stamp names
     * (whether an island is a volcano, which reads volcanoChance and mushroomIslandChance) are kept with the count they
     * were worked out under and redone when it moves, and the layout caches drop everything.
     */
    private static volatile int generation = 1;

    public static int generation() {
        return generation;
    }

    /** Called when the server config is loaded, reloaded or unloaded. */
    public static void configChanged() {
        generation++;
    }

    static {
        final Pair<Server, ModConfigSpec> specPair = new ModConfigSpec.Builder().configure(Server::new);
        SERVER_SPEC = specPair.getRight();
        SERVER = specPair.getLeft();
    }

    private static boolean loaded() {
        return SERVER_SPEC != null && SERVER_SPEC.isLoaded();
    }

    /**
     * TEST ONLY. Island layout values (cell size, min/max altitude, min/max radius) that every getter returns ahead
     * of the spec and the defaults, so tests can run under another config (the pack's). Null in the game; tests set
     * it with {@link #setTestOverride} and clear it with {@link #clearTestOverride} in {@code @AfterEach}.
     */
    private static int[] testOverride;

    /**
     * TEST ONLY: see {@link #testOverride}. A change counts as a config change, so answers kept under the last values
     * are worked out again.
     */
    public static void setTestOverride(int cellSize, int minAltitude, int maxAltitude, int minRadius, int maxRadius) {
        int[] values = {cellSize, minAltitude, maxAltitude, minRadius, maxRadius};
        if (!java.util.Arrays.equals(values, testOverride)) {
            testOverride = values;
            configChanged();
        }
    }

    /** TEST ONLY: see {@link #testOverride}; a change counts as a config change, as in {@link #setTestOverride}. */
    public static void clearTestOverride() {
        if (testOverride != null) {
            testOverride = null;
            configChanged();
        }
    }

    public static int cellSize() {
        return testOverride != null ? testOverride[0] : loaded() ? SERVER.cellSize.get() : DEFAULT_CELL_SIZE;
    }

    public static int islandDensity() {
        return loaded() ? SERVER.islandDensity.get() : DEFAULT_ISLAND_DENSITY;
    }

    public static int minIslandAltitude() {
        return testOverride != null ? testOverride[1] : loaded() ? SERVER.minIslandAltitude.get() : DEFAULT_MIN_ALTITUDE;
    }

    public static int maxIslandAltitude() {
        return testOverride != null ? testOverride[2] : loaded() ? SERVER.maxIslandAltitude.get() : DEFAULT_MAX_ALTITUDE;
    }

    public static int minIslandRadius() {
        return testOverride != null ? testOverride[3] : loaded() ? SERVER.minIslandRadius.get() : DEFAULT_MIN_RADIUS;
    }

    public static int maxIslandRadius() {
        return testOverride != null ? testOverride[4] : loaded() ? SERVER.maxIslandRadius.get() : DEFAULT_MAX_RADIUS;
    }

    public static int cellSize(int fallback) {
        return testOverride != null ? testOverride[0] : loaded() ? SERVER.cellSize.get() : fallback;
    }

    public static int minIslandAltitude(int fallback) {
        return testOverride != null ? testOverride[1] : loaded() ? SERVER.minIslandAltitude.get() : fallback;
    }

    public static int maxIslandAltitude(int fallback) {
        return testOverride != null ? testOverride[2] : loaded() ? SERVER.maxIslandAltitude.get() : fallback;
    }

    public static int minIslandRadius(int fallback) {
        return testOverride != null ? testOverride[3] : loaded() ? SERVER.minIslandRadius.get() : fallback;
    }

    public static int maxIslandRadius(int fallback) {
        return testOverride != null ? testOverride[4] : loaded() ? SERVER.maxIslandRadius.get() : fallback;
    }

    public static boolean crashIslandsEnabled() {
        return loaded() ? SERVER.crashIslandsEnabled.get() : DEFAULT_CRASH_ISLANDS_ENABLED;
    }

    public static boolean arrivalCutscene() {
        return !loaded() || SERVER.arrivalCutscene.get();
    }

    public static boolean arrivalCutsceneSkippable() {
        return !loaded() || SERVER.arrivalCutsceneSkippable.get();
    }

    public static boolean titleCutscene() {
        return loaded() && SERVER.titleCutscene.get();
    }

    public static boolean titleCutsceneSkippable() {
        return !loaded() || SERVER.titleCutsceneSkippable.get();
    }

    public static boolean hudHintEnabled() {
        return loaded() && SERVER.hudHintEnabled.get();
    }

    public static String hudHintTitle() {
        return loaded() ? SERVER.hudHintTitle.get() : "";
    }

    public static String hudHintSubtitle() {
        return loaded() ? SERVER.hudHintSubtitle.get() : "";
    }

    public static String hudHintActionBar() {
        return loaded() ? SERVER.hudHintActionBar.get() : "";
    }

    public static boolean crashIslandSkipOriginCell() {
        return loaded() ? SERVER.crashIslandSkipOriginCell.get() : DEFAULT_CRASH_ISLAND_SKIP_ORIGIN;
    }

    public static int crashCraterRadius() {
        return loaded() ? SERVER.crashCraterRadius.get() : DEFAULT_CRASH_CRATER_RADIUS;
    }

    public static int crashMinTreeLogs() {
        return loaded() ? SERVER.crashMinTreeLogs.get() : DEFAULT_CRASH_MIN_TREE_LOGS;
    }

    public static int crashMinIslandRadius() {
        return loaded() ? SERVER.crashMinIslandRadius.get() : DEFAULT_CRASH_MIN_ISLAND_RADIUS;
    }

    public static int crashMinDistance() {
        return loaded() ? SERVER.crashMinDistance.get() : 3000;
    }

    /** Never less than a cell past the minimum, so there is always a band of islands to pick from. */
    public static int crashMaxDistance() {
        return Math.max(loaded() ? SERVER.crashMaxDistance.get() : 10000, crashMinDistance() + cellSize());
    }

    public static int skyCacheChance() {
        return loaded() ? SERVER.skyCacheChance.get() : DEFAULT_SKY_CACHE_CHANCE;
    }

    public static boolean skyCacheInNether() {
        return loaded() && SERVER.skyCacheInNether.get();
    }

    public static boolean relocateStructures() {
        return !loaded() || SERVER.relocateStructures.get();
    }

    public static int mushroomIslandChance() {
        return loaded() ? SERVER.mushroomIslandChance.get() : DEFAULT_MUSHROOM_ISLAND_CHANCE;
    }

    public static int volcanoChance() {
        Integer o = volcanoChanceOverride;
        if (o != null) {
            return o;
        }
        return loaded() ? SERVER.volcanoChance.get() : DEFAULT_VOLCANO_CHANCE;
    }

    public static int shatteredChance() {
        Integer o = islandTypeChanceOverride[1];
        if (o != null) {
            return o;
        }
        return loaded() ? SERVER.shatteredChance.get() : DEFAULT_SHATTERED_CHANCE;
    }

    public static int spireChance() {
        Integer o = islandTypeChanceOverride[2];
        if (o != null) {
            return o;
        }
        return loaded() ? SERVER.spireChance.get() : DEFAULT_SPIRE_CHANCE;
    }

    public static int geodeChance() {
        Integer o = islandTypeChanceOverride[3];
        if (o != null) {
            return o;
        }
        return loaded() ? SERVER.geodeChance.get() : DEFAULT_GEODE_CHANCE;
    }

    public static int frozenChance() {
        Integer o = islandTypeChanceOverride[4];
        if (o != null) {
            return o;
        }
        return loaded() ? SERVER.frozenChance.get() : DEFAULT_FROZEN_CHANCE;
    }

    public static int capsizedChance() {
        Integer o = islandTypeChanceOverride[5];
        if (o != null) {
            return o;
        }
        return loaded() ? SERVER.capsizedChance.get() : DEFAULT_CAPSIZED_CHANCE;
    }

    public static int honeycombChance() {
        Integer o = islandTypeChanceOverride[6];
        if (o != null) {
            return o;
        }
        return loaded() ? SERVER.honeycombChance.get() : DEFAULT_HONEYCOMB_CHANCE;
    }

    public static int fossilChance() {
        Integer o = islandTypeChanceOverride[7];
        if (o != null) {
            return o;
        }
        return loaded() ? SERVER.fossilChance.get() : DEFAULT_FOSSIL_CHANCE;
    }

    public static int rootedChance() {
        Integer o = islandTypeChanceOverride[8];
        if (o != null) {
            return o;
        }
        return loaded() ? SERVER.rootedChance.get() : DEFAULT_ROOTED_CHANCE;
    }

    public static int cascadeChance() {
        Integer o = islandTypeChanceOverride[9];
        if (o != null) {
            return o;
        }
        return loaded() ? SERVER.cascadeChance.get() : DEFAULT_CASCADE_CHANCE;
    }

    public static int mesaChance() {
        Integer o = islandTypeChanceOverride[10];
        if (o != null) {
            return o;
        }
        return loaded() ? SERVER.mesaChance.get() : DEFAULT_MESA_CHANCE;
    }

    public static int toadstoolChance() {
        Integer o = islandTypeChanceOverride[11];
        if (o != null) {
            return o;
        }
        return loaded() ? SERVER.toadstoolChance.get() : DEFAULT_TOADSTOOL_CHANCE;
    }

    public static int stormcapChance() {
        Integer o = islandTypeChanceOverride[12];
        if (o != null) {
            return o;
        }
        return loaded() ? SERVER.stormcapChance.get() : DEFAULT_STORMCAP_CHANCE;
    }

    public static int archwayChance() {
        Integer o = islandTypeChanceOverride[13];
        if (o != null) {
            return o;
        }
        return loaded() ? SERVER.archwayChance.get() : DEFAULT_ARCHWAY_CHANCE;
    }

    public static int cenoteChance() {
        Integer o = islandTypeChanceOverride[14];
        if (o != null) {
            return o;
        }
        return loaded() ? SERVER.cenoteChance.get() : DEFAULT_CENOTE_CHANCE;
    }

    public static int paddyChance() {
        Integer o = islandTypeChanceOverride[15];
        if (o != null) {
            return o;
        }
        return loaded() ? SERVER.paddyChance.get() : DEFAULT_PADDY_CHANCE;
    }

    public static int atollChance() {
        Integer o = islandTypeChanceOverride[16];
        if (o != null) {
            return o;
        }
        return loaded() ? SERVER.atollChance.get() : DEFAULT_ATOLL_CHANCE;
    }

    public static int chainedChance() {
        Integer o = islandTypeChanceOverride[17];
        if (o != null) {
            return o;
        }
        return loaded() ? SERVER.chainedChance.get() : DEFAULT_CHAINED_CHANCE;
    }

    public static boolean voidFallProtection() {
        return loaded() && SERVER.voidFallProtection.get();
    }

    public static int voidFallRescueY() {
        return loaded() ? SERVER.voidFallRescueY.get() : -40;
    }
}
