package com.vulpine.mcb.core.arena.series;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Collection;
import java.util.Map;

/** Reading loosely filled objects: a field that is missing, null or of another type is just absent. */
final class Json {
    private Json() {}

    static JsonElement get(JsonObject o, String key) {
        var el = o == null ? null : o.get(key);
        return el == null || el.isJsonNull() ? null : el;
    }

    static String text(JsonObject o, String key) {
        var el = get(o, key);
        return el != null && el.isJsonPrimitive() ? el.getAsString() : null;
    }

    static Double number(JsonObject o, String key) {
        var el = get(o, key);
        return el != null && el.isJsonPrimitive() && el.getAsJsonPrimitive().isNumber() ? (Double) el.getAsDouble() : null;
    }

    static int whole(JsonObject o, String key, int fallback) {
        var n = number(o, key);
        return n == null ? fallback : n.intValue();
    }

    static boolean yes(JsonObject o, String key) {
        var el = get(o, key);
        return el != null && el.isJsonPrimitive() && el.getAsJsonPrimitive().isBoolean() && el.getAsBoolean();
    }

    static JsonObject object(JsonObject o, String key) {
        return get(o, key) instanceof JsonObject found ? found : new JsonObject();
    }

    static JsonArray array(JsonObject o, String key) {
        return get(o, key) instanceof JsonArray found ? found : new JsonArray();
    }

    /** The object at {@code key}, put there when it is missing. */
    static JsonObject child(JsonObject o, String key) {
        if (!o.has(key)) o.add(key, new JsonObject());
        return o.getAsJsonObject(key);
    }

    /** Copies a field from one object into another, when it is there. */
    static void copy(JsonObject from, String key, JsonObject to) {
        var el = get(from, key);
        if (el != null) to.add(key, el.deepCopy());
    }

    static JsonArray strings(Collection<String> values) {
        var out = new JsonArray();
        values.forEach(out::add);
        return out;
    }

    static JsonObject teams(Map<String, ? extends Collection<String>> teams) {
        var out = new JsonObject();
        teams.forEach((team, names) -> out.add(team, strings(names)));
        return out;
    }

    static void count(JsonObject into, String key, long more) {
        into.addProperty(key, (into.has(key) ? into.get(key).getAsLong() : 0) + more);
    }

    /** Adds every number of {@code more}, each sum kept to two decimals. */
    static void add(JsonObject into, JsonObject more) {
        for (var key : more.keySet()) {
            var n = number(more, key);
            if (n != null) into.addProperty(key, round((into.has(key) ? into.get(key).getAsDouble() : 0) + n, 2));
        }
    }

    static double round(double value, int places) {
        return new BigDecimal(value).setScale(places, RoundingMode.HALF_EVEN).doubleValue();
    }

    static Double lower(Double a, Double b) {
        if (a == null) return b;
        return b == null ? a : (Double) Math.min(a, b);
    }
}
