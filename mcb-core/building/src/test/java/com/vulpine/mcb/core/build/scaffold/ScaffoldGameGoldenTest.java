package com.vulpine.mcb.core.build.scaffold;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Predicate;
import org.junit.jupiter.api.Test;

/** scaffolding.distances / survivors / roots / can_place on scaffold/scaffolding.json (38 rows). */
class ScaffoldGameGoldenTest {
    @Test
    void allRowsMatch() {
        int n = 0;
        for (JsonElement e : Rows.of("scaffolding.json")) {
            JsonObject r = e.getAsJsonObject();
            List<Cell> scaffolds = Rows.list(r.get("scaffolds"));
            Set<Cell> sturdy = Rows.set(r.get("sturdy_below_true_for"));
            Predicate<Cell> below = sturdy::contains;
            String row = "row " + n + " " + r.get("source");

            TreeMap<Cell, Integer> want = new TreeMap<>();
            r.getAsJsonArray("distances").forEach(d -> want.put(Rows.cell(d), d.getAsJsonArray().get(3).getAsInt()));
            assertEquals(want, new TreeMap<>(ScaffoldGame.distances(scaffolds, below)), row);
            assertEquals(Rows.list(r.get("roots")), ScaffoldGame.roots(scaffolds, below), row);
            assertEquals(Rows.set(r.get("survivors")),
                ScaffoldGame.survivors(scaffolds, below, Rows.list(r.get("removed"))), row);
            for (JsonElement q : r.getAsJsonArray("can_place")) {
                boolean expected = q.getAsJsonArray().get(3).getAsBoolean();
                assertEquals(expected, ScaffoldGame.canPlace(Rows.cell(q), new ArrayList<>(scaffolds), below), row);
            }
            n++;
        }
        assertEquals(38, n);
    }
}
