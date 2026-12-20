package com.vulpine.mcb.core.arena.kit;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/** Strict readers for the request configs: every refusal is a {@code bad_request} naming the field. */
final class Strict {
    private Strict() {}

    static KitError bad(String message) {
        return new KitError("bad_request", message);
    }

    static JsonObject object(JsonElement el, String what) {
        if (el == null || !el.isJsonObject()) throw bad(what + " must be an object");
        return el.getAsJsonObject();
    }

    static void only(JsonObject obj, Set<String> fields, String what) {
        var unknown = new TreeSet<String>();
        obj.keySet().forEach(k -> {
            if (!fields.contains(k)) unknown.add(k);
        });
        if (!unknown.isEmpty()) throw bad(what + " has unknown field(s): " + String.join(", ", unknown));
    }

    static String string(JsonObject obj, String key) {
        var el = obj.get(key);
        if (el == null || el.isJsonNull()) return null;
        if (!el.isJsonPrimitive() || !el.getAsJsonPrimitive().isString()) throw bad("'" + key + "' must be a string");
        return el.getAsString();
    }

    static boolean bool(JsonObject obj, String key, boolean fallback) {
        var el = obj.get(key);
        if (el == null || el.isJsonNull()) return fallback;
        if (!el.isJsonPrimitive() || !el.getAsJsonPrimitive().isBoolean()) throw bad("'" + key + "' must be true or false");
        return el.getAsBoolean();
    }

    static Long whole(JsonObject obj, String key) {
        var el = obj.get(key);
        if (el == null || el.isJsonNull()) return null;
        if (!el.isJsonPrimitive() || !el.getAsJsonPrimitive().isNumber() || !el.getAsString().matches("-?\\d{1,18}")) {
            throw bad("'" + key + "' must be a whole number");
        }
        return Long.parseLong(el.getAsString());
    }

    static Map<String, String> stringMap(JsonObject obj, String key) {
        var el = obj.get(key);
        var out = new LinkedHashMap<String, String>();
        if (el == null || el.isJsonNull()) return out;
        if (!el.isJsonObject()) throw bad("'" + key + "' must be an object of strings");
        for (var e : el.getAsJsonObject().entrySet()) {
            var v = e.getValue();
            if (!v.isJsonPrimitive() || !v.getAsJsonPrimitive().isString()) {
                throw bad("'" + key + "." + e.getKey() + "' must be a string");
            }
            out.put(e.getKey(), v.getAsString());
        }
        return out;
    }

    static List<String> stringList(JsonObject obj, String key) {
        var el = obj.get(key);
        if (el == null || el.isJsonNull()) return null;
        if (!el.isJsonArray()) throw bad("'" + key + "' must be a list of strings");
        var out = new ArrayList<String>();
        for (var v : el.getAsJsonArray()) {
            if (!v.isJsonPrimitive() || !v.getAsJsonPrimitive().isString()) throw bad("'" + key + "' must be a list of strings");
            out.add(v.getAsString());
        }
        return out;
    }
}
