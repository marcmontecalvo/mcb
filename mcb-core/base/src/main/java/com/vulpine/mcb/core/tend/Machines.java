package com.vulpine.mcb.core.tend;

import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

/**
 * The redstone machines of a drawing, and the order in which their parts go in so that none goes off while it is built: a
 * machine without power does nothing, so torches and blocks of redstone wait for all its other parts and for what its
 * pistons take along ({@link Strokes}), and observers, which see every change, for those. An observer that looks into water is
 * mostly the wall that holds it in, so it cannot come after it: there what hears the observer waits until the water is in and
 * at rest. Levers are thrown at the very end anyway ({@link Dials}).
 */
public final class Machines {
    private static final Set<String> PARTS = Set.of("redstone_wire", "repeater", "comparator", "redstone_torch", "redstone_wall_torch",
        "observer", "piston", "sticky_piston", "lever", "dispenser", "dropper", "crafter", "note_block", "redstone_lamp",
        "daylight_detector", "tripwire", "redstone_block", "powered_rail", "detector_rail", "activator_rail", "hopper", "trapped_chest",
        "target", "iron_door", "iron_trapdoor", "tripwire_hook", "lectern");
    /** What gives power by itself as soon as it stands. */
    private static final Set<String> POWER = Set.of("redstone_torch", "redstone_wall_torch", "redstone_block");

    /** What runs in water, or in lava, comes this far from where it is poured. */
    private static final int RUNS = 8;
    /** Ticks after the last of the water until it has run all the way and the observer's pulse is over. */
    static final int SETTLE = 60;
    private static final int[][] NEXT_TO = {{1, 0, 0}, {-1, 0, 0}, {0, 0, 1}, {0, 0, -1}, {0, 1, 0}, {0, -1, 0}};

    /** What an observer that looks into water sets off, and what has to be poured or planted before that. */
    private static final class Pool {
        final Set<Cell> feeds;
        /** One of them is still to come, and what hears the observer has to wait. */
        boolean left, open;
        /** When one of them was last still to come. */
        long since = Long.MIN_VALUE / 2;

        Pool(Set<Cell> feeds) {
            this.feeds = feeds;
        }
    }

    private static final class Machine {
        /** What goes in first, with all that the pistons move but the power and the observers among it. */
        final Set<Cell> rest = new LinkedHashSet<>();
        /** Power and observers that pistons move: the cell of one that is not in would be taken once the piston has moved. */
        final Set<Cell> carried = new LinkedHashSet<>();
        /** All power: the rest of it waits for both, and the other observers for all three. */
        final Set<Cell> power = new LinkedHashSet<>();
        /** Its hoppers that stop it when they are full ({@link #gauges}): empty, they would let it run while it is built. */
        final Set<Cell> gauges = new LinkedHashSet<>();
        /** One of them is still to be placed. */
        boolean restLeft, carriedLeft, powerLeft;
    }

    private final List<Machine> machines = new ArrayList<>();
    private final Map<Cell, Machine> sources = new HashMap<>(), observers = new HashMap<>();
    /** What takes things out of a hopper that points at it; a furnace takes no more than one slot of fuel from the side. */
    private static final Set<String> TAKES = Set.of("hopper", "chest", "trapped_chest", "barrel", "dropper", "dispenser", "crafter", "brewing_stand", "composter");
    private static final Set<String> BURNS = Set.of("furnace", "blast_furnace", "smoker");

    /** What hears an observer that looks into water, with that water. */
    private final Map<Cell, List<Pool>> hearers = new HashMap<>();
    private final Latches latches;

    public Machines(Map<Cell, String> plan, Latches latches) {
        this.latches = latches;
        Strokes strokes = new Strokes(plan);
        Set<Cell> gauges = gauges(plan);
        for (List<Cell> group : of(plan)) {
            Machine machine = new Machine();
            for (Cell cell : group) {
                if (gauges.contains(cell)) machine.gauges.add(cell);
                String state = plan.get(cell), name = bare(state);
                if (POWER.contains(name)) machine.power.add(cell);
                else if (!name.equals("observer")) machine.rest.add(cell);
                if (name.endsWith("piston")) machine.rest.addAll(strokes.carried(cell));
            }
            List<Cell> watching = new ArrayList<>(group.stream().filter(c -> bare(plan.get(c)).equals("observer")).toList());
            watching.removeIf(c -> !machine.rest.contains(c) && looksIntoWater(c, plan));
            if (machine.power.isEmpty() && watching.isEmpty()) continue;
            machine.rest.stream().filter(c -> machine.power.contains(c) || bare(plan.get(c)).equals("observer")).forEach(machine.carried::add);
            machine.rest.removeAll(machine.carried);
            List<Cell> power = List.copyOf(machine.power);
            // what rests on the power itself, or on an observer, can only come after that
            Predicate<Cell> after = c -> {
                for (Cell on = holder(c, plan.get(c)); on != null; on = plan.containsKey(on) ? holder(on, plan.get(on)) : null) {
                    if (power.contains(on) || watching.contains(on)) return true;
                }
                return false;
            };
            machine.rest.removeIf(after);
            machine.power.removeIf(after);
            machine.carried.removeIf(after);
            machines.add(machine);
            power.forEach(c -> sources.put(c, machine));
            watching.forEach(c -> observers.put(c, machine));
        }
    }

    /** Whether it does; what hears it then waits for that water. False where that would hold the water up. */
    private boolean looksIntoWater(Cell observer, Map<Cell, String> plan) {
        int[] way = way(BlockState.property(plan.get(observer), "facing"));
        if (way == null) return false;
        Cell seen = observer.offset(way[0], way[1], way[2]), behind = observer.offset(-way[0], -way[1], -way[2]);
        Set<Cell> feeds = feeds(seen, plan);
        if (feeds.isEmpty()) return false;
        List<Cell> hear = new ArrayList<>();
        if (hears(plan.get(behind))) hear.add(behind);
        else if (plan.containsKey(behind) && !BlockState.isAir(plan.get(behind))) {
            for (int[] v : NEXT_TO) {
                Cell near = behind.offset(v[0], v[1], v[2]);
                if (!near.equals(observer) && hears(plan.get(near))) hear.add(near);
            }
        }
        // what holds that water in can only come first
        if (hear.stream().anyMatch(c -> bare(plan.get(c)).equals("observer") || beside(c, feeds))) return false;
        Pool pool = new Pool(feeds);
        hear.forEach(c -> hearers.computeIfAbsent(c, k -> new ArrayList<>()).add(pool));
        return true;
    }

    /** The cell holds in what stands in one of {@code water}: that is beside it, or on it. */
    private static boolean beside(Cell cell, Set<Cell> water) {
        for (int[] v : NEXT_TO) if (v[1] >= 0 && water.contains(cell.offset(v[0], v[1], v[2]))) return true;
        return false;
    }

    /** What has to be poured or planted for the water in a cell to be as drawn: that cell itself, or where its water comes from. */
    private static Set<Cell> feeds(Cell seen, Map<Cell, String> plan) {
        if (!wet(plan.get(seen))) return Set.of();
        Set<Cell> out = new LinkedHashSet<>(), known = new HashSet<>(Set.of(seen));
        Deque<Cell> next = new ArrayDeque<>(known);
        while (!next.isEmpty()) {
            Cell cell = next.poll();
            if (!runs(plan.get(cell))) {
                out.add(cell);
                continue;
            }
            for (int[] v : NEXT_TO) {
                Cell near = cell.offset(v[0], v[1], v[2]);
                if (v[1] < 0 || Math.abs(near.x() - seen.x()) + Math.abs(near.z() - seen.z()) > RUNS) continue;
                if (wet(plan.get(near)) && known.add(near)) next.add(near);
            }
        }
        return out;
    }

    /** Water that comes from elsewhere. */
    private static boolean runs(String state) {
        String level = BlockState.property(state, "level");
        return liquid(bare(state)) && level != null && !level.equals("0");
    }

    private static boolean liquid(String name) {
        return name.equals("water") || name.equals("lava");
    }

    private static boolean wet(String state) {
        if (state == null) return false;
        String name = bare(state);
        return liquid(name) || Set.of("bubble_column", "kelp", "kelp_plant", "seagrass", "tall_seagrass").contains(name)
            || "true".equals(BlockState.property(state, "waterlogged"));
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

    /**
     * The hoppers that hold a machine as it is drawn by what is in them: a comparator that is on reads them, and what is put
     * in stays there, whatever else is built. One of a sorter is emptied from below until its redstone holds it.
     */
    public static Set<Cell> gauges(Map<Cell, String> plan) {
        Set<Cell> out = new LinkedHashSet<>();
        plan.forEach((cell, state) -> {
            if (!state.startsWith("minecraft:comparator[") || !"true".equals(BlockState.property(state, "powered"))) return;
            int[] way = way(BlockState.property(state, "facing"));
            if (way == null) return;
            Cell read = cell.offset(way[0], way[1], way[2]);
            String there = plan.get(read);
            if (there != null && !BlockState.isAir(there) && !part(there)) read = read.offset(way[0], way[1], way[2]); // through a block
            if (keeps(read, plan)) out.add(read);
        });
        return out;
    }

    private static boolean keeps(Cell hopper, Map<Cell, String> plan) {
        String state = plan.get(hopper);
        int[] way = state == null || !bare(state).equals("hopper") ? null : way(BlockState.property(state, "facing"));
        if (way == null || named(plan.get(hopper.offset(0, -1, 0)), Set.of("hopper"))) return false;
        String front = plan.get(hopper.offset(way[0], way[1], way[2]));
        return !named(front, TAKES) && (way[1] == 0 || !named(front, BURNS));
    }

    private static boolean named(String state, Set<String> names) {
        return state != null && names.contains(bare(state));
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

    static int[] way(String facing) {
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
        return machines.isEmpty() && hearers.isEmpty();
    }

    /** The cells that may have to wait. */
    public Set<Cell> waiting() {
        Set<Cell> out = new HashSet<>(sources.keySet());
        out.addAll(observers.keySet());
        out.addAll(hearers.keySet());
        return out;
    }

    /**
     * Looks what is still to be done: {@link #early} goes by that until the next look.
     *
     * @param toPlace a block has to go in there or come out
     * @param toFill  that, or it is to be poured, planted or made otherwise
     */
    public void look(Predicate<Cell> toPlace, Predicate<Cell> toFill, long tick) {
        look(toPlace, toFill, c -> false, tick);
    }

    /**
     * The same for somebody who also puts into the hoppers what is drawn in them.
     *
     * @param toStock something still has to be put in there
     */
    public void look(Predicate<Cell> toPlace, Predicate<Cell> toFill, Predicate<Cell> toStock, long tick) {
        hearers.values().forEach(pools -> pools.forEach(pool -> {
            pool.left = pool.feeds.stream().anyMatch(toFill);
            if (pool.left) pool.since = tick;
            pool.open = tick - pool.since < SETTLE;
        }));
        for (Machine machine : machines) {
            // a latch may be waiting for the power itself
            machine.restLeft = machine.rest.stream().anyMatch(c -> toPlace.test(c) && !latches.early(c)) || machine.gauges.stream().anyMatch(toStock);
            machine.carriedLeft = machine.carried.stream().anyMatch(toPlace);
            machine.powerLeft = machine.power.stream().anyMatch(toPlace);
        }
    }

    /** What belongs there would set off a machine that is not complete. */
    public boolean early(Cell cell) {
        if (hearers.getOrDefault(cell, List.of()).stream().anyMatch(pool -> pool.open)) return true;
        Machine powered = sources.get(cell);
        Machine machine = powered != null ? powered : observers.get(cell);
        return machine != null && (machine.restLeft || !machine.carried.contains(cell)
            && (machine.carriedLeft || powered == null && machine.powerLeft));
    }

    /**
     * Nothing else can be done, so of what waits some has to go in all the same: what is first in turn in each machine, as they would
     * else, and all that is no machine's power or observer. With all of it at once a machine would run before its parts are there.
     */
    public Set<Cell> next(Collection<Cell> waiting) {
        Map<Machine, Integer> first = new HashMap<>();
        for (Cell cell : waiting) if (machine(cell) != null) first.merge(machine(cell), turn(cell), Math::min);
        Set<Cell> out = new LinkedHashSet<>();
        for (Cell cell : waiting) if (machine(cell) == null || turn(cell) == first.get(machine(cell))) out.add(cell);
        return out;
    }

    /** What goes in at the same time as the cell: its machine's other power, or its other observers. */
    public Set<Cell> with(Cell cell) {
        Machine machine = machine(cell);
        if (machine == null) return Set.of();
        Set<Cell> out = new LinkedHashSet<>();
        for (Cell c : sources.containsKey(cell) ? machine.power : observers.keySet()) if (machine(c) == machine && turn(c) == turn(cell)) out.add(c);
        return out;
    }

    private Machine machine(Cell cell) {
        return sources.getOrDefault(cell, observers.get(cell));
    }

    private int turn(Cell cell) {
        return machine(cell).carried.contains(cell) ? 0 : sources.containsKey(cell) ? 1 : 2;
    }

    /** Its water is in and only has to come to rest: that takes no more than {@link #SETTLE} ticks. */
    public boolean settling(Cell cell) {
        return hearers.getOrDefault(cell, List.of()).stream().anyMatch(pool -> pool.open && !pool.left);
    }

    /** What the cell waits for of what is still to be done. */
    public List<Cell> awaits(Cell cell, Predicate<Cell> toFill) {
        Set<Cell> out = new LinkedHashSet<>();
        hearers.getOrDefault(cell, List.of()).forEach(pool -> out.addAll(pool.feeds));
        Machine powered = sources.get(cell), machine = powered != null ? powered : observers.get(cell);
        if (machine != null) {
            out.addAll(machine.rest);
            out.addAll(machine.gauges);
            if (!machine.carried.contains(cell)) out.addAll(machine.carried);
            if (powered == null) out.addAll(machine.power);
        }
        out.remove(cell);
        return out.stream().filter(toFill).toList();
    }

    /** The block a part stands or hangs on; null for one that needs none. */
    private static Cell holder(Cell cell, String state) {
        String name = bare(state), face = String.valueOf(BlockState.property(state, "face"));
        if (name.equals("redstone_wall_torch") || name.equals("tripwire_hook") || face.equals("wall")) {
            int[] away = way(BlockState.property(state, "facing"));
            return away == null ? null : cell.offset(-away[0], -away[1], -away[2]);
        }
        if (face.equals("ceiling")) return cell.offset(0, 1, 0);
        if (name.endsWith("_concrete_powder") || name.endsWith("sand") || name.endsWith("gravel")) return cell.offset(0, -1, 0); // or it falls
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
        if (on != null && hears(plan.get(on))) return true; // a lever on the lamp itself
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
