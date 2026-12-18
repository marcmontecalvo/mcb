package com.vulpine.mcb.body;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Getting down off a scaffolding tower: by the tower, never by a drop into scaffolding beside it. */
class RoutePlannerTest {
    private static final Map<String, Object> SCAFFOLD = Map.of("block", "minecraft:scaffolding", "fluid", "minecraft:empty",
            "collision_boxes", List.of(List.of(0, .875, .125, 1, 1, .875)),
            "properties", Map.of("bottom", "false", "distance", "0"));

    private static TestWorld ground() {
        return new TestWorld(-28, -16, 60, 80, 62, 76).fill("minecraft:stone", -28, -16, 60, 63, 62, 76);
    }

    /** A tower at (-22, 64..70, 66), standing height 71 on it, and one scaffolding cell beside its foot. */
    private static RouteGeometry.Reader tower(TestWorld world) {
        return (x, y, z) -> (x == -22 && z == 66 && y >= 64 && y <= 70) || (x == -22 && y == 64 && z == 67)
                ? SCAFFOLD : world.cell(x, y, z);
    }

    private static RoutePlanner planner(RouteGeometry.Reader cells, RoutePlanner.Node start, RoutePlanner.Node goal,
                                        boolean shapes) {
        return new RoutePlanner(cells, start, goal, 0, RoutePlanner.LANDING_MAX, true).withClimb(true)
                .withPolicy(true, true, shapes, true, shapes, 1).withFalls(FallDamage.Body.HEALTHY, false);
    }

    /** A walk off the tower may only be a harmless fall, onto something and never into a scaffolding cell. */
    private static void assertNoHurtingDrop(RouteGeometry.Reader cells, List<RoutePlanner.Node> route) {
        for (int i = 1; i < route.size(); i++) {
            var to = route.get(i);
            double drop = route.get(i - 1).y() - to.y();
            if (drop <= 1) continue;
            assertTrue(drop <= 3, "a fall that hurts: " + route);
            assertNotEquals(SCAFFOLD, cells.cell(to.x(), (int) to.y(), to.z()), "a drop into scaffolding: " + route);
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void theWayDownIsTheTowerAndNotADropIntoScaffoldingBesideIt(boolean shapes) {
        var cells = tower(ground());
        var result = planner(cells, new RoutePlanner.Node(-22, 71, 66), new RoutePlanner.Node(-21, 64, 70), shapes)
                .search(20_000);
        assertEquals("reached", result.status());
        assertNoHurtingDrop(cells, result.route());
    }

    @Test
    void theRimEntryOneDownAndTheClimbDownTheColumnStillWork() {
        // A stone ledge at standing height 71 beside the tower's top cell.
        var world = ground().fill("minecraft:stone", -23, -23, 64, 70, 66, 66);
        var cells = tower(world);
        var result = planner(cells, new RoutePlanner.Node(-23, 71, 66), new RoutePlanner.Node(-22, 64, 66), true)
                .search(20_000);
        assertEquals("reached", result.status());
        assertNoHurtingDrop(cells, result.route());
        assertTrue(result.route().containsAll(List.of(new RoutePlanner.Node(-22, 70, 66), new RoutePlanner.Node(-22, 69, 66))),
                "over the rim one down, then down the column: " + result.route());
    }
}
