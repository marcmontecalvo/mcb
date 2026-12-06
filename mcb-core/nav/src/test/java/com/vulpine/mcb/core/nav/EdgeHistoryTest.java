package com.vulpine.mcb.core.nav;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.body.RoutePlanner.Node;
import com.vulpine.mcb.core.world.Cell;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class EdgeHistoryTest {
    private final Node a = new Node(0, 64, 0), b = new Node(1, 64, 0);
    private final EdgeHistory history = new EdgeHistory();

    @Test
    void startsWithNothingRemembered() {
        assertEquals(Map.of(), history.costs());
        assertEquals(0, history.size());
    }

    @Test
    void eachFailureMakesTheEdgeDearerUpToACeiling() {
        double last = 0;
        for (int n = 1; n <= EdgeHistory.MAX_DOUBLINGS + 3; n++) {
            history.failed(a, b);
            double cost = history.costs().get(List.of(a, b));
            assertEquals(EdgeHistory.cost(n), cost, 1e-9);
            assertTrue(n > EdgeHistory.MAX_DOUBLINGS ? cost == last : cost > last, "failure " + n + ": " + cost);
            last = cost;
        }
        assertEquals(EdgeHistory.BASE, EdgeHistory.cost(1), 1e-9);
        assertEquals(EdgeHistory.BASE * 2, EdgeHistory.cost(2), 1e-9);
        assertEquals(EdgeHistory.MAX_DOUBLINGS + 3, history.failures(a, b));
    }

    @Test
    void anEdgeIsOneWay() {
        history.failed(a, b);
        assertEquals(0, history.failures(b, a));
        assertEquals(1, history.costs().size());
    }

    @Test
    void anEdgeWalkedSafelyIsForgiven() {
        history.failed(a, b);
        history.failed(a, b);
        history.passed(a, b);
        assertEquals(0, history.failures(a, b));
        assertEquals(Map.of(), history.costs());
    }

    @Test
    void aBlockChangedNextToTheEdgeForgetsIt() {
        history.failed(a, b);
        history.lift(new Cell(2, 66, 1));
        assertEquals(0, history.size(), "the change may be what made it fail");
    }

    @Test
    void aBlockChangedFarFromTheEdgeKeepsIt() {
        history.failed(a, b);
        history.lift(new Cell(3, 64, 0));
        history.lift(new Cell(0, 67, 0));
        history.lift(new Cell(0, 62, 0));
        assertEquals(1, history.failures(a, b));
    }

    @Test
    void theOldestEdgeGoesWhenTheMemoryIsFull() {
        EdgeHistory small = new EdgeHistory(2);
        Node c = new Node(2, 64, 0), d = new Node(3, 64, 0);
        small.failed(a, b);
        small.failed(b, c);
        small.failed(a, b); // failing again makes it the newest
        small.failed(c, d);
        assertEquals(2, small.size());
        assertEquals(0, small.failures(b, c), "the least recently failed edge went");
        assertEquals(2, small.failures(a, b));
        assertEquals(1, small.failures(c, d));
    }

    @Test
    void theCostsAreACopy() {
        history.failed(a, b);
        Map<List<Node>, Double> costs = history.costs();
        history.failed(a, b);
        assertEquals(EdgeHistory.cost(1), costs.get(List.of(a, b)), 1e-9);
    }
}
