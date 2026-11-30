package com.vulpine.mcb.core.sim;

import com.vulpine.mcb.core.job.Job;
import com.vulpine.mcb.core.job.JobHub;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Predicate;

/**
 * Owns the world, bodies, people and a {@link JobHub}, and advances them one tick at a time.
 *
 * <p>{@link #step()} order, fixed: (1) the tick counter advances to t; (2) people run their
 * steps due at t, in the order they were added; (3) {@code hub.tick(t)}: jobs start actions (one
 * that settles at once is visible to the job in the same call); (4) bodies, in the order they
 * were added, advance running walks, breaks and eats by one tick (a result is seen by the job at
 * t+1); (5) furnaces smelt and {@code world.settle()} drops falling blocks; (6) metrics are sampled (see
 * {@link Metrics}).
 */
public final class Simulation {
    private final SimWorld world;
    private final SimCosts costs;
    private final SimRules rules;
    private final JobHub hub = new JobHub();
    private final Map<String, SimBody> bodies = new LinkedHashMap<>();
    private final List<SimHuman> humans = new ArrayList<>();
    private final Set<String> jobIds = new LinkedHashSet<>();
    private final Metrics metrics = new Metrics();
    private long tick;
    private boolean finished;

    public Simulation(SimWorld world) {
        this(world, SimCosts.measured(), BasicRules.measured());
    }

    public Simulation(SimWorld world, SimCosts costs, SimRules rules) {
        this.world = world;
        this.costs = costs;
        this.rules = rules;
    }

    public SimWorld world() { return world; }

    public SimCosts costs() { return costs; }

    public SimRules rules() { return rules; }

    public JobHub hub() { return hub; }

    /** The last tick stepped (0 before the first step). */
    public long tick() { return tick; }

    /** Adds a body standing at {@code feet} with an empty 36-slot inventory. */
    public SimBody addBody(String id, Cell feet) {
        return addBody(id, feet, Map.of());
    }

    /** The feet cell must be standable and free; ids are unique among bodies and people. */
    public SimBody addBody(String id, Cell feet, Map<String, Integer> items) {
        requireNewId(id);
        if (!rules.standable(world, feet)) throw new IllegalArgumentException("not standable: " + feet.text());
        if (occupant(feet).isPresent() || occupant(feet.offset(0, 1, 0)).isPresent()) {
            throw new IllegalArgumentException("cell taken: " + feet.text());
        }
        SimBody body = new SimBody(this, id, feet, SimInventory.of(SimInventory.BODY_SLOTS, items));
        bodies.put(id, body);
        metrics.register(id);
        return body;
    }

    public SimHuman addHuman(SimHuman human) {
        requireNewId(human.id());
        humans.add(human);
        return human;
    }

    /** Bodies in the order added. */
    public List<SimBody> bodies() { return List.copyOf(bodies.values()); }

    public SimBody body(String id) {
        SimBody b = bodies.get(id);
        if (b == null) throw new IllegalArgumentException("no body " + id);
        return b;
    }

    public List<SimHuman> humans() { return List.copyOf(humans); }

    /** Starts the job on the hub with every body. */
    public void start(Job job) {
        start(job, bodies());
    }

    public void start(Job job, Collection<SimBody> members) {
        hub.start(job, members);
        jobIds.add(job.id());
    }

    /** Id of the body or person whose feet or head cell is {@code c} (a walking body also holds the cell it moves into). */
    public Optional<String> occupant(Cell c) {
        for (SimBody b : bodies.values()) if (b.holds(c)) return Optional.of(b.id());
        for (SimHuman h : humans) if (holds(h, c)) return Optional.of(h.id());
        return Optional.empty();
    }

    /** Someone other than {@code self} holds this cell. */
    boolean heldByOther(Cell c, String self) {
        for (SimBody b : bodies.values()) if (!b.id().equals(self) && b.holds(c)) return true;
        for (SimHuman h : humans) if (holds(h, c)) return true;
        return false;
    }

    /** A person, or a body that is not walking, other than {@code self} holds this cell: nobody will move off it soon. */
    boolean parkedOnByOther(Cell c, String self) {
        for (SimBody b : bodies.values()) {
            if (!b.id().equals(self) && !"goTo".equals(b.currentOp()) && b.holds(c)) return true;
        }
        for (SimHuman h : humans) if (holds(h, c)) return true;
        return false;
    }

    /** Every cell someone other than {@code self} holds. */
    Set<Cell> heldByOthers(String self) {
        Set<Cell> held = new HashSet<>();
        for (SimBody b : bodies.values()) if (!b.id().equals(self)) held.addAll(b.heldCells());
        for (SimHuman h : humans) {
            held.add(h.feet());
            held.add(h.feet().offset(0, 1, 0));
        }
        return held;
    }

    Metrics metrics() { return metrics; }

    public void step() {
        tick++;
        for (SimHuman h : humans) h.tick(tick, this);
        hub.tick(tick);
        for (SimBody b : bodies.values()) b.tick(tick);
        world.smelt();
        world.settle();
        metrics.sample(tick, bodies.values(), id -> hub.jobOf(id).isPresent());
    }

    /** Steps until {@code done} holds after a step, or {@code maxTicks} steps were taken. */
    public SimResult runUntil(Predicate<Simulation> done, long maxTicks) {
        finished = false;
        for (long i = 0; i < maxTicks && !finished; i++) {
            step();
            finished = done.test(this);
        }
        return result();
    }

    /** Steps until no job is running on the hub (at least one step), or {@code maxTicks}. */
    public SimResult runJobs(long maxTicks) {
        return runUntil(s -> s.hub.running().isEmpty(), maxTicks);
    }

    /** Metrics so far; {@code finished} is whether the last run call reached its stop condition. */
    public SimResult result() {
        TreeMap<String, String> jobStatus = new TreeMap<>();
        for (String id : jobIds) jobStatus.put(id, String.valueOf(hub.snapshot(id).orElseThrow().get("status")));
        return new SimResult(tick, finished, jobStatus, metrics.stats(), metrics.closest(), metrics.ticksWithin2());
    }

    private void requireNewId(String id) {
        boolean taken = bodies.containsKey(id) || humans.stream().anyMatch(h -> h.id().equals(id));
        if (taken) throw new IllegalArgumentException("id already used: " + id);
    }

    private static boolean holds(SimHuman h, Cell c) {
        return h.feet().equals(c) || h.feet().offset(0, 1, 0).equals(c);
    }
}
