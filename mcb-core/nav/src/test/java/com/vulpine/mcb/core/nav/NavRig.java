package com.vulpine.mcb.core.nav;

import com.vulpine.mcb.body.Breath;
import com.vulpine.mcb.body.CutRule;
import com.vulpine.mcb.body.FallDamage;
import com.vulpine.mcb.body.RouteGeometry;
import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.ActionHandle;
import com.vulpine.mcb.core.body.FightOrder;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.reach.ReachFixtures;
import com.vulpine.mcb.core.body.Pose;
import com.vulpine.mcb.core.body.Vitals;
import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.job.ClaimTable;
import com.vulpine.mcb.core.reach.BlockShapes;
import com.vulpine.mcb.core.reach.BlockTable;
import com.vulpine.mcb.core.reach.ShapeTable;
import com.vulpine.mcb.core.reach.Stand;
import com.vulpine.mcb.core.world.WorldView;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.Entity;
import com.vulpine.mcb.core.world.MemoryWorld;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.SortedMap;
import java.util.SortedSet;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.BiPredicate;

/**
 * One navigator over an in-memory world, a fake body and a motor, with everything it reports
 * recorded. {@link #tick()} is one server tick: the navigator first, then the motor.
 */
final class NavRig {
    record Event(String name, Map<String, Object> fields) { }

    /** Wraps a motor to remember every order and cancel it was given. */
    static final class RecordingMotor implements MotorPort {
        final MotorPort inner;
        final List<RouteOrder> routes = new ArrayList<>();
        final List<StepOrder> steps = new ArrayList<>();
        final List<LeapOrder> gaps = new ArrayList<>();
        final List<FlightOrder> flights = new ArrayList<>();
        final List<TideOrder> rides = new ArrayList<>();
        final List<String> cancels = new ArrayList<>();
        final List<String> strikes = new ArrayList<>();

        RecordingMotor(MotorPort inner) {
            this.inner = inner;
        }

        @Override public String startRoute(RouteOrder o) { routes.add(o); return inner.startRoute(o); }

        @Override public String startStep(StepOrder o) { steps.add(o); return inner.startStep(o); }

        @Override public String startLeap(LeapOrder o) { gaps.add(o); return inner.startLeap(o); }

        @Override public String startFlight(FlightOrder o) { flights.add(o); return inner.startFlight(o); }

        @Override public String startTide(TideOrder o) { rides.add(o); return inner.startTide(o); }

        @Override public String strike(String uuid) { strikes.add(uuid); return inner.strike(uuid); }

        @Override public void cancel(String reason) { cancels.add(reason); inner.cancel(reason); }

        @Override public MotorStatus status() { return inner.status(); }
    }

    /** Stances the test scripts: the spots offered (each for every target) and when a pose counts as reaching a target. */
    static final class FakeStances implements Stances {
        List<Cell> spots = List.of();
        BiPredicate<Goal.Reach, Pose> reaches = (g, p) -> false;
        Set<Cell> lastOccupied = Set.of();
        CutRule lastCuts;
        Map<String, Integer> refusals = Map.of();

        @Override public SortedMap<Cell, Stand> stands(Goal goal, Set<Cell> occupied, CutRule cuts) {
            lastOccupied = occupied;
            lastCuts = cuts;
            TreeSet<Cell> targets = new TreeSet<>();
            for (Goal.Reach r : parts(goal)) targets.add(r.target());
            SortedMap<Cell, Stand> out = new TreeMap<>();
            for (Cell c : spots) out.put(c, new Stand(targets, 0, false));
            return out;
        }

        @Override public Map<String, Integer> refusals(Goal goal, Set<Cell> occupied) {
            return refusals;
        }

        @Override public SortedSet<Cell> served(Goal goal, Pose pose) {
            SortedSet<Cell> out = new TreeSet<>();
            for (Goal.Reach r : parts(goal)) if (reaches.test(r, pose)) out.add(r.target());
            return out;
        }

        private static List<Goal.Reach> parts(Goal goal) {
            return switch (goal) {
                case Goal.Reach r -> List.of(r);
                case Goal.ReachAny any -> any.targets().stream().map(any::reach).toList();
                case Goal.StandOn s -> throw new IllegalArgumentException("not a reach goal");
                case Goal.Near n -> throw new IllegalArgumentException("not a reach goal");
            };
        }
    }

    /**
     * Food in the pack and what eating does: each meal restores 6 food and takes ticks to finish.
     * Regeneration is the test's to script through {@link #heal}.
     */
    final class FakeMeals implements Meals {
        int items;
        int eaten;
        int mealTicks = 3;
        private ActionHandle eating;
        private long doneAt;

        @Override public boolean hasFood() { return items > 0; }

        @Override public Action eat() {
            items--;
            eaten++;
            eating = new ActionHandle();
            doneAt = now + mealTicks;
            return eating;
        }

        void tick() {
            if (eating != null && now >= doneAt) {
                setFood(Math.min(Vitals.MAX_FOOD, body.condition().food() + 6));
                eating.done("ate");
                eating = null;
            }
        }
    }

    /** Fights the test settles by hand through {@link #fighting}; a set refusal fails every fight at once. */
    static final class FakeDefense implements Defense {
        final List<FightOrder> orders = new ArrayList<>();
        final List<String> stops = new ArrayList<>();
        String refusal = "";
        ActionHandle fighting;

        @Override public Action fight(FightOrder order) {
            orders.add(order);
            fighting = refusal.isEmpty() ? new ActionHandle() : ActionHandle.failed(refusal, "");
            return fighting;
        }

        @Override public void stop(String reason) {
            stops.add(reason);
            if (fighting != null && fighting.status() == Action.Status.RUNNING) fighting.fail("cancelled", reason);
        }
    }

    final MemoryWorld world;
    final FakeBody body = new FakeBody(0.5, 64, 0.5);
    final FakeMeals meals = new FakeMeals();
    final FakeDefense defense = new FakeDefense();
    /** Regeneration: +1 hit point every this many ticks while food >= 18; 0 = none. */
    int regenEvery;
    /** When true, each tick derives water state from world and drains/refills air smoothly. */
    boolean simulateBreath;
    double oxygenBonus;
    private double airDebt;
    final WalkingMotor walking;
    final ScriptedMotor scripted = new ScriptedMotor();
    final RecordingMotor motor;
    final boolean scriptedMotor;
    final FakeStances stances = new FakeStances();
    final ClaimTable claims;
    final List<Entity> entities = new ArrayList<>();
    final List<Event> events = new ArrayList<>();
    final Navigator nav;
    /** The planner's deadline: 0 gives 63 expansions per call, Long.MAX_VALUE finishes at once. */
    long deadline = Long.MAX_VALUE;
    /** Cells past this x read as unloaded to the navigator (the motor still sees them). */
    int loadedMaxX = Integer.MAX_VALUE;
    /** Cells the navigator's map reads as air while the world (and the motor) holds something else: a map that is wrong about a spot. */
    final java.util.Set<Cell> unseen = new java.util.HashSet<>();
    /** The ground as a flight sees it; not known, and nobody flies, unless the test says so. */
    com.vulpine.mcb.body.Skyline sky = (x, z) -> com.vulpine.mcb.body.Skyline.UNKNOWN;
    long now;

    private NavRig(boolean scriptedMotor) {
        this(scriptedMotor, false, "bot", new MemoryWorld(), new ClaimTable());
    }

    private NavRig(boolean scriptedMotor, boolean reachUnit, String id, MemoryWorld world, ClaimTable claims) {
        this.scriptedMotor = scriptedMotor;
        this.world = world;
        this.claims = claims;
        walking = new WalkingMotor(world, body);
        motor = new RecordingMotor(scriptedMotor ? scripted : walking);
        NavPorts ports = new NavPorts(motor, body, new NavTerrain() {
            @Override public WorldView world() { return NavRig.this.world; }

            @Override public BlockShapes shapes() { return ShapeTable.vanilla(); }

            @Override public BlockTable blocks() { return ReachFixtures.blocks(); }

            @Override public int top(int x, int z) { return sky.top(x, z); }
        }, (x, y, z, r) -> entities.stream().filter(e -> Math.hypot(e.x() - x, e.z() - z) <= r).toList(),
            () -> deadline, claims, (name, fields) -> events.add(new Event(name, fields)), meals, defense);
        nav = reachUnit ? new Navigator(id, ports) : new Navigator(id, ports, stances, keepShut -> {
            RouteGeometry.Reader all = TestFacts.of(this.world);
            return (x, y, z) -> x > loadedMaxX ? null : unseen.contains(new Cell(x, y, z)) ? TestFacts.facts("minecraft:air") : all.cell(x, y, z);
        });
        world.listen(nav);
    }

    /** With the reach unit's own stands over vanilla shapes, as in the game. */
    static NavRig reaching() {
        return reaching("bot", new MemoryWorld(), new ClaimTable());
    }

    /** One of several bodies in one world. */
    static NavRig reaching(String id, MemoryWorld world, ClaimTable claims) {
        return new NavRig(false, true, id, world, claims);
    }

    /** Nodes all the plans so far expanded. */
    int expanded() {
        return named("plan_finished").stream().mapToInt(e -> (int) e.fields().get("expanded")).sum();
    }

    static NavRig walking() {
        return new NavRig(false);
    }

    static NavRig scripted() {
        return new NavRig(true);
    }

    /** A stone floor under feet level y, over x0..x1 and z0..z1. */
    NavRig floor(int x0, int x1, int z0, int z1, int y) {
        world.fill(new Box(new Cell(x0, y - 1, z0), new Cell(x1, y - 1, z1)), "minecraft:stone");
        return this;
    }

    NavRig block(int x, int y, int z, String state) {
        world.set(new Cell(x, y, z), state);
        return this;
    }

    void tick() {
        now++;
        nav.tick(now);
        meals.tick();
        regen();
        if (scriptedMotor) return;
        double before = body.pose().y();
        walking.tick();
        if (simulateBreath) tickBreath();
        fall(before - body.pose().y());
    }

    void setAir(int air) {
        airDebt = 0;
        updateBreathCondition(body.condition().inWater(), body.condition().eyeInWater(), Math.clamp(air, 0, Breath.MAX_AIR));
    }

    void setEffects(List<Vitals.Effect> effects) {
        Condition c = body.condition();
        Vitals v = c.vitals().withEffects(effects);
        body.condition(new Condition(c.vx(), c.vz(), c.inWater(), c.eyeInWater(), c.air(), c.maxAir(),
            v, c.fall(), Breath.Body.from(c.air(), c.maxAir(), oxygenBonus, v)));
    }

    void setOxygenBonus(double bonus) {
        this.oxygenBonus = Math.max(0, bonus);
        Condition c = body.condition();
        body.condition(new Condition(c.vx(), c.vz(), c.inWater(), c.eyeInWater(), c.air(), c.maxAir(),
            c.vitals(), c.fall(), Breath.Body.from(c.air(), c.maxAir(), oxygenBonus, c.vitals())));
    }

    private void tickBreath() {
        Pose p = body.pose();
        Cell feet = Arrival.feet(p);
        Cell head = new Cell(feet.x(), (int) Math.floor(p.y() + 1.62), feet.z());
        boolean inWater = isWaterState(world.state(feet));
        boolean eyeInWater = isWaterState(world.state(head));
        body.onGround(!inWater);
        Condition c = body.condition();
        int air = c.air();
        boolean refills = hasEffect(c.vitals(), "minecraft:water_breathing") || hasEffect(c.vitals(), "minecraft:conduit_power");
        boolean holds = refills || hasEffect(c.vitals(), "minecraft:breath_of_the_nautilus");
        if (!eyeInWater || refills) {
            air = Math.min(c.maxAir(), air + Breath.REFILL_PER_TICK);
            airDebt = 0;
        } else if (!holds) {
            airDebt += 1.0 / (1.0 + oxygenBonus);
            while (airDebt >= 1.0 - 1e-9) {
                airDebt -= 1.0;
                air = Math.max(-20, air - 1);
            }
        }
        updateBreathCondition(inWater, eyeInWater, air);
    }

    private void updateBreathCondition(boolean inWater, boolean eyeInWater, int air) {
        Condition c = body.condition();
        body.condition(new Condition(c.vx(), c.vz(), inWater, eyeInWater, air, c.maxAir(),
            c.vitals(), c.fall(), Breath.Body.from(air, c.maxAir(), oxygenBonus, c.vitals())));
    }

    private static boolean isWaterState(String state) {
        return state != null && (state.startsWith("minecraft:water") || state.contains("waterlogged=true"));
    }

    private static boolean hasEffect(Vitals v, String id) {
        for (var e : v.effects()) if (id.equals(e.id())) return true;
        return false;
    }

    /** A drop of the body's feet in one motor tick costs what vanilla charges for that fall onto a plain block. */
    private void fall(double dropped) {
        if (dropped <= 1) return;
        double hp = FallDamage.damage(dropped, null, body.condition().fall());
        if (hp > 0) setHealth(health() - hp);
    }

    private void regen() {
        if (regenEvery > 0 && now % regenEvery == 0 && body.condition().food() >= 18 && health() < 20) setHealth(health() + 1);
    }

    double health() {
        return body.condition().vitals().health();
    }

    /** Sets the body's health, keeping every other fact about it. */
    void setHealth(double health) {
        body.condition(FakeBody.with(body.condition(), health, body.condition().food()));
    }

    void setFood(int food) {
        body.condition(FakeBody.with(body.condition(), health(), food));
    }

    /** Ticks until the walk ends or max ticks pass; returns the ticks used. */
    int run(GoToAction a, int max) {
        int n = 0;
        while (a.status() == GoToAction.Status.RUNNING && n < max) {
            tick();
            n++;
        }
        return n;
    }

    /** Scripted motor only: reports the latest order as the given state. */
    void report(MotorStatus.Kind kind, MotorStatus.State state, String reason, int nextIndex, List<Cell> placed, List<Cell> broken) {
        report(kind, state, reason, nextIndex, placed, broken, "");
    }

    void report(MotorStatus.Kind kind, MotorStatus.State state, String reason, int nextIndex, List<Cell> placed, List<Cell> broken, String detail) {
        Object last = scripted.orders.get(scripted.orders.size() - 1);
        String id = switch (last) {
            case RouteOrder r -> r.id();
            case StepOrder s -> s.id();
            case LeapOrder g -> g.id();
            case FlightOrder o -> o.id();
            case TideOrder o -> o.id();
            default -> throw new IllegalStateException();
        };
        scripted.status = new MotorStatus(kind, id, state, reason, nextIndex, placed, broken, detail);
    }

    List<Event> named(String name) {
        return events.stream().filter(e -> e.name().equals(name)).toList();
    }

    long count(String name) {
        return named(name).size();
    }

    Pose pose() {
        return body.pose();
    }

    GoToAction goTo(Goal goal) {
        return nav.goTo(goal);
    }

    GoToAction goTo(Goal goal, WalkRules rules) {
        return nav.goTo(goal, rules);
    }

    static Goal standOn(int x, int y, int z) {
        return Goal.standOn(new Cell(x, y, z));
    }
}
