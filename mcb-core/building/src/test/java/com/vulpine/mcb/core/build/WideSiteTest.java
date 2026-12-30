package com.vulpine.mcb.core.build;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.build.testing.BuildRig;
import com.vulpine.mcb.core.build.testing.SimBuild;
import com.vulpine.mcb.core.job.JobStatus;
import com.vulpine.mcb.core.reach.Batch;
import com.vulpine.mcb.core.reach.WalkFlood;
import com.vulpine.mcb.core.sim.SimWorld;
import com.vulpine.mcb.core.sim.Simulation;
import com.vulpine.mcb.core.world.Cell;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** What a site far wider than one walk search looks at asks of a crew (the mansion is 169 by 142). */
class WideSiteTest {
    private static final String STONE = ScaffoldingTest.STONE;
    private static final int WIDE = 60, ROOF = 72;

    private static SimWorld field(int half) {
        SimWorld w = new SimWorld();
        for (int x = -half; x <= half; x++) for (int z = -half; z <= half; z++) w.set(new Cell(x, 64, z), STONE);
        return w;
    }

    private static BuildJob job(SimWorld w, Map<Cell, String> cells) {
        return new BuildRig(w, new Simulation(w).hub()).job(BuildRig.template(cells), BuildOptions.defaults());
    }

    /** A flat roof on nothing, {@link #WIDE} by {@link #WIDE}, that no walk leads down from. */
    private static Map<Cell, String> roof() {
        Map<Cell, String> cells = new LinkedHashMap<>();
        for (int x = 0; x < WIDE; x++) for (int z = 0; z < WIDE; z++) cells.put(new Cell(x, ROOF, z), STONE);
        return cells;
    }

    @Test
    void theWayOutIsFoundFromTheMiddleOfTheSite() {
        SimWorld w = field(90);
        Map<Cell, String> cells = new LinkedHashMap<>();
        for (int x : new int[] {-60, 60}) for (int z : new int[] {-60, 60}) cells.put(new Cell(x, 65, z), STONE);
        Crew crew = job(w, cells).crew();
        List<Cell> way = crew.waysOut.from(new Cell(0, 65, 0), Map.of());
        assertNotNull(way);
        assertTrue(way.size() > 60, "all the way to the edge: " + way.size());
        // a wall across it: the next answer goes round
        for (Cell c : way.subList(20, 21)) {
            w.set(c, STONE);
            crew.waysOut.changed(c);
        }
        assertTrue(crew.waysOut.from(new Cell(0, 65, 0), Map.of()).stream().noneMatch(way.get(20)::equals));
    }

    @Test
    void aRoofLargerThanOneSearchIsKnownToHaveNoWayDownUntilScaffoldingLeadsUpToIt() {
        SimWorld w = field(90);
        Map<Cell, String> cells = roof();
        cells.forEach(w::set);
        assertTrue(cells.size() > WalkFlood.LIMIT);
        Crew crew = job(w, cells).crew();
        Cell middle = new Cell(WIDE / 2, ROOF + 1, WIDE / 2);
        assertNull(crew.waysOut.from(middle, Map.of()));
        assertEquals(cells.size(), crew.waysOut.pockets().size());
        long before = crew.reach().effort().reads();
        assertNull(crew.waysOut.from(new Cell(3, ROOF + 1, 50), Map.of()), "nor from any other cell of it");
        assertEquals(before, crew.reach().effort().reads(), "that is known by now");

        Map<Cell, String> column = new LinkedHashMap<>();
        for (int y = 65; y <= ROOF; y++) column.put(new Cell(-1, y, 7), ReachWork.SCAFFOLD);
        assertNotNull(crew.waysOut.from(middle, column), "with the column up there would be one");
        assertNull(crew.waysOut.from(middle, Map.of()), "it is not up yet");
        column.forEach((c, s) -> {
            w.set(c, s);
            crew.waysOut.changed(c);
        });
        assertNotNull(crew.waysOut.from(middle, Map.of()));
        assertTrue(!crew.waysOut.pockets().contains(middle));
    }

    @Test
    void oneReadingOfTheWorldGivesTheSameStandsForLess() {
        SimWorld w = field(40);
        Map<Cell, String> cells = new LinkedHashMap<>();
        for (int x = 0; x < 6; x++) cells.put(new Cell(x, 65, 0), STONE);
        Crew crew = job(w, cells).crew();
        List<BuildTask> tasks = cells.keySet().stream()
            .map(c -> new BuildTask(BuildTask.Kind.PLACE, c, STONE, STONE, Map.of(STONE, 1), null, false, 0, false, false, false, false)).toList();
        WorkReach reach = crew.reach();
        Cell feet = new Cell(20, 65, 5);
        long start = reach.effort().reads();
        WorkReach.Spots alone = reach.spots(feet, tasks, Set.of());
        reach.spots(feet, tasks, Set.of());
        long two = reach.effort().reads() - start;
        List<WorkReach.Spots> both = reach.inOneWorld((from, to) -> -1, () -> List.of(reach.spots(feet, tasks, Set.of()), reach.spots(feet, tasks, Set.of())));
        long shared = reach.effort().reads() - start - two;
        assertEquals(alone, both.get(0));
        assertEquals(alone, both.get(1));
        assertTrue(shared < two * 0.8, shared + " reads, " + two + " apart");
        w.set(new Cell(0, 65, 0), STONE);
        assertTrue(reach.spots(feet, tasks, Set.of()).spots().stream().noneMatch(s -> s.covers().contains(tasks.getFirst())), "nothing is kept past it");
    }

    /** One map of the site serves every body that can walk out and in again, for a while also after a change. */
    @Test
    void theCrewSharesWhatItKnowsOfTheWalks() {
        SimWorld w = field(90);
        Map<Cell, String> cells = roof();
        cells.forEach(w::set);
        Crew crew = job(w, cells).crew();
        Cell under = new Cell(5, 65, 5), over = new Cell(30, ROOF + 1, 30), end = new Cell(55, 65, 50);
        crew.siteWalks.at(0);
        assertEquals(95, crew.siteWalks.walk(under, end));
        assertEquals(Batch.NEVER, crew.siteWalks.walk(under, over));
        assertEquals(-1, crew.siteWalks.walk(over, end), "it does not say where one on the roof gets to");
        long reads = crew.reach().effort().reads();
        assertEquals(95, crew.siteWalks.walk(end, under));
        assertTrue(crew.reach().effort().reads() - reads < 20_000, "the map is there");
        for (int y = 65; y <= ROOF; y++) {
            Cell c = new Cell(-1, y, 7);
            w.set(c, ReachWork.SCAFFOLD);
            crew.waysOut.changed(c);
        }
        crew.siteWalks.changed();
        crew.siteWalks.at(SiteWalks.EVERY - 1);
        assertEquals(Batch.NEVER, crew.siteWalks.walk(under, over));
        crew.siteWalks.at(SiteWalks.EVERY);
        assertTrue(crew.siteWalks.walk(under, over) > 0, "the scaffolding is on the new map");
    }

    @Test
    void aTowerCloseByComesBeforeTheWalkToTheOtherEnd() {
        SimWorld w = field(90);
        Map<Cell, String> cells = new LinkedHashMap<>();
        for (int y = 65; y < 74; y++) cells.put(new Cell(-60, y, 0), STONE);
        cells.forEach(w::set);
        Cell high = new Cell(-60, 74, 0), far = new Cell(60, 65, 0);
        cells.put(high, STONE);
        cells.put(far, STONE);
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of());
        b.add("b0", new Cell(-56, 65, 0), Map.of(STONE, 2, ScaffoldingTest.SCAFFOLDING, 16));
        b.start();
        b.run(j -> STONE.equals(w.state(high)) || STONE.equals(w.state(far)), 3000);
        assertEquals(STONE, w.state(high), String.valueOf(b.job.snapshot()));
        b.run(4000);
        assertEquals(JobStatus.DONE, b.job.status());
        for (int y = 65; y < 80; y++) for (int x = -62; x <= -58; x++) for (int z = -2; z <= 2; z++) {
            assertTrue(!ReachWork.SCAFFOLD.equals(w.state(new Cell(x, y, z))), "the tower comes down again");
        }
    }
}
