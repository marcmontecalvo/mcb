package com.vulpine.mcb.body;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** A bubble column throws a body about (up or down by the block under it): no route goes through one. */
class BubbleColumnHazardTest {
    private static final Map<String, Object> BUBBLES = Map.of("block", "minecraft:bubble_column", "fluid", "minecraft:empty",
            "collision_boxes", List.of(), "properties", Map.of("drag", "true"));

    /** A lane z=0, stone to y 0, the column in (3,1,0); the lane beside it (z=1) is open when asked. */
    private static RouteGeometry.Reader world(boolean wayRound) {
        var base = new TestWorld(0, 6, 0, 6, -1, 1).fill("minecraft:stone", 0, 6, 0, 0, -1, 1)
                .fill("minecraft:stone", 0, 6, 1, 3, -1, -1);
        if (!wayRound) base.fill("minecraft:stone", 0, 6, 1, 3, 1, 1);
        return (x, y, z) -> x == 3 && y == 1 && z == 0 ? BUBBLES : base.cell(x, y, z);
    }

    @Test
    void theColumnIsNotAPlaceToStand() {
        assertFalse(new RouteGeometry(world(false)).standable(new RouteMotor.Point(3, 1, 0)));
    }

    @Test
    void aCorridorShutByABubbleColumnIsUnreachable() {
        var result = new RoutePlanner(world(false), new RoutePlanner.Node(0, 1, 0), new RoutePlanner.Node(6, 1, 0), 0,
                RoutePlanner.LANDING_MAX, true).search(5_000);
        assertEquals("unreachable", result.status());
    }

    @Test
    void aRouteGoesRoundABubbleColumnWhenThereIsARoomToDoSo() {
        var result = new RoutePlanner(world(true), new RoutePlanner.Node(0, 1, 0), new RoutePlanner.Node(6, 1, 0), 0,
                RoutePlanner.LANDING_MAX, true).search(5_000);
        assertEquals("reached", result.status());
        assertTrue(result.route().stream().noneMatch(n -> n.x() == 3 && n.z() == 0), () -> "through the column: " + result.route());
    }
}
