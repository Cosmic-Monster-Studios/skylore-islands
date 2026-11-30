package com.skylore.islands.worldgen;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.*;

/** Data and id checks for the pack's other worldgen mods; none of them is loaded in tests. */
class WorldgenCompatTest {

    /**
     * Biomes O' Plenty's extra springs are switched off like the vanilla ones (empty placement), and only when the mod
     * is loaded: without the condition the override would name a configured feature that doesn't exist.
     */
    @Test
    void bopSpringsAreSwitchedOff() throws Exception {
        for (String id : new String[] {"spring_water_extra", "spring_lava_volcano", "inferno_lava_spring"}) {
            JsonObject o = read("/data/biomesoplenty/worldgen/placed_feature/" + id + ".json");
            assertEquals("biomesoplenty:" + id, o.get("feature").getAsString(), id);
            assertEquals(0, o.getAsJsonArray("placement").size(), id + " still places");
            JsonArray conditions = o.getAsJsonArray("neoforge:conditions");
            assertNotNull(conditions, id + " has no load condition");
            assertEquals(1, conditions.size(), id);
            JsonObject c = conditions.get(0).getAsJsonObject();
            assertEquals("neoforge:mod_loaded", c.get("type").getAsString(), id);
            assertEquals("biomesoplenty", c.get("modid").getAsString(), id);
        }
        for (String id : new String[] {"spring_water", "spring_lava"}) {
            assertEquals(0, read("/data/minecraft/worldgen/placed_feature/" + id + ".json").getAsJsonArray("placement").size(), id);
        }
    }

    /** Biomes We've Gone's large lake writes straight into the chunk, so its structure type never goes on an island. */
    @Test
    void largeLakesStayOffIslands() {
        assertTrue(StructureIslandPolicy.isNeverOnIslandsType("biomeswevegone:large_lake"));
        assertFalse(StructureIslandPolicy.isNeverOnIslandsType("biomeswevegone:large_cold_lake"), "the structure id, not its type");
        assertFalse(StructureIslandPolicy.isNeverOnIslandsType("minecraft:jigsaw"));
        assertFalse(StructureIslandPolicy.neverOnIslands(null));
    }

    private static JsonObject read(String path) throws Exception {
        try (InputStream in = WorldgenCompatTest.class.getResourceAsStream(path)) {
            assertNotNull(in, "missing " + path);
            return JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
        }
    }
}
