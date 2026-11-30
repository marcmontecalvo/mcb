package com.vulpine.mcb.core.build.site;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.vulpine.mcb.core.Golden;
import com.vulpine.mcb.core.build.testing.GoldenWorlds;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldView;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * _round_plan on every recorded row. Python's {@code skipped} maps a cell to why it was given up; the Java
 * {@code deferred} set has no reasons, so those cells read "deferred" in {@code blocked}: the recorded reasons of
 * skipped cells are replaced by that word before comparing, everything else must match as recorded.
 */
class RoundPlanGoldenTest {
    @Test
    void everyRowMatchesPythonExceptTheReasonText() throws IOException {
        JsonObject golden = Golden.files().json("site/round_plan.json.gz").getAsJsonObject();
        int n = 0;
        for (JsonElement e : golden.getAsJsonArray("rows")) {
            JsonObject r = e.getAsJsonObject();
            WorldView world = GoldenWorlds.of(r.get("world_cells"));
            Set<Cell> deferred = new LinkedHashSet<>();
            for (JsonElement s : r.getAsJsonArray("skipped")) deferred.add(GoldenWorlds.cell(s.getAsJsonArray().get(0)));
            Site site = SiteGolden.site(r.getAsJsonObject("site"));
            SitePlan got = RoundPlan.of(site, SiteGolden.template(r.getAsJsonObject("template")), world,
                SiteGolden.cellSet(r.get("protected")), SiteGolden.face(r.get("has_face"), world), deferred,
                SiteGolden.cellSet(r.get("keep")));
            JsonObject want = r.getAsJsonObject("result");
            String at = "row " + n + " " + r.get("source");
            assertEquals(SiteGolden.cells(want.get("breaks")), got.breaks(), at + " breaks");
            assertEquals(SiteGolden.cells(want.get("fills")), got.fills(), at + " fills");
            assertEquals(SiteGolden.cells(want.get("unknown")), got.unknown(), at + " unknown");
            assertEquals(SiteGolden.cellSet(want.get("held")), got.held(), at + " held");
            Map<Cell, String> blocked = new LinkedHashMap<>(PlanSiteGoldenTest.blocked(want.getAsJsonArray("blocked")));
            for (Cell c : deferred) if (site.contains(c)) blocked.put(c, SitePlan.DEFERRED);
            assertEquals(blocked, got.blocked(), at + " blocked");
            n++;
        }
        assertEquals(golden.getAsJsonArray("rows").size(), n);
    }
}
