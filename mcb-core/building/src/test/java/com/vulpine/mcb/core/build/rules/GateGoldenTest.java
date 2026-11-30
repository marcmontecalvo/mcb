package com.vulpine.mcb.core.build.rules;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.vulpine.mcb.core.Golden;
import com.vulpine.mcb.core.build.testing.Facts;
import com.vulpine.mcb.core.build.testing.GoldenWorlds;
import com.vulpine.mcb.core.world.WorldView;
import org.junit.jupiter.api.Test;

/** build_plan._gate on the 200 seeded 3x3x3 windows. */
class GateGoldenTest {
    @Test
    void allTwoHundredCasesMatch() {
        JsonObject golden = Golden.files().json("order/gate_cases.json").getAsJsonObject();
        int n = 0;
        for (JsonElement e : golden.getAsJsonArray("cases")) {
            JsonObject c = e.getAsJsonObject();
            WorldView world = GoldenWorlds.of(c.get("world_cells"));
            JsonElement result = c.get("result");
            GateReason want = result.isJsonNull() ? null : GateReason.valueOf(result.getAsString().toUpperCase());
            assertEquals(want, Gate.check(GoldenWorlds.cell(c.get("pos")), c.get("state").getAsString(), world, Facts.vanilla()),
                c.get("seed").getAsString());
            n++;
        }
        assertEquals(200, n);
    }
}
