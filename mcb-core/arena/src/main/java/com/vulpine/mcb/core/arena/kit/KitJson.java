package com.vulpine.mcb.core.arena.kit;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import java.util.List;
import java.util.Map;

/**
 * The JSON shapes of kits on the wire: the catalog, a kit with its power and compiled give list, a give entry. They are
 * the shapes the dashboard's kit builder has always read, so the UI does not change.
 */
public final class KitJson {
    public static final int SCHEMA = 1;
    public static final List<String> KIT_MODES =
            List.of("uniform", "per_team", "class_picker", "everyone_random", "random_shared");
    public static final String RANDOM_SENTINEL = "random";

    private KitJson() {}

    public static JsonObject catalog() {
        var out = new JsonObject();
        out.addProperty("schema", SCHEMA);
        out.add("kit_modes", strings(KIT_MODES));
        out.addProperty("random_sentinel", RANDOM_SENTINEL);

        var caps = new JsonObject();
        var lib = Limits.LIBRARY;
        caps.addProperty("max_give", lib.maxGive());
        caps.addProperty("max_enchantments_per_item", lib.maxEnchantments());
        caps.addProperty("max_weapons", lib.maxWeapons());
        caps.addProperty("max_arrows", lib.maxArrows());
        caps.addProperty("max_food", lib.maxFood());
        caps.addProperty("max_golden_apples", lib.maxGoldenApples());
        caps.addProperty("max_potions", lib.maxPotions());
        caps.addProperty("max_wind_charges", lib.maxWindCharges());
        caps.addProperty("max_firework_rockets", lib.maxFireworkRockets());
        caps.addProperty("max_ender_pearls", lib.maxEnderPearls());
        caps.addProperty("max_name_len", Limits.MAX_NAME_LEN);
        caps.addProperty("max_description_len", Limits.MAX_DESCRIPTION_LEN);
        out.add("caps", caps);

        var items = new JsonArray();
        for (var item : Catalog.items()) {
            var o = new JsonObject();
            o.addProperty("id", item.id());
            o.addProperty("label", item.label());
            o.addProperty("category", item.category());
            o.addProperty("group", item.group());
            o.addProperty("slot", item.slot());
            o.addProperty("max_stack", item.maxStack());
            o.addProperty("damageable", item.damageable());
            o.addProperty("requires_potion", item.requiresPotion());
            o.addProperty("power_points", item.powerPoints());
            items.add(o);
        }
        out.add("items", items);

        var potions = new JsonArray();
        for (var id : Catalog.potions()) {
            var o = new JsonObject();
            o.addProperty("id", id);
            o.addProperty("label", Catalog.label(id));
            potions.add(o);
        }
        out.add("potions", potions);

        var enchantments = new JsonArray();
        for (var e : Catalog.enchantments()) {
            var o = new JsonObject();
            o.addProperty("id", e.id());
            o.addProperty("label", e.label());
            o.addProperty("max_level", e.maxLevel());
            o.add("categories", strings(e.categories()));
            o.add("conflicts", strings(e.conflicts()));
            o.addProperty("power_per_level", e.powerPerLevel());
            enchantments.add(o);
        }
        out.add("enchantments", enchantments);

        var tiers = new JsonArray();
        for (var tier : PowerScore.TIERS) {
            var o = new JsonObject();
            o.addProperty("name", tier.name());
            o.add("max_score", tier.maxScore() == null ? JsonNull.INSTANCE : new com.google.gson.JsonPrimitive(tier.maxScore()));
            tiers.add(o);
        }
        out.add("tiers", tiers);
        return out;
    }

    /** One kit as the list and get routes show it; {@code withCompiled} adds the give list a body takes. */
    public static JsonObject kit(StoredKit kit, boolean withCompiled) {
        var o = new JsonObject();
        o.addProperty("id", kit.id());
        o.addProperty("name", kit.name());
        o.addProperty("description", kit.description());
        o.add("items", give(kit.items()));
        o.addProperty("builtin", kit.builtin());
        o.add("created_at", nullable(kit.createdAt()));
        o.add("updated_at", nullable(kit.updatedAt()));
        o.add("power", score(PowerScore.of(kit.items())));
        if (withCompiled) o.add("compiled", compiled(kit.items()));
        return o;
    }

    public static JsonArray list(List<StoredKit> kits, boolean withCompiled) {
        var out = new JsonArray();
        kits.forEach(k -> out.add(kit(k, withCompiled)));
        return out;
    }

    public static JsonObject compiled(List<GiveEntry> items) {
        var o = new JsonObject();
        o.add("give", give(KitCompiler.compile(items)));
        o.addProperty("clear_inventory", true);
        o.addProperty("heal", true);
        o.addProperty("wear", true);
        return o;
    }

    public static JsonObject score(PowerScore score) {
        var o = new JsonObject();
        o.addProperty("score", score.score());
        o.addProperty("tier", score.tier());
        var breakdown = new JsonObject();
        score.breakdown().forEach(breakdown::addProperty);
        o.add("breakdown", breakdown);
        o.add("bot_notes", strings(score.botNotes()));
        return o;
    }

    public static JsonArray give(List<GiveEntry> entries) {
        var out = new JsonArray();
        entries.forEach(e -> out.add(entry(e)));
        return out;
    }

    public static JsonObject entry(GiveEntry entry) {
        var o = new JsonObject();
        o.addProperty("item", entry.item());
        o.addProperty("count", entry.count());
        if (!entry.enchantments().isEmpty()) {
            var ench = new JsonObject();
            for (Map.Entry<String, Integer> e : entry.enchantments().entrySet()) ench.addProperty(e.getKey(), e.getValue());
            o.add("enchantments", ench);
        }
        if (entry.potion() != null) o.addProperty("potion", entry.potion());
        return o;
    }

    /** A save-ready spec ({@code id}, name, description, items) for the validator. */
    public static JsonObject spec(String id, String name, String description, List<GiveEntry> items) {
        var o = new JsonObject();
        if (id != null) o.addProperty("id", id);
        o.addProperty("name", name);
        o.addProperty("description", description);
        o.add("items", give(items));
        return o;
    }

    static JsonElement nullable(String value) {
        return value == null ? JsonNull.INSTANCE : new com.google.gson.JsonPrimitive(value);
    }

    static JsonArray strings(Iterable<String> values) {
        var out = new JsonArray();
        values.forEach(out::add);
        return out;
    }
}
