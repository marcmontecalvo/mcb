package com.vulpine.mcb.body;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** A goal past the loaded ground: the search goes to the edge before it, and does not look over all the ground first. */
class LoadedEdgeTest {
    private static final Map<String, Object> AIR = Map.of("block", "minecraft:air", "fluid", "minecraft:empty", "collision_boxes", List.of());
    private static final Map<String, Object> STONE = Map.of("block", "minecraft:stone", "fluid", "minecraft:empty", "collision_boxes",
            List.of(List.of(0.0, 0.0, 0.0, 1.0, 1.0, 1.0)));

    /** A plain loaded for ten chunks each way; {@code wall} is a rock 8 high, 9 wide, across the way to the goal. */
    private static RoutePlanner planner(int far, boolean wall) {
        RouteGeometry.Reader plain = (x, y, z) -> Math.abs(x) >= 160 || Math.abs(z) >= 160 ? null
                : y < 1 || wall && x == 100 && Math.abs(z) < 5 && y < 9 ? STONE : AIR;
        return new RoutePlanner(plain, new RoutePlanner.Node(0, 1, 0), new RoutePlanner.Node(far, 1, 0), 2, RoutePlanner.LANDING_MAX, true, 2.0)
                .withMoves(true, true).withPolicy(true, true, true, true, true, 1);
    }

    private static RoutePlanner.Result plan(RoutePlanner planner) {
        var r = planner.advance(10000, Long.MAX_VALUE);
        while (r.status().equals("searching")) r = planner.advance(10000, Long.MAX_VALUE);
        return r;
    }

    @Test
    void aGoalJustPastTheEdgeIsWalkedTowardAtOnce() {
        for (int far : new int[] {165, 200, 1000}) {
            var r = plan(planner(far, false));
            assertEquals("segment", r.status());
            assertTrue(r.expanded() < 600, far + ": expanded " + r.expanded());
            assertTrue(r.route().getLast().x() > 140, far + ": " + r.route().getLast());
        }
    }

    @Test
    void aGoalOnLoadedGroundIsSearchedForAsBefore() {
        var r = plan(planner(120, false));
        assertEquals("reached", r.status());
        assertTrue(r.expanded() < 200, "expanded " + r.expanded());
    }

    @Test
    void theWayRoundARockBeforeTheEdgeIsFound() {
        var r = plan(planner(200, true));
        assertEquals("segment", r.status());
        assertTrue(r.route().getLast().x() > 140, "" + r.route().getLast());
    }
}
