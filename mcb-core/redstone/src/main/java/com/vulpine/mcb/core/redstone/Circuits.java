package com.vulpine.mcb.core.redstone;

import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldView;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Looks whether the redstone of a build does what its drawing recorded: which lamps were lit, which pistons out. The
 * parts that lie within two blocks of each other are one machine. Call {@link #tick} once a game tick until it is
 * {@link #over}: first everything comes to rest, then it watches for a while, since a machine may well run.
 *
 * <p>It proves no more than that: a machine at rest that is as drawn may still not do its work when somebody uses it.
 */
public final class Circuits {
    /** Ticks for things to come to rest, and for the chunks to load. */
    private static final int SETTLE = 60;
    /** The differing machines, and cells of each, that a report names. */
    private static final int MACHINES = 20, CELLS = 8;

    private static final Set<String> PARTS = Set.of("redstone_wire", "repeater", "comparator", "redstone_torch", "redstone_wall_torch",
            "observer", "piston", "sticky_piston", "lever", "dispenser", "dropper", "crafter", "note_block", "redstone_lamp",
            "daylight_detector", "tripwire", "redstone_block", "powered_rail", "detector_rail", "activator_rail", "hopper", "trapped_chest", "target");
    /** Part of a machine beside other parts; alone it is decoration or a door. */
    private static final Set<String> BESIDE = Set.of("iron_door", "iron_trapdoor", "tripwire_hook", "lectern", "hopper", "trapped_chest", "target");
    /** What power makes of a block. How strong dust is, is {@code power}: only on or off counts. */
    private static final List<String> SHOWS = List.of("lit", "powered", "extended", "locked", "enabled", "triggered");
    private static final String POWER = "power";

    public enum Verdict { AS_DRAWN, RUNS, DIFFERS, UNSEEN }

    /** One cell that stays other than drawn: a property's two values, or the two blocks. */
    public record Difference(Cell cell, String drawn, String is) {}

    public record Machine(Box box, int cells, Verdict verdict, List<Difference> differences) {}

    private static final class Part {
        final Cell cell;
        final BlockState drawn;
        String last;
        boolean changed;

        Part(Cell cell, BlockState drawn) {
            this.cell = cell;
            this.drawn = drawn;
        }
    }

    private final WorldView world;
    private final int ticks;
    private final List<List<Part>> groups = new ArrayList<>();
    private int tick;

    /** @param plan the drawing's blocks where they stand in the world */
    public Circuits(Map<Cell, String> plan, WorldView world, int ticks) {
        this.world = world;
        this.ticks = ticks;
        Map<Cell, Part> parts = new LinkedHashMap<>();
        plan.forEach((cell, state) -> {
            String name = bare(state);
            if (PARTS.contains(name) || BESIDE.contains(name) || lonely(name)) parts.put(cell, new Part(cell, BlockState.parse(state)));
        });
        while (!parts.isEmpty()) {
            List<Part> group = together(parts);
            if (group.stream().anyMatch(p -> !BESIDE.contains(bare(p.drawn.name())) && !lonely(bare(p.drawn.name())))) groups.add(group);
        }
    }

    /** Buttons, plates and bulbs are often put up for their looks. */
    private static boolean lonely(String name) {
        return name.endsWith("_button") || name.endsWith("_pressure_plate") || name.endsWith("copper_bulb");
    }

    /** Takes the first part and all that hang together with it out of {@code parts}. */
    private static List<Part> together(Map<Cell, Part> parts) {
        List<Part> group = new ArrayList<>();
        Deque<Part> next = new ArrayDeque<>();
        next.add(parts.remove(parts.keySet().iterator().next()));
        while (!next.isEmpty()) {
            Part part = next.poll();
            group.add(part);
            for (int dx = -2; dx <= 2; dx++) for (int dy = -2; dy <= 2; dy++) for (int dz = -2; dz <= 2; dz++) {
                if (Math.abs(dx) + Math.abs(dy) + Math.abs(dz) > 2) continue;
                Part near = parts.remove(part.cell.offset(dx, dy, dz));
                if (near != null) next.add(near);
            }
        }
        return group;
    }

    public void tick() {
        if (over()) return;
        tick++;
        if (tick < SETTLE) return;
        for (List<Part> group : groups) {
            for (Part part : group) {
                String now = world.state(part.cell);
                part.changed |= part.last != null && !part.last.equals(now);
                part.last = now;
            }
        }
    }

    public boolean over() {
        return groups.isEmpty() || tick >= SETTLE + ticks;
    }

    /** Once it is over: every machine, those with most parts first. */
    public List<Machine> machines() {
        List<Machine> out = new ArrayList<>();
        for (List<Part> group : groups) {
            boolean runs = group.stream().anyMatch(p -> p.changed);
            List<Difference> differences = new ArrayList<>();
            for (Part part : group) {
                Difference one = part.last == null || part.changed ? null : difference(part);
                // the drawing caught a machine that runs at some moment of its turn
                if (one != null && (!runs || one.drawn.startsWith("minecraft:"))) differences.add(one);
            }
            differences.sort(Comparator.comparing(Difference::cell));
            Verdict verdict = !differences.isEmpty() ? Verdict.DIFFERS : group.stream().anyMatch(p -> p.last == null) ? Verdict.UNSEEN
                    : runs ? Verdict.RUNS : Verdict.AS_DRAWN;
            out.add(new Machine(Box.around(group.stream().map(p -> p.cell).toList()), group.size(), verdict, List.copyOf(differences)));
        }
        out.sort(Comparator.comparingInt(Machine::cells).reversed().thenComparing(m -> m.box().min()));
        return out;
    }

    private static Difference difference(Part part) {
        BlockState is = BlockState.parse(part.last);
        if (!bare(is.name()).equals(bare(part.drawn.name()))) return new Difference(part.cell, part.drawn.name(), is.name());
        for (String name : SHOWS) {
            String drawn = part.drawn.property(name), now = is.property(name);
            if (drawn != null && now != null && !drawn.equals(now)) return new Difference(part.cell, name + "=" + drawn, name + "=" + now);
        }
        if (!is.name().equals("minecraft:redstone_wire")) return null;
        String drawn = part.drawn.property(POWER), now = is.property(POWER);
        return drawn == null || now == null || drawn.equals("0") == now.equals("0") ? null : new Difference(part.cell, POWER + "=" + drawn, POWER + "=" + now);
    }

    /** Copper is built waxed, so that it keeps its color. */
    private static String bare(String state) {
        return BlockState.name(state).substring("minecraft:".length()).replace("waxed_", "");
    }

    /** Every machine rests as drawn or runs. */
    public boolean asDrawn() {
        return machines().stream().allMatch(m -> m.verdict() == Verdict.AS_DRAWN || m.verdict() == Verdict.RUNS);
    }

    /** For a job's snapshot: how many there are of each kind, and the ones that differ with where they are. */
    public Map<String, Object> report() {
        List<Machine> all = machines(), differ = all.stream().filter(m -> m.verdict() == Verdict.DIFFERS).toList();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("machines", all.size());
        out.put("as_drawn", count(all, Verdict.AS_DRAWN));
        out.put("run", count(all, Verdict.RUNS));
        out.put("differ", differ.size());
        out.put("unseen", count(all, Verdict.UNSEEN));
        out.put("differing", differ.stream().limit(MACHINES).map(m -> Map.<String, Object>of("at", list(m.box().min()), "to", list(m.box().max()),
                "parts", m.cells(), "differ", m.differences().size(), "cells", m.differences().stream().limit(CELLS)
                        .map(d -> Map.of("pos", list(d.cell()), "drawn", d.drawn(), "is", d.is())).toList())).toList());
        return out;
    }

    /** The machines somebody can use: for each its levers and buttons, and all its parts. */
    List<Operated> operated() {
        List<Operated> out = new ArrayList<>();
        for (List<Part> group : groups) {
            List<Cell> switches = group.stream().filter(p -> lever(p.drawn.name()) || p.drawn.name().endsWith("_button")).map(p -> p.cell).sorted().toList();
            if (!switches.isEmpty()) out.add(new Operated(switches, group.stream().map(p -> p.cell).toList()));
        }
        return out;
    }

    record Operated(List<Cell> switches, List<Cell> parts) {}

    static boolean lever(String name) {
        return name.equals("minecraft:lever");
    }

    private static int count(List<Machine> all, Verdict verdict) {
        return (int) all.stream().filter(m -> m.verdict() == verdict).count();
    }

    static List<Integer> list(Cell c) {
        return List.of(c.x(), c.y(), c.z());
    }
}
