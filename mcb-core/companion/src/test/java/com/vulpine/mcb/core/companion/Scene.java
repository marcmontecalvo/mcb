package com.vulpine.mcb.core.companion;

import com.vulpine.mcb.core.job.JobRequest;
import com.vulpine.mcb.core.sim.SimBody;
import com.vulpine.mcb.core.sim.SimHuman;
import com.vulpine.mcb.core.sim.SimWorld;
import com.vulpine.mcb.core.sim.Simulation;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/** A stone floor with Steve on it, and companions walked by the real navigator and motors. */
final class Scene {
    static final String STONE = "minecraft:stone", WATER = "minecraft:water[level=0]";
    /** A person walks 4.3 blocks a second. */
    static final int WALK_TICKS = 5;

    final SimWorld world = new SimWorld().fill(Box.of(cell(-10, 60, -10), cell(120, 63, 10)), STONE);
    final Simulation sim = new Simulation(world);
    final SimHuman steve;
    /** Bodies' navigation events by name. */
    final Map<String, Integer> events = new LinkedHashMap<>();
    /** The longest a body stood still while further from Steve than it follows him, in ticks. */
    final Map<String, Integer> longestStop = new LinkedHashMap<>();
    /** The furthest a body was from Steve since {@link #clear}. */
    final Map<String, Double> furthest = new LinkedHashMap<>();
    /** Cells the bodies changed, people's own edits too. */
    final Set<Cell> edits = new TreeSet<>();
    private final Map<String, Integer> stop = new LinkedHashMap<>();
    /** Every distance a body had from Steve, one per tick, since {@link #clear}. */
    private final Map<String, java.util.List<Double>> gaps = new LinkedHashMap<>();
    private final Map<String, double[]> at = new LinkedHashMap<>();

    Scene(Cell steveAt) {
        steve = sim.addHuman(SimHuman.scripted("Steve", steveAt));
        sim.hub().register(GotoJob.KIND, GotoJob.factory(sim.players(), new PlaceBook(), Gates.none(world)));
        sim.hub().register(FollowJob.KIND, FollowJob.factory(sim.players(), Gates.none(world)));
        sim.hub().onError((job, where, error) -> { throw new AssertionError(where, error); });
        sim.onNavigation((id, e) -> events.merge(e.name(), 1, Integer::sum));
    }

    static Cell cell(int x, int y, int z) {
        return new Cell(x, y, z);
    }

    SimBody bot(String id, int x, int z) {
        return sim.addBody(id, cell(x, 64, z), Map.of("minecraft:cobblestone", 64, "minecraft:diamond_pickaxe", 1));
    }

    Scene follow(int distance) {
        world.listen((c, was, now) -> edits.add(c));
        sim.hub().start(new JobRequest("j", FollowJob.KIND, Map.of("player", "steve", "distance", distance)), world, sim.bodies());
        return this;
    }

    Scene go(Map<String, Object> target) {
        sim.hub().start(new JobRequest("j", GotoJob.KIND, Map.of("target", target, "radius", 2)), world, sim.bodies());
        return this;
    }

    /** Steve walks in straight lines through these cells, from the tick on; returns the tick he is there. */
    long walk(long tick, Cell... through) {
        return walkFrom(steve.feet(), tick, through);
    }

    /** Like {@link #walk} for a leg that starts where an earlier scripted leg ended, after any pause. */
    long walkFrom(Cell start, long tick, Cell... through) {
        Cell c = start;
        for (Cell to : through) {
            while (!c.equals(to)) {
                c = c.offset(Integer.signum(to.x() - c.x()), Integer.signum(to.y() - c.y()), Integer.signum(to.z() - c.z()));
                steve.at(tick).moveTo(c);
                tick += WALK_TICKS;
            }
        }
        return tick;
    }

    Scene ticks(long n) {
        for (long i = 0; i < n; i++) {
            sim.step();
            sim.bodies().forEach(this::watch);
        }
        return this;
    }

    Scene until(long tick) {
        return ticks(tick - sim.tick());
    }

    private void watch(SimBody body) {
        double gap = gap(body);
        furthest.merge(body.id(), gap, Math::max);
        gaps.computeIfAbsent(body.id(), k -> new java.util.ArrayList<>()).add(gap);
        var p = body.pose();
        double[] before = at.put(body.id(), new double[] {p.x(), p.y(), p.z()});
        boolean still = before != null && Math.hypot(p.x() - before[0], p.z() - before[2]) < 0.02 && Math.abs(p.y() - before[1]) < 0.02;
        boolean behind = "following".equals(bodyState(body.id()).get("status"));
        stop.merge(body.id(), 1, (n, one) -> still && behind ? n + 1 : 0);
        longestStop.merge(body.id(), stop.get(body.id()), Math::max);
    }

    /** Forgets what was measured so far. */
    Scene clear() {
        events.clear();
        longestStop.clear();
        furthest.clear();
        stop.clear();
        gaps.clear();
        return this;
    }

    /** The average distance the body kept from Steve, over the ticks measured. */
    double meanGap(String id) {
        return gaps.getOrDefault(id, java.util.List.of()).stream().mapToDouble(Double::doubleValue).average().orElse(0);
    }

    /** The ticks the body was further than {@code blocks} from Steve. */
    long ticksBeyond(String id, double blocks) {
        return gaps.getOrDefault(id, java.util.List.of()).stream().filter(g -> g > blocks).count();
    }

    double gap(SimBody body) {
        var p = body.pose();
        return sim.players().find("steve").map(s -> s.distanceTo(p.x(), p.y(), p.z())).orElse(0.0);
    }

    String status() {
        return (String) sim.hub().snapshot("j").orElseThrow().get("status");
    }

    @SuppressWarnings("unchecked")
    Map<String, Object> state() {
        return (Map<String, Object>) sim.hub().snapshot("j").orElseThrow().get("state");
    }

    @SuppressWarnings("unchecked")
    Map<String, Object> bodyState(String id) {
        return ((Map<String, Map<String, Object>>) state().get("bodies")).getOrDefault(id, Map.of());
    }

    /** What was measured, for a failed assertion. */
    @Override
    public String toString() {
        return List.of("tick " + sim.tick(), status(), state(), "stops " + longestStop, "furthest " + furthest, "edits " + edits, events,
            sim.bodies().stream().map(b -> b.pose().toString()).toList()).toString();
    }
}
