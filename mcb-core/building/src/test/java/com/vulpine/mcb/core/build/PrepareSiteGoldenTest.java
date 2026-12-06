package com.vulpine.mcb.core.build;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.vulpine.mcb.core.Golden;
import com.vulpine.mcb.core.build.rules.Template;
import com.vulpine.mcb.core.build.site.Site;
import com.vulpine.mcb.core.build.testing.GoldenWorlds;
import com.vulpine.mcb.core.sim.SimWorld;
import com.vulpine.mcb.core.world.Cell;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * golden/site/prepare_site.json (Python's prepare_site, recorded on a fake body) read against the Java site plan: the
 * same template and world give the same site box, the same cells to break and to fill, the same blocked cells and the
 * same verdict. Python's {@code need_materials} is Java's open fills that the stock cannot cover (the job ends
 * {@code site_blocked}); the rows that record a body's own failures or its stance rules are body-level and not here.
 */
class PrepareSiteGoldenTest {
    private static final Pattern CELL = Pattern.compile("\\(?(-?\\d+),\\s*(-?\\d+),\\s*(-?\\d+)\\)?");
    private static final Set<String> ROWS = Set.of("level_world", "mixed_site_becomes_level", "protected_chest",
        "insufficient_fill", "unknown_terrain", "fill_grows_outward");

    static Stream<JsonObject> rows() {
        JsonArray rows = Golden.files().json("site/prepare_site.json").getAsJsonObject().getAsJsonArray("rows");
        return rows.asList().stream().map(JsonElement::getAsJsonObject).filter(r -> ROWS.contains(r.get("id").getAsString()));
    }

    private static Cell cell(String text) {
        Matcher m = CELL.matcher(text);
        assertTrue(m.matches(), text);
        return new Cell(Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)), Integer.parseInt(m.group(3)));
    }

    private static Template template(JsonObject spec) {
        LinkedHashMap<Cell, String> cells = new LinkedHashMap<>();
        for (JsonElement e : spec.getAsJsonArray("inline_cells")) {
            JsonArray a = e.getAsJsonArray();
            cells.put(GoldenWorlds.cell(a), a.get(3).getAsString());
        }
        return Template.of("inline", GoldenWorlds.cell(spec.get("origin")), GoldenWorlds.cell(spec.get("size")), cells);
    }

    private static Set<Cell> ops(JsonObject row, String kind) {
        Set<Cell> out = new LinkedHashSet<>();
        for (JsonElement e : row.getAsJsonObject("result").getAsJsonArray("ops")) {
            JsonArray op = e.getAsJsonArray();
            if (op.get(0).getAsString().equals(kind)) out.add(GoldenWorlds.cell(op.get(1)));
        }
        return out;
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("rows")
    void theJavaSitePlanMatchesTheRecordedPrepareSite(JsonObject row) {
        String id = row.get("id").getAsString();
        JsonObject want = row.getAsJsonObject("result").getAsJsonObject("site");
        JsonObject box = row.getAsJsonObject("site");
        Template template = template(row.getAsJsonObject("template"));
        Set<Cell> protectedCells = new LinkedHashSet<>();
        if (row.has("protected") && row.get("protected").isJsonArray()) {
            for (JsonElement e : row.getAsJsonArray("protected")) protectedCells.add(GoldenWorlds.cell(e));
        }
        SimWorld world = com.vulpine.mcb.core.sim.GoldenWorlds.fromJson(row.getAsJsonArray("world_cells_before"));
        int dirt = row.getAsJsonObject("inventory").get("minecraft:dirt").getAsInt();
        Map<String, Integer> stock = Map.of("minecraft:dirt", dirt);

        SiteTasks tasks = new SiteTasks(template, box.get("margin").getAsInt(), protectedCells);
        Site site = tasks.site();
        assertEquals(new Site(box.get("x0").getAsInt(), box.get("x1").getAsInt(), box.get("z0").getAsInt(),
            box.get("z1").getAsInt(), box.get("ground_y").getAsInt(), box.get("top_y").getAsInt(), box.get("margin").getAsInt()),
            site, id + ": the site box");

        SiteTasks.Result r = tasks.evaluate(world, Set.of(), Set.of(), stock, stock, t -> false, 0);
        String stop = want.get("stop").getAsString();
        switch (stop) {
            case "ready" -> {
                // Python's row records the world after its work; the plan before it lists exactly that work
                assertEquals(ops(row, "break"), new LinkedHashSet<>(r.plan().breaks()), id + ": breaks");
                assertEquals(ops(row, "place"), new LinkedHashSet<>(r.plan().fills()), id + ": fills");
                if (ops(row, "break").isEmpty() && ops(row, "place").isEmpty()) assertTrue(r.audit().ready(), id);
                else assertEquals(SiteTasks.Stop.BLOCKED, r.audit().stop(), id + ": work left before the bodies start");
            }
            case "blocked" -> {
                assertEquals(SiteTasks.Stop.BLOCKED, r.audit().stop(), id);
                Set<Cell> blocked = new LinkedHashSet<>();
                want.getAsJsonObject("blocked").keySet().forEach(k -> blocked.add(cell(k)));
                assertEquals(blocked, r.audit().blocked().keySet(), id + ": blocked cells");
                assertEquals("protected", r.audit().blocked().get(blocked.iterator().next()));
            }
            case "unknown" -> {
                assertEquals(SiteTasks.Stop.UNKNOWN, r.audit().stop(), id);
                assertEquals(want.get("unknown").getAsInt(), r.audit().unknown(), id + ": unloaded cells");
            }
            case "need_materials" -> {
                int needed = want.getAsJsonObject("needed").get("minecraft:dirt").getAsInt();
                assertEquals(needed, r.plan().fills().size() - dirt, id + ": fills the stock cannot cover");
                assertEquals(SiteTasks.Stop.BLOCKED, r.audit().stop(), id);
                assertEquals(dirt, r.need().getOrDefault("minecraft:dirt", 0), id + ": only what is held is asked for");
            }
            default -> throw new AssertionError("unhandled recorded stop " + stop);
        }
    }
}
