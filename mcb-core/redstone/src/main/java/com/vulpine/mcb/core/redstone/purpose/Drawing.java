package com.vulpine.mcb.core.redstone.purpose;

import com.vulpine.mcb.core.item.CellData;
import com.vulpine.mcb.core.item.SlotItem;
import com.vulpine.mcb.core.reach.ShapeTable;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** A build's blocks and what is in them, read the way the game's redstone and hoppers do. */
final class Drawing {
    static final List<String> WAYS = List.of("up", "down", "north", "south", "west", "east");
    private static final Set<String> HOLDS = Set.of("chest", "trapped_chest", "barrel", "hopper", "dropper", "dispenser", "crafter", "furnace", "smoker",
            "blast_furnace", "composter", "brewing_stand");
    private static final Set<String> FURNACES = Set.of("furnace", "smoker", "blast_furnace");

    private final Map<Cell, String> plan;
    private final Map<Cell, CellData> data;

    Drawing(Map<Cell, String> plan, Map<Cell, CellData> data) {
        this.plan = plan;
        this.data = data;
    }

    String state(Cell c) {
        String state = plan.get(c);
        return state == null ? BlockState.AIR : state;
    }

    /** The block's name without its namespace and without the wax that keeps copper's color. */
    String name(Cell c) {
        return bare(state(c));
    }

    static String bare(String state) {
        String name = BlockState.name(state);
        return name.substring(name.indexOf(':') + 1).replace("waxed_", "");
    }

    String property(Cell c, String key) {
        return BlockState.property(state(c), key);
    }

    /** The cell on that side of it. */
    static Cell beside(Cell c, String way) {
        return switch (String.valueOf(way)) {
            case "up" -> c.offset(0, 1, 0);
            case "down" -> c.offset(0, -1, 0);
            case "north" -> c.offset(0, 0, -1);
            case "south" -> c.offset(0, 0, 1);
            case "west" -> c.offset(-1, 0, 0);
            case "east" -> c.offset(1, 0, 0);
            default -> c;
        };
    }

    /** The cell it faces. */
    Cell front(Cell c) {
        return beside(c, property(c, "facing"));
    }

    /** It has slots that a hopper fills or empties. */
    boolean holds(Cell c) {
        return holds(state(c));
    }

    static boolean holds(String state) {
        return HOLDS.contains(bare(state)) || bare(state).endsWith("shulker_box");
    }

    /** Somebody keeps things in it: a chest, barrel or shulker box. */
    boolean store(Cell c) {
        String name = name(c);
        return name.equals("chest") || name.equals("trapped_chest") || name.equals("barrel") || name.endsWith("shulker_box");
    }

    boolean furnace(Cell c) {
        return FURNACES.contains(name(c));
    }

    /** One cell for both halves of a double chest: the left one's. */
    Cell whole(Cell c) {
        if (!"right".equals(property(c, "type")) || !name(c).endsWith("chest")) return c;
        // the left half is on the counter-clockwise side as one looks at the front
        Cell other = switch (String.valueOf(property(c, "facing"))) {
            case "north" -> c.offset(-1, 0, 0);
            case "south" -> c.offset(1, 0, 0);
            case "west" -> c.offset(0, 0, 1);
            default -> c.offset(0, 0, -1);
        };
        return "left".equals(property(other, "type")) ? other : c;
    }

    List<SlotItem> slots(Cell c) {
        CellData in = data.get(c);
        return in == null ? List.of() : in.slots();
    }

    /** The cells of the whole block with slots: two for a double chest. */
    List<Cell> halves(Cell c) {
        for (String way : List.of("north", "south", "west", "east")) {
            Cell near = beside(c, way);
            if (name(near).endsWith("chest") && whole(near).equals(c)) return List.of(c, near);
        }
        return List.of(c);
    }

    /** The words on it, both sides, as one line; empty when it is no sign or says nothing. */
    String words(Cell c) {
        CellData in = data.get(c);
        if (in == null || in.sign() == null) return "";
        StringBuilder out = new StringBuilder();
        for (boolean front : new boolean[] {true, false}) {
            var side = in.sign().side(front);
            if (side != null) side.lines().forEach(line -> out.append(' ').append(line.strip()));
        }
        return out.toString().strip().replaceAll("\\s+", " ");
    }

    /** What a comparator reads: what is behind it, or behind the block there; null when that holds nothing. */
    Cell read(Cell comparator) {
        Cell behind = front(comparator);
        if (holds(behind)) return whole(behind);
        Cell further = beside(behind, property(comparator, "facing"));
        return open(state(behind)) || !holds(further) ? null : whole(further);
    }

    boolean wet(Cell c) {
        String name = name(c);
        return name.equals("water") || name.equals("bubble_column") || name.startsWith("kelp") || name.endsWith("seagrass") || "true".equals(property(c, "waterlogged"));
    }

    /** A body or an item gets through: nothing solid there, or a door that stands open. */
    static boolean open(String state) {
        if (state == null) return false;
        String name = BlockState.name(state);
        if (name.endsWith("door") || name.endsWith("_fence_gate")) return "true".equals(BlockState.property(state, "open"));
        return !name.equals("minecraft:lava") && ShapeTable.vanilla().collision(state).isEmpty();
    }
}
