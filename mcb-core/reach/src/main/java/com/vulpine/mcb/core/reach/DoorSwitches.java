package com.vulpine.mcb.core.reach;

import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Which buttons, levers and pressure plates open an iron door, traced back from the door: a switch beside it, one on a
 * block beside it, or one that feeds redstone dust that reaches it. Repeaters, torches and comparators are not followed:
 * what they make of a signal is a machine's business, and such a door stays a wall.
 */
public final class DoorSwitches {
    private static final String DOOR = "minecraft:iron_door", DUST = "minecraft:redstone_wire";
    /** How many cells of dust a signal goes along. */
    private static final int WIRE = 15;
    /** Full cubes that pass no power on. */
    private static final Set<String> INSULATORS = Set.of("minecraft:glowstone", "minecraft:sea_lantern", "minecraft:redstone_block",
        "minecraft:observer", "minecraft:beacon", "minecraft:piston", "minecraft:sticky_piston");

    private final ReachWorld world;
    private final Set<Cell> found = new LinkedHashSet<>();
    private final Map<Cell, Integer> wires = new HashMap<>();
    private final Deque<Cell> open = new ArrayDeque<>();

    private DoorSwitches(ReachWorld world) {
        this.world = world;
    }

    /** An iron door in a cell's state text that is shut. */
    public static boolean shut(String state) {
        return state != null && BlockState.name(state).equals(DOOR) && "false".equals(BlockState.property(state, "open"));
    }

    public static boolean ironDoor(String state) {
        return state != null && BlockState.name(state).equals(DOOR);
    }

    /** The lower half of the door that {@code cell} is part of. */
    public static Cell lower(ReachWorld world, Cell cell) {
        return "upper".equals(BlockState.property(world.state(cell), "half")) ? cell.offset(0, -1, 0) : cell;
    }

    /** The switches that open the iron door at {@code cell} (either half) and are not on already; empty when none does. */
    public static List<Cell> of(ReachWorld world, Cell cell) {
        DoorSwitches trace = new DoorSwitches(world);
        Cell low = lower(world, cell), high = low.offset(0, 1, 0);
        for (Cell half : List.of(low, high)) {
            for (Face face : Face.values()) {
                Cell from = face.step(half);
                if (!from.equals(low) && !from.equals(high)) trace.feeds(from, face.opposite());
            }
        }
        trace.follow();
        List<Cell> off = new ArrayList<>(trace.found);
        off.removeIf(c -> "true".equals(BlockState.property(world.state(c), "powered")));
        return off;
    }

    /** Of {@code switches}, one that a hand reaches from {@code eye}; null when there is none. */
    public static Cell inReach(ReachWorld world, List<Cell> switches, Vec eye) {
        ReachCheck check = new ReachCheck(world);
        for (Cell c : switches) if (!plate(world.state(c)) && check.useFrom(eye, c).ok()) return c;
        return null;
    }

    /** A body that stands in {@code feet} opens the door from there: with its hand, or by the plate it stands on. */
    public static boolean openedFrom(ReachWorld world, List<Cell> switches, Cell feet) {
        return switches.contains(feet) || inReach(world, switches, ReachCheck.eyeAt(feet)) != null;
    }

    /** What stands at {@code c} gives power to the cell on its {@code side}. */
    private void feeds(Cell c, Face side) {
        String state = world.state(c);
        if (state == null) return;
        if (isSwitch(state)) found.add(c);
        else if (points(state, side)) wire(c, 1);
        else if (conducts(state)) {
            hangingOn(c);
            for (Face face : Face.values()) {
                if (face != Face.DOWN && points(world.state(face.step(c)), face.opposite())) wire(face.step(c), 1);
            }
        }
    }

    /** The switches that hang on, or press down, the block at {@code c}. */
    private void hangingOn(Cell c) {
        for (Face face : Face.values()) {
            Cell at = face.step(c);
            String state = world.state(at);
            if (state != null && isSwitch(state) && c.equals(holder(at, state))) found.add(at);
        }
    }

    private void wire(Cell c, int length) {
        if (length > WIRE || wires.getOrDefault(c, WIRE + 1) <= length) return;
        wires.put(c, length);
        open.add(c);
    }

    private void follow() {
        while (!open.isEmpty()) {
            Cell c = open.poll();
            int next = wires.get(c) + 1;
            boolean lidded = conducts(world.state(c.offset(0, 1, 0)));
            for (Face face : Face.values()) {
                Cell at = face.step(c);
                String state = world.state(at);
                if (state == null) continue;
                if (isSwitch(state)) found.add(at);
                else if (conducts(state)) hangingOn(at);
                if (!face.horizontal()) continue;
                if (dust(state)) wire(at, next);
                Cell up = at.offset(0, 1, 0), down = at.offset(0, -1, 0);
                if (!lidded && dust(world.state(up))) wire(up, next);
                if (!conducts(state) && dust(world.state(down))) wire(down, next);
            }
        }
    }

    private static boolean dust(String state) {
        return state != null && BlockState.name(state).equals(DUST);
    }

    /** Dust gives power to the block under it, and to a side it runs to. */
    private static boolean points(String state, Face side) {
        if (!dust(state) || side == Face.UP) return false;
        return side == Face.DOWN || !"none".equals(BlockState.property(state, side.id()));
    }

    private boolean conducts(String state) {
        if (state == null || !world.blocks().fullCube(state)) return false;
        String name = BlockState.name(state);
        return !INSULATORS.contains(name) && !name.endsWith("glass") && !name.endsWith("_leaves");
    }

    private static boolean plate(String state) {
        return BlockState.name(state).endsWith("_pressure_plate");
    }

    private static boolean isSwitch(String state) {
        String name = BlockState.name(state);
        return name.equals("minecraft:lever") || name.endsWith("_button") || plate(state);
    }

    /** The block a switch sits on. */
    private static Cell holder(Cell c, String state) {
        if (plate(state)) return c.offset(0, -1, 0);
        String face = String.valueOf(BlockState.property(state, "face"));
        return switch (face) {
            case "floor" -> c.offset(0, -1, 0);
            case "ceiling" -> c.offset(0, 1, 0);
            default -> {
                Face facing = Face.of(BlockState.property(state, "facing"));
                yield facing == null ? null : facing.opposite().step(c);
            }
        };
    }
}
