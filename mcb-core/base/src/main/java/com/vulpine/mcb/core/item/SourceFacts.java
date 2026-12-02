package com.vulpine.mcb.core.item;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.util.Collections;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * Where a block or creature is found in the wild. Only what is listed is worth looking for: every block
 * drops something, but nobody goes out to find a lantern.
 *
 * @param where tree, surface, underground or mob
 * @param requiresTool the tool kind without which it yields nothing (shears for a vine), or null
 * @param deposit how it lies in the world; null is bulk. Said in the file, never read from {@code where}: a vine
 *     hangs on a tree but is no tree to fell.
 */
public record SourceFacts(String where, String requiresTool, DepositKind deposit) {
    /** How a source lies in the world: an ore vein, a tree, or bulk that is dug anywhere. */
    public enum DepositKind { VEIN, TREE, BULK }

    public SourceFacts {
        if (deposit == null) deposit = DepositKind.BULK;
    }

    /** A source of which the file says nothing about deposits: bulk. */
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

    /** {@code "deposit": "vein"} or {@code "tree"}; bulk is what has no field, so the file never says it. */
    private static DepositKind declaredDeposit(String id, JsonObject source) {
        if (!source.has("deposit")) return null;
        String said = source.get("deposit").getAsString();
        return switch (said) {
            case "vein", "tree" -> DepositKind.valueOf(said.toUpperCase(Locale.ROOT));
            default -> throw new IllegalArgumentException(id + ": unknown deposit " + said);
        };
    }
}
