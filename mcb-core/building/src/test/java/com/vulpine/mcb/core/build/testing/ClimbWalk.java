package com.vulpine.mcb.core.build.testing;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.sim.BodyLift;
import com.vulpine.mcb.core.sim.SimBody;
import com.vulpine.mcb.core.sim.Simulation;
import com.vulpine.mcb.core.world.Cell;
import java.util.List;
import java.util.Set;

/**
 * A walk the simulator's path finder cannot make because a scaffolding column is in the way: the
 * route comes from {@link SimReach#route} (its moves include climbing in a scaffolding column), the
 * level stretches are handed to the simulator's own {@code goTo}, and each climbing step takes the
 * time the simulator charges for a step up. Advances when polled, once per simulated tick.
 */
final class ClimbWalk implements Action {
    private final SimBody body;
    private final Simulation sim;
    private final List<Cell> route;
    private int at;
    private Action leg;
    private int climbLeft;
    private long polled = -1;
    private Status status = Status.RUNNING;
    private String reason = "";

    ClimbWalk(SimBody body, Simulation sim, List<Cell> route) {
        this.body = body;
        this.sim = sim;
        this.route = route;
    }

    boolean running() {
        return status == Status.RUNNING;
    }

    @Override
    public Status status() {
        if (status == Status.RUNNING && polled != sim.tick()) {
            polled = sim.tick();
            advance();
        }
        return status;
    }

    @Override public String reason() { return reason; }

    @Override public String detail() { return "climbing walk to " + route.get(route.size() - 1).text(); }

    void cancel() {
        if (leg != null) body.cancel();
        if (status == Status.RUNNING) fail("cancelled");
    }

    private void advance() {
        while (status == Status.RUNNING) {
            if (leg != null) {
                Status s = leg.status();
                if (s == Status.RUNNING) return;
                String why = leg.reason();
                leg = null;
                if (s == Status.FAILED) {
                    fail(why);
                    return;
                }
            }
            if (climbLeft > 0) {
                if (--climbLeft > 0) return;
                Cell to = route.get(at + 1);
                // the column may have come down under the body (a collapse) while it climbed
                if (!body.feet().equals(route.get(at)) || !sim.rules().standable(sim.world(), to)) {
                    fail("unreachable");
                    return;
                }
                if (sim.occupant(to.offset(0, 1, 0)).filter(o -> !o.equals(body.id())).isPresent()) { // the cell above is the new head
                    fail("occupied");
                    return;
                }
                BodyLift.moveTo(body, to);
                at++;
                continue;
            }
            if (at >= route.size() - 1) {
                status = Status.DONE;
                return;
            }
            Cell from = route.get(at), next = route.get(at + 1);
            if (from.x() == next.x() && from.z() == next.z()) {
                // one block up or down in the column: a drop costs one tick, a climb the step-up time
                climbLeft = next.y() > from.y() ? Math.max(1, (int) Math.ceil(1.0 / sim.costs().climbBlocksPerTick())) : 1;
                continue;
            }
            int end = at + 1;
            while (end + 1 < route.size() && !(route.get(end).x() == route.get(end + 1).x() && route.get(end).z() == route.get(end + 1).z())) end++;
            leg = body.goTo(Goal.standOn(Set.of(route.get(end))));
            at = end;
            if (leg.status() == Status.FAILED) {
                fail(leg.reason());
                return;
            }
        }
    }

    private void fail(String why) {
        status = Status.FAILED;
        reason = why;
    }
}
