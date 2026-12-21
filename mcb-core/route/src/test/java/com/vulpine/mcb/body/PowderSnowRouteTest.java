package com.vulpine.mcb.body;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Powder snow is a hazard to a body that would sink in it, and a floor to one in leather boots (the game's collision
 * shape gives a full block to a boot-wearer above it). The planner is given the world through {@link PowderSnowFloor}.
 */
class PowderSnowRouteTest {
    private static final Map<String, Object> SNOW = Map.of("block", "minecraft:powder_snow", "fluid", "minecraft:empty",
            "collision_boxes", List.of());

    /** A corridor z=0 with stone to y 0 and a stretch of powder snow as its floor at x 2..4 (y 0). */
    private static RouteGeometry.Reader corridor() {
        var base = new TestWorld(0, 6, 0, 3, -1, 1).fill("minecraft:stone", 0, 6, 0, 0, -1, 1)
                .fill("minecraft:stone", 0, 6, 1, 3, -1, -1).fill("minecraft:stone", 0, 6, 1, 3, 1, 1);
        return (x, y, z) -> x >= 2 && x <= 4 && y == 0 && z == 0 ? SNOW : base.cell(x, y, z);
    }

    private static RoutePlanner.Result plan(RouteGeometry.Reader world) {
        return new RoutePlanner(world, new RoutePlanner.Node(0, 1, 0), new RoutePlanner.Node(6, 1, 0), 0,
                RoutePlanner.LANDING_MAX, true).search(5_000);
    }

    @Test
    void powderSnowIsNoFloorWithoutLeatherBoots() {
        var geometry = new RouteGeometry(PowderSnowFloor.of(corridor(), false));
        assertFalse(geometry.standable(new RouteMotor.Point(3, 1, 0)));
        assertEquals("unreachable", plan(PowderSnowFloor.of(corridor(), false)).status());
    }

    @Test
    void leatherBootsMakePowderSnowAFloor() {
        var world = PowderSnowFloor.of(corridor(), true);
        assertTrue(new RouteGeometry(world).standable(new RouteMotor.Point(3, 1, 0)));
        var result = plan(world);
        assertEquals("reached", result.status());
        assertTrue(result.route().stream().anyMatch(n -> n.x() == 3 && n.z() == 0), () -> "route: " + result.route());
    }

    @Test
    void otherCellsAreUntouched() {
        var world = PowderSnowFloor.of(corridor(), true);
        assertEquals("minecraft:stone", world.cell(0, 0, 0).get("block"));
        assertEquals(null, world.cell(99, 0, 0));
    }

    @Test
    void anOpenWorldIsReturnedAsIsWhenBootsAreOff() {
        var base = corridor();
        assertTrue(PowderSnowFloor.of(base, false) == base);
    }

    /** A body already in powder snow wades out: the cells it sits in read as open, the rest stays a hazard. */
    @Test
    void aBodyInsidePowderSnowWadesOut() {
        var base = new TestWorld(0, 6, 0, 3, -1, 1).fill("minecraft:stone", 0, 6, 0, 0, -1, 1)
                .fill("minecraft:stone", 0, 6, 1, 3, -1, -1).fill("minecraft:stone", 0, 6, 1, 3, 1, 1);
        RouteGeometry.Reader snowy = (x, y, z) -> x >= 2 && x <= 4 && y >= 1 && y <= 3 && z == 0 ? SNOW : base.cell(x, y, z);
        var wading = PowderSnowFloor.of(snowy, false, true);
        assertEquals("minecraft:air", String.valueOf(wading.cell(3, 1, 0).get("block")));
        var result = new RoutePlanner(wading, new RoutePlanner.Node(3, 1, 0), new RoutePlanner.Node(6, 1, 0), 0,
                RoutePlanner.LANDING_MAX, true).search(5_000);
        assertEquals("reached", result.status());
        assertEquals("unreachable", new RoutePlanner(PowderSnowFloor.of(snowy, false, false), new RoutePlanner.Node(3, 1, 0),
                new RoutePlanner.Node(6, 1, 0), 0, RoutePlanner.LANDING_MAX, true).search(5_000).status());
    }

    /** Out of the snow and beside it, a body walks on: powder snow beside the start is no reason to be boxed in. */
    @Test
    void aBodyBesidePowderSnowWalksAway() {
        var base = new TestWorld(0, 8, 0, 3, -1, 1).fill("minecraft:stone", 0, 8, 0, 0, -1, 1)
                .fill("minecraft:stone", 0, 8, 1, 3, -1, -1).fill("minecraft:stone", 0, 8, 1, 3, 1, 1);
        RouteGeometry.Reader snowy = (x, y, z) -> x >= 2 && x <= 4 && y >= 1 && y <= 3 && z == 0 ? SNOW : base.cell(x, y, z);
        var result = new RoutePlanner(PowderSnowFloor.of(snowy, false, false), new RoutePlanner.Node(5, 1, 0),
                new RoutePlanner.Node(7, 1, 0), 0, RoutePlanner.LANDING_MAX, true).search(5_000);
        assertEquals("reached", result.status());
    }
}
