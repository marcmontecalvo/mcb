package com.vulpine.mcb.core.build.site;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.vulpine.mcb.core.Golden;
import com.vulpine.mcb.core.build.rules.Template;
import com.vulpine.mcb.core.build.testing.GoldenWorlds;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldView;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** Reads the recorded forms of golden/site (templates, sites, cell lists, face tests). */
final class SiteGolden {
    private SiteGolden() {}

    /** Inline cells (world positions, file order) or a fixture build file placed as recorded. */
    static Template template(JsonObject spec) throws IOException {
        Cell origin = spec.has("origin") ? GoldenWorlds.cell(spec.get("origin")) : new Cell(0, 0, 0);
        if (spec.has("inline_cells")) {
            LinkedHashMap<Cell, String> cells = new LinkedHashMap<>();
            for (JsonElement e : spec.getAsJsonArray("inline_cells")) {
                JsonArray a = e.getAsJsonArray();
                cells.put(GoldenWorlds.cell(a), a.get(3).getAsString());
            }
            Cell size = spec.has("size") ? GoldenWorlds.cell(spec.get("size")) : new Cell(1, 1, 1);
            return Template.of("inline", origin, size, cells);
        }
        Path repo = Golden.dir().toAbsolutePath().getParent().getParent();
        byte[] bytes = Files.readAllBytes(repo.resolve("tests/fixtures/schematics").resolve(spec.get("fixture").getAsString()));
        int rotation = spec.has("rotation") ? spec.get("rotation").getAsInt() : 0;
        boolean mirror = spec.has("mirror") && spec.get("mirror").getAsBoolean();
        return Template.parse(bytes, origin, rotation, mirror);
    }

    static Site site(JsonObject o) {
        return new Site(o.get("x0").getAsInt(), o.get("x1").getAsInt(), o.get("z0").getAsInt(), o.get("z1").getAsInt(),
            o.get("ground_y").getAsInt(), o.get("top_y").getAsInt(), o.get("margin").getAsInt());
    }

    static List<Cell> cells(JsonElement list) {
        List<Cell> out = new ArrayList<>();
        list.getAsJsonArray().forEach(e -> out.add(GoldenWorlds.cell(e)));
        return out;
    }

    static Set<Cell> cellSet(JsonElement list) {
        return new LinkedHashSet<>(cells(list));
    }

    /** The recorded face test: true when the state (empty when unknown) holds none of the listed substrings; null = none. */
    static FaceTest face(JsonElement excludes, WorldView world) {
        if (excludes == null || excludes.isJsonNull()) return null;
        List<String> words = new ArrayList<>();
        excludes.getAsJsonArray().forEach(e -> words.add(e.getAsString()));
        return c -> {
            String s = world.state(c);
            String state = s == null ? "" : s;
            return words.stream().noneMatch(state::contains);
        };
    }
}
