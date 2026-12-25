package com.vulpine.mcb.core.arena.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.vulpine.mcb.core.Golden;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** The validator, the canonical text and fill splitting reproduce what the Python recorded. */
class PlanGoldenTest {
    private static Cell cell(JsonElement e) {
        JsonArray a = e.getAsJsonArray();
        return new Cell(a.get(0).getAsInt(), a.get(1).getAsInt(), a.get(2).getAsInt());
    }

    private static List<String> strings(JsonArray array) {
        List<String> out = new ArrayList<>();
        for (JsonElement e : array) out.add(e.getAsString());
        return out;
    }

    @Test
    void validatorVerdictsMatchPythonOnEveryCase() {
        JsonArray cases = Golden.files().json("arena/validator.json.gz").getAsJsonObject().getAsJsonArray("cases");
        assertFalse(cases.isEmpty());
        for (JsonElement e : cases) {
            JsonObject c = e.getAsJsonObject();
            JsonObject data = c.getAsJsonObject("plan");
            // The parser refuses capacities outside 0..512 mobs; the validator's own negative-mobs rule is judged
            // on the plan with the capacity set directly.
            JsonObject capacity = data.getAsJsonObject("capacity");
            int mobs = capacity.get("mobs").getAsInt();
            if (mobs < 0) capacity.addProperty("mobs", 0);
            Plan plan = PlanJson.parse(data);
            if (mobs < 0) plan = plan.withCapacity(new Plan.Capacity(plan.capacity().teams(), plan.capacity().perTeam(), mobs));
            // Bigger teams than the Python allowed: these four are judged by today's limits in PlanValidatorTest.
            if (Set.of("team_purple", "team_none", "spawn_near_pads", "capacity_pads").contains(c.get("case").getAsString())) continue;
            assertEquals(strings(c.getAsJsonArray("problems")), PlanValidator.validate(plan), c.get("case").getAsString());
        }
    }

    @Test
    void theCanonicalTextIsTheSameCharacterForCharacter() {
        JsonArray cases = Golden.files().json("arena/designs.json.gz").getAsJsonObject().getAsJsonArray("cases");
        for (JsonElement e : cases) {
            JsonObject c = e.getAsJsonObject();
            if (!c.has("text")) continue;
            String text = c.get("text").getAsString();
            assertEquals(text, PlanJson.toJson(PlanJson.parse(text)), c.get("design").getAsString());
        }
    }

    @Test
    void splitFillMatchesPython() {
        JsonArray cases = Golden.files().json("arena/helpers.json").getAsJsonObject().getAsJsonArray("split_fill");
        for (JsonElement e : cases) {
            JsonObject c = e.getAsJsonObject();
            var fill = new Plan.Fill(cell(c.get("from")), cell(c.get("to")), "minecraft:stone");
            List<Plan.Fill> parts = fill.split(c.get("limit").getAsInt());
            JsonArray expected = c.getAsJsonArray("parts");
            assertEquals(expected.size(), parts.size());
            for (int i = 0; i < parts.size(); i++) {
                assertEquals(cell(expected.get(i).getAsJsonArray().get(0)), parts.get(i).from(), "part " + i);
                assertEquals(cell(expected.get(i).getAsJsonArray().get(1)), parts.get(i).to(), "part " + i);
            }
        }
    }
}
