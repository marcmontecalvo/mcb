package com.vulpine.mcb.core.build.scaffold;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.vulpine.mcb.core.Golden;
import com.vulpine.mcb.core.build.rules.BlockFacts;
import com.vulpine.mcb.core.build.rules.Template;
import com.vulpine.mcb.core.build.testing.Facts;
import com.vulpine.mcb.core.build.testing.GoldenWorlds;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldView;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

/** Reads the forms the scaffold goldens share: rows, cell lists, block facts, templates. */
final class Rows {
    private Rows() {}

    static JsonArray of(String file) {
        return Golden.files().json("scaffold/" + file).getAsJsonObject().getAsJsonArray("rows");
    }

    static Cell cell(JsonElement e) {
        return GoldenWorlds.cell(e);
    }

    static List<Cell> list(JsonElement e) {
        List<Cell> out = new ArrayList<>();
        e.getAsJsonArray().forEach(c -> out.add(cell(c)));
        return out;
    }

    static Set<Cell> set(JsonElement e) {
        return new TreeSet<>(list(e));
    }

    static WorldView world(JsonObject row) {
        return GoldenWorlds.of(row.get("world"));
    }

    /** "pack" is the vanilla facts, "test" the Python tests' small table, {base, overlay} that plus entries, null no facts. */
    static BlockFacts facts(JsonElement blocks) {
        if (blocks == null || blocks.isJsonNull()) return BlockFacts.empty();
        if (blocks.isJsonPrimitive()) return blocks.getAsString().equals("pack") ? Facts.vanilla() : Facts.smallPack();
        return Facts.smallPack().plus(BlockFacts.fromJson("{\"blocks\":" + blocks.getAsJsonObject().get("overlay") + "}"));
    }

    /** {origin, size, cells:[[x,y,z,state]]} or {fixture, origin}. */
    static Template template(JsonObject t) {
        if (t.has("fixture")) { // a build file under tests/fixtures/schematics, placed unturned
            return Template.load(Golden.dir().resolve("../../tests/fixtures/schematics").resolve(t.get("fixture").getAsString()),
                cell(t.get("origin")));
        }
        LinkedHashMap<Cell, String> cells = new LinkedHashMap<>();
        t.getAsJsonArray("cells").forEach(e -> cells.put(cell(e), e.getAsJsonArray().get(3).getAsString()));
        return Template.of("golden", cell(t.get("origin")), cell(t.get("size")), cells);
    }

    /** A cell, or null for JSON null. */
    static Cell cellOrNull(JsonElement e) {
        return e.isJsonNull() ? null : cell(e);
    }
}
