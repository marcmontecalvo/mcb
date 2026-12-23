package com.vulpine.mcb.core.item;

import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;

/** How many slots the block that opens as a box has. */
public final class BoxSlots {
    public static final int SINGLE = 27;

    private BoxSlots() {}

    /** The slots of a chest, barrel or shulker box in this state (two chests joined open as one); 0 for anything else. */
    public static int of(String state) {
        if (state == null) return 0;
        var block = BlockState.parse(state);
        String name = block.name();
        if (name.equals("minecraft:chest") || name.equals("minecraft:trapped_chest")) {
            String type = block.property("type");
            return type == null || type.equals("single") ? SINGLE : 2 * SINGLE;
        }
        return name.equals("minecraft:barrel") || name.endsWith("shulker_box") ? SINGLE : 0;
    }

    /**
     * The slots of any block a hand puts items into (one half of a double chest counts its own); 0 for anything else.
     * A furnace's third slot is its output, which takes nothing.
     */
    public static int inside(String state) {
        if (of(state) > 0) return SINGLE;
        String name = state == null ? "" : BlockState.name(state).substring("minecraft:".length());
        return switch (name) {
            case "dispenser", "dropper", "crafter" -> 9;
            case "chiseled_bookshelf" -> 6;
            case "hopper", "brewing_stand" -> 5;
            case "furnace", "blast_furnace", "smoker" -> 3;
            case "lectern", "jukebox", "decorated_pot" -> 1;
            default -> name.endsWith("_shelf") ? 3 : 0;
        };
    }

    /**
     * Where the other half of the double chest at {@code cell} stands, when that half answers: the same
     * block, facing the same way, of the other type. A left half joins clockwise of its facing, a right half
     * counter-clockwise, as the game joins them.
     */
    public static Optional<Cell> otherHalf(Cell cell, Function<Cell, String> states) {
        String state = states.apply(cell);
        if (state == null || BoxSlots.of(state) != 2 * SINGLE) return Optional.empty();
        var block = BlockState.parse(state);
        String type = block.property("type");
        int[] step = step(block.property("facing"), type.equals("left"));
        if (step == null) return Optional.empty();
        Cell other = cell.offset(step[0], 0, step[1]);
        String there = states.apply(other);
        if (there == null) return Optional.empty();
        var half = BlockState.parse(there);
        boolean partner = half.name().equals(block.name())
            && Objects.equals(half.property("facing"), block.property("facing"))
            && Objects.equals(half.property("type"), type.equals("left") ? "right" : "left");
        return partner ? Optional.of(other) : Optional.empty();
    }

    /** The (dx, dz) a quarter turn from {@code facing}, clockwise or not; null for no horizontal facing. */
    private static int[] step(String facing, boolean clockwise) {
        if (facing == null) return null;
        int[] ahead = switch (facing) {
            case "north" -> new int[] {0, -1};
            case "south" -> new int[] {0, 1};
            case "east" -> new int[] {1, 0};
            case "west" -> new int[] {-1, 0};
            default -> null;
        };
        if (ahead == null) return null;
        return clockwise ? new int[] {-ahead[1], ahead[0]} : new int[] {ahead[1], -ahead[0]};
    }
}
