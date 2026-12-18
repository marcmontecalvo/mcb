package com.vulpine.mcb.core.nav;

import com.vulpine.mcb.body.RoutePlanner.Node;
import com.vulpine.mcb.core.world.Cell;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Edges that failed during ONE walk. An edge is excluded because the motor just proved it
 * fails and the planner would otherwise hand back the same route. There are no timers and no
 * counts: it comes back when the world near it changes (a block changed may be what made it
 * fail), or when the caller decides that keeping it would leave the goal unreachable. What the
 * body keeps across walks is the {@link EdgeHistory} every failure is also written to.
 */
final class EdgeMemory {
    private final Set<List<Node>> edges = new LinkedHashSet<>();
    private final EdgeHistory history;

    EdgeMemory() {
        this(new EdgeHistory());
    }

    EdgeMemory(EdgeHistory history) {
        this.history = history;
    }

    /** The edge failed: left out of this walk, and dearer on the walks after it. */
    void exclude(Node from, Node to) {
        edges.add(List.of(from, to));
        history.failed(from, to);
    }

    /** Left out of this walk only: what stopped the body (another body in the way) says nothing against the edge. */
    void excludeForNow(Node from, Node to) {
        edges.add(List.of(from, to));
    }

    /** The body got along the edge: the body's history forgives it. */
    void walked(Node from, Node to) {
        history.passed(from, to);
    }

    /** The planner's form: [source, target] pairs. A copy, so a running search never sees later changes. */
    Set<List<Node>> excluded() {
        return Set.copyOf(edges);
    }

    boolean any() {
        return !edges.isEmpty();
    }

    void clear() {
        edges.clear();
    }

    /** Frees every edge whose neighbourhood contains the changed cell. */
    /** Whether any edge was freed. */
    boolean lift(Cell changed) {
        return edges.removeIf(edge -> near(edge.get(0), edge.get(1), changed));
    }

    /**
     * One column around the edge's ends, from a block below the lower end (the floor it rests on)
     * to two above the higher (the body's head and the jump over it): what the motor read when it failed.
     */
    static boolean near(Node a, Node b, Cell c) {
        int low = (int) Math.floor(Math.min(a.y(), b.y())) - 1, high = (int) Math.floor(Math.max(a.y(), b.y())) + 2;
        return c.x() >= Math.min(a.x(), b.x()) - 1 && c.x() <= Math.max(a.x(), b.x()) + 1
            && c.z() >= Math.min(a.z(), b.z()) - 1 && c.z() <= Math.max(a.z(), b.z()) + 1
            && c.y() >= low && c.y() <= high;
    }
}
