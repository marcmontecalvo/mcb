package com.vulpine.mcb.core.orders;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.util.List;
import java.util.Set;

/**
 * Who asked. {@code mcp} and {@code api} are the operator of this server; {@code chat} and {@code command} are players in
 * the game, who go through {@link Authority}; {@code bot} is another bot, which may order nothing.
 *
 * @param position where they stood when they asked, or null
 */
public record Actor(String source, String name, String uuid, List<Double> position) {
    private static final Set<String> SOURCES = Set.of("mcp", "api", "chat", "command", "bot");
    public static final Actor API = new Actor("api", null, null, null);

    public Actor {
        if (!SOURCES.contains(source)) throw new IllegalArgumentException("Unknown actor source '" + source + "'");
    }

    /** @throws IllegalArgumentException when it is no actor */
    public static Actor parse(JsonObject from) {
        if (from == null) throw new IllegalArgumentException("actor must be an object");
        var at = from.get("position") instanceof JsonArray cell && cell.size() == 3
                ? cell.asList().stream().map(v -> v.getAsDouble()).toList() : null;
        return new Actor(Json.text(from, "source"), Json.text(from, "name"), Json.text(from, "uuid"), at);
    }

    boolean operator() { return source.equals("mcp") || source.equals("api"); }

    boolean player() { return source.equals("chat") || source.equals("command"); }

    /** What to call them. */
    String label() { return name == null || name.isEmpty() ? source : name; }

    JsonObject toJson() {
        var out = new JsonObject();
        out.addProperty("source", source);
        out.addProperty("name", name);
        out.addProperty("uuid", uuid);
        out.add("position", position == null ? null : Json.GSON.toJsonTree(position));
        return out;
    }
}
