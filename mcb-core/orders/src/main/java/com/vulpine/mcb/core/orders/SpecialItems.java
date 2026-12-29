package com.vulpine.mcb.core.orders;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;

/**
 * The words for a build's items that carry data of their own: a name, an enchantment, a banner's pattern, a pot's sherds.
 * Nobody can gather one, so whoever ordered the build brings them, or adds them later; the build goes on without.
 */
final class SpecialItems {
    /** Kinds named in one line of chat; the rest is counted. */
    private static final int NAMED = 6;

    private SpecialItems() {}

    /** Every such item of a build file, by its key, and how many of it the build takes. */
    static Map<String, Integer> needed(JsonObject template) {
        var out = new TreeMap<String, Integer>();
        Json.object(template, "materials").entrySet().stream().filter(row -> row.getKey().contains("{"))
                .forEach(row -> out.put(row.getKey(), row.getValue().getAsInt()));
        return out;
    }

    /** What a build's state says is still to be brought. */
    static Map<String, Integer> missing(JsonObject state) {
        var out = new TreeMap<String, Integer>();
        Json.objects(state, "special_left").forEach(row -> out.merge(Json.text(row, "item"), row.get("count").getAsInt(), Integer::sum));
        return out;
    }

    /** {@code 2 patterned blue banner, 1 stone "Relic"}: the first few, the rest counted. */
    static String listed(Map<String, Integer> items) {
        var counts = new LinkedHashMap<String, Integer>();
        new TreeMap<>(items).forEach((key, n) -> counts.merge(describe(key), n, Integer::sum));
        return counts.entrySet().stream().limit(NAMED).map(row -> row.getValue() + " " + row.getKey()).collect(Collectors.joining(", "))
                + (counts.size() > NAMED ? " and " + (counts.size() - NAMED) + " more kinds" : "");
    }

    /** An item's key as words: {@code enchanted diamond sword "Slayer"}. */
    static String describe(String key) {
        int brace = key.indexOf('{');
        String item = JobPlans.words(brace < 0 ? key : key.substring(0, brace));
        if (brace < 0) return item;
        var data = new JsonObject();
        JsonParser.parseString(key.substring(brace)).getAsJsonObject().entrySet()
                .forEach(part -> data.add(part.getKey().replaceFirst("^minecraft:", ""), part.getValue()));
        String words = item;
        if (data.has("enchantments")) words = "enchanted " + words;
        if (data.has("banner_patterns")) words = "patterned " + words;
        if (data.has("pot_decorations")) words = words + " with sherds";
        String name = plain(data.get("custom_name"));
        if (!name.isEmpty()) return words + " \"" + name + "\"";
        return words.equals(item) ? "special " + item : words;
    }

    /** A text component as plain words. */
    private static String plain(JsonElement text) {
        return switch (text) {
            case null -> "";
            case JsonArray parts -> parts.asList().stream().map(SpecialItems::plain).collect(Collectors.joining());
            case JsonObject part -> plain(part.get("text")) + plain(part.get("extra"));
            default -> text.isJsonNull() ? "" : text.getAsString();
        };
    }
}
