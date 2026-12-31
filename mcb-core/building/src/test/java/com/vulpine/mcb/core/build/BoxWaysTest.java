package com.vulpine.mcb.core.build;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.Pose;
import com.vulpine.mcb.core.build.testing.BuildRig;
import com.vulpine.mcb.core.sim.SimWorld;
import com.vulpine.mcb.core.sim.Simulation;
import com.vulpine.mcb.core.world.Cell;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** The way to a box on another floor: a body stood three minutes under one it could not find the way to (live, December 30). */
class BoxWaysTest {
    private static final String STONE = "minecraft:stone";
    private static final Cell BOX = new Cell(-28, 73, 5), UNDER = new Cell(-28, 65, 5);

    /** Two floors of 80 by 11, the stairs from one to the other at the east end; the box is over the west end of the lower. */
    private static Crew crew(boolean stairs) {
        SimWorld w = new SimWorld();
        for (int x = -50; x <= 60; x++) for (int z = -10; z <= 20; z++) w.set(new Cell(x, 64, z), STONE);
        Map<Cell, String> cells = new LinkedHashMap<>();
        for (int x = -30; x < 30; x++) for (int z = 0; z <= 10; z++) cells.put(new Cell(x, 72, z), STONE);
        if (stairs) for (int i = 0; i < 8; i++) for (int z = 0; z < 3; z++) cells.put(new Cell(37 - i, 65 + i, z), STONE);
        cells.put(new Cell(40, 65, 5), STONE);
        cells.forEach(w::set);
        w.set(BOX, "minecraft:shulker_box[facing=up]");
        return new BuildRig(w, new Simulation(w).hub()).job(BuildRig.template(cells), BuildOptions.defaults()).crew();
    }

    @Test
    void theBodyGoesRoundByTheStairs() {
        List<Cell> legs = new BoxWays(crew(true)).legs(UNDER, BOX);
        assertTrue(legs.size() >= 5, legs.toString());
        assertTrue(legs.stream().anyMatch(c -> c.x() > 25), "to the stairs: " + legs);
        assertEquals(73, legs.getLast().y(), "and back over the upper floor: " + legs);
        Cell from = UNDER;
        for (Cell c : legs) {
            assertTrue(from.distanceSquared(c) <= 3 * WayLegs.LEG * WayLegs.LEG, from + " to " + c);
            from = c;
        }
    }

    /**
     * The way out of a hall can lie at its far end. One bot tried 82 boxes outside the wall beside it one after another, for
     * 14 minutes, each time only toward the box (live tower, December 31).
     */
    @Test
    void outOfAHallTheBodyIsLedToTheDoorAtItsFarEnd() {
        SimWorld w = new SimWorld();
        for (int x = -50; x <= 60; x++) for (int z = -20; z <= 30; z++) w.set(new Cell(x, 64, z), STONE);
        Map<Cell, String> cells = new LinkedHashMap<>();
        for (int x = -40; x <= 40; x++) for (int z = 0; z <= 10; z++) for (int y = 65; y <= 68; y++) {
            boolean wall = z == 0 || z == 10 || x == -40 || x == 40 && z != 5;
            if (wall || y == 68) cells.put(new Cell(x, y, z), STONE);
        }
        cells.forEach(w::set);
        Cell box = new Cell(-30, 65, -4), in = new Cell(-30, 65, 3);
        w.set(box, "minecraft:shulker_box[facing=up]");
        Crew crew = new BuildRig(w, new Simulation(w).hub()).job(BuildRig.template(cells), BuildOptions.defaults()).crew();
        List<Cell> legs = new BoxWays(crew).legs(in, box);
        assertTrue(legs.stream().anyMatch(c -> c.x() > 30), "to the door: " + legs);
        assertEquals(List.of(), new BoxWays(crew).legs(new Cell(-30, 65, -15), box), "across the yard it needs nobody to lead it");
    }

    @Test
    void whereNoWayIsKnownTheBodyLooksForItself() {
        assertEquals(List.of(), new BoxWays(crew(false)).legs(UNDER, BOX));
        assertEquals(List.of(), new BoxWays(crew(true)).legs(new Cell(20, 73, 5), BOX), "on its own floor it needs nobody to lead it");
    }

    @Test
    void theBoxOverItsHeadIsFurtherOffThanTheOneAcrossTheFloor() {
        BoxWays ways = new BoxWays(crew(true));
        Pose at = new Pose(-27.5, 65, 5.5, 0, 0, true);
        assertTrue(ways.far(at, BOX) > ways.far(at, new Cell(0, 65, 5)));
    }
}
