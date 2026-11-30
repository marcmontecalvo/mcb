package com.vulpine.mcb.core.nav;

import com.vulpine.mcb.body.RouteMotor;
import com.vulpine.mcb.body.RoutePlanner;
import com.vulpine.mcb.body.RoutePlanner.Node;

/**
 * The planner's life inside a walk: build a plan on the live world, give it a slice per tick,
 * and turn its verdict into a route to follow, a replan, or the end of the spot.
 */
final class Planning {
    /** A plan that died within this many expansions of the start found nothing walkable around the body. */
    private static final int BOXED_IN_EXPANSIONS = 5;

    private final Env env;
    private final Healing healing;

    Planning(Env env, Healing healing) {
        this.env = env;
        this.healing = healing;
    }

    void tick(Walk w, Frame f) {
        if (w.planner == null && !begin(w, f)) return;
        RoutePlanner.Result r = w.planner.advance(w.built.nodeLimit(), env.ports.budget().sliceDeadlineNanos());
        if (r.status().equals("searching")) return;
        env.emit("plan_finished", "plan_id", w.planId, "status", r.status(), "expanded", r.expanded(), "length", r.route().size());
        double shortfall = w.planner.healthShortfall();
        w.planner = null;
        w.lastPlan = r.status();
        switch (r.status()) {
            case "reached", "segment" -> route(w, f, r);
            default -> deadEnd(w, f, r, shortfall);
        }
    }

    /**
     * In the air no stance is the body's own: a fractional y with nothing under it gives the planner
     * a start it cannot stand on, and every plan dies at once. Water and climbables hold a body.
     */
    private static boolean airborne(Frame f) {
        if (f.pose.onGround() || f.vitals.inWater()) return false;
        RouteMotor.Point feet = new RouteMotor.Point(Math.floor(f.pose.x()), Math.floor(f.pose.y()), Math.floor(f.pose.z()));
        return !f.geometry.climbable(feet);
    }

    /** False when the walk ended instead (the body is already where it wanted to be). */
    private boolean begin(Walk w, Frame f) {
        if (env.arrived(w.goal, f)) {
            w.arrive();
            return false;
        }
        // Wait for the landing; the clocks keep running, so a body that never lands is a real stall.
        w.airborne = airborne(f);
        if (w.airborne) return false;
        Node start = StartNode.of(f.pose, f.vitals, f.geometry);
        PlanRequests.PlanInput in = new PlanRequests.PlanInput(env.live, start, w.target(), env.policy,
            f.abilities(), f.vitals, w.edges.excluded(), w.favored, f.crowd().stanceCosts(), w.ownFootholds());
        PlanRequests.Built built = PlanRequests.build(in);
        w.built = built;
        w.planner = built.planner();
        w.plans++;
        w.planId = env.id("plan");
        env.emit("plan_accepted", "plan_id", w.planId, "start", Orders.text(start), "goal", w.target().text(),
            "node_limit", built.nodeLimit(), "edits", built.edits(), "place_supply", built.placeSupply(),
            "excluded", w.edges.excluded().size());
        return true;
    }

    private void route(Walk w, Frame f, RoutePlanner.Result r) {
        if (r.route().size() < 2 && !r.status().equals("reached")) {
            // A segment with nowhere to walk: the body is at the loaded edge and nothing new would load.
            w.motorReason = "segment_without_route";
            SpotChoice.failed(env, w, f, GoToAction.UNREACHABLE);
            return;
        }
        RouteFeed feed = new RouteFeed(r);
        int at = feed.locate(StartNode.of(f.pose, f.vitals, f.geometry));
        if (at < 0) {
            // The body left the route's start while the plan searched: plan again from here.
            w.replan();
            return;
        }
        w.feed = feed;
        w.favored = feed.nodes();
        w.index = at;
        w.go(Walk.Phase.FOLLOW);
    }

    private void deadEnd(Walk w, Frame f, RoutePlanner.Result r, double shortfall) {
        w.boxedIn = r.expanded() <= BOXED_IN_EXPANSIONS;
        if (shortfall > 0) {
            // A drop was refused for health alone: the way exists, so heal first (what the motor proved bad is not the cause).
            healing.begin(w, f, shortfall);
            return;
        }
        if (w.edges.any() && !w.cleared) {
            // What the motor proved bad may be the only way: give it one more try before giving up.
            w.edges.clear();
            w.cleared = true;
            w.replans++;
            w.again = true;
            return;
        }
        SpotChoice.failed(env, w, f, GoToAction.UNREACHABLE);
    }
}
