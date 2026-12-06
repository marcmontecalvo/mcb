package com.vulpine.mcb.core.gather;

import com.vulpine.mcb.core.reach.ReachFixtures;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.MemoryWorld;
import java.util.HashSet;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Where a body looks from: the ring of places round home, and the ground it is sent to stand on at each. */
class ExploreTest {
    private static final String STONE = "minecraft:stone";
    private final MemoryWorld world = new MemoryWorld();

    /** Solid ground whose top is y = {@code top}, so feet stand at top + 1; a column of one cell. */
    private void ground(int x, int top, int z) {
        for (int y = top - 3; y <= top; y++) world.set(new Cell(x, y, z), STONE);
    }

    private Cell surface(Cell point) {
        return Explore.surfaceNear(point, ReachFixtures.world(world));
    }

    // ---- the ring ----

    @Test
    void theRingsGoOutInSixteensAndEndAtTheCap() {
        var home = new Cell(0, 64, 0);
        var points = Explore.rings(home, 40);
        assertEquals(3 * Explore.PER_RING, points.size());
        for (int ring = 0; ring < 3; ring++) {
            int radius = new int[] {16, 32, 40}[ring];
            for (int i = 0; i < Explore.PER_RING; i++) {
                var point = points.get(ring * Explore.PER_RING + i);
                assertEquals(64, point.y(), "a ring is at the level of home");
                assertEquals(radius, Math.hypot(point.x(), point.z()), 1.0, point.text());
            }
        }
    }

    @Test
    void aSmallCapIsOneRingAtTheCap() {
        var points = Explore.rings(new Cell(10, 70, -4), 8);
        assertEquals(Explore.PER_RING, points.size());
        assertEquals(Explore.PER_RING, new HashSet<>(points).size(), "eight different places");
        for (var point : points) assertEquals(8, Math.hypot(point.x() - 10, point.z() + 4), 1.0, point.text());
    }

    @Test
    void theFirstPlaceOfARingIsDueEastAndTheRingIsClosed() {
        var points = Explore.rings(new Cell(0, 64, 0), 16);
        assertEquals(new Cell(16, 64, 0), points.getFirst());
        assertEquals(new Cell(0, 64, 16), points.get(2));
        assertEquals(new Cell(-16, 64, 0), points.get(4));
        assertEquals(new Cell(0, 64, -16), points.get(6));
    }

    @Test
    void withNoCapThereIsNothingToLookAt() {
        assertEquals(List.of(), Explore.rings(new Cell(0, 64, 0), 0));
    }

    // ---- the ground to stand on ----

    @Test
    void aPointOnTheGroundIsWhereOneStands() {
        ground(0, 63, 0);
        assertEquals(new Cell(0, 64, 0), surface(new Cell(0, 64, 0)));
    }

    @Test
    void aPointInTheAirComesDownToTheGroundBelow() {
        ground(0, 63, 0);
        assertEquals(new Cell(0, 64, 0), surface(new Cell(0, 80, 0)));
        assertEquals(new Cell(0, 64, 0), surface(new Cell(0, 88, 0)), "24 up is the farthest it looks");
    }

    @Test
    void aPointBuriedInRockComesUpToTheSurface() {
        for (int y = 40; y <= 69; y++) world.set(new Cell(0, y, 0), STONE);
        assertEquals(new Cell(0, 70, 0), surface(new Cell(0, 64, 0)));
        assertEquals(new Cell(0, 70, 0), surface(new Cell(0, 46, 0)), "24 down is the farthest it looks");
    }

    @Test
    void groundFartherThanTwentyFourBlocksIsNotLookedFor() {
        ground(0, 63, 0);
        var past = new Cell(0, 89, 0);
        assertEquals(past, surface(past));
        var buried = new Cell(0, 38, 0);
        for (int y = 30; y <= 69; y++) world.set(new Cell(0, y, 0), STONE);
        assertEquals(buried, surface(buried), "the surface is 32 up: the point stays where it was named");
    }

    /** A tree on a flat floor (feet at 64): a trunk four tall, a canopy of leaves two out round its top. */
    private void tree() {
        for (int x = -6; x <= 6; x++) for (int z = -6; z <= 6; z++) world.set(new Cell(x, 63, z), STONE);
        for (int y = 64; y <= 67; y++) world.set(new Cell(0, y, 0), "minecraft:oak_log");
        for (int x = -2; x <= 2; x++) for (int z = -2; z <= 2; z++) for (int y = 66; y <= 69; y++) {
            if (world.state(new Cell(x, y, z)) == null) world.set(new Cell(x, y, z), "minecraft:oak_leaves");
        }
    }

    @Test
    void aPointUnderTheCanopyIsGroundNotTheLeavesAbove() {
        tree();
        assertEquals(new Cell(1, 64, 1), surface(new Cell(1, 64, 1)));
        assertEquals(new Cell(1, 64, 1), surface(new Cell(1, 67, 1)), "a point in the leaves is sent down to the ground");
    }

    @Test
    void whereGroundIsEquallyNearAboveAndBelowItIsTheOneAbove() {
        // A ledge 3 above the point and the ground 3 below: both stand, the higher is taken first.
        world.set(new Cell(0, 60, 0), STONE);
        world.set(new Cell(0, 66, 0), STONE);
        assertEquals(new Cell(0, 67, 0), surface(new Cell(0, 64, 0)));
    }
}
