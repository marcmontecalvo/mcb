package com.vulpine.mcb.core.arena.design;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.vulpine.mcb.core.Golden;
import com.vulpine.mcb.core.arena.plan.Grid;
import com.vulpine.mcb.core.arena.plan.Light;
import com.vulpine.mcb.core.arena.plan.Plan;
import com.vulpine.mcb.core.arena.plan.PlanJson;
import com.vulpine.mcb.core.arena.plan.PlanValidator;
import com.vulpine.mcb.core.arena.plan.Walker;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Every design, the lobby, the slots and the scatter generator reproduce what the Python recorded. */
class DesignGoldenTest {
    private static Cell cell(JsonElement e) {
        JsonArray a = e.getAsJsonArray();
        return new Cell(a.get(0).getAsInt(), a.get(1).getAsInt(), a.get(2).getAsInt());
    }

    private static List<String> strings(JsonArray array) {
        List<String> out = new ArrayList<>();
        for (JsonElement e : array) out.add(e.getAsString());
        return out;
    }

    private static JsonObject object(String file) {
        return Golden.files().json(file).getAsJsonObject();
    }

    @Test
    void everyDesignIsTheSameCharacterForCharacterAndValidatesTheSame() {
        JsonArray cases = object("arena/designs.json.gz").getAsJsonArray("cases");
        assertEquals(13, cases.size());
        for (JsonElement e : cases) {
            JsonObject c = e.getAsJsonObject();
            String design = c.get("design").getAsString();
            JsonObject params = c.getAsJsonObject("params");
            String label = design + " " + params;
            if (c.has("error")) {
                DesignException error = assertThrows(DesignException.class, () -> Designs.drawn(design, params), label);
                assertEquals("bad_params", error.reason());
                assertEquals(c.getAsJsonObject("error").get("message").getAsString(), error.detail(), label);
                continue;
            }
            Plan plan = design.equals("lobby") ? Designs.lobby() : Designs.drawn(design, params);
            assertEquals(c.get("text").getAsString(), PlanJson.toJson(plan), label);
            assertEquals(strings(c.getAsJsonArray("problems")), PlanValidator.validate(plan), label);

            JsonObject stats = c.getAsJsonObject("stats");
            Grid grid = Grid.of(plan);
            assertEquals(stats.get("fills").getAsInt(), plan.fills().size(), label);
            assertEquals(stats.get("palette").getAsInt(), grid.paletteSize(), label);
            assertEquals(stats.get("standable").getAsInt(), grid.standable(Walker.PLAYER).size(), label);
            int emitting = 0;
            for (int i = 0; i < grid.size(); i++) if (grid.emission(i) != 0) emitting++;
            assertEquals(stats.get("emit_cells").getAsInt(), emitting, label);
            long lightSum = 0;
            for (byte level : Light.levels(grid)) lightSum += level;
            assertEquals(stats.get("light_sum").getAsLong(), lightSum, label);
        }
    }

    @Test
    void theLobbyFactsMatch() {
        JsonObject facts = object("arena/lobby.json");
        assertEquals(facts.get("version").getAsInt(), LobbyRoom.VERSION);
        assertEquals(facts.get("name").getAsString(), Slots.LOBBY);
        assertEquals(cell(facts.get("origin")), Slots.LOBBY_ORIGIN);
        assertEquals(facts.get("slot_stride").getAsInt(), Slots.STRIDE);
        JsonArray slots = facts.getAsJsonArray("slots");
        for (int i = 0; i < slots.size(); i++) assertEquals(cell(slots.get(i)), Slots.slotOrigin(i), "slot " + i);
        assertEquals(cell(facts.get("spawn")), Slots.spawnOf(Designs.lobby()));
        assertEquals(cell(facts.get("spawn")), Slots.LOBBY_SPAWN);

        JsonArray stations = facts.getAsJsonArray("stations");
        assertEquals(stations.size(), LobbyStations.ALL.size());
        for (int i = 0; i < stations.size(); i++) {
            JsonObject want = stations.get(i).getAsJsonObject();
            LobbyStations.Station got = LobbyStations.ALL.get(i);
            assertEquals(want.get("id").getAsString(), got.id());
            assertEquals(cell(want.get("sign")), got.sign());
            assertEquals(want.get("button").isJsonNull() ? null : cell(want.get("button")), got.button(), got.id());
            assertEquals(want.get("facing").getAsString(), got.facing());
            if (want.get("backing").isJsonNull()) {
                assertNull(got.backingMin());
                assertNull(got.backingBlock());
            } else {
                assertEquals(cell(want.getAsJsonArray("backing").get(0)), got.backingMin());
                assertEquals(cell(want.getAsJsonArray("backing").get(1)), got.backingMax());
                assertEquals(want.get("backing_block").getAsString(), got.backingBlock());
            }
            Map<String, String> payload = new LinkedHashMap<>();
            if (!want.get("payload").isJsonNull()) {
                want.getAsJsonObject("payload").entrySet().forEach(en -> payload.put(en.getKey(), en.getValue().getAsString()));
            }
            assertEquals(payload, got.payload(), got.id());
        }

        JsonObject descriptions = facts.getAsJsonObject("descriptions");
        for (String name : descriptions.keySet()) {
            assertEquals(descriptions.get(name).getAsString(), Designs.description(name), name);
        }
        assertEquals(descriptions.size(), Designs.NAMES.size() + 1);
    }

    @Test
    void theSlotsPickTheSameOrigins() {
        JsonArray cases = object("arena/slots.json").getAsJsonArray("cases");
        assertFalse(cases.isEmpty());
        for (JsonElement e : cases) {
            JsonObject c = e.getAsJsonObject();
            List<Slots.Listed> listed = new ArrayList<>();
            for (JsonElement l : c.getAsJsonArray("listed")) {
                JsonObject o = l.getAsJsonObject();
                listed.add(new Slots.Listed(o.get("name").getAsString(), cell(o.get("origin")), cell(o.get("size"))));
            }
            assertEquals(cell(c.get("origin")), Slots.originFor(c.get("name").getAsString(), listed), c.get("case").getAsString());
        }
    }

    @Test
    void theScatterGeneratorDrawsTheSamePoints() {
        JsonArray cases = object("arena/helpers.json").getAsJsonArray("scatter_points");
        assertFalse(cases.isEmpty());
        for (JsonElement e : cases) {
            JsonObject c = e.getAsJsonObject();
            int[][] got = Scatter.points(
                    c.get("seed").getAsLong(), c.get("count").getAsInt(), c.get("radius").getAsDouble(),
                    c.get("cx").getAsInt(), c.get("cz").getAsInt());
            JsonArray want = c.getAsJsonArray("points");
            assertEquals(want.size(), got.length);
            for (int i = 0; i < got.length; i++) {
                JsonArray p = want.get(i).getAsJsonArray();
                assertEquals(p.get(0).getAsInt(), got[i][0], "x of " + i);
                assertEquals(p.get(1).getAsInt(), got[i][1], "z of " + i);
                assertEquals(p.get(2).getAsInt(), got[i][2], "k of " + i);
            }
        }
    }
}
