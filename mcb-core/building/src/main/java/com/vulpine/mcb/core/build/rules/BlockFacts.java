package com.vulpine.mcb.core.build.rules;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * What the build rules read about each block id: the item that places it, whether gravity drops
 * it, what it needs to hang on, and whether it is a full cube. Same shape as the knowledge pack's
 * blocks.json (the planner reads only these four keys). An id the pack does not list behaves as
 * Python's {@code blocks.get(ident, {})}: no item facts, no gravity, no support need, full cube.
 */
public final class BlockFacts {
    /** Facts of one block; {@code needsSupport} is null for blocks that stand without support. */
    public record Fact(String item, boolean gravity, String needsSupport, boolean fullCube) {}

    /** What an unlisted id reads as. */
    public static final Fact NONE = new Fact(null, false, null, true);

    private static BlockFacts vanilla;

    private final Map<String, Fact> blocks;

    private BlockFacts(Map<String, Fact> blocks) {
        this.blocks = Collections.unmodifiableMap(blocks);
    }

    /** The whole vanilla pack's facts, from the resource shipped with this module (loaded once). */
    public static synchronized BlockFacts vanilla() {
        if (vanilla == null) {
            try (InputStream in = BlockFacts.class.getResourceAsStream("block_facts.json")) {
                if (in == null) throw new IllegalStateException("block_facts.json is missing from the module");
                vanilla = fromJson(new String(in.readAllBytes(), StandardCharsets.UTF_8));
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
        return vanilla;
    }

    /** No facts at all: every id reads as {@link #NONE} (Python's {@code blocks=None}). */
    public static BlockFacts empty() {
        return new BlockFacts(Map.of());
    }

    public static BlockFacts of(Map<String, Fact> blocks) {
        return new BlockFacts(new LinkedHashMap<>(blocks));
    }

    /** Parses {@code {"blocks": {id: {item, gravity, needs_support, full_cube}}}}. Missing keys read as {@link #NONE}'s. */
    public static BlockFacts fromJson(String json) {
        JsonObject all = JsonParser.parseString(json).getAsJsonObject().getAsJsonObject("blocks");
        Map<String, Fact> out = new LinkedHashMap<>();
        for (Map.Entry<String, JsonElement> e : all.entrySet()) {
            JsonObject f = e.getValue().getAsJsonObject();
            out.put(e.getKey(), new Fact(
                text(f, "item"),
                f.has("gravity") && !f.get("gravity").isJsonNull() && f.get("gravity").getAsBoolean(),
                text(f, "needs_support"),
                !f.has("full_cube") || f.get("full_cube").isJsonNull() || f.get("full_cube").getAsBoolean()));
        }
        return new BlockFacts(out);
    }

    private static String text(JsonObject f, String key) {
        return f.has(key) && !f.get(key).isJsonNull() ? f.get(key).getAsString() : null;
    }

    /** True if the pack lists this id (the item lookup then trusts the pack, even for a null item). */
    public boolean has(String id) {
        return blocks.containsKey(id);
    }

    /** The facts of an id, or {@link #NONE} when the pack does not list it. */
    public Fact of(String id) {
        return blocks.getOrDefault(id, NONE);
    }

    /** These facts with another table's entries on top (used by tests that extend a small pack). */
    public BlockFacts plus(BlockFacts other) {
        Map<String, Fact> merged = new LinkedHashMap<>(blocks);
        merged.putAll(other.blocks);
        return new BlockFacts(merged);
    }
}
