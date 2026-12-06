package com.vulpine.mcb.body;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.body.RoutePlanner.Node;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** A body sealed under a thick cap digs up by a staircase whose steps stand on uncut blocks, never on a cell cut before. */
class CapStaircaseTest {
    private static final String STONE = "minecraft:stone", DIRT = "minecraft:dirt";

    private static RoutePlanner planner(RouteGeometry.Reader world, Node start, Node goal) {
        var dig = new RoutePlanner.EditPolicy(true, Map.of(STONE, 150.0, DIRT, 60.0), Map.of(), false, false, false, 6, 300,
                300, 0, Set.of(), Set.of(), "minecraft:cobblestone");
        return new RoutePlanner(world, start, goal, 0, RoutePlanner.LANDING_MAX, true)
                .withMoves(true, true).withClimb(true).withGaps(2).withPolicy(true, true, true, true, true, 4).withEdits(dig);
    }

    /** Floor to y=3, a two-high pocket at x=0 under a stone then dirt cap, open air from y=8 up. */
    private static TestWorld buried() {
        return new TestWorld(-6, 6, 0, 12, -3, 3).fill(STONE, -6, 6, 0, 3, -3, 3)
                .fill(STONE, -3, 3, 4, 5, -3, 3).fill(DIRT, -3, 3, 6, 7, -3, 3).clear(0, 0, 4, 5, 0, 0);
    }

    @Test
    void aFullBlockFloorIsAFloorToCutFromToo() {
        var rock = new TestWorld(-6, 6, 0, 8, -2, 2).fill(STONE, -6, 6, 0, 3, -2, 2).fill(STONE, 3, 3, 4, 5, -2, 2);
        var result = planner(rock, new Node(0, 4, 0), new Node(5, 4, 0)).search(20_000);
        assertEquals("reached", result.status(), () -> "expanded " + result.expanded());
    }

    /** A body on an eave slab (a top slab is a flat floor) can cut the stone ahead of it and walk on. */
    @Test
    void aTopSlabIsAFloorToCutFrom() {
        var rock = new TestWorld(-6, 6, 0, 8, -2, 2).fill(STONE, -6, 6, 0, 3, -2, 2).fill(STONE, 3, 3, 4, 5, -2, 2);
        var topSlab = java.util.Map.<String, Object>of("block", "minecraft:oak_slab", "fluid", "minecraft:empty",
                "collision_boxes", java.util.List.of(java.util.List.of(0.0, 0.5, 0.0, 1.0, 1.0, 1.0)));
        RouteGeometry.Reader cells = (x, y, z) -> x == 0 && y == 3 && z == 0 ? topSlab : rock.cell(x, y, z);
        var result = planner(cells, new Node(0, 4, 0), new Node(5, 4, 0)).search(20_000);
        assertEquals("reached", result.status(), () -> "expanded " + result.expanded());
        assertTrue(result.steps().stream().anyMatch(s -> !s.breaks().isEmpty()), "it cut its way through the wall");
    }

    @Test
    void aStaircaseOutOfACapNeverStandsOnACellAnEarlierStepCut() {
        var p = planner(buried(), new Node(0, 4, 0), new Node(2, 8, 0));
        var result = p.search(50_000);
        assertEquals("reached", result.status(), () -> "expanded " + result.expanded());
        var cut = new HashSet<java.util.List<Integer>>();
        for (var step : result.steps()) {
            var floor = java.util.List.of(step.target().x(), (int) step.target().y() - 1, step.target().z());
            assertTrue(!cut.contains(floor), "step to " + step.target() + " stands on " + floor + " cut earlier");
            for (var b : step.breaks()) cut.add(java.util.List.of(b[0], b[1], b[2]));
        }
    }
}
