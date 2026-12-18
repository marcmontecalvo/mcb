package com.vulpine.mcb.body;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** What a fall into or onto scaffolding costs: scaffolding does not break it. */
class RouteGeometryTest {
    private static final Map<String, Object> SCAFFOLD = Map.of("block", "minecraft:scaffolding", "fluid", "minecraft:empty",
            "collision_boxes", List.of(List.of(0, .875, .125, 1, 1, .875)),
            "properties", Map.of("bottom", "false", "distance", "0"));

    /** Stone ground to y 63 and one scaffolding cell at (1, 64, 0). */
    private static RouteGeometry scaffoldOnGround() {
        var world = new TestWorld(-4, 4, 60, 80, -3, 3).fill("minecraft:stone", -4, 4, 60, 63, -3, 3);
        return new RouteGeometry((x, y, z) -> x == 1 && y == 64 && z == 0 ? SCAFFOLD : world.cell(x, y, z));
    }

    private static double damage(int sourceY, int targetY) {
        return scaffoldOnGround().fallDamage(new RouteMotor.Point(0, sourceY, 0), new RouteMotor.Point(1, targetY, 0),
                FallDamage.Body.HEALTHY);
    }

    @Test
    void aSixBlockDropIntoScaffoldingCostsThreePoints() {
        assertEquals(3.0, damage(70, 64));
    }

    @Test
    void aSixBlockDropOntoAScaffoldingTopCostsThreePoints() {
        assertEquals(3.0, damage(71, 65));
    }
}
