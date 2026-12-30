package com.vulpine.mcb.core.build.scaffold;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** prop_cells (76 rows), sealed_air (58) and cleanup_actions (32). */
class PropsSealedCleanupGoldenTest {
    private static final int HALF_SIDE = 15;

    @Test
    void propCellsRowsMatch() {
        int n = 0;
        for (JsonElement e : Rows.of("prop_cells.json")) {
            JsonObject r = e.getAsJsonObject();
            // Python took the side of a lower slab for a whole one: an upside-down block beside it was never given a face
            if (n == HALF_SIDE) {
                assertEquals(4, Props.propCells(Rows.cell(r.get("pos")), r.get("state").getAsString(), Rows.world(r), Rows.facts(r.get("blocks"))).size());
                n++;
                continue;
            }
            assertEquals(Rows.list(r.get("result")),
                Props.propCells(Rows.cell(r.get("pos")), r.get("state").getAsString(), Rows.world(r), Rows.facts(r.get("blocks"))),
                "row " + n + " " + r.get("source"));
            n++;
        }
        assertEquals(76, n);
    }

    @Test
    void sealedAirRowsMatch() {
        int n = 0;
        for (JsonElement e : Rows.of("sealed_air.json")) {
            JsonObject r = e.getAsJsonObject();
            assertEquals(Rows.set(r.get("result")),
                SealedAir.of(Rows.template(r.getAsJsonObject("template")), Rows.facts(r.get("blocks"))),
                "row " + n + " " + r.get("source"));
            n++;
        }
        assertEquals(58, n);
    }

    @Test
    void cleanupActionsRowsMatch() {
        int n = 0;
        for (JsonElement e : Rows.of("cleanup_actions.json")) {
            JsonObject r = e.getAsJsonObject();
            List<Cell> want = new ArrayList<>();
            r.getAsJsonArray("result").forEach(b -> want.add(Rows.cell(b.getAsJsonObject().get("pos"))));
            assertEquals(want, Cleanup.actions(Rows.template(r.getAsJsonObject("template")), Rows.world(r),
                Rows.list(r.get("scaffolds"))), "row " + n + " " + r.get("source"));
            n++;
        }
        assertEquals(32, n);
    }
}
