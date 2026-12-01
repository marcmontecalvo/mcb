package com.vulpine.mcb.core.item;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.util.ArrayList;
import java.util.List;

/**
 * What a tool makes of a placed block when used on it: an axe strips a log.
 *
 * @param tool tool kind
 * @param inPlace it changes a block in the world and yields no item
 */
public record Transform(String id, String input, String tool, String output, int count, boolean inPlace) {
    /** Parses a transforms file, in its order; null is none. */
    static List<Transform> fromJson(String json) {
        if (json == null) return List.of();
        List<Transform> out = new ArrayList<>();
        for (JsonElement e : JsonParser.parseString(json).getAsJsonObject().getAsJsonArray("transforms")) {
            JsonObject t = e.getAsJsonObject();
            out.add(new Transform(t.get("id").getAsString(), t.get("input").getAsString(), t.get("tool").getAsString(),
                t.get("output").getAsString(), t.has("count") ? t.get("count").getAsInt() : 1,
                t.has("in_place") && t.get("in_place").getAsBoolean()));
        }
        return List.copyOf(out);
    }
}
