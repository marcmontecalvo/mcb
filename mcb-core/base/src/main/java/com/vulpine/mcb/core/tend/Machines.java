package com.vulpine.mcb.core.tend;

import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

/**
 * The redstone machines of a drawing, and the order in which their parts go in so that none goes off while it is built: a
 * machine without power does nothing, so torches and blocks of redstone wait for all its other parts and for what its
 * pistons push, and observers, which see every change, for those. Levers are thrown at the very end anyway ({@link Dials}).
 */
public final class Machines {
    private static final Set<String> PARTS = Set.of("redstone_wire", "repeater", "comparator", "redstone_torch", "redstone_wall_torch",
        "observer", "piston", "sticky_piston", "lever", "dispenser", "dropper", "crafter", "note_block", "redstone_lamp",
        "daylight_detector", "tripwire", "redstone_block", "powered_rail", "detector_rail", "activator_rail", "hopper", "trapped_chest",
        "target", "iron_door", "iron_trapdoor", "tripwire_hook", "lectern");
    /** What gives power by itself as soon as it stands. */
    private static final Set<String> POWER = Set.of("redstone_torch", "redstone_wall_torch", "redstone_block");
    /** A piston pushes no more blocks than these. */
    private static final int PUSHES = 12;

    private static final class Machine {
        /** The cells the power waits for, and the power itself, which observers wait for too. */
        final List<Cell> rest = new ArrayList<>(), power = new ArrayList<>();
        /** One of them is still to be placed. */
        boolean restLeft, powerLeft;
    }

    private final List<Machine> machines = new ArrayList<>();
    private final Map<Cell, Machine> sources = new HashMap<>(), observers = new HashMap<>();
    private final Latches latches;

    public Machines(Map<Cell, String> plan, Latches latches) {
        this.latches = latches;
        for (List<Cell> group : of(plan)) {
            Machine machine = new Machine();
            for (Cell cell : group) {
                String state = plan.get(cell), name = bare(state);
                if (POWER.contains(name)) machine.power.add(cell);
                else if (!name.equals("observer")) machine.rest.add(cell);
                if (name.endsWith("piston")) machine.rest.addAll(pushed(plan, cell, state));
            }
            List<Cell> watching = group.stream().filter(c -> bare(plan.get(c)).equals("observer")).toList();
            if (machine.power.isEmpty() && watching.isEmpty()) continue;
            List<Cell> power = List.copyOf(machine.power);
            // what rests on the power itself, or on an observer, can only come after that
            Predicate<Cell> after = c -> {
                Cell on = holder(c, plan.get(c));
                return on != null && (power.contains(on) || watching.contains(on));
            };
            machine.rest.removeIf(after);
            machine.power.removeIf(after);
            machines.add(machine);
            power.forEach(c -> sources.put(c, machine));
            watching.forEach(c -> observers.put(c, machine));
        }
    }

    /** The parts of each machine: those within two blocks of each other belong together. In the order of the drawing. */
    public static List<List<Cell>> of(Map<Cell, String> plan) {
        Map<Cell, Boolean> parts = new LinkedHashMap<>();
        plan.forEach((cell, state) -> {
            if (part(state)) parts.put(cell, true);
        });
        List<List<Cell>> out = new ArrayList<>();
        while (!parts.isEmpty()) out.add(together(parts));
        return out;
    }

    private static boolean part(String state) {
        String name = bare(state);
        return PARTS.contains(name) || name.endsWith("_button") || name.endsWith("_pressure_plate") || name.endsWith("copper_bulb");
    }

    /** Takes the first part and all that hang together with it out of {@code parts}. */
    private static List<Cell> together(Map<Cell, Boolean> parts) {
        List<Cell> group = new ArrayList<>();
        Deque<Cell> next = new ArrayDeque<>();
        Cell first = parts.keySet().iterator().next();
        parts.remove(first);
        next.add(first);
        while (!next.isEmpty()) {
            Cell cell = next.poll();
            group.add(cell);
            for (int dx = -2; dx <= 2; dx++) for (int dy = -2; dy <= 2; dy++) for (int dz = -2; dz <= 2; dz++) {
                if (Math.abs(dx) + Math.abs(dy) + Math.abs(dz) > 2) continue;
                Cell near = cell.offset(dx, dy, dz);
                if (parts.remove(near) != null) next.add(near);
            }
        }
        return group;
    }

    /** The blocks in front of a piston, up to the first gap. */
    private static List<Cell> pushed(Map<Cell, String> plan, Cell piston, String state) {
        List<Cell> out = new ArrayList<>();
        int[] way = way(BlockState.property(state, "facing"));
        for (int i = 1; way != null && i <= PUSHES; i++) {
            Cell cell = piston.offset(way[0] * i, way[1] * i, way[2] * i);
            String there = plan.get(cell);
            if (there == null || BlockState.isAir(there)) break;
            if (!bare(there).equals("piston_head") && !part(there)) out.add(cell);
        }
        return out;
    }

    private static int[] way(String facing) {
        return switch (String.valueOf(facing)) {
            case "up" -> new int[] {0, 1, 0};
            case "down" -> new int[] {0, -1, 0};
            case "north" -> new int[] {0, 0, -1};
            case "south" -> new int[] {0, 0, 1};
            case "west" -> new int[] {-1, 0, 0};
            case "east" -> new int[] {1, 0, 0};
            default -> null;
        };
    }

    /** Nothing in the drawing has to wait. */
    public boolean none() {
        return machines.isEmpty();
    }

    /** The cells that may have to wait. */
    public Set<Cell> waiting() {
        Set<Cell> out = new HashSet<>(sources.keySet());
        out.addAll(observers.keySet());
        return out;
    }

    /** Looks what is still to be placed: {@link #early} goes by that until the next look. */
    public void look(Predicate<Cell> toPlace) {
        for (Machine machine : machines) {
            // a latch may be waiting for the power itself
            machine.restLeft = machine.rest.stream().anyMatch(c -> toPlace.test(c) && !latches.early(c));
            machine.powerLeft = machine.power.stream().anyMatch(toPlace);
        }
    }

    /** What belongs there would set off a machine that is not complete. */
    public boolean early(Cell cell) {
        Machine powered = sources.get(cell);
        if (powered != null) return powered.restLeft;
        Machine watched = observers.get(cell);
        return watched != null && (watched.restLeft || watched.powerLeft);
    }

    /** The block a part stands or hangs on; null for one that needs none. */
    private static Cell holder(Cell cell, String state) {
        String name = bare(state), face = String.valueOf(BlockState.property(state, "face"));
        if (name.equals("redstone_wall_torch") || name.equals("tripwire_hook") || face.equals("wall")) {
            int[] away = way(BlockState.property(state, "facing"));
            return away == null ? null : cell.offset(-away[0], -away[1], -away[2]);
        }
        if (face.equals("ceiling")) return cell.offset(0, 1, 0);
        boolean stands = face.equals("floor") || name.endsWith("rail") || name.endsWith("_pressure_plate") || name.equals("iron_door")
            || Set.of("redstone_wire", "repeater", "comparator", "redstone_torch").contains(name);
        return stands ? cell.offset(0, -1, 0) : null;
    }

    /** TNT goes in when all else is done, levers and all. */
    public static boolean tnt(String state) {
        return state != null && state.startsWith("minecraft:tnt");
    }

    /** Something hears the switch at {@code cell}: beside it, or beside the block it hangs on. Without that it is there for its looks. */
    public static boolean wired(Cell cell, Map<Cell, String> plan) {
        Cell on = holder(cell, plan.get(cell));
        List<Cell> powered = on == null ? List.of(cell) : List.of(cell, on);
        for (Cell from : powered) {
            for (int[] v : new int[][] {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}}) {
                Cell near = from.offset(v[0], v[1], v[2]);
                if (!powered.contains(near) && hears(plan.get(near))) return true;
                // a piston, dispenser or dropper also reacts to what would power the cell above it
                String below = plan.get(near.offset(0, -1, 0));
                if (below != null && (below.contains("piston[") || below.contains("dispenser[") || below.contains("dropper["))) return true;
            }
        }
        return false;
    }

    private static boolean hears(String state) {
        if (state == null) return false;
        String name = bare(state);
        if (name.equals("lever") || name.endsWith("_button") || name.endsWith("_pressure_plate") || name.equals("redstone_block")) return false;
        return part(state) || name.endsWith("door") || name.endsWith("_fence_gate") || name.endsWith("rail") || name.equals("tnt") || name.equals("bell");
    }

    private static String bare(String state) {
        String name = BlockState.name(state);
        return name.substring(name.indexOf(':') + 1);
    }
}
