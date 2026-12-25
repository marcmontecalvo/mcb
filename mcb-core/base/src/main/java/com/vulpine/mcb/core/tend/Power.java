package com.vulpine.mcb.core.tend;

import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldView;
import java.util.Set;
import java.util.function.Predicate;

/** Whether redstone power reaches a cell as the world stands: from what is beside it, or through a solid block beside it. */
public final class Power {
    /** Full blocks that pass no power on. */
    private static final Set<String> INSULATORS = Set.of("minecraft:glass", "minecraft:tinted_glass", "minecraft:glowstone", "minecraft:sea_lantern",
        "minecraft:observer", "minecraft:redstone_block", "minecraft:piston", "minecraft:sticky_piston", "minecraft:tnt", "minecraft:ice",
        "minecraft:beacon", "minecraft:hopper");
    private static final int[][] WAYS = {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}};

    private Power() {
    }

    /** What would go off or start with power would do so at {@code cell}. */
    public static boolean reaches(Cell cell, WorldView world, Predicate<String> fullCube) {
        for (int[] way : WAYS) {
            Cell near = cell.offset(way[0], way[1], way[2]);
            String state = world.state(near);
            if (state == null) continue;
            if (gives(near, state, cell)) return true;
            if (!conducts(state, fullCube)) continue;
            for (int[] on : WAYS) {
                Cell from = near.offset(on[0], on[1], on[2]);
                String behind = world.state(from);
                if (behind != null && !from.equals(cell) && charges(from, behind, near)) return true;
            }
        }
        return false;
    }

    /** A solid block that passes on the power it gets. */
    public static boolean conducts(String state, Predicate<String> fullCube) {
        if (state == null || !fullCube.test(state)) return false;
        String name = BlockState.name(state);
        return !INSULATORS.contains(name) && !name.endsWith("glass") && !name.endsWith("_leaves");
    }

    /** The part at {@code from} gives power to the cell beside it. */
    private static boolean gives(Cell from, String state, Cell to) {
        String name = BlockState.name(state);
        if (name.equals("minecraft:redstone_block")) return true;
        if (name.endsWith("redstone_torch") || name.endsWith("redstone_wall_torch")) return is(state, "lit") && !to.equals(holder(from, state));
        if (held(name) || name.equals("minecraft:detector_rail") || name.equals("minecraft:tripwire_hook")) return is(state, "powered") || level(state) > 0;
        if (name.equals("minecraft:daylight_detector") || name.equals("minecraft:target")) return level(state) > 0;
        return runs(from, state, to);
    }

    /** The part at {@code from} gives power to the block beside it, which passes it on. */
    private static boolean charges(Cell from, String state, Cell block) {
        String name = BlockState.name(state);
        if (name.endsWith("redstone_torch") || name.endsWith("redstone_wall_torch")) return is(state, "lit") && block.equals(from.offset(0, 1, 0));
        if (held(name)) return (is(state, "powered") || level(state) > 0) && block.equals(holder(from, state));
        return runs(from, state, block);
    }

    /** Dust, repeaters, comparators and observers give power one way only. */
    private static boolean runs(Cell from, String state, Cell to) {
        String name = BlockState.name(state);
        if (name.equals("minecraft:redstone_wire")) {
            if (level(state) == 0 || to.y() > from.y()) return false;
            return to.y() < from.y() || !"none".equals(BlockState.property(state, side(from, to)));
        }
        boolean oneWay = name.equals("minecraft:repeater") || name.equals("minecraft:comparator") || name.equals("minecraft:observer");
        return oneWay && is(state, "powered") && side(to, from).equals(BlockState.property(state, "facing"));
    }

    private static boolean held(String name) {
        return name.equals("minecraft:lever") || name.endsWith("_button") || name.endsWith("_pressure_plate");
    }

    /** The block that a torch or switch sits on. */
    private static Cell holder(Cell cell, String state) {
        String face = BlockState.property(state, "face"), facing = BlockState.property(state, "facing");
        if ("ceiling".equals(face)) return cell.offset(0, 1, 0);
        if ("floor".equals(face) || facing == null) return cell.offset(0, -1, 0);
        return switch (facing) {
            case "north" -> cell.offset(0, 0, 1);
            case "south" -> cell.offset(0, 0, -1);
            case "west" -> cell.offset(1, 0, 0);
            default -> cell.offset(-1, 0, 0);
        };
    }

    /** The way from one cell to the one beside it. */
    private static String side(Cell from, Cell to) {
        if (to.y() != from.y()) return to.y() > from.y() ? "up" : "down";
        if (to.x() != from.x()) return to.x() > from.x() ? "east" : "west";
        return to.z() > from.z() ? "south" : "north";
    }

    private static boolean is(String state, String property) {
        return "true".equals(BlockState.property(state, property));
    }

    private static int level(String state) {
        String power = BlockState.property(state, "power");
        return power == null ? 0 : Integer.parseInt(power);
    }
}
