package com.vulpine.mcb.core.item;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.vulpine.mcb.core.body.Inventory;
import java.util.Map;
import java.util.TreeMap;

/** What is in a shulker box that is carried as an item: its {@link ItemKey} lists it, as the box's tooltip does for a player. */
public final class BoxedItems {
    private static final String CONTAINER = "minecraft:container", COMPONENTS = "components", FILLED = '"' + CONTAINER + "\":";

    private BoxedItems() {}

    /** A shulker box with something in it. */
    public static boolean filled(Inventory.Stack stack) {
        String data = stack.variant(); // looked at every tick: not parsed
        return stack.item().endsWith("shulker_box") && data.contains(FILLED) && !data.contains(FILLED + "[]");
    }

    /** The items in the box a key names, by their own keys; empty for a box with nothing in it, or anything else. */
    public static Map<String, Integer> in(String key) {
        Map<String, Integer> out = new TreeMap<>();
        if (!ItemKey.exact(key)) return out;
        JsonElement slots = JsonParser.parseString(ItemKey.data(key)).getAsJsonObject().get(CONTAINER);
        if (slots == null || !slots.isJsonArray()) return out;
        for (JsonElement slot : slots.getAsJsonArray()) {
            JsonObject item = slot.getAsJsonObject().getAsJsonObject("item");
            String data = item.has(COMPONENTS) && !item.getAsJsonObject(COMPONENTS).isEmpty() ? item.get(COMPONENTS).toString() : "";
            out.merge(item.get("id").getAsString() + data, item.has("count") ? item.get("count").getAsInt() : 1, Integer::sum);
        }
        return out;
    }

    /** The key of a box ({@code box}: its item id) with these plain items in it, a stack to a slot. */
    public static String key(String box, Map<String, Integer> items, ItemFacts facts) {
        JsonArray slots = new JsonArray();
        for (Map.Entry<String, Integer> e : new TreeMap<>(items).entrySet()) {
            for (int left = e.getValue(); left > 0; left -= facts.stackSize(e.getKey())) {
                JsonObject item = new JsonObject();
                item.addProperty("count", Math.min(left, facts.stackSize(e.getKey())));
                item.addProperty("id", e.getKey());
                JsonObject slot = new JsonObject();
                slot.add("item", item);
                slot.addProperty("slot", slots.size());
                slots.add(slot);
            }
        }
        if (slots.size() > BoxSlots.SINGLE) throw new IllegalArgumentException(slots.size() + " stacks in one box");
        JsonObject data = new JsonObject();
        data.add(CONTAINER, slots);
        return box + data;
    }
}
