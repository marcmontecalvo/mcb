package com.vulpine.mcb.core.nav;

import com.vulpine.mcb.body.Breath;
import com.vulpine.mcb.body.CutRule;
import com.vulpine.mcb.body.HandOpened;
import com.vulpine.mcb.body.RouteMotor;
import com.vulpine.mcb.body.RoutePlanner;
import com.vulpine.mcb.body.RoutePlanner.Node;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.Pose;
import com.vulpine.mcb.core.item.ItemIds;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Entity;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * Walks the planned route through the motors: hands over one order at a time (a window of
 * walking, a step, a leap, a centring), reads the motor's verdict back, and turns it into the
 * next order, a replan with the failing edge excluded, or arrival.
 */
final class Following {
    /** A body at the end of its route has stopped sliding well before this many ticks. */
    private static final int REST_TICKS = 10;
    /** A floating body is up and down again within this. */
    private static final int BOB_TICKS = 30;
    /** How many steps ahead a harmful cloud stops the walk for a new plan. */
    private static final int CLOUD_STEPS = 8;
    /** The centring motor lets go inside its radius, still sliding, and can end outside it: a stand is worth another go. */
    private static final int CENTRINGS = 3;
    /** The motors' refusal when the body's health no longer allows a planned drop. */
    private static final String HURT = "route_drop_hurts";
    /** An edit not made, or not made to its end: somebody owns its cells now. */
    static final String TAKEN = GoToAction.CELLS_TAKEN;
    /**
     * A walk whose place moved leaves its route within this many steps: about 1.5 s at a sprint, longer than a search to
     * a place in sight takes at 10 ms a tick, and little to walk back when the new way leaves the old one early.
     */
    private static final int TURN_REACH = 8;
    private final Env env;
    private final Breathing breathing;
    private final Prefetching prefetching;
    private final Flying flying;
    private final Riding riding;
    /** The step order the motor is working on and how many blocks it had edited when last read. */
    private String stepOrder = "";
    private int stepEdits;

    Following(Env env, Breathing breathing, Prefetching prefetching, Flying flying) {
        this.env = env;
        this.breathing = breathing;
        this.prefetching = prefetching;
        this.flying = flying;
        this.riding = new Riding(env);
    }

    void tick(Walk w, Frame f) {
        w.nearer(f.tick);
        if (breathEmergency(w, f)) return;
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
            case LEAP -> leap(w, f, s);
            case TIDE -> { if (riding.tick(w, f, s)) next(w, f); }
            default -> throw new IllegalStateException("following with " + w.kind);
        }
    }

    // What to hand the motor next.

    private void next(Walk w, Frame f) {
        if (toolsChanged(w, f)) return;
        // Out from under the trees or the rock by now, perhaps.
        if (w.index > 0 && flying.begin(w, f)) return;
        if (refillBeforeDive(w, f, w.index)) return;
        if (riding.begin(w, f, w.index)) return;
        switch (w.feed.next(w.index)) {
            case RouteFeed.Walk walk -> {
                RouteOrder order = Orders.route(env.id("route"), walk.points(), w.rules, f.body);
                String refusal = env.ports.motor().startRoute(order);
                if (refusal.isEmpty()) {
                    w.order(Walk.Kind.ROUTE, order.id());
                    w.from = walk.from();
                    w.to = walk.to();
                } else {
                    refused(w, f, refusal, walk.from(), walk.to());
                }
            }
            case RouteFeed.Edit e -> {
                if (taken(w, e.edit())) {
                    w.motorReason = TAKEN;
                    w.hindered(TAKEN);
                    w.replans++;
                    w.replan();
                    return;
                }
                edit(w, f, e.edit(), e.from());
            }
            case RouteFeed.Jump j -> {
                LeapOrder order = Orders.leap(env.id("leap"), j.kind(), w.feed.node(j.from()), w.feed.node(j.from() + 1), w.rules, f.body);
                String refusal = env.ports.motor().startLeap(order);
                if (refusal.isEmpty()) {
                    w.order(Walk.Kind.LEAP, order.id());
                    w.from = j.from();
                } else {
                    refused(w, f, refusal, j.from(), j.from() + 1);
                }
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

    /**
     * The route's cuts were priced with the tools the body held when it was planned. A tool that broke (or one picked
     * up) on the way changes what the rest costs, so a player rethinks the way from here rather than hand-cutting
     * stone at a pickaxe's price: the walk plans again with what the body holds now.
     */
    private boolean toolsChanged(Walk w, Frame f) {
        Map<String, String> planned = w.input.abilities().tools(), now = f.abilities().tools();
        if (planned.equals(now)) return false;
        Set<String> lost = new TreeSet<>(planned.values()), gained = new TreeSet<>(now.values());
        lost.removeAll(now.values());
        gained.removeAll(planned.values());
        env.emit("abilities_changed", "lost", String.join(",", lost), "gained", String.join(",", gained));
        w.replans++;
        w.replan();
        return true;
    }

    /** Hands the motor one edit step. A refusal is handled like any other: what is there is looked at, the way is cut or avoided. */
    private void edit(Walk w, Frame f, RoutePlanner.Edit edit, int from) {
        StepOrder order = Orders.step(env.id("step"), edit, w.rules, f.abilities(), w.kept());
        // Remember what the cells were: the job may have to put them back.
        Map<Cell, String> before = new LinkedHashMap<>();
        for (Cell c : order.breaks()) before.put(c, env.ports.terrain().world().state(c));
        String refusal = env.ports.motor().startStep(order);
        if (!refusal.isEmpty()) {
            refused(w, f, refusal, from, from + 1);
            return;
        }
        w.priorStates = before;
        w.order(Walk.Kind.STEP, order.id());
        w.edit = edit;
        w.from = from;
    }

    private void start(Walk w, Walk.Kind kind, String id, String refusal) {
        if (!refusal.isEmpty()) {
            w.refused(refusal);
            return;
        }
        w.order(kind, id);
    }

    // A failed order: the map was wrong about one spot.

    /** What a look at an order's cells found: the cell, what is there, the route index of the node it belongs to. */
    private record Seen(Cell cell, String state, int at) { }

    /**
     * The motor would not take the order. What a player does: look at what is really there, cut it if it can be cut,
     * otherwise leave the edges out of the next plan. When no way is left the walk ends REFUSED naming the spot.
     */
    private void refused(Walk w, Frame f, String code, int from, int to) {
        w.motorReason = code;
        env.emit("order_refused", "reason", code, "from", Orders.text(w.feed.node(from)), "to", Orders.text(w.feed.node(to)));
        w.hindered(GoToAction.REFUSED);
        if (cleared(w, f, code, from, to)) return;
        w.replans++;
        for (int i = from; i < to; i++) w.edges.exclude(w.feed.node(i), w.feed.node(i + 1));
        w.replan();
    }

    /**
     * Looks at what is really there between two route nodes after the motor failed or refused them, and starts cutting it
     * when it can be cut. False when nothing was cut (the caller avoids the edges). The spot is kept to be named if the
     * walk ends before an order finishes.
     */
    private boolean cleared(Walk w, Frame f, String code, int from, int to) {
        Seen seen = look(w, f, from, to);
        w.trouble = seen == null ? Orders.text(w.feed.node(to)) : seen.cell().text() + " " + seen.state();
        if (seen == null) return false;
        env.emit("spot_looked", "reason", code, "cell", seen.cell().text(), "state", seen.state());
        // A wooden door, gate or hatch is opened, not broken: the body opens what it comes to; the map reads it open.
        if (opensFirstTime(w, seen)) {
            env.emit("spot_opened", "cell", seen.cell().text(), "state", seen.state());
            w.replan();
            return true;
        }
        // A cut that fails is not cut again: the edges are avoided instead.
        // Only the edge the body stands at the start of is cut: from further along it would be a walk to the spot first.
        if (w.clearing || seen.at() - 1 != from || !clearable(w, f, seen)) return false;
        w.clearing = true;
        w.idle();
        int at = seen.at();
        RoutePlanner.Edit cut = new RoutePlanner.Edit(w.feed.node(at - 1), w.feed.node(at),
            List.of(new int[] {seen.cell().x(), seen.cell().y(), seen.cell().z()}), List.of(), "step", List.of());
        edit(w, f, cut, at - 1);
        if (w.kind == Walk.Kind.STEP) env.emit("spot_cleared", "cell", seen.cell().text(), "state", seen.state());
        return true; // a refusal of the cut itself was handled like any other
    }

    /**
     * Two bodies wedged in a 1x1 scaffolding shaft bounce back up whenever they sneak (vanilla climbable + wall
     * collision). Once exclusions have been cleared (no alternate route out), break the scaffolding cell directly
     * beneath to drop onto the standable support below it.
     */
    private boolean clearedScaffoldShaft(Walk w, Frame f, Node[] edge, int from) {
        if (w.clearing || !f.abilities().mayBreak()) return false;
        Node a = edge[0], b = edge[1];
        if (a.x() != b.x() || a.z() != b.z() || a.y() != Math.rint(a.y()) || a.y() - b.y() != 1) return false;
        if ((int) Math.floor(f.pose.x()) != a.x() || (int) Math.floor(f.pose.z()) != a.z()
            || f.pose.y() < b.y() - 0.2 || f.pose.y() > a.y() + 0.2) return false;
        Cell below = new Cell(b.x(), (int) b.y(), b.z());
        String state = env.ports.terrain().world().state(below);
        if (state == null || !BlockState.parse(state).name().equals(ItemIds.SCAFFOLDING)) return false;
        if (!clearable(w, f, new Seen(below, state, from + 1))) return false;
        if (!f.geometry.standable(new RouteMotor.Point(b.x(), b.y(), b.z()))) return false;
        w.clearing = true;
        w.idle();
        RoutePlanner.Edit cut = new RoutePlanner.Edit(a, b,
            List.of(new int[] {below.x(), below.y(), below.z()}), List.of(), "downward", List.of());
        edit(w, f, cut, from);
        if (w.kind == Walk.Kind.STEP) env.emit("spot_cleared", "cell", below.text(), "state", state);
        return true;
    }

    /**
     * The first cell of the nodes ahead (feet, head, a hatch in the floor) that holds something the body cannot be
     * in or on: what the map said was open and is not. Null when there is nothing but air.
     */
    private Seen look(Walk w, Frame f, int from, int to) {
        var world = env.ports.terrain().world();
        for (int i = from + 1; i <= to; i++) {
            Node n = w.feed.node(i);
            if (f.geometry.climbable(new RouteMotor.Point(n.x(), n.y(), n.z()))) continue;
            int y = (int) Math.floor(n.y());
            for (int dy : new int[] {0, 1, -1}) {
                Cell c = new Cell(n.x(), y + dy, n.z());
                String state = world.state(c);
                if (state == null || BlockState.isAir(state) || env.ports.terrain().blocks().liquid(state)) continue;
                if (dy < 0 && !state.contains("trapdoor")) continue;
                return new Seen(c, state, i);
            }
        }
        return null;
    }

    /** A hand-opened cell the walk does not keep shut, the first time a refusal points at it. */
    private static boolean opensFirstTime(Walk w, Seen seen) {
        String block = BlockState.parse(seen.state()).name();
        return HandOpened.opensByHand(block) && !"true".equals(BlockState.parse(seen.state()).property("open"))
            && !w.rules.keepShut().contains(seen.cell()) && w.opening.add(seen.cell());
    }

    /** A cell the body may cut: on its ability list, not a foothold it placed or a target, not protected, not somebody else's. */
    private boolean clearable(Walk w, Frame f, Seen seen) {
        String block = BlockState.parse(seen.state()).name();
        Cell c = seen.cell();
        return f.abilities().breakCosts().containsKey(block) && !w.kept().contains(c) && !w.rules.protectedCells().contains(c)
            && !w.rules.others().test(c);
    }


    /**
     * The route is over. A segment, partial or cut route is planned on from here: with the plan searched on the way when
     * the body stands where it began, else afresh. A complete one must also pass the arrival check.
     */
    private void end(Walk w, Frame f) {
        if (!w.feed.reached()) {
            // Still coming down off the last edge: where it lands is where the plan on the way is checked against.
            if (w.prefetch != null && f.airborne()) return;
            if (w.feed.partial()) w.progress.walked();
            if (prefetching.adopt(w, f)) return;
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
        // A floating body bobs over and under where it may stop: it is given a bob to be seen there.
        if (!(w.goal instanceof Goal.Reach) && f.body.inWater() && !f.pose.onGround() && w.resting++ < BOB_TICKS) return;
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
                    walked(w, w.lastNext, s.nextIndex());
                    w.lastNext = s.nextIndex();
                    w.advanced(f.tick);
                    if (riding.begin(w, f, w.from + s.nextIndex() - 1)) return; // it swam out to where the water opens
                }
                if (changedAhead(w, s)) {
                    env.ports.motor().cancel("world_changed");
                    w.replan();
                } else if (cloudAhead(w, f, s)) {
                    env.ports.motor().cancel("harmful_cloud");
                    w.replan();
                } else if (refillBeforeDive(w, f, Math.min(w.feed.nodes().size() - 1, w.from + Math.max(0, s.nextIndex() - 1)))) {
                    return;
                } else if (settledToStop(w, f)) {
                    // Close enough already: do not walk on to the end of the window.
                    env.ports.motor().cancel("arrived");
                    env.emit("native_route_finished", "route_id", s.id(), "state", "cancelled", "reason", "arrived");
                    w.idle();
                    w.arrive();
                }
            }
            case DONE -> {
                routeFinished(s);
                walked(w, w.lastNext, w.to - w.from + 1);
                w.advanced(f.tick);
                w.passed();
                w.index = w.to;
                w.idle();
                next(w, f);
            }
            default -> replanAfter(w, f, s);
        }
    }

    /**
     * The motor got past route points [fromPoint, toPoint): the edges into them were walked safely, so the body's
     * history forgives them. points[0] is the start, so the edge into point p runs from feed node from+p-1 to from+p.
     */
    private static void walked(Walk w, int fromPoint, int toPoint) {
        for (int p = Math.max(fromPoint, 1); p < toPoint && p <= w.to - w.from; p++) {
            w.edges.walked(w.feed.node(w.from + p - 1), w.feed.node(w.from + p));
        }
    }

    /**
     * A harmful cloud the plan did not know of lies on the next steps: the dragon breathed on the way, or a cloud grew.
     * One the plan did know of is walked through, for the planner found nothing shorter round it.
     */
    private boolean cloudAhead(Walk w, Frame f, MotorStatus s) {
        List<Node> nodes = w.feed.nodes();
        int next = w.from + Math.max(0, s.nextIndex() - 1);
        for (int i = next; i < Math.min(nodes.size(), next + CLOUD_STEPS); i++) {
            Node n = nodes.get(i);
            if (!f.crowd().inCloud(n)) continue;
            long key = RoutePlanner.key(n.x(), (int) Math.floor(n.y() + 1e-6), n.z());
            if (w.input == null || w.input.stanceCosts().getOrDefault(key, 0.0) < Crowd.CLOUD_COST) return true;
        }
        return false;
    }

    /**
     * Cells next to the way still to walk changed (changes made by our own steps never get here): the route stops only
     * when they broke it within the stretch the motor walks now. Each edge they touch is asked again of the planner over
     * the live world. A break past that stretch cuts the route there and the body walks on, as a GPS reroutes past a
     * closed road without stopping the car: the rest is planned from the cut while the body walks up to it. A change
     * that freed an edge or a stand the walk had given up on stops it, so the next plan may take the way it opened.
     */
    private boolean changedAhead(Walk w, MotorStatus s) {
        int passed = w.from + Math.max(0, s.nextIndex() - 1);
        List<Cell> near = new ArrayList<>();
        for (Cell c : env.changes) if (w.feed.ahead(c, passed)) near.add(c);
        if (near.isEmpty()) return false;
        RouteFeed.Break broken = w.freed ? new RouteFeed.Break(-1, "freed")
            : w.input == null ? new RouteFeed.Break(-1, "unplanned")
            : w.feed.firstBreak(near, passed, holds(w.input));
        boolean cut = broken != null && broken.edge() >= w.to && !broken.why().equals("freed");
        env.emit("route_change", "kept", broken == null, "why", broken == null ? "holds" : broken.why(), "cells", near.size(),
            "from", passed, "cut", cut ? broken.edge() : -1);
        if (broken == null) return false;
        if (!cut) return true;
        w.feed = w.feed.cutAt(broken.edge());
        w.favored = w.feed.nodes();
        w.dropPrefetch("cut"); // searched from an end the route no longer has
        return false;
    }

    /**
     * The walk heads for another place now: the running route is cut where it comes nearest that place, a few steps on,
     * and the motor is given the shorter way without a stop. False, nothing changed, when the way there leads back.
     */
    boolean turnAhead(Walk w, Frame f) {
        MotorStatus s = env.ports.motor().status();
        if (!s.id().equals(w.orderId) || s.state() != MotorStatus.State.FOLLOWING) return false;
        int passed = w.from + Math.max(0, s.nextIndex() - 1);
        int junction = w.feed.junction(passed, TURN_REACH, w.destination().centre());
        if (junction < 0) return false;
        RouteFeed cut = w.feed.cutAt(junction);
        if (junction != w.to) {
            RouteFeed.Walk way = (RouteFeed.Walk) cut.next(passed);
            RouteOrder order = Orders.route(env.id("route"), way.points(), w.rules, f.body);
            if (!env.ports.motor().startRoute(order).isEmpty()) return false;
            walked(w, w.lastNext, s.nextIndex());
            w.order(Walk.Kind.ROUTE, order.id());
            w.index = w.from = way.from();
            w.to = way.to();
        }
        w.feed = cut;
        w.favored = cut.nodes();
        env.emit("route_turned", "route_id", w.orderId, "from", passed, "junction", Orders.text(cut.last()),
            "goal", w.destination().centre().text());
        return true;
    }

    /**
     * The way round something leads away from the place at first: it is walked on all the same when the place only moved on from
     * {@code was} and the way ends nearer it than the body is; the way on from there is planned as after any route cut short. False,
     * nothing changed, when not.
     */
    boolean goesOn(Walk w, Frame f, Cell was) {
        Cell place = w.destination().centre();
        if (Math.sqrt(was.distanceSquared(place)) > Planning.nearby(f.pose.distanceTo(place))) return false;
        if (w.feed.nodes().size() < 2 || Planning.distance(w.feed.last(), place) >= f.pose.distanceTo(place)) return false;
        w.feed = w.feed.cutAt(w.feed.nodes().size() - 1);
        return true;
    }

    /** One planner over the live world for every edge one tick asks about: its cell cache is read once. */
    static java.util.function.BiPredicate<Node, Node> holds(PlanRequests.PlanInput input) {
        RoutePlanner[] planner = {null};
        return (a, b) -> {
            if (planner[0] == null) planner[0] = PlanRequests.build(input).planner();
            return planner[0].holds(a, b);
        };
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
        if (edge != null && blames(reason, f, edge)) {
            // The map said this edge was open and the motor found it was not: look at what is there, cut it if it can be cut.
            if (readsMap(reason) && cleared(w, f, reason, w.from + s.nextIndex() - 1, w.from + s.nextIndex())) return;
            w.edges.exclude(edge[0], edge[1]);
        }
        if (inTheWay(reason, f, edge)) {
            if (shoved(w, f, edge)) {
                w.advanced(f.tick);
            } else {
                if (w.cleared && clearedScaffoldShaft(w, f, edge, w.from + s.nextIndex() - 1)) return;
                // Another body standing in the way says nothing against the edge: leave it out of this walk only.
                w.edges.excludeForNow(edge[0], edge[1]);
                w.heldUp(w.from + s.nextIndex() - 1);
            }
        } else if (deadline(reason)) w.hindered(GoToAction.DEADLINE);
        w.replan();
    }

    /**
     * Walking into it was the push and it did not give way: hit the nearest one out of the way, as a player would.
     * Only when every body in the way is a farm animal nobody owns (a swing at an animal wedged against a person
     * could hit the person). A landed hit is the walk acting; an animal that comes back is hit again until it dies.
     */
    private boolean shoved(Walk w, Frame f, Node[] edge) {
        List<Entity> blockers = f.crowd().blockers(edge[0], edge[1]);
        if (blockers.isEmpty() || !blockers.stream().allMatch(Crowd::clearable)) return false;
        Entity target = blockers.stream()
            .min(Comparator.comparingDouble(e -> Math.hypot(e.x() - f.pose.x(), e.z() - f.pose.z()))).orElseThrow();
        String result = env.ports.motor().strike(target.uuid());
        env.emit("nav_shove", "entity", target.uuid(), "type", target.type(), "result", result);
        return result.isEmpty();
    }

    private boolean breathEmergency(Walk w, Frame f) {
        if (!f.body.eyeInWater()) return false;
        Cell feet = Arrival.feet(f.pose);
        double escape = f.geometry.airEscapeTicks(feet.x(), feet.y(), feet.z());
        if (!Breath.mustSurface(f.body.breath(), escape) || headingToAir(w, f, feet, escape)) return false;
        if (w.kind != Walk.Kind.NONE) w.halt(env.ports.motor(), "low_air");
        w.idle();
        breathing.surface(w, f);
        return true;
    }

    private boolean headingToAir(Walk w, Frame f, Cell feet, double curEscape) {
        if (w.kind != Walk.Kind.ROUTE || w.feed == null) return false;
        MotorStatus s = env.ports.motor().status();
        if (!s.id().equals(w.orderId) || s.state() != MotorStatus.State.FOLLOWING) return false;
        int nextIdx = Math.min(w.to, w.from + Math.max(1, s.nextIndex()));
        Node next = w.feed.node(nextIdx);
        int ny = (int) Math.floor(next.y());
        if (f.geometry.breathable(next.x(), ny + 1, next.z())) return true;
        double nextEscape = f.geometry.airEscapeTicks(next.x(), ny, next.z());
        return nextEscape < curEscape - 1e-6;
    }

    /** If about to submerge from a breathable cell with less air than the dive ahead needs, top up first. */
    private boolean refillBeforeDive(Walk w, Frame f, int curIdx) {
        if (f.body.eyeInWater() || w.feed == null || curIdx + 1 >= w.feed.nodes().size()) return false;
        Node next = w.feed.node(curIdx + 1);
        if (!f.geometry.eyeUnderwater(next.x(), (int) Math.floor(next.y()), next.z())) return false;
        double diveTicks = upcomingDiveTicks(w.feed, f, curIdx);
        var breath = f.body.breath();
        if (diveTicks <= 0 || Breath.leaves(breath, diveTicks) || !Breath.possibleAtFull(breath, diveTicks)) return false;
        if (w.kind != Walk.Kind.NONE) w.halt(env.ports.motor(), "refill_air");
        w.idle();
        breathing.begin(w, f, Breath.shortfall(breath, diveTicks));
        return true;
    }

    private static double upcomingDiveTicks(RouteFeed feed, Frame f, int fromIdx) {
        double ticks = 0;
        List<Node> nodes = feed.nodes();
        for (int i = fromIdx; i < nodes.size() - 1; i++) {
            Node a = nodes.get(i), b = nodes.get(i + 1);
            int by = (int) Math.floor(b.y());
            boolean bWet = f.geometry.eyeUnderwater(b.x(), by, b.z());
            ticks += b.y() < a.y() ? (a.y() - b.y()) * Breath.DESCENT_TICKS_PER_BLOCK
                : b.y() > a.y() ? (b.y() - a.y()) * Breath.ASCENT_TICKS_PER_BLOCK
                : Math.hypot(b.x() - a.x(), b.z() - a.z()) * Breath.SWIM_TICKS_PER_BLOCK;
            if (!bWet) return ticks;
        }
        Node end = nodes.getLast();
        double esc = f.geometry.airEscapeTicks(end.x(), (int) Math.floor(end.y()), end.z());
        return Double.isFinite(esc) ? ticks + Breath.ACTION_AIR + esc : Double.POSITIVE_INFINITY;
    }

    /** Prevents 1-tick upward bobbing in water from carrying an early-arrived Reach pose back out of range. */
    private boolean settledToStop(Walk w, Frame f) {
        if (!env.settled(w.goal, f)) return false;
        if (f.pose.onGround() || !f.body.inWater() || !(w.goal instanceof Goal.Reach || w.goal instanceof Goal.ReachAny)) {
            return true;
        }
        if (env.stances.served(w.goal, f.pose).isEmpty()) return true;
        Pose bobbed = new Pose(f.pose.x(), f.pose.y() + 0.25, f.pose.z(), f.pose.yaw(), f.pose.pitch(), false);
        return !env.stances.served(w.goal, bobbed).isEmpty();
    }

    private static boolean inTheWay(String reason, Frame f, Node[] edge) {
        return edge != null && (reason.equals(RouteMotor.BODY_AHEAD) || reason.equals("route_no_progress") && f.crowd().blocks(edge[0], edge[1]));
    }

    /** The motor read the cells and the plan's reading was wrong (what it read is gone, was never there, or is unsafe). */
    private static boolean readsMap(String reason) {
        return reason.equals("route_swept_geometry_unknown_or_unsafe") || reason.equals("route_target_unknown_or_changed");
    }

    /** A motor that ran out of its time ("route_step_deadline", "native_step_deadline", "leap_deadline"). */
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
        env.routeFinished(s.id(), s);
    }

    private void centre(Walk w, Frame f, MotorStatus s) {
        if (s.state() == MotorStatus.State.FOLLOWING) return;
        boolean done = s.state() == MotorStatus.State.DONE;
        routeFinished(s);
        w.idle();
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
            w.clearing = false;
            w.feed.markDone(w.edit);
            w.edges.walked(w.edit.source(), w.edit.target());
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
        w.record(s); // what it did before it gave up is done all the same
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
        w.halt(env.ports.motor(), TAKEN);
        env.emit("native_step_failed", "step_id", s.id(), "reason", TAKEN);
        w.motorReason = TAKEN;
        w.hindered(TAKEN);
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

    private void leap(Walk w, Frame f, MotorStatus s) {
        if (s.state() == MotorStatus.State.FOLLOWING) return;
        env.emit("leap_finished", "leap_id", s.id(), "state", s.state().name().toLowerCase(java.util.Locale.ROOT),
            "reason", s.reason());
        if (s.state() == MotorStatus.State.DONE) {
            w.edges.walked(w.feed.node(w.from), w.feed.node(w.from + 1));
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
