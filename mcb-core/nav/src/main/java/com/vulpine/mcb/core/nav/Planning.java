package com.vulpine.mcb.core.nav;

import com.vulpine.mcb.body.RouteGeometry;
import com.vulpine.mcb.body.RouteMotor;
import com.vulpine.mcb.body.RoutePlanner;
import com.vulpine.mcb.body.RoutePlanner.Node;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeSet;

/**
 * The planner's life inside a walk: build one plan over all the goal's stands on the live world, give it
 * a slice per tick, and turn its verdict into a route to follow, a replan, or the end of the walk.
 */
final class Planning {
    /** How far up or down one stage of a long way through rock goes, and how far round its place it may end. */
    private static final int STAGE = 24, STAGE_RADIUS = 12, STAGE_HEIGHT = 4;
    /** How far to the side of the straight way a stage is dug. */
    private static final int SHAFT = 6;
    /** What a plan reads beyond the sides of its shaft: rock it can neither stand in nor cut. */
    private static final Map<String, Object> WALL = Map.of("block", "minecraft:bedrock", "state", "minecraft:bedrock",
        "fluid", "minecraft:empty", "replaceable", false, "properties", Map.of(), "collision_boxes", List.of(List.of(0.0, 0.0, 0.0, 1.0, 1.0, 1.0)));

    /** How many routes to the goal in a row are thrown away because blocks changed beside them while they were searched. */
    private static final int STALE_SEARCHES = 2;

    /** Nodes up to which a route to the goal is sooner searched again than asked what a change beside it did. */
    private static final int CHEAP = 1_000;

    private final Env env;
    private final Healing healing;
    private final Breathing breathing;
    private final Flying flying;

    Planning(Env env, Healing healing, Breathing breathing, Flying flying) {
        this.env = env;
        this.healing = healing;
        this.breathing = breathing;
        this.flying = flying;
    }

    void tick(Walk w, Frame f) {
        if (w.probe != null) {
            probe(w);
            return;
        }
        // Changes before the search began are in the map it reads; later ones may not be.
        if (w.planner != null) w.heard.addAll(env.changes);
        if (w.planner != null && w.input != null && w.stale < STALE_SEARCHES && w.planner.expanded() >= CHEAP) {
            Node start = w.input.start();
            Cell beside = w.heard.stream().filter(c -> touches(start, c)).findFirst().orElse(null);
            if (beside != null) {
                // The first steps are from ground that has changed: a search of thousands of nodes would find that out at its end.
                // (A short one is there at once: for bots that mine side by side beginning again gained nothing.)
                env.emit("plan_stale", "plan_id", w.planId, "cell", beside.text(), "why", "start", "cut", -1);
                w.planner = null;
                w.stale++;
                w.replan();
                return;
            }
        }
        if (w.planner == null && !begin(w, f)) return;
        RoutePlanner.Result r = w.planner.advance(w.terms.nodeLimit(), env.ports.budget().sliceDeadlineNanos());
        if (r.status().equals("searching")) return;
        env.emit("plan_finished", "plan_id", w.planId, "status", r.status(), "expanded", r.expanded(), "length", r.route().size());
        RoutePlanner planner = w.planner;
        w.planner = null;
        if (w.next != null) {
            overtaken(w, f, r);
            return;
        }
        w.lastPlan = r.status();
        boolean staged = w.staging;
        w.staging = false;
        if (staged && r.status().equals("reached")) {
            // A stage is walked to its end and the way to the goal planned on from there.
            if (follow(w, f, r, null)) {
                w.feed = w.feed.cutAt(w.feed.nodes().size() - 1);
                // Only a stage past all before it is a gain: one that broke off is tried again, and the clock ends that.
                if (w.stage > w.climbed || w.stage < w.sunk) w.clock.gained(f.tick);
                w.climbed = Math.max(w.climbed, w.stage);
                w.sunk = Math.min(w.sunk, w.stage);
                w.inStages = true;
            }
            return;
        }
        if (staged) {
            if (!w.wide) {
                w.wide = true;
                if (stage(w, f)) return;
            }
            // No way to the stage: the search for the goal itself says what is left to try.
            w.replan();
            w.unstaged = true;
            return;
        }
        w.boxedIn = false; // only the last plan counts: a body that got out of a pocket and then failed was not shut in
        switch (r.status()) {
            case "reached" -> reached(w, f, r);
            case "segment" -> {
                if (strays(w, f, r)) deadEnd(w, f, r, planner);
                else segment(w, f, r);
            }
            default -> deadEnd(w, f, r, planner);
        }
    }

    /** A place that moved no further than this from where a route ends is where it leads, more or less, in blocks and as a share of the way there. */
    private static final double NEARBY = 8, NEARBY_SHARE = 0.25;

    /**
     * The place moved on while this searched. When it is still about where the route ends the body walks it, the way on from its
     * end searched meanwhile; else it plans again. Somebody who walks on faster than each search takes would have the body stand
     * there for good (8 seconds in a pond, December 30), so after one search for nothing any route that ends nearer them is walked.
     */
    private void overtaken(Walk w, Frame f, RoutePlanner.Result r) {
        boolean leads = !w.staging && r.status().equals("reached") && r.route().size() > 1;
        double left = leads ? distance(r.route().getLast(), w.next.centre()) : 0, whole = f.pose.distanceTo(w.next.centre());
        leads &= left <= nearby(whole) || w.overtaken > 0 && left < whole;
        w.head(f.tick);
        if (leads && !env.settled(w.goal, f) && w.ends.read(env, w, f)) {
            w.overtaken = 0;
            w.lastPlan = r.status();
            w.probe = null;
            if (follow(w, f, r, null)) w.feed = w.feed.cutAt(w.feed.nodes().size() - 1);
            return;
        }
        w.overtaken++;
        w.replan();
    }

    /** How far a place so many blocks away may move and still be about where it was. */
    static double nearby(double away) { return Math.max(NEARBY, away * NEARBY_SHARE); }

    static double distance(Node n, Cell c) { return Math.sqrt(Math.pow(n.x() - c.x(), 2) + Math.pow(n.y() - c.y(), 2) + Math.pow(n.z() - c.z(), 2)); }

    /** The cell is in the way of a body that steps off {@code start}, or under it there. */
    private static boolean touches(Node start, Cell c) {
        return Math.abs(c.x() - start.x()) + Math.abs(c.z() - start.z()) <= 1 && c.y() >= start.y() - 1 && c.y() <= start.y() + 1;
    }

    /** False when the walk ended instead (the body is already where it wanted to be, or has nowhere to stand) or takes to the air. */
    private boolean begin(Walk w, Frame f) {
        w.dropPrefetch("replanned"); // a search from where the body is supersedes one from where it was headed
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
        if (flying.begin(w, f)) return false;
        if (w.inStages && !w.unstaged && steep(w, f) && stage(w, f)) return true;
        PlanRequests.PlanInput in = fromHere(w, f);
        take(w, in, PlanRequests.search(in, env.ports.budget().sliceDeadlineNanos()));
        return true;
    }

    /**
     * One slice of a search from where a walking body is: when that is all it takes, it is the walk's plan and the PLAN
     * phase carries on with it this tick. False, the search thrown away and the walk as it was, when it takes longer:
     * by then the body would have walked on from where the search began.
     */
    boolean atOnce(Walk w, Frame f) {
        PlanRequests.PlanInput in = fromHere(w, f);
        PlanRequests.Built built = PlanRequests.search(in, env.ports.budget().sliceDeadlineNanos());
        RoutePlanner.Result r = built.planner().advance(built.terms().nodeLimit(), env.ports.budget().sliceDeadlineNanos());
        if (r.status().equals("searching")) return false;
        env.ports.motor().cancel("redirected");
        w.replan();
        take(w, in, built);
        return true;
    }

    private PlanRequests.PlanInput fromHere(Walk w, Frame f) {
        return new PlanRequests.PlanInput(env.live, StartNode.of(f.pose, f.body, f.geometry), w.destination(), w.rules,
            w.onFoot ? f.abilities().onFoot() : f.abilities(), f.body, w.edges.excluded(), w.favored, f.crowd().stanceCosts(), w.kept(), w.ends.prices(),
            env.history.costs());
    }

    /** This search is the walk's plan from now on. */
    private void take(Walk w, PlanRequests.PlanInput in, PlanRequests.Built built) {
        w.progress.ends(w.ends.prices().keySet());
        w.input = in;
        w.terms = built.terms();
        w.planner = built.planner();
        w.heard.clear();
        w.plans++;
        w.planId = env.id("plan");
        accepted("plan_accepted", w, w.planId, in, built);
    }

    /**
     * What a new search was asked: {@code plan_accepted} for one the body stands and waits on,
     * {@code route_prefetch_started} for one searched on the way ({@link Prefetching}), with {@code more} after.
     */
    void accepted(String event, Walk w, String planId, PlanRequests.PlanInput in, PlanRequests.Built built, Object... more) {
        List<Object> pairs = new ArrayList<>(List.of("plan_id", planId, "start", Orders.text(in.start()),
            "goal", in.target().centre().text(), "stands", in.ends().size(), "node_limit", built.nodeLimit(),
            "edits", built.edits(), "place_supply", built.placeSupply(), "excluded", w.edges.excluded().size(),
            "remembered", in.edgeCosts().size()));
        pairs.addAll(List.of(more));
        env.emit(event, pairs.toArray());
    }

    /**
     * No stand at all is a fact about the goal; none left is the end of a walk that tried them. Unless other jobs' cells
     * are why: when allowing them gives stands, the relaxed search to those stands is the evidence, as after a dead end.
     */
    private void noStand(Walk w, Frame f) {
        String reason = noStandReason(w, f);
        if (w.rules.hasOthers() && !w.probed) {
            SortedMap<Cell, Double> stands = w.ends.withoutOthers(env, w, f);
            if (!stands.isEmpty()) {
                Node start = StartNode.of(f.pose, f.body, f.geometry);
                Goal.Near target = Goal.near(Ends.nearest(stands, f).orElseThrow(), 0);
                startProbe(w, new PlanRequests.PlanInput(env.live, start, target, w.rules.withoutOthers(), f.abilities(),
                    f.body, w.edges.excluded(), w.favored, f.crowd().stanceCosts(), w.kept(), stands, env.history.costs()), reason);
                return;
            }
        }
        w.fail(reason);
    }

    private String noStandReason(Walk w, Frame f) {
        if (w.ends.anyDropped()) return GoToAction.UNREACHABLE;
        StringBuilder why = new StringBuilder();
        if (w.ends.claims()) {
            env.stances.refusals(w.goal, f.crowd().occupied())
                .forEach((reason, n) -> why.append(why.length() == 0 ? "" : " ").append(reason).append('=').append(n));
        }
        w.noSpotWhy = why.toString();
        return GoToAction.NO_SPOT;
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

    /** Blocks further from the goal than it began that a route through unseen country may end, for one of a crew. */
    private static final double STRAY = 32;

    /**
     * One of a crew on a wide site, whose goal it can see, is led out of the known world: there is no way in what it knows,
     * and what the planner hopes for beyond is no way to a floor of the building. It hears that there is none, and its job
     * puts up a tower.
     */
    private static boolean strays(Walk w, Frame f, RoutePlanner.Result r) {
        if (!w.rules.onFootFirst() || r.route().isEmpty() || w.input == null) return false;
        Cell goal = w.input.target().centre();
        if (f.facts.cell(goal.x(), goal.y(), goal.z()) == null) return false;
        Node from = r.route().get(0), to = r.route().get(r.route().size() - 1);
        return Math.hypot(to.x() - goal.x(), to.z() - goal.z()) > Math.hypot(from.x() - goal.x(), from.z() - goal.z()) + STRAY;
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

    private static boolean water(Frame f, Node n) {
        var p = new RouteMotor.Point(n.x(), n.y(), n.z());
        return f.geometry.swimSurface(p) || f.geometry.submergedStance(p);
    }

    /** False when the body left the route's start while the plan searched: it plans again from here. */
    private boolean follow(Walk w, Frame f, RoutePlanner.Result r, Cell stand) {
        RouteFeed feed = new RouteFeed(r);
        Node here = StartNode.of(f.pose, f.body, f.geometry);
        int at = f.pose.onGround() ? feed.locate(here) : feed.locateAfloat(here, n -> water(f, n));
        if (at < 0) {
            w.replan();
            return false;
        }
        List<Cell> near = new ArrayList<>();
        for (Cell c : w.heard) if (feed.ahead(c, at)) near.add(c);
        w.heard.clear();
        if (!near.isEmpty()) {
            // Blocks changed beside this route while it was searched. A route that reaches its goal is cheap to search
            // again, and is: nothing near it is trusted. A partial route cost the whole node limit (4 s with the body
            // standing still), so it is asked what the change did, edge by edge as a route being walked is: what still
            // holds is walked, and where it broke the way is cut, so the body walks up to the break while the rest is
            // planned again from there. (Python kept a partial plan's tail the same way: `_committed`.)
            // So is a route to the goal after it was searched again for nothing: beside a teammate digging along the way
            // the next search would be as stale as the last, and the body would stand there until its walk is given up.
            // And one that took as long to find as a partial one is no cheaper than that.
            RouteFeed.Break broken = !feed.partial() && r.expanded() < CHEAP && w.stale < STALE_SEARCHES ? new RouteFeed.Break(-1, "near")
                : w.input == null ? new RouteFeed.Break(-1, "unplanned")
                : feed.firstBreak(near, at, Following.holds(w.input));
            if (broken != null) {
                boolean walkable = broken.edge() > at;
                env.emit("plan_stale", "plan_id", w.planId, "cell", near.get(0).text(), "why", broken.why(),
                    "cut", walkable ? broken.edge() : -1);
                if (!walkable) {
                    w.stale++;
                    w.replan();
                    return false;
                }
                feed = feed.cutAt(broken.edge());
                stand = null;
            }
        }
        w.stale = 0;
        w.unstaged = false;
        w.wide = false;
        w.ends.aimAt(stand, env, f.tick);
        w.feed = feed;
        w.favored = feed.nodes();
        w.index = at;
        w.go(Walk.Phase.FOLLOW);
        return true;
    }

    /** The search is out of nodes, or of places to go: the second proves the goal unreachable, the first only that it is far. */
    private void deadEnd(Walk w, Frame f, RoutePlanner.Result r, RoutePlanner planner) {
        // Shut in: no footing to start from, or every move the body has was tried and none leads out of the ground round
        // it. A drop refused for health or a dive refused for breath is a matter of recovery or water depth, not enclosure.
        w.boxedIn = planner.startStranded() || (planner.healthShortfall() == 0 && planner.airShortfall() == 0
            && !planner.diveTooDeep() && planner.enclosed());
        boolean outOfNodes = r.status().equals("incomplete");
        if (outOfNodes && steep(w, f) && stage(w, f)) return;
        RoutePlanner.Partial partial = planner.partial();
        if (partial != null && w.progress.accepts(partial)) {
            env.emit("partial_route", "plan_id", w.planId, "from", partial.from(), "left", partial.left(),
                "by_line", partial.byLine(), "length", partial.result().route().size());
            if (follow(w, f, partial.result(), null) && w.progress.record()) w.clock.gained(f.tick);
            return;
        }
        if (w.onFoot) { // no way on foot, or none any more: from here with all it can do
            w.onFoot = false;
            w.replans++;
            w.again = true;
            return;
        }
        if (outOfNodes && (onFoot(w, f) || stage(w, f))) return;
        if (planner.healthShortfall() > 0) {
            // A drop was refused for health alone: the way exists, so heal first (what the motor proved bad is not the cause).
            healing.begin(w, f, planner.healthShortfall());
            return;
        }
        if (planner.airShortfall() > 0) {
            breathing.begin(w, f, planner.airShortfall());
            return;
        }
        if (planner.diveTooDeep()) {
            w.motorReason = Breathing.TOO_DEEP;
            w.fail(GoToAction.UNREACHABLE);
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
        if (w.rules.hasOthers() && w.terms != null && w.terms.touchedOthers().getAsBoolean() && !w.probed && w.deadEnd().equals(GoToAction.UNREACHABLE)) {
            PlanRequests.PlanInput in = w.input;
            startProbe(w, new PlanRequests.PlanInput(in.reader(), in.start(), in.target(), in.rules().withoutOthers(),
                in.abilities(), in.body(), w.edges.excluded(), in.favored(), in.stanceCosts(), in.kept(), in.ends(),
                in.edgeCosts()),
                GoToAction.UNREACHABLE);
            return;
        }
        w.fail(w.deadEnd());
    }

    /**
     * Between the parts of a machine, or in any maze, a search that may dig and build at every step runs out of nodes close to
     * where it began, while the way round is all there: the same search with nothing dug or built sees it. Once for each walk.
     */
    private boolean onFoot(Walk w, Frame f) {
        if (w.footed || w.terms == null || !w.terms.edits()) return false;
        w.footed = true;
        w.onFoot = true;
        PlanRequests.PlanInput in = fromHere(w, f);
        take(w, in, PlanRequests.build(in));
        return true;
    }

    /**
     * A way up or down through more rock than one search gets through is made in stages, as a player digs a staircase from
     * landing to landing and a shaft bit by bit (Python's {@code Digger.climb} and {@code descend}): the next plan goes to
     * anywhere round a place {@link #STAGE} blocks up or down on the way. An order that failed on a stage says nothing of the
     * stage: it is planned again round the edge that failed. False when the goal is not that far, or the last stage could
     * not be reached.
     */
    private boolean stage(Walk w, Frame f) {
        Cell from = f.pose.cell(), to = w.destination().centre();
        int rise = to.y() - from.y();
        // The last stage ends just short of the goal's height: from there the search for the goal itself is a short one.
        int step = Math.min(STAGE, Math.abs(rise) - STAGE_HEIGHT), at = from.y() + Integer.signum(rise) * step;
        if (w.unstaged || step < 2 * STAGE_HEIGHT) return false;
        w.stage = at;
        double part = step / (double) Math.abs(rise);
        Cell landing = new Cell(from.x() + (int) Math.round((to.x() - from.x()) * part), at, from.z() + (int) Math.round((to.z() - from.z()) * part));
        PlanRequests.PlanInput goal = fromHere(w, f);
        PlanRequests.PlanInput in = new PlanRequests.PlanInput(w.wide ? goal.reader() : shaft(goal.reader(), from, landing), goal.start(), Goal.near(landing, w.wide ? STAGE_RADIUS : SHAFT, STAGE_HEIGHT), goal.rules(),
            goal.abilities(), goal.body(), goal.excluded(), goal.favored(), goal.stanceCosts(), goal.kept(),
            java.util.Collections.emptySortedMap(), goal.edgeCosts());
        take(w, in, PlanRequests.build(in));
        w.staging = true;
        return true;
    }

    /**
     * The world with nothing in it but the rock close round the straight way: what the body digs there is its own shaft or
     * staircase. With the caves in view every stage led through them, down streams that carried the body off (live run
     * 20261224T004232749618Z). Fluids stay as they are, for what lies beside them is not to be cut.
     */
    private RouteGeometry.Reader shaft(RouteGeometry.Reader world, Cell from, Cell to) {
        int west = Math.min(from.x(), to.x()) - SHAFT, east = Math.max(from.x(), to.x()) + SHAFT;
        int north = Math.min(from.z(), to.z()) - SHAFT, south = Math.max(from.z(), to.z()) + SHAFT;
        return (x, y, z) -> x < west || x > east || z < north || z > south ? WALL : world.cell(x, y, z);
    }

    /**
     * The goal is more up or down than off to the side: a shaft or a staircase of its own is the way. A long dig is priced
     * dearer with every block of it, so a search that ran out of nodes on one would rather send the body round through the
     * caves (live, to diamonds 46 below by a spider's den in run 20261224T000124577636Z, and home from diamonds to 130
     * blocks off, where the chest was no longer loaded, in 20261224T001106069021Z).
     */
    private static boolean steep(Walk w, Frame f) {
        Cell from = f.pose.cell(), to = w.destination().centre();
        return Math.abs(from.y() - to.y()) >= Math.hypot(to.x() - from.x(), to.z() - from.z());
    }

    /**
     * Only on a failure: the same search with other jobs' cells allowed. If it reaches, those cells are why the walk
     * failed, and the evidence is the cells it would edit. Nothing is guessed from the failure alone: when the relaxed
     * search edits none of theirs, the walk fails as it would have ({@code unblamed}).
     */
    private void startProbe(Walk w, PlanRequests.PlanInput relaxed, String unblamed) {
        w.probed = true;
        w.unblamed = unblamed;
        PlanRequests.Built built = PlanRequests.build(relaxed);
        w.probe = built.planner();
        w.probeLimit = built.nodeLimit();
    }

    private void probe(Walk w) {
        RoutePlanner.Result r = w.probe.advance(w.probeLimit, env.ports.budget().sliceDeadlineNanos());
        if (r.status().equals("searching")) return;
        w.probe = null;
        Set<Cell> theirs = new TreeSet<>();
        if (r.status().equals("reached")) {
            for (RoutePlanner.Edit e : r.steps()) {
                for (int[] c : e.breaks()) owned(w, theirs, c);
                for (int[] c : e.places()) owned(w, theirs, c);
            }
        }
        env.emit("plan_probe", "plan_id", w.planId, "status", r.status(), "others", theirs.size());
        if (theirs.isEmpty()) {
            w.fail(w.unblamed);
            return;
        }
        w.othersCells = theirs;
        w.fail(GoToAction.OTHERS_CELLS);
    }

    private static void owned(Walk w, Set<Cell> into, int[] c) {
        Cell cell = new Cell(c[0], c[1], c[2]);
        if (w.rules.others().test(cell)) into.add(cell);
    }
}
