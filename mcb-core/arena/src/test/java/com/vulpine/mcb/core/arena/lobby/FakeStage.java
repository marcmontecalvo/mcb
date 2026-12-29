package com.vulpine.mcb.core.arena.lobby;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.vulpine.mcb.core.arena.WavePresets;
import com.vulpine.mcb.core.arena.series.Field;
import com.vulpine.mcb.core.arena.series.SeriesSpec;
import com.vulpine.mcb.core.world.Cell;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** A server whose arenas and series do what the test says. */
final class FakeStage implements MatchStage {
    final Map<String, String> arenas = new HashMap<>(Map.of("crossroads", "built"));
    final List<String> calls = new ArrayList<>();
    final List<JsonObject> kept = new ArrayList<>();
    final List<RuntimeException> faults = new ArrayList<>();
    /** The series that was started; null before. */
    JsonObject series;
    /** What the series is asked for its status answers. */
    JsonObject now = json("{'state':'running','next_note':0,'next_row':0,'notes':[],'rows':[],'summary':{}}");
    RuntimeException refuseStart, refuseStatus;
    boolean keeps = true;

    static JsonObject json(String text) { return JsonParser.parseString(text.replace('\'', '"')).getAsJsonObject(); }

    /** One wave preset, "zombies". */
    static WavePresets presets() {
        try {
            var dir = Files.createTempDirectory("waves");
            var file = Files.writeString(dir.resolve("zombies.json"), "[{\"mobs\":{\"minecraft:zombie\":2}}]");
            var presets = WavePresets.read(dir);
            Files.delete(file);
            Files.delete(dir);
            return presets;
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        }
    }

    /** The series is over, with this row. */
    void ends(String row) { now = json("{'state':'finished','rows':[" + row + "],'summary':{'runs':1}}"); }

    @Override public String arena(String name) { return arenas.get(name); }

    @Override public void build(String name) {
        calls.add("build " + name);
        arenas.put(name, "building");
    }

    @Override public void clear(String name) {
        calls.add("clear " + name);
        arenas.put(name, "clearing");
    }

    @Override public Cell exit() { return new Cell(0, 102, 0); }

    @Override public JsonObject series(JsonObject request) {
        if (request.get("do").getAsString().equals("status")) {
            if (refuseStatus != null) throw refuseStatus;
            return now;
        }
        if (refuseStart != null) throw refuseStart;
        SeriesSpec.parse(request);  // the real series must understand what the lobby asks
        series = request;
        return now;
    }

    @Override public String keep(String id, JsonObject record) {
        if (!keeps) return null;
        kept.add(record);
        return "matches/" + id + ".json";
    }

    @Override public void fault(String id, RuntimeException error) { faults.add(error); }

    static Field.Refused refused(String why) { return new Field.Refused(why); }
}
