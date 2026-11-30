package com.vulpine.mcb.core.item;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * What the game says about each block id. An id the table does not list reads as {@link #NONE}: no item,
 * no gravity, no support need, a full cube nothing special mines.
 */
public final class BlockFacts {
    /**
     * Facts of one block.
     *
     * @param item the item that places it, or null
     * @param needsSupport what it hangs on, or null for a block that stands without support
     * @param needsTool it drops nothing unless mined with one of {@code mineable}
     * @param mineable the tool kinds that mine it fast
     * @param hardness -1 for a block that cannot be broken
     */
    public record Fact(String item, boolean gravity, String needsSupport, boolean fullCube, boolean needsTool,
            Set<String> mineable, double hardness) {
        public Fact {
            mineable = Collections.unmodifiableSortedSet(new TreeSet<>(mineable));
        }

        /** A block no tool matters to. */
        public Fact(String item, boolean gravity, String needsSupport, boolean fullCube) {
            this(item, gravity, needsSupport, fullCube, false, Set.of(), 0);
        }
    }

    /** What an unlisted id reads as. */
    public static final Fact NONE = new Fact(null, false, null, true);

    private static final BlockFacts EMPTY = new BlockFacts(Map.of());

    private final Map<String, Fact> blocks;

    private BlockFacts(Map<String, Fact> blocks) {
        this.blocks = Collections.unmodifiableMap(blocks);
    }

    /** The vanilla game's blocks. */
    public static BlockFacts vanilla() {
        return GamePack.vanilla().blocks();
    }

    /** No facts at all: every id reads as {@link #NONE}. */
    public static BlockFacts empty() {
        return EMPTY;
    }

    public static BlockFacts of(Map<String, Fact> blocks) {
        return new BlockFacts(new LinkedHashMap<>(blocks));
    }

    /** Parses a pack's blocks.json ({@code {"blocks": {id: {item, gravity, ...}}}}). Missing keys read as {@link #NONE}'s. */
    public static BlockFacts fromJson(String json) {
        JsonObject all = JsonParser.parseString(json).getAsJsonObject().getAsJsonObject("blocks");
        Map<String, Fact> out = new LinkedHashMap<>();
        for (Map.Entry<String, JsonElement> e : all.entrySet()) {
            JsonObject f = e.getValue().getAsJsonObject();
            Set<String> mineable = new TreeSet<>();
            if (present(f, "mineable")) for (JsonElement kind : f.getAsJsonArray("mineable")) mineable.add(kind.getAsString());
            out.put(e.getKey(), new Fact(text(f, "item"), flag(f, "gravity", false), text(f, "needs_support"),
                flag(f, "full_cube", true), flag(f, "needs_correct_tool", false), mineable,
                present(f, "hardness") ? f.get("hardness").getAsDouble() : 0));
        }
        return new BlockFacts(out);
    }

    private static boolean present(JsonObject f, String key) {
        return f.has(key) && !f.get(key).isJsonNull();
    }

    private static String text(JsonObject f, String key) {
        return present(f, key) ? f.get(key).getAsString() : null;
    }

    private static boolean flag(JsonObject f, String key, boolean missing) {
        return present(f, key) ? f.get(key).getAsBoolean() : missing;
    }

    /** True if the table lists this id (the item lookup then trusts it, even for a null item). */
    public boolean has(String id) {
        return blocks.containsKey(id);
    }

    /** The facts of an id, or {@link #NONE} when the table does not list it. */
    public Fact of(String id) {
        return blocks.getOrDefault(id, NONE);
    }

    /** These facts with another table's entries on top. */
    public BlockFacts plus(BlockFacts other) {
        Map<String, Fact> merged = new LinkedHashMap<>(blocks);
        merged.putAll(other.blocks);
        return new BlockFacts(merged);
    }
}
