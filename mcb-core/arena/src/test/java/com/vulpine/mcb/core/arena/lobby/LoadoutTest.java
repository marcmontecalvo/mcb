package com.vulpine.mcb.core.arena.lobby;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import com.vulpine.mcb.core.Golden;
import org.junit.jupiter.api.Test;

/** The loadouts are the ones the lab's {@code combat_trial.kit} makes, item for item, and refused where it refuses. */
class LoadoutTest {
    private static String text(JsonObject row, String key) { return row.get(key).isJsonNull() ? null : row.get(key).getAsString(); }

    @Test void everyLoadoutIsTheLabs() {
        int made = 0, refused = 0;
        for (var el : Golden.files().json("arena/loadouts.json").getAsJsonObject().getAsJsonArray("cases")) {
            var row = el.getAsJsonObject();
            String parts = text(row, "parts"), tier = text(row, "tier"), armor = text(row, "armor");
            if (row.has("give")) {
                assertEquals(row.get("give"), Loadout.of(parts, tier, armor), parts);
                made++;
            } else {
                assertEquals(row.get("refused").getAsString(),
                    assertThrows(IllegalArgumentException.class, () -> Loadout.of(parts, tier, armor), parts).getMessage());
                refused++;
            }
        }
        assertTrue(made >= 20 && refused >= 10, made + " made, " + refused + " refused");
    }
}
