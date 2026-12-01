package com.vulpine.mcb.core.build.site;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.vulpine.mcb.core.Golden;
import com.vulpine.mcb.core.build.testing.GoldenWorlds;
import com.vulpine.mcb.core.trees.Trees;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldView;
import java.io.IOException;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;

/** fill_stock, fill_item, _hill_dirt, _rings, _workable, _may_fill_from, _phases and _solid. */
class FillGoldenTest {
    /** {@code [[item, n], ...]} as an ordered map. */
    static Map<String, Integer> pairs(JsonArray a) {
        Map<String, Integer> m = new LinkedHashMap<>();
        for (JsonElement e : a) m.put(e.getAsJsonArray().get(0).getAsString(), e.getAsJsonArray().get(1).getAsInt());
        return m;
    }

    @Test
    void fillStockKeepsFillersOrderAndSparesTheHouse() throws IOException {
        JsonObject golden = Golden.files().json("site/fill_stock.json").getAsJsonObject();
        for (JsonElement e : golden.getAsJsonArray("rows")) {
            JsonObject r = e.getAsJsonObject();
            var got = Fill.stock(pairs(r.getAsJsonArray("inventory")), SiteGolden.template(r.getAsJsonObject("template")));
            assertEquals(pairs(r.getAsJsonArray("result")).entrySet().stream().toList(), got.entrySet().stream().toList(),
                String.valueOf(r.get("seed")));
        }
    }

    @Test
    void fillItemPrefersSoilOnTheGroundLayerAndStoneBelow() {
        JsonObject golden = Golden.files().json("site/fill_item.json").getAsJsonObject();
        int n = 0;
        for (JsonElement e : golden.getAsJsonArray("rows")) {
            JsonObject r = e.getAsJsonObject();
            String want = r.get("result").isJsonNull() ? null : r.get("result").getAsString();
            assertEquals(want, Fill.item(pairs(r.getAsJsonArray("stock")), r.get("y").getAsInt(), r.get("ground").getAsInt()),
                String.valueOf(r.get("seed")));
            n++;
        }
        assertEquals(golden.getAsJsonArray("rows").size(), n);
    }

    @Test
    void hillDirtMatchesPython() {
        JsonObject golden = Golden.files().json("site/hill_dirt.json").getAsJsonObject();
        int n = 0;
        for (JsonElement e : golden.getAsJsonArray("rows")) {
            JsonObject r = e.getAsJsonObject();
            Map<Cell, String> cells = new HashMap<>();
            for (JsonElement c : r.getAsJsonArray("world_cells")) {
                JsonArray a = c.getAsJsonArray();
                cells.put(GoldenWorlds.cell(a), a.get(3).isJsonNull() ? null : a.get(3).getAsString());
            }
            String dflt = r.get("world_default").getAsString();
            WorldView world = c -> cells.containsKey(c) ? cells.get(c) : dflt;
            List<Cell> got = Fill.hillDirt(SiteGolden.site(r.getAsJsonObject("site")), world,
                SiteGolden.cellSet(r.get("protected")), GoldenWorlds.cell(r.get("here")), r.get("need").getAsInt());
            assertEquals(SiteGolden.cells(r.get("result")), got, "row " + n + " " + r.get("seed"));
            n++;
        }
        assertEquals(golden.getAsJsonArray("rows").size(), n);
    }

    @Test
    void ringsCountInwardFromThePerimeter() {
        JsonObject golden = Golden.files().json("site/helpers.json").getAsJsonObject();
        for (JsonElement e : golden.getAsJsonArray("rings")) {
            JsonObject r = e.getAsJsonObject();
            Set<Column> columns = new TreeSet<>(Comparator.comparingInt(Column::x).thenComparingInt(Column::z));
            r.getAsJsonArray("columns").forEach(c -> columns.add(new Column(c.getAsJsonArray().get(0).getAsInt(),
                c.getAsJsonArray().get(1).getAsInt())));
            Map<Column, Integer> want = new HashMap<>();
            r.getAsJsonArray("result").forEach(t -> want.put(new Column(t.getAsJsonArray().get(0).getAsInt(),
                t.getAsJsonArray().get(1).getAsInt()), t.getAsJsonArray().get(2).getAsInt()));
            assertEquals(want, Fill.rings(columns), String.valueOf(r.get("seed")));
        }
    }

    @Test
    void workableIsTheLowestCellOfEachColumnThatMayBeWorkedNow() {
        JsonObject golden = Golden.files().json("site/helpers.json").getAsJsonObject();
        Comparator<Cell> order = Comparator.comparingInt(Cell::x).thenComparingInt(Cell::y).thenComparingInt(Cell::z);
        for (JsonElement e : golden.getAsJsonArray("workable")) {
            JsonObject r = e.getAsJsonObject();
            Set<Cell> want = new TreeSet<>(order);
            want.addAll(SiteGolden.cells(r.get("result_sorted")));
            Set<Cell> got = new TreeSet<>(order);
            got.addAll(Fill.workable(SiteGolden.cellSet(r.get("todo")), r.get("ground").getAsInt()));
            assertEquals(want, got, String.valueOf(r.get("seed")));
        }
    }

    @Test
    void mayFillFromNeverWallsInTheBodysOwnLevel() {
        JsonObject golden = Golden.files().json("site/helpers.json").getAsJsonObject();
        for (JsonElement e : golden.getAsJsonArray("may_fill_from")) {
            JsonObject r = e.getAsJsonObject();
            assertEquals(r.get("result").getAsBoolean(), Fill.mayFillFrom(GoldenWorlds.cell(r.get("here")),
                GoldenWorlds.cell(r.get("p")), r.get("ground").getAsInt()), r.toString());
        }
    }

    @Test
    void phasesSplitLogsCutsAndLeavesInPlanOrder() {
        JsonObject golden = Golden.files().json("site/helpers.json").getAsJsonObject();
        for (JsonElement e : golden.getAsJsonArray("phases")) {
            JsonObject r = e.getAsJsonObject();
            var world = GoldenWorlds.of(r.get("world_cells"));
            Clearing.Phases got = Clearing.phases(SiteGolden.cells(r.get("breaks")), world);
            JsonObject want = r.getAsJsonObject("result");
            assertEquals(SiteGolden.cells(want.get("logs")), got.logs(), r.get("seed") + " logs");
            assertEquals(SiteGolden.cells(want.get("cuts")), got.cuts(), r.get("seed") + " cuts");
            assertEquals(SiteGolden.cells(want.get("leaves")), got.leaves(), r.get("seed") + " leaves");
        }
    }

    @Test
    void solidAndIsLogMatchPythonOnEveryRecordedState() {
        JsonObject golden = Golden.files().json("site/helpers.json").getAsJsonObject();
        for (JsonElement e : golden.getAsJsonArray("solid")) {
            JsonArray p = e.getAsJsonArray();
            String state = p.get(0).isJsonNull() ? null : p.get(0).getAsString();
            assertEquals(p.get(1).getAsBoolean(), Clearing.solid(state), "solid " + state);
        }
        for (JsonElement e : golden.getAsJsonArray("is_log")) {
            JsonArray p = e.getAsJsonArray();
            String state = p.get(0).isJsonNull() ? null : p.get(0).getAsString();
            assertEquals(p.get(1).getAsBoolean(), Trees.isLog(state), "is_log " + state);
        }
    }
}
