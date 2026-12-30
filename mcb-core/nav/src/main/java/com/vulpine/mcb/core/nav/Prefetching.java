package com.vulpine.mcb.core.nav;

import com.vulpine.mcb.body.RoutePlanner;
import com.vulpine.mcb.body.RoutePlanner.Node;
import com.vulpine.mcb.core.world.Cell;
import java.util.Set;

/**
 * Plans the next route while the body walks the one it has, as a driver's GPS plans past the next junction. A route that
 * ends short of the goal (partial, at the edge of what is loaded, or cut where the world broke it) has the plan from its
 * last node searched on the way, a slice a tick, in the time the walking body leaves the planner idle. At the end of the
 * route that plan is taken up where it got to ({@link #adopt}) instead of the body standing still for a whole new search:
 * a partial route's search is the whole node limit, 4 s at 63 nodes a tick. Python did the same
 * ({@code navigation_segmented.py} {@code _start_prefetch} / adoption, at 18450385^).
 *
 * <p>Only one thread of control: the walk still owns the plan. A prefetch is a search the walk may take up, never a
 * second walk; whatever replans the walk (a failed order, a break in the route) drops it. A walk sent to another place
 * drops it too, and has the way to that place searched from where it leaves its route ({@link Following#turnAhead}).
 */
final class Prefetching {
    private final Env env;
    private final Planning planning;

    Prefetching(Env env, Planning planning) {
        this.env = env;
        this.planning = planning;
    }

    /** Once a tick, after the walk's own phases: report a drop, then start or advance the search on the way. */
    void tick(Walk w, Frame f) {
        report(w);
        if (w.ending != null || w.phase != Walk.Phase.FOLLOW) return;
        Walk.Prefetch p = w.prefetch;
        if (p != null) {
            // Changes before its search began are in the map it reads; later ones may not be.
            p.heard.addAll(env.changes);
        } else {
            if (!due(w)) return;
            p = start(w, f);
        }
        RoutePlanner.Result r = p.planner.advance(p.terms.nodeLimit(), env.ports.budget().sliceDeadlineNanos());
        p.expanded = r.expanded();
    }

    /**
     * The route is over and the body is where the search on the way began: the walk takes that search up as its plan
     * and Planning carries on with it (it may be finished already). False, the search dropped, when the body is
     * somewhere else, already there, or the stands it was searched to are not all stands any more: the walk plans afresh.
     */
    boolean adopt(Walk w, Frame f) {
        Walk.Prefetch p = w.prefetch;
        if (p == null) return false;
        String why = refused(w, f, p);
        if (!why.isEmpty()) {
            w.dropPrefetch(why);
            report(w);
            return false;
        }
        w.prefetch = null;
        w.progress.ends(w.ends.prices().keySet());
        w.planner = p.planner;
        w.terms = p.terms;
        w.input = p.input;
        w.planId = p.planId;
        w.heard.clear();
        w.heard.addAll(p.heard);
        w.probe = null;
        w.probed = false;
        w.clearing = false;
        w.idle();
        env.emit("route_prefetch_adopted", "plan_id", p.planId, "expanded", p.expanded);
        w.go(Walk.Phase.PLAN);
        return true;
    }

    /** Why the search on the way cannot be the walk's plan from here; "" when it can. */
    private String refused(Walk w, Frame f, Walk.Prefetch p) {
        if (!RouteFeed.sameSpot(p.start(), StartNode.of(f.pose, f.body, f.geometry))) return "off_route";
        if (env.settled(w.goal, f)) return "settled";
        if (!w.ends.read(env, w, f)) return "no_stand";
        // New stands do not spoil it (the next plan knows them); a stand it may end on that is gone does.
        Set<Cell> now = w.ends.prices().keySet();
        if (!now.containsAll(p.input.ends().keySet())) return "stands_changed";
        return "";
    }

    /**
     * A route that does not reach the goal, cut or long enough to be worth it, that changes nothing on the way: the world past
     * an edit still to make is not the world the search would read (the walk's own edits are never heard as changes).
     */
    private static boolean due(Walk w) {
        RouteFeed feed = w.feed;
        return feed != null && w.input != null && !feed.reached() && (feed.cut() || feed.nodes().size() >= 3)
            && !feed.editsFrom(w.index);
    }

    private Walk.Prefetch start(Walk w, Frame f) {
        Node start = w.feed.last();
        PlanRequests.PlanInput in = new PlanRequests.PlanInput(env.live, start, w.destination(), w.rules, f.abilities(),
            f.body, w.edges.excluded(), w.feed.nodes(), f.crowd().stanceCosts(), w.kept(), w.ends.prices(),
            env.history.costs());
        PlanRequests.Built built = PlanRequests.search(in, env.ports.budget().sliceDeadlineNanos());
        Walk.Prefetch p = new Walk.Prefetch(built, in, env.id("plan"));
        w.prefetch = p;
        w.plans++;
        planning.accepted("route_prefetch_started", w, p.planId, in, built, "from", w.index, "length", w.feed.nodes().size());
        return p;
    }

    /** Names the search on the way the walk dropped since the last report, and why. */
    void report(Walk w) {
        if (w.droppedId == null) return;
        env.emit("route_prefetch_dropped", "plan_id", w.droppedId, "why", w.droppedWhy);
        w.droppedId = null;
        w.droppedWhy = null;
    }
}
