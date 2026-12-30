package com.vulpine.mcb.core.build;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.build.testing.BuildRig;
import com.vulpine.mcb.core.build.testing.SimBuild;
import com.vulpine.mcb.core.sim.SimWorld;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** One decision held the server of the live tower for 44 seconds: it looked for a tower for each of 390 cells (December 30). */
class TowerLooksTest {
    private static final String STONE = "minecraft:stone", BRICKS = "minecraft:bricks";

    @Test
    void aDecisionLooksForATowerForAFewCellsAndTheNextGoesOnWithTheOthers() {
        SimWorld w = new SimWorld();
        for (int x = -12; x <= 90; x++) for (int z = -12; z <= 12; z++) w.set(new Cell(x, 63, z), STONE);
        Map<Cell, String> cells = new LinkedHashMap<>();
        cells.put(new Cell(0, 64, 0), BRICKS);
        List<Cell> high = new ArrayList<>();
        for (int i = 0; i < 24; i++) high.add(new Cell(3 * i + 1, 110, 0)); // over the highest tower there is
        for (Cell c : high) cells.put(c, BRICKS);
        for (Cell c : high) {
            w.set(c.offset(0, 1, 0), STONE);
            cells.put(c.offset(0, 1, 0), STONE);
        }
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of());
        b.add("a", new Cell(-3, 64, 0), Map.of(BRICKS, 64, ScaffoldPlans.ITEM, 64));
        b.start().run(j -> false, 2);
        Crew crew = b.job.crew();
        long tick = b.sim.tick();
        for (Cell c : high) crew.deferrals.noStance(c, tick);
        int before = looked(crew, high), first = before;
        for (int look = 1; look <= 3; look++) {
            ScaffoldMoves.plan(new Scout.Search(crew, new Egress(crew), "a", new Cell(-3, 64, 0), 8, false, java.util.Set.of(), tick,
                crew.supplies.assignment(crew.work(tick), tick)), b.sim.body("a").inventory());
            int now = looked(crew, high);
            assertTrue(now - before <= ScaffoldMoves.LOOKS, "looked at " + (now - before));
            assertTrue(now > before, "and at others each time");
            before = now;
        }
        assertEquals(3 * ScaffoldMoves.LOOKS, before - first);
    }

    private static int looked(Crew crew, List<Cell> cells) {
        return (int) cells.stream().filter(c -> crew.scaffolding.lookedAt(c) > 0).count();
    }

    /**
     * A floor has an edge of hundreds of cells and a column could go up at each: where none is any use, a search for each of
     * them held the server for 89 seconds, for one block.
     */
    @Test
    void ofTheColumnsRoundALargeFloorAFewAreTried() {
        SimWorld w = new SimWorld();
        for (int x = -12; x <= 90; x++) for (int z = -40; z <= -1; z++) w.set(new Cell(x, 63, z), STONE);
        for (int x = 0; x < 48; x++) for (int z = 6; z < 50; z++) {
            w.set(new Cell(x, 63, z), STONE); // nobody gets over here
            if (x > 0 && x < 47 && z > 6 && z < 49) w.set(new Cell(x, 71, z), STONE);
        }
        Map<Cell, String> cells = new LinkedHashMap<>();
        cells.put(new Cell(0, 64, -5), BRICKS);
        cells.put(new Cell(75, 64, -5), BRICKS);
        Cell target = new Cell(24, 72, 28);
        cells.put(target, BRICKS);
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of());
        b.add("a", new Cell(20, 64, -3), Map.of(BRICKS, 64, ScaffoldPlans.ITEM, 64));
        b.start().run(j -> false, 2);
        Crew crew = b.job.crew();
        BuildTask task = new BuildTask(BuildTask.Kind.PLACE, target, BRICKS, BRICKS, Map.of(BRICKS, 1), null, false, 0, false, false, false, false);
        long before = crew.scaffolding.columnsTried();
        Scaffolder.cells(crew, task, crew.reach(), w, new Cell(20, 64, -3), c -> true, b.sim.tick());
        long tried = crew.scaffolding.columnsTried() - before;
        assertTrue(tried > 0 && tried <= 4 * Scaffolder.COLUMNS, "columns tried: " + tried);
    }
}
