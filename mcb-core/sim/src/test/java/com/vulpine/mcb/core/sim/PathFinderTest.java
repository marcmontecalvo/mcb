package com.vulpine.mcb.core.sim;

import static com.vulpine.mcb.core.sim.T.c;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class PathFinderTest {
    private static final double SQRT2 = Math.sqrt(2);

    private static PathFinder finder(SimWorld w) {
        SimCosts costs = SimCosts.measured();
        return new PathFinder(w, BasicRules.measured(), costs);
    }

    private static SimWorld floor() {
        SimWorld w = new SimWorld();
        w.fill(new Box(c(-10, 0, -10), c(30, 0, 10)), T.STONE);
        return w;
    }

    @Test
    void aStraightPathListsEveryCellAfterTheStart() {
        List<Cell> p = finder(floor()).find(c(0, 1, 0), Set.of(c(3, 1, 0)), Set.of());
        assertEquals(List.of(c(1, 1, 0), c(2, 1, 0), c(3, 1, 0)), p);
    }

    @Test
    void startingOnAGoalIsAnEmptyPath() {
        assertEquals(List.of(), finder(floor()).find(c(0, 1, 0), Set.of(c(0, 1, 0), c(5, 1, 5)), Set.of()));
    }

    @Test
    void theSamePathEveryTimeWhenManyAreEquallyShort() {
        PathFinder f = finder(floor());
        List<Cell> first = f.find(c(0, 1, 0), Set.of(c(4, 1, 4)), Set.of());
        for (int i = 0; i < 5; i++) assertEquals(first, f.find(c(0, 1, 0), Set.of(c(4, 1, 4)), Set.of()));
        assertEquals(4, first.size()); // pure diagonal
    }

    @Test
    void avoidedCellsAreNotUsedAndCanMakeAGoalUnreachable() {
        PathFinder f = finder(floor());
        List<Cell> p = f.find(c(0, 1, 0), Set.of(c(2, 1, 0)), Set.of(c(1, 1, 0)));
        assertNotNull(p);
        assertTrue(!p.contains(c(1, 1, 0)));
        // a head cell in the avoid set rules the node out too
        List<Cell> q = f.find(c(0, 1, 0), Set.of(c(2, 1, 0)), Set.of(c(1, 2, 0)));
        assertTrue(!q.contains(c(1, 1, 0)));
        // fully walled in
        assertNull(f.find(c(0, 1, 0), Set.of(c(5, 1, 0)),
            Set.of(c(1, 1, 0), c(-1, 1, 0), c(0, 1, 1), c(0, 1, -1), c(1, 1, 1), c(1, 1, -1), c(-1, 1, 1), c(-1, 1, -1))));
    }

    @Test
    void avoidedCellsAlsoBlockTheSideOfADiagonal() {
        PathFinder f = finder(floor());
        assertEquals(-1.0, f.cost(c(0, 1, 0), c(1, 1, 1), Set.of(c(1, 1, 0))), 0);
        assertEquals(-1.0, f.cost(c(0, 1, 0), c(1, 1, 1), Set.of(c(0, 2, 1))), 0);
        assertEquals(SQRT2, f.cost(c(0, 1, 0), c(1, 1, 1), Set.of()), 1e-12);
    }

    @Test
    void movesCostWhatTheirKindIs() {
        SimWorld w = floor();
        w.set(c(5, 1, 0), T.STONE);
        for (int y = 1; y <= 3; y++) w.set(c(0, y, 3), T.STONE);
        PathFinder f = finder(w);
        SimCosts costs = SimCosts.measured();
        assertEquals(1.0, f.cost(c(0, 1, 0), c(1, 1, 0), Set.of()), 1e-12);
        assertEquals(costs.walkBlocksPerTick() / costs.climbBlocksPerTick(), f.cost(c(4, 1, 0), c(5, 2, 0), Set.of()), 1e-12);
        assertEquals(1.5, f.cost(c(5, 2, 0), c(6, 1, 0), Set.of()), 1e-12);
        assertEquals(1 + 1.5, f.cost(c(0, 4, 3), c(1, 1, 3), Set.of()), 1e-12);
        // not a move
        assertEquals(-1.0, f.cost(c(0, 1, 0), c(2, 1, 0), Set.of()), 0);
        assertEquals(-1.0, f.cost(c(0, 1, 0), c(1, 2, 1), Set.of()), 0);
        assertEquals(-1.0, f.cost(c(0, 1, 0), c(0, 1, 0), Set.of()), 0);
        assertEquals(-1.0, f.cost(c(0, 1, 0), c(1, 1, 1).offset(1, 0, 0), Set.of()), 0);
        assertEquals(-1.0, f.cost(c(0, 1, 0), c(1, 3, 0), Set.of()), 0);
        assertEquals(-1.0, f.cost(c(0, 1, 0), c(1, 1, 1), Set.of(c(1, 1, 1))), 0);
        // headroom blocks the step up
        w.set(c(4, 3, 0), T.STONE);
        assertEquals(-1.0, f.cost(c(4, 1, 0), c(5, 2, 0), Set.of()), 0);
    }

    @Test
    void aWideDropNeedsAClearColumn() {
        SimWorld w = floor();
        for (int y = 1; y <= 3; y++) w.set(c(0, y, 0), T.STONE);
        PathFinder f = finder(w);
        assertEquals(2.5, f.cost(c(0, 4, 0), c(1, 1, 0), Set.of()), 1e-12);
        w.set(c(1, 3, 0), T.STONE); // something hangs in the drop column
        assertEquals(-1.0, f.cost(c(0, 4, 0), c(1, 1, 0), Set.of()), 0);
    }

    @Test
    void aGoalBeyondTheHorizontalRadiusIsNotSearched() {
        SimWorld w = new SimWorld();
        w.fill(new Box(c(-5, 0, -5), c(100, 0, 5)), T.STONE);
        PathFinder f = finder(w);
        assertNotNull(f.find(c(0, 1, 0), Set.of(c(64, 1, 0)), Set.of()));
        assertNull(f.find(c(0, 1, 0), Set.of(c(65, 1, 0)), Set.of()));
    }

    @Test
    void theSearchStopsAtTheNodeLimit() {
        SimWorld w = new SimWorld();
        w.fill(new Box(c(-80, 0, -80), c(80, 0, 80)), T.STONE);
        w.fill(new Box(c(-80, 3, -80), c(0, 3, 80)), T.STONE);
        // two floors in most columns: more standable cells than the limit, the goal is nowhere
        assertNull(finder(w).find(c(-10, 4, 0), Set.of(c(0, 99, 0)), Set.of()));
    }
}
