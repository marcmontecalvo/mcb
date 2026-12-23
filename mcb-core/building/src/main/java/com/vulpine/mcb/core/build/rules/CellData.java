package com.vulpine.mcb.core.build.rules;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.UnaryOperator;

/**
 * What a template cell holds, says or shows beyond its state (the build file's {@code data}).
 *
 * @param slots what goes into it, by slot; empty for nothing
 * @param item  the exact item the block is placed from (a patterned banner, a pot with sherds), or null for a plain one
 * @param sign  what is written on it, or null
 */
public record CellData(List<Slot> slots, String item, Sign sign) {
    /** {@code count} of the item {@code key} (see {@link com.vulpine.mcb.core.item.ItemKey}) in one slot. */
    public record Slot(int slot, String key, int count) {}

    /** One side of a sign: four lines, a dye color, and whether it glows. */
    public record Side(List<String> lines, String color, boolean glow) {
        public Side {
            lines = List.copyOf(lines);
        }
    }

    /** Both sides of a sign, null for a blank one, and whether it is waxed. */
    public record Sign(Side front, Side back, boolean waxed) {}

    public CellData {
        slots = List.copyOf(slots);
    }

    /** The dyes, ink and wax the sign takes. */
    public Map<String, Integer> signCost() {
        Map<String, Integer> out = new TreeMap<>();
        if (sign == null) return out;
        for (Side side : new Side[] {sign.front(), sign.back()}) {
            if (side == null) continue;
            if (!side.color().equals("black")) out.merge("minecraft:" + side.color() + "_dye", 1, Integer::sum);
            if (side.glow()) out.merge("minecraft:glow_ink_sac", 1, Integer::sum);
        }
        if (sign.waxed()) out.put("minecraft:honeycomb", 1);
        return out;
    }

    /** The same with every item key passed through {@code name}. */
    CellData named(UnaryOperator<String> name) {
        return new CellData(slots.stream().map(s -> new Slot(s.slot(), name.apply(s.key()), s.count())).toList(),
            item == null ? null : name.apply(item), sign);
    }

    /** One row of the build file's {@code data}; {@code items} is its list of item keys. */
    static CellData parse(JsonObject row, List<String> items) {
        List<Slot> slots = new ArrayList<>();
        if (row.has("slots")) {
            for (JsonElement e : row.getAsJsonArray("slots")) {
                JsonArray s = e.getAsJsonArray();
                slots.add(new Slot(s.get(0).getAsInt(), items.get(s.get(1).getAsInt()), s.get(2).getAsInt()));
            }
        }
        String item = row.has("item") ? items.get(row.get("item").getAsInt()) : null;
        Sign sign = null;
        if (row.has("sign")) {
            JsonObject s = row.getAsJsonObject("sign");
            sign = new Sign(side(s, "front"), side(s, "back"), s.has("waxed") && s.get("waxed").getAsBoolean());
        }
        return new CellData(slots, item, sign);
    }

    private static Side side(JsonObject sign, String name) {
        if (!sign.has(name)) return null;
        JsonObject s = sign.getAsJsonObject(name);
        List<String> lines = new ArrayList<>();
        s.getAsJsonArray("lines").forEach(l -> lines.add(l.getAsString()));
        return new Side(lines, s.get("color").getAsString(), s.get("glow").getAsBoolean());
    }
}
