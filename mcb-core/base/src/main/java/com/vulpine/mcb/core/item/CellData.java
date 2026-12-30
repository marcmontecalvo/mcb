package com.vulpine.mcb.core.item;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.vulpine.mcb.core.world.Cell;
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
 * @param fixtures what hangs, stands or rides in the cell beside its block
 * @param animals who stood in the cell: they walk about
 * @param spawns which mobs the spawner there makes, such as {@code minecraft:zombie}; null for any other block, and where nobody knows
 */
public record CellData(List<SlotItem> slots, String item, SignText sign, List<Fixture> fixtures, List<Animal> animals, String spawns) {
    public CellData {
        slots = List.copyOf(slots);
        fixtures = List.copyOf(fixtures);
        animals = List.copyOf(animals);
    }

    /** Of no spawner. */
    public CellData(List<SlotItem> slots, String item, SignText sign, List<Fixture> fixtures, List<Animal> animals) {
        this(slots, item, sign, fixtures, animals, null);
    }

    /** With no animals. */
    public CellData(List<SlotItem> slots, String item, SignText sign, List<Fixture> fixtures) {
        this(slots, item, sign, fixtures, List.of());
    }

    /** With nothing hung or stood there. */
    public CellData(List<SlotItem> slots, String item, SignText sign) {
        this(slots, item, sign, List.of());
    }

    /** The same with one more fixture in the cell; {@code data} may be null. */
    public static CellData with(CellData data, Fixture more) {
        if (data == null) return new CellData(List.of(), null, null, List.of(more));
        List<Fixture> all = new ArrayList<>(data.fixtures);
        all.add(more);
        return new CellData(data.slots, data.item, data.sign, all, data.animals, data.spawns);
    }

    /** The same with one more animal in the cell; {@code data} may be null. */
    public static CellData with(CellData data, Animal more) {
        if (data == null) return new CellData(List.of(), null, null, List.of(), List.of(more));
        List<Animal> all = new ArrayList<>(data.animals);
        all.add(more);
        return new CellData(data.slots, data.item, data.sign, data.fixtures, all, data.spawns);
    }

    /** The same with every item key passed through {@code name}. */
    public CellData named(UnaryOperator<String> name) {
        return new CellData(named(slots, name), item == null ? null : name.apply(item), sign, fixtures.stream().map(f -> named(f, name)).toList(),
            animals, spawns);
    }

    private static List<SlotItem> named(List<SlotItem> slots, UnaryOperator<String> name) {
        return slots.stream().map(s -> new SlotItem(s.slot(), name.apply(s.key()), s.count())).toList();
    }

    private static Fixture named(Fixture f, UnaryOperator<String> name) {
        Map<String, String> worn = new TreeMap<>();
        f.worn().forEach((slot, key) -> worn.put(slot, name.apply(key)));
        return new Fixture(f.type(), f.cell(), f.facing(), f.item() == null ? null : name.apply(f.item()), f.turns(), f.variant(), f.yaw(),
            worn, named(f.slots(), name));
    }

    /** A row of the build file's {@code entities} is an animal or a golem, not a thing. */
    public static boolean alive(JsonObject row) {
        return row.has("alive") && row.get("alive").getAsBoolean();
    }

    /** One such row, in the cell as the file has it. */
    public static Animal animal(JsonObject row, Cell cell, List<String> items) {
        return new Animal(row.get("type").getAsString(), cell, row.has("item") ? items.get(row.get("item").getAsInt()) : null);
    }

    /** One of the other rows of the build file's {@code entities}, in the cell and turned as the file has it. */
    public static Fixture fixture(JsonObject row, Cell cell, List<String> items) {
        Map<String, String> worn = new TreeMap<>();
        if (row.has("worn")) row.getAsJsonObject("worn").entrySet().forEach(e -> worn.put(e.getKey(), items.get(e.getValue().getAsInt())));
        return new Fixture(row.get("type").getAsString(), cell, row.has("facing") ? row.get("facing").getAsString() : null,
            row.has("item") ? items.get(row.get("item").getAsInt()) : null, row.has("turns") ? row.get("turns").getAsInt() : 0,
            row.has("variant") ? row.get("variant").getAsString() : null, row.has("yaw") ? row.get("yaw").getAsInt() : 0, worn, slots(row, items));
    }

    /** One row of the build file's {@code data}; {@code items} is its list of item keys. */
    public static CellData parse(JsonObject row, List<String> items) {
        String item = row.has("item") ? items.get(row.get("item").getAsInt()) : null;
        return new CellData(slots(row, items), item, row.has("sign") ? sign(row.getAsJsonObject("sign")) : null, List.of(), List.of(),
            row.has("spawns") ? row.get("spawns").getAsString() : null);
    }

    private static List<SlotItem> slots(JsonObject row, List<String> items) {
        List<SlotItem> slots = new ArrayList<>();
        if (row.has("slots")) {
            for (JsonElement e : row.getAsJsonArray("slots")) {
                JsonArray s = e.getAsJsonArray();
                slots.add(new SlotItem(s.get(0).getAsInt(), items.get(s.get(1).getAsInt()), s.get(2).getAsInt()));
            }
        }
        return slots;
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
