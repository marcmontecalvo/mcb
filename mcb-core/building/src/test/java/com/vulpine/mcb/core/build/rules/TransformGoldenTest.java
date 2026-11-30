package com.vulpine.mcb.core.build.rules;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.vulpine.mcb.core.Golden;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/** transform_state over every recorded row: the per-fixture rows and the extra edge cases. */
class TransformGoldenTest {
    private static int check(JsonArray rows) {
        int n = 0;
        for (JsonElement e : rows) {
            JsonArray r = e.getAsJsonArray();
            String state = r.get(0).getAsString();
            int turns = r.get(1).getAsInt() / 90;
            boolean mirror = r.get(2).getAsBoolean();
            assertEquals(r.get(3).getAsString(), Transform.state(state, turns, mirror),
                state + " turns=" + turns + " mirror=" + mirror);
            n++;
        }
        return n;
    }

    @Test
    void extraRowsMatch() {
        var d = Golden.files().json("template/transform_state_extra.json").getAsJsonObject();
        assertEquals(392, check(d.getAsJsonArray("rows")));
    }

    @Test
    void rowsRecordedWithEachFixtureMatch() {
        int total = Stream.of("template/small-house.json", "template/floating-bridge.json", "template/house-large.json.gz")
            .mapToInt(f -> check(Golden.files().json(f).getAsJsonObject()
                .getAsJsonObject("transform_state_rows").getAsJsonArray("rows")))
            .sum();
        assertEquals(true, total > 200, "rows checked: " + total);
    }

    @Test
    void handCases() {
        // Branches the goldens do not reach (expected values taken from the Python function).
        assertEquals("minecraft:wall_torch[facing=west]", Transform.state("minecraft:wall_torch[facing=north]", -1, false));
        assertEquals("minecraft:oak_log[axis=x]", Transform.state("minecraft:oak_log[axis=z]", 5, false));
        assertEquals("minecraft:oak_sign[rotation=4]", Transform.state("minecraft:oak_sign[rotation=4]", 2, true));
        assertEquals("minecraft:stone", Transform.state("minecraft:stone", 3, true));
        assertEquals("minecraft:rail[shape=ascending_north]", Transform.state("minecraft:rail[shape=ascending_east]", 3, false));
        assertEquals("minecraft:rail[shape=north_south]", Transform.state("minecraft:rail[shape=east_west]", 1, false));
    }
}
