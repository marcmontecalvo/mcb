package com.vulpine.mcb.core.item;

import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.Entity;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * An animal or a golem of a template. It is no item and stays in no place: {@code cell} is where it stood when the
 * schematic was saved, and it belongs in the pen, the room or the pool round it.
 *
 * @param item what is used on it once it is there: a sheep's dye, the bone or fish it is tamed with; null for nothing
 */
public record Animal(String type, Cell cell, String item) {
    /** How it gets about. */
    public enum Moves { WALKS, FLIES, SWIMS }

    public static final String SNOW_GOLEM = "minecraft:snow_golem", IRON_GOLEM = "minecraft:iron_golem", SHEEP = "minecraft:sheep", LEAD = "minecraft:lead";
    private static final String CARVED = "minecraft:carved_pumpkin", SNOW = "minecraft:snow_block", IRON = "minecraft:iron_block";
    private static final Set<String> FLIERS = Set.of("minecraft:allay", "minecraft:bee", "minecraft:happy_ghast", "minecraft:parrot");
    private static final Set<String> SWIMMERS = Set.of("minecraft:axolotl", "minecraft:cod", "minecraft:dolphin", "minecraft:glow_squid",
        "minecraft:nautilus", "minecraft:pufferfish", "minecraft:salmon", "minecraft:squid", "minecraft:tadpole", "minecraft:tropical_fish");
    /** Every one a player can lead home. Horses and wolves come along on a lead without being tamed first. */
    private static final Set<String> LED = Set.of("minecraft:bee", "minecraft:camel", "minecraft:cat", "minecraft:chicken", "minecraft:cow",
        "minecraft:donkey", "minecraft:fox", "minecraft:goat", "minecraft:horse", "minecraft:llama", "minecraft:mooshroom", "minecraft:mule",
        "minecraft:ocelot", "minecraft:pig", "minecraft:rabbit", "minecraft:sheep", "minecraft:wolf");
    private static final List<String> SEEDS = List.of("minecraft:wheat_seeds", "minecraft:beetroot_seeds", "minecraft:melon_seeds", "minecraft:pumpkin_seeds");
    private static final List<String> WHEAT = List.of("minecraft:wheat"), ROOTS = List.of("minecraft:carrot", "minecraft:potato", "minecraft:beetroot");
    /**
     * What it follows out of a hand and breeds on without being tamed. Checked against the game's own tags by the mod's
     * {@code AnimalFoodTest}.
     */
    private static final Map<String, List<String>> FEED = Map.of("minecraft:cow", WHEAT, "minecraft:mooshroom", WHEAT, "minecraft:sheep", WHEAT,
        "minecraft:goat", WHEAT, "minecraft:pig", ROOTS, "minecraft:chicken", SEEDS, "minecraft:rabbit", List.of("minecraft:carrot", "minecraft:dandelion"),
        "minecraft:bee", List.of("minecraft:dandelion", "minecraft:poppy", "minecraft:cornflower", "minecraft:oxeye_daisy", "minecraft:azure_bluet"));

    public Animal {
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(cell, "cell");
    }

    /** What a creative player hatches it from. */
    public String egg() {
        return type + "_spawn_egg";
    }

    public Moves moves() {
        return FLIERS.contains(type) ? Moves.FLIES : SWIMMERS.contains(type) ? Moves.SWIMS : Moves.WALKS;
    }

    /** It comes along on a lead. */
    public boolean led() {
        return LED.contains(type);
    }

    /** What it follows out of a hand, and what two of them breed on; empty for one that has to be tamed for it. */
    public List<String> feed() {
        return FEED.getOrDefault(type, List.of());
    }

    /** A survival player builds it from blocks. */
    public boolean built() {
        return type.equals(SNOW_GOLEM) || type.equals(IRON_GOLEM);
    }

    /**
     * The blocks a survival player builds it from, in the order they go down, the pumpkin last; empty for an animal. It is laid
     * out on the floor from {@code at} one way ({@code dx}, {@code dz}), which wakes it as well as standing up: of one that
     * stands nobody on the floor sees the top, where the pumpkin goes.
     */
    public Map<Cell, String> blocks(Cell at, int dx, int dz) {
        Cell middle = at.offset(dx, 0, dz), head = at.offset(2 * dx, 0, 2 * dz);
        // it looks at whoever puts it down from past the end
        String pumpkin = CARVED + "[facing=" + (dx > 0 ? "east" : dx < 0 ? "west" : dz > 0 ? "south" : "north") + "]";
        return switch (type) {
            case SNOW_GOLEM -> ordered(at, SNOW, middle, SNOW, head, pumpkin);
            case IRON_GOLEM -> ordered(at, IRON, middle, IRON, middle.offset(dz, 0, dx), IRON, middle.offset(-dz, 0, -dx), IRON, head, pumpkin);
            default -> Map.of();
        };
    }

    private static Map<Cell, String> ordered(Object... cellsAndStates) {
        Map<Cell, String> out = new java.util.LinkedHashMap<>();
        for (int i = 0; i < cellsAndStates.length; i += 2) out.put((Cell) cellsAndStates[i], (String) cellsAndStates[i + 1]);
        return java.util.Collections.unmodifiableMap(out);
    }

    /** This one is of the kind asked for, and what {@link #item} does to it has been done. */
    public boolean like(Entity e) {
        return e.type().equals(type) && !treat(e);
    }

    /** It is of the kind, but {@link #item} is still to be used on it. */
    public boolean treat(Entity e) {
        if (item == null || !e.type().equals(type)) return false;
        return item.endsWith("_dye") ? !e.has(item) : !e.has(Entity.TAMED);
    }
}
