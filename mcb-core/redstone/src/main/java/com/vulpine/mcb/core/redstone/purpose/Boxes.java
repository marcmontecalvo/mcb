package com.vulpine.mcb.core.redstone.purpose;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.vulpine.mcb.core.item.BoxSlots;
import com.vulpine.mcb.core.item.ItemKey;

/** Shulker boxes and potions as items: what is in one is part of its {@link ItemKey}. */
final class Boxes {
    static final String EMPTY = "minecraft:shulker_box", POTION = "minecraft:potion";
    private static final String INSIDE = "minecraft:container", BREWED = "minecraft:potion_contents", WATER = "minecraft:water";

    private Boxes() {
    }

    static boolean box(String key) {
        return ItemKey.id(key).endsWith("shulker_box");
    }

    /** A box with {@code count} of an item in its first slot, named as the game names it. */
    static String holding(String item, int count) {
        JsonObject what = new JsonObject(), slot = new JsonObject(), data = new JsonObject();
        what.addProperty("count", count);
        what.addProperty("id", item);
        slot.add("item", what);
        slot.addProperty("slot", 0);
        JsonArray slots = new JsonArray();
        slots.add(slot);
        data.add(INSIDE, slots);
        return EMPTY + data;
    }

    /** How many of its slots hold something. */
    static int filled(String key) {
        JsonObject data = data(key);
        return data.has(INSIDE) ? data.getAsJsonArray(INSIDE).size() : 0;
    }

    static boolean full(String key) {
        return box(key) && filled(key) == BoxSlots.SINGLE;
    }

    static String bottle(String potion) {
        JsonObject what = new JsonObject(), data = new JsonObject();
        what.addProperty("potion", potion);
        data.add(BREWED, what);
        return POTION + data;
    }

    static String water() {
        return bottle(WATER);
    }

    /** What was brewed in it; empty for anything but a potion. */
    static String potion(String key) {
        JsonObject data = data(key);
        if (!ItemKey.id(key).endsWith("potion") || !data.has(BREWED)) return "";
        // the game writes one that is nothing but its kind as a word alone
        if (data.get(BREWED).isJsonPrimitive()) return data.get(BREWED).getAsString();
        JsonObject what = data.getAsJsonObject(BREWED);
        return what.has("potion") ? what.get("potion").getAsString() : "";
    }

    /** A potion that somebody brewed: no bottle of water. */
    static boolean brewed(String key) {
        return !potion(key).isEmpty() && !potion(key).equals(WATER);
    }

    /** An item as one says it, with what makes this one different from others of its kind. */
    static String said(String key) {
        String name = Proof.said(key), potion = potion(key);
        if (box(key)) return filled(key) == 0 ? "empty " + name : name + " with " + filled(key) + " of its " + BoxSlots.SINGLE + " slots filled";
        return potion.isEmpty() ? name : name + " of " + Proof.said(potion);
    }

    private static JsonObject data(String key) {
        String data = ItemKey.data(key);
        return data.isEmpty() ? new JsonObject() : JsonParser.parseString(data).getAsJsonObject();
    }
}
