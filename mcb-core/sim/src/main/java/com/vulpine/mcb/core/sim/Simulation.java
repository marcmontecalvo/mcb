package com.vulpine.mcb.core.sim;

import com.vulpine.mcb.core.job.Job;
import com.vulpine.mcb.core.job.JobHub;
import com.vulpine.mcb.core.world.Entity;
import com.vulpine.mcb.core.nav.NavTerrain;
import com.vulpine.mcb.core.nav.NavEvents;
import com.vulpine.mcb.core.reach.BlockShapes;
import com.vulpine.mcb.core.reach.BlockTable;
import com.vulpine.mcb.core.reach.ReachWorld;
import com.vulpine.mcb.core.sim.physics.PhysicsWorld;
import com.vulpine.mcb.core.sim.motor.Columns;
import com.vulpine.mcb.core.sim.physics.PlayerPhysics;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.Players;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Predicate;
import java.util.function.BiConsumer;

/**
 * Owns the world, bodies, people and a {@link JobHub}, and advances them one tick at a time.
 *
 * <p>{@link #step()} order, fixed: (1) the tick counter advances to t; (2) people run their
 * steps due at t, in the order they were added; (3) {@code hub.tick(t)}: jobs start actions (one
 * that settles at once is visible to the job in the same call); (4) bodies, in the order they
 * were added, advance running walks, breaks and eats by one tick (a result is seen by the job at
 * t+1); (5) furnaces smelt, {@code world.settle()} drops falling blocks, leaves decay and item entities move; (6) metrics are sampled (see
 * {@link Metrics}).
 */
public final class Simulation {
    private final SimWorld world;
    private final SimCosts costs;
    private final SimRules rules;
    private final NavTerrain terrain;
    private final PhysicsWorld physics;
    private final JobHub hub = new JobHub();
    private final Map<String, SimBody> bodies = new LinkedHashMap<>();
    private final List<SimHuman> humans = new ArrayList<>();
    private final Map<String, SimAnimal> animals = new LinkedHashMap<>();
    private int hatched;
    private final Map<String, SimMob> mobs = new LinkedHashMap<>();
    private final Set<String> jobIds = new LinkedHashSet<>();
    private final Metrics metrics = new Metrics();
    private final Buckets.Forming water = new Buckets.Forming();
    private long tick;
    private boolean finished;
    private BiConsumer<String, NavigationEvent> navListener;

    public record NavigationEvent(long tick, String name, Map<String, Object> fields) {}

    public Simulation(SimWorld world) {
        this(world, SimCosts.measured(), ReachRules.measured());
    }

    public Simulation(SimWorld world, SimCosts costs, SimRules rules) {
        this.world = world;
        this.costs = costs;
        this.rules = rules;
        ReachRules geometry = rules instanceof ReachRules reach ? reach : ReachRules.measured();
        this.terrain = new Terrain(world, geometry.shapes(), geometry.blocks());
        this.physics = new PhysicsWorld(world, terrain.shapes(), terrain.blocks());
        world.geometry(terrain.shapes(), terrain.blocks());
        world.living((x, y, z, radius) -> entitiesNear("", x, y, z, radius));
    }

    public SimWorld world() { return world; }

    public SimCosts costs() { return costs; }

    public SimRules rules() { return rules; }

    /** A fresh reach query over the same shapes and blocks the bodies navigate. */
    public ReachWorld reachWorld() { return new ReachWorld(world, terrain.shapes(), terrain.blocks()); }

    NavTerrain terrain() { return terrain; }

    PhysicsWorld physics() { return physics; }

    public JobHub hub() { return hub; }

    public Simulation onNavigation(BiConsumer<String, NavigationEvent> listener) {
        navListener = listener;
        return this;
    }

    NavEvents navEvents(String id) {
        return (name, fields) -> {
            if (navListener != null) navListener.accept(id, new NavigationEvent(tick, name, fields));
        };
    }

    /** The last tick stepped (0 before the first step). */
    public long tick() { return tick; }

    /** Adds a body standing at {@code feet} with an empty 36-slot inventory. */
    public SimBody addBody(String id, Cell feet) {
        return addBody(id, feet, Map.of());
    }

    /**
     * Adds a body whose feet are at the exact point (x, y, z), anywhere in the cell they are in, with an empty 36-slot
     * inventory. The cell must be standable and free as for {@link #addBody(String, Cell)}; the point itself is not
     * checked against the neighbouring blocks, so a body leaning on a wall is the test's to place.
     */
    public SimBody addBody(String id, double x, double y, double z) {
        SimBody body = addBody(id, new Cell((int) Math.floor(x), (int) Math.floor(y), (int) Math.floor(z)));
        body.setPose(x, y, z);
        return body;
    }

    /** The feet cell must be standable and free; ids are unique among bodies and people. */
    public SimBody addBody(String id, Cell feet, Map<String, Integer> items) {
        requireNewId(id);
        if (!rules.standable(world, feet)) throw new IllegalArgumentException("not standable: " + feet.text());
        if (occupant(feet).isPresent() || occupant(feet.offset(0, 1, 0)).isPresent()) {
            throw new IllegalArgumentException("cell taken: " + feet.text());
        }
        SimBody body = new SimBody(this, id, feet, SimInventory.of(SimInventory.BODY_SLOTS, items));
        world.listen(body.travel().navigator());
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

    /** The people and bodies as the jobs of a server find them; a person stands in the middle of their cell. */
    public Players players() {
        return new Players() {
            @Override
            public Optional<Player> find(String name) {
                return humans.stream().filter(h -> h.id().equalsIgnoreCase(name)).findFirst().flatMap(h -> h.dimension()
                    .map(d -> new Player(h.id(), d, h.feet().x() + .5, h.feet().y(), h.feet().z() + .5, h.onGround())))
                    .or(() -> body(name));
            }

            @Override
            public Optional<Player> body(String id) {
                return Optional.ofNullable(bodies.get(id)).map(SimBody::pose)
                    .map(p -> new Player(id, SimHuman.OVERWORLD, p.x(), p.y(), p.z(), p.onGround()));
            }
        };
    }

    public SimAnimal addAnimal(String id, String type, Cell feet, long seed) {
        requireNewId(id);
        var animal = new SimAnimal(id, type, feet, seed);
        if (!rules.standable(world, feet) || occupant(feet).isPresent()) {
            throw new IllegalArgumentException("no standing space: " + feet.text());
        }
        animals.put(id, animal);
        return animal;
    }

    /** One out of a spawn egg, a golem or a squid too. */
    SimAnimal hatched(String type, Cell feet) {
        String id = "hatched-" + ++hatched;
        var animal = SimAnimal.any(id, type, feet, hatched);
        animals.put(id, animal);
        return animal;
    }

    public List<SimAnimal> animals() { return List.copyOf(animals.values()); }

    SimAnimal animal(String id) { return animals.get(id); }

    /** A hostile mob; it hunts the nearest body within its follow range. */
    public SimMob addMob(String id, String type, Cell feet, long seed) {
        requireNewId(id);
        var mob = new SimMob(id, type, feet, seed);
        if (!rules.standable(world, feet) || occupant(feet).isPresent()) {
            throw new IllegalArgumentException("no standing space: " + feet.text());
        }
        mobs.put(id, mob);
        return mob;
    }

    public List<SimMob> mobs() { return List.copyOf(mobs.values()); }

    /** The animal or mob of that id, or null. */
    SimCreature creature(String id) {
        SimAnimal animal = animals.get(id);
        return animal != null ? animal : mobs.get(id);
    }

    void remove(SimCreature creature) {
        animals.remove(creature.id(), creature);
        mobs.remove(creature.id(), creature);
    }

    /** Starts the job on the hub with every body. */
    public void start(Job job) {
        start(job, bodies());
    }

    public void start(Job job, Collection<SimBody> members) {
        hub.start(job, world.dimension(), members);
        jobIds.add(job.id());
    }

    /** Id of the body or person whose bounding box intersects the cell. */
    public Optional<String> occupant(Cell c) {
        for (SimBody b : bodies.values()) if (b.holds(c)) return Optional.of(b.id());
        for (SimHuman h : humans) if (h.here() && holds(h, c)) return Optional.of(h.id());
        for (SimAnimal a : animals.values()) if (a.feet().equals(c) || a.feet().offset(0, 1, 0).equals(c)) return Optional.of(a.id());
        for (SimMob m : mobs.values()) if (m.feet().equals(c) || m.feet().offset(0, 1, 0).equals(c)) return Optional.of(m.id());
        return Optional.empty();
    }

    List<Entity> entitiesNear(String self, double x, double y, double z, double radius) {
        List<Entity> out = new ArrayList<>();
        for (SimBody body : bodies.values()) {
            if (body.id().equals(self)) continue;
            var p = body.pose();
            out.add(player(body.id(), body.id(), p.x(), p.y(), p.z()));
        }
        for (SimHuman human : humans) {
            if (!human.here()) continue;
            Cell c = human.feet();
            out.add(player(human.id(), null, c.x() + .5, c.y(), c.z() + .5));
        }
        for (SimAnimal animal : animals.values()) out.add(animal.entity());
        for (SimMob mob : mobs.values()) out.add(mob.entity());
        return out.stream()
            .filter(e -> squared(e.x() - x) + squared(e.y() - y) + squared(e.z() - z) <= radius * radius)
            .sorted(Comparator.comparing(Entity::uuid)).toList();
    }

    private static Entity player(String id, String body, double x, double y, double z) {
        return new Entity(id, "minecraft:player", x, y, z, PlayerPhysics.WIDTH, PlayerPhysics.HEIGHT, body, true, true);
    }

    private static double squared(double d) { return d * d; }

    private static final class Terrain implements NavTerrain {
        private final SimWorld world;
        private final BlockShapes shapes;
        private final BlockTable blocks;
        private Columns columns;

        Terrain(SimWorld world, BlockShapes shapes, BlockTable blocks) {
            this.world = world;
            this.shapes = shapes;
            this.blocks = blocks;
        }

        @Override public SimWorld world() { return world; }
        @Override public BlockShapes shapes() { return shapes; }
        @Override public BlockTable blocks() { return blocks; }

        /** Read from the first body with wings on, which most worlds never have. */
        @Override
        public int top(int x, int z) { return columns().top(x, z); }

        @Override
        public boolean fluid(int x, int z) { return columns().fluid(x, z); }

        private Columns columns() {
            if (columns == null) world.listen(columns = new Columns(this));
            return columns;
        }
    }

    Metrics metrics() { return metrics; }

    /** Where poured water is about to make another source. */
    Buckets.Forming water() { return water; }

    public void step() {
        tick++;
        for (SimHuman h : humans) h.tick(tick, this);
        for (SimAnimal animal : animals()) animal.tick(this, tick);
        Leads.breed(this);
        for (SimMob mob : mobs()) mob.tick(this, tick);
        hub.tick(tick);
        for (SimBody b : bodies.values()) b.tick(tick);
        pushBodies();
        world.smelt();
        world.settle();
        water.tick(this);
        world.tickLeaves();
        world.tickDrops(bodies.values());
        metrics.sample(tick, bodies.values(), id -> hub.jobOf(id).isPresent());
    }

    private void pushBodies() {
        List<SimBody> players = bodies();
        for (int i = 0; i < players.size(); i++) {
            BodyTravel movement = players.get(i).travel();
            for (int j = i + 1; j < players.size(); j++) movement.pushApart(players.get(j).travel());
            for (SimHuman human : humans) if (human.here()) movement.pushedBy(human.feet());
        }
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
        boolean taken = bodies.containsKey(id) || animals.containsKey(id) || mobs.containsKey(id) || humans.stream().anyMatch(h -> h.id().equals(id));
        if (taken) throw new IllegalArgumentException("id already used: " + id);
    }

    private static boolean holds(SimHuman h, Cell c) {
        return h.feet().equals(c) || h.feet().offset(0, 1, 0).equals(c);
    }
}
