package com.vulpine.mcb.core.sim;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import com.vulpine.mcb.core.Golden;
import com.vulpine.mcb.core.world.Cell;
import org.junit.jupiter.api.Test;

class GoldenWorldsTest {
    private static JsonElement json(String text) {
        return JsonParser.parseString(text);
    }

    private static Cell c(int x, int y, int z) {
        return new Cell(x, y, z);
    }

    /** The "flat" form occurs in no golden file (only the README describes it), so it is tested inline. */
    @Test
    void flatWorldMatchesThePythonHelper() {
        SimWorld w = GoldenWorlds.fromJson(json(
            "{\"flat\":{\"lo\":-2,\"hi\":8,\"floor_y\":-1,\"floor\":\"minecraft:stone\",\"fill\":\"minecraft:air\"},"
                + "\"overrides\":[[0,0,0,\"minecraft:oak_planks\"],[1,0,0,null],[2,-1,2,\"minecraft:dirt\"]]}"));
        assertEquals("minecraft:stone", w.state(c(-2, -1, -2)));
        assertEquals("minecraft:stone", w.state(c(7, -1, 7)));
        assertEquals("minecraft:air", w.state(c(7, 7, 7)));
        assertNull(w.state(c(8, -1, 0)), "hi is exclusive");
        assertNull(w.state(c(-3, -1, 0)));
        assertNull(w.state(c(0, -2, 0)), "below the floor is unknown");
        assertNull(w.state(c(0, 8, 0)), "y runs to hi exclusive");
        assertEquals("minecraft:oak_planks", w.state(c(0, 0, 0)));
        assertNull(w.state(c(1, 0, 0)), "a null override is unknown");
        assertEquals("minecraft:dirt", w.state(c(2, -1, 2)));
    }

    @Test
    void flatWorldDefaultsAreThePythonDefaults() {
        SimWorld w = GoldenWorlds.fromJson(json("{\"flat\":{}}"));
        assertEquals("minecraft:stone", w.state(c(-2, -1, -2)));
        assertEquals("minecraft:air", w.state(c(7, 0, 7)));
        assertNull(w.state(c(8, 0, 0)));
    }

    @Test
    void flatGroundFromTheOrderOracle() {
        JsonElement snapshot = Golden.files().json("order/floating-bridge.json")
            .getAsJsonObject().getAsJsonArray("snapshots_zones").get(0)
            .getAsJsonObject().getAsJsonObject("input").get("world");
        SimWorld w = GoldenWorlds.fromJson(snapshot);
        assertEquals("minecraft:dirt", w.state(c(1000, 63, -1000)));
        assertEquals("minecraft:dirt", w.state(c(0, -5, 0)));
        assertEquals("minecraft:air", w.state(c(0, 64, 0)));
    }

    @Test
    void flatGroundOverridesApplyOnTop() {
        // floating-bridge's later snapshots carry overrides (scaffolding and the like).
        JsonArray snapshots = Golden.files().json("order/floating-bridge.json")
            .getAsJsonObject().getAsJsonArray("snapshots_zones");
        int withOverrides = 0;
        for (JsonElement s : snapshots) {
            JsonElement world = s.getAsJsonObject().getAsJsonObject("input").get("world");
            JsonArray overrides = world.getAsJsonObject().getAsJsonArray("overrides");
            if (overrides.isEmpty()) continue;
            withOverrides++;
            SimWorld w = GoldenWorlds.fromJson(world);
            for (JsonElement o : overrides) {
                JsonArray row = o.getAsJsonArray();
                String expect = row.get(3).isJsonNull() ? null : row.get(3).getAsString();
                assertEquals(expect, w.state(c(row.get(0).getAsInt(), row.get(1).getAsInt(), row.get(2).getAsInt())));
            }
        }
        assertEquals(true, withOverrides > 0);
    }

    @Test
    void cellListFromTheDiffGoldens() {
        JsonArray cells = Golden.files().json("diff/small-house.json").getAsJsonObject().getAsJsonArray("cases")
            .get(0).getAsJsonObject().getAsJsonArray("world_cells");
        SimWorld w = GoldenWorlds.fromJson(cells);
        for (JsonElement e : cells) {
            JsonArray row = e.getAsJsonArray();
            assertEquals(row.get(3).getAsString(),
                w.state(c(row.get(0).getAsInt(), row.get(1).getAsInt(), row.get(2).getAsInt())));
        }
        assertNull(w.state(c(500, 500, 500)));
    }

    /** No golden cell list holds a null state, so null entries are tested inline. */
    @Test
    void cellListNullMeansUnknown() {
        SimWorld w = GoldenWorlds.fromJson(json("[[0,0,0,\"minecraft:stone\"],[0,0,0,null],[1,0,0,\"oak_planks\"]]"));
        assertNull(w.state(c(0, 0, 0)));
        assertEquals("minecraft:oak_planks", w.state(c(1, 0, 0)));
        assertNull(GoldenWorlds.fromJson(json("[]")).state(c(0, 0, 0)));
    }

    @Test
    void unknownShapesAreRejected() {
        for (String bad : new String[] {"5", "null", "\"flat\"", "{}", "{\"kind\":\"other\"}", "[[1,2,3]]", "[5]",
            "[[1,2,3,\"stone\",4]]", "{\"flat\":{},\"overrides\":[[1]]}"}) {
            assertThrows(IllegalArgumentException.class, () -> GoldenWorlds.fromJson(json(bad)), bad);
        }
        String longText = "{\"zzz\":\"" + "x".repeat(200) + "\"}";
        var e = assertThrows(IllegalArgumentException.class, () -> GoldenWorlds.fromJson(json(longText)));
        assertEquals(true, e.getMessage().endsWith("..."));
    }
}
