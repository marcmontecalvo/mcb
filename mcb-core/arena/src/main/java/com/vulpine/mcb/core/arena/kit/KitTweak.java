package com.vulpine.mcb.core.arena.kit;

import com.google.gson.JsonElement;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Edits applied to a copy of a kit, in this order: remove items (by id), replace an item with another entry, add
 * entries, then change enchantment levels per item (a null level removes the enchantment).
 */
public record KitTweak(List<String> removeItems, Map<String, GiveEntry> replaceItems, List<GiveEntry> addItems,
        Map<String, Map<String, Integer>> enchantTweaks) {
    public static final KitTweak NONE = new KitTweak(List.of(), Map.of(), List.of(), Map.of());
    private static final Set<String> FIELDS = Set.of("remove_items", "replace_items", "add_items", "enchant_tweaks");

    public KitTweak {
        removeItems = removeItems == null ? List.of() : List.copyOf(removeItems);
        replaceItems = replaceItems == null ? Map.of() : Map.copyOf(replaceItems);
        addItems = addItems == null ? List.of() : List.copyOf(addItems);
        enchantTweaks = enchantTweaks == null ? Map.of() : Map.copyOf(enchantTweaks);
    }

    public boolean isEmpty() {
        return removeItems.isEmpty() && replaceItems.isEmpty() && addItems.isEmpty() && enchantTweaks.isEmpty();
    }

    /** The tweak a request spells out ({@code null} or JSON null: none); every refusal is a {@code bad_request}. */
    public static KitTweak parse(JsonElement el) {
        if (el == null || el.isJsonNull()) return NONE;
        var obj = Strict.object(el, "'tweak'");
        Strict.only(obj, FIELDS, "'tweak'");
        var remove = Strict.stringList(obj, "remove_items");
        var add = obj.has("add_items") ? GiveJson.parseList(obj.get("add_items"), "add_items") : List.<GiveEntry>of();

        var replace = new LinkedHashMap<String, GiveEntry>();
        if (obj.has("replace_items")) {
            var map = Strict.object(obj.get("replace_items"), "'replace_items'");
            for (var e : map.entrySet()) replace.put(e.getKey(), GiveJson.parseEntry(e.getValue(), "replace_items." + e.getKey()));
        }

        var tweaks = new LinkedHashMap<String, Map<String, Integer>>();
        if (obj.has("enchant_tweaks")) {
            var map = Strict.object(obj.get("enchant_tweaks"), "'enchant_tweaks'");
            for (var item : map.entrySet()) {
                var levels = new LinkedHashMap<String, Integer>();
                var inner = Strict.object(item.getValue(), "'enchant_tweaks." + item.getKey() + "'");
                for (var change : inner.entrySet()) {
                    var level = change.getValue();
                    if (level.isJsonNull()) {
                        levels.put(change.getKey(), null);
                    } else if (level.isJsonPrimitive() && level.getAsJsonPrimitive().isNumber()
                            && level.getAsString().matches("-?\\d{1,9}")) {
                        levels.put(change.getKey(), level.getAsInt());
                    } else {
                        throw Strict.bad("'enchant_tweaks." + item.getKey() + "." + change.getKey()
                                + "' must be a whole-number level, or null to remove it");
                    }
                }
                tweaks.put(item.getKey(), levels);
            }
        }
        return new KitTweak(remove == null ? new ArrayList<>() : remove, replace, add, tweaks);
    }
}
