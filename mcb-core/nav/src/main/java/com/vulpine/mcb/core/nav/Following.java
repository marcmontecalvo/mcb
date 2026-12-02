package com.vulpine.mcb.core.nav;

import com.vulpine.mcb.body.CutRule;
import com.vulpine.mcb.body.RouteMotor;
import com.vulpine.mcb.body.RoutePlanner;
import com.vulpine.mcb.body.RoutePlanner.Node;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.world.Cell;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Walks the planned route through the motors: hands over one order at a time (a window of
 * walking, a step, a gap, a centring), reads the motor's verdict back, and turns it into the
 * next order, a replan with the failing edge excluded, or arrival.
 */
final class Following {
    /** A body at the end of its route has stopped sliding well before this many ticks. */
    private static final int REST_TICKS = 10;
    /** The centring motor lets go inside its radius, still sliding, and can end outside it: a stand is worth another go. */
    private static final int CENTRINGS = 3;
    /** The motors' refusal when the body's health no longer allows a planned drop. */
    private static final String HURT = "route_drop_hurts";
    /** An edit not made, or not made to its end: somebody owns its cells now. */
    static final String TAKEN = GoToAction.CELLS_TAKEN;
    private final Env env;
    /** The step order the motor is working on and how many blocks it had edited when last read. */
    private String stepOrder = "";
    private int stepEdits;

    Following(Env env) {
        this.env = env;
    }

    void tick(Walk w, Frame f) {
        if (w.kind == Walk.Kind.NONE) {
            next(w, f);
            return;
        }
        MotorStatus s = env.ports.motor().status();
        if (!s.id().equals(w.orderId)) {
            // The motor is running something we did not ask for, or nothing: do not wait on it.
            w.refused("motor_lost_order");
            return;
        }
        switch (w.kind) {
            case ROUTE -> route(w, f, s);
            case CENTRE -> centre(w, f, s);
            case STEP -> step(w, f, s);
            case GAP -> gap(w, f, s);
            default -> throw new IllegalStateException("following with " + w.kind);
        }
    }

    // What to hand the motor next.

    private void next(Walk w, Frame f) {
        switch (w.feed.next(w.index)) {
            case RouteFeed.Walk walk -> {
                RouteOrder order = Orders.route(env.id("route"), walk.points(), w.rules, f.body);
                start(w, Walk.Kind.ROUTE, order.id(), env.ports.motor().startRoute(order));
                w.from = walk.from();
                w.to = walk.to();
            }
            case RouteFeed.Edit e -> {
                if (taken(w, e.edit())) {
                    w.motorReason = TAKEN;
                    w.hindered(TAKEN);
                    w.replans++;
                    w.replan();
                    return;
                }
                StepOrder order = Orders.step(env.id("step"), e.edit(), w.rules, f.abilities(), w.kept());
                // Remember what the cells were: the job may have to put them back.
                Map<Cell, String> before = new LinkedHashMap<>();
                for (Cell c : order.breaks()) before.put(c, env.ports.terrain().world().state(c));
                w.priorStates = before;
                start(w, Walk.Kind.STEP, order.id(), env.ports.motor().startStep(order));
                w.edit = e.edit();
                w.from = e.from();
            }
            case RouteFeed.Jump j -> {
                GapOrder order = Orders.gap(env.id("gap"), w.feed.node(j.from()), w.feed.node(j.from() + 1), w.rules, f.body);
                start(w, Walk.Kind.GAP, order.id(), env.ports.motor().startGap(order));
                w.from = j.from();
            }
            case RouteFeed.Unfollowable u -> {
                env.emit("route_edge_unfollowable", "from", Orders.text(u.a()), "to", Orders.text(u.b()));
                w.edges.exclude(u.a(), u.b());
                w.replans++;
                w.replan();
            }
            case RouteFeed.End end -> end(w, f);
        }
    }

    private void start(Walk w, Walk.Kind kind, String id, String refusal) {
        if (!refusal.isEmpty()) {
            w.refused(refusal);
            return;
        }
        w.order(kind, id);
    }

    /** The route is over. A segment or partial route is planned on from here; a complete one must also pass the arrival check. */
    private void end(Walk w, Frame f) {
        if (!w.feed.reached()) {
            if (w.feed.partial()) w.progress.walked();
            w.replan();
            return;
        }
        if (env.settled(w.goal, f)) {
            w.arrive();
            return;
        }
        // Where it stands is known when it has stopped; a body that is being pushed never does.
        boolean stand = w.goal instanceof Goal.StandOn;
        if (stand && f.pose.onGround() && Arrival.moving(f.body) && w.resting++ < REST_TICKS) return;
        // The last vine or ladder can overlap the landing. Airborne detection treats it as a hold,
        // but the centring motor still needs ground contact. The stuck clock runs while we wait.
        Node last = w.feed.last();
        if (f.airborne() || (!f.pose.onGround() && !f.body.inWater()
                && f.geometry.standable(new RouteMotor.Point(last.x(), last.y(), last.z())))) return;
        // The planner's node is a cell; the reach unit wants the exact spot. Centre, then it works or it is given up
        // (a cell to stand in needs no more than to be stood in).
        if (w.ends.centre(stand ? CENTRINGS : 1)) {
            w.resting = 0;
            RouteOrder order = Orders.centre(env.id("route"), Orders.spot(last), w.rules, f.body);
            start(w, Walk.Kind.CENTRE, order.id(), env.ports.motor().startRoute(order));
            return;
        }
        if (stand && env.arrived(w.goal, f)) {
            w.arrive(); // it stands in the cell, as near the centre as it gets
            return;
        }
        drop(w, f);
    }

    /** The stand the route ended on does not work: plan again over the others. A near goal has no others. */
    private void drop(Walk w, Frame f) {
        if (w.goal instanceof Goal.Near) {
            w.fail(GoToAction.UNREACHABLE);
            return;
        }
        if (w.ends.drop(env)) {
            w.advanced(f.tick);
            w.clock.gained(f.tick);
            w.cleared = false;
        }
        w.feed = null;
        w.replan();
    }

    // Reading the motor back.

    private void route(Walk w, Frame f, MotorStatus s) {
        switch (s.state()) {
            case FOLLOWING -> {
                if (s.nextIndex() > w.lastNext) {
                    w.lastNext = s.nextIndex();
                    w.advanced(f.tick);
                }
                if (changedAhead(w, s)) {
                    env.ports.motor().cancel("world_changed");
                    w.replan();
                } else if (env.settled(w.goal, f)) {
                    // Close enough already: do not walk on to the end of the window.
                    env.ports.motor().cancel("arrived");
                    env.emit("native_route_finished", "route_id", s.id(), "state", "cancelled", "reason", "arrived");
                    w.idle();
                    w.arrive();
                }
            }
            case DONE -> {
                routeFinished(s);
                w.advanced(f.tick);
                w.passed();
                w.index = w.to;
                w.idle();
                next(w, f);
            }
            default -> replanAfter(w, f, s);
        }
    }

    /** A cell next to a node not yet passed changed: the plan may be stale. Changes made by our own steps never get here. */
    private boolean changedAhead(Walk w, MotorStatus s) {
        int passed = w.from + Math.max(0, s.nextIndex() - 1);
        for (Cell c : env.changes) if (w.feed.ahead(c, passed)) return true;
        return false;
    }

    /** Failing edge: the two route nodes the motor was walking between ({@code nextIndex} is the point it heads for; points[0] is the start). */
    private Node[] edge(Walk w, MotorStatus s) {
        int k = s.nextIndex();
        if (k < 1 || k > w.to - w.from) return null;
        return new Node[] {w.feed.node(w.from + k - 1), w.feed.node(w.from + k)};
    }

    private void replanAfter(Walk w, Frame f, MotorStatus s) {
        routeFinished(s);
        String reason = s.reason();
        w.motorReason = reason;
        w.replans++;
        Node[] edge = edge(w, s);
        if (edge != null && blames(reason, f, edge)) w.edges.exclude(edge[0], edge[1]);
        if (reason.equals("route_no_progress") && edge != null && f.crowd().blocks(edge[0], edge[1])) w.hindered(GoToAction.BODY_IN_WAY);
        else if (deadline(reason)) w.hindered(GoToAction.DEADLINE);
        w.replan();
    }

    /** A motor that ran out of its time ("route_step_deadline", "native_step_deadline", "native_gap_deadline"). */
    private static boolean deadline(String reason) {
        return reason.endsWith("_deadline");
    }

    /**
     * Does this failure prove the edge bad? A body in the way of a walk that made no progress
     * proves nothing about the edge; the rest of the listed reasons are the motor's own verdict on it.
     * "route_drop_hurts" is deliberately not listed: the edge is fine, the body's health changed since
     * the plan (a mob's hit on the way), so the replan under the new health decides, or waits to heal.
     */
    private boolean blames(String reason, Frame f, Node[] edge) {
        return switch (reason) {
            case "route_no_progress" -> !f.crowd().blocks(edge[0], edge[1]);
            case "route_step_deadline", "route_swept_geometry_unknown_or_unsafe", "route_drop_requires_water",
                 "route_drop_not_off_climbable", "route_target_unknown_or_changed" -> true;
            default -> false;
        };
    }

    private void routeFinished(MotorStatus s) {
        env.emit("native_route_finished", "route_id", s.id(), "state", s.state().name().toLowerCase(java.util.Locale.ROOT),
            "reason", s.reason());
    }

    private void centre(Walk w, Frame f, MotorStatus s) {
        if (s.state() == MotorStatus.State.FOLLOWING) return;
        routeFinished(s);
        w.idle();
        boolean done = s.state() == MotorStatus.State.DONE;
        if (w.goal instanceof Goal.StandOn && env.arrived(w.goal, f)) {
            if (done) end(w, f);
            else w.arrive();
            return;
        }
        if (done && env.arrived(w.goal, f)) {
            w.arrive();
            return;
        }
        w.motorReason = s.reason();
        drop(w, f);
    }

    private void step(Walk w, Frame f, MotorStatus s) {
        List<MotorStatus.State> finished = List.of(MotorStatus.State.EDITS_READY, MotorStatus.State.DONE);
        if (s.state() == MotorStatus.State.FOLLOWING) {
            if (taken(w, w.edit)) stopStep(w, s);
            else editing(w, f, s);
            return;
        }
        String bad = finished.contains(s.state()) ? EditCheck.confirm(w.edit, s, f.facts)
            : s.reason().isEmpty() ? "motor_idle" : s.reason();
        if (bad.isEmpty()) {
            w.record(s);
            w.feed.markDone(w.edit);
            w.advanced(f.tick);
            w.passed();
            env.emit("native_step_confirmed", "step_id", s.id());
            // A pillar or a cut straight down moves the body onto the target itself; the rest walk onto it.
            if (w.edit.kind().equals("pillar") || w.edit.kind().equals("downward")) w.index = w.from + 1;
            else w.index = w.from;
            w.idle();
            next(w, f);
            return;
        }
        env.emit("native_step_failed", "step_id", s.id(), "reason", bad);
        w.motorReason = bad;
        if (deadline(bad)) w.hindered(GoToAction.DEADLINE);
        // A deep cut refused for health (the motor re-reads it before breaking the floor) says nothing against the
        // edge: the replan under the new health takes it, or waits to heal, as for a route's drop.
        if (!bad.equals(HURT)) w.edges.exclude(w.edit.source(), w.edit.target());
        w.replans++;
        w.replan();
    }

    /** Somebody has come to own a cell the edit would change; the plan is older than that. */
    private boolean taken(Walk w, RoutePlanner.Edit edit) {
        var theirs = w.rules.others();
        for (int[] c : edit.breaks()) {
            if (theirs.test(cell(c))) return true;
            for (int[] falls : CutRule.fallingOn(env.live, c[0], c[1], c[2])) if (theirs.test(cell(falls))) return true;
        }
        for (int[] c : edit.places()) if (theirs.test(cell(c))) return true;
        return false;
    }

    private static Cell cell(int[] c) {
        return new Cell(c[0], c[1], c[2]);
    }

    /** Leaves the edit half done: nothing is wrong with its edge, so the next plan decides without excluding it. */
    private void stopStep(Walk w, MotorStatus s) {
        env.ports.motor().cancel(TAKEN);
        env.emit("native_step_failed", "step_id", s.id(), "reason", TAKEN);
        w.motorReason = TAKEN;
        w.hindered(TAKEN);
        w.record(s);
        w.replans++;
        w.replan();
    }

    /**
     * A step still at work: each block it broke or placed since the last tick is the walk's progress. A step dug by
     * hand stands still for every block and is confirmed only at the end, long after a caller would give up on it.
     */
    private void editing(Walk w, Frame f, MotorStatus s) {
        if (!s.id().equals(stepOrder)) {
            stepOrder = s.id();
            stepEdits = 0;
        }
        int edits = s.broken().size() + s.placed().size();
        if (edits <= stepEdits) return;
        stepEdits = edits;
        w.advanced(f.tick);
    }

    private void gap(Walk w, Frame f, MotorStatus s) {
        if (s.state() == MotorStatus.State.FOLLOWING) return;
        env.emit("native_gap_finished", "gap_id", s.id(), "state", s.state().name().toLowerCase(java.util.Locale.ROOT),
            "reason", s.reason());
        if (s.state() == MotorStatus.State.DONE) {
            w.advanced(f.tick);
            w.passed();
            w.index = w.from + 1;
            w.idle();
            next(w, f);
            return;
        }
        // A failed jump is a bad edge, not a failed walk: the planner finds another way or says there is none.
        w.motorReason = s.reason();
        if (deadline(s.reason())) w.hindered(GoToAction.DEADLINE);
        w.edges.exclude(w.feed.node(w.from), w.feed.node(w.from + 1));
        w.replans++;
        w.replan();
    }
}
