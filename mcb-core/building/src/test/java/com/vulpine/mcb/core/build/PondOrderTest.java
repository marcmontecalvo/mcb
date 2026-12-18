package com.vulpine.mcb.core.build;

import static com.vulpine.mcb.core.build.SiteTasksTest.DIRT;
import static com.vulpine.mcb.core.build.SiteTasksTest.cells;
import static com.vulpine.mcb.core.build.SiteTasksTest.ground;
import static com.vulpine.mcb.core.build.SiteTasksTest.site;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.sim.SimWorld;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.function.BiFunction;
import org.junit.jupiter.api.Test;

/**
 * The order a pond is filled in must not move under the bodies that work it: what a body chose a stand for is still
 * offered when it arrives, unless a body placed that very cell. A placement may open cells (the top of a column opens
 * when the deep cells round it are done) but never closes the cells that were ready (run 20261218T072522348765Z: the
 * pool of a pond flipped between its inside and its rim, tick after tick, and the walks for it were cancelled).
 */
class PondOrderTest {
    private static final int GROUND = 64;

    /** The 5x5 floor of the site with a 3x3 pond three deep in the middle and a rim of one cell round it. */
    private static SimWorld deepPond() {
        SimWorld w = ground();
        for (int x = -1; x <= 3; x++) for (int z = -1; z <= 3; z++) w.set(new Cell(x, GROUND, z), "minecraft:air");
        for (int x = 0; x <= 2; x++) for (int z = 0; z <= 2; z++) for (int y = GROUND - 2; y < GROUND; y++) w.set(new Cell(x, y, z), "minecraft:air");
        return w;
    }

    private static List<Cell> offered(SiteTasks s, SimWorld w) {
        return cells(s.evaluate(w, Set.of(), Set.of(), Map.of(), Map.of(DIRT, 500), t -> false, 0), BuildTask.Kind.PLACE);
    }

    /**
     * Fills the pond one cell at a time, each time by {@code choose} from what is offered, and checks every step: the
     * cells offered before and not placed are offered after.
     */
    private static int fill(SimWorld w, BiFunction<List<Cell>, Integer, Cell> choose) {
        SiteTasks s = site();
        List<Cell> before = offered(s, w);
        int steps = 0;
        while (!before.isEmpty()) {
            Cell placed = choose.apply(before, steps);
            w.set(placed, DIRT);
            List<Cell> after = offered(s, w);
            Set<Cell> kept = new HashSet<>(before);
            kept.remove(placed);
            kept.removeAll(after);
            assertTrue(kept.isEmpty(), "placing " + placed + " took " + kept + " out of the pool at step " + steps);
            before = after;
            steps++;
            assertTrue(steps < 200, "the pond is never finished");
        }
        return steps;
    }

    @Test
    void placingACellNeverTakesAnotherReadyCellOutOfThePool() {
        assertEquals(25 + 9 * 2, fill(deepPond(), (pool, step) -> pool.getFirst()));
        assertEquals(25 + 9 * 2, fill(deepPond(), (pool, step) -> pool.getLast()));
        for (long seed = 1; seed <= 12; seed++) {
            Random r = new Random(seed);
            assertEquals(25 + 9 * 2, fill(deepPond(), (pool, step) -> pool.get(r.nextInt(pool.size()))), "seed " + seed);
        }
    }

    @Test
    void theInsideOfAPondOnceOfferedIsNotHeldBackAgainWhenARimTopOpens() {
        SimWorld w = deepPond();
        SiteTasks s = site();
        List<Cell> first = offered(s, w);
        assertFalse(first.isEmpty());
        assertTrue(first.stream().allMatch(c -> c.y() < GROUND), "the rim's tops wait for the deep cells: " + first);
        // the corner of the deep part is done to the ground layer: the rim cell beside it can be worked
        w.set(new Cell(0, GROUND - 2, 0), DIRT);
        w.set(new Cell(0, GROUND - 1, 0), DIRT);
        List<Cell> next = offered(s, w);
        assertTrue(next.contains(new Cell(1, GROUND - 2, 1)), "the inside stays offered: " + next);
        assertTrue(next.contains(new Cell(2, GROUND - 2, 2)), "the inside stays offered: " + next);
    }

    @Test
    void theRimOfAShallowHoleIsStillFilledBeforeItsInside() {
        SimWorld w = ground();
        for (int x = -1; x <= 3; x++) for (int z = -1; z <= 3; z++) w.set(new Cell(x, GROUND, z), "minecraft:air");
        SiteTasks s = site();
        List<Cell> next = offered(s, w);
        assertEquals(16, next.size(), "the rim of the 5x5 hole");
        assertTrue(next.stream().noneMatch(c -> c.x() > -1 && c.x() < 3 && c.z() > -1 && c.z() < 3), "not the inside: " + next);
        for (Cell c : new ArrayList<>(next)) w.set(c, DIRT);
        List<Cell> inside = offered(s, w);
        assertEquals(8, inside.size(), "then the inside, rim first again");
        assertFalse(inside.contains(new Cell(1, GROUND, 1)), "the middle waits for the ring round it");
        for (Cell c : inside) w.set(c, DIRT);
        assertEquals(List.of(new Cell(1, GROUND, 1)), offered(s, w));
    }
}
