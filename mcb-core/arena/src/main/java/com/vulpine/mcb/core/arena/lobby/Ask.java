package com.vulpine.mcb.core.arena.lobby;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import java.util.List;

/** What a click, a chat command or the dashboard asks of the lobby: {@code {"action": "map", "map": "duel"}}. */
record Ask(JsonObject fields) {
    /** The first of these fields that says something, as text; "" when none does. */
    String text(String... names) {
        for (var name : names) {
            var value = optional(name);
            if (value != null && !value.isEmpty()) return value;
        }
        return "";
    }

    /** A field as text; null when it is missing or null. */
    String optional(String name) {
        var value = fields.get(name);
        if (value == null || value.isJsonNull()) return null;
        return value.isJsonPrimitive() ? value.getAsString() : value.toString();
    }

    /** A field as a player would type an id: no spaces around it, lower case. */
    String id(String... names) { return LobbyState.key(text(names).strip()); }

    /** The first of these fields that is there (null counts); JSON null when none is. */
    JsonElement first(String... names) {
        for (var name : names) if (fields.has(name)) return fields.get(name);
        return JsonNull.INSTANCE;
    }

    boolean flag(String... names) { return flag(first(names)); }

    /** On for true, a number other than 0 and the words on, true, yes and 1. */
    static boolean flag(JsonElement value) {
        if (!value.isJsonPrimitive()) return false;
        var primitive = value.getAsJsonPrimitive();
        if (primitive.isBoolean()) return primitive.getAsBoolean();
        if (primitive.isNumber()) return primitive.getAsDouble() != 0;
        return List.of("on", "true", "yes", "1").contains(LobbyState.key(primitive.getAsString().strip()));
    }

    /** The first of these fields that is there as a whole number, {@code fallback} when none is, null when it isn't a number. */
    Integer whole(int fallback, String... names) {
        var value = first(names);
        if (value.isJsonNull()) return fallback;
        if (!value.isJsonPrimitive() || value.getAsJsonPrimitive().isBoolean()) return null;
        try {
            double number = Double.parseDouble(value.getAsString().strip());
            if (Double.isNaN(number) || Math.abs(number) > Integer.MAX_VALUE) return null;
            return (int) number;
        } catch (NumberFormatException error) {
            return null;
        }
    }

    /** A list field; null when it is missing or null, {@code refusal} when it is something else. */
    JsonArray list(String name, String refusal) {
        var value = first(name);
        if (value.isJsonNull()) return null;
        if (!value.isJsonArray()) throw new LobbyRefusal(refusal);
        return value.getAsJsonArray();
    }

    /** The revision the asker was looking at, from the first of these fields that is there; null when they don't say. */
    Object revision(String... names) {
        var value = first(names);
        if (value.isJsonNull()) return null;
        return value.isJsonPrimitive() && value.getAsJsonPrimitive().isNumber() ? value.getAsNumber() : value.toString();
    }
}
