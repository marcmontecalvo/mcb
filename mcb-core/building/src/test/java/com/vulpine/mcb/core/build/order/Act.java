package com.vulpine.mcb.core.build.order;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.vulpine.mcb.core.world.Cell;
import java.util.LinkedHashMap;
import java.util.Map;

/** The actions of Python's next_actions, in the golden files' JSON shape. */
sealed interface Act {
    Cell pos();

    JsonObject json();

    record Break(Cell pos) implements Act {
        public JsonObject json() {
            JsonObject o = head("Break", pos);
            return o;
        }
    }

    record Use(Cell pos, String item) implements Act {
        public JsonObject json() {
            JsonObject o = head("Use", pos);
            o.add("item", item == null ? JsonNull.INSTANCE : new com.google.gson.JsonPrimitive(item));
            return o;
        }
    }

    record Place(Cell pos, String state, String item, int count) implements Act {
        public JsonObject json() {
            JsonObject o = head("Place", pos);
            o.addProperty("state", state);
            o.addProperty("item", item);
            o.addProperty("count", count);
            return o;
        }
    }

    record Scaffold(Cell pos, String item) implements Act {
        public JsonObject json() {
            JsonObject o = head("Scaffold", pos);
            o.addProperty("item", item);
            return o;
        }
    }

    record Need(LinkedHashMap<String, Integer> items, boolean scaffold) implements Act {
        public Cell pos() {
            return null;
        }

        public JsonObject json() {
            JsonObject o = new JsonObject();
            o.addProperty("type", "NeedMaterials");
            JsonObject items = new JsonObject();
            for (Map.Entry<String, Integer> e : this.items.entrySet()) items.addProperty(e.getKey(), e.getValue());
            o.add("items", items);
            o.addProperty("scaffold", scaffold);
            return o;
        }
    }

    static JsonArray pos(Cell c) {
        JsonArray a = new JsonArray();
        a.add(c.x());
        a.add(c.y());
        a.add(c.z());
        return a;
    }

    private static JsonObject head(String type, Cell pos) {
        JsonObject o = new JsonObject();
        o.addProperty("type", type);
        o.add("pos", pos(pos));
        return o;
    }

    /** Gson compares objects as maps; NeedMaterials item order is Python's Counter order, so check it too. */
    static String keyOrder(JsonElement e) {
        if (!e.isJsonObject() || !e.getAsJsonObject().has("items")) return "";
        return String.join(",", e.getAsJsonObject().getAsJsonObject("items").keySet());
    }
}
