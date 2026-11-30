package com.vulpine.mcb.core.build.rules;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.vulpine.mcb.core.Golden;
import com.vulpine.mcb.core.build.testing.Facts;
import com.vulpine.mcb.core.build.testing.GoldenWorlds;
import com.vulpine.mcb.core.item.BlockFacts;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldView;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;

/** build_plan._given_up on scaffold/given_up.json (44 rows; Python's "skipped" is the deferred set). */
class GivenUpGoldenTest {
    @Test
    void allRowsMatch() {
        JsonObject golden = Golden.files().json("scaffold/given_up.json").getAsJsonObject();
        int n = 0;
        for (JsonElement e : golden.getAsJsonArray("rows")) {
            JsonObject r = e.getAsJsonObject();
            List<GivenUp.Todo> todo = new ArrayList<>();
            r.getAsJsonArray("todo").forEach(t -> todo.add(
                new GivenUp.Todo(GoldenWorlds.cell(t.getAsJsonArray().get(0)), t.getAsJsonArray().get(1).getAsString())));
            Set<Cell> deferred = new TreeSet<>();
            r.getAsJsonArray("skipped").forEach(c -> deferred.add(GoldenWorlds.cell(c)));
            WorldView world = r.get("world").isJsonNull() ? null : GoldenWorlds.of(r.get("world"));
            Set<Cell> want = new TreeSet<>();
            r.getAsJsonArray("result").forEach(c -> want.add(GoldenWorlds.cell(c)));
            assertEquals(want, new TreeSet<>(GivenUp.of(todo, deferred, facts(r.get("blocks")), world)), "row " + n);
            n++;
        }
        assertEquals(44, n);
    }

    /** "pack" is the vanilla facts; {base: test, overlay} is the Python tests' small table plus extra entries. */
    private static BlockFacts facts(JsonElement blocks) {
        if (blocks.isJsonPrimitive()) return Facts.vanilla();
        return Facts.smallPack().plus(BlockFacts.fromJson("{\"blocks\":" + blocks.getAsJsonObject().get("overlay") + "}"));
    }
}
