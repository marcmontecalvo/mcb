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
 * @param deposit how it lies in the world; null goes by {@code where}: a tree is a tree, anything else bulk
 */
public record SourceFacts(String where, String requiresTool, DepositKind deposit) {
    /** How a source lies in the world: an ore vein, a tree, or bulk that is dug anywhere. */
    public enum DepositKind { VEIN, TREE, BULK }

    public SourceFacts {
        if (deposit == null) deposit = "tree".equals(where) ? DepositKind.TREE : DepositKind.BULK;
    }

    /** A source of which the file says nothing about deposits. */
    public SourceFacts(String where, String requiresTool) {
        this(where, requiresTool, null);
    }

    /** Parses a sources file, in id order; null is no sources. */
    static Map<String, SourceFacts> fromJson(String json) {
        if (json == null) return Map.of();
        Map<String, SourceFacts> out = new TreeMap<>();
        JsonParser.parseString(json).getAsJsonObject().getAsJsonObject("sources").entrySet().forEach(e -> {
            JsonObject s = e.getValue().getAsJsonObject();
            out.put(e.getKey(), new SourceFacts(s.get("where").getAsString(),
                s.has("requires_tool") ? s.get("requires_tool").getAsString() : null,
                declaredDeposit(e.getKey(), s)));
        });
        return Collections.unmodifiableMap(out);
    }

    /** Only veins are said in the file ({@code "deposit": "vein"}); the other kinds follow from {@code where}. */
    private static DepositKind declaredDeposit(String id, JsonObject source) {
        if (!source.has("deposit")) return null;
        String said = source.get("deposit").getAsString();
        if (!said.equals("vein")) throw new IllegalArgumentException(id + ": unknown deposit " + said);
        return DepositKind.VEIN;
    }
}
