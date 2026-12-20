package com.vulpine.mcb.core.arena.plan;

import static com.vulpine.mcb.core.arena.plan.TestPlans.good;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.vulpine.mcb.core.world.Cell;
import java.util.List;
import org.junit.jupiter.api.Test;

class PlanJsonTest {
    private static String detail(String json) {
        return assertThrows(PlanFormatException.class, () -> PlanJson.parse(json)).getMessage();
    }

    private static JsonObject obj(String json) {
        return JsonParser.parseString(json).getAsJsonObject();
    }

    private static final String MIN = "{\"name\":\"t\",\"size\":[4,4,4],\"fills\":[{\"from\":[0,0,0],\"to\":[3,3,3],\"block\":\"minecraft:air\"}]";

    @Test
    void roundTripKeepsEverything() {
        Plan plan = good();
        String text = PlanJson.toJson(plan);
        Plan back = PlanJson.parse(text);
        assertEquals(text, PlanJson.toJson(back));
        assertEquals(plan.fills(), back.fills());
        assertEquals(plan.teams(), back.teams());
        assertEquals(plan.mobSpawns(), back.mobSpawns());
        assertEquals(plan.spectator(), back.spectator());
        assertEquals(plan.capacity(), back.capacity());
        assertEquals(plan.size(), back.size());
    }

    @Test
    void canonicalTextHasOneFillPerLine() {
        Plan plan = good();
        String text = PlanJson.toJson(plan);
        JsonObject data = obj(text);
        assertEquals(1, data.get("schema").getAsInt());
        assertEquals("[0, 0, 0]", data.getAsJsonArray("fills").get(0).getAsJsonObject().get("from").toString().replace(",", ", "));
        assertTrue(text.startsWith("{\n  \"schema\": 1,\n  \"name\": \"room\",\n  \"size\": [24, 12, 32],\n  \"fills\": [\n    {\"from\": [0, 0, 0], \"to\": [23, 11, 31], \"block\": \"minecraft:air\"},\n"));
        assertTrue(text.endsWith("  \"capacity\": {\"teams\": 1, \"per_team\": 4, \"mobs\": 5}\n}\n"));
        assertTrue(text.contains("      \"red\": {\"pads\": [[4, 4, 27], [6, 4, 27], [8, 4, 27], [10, 4, 27]], \"entry\": [7, 4, 28]}\n"));
        assertTrue(text.contains("    \"mob_spawns\": [[18, 4, 8]],\n    \"spectator\": [11, 5, 3]\n  },\n"));
        assertTrue(text.split("\n").length < plan.fills().size() + 40);
    }

    @Test
    void descriptionIsWrittenOnlyWhenThereIsOne() {
        Plan plan = good();
        assertTrue(!PlanJson.toJson(plan).contains("description"));
        String text = PlanJson.toJson(plan.withDescription("A \"room\"."));
        assertTrue(text.contains("  \"description\": \"A \\\"room\\\".\",\n"), text);
        assertEquals("A \"room\".", PlanJson.parse(text).description());
        assertEquals("A \"room\".", PlanJson.toObject(plan.withDescription("A \"room\".")).get("description").getAsString());
    }

    @Test
    void toObjectIsTheSameDataAsTheText() {
        Plan plan = good();
        assertEquals(obj(PlanJson.toJson(plan)), PlanJson.toObject(plan));
    }

    @Test
    void markersAndCapacityAreOptionalWithDefaults() {
        Plan plan = PlanJson.parse(MIN + "}");
        assertEquals(1, plan.schema());
        assertEquals(new Cell(4, 4, 4), plan.size());
        assertEquals(List.of(), plan.mobSpawns());
        assertNull(plan.spectator());
        assertEquals(new Plan.Capacity(0, 0, 64), plan.capacity());
        Plan teams = PlanJson.parse(MIN
                + ",\"markers\":{\"teams\":{\"red\":{\"pads\":[[1,1,1],[2,1,1]]},\"blue\":{\"pads\":[[1,1,2]],\"entry\":[1,1,3]}}}}");
        assertEquals(new Plan.Capacity(2, 2, 64), teams.capacity());
        assertNull(teams.teams().get("red").entry());
        assertEquals(new Cell(1, 1, 3), teams.teams().get("blue").entry());
    }

    @Test
    void capacityIsRead() {
        Plan plan = PlanJson.parse(MIN + ",\"capacity\":{\"teams\":2,\"per_team\":3,\"mobs\":7}}");
        assertEquals(new Plan.Capacity(2, 3, 7), plan.capacity());
    }

    @Test
    void geometryIsLeftToTheValidator() {
        Plan plan = PlanJson.parse("{\"schema\":2,\"name\":\"Bad Name\",\"size\":[0,500,4],\"fills\":[{\"from\":[5,0,0],\"to\":[1,0,0],\"block\":\"stone\"}]}");
        assertEquals(2, plan.schema());
        assertEquals("Bad Name", plan.name());
        assertTrue(PlanValidator.validate(plan).size() >= 3);
    }

    @Test
    void garbageIsRefusedWithAReason() {
        assertEquals("the plan is not valid JSON", detail("{"));
        assertEquals("the plan must be a JSON object", detail("[]"));
        assertEquals("name must be text", detail("{\"schema\":1}"));
        assertEquals("size must be [x,y,z]", detail("{\"name\":\"t\"}"));
        assertEquals("size must be [x,y,z]", detail("{\"name\":\"t\",\"size\":[1,2]}"));
        assertEquals("size must be a whole number", detail("{\"name\":\"t\",\"size\":[1,2,\"x\"]}"));
        assertEquals("size must be a whole number", detail("{\"name\":\"t\",\"size\":[1,2,2.5]}"));
        assertEquals("fills must be an array", detail("{\"name\":\"t\",\"size\":[1,2,3]}"));
        assertEquals("fills[0] must be an object", detail("{\"name\":\"t\",\"size\":[1,2,3],\"fills\":[1]}"));
        assertEquals("fills[0].from must be [x,y,z]", detail("{\"name\":\"t\",\"size\":[1,2,3],\"fills\":[{}]}"));
        assertEquals("block must be text", detail("{\"name\":\"t\",\"size\":[1,2,3],\"fills\":[{\"from\":[0,0,0],\"to\":[0,0,0]}]}"));
    }

    @Test
    void markerShapesAreChecked() {
        assertEquals("markers must be an object", detail(MIN + ",\"markers\":1}"));
        assertEquals("markers.teams must be an object", detail(MIN + ",\"markers\":{\"teams\":[]}}"));
        assertEquals("markers.teams.red must be an object", detail(MIN + ",\"markers\":{\"teams\":{\"red\":1}}}"));
        assertEquals("markers.teams.red.pads must be a list of at most 64 [x,y,z]",
                detail(MIN + ",\"markers\":{\"teams\":{\"red\":{}}}}"));
        assertEquals("markers.mob_spawns must be a list of at most 64 [x,y,z]", detail(MIN + ",\"markers\":{\"mob_spawns\":3}}"));
        assertEquals("markers.spectator must be [x,y,z]", detail(MIN + ",\"markers\":{\"spectator\":[1]}}"));
        assertEquals("capacity must be an object", detail(MIN + ",\"capacity\":3}"));
        assertEquals("capacity.mobs must be 0..512", detail(MIN + ",\"capacity\":{\"mobs\":900}}"));
        assertEquals("capacity.teams must be 0..8", detail(MIN + ",\"capacity\":{\"teams\":-1}}"));
        assertEquals("capacity.per_team must be 0..64", detail(MIN + ",\"capacity\":{\"per_team\":65}}"));
    }

    @Test
    void hardCapsStayOnTheParser() {
        StringBuilder many = new StringBuilder("{\"name\":\"t\",\"size\":[4,4,4],\"fills\":[");
        for (int i = 0; i <= PlanLimits.MAX_FILLS; i++) {
            many.append(i == 0 ? "" : ",").append("{\"from\":[0,0,0],\"to\":[0,0,0],\"block\":\"minecraft:air\"}");
        }
        assertEquals("at most 5000 fills", detail(many.append("]}").toString()));
        String huge = "{\"name\":\"t\",\"size\":[256,64,256],\"fills\":["
                + "{\"from\":[0,0,0],\"to\":[255,63,255],\"block\":\"minecraft:air\"},".repeat(9)
                + "{\"from\":[0,0,0],\"to\":[0,0,0],\"block\":\"minecraft:air\"}]}";
        assertEquals("more than 33554432 cells to place", detail(huge));
        StringBuilder teams = new StringBuilder(MIN + ",\"markers\":{\"teams\":{");
        for (int i = 0; i < 9; i++) teams.append(i == 0 ? "" : ",").append("\"t").append(i).append("\":{\"pads\":[[1,1,1]]}");
        assertEquals("at most 8 teams", detail(teams.append("}}}").toString()));
    }

    @Test
    void aFillsOwnDescriptionOfTheOffendingBlockIsNotTheParsersJob() {
        Plan plan = PlanJson.parse(MIN.replace("minecraft:air", "Stone") + "}");
        assertEquals("Stone", plan.fills().get(0).block());
    }
}
