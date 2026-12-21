package com.vulpine.mcb.core.arena.kit;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;

/**
 * Validates a kit spec from outside (the dashboard builder, the op, a saved file) into a normalized {@link Kit}.
 * Only whitelisted fields are accepted (no raw NBT, components, attribute modifiers or commands); the item rules are
 * {@link KitRules} under the {@link Limits#LIBRARY} profile. Every problem is collected, none stops at the first.
 */
public final class KitValidator {
    public static final Pattern KIT_ID = Pattern.compile("[a-z0-9][a-z0-9_-]{0,47}");
    static final Set<String> TOP_LEVEL = Set.of("id", "name", "description", "items", "slots");
    /** Fields the library adds when it lists a kit: tolerated on the way back in, never stored. */
    static final Set<String> STORE_META = Set.of("builtin", "created_at", "updated_at", "power", "compiled");
    static final List<String> SLOT_ORDER = List.of("primary", "secondary", "weapons", "helmet", "chestplate", "leggings",
            "boots", "offhand", "ammo", "food", "potions", "utility");
    private static final Set<String> ENTRY_FIELDS = Set.of("item", "count", "enchantments", "potion");

    private KitValidator() {}

    public record Result(Kit kit, List<Issue> issues) {
        public boolean ok() {
            return issues.isEmpty();
        }
    }

    public static Kit validateOrThrow(JsonElement spec) {
        var result = validate(spec);
        if (!result.ok()) throw new KitValidationError(result.issues());
        return result.kit();
    }

    public static Result validate(JsonElement raw) {
        var issues = new ArrayList<Issue>();
        if (raw == null || !raw.isJsonObject()) {
            issues.add(invalid("Kit must be a JSON object"));
            return new Result(null, issues);
        }
        var spec = stripStoreMeta(raw.getAsJsonObject());

        var unknown = new TreeSet<String>();
        spec.keySet().forEach(k -> {
            if (!TOP_LEVEL.contains(k)) unknown.add(k);
        });
        if (!unknown.isEmpty()) {
            issues.add(invalid("Unsupported top-level field(s): " + String.join(", ", unknown)
                    + " (raw NBT, components, attribute modifiers, and commands are forbidden)"));
        }

        var id = readId(spec, issues);
        var name = readName(spec, issues);
        var description = readDescription(spec, issues);

        List<GiveEntry> entries = new ArrayList<>();
        boolean hasItems = spec.has("items");
        boolean hasSlots = spec.has("slots");
        if (hasItems && hasSlots) {
            issues.add(invalid("Provide either 'items' or 'slots', not both"));
        } else if (!hasItems && !hasSlots) {
            issues.add(invalid("Kit must include 'items' or 'slots'"));
        } else {
            var raws = hasItems ? rawItems(spec.get("items"), issues) : flattenSlots(spec.get("slots"), issues);
            for (int i = 0; i < raws.size(); i++) {
                var entry = readEntry(raws.get(i), i + 1, issues);
                if (entry != null) entries.add(entry);
            }
            if (raws.isEmpty() && issues.isEmpty()) issues.add(invalid("Kit must contain at least one item"));
        }
        // A malformed entry is already reported: the rules judge what parsed, so one typo does not hide the rest.
        for (var issue : KitRules.check(entries, Limits.LIBRARY)) issues.add(invalid(issue.message()));

        if (!issues.isEmpty()) return new Result(null, issues);
        return new Result(new Kit(id, name, description, entries), issues);
    }

    /** The spec without the listing fields the library adds (built-in flag, timestamps, power, compiled). */
    public static JsonObject stripStoreMeta(JsonObject spec) {
        var out = new JsonObject();
        spec.entrySet().forEach(e -> {
            if (!STORE_META.contains(e.getKey())) out.add(e.getKey(), e.getValue());
        });
        return out;
    }

    private static Issue invalid(String message) {
        return new Issue(KitValidationError.CODE, message);
    }

    private static String readId(JsonObject spec, List<Issue> issues) {
        var el = spec.get("id");
        if (el == null || el.isJsonNull()) return null;
        if (!isString(el)) {
            issues.add(invalid("Kit id must be a string"));
            return null;
        }
        var id = el.getAsString().trim();
        if (!KIT_ID.matcher(id).matches()) {
            issues.add(invalid("Kit id must be 1-48 lowercase letters, digits, '-' or '_', starting with a letter or digit"));
            return null;
        }
        return id;
    }

    private static String readName(JsonObject spec, List<Issue> issues) {
        var el = spec.get("name");
        if (el == null || el.isJsonNull() || !isString(el) || el.getAsString().trim().isEmpty()) {
            issues.add(invalid("Kit name is required"));
            return null;
        }
        var name = el.getAsString().trim();
        if (name.length() > Limits.MAX_NAME_LEN) {
            issues.add(invalid("Kit name must be at most " + Limits.MAX_NAME_LEN + " characters"));
        }
        if (hasControl(name)) issues.add(invalid("Kit name must not contain control characters"));
        if (name.startsWith("/")) issues.add(invalid("Kit name must not start with '/'"));
        return name;
    }

    private static String readDescription(JsonObject spec, List<Issue> issues) {
        var el = spec.get("description");
        if (el == null || el.isJsonNull()) return "";
        if (!isString(el)) {
            issues.add(invalid("Kit description must be a string"));
            return "";
        }
        var text = el.getAsString().trim();
        if (text.length() > Limits.MAX_DESCRIPTION_LEN) {
            issues.add(invalid("Kit description must be at most " + Limits.MAX_DESCRIPTION_LEN + " characters"));
        }
        if (hasControl(text)) issues.add(invalid("Kit description must not contain control characters"));
        return text;
    }

    private static boolean hasControl(String text) {
        return text.chars().anyMatch(c -> c < 32 || c == 127);
    }

    private static boolean isString(JsonElement el) {
        return el.isJsonPrimitive() && el.getAsJsonPrimitive().isString();
    }

    private static List<JsonElement> rawItems(JsonElement items, List<Issue> issues) {
        if (!items.isJsonArray()) {
            issues.add(invalid("'items' must be a list"));
            return List.of();
        }
        return items.getAsJsonArray().asList();
    }

    private static List<JsonElement> flattenSlots(JsonElement slots, List<Issue> issues) {
        if (!slots.isJsonObject()) {
            issues.add(invalid("'slots' must be an object"));
            return List.of();
        }
        var obj = slots.getAsJsonObject();
        for (var key : obj.keySet()) {
            if (!SLOT_ORDER.contains(key)) {
                issues.add(invalid("Unknown slot '" + key + "' (allowed: " + String.join(", ", SLOT_ORDER) + ")"));
            }
        }
        var out = new ArrayList<JsonElement>();
        for (var key : SLOT_ORDER) {
            var value = obj.get(key);
            if (value == null) continue;
            if (value.isJsonArray()) {
                out.addAll(value.getAsJsonArray().asList());
            } else if (value.isJsonObject()) {
                out.add(value);
            } else {
                issues.add(invalid("Slot '" + key + "' must be an item or a list of items"));
            }
        }
        return out;
    }

    /** One entry, or null when it is malformed (each problem goes to {@code issues}). */
    private static GiveEntry readEntry(JsonElement raw, int number, List<Issue> issues) {
        var where = "Item " + number;
        if (!raw.isJsonObject()) {
            issues.add(invalid(where + " must be an object"));
            return null;
        }
        var obj = raw.getAsJsonObject();
        int before = issues.size();
        var extra = new TreeSet<String>();
        obj.keySet().forEach(k -> {
            if (!ENTRY_FIELDS.contains(k)) extra.add(k);
        });
        if (!extra.isEmpty()) {
            issues.add(invalid(where + " has unsupported field(s): " + String.join(", ", extra)
                    + " (only item, count, enchantments and potion are allowed)"));
        }
        var itemEl = obj.get("item");
        String item = itemEl != null && isString(itemEl) ? itemEl.getAsString() : null;
        if (item == null) issues.add(invalid(where + " needs an 'item' id"));

        int count = 0;
        var countEl = obj.get("count");
        if (countEl == null || !isWhole(countEl) || wholeValue(countEl) < 1 || wholeValue(countEl) > Integer.MAX_VALUE) {
            issues.add(invalid(where + " count must be a positive whole number"));
        } else {
            count = (int) wholeValue(countEl);
        }

        String potion = null;
        var potionEl = obj.get("potion");
        if (potionEl != null && !potionEl.isJsonNull()) {
            if (isString(potionEl)) potion = potionEl.getAsString();
            else issues.add(invalid(where + " potion must be a string"));
        }

        var enchantments = new LinkedHashMap<String, Integer>();
        var enchEl = obj.get("enchantments");
        if (enchEl != null && !enchEl.isJsonNull()) {
            if (!enchEl.isJsonObject()) {
                issues.add(invalid(where + " enchantments must be an object"));
            } else {
                for (Map.Entry<String, JsonElement> e : enchEl.getAsJsonObject().entrySet()) {
                    if (!isWhole(e.getValue()) || wholeValue(e.getValue()) > Integer.MAX_VALUE
                            || wholeValue(e.getValue()) < Integer.MIN_VALUE) {
                        issues.add(invalid(where + " enchantment " + e.getKey() + " level must be a whole number"));
                    } else {
                        enchantments.put(e.getKey(), (int) wholeValue(e.getValue()));
                    }
                }
            }
        }
        if (issues.size() > before) return null;
        return new GiveEntry(item, count, enchantments, potion);
    }

    /** A JSON number written as a whole number (so 2 but not 2.0, "2" or true). */
    private static boolean isWhole(JsonElement el) {
        if (!el.isJsonPrimitive()) return false;
        JsonPrimitive p = el.getAsJsonPrimitive();
        return p.isNumber() && p.getAsString().matches("-?\\d{1,18}");
    }

    private static long wholeValue(JsonElement el) {
        return Long.parseLong(el.getAsString());
    }
}
