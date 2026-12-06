package com.vulpine.mcb.core.nav;

import com.vulpine.mcb.body.RoutePlanner.Node;
import com.vulpine.mcb.core.world.Cell;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The edges one body has failed on, across its walks. A walk bans what failed during it ({@link EdgeMemory}); this is
 * what the body still knows on the next walk. It is a price, not a ban: each failure doubles the extra ticks the
 * planner pays for the edge (up to a ceiling), so a way round that costs less is taken and the edge is tried again
 * only when nothing else gets there. A player does not climb the same broken vine 25 times, but will try it once
 * more when it is the only way up. The edge is forgiven when the body walks it safely or a block next to it changes
 * (the change may be what made it fail). One way only: failing to climb up says nothing about climbing down.
 */
final class EdgeHistory {
    /** The first failure's price in ticks: about nine blocks of walking round. */
    static final double BASE = 40;
    /** The price stops doubling here (BASE * 32 ticks, a long way round). */
    static final int MAX_DOUBLINGS = 6;
    static final int CAPACITY = 512;

    private final int capacity;
    /** Failure counts, least recently failed first. */
    private final LinkedHashMap<List<Node>, Integer> failures = new LinkedHashMap<>();

    EdgeHistory() {
        this(CAPACITY);
    }

    EdgeHistory(int capacity) {
        if (capacity < 1) throw new IllegalArgumentException("capacity < 1: " + capacity);
        this.capacity = capacity;
    }

    /** The extra ticks for an edge that failed this many times. */
    static double cost(int failures) {
        return failures <= 0 ? 0 : BASE * Math.pow(2, Math.min(failures, MAX_DOUBLINGS) - 1);
    }

    void failed(Node from, Node to) {
        List<Node> edge = List.of(from, to);
        Integer n = failures.remove(edge);
        failures.put(edge, n == null ? 1 : n + 1);
        if (failures.size() > capacity) failures.remove(failures.keySet().iterator().next());
    }

    /** The body got along the edge: it is not held against it any more. */
    void passed(Node from, Node to) {
        if (!failures.isEmpty()) failures.remove(List.of(from, to));
    }

    int failures(Node from, Node to) {
        return failures.getOrDefault(List.of(from, to), 0);
    }

    int size() {
        return failures.size();
    }

    /** The planner's form: [source, target] to extra ticks. A copy, so a running search never sees later changes. */
    Map<List<Node>, Double> costs() {
        Map<List<Node>, Double> out = new HashMap<>();
        failures.forEach((edge, n) -> out.put(edge, cost(n)));
        return out;
    }

    /** Forgets every edge whose neighbourhood contains the changed cell. */
    void lift(Cell changed) {
        failures.keySet().removeIf(edge -> EdgeMemory.near(edge.get(0), edge.get(1), changed));
    }
}
