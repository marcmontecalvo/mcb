package com.vulpine.mcb.core.build.order;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.vulpine.mcb.core.Golden;
import com.vulpine.mcb.core.build.BuildBoard;
import com.vulpine.mcb.core.build.rules.BlockFacts;
import com.vulpine.mcb.core.build.rules.States;
import com.vulpine.mcb.core.build.rules.Template;
import com.vulpine.mcb.core.build.testing.Facts;
import com.vulpine.mcb.core.build.testing.GoldenWorlds;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * golden/scaffold/next_actions_scaffold_runs.json: next_actions looped the way tests/test_build_plan.py::run
 * does, each batch applied by check_and_apply before the next call, one scaffolds set across calls.
 * cleanup_actions_after belongs to the scaffold unit's cleanup and is not compared here.
 */
class ScaffoldRunsGoldenTest {
    @Test
    void everyRunMatchesPython() {
        JsonArray rows = Golden.files().json("scaffold/next_actions_scaffold_runs.json").getAsJsonObject().getAsJsonArray("rows");
        int calls = 0;
        for (JsonElement e : rows) {
            JsonObject row = e.getAsJsonObject();
            String at = row.get("source").getAsString();
            Template template = template(row.getAsJsonObject("template"));
            BlockFacts facts = facts(row.get("blocks"));
            EditableWorld world = new EditableWorld(GoldenWorlds.of(row.get("world")));
            BuildBoard board = new BuildBoard(template, facts, world, BuildBoard.watchBox(template, 40));
            world.listen(board);
            PlaceRules rules = new PlaceRules(board);
            LinkedHashMap<String, Integer> inv = OrderGoldens.inventory(row.getAsJsonObject("inventory"));
            Set<Cell> scaffolds = row.has("scaffolds_in") ? new HashSet<>(OrderGoldens.cells(row.getAsJsonArray("scaffolds_in"))) : new HashSet<>();
            Cell near = OrderGoldens.cellOrNull(row, "near");
            int limit = row.get("limit").getAsInt();
            JsonArray batches = row.getAsJsonArray("batches");
            for (int i = 0; i < batches.size(); i++) {
                JsonObject b = batches.get(i).getAsJsonObject();
                List<Act> acts = NextActionsAdapter.nextActions(board, rules, inv, limit, scaffolds, Set.of(), near, null, false);
                calls++;
                assertEquals("", OrderGoldens.difference(b.getAsJsonArray("output"), OrderGoldens.json(acts)), at + " batch " + i);
                assertEquals(OrderGoldens.sorted(OrderGoldens.cells(b.getAsJsonArray("scaffolds_after"))), OrderGoldens.sorted(scaffolds),
                    at + " scaffolds after batch " + i);
                if (acts.isEmpty() || acts.get(0) instanceof Act.Need) break;
                for (Act a : acts) apply(world, inv, a, facts);
            }
            if (row.has("final_scaffolds")) {
                assertEquals(OrderGoldens.sorted(OrderGoldens.cells(row.getAsJsonArray("final_scaffolds"))), OrderGoldens.sorted(scaffolds), at);
            }
        }
        System.out.println("[scaffold-runs] " + rows.size() + " runs, " + calls + " calls matched");
        assertEquals(6, rows.size());
    }

    private static Template template(JsonObject t) {
        LinkedHashMap<Cell, String> cells = new LinkedHashMap<>();
        for (JsonElement c : t.getAsJsonArray("cells")) cells.put(GoldenWorlds.cell(c), c.getAsJsonArray().get(3).getAsString());
        return Template.of("run", GoldenWorlds.cell(t.get("origin")), GoldenWorlds.cell(t.get("size")), cells);
    }

    private static BlockFacts facts(JsonElement blocks) {
        if (blocks.isJsonPrimitive()) return Facts.smallPack();
        return BlockFacts.fromJson("{\"blocks\":" + blocks.getAsJsonObject().get("facts") + "}");
    }

    /** tests/test_build_plan.py::check_and_apply without its asserts. */
    private static void apply(EditableWorld w, Map<String, Integer> inv, Act act, BlockFacts facts) {
        switch (act) {
            case Act.Break b -> w.set(b.pos(), BlockState.AIR);
            case Act.Use u -> {
                String cur = w.state(u.pos());
                if (cur.equals("minecraft:flower_pot")) {
                    w.set(u.pos(), "minecraft:potted_" + u.item().substring("minecraft:".length()));
                    inv.merge(u.item(), -1, Integer::sum);
                    return;
                }
                w.set(u.pos(), flip(cur));
                if (cur.contains("_door") && cur.contains("half=lower")) {
                    Cell up = u.pos().offset(0, 1, 0);
                    w.set(up, flip(w.state(up)));
                }
            }
            case Act.Scaffold s -> {
                w.set(s.pos(), s.item());
                inv.merge(s.item(), -1, Integer::sum);
            }
            case Act.Place p -> {
                var st = States.parse(p.state());
                if ("foot".equals(st.property("part"))) {
                    int[] v = OrderSim.Dirs.of(st.property("facing"));
                    w.set(p.pos().offset(v[0], v[1], v[2]), p.state().replace("part=foot", "part=head"));
                }
                w.set(p.pos(), p.state());
                if ("lower".equals(st.property("half"))) w.set(p.pos().offset(0, 1, 0), p.state().replace("half=lower", "half=upper"));
                inv.merge(p.item(), -p.count(), Integer::sum);
            }
            case Act.Need n -> throw new IllegalStateException();
        }
    }

    private static String flip(String state) {
        return state.contains("open=true") ? state.replace("open=true", "open=false") : state.replace("open=false", "open=true");
    }
}
