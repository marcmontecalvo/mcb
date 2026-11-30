package com.vulpine.mcb.core.build.site;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.vulpine.mcb.core.Golden;
import com.vulpine.mcb.core.build.testing.GoldenWorlds;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldView;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** plan_site on every recorded case: breaks, fills (lowest first), unknown and blocked, in order. */
class PlanSiteGoldenTest {
    static Map<Cell, String> blocked(JsonArray pairs) {
        Map<Cell, String> out = new LinkedHashMap<>();
        for (JsonElement e : pairs) {
            JsonArray p = e.getAsJsonArray();
            out.put(GoldenWorlds.cell(p.get(0)), p.get(1).getAsString());
        }
        return out;
    }

    @Test
    void everyCaseMatchesPython() throws IOException {
        JsonObject golden = Golden.files().json("site/plan_site.json.gz").getAsJsonObject();
        int rows = 0;
        for (JsonElement e : golden.getAsJsonArray("cases")) {
            JsonObject c = e.getAsJsonObject();
            String id = c.get("id").getAsString();
            WorldView world = GoldenWorlds.of(c.get("world_cells"));
            SitePlan got = SitePlan.plan(SiteGolden.site(c.getAsJsonObject("site")),
                SiteGolden.template(c.getAsJsonObject("template")), world, SiteGolden.cellSet(c.get("protected")),
                SiteGolden.face(c.get("face_excludes_substrings"), world), SiteGolden.cellSet(c.get("keep")));
            JsonObject want = c.getAsJsonObject("result");
            assertEquals(SiteGolden.cells(want.get("breaks")), got.breaks(), id + " breaks");
            assertEquals(SiteGolden.cells(want.get("fills")), got.fills(), id + " fills");
            assertEquals(SiteGolden.cells(want.get("unknown")), got.unknown(), id + " unknown");
            assertEquals(blocked(want.getAsJsonArray("blocked")), got.blocked(), id + " blocked");
            rows++;
        }
        assertEquals(golden.getAsJsonArray("cases").size(), rows);
    }
}
