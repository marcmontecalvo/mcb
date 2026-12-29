package com.vulpine.mcb.core.orders;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.List;

/** Reading JSON that may lack anything. */
final class Json {
    static final Gson GSON = new GsonBuilder().disableHtmlEscaping().serializeNulls().create();

    private Json() {}

    static boolean has(JsonObject from, String key) { return from.get(key) != null && !from.get(key).isJsonNull(); }

    /** The text under {@code key}; null when it is missing or no text. */
    static String text(JsonObject from, String key) {
        var value = from.get(key);
        return value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isString() ? value.getAsString() : null;
    }

    /** The number under {@code key}; null when it is missing or no number. */
    static Number number(JsonObject from, String key) {
        var value = from.get(key);
        return value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isNumber() ? value.getAsNumber() : null;
    }

    static boolean yes(JsonObject from, String key) { return isTrue(from.get(key)); }

    static boolean isTrue(JsonElement value) { return isBoolean(value) && value.getAsBoolean(); }

    static boolean isBoolean(JsonElement value) { return value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isBoolean(); }

    static JsonObject object(JsonObject from, String key) { return from.get(key) instanceof JsonObject value ? value : new JsonObject(); }

    static List<JsonObject> objects(JsonObject from, String key) {
        return from.get(key) instanceof JsonArray rows
                ? rows.asList().stream().filter(JsonObject.class::isInstance).map(JsonObject.class::cast).toList() : List.of();
    }

    static JsonObject of(Object... keysAndValues) {
        var out = new JsonObject();
        for (int i = 0; i < keysAndValues.length; i += 2) out.add((String) keysAndValues[i], tree(keysAndValues[i + 1]));
        return out;
    }

    static JsonElement tree(Object value) { return value instanceof JsonElement json ? json : GSON.toJsonTree(value); }

    /** {@code from}'s entries of these keys, in their order; one that is missing is null. */
    static JsonObject pick(JsonObject from, String... keys) {
        var out = new JsonObject();
        for (String key : keys) out.add(key, from.get(key));
        return out;
    }
}
