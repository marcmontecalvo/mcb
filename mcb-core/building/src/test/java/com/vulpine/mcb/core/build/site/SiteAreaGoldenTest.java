package com.vulpine.mcb.core.build.site;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.vulpine.mcb.core.Golden;
import com.vulpine.mcb.core.world.Cell;
import java.io.IOException;
import java.util.List;
import org.junit.jupiter.api.Test;

/** site_area on every recorded template and margin. */
class SiteAreaGoldenTest {
    @Test
    void everyRowMatchesPython() throws IOException {
        JsonObject golden = Golden.files().json("site/site_area.json").getAsJsonObject();
        int rows = 0;
        for (JsonElement e : golden.getAsJsonArray("rows")) {
            JsonObject r = e.getAsJsonObject();
            Site got = Site.of(SiteGolden.template(r.getAsJsonObject("template")), r.get("margin").getAsInt());
            assertEquals(SiteGolden.site(r.getAsJsonObject("site")), got, "row " + rows);
            assertEquals(r.get("columns").getAsInt(), got.columns().size(), "columns of row " + rows);
            rows++;
        }
        assertEquals(golden.getAsJsonArray("rows").size(), rows);
    }

    @Test
    void negativeMarginIsRefusedWithPythonsMessage() throws IOException {
        JsonObject golden = Golden.files().json("site/site_area.json").getAsJsonObject();
        JsonObject row = golden.getAsJsonArray("rows").get(0).getAsJsonObject();
        var template = SiteGolden.template(row.getAsJsonObject("template"));
        int checked = 0;
        for (JsonElement e : golden.getAsJsonArray("invalid_margins")) {
            JsonObject bad = e.getAsJsonObject();
            // only whole numbers exist in Java; the float, string and bool rows are Python typing cases
            if (!bad.get("margin").isJsonPrimitive() || !bad.get("margin").getAsJsonPrimitive().isNumber()) continue;
            if (bad.get("margin").getAsString().contains(".")) continue;
            int margin = bad.get("margin").getAsInt();
            var ex = assertThrows(IllegalArgumentException.class, () -> Site.of(template, margin));
            assertEquals(bad.get("message").getAsString(), ex.getMessage());
            checked++;
        }
        assertEquals(2, checked);
    }

    @Test
    void emptyTemplateHasNoArea() {
        var empty = com.vulpine.mcb.core.build.rules.Template.of("e", new Cell(0, 0, 0), new Cell(0, 0, 0),
            new java.util.LinkedHashMap<>());
        assertThrows(IllegalArgumentException.class, () -> Site.of(empty, 1));
    }

    @Test
    void columnsRunZOuterXInnerAndContainsIgnoresHeight() {
        Site s = new Site(0, 1, 5, 6, 63, 70, 1);
        assertEquals(List.of(new Column(0, 5), new Column(1, 5), new Column(0, 6), new Column(1, 6)), s.columns());
        assertEquals(true, s.contains(new Cell(1, 999, 6)));
        assertEquals(false, s.contains(new Cell(2, 64, 5)));
    }
}
