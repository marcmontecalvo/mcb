package com.vulpine.mcb.core.arena.kit;

import com.google.gson.JsonElement;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeMap;

/**
 * Reads a give list (the entries a body's {@code trial} op takes) from JSON, strictly: only {@code item},
 * {@code count}, {@code enchantments} and {@code potion}, whole-number counts and levels. Legality (what may be given)
 * is {@link KitRules}' job; this is shape only.
 */
public final class GiveJson {
    static final int MAX_GIVE = 36;
    static final int MAX_COUNT = 256;
    static final int MAX_ENCHANTMENTS = 4;
    private static final Set<String> FIELDS = Set.of("item", "count", "enchantments", "potion");
    private static final String ONLY = " must hold only count, enchantments, item, potion";

    private GiveJson() {}

    public static List<GiveEntry> parseList(JsonElement el) {
        return parseList(el, "give");
    }

    /** {@code label} names the list in messages (a role, "give"). Every refusal is a {@code bad_request}. */
    public static List<GiveEntry> parseList(JsonElement el, String label) {
        if (el == null || !el.isJsonArray() || el.getAsJsonArray().size() > MAX_GIVE) {
            throw Strict.bad("the " + label + " kit must be a list of at most " + MAX_GIVE + " entries");
        }
        var out = new ArrayList<GiveEntry>();
        int i = 0;
        for (var item : el.getAsJsonArray()) out.add(entry(item, label + "[" + i++ + "]"));
        return out;
    }

    /** One entry, read with the same strictness as a list's; {@code where} names it in messages. */
    public static GiveEntry parseEntry(JsonElement el, String where) {
        return entry(el, where);
    }

    private static GiveEntry entry(JsonElement el, String where) {
        if (!el.isJsonObject()) throw Strict.bad(where + ONLY);
        var obj = el.getAsJsonObject();
        for (var key : obj.keySet()) {
            if (!FIELDS.contains(key)) throw Strict.bad(where + ONLY);
        }
        var item = obj.get("item");
        if (item == null || !item.isJsonPrimitive() || !item.getAsJsonPrimitive().isString() || item.getAsString().isEmpty()) {
            throw Strict.bad(where + " needs an item");
        }
        var count = obj.get("count");
        if (count == null || !isWhole(count) || count.getAsLong() < 1 || count.getAsLong() > MAX_COUNT) {
            throw Strict.bad(where + " count must be 1.." + MAX_COUNT);
        }
        var ench = new TreeMap<String, Integer>();
        var raw = obj.get("enchantments");
        if (raw != null && !raw.isJsonNull()) {
            if (!raw.isJsonObject() || raw.getAsJsonObject().size() > MAX_ENCHANTMENTS) {
                throw Strict.bad(where + " may carry at most " + MAX_ENCHANTMENTS + " enchantments");
            }
            for (var e : raw.getAsJsonObject().entrySet()) {
                if (!isWhole(e.getValue()) || Math.abs(e.getValue().getAsLong()) > Integer.MAX_VALUE) {
                    throw Strict.bad(where + " enchantment " + e.getKey() + " needs a whole-number level");
                }
                ench.put(e.getKey(), e.getValue().getAsInt());
            }
        }
        String potion = null;
        var rawPotion = obj.get("potion");
        if (rawPotion != null && !rawPotion.isJsonNull()) {
            if (!rawPotion.isJsonPrimitive() || !rawPotion.getAsJsonPrimitive().isString()) {
                throw Strict.bad(where + " potion must be a string");
            }
            potion = rawPotion.getAsString();
        }
        return new GiveEntry(item.getAsString(), count.getAsInt(), ench, potion);
    }

    private static boolean isWhole(JsonElement el) {
        return el.isJsonPrimitive() && el.getAsJsonPrimitive().isNumber() && el.getAsString().matches("-?\\d{1,18}");
    }
}
