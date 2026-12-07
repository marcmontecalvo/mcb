package com.vulpine.mcb.core.sim;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPInputStream;

/**
 * A stage file the lab saves ({@code results/stages/<key>/<stage>.json}, version 2: build_flow.md
 * section 2): the site box cells, container contents, the bot's inventory and scaffolds at a
 * milestone. {@link #world()} is sparse: cells the file does not list read null (unknown),
 * containers hold their recorded contents.
 *
 * @param stage the milestone name ({@code site_ready}, {@code band_N}, {@code structure_done})
 * @param sourceRun the run that saved it ({@code source.run})
 */
public record Stage(
    int version,
    String stage,
    long seed,
    Cell start,
    String build,
    String buildSha256,
    Cell origin,
    int rotation,
    Map<String, Integer> inventory,
    List<Cell> scaffolds,
    String sourceRun,
    SimWorld world) {

    private static final int SUPPORTED_VERSION = 2;

    /** Reads a stage file; {@code .gz} names are unzipped. */
    public static Stage load(Path file) {
        try (InputStream raw = Files.newInputStream(file)) {
            InputStream in = file.getFileName().toString().endsWith(".gz") ? new GZIPInputStream(raw) : raw;
            return read(new InputStreamReader(in, StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new UncheckedIOException("stage file " + file, e);
        }
    }

    public static Stage read(Reader json) {
        JsonObject o = JsonParser.parseReader(json).getAsJsonObject();
        int version = o.has("version") ? o.get("version").getAsInt() : -1;
        if (version != SUPPORTED_VERSION) {
            throw new IllegalArgumentException("unsupported stage version " + version + " (need " + SUPPORTED_VERSION + ")");
        }
        SimWorld world = SimWorld.sparse();
        for (JsonElement e : array(o, "cells")) {
            JsonArray row = e.getAsJsonArray();
            world.set(cell(row), row.get(3).getAsString());
        }
        for (JsonElement e : array(o, "containers")) {
            JsonObject box = e.getAsJsonObject();
            Cell pos = cell(box.getAsJsonArray("pos"));
            String state = world.state(pos);
            if (state == null || !SimWorld.isContainerBlock(state)) {
                throw new IllegalArgumentException("container at " + pos.text() + " is not a container block: " + state);
            }
            world.putContainer(pos, state, counts(box.getAsJsonObject("contents")));
        }
        List<Cell> scaffolds = new ArrayList<>();
        for (JsonElement e : array(o, "scaffolds")) scaffolds.add(cell(e.getAsJsonArray()));
        return new Stage(
            version,
            text(o, "stage"),
            o.has("seed") ? o.get("seed").getAsLong() : 0,
            o.has("start") ? cell(o.getAsJsonArray("start")) : null,
            text(o, "build"),
            text(o, "build_sha256"),
            o.has("origin") ? cell(o.getAsJsonArray("origin")) : null,
            o.has("rotation") ? o.get("rotation").getAsInt() : 0,
            Collections.unmodifiableMap(counts(o.has("inventory") ? o.getAsJsonObject("inventory") : new JsonObject())),
            List.copyOf(scaffolds),
            o.has("source") ? text(o.getAsJsonObject("source"), "run") : "",
            world);
    }

    /** Item -> count in file order. */
    private static Map<String, Integer> counts(JsonObject items) {
        Map<String, Integer> out = new LinkedHashMap<>();
        items.entrySet().forEach(e -> out.put(BlockState.canonical(e.getKey()), e.getValue().getAsInt()));
        return out;
    }

    private static Cell cell(JsonArray xyz) {
        return new Cell(xyz.get(0).getAsInt(), xyz.get(1).getAsInt(), xyz.get(2).getAsInt());
    }

    private static JsonArray array(JsonObject o, String key) {
        return o.has(key) ? o.getAsJsonArray(key) : new JsonArray();
    }

    private static String text(JsonObject o, String key) {
        // a run's final checkpoint has "stage": null (it stopped between stages)
        return o.has(key) && !o.get(key).isJsonNull() ? o.get(key).getAsString() : "";
    }
}
