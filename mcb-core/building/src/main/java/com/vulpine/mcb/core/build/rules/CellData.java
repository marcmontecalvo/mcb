package com.vulpine.mcb.core.build.rules;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.vulpine.mcb.core.item.SignText;
import com.vulpine.mcb.core.item.SlotItem;
import java.util.ArrayList;
import java.util.List;
import java.util.function.UnaryOperator;

/**
 * What a template cell holds, says or shows beyond its state (the build file's {@code data}).
 *
 * @param slots what goes into it, by slot; empty for nothing
 * @param item  the exact item the block is placed from (a patterned banner, a pot with sherds), or null for a plain one
 * @param sign  what is written on it, or null
 */
public record CellData(List<SlotItem> slots, String item, SignText sign) {
    public CellData {
        slots = List.copyOf(slots);
    }

    /** The same with every item key passed through {@code name}. */
    CellData named(UnaryOperator<String> name) {
        return new CellData(slots.stream().map(s -> new SlotItem(s.slot(), name.apply(s.key()), s.count())).toList(),
            item == null ? null : name.apply(item), sign);
    }

    /** One row of the build file's {@code data}; {@code items} is its list of item keys. */
    static CellData parse(JsonObject row, List<String> items) {
        List<SlotItem> slots = new ArrayList<>();
        if (row.has("slots")) {
            for (JsonElement e : row.getAsJsonArray("slots")) {
                JsonArray s = e.getAsJsonArray();
                slots.add(new SlotItem(s.get(0).getAsInt(), items.get(s.get(1).getAsInt()), s.get(2).getAsInt()));
            }
        }
        String item = row.has("item") ? items.get(row.get("item").getAsInt()) : null;
        return new CellData(slots, item, row.has("sign") ? sign(row.getAsJsonObject("sign")) : null);
    }

    /**
     * What a sign says: {@code front} and {@code back} with {@code lines}, {@code color} and {@code glow}, and
     * {@code waxed}; a side left out is null. The body's {@code write} op reads and answers in the same form.
     */
    public static SignText sign(JsonObject s) {
        return new SignText(side(s, "front"), side(s, "back"), s.has("waxed") && s.get("waxed").getAsBoolean());
    }

    private static SignText.Side side(JsonObject sign, String name) {
        if (!sign.has(name)) return null;
        JsonObject s = sign.getAsJsonObject(name);
        List<String> lines = new ArrayList<>();
        s.getAsJsonArray("lines").forEach(l -> lines.add(l.getAsString()));
        return new SignText.Side(lines, s.get("color").getAsString(), s.get("glow").getAsBoolean());
    }
}
