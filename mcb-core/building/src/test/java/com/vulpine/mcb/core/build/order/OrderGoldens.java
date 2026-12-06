package com.vulpine.mcb.core.build.order;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.vulpine.mcb.core.Golden;
import com.vulpine.mcb.core.build.rules.Template;
import com.vulpine.mcb.core.build.testing.GoldenWorlds;
import com.vulpine.mcb.core.world.Cell;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

/** Shared parsing for the order goldens. */
final class OrderGoldens {
    static final List<String> FILES = List.of(
        "order/floating-bridge.json", "order/small-house.json.gz", "order/house-large.json.gz");

    private OrderGoldens() {}

    static JsonObject load(String file) {
        return Golden.files().json(file).getAsJsonObject();
    }

    /** The fixture schematic the golden names, placed at its origin (rotation 0, no mirror). */
    static Template template(JsonObject golden) {
        return template(golden, 0, false);
    }

    /** The same fixture turned clockwise by {@code rotation} degrees and optionally mirrored, at the golden's origin. */
    static Template template(JsonObject golden, int rotation, boolean mirror) {
        Path repo = Golden.dir().toAbsolutePath().getParent().getParent();
        try {
            byte[] bytes = Files.readAllBytes(repo.resolve("tests/fixtures/schematics").resolve(golden.get("fixture").getAsString()));
            return Template.parse(bytes, GoldenWorlds.cell(golden.get("origin")), rotation, mirror);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    static LinkedHashMap<String, Integer> inventory(JsonObject o) {
        LinkedHashMap<String, Integer> inv = new LinkedHashMap<>();
        o.entrySet().forEach(e -> inv.put(e.getKey(), e.getValue().getAsInt()));
        return inv;
    }

    static Set<Cell> cells(JsonArray a) {
        Set<Cell> out = new HashSet<>();
        a.forEach(e -> out.add(GoldenWorlds.cell(e)));
        return out;
    }

    static Cell cellOrNull(JsonObject o, String key) {
        return o.has(key) && !o.get(key).isJsonNull() ? GoldenWorlds.cell(o.get(key)) : null;
    }

    static JsonArray json(List<Act> acts) {
        JsonArray a = new JsonArray();
        acts.forEach(x -> a.add(x.json()));
        return a;
    }

    /** Recorded actions without the oracle's own annotations ("phase", "applied"). */
    static JsonArray bare(JsonArray recorded) {
        JsonArray out = new JsonArray();
        for (JsonElement e : recorded) {
            JsonObject o = e.getAsJsonObject().deepCopy();
            o.remove("phase");
            o.remove("applied");
            out.add(o);
        }
        return out;
    }

    /** "" when equal (NeedMaterials item order included), else a short description of the first difference. */
    static String difference(JsonArray want, JsonArray got) {
        if (!want.equals(got)) {
            int n = Math.min(want.size(), got.size());
            for (int i = 0; i < n; i++) {
                if (!want.get(i).equals(got.get(i))) return "at " + i + ": want " + want.get(i) + " got " + got.get(i);
            }
            return "sizes want " + want.size() + " got " + got.size() + (want.size() > n ? " next want " + want.get(n) : " next got " + got.get(n));
        }
        for (int i = 0; i < want.size(); i++) {
            if (!Act.keyOrder(want.get(i)).equals(Act.keyOrder(got.get(i)))) return "item order at " + i;
        }
        return "";
    }

    static List<Cell> sorted(Set<Cell> s) {
        return new ArrayList<>(new TreeSet<>(s));
    }
}
