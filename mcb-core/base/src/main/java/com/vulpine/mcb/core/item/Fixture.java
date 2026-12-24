package com.vulpine.mcb.core.item;

import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.function.ToIntFunction;

/**
 * Something a player puts up that is not a block: an item frame, a painting, an armor stand or a minecart, with what is
 * in it or on it. Its {@code type} is also the item it is put up from.
 *
 * @param cell    the cell it is in: a hanging one's is before the block it hangs on, a stand's stands on the block
 *                below, a minecart's holds the rail
 * @param facing  the side a frame or painting looks to, "down" and "up" too for a frame; null for the others
 * @param item    the key of the item in a frame; null when there is none
 * @param turns   how often the item in the frame was turned, 0 to 7
 * @param variant a painting's picture; null for the others
 * @param yaw     which way a stand looks, a multiple of 45: 0 south, 90 west
 * @param worn    a stand's armor by slot ({@code head}, {@code chest}, {@code legs}, {@code feet})
 * @param slots   what a minecart carries
 */
public record Fixture(String type, Cell cell, String facing, String item, int turns, String variant, int yaw,
                      Map<String, String> worn, List<SlotItem> slots) {
    public static final String STAND = "minecraft:armor_stand", PAINTING = "minecraft:painting";

    public Fixture {
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(cell, "cell");
        turns = Math.floorMod(turns, 8);
        yaw = Math.floorMod(yaw, 360);
        worn = java.util.Collections.unmodifiableMap(new TreeMap<>(worn));
        slots = List.copyOf(slots);
    }

    /** One with nothing in it or on it. */
    public Fixture bare() {
        return new Fixture(type, cell, facing, null, 0, variant, yaw, Map.of(), List.of());
    }

    /** The same in another cell. */
    public Fixture at(Cell other) {
        return new Fixture(type, other, facing, item, turns, variant, yaw, worn, slots);
    }

    public boolean frame() {
        return type.endsWith("item_frame");
    }

    public boolean cart() {
        return type.endsWith("minecart");
    }

    /**
     * The cell it is put up in, by clicking the block behind that: its own, or for a stand or a cart the one above when
     * a block is in its own (a rail, a slab, a pressure plate): it comes down onto that. The leaf of an open trapdoor at
     * the side of the cell leaves it {@code open}.
     */
    public Cell mount(boolean open) {
        return facing != null || open && !cart() ? cell : cell.offset(0, 1, 0);
    }

    /** The side of the block it is put up on. */
    public String side() {
        return facing == null ? "up" : facing;
    }

    /** The block it hangs on, stands on or rides on. */
    public Cell support() {
        if (cart()) return cell;
        return switch (facing == null ? "up" : facing) {
            case "north" -> cell.offset(0, 0, 1);
            case "south" -> cell.offset(0, 0, -1);
            case "west" -> cell.offset(1, 0, 0);
            case "east" -> cell.offset(-1, 0, 0);
            case "down" -> cell.offset(0, 1, 0);
            case "up" -> cell.offset(0, -1, 0);
            default -> throw new IllegalArgumentException("no side: " + facing);
        };
    }

    /** The items it takes to get from {@code now} (null: nothing there) to this. */
    public Map<String, Integer> cost(Fixture now) {
        Map<String, Integer> out = new TreeMap<>();
        if (now == null) out.put(type, 1);
        if (item != null && !holds(now)) out.merge(item, 1, Integer::sum);
        worn.forEach((slot, key) -> {
            if (!wears(now, slot, key)) out.merge(key, 1, Integer::sum);
        });
        for (SlotItem s : slots) if (now == null || !s.in(now.slots)) out.merge(s.key(), s.count(), Integer::sum);
        return out;
    }

    /**
     * What is there is all this asks for. A painting's picture does not count: whoever hangs one gets one of those that
     * fit, by chance ({@link #otherPicture}).
     */
    public boolean in(Fixture now) {
        return now != null && cost(now).isEmpty() && (item == null || turns == now.turns);
    }

    /** It hangs, but with another picture than the drawing has. */
    public boolean otherPicture(Fixture now) {
        return now != null && variant != null && !variant.equals(now.variant);
    }

    /**
     * As much of this as {@code stock} has the items for, at most {@code most} loads of items over what is there now;
     * null when the thing itself is not to be had. The same as {@link #bare} and more, so that a body puts it up at once
     * and what is missing goes in later.
     */
    public Fixture affordable(Fixture now, ToIntFunction<String> stock, int most) {
        Map<String, Integer> left = new TreeMap<>();
        if (now == null && !take(left, stock, type, 1)) return null;
        String frames = item == null || !holds(now) && !take(left, stock, item, 1) ? null : item;
        Map<String, String> armor = new TreeMap<>();
        worn.forEach((slot, key) -> {
            if (wears(now, slot, key) || take(left, stock, key, 1)) armor.put(slot, key);
        });
        List<SlotItem> load = new ArrayList<>();
        int fresh = 0;
        for (SlotItem s : slots) {
            boolean there = now != null && s.in(now.slots);
            if (!there && (fresh == most || !take(left, stock, s.key(), s.count()))) continue;
            if (!there) fresh++;
            load.add(s);
        }
        return new Fixture(type, cell, facing, frames, frames == null ? 0 : turns, variant, yaw, armor, load);
    }

    private static boolean take(Map<String, Integer> taken, ToIntFunction<String> stock, String key, int count) {
        int with = taken.getOrDefault(key, 0) + count;
        if (stock.applyAsInt(key) < with) return false;
        taken.put(key, with);
        return true;
    }

    private boolean holds(Fixture now) {
        return now != null && now.item != null && ItemKey.serves(now.item, item);
    }

    private static boolean wears(Fixture now, String slot, String key) {
        String on = now == null ? null : now.worn.get(slot);
        return on != null && ItemKey.serves(on, key);
    }
}
