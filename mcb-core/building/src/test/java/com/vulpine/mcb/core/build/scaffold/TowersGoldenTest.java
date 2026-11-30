package com.vulpine.mcb.core.build.scaffold;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** tower_cells (78 rows), bridge_cells (52) and _scaffold_distance (25). */
class TowersGoldenTest {
    /** The golden's declarative can_reach rule; every call is logged as [foot, cells, score]. */
    private static TowerReach rule(JsonObject rule, List<String> calls) {
        return (foot, cells) -> {
            int score = switch (rule.get("kind").getAsString()) {
                case "constant" -> rule.get("score").getAsInt();
                case "max_cells" -> cells.size() <= rule.get("n").getAsInt() ? rule.get("score").getAsInt() : 0;
                case "by_foot_y" -> {
                    JsonObject scores = rule.getAsJsonObject("scores");
                    String key = String.valueOf(foot.y());
                    yield scores.has(key) ? scores.get(key).getAsInt() : rule.get("default").getAsInt();
                }
                default -> throw new IllegalStateException("unknown rule " + rule);
            };
            calls.add(foot.text() + "|" + cells.stream().map(Cell::text).toList() + "|" + score);
            return score;
        };
    }

    @Test
    void towerCellsRowsMatchWithTheirCallSequence() {
        int n = 0, withRule = 0;
        for (JsonElement e : Rows.of("tower_cells.json")) {
            JsonObject r = e.getAsJsonObject();
            List<String> calls = new ArrayList<>();
            TowerReach reach = r.get("can_reach_rule").isJsonNull() ? null : rule(r.getAsJsonObject("can_reach_rule"), calls);
            List<Cell> got = Towers.towerCells(Rows.cell(r.get("pos")), Rows.world(r), Rows.facts(r.get("blocks")),
                Rows.set(r.get("reserved")), r.get("roof").getAsBoolean(), r.get("scaffolding").getAsBoolean(), reach,
                r.get("allow_roof_lift").getAsBoolean());
            String row = "row " + n + " " + r.get("source");
            assertEquals(Rows.list(r.get("result")), got, row);
            if (reach != null) {
                withRule++;
                List<String> want = new ArrayList<>();
                for (JsonElement c : r.getAsJsonArray("can_reach_calls")) {
                    JsonArray call = c.getAsJsonArray();
                    List<String> cells = Rows.list(call.get(1)).stream().map(Cell::text).toList();
                    want.add(Rows.cell(call.get(0)).text() + "|" + cells + "|" + call.get(2).getAsInt());
                }
                assertEquals(want, calls, row + " calls");
            }
            n++;
        }
        assertEquals(78, n);
        assertEquals(34, withRule);
    }

    @Test
    void bridgeCellsRowsMatch() {
        int n = 0;
        for (JsonElement e : Rows.of("bridge_cells.json")) {
            JsonObject r = e.getAsJsonObject();
            List<Cell> got = Towers.bridgeCells(Rows.cell(r.get("floor")), Rows.world(r), Rows.facts(r.get("blocks")),
                Rows.set(r.get("reserved")), r.get("max_len").getAsInt());
            assertEquals(Rows.list(r.get("result")), got, "row " + n + " " + r.get("source"));
            n++;
        }
        assertEquals(52, n);
    }

    @Test
    void scaffoldDistanceRowsMatch() {
        int n = 0;
        for (JsonElement e : Rows.of("scaffold_distance.json")) {
            JsonObject r = e.getAsJsonObject();
            assertEquals(r.get("result").getAsInt(),
                Towers.scaffoldDistance(Rows.cell(r.get("root")), Rows.world(r), Rows.facts(r.get("blocks"))),
                "row " + n + " " + r.get("seed"));
            n++;
        }
        assertEquals(25, n);
    }
}
