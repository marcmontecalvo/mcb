package com.vulpine.mcb.core.build.scaffold;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import org.junit.jupiter.api.Test;

/** _column_scaffold (80 rows) and _scaffold_pos (53 rows). */
class ColumnsGoldenTest {
    @Test
    void columnScaffoldRowsMatch() {
        int n = 0;
        for (JsonElement e : Rows.of("column_scaffold.json")) {
            JsonObject r = e.getAsJsonObject();
            var got = Columns.columnScaffold(r.get("x").getAsInt(), r.get("z").getAsInt(), r.get("top").getAsInt(),
                Rows.world(r), Rows.facts(r.get("blocks")), Rows.set(r.get("reserved")), r.get("scaffolding").getAsBoolean());
            assertEquals(Rows.cellOrNull(r.get("result")), got, "row " + n + " " + r.get("seed"));
            n++;
        }
        assertEquals(80, n);
    }

    @Test
    void scaffoldPosRowsMatch() {
        int n = 0;
        for (JsonElement e : Rows.of("scaffold_pos.json")) {
            JsonObject r = e.getAsJsonObject();
            var got = Columns.scaffoldPos(Rows.cell(r.get("pos")), Rows.world(r), Rows.facts(r.get("blocks")),
                Rows.set(r.get("reserved")), r.get("sideways").getAsBoolean(), r.get("level").getAsBoolean(),
                r.get("scaffolding").getAsBoolean());
            assertEquals(Rows.cellOrNull(r.get("result")), got, "row " + n + " " + r.get("source"));
            n++;
        }
        assertEquals(53, n);
    }
}
