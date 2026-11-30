package com.vulpine.mcb.core.build.testing;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.ActionHandle;
import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.Inventory;
import com.vulpine.mcb.core.body.Pose;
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
    public Action goTo(Goal goal) {
        Action plain = body.goTo(goal);
        if (plain.status() != Action.Status.FAILED) return plain;
        List<Cell> targets = new ArrayList<>();
        if (goal instanceof Goal.StandOn stand) {
            targets.addAll(stand.cells());
        } else if (goal instanceof Goal.Reach r) {
            // a chest or a block to work at: the cells that reach it, nearest first
            for (int dx = -4; dx <= 4; dx++) for (int dy = -4; dy <= 4; dy++) for (int dz = -4; dz <= 4; dz++) {
                Cell c = r.target().offset(dx, dy, dz);
                if (sim.rules().standable(sim.world(), c) && sim.rules().reach(sim.world(), c, r.target(), r.purpose()) == null) targets.add(c);
            }
            Cell feet = body.feet();
            targets.sort(Comparator.comparingDouble((Cell c) -> c.distanceSquared(feet)).thenComparing(c -> c));
        }
        int tried = 0;
        for (Cell to : targets) {
            if (tried++ >= CANDIDATES) break;
            List<Cell> route = reach.route(body.feet(), to, Set.of());
            if (route != null && route.size() > 1) {
                climbing = new ClimbWalk(body, sim, route);
                return climbing;
            }
        }
        return plain;
    }

    @Override public Action breakBlock(Cell c) { return body.breakBlock(c); }

    @Override public Action useBlock(Cell c, String item) { return body.useBlock(c, item); }

    @Override
    public Action container(Cell c, ContainerOp op, Map<String, Integer> items) {
        return body.container(c, op, items);
    }

    @Override public Action craft(String recipe, int times, Cell table) { return body.craft(recipe, times, table); }

    @Override public Action equip(String item) { return body.equip(item); }

    @Override public Action eat() { return body.eat(); }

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
