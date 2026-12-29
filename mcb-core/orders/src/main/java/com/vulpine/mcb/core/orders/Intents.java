package com.vulpine.mcb.core.orders;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Everything a bot can be asked: {@code mcb/intents.json}, the one list the mod, a bot's model and the MCP server read. An
 * entry has a {@code name}, a {@code description} and an {@code input_schema}; {@code job}: the bot works on it until it is
 * done or stopped; {@code anyone}: a player who may not command the bot gets it too (to look, never to act).
 */
public final class Intents {
    private record Intent(boolean job, boolean anyone, JsonObject tool) {}

    private static final Map<String, Intent> ALL = read();

    private Intents() {}

    /** What a player can call the parts of a build. */
    public static java.util.List<String> parts() { return Arguments.PARTS; }

    static boolean known(String intent) { return ALL.containsKey(intent); }

    static boolean job(String intent) { return known(intent) && ALL.get(intent).job(); }

    static boolean anyone(String intent) { return known(intent) && ALL.get(intent).anyone(); }

    static String names() { return String.join(", ", ALL.keySet()); }

    static JsonObject properties(String intent) { return ALL.get(intent).tool().getAsJsonObject("input_schema").getAsJsonObject("properties"); }

    /** The intents as a model's tools ({@code name, description, input_schema}); without {@code trusted} only those anyone gets. */
    public static JsonArray tools(boolean trusted) {
        var out = new JsonArray();
        ALL.values().stream().filter(intent -> trusted || intent.anyone()).forEach(intent -> out.add(intent.tool()));
        return out;
    }

    private static Map<String, Intent> read() {
        var out = new LinkedHashMap<String, Intent>();
        try (var in = new InputStreamReader(Intents.class.getResourceAsStream("/mcb/intents.json"), StandardCharsets.UTF_8)) {
            for (var row : JsonParser.parseReader(in).getAsJsonArray()) {
                var intent = row.getAsJsonObject();
                out.put(Json.text(intent, "name"), new Intent(Json.yes(intent, "job"), Json.yes(intent, "anyone"),
                        Json.pick(intent, "name", "description", "input_schema")));
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return out;
    }
}
