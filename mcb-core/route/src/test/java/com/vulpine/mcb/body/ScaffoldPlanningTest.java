package com.vulpine.mcb.body;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ScaffoldPlanningTest {
    // The stable shapes are sensed even when the collision context lets a body walk inside.
    private static final Map<String, Object> SCAFFOLD = Map.of(
            "block", "minecraft:scaffolding", "fluid", "minecraft:empty",
            "collision_boxes", List.of(List.of(0, .875, .125, 1, 1, .875)),
            "properties", Map.of("bottom", "false", "distance", "0"));

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void levelWalkThroughGroundScaffoldingUsesTheFloor(boolean shapes) {
        var world = new TestWorld(-8, 2, 0, 6, -2, 2)
                .fill("minecraft:stone", -8, 2, 0, 0, -2, 2)
                .fill("minecraft:stone", -4, -2, 1, 2, -2, -1)
                .fill("minecraft:stone", -4, -2, 1, 2, 1, 2);
        RouteGeometry.Reader cells = (x, y, z) -> y == 1 && z == 0 && x >= -4 && x <= -2
                ? SCAFFOLD : world.cell(x, y, z);
        var start = new RoutePlanner.Node(0, 1, 0);
        var goal = new RoutePlanner.Node(-7, 1, 0);
        var result = new RoutePlanner(cells, start, goal, 0, 3, true)
                .withPolicy(true, true, shapes, true, true, 1).search(2_000);

        assertEquals("reached", result.status());
        assertTrue(result.route().stream().allMatch(n -> n.y() == 1 && n.z() == 0),
                () -> "level walk through the scaffold corridor: " + result.route());
    }
}
