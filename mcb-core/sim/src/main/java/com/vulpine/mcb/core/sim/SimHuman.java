package com.vulpine.mcb.core.sim;

import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import java.util.TreeMap;

/**
 * A person in the simulated world: edits blocks and containers at given ticks with no claims,
 * no reach check and no warning, and occupies its feet and head cells so bodies must walk
 * around it. Scripted ({@link #scripted} then {@code at(tick).place(...)...}) or seeded random
 * ({@link #helpful} places correct template states, {@link #clumsy} wrong ones).
 * Moves are instant (teleports, also onto a cell a body holds: people do not care); a person
 * never walks a path. People can log out and go to other dimensions; they are in nobody's way there.
 */
public final class SimHuman {
    /** What a person can replace by placing a block, like a body's placement (plus nothing else). */
    private static final Set<String> REPLACEABLE = Set.of(
        "minecraft:water", "minecraft:short_grass", "minecraft:tall_grass", "minecraft:fern", "minecraft:dead_bush",
        "minecraft:vine");

    public static final String OVERWORLD = "minecraft:overworld", NETHER = "minecraft:the_nether";

    private sealed interface Step permits Place, Break, Swap, Move, Leave, Take, Put {}
    private record Place(Cell cell, String state) implements Step {}
    private record Break(Cell cell) implements Step {}
    private record Swap(Cell cell, String state) implements Step {}
    private record Move(Cell feet, boolean onGround, String dimension) implements Step {}
    private record Leave() implements Step {}
    private record Take(Cell cell, Map<String, Integer> items) implements Step {}
    private record Put(Cell cell, Map<String, Integer> items) implements Step {}

    private final String id;
    private Cell feet;
    private boolean onGround = true;
    /** Null while logged out. */
    private String dimension = OVERWORLD;
    private final TreeMap<Long, List<Step>> script = new TreeMap<>();
    private final List<String> log = new ArrayList<>();
    private long cursor = -1;
    private final Random random;
    private final TreeMap<Cell, String> template = new TreeMap<>();
    private final List<String> wrongStates = new ArrayList<>();
    private final long every;
    private final boolean clumsy;

    private SimHuman(String id, Cell feet, Random random, Map<Cell, String> template, List<String> wrong, long every,
                     boolean clumsy) {
        this.id = id;
        this.feet = feet;
        this.random = random;
        template.forEach((cell, state) -> this.template.put(cell, BlockState.canonical(state)));
        wrong.forEach(s -> wrongStates.add(BlockState.canonical(s)));
        this.every = every;
        this.clumsy = clumsy;
    }

    /** A person standing at {@code feet} with an empty script. */
    public static SimHuman scripted(String id, Cell feet) {
        return new SimHuman(id, feet, null, Map.of(), List.of(), 0, false);
    }

    /**
     * Every {@code everyTicks} ticks, places the template state in one template cell that does not
     * already hold it (chosen with a seeded random generator over the cells in sorted order). A
     * cell holding something else is a normal place: skipped when occupied.
     */
    public static SimHuman helpful(String id, Cell feet, long seed, Map<Cell, String> template, long everyTicks) {
        requirePositive(everyTicks);
        return new SimHuman(id, feet, new Random(seed), template, List.of(), everyTicks, false);
    }

    /**
     * Every {@code everyTicks} ticks, puts one of {@code wrongStates} (seeded random) into a
     * template cell (seeded random), whatever it holds. A state equal to the template's at that
     * cell is never used; with no other state left, or a body in the cell, the step is logged as skipped. Air among
     * the states breaks blocks. Like {@link #helpful} it stops once the person has left the world.
     */
    public static SimHuman clumsy(String id, Cell feet, long seed, Map<Cell, String> template, List<String> wrongStates,
                                  long everyTicks) {
        requirePositive(everyTicks);
        return new SimHuman(id, feet, new Random(seed), template, wrongStates, everyTicks, true);
    }

    /** Following script steps run at {@code tick} (in the order added). */
    public SimHuman at(long tick) {
        if (tick < 1) throw new IllegalArgumentException("ticks start at 1: " + tick);
        cursor = tick;
        return this;
    }

    /** Places {@code state} if the cell is air or replaceable; otherwise the step is skipped (logged). */
    public SimHuman place(Cell c, String state) { return add(new Place(c, BlockState.canonical(state))); }

    /** Sets the cell to air (no drops). */
    public SimHuman breakBlock(Cell c) { return add(new Break(c)); }

    /** Replaces whatever is in the cell with {@code state}. */
    public SimHuman swap(Cell c, String state) { return add(new Swap(c, BlockState.canonical(state))); }

    /** Stands at {@code feet} from now on (in the way of bodies). */
    public SimHuman moveTo(Cell feet) { return add(new Move(feet, true, OVERWORLD)); }

    /** Is in the air at {@code feet} from now on: jumping or flying. */
    public SimHuman hoverAt(Cell feet) { return add(new Move(feet, false, OVERWORLD)); }

    /** Stands at {@code feet} of another dimension from now on, out of everyone's way. */
    public SimHuman enter(String dimension, Cell feet) { return add(new Move(feet, true, dimension)); }

    /** Logs out, until the next move. */
    public SimHuman logout() { return add(new Leave()); }

    /** Takes up to these counts out of the container at {@code c}. */
    public SimHuman take(Cell c, Map<String, Integer> items) { return add(new Take(c, new TreeMap<>(items))); }

    /** Puts these items into the container at {@code c} (what does not fit is dropped). */
    public SimHuman put(Cell c, Map<String, Integer> items) { return add(new Put(c, new TreeMap<>(items))); }

    public String id() { return id; }

    public Cell feet() { return feet; }

    public boolean onGround() { return onGround; }

    /** The dimension they are in; empty while logged out. */
    public Optional<String> dimension() { return Optional.ofNullable(dimension); }

    /** In the simulated world, and in the way there. */
    boolean here() { return OVERWORLD.equals(dimension); }

    /** One line per step done or skipped: {@code "<tick> <op> <cell> <outcome>"}. */
    public List<String> log() { return Collections.unmodifiableList(log); }

    /** Runs the steps due at {@code tick} (called by {@link Simulation#step()}). */
    void tick(long tick, Simulation sim) {
        for (Step s : script.getOrDefault(tick, List.of())) run(s, tick, sim);
        if (every > 0 && here() && tick % every == 0 && !template.isEmpty()) randomStep(tick, sim);
    }

    private void randomStep(long tick, Simulation sim) {
        List<Cell> cells = new ArrayList<>(template.keySet());
        if (clumsy) {
            Cell cell = cells.get(random.nextInt(cells.size()));
            List<String> options = wrongStates.stream().filter(s -> !s.equals(template.get(cell))).toList();
            if (options.isEmpty()) {
                log(tick, "swap", cell, "skipped no_wrong_state");
                return;
            }
            String wrong = options.get(random.nextInt(options.size()));
            if (!BlockState.isAir(wrong) && sim.occupant(cell).isPresent()) log(tick, "swap", cell, "skipped occupied"); // the game refuses it
            else run(new Swap(cell, wrong), tick, sim);
            return;
        }
        List<Cell> missing = cells.stream().filter(c -> !template.get(c).equals(sim.world().state(c))).toList();
        if (missing.isEmpty()) return;
        Cell cell = missing.get(random.nextInt(missing.size()));
        run(new Place(cell, template.get(cell)), tick, sim);
    }

    private void run(Step step, long tick, Simulation sim) {
        SimWorld world = sim.world();
        switch (step) {
            case Place p -> {
                // the game puts no block into somebody's body: one that got in there held a body on a wall fast for good
                boolean free = isFree(world.state(p.cell())) && (BlockState.isAir(p.state()) || sim.occupant(p.cell()).isEmpty());
                if (free) world.set(p.cell(), p.state());
                log(tick, "place", p.cell(), free ? "done" : "skipped occupied");
            }
            case Break b -> {
                world.set(b.cell(), BlockState.AIR);
                log(tick, "break", b.cell(), "done");
            }
            case Swap s -> {
                world.set(s.cell(), s.state());
                log(tick, "swap", s.cell(), "done");
            }
            case Move m -> {
                feet = m.feet();
                onGround = m.onGround();
                dimension = m.dimension();
                log(tick, "move", m.feet(), "done");
            }
            case Leave ignored -> {
                dimension = null;
                log(tick, "logout", feet, "done");
            }
            case Take t -> {
                Optional<SimInventory> chest = world.container(t.cell());
                chest.ifPresent(inv -> t.items().forEach((item, n) -> inv.remove(item, Math.min(n, inv.count(item)))));
                log(tick, "take", t.cell(), chest.isPresent() ? "done" : "skipped no_container");
            }
            case Put p -> {
                Optional<SimInventory> chest = world.container(p.cell());
                chest.ifPresent(inv -> p.items().forEach(inv::add));
                log(tick, "put", p.cell(), chest.isPresent() ? "done" : "skipped no_container");
            }
        }
    }

    private static boolean isFree(String state) {
        if (state == null) return false;
        if (BlockState.isAir(state)) return true;
        String name = BlockState.name(state);
        return REPLACEABLE.contains(name) || (name.equals("minecraft:snow") && "1".equals(BlockState.property(state, "layers")));
    }

    private SimHuman add(Step s) {
        if (cursor < 1) throw new IllegalStateException("call at(tick) before adding steps");
        script.computeIfAbsent(cursor, k -> new ArrayList<>()).add(s);
        return this;
    }

    private void log(long tick, String op, Cell c, String outcome) {
        log.add(tick + " " + op + " " + c.text() + " " + outcome);
    }

    private static void requirePositive(long everyTicks) {
        if (everyTicks < 1) throw new IllegalArgumentException("everyTicks must be positive: " + everyTicks);
    }
}
