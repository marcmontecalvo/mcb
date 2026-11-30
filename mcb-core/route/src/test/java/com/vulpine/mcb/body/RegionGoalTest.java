package com.vulpine.mcb.body;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** A goal that is a region: any stance within the radius of the goal cell and within a height band of it. */
class RegionGoalTest {
    private static final String STONE = "minecraft:stone";
    private static final RoutePlanner.Node START = new RoutePlanner.Node(0, 1, 0);

    /** Ground stone up to y 0 (standing height 1). */
    private static TestWorld ground() {
        return new TestWorld(-4, 20, -3, 20, -6, 6).fill(STONE, -4, 20, -3, 0, -6, 6);
    }

    private static RoutePlanner planner(TestWorld world, RoutePlanner.Node centre, double radius, int height) {
        return new RoutePlanner(world, START, centre, radius, 3, true).withRegion(height);
    }

    private static RoutePlanner.Node end(RoutePlanner.Result r) {
        return r.route().getLast();
    }

    private static boolean within(RoutePlanner.Node n, RoutePlanner.Node centre, double radius, int height) {
        double dx = n.x() - centre.x(), dy = Math.floor(n.y() + 1e-6) - centre.y(), dz = n.z() - centre.z();
        return Math.abs(dy) <= height && dx * dx + dy * dy + dz * dz <= radius * radius;
    }

    @Test
    void endsAtTheFirstStanceInsideTheRegion() {
        var centre = new RoutePlanner.Node(10, 1, 0);
        // A solid block on the centre itself: the region does not need its own centre to be a stance.
        var result = planner(ground().fill(STONE, 10, 10, 1, 4, 0, 0), centre, 3, 3).search(4000);
        assertEquals("reached", result.status());
        assertEquals(new RoutePlanner.Node(7, 1, 0), end(result));
    }

    @Test
    void theCentreMayBeAboveOrBelowTheGround() {
        for (int y : new int[]{-1, 3}) {
            var centre = new RoutePlanner.Node(10, y, 0);
            var result = planner(ground(), centre, 3, 3).search(4000);
            assertEquals("reached", result.status(), "centre y " + y);
            assertTrue(within(end(result), centre, 3, 3), "ended at " + end(result));
        }
    }

    @Test
    void aStanceBelowTheBandIsNotNear() {
        // A platform (standing height 4) over the ground, with stairs at its far end.
        var world = ground().fill(STONE, 8, 12, 3, 3, -1, 1).fill(STONE, 13, 13, 2, 2, 0, 0).fill(STONE, 14, 14, 1, 1, 0, 0);
        var centre = new RoutePlanner.Node(10, 4, 0);
        var onTop = planner(world, centre, 3, 0).search(4000);
        assertEquals("reached", onTop.status());
        assertEquals(4, end(onTop).y());
        var anywhere = planner(world, centre, 4, 4).search(4000);
        assertEquals(1, end(anywhere).y(), "with the band open the ground beside the platform is nearer");
    }

    @Test
    void aBodyAlreadyInsideHasArrived() {
        var result = planner(ground(), new RoutePlanner.Node(2, 2, 0), 3, 1).search(4000);
        assertEquals("reached", result.status());
        assertEquals(List.of(START), result.route());
    }

    @Test
    void aWalledRegionIsUnreachableWithoutSearching() {
        // A closed box around the region: the backward flood from its stances never finds the start.
        var world = ground().fill(STONE, 6, 14, 1, 6, -4, 4);
        world.fill("minecraft:stone", 6, 14, 1, 6, -4, 4).clear(7, 13, 1, 5, -3, 3);
        var result = planner(world, new RoutePlanner.Node(10, 1, 0), 2, 2).search(4000);
        assertEquals("unreachable", result.status());
        assertEquals(0, result.expanded());
    }

    @Test
    void aRegionOfSolidGroundHasNoStance() {
        var result = planner(ground(), new RoutePlanner.Node(10, -2, 0), 0, 0).search(4000);
        assertEquals("unreachable", result.status());
        assertEquals(0, result.expanded());
    }

    @Test
    void diggingInStopsAtTheRegionsEdge() {
        var world = ground().fill(STONE, 6, 14, 1, 6, -6, 6).clear(9, 11, 1, 2, -1, 1);
        var centre = new RoutePlanner.Node(10, 1, 0);
        var edits = new RoutePlanner.EditPolicy(true, Map.of(STONE, 20.0), Map.of(), false, false, false, 3, 64, 64, 0,
            Set.of(), Set.of(), "minecraft:cobblestone", List.of(), Map.of(), 0);
        var result = planner(world, centre, 1, 1).withPolicy(true, true, true, true, true, 4).withEdits(edits).search(10_000);
        assertEquals("reached", result.status());
        assertEquals(new RoutePlanner.Node(9, 1, 0), end(result));
        assertEquals(3, result.steps().size(), "three blocks of wall, two cells each");
    }

    @Test
    void buildingUpStopsAtTheRegionsFloor() {
        // The region floats: its lowest stance is two blocks up.
        var edits = new RoutePlanner.EditPolicy(true, Map.of(), Map.of(), true, true, true, 3, 64, 64, 64,
            Set.of(), Set.of(), "minecraft:cobblestone", List.of("minecraft:cobblestone"), Map.of(), 0);
        var centre = new RoutePlanner.Node(6, 5, 0);
        var result = planner(ground(), centre, 2, 2).withPolicy(true, true, true, true, true, 4).withEdits(edits).search(10_000);
        assertEquals("reached", result.status());
        assertEquals(3, end(result).y());
    }

    @Test
    void theBandMustBeSane() {
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
            () -> planner(ground(), new RoutePlanner.Node(6, 1, 0), 2, -1));
    }
}
