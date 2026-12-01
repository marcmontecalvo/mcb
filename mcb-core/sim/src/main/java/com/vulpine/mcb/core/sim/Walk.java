package com.vulpine.mcb.core.sim;

import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import java.util.List;
import java.util.Set;
import java.util.SortedSet;
import java.util.TreeSet;

/**
 * One running {@code goTo}: the route, the edge being walked and the waiting rules. The body
 * advances {@code walkBlocksPerTick} of edge length per tick (a step up at the climbing speed);
 * what is left of a tick carries into the next edge, so 21 blocks take 100 ticks. A body only
 * enters an edge whose target cells nobody else holds; otherwise it waits (blocked), replans
 * around the cells others hold after {@code blockedReplanTicks}, and gives up with
 * {@code no_progress} after {@code blockedFailTicks}. Goal cells are recomputed whenever the
 * route is replanned and on arrival, because the world may have changed.
 */
final class Walk {
    /** Rounding slack: 100 ticks of 0.21 blocks must still reach 21 blocks. */
    private static final double EPS = 1e-9;

    private enum Plan { OK, ARRIVED, FAILED, NONE }

    private final SimBody body;
    private final Simulation sim;
    private final Goal goal;
    private final PathFinder finder;
    private List<Cell> path = List.of();
    private int next;
    private Cell origin;
    private Cell to;
    private double progress;
    private double length;
    private double speed;
    private long blockedTicks;
    private String detail = "";

    Walk(SimBody body, Goal goal) {
        this.body = body;
        this.sim = body.sim();
        this.goal = goal;
        this.finder = new PathFinder(sim.world(), sim.rules(), sim.costs());
    }

    /** Plans the first route (other bodies ignored); null when it works, else the failure reason. */
    String plan() {
        Set<Cell> goals = goalCells();
        if (goals.isEmpty()) {
            detail = "no standable cell for the goal";
            return SimReasons.NO_SPOT;
        }
        List<Cell> route = finder.find(body.feet(), goals, Set.of());
        if (route == null) {
            detail = "no path from " + body.feet().text();
            return SimReasons.UNREACHABLE;
        }
        path = route;
        return null;
    }

    String detail() {
        return detail;
    }

    /** The cell being moved into, or null between edges. */
    Cell edgeTarget() {
        return to;
    }

    /** Feet position while on an edge (x, y, z of the interpolated spot); null between edges. */
    double[] position() {
        if (to == null) return null;
        double f = progress / length;
        return new double[] {
            origin.x() + 0.5 + (to.x() - origin.x()) * f,
            origin.y() + (to.y() - origin.y()) * f,
            origin.z() + 0.5 + (to.z() - origin.z()) * f};
    }

    /** Stops on the nearer end of the current edge. */
    void cancel() {
        if (to != null && progress / length >= 0.5) body.setFeet(to);
        to = null;
    }

    void tick(long tick) {
        double left = 1.0;
        while (true) {
            if (to != null) {
                double need = (length - progress) / speed;
                if (need > left + EPS) {
                    advance(speed * left);
                    return;
                }
                advance(length - progress);
                left = Math.max(0, left - need);
                body.setFeet(to);
                to = null;
                next++;
            }
            if (next >= path.size()) {
                // The route is used up: done if the feet are on a goal cell, else on to another one.
                Plan p = replan(Set.of());
                if (p == Plan.ARRIVED || p == Plan.FAILED) return;
            }
            if (left <= EPS) return;
            Cell cell = path.get(next);
            if (finder.cost(body.feet(), cell, Set.of()) < 0) {
                // The world changed under the route: plan again from here.
                Plan p = replan(Set.of());
                if (p == Plan.ARRIVED || p == Plan.FAILED) return;
                continue;
            }
            if (sim.heldByOther(cell, body.id()) || sim.heldByOther(cell.offset(0, 1, 0), body.id())) {
                blockedTicks++;
                if (blockedTicks >= sim.costs().blockedFailTicks()) {
                    body.markBlocked(tick);
                    body.endWalk(SimReasons.NO_PROGRESS, "blocked " + blockedTicks + " ticks before " + cell.text());
                    return;
                }
                long every = sim.costs().blockedReplanTicks();
                if (blockedTicks >= every && blockedTicks % every == 0) {
                    Plan p = replan(sim.heldByOthers(body.id()));
                    if (p == Plan.ARRIVED || p == Plan.FAILED) return;
                    if (p == Plan.OK) continue;
                }
                body.markBlocked(tick);
                return;
            }
            blockedTicks = 0;
            enter(cell);
        }
    }

    private void enter(Cell cell) {
        Cell from = body.feet();
        int dx = cell.x() - from.x(), dz = cell.z() - from.z(), dy = cell.y() - from.y();
        origin = from;
        to = cell;
        progress = 0;
        length = Math.hypot(dx, dz);
        speed = dy > 0 ? sim.costs().climbBlocksPerTick() : sim.costs().walkBlocksPerTick();
        body.face(dx, dz);
    }

    private void advance(double blocks) {
        progress += blocks;
        double rise = Math.abs(to.y() - origin.y());
        sim.metrics().walked(body.id(), blocks * (1 + rise / length));
    }

    /**
     * Recomputes the goal cells and the route from the feet. ARRIVED: the feet are on a goal
     * cell (the action is settled); FAILED: settled with a reason; OK: a new route is set;
     * NONE: no route around {@code avoid} (the walk goes on waiting).
     */
    private Plan replan(Set<Cell> avoid) {
        Set<Cell> goals = goalCells();
        if (goals.isEmpty()) {
            body.endWalk(SimReasons.NO_SPOT, "no standable cell for the goal any more");
            return Plan.FAILED;
        }
        if (goals.contains(body.feet())) {
            body.endWalk(null, "arrived at " + body.feet().text());
            return Plan.ARRIVED;
        }
        List<Cell> route = finder.find(body.feet(), goals, avoid);
        if (route == null) {
            if (!avoid.isEmpty()) return Plan.NONE;
            body.endWalk(SimReasons.UNREACHABLE, "no path from " + body.feet().text());
            return Plan.FAILED;
        }
        path = route;
        next = 0;
        return Plan.OK;
    }

    /** Standable cells that satisfy the goal now; a cell someone is parked on is not one. */
    private SortedSet<Cell> goalCells() {
        SortedSet<Cell> out = new TreeSet<>();
        SimWorld world = sim.world();
        SimRules rules = sim.rules();
        if (goal instanceof Goal.StandOn s) {
            for (Cell c : s.cells()) if (rules.standable(world, c) && !parked(c)) out.add(c);
            return out;
        }
        if (goal instanceof Goal.Near n) {
            int r = (int) n.radius(), h = n.height();
            for (Cell c : new Box(n.centre().offset(-r, -h, -r), n.centre().offset(r, h, r))) {
                if (n.contains(c) && rules.standable(world, c) && !parked(c)) out.add(c);
            }
            return out;
        }
        if (goal instanceof Goal.ReachAny any) {
            // A target that is gone draws nobody, unless all are: then there is nothing left to walk for.
            boolean left = any.targets().stream().anyMatch(this::present);
            for (Cell target : any.targets()) if (!left || present(target)) addReachCells(any.reach(target), out);
        } else {
            addReachCells((Goal.Reach) goal, out);
        }
        return out;
    }

    private boolean present(Cell target) {
        String state = sim.world().state(target);
        return state != null && !BlockState.isAir(state);
    }

    private void addReachCells(Goal.Reach r, SortedSet<Cell> out) {
        SimWorld world = sim.world();
        SimRules rules = sim.rules();
        int radius = (int) Math.ceil(Math.min(sim.costs().reach(), r.distance()));
        for (Cell c : new Box(r.target().offset(-radius, -radius, -radius), r.target().offset(radius, radius, radius))) {
            if (c.equals(r.target()) || r.avoid().contains(c)) continue;
            if (r.purpose() == Goal.Purpose.PLACE && c.offset(0, 1, 0).equals(r.target())) continue;
            if (!rules.standable(world, c) || rules.reach(world, c, r.target(), r.purpose(), r.distance()) != null) continue;
            if (!parked(c)) out.add(c);
        }
    }

    private boolean parked(Cell c) {
        return sim.parkedOnByOther(c, body.id()) || sim.parkedOnByOther(c.offset(0, 1, 0), body.id());
    }
}
