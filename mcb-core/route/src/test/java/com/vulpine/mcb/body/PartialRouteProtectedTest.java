package com.vulpine.mcb.body;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.body.RoutePlanner.Node;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * A search cut short returns the route to its best node, and that node was reached by the same legal moves as any other:
 * a partial route never edits a cell the job keeps, whatever the node budget. The wall the goal stands behind is the
 * job's own, and so is the band against it a ramp would be built in.
 */
class PartialRouteProtectedTest {
    private static final String STONE = "minecraft:stone";
    private static final int WALL = 10, TOP = 8;

    /** A floor under open air, a wall across the whole width at x = 10 and the goal on the far side. */
    private static TestWorld yard() {
        return new TestWorld(-4, 30, -2, 20, -8, 8).fill(STONE, -4, 30, -2, 0, -8, 8).fill(STONE, WALL, WALL, 1, TOP, -8, 8);
    }

    private static Set<Long> kept(int x0, int x1, int y0, int y1) {
        var cells = new HashSet<Long>();
        for (int x = x0; x <= x1; x++) for (int y = y0; y <= y1; y++) for (int z = -8; z <= 8; z++) cells.add(RoutePlanner.key(x, y, z));
        return cells;
    }

    private static RoutePlanner planner(TestWorld world, Set<Long> keep, Map<String, Double> breaks) {
        var edits = new RoutePlanner.EditPolicy(true, breaks, Map.of(), true, true, true, 3, 64, 64, 64, keep, Set.of(),
                "minecraft:cobblestone");
        return new RoutePlanner(world, new Node(0, 1, 0), new Node(16, 1, 0), 0, RoutePlanner.LANDING_MAX, true)
                .withMoves(true, true).withClimb(true).withGaps(2).withPolicy(true, true, true, true, true, 4).withEdits(edits);
    }

    private static void assertNothingKeptIsEdited(RoutePlanner.Partial partial, Set<Long> keep) {
        for (var edit : partial.result().steps()) {
            for (var p : edit.breaks()) assertFalse(keep.contains(RoutePlanner.key(p[0], p[1], p[2])), "breaks a kept cell: " + edit);
            for (var p : edit.places()) assertFalse(keep.contains(RoutePlanner.key(p[0], p[1], p[2])), "places in a kept cell: " + edit);
        }
    }

    @Test
    void aPartialRouteNeverRampsUpAWallTheJobOwns() {
        // The wall, and the band in front of it a ramp up it would be placed in, are the job's own and all the way across.
        var keep = kept(WALL - 3, WALL, 1, TOP);
        int partials = 0;
        for (var breaks : List.<Map<String, Double>>of(Map.of(STONE, 150.0), Map.of())) {
            for (int limit : new int[]{3, 10, 40, 150, 600}) {
                var p = planner(yard(), keep, breaks);
                var status = p.search(limit).status();
                if (!status.equals("incomplete")) continue;
                var partial = p.partial();
                assertTrue(partial != null);
                partials++;
                assertNothingKeptIsEdited(partial, keep);
                for (var node : partial.result().route())
                    assertTrue(node.x() < WALL - 3 || node.y() <= 1, "off the ground in the kept band: " + node);
            }
        }
        assertTrue(partials >= 4, "the budgets did cut searches short: " + partials);
    }

    @Test
    void aPartialRouteMayRampWhereNoCellIsKept() {
        // The control: the same wall with nothing kept is ramped over, so the guard above is the protection and not the world.
        var p = planner(yard(), Set.of(), Map.of());
        var result = p.search(20_000);
        assertEquals("reached", result.status());
        assertTrue(result.steps().stream().anyMatch(e -> !e.places().isEmpty()), result.steps().toString());
    }

    @Test
    void withOnlyTheWallKeptTheWayOverItIsRampedBesideItAndEveryCutShortSearchStaysLegal() {
        var keep = kept(WALL, WALL, 1, TOP);
        var whole = planner(yard(), keep, Map.of(STONE, 150.0));
        var result = whole.search(20_000);
        assertEquals("reached", result.status());
        for (var edit : result.steps()) {
            for (var q : edit.breaks()) assertFalse(keep.contains(RoutePlanner.key(q[0], q[1], q[2])), "breaks the wall: " + edit);
            for (var q : edit.places()) assertFalse(keep.contains(RoutePlanner.key(q[0], q[1], q[2])), "places in the wall: " + edit);
        }
        for (int limit : new int[]{3, 10, 40, 150, 400}) {
            var p = planner(yard(), keep, Map.of(STONE, 150.0));
            if (!p.search(limit).status().equals("incomplete")) continue;
            assertNothingKeptIsEdited(p.partial(), keep);
        }
    }
}
