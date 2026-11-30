package com.vulpine.mcb.core.item;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.util.Collections;
import java.util.Map;
import java.util.TreeMap;

/**
 * Where a block or creature is found in the wild. Only what is listed is worth looking for: every block
 * drops something, but nobody goes out to find a lantern.
 *
 * @param where tree, surface, underground or mob
 * @param requiresTool the tool kind without which it yields nothing (shears for a vine), or null
 */
public record SourceFacts(String where, String requiresTool) {
    /** Parses a sources file, in id order; null is no sources. */
    static Map<String, SourceFacts> fromJson(String json) {
        if (json == null) return Map.of();
        Map<String, SourceFacts> out = new TreeMap<>();
        JsonParser.parseString(json).getAsJsonObject().getAsJsonObject("sources").entrySet().forEach(e -> {
            JsonObject s = e.getValue().getAsJsonObject();
            out.put(e.getKey(), new SourceFacts(s.get("where").getAsString(),
                s.has("requires_tool") ? s.get("requires_tool").getAsString() : null));
        });
        return Collections.unmodifiableMap(out);
    }
}
