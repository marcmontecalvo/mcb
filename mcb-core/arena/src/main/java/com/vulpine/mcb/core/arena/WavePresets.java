package com.vulpine.mcb.core.arena;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * The named mob waves a match can be played against, shipped as {@code arenas/waves/<name>.json}: a list of waves, or
 * {@code {"description": ..., "waves": [...]}}.
 */
public final class WavePresets {
    private static final String SUFFIX = ".json";
    private final Map<String, List<WaveSpec>> presets;

    private WavePresets(Map<String, List<WaveSpec>> presets) { this.presets = presets; }

    /** Every preset in {@code dir}. A file that is not one is a mistake in the build, so it stops here. */
    public static WavePresets read(Path dir) {
        var presets = new TreeMap<String, List<WaveSpec>>();
        try (var files = Files.list(dir)) {
            for (var file : files.toList()) {
                var name = file.getFileName().toString();
                if (!name.endsWith(SUFFIX)) continue;
                name = name.substring(0, name.length() - SUFFIX.length());
                presets.put(name, parse(name, Files.readString(file)));
            }
        } catch (IOException error) {
            throw new IllegalStateException("wave presets in " + dir + " cannot be read", error);
        }
        return new WavePresets(presets);
    }

    private static List<WaveSpec> parse(String name, String text) {
        try {
            var data = JsonParser.parseString(text);
            if (data instanceof JsonObject o) data = o.get("waves");
            if (!(data instanceof JsonArray waves)) throw new JsonParseException("waves must be a list");
            return WaveSpec.parseAll(waves);
        } catch (JsonParseException | WaveSpec.Bad error) {
            throw new IllegalStateException("wave preset " + name + ": " + error.getMessage(), error);
        }
    }

    /** Their names, in alphabetical order. */
    public List<String> names() { return List.copyOf(presets.keySet()); }

    public List<WaveSpec> waves(String name) {
        var waves = presets.get(name);
        if (waves == null) throw new IllegalArgumentException("unknown wave preset '" + name + "'");
        return waves;
    }
}
