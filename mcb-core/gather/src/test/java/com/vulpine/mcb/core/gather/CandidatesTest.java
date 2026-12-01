package com.vulpine.mcb.core.gather;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.vulpine.mcb.core.Golden;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class CandidatesTest {
    private final JsonObject golden = Golden.files().json("gather/candidates.json").getAsJsonObject();

    @Test
    void pythonWorlds() {
        for (var entry : golden.getAsJsonArray("worlds")) {
            var row = entry.getAsJsonObject();
            var world = new TreeMap<Cell, String>();
            for (var line : row.getAsJsonArray("cells")) {
                var a = line.getAsJsonArray();
                world.put(new Cell(a.get(0).getAsInt(), a.get(1).getAsInt(), a.get(2).getAsInt()),
                    a.get(3).getAsString());
            }
            var here = cell(row.get("here"));
            var block = row.get("block").getAsString();
            var all = world.entrySet().stream().filter(e -> BlockState.name(e.getValue()).equals(block))
                .map(java.util.Map.Entry::getKey).toList();
            var inner = all.stream().filter(p -> p.x() > 0 && p.x() < 6 && p.y() > 0 && p.y() < 6
                && p.z() > 0 && p.z() < 6).toList();
            assertEquals(cells(row.get("sealed")), inner.stream().filter(p -> Candidates.sealed(world::get, p, false)).toList());
            assertEquals(cells(row.get("sealed_unknown_ok")), inner.stream().filter(p -> Candidates.sealed(world::get, p, true)).toList());
            var under = here.offset(0, -1, 0);
            assertEquals(cells(row.get("floored")), Candidates.floored(world::get, under, here) ? List.of(under) : List.of());
            var buried = row.getAsJsonObject("buried");
            assertEquals(cells(buried.get("tops")), Candidates.buriedTops(world::get, block, all, here,
                buried.get("radius").getAsDouble(), buried.get("up").getAsInt(), buried.get("down").getAsInt()));
            assertEquals(cells(row.get("by_yield")), Candidates.byYield(all, here, row.get("need").getAsInt()));
        }
    }

    @Test
    void pythonRanges() {
        for (var entry : golden.getAsJsonArray("ranges")) {
            var row = entry.getAsJsonObject();
            var home = cell(row.get("home"));
            var pos = cell(row.get("pos"));
            assertEquals(row.get("near").getAsBoolean(), Candidates.near(pos, home));
            assertEquals(row.get("seen").getAsBoolean(), Candidates.seenNear(pos, home, row.get("start_y").getAsInt(), 32));
        }
    }

    private static List<Cell> cells(JsonElement json) {
        var cells = new ArrayList<Cell>();
        json.getAsJsonArray().forEach(p -> cells.add(cell(p)));
        return cells;
    }

    private static Cell cell(JsonElement json) {
        var a = json.getAsJsonArray();
        return new Cell(a.get(0).getAsInt(), a.get(1).getAsInt(), a.get(2).getAsInt());
    }
}
