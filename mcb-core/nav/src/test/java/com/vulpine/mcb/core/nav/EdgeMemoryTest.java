package com.vulpine.mcb.core.nav;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.body.RoutePlanner.Node;
import com.vulpine.mcb.core.world.Cell;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class EdgeMemoryTest {
    private final Node a = new Node(0, 64, 0), b = new Node(1, 64, 0);
    private final EdgeMemory memory = new EdgeMemory();

    @Test
    void startsEmpty() {
        assertFalse(memory.any());
        assertEquals(Set.of(), memory.excluded());
    }

    @Test
    void anEdgeTheMotorJustFailedIsExcludedInThePlannersForm() {
        memory.exclude(a, b);
        assertTrue(memory.any());
        assertEquals(Set.of(List.of(a, b)), memory.excluded());
    }

    @Test
    void theSameEdgeTwiceIsOneEdge() {
        memory.exclude(a, b);
        memory.exclude(a, b);
        assertEquals(1, memory.excluded().size());
    }

    @Test
    void aBlockChangedNextToTheEdgeBringsItBack() {
        // A block placed or broken beside a failed edge may be exactly what made it fail.
        memory.exclude(a, b);
        memory.lift(new Cell(2, 64, 1));
        assertFalse(memory.any());
    }

    @Test
    void theFootprintReachesOneColumnAroundAndFromOneBelowToTwoAbove() {
        for (Cell inside : List.of(new Cell(-1, 63, -1), new Cell(2, 66, 1), new Cell(0, 64, 0))) {
            memory.exclude(a, b);
            memory.lift(inside);
            assertFalse(memory.any(), inside.text());
        }
    }

    @Test
    void aChangeFarAwayLeavesTheEdgeExcluded() {
        // The planner would otherwise return the same failing route: the world there is unchanged.
        memory.exclude(a, b);
        for (Cell outside : List.of(new Cell(3, 64, 0), new Cell(0, 64, 2), new Cell(0, 62, 0), new Cell(0, 67, 0), new Cell(-2, 64, 0))) {
            memory.lift(outside);
            assertTrue(memory.any(), outside.text());
        }
    }

    @Test
    void aSlabHeightEdgeUsesTheFloorOfItsHeights() {
        Node low = new Node(0, 64.5, 0), high = new Node(1, 65, 0);
        memory.exclude(low, high);
        memory.lift(new Cell(0, 63, 0));
        assertFalse(memory.any());
        memory.exclude(low, high);
        memory.lift(new Cell(0, 62, 0));
        assertTrue(memory.any());
        memory.lift(new Cell(0, 67, 0));
        assertFalse(memory.any());
    }

    @Test
    void onlyTheEdgesNearTheChangeComeBack() {
        Node far = new Node(20, 64, 20), farther = new Node(21, 64, 20);
        memory.exclude(a, b);
        memory.exclude(far, farther);
        memory.lift(new Cell(0, 64, 0));
        assertEquals(Set.of(List.of(far, farther)), memory.excluded());
    }

    @Test
    void clearForgetsEverything() {
        memory.exclude(a, b);
        memory.clear();
        assertFalse(memory.any());
    }

    @Test
    void theExcludedViewDoesNotChangeUnderThePlanner() {
        memory.exclude(a, b);
        Set<List<Node>> snapshot = memory.excluded();
        memory.clear();
        assertEquals(1, snapshot.size());
    }

    @Test
    void aFailedEdgeGoesIntoTheBodysHistoryAndStaysThereWhenTheWalkLetsItGo() {
        EdgeHistory history = new EdgeHistory();
        EdgeMemory walk = new EdgeMemory(history);
        walk.exclude(a, b);
        walk.clear();
        assertEquals(1, history.failures(a, b), "the walk gave it one more try; the body still remembers it failed");
    }

    @Test
    void anEdgeAnotherBodyBlockedIsLeftOutOfThisWalkOnly() {
        EdgeHistory history = new EdgeHistory();
        EdgeMemory walk = new EdgeMemory(history);
        walk.excludeForNow(a, b);
        assertEquals(Set.of(List.of(a, b)), walk.excluded());
        assertEquals(0, history.failures(a, b), "a body in the way says nothing against the edge");
    }
}
