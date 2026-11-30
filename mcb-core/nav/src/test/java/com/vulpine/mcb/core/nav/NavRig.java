package com.vulpine.mcb.core.nav;

import com.vulpine.mcb.body.FallDamage;
import com.vulpine.mcb.body.RouteGeometry;
import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.ActionHandle;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.reach.ReachFixtures;
import com.vulpine.mcb.core.body.Pose;
import com.vulpine.mcb.core.job.ClaimTable;
import com.vulpine.mcb.core.reach.BlockShapes;
import com.vulpine.mcb.core.reach.BlockTable;
import com.vulpine.mcb.core.world.WorldView;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.MemoryWorld;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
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
        final List<GapOrder> gaps = new ArrayList<>();
        final List<String> cancels = new ArrayList<>();

        RecordingMotor(MotorPort inner) {
            this.inner = inner;
        }

        @Override public String startRoute(RouteOrder o) { routes.add(o); return inner.startRoute(o); }

        @Override public String startStep(StepOrder o) { steps.add(o); return inner.startStep(o); }

        @Override public String startGap(GapOrder o) { gaps.add(o); return inner.startGap(o); }

        @Override public void cancel(String reason) { cancels.add(reason); inner.cancel(reason); }

        @Override public MotorStatus status() { return inner.status(); }
    }

    /** Stances the test scripts: the spots offered and when a pose counts as reaching. */
    static final class FakeStances implements Stances {
        List<Cell> spots = List.of();
        BiPredicate<Goal.Reach, Pose> reaches = (g, p) -> false;
        Set<Cell> lastOccupied = Set.of(), lastClaimed = Set.of();

        @Override public List<Cell> spots(Goal.Reach goal, Cell from, Set<Cell> occupied, Set<Cell> claimed, int maxDrop) {
            lastOccupied = occupied;
            lastClaimed = claimed;
            return spots;
        }

        Map<String, Integer> refusals = Map.of();

        @Override public Map<String, Integer> refusals(Goal.Reach goal, Cell from, Set<Cell> occupied, Set<Cell> claimed, int maxDrop) {
            return refusals;
        }

        @Override public boolean reaches(Goal.Reach goal, Pose pose) {
            return reaches.test(goal, pose);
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
                Vitals v = body.vitals();
                body.vitals(new Vitals(v.vx(), v.vz(), v.inWater(), v.eyeInWater(), v.air(), v.maxAir(), Math.min(20, v.food() + 6), v.fall()));
                eating.done("ate");
                eating = null;
            }
        }
    }

    final MemoryWorld world = new MemoryWorld();
    final FakeBody body = new FakeBody(0.5, 64, 0.5);
    final FakeMeals meals = new FakeMeals();
    /** Regeneration: +1 hit point every this many ticks while food >= 18; 0 = none. */
    int regenEvery;
    final WalkingMotor walking = new WalkingMotor(world, body);
    final ScriptedMotor scripted = new ScriptedMotor();
    final RecordingMotor motor;
    final boolean scriptedMotor;
    final FakeStances stances = new FakeStances();
    final ClaimTable claims = new ClaimTable();
    final List<Entity> entities = new ArrayList<>();
    final List<Event> events = new ArrayList<>();
    final Navigator nav;
    /** The planner's deadline: 0 gives 63 expansions per call, Long.MAX_VALUE finishes at once. */
    long deadline = Long.MAX_VALUE;
    /** Cells past this x read as unloaded to the navigator (the motor still sees them). */
    int loadedMaxX = Integer.MAX_VALUE;
    long now;

    NavRig(boolean scriptedMotor) {
        this.scriptedMotor = scriptedMotor;
        motor = new RecordingMotor(scriptedMotor ? scripted : walking);
        NavPorts ports = new NavPorts(motor, body, new NavTerrain() {
            @Override public WorldView world() { return world; }

            @Override public BlockShapes shapes() { throw new UnsupportedOperationException("not read in tests"); }

            @Override public BlockTable blocks() { return ReachFixtures.blocks(); }
        }, (x, y, z, r) -> entities.stream().filter(e -> Math.hypot(e.x() - x, e.z() - z) <= r).toList(),
            () -> deadline, claims, (name, fields) -> events.add(new Event(name, fields)), meals);
        nav = new Navigator("bot", ports, stances, keepShut -> {
            RouteGeometry.Reader all = TestFacts.of(world);
            return (x, y, z) -> x > loadedMaxX ? null : all.cell(x, y, z);
        });
        world.listen(nav);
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
        fall(before - body.pose().y());
    }

    /** A drop of the body's feet in one motor tick costs what vanilla charges for that fall onto a plain block. */
    private void fall(double dropped) {
        if (dropped <= 1) return;
        Vitals v = body.vitals();
        double hp = FallDamage.damage(dropped, null, v.fall());
        if (hp > 0) setHealth(v.fall().health() - hp);
    }

    private void regen() {
        Vitals v = body.vitals();
        if (regenEvery > 0 && now % regenEvery == 0 && v.food() >= 18 && v.fall().health() < 20) setHealth(v.fall().health() + 1);
    }

    /** Sets the body's health, keeping every other fact about it. */
    void setHealth(double health) {
        Vitals v = body.vitals();
        body.vitals(new Vitals(v.vx(), v.vz(), v.inWater(), v.eyeInWater(), v.air(), v.maxAir(), v.food(), v.fall().withHealth(health)));
    }

    void setFood(int food) {
        Vitals v = body.vitals();
        body.vitals(new Vitals(v.vx(), v.vz(), v.inWater(), v.eyeInWater(), v.air(), v.maxAir(), food, v.fall()));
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
        Object last = scripted.orders.get(scripted.orders.size() - 1);
        String id = switch (last) {
            case RouteOrder r -> r.id();
            case StepOrder s -> s.id();
            case GapOrder g -> g.id();
            default -> throw new IllegalStateException();
        };
        scripted.status = new MotorStatus(kind, id, state, reason, nextIndex, placed, broken);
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

    static Goal standOn(int x, int y, int z) {
        return Goal.standOn(new Cell(x, y, z));
    }
}
