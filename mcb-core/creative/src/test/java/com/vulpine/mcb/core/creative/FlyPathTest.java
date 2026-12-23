package com.vulpine.mcb.core.creative;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.reach.BlockTable;
import com.vulpine.mcb.core.reach.ReachWorld;
import com.vulpine.mcb.core.reach.ShapeTable;
import com.vulpine.mcb.core.reach.Vec;
import com.vulpine.mcb.core.sim.SimWorld;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** The creative body's own flying routes: straight where it can be, never through a block. */
class FlyPathTest {
    private static final String STONE = "minecraft:stone";
    private final SimWorld world = new SimWorld();

    private Air air() {
        return new Air(new ReachWorld(world, ShapeTable.vanilla(), BlockTable.vanilla()));
    }

    private static Vec feet(Cell c) {
        return new Vec(c.x() + .5, c.y(), c.z() + .5);
    }

    private Optional<List<Cell>> route(Vec from, Cell to) {
        return FlyPath.to(air(), from, to);
    }

    /** Fly the route leg by leg in small steps and fail if the body ever overlaps a block. */
    private int fly(Vec from, List<Cell> path) {
        Air air = air();
        Vec at = from;
        int legs = 0;
        int next = 0;
        while (next < path.size()) {
            int leg = FlyPath.leg(air, at, path, next);
            assertTrue(leg >= next, "no clear leg from " + at + " along " + path);
            Vec to = feet(path.get(leg));
            int steps = (int) Math.ceil(at.distance(to) / .05);
            for (int i = 0; i <= steps; i++) {
                double t = steps == 0 ? 1 : (double) i / steps;
                double x = at.x() + (to.x() - at.x()) * t;
                double y = at.y() + (to.y() - at.y()) * t;
                double z = at.z() + (to.z() - at.z()) * t;
                assertTrue(air.fits(new Vec(x, y, z)), "body in a block at " + x + "," + y + "," + z);
            }
            at = to;
            next = leg + 1;
            legs++;
        }
        return legs;
    }

    @Test
    void openAirIsOneStraightLeg() {
        List<Cell> path = route(feet(new Cell(0, 5, 0)), new Cell(7, 9, -4)).orElseThrow();
        assertEquals(new Cell(7, 9, -4), path.get(path.size() - 1));
        assertEquals(1, fly(feet(new Cell(0, 5, 0)), path));
    }

    @Test
    void aWallIsFlownRound() {
        world.fill(Box.of(new Cell(3, 0, -4), new Cell(3, 8, 4)), STONE);
        Cell goal = new Cell(6, 2, 0);
        List<Cell> path = route(feet(new Cell(0, 2, 0)), goal).orElseThrow();
        assertTrue(fly(feet(new Cell(0, 2, 0)), path) >= 2);
    }

    @Test
    void aDoorwayTwoHighIsUsedAndOneHighIsNot() {
        world.fill(Box.of(new Cell(-3, 0, -3), new Cell(3, 4, 3)), STONE);
        world.fill(Box.of(new Cell(-2, 1, -2), new Cell(2, 3, 2)), "minecraft:air");
        Vec inside = feet(new Cell(0, 1, 0));
        world.set(new Cell(3, 1, 0), "minecraft:air");
        assertTrue(route(inside, new Cell(6, 1, 0)).isEmpty());
        world.set(new Cell(3, 2, 0), "minecraft:air");
        fly(inside, route(inside, new Cell(6, 1, 0)).orElseThrow());
    }

    @Test
    void aClosedDoorBlocksAndAnOpenOneDoesNot() {
        world.fill(Box.of(new Cell(-1, 0, -1), new Cell(1, 3, 1)), STONE);
        world.fill(Box.of(new Cell(0, 1, 0), new Cell(1, 2, 0)), "minecraft:air");
        door("false");
        Vec inside = feet(new Cell(0, 1, 0));
        assertTrue(route(inside, new Cell(4, 1, 0)).isEmpty());
        door("true");
        fly(inside, route(inside, new Cell(4, 1, 0)).orElseThrow());
    }

    private void door(String open) {
        for (int half = 0; half < 2; half++)
            world.set(new Cell(1, 1 + half, 0), "minecraft:oak_door[facing=east,half=" + (half == 0 ? "lower" : "upper")
                    + ",hinge=left,open=" + open + ",powered=false]");
    }

    @Test
    void aFenceIsClearedAtItsRealHeight() {
        world.set(new Cell(2, 1, 0), "minecraft:oak_fence[east=false,north=true,south=true,waterlogged=false,west=false]");
        Air air = air();
        assertFalse(air.fits(new Cell(2, 2, 0)));
        assertTrue(air.fits(new Cell(2, 3, 0)));
        fly(feet(new Cell(0, 1, 0)), route(feet(new Cell(0, 1, 0)), new Cell(4, 1, 0)).orElseThrow());
    }

    @Test
    void anOffCentreStartBesideAWallStillLeaves() {
        world.fill(Box.of(new Cell(1, 0, -5), new Cell(1, 6, 5)), STONE);
        Vec from = new Vec(.69, 1, .1);
        fly(from, route(from, new Cell(5, 1, 0)).orElseThrow());
    }

    @Test
    void aStartOnASlabUnderALowRoofLeavesSideways() {
        world.set(new Cell(0, 1, 0), "minecraft:oak_slab[type=bottom,waterlogged=false]");
        world.set(new Cell(0, 4, 0), STONE);
        Vec from = new Vec(.5, 1.5, .5);
        fly(from, route(from, new Cell(5, 1, 0)).orElseThrow());
    }

    @Test
    void sealedInMeansNoRoute() {
        world.fill(Box.of(new Cell(-2, 0, -2), new Cell(2, 4, 2)), STONE);
        world.fill(Box.of(new Cell(-1, 1, -1), new Cell(1, 3, 1)), "minecraft:air");
        assertTrue(route(feet(new Cell(0, 1, 0)), new Cell(8, 1, 0)).isEmpty());
        assertTrue(route(feet(new Cell(8, 1, 0)), new Cell(0, 1, 0)).isEmpty());
    }

    @Test
    void unloadedCellsAreNotFlownInto() {
        SimWorld small = new SimWorld(Box.of(new Cell(-5, 0, -5), new Cell(5, 9, 5)));
        Air air = new Air(new ReachWorld(small, ShapeTable.vanilla(), BlockTable.vanilla()));
        assertFalse(air.fits(new Cell(6, 2, 0)));
        assertTrue(FlyPath.to(air, feet(new Cell(0, 2, 0)), new Cell(9, 2, 0)).isEmpty());
    }

    @Test
    void aBodyAlreadyInsideABlockCanLeaveIt() {
        world.set(new Cell(0, 1, 0), STONE);
        Vec from = feet(new Cell(0, 1, 0));
        assertTrue(route(from, new Cell(4, 1, 0)).isPresent());
    }

    @Test
    void aLongTripThroughOpenAirLooksAtFewCells() {
        Cell goal = new Cell(3, 4, 3);
        FlyPath.Search search = FlyPath.search(air(), feet(new Cell(-60, 20, 40)), goal::equals,
                c -> Math.abs(c.x() - goal.x()) + Math.abs(c.y() - goal.y()) + Math.abs(c.z() - goal.z()),
                FlyPath.MAX_CELLS);
        assertEquals(63 + 16 + 37 + 1, search.path().orElseThrow().size());
        assertTrue(search.seen().size() < 300, "looked at " + search.seen().size());
    }
}
