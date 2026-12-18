package com.vulpine.mcb.body;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.body.RoutePlanner.Node;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * Whether an edge of a route still holds after the world changed next to it: the navigator asks this instead of
 * throwing the whole route away for every block a teammate places or breaks nearby (3-bot house-large run
 * 20261217T233231740225Z stopped 181 walks for "world_changed").
 */
class RouteEdgeHoldsTest {
    private static final String STONE = "minecraft:stone";
    private static final Node START = new Node(0, 1, 0), GOAL = new Node(8, 1, 0);
    private static final Node A = new Node(3, 1, 0), B = new Node(4, 1, 0);

    /** Stone ground up to y 0 over z -2..2: standing height 1. */
    private static TestWorld field() {
        return new TestWorld(-1, 9, -3, 4, -2, 2).fill(STONE, -1, 9, -3, 0, -2, 2);
    }

    private static RoutePlanner planner(TestWorld world) {
        return new RoutePlanner(world, START, GOAL, 0, 3, true).withPolicy(true, true, true, true, true, 1)
                .withMoves(true, true).withClimb(true).withGaps(2);
    }

    @Test
    void aLevelStepOnOpenGroundHolds() {
        assertTrue(planner(field()).holds(A, B));
    }

    @Test
    void aBlockBesideTheStepLeavesItWalkable() {
        assertTrue(planner(field().fill(STONE, 4, 4, 1, 2, 1, 1)).holds(A, B), "a wall beside the line is no obstacle");
        assertTrue(planner(field().fill(STONE, 3, 3, 3, 3, 0, 0)).holds(A, B), "a block over the jump room of a level step");
    }

    @Test
    void aBlockInTheTargetColumnBreaksTheStep() {
        assertFalse(planner(field().fill(STONE, 4, 4, 1, 1, 0, 0)).holds(A, B), "feet");
        assertFalse(planner(field().fill(STONE, 4, 4, 2, 2, 0, 0)).holds(A, B), "head");
    }

    @Test
    void theFloorDugOutUnderTheTargetBreaksTheStep() {
        assertFalse(planner(field().clear(4, 4, -3, 0, 0, 0)).holds(A, B), "nothing to stand on, no landing in reach");
    }

    @Test
    void aStepNoMoveMakesDoesNotHold() {
        assertFalse(planner(field()).holds(A, new Node(7, 1, 0)), "four columns over is no move");
        assertFalse(planner(field()).holds(A, new Node(4, 2, 0)), "nothing to stand on a block up");
    }

    @Test
    void aStepUpOntoANewBlockHoldsAndOneUnderALowCeilingDoesNot() {
        var stair = field().fill(STONE, 4, 4, 1, 1, 0, 0);
        assertTrue(planner(stair).holds(A, new Node(4, 2, 0)));
        assertFalse(planner(stair.fill(STONE, 3, 3, 3, 3, 0, 0)).holds(A, new Node(4, 2, 0)), "no room to jump");
    }

    @Test
    void aGapJumpHoldsUntilItsLandingIsGone() {
        var gap = field().clear(4, 4, -3, 0, -2, 2);
        Node over = new Node(5, 1, 0);
        assertTrue(planner(gap).holds(A, over));
        assertFalse(planner(gap.clear(5, 5, -3, 0, -2, 2)).holds(A, over));
    }

    @Test
    void anEditStepIsNeverAPlainStep() {
        var walled = field().fill(STONE, 4, 4, 1, 2, -2, 2);
        var dig = new RoutePlanner.EditPolicy(true, Map.of(STONE, 20.0), Map.of(), false, false, false, 4, 300, 300, 0,
                Set.of(), Set.of(), "minecraft:cobblestone");
        assertFalse(planner(walled).withEdits(dig).holds(A, B), "the way through the wall is an edit, not a plain step");
    }
}
