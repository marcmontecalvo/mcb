package com.vulpine.mcb.core.nav;

import com.vulpine.mcb.body.RoutePlanner;
import com.vulpine.mcb.body.RoutePlanner.Node;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * A planned route and what to hand the motors next: a window of ordinary edges for RouteMotor,
 * an edit step for StepMotor, a straight gap for GapMotor. The motors take one kind of order
 * each, so the route is cut where the kind changes.
 */
final class RouteFeed {
    sealed interface Next permits Walk, Edit, Jump, Unfollowable, End { }

    /** points[0] is where the body is, points[last] the node the window ends at (route indices from..to). */
    record Walk(List<Spot> points, int from, int to) implements Next { }

    record Edit(RoutePlanner.Edit edit, int from) implements Next { }

    record Jump(Spot source, Spot target, int from) implements Next { }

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

    Node last() {
        return nodes.get(nodes.size() - 1);
    }

    /** The route index the body is at: the exact node, else the first node in its column about its height; -1 if off the route. */
    int locate(Node at) {
        int exact = nodes.indexOf(at);
        if (exact >= 0) return exact;
        for (int i = 0; i < nodes.size(); i++) {
            Node n = nodes.get(i);
            if (n.x() == at.x() && n.z() == at.z() && Math.abs(n.y() - at.y()) <= LOCATE_HEIGHT) return i;
        }
        return -1;
    }

    Next next(int index) {
        if (index >= nodes.size() - 1) return new End();
        Node a = nodes.get(index), b = nodes.get(index + 1);
        RoutePlanner.Edit edit = pending(a, b);
        if (edit != null) return new Edit(edit, index);
        if (isGap(a, b)) return new Jump(spot(a), spot(b), index);
        List<Spot> points = new ArrayList<>();
        points.add(spot(a));
        int to = index;
        while (to < nodes.size() - 1 && points.size() < RouteOrder.MAX_POINTS) {
            Node from = nodes.get(to), next = nodes.get(to + 1);
            if (pending(from, next) != null || isGap(from, next)) break;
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
        boolean pastEdit = false, touched = false;
        for (int i = Math.max(0, fromIndex); i < nodes.size() - 1; i++) {
            Node a = nodes.get(i), b = nodes.get(i + 1);
            boolean edit = edits.containsKey(List.of(a, b));
            pastEdit |= edit && !done.contains(List.of(a, b));
            boolean near = false;
            for (Cell c : changed) near |= EdgeMemory.near(a, b, c);
            if (!near) continue;
            touched = true;
            if (edit || pastEdit) return "edit";
            if (!holds.test(a, b)) return "edge";
        }
        return touched ? "" : "node";
    }

    private RoutePlanner.Edit pending(Node a, Node b) {
        List<Node> key = List.of(a, b);
        return done.contains(key) ? null : edits.get(key);
    }

    /** A level straight jump over one or two open cells: 2..3 apart on one axis. */
    private static boolean isGap(Node a, Node b) {
        int dx = Math.abs(b.x() - a.x()), dz = Math.abs(b.z() - a.z());
        return Math.abs(a.y() - b.y()) < LEVEL && (dx == 0 || dz == 0) && dx + dz >= 2 && dx + dz <= 3;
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
