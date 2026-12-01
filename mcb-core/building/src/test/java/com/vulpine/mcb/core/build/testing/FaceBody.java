package com.vulpine.mcb.core.build.testing;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.ActionHandle;
import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.body.FightOrder;
import com.vulpine.mcb.core.body.FurnaceOrder;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.Inventory;
import com.vulpine.mcb.core.body.Pose;
import com.vulpine.mcb.core.body.Vitals;
import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.build.rules.States;
import com.vulpine.mcb.core.sim.SimBody;
import com.vulpine.mcb.core.sim.SimItems;
import com.vulpine.mcb.core.sim.Simulation;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

/**
 * A {@link SimBody} that also places against scaffolding. The simulator treats scaffolding as
 * passable, and so as no face to click: a second scaffolding block on a column, or a block beside a
 * tower, is refused {@code no_support_face}. The game accepts both (the body places sneaking, so a click
 * lands on the scaffolding's side). Until the simulator counts scaffolding as a face (a request in the
 * build report) this wrapper does the placement itself when that is the only thing missing, with the
 * simulator's own reach, occupancy and item checks.
 */
public final class FaceBody implements Body {
    private static final int[][] FACES = {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}};

    private static final int CANDIDATES = 40;

    private final SimBody body;
    private final Simulation sim;
    private final SimReach reach;
    private ClimbWalk climbing;

    public FaceBody(SimBody body, Simulation sim, SimReach reach) {
        this.body = body;
        this.sim = sim;
        this.reach = reach;
    }

    public SimBody unwrap() {
        return body;
    }

    @Override public String id() { return body.id(); }

    @Override public Pose pose() { return body.pose(); }

    @Override public Inventory inventory() { return body.inventory(); }

    @Override public boolean busy() { return body.busy() || (climbing != null && climbing.running()); }

    /**
     * The simulator's walk when it finds a way; else, for a stand a scaffolding column leads to, a walk
     * that also climbs the column (the simulator has no vertical move; a request in the build report).
     */
    @Override
    public Action goTo(Goal goal, WalkRules rules) {
        Action plain = body.goTo(goal, rules);
        if (plain.status() != Action.Status.FAILED) return plain;
        int tried = 0;
        for (Cell to : targets(goal)) {
            if (tried++ >= CANDIDATES) break;
            List<Cell> route = reach.route(body.feet(), to, Set.of());
            if (route != null && route.size() > 1) {
                climbing = new ClimbWalk(body, sim, route);
                return climbing;
            }
        }
        return plain;
    }

    /** The cells that meet the goal: those named, or the ones within it nearest first. */
    private List<Cell> targets(Goal goal) {
        return switch (goal) {
            case Goal.StandOn stand -> List.copyOf(stand.cells());
            // a chest or a block to work at: the cells that reach it
            case Goal.Reach r -> reaching(r);
            case Goal.ReachAny any -> any.targets().stream().flatMap(t -> reaching(any.reach(t)).stream()).toList();
            case Goal.Near near -> around(near.centre(), (int) Math.ceil(near.radius()), near::contains);
        };
    }

    private List<Cell> reaching(Goal.Reach r) {
        return around(r.target(), 4, c -> !r.avoid().contains(c)
            && sim.rules().reach(sim.world(), c, r.target(), r.purpose(), r.distance()) == null);
    }

    private List<Cell> around(Cell centre, int size, Predicate<Cell> meets) {
        List<Cell> out = new ArrayList<>();
        for (int dx = -size; dx <= size; dx++) for (int dy = -size; dy <= size; dy++) for (int dz = -size; dz <= size; dz++) {
            Cell c = centre.offset(dx, dy, dz);
            if (sim.rules().standable(sim.world(), c) && meets.test(c)) out.add(c);
        }
        Cell feet = body.feet();
        out.sort(Comparator.comparingDouble((Cell c) -> c.distanceSquared(feet)).thenComparing(c -> c));
        return out;
    }

    @Override public Vitals vitals() { return body.vitals(); }

    @Override public Action breakBlock(Cell c, String tool) { return body.breakBlock(c, tool); }

    @Override public Action furnace(Cell c, FurnaceOrder order) { return body.furnace(c, order); }

    @Override public Action useBlock(Cell c, String item) { return body.useBlock(c, item); }

    @Override
    public Action container(Cell c, ContainerOp op, Map<String, Integer> items) {
        return body.container(c, op, items);
    }

    @Override public Action craft(String recipe, int times, Cell table) { return body.craft(recipe, times, table); }

    @Override public Action equip(String item) { return body.equip(item); }

    @Override public Action fight(FightOrder order) { return body.fight(order); }

    @Override public Action useEntity(String entity, String item) { return body.useEntity(entity, item); }

    @Override public Action eat(String item) { return body.eat(item); }

    @Override
    public void cancel() {
        if (climbing != null) climbing.cancel();
        body.cancel();
    }

    @Override
    public Action placeBlock(Cell c, String state) {
        if (!onlyScaffoldFaces(c)) return body.placeBlock(c, state);
        String canonical;
        try {
            canonical = BlockState.canonical(state);
        } catch (IllegalArgumentException e) {
            return body.placeBlock(c, state);
        }
        String item = SimItems.itemFor(canonical);
        String now = sim.world().state(c);
        boolean free = now != null && (BlockState.isAir(now) || States.REPLACEABLE.contains(BlockState.name(now)));
        if (!free || body.busy() || body.items().count(item) < 1 || sim.occupant(c).isPresent()
            || sim.rules().reach(sim.world(), body.feet(), c, Goal.Purpose.PLACE) != null) {
            return body.placeBlock(c, state); // the simulator names the reason
        }
        sim.world().set(c, canonical);
        body.items().remove(item, 1);
        ActionHandle h = new ActionHandle();
        h.done("placed " + canonical + " at " + c.text() + " against scaffolding");
        return h;
    }

    /** No solid neighbour to click, but scaffolding beside it. */
    private boolean onlyScaffoldFaces(Cell c) {
        boolean scaffold = false;
        for (int[] f : FACES) {
            String s = sim.world().state(c.offset(f[0], f[1], f[2]));
            if (s == null) continue;
            if (States.isScaffolding(s)) {
                scaffold = true;
            } else if (!sim.rules().passable(sim.world(), c.offset(f[0], f[1], f[2]))
                && !BlockState.name(s).equals("minecraft:water") && !BlockState.name(s).equals("minecraft:lava")) {
                return false; // the simulator has a face already
            }
        }
        return scaffold;
    }
}
