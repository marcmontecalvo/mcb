package com.vulpine.mcb.core.nav;

import com.vulpine.mcb.body.RoutePlanner;
import com.vulpine.mcb.body.RoutePlanner.Node;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.world.Cell;

/**
 * The planner's life inside a walk: build one plan over all the goal's stands on the live world, give it
 * a slice per tick, and turn its verdict into a route to follow, a replan, or the end of the walk.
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
        RoutePlanner planner = w.planner;
        w.planner = null;
        w.lastPlan = r.status();
        w.boxedIn = false; // only the last plan counts: a body that got out of a pocket and then failed was not shut in
        switch (r.status()) {
            case "reached" -> reached(w, f, r);
            case "segment" -> segment(w, f, r);
            default -> deadEnd(w, f, r, planner);
        }
    }

    /** False when the walk ended instead (the body is already where it wanted to be, or has nowhere to stand). */
    private boolean begin(Walk w, Frame f) {
        if (env.settled(w.goal, f)) {
            w.arrive();
            return false;
        }
        // In the air a fractional y with nothing under it gives the planner a start it cannot stand on,
        // and every plan dies at once. Wait for the landing; the clocks keep running, so a body that
        // never lands is a real stall.
        w.airborne = f.airborne();
        if (w.airborne) return false;
        if (!w.ends.read(env, w, f)) {
            noStand(w, f);
            return false;
        }
        w.progress.ends(w.ends.prices().keySet());
        Node start = StartNode.of(f.pose, f.body, f.geometry);
        PlanRequests.PlanInput in = new PlanRequests.PlanInput(env.live, start, w.destination(), w.rules, f.abilities(),
            f.body, w.edges.excluded(), w.favored, f.crowd().stanceCosts(), w.kept(), w.ends.prices());
        PlanRequests.Built built = PlanRequests.build(in);
        w.built = built;
        w.planner = built.planner();
        w.plans++;
        w.planId = env.id("plan");
        env.emit("plan_accepted", "plan_id", w.planId, "start", Orders.text(start), "goal", w.destination().centre().text(),
            "stands", w.ends.prices().size(), "node_limit", built.nodeLimit(), "edits", built.edits(),
            "place_supply", built.placeSupply(), "excluded", w.edges.excluded().size());
        return true;
    }

    /** No stand at all is a fact about the goal; none left is the end of a walk that tried them. */
    private void noStand(Walk w, Frame f) {
        if (w.ends.anyDropped()) {
            w.fail(GoToAction.UNREACHABLE);
            return;
        }
        StringBuilder why = new StringBuilder();
        if (w.ends.claims()) {
            env.stances.refusals(w.goal, f.crowd().occupied())
                .forEach((reason, n) -> why.append(why.length() == 0 ? "" : " ").append(reason).append('=').append(n));
        }
        w.noSpotWhy = why.toString();
        w.fail(GoToAction.NO_SPOT);
    }

    private void reached(Walk w, Frame f, RoutePlanner.Result r) {
        Cell stand = null;
        if (!(w.goal instanceof Goal.Near)) {
            Node last = r.route().getLast();
            stand = new Cell(last.x(), (int) Math.floor(last.y()), last.z());
            if (w.ends.lost(stand, env, f.tick)) {
                // Somebody claimed it while this plan searched: the next one knows its price.
                w.replan();
                return;
            }
        }
        follow(w, f, r, stand);
    }

    private void segment(Walk w, Frame f, RoutePlanner.Result r) {
        if (r.route().size() >= 2) {
            follow(w, f, r, null);
            return;
        }
        // A segment with nowhere to walk: the body is at the loaded edge and nothing new would load.
        w.motorReason = "segment_without_route";
        if (w.ends.dropUnloaded(f)) w.replan();
        else w.fail(GoToAction.UNREACHABLE);
    }

    /** False when the body left the route's start while the plan searched: it plans again from here. */
    private boolean follow(Walk w, Frame f, RoutePlanner.Result r, Cell stand) {
        RouteFeed feed = new RouteFeed(r);
        int at = feed.locate(StartNode.of(f.pose, f.body, f.geometry));
        if (at < 0) {
            w.replan();
            return false;
        }
        w.ends.aimAt(stand, env, f.tick);
        w.feed = feed;
        w.favored = feed.nodes();
        w.index = at;
        w.go(Walk.Phase.FOLLOW);
        return true;
    }

    /** The search is out of nodes, or of places to go: the second proves the goal unreachable, the first only that it is far. */
    private void deadEnd(Walk w, Frame f, RoutePlanner.Result r, RoutePlanner planner) {
        // No expansion at all is boxed in only when the start itself has no footing: the planner also gives up before
        // it begins for a goal that cannot be stood at, which says nothing about the body.
        w.boxedIn = planner.startStranded() || r.expanded() > 0 && r.expanded() <= BOXED_IN_EXPANSIONS;
        RoutePlanner.Partial partial = planner.partial();
        if (partial != null && w.progress.accepts(partial)) {
            env.emit("partial_route", "plan_id", w.planId, "from", partial.from(), "left", partial.left(),
                "by_line", partial.byLine(), "length", partial.result().route().size());
            if (follow(w, f, partial.result(), null) && w.progress.record()) w.clock.gained(f.tick);
            return;
        }
        if (planner.healthShortfall() > 0) {
            // A drop was refused for health alone: the way exists, so heal first (what the motor proved bad is not the cause).
            healing.begin(w, f, planner.healthShortfall());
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
        w.fail(GoToAction.UNREACHABLE);
    }
}
