package com.vulpine.mcb.core.nav;

import com.vulpine.mcb.body.Leap;
import com.vulpine.mcb.body.RoutePlanner;
import com.vulpine.mcb.body.RoutePlanner.Node;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

/**
 * A planned route and what to hand the motors next: a window of ordinary edges for RouteMotor,
 * an edit step for StepMotor, a leap for LeapMotor. The motors take one kind of order
 * each, so the route is cut where the kind changes.
 */
final class RouteFeed {
    sealed interface Next permits Walk, Edit, Jump, Unfollowable, End { }

    /** points[0] is where the body is, points[last] the node the window ends at (route indices from..to). */
    record Walk(List<Spot> points, int from, int to) implements Next { }

    record Edit(RoutePlanner.Edit edit, int from) implements Next { }

    record Jump(Leap kind, Spot source, Spot target, int from) implements Next { }

    /**
     * The planner chose an edge no motor can follow (straight up more than a block): reported to
     * the navigator, which excludes it and replans, never skipped. Planner and motors agree on
     * every edge kind, so this never fires in a healthy run; when it does, one of them is wrong.
     */
    record Unfollowable(Node a, Node b, int from) implements Next { }

    /** Nothing further: the route is over (reached, or planned as far as it goes). */
    record End() implements Next { }

    /** Close enough in height that a body on a slab or stair is still "at" a planned node of that column. */
    private static final double LOCATE_HEIGHT = 0.6;
    private static final double LEVEL = 1e-9;

    private final RoutePlanner.Result result;
    private final List<Node> nodes;
    private final Map<List<Node>, RoutePlanner.Edit> edits = new HashMap<>();
    private final Set<List<Node>> done = new HashSet<>();

    RouteFeed(RoutePlanner.Result result) {
        this.result = result;
        this.nodes = List.copyOf(result.route());
        for (RoutePlanner.Edit e : result.steps()) edits.put(List.of(e.source(), e.target()), e);
    }

    boolean reached() {
        return result.status().equals("reached");
    }

    /** The way to the nearest place a search that ran out of nodes found. */
    boolean partial() {
        return result.status().equals("incomplete");
    }

    /** The route ends at the walk's goal, not where the search or the loaded ground did. */
    boolean complete() {
        return result.status().equals("reached");
    }

    Node last() {
        return nodes.get(nodes.size() - 1);
    }

    /** The route index the body is at: the exact node, else the first node in its column about its height; -1 if off the route. */
    int locate(Node at) {
        int exact = nodes.indexOf(at);
        if (exact >= 0) return exact;
        for (int i = 0; i < nodes.size(); i++) {
            if (sameSpot(nodes.get(i), at)) return i;
        }
        return -1;
    }

    /**
     * {@link #locate} for a body off the ground: one that floats bobs up to two cells while its plan is searched, at the
     * top with its feet out of the water, and is still at that {@code water} node of its column.
     */
    int locateAfloat(Node at, Predicate<Node> water) {
        int here = locate(at);
        for (int i = 0; here < 0 && i < nodes.size(); i++) {
            Node n = nodes.get(i);
            if (n.x() == at.x() && n.z() == at.z() && Math.abs(n.y() - Math.floor(at.y())) <= BOB && water.test(n)) here = i;
        }
        return here;
    }

    private static final double BOB = 2;

    /** Node {@code index} when the body floats in its column at the surface or a cell under it, else -1. */
    int beside(int index, Cell feet) {
        Node n = nodes.get(index);
        return n.x() == feet.x() && n.z() == feet.z() && n.y() - feet.y() >= 0 && n.y() - feet.y() <= 1 ? index : -1;
    }

    /** A body at {@code at} stands on planned node {@code n}: its column, about its height (a slab or stair off it). */
    static boolean sameSpot(Node n, Node at) {
        return n.x() == at.x() && n.z() == at.z() && Math.abs(n.y() - at.y()) <= LOCATE_HEIGHT;
    }

    /** An edit not yet made on an edge from route index {@code index} on: the route past it changes the world first. */
    boolean editsFrom(int index) {
        for (int i = Math.max(0, index); i < nodes.size() - 1; i++) {
            if (pending(nodes.get(i), nodes.get(i + 1)) != null) return true;
        }
        return false;
    }

    Next next(int index) {
        if (index >= nodes.size() - 1) return new End();
        Node a = nodes.get(index), b = nodes.get(index + 1);
        RoutePlanner.Edit edit = pending(a, b);
        if (edit != null) return new Edit(edit, index);
        Leap leap = leap(a, b);
        if (leap != null) return new Jump(leap, spot(a), spot(b), index);
        List<Spot> points = new ArrayList<>();
        points.add(spot(a));
        int to = index;
        while (to < nodes.size() - 1 && points.size() < RouteOrder.MAX_POINTS) {
            Node from = nodes.get(to), next = nodes.get(to + 1);
            if (pending(from, next) != null || leap(from, next) != null) break;
            if (!ordinary(from, next)) break;
            points.add(spot(next));
            to++;
        }
        if (to == index) return new Unfollowable(a, b, index);
        return new Walk(points, index, to);
    }

    List<Node> nodes() {
        return nodes;
    }

    Node node(int index) {
        return nodes.get(index);
    }

    /** The motor confirmed this edit: its edge is now something to walk over. */
    void markDone(RoutePlanner.Edit edit) {
        done.add(List.of(edit.source(), edit.target()));
    }

    /**
     * A changed cell lies in the neighbourhood of a node not yet passed: one column around it,
     * from the floor under it to the head room and the jump above, so the route may be stale.
     */
    boolean ahead(Cell changed, int fromIndex) {
        for (int i = Math.max(0, fromIndex); i < nodes.size(); i++) {
            Node n = nodes.get(i);
            int low = (int) Math.floor(n.y()) - 1, high = (int) Math.floor(n.y()) + 2;
            if (Math.abs(changed.x() - n.x()) <= 1 && Math.abs(changed.z() - n.z()) <= 1
                && changed.y() >= low && changed.y() <= high) return true;
        }
        return false;
    }

    /**
     * Why the route from fromIndex on no longer stands after these cells changed next to it, or "" when it still does.
     * Each edge a changed cell touches is asked of the planner over the world as it is now ({@code holds}); an edge
     * planned as an edit, or past an edit still to make, was laid over cells the edit changes first, which no live read
     * can check: "edit". A changed cell touching no edge (the route's lone last node) leaves nothing checked: "node".
     */
    String stale(List<Cell> changed, int fromIndex, java.util.function.BiPredicate<Node, Node> holds) {
        Break broken = firstBreak(changed, fromIndex, holds);
        return broken == null ? "" : broken.why();
    }

    /** The first edge the changes break: nodes {@code edge} and {@code edge + 1}; -1 when no edge was touched at all. */
    record Break(int edge, String why) { }

    /** What {@link #stale} reasons from: where the route breaks first, or null when it still stands. */
    Break firstBreak(List<Cell> changed, int fromIndex, java.util.function.BiPredicate<Node, Node> holds) {
        boolean pastEdit = false, touched = false;
        for (int i = Math.max(0, fromIndex); i < nodes.size() - 1; i++) {
            Node a = nodes.get(i), b = nodes.get(i + 1);
            boolean edit = edits.containsKey(List.of(a, b));
            pastEdit |= edit && !done.contains(List.of(a, b));
            boolean near = false;
            for (Cell c : changed) near |= EdgeMemory.near(a, b, c);
            if (!near) continue;
            touched = true;
            if (edit || pastEdit) return new Break(i, "edit");
            if (!holds.test(a, b)) return new Break(i, "edge");
        }
        return touched ? null : new Break(-1, "node");
    }

    /**
     * The way up to node {@code last}, planned on from there: what a route is cut to when an edge past it broke. It
     * ends as neither reached nor partial, so the walk plans again from its end instead of arriving; edits past it are
     * left out. It is not a partial route of {@link Progress}: its end promised no nearer the goal than the bar, so
     * walking it must not lower the bar ({@link #partial()} is false).
     */
    RouteFeed cutAt(int last) {
        List<Node> kept = nodes.subList(0, last + 1);
        List<RoutePlanner.Edit> steps = result.steps().stream()
            .filter(e -> kept.contains(e.source()) && kept.contains(e.target())).toList();
        RouteFeed cut = new RouteFeed(new RoutePlanner.Result("cut", kept, result.expanded(), result.cost(), steps, result.leaps()));
        for (RoutePlanner.Edit e : steps) {
            if (done.contains(List.of(e.source(), e.target()))) cut.markDone(e);
        }
        return cut;
    }

    /** Cut short of where it was planned to ({@link #cutAt}): the way on from its end is still to be planned. */
    boolean cut() {
        return result.status().equals("cut");
    }

    /**
     * Where a body past node {@code passed} leaves this route for another place: of the next {@code reach} nodes it only
     * has to walk to, the one nearest that place. -1 when none is nearer than the node it is at: the place is behind it.
     */
    int junction(int passed, int reach, Cell place) {
        if (!(next(passed) instanceof Walk window)) return -1;
        int best = passed;
        for (int i = passed + 1; i <= Math.min(window.to(), passed + reach); i++) {
            if (squared(nodes.get(i), place) < squared(nodes.get(best), place)) best = i;
        }
        return best == passed ? -1 : best;
    }

    private static double squared(Node n, Cell c) {
        double dx = n.x() - c.x(), dy = n.y() - c.y(), dz = n.z() - c.z();
        return dx * dx + dy * dy + dz * dz;
    }

    private RoutePlanner.Edit pending(Node a, Node b) {
        List<Node> key = List.of(a, b);
        return done.contains(key) ? null : edits.get(key);
    }

    /** How the body leaves the ground on this edge: as the planner says, and any level straight jump is a gap; null when it does not. */
    private Leap leap(Node a, Node b) {
        for (RoutePlanner.Leaped l : result.leaps()) if (l.source().equals(a) && l.target().equals(b)) return l.kind();
        return isGap(a, b) ? Leap.GAP : null;
    }

    /** A level straight jump over open cells, 2 or more apart on one axis. */
    private static boolean isGap(Node a, Node b) {
        int dx = Math.abs(b.x() - a.x()), dz = Math.abs(b.z() - a.z());
        return Math.abs(a.y() - b.y()) < LEVEL && (dx == 0 || dz == 0) && dx + dz >= 2 && dx + dz <= Leap.GAP_MAX + 1;
    }

    /**
     * One column over (any drop or rise the motor's policy allows), straight up by one block, or
     * straight down any height: the planner's let-go off a ladder's bottom rung, which RouteMotor
     * follows and checks against its drop policy.
     */
    private static boolean ordinary(Node a, Node b) {
        int dx = Math.abs(b.x() - a.x()), dz = Math.abs(b.z() - a.z());
        if (dx == 0 && dz == 0) return b.y() - a.y() <= 1 + LEVEL;
        return dx <= 1 && dz <= 1;
    }

    private static Spot spot(Node n) {
        return new Spot(n.x(), n.y(), n.z());
    }
}
