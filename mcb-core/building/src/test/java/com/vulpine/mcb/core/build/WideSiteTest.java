package com.vulpine.mcb.core.build;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.build.testing.BuildRig;
import com.vulpine.mcb.core.build.testing.SimBuild;
import com.vulpine.mcb.core.job.JobStatus;
import com.vulpine.mcb.core.reach.Batch;
import com.vulpine.mcb.core.reach.WalkFlood;
import com.vulpine.mcb.core.sim.SimBody;
import com.vulpine.mcb.core.sim.SimWorld;
import com.vulpine.mcb.core.sim.Simulation;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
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

    /**
     * The server starts, the bots are back, and the land round them is not loaded yet: whether a way leads out there nobody can say. Four of
     * ten bots counted as shut in for good, for that answer was kept (live base, January 1).
     */
    @Test
    void landThatIsNotLoadedYetShutsNobodyIn() {
        SimWorld w = new SimWorld();
        for (int x = -48; x < 48; x++) for (int z = -48; z < 48; z++) w.set(new Cell(x, 64, z), STONE);
        w.rest(c -> c.x() < -48 || c.x() >= 48 || c.z() < -48 || c.z() >= 48 ? null : "minecraft:air"); // whole chunks
        Map<Cell, String> cells = new LinkedHashMap<>();
        for (int x : new int[] {-60, 60}) for (int z : new int[] {-60, 60}) cells.put(new Cell(x, 65, z), STONE);
        Crew crew = job(w, cells).crew();
        Cell middle = new Cell(0, 65, 0);
        assertNotNull(crew.waysOut.from(middle, Map.of()), "it may well lead out");
        assertTrue(crew.waysOut.pockets().isEmpty());
        long before = crew.reach().effort().reads();
        assertNotNull(crew.waysOut.from(middle, Map.of()));
        assertEquals(before, crew.reach().effort().reads(), "not looked for again as long as the land is not there");

        // now it is: a wall goes all round, with one gap in it
        w.rest(c -> "minecraft:air");
        for (int x = -90; x <= 90; x++) for (int z = -90; z <= 90; z++) w.set(new Cell(x, 64, z), STONE);
        for (int i = -50; i <= 50; i++) for (int y = 65; y <= 70; y++) for (Cell c : List.of(new Cell(i, y, 50), new Cell(i, y, -50), new Cell(50, y, i), new Cell(-50, y, i))) {
            if (!c.equals(new Cell(50, 65, 7)) && !c.equals(new Cell(50, 66, 7))) w.set(c, STONE);
        }
        List<Cell> way = crew.waysOut.from(middle, Map.of());
        assertNotNull(way);
        assertTrue(way.contains(new Cell(50, 65, 7)), "by the gap: " + way);
    }

    /**
     * From the top of a tower the only way out is at the foot of its stairs. A search that only knew the way to the side of the site looked
     * at every floor on the way down. With the eighteenth floor in it came to its limit, no bot had a way out any more, and the server
     * stood still for a minute over it and shut down (live tower, December 30).
     */
    @Test
    void theWayOutOfATowerIsFoundFromItsTopFloor() {
        SimWorld w = field(110);
        Map<Cell, String> cells = new LinkedHashMap<>();
        int floors = 14, top = 64 + 5 * floors;
        for (int y = 69; y <= top; y += 5) for (int x = 0; x < 70; x++) for (int z = 0; z < 70; z++) if (x != 35 || z != 35) cells.put(new Cell(x, y, z), STONE);
        cells.forEach(w::set);
        for (int y = 65; y <= top + 2; y++) w.set(new Cell(35, y, 35), ReachWork.SCAFFOLD);
        Crew crew = job(w, cells).crew();
        for (Cell from : List.of(new Cell(5, 70, 5), new Cell(36, 75, 36), new Cell(5, top + 1, 5), new Cell(60, top + 1, 40), new Cell(36, 70, 36))) {
            List<Cell> way = crew.waysOut.from(from, Map.of());
            assertNotNull(way, from.text());
        }
    }

    /**
     * Shut in on a top floor, a body asks of each block round it whether a way out opens there. Each answer looked at the whole tower again, and
     * a decision is paid for before the next one: a bot that had walled itself in stood thinking for good (live tower, December 30).
     */
    @Test
    void whichBlockToBreakHighUpInATowerIsKnownForLittle() {
        SimWorld w = field(110);
        Map<Cell, String> cells = new LinkedHashMap<>();
        int floors = 10, top = 64 + 5 * floors;
        for (int y = 69; y <= top; y += 5) for (int x = 0; x < 70; x++) for (int z = 0; z < 70; z++) if (x != 35 || z != 35) cells.put(new Cell(x, y, z), STONE);
        cells.forEach(w::set);
        for (int y = 65; y <= top + 2; y++) w.set(new Cell(35, y, 35), ReachWork.SCAFFOLD);
        Cell feet = new Cell(10, top + 1, 10);
        Map<Cell, String> walls = new LinkedHashMap<>();
        for (int y = 1; y <= 4; y++) for (int[] d : new int[][] {{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) walls.put(new Cell(10 + d[0], top + y, 10 + d[1]), STONE);
        cells.putAll(walls);
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of());
        Crew crew = b.job.crew();
        walls.forEach((c, state) -> {
            crew.board.expect(c, state, "b0", 0);
            w.set(c, state);
        });
        SimBody body = b.add("b0", feet, Map.of(STONE, 64, "minecraft:iron_pickaxe", 1));
        b.start();
        Egress egress = new Egress(crew);
        long before = crew.reach().effort().reads();
        BreakOut.Found found = BreakOut.find(crew, egress, body, egress.trap(feet), false, 0);
        long reads = crew.reach().effort().reads() - before;
        assertNotNull(found, "cells read: " + reads);
        assertTrue(found.exit().distanceSquared(feet) <= 9, found.exit().text());
        assertTrue(reads < 1_500_000, "cells read: " + reads);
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

    /** Columns had run 25 blocks ahead of a floor with 5,300 blocks to go, and that floor counted as left over (live tower, December 30). */
    @Test
    void theFrontIsTheFloorWithMuchToDoNotTheHighestBlock() {
        SimWorld w = field(70);
        Map<Cell, String> cells = ends();
        for (int x = 0; x < 40; x++) for (int z = 0; z < 40; z++) for (int y : new int[] {72, 80}) cells.put(new Cell(x, y, z), STONE);
        for (int y = 65; y < 120; y++) cells.put(new Cell(0, y, 0), STONE);
        cells.forEach((c, state) -> { if (c.y() != 80 && c.x() + c.z() > 0 || c.x() + c.z() == 0 && c.y() < 110) w.set(c, state); });
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of());
        b.add("b0", new Cell(20, 73, 20), Map.of(STONE, 64));
        b.start();
        b.run(j -> "structure".equals(j.snapshot().get("phase")), 200);
        Crew crew = b.job.crew();
        crew.supplies.placed(new Cell(0, 110, 0));
        assertEquals(87, crew.supplies.front());
        assertTrue(Trips.aside(110, crew.supplies.front()) && !Trips.aside(80, crew.supplies.front()));
        crew.supplies.placed(new Cell(0, 111, 0));
        assertEquals(87, crew.supplies.front());
    }

    /** Of a storey of 4,800 blocks 850 were left that nobody got to: they held 14,000 panes over them back, with the roof on (live tower, December 31). */
    @Test
    void aStoreyWithLittleToComeHoldsNoDetailsBack() {
        SimWorld w = field(70);
        Map<Cell, String> cells = ends();
        for (int x = 0; x < 40; x++) for (int z = 0; z < 40; z++) for (int y = 80; y < 84; y++) cells.put(new Cell(x, y, z), STONE);
        for (int y = 65; y < 120; y++) cells.put(new Cell(0, y, 0), STONE);
        // 1,200 of its 6,400 are missing
        cells.forEach((c, state) -> { if (c.y() != 83 || c.x() + c.z() == 0 || c.z() * 40 + c.x() >= 1200) w.set(c, state); });
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of());
        b.add("b0", new Cell(20, 84, 35), Map.of(STONE, 64));
        b.start();
        b.run(j -> "structure".equals(j.snapshot().get("phase")), 200);
        Crew crew = b.job.crew();
        crew.supplies.placed(new Cell(0, 119, 0));
        assertEquals(87, crew.supplies.front(), "it is still where most of the work is");
        assertTrue(crew.supplies.finished() >= 119 - 2 * Trips.FLOOR, "but what is over it is furnished");
    }

    /** With its twentieth floor the tower had more cells than the crew's map would take, and each bot searched it for itself again (live, December 30). */
    @Test
    void theMapHoldsAllTheFloorsOfATowerAndGrowsWithIt() {
        SimWorld w = field(70);
        Map<Cell, String> cells = new LinkedHashMap<>();
        int floors = 16, top = 64 + 5 * floors;
        for (int y = 69; y <= top; y += 5) for (int x = 0; x < 100; x++) for (int z = 0; z < 80; z++) if (x != 50 || z != 40) cells.put(new Cell(x, y, z), STONE);
        cells.forEach((c, state) -> { if (c.y() < top || c.z() < 40) w.set(c, state); });
        for (int y = 65; y <= top + 1; y++) w.set(new Cell(50, y, 40), ReachWork.SCAFFOLD);
        Crew crew = job(w, cells).crew();
        crew.siteWalks.at(0);
        Cell low = new Cell(10, 70, 10), high = new Cell(90, top - 4, 70), next = new Cell(20, top + 1, 45);
        assertNotNull(crew.siteWalks.way(low, high));
        assertTrue(crew.siteWalks.walk(low, high) > 100);
        assertEquals(Batch.NEVER, crew.siteWalks.walk(low, next));
        for (int x = 0; x < 100; x++) for (int z = 40; z < 50; z++) {
            Cell c = new Cell(x, top, z);
            if (x == 50 && z == 40) continue;
            w.set(c, STONE);
            crew.siteWalks.changed(c);
        }
        long before = crew.reach().effort().reads();
        crew.siteWalks.at(SiteWalks.EVERY);
        assertTrue(crew.siteWalks.walk(low, next) > 100, "the new rows are on it");
        assertTrue(crew.reach().effort().reads() - before < 2_000_000, "without making it anew: " + (crew.reach().effort().reads() - before));
    }

    /**
     * A bot laid the slabs over the scaffolding it had come up by, and then was sent down there, eleven steps by the crew's map: the map only
     * ever learned new ways. Three such walks took 5,000 ticks each time and failed (live base, January 1).
     */
    @Test
    void aWayBuiltOverSinceTheMapWasMadeIsNotTaken() {
        SimWorld w = field(90);
        Map<Cell, String> cells = new LinkedHashMap<>();
        for (int x = 0; x < 70; x++) for (int z = 0; z < 70; z++) cells.put(new Cell(x, 69, z), STONE);
        List<Cell> holes = List.of(new Cell(1, 69, 1), new Cell(60, 69, 60));
        cells.forEach((c, state) -> { if (!holes.contains(c)) w.set(c, state); });
        for (Cell h : holes) for (int y = 65; y <= 70; y++) w.set(new Cell(h.x(), y, h.z()), ReachWork.SCAFFOLD);
        Crew crew = job(w, cells).crew();
        crew.siteWalks.at(0);
        Cell up = new Cell(58, 70, 60), down = new Cell(60, 65, 62);
        assertTrue(crew.siteWalks.reckoned(up, down) <= 20, "down the hole: " + crew.siteWalks.reckoned(up, down));
        Cell aside = new Cell(59, 70, 63);
        w.set(aside, STONE);
        crew.siteWalks.changed(aside);
        assertFalse(crew.siteWalks.closed(up, down), "a block beside the way");

        Cell hole = holes.getLast();
        w.set(hole.offset(0, 1, 0), "minecraft:air");
        w.set(hole, STONE);
        crew.siteWalks.changed(hole.offset(0, 1, 0));
        crew.siteWalks.changed(hole);
        crew.siteWalks.at(SiteWalks.EVERY);
        assertTrue(crew.siteWalks.closed(up, down));
        crew.siteWalks.at(SiteWalks.EVERY);
        assertTrue(crew.siteWalks.walk(up, down) > 100, "by the other one: " + crew.siteWalks.walk(up, down));
        assertFalse(crew.siteWalks.closed(up, down));
    }

    /**
     * From one floor to the next it is the way to the stairs and back. Only the difference of the two ways from outside was counted, which is
     * nothing for two cells one over the other, and bots went from floor to floor and back for a block or two each time (live tower, December 30).
     */
    @Test
    void aCellOnTheNextFloorIsAsFarOffAsTheStairs() {
        SimWorld w = field(90);
        Map<Cell, String> cells = new LinkedHashMap<>();
        for (int y : new int[] {69, 74}) for (int x = 0; x < 70; x++) for (int z = 0; z < 70; z++) if (x != 0 || z != 0) cells.put(new Cell(x, y, z), STONE);
        cells.forEach(w::set);
        for (int y = 65; y <= 75; y++) w.set(new Cell(0, y, 0), ReachWork.SCAFFOLD);
        Crew crew = job(w, cells).crew();
        crew.siteWalks.at(0);
        Cell low = new Cell(65, 70, 60), high = new Cell(65, 75, 60);
        assertNotNull(crew.siteWalks.way(low, high));
        assertTrue(crew.siteWalks.walk(low, high) >= 250, "there and back: " + crew.siteWalks.walk(low, high));
        assertTrue(crew.siteWalks.walk(low, new Cell(65, 70, 50)) <= 12, "on one floor: " + crew.siteWalks.walk(low, new Cell(65, 70, 50)));
    }

    /**
     * A floor over an open hall: from the last row nobody sees the side the next row goes on, and a player steps out over the edge with the
     * block under his feet. The bots put up a scaffold from the floor below for each row, one at a time (live tower, December 30). Here they
     * have none.
     */
    @Test
    void aFloorGoesOnOverNothingWithoutScaffolding() {
        SimWorld w = field(70);
        Map<Cell, String> cells = ends();
        cells.forEach(w::set);
        for (int x = 0; x < 12; x++) for (int z = 0; z < 16; z++) {
            Cell c = new Cell(x, 80, z);
            cells.put(c, STONE);
            if (z < 3) w.set(c, STONE);
        }
        for (int i = 0; i <= 15; i++) { // the way up
            cells.put(new Cell(-1 - i, 80 - i, 1), STONE);
            w.set(new Cell(-1 - i, 80 - i, 1), STONE);
        }
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of());
        for (int i = 0; i < 2; i++) b.add("b" + i, new Cell(3 + 5 * i, 81, 1), Map.of(STONE, 128));
        b.start();
        b.run(j -> !((Map<?, ?>) j.snapshot().get("front")).isEmpty(), 200);
        assertTrue(((Map<?, ?>) b.job.snapshot().get("front")).containsKey("80"), "what the floor waits for is told: " + b.job.snapshot().get("front"));
        b.run(j -> cells.keySet().stream().allMatch(c -> STONE.equals(w.state(c))), 3_000);
        assertEquals(0, cells.keySet().stream().filter(c -> !STONE.equals(w.state(c))).count(), String.valueOf(b.job.snapshot()));
        assertTrue(b.sim.bodies().stream().allMatch(x -> x.feet().y() == 81), "nobody fell");
    }

    /** Next to its own floor lay a piece of another that nothing led to: six seconds of search for each block of it (live tower, December 30). */
    @Test
    void nobodyStepsOutFromAPieceOfFloorThatNothingLeadsTo() {
        SimWorld w = field(70);
        Map<Cell, String> cells = ends();
        for (int x = 0; x < 30; x++) for (int z = 0; z < 6; z++) if (x < 10 || x > 14) cells.put(new Cell(x, 80, z), STONE);
        for (int i = 0; i <= 15; i++) cells.put(new Cell(-1 - i, 80 - i, 1), STONE);
        cells.forEach((c, state) -> { if (c.y() != 80 || c.z() < 5) w.set(c, state); });
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of());
        SimBody body = b.add("b0", new Cell(8, 81, 2), Map.of(STONE, 64));
        b.start();
        b.run(j -> "structure".equals(j.snapshot().get("phase")), 200);
        Crew crew = b.job.crew();
        crew.siteWalks.at(b.sim.tick());
        List<BuildTask> tasks = new java.util.ArrayList<>(crew.work(b.sim.tick()).pool().tasks());
        tasks.addAll(crew.stanceless(b.sim.tick()));
        Cell here = new Cell(8, 80, 5), there = new Cell(16, 80, 5);
        java.util.function.Function<Cell, List<BuildTask>> of = c -> tasks.stream().filter(t -> t.cell().equals(c)).toList();
        assertEquals(1, of.apply(there).size());
        assertNull(crew.ledges.make("b0", body.feet(), of.apply(there), body.inventory(), 24, b.sim.tick()));
        assertNotNull(crew.ledges.make("b0", body.feet(), of.apply(here), body.inventory(), 24, b.sim.tick()));
    }

    /**
     * Six over the floor below, a body there gets one block of the next floor in and walks on: 30 ticks a block, 5,000 blocks (live tower,
     * December 30). From the edge it is a row.
     */
    @Test
    void aFloorInReachFromBelowIsStillLaidFromItsEdge() {
        SimWorld w = field(70);
        Map<Cell, String> cells = ends();
        for (int x = 0; x < 24; x++) for (int z = 0; z < 30; z++) for (int y : new int[] {74, 81, 82}) cells.put(new Cell(x, y, z), STONE);
        for (int i = 0; i <= 9; i++) cells.put(new Cell(-1 - i, 74 - i, 1), STONE);
        for (int i = 0; i <= 7; i++) cells.put(new Cell(24 + i, 82 - i, 1), STONE);
        for (int x = 24; x < 32; x++) cells.put(new Cell(x, 74, 1), STONE);
        cells.forEach((c, state) -> { if (c.y() < 81 || c.z() < 3) w.set(c, state); });
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of());
        for (int i = 0; i < 3; i++) b.add("b" + i, new Cell(3 + 5 * i, 75, 8), Map.of(STONE, 960, ScaffoldingTest.SCAFFOLDING, 64));
        b.start();
        b.run(j -> cells.keySet().stream().allMatch(c -> STONE.equals(w.state(c))), 7_000);
        assertEquals(0, cells.keySet().stream().filter(c -> !STONE.equals(w.state(c))).count(), String.valueOf(b.job.snapshot()));
    }

    /** The block it is to step out on was spent on the way there, on a step up to the floor, 14 times out of 23 (live tower, December 30). */
    @Test
    void theBlockToStepOutOnIsNotSpentOnTheWay() {
        SimWorld w = field(70);
        Map<Cell, String> cells = ends();
        // a floor a jump and more over the one the body is on: a block on the way would get it up there
        for (int x = 0; x < 20; x++) for (int z = 0; z < 4; z++) cells.put(new Cell(x, 68, z), STONE);
        for (int x = 0; x < 20; x++) cells.put(new Cell(x, 68, 4), STONE);
        for (int i = 0; i < 4; i++) cells.put(new Cell(-1 - i, 68 - i, 1), STONE); // the way up
        cells.forEach((c, state) -> { if (c.z() != 4 || c.y() != 68) w.set(c, state); });
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of());
        SimBody body = b.add("b0", new Cell(2, 65, 6), Map.of(STONE, 64));
        b.start();
        b.run(j -> "structure".equals(j.snapshot().get("phase")), 200);
        Cell next = new Cell(2, 68, 4);
        BuildTask t = b.job.crew().work(b.sim.tick()).pool().tasks().stream().filter(x -> x.cell().equals(next)).findFirst().orElse(null);
        assertNotNull(t, String.valueOf(b.job.crew().work(b.sim.tick()).pool().tasks()));
        b.job.crew().siteWalks.at(b.sim.tick());
        Scout.Dig out = b.job.crew().ledges.make("b0", body.feet(), List.of(t), body.inventory(), 24, b.sim.tick());
        assertNotNull(out);
        assertTrue(!out.rules().others().test(next), "there it may");
        assertTrue(out.rules().others().test(new Cell(2, 65, 5)) && out.rules().others().test(new Cell(2, 68, 5)), "nowhere else");
    }

    /**
     * For the next row of a floor a bot puts a scaffold up from the floor below and goes on along the row. Others came 70 blocks up for that one
     * scaffold and went away again, since the one who was there had the row (live tower, December 30).
     */
    @Test
    void nobodyComesFromAnotherFloorForATowerWhereATeammateIs() {
        SimWorld w = field(90);
        Map<Cell, String> cells = new LinkedHashMap<>();
        for (int y : new int[] {69, 79}) for (int x = 0; x < 70; x++) for (int z = 0; z < 20; z++) if (x != 0 || z != 0) cells.put(new Cell(x, y, z), STONE);
        cells.forEach(w::set);
        for (int y = 65; y <= 80; y++) w.set(new Cell(0, y, 0), ReachWork.SCAFFOLD);
        Cell lamp = new Cell(5, 84, 5);
        cells.put(lamp, STONE);
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of());
        Crew crew = b.job.crew();
        Map<String, Integer> bag = Map.of(STONE, 4, ScaffoldingTest.SCAFFOLDING, 32);
        SimBody under = b.add("under", new Cell(8, 65, 8), bag);
        b.start();
        assertTrue(ScaffoldMoves.comesFor(crew, "under", under.feet(), lamp), "alone it goes");
        b.job.join(b.add("there", new Cell(40, 80, 10), bag));
        assertTrue(!ScaffoldMoves.comesFor(crew, "under", under.feet(), lamp));
        assertTrue(ScaffoldMoves.comesFor(crew, "there", new Cell(40, 80, 10), lamp));
    }

    /**
     * Whether a cell that was opened up is lost to it is asked each tick, and the plan of the whole site was made anew for that with every block
     * anybody placed: a quarter of the base's server (live, December 31).
     */
    @Test
    void thePlanOfTheWholeSiteServesForAWhile() {
        SimWorld w = field(90);
        Map<Cell, String> cells = new LinkedHashMap<>();
        for (int x = 0; x < 70; x++) for (int z = 0; z < 70; z++) cells.put(new Cell(x, 65, z), STONE);
        BuildJob job = job(w, cells);
        w.listen(job.changes());
        Crew crew = job.crew();
        var plan = crew.whole(0);
        w.set(new Cell(5, 65, 5), STONE);
        assertSame(plan, crew.whole(10));
        var next = crew.whole(100);
        assertTrue(next != plan, "made anew");
        assertSame(next, crew.whole(), "nothing has changed since");
    }

    /** The lid of a hole comes out where a column leads out past it. Three bots put theirs on over their own heads (live tower, January 1). */
    @Test
    void theLidOfADeepHoleComesOutForAColumn() {
        SimWorld w = field(90);
        Map<Cell, String> cells = new LinkedHashMap<>();
        for (int x = 0; x < 80; x++) for (int z = 0; z < 80; z++) for (int y = 65; y <= 70; y++) cells.put(new Cell(x, y, z), STONE);
        cells.forEach(w::set);
        for (int x = 40; x <= 41; x++) for (int y = 66; y <= 67; y++) w.set(new Cell(x, y, 40), "minecraft:air");
        for (int y = 69; y <= 70; y++) w.set(new Cell(41, y, 40), "minecraft:air");
        for (int y = 65; y <= 70; y++) w.set(new Cell(80, y, 40), ReachWork.SCAFFOLD);
        Egress egress = new Egress(job(w, cells).crew());
        assertEquals(List.of(), egress.climb(new Cell(40, 66, 40)));
        assertEquals(new Cell(41, 68, 40), egress.lid(new Cell(40, 66, 40), c -> true));
        assertNull(egress.lid(new Cell(40, 66, 40), c -> false));
        w.set(new Cell(41, 66, 40), ReachWork.SCAFFOLD).set(new Cell(41, 67, 40), ReachWork.SCAFFOLD);
        assertEquals(new Cell(41, 68, 40), new Egress(job(w, cells).crew()).lid(new Cell(40, 66, 40), c -> true), "begun already");
    }

    /** Out of a hole first, a body leaves the lid off while another is still in there. */
    @Test
    void nobodyClosesTheWayOutOverAnother() {
        SimWorld w = field(90);
        Map<Cell, String> cells = new LinkedHashMap<>();
        for (int x = 0; x < 80; x++) for (int z = 0; z < 80; z++) for (int y = 65; y <= 68; y++) cells.put(new Cell(x, y, z), STONE);
        cells.forEach(w::set);
        for (int y = 66; y <= 67; y++) w.set(new Cell(40, y, 40), ReachWork.SCAFFOLD);
        Cell lid = new Cell(40, 68, 40), beside = new Cell(42, 69, 40);
        w.set(lid, "minecraft:air");
        for (int y = 65; y <= 68; y++) w.set(new Cell(80, y, 40), ReachWork.SCAFFOLD);
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of());
        b.add("b0", beside, Map.of());
        b.start();
        b.job.crew().phase(Phase.STRUCTURE);
        WayOut ways = new WayOut(b.job.crew());
        BuildTask put = new BuildTask(BuildTask.Kind.PLACE, lid, STONE, null, Map.of(STONE, 1), null, false, 0, true, false, false, false);
        assertTrue(ways.keeps(beside, put, 20));
        b.sim.hub().join(BuildRig.JOB, b.add("b1", new Cell(44, 69, 40), Map.of()));
        b.sim.body("b1").setPose(40.5, 66, 40.5);
        assertFalse(ways.keeps(beside, put, 20));
    }

    /**
     * The base's structure stood still over two cells with shut-in bots in them, and after that its clean-up began: the details, 370 blocks of glass and
     * what hangs, had never had their turn (live, January 1).
     */
    @Test
    void afterAStandstillOfTheStructureTheDetailsHaveTheirTurn() {
        SimWorld w = field(70);
        Map<Cell, String> cells = ends();
        Cell taken = new Cell(0, 66, 0);
        for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++) for (int y = 65; y <= 68; y++) if (x != 0 || z != 0 || y == 65) cells.put(new Cell(x, y, z), OBSIDIAN);
        for (int x = 2; x < 6; x++) for (int y = 65; y < 74 - x; y++) cells.put(new Cell(x, y, 0), STONE); // steps up to the rim
        cells.forEach(w::set);
        cells.put(taken, STONE); // somebody stands there, and nothing lets him out
        Cell glass = new Cell(5, 69, 0), scaffold = new Cell(20, 65, 20);
        cells.put(glass, "minecraft:white_stained_glass");
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of());
        b.add("b0", new Cell(-8, 65, 2), Map.of(STONE, 8, "minecraft:white_stained_glass", 1));
        b.add("b1", taken, Map.of());
        b.job.crew().board.restoreScaffold(scaffold, ReachWork.SCAFFOLD, "b0");
        b.job.crew().board.expectScaffold(scaffold, ReachWork.SCAFFOLD, "b0", 0);
        w.set(scaffold, ReachWork.SCAFFOLD);
        b.start();
        b.run(j -> w.state(glass).startsWith("minecraft:white_stained_glass") || j.status() != JobStatus.RUNNING, 6_000);
        assertTrue(w.state(glass).startsWith("minecraft:white_stained_glass"), b.sim.tick() + " " + b.job.snapshot());
    }

    /**
     * No stairs are drawn in a tower, and its last column had come down: six bots were upstairs and four on the ground, and nobody got to what was left up there
     * (live, January 1). Who is on the ground puts one up, to where the work is and not to the first ledge over his head, and it stays as long as there is some.
     */
    @Test
    void whoIsOnTheGroundPutsAColumnUpToTheFloorsWithoutAWay() {
        SimWorld w = field(70);
        Map<Cell, String> cells = ends();
        for (int x = 0; x < 30; x++) for (int z = 0; z < 30; z++) {
            cells.put(new Cell(x, 65, z), OBSIDIAN);
            cells.put(new Cell(x, 104, z), OBSIDIAN);
            cells.put(new Cell(x, 110, z), OBSIDIAN);
            if (x == 0 || x == 29 || z == 0 || z == 29) for (int y = 66; y < 110; y++) cells.put(new Cell(x, y, z), OBSIDIAN);
        }
        for (int y = 105; y < 108; y++) for (int z = 14; z < 16; z++) cells.remove(new Cell(0, y, z)); // the one door, high over the ground
        for (int z = 3; z < 7; z++) cells.put(new Cell(-1, 90, z), OBSIDIAN); // a ledge under it that leads nowhere
        cells.forEach(w::set);
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of());
        Crew crew = b.job.crew();
        Cell left = new Cell(15, 105, 15);
        w.set(left, ReachWork.SCAFFOLD);
        crew.board.restoreScaffold(left, ReachWork.SCAFFOLD, "b0");
        b.add("b0", new Cell(-8, 65, 2), Map.of("minecraft:scaffolding", 64));
        b.start();
        b.run(5);
        crew.waysOut.from(new Cell(-1, 91, 4), Map.of()); // the crew knows the ledge, too
        assertTrue(crew.entrance.plan(b.sim.body("b0"), b.sim.tick() + 300), String.valueOf(b.job.snapshot()));
        Cell exit = crew.scaffolding.entrance();
        assertTrue(exit.y() == 105 && exit.x() == 0, exit.text());
        assertTrue(crew.scaffolding.ofEntrance(new Cell(-1, 65, exit.z())) && crew.scaffolding.ofEntrance(new Cell(-1, 104, exit.z())), "from the ground to the sill");
        assertFalse(crew.entrance.plan(b.sim.body("b0"), b.sim.tick() + 1_000), "one is enough");
        crew.entrance.look(b.sim.tick() + 1_000);
        assertFalse(crew.entrance.over(), "there is work up there");
        b.run(j -> !crew.board.scaffolds().containsKey(left), 4_000);
        assertEquals("minecraft:air", w.state(left), String.valueOf(b.job.snapshot()));
        b.run(j -> j.status() != JobStatus.RUNNING, 4_000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        assertEquals(65, b.sim.body("b0").feet().y(), "and he is down again");
        assertEquals(Map.of(), crew.board.scaffolds());
    }

    /** However far off he is: eight bots were on the upper floors of the tower when the last column to the ground came down (live, January 1). */
    @Test
    void theLastColumnDownStaysWhileSomebodyIsUpThere() {
        SimWorld w = field(90);
        Map<Cell, String> cells = new LinkedHashMap<>();
        for (int x = 0; x < 80; x++) for (int z = 0; z < 80; z++) for (int y = 75; y <= 76; y++) cells.put(new Cell(x, y, z), STONE);
        cells.forEach(w::set);
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of());
        Crew crew = b.job.crew();
        for (int x : new int[] {10, 60}) for (int y = 65; y <= 76; y++) {
            w.set(new Cell(x, y, -1), ReachWork.SCAFFOLD);
            crew.board.restoreScaffold(new Cell(x, y, -1), ReachWork.SCAFFOLD, "b0");
        }
        b.add("b0", new Cell(-5, 65, 0), Map.of());
        b.start();
        crew.phase(Phase.CLEANUP);
        b.sim.hub().join(BuildRig.JOB, b.add("b1", new Cell(70, 77, 70), Map.of()));
        WayOut ways = new WayOut(crew);
        Cell feet = new Cell(-5, 65, 0);
        BuildTask one = Openings.breaking(new Cell(10, 65, -1)), other = Openings.breaking(new Cell(60, 65, -1));
        assertTrue(ways.keeps(feet, one, 20), "there is another");
        for (int y = 65; y <= 76; y++) w.set(new Cell(10, y, -1), "minecraft:air");
        assertFalse(ways.keeps(feet, other, 20));
        b.sim.body("b1").setPose(-3.5, 65, 0.5);
        assertTrue(ways.keeps(feet, other, 20), "nobody is up there any more");
    }

    /**
     * Whether somebody is on the scaffolding a piece hangs together with was worked out anew for each of a thousand pieces: two fifths of the tower's
     * server (January 1). One answer serves them all, until a piece goes or somebody moves.
     */
    @Test
    void whoIsOnTheScaffoldingIsKnownUntilItChanges() {
        SimWorld w = field(90);
        Map<Cell, String> cells = new LinkedHashMap<>();
        for (int x = 0; x < 70; x++) for (int z = 0; z < 70; z++) cells.put(new Cell(x, 65, z), STONE);
        cells.forEach(w::set);
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of());
        Crew crew = b.job.crew();
        for (int x : new int[] {20, 30}) for (int y = 66; y <= 70; y++) {
            w.set(new Cell(x, y, 20), ReachWork.SCAFFOLD);
            crew.board.restoreScaffold(new Cell(x, y, 20), ReachWork.SCAFFOLD, "b0");
        }
        b.add("b0", new Cell(10, 66, 10), Map.of());
        b.start();
        crew.active("b0", true);
        b.sim.body("b0").setPose(20.5, 71, 20.5);
        assertTrue(crew.scaffoldBusy(new Cell(20, 66, 20), "b1"));
        assertFalse(crew.scaffoldBusy(new Cell(30, 66, 20), "b1"));
        b.sim.body("b0").setPose(30.5, 71, 20.5);
        assertFalse(crew.scaffoldBusy(new Cell(20, 66, 20), "b1"), "he has gone over");
        assertTrue(crew.scaffoldBusy(new Cell(30, 66, 20), "b1"));
        w.set(new Cell(30, 68, 20), "minecraft:air");
        assertFalse(crew.scaffoldBusy(new Cell(30, 66, 20), "b1"), "it no longer hangs together with his");
        for (int x = 21; x <= 26; x++) {
            w.set(new Cell(x, 70, 20), ReachWork.SCAFFOLD);
            crew.board.restoreScaffold(new Cell(x, 70, 20), ReachWork.SCAFFOLD, "b0");
        }
        for (int y = 66; y <= 70; y++) {
            w.set(new Cell(27, y, 20), ReachWork.SCAFFOLD);
            crew.board.restoreScaffold(new Cell(27, y, 20), ReachWork.SCAFFOLD, "b0");
        }
        b.sim.body("b0").setPose(20.5, 71, 20.5);
        assertTrue(crew.scaffoldBusy(new Cell(27, 66, 20), "b1"), "so small a one he may need to get down by");
        for (int y = 66; y <= 85; y++) for (int z = 21; z <= 24; z++) {
            w.set(new Cell(27, y, z), ReachWork.SCAFFOLD);
            crew.board.restoreScaffold(new Cell(27, y, z), ReachWork.SCAFFOLD, "b0");
        }
        assertTrue(crew.scaffoldBusy(new Cell(20, 66, 20), "b1"), "his own column");
        assertFalse(crew.scaffoldBusy(new Cell(27, 66, 20), "b1"), "his own holds without the other end of the bridge");
        assertTrue(crew.scaffoldBusy(new Cell(20, 65, 20), "b1"), "the floor under his column");
        b.sim.body("b0").setPose(20.5, 71, 21.5);
        crew.newTick();
        b.sim.body("b0").setPose(10.5, 66, 10.5);
        crew.newTick();
        assertFalse(crew.scaffoldBusy(new Cell(20, 66, 20), "b1"), "nobody is on it, and he did not come up by it");
        for (int y = 66; y <= 71; y++) {
            b.sim.body("b0").setPose(27.5, y, 24.5);
            crew.newTick();
        }
        b.sim.body("b0").setPose(40.5, 66, 24.5);
        crew.newTick();
        assertTrue(crew.scaffoldBusy(new Cell(27, 66, 24), "b1"), "he came by it");
    }

    /** Nine bots of the tower broke the foot of the scaffolding they stood on and fell to their deaths in one night (live, January 1). */
    @Test
    void nobodyBreaksTheFootOfWhatHeStandsOn() {
        SimWorld w = field(40);
        for (int y = 65; y <= 90; y++) for (int x = 29; x <= 30; x++) w.set(new Cell(x, y, 20), STONE);
        Cell foot = new Cell(30, 91, 20);
        for (Cell c : List.of(foot, new Cell(31, 91, 20), new Cell(31, 92, 20))) w.set(c, ReachWork.SCAFFOLD);
        WorkReach reach = new SimBuild(w, BuildRig.template(ends()), BuildOptions.defaults(), List.of()).job.crew().reach();
        BuildTask cut = Openings.breaking(foot);
        Cell hanging = new Cell(31, 93, 20), ledge = new Cell(29, 91, 20);
        assertEquals("own_footing", reach.check(hanging, cut));
        assertNull(reach.check(ledge, cut));
        var spots = reach.spots(hanging, List.of(cut), Set.of()).spots();
        assertEquals(List.of(new Cell(30, 92, 20)), spots.stream().map(WorkReach.Spot::stand).toList(), "from there it is a step down");
        assertEquals("own_footing", reach.check(hanging, Openings.breaking(new Cell(30, 90, 20))), "nor the block it all stands on");
        w.set(new Cell(31, 90, 20), STONE);
        assertNull(reach.check(hanging, cut), "the other column stands by itself now");
    }

    /** And what the crew remembers from before the job went on is no older than that. */
    @Test
    void boxesSeenBeforeARestartStayReadOnAWideSite() {
        SimWorld w = field(90);
        Map<Cell, String> cells = ends();
        cells.forEach(w::set);
        cells.put(new Cell(0, 65, 8), "minecraft:bookshelf"); // nobody has it
        Cell box = new Cell(-6, 65, -6);
        w.putContainer(box, "minecraft:chest", Map.of("minecraft:bricks", 64));
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of(box));
        b.sim.step();
        b.sim.step();
        b.job.crew().ledger().stock().observe(box, Map.of("minecraft:bricks", 64), 0, "b0");
        b.add("b0", new Cell(-4, 65, -4), Map.of());
        b.start();
        b.run(400);
        assertEquals(0, b.job.crew().ledger().container(box).orElseThrow().seenTick(), "nobody opened it again");
    }

    /** For six items nobody had the crew opened all 400 boxes of the base again every two minutes (live, January 1): whoever fills one tells it. */
    @Test
    void readBoxesStayReadOnAWideSite() {
        for (boolean wide : new boolean[] {true, false}) {
            SimWorld w = field(90);
            Map<Cell, String> cells = wide ? ends() : new LinkedHashMap<>(Map.of(new Cell(0, 65, 8), STONE));
            Cell box = new Cell(-6, 65, -6);
            w.putContainer(box, "minecraft:chest", Map.of(STONE, 64));
            SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of(box));
            Crew crew = b.job.crew();
            assertEquals(wide, crew.wide());
            crew.ledger().stock().observe(box, Map.of(STONE, 64), 100, "b0");
            crew.supplies.old(100);
            assertEquals(wide ? List.of() : List.of(box), crew.supplies.old(100 + Supplies.MAX_LOOK_AGAIN));
            assertEquals(List.of(box), crew.supplies.old(100 + Supplies.WIDE_LOOK_AGAIN));
        }
    }

    /** Live base, January 1: towers stood on the lids of two supply boxes, and no box opens with something on it. */
    @Test
    void aTowerOnTheLidOfABoxMayGoAndNoneIsPutThere() {
        SimWorld w = field(90);
        Map<Cell, String> cells = new LinkedHashMap<>();
        for (int x = 0; x < 70; x++) cells.put(new Cell(x, 66, 0), STONE);
        cells.put(new Cell(40, 90, 40), STONE);
        cells.forEach(w::set);
        Cell box = new Cell(20, 66, 20), on = new Cell(20, 67, 20), free = new Cell(30, 66, 20);
        for (int y = 66; y <= 71; y++) cells.put(new Cell(20, y, 20), "minecraft:air");
        cells.put(free, "minecraft:air");
        w.putContainer(box, "minecraft:shulker_box[facing=up]", Map.of(STONE, 64));
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of(box));
        Crew crew = b.job.crew();
        b.rig.ledger.scope(c -> true);
        b.rig.ledger.addContainer(box);
        for (int y = 67; y <= 70; y++) {
            w.set(new Cell(20, y, 20), ReachWork.SCAFFOLD);
            crew.board.restoreScaffold(new Cell(20, y, 20), ReachWork.SCAFFOLD, "b0");
        }
        b.add("b0", new Cell(10, 65, 10), Map.of());
        b.start();
        crew.active("b0", true);
        assertFalse(b.rig.ledger.isProtected(on), "nobody is on it");
        assertTrue(b.rig.ledger.isProtected(free), "the house goes there");
        b.sim.body("b0").setPose(20.5, 71, 20.5);
        assertTrue(b.rig.ledger.isProtected(on), "he stands on it");
        crew.newTick();
        assertTrue(crew.reserved().contains(on));
        assertFalse(crew.kept().contains(on), "the site is still cleared there");
        assertNull(com.vulpine.mcb.core.build.scaffold.Columns.columnScaffold(25, 25, 80, c -> c.equals(new Cell(25, 66, 25)) ? "minecraft:shulker_box[facing=up]" : "minecraft:air",
            crew.board.facts(), Set.of(), true));
    }

    /** On a wide site a wall with a step behind it is three blocks to take out. Bots of the tower sat in a hole between two floors (live, December 31). */
    @Test
    void aWayOfThreeBlocksIsDugWhereNoneOfTwoLeadsOut() {
        SimWorld w = field(90);
        Map<Cell, String> cells = new LinkedHashMap<>();
        for (int x = 0; x < 70; x++) for (int z = 0; z < 70; z++) for (int y = 65; y <= 68; y++) cells.put(new Cell(x, y, z), "minecraft:bedrock");
        Cell feet = new Cell(2, 66, 40);
        for (Cell c : List.of(feet, feet.offset(0, 1, 0), new Cell(0, 67, 40))) cells.remove(c);
        List<Cell> ours = List.of(new Cell(0, 66, 40), new Cell(1, 66, 40), new Cell(1, 67, 40));
        ours.forEach(c -> cells.put(c, STONE));
        cells.forEach((c, state) -> { if (!ours.contains(c)) w.set(c, state); });
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of());
        Crew crew = b.job.crew();
        for (Cell c : ours) {
            crew.board.expect(c, STONE, "b0", 0);
            w.set(c, STONE);
        }
        SimBody body = b.add("b0", feet, Map.of(STONE, 64, "minecraft:iron_pickaxe", 1, ScaffoldPlans.ITEM, 32));
        b.start();
        Egress egress = new Egress(crew);
        assertNull(BreakOut.find(crew, egress, body, egress.trap(feet), false, 0), "two are not enough");
        BreakOut.Found found = BreakOut.find(crew, egress, body, egress.trap(feet), false, true, 0);
        assertNotNull(found);
        assertEquals(Set.copyOf(ours), Set.copyOf(found.blocks()));
    }

    /**
     * At the bottom of a hole the drawing fills to the top a column of scaffolding leads out, and comes down again for the blocks. Every cell of the
     * hole was kept for its block, and three bots that held 1,700 scaffolds between them sat in one for an hour (live tower, December 31).
     */
    @Test
    void outOfAHoleTheDrawingFillsABodyClimbsOnScaffolding() {
        SimWorld w = field(90);
        Map<Cell, String> cells = new LinkedHashMap<>();
        for (int x = 0; x < 80; x++) for (int z = 0; z < 80; z++) for (int y = 65; y <= 69; y++) cells.put(new Cell(x, y, z), STONE);
        cells.forEach(w::set);
        for (int x = 40; x <= 41; x++) for (int y = 66; y <= 69; y++) w.set(new Cell(x, y, 40), "minecraft:air");
        for (int y = 65; y <= 69; y++) w.set(new Cell(80, y, 40), ReachWork.SCAFFOLD);
        List<Cell> column = new Egress(job(w, cells).crew()).climb(new Cell(40, 66, 40));
        assertFalse(column.isEmpty());
        assertTrue(column.stream().allMatch(c -> c.x() >= 40 && c.x() <= 41 && c.z() == 40 && c.y() >= 66 && c.y() <= 69), column.toString());
    }

    /**
     * On a ledge a body drops off and does not get back up to, it is nowhere on the map of the walks: a place 147 blocks under it counted as 18 steps
     * off, and a bot walked there for 5,600 ticks (the live tower in the simulator, December 31).
     */
    @Test
    void fromALedgeThePlaceFarBelowIsAsFarAsTheWayDown() {
        SimWorld w = field(110);
        Map<Cell, String> cells = new LinkedHashMap<>();
        int top = 64 + 5 * 8;
        for (int y = 69; y <= top; y += 5) for (int x = 0; x < 70; x++) for (int z = 0; z < 70; z++) if (x != 35 || z != 35) cells.put(new Cell(x, y, z), STONE);
        for (int y = top + 1; y <= top + 3; y++) cells.put(new Cell(10, y, 10), STONE);
        cells.forEach(w::set);
        for (int y = 65; y <= top + 2; y++) w.set(new Cell(35, y, 35), ReachWork.SCAFFOLD);
        Crew crew = job(w, cells).crew();
        Cell ledge = new Cell(10, top + 4, 10), below = new Cell(12, 65, 10);
        int floor = crew.siteWalks.walk(new Cell(11, top + 1, 10), below);
        assertTrue(floor > 80, "from the floor round it: " + floor);
        assertTrue(crew.siteWalks.walk(ledge, below) >= floor, "from the ledge: " + crew.siteWalks.walk(ledge, below));
    }

    /**
     * What the body's own search did not come to is not next door: the other side of a wall is as far as the way round it. Two cells as far from
     * outside as each other counted as side by side, and walks said to be 2, 3 and 17 blocks took 840, 2,011 and 2,402 ticks (the live base in
     * the simulator, December 31).
     */
    @Test
    void theOtherSideOfAWallIsAsFarOffAsTheWayRoundIt() {
        SimWorld w = field(90);
        Map<Cell, String> cells = new LinkedHashMap<>();
        for (int x = 0; x < 90; x++) for (int y = 65; y < 70; y++) cells.put(new Cell(x, y, 40), STONE);
        for (int z = 0; z < 80; z++) cells.put(new Cell(0, 65, z), STONE);
        cells.forEach(w::set);
        Crew crew = job(w, cells).crew();
        crew.siteWalks.at(0);
        Cell here = new Cell(45, 65, 39), there = new Cell(45, 65, 41);
        assertNotNull(crew.siteWalks.way(new Cell(91, 65, 40), there), "the map begins at the end of the wall");
        assertTrue(crew.siteWalks.reckoned(here, there) >= 80, "round the wall: " + crew.siteWalks.reckoned(here, there));
        assertTrue(crew.siteWalks.walk(here, there) <= 10, "at least: " + crew.siteWalks.walk(here, there));
        Cell far = new Cell(85, 65, 10);
        assertEquals(crew.siteWalks.walk(here, far), crew.siteWalks.reckoned(here, far), "over the open ground");
    }

    /**
     * What is down the passage comes before what is behind the wall, in however many zones. Ten bots walked 300 to 500 blocks for one block each, with
     * two dozen they could have placed within 25 steps (the live base in the simulator, December 31).
     */
    @Test
    void whatIsNearOnFootComesBeforeWhatIsNearBehindAWall() {
        SimWorld w = field(90);
        Map<Cell, String> cells = new LinkedHashMap<>();
        for (int x = -50; x < 70; x++) for (int y = 65; y < 90; y++) cells.put(new Cell(x, y, 40), STONE);
        cells.forEach(w::set);
        for (int x = -40; x < 60; x += 8) for (int z = 42; z < 66; z += 8) cells.put(new Cell(x, 65, z), STONE);
        Cell near = new Cell(10, 65, 10);
        cells.put(near, STONE);
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of());
        b.add("b0", new Cell(10, 65, 38), Map.of(STONE, 64));
        b.start();
        b.run(j -> w.state(near).equals(STONE), 1_200);
        assertEquals(STONE, w.state(near));
        assertEquals(3001, ((Number) b.job.snapshot().get("done")).intValue(), "the first of them");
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
        assertNotNull(crew.siteWalks.way(under, end), "the map is made for whoever asks first");
        assertEquals(95, crew.siteWalks.walk(under, end));
        assertEquals(Batch.NEVER, crew.siteWalks.walk(under, over));
        assertNull(crew.siteWalks.way(under, over));
        assertEquals(Batch.NEVER, crew.siteWalks.walk(over, end), "nor does one who is up there get down");
        assertEquals(-1, crew.siteWalks.walk(over, new Cell(50, ROOF + 1, 50)), "it does not say where on the roof that one gets to");
        long reads = crew.reach().effort().reads();
        assertEquals(95, crew.siteWalks.walk(end, under));
        assertTrue(crew.reach().effort().reads() - reads < 20_000, "the map is there");
        for (int y = 65; y <= ROOF; y++) {
            Cell c = new Cell(-1, y, 7);
            w.set(c, ReachWork.SCAFFOLD);
            crew.waysOut.changed(c);
            crew.siteWalks.changed(c);
        }
        crew.siteWalks.at(SiteWalks.EVERY - 1);
        assertEquals(Batch.NEVER, crew.siteWalks.walk(under, over));
        crew.siteWalks.at(SiteWalks.EVERY);
        assertTrue(crew.siteWalks.walk(under, over) > 0, "the scaffolding is on the new map");
        List<Cell> way = crew.siteWalks.way(under, over);
        assertEquals(under, way.getFirst());
        assertEquals(over, way.getLast());
        assertEquals(way.size(), Set.copyOf(way).size(), "no cell twice");
        assertTrue(way.contains(new Cell(-1, 67, 7)), "up the scaffolding");
        for (int i = 1; i < way.size(); i++) {
            Cell a = way.get(i - 1), b = way.get(i);
            assertTrue(Math.abs(a.x() - b.x()) <= 1 && Math.abs(a.z() - b.z()) <= 1, a + " to " + b);
        }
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

    /**
     * One of ten bodies had 28 scaffolds and work of its own; for the others that was enough, so that no idle tower came down for
     * theirs, and 500 cells waited (live tower, December 30).
     */
    @Test
    void whatATeammateAtTheOtherEndHoldsIsNoScaffoldingInHand() {
        SimWorld w = field(90).drops(SimWorld.DropMode.ENTITIES);
        Map<Cell, String> cells = new LinkedHashMap<>();
        for (int x : new int[] {-60, -44}) for (int y = 65; y < 74; y++) cells.put(new Cell(x, y, 0), STONE);
        cells.forEach(w::set);
        Cell first = new Cell(-60, 74, 0), second = new Cell(-44, 74, 0);
        cells.put(first, STONE);
        cells.put(second, STONE);
        for (int x = 20; x < 60; x++) for (int z = -10; z <= 10; z++) cells.put(new Cell(x, 65, z), "minecraft:bricks");
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of());
        b.add("a", new Cell(-56, 65, 3), Map.of(STONE, 2, ScaffoldingTest.SCAFFOLDING, 8));
        b.add("b", new Cell(18, 65, 3), Map.of("minecraft:bricks", 40 * 21, ScaffoldingTest.SCAFFOLDING, 28));
        b.start();
        b.run(j -> STONE.equals(w.state(first)) && STONE.equals(w.state(second)), 1_500);
        assertEquals(List.of(STONE, STONE), List.of(w.state(first), w.state(second)), String.valueOf(b.job.snapshot()));
        assertTrue(cells.keySet().stream().anyMatch(c -> c.x() >= 20 && !"minecraft:bricks".equals(w.state(c))), "the other one is not done yet");
    }

    private static final String LOG = "minecraft:oak_log[axis=y]", OBSIDIAN = "minecraft:obsidian";

    /** A block at each end, so that the site is wide, and nothing but it between them. */
    private static Map<Cell, String> ends() {
        Map<Cell, String> cells = new LinkedHashMap<>();
        cells.put(new Cell(-45, 65, 0), STONE);
        cells.put(new Cell(45, 65, 0), STONE);
        return cells;
    }

    /** The walls, floor and ceiling of a room 5 by 5 by 5 from {@code low} up. */
    private static void shell(Map<Cell, String> into, Cell low, String state) {
        for (int x = 0; x < 5; x++) for (int y = 0; y < 5; y++) for (int z = 0; z < 5; z++) {
            if (x == 0 || x == 4 || y == 0 || y == 4 || z == 0 || z == 4) into.put(low.offset(x, y, z), state);
        }
    }

    @Test
    void aBodyDigsInToAPostThatHangsInAClosedRoomAndLeavesTheRoomClosed() {
        SimWorld w = field(70);
        Map<Cell, String> cells = ends();
        shell(cells, new Cell(0, 65, 0), STONE);
        cells.forEach(w::set);
        Cell post = new Cell(2, 68, 2); // under the ceiling: it is clicked on from below
        cells.put(post, LOG);
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of());
        for (int i = 0; i < 2; i++) b.add("b" + i, new Cell(-6, 65, i), Map.of("minecraft:oak_log", 1, STONE, 8, "minecraft:dirt", 8, "minecraft:iron_pickaxe", 1));
        b.start();
        b.run(12_000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        cells.forEach((c, state) -> assertEquals(state, w.state(c), c.text()));
        assertTrue(b.sim.bodies().stream().allMatch(x -> new Egress(b.job.crew()).out(x.feet())), "and nobody is left inside");
    }

    /**
     * As before, but the walls are stairs, and what is over and under them no pickaxe of theirs gets. A walk digs through whole blocks only, so no way in was
     * found to the last hoppers of two sorters, closed in by stairs and slabs (live base, January 1). A player takes out three stairs and puts them back.
     */
    @Test
    void aBodyOpensAWayInThroughStairsAndClosesItBehindItself() {
        SimWorld w = field(70);
        Map<Cell, String> cells = ends();
        for (int x = -1; x < 6; x++) for (int y = 65; y < 70; y++) for (int z = -1; z < 6; z++) cells.put(new Cell(x, y, z), OBSIDIAN); // walls two thick
        for (int x = 1; x < 4; x++) for (int y = 66; y < 69; y++) for (int z = 1; z < 4; z++) cells.remove(new Cell(x, y, z));
        cells.replaceAll((c, state) -> OBSIDIAN.equals(state) && c.y() > 65 && c.y() < 69 ? "minecraft:stone_brick_stairs[facing="
            + (c.x() < 1 ? "west" : c.x() > 3 ? "east" : c.z() < 1 ? "north" : "south") + ",half=bottom,shape=straight,waterlogged=false]" : state); // their backs to the outside
        cells.forEach(w::set);
        Cell post = new Cell(2, 68, 2);
        cells.put(post, LOG);
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of());
        for (int i = 0; i < 2; i++) b.add("b" + i, new Cell(-6, 65, i), Map.of("minecraft:oak_log", 1, STONE, 8, "minecraft:dirt", 8, "minecraft:iron_pickaxe", 1));
        b.start();
        b.run(12_000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        cells.forEach((c, state) -> assertEquals(state, w.state(c), c.text()));
        assertTrue(b.sim.bodies().stream().allMatch(x -> new Egress(b.job.crew()).out(x.feet())), "and nobody is left inside");
    }

    /** Powder falls through nothing but what can be replaced: on dust and on a rail it stays. Four of the base waited for a whole block there (live, January 1). */
    @Test
    void concretePowderGoesOnDustAndOnARail() {
        SimWorld w = field(70);
        Map<Cell, String> cells = ends();
        for (int x = 0; x < 3; x++) for (int z = 0; z < 3; z++) cells.put(new Cell(x, 65, z), STONE);
        cells.put(new Cell(0, 66, 1), "minecraft:redstone_wire[east=none,north=none,power=0,south=none,west=none]");
        cells.put(new Cell(2, 66, 1), "minecraft:rail[shape=north_south,waterlogged=false]");
        for (int x : new int[] {0, 2}) {
            cells.put(new Cell(x, 66, 0), STONE);
            cells.put(new Cell(x, 67, 0), STONE);
            cells.put(new Cell(x, 67, 1), "minecraft:green_concrete_powder");
        }
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of());
        b.add("b0", new Cell(-6, 65, 0), Map.of(STONE, 32, "minecraft:redstone", 2, "minecraft:rail", 2, "minecraft:green_concrete_powder", 4, "minecraft:iron_pickaxe", 1));
        b.start();
        b.run(12_000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        assertEquals("minecraft:green_concrete_powder", w.state(new Cell(0, 67, 1)));
        assertEquals("minecraft:green_concrete_powder", w.state(new Cell(2, 67, 1)));
    }

    /**
     * A pane that keeps a basin in is missing, and the water runs out by there and down over where dust belongs. The pane was not put in because of the water
     * under it, and the dust not because of the water on it (live base, January 1). What only runs there goes once the gap is closed.
     */
    @Test
    void theGapThatABasinRunsOutByIsClosedAlthoughItRunsUnderIt() {
        SimWorld w = field(70);
        Map<Cell, String> cells = ends();
        for (int x = 0; x < 4; x++) for (int z = 0; z < 3; z++) cells.put(new Cell(x, 65, z), STONE);
        for (int z = 0; z < 3; z++) for (int y = 66; y <= 67; y++) cells.put(new Cell(3, y, z), STONE);
        for (int z : new int[] {0, 2}) for (int y = 66; y <= 67; y++) cells.put(new Cell(2, y, z), STONE);
        cells.put(new Cell(2, 66, 1), STONE);
        cells.put(new Cell(2, 67, 1), "minecraft:water[level=0]");
        for (int z : new int[] {0, 2}) for (int y = 66; y <= 67; y++) cells.put(new Cell(1, y, z), STONE);
        Cell gap = new Cell(1, 67, 1), dust = new Cell(1, 66, 1);
        cells.forEach(w::set);
        cells.put(gap, "minecraft:white_stained_glass");
        cells.put(dust, "minecraft:redstone_wire[east=none,north=none,power=0,south=none,west=none]");
        w.set(gap, "minecraft:water[level=1]");
        w.set(dust, "minecraft:water[level=8]");
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of());
        b.add("b0", new Cell(-6, 65, 0), Map.of(STONE, 32, "minecraft:redstone", 2, "minecraft:white_stained_glass", 4, "minecraft:dirt", 16, "minecraft:iron_pickaxe", 1, "minecraft:water_bucket", 1));
        b.start();
        b.run(200);
        assertEquals("minecraft:white_stained_glass", w.state(gap), String.valueOf(b.job.snapshot()));
        w.set(dust, "minecraft:air"); // in the game it runs off now
        b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of());
        b.add("b0", new Cell(-6, 65, 0), Map.of("minecraft:redstone", 2, "minecraft:iron_pickaxe", 1));
        b.start();
        b.run(12_000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        cells.forEach((c, state) -> assertEquals(state.split("\\[")[0], w.state(c).split("\\[")[0], c.text()));
    }

    /**
     * A bot dug away the ground that a repeater stands on, and ground is filled in again in the clean-up, which never came: the repeater waited for the ground,
     * and the clean-up for the repeater, with 120 torches of a sorter behind it (live base, January 1).
     */
    @Test
    void groundThatSomethingStandsOnIsFilledInBeforeTheCleanUp() {
        SimWorld w = field(70);
        Map<Cell, String> cells = ends();
        Cell repeater = new Cell(0, 65, 0), ground = new Cell(0, 64, 0), elsewhere = new Cell(5, 64, 5);
        String dirt = w.state(ground);
        cells.put(repeater, "minecraft:repeater[delay=1,facing=west,locked=false,powered=false]");
        cells.forEach(w::set);
        w.set(repeater, "minecraft:air");
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of());
        b.add("b0", new Cell(-6, 65, 0), Map.of(STONE, 32, "minecraft:repeater", 1, "minecraft:dirt", 8, "minecraft:iron_pickaxe", 1));
        b.start();
        while (b.job.crew().phase() == Phase.SITE) b.run(1);
        for (Cell c : List.of(ground, elsewhere)) w.set(c, "minecraft:air");
        b.job.crew().restores.restore(Map.of(ground, dirt, elsewhere, dirt));
        for (int i = 0; i < 40 && b.job.crew().phase() != Phase.CLEANUP && !w.state(repeater).startsWith("minecraft:repeater"); i++) b.run(10);
        assertTrue(w.state(repeater).startsWith("minecraft:repeater"), String.valueOf(b.job.snapshot()));
        assertEquals("minecraft:air", w.state(elsewhere), "that has time");
    }

    /** The only way in leads through stones with redstone dust on them: a player takes them out, the dust pops off, and he lays it again (live base, January 1). */
    @Test
    void aWayInMayLeadThroughBlocksWithDustOnThem() {
        SimWorld w = field(70);
        Map<Cell, String> cells = ends();
        for (int x = -1; x < 6; x++) for (int y = 65; y < 70; y++) for (int z = -1; z < 6; z++) cells.put(new Cell(x, y, z), OBSIDIAN);
        for (int x = 1; x < 4; x++) for (int y = 66; y < 69; y++) for (int z = 1; z < 4; z++) cells.remove(new Cell(x, y, z));
        for (int x = -1; x < 1; x++) for (int y = 66; y < 68; y++) cells.put(new Cell(x, y, 2), STONE);
        cells.put(new Cell(-1, 68, 2), "minecraft:redstone_wire[east=side,north=none,power=0,south=none,west=side]");
        cells.forEach(w::set);
        Cell post = new Cell(2, 68, 3);
        cells.put(post, LOG);
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of());
        for (int i = 0; i < 2; i++) b.add("b" + i, new Cell(-6, 65, i), Map.of("minecraft:oak_log", 1, STONE, 8, "minecraft:redstone", 4, "minecraft:dirt", 8, "minecraft:iron_pickaxe", 1));
        b.start();
        b.run(12_000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        cells.forEach((c, state) -> assertEquals(state.split("\\[")[0], w.state(c).split("\\[")[0], c.text()));
    }

    /**
     * In that clean-up a scaffold in a room that is closed comes down too: a player opens the wall and closes it again. Ten bots stood by while 290 pieces
     * waited in closed rooms of the tower (live, January 1).
     */
    @Test
    void theCleanUpOpensAWallToAScaffoldInAClosedRoom() {
        SimWorld w = field(70);
        Map<Cell, String> cells = ends();
        for (int x = -1; x < 6; x++) for (int y = 65; y < 71; y++) for (int z = -1; z < 6; z++) cells.put(new Cell(x, y, z), STONE); // walls two thick
        for (int x = 1; x < 4; x++) for (int y = 66; y < 69; y++) for (int z = 1; z < 4; z++) cells.remove(new Cell(x, y, z));
        cells.forEach(w::set);
        cells.put(new Cell(12, 65, 3), "minecraft:diamond_block"); // nobody has one
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of());
        for (int i = 0; i < 2; i++) b.add("b" + i, new Cell(-6, 65, i), Map.of(STONE, 32, "minecraft:dirt", 8, "minecraft:iron_pickaxe", 1));
        Cell scaffold = new Cell(2, 66, 2);
        b.job.crew().board.expectScaffold(scaffold, ReachWork.SCAFFOLD, "b0", 0);
        w.set(scaffold, ReachWork.SCAFFOLD);
        b.start();
        b.run(j -> j.status() != JobStatus.RUNNING || "minecraft:air".equals(w.state(scaffold)), 16_000);
        b.run(120); // it goes back out by the way it came, and the wall is closed from the inside outwards
        cells.forEach((c, state) -> { if (state.equals(STONE)) assertEquals(state, w.state(c), c.text() + " " + b.sim.tick()); });
        b.run(j -> j.status() != JobStatus.RUNNING, 16_000);
        assertEquals("minecraft:air", w.state(scaffold), String.valueOf(b.job.snapshot()));
        cells.forEach((c, state) -> { if (state.equals(STONE)) assertEquals(state, w.state(c), c.text() + " " + b.sim.tick() + " " + b.job.snapshot()); });
        assertTrue(b.sim.bodies().stream().allMatch(x -> new Egress(b.job.crew()).out(x.feet())), "and nobody is left inside");
    }

    /**
     * A box in a closed room is no errand: no walk leads there, and half the crew climbed after four such boxes for an hour (live tower, January 1). It comes out
     * as any other block that is left over, through a wall that is opened for it.
     */
    @Test
    void aBoxInAClosedRoomIsDugOutAndNotWalkedAfter() {
        SimWorld w = field(70);
        Map<Cell, String> cells = ends();
        for (int x = -1; x < 6; x++) for (int y = 65; y < 71; y++) for (int z = -1; z < 6; z++) cells.put(new Cell(x, y, z), STONE);
        for (int x = 1; x < 4; x++) for (int y = 66; y < 69; y++) for (int z = 1; z < 4; z++) cells.put(new Cell(x, y, z), "minecraft:air");
        cells.forEach(w::set);
        cells.put(new Cell(12, 65, 3), "minecraft:diamond_block"); // nobody has one: the scaffolds come down first
        Cell box = new Cell(2, 66, 2);
        w.putContainer(box, "minecraft:shulker_box[facing=up]", Map.of(STONE, 64));
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of(box));
        b.rig.ledger.scope(c -> true);
        b.add("b0", new Cell(-6, 65, 0), Map.of(STONE, 32, "minecraft:dirt", 8, "minecraft:iron_pickaxe", 1));
        b.job.crew().board.restoreScaffold(box, "minecraft:shulker_box[facing=up]", "b0");
        b.job.crew().ledger().stock().observe(box, Map.of(STONE, 64), 0, "b0");
        b.start();
        b.run(j -> j.status() != JobStatus.RUNNING || j.crew().phase() == Phase.CLEANUP, 3_000);
        assertEquals(List.of(), b.job.crew().haul.left(b.sim.body("b0"), b.sim.tick()), "no errand");
        b.run(j -> j.status() != JobStatus.RUNNING, 9_000);
        assertEquals("minecraft:air", w.state(box), String.valueOf(b.job.snapshot()));
        cells.forEach((c, state) -> { if (!state.contains("diamond")) assertEquals(state, w.state(c), c.text()); });
    }

    /**
     * The same under a row of repeaters that is walled in and has a roof with dust on it: to the hole in the ground one digs through the ground beside it, as a
     * player does, and to the last repeater through the wall.
     */
    @Test
    void theGroundUnderWalledInRepeatersIsDugInTo() {
        SimWorld w = field(70);
        Map<Cell, String> cells = ends();
        for (int z = -1; z <= 6; z++) for (int x = -2; x <= 2; x++) {
            boolean wall = z == -1 || z == 6 || x != 0;
            cells.put(new Cell(x, 65, z), wall ? STONE : "minecraft:repeater[delay=1,facing=west,locked=false,powered=false]");
            cells.put(new Cell(x, 66, z), STONE);
            cells.put(new Cell(x, 67, z), "minecraft:redstone_wire[east=none,north=side,power=0,south=side,west=none]");
        }
        cells.forEach(w::set);
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of());
        b.add("b0", new Cell(-8, 65, 2), Map.of(STONE, 32, "minecraft:repeater", 3, "minecraft:dirt", 16, "minecraft:iron_pickaxe", 1, "minecraft:scaffolding", 32, "minecraft:redstone", 16));
        Map<Cell, String> dug = new LinkedHashMap<>();
        for (int z = 2; z <= 3; z++) {
            dug.put(new Cell(0, 64, z), w.state(new Cell(0, 64, z)));
            w.set(new Cell(0, 65, z), "minecraft:air");
        }
        b.start();
        while (b.job.crew().phase() == Phase.SITE) b.run(1);
        dug.keySet().forEach(c -> w.set(c, "minecraft:air"));
        b.job.crew().restores.restore(dug);
        b.run(j -> j.status() != JobStatus.RUNNING, 16_000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        cells.forEach((c, state) -> assertEquals(state.split("\\[")[0], w.state(c).split("\\[")[0], c.text()));
    }

    /**
     * The only place to set a dropper from that is to face up is a niche with a scaffold in it, and out of the scaffold the click does not show. The bot stood in
     * it, looked, and went away again, a dozen times (live base, January 1). A player breaks the scaffold he stands in first.
     */
    @Test
    void whoStandsInAScaffoldTakesItOutWhenTheWorkNeedsIt() {
        SimWorld w = field(70);
        Map<Cell, String> cells = ends();
        Cell dropper = new Cell(0, 66, 0), niche = new Cell(1, 66, 0);
        for (int x = -2; x <= 2; x++) for (int z = -2; z <= 2; z++) for (int y = 65; y <= 69; y++) {
            boolean open = z == 0 && (x == 1 || x == 2) && (y == 66 || y == 67);
            if (!open && !new Cell(x, y, z).equals(dropper)) cells.put(new Cell(x, y, z), OBSIDIAN);
        }
        cells.put(new Cell(0, 65, 0), "minecraft:air");
        for (int z : new int[] {-1, 1}) cells.put(new Cell(0, 66, z), "minecraft:hopper[enabled=true,facing=south]");
        cells.forEach(w::set);
        cells.put(dropper, "minecraft:dropper[facing=up,triggered=false]");
        cells.put(new Cell(8, 65, 8), "minecraft:gold_block"); // nobody has one: the scaffolds stay up meanwhile
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of());
        b.add("b0", niche, Map.of("minecraft:dropper", 1, STONE, 8, "minecraft:scaffolding", 16, "minecraft:iron_pickaxe", 1));
        b.job.crew().board.expectScaffold(niche, ReachWork.SCAFFOLD, "b0", 0);
        w.set(niche, ReachWork.SCAFFOLD);
        b.start();
        b.run(j -> w.state(dropper).contains("dropper") || j.crew().phase() == Phase.DETAILS, 300); // the details take the scaffolding out anyway
        assertTrue(w.state(dropper).startsWith("minecraft:dropper[facing=up"), w.state(dropper) + " " + b.job.snapshot());
    }

    /**
     * The ground is shared out by what can go in now. The live tower had 1,200 blocks of a platform to lay on one side and thousands that wait on
     * the other: the platform was one bot's, and nine went about for single blocks (December 30).
     */
    @Test
    void whereMuchCanBeDoneNowThereAreManyBots() {
        SimWorld w = field(70);
        Map<Cell, String> cells = new LinkedHashMap<>();
        for (int y = 65; y <= 113; y++) for (int x : new int[] {-40, 0}) cells.put(new Cell(x, y, 0), OBSIDIAN); // what stands
        for (int z = 1; z < 40; z++) cells.put(new Cell(0, 113, z), OBSIDIAN);
        cells.forEach(w::set);
        for (int y = 73; y < 100; y += 8) for (int x = -40; x < -20; x++) for (int z = 1; z < 16; z++) cells.put(new Cell(x, y, z), STONE); // left over
        for (int x = 1; x < 40; x++) for (int z = 0; z < 40; z++) cells.put(new Cell(x, 113, z), STONE);
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of());
        for (int i = 0; i < 6; i++) b.add("b" + i, new Cell(-50, 65, 2 * i), Map.of(STONE, 64));
        b.start();
        b.run(3);
        long there = cells.keySet().stream().filter(c -> c.y() == 113 && c.x() > 0).map(c -> b.job.crew().supplies.owner(c)).distinct().count();
        assertTrue(there >= 5, "bots of the platform: " + there);
    }

    /**
     * In the gap of a double floor, under a hole in the upper one: one block to step on and it is out, but every block in its bag was one the
     * tower still needs. A bot stood there for 25 minutes (live tower, December 30). A player puts one down and fetches it again.
     */
    @Test
    void aBodyInAGapStepsOutOnABlockItNeedsLater() {
        SimWorld w = field(70);
        Map<Cell, String> cells = ends();
        for (int x = 0; x < 9; x++) for (int z = 0; z < 9; z++) for (int y : new int[] {65, 67}) if (y == 65 || x != 4 || z != 4) cells.put(new Cell(x, y, z), OBSIDIAN);
        for (int x = -1; x <= 9; x++) for (int z = -1; z <= 9; z++) if (x < 0 || x > 8 || z < 0 || z > 8) cells.put(new Cell(x, 66, z), OBSIDIAN);
        for (int x = 0; x < 9; x++) for (int z = 0; z < 9; z++) cells.put(new Cell(x, 66, z), "minecraft:air");
        cells.put(new Cell(4, 67, 4), "minecraft:air");
        cells.put(new Cell(-2, 65, 4), OBSIDIAN); // a step up to it
        cells.forEach(w::set);
        for (int x = 0; x < 8; x++) cells.put(new Cell(x, 65, 20), "minecraft:oak_planks");
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of());
        b.add("in", new Cell(4, 66, 4), Map.of("minecraft:oak_planks", 8));
        b.start();
        b.run(4_000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        cells.forEach((c, state) -> assertEquals(state, w.state(c), c.text()));
    }

    /**
     * Ten bots went after each piece of dirt of a hole of 54,000 blocks, of which the build needs 10,000 that its boxes hold: they dug for a
     * quarter of their time (live dome, December 31).
     */
    @Test
    void dugGroundOfWhichThereIsPlentyIsLeftLying() {
        assertTrue(goesForDirt(2), "the build needs more than there is");
        assertTrue(!goesForDirt(640));
    }

    /** Whether the piece of a block of dirt dug out of a hole is gone for while the box holds so much dirt. */
    private static boolean goesForDirt(int stored) {
        SimWorld w = new SimWorld().drops(SimWorld.DropMode.ENTITIES);
        w.rest(c -> c.y() > 64 ? "minecraft:air" : c.y() > 40 ? "minecraft:dirt" : STONE);
        Map<Cell, String> cells = ends();
        for (int x = 0; x < 12; x++) for (int z = 0; z < 12; z++) for (int y = 62; y <= 64; y++) cells.put(new Cell(x, y, z), "minecraft:air");
        for (int x = 0; x < 9; x++) cells.put(new Cell(x, 65, -4), "minecraft:dirt");
        Cell box = new Cell(-6, 65, -6);
        w.putContainer(box, "minecraft:chest", Map.of(STONE, 2, "minecraft:dirt", stored));
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of(box));
        b.add("digs", new Cell(-3, 65, 0), Map.of("minecraft:diamond_shovel", 1));
        b.start();
        b.run(60);
        b.job.crew().ledger().stock().observe(box, w.container(box).orElseThrow().snapshot().counts(), 60, "digs");
        w.set(new Cell(11, 64, 11), "minecraft:air");
        return b.job.crew().fallen.open(b.job.now());
    }

    /**
     * A room high up without a door, its walls too hard for it: through the floor it is seven blocks down, which costs a body two hearts, and on a
     * wide site only a walk counted (two bots of the live tower stood in such a room for half an hour, December 31).
     */
    @Test
    void aBodyInARoomWithoutADoorLeavesThroughTheFloor() {
        SimWorld w = field(70);
        Map<Cell, String> cells = ends(), room = new LinkedHashMap<>();
        shell(room, new Cell(0, 71, 0), OBSIDIAN);
        for (int x = 1; x < 4; x++) for (int z = 1; z < 4; z++) room.put(new Cell(x, 71, z), STONE);
        cells.putAll(room);
        for (int x = 0; x < 8; x++) cells.put(new Cell(x, 65, 20), "minecraft:oak_planks");
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of());
        room.forEach((c, state) -> {
            b.job.crew().board.expect(c, state, "in", 0);
            w.set(c, state);
        });
        b.add("in", new Cell(2, 72, 2), Map.of("minecraft:oak_planks", 8, STONE, 8, "minecraft:iron_pickaxe", 1, "minecraft:scaffolding", 64));
        b.start();
        b.run(6_000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        cells.forEach((c, state) -> assertEquals(state, w.state(c), c.text()));
        assertTrue(new Egress(b.job.crew()).out(b.sim.body("in").feet()), "and it is not inside");
    }

    /**
     * The hole for the base dome was dug, and each of ten bags held 1,900 dirt: 48 trips to the boxes in a row brought nothing, and no bot
     * placed a block (simulator, December 30).
     */
    @Test
    void aBagFullOfDugGroundIsEmptiedBeforeTheBuildingBegins() {
        SimWorld w = field(70).drops(SimWorld.DropMode.ENTITIES);
        Map<Cell, String> cells = ends();
        for (int x = 0; x < 12; x++) for (int z = 0; z < 12; z++) cells.put(new Cell(x, 65, z), "minecraft:bookshelf");
        cells.put(new Cell(20, 65, 0), "minecraft:dirt");
        Cell box = new Cell(-6, 65, -6);
        w.putContainer(box, "minecraft:chest", Map.of("minecraft:bookshelf", 144, STONE, 2, "minecraft:dirt", 64));
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of(box));
        for (int i = 0; i < 2; i++) b.add("b" + i, new Cell(-3, 65, 2 * i), Map.of("minecraft:diamond_shovel", 1, "minecraft:iron_pickaxe", 1, "minecraft:dirt", 34 * 64));
        b.start();
        b.run(8_000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
    }

    /**
     * Two bots of the live tower stood shut in for 25 minutes (December 30). A few of the cells nobody had a stand for were looked at in a
     * decision, 600 there were, and each block a teammate set made all of them a new question: the way out had its turn after them, never.
     */
    @Test
    void aBodyShutInLeavesWhileOthersBuildAndMuchIsOutOfReach() {
        SimWorld w = field(70);
        Map<Cell, String> cells = ends();
        Map<Cell, String> room = new LinkedHashMap<>();
        shell(room, new Cell(-30, 65, 0), STONE);
        for (int x = -41; x <= 39; x++) for (int z = 29; z <= 53; z++) for (int y = 65; y <= 66; y++) cells.put(new Cell(x, y, z), OBSIDIAN);
        List<Cell> closed = new java.util.ArrayList<>(); // nobody has a pickaxe for it
        for (int x = -40; x < 40; x += 2) for (int z = 30; z < 54; z += 2) closed.add(new Cell(x, 65, z));
        closed.forEach(cells::remove);
        cells.forEach(w::set);
        cells.putAll(room);
        closed.forEach(c -> cells.put(c, "minecraft:bookshelf"));
        for (int x = 0; x < 40; x++) for (int z = -30; z < 25; z++) cells.put(new Cell(x, 65, z), STONE);
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of());
        room.forEach((c, state) -> {
            b.job.crew().board.expect(c, state, "in", 0);
            w.set(c, state);
        });
        b.add("in", new Cell(-28, 66, 2), Map.of("minecraft:bookshelf", 480, STONE, 8));
        for (int i = 0; i < 6; i++) b.add("out" + i, new Cell(-2, 65, 5 - 6 * i), Map.of(STONE, 34 * 64));
        b.add("looks", new Cell(-20, 65, 20), Map.of("minecraft:bookshelf", 480));
        b.start();
        b.run(j -> j.crew().stanceless(j.now()).size() > 400, 4_000);
        assertTrue(b.job.crew().stanceless(b.job.now()).size() > 400);
        Cell at = b.sim.body("in").feet();
        assertTrue(!new Egress(b.job.crew()).out(at), "without a pickaxe it stays");
        b.sim.body("in").items().add("minecraft:iron_pickaxe", 1);
        b.run(j -> new Egress(j.crew()).out(b.sim.body("in").feet()), 1_500);
        assertTrue(new Egress(b.job.crew()).out(b.sim.body("in").feet()), "still at " + b.sim.body("in").feet() + " " + b.job.stats().get("in").task);
    }

    /**
     * The base dome (simulator, December 30): the hole was dug but for shafts one block wide and crawl spaces under its machines, 237 cells of
     * 60,000, and ten bots stood round it for good. A player digs himself a way in through the ground beside them and fills that again.
     */
    @Test
    void aShaftOneBlockWideInTheGroundIsDugToItsBottom() {
        SimWorld w = new SimWorld();
        w.rest(c -> c.y() > 64 ? "minecraft:air" : c.y() > 50 ? "minecraft:dirt" : STONE);
        Map<Cell, String> cells = ends();
        for (int x = 0; x < 5; x++) for (int y = 62; y <= 64; y++) for (int z = 0; z < 5; z++) cells.put(new Cell(x, y, z), "minecraft:air");
        for (int y = 55; y <= 61; y++) cells.put(new Cell(2, y, 2), "minecraft:air");
        for (int x = 3; x < 6; x++) cells.put(new Cell(x, 55, 2), "minecraft:air");
        Cell chest = new Cell(6, 55, 2);
        cells.put(chest, "minecraft:bookshelf");
        SimBuild b = new SimBuild(w, BuildRig.sunk(cells), BuildOptions.defaults(), List.of());
        for (int i = 0; i < 2; i++) {
            b.add("b" + i, new Cell(-6, 65, i), Map.of("minecraft:bookshelf", 1, STONE, 8, "minecraft:dirt", 64, "minecraft:diamond_shovel", 1,
                "minecraft:iron_pickaxe", 1, ScaffoldPlans.ITEM, 16));
        }
        b.start();
        b.run(20_000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        cells.forEach((c, state) -> assertEquals(state, w.state(c), c.text()));
        // filled again from below up: a hole that was shut in under the others stays, out of sight, and the job names it
        List<Cell> open = new java.util.ArrayList<>();
        for (Cell c : new com.vulpine.mcb.core.world.Box(new Cell(-6, 52, 0), new Cell(12, 64, 4))) if (!cells.containsKey(c) && !"minecraft:dirt".equals(w.state(c))) open.add(c);
        assertEquals(List.of(), open.stream().filter(c -> c.y() >= 61).toList(), "in sight");
        assertTrue(b.sim.bodies().stream().allMatch(x -> x.feet().y() >= 62), "and nobody is left down there");
    }

    @Test
    void theOtherEndOfTheSiteDoesNotWaitForACellNobodyGetsTo() {
        SimWorld w = field(70);
        Map<Cell, String> cells = ends();
        shell(cells, new Cell(-40, 65, 0), OBSIDIAN); // nobody has a pickaxe for it
        cells.forEach(w::set);
        cells.put(new Cell(-38, 66, 2), STONE);
        Cell shelf = new Cell(40, 65, 5);
        cells.put(shelf, "minecraft:bookshelf");
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of());
        for (int i = 0; i < 2; i++) b.add("b" + i, new Cell(-30, 65, i), Map.of("minecraft:bookshelf", 1, STONE, 8));
        b.start();
        b.run(j -> "minecraft:bookshelf".equals(w.state(shelf)), 6000);
        assertEquals("minecraft:bookshelf", w.state(shelf), String.valueOf(b.job.snapshot()));
    }

    /** A cube at each end with its middle missing: a block comes out of both at the same time. */
    @Test
    void closedInCellsAtBothEndsAreOpenedTogether() {
        SimWorld w = field(70);
        Map<Cell, String> cells = new LinkedHashMap<>();
        List<Cell> middles = List.of(new Cell(-40, 66, 0), new Cell(40, 66, 0));
        for (Cell m : middles) for (int x = -1; x <= 1; x++) for (int y = -1; y <= 1; y++) for (int z = -1; z <= 1; z++) cells.put(m.offset(x, y, z), STONE);
        cells.forEach((c, state) -> { if (!middles.contains(c)) w.set(c, state); });
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of());
        b.add("west", new Cell(-36, 65, 0), Map.of(STONE, 4, "minecraft:iron_pickaxe", 1));
        b.add("east", new Cell(36, 65, 0), Map.of(STONE, 4, "minecraft:iron_pickaxe", 1));
        b.start();
        int[] most = {0};
        b.run(j -> {
            most[0] = Math.max(most[0], j.crew().openings.held().size());
            return false;
        }, 4000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        assertEquals(2, most[0]);
    }

    /**
     * The outer glass of a front was left out behind the inner one: a pane comes out, the block goes in through the gap and the pane goes back,
     * before the body walks to the other end of the site (live tower, December 31).
     */
    @Test
    void aBlockBehindGlassGoesInThroughTheGlass() {
        String inner = "minecraft:black_stained_glass", outer = "minecraft:cyan_stained_glass";
        SimWorld w = field(70);
        Map<Cell, String> cells = ends();
        for (int x = -42; x <= -36; x++) for (int y = 65; y <= 67; y++) {
            cells.put(new Cell(x, y, 5), inner);
            cells.put(new Cell(x, y, 6), y == 66 && x > -42 && x < -36 ? outer : OBSIDIAN);
            cells.put(new Cell(x, y, 7), OBSIDIAN);
        }
        cells.forEach((c, state) -> { if (!state.equals(outer)) w.set(c, state); });
        Cell far = new Cell(40, 65, 5);
        cells.put(far, STONE);
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of());
        b.add("b0", new Cell(-39, 65, 2), Map.of(inner, 12, outer, 8, STONE, 4));
        b.start();
        b.run(j -> STONE.equals(w.state(far)), 4000);
        assertEquals(outer, w.state(new Cell(-39, 66, 6)), "before the walk to the other end: " + b.job.snapshot());
        b.run(j -> false, 4000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        cells.forEach((c, state) -> assertEquals(state, w.state(c), c.text()));
    }

    /**
     * The ceiling under an overhanging floor, 20 to 80 blocks over anything to stand on: 820 blocks that nobody got to. A block of the floor comes
     * out, the ceiling's goes in through the hole and the floor goes back, but never under somebody's feet: a bot fell 110 blocks so (the
     * live tower in the simulator, December 31).
     */
    @Test
    void aCeilingUnderAFloorGoesInFromAboveAndNobodyFalls() {
        SimWorld w = field(70);
        Map<Cell, String> cells = ends();
        String floor = "minecraft:smooth_stone", ceiling = "minecraft:gray_concrete";
        List<Cell> missing = new ArrayList<>();
        for (int x = -42; x <= -32; x++) for (int z = 5; z <= 11; z++) {
            cells.put(new Cell(x, 100, z), floor);
            Cell under = new Cell(x, 99, z);
            cells.put(under, ceiling);
            if (x > -42) missing.add(under);
        }
        for (int k = 0; k < 36; k++) cells.put(new Cell(-37, 100 - k, 12 + k), OBSIDIAN); // the stairs of the rest of the building
        cells.forEach((c, state) -> { if (!missing.contains(c)) w.set(c, state); });
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of());
        for (int i = 0; i < 3; i++) b.add("b" + i, new Cell(-40 + 3 * i, 101, 8), Map.of(ceiling, 64, floor, 8, "minecraft:iron_pickaxe", 1));
        b.start();
        List<String> fell = new ArrayList<>();
        Map<String, List<Integer>> heights = new LinkedHashMap<>();
        b.run(j -> {
            for (var body : b.sim.bodies()) { // down the stairs it takes five ticks a block
                List<Integer> last = heights.computeIfAbsent(body.id(), k -> new ArrayList<>());
                last.add(body.feet().y());
                if (last.size() > 8 && last.get(last.size() - 9) - last.getLast() > 3) fell.add(body.id());
            }
            return !fell.isEmpty() || missing.stream().allMatch(c -> ceiling.equals(w.state(c)));
        }, 12000);
        assertEquals(List.of(), fell);
        assertEquals(List.of(), missing.stream().filter(c -> !ceiling.equals(w.state(c))).toList(), String.valueOf(b.job.snapshot()));
    }

    /**
     * On that floor lie slabs, and under part of it the ceiling is two blocks thick: 280 of the last 434 blocks of the tower's ceiling. The slabs come
     * up and go back when the ceiling is in (live, December 31).
     */
    @Test
    void aCeilingUnderAFloorWithSlabsOnItGoesInFromAbove() {
        SimWorld w = field(70);
        Map<Cell, String> cells = ends();
        String floor = "minecraft:smooth_stone", ceiling = "minecraft:gray_concrete", slab = "minecraft:polished_deepslate_slab[type=bottom,waterlogged=false]";
        List<Cell> missing = new ArrayList<>();
        for (int x = -42; x <= -34; x++) for (int z = -4; z <= 10; z++) {
            if (z < 10) cells.put(new Cell(x, 101, z), slab);
            cells.put(new Cell(x, 100, z), floor);
            for (int y = 99; y >= (z < 0 ? 98 : 99); y--) {
                cells.put(new Cell(x, y, z), ceiling);
                if (x > -42) missing.add(new Cell(x, y, z));
            }
        }
        for (int k = 0; k < 36; k++) cells.put(new Cell(-37, 100 - k, 11 + k), OBSIDIAN); // the stairs of the rest of the building
        Cell far = new Cell(40, 65, 5); // other work, a long walk off
        cells.put(far, STONE);
        cells.forEach((c, state) -> { if (!missing.contains(c) && !c.equals(far)) w.set(c, state); });
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of());
        for (int i = 0; i < 2; i++) b.add("b" + i, new Cell(-40 + 3 * i, 101, 10), Map.of(STONE, 1, ceiling, 96, floor, 8, "minecraft:polished_deepslate_slab", 8, "minecraft:iron_pickaxe", 1));
        b.start();
        b.run(j -> missing.stream().allMatch(c -> ceiling.equals(w.state(c))), 12000);
        assertEquals(List.of(), missing.stream().filter(c -> !ceiling.equals(w.state(c))).toList(), String.valueOf(b.job.snapshot()));
        b.run(j -> cells.entrySet().stream().allMatch(e -> e.getValue().equals(w.state(e.getKey()))), 3000);
        cells.forEach((c, state) -> assertEquals(state, w.state(c), c.text()));
    }

    /** The last block of a floor high up goes in through the floor, and there is nobody up there: fifty such blocks stayed on the tower (live, December 31). */
    @Test
    void aBodyAtTheOtherEndComesForTheLastBlockUnderAFloor() {
        SimWorld w = field(70);
        Map<Cell, String> cells = ends();
        String floor = "minecraft:smooth_stone", ceiling = "minecraft:gray_concrete";
        for (int x = -42; x <= -36; x++) for (int z = 5; z <= 11; z++) {
            cells.put(new Cell(x, 100, z), floor);
            cells.put(new Cell(x, 99, z), ceiling);
        }
        Cell missing = new Cell(-39, 99, 7);
        for (int k = 0; k < 36; k++) cells.put(new Cell(-37, 100 - k, 12 + k), OBSIDIAN); // the stairs of the rest of the building
        cells.forEach((c, state) -> { if (!c.equals(missing)) w.set(c, state); });
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of());
        b.add("b0", new Cell(40, 65, -8), Map.of(ceiling, 8, floor, 8, "minecraft:iron_pickaxe", 1));
        b.start();
        b.run(12_000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        cells.forEach((c, state) -> assertEquals(state, w.state(c), c.text()));
    }

    /** Of a front ninety blocks up one pane behind the other is missing, and past it goes a scaffold that stands from the ground: a step out from the middle of it. */
    @Test
    void aBridgeGoesOutFromTheMiddleOfATower() {
        String outer = "minecraft:cyan_stained_glass", inner = "minecraft:black_stained_glass";
        SimWorld w = field(70);
        Map<Cell, String> cells = ends();
        for (int x = -42; x <= -30; x++) for (int y = 65; y <= 104; y++) {
            cells.put(new Cell(x, y, 5), outer);
            cells.put(new Cell(x, y, 6), inner);
            cells.put(new Cell(x, y, 7), OBSIDIAN);
        }
        Cell missing = new Cell(-36, 98, 6);
        cells.forEach((c, state) -> { if (!c.equals(missing)) w.set(c, state); });
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of());
        b.add("b0", new Cell(-33, 65, 2), Map.of(outer, 4, inner, 4, ScaffoldPlans.ITEM, 6));
        b.start();
        for (int y = 65; y <= 104; y++) {
            Cell c = new Cell(-33, y, 4);
            w.set(c, "minecraft:scaffolding[bottom=false,distance=0,waterlogged=false]");
            b.job.board().restoreScaffold(c, w.state(c), "b0");
        }
        b.run(j -> inner.equals(w.state(missing)) && outer.equals(w.state(missing.offset(0, 0, -1))), 12_000);
        assertEquals(inner, w.state(missing), String.valueOf(b.job.snapshot()));
    }

    /** The upper layer of a ceiling two blocks thick is in, the lower is not: the floor and that layer come out, one after the other, and go back so. */
    @Test
    void theLowerLayerOfACeilingGoesInThroughTwoBlocks() {
        SimWorld w = field(70);
        Map<Cell, String> cells = ends();
        String floor = "minecraft:smooth_stone", ceiling = "minecraft:gray_concrete";
        List<Cell> missing = new ArrayList<>();
        for (int x = -42; x <= -36; x++) for (int z = 5; z <= 9; z++) {
            cells.put(new Cell(x, 100, z), floor);
            cells.put(new Cell(x, 99, z), ceiling);
            cells.put(new Cell(x, 98, z), ceiling);
            if (x > -42 && x < -36 && z > 5 && z < 9) missing.add(new Cell(x, 98, z));
        }
        for (int k = 0; k < 36; k++) cells.put(new Cell(-39, 100 - k, 10 + k), OBSIDIAN); // the stairs of the rest of the building
        Cell far = new Cell(40, 65, 5); // other work, a long walk off
        cells.put(far, STONE);
        cells.forEach((c, state) -> { if (!missing.contains(c) && !c.equals(far)) w.set(c, state); });
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of());
        b.add("b0", new Cell(-39, 101, 8), Map.of(STONE, 1, ceiling, 32, floor, 8, "minecraft:iron_pickaxe", 1));
        b.start();
        b.run(j -> STONE.equals(w.state(far)), 8000);
        cells.forEach((c, state) -> assertEquals(state, w.state(c), "before the long walk: " + c.text()));
    }

    /** Behind the outer glass and the inner glass a third layer lines a shaft that nobody gets into: 60 blocks of the tower (live, December 31). */
    @Test
    void aBlockBehindTwoLayersOfGlassGoesInThroughBoth() {
        String outer = "minecraft:cyan_stained_glass", inner = "minecraft:black_stained_glass", third = "minecraft:white_stained_glass";
        SimWorld w = field(70);
        Map<Cell, String> cells = ends();
        for (int x = -42; x <= -36; x++) for (int y = 65; y <= 69; y++) {
            cells.put(new Cell(x, y, 5), outer);
            cells.put(new Cell(x, y, 6), inner);
            cells.put(new Cell(x, y, 7), third);
            for (int z = 8; z <= 10; z++) cells.put(new Cell(x, y, z), z == 8 && x == -39 && y < 69 ? "minecraft:air" : OBSIDIAN); // the shaft
        }
        Cell missing = new Cell(-39, 66, 7), far = new Cell(40, 65, 5);
        cells.put(far, STONE);
        cells.forEach((c, state) -> { if (!c.equals(missing) && !c.equals(far)) w.set(c, state); });
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of());
        b.add("b0", new Cell(-39, 65, 2), Map.of(outer, 4, inner, 4, third, 4, STONE, 4));
        b.start();
        b.run(j -> STONE.equals(w.state(far)), 4000);
        cells.forEach((c, state) -> assertEquals(state, w.state(c), "before the long walk: " + c.text()));
    }

    /** Lamps in a ceiling go in against what is under them. With a scaffold there each of two came out for the other, over and over (live, December 31). */
    @Test
    void aBlockThatOnlyAScaffoldHoldsIsNotTakenOut() {
        SimWorld w = field(70);
        Map<Cell, String> cells = ends();
        String lamp = "minecraft:ochre_froglight[axis=y]";
        Cell target = new Cell(-39, 69, 8), beside = target.offset(1, 0, 0);
        for (int x = -42; x <= -36; x++) for (int z = 5; z <= 11; z++) cells.put(new Cell(x, 69, z), z == 8 ? lamp : "minecraft:gray_concrete");
        cells.forEach((c, state) -> { if (!c.equals(target)) w.set(c, state); });
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of());
        b.add("b0", new Cell(-39, 70, 6), Map.of("minecraft:gray_concrete", 8, "minecraft:ochre_froglight", 8, "minecraft:iron_pickaxe", 1));
        b.start();
        for (Cell c : List.of(target, beside)) {
            Cell under = c.offset(0, -1, 0);
            w.set(under, "minecraft:scaffolding[bottom=true,distance=1,waterlogged=false]");
            b.job.board().restoreScaffold(under, w.state(under), "b0");
        }
        BuildTask task = new BuildTask(BuildTask.Kind.PLACE, target, lamp, null, Map.of("minecraft:ochre_froglight", 1), null, false, 0, true, false, false, false);
        List<Cell> out = b.job.crew().openings.shutters(task, 0).stream().map(Openings.Cut::block).toList();
        assertTrue(!out.contains(beside), out.toString());
        assertTrue(out.contains(target.offset(0, 0, 1)), "a plain block beside it goes back against the others: " + out);
    }

    /** No scaffolding stands on half slabs: twenty lamps of the live tower over such a floor had no column under them, and hung on nothing to the end. */
    @Test
    void lampsOverAFloorOfHalfSlabsHangOverAColumnBesideIt() {
        SimWorld w = field(70);
        Map<Cell, String> cells = ends();
        for (int x = -42; x <= -38; x++) for (int z = 4; z <= 14; z++) cells.put(new Cell(x, 65, z), "minecraft:polished_deepslate_slab[type=bottom,waterlogged=false]");
        cells.forEach(w::set);
        String lamp = "minecraft:ochre_froglight[axis=y]";
        List<Cell> lamps = List.of(new Cell(-40, 71, 8), new Cell(-40, 71, 9), new Cell(-40, 71, 10));
        lamps.forEach(c -> cells.put(c, lamp));
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of());
        b.add("b0", new Cell(-36, 65, 6), Map.of("minecraft:ochre_froglight", 3, ScaffoldPlans.ITEM, 40, "minecraft:iron_pickaxe", 1));
        b.start();
        b.run(20_000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        cells.forEach((c, state) -> assertEquals(state, w.state(c), c.text()));
        for (Cell c : new com.vulpine.mcb.core.world.Box(new Cell(-50, 65, -2), new Cell(-30, 74, 24))) assertTrue(!w.state(c).contains("scaffolding"), "taken back: " + c.text());
    }

    /** Lamps let into a floor over a gap that the floor closes: the column under them stands in the gap, and comes out of it through the floor. */
    @Test
    void lampsInAFloorOverAClosedGapGoInAndLeaveTheGapEmpty() {
        SimWorld w = field(70);
        Map<Cell, String> cells = ends();
        String lamp = "minecraft:ochre_froglight[axis=y]";
        List<Cell> lamps = List.of(new Cell(-40, 67, 8), new Cell(-40, 67, 9), new Cell(-40, 67, 10));
        for (int x = -44; x <= -36; x++) for (int z = 4; z <= 14; z++) {
            boolean edge = x == -44 || x == -36 || z == 4 || z == 14;
            cells.put(new Cell(x, 65, z), "minecraft:gray_concrete");
            cells.put(new Cell(x, 66, z), edge ? "minecraft:gray_concrete" : "minecraft:air");
            cells.put(new Cell(x, 67, z), "minecraft:gray_concrete");
        }
        cells.forEach(w::set);
        lamps.forEach(c -> { cells.put(c, lamp); w.set(c, "minecraft:air"); });
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of());
        b.add("b0", new Cell(-38, 68, 6), Map.of("minecraft:ochre_froglight", 3, ScaffoldPlans.ITEM, 40, "minecraft:gray_concrete", 8, "minecraft:iron_pickaxe", 1));
        b.start();
        b.run(20_000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        cells.forEach((c, state) -> assertEquals(state, w.state(c), c.text()));
    }

    /** A box that lies on its side with nothing behind it goes in against a block that is taken away again: four stayed out on the tower (live, December 31). */
    @Test
    void aBoxOnItsSideGoesInAgainstABlockThatComesOutAgain() {
        SimWorld w = field(70);
        Map<Cell, String> cells = ends();
        String box = "minecraft:white_shulker_box[facing=east]";
        Cell target = new Cell(-39, 66, 8);
        cells.put(target.offset(0, -1, 0), "minecraft:gray_concrete");
        cells.forEach(w::set);
        cells.put(target, box);
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of());
        b.add("b0", new Cell(-36, 65, 6), Map.of("minecraft:white_shulker_box", 1, "minecraft:dirt", 8, ScaffoldPlans.ITEM, 8));
        b.start();
        b.run(8_000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        cells.forEach((c, state) -> assertEquals(state, w.state(c), c.text()));
        assertEquals("minecraft:air", w.state(target.offset(-1, 0, 0)));
    }

    /** The foot of a wall stands in a floor three blocks thick: it goes in through two blocks of the floor in front of it, round the corner (live tower, December 31). */
    @Test
    void theFootOfAWallGoesInThroughTheFloorInFrontOfIt() {
        SimWorld w = field(70);
        Map<Cell, String> cells = ends();
        String floor = "minecraft:smooth_stone", under = "minecraft:white_concrete", wall = "minecraft:gray_concrete";
        for (int x = -44; x <= -36; x++) for (int z = 4; z <= 14; z++) for (int y = 65; y <= 67; y++) cells.put(new Cell(x, y, z), x == -40 ? wall : y == 67 ? floor : under);
        for (int y = 68; y <= 72; y++) for (int z = 4; z <= 14; z++) cells.put(new Cell(-40, y, z), wall);
        Cell missing = new Cell(-40, 66, 9);
        cells.forEach((c, state) -> { if (!c.equals(missing)) w.set(c, state); });
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of());
        b.add("b0", new Cell(-38, 68, 6), Map.of(floor, 4, under, 4, wall, 4, ScaffoldPlans.ITEM, 16, "minecraft:iron_pickaxe", 1));
        b.start();
        b.run(12_000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        cells.forEach((c, state) -> assertEquals(state, w.state(c), c.text()));
    }

    /** A carpet lies on whatever is there, a sign too, and a chain hangs between two levers: what a click finds is enough (live tower, December 31). */
    @Test
    void aCarpetLiesOnASignAndAChainStandsOnALever() {
        SimWorld w = field(70);
        Map<Cell, String> cells = ends();
        cells.put(new Cell(-40, 65, 8), "minecraft:oak_sign[rotation=0,waterlogged=false]");
        cells.put(new Cell(-37, 65, 8), "minecraft:lever[face=floor,facing=north,powered=false]");
        cells.forEach(w::set);
        cells.put(new Cell(-40, 66, 8), "minecraft:green_carpet");
        cells.put(new Cell(-37, 66, 8), "minecraft:iron_chain[axis=y,waterlogged=false]");
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of());
        b.add("b0", new Cell(-36, 65, 6), Map.of("minecraft:green_carpet", 1, "minecraft:iron_chain", 1));
        b.start();
        b.run(3_000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        cells.forEach((c, state) -> assertEquals(state, w.state(c), c.text()));
    }

    /** The drawing of the tower has a single block in the air at its top corner, 270 blocks over the ground and near nothing: a player pillars up to it. */
    @Test
    void aBlockAloneHighInTheAirGetsATowerFromTheGround() {
        SimWorld w = field(70);
        Map<Cell, String> cells = ends();
        cells.forEach(w::set);
        Cell alone = new Cell(-40, 65 + 100, 8);
        cells.put(alone, "minecraft:gray_concrete");
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of());
        b.add("b0", new Cell(-36, 65, 6), Map.of("minecraft:gray_concrete", 1, ScaffoldPlans.ITEM, 128));
        b.start();
        b.run(30_000);
        assertEquals("minecraft:gray_concrete", w.state(alone), String.valueOf(b.job.snapshot()));
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        for (int y = 65; y < alone.y(); y++) for (int x = -41; x <= -39; x++) for (int z = 7; z <= 9; z++) assertTrue(!w.state(new Cell(x, y, z)).contains("scaffolding"));
    }

    /** A scaffold left in a shaft keeps the pane of its front from being set, and stands behind the outer glass: that comes out for it (live tower, December 31). */
    @Test
    void aScaffoldInAShaftComesOutThroughTheFrontItKeepsOpen() {
        String outer = "minecraft:cyan_stained_glass", inner = "minecraft:black_stained_glass";
        SimWorld w = field(70);
        Map<Cell, String> cells = ends();
        for (int x = -42; x <= -36; x++) for (int y = 65; y <= 69; y++) {
            cells.put(new Cell(x, y, 5), outer);
            cells.put(new Cell(x, y, 6), inner);
            for (int z = 7; z <= 9; z++) cells.put(new Cell(x, y, z), z == 7 && x == -39 && y < 69 ? "minecraft:air" : OBSIDIAN);
        }
        Cell pane = new Cell(-39, 66, 6), left = new Cell(-39, 66, 7), far = new Cell(40, 65, 5);
        cells.put(far, STONE);
        cells.forEach((c, state) -> { if (!c.equals(pane) && !c.equals(far)) w.set(c, state); });
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of());
        b.add("b0", new Cell(-39, 65, 2), Map.of(outer, 4, inner, 4, "minecraft:iron_pickaxe", 1));
        b.start();
        for (int y = 65; y <= 66; y++) {
            w.set(new Cell(-39, y, 7), "minecraft:scaffolding[bottom=false,distance=0,waterlogged=false]");
            b.job.board().restoreScaffold(new Cell(-39, y, 7), w.state(left), "b0");
        }
        b.run(j -> inner.equals(w.state(pane)) && outer.equals(w.state(pane.offset(0, 0, -1))), 6_000);
        assertEquals(inner, w.state(pane), String.valueOf(b.job.snapshot()));
        assertEquals("minecraft:air", w.state(left));
    }

    /**
     * Lamps one block under a ceiling, over nothing: the top of what stands below them is seen only from up there, where nobody fits in. They go in
     * against a block under the ceiling, which is clicked from below and comes out again (seven lamps of the live tower, December 31).
     */
    @Test
    void lampsCloseUnderACeilingGoInAgainstABlockAboveThem() {
        SimWorld w = field(70);
        Map<Cell, String> cells = ends();
        for (int x = -44; x <= -36; x++) for (int z = 4; z <= 14; z++) cells.put(new Cell(x, 73, z), "minecraft:gray_concrete");
        for (int y = 65; y <= 72; y++) cells.put(new Cell(-44, y, 4), "minecraft:gray_concrete");
        for (int x = -43; x <= -37; x++) for (int z = 5; z <= 13; z++) cells.put(new Cell(x, 71, z), "minecraft:ochre_froglight[axis=y]");
        cells.forEach(w::set);
        List<Cell> lamps = List.of(new Cell(-40, 71, 8), new Cell(-40, 71, 9));
        lamps.forEach(c -> w.set(c, "minecraft:air"));
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of());
        b.add("b0", new Cell(-38, 65, 6), Map.of("minecraft:ochre_froglight", 2, ScaffoldPlans.ITEM, 40, "minecraft:dirt", 8));
        b.start();
        b.run(20_000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        cells.forEach((c, state) -> assertEquals(state, w.state(c), c.text()));
        lamps.forEach(c -> assertEquals("minecraft:air", w.state(c.offset(0, 1, 0))));
    }

    /** The same with chains under them, whose top nobody sees either, and one lamp that was tried on a scaffold before. */
    @Test
    void lampsOverChainsCloseUnderACeilingGoInFromBelow() {
        SimWorld w = field(70);
        Map<Cell, String> cells = ends();
        String lamp = "minecraft:ochre_froglight[axis=y]";
        for (int x = -44; x <= -36; x++) for (int z = 4; z <= 14; z++) cells.put(new Cell(x, 73, z), "minecraft:gray_concrete");
        for (int y = 65; y <= 72; y++) cells.put(new Cell(-44, y, 4), "minecraft:gray_concrete");
        for (int x = -43; x <= -37; x++) for (int z = 5; z <= 13; z++) cells.put(new Cell(x, 71, z), lamp);
        List<Cell> lamps = List.of(new Cell(-40, 71, 8), new Cell(-40, 71, 9));
        cells.put(lamps.getFirst().offset(0, -1, 0), "minecraft:iron_chain[axis=y,waterlogged=false]");
        cells.forEach(w::set);
        lamps.forEach(c -> w.set(c, "minecraft:air"));
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of());
        b.add("b0", new Cell(-38, 65, 6), Map.of("minecraft:ochre_froglight", 2, ScaffoldPlans.ITEM, 40, "minecraft:dirt", 8));
        b.start();
        for (int y = 65; y <= 70; y++) {
            Cell c = new Cell(-40, y, 9);
            w.set(c, "minecraft:scaffolding[bottom=false,distance=0,waterlogged=false]");
            b.job.board().restoreScaffold(c, w.state(c), "b0");
        }
        b.run(20_000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        cells.forEach((c, state) -> assertEquals(state, w.state(c), c.text()));
        lamps.forEach(c -> assertEquals("minecraft:air", w.state(c.offset(0, 1, 0))));
    }

    /** A rod that hangs from a lantern which stands on it: a scaffold held out over the rod's cell gives it the underside to hang from (live tower, December 31). */
    @Test
    void aRodUnderItsLanternHangsFromAScaffold() {
        SimWorld w = field(70);
        Map<Cell, String> cells = ends();
        cells.forEach(w::set);
        cells.put(new Cell(-40, 67, 8), "minecraft:end_rod[facing=down]");
        cells.put(new Cell(-40, 68, 8), "minecraft:soul_lantern[hanging=false,waterlogged=false]");
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of());
        b.add("b0", new Cell(-36, 65, 6), Map.of("minecraft:end_rod", 1, "minecraft:soul_lantern", 1, ScaffoldPlans.ITEM, 24));
        b.start();
        b.run(10_000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        cells.forEach((c, state) -> assertEquals(state, w.state(c), c.text()));
    }

    /** Stairs to be watered with blocks all round: one of them comes out for the bucket (live tower, December 31). */
    @Test
    void waterIsPouredIntoAStairThatIsWalledIn() {
        SimWorld w = field(70);
        Map<Cell, String> cells = ends();
        for (int x = -42; x <= -38; x++) for (int y = 65; y <= 67; y++) for (int z = 6; z <= 10; z++) cells.put(new Cell(x, y, z), "minecraft:gray_concrete");
        Cell stair = new Cell(-40, 66, 8);
        cells.put(stair, "minecraft:smooth_quartz_stairs[facing=west,half=bottom,shape=straight,waterlogged=true]");
        cells.forEach((c, state) -> w.set(c, state.replace("waterlogged=true", "waterlogged=false")));
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of());
        b.add("b0", new Cell(-40, 68, 8), Map.of("minecraft:water_bucket", 1, "minecraft:gray_concrete", 4, "minecraft:iron_pickaxe", 1));
        b.start();
        b.run(8_000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        cells.forEach((c, state) -> assertEquals(state, w.state(c), c.text()));
    }

    /**
     * Closed basins with more of the house still to come: a wall was taken out for the bucket, and with a gap in the wall no water was poured. Six such
     * gaps and four others were all the openings ten bots may have, and the base stood still (live, January 1).
     */
    @Test
    void waterIsPouredThroughTheGapThatWasMadeForIt() {
        SimWorld w = field(70);
        Map<Cell, String> cells = ends();
        for (int x = -42; x <= -38; x++) for (int y = 65; y <= 67; y++) for (int z = 6; z <= 10; z++) cells.put(new Cell(x, y, z), "minecraft:gray_concrete");
        for (int x = -42; x <= -38; x++) for (int z = 6; z <= 10; z++) cells.put(new Cell(x, 68, z), OBSIDIAN); // nobody has a pickaxe for the top
        for (int x = -41; x <= -39; x++) cells.put(new Cell(x, 66, 9), "minecraft:water[level=0]");
        cells.forEach((c, state) -> { if (!state.contains("water")) w.set(c, state); });
        Cell later = new Cell(40, 65, 5);
        cells.put(later, "minecraft:bookshelf"); // nobody has it
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of());
        b.add("b0", new Cell(-40, 65, 12), Map.of("minecraft:water_bucket", 3, "minecraft:gray_concrete", 4, "minecraft:iron_pickaxe", 1));
        b.start();
        b.run(8_000);
        cells.forEach((c, state) -> { if (!c.equals(later)) assertEquals(state, w.state(c), c.text()); });
    }

    /** Leaves in the middle of a crown, with leaves all round: 70 of the base's were left behind theirs (live, January 1). One comes off for them. */
    @Test
    void theLeavesInsideACrownGoInThroughIt() {
        SimWorld w = field(70);
        Map<Cell, String> cells = ends();
        String leaves = "minecraft:oak_leaves[distance=2,persistent=true,waterlogged=false]";
        for (int x = -42; x <= -38; x++) for (int y = 65; y <= 69; y++) for (int z = 6; z <= 10; z++) cells.put(new Cell(x, y, z), leaves);
        Cell inside = new Cell(-40, 67, 8);
        cells.put(new Cell(-40, 65, 8), "minecraft:oak_log[axis=y]");
        cells.put(new Cell(-40, 66, 8), "minecraft:oak_log[axis=y]");
        cells.forEach((c, state) -> { if (!c.equals(inside) && !c.equals(inside.offset(1, 0, 0))) w.set(c, state); });
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of());
        b.add("b0", new Cell(-40, 65, 12), Map.of("minecraft:oak_leaves", 6, "minecraft:shears", 1, ScaffoldPlans.ITEM, 16));
        b.start();
        assertTrue(b.job.crew().openings.removable(new Cell(-42, 67, 8)));
        b.run(8_000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        cells.forEach((c, state) -> assertEquals(state.split("\\[")[0], w.state(c).split("\\[")[0], c.text()));
    }

    /** Hoppers under a roofed channel with glass sides, 30 of them, were the last of the base nobody got to (live, January 1). */
    @Test
    void aHopperUnderAClosedChannelGoesInThroughItsSide() {
        SimWorld w = field(70);
        Map<Cell, String> cells = ends();
        String hopper = "minecraft:hopper[enabled=true,facing=west]", glass = "minecraft:white_stained_glass";
        for (int x = -44; x <= -36; x++) for (int z = 6; z <= 8; z++) {
            boolean in = z == 7 && x > -44 && x < -36;
            cells.put(new Cell(x, 65, z), OBSIDIAN);
            cells.put(new Cell(x, 66, z), in ? hopper : OBSIDIAN);
            cells.put(new Cell(x, 67, z), in ? "minecraft:air" : x > -44 && x < -36 ? glass : OBSIDIAN);
            cells.put(new Cell(x, 68, z), OBSIDIAN); // nobody has a pickaxe for it
        }
        Cell missing = new Cell(-40, 66, 7);
        cells.forEach((c, state) -> { if (!c.equals(missing)) w.set(c, state); });
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of());
        b.add("b0", new Cell(-40, 65, 12), Map.of("minecraft:hopper", 1, glass, 4, ScaffoldPlans.ITEM, 16, "minecraft:dirt", 8));
        b.start();
        b.run(8_000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        cells.forEach((c, state) -> assertEquals(state, w.state(c), c.text()));
    }

    /** Two lamps in a floor over a shaft six deep: nobody gets to the bottom of it, and a block at the shaft's wall right under each will do (live tower, December 31). */
    @Test
    void lampsOverADeepShaftGoInOnABlockAtItsWall() {
        SimWorld w = field(70);
        Map<Cell, String> cells = ends();
        List<Cell> lamps = List.of(new Cell(-40, 72, 8), new Cell(-40, 72, 9));
        for (int x = -42; x <= -38; x++) for (int z = 6; z <= 11; z++) for (int y = 65; y <= 72; y++) {
            boolean shaft = x == -40 && (z == 8 || z == 9) && y > 65;
            cells.put(new Cell(x, y, z), shaft ? "minecraft:air" : "minecraft:gray_concrete");
        }
        lamps.forEach(c -> cells.put(c, "minecraft:ochre_froglight[axis=y]"));
        cells.forEach((c, state) -> { if (!lamps.contains(c)) w.set(c, state); });
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of());
        b.add("b0", new Cell(-41, 73, 8), Map.of("minecraft:ochre_froglight", 2, ScaffoldPlans.ITEM, 40, "minecraft:dirt", 8, "minecraft:gray_concrete", 8, "minecraft:iron_pickaxe", 1));
        b.start();
        b.run(20_000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        cells.forEach((c, state) -> assertEquals(state, w.state(c), c.text()));
    }

    /**
     * On the low step of a stair under a window, outside the pane that stands on it, nine blocks up: every walk from there is refused. The pane comes
     * out, the body goes in over the stair, and the pane goes back. Three bots were let go there again and again (live base, December 31).
     */
    @Test
    void aBodyOnTheLedgeOutsideAWindowGetsInThroughThePane() {
        SimWorld w = field(70);
        Map<Cell, String> cells = ends();
        String pane = "minecraft:white_stained_glass_pane[east=false,north=true,south=true,waterlogged=false,west=false]";
        for (int z = 4; z <= 12; z++) {
            for (int y = 65; y <= 72; y++) cells.put(new Cell(-40, y, z), "minecraft:stone_bricks");
            cells.put(new Cell(-40, 73, z), "minecraft:stone_brick_stairs[facing=east,half=bottom,shape=straight,waterlogged=false]");
            cells.put(new Cell(-40, 74, z), pane);
            cells.put(new Cell(-40, 75, z), pane);
            for (int x = -39; x <= -36; x++) cells.put(new Cell(x, 73, z), "minecraft:stone_bricks");
        }
        for (int k = 0; k < 9; k++) cells.put(new Cell(-35 + k, 73 - k, 8), STONE); // the way down inside
        cells.forEach(w::set);
        Cell far = new Cell(40, 65, 5);
        cells.put(far, STONE);
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of());
        b.add("b0", new Cell(-38, 74, 8), Map.of(STONE, 1, "minecraft:white_stained_glass_pane", 4, "minecraft:iron_pickaxe", 1));
        b.start();
        b.sim.body("b0").setPose(-40 + 0.1375, 73.5, 8.5);
        b.run(6_000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        assertEquals(20.0, b.sim.body("b0").vitals().health());
    }

    /** A bed goes down with its other half where a body stands, which is then inside of it: it takes the bed out and puts it down again (live base, December 31). */
    @Test
    void aBodyInsideABedStepsOutOfIt() {
        SimWorld w = field(70);
        Map<Cell, String> cells = ends();
        cells.put(new Cell(-40, 65, 8), "minecraft:yellow_bed[facing=north,occupied=false,part=head]");
        cells.put(new Cell(-40, 65, 9), "minecraft:yellow_bed[facing=north,occupied=false,part=foot]");
        for (int z = 6; z <= 10; z++) for (int x = -42; x <= -40; x++) cells.put(new Cell(x, 67, z), STONE); // too low to stand on the bed
        cells.forEach(w::set);
        Cell far = new Cell(40, 65, 5);
        cells.put(far, STONE);
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of());
        b.add("b0", new Cell(-38, 65, 8), Map.of(STONE, 1, "minecraft:yellow_bed", 1));
        b.start();
        b.sim.body("b0").setPose(-39.5, 65, 8.4997);
        b.run(4_000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
    }

    /** A chain stands on a grindstone as on any block: eleven of them, and the seven lamps over them, waited to the end on the live tower. */
    @Test
    void aChainGoesOnAGrindstone() {
        SimWorld w = field(70);
        Map<Cell, String> cells = ends();
        cells.forEach(w::set);
        String chain = "minecraft:iron_chain[axis=y,waterlogged=false]";
        cells.put(new Cell(-40, 65, 8), "minecraft:grindstone[face=floor,facing=north]");
        cells.put(new Cell(-40, 66, 8), chain);
        cells.put(new Cell(-40, 67, 8), "minecraft:ochre_froglight[axis=y]");
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of());
        b.add("b0", new Cell(-36, 65, 6), Map.of("minecraft:ochre_froglight", 1, "minecraft:iron_chain", 1, "minecraft:grindstone", 1, ScaffoldPlans.ITEM, 8));
        b.start();
        b.run(6_000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        cells.forEach((c, state) -> assertEquals(state, w.state(c), c.text()));
    }

    @Test
    void theFloorUnderATeammateIsNotOpened() {
        SimWorld w = field(70);
        Map<Cell, String> cells = ends();
        Cell target = new Cell(-39, 99, 8), over = target.offset(0, 1, 0);
        for (int x = -42; x <= -36; x++) for (int z = 5; z <= 11; z++) for (int y = 99; y <= 100; y++) cells.put(new Cell(x, y, z), "minecraft:gray_concrete");
        cells.forEach((c, state) -> { if (!c.equals(target)) w.set(c, state); });
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of());
        b.add("b0", over.offset(2, 1, 0), Map.of("minecraft:gray_concrete", 8, "minecraft:iron_pickaxe", 1));
        b.start();
        BuildTask below = new BuildTask(BuildTask.Kind.PLACE, target, "minecraft:gray_concrete", null, Map.of("minecraft:gray_concrete", 1), null, false, 0, true, false, false, false);
        Openings openings = b.job.crew().openings;
        assertEquals(over, openings.shutters(below, 0).getFirst().block(), "from above first");
        b.sim.body("b0").setFeet(over.offset(0, 1, 0));
        assertTrue(openings.shutters(below, 0).stream().noneMatch(cut -> cut.block().equals(over)));
    }

    @Test
    void thePartsOfARoomDoNotWaitForTheWallsAtTheOtherEnd() {
        SimWorld w = field(70);
        Map<Cell, String> cells = ends();
        Cell ready = new Cell(-39, 65, 5), early = new Cell(39, 65, 5);
        for (Cell c : List.of(ready, early)) cells.put(c, "minecraft:lantern[hanging=false,waterlogged=false]");
        cells.put(early.offset(1, 0, 0), STONE); // a wall of its own room is still to come
        cells.put(new Cell(-45, 65, 0), STONE);
        w.set(new Cell(-45, 65, 0), STONE);
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of());
        b.add("b0", new Cell(0, 65, 0), Map.of(STONE, 8, "minecraft:lantern", 2));
        b.start();
        b.run(j -> "structure".equals(j.snapshot().get("phase")), 200);
        var plan = b.job.crew().work(b.sim.tick()).plan();
        assertEquals(com.vulpine.mcb.core.build.order.PlaceStatus.READY, plan.place(ready).status());
        assertEquals(com.vulpine.mcb.core.build.order.PlaceStatus.DETAIL_HELD, plan.place(early).status());
    }

    /**
     * A shelf of shut trapdoors is a floor: the navigator reads one at the top of its cell as open, for a body on its way through, and two
     * of the tower's bots stood on such a shelf over nothing at all (live, December 31).
     */
    @Test
    void theShutTrapdoorsOfTheDrawingStayShutUnlessALadderLeadsUpToThem() {
        SimWorld w = field(70);
        Map<Cell, String> cells = ends();
        Cell shelf = new Cell(-39, 67, 5), hatch = new Cell(-30, 68, 5), open = new Cell(-20, 67, 5);
        String door = "minecraft:spruce_trapdoor[facing=north,half=top,open=%s,powered=false,waterlogged=false]";
        cells.put(shelf, door.formatted("false"));
        cells.put(hatch, door.formatted("false"));
        cells.put(open, door.formatted("true"));
        for (int y = 65; y < 68; y++) cells.put(new Cell(-30, y, 5), "minecraft:ladder[facing=north,waterlogged=false]");
        assertEquals(Set.of(shelf), job(w, cells).crew().walkRules(0).keepShut());
    }

    /** Walls of obsidian round {@code width} open cells, {@code high} high, that the drawing fills with stone where {@code filled} says so. */
    private static void climbsOut(int width, int high, java.util.function.IntPredicate filled, Map<String, Integer> bag) {
        SimWorld w = field(70);
        Map<Cell, String> cells = ends();
        for (int x = -1; x <= width; x++) for (int z = -1; z <= 1; z++) for (int y = 65; y < 65 + high; y++) {
            boolean open = x >= 0 && x < width && z == 0;
            if (!open) cells.put(new Cell(x, y, z), OBSIDIAN);
            else if (filled.test(y)) cells.put(new Cell(x, y, z), STONE);
        }
        cells.forEach((c, state) -> { if (state.equals(OBSIDIAN)) w.set(c, state); });
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of());
        b.add("b0", new Cell(0, 65, 0), bag);
        b.start();
        b.run(j -> b.sim.body("b0").feet().y() >= 65 + high, 1500);
        assertTrue(b.sim.body("b0").feet().y() >= 65 + high, String.valueOf(b.job.snapshot()));
    }

    /** At the bottom of a shaft that the drawing fills, with a bag of dirt: a bot stood there for good (giant base, December 31). */
    @Test
    void aBodyInAShaftToBeFilledClimbsOnWhatItCarries() {
        climbsOut(1, 4, y -> true, Map.of("minecraft:dirt", 16));
    }

    /** Under a hole in a floor with nothing but scaffolding: a column that came down before the body was off it went up and down 82 times (tried December 31, not kept). */
    @Test
    void aBodyUnderAHoleInAFloorClimbsOutByScaffolding() {
        climbsOut(2, 2, y -> y == 66, Map.of("minecraft:scaffolding", 8));
    }

    /**
     * Ten bots of the giant base walked for 70% of the time, some for a minute to place one block: 5,500 blocks where they were waited for something
     * missing up to four layers under them (live, December 31).
     */
    @Test
    void aMissingBlockHoldsOnlyTheLayerOverIt() {
        SimWorld w = field(70);
        Map<Cell, String> cells = ends();
        for (int x = -40; x <= -36; x++) for (int y = 65; y <= 69; y++) cells.put(new Cell(x, y, 5), STONE);
        Cell low = new Cell(-38, 66, 5), over = low.offset(0, 1, 0), higher = low.offset(0, 3, 0);
        cells.forEach((c, state) -> { if (!List.of(low, over, higher).contains(c)) w.set(c, state); });
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of());
        b.add("b0", new Cell(40, 65, 2), Map.of(STONE, 8));
        b.start();
        b.run(j -> "structure".equals(j.snapshot().get("phase")), 200);
        var plan = b.job.crew().work(b.sim.tick()).plan();
        assertEquals(com.vulpine.mcb.core.build.order.PlaceStatus.READY, plan.place(low).status());
        assertEquals(com.vulpine.mcb.core.build.order.PlaceStatus.ABOVE_LAYER, plan.place(over).status());
        assertEquals(com.vulpine.mcb.core.build.order.PlaceStatus.READY, plan.place(higher).status());
    }

    /** Twelve hundred pots of the tower stood empty while any scaffold was left to take out, and there always was one (live, December 31). */
    @Test
    void aPotIsPlantedThoughSomethingIsStillToComeOut() {
        SimWorld w = field(70);
        Map<Cell, String> cells = ends();
        Cell pot = new Cell(-30, 65, 5), wrong = new Cell(30, 65, 5);
        cells.put(pot, "minecraft:potted_poppy");
        cells.put(new Cell(29, 65, 5), STONE);
        cells.put(wrong, "minecraft:air");
        cells.keySet().stream().filter(c -> c.z() == 0).toList().forEach(c -> w.set(c, STONE));
        w.set(pot, "minecraft:flower_pot");
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of());
        b.add("b0", new Cell(-28, 65, 5), Map.of("minecraft:poppy", 1, STONE, 1));
        b.start();
        b.run(j -> "structure".equals(j.snapshot().get("phase")), 200);
        w.set(wrong, "minecraft:dirt");
        b.run(j -> !b.job.crew().work(b.sim.tick()).plan().breaks().isEmpty(), 60);
        assertTrue(b.job.crew().work(b.sim.tick()).pool().tasks().stream().anyMatch(t -> t.kind() == BuildTask.Kind.USE && t.cell().equals(pot))
            || "minecraft:potted_poppy".equals(w.state(pot)), String.valueOf(b.job.snapshot()));
        assertTrue(!b.job.crew().work(b.sim.tick()).plan().breaks().isEmpty(), "and there is something to take out");
    }

    /** Bots of the nearly finished tower climbed a thousand ticks to take six old scaffolds down, with 3,000 blocks still to place (live, December 31). */
    @Test
    void whatIsInNobodysWayIsNotWalkedForWhileThereIsSomethingToBuild() {
        SimWorld w = field(70);
        Map<Cell, String> cells = ends();
        Cell block = new Cell(45, 65, 0);
        List<Cell> left = new ArrayList<>();
        for (int x = -15; x <= -13; x++) for (int z = -1; z <= 1; z++) left.add(new Cell(x, 65, z));
        left.forEach(c -> cells.put(c, "minecraft:air"));
        w.set(new Cell(-45, 65, 0), STONE);
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of());
        b.add("b0", new Cell(0, 65, 0), Map.of(STONE, 4));
        b.start();
        b.run(j -> "structure".equals(j.snapshot().get("phase")), 200);
        left.forEach(c -> w.set(c, "minecraft:dirt"));
        b.run(j -> STONE.equals(w.state(block)), 2000);
        assertEquals(STONE, w.state(block), String.valueOf(b.job.snapshot()));
        assertTrue(left.stream().allMatch(c -> "minecraft:dirt".equals(w.state(c))), "the block first");
        b.run(j -> false, 2000);
        assertTrue(left.stream().allMatch(c -> "minecraft:air".equals(w.state(c))), "and then those");
    }

    /**
     * On a roof of slabs a body stands on the slabs. Nobody worked from there, since a stand was the bottom of a cell: hundreds of the base's roof
     * slabs had no stand, and a bot took one out to stand in its place for the next, that one for the first, and so on for good (live, December 31).
     */
    @Test
    void aRoofOfSlabsIsFinishedFromItsSlabs() {
        String slab = "minecraft:stone_brick_slab[type=bottom,waterlogged=false]";
        SimWorld w = field(70);
        Map<Cell, String> cells = ends();
        for (int i = 0; i < 12; i++) for (int z = 0; z < 9; z++) {
            cells.put(new Cell(i, 65 + i, z), STONE);
            cells.put(new Cell(i, 66 + i, z), slab);
            if (i > 0) cells.put(new Cell(i, 64 + i, z), STONE);
            if (i == 0) cells.put(new Cell(-1, 65, z), slab);
        }
        List<Cell> open = List.of(new Cell(6, 72, 4), new Cell(6, 72, 5), new Cell(9, 75, 2));
        cells.forEach((c, state) -> { if (!open.contains(c)) w.set(c, state); });
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of());
        b.add("b0", new Cell(-3, 65, 4), Map.of("minecraft:stone_brick_slab", 8, "minecraft:iron_pickaxe", 1));
        b.start();
        b.run(j -> open.stream().allMatch(c -> slab.equals(w.state(c))), 1_500);
        open.forEach(c -> assertEquals(slab, w.state(c), c.text() + " " + b.job.snapshot()));
        assertEquals(0, b.job.stats().get("b0").broken, "nothing is taken out for it");
    }

    /** The tower's last blocks lay inside walls and floors three thick, behind no single block that could come out (live, December 31). */
    @Test
    void aBlockInTheMiddleOfAThickWallIsDugInFor() {
        SimWorld w = field(70);
        Map<Cell, String> cells = ends();
        Cell block = new Cell(20, 67, 3);
        for (int x = 14; x < 27; x++) for (int y = 65; y < 73; y++) for (int z = 0; z < 7; z++) cells.put(new Cell(x, y, z), STONE);
        cells.forEach((c, state) -> { if (!c.equals(block)) w.set(c, state); });
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of());
        b.add("b0", new Cell(10, 65, -4), Map.of(STONE, 64, "minecraft:iron_pickaxe", 1, ScaffoldPlans.ITEM, 32));
        b.start();
        b.run(6_000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        cells.forEach((c, state) -> assertEquals(state, w.state(c), c.text()));
    }

    /**
     * The same in a wall of two blocks along a shaft with no floor: what sees the block from in there has nothing to stand on, and no walk led to it
     * (live tower, January 1).
     */
    @Test
    void aBlockBetweenAWallAndAnOpenShaftIsDugInForFromTheWall() {
        SimWorld w = field(70);
        Map<Cell, String> cells = ends();
        Cell block = new Cell(16, 75, 3);
        for (int x = 14; x < 23; x++) for (int y = 65; y < 90; y++) for (int z = -1; z < 8; z++) {
            boolean shaft = x >= 17 && x < 20 && z >= 2 && z < 5 && y > 65 && y < 89;
            if (!shaft) cells.put(new Cell(x, y, z), STONE);
        }
        for (int x = 8; x < 14; x++) for (int z = 0; z < 7; z++) for (int y = 65; y < 74; y++) cells.put(new Cell(x, y, z), STONE);
        for (int y = 65; y < 74; y++) cells.put(new Cell(7, y, 3), "minecraft:ladder[facing=west,waterlogged=false]");
        cells.forEach((c, state) -> { if (!c.equals(block)) w.set(c, state); });
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of());
        b.add("b0", new Cell(10, 74, 3), Map.of(STONE, 64, "minecraft:iron_pickaxe", 1));
        b.start();
        b.run(8_000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        cells.forEach((c, state) -> assertEquals(state, w.state(c), c.text()));
    }

    /**
     * A cobblestone generator: pistons that look down on a closed room one block high. They go in from below, by somebody who looks up from a hole in
     * the floor of that room (live base, January 1).
     */
    @Test
    void pistonsOverALowRoomGoInFromAHoleInItsFloor() {
        SimWorld w = field(70);
        Map<Cell, String> cells = ends();
        String piston = "minecraft:piston[facing=down]";
        List<Cell> pistons = new ArrayList<>();
        for (int x = 13; x < 22; x++) for (int z = -1; z < 8; z++) for (int y = 65; y < 71; y++) {
            boolean inside = x > 15 && x < 19 && z > 1 && z < 5, post = (x == 13 || x == 21) && (z == -1 || z == 7);
            Cell c = new Cell(x, y, z);
            if (y == 68 && inside || y == 65 && !post || y == 66 && !post && !inside) continue; // hoppers hang under its floor, over a crawl space
            cells.put(c, y == 69 && inside ? piston : y == 68 ? "minecraft:white_stained_glass" : STONE);
            if (y == 69 && inside) pistons.add(c);
        }
        cells.forEach((c, state) -> { if (!pistons.contains(c)) w.set(c, state); });
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of());
        b.add("b0", new Cell(10, 65, -4), Map.of(STONE, 64, "minecraft:iron_pickaxe", 1, ScaffoldPlans.ITEM, 32, "minecraft:piston", 9,
            "minecraft:white_stained_glass", 8));
        b.start();
        b.run(10_000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        cells.forEach((c, state) -> assertEquals(com.vulpine.mcb.core.world.BlockState.canonical(state), w.state(c), c.text()));
    }

    /**
     * A sorter: the torches of its slices stand in a closed row under its comparators. Who dug in to one took a comparator out, so that the machine was
     * not complete and its torch had to wait, and he put the comparator back and came again (live base, January 1).
     */
    @Test
    void theTorchesUnderTheComparatorsOfASorterGoInThoughTheWayThereTakesOneOut() {
        SimWorld w = field(70);
        Map<Cell, String> cells = ends();
        List<Cell> torches = new ArrayList<>();
        for (int x = 11; x < 32; x++) for (int z = -3; z < 10; z++) for (int y = 65; y < 74; y++) {
            boolean row = x > 16 && x < 20 && z == 3, passage = x < 17 && z == 3 && (y == 67 || y == 68);
            if (passage || y > 69 && z == 3) continue; // over the comparators one walks
            Cell c = new Cell(x, y, z);
            boolean firm = y > 66 && y < 70 && (z == 2 || z == 4 || z == 3 && x == 20); // nothing that comes out to get in
            cells.put(c, row && y == 67 ? "minecraft:redstone_wall_torch[facing=south,lit=true]"
                : row && y == 69 ? "minecraft:comparator[facing=south,mode=compare,powered=false]" : firm ? "minecraft:gravel" : STONE);
            if (row && y == 67) torches.add(c);
        }
        for (int x = 9; x < 11; x++) for (int y = 65; y < (x == 9 ? 66 : 67); y++) cells.put(new Cell(x, y, 3), STONE);
        cells.forEach((c, state) -> { if (!torches.contains(c)) w.set(c, state); });
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of());
        b.add("b0", new Cell(8, 65, 3), Map.of(STONE, 64, "minecraft:iron_pickaxe", 1, "minecraft:redstone_torch", 8, "minecraft:comparator", 64));
        b.start();
        for (int i = 0; i < 3_000 && b.job.status() == JobStatus.RUNNING; i++) {
            b.run(1);
            for (Cell t : torches) { // the simulator leaves them in the air
                if (w.state(t.offset(0, 1, 0)).equals("minecraft:air")) w.set(t.offset(0, 2, 0), "minecraft:air");
            }
        }
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        cells.forEach((c, state) -> assertEquals(com.vulpine.mcb.core.build.rules.States.parse(state).name(), com.vulpine.mcb.core.build.rules.States.parse(w.state(c)).name(), c.text()));
    }

    /**
     * Who climbed out of a hole he had dug left his scaffold in the cells of two comparators. Nobody took it out before the clean-up, and that does not
     * come before the torches of the machine, which wait for the comparators (live base, January 1).
     */
    @Test
    void aScaffoldInThePlaceOfAPartComesOutForIt() {
        SimWorld w = field(70);
        Map<Cell, String> cells = ends();
        for (int x = 14; x < 20; x++) for (int z = 0; z < 4; z++) cells.put(new Cell(x, 65, z), STONE);
        Cell part = new Cell(16, 66, 1), block = new Cell(18, 66, 1);
        cells.put(part, "minecraft:comparator[facing=south,mode=compare,powered=false]");
        cells.put(part.offset(0, 0, 1), "minecraft:redstone_torch[lit=true]");
        cells.put(block, STONE);
        cells.forEach((c, state) -> { if (c.y() == 65) w.set(c, state); });
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of());
        b.add("b0", new Cell(10, 65, -4), Map.of(STONE, 8, "minecraft:redstone_torch", 2, "minecraft:comparator", 2));
        b.start();
        b.run(2);
        for (Cell c : List.of(part, block)) {
            b.job.crew().board.expectScaffold(c, "minecraft:scaffolding[bottom=false,distance=0,waterlogged=false]", "b0", b.sim.tick());
            w.set(c, "minecraft:scaffolding[bottom=false,distance=0,waterlogged=false]");
        }
        b.run(j -> "cleanup".equals(j.snapshot().get("phase")), 1_500);
        assertTrue(w.state(part).startsWith("minecraft:comparator"), w.state(part) + " " + b.job.snapshot());
        assertEquals(STONE, w.state(block));
        b.run(2_000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
    }

    /**
     * The same beside a part that is still to go in, which might have been put against the scaffold: it has the floor to go on, and does not hold it up
     * (six pistons over a cobblestone generator, live base, January 1).
     */
    @Test
    void aScaffoldBesideAPartThatHasTheFloorToGoOnComesOut() {
        SimWorld w = field(70);
        Map<Cell, String> cells = ends();
        for (int x = 14; x < 20; x++) for (int z = 0; z < 4; z++) cells.put(new Cell(x, 65, z), STONE);
        Cell part = new Cell(16, 66, 1);
        cells.put(part, "minecraft:comparator[facing=south,mode=compare,powered=false]");
        cells.put(part.offset(1, 0, 0), "minecraft:diamond_block"); // nobody has one
        cells.forEach((c, state) -> { if (c.y() == 65) w.set(c, state); });
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of());
        b.add("b0", new Cell(10, 65, -4), Map.of(STONE, 8, "minecraft:comparator", 1));
        b.start();
        b.run(2);
        b.job.crew().board.expectScaffold(part, ReachWork.SCAFFOLD, "b0", b.sim.tick());
        w.set(part, ReachWork.SCAFFOLD);
        b.run(j -> w.state(part).startsWith("minecraft:comparator") || j.crew().phase() == Phase.DETAILS, 1_500); // then all of them come out
        assertTrue(w.state(part).startsWith("minecraft:comparator"), w.state(part) + " " + b.job.snapshot());
    }

    /**
     * The last hoppers of a sorter lie behind a gap one block and a half high, on half slabs: who takes the block over that out stands on the slab and puts
     * them against the comparators (live base, January 1).
     */
    @Test
    void aHopperBehindALowGapGoesInFromTheSlabOnceTheCeilingIsOut() {
        SimWorld w = field(70);
        Map<Cell, String> cells = ends();
        Cell hopper = new Cell(17, 67, 3);
        for (int x = 11; x < 25; x++) for (int z = -3; z < 10; z++) for (int y = 65; y < 70; y++) {
            boolean row = z > 0 && z < 6;
            String s = x == 18 && y == 66 && row ? "minecraft:smooth_stone_slab[type=bottom,waterlogged=false]" : x == 18 && y == 67 && row ? "minecraft:air" : STONE;
            cells.put(new Cell(x, y, z), s);
        }
        for (int z = 1; z < 6; z++) { // the whole row is of parts that do not come out to get at one
            cells.put(new Cell(17, 67, z), "minecraft:hopper[enabled=true,facing=west]");
            cells.put(new Cell(16, 67, z), "minecraft:comparator[facing=east,mode=compare,powered=false]");
            for (int x = 16; x < 18; x++) cells.put(new Cell(x, 68, z), "minecraft:chest[facing=north,type=single,waterlogged=false]");
        }
        cells.forEach((c, state) -> { if (!c.equals(hopper)) w.set(c, state); });
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of());
        b.add("b0", new Cell(8, 65, -5), Map.of(STONE, 64, "minecraft:iron_pickaxe", 1, ScaffoldPlans.ITEM, 32, "minecraft:hopper", 1, "minecraft:smooth_stone_slab", 4));
        b.start();
        b.run(6_000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        cells.forEach((c, state) -> assertEquals(com.vulpine.mcb.core.build.rules.States.parse(state).name(), com.vulpine.mcb.core.build.rules.States.parse(w.state(c)).name(), c.text()));
    }

    /**
     * A light in a ceiling with a closed gap one block high over it: it stands up, so it is put against the underside of a scaffold in that gap. The rule
     * that nothing stays behind in a closed gap took that scaffold out before the light was in, and ten bots waited for the light (live tower, January 1).
     */
    @Test
    void theScaffoldInAClosedGapStaysForTheLightUnderIt() {
        SimWorld w = field(70);
        Map<Cell, String> cells = ends();
        Cell light = new Cell(20, 68, 3), over = light.offset(0, 1, 0);
        for (int x = 15; x < 26; x++) for (int z = -2; z < 9; z++) for (int y = 65; y < 71; y++) {
            boolean wall = x == 15 || x == 25 || z == -2 || z == 8, door = x == 15 && z == 3 && y < 67;
            cells.put(new Cell(x, y, z), wall && !door || y == 70 ? STONE : y == 68 ? "minecraft:ochre_froglight[axis=y]" : "minecraft:air");
        }
        cells.forEach((c, state) -> { if (!c.equals(light)) w.set(c, state); });
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of());
        b.add("b0", new Cell(-40, 65, 3), Map.of());
        b.start();
        for (Cell c : List.of(over, over.offset(1, 0, 0))) {
            b.job.crew().board.expectScaffold(c, ReachWork.SCAFFOLD, "b0", 0);
            w.set(c, ReachWork.SCAFFOLD);
        }
        b.run(j -> "structure".equals(j.snapshot().get("phase")), 200);
        var breaks = b.job.crew().work(b.sim.tick()).plan().breaks().stream().map(com.vulpine.mcb.core.build.order.BreakCell::cell).toList();
        assertFalse(breaks.contains(over), breaks.toString());
    }

    /**
     * One block that does not go in holds the clean-up up no longer than a while: a shaft's wall, two armor stands and a light each kept 3,400 scaffolds of
     * the tower standing (live, January 1). Then the scaffolds come down, the block is tried once more, and the job ends with it named.
     */
    @Test
    void theCleanUpDoesNotWaitForOneBlockForEver() {
        SimWorld w = field(70);
        Map<Cell, String> cells = ends();
        for (int x = 14; x < 20; x++) cells.put(new Cell(x, 65, 3), STONE);
        Cell never = new Cell(20, 65, 3);
        cells.forEach(w::set);
        cells.put(never, STONE);
        cells.put(new Cell(21, 65, 3), "minecraft:diamond_block"); // and this one nobody has
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of());
        b.add("b0", new Cell(17, 65, 6), Map.of(STONE, 1_000));
        List<Cell> scaffolds = new ArrayList<>();
        for (int y = 65; y < 72; y++) scaffolds.add(new Cell(22, y, 4)); // beside it, so it is kept for the work there
        for (Cell c : scaffolds) {
            b.job.crew().board.expectScaffold(c, ReachWork.SCAFFOLD, "b0", 0);
            w.set(c, ReachWork.SCAFFOLD);
        }
        b.start();
        for (int i = 0; i < 9_000 && b.job.status() == JobStatus.RUNNING; i++) {
            b.run(1);
            if (i % 10 == 0 && w.state(never).equals(STONE)) w.set(never, "minecraft:air"); // it does not hold
        }
        for (Cell c : scaffolds) assertEquals("minecraft:air", w.state(c), c.text() + " " + b.job.snapshot());
        assertEquals(JobStatus.FAILED, b.job.status(), "and it ends, with what is missing");
    }

    /**
     * The same with the channel over the hoppers still empty and chests where one could have stood below: out of the two blocks beside that channel, on a
     * block put into the gap under them, a body looks down at the place (live base, January 1).
     */
    @Test
    void aHopperUnderAnEmptyChannelGoesInFromABlockInTheGapBesideIt() {
        SimWorld w = field(70);
        Map<Cell, String> cells = ends();
        Cell hopper = new Cell(17, 67, 3);
        for (int x = 11; x < 25; x++) for (int z = -3; z < 10; z++) for (int y = 65; y < 71; y++) cells.put(new Cell(x, y, z), STONE);
        for (int z = 1; z < 6; z++) {
            cells.put(new Cell(17, 66, z), "minecraft:hopper[enabled=false,facing=down]");
            cells.put(new Cell(17, 67, z), "minecraft:hopper[enabled=true,facing=west]");
            cells.put(new Cell(16, 67, z), "minecraft:comparator[facing=east,mode=compare,powered=false]");
            cells.put(new Cell(16, 68, z), "minecraft:chest[facing=north,type=single,waterlogged=false]");
            for (int y = 68; y < 70; y++) cells.put(new Cell(17, y, z), "minecraft:air");
            cells.put(new Cell(18, 66, z), "minecraft:smooth_stone_slab[type=bottom,waterlogged=false]");
            cells.put(new Cell(18, 67, z), "minecraft:air");
            for (int y = 65; y < 68; y++) cells.put(new Cell(19, y, z), "minecraft:chest[facing=north,type=single,waterlogged=false]");
        }
        cells.forEach((c, state) -> { if (!c.equals(hopper)) w.set(c, state); });
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of());
        b.add("b0", new Cell(8, 65, -5), Map.of(STONE, 64, "minecraft:dirt", 16, "minecraft:iron_pickaxe", 1, ScaffoldPlans.ITEM, 32, "minecraft:hopper", 1));
        b.start();
        b.run(8_000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        cells.forEach((c, state) -> assertEquals(com.vulpine.mcb.core.build.rules.States.parse(state).name(), com.vulpine.mcb.core.build.rules.States.parse(w.state(c)).name(), c.text()));
    }

    /**
     * In the clean-up each of ten bots carried one supply box after the other 150 blocks down, all went for the nearest one, reachable or not, and nobody
     * took a scaffold down (live tower, January 1). Who is up there takes along what boxes there are, and half the crew is on the scaffolds.
     */
    @Test
    void theBoxesUpThereComeDownInOneGoWhileOthersTakeTheScaffoldsDown() {
        SimWorld w = field(70);
        Map<Cell, String> cells = ends();
        for (int x = 14; x <= 30; x++) for (int z = -4; z <= 4; z++) for (int y = 65; y <= 98; y++) cells.put(new Cell(x, y, z), STONE);
        cells.forEach(w::set);
        List<Cell> boxes = new ArrayList<>(), scaffolds = new ArrayList<>();
        for (int i = 0; i < 4; i++) boxes.add(new Cell(18 + 3 * i, 99, 0));
        for (Cell c : boxes) {
            cells.put(c, "minecraft:air");
            w.putContainer(c, "minecraft:shulker_box[facing=up]", Map.of(STONE, 64));
        }
        for (int y = 65; y <= 99; y++) scaffolds.add(new Cell(13, y, 0));
        List<Cell> far = new ArrayList<>();
        for (int x = -30; x < 0; x += 6) for (int y = 65; y < 70; y++) far.add(new Cell(x, y, 12));
        scaffolds.addAll(far);
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), boxes);
        b.rig.ledger.scope(c -> true);
        for (int i = 0; i < 4; i++) b.add("b" + i, new Cell(15 + 2 * i, 99, 2), Map.of());
        for (Cell c : boxes) {
            b.job.crew().board.restoreScaffold(c, "minecraft:shulker_box[facing=up]", "b0");
            b.job.crew().ledger().stock().observe(c, Map.of(STONE, 64), 0, "b0");
        }
        for (Cell c : scaffolds) {
            b.job.crew().board.expectScaffold(c, ReachWork.SCAFFOLD, "b0", 0);
            w.set(c, ReachWork.SCAFFOLD);
        }
        b.start();
        int most = 0;
        Set<String> carriers = new java.util.HashSet<>();
        for (int i = 0; i < 9_000 && b.job.status() == JobStatus.RUNNING; i++) {
            b.run(1);
            for (int k = 0; k < 4; k++) {
                int n = b.sim.body("b" + k).inventory().count("minecraft:shulker_box");
                most = Math.max(most, n);
                if (n > 0) carriers.add("b" + k);
            }
        }
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        for (Cell c : boxes) assertFalse(w.state(c).contains("shulker"), c.text());
        assertTrue(most >= 2, "one carries several: " + most);
        assertTrue(carriers.size() <= 2, "and half of them have other work: " + carriers);
    }

    /**
     * In a hole two deep with a rail on its floor, round it powder: nothing goes up under his own feet there, and five of ten bots sat in it one in the other
     * (live base, January 1). Powder on firm ground is taken out and put back like any block.
     */
    @Test
    void aBodyOnARailInAHoleStepsOutThroughThePowderBesideIt() {
        SimWorld w = field(70);
        Map<Cell, String> cells = ends();
        Cell hole = new Cell(0, 65, 0);
        for (int x = -2; x <= 2; x++) for (int z = -2; z <= 2; z++) {
            cells.put(new Cell(x, 65, z), OBSIDIAN);
            cells.put(new Cell(x, 66, z), "minecraft:green_concrete_powder");
        }
        for (int x = -3; x <= 3; x++) for (int z = -3; z <= 3; z++) if (Math.max(Math.abs(x), Math.abs(z)) == 3) cells.put(new Cell(x, 65, z), STONE); // a step up to it
        cells.put(hole, "minecraft:powered_rail[powered=false,shape=east_west,waterlogged=false]");
        cells.remove(hole.offset(0, 1, 0));
        cells.forEach(w::set);
        cells.put(hole.offset(0, 1, 0), "minecraft:observer[facing=up,powered=false]"); // nobody has one
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of());
        b.add("b0", hole, Map.of(STONE, 16, "minecraft:iron_pickaxe", 1, "minecraft:iron_shovel", 1));
        java.util.BitSet all = new java.util.BitSet();
        all.set(0, cells.size());
        b.job.board().restoreLaid(all);
        b.start();
        b.run(j -> j.status() != JobStatus.RUNNING, 3_000);
        assertTrue(new Egress(b.job.crew()).out(b.sim.body("b0").feet()), b.sim.body("b0").feet().text());
        cells.forEach((c, state) -> { if (!state.contains("observer")) assertEquals(state, w.state(c), c.text()); });
    }

    /**
     * And nobody goes into that hole for the observer over the rail: from there it would have to be put in from under the rail, which lies on the block
     * that would come out for it.
     */
    @Test
    void nobodyDigsInUnderWhatLiesOnTheGround() {
        SimWorld w = field(70);
        Map<Cell, String> cells = ends();
        for (int x = -6; x <= 6; x++) for (int z = -6; z <= 6; z++) for (int y = 61; y < 64; y++) w.set(new Cell(x, y, z), STONE);
        Cell hole = new Cell(0, 65, 0);
        for (int x = -2; x <= 2; x++) for (int z = -2; z <= 2; z++) for (int y = 65; y < 67; y++) cells.put(new Cell(x, y, z), OBSIDIAN);
        cells.put(hole, "minecraft:powered_rail[powered=false,shape=east_west,waterlogged=false]");
        cells.remove(hole.offset(0, 1, 0));
        cells.forEach(w::set);
        cells.put(hole.offset(0, 1, 0), "minecraft:observer[facing=up,powered=false]");
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of());
        b.add("b0", new Cell(-5, 65, 0), Map.of(STONE, 16, "minecraft:observer", 1, "minecraft:iron_pickaxe", 1, "minecraft:iron_shovel", 1));
        b.start();
        b.run(j -> j.status() != JobStatus.RUNNING, 3_000);
        assertEquals(List.of(), b.sim.hub().events(0).stream().filter(e -> e.type().equals("job_dig_in")).map(e -> String.valueOf(e.data())).toList());
        assertTrue(new Egress(b.job.crew()).out(b.sim.body("b0").feet()), b.sim.body("b0").feet().text());
    }

    /**
     * With a clock on the site the plan of 200,000 cells was made anew twice in every tick, and the server ran at a fifth of its speed (live base,
     * January 1). What a machine switches on and off is looked at again now and then.
     */
    @Test
    void aClockOnTheSiteDoesNotMakeThePlanAnewInEveryTick() {
        SimWorld w = field(70);
        Map<Cell, String> cells = ends();
        Cell clock = new Cell(3, 65, 3), last = new Cell(9, 65, 9);
        cells.put(clock, "minecraft:observer[facing=north,powered=false]");
        cells.forEach(w::set);
        cells.put(last, "minecraft:diamond_block"); // nobody has one
        cells.put(new Cell(12, 65, 9), STONE);
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of());
        b.add("b0", new Cell(-6, 65, 0), Map.of(STONE, 8));
        b.start();
        b.run(40);
        int before = b.job.plans();
        for (int i = 0; i < 400 && b.job.status() == JobStatus.RUNNING; i++) {
            w.set(clock, "minecraft:observer[facing=north,powered=" + (i % 4 < 2) + "]");
            b.run(1);
        }
        assertEquals(STONE, w.state(new Cell(12, 65, 9)));
        assertTrue(b.job.plans() - before < 60, "plans " + (b.job.plans() - before));
    }

    /** The last piston over a closed room goes in from a hole in its floor, over a hopper, and then nobody jumps out of that any more (live base, January 1). */
    @Test
    void whoStandsInAHopperUnderALowCeilingTakesItOutAndLeavesBelow() {
        SimWorld w = field(70);
        Map<Cell, String> cells = ends();
        Cell hopper = new Cell(0, 67, 0);
        for (int x = -2; x <= 2; x++) for (int z = -2; z <= 2; z++) for (int y = 65; y <= 70; y++) {
            boolean shaft = x == 0 && z == 0 && y < 70 || z == 0 && x > 0 && y < 67;
            if (!shaft) cells.put(new Cell(x, y, z), OBSIDIAN);
        }
        cells.put(hopper, "minecraft:hopper[enabled=true,facing=west]");
        cells.forEach(w::set);
        cells.put(new Cell(9, 65, 9), "minecraft:diamond_block"); // nobody has one
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of());
        b.add("b0", new Cell(5, 65, 0), Map.of(STONE, 16, "minecraft:iron_pickaxe", 1));
        b.sim.body("b0").setPose(0.5, 67.6875, 0.5);
        java.util.BitSet all = new java.util.BitSet();
        all.set(0, cells.size());
        b.job.board().restoreLaid(all);
        b.start();
        b.run(j -> j.status() != JobStatus.RUNNING, 3_000);
        assertTrue(new Egress(b.job.crew()).out(b.sim.body("b0").feet()), b.sim.body("b0").feet().text() + " " + b.job.snapshot());
        cells.forEach((c, state) -> { if (!state.contains("diamond")) assertEquals(state.split("\\[")[0], w.state(c).split("\\[")[0], c.text()); });
    }

    /** Who dug in to a wall sat in it, at the bottom of a hole three high: too low to build himself up in (live tower, January 1). */
    @Test
    void aBodyAtTheBottomOfAHoleInAWallDigsItselfOut() {
        SimWorld w = field(70);
        Map<Cell, String> cells = ends();
        for (int x = 14; x < 27; x++) for (int y = 65; y < 78; y++) for (int z = 0; z < 7; z++) {
            boolean room = x > 15 && x < 21 && z > 1 && z < 5 && y > 69 && y < 74;
            if (!room) cells.put(new Cell(x, y, z), STONE);
        }
        cells.put(new Cell(15, 70, 3), "minecraft:air"); // the way into the room
        cells.put(new Cell(15, 71, 3), "minecraft:air");
        cells.put(new Cell(14, 70, 3), "minecraft:air");
        cells.put(new Cell(14, 71, 3), "minecraft:air");
        for (int y = 65; y < 70; y++) cells.put(new Cell(13, y, 3), "minecraft:ladder[facing=west,waterlogged=false]");
        List<Cell> hole = List.of(new Cell(21, 69, 3), new Cell(21, 70, 3), new Cell(21, 71, 3));
        cells.put(new Cell(20, 70, 3), "minecraft:stone_brick_stairs[facing=east,half=top,shape=straight,waterlogged=false]"); // in front of it
        cells.forEach((c, state) -> { if (!hole.contains(c)) w.set(c, state); });
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of());
        b.add("b0", hole.getFirst(), Map.of(STONE, 16, "minecraft:iron_pickaxe", 1));
        b.add("b1", new Cell(18, 70, 3), Map.of(STONE, 16, "minecraft:iron_pickaxe", 1));
        b.start();
        b.run(8_000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        cells.forEach((c, state) -> assertEquals(com.vulpine.mcb.core.world.BlockState.canonical(state), w.state(c), c.text()));
    }

    /** Each bucket by itself was a walk there and back for every one of 1,350 stairs (the live base in the simulator, December 31). */
    @Test
    void bucketsAreFilledAllInOneVisit() {
        SimWorld w = field(70);
        Map<Cell, String> cells = ends();
        for (int x = 0; x < 5; x++) for (int z = 0; z < 3; z++) { // the one in the middle fills again from the two beside it
            cells.put(new Cell(x, 65, z), x == 0 || z == 0 || x == 4 || z == 2 ? STONE : "minecraft:water[level=0]");
        }
        List<Cell> wet = new ArrayList<>();
        for (int i = 0; i < 6; i++) wet.add(new Cell(30 + i, 65, 2));
        cells.forEach(w::set);
        for (Cell c : wet) {
            cells.put(c, "minecraft:cobblestone_stairs[facing=south,half=bottom,shape=straight,waterlogged=true]");
            w.set(c, "minecraft:cobblestone_stairs[facing=south,half=bottom,shape=straight,waterlogged=false]");
        }
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of());
        SimBody body = b.add("b0", new Cell(7, 65, 1), Map.of("minecraft:bucket", 6));
        b.start();
        b.run(j -> body.inventory().count("minecraft:water_bucket") == 6, 600);
        assertEquals(6, body.inventory().count("minecraft:water_bucket"), String.valueOf(b.job.snapshot()));
        b.run(1_500);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
    }

    /** A bot set out for a block that one much further off had his eye on, stood there, and might not place it (live tower, December 31). */
    @Test
    void whoStandsBeforeTheBlockPlacesItWhoeverElseIsOnHisWay() {
        SimWorld w = field(70);
        Map<Cell, String> cells = ends();
        Cell block = new Cell(20, 65, 0);
        cells.forEach(w::set);
        cells.put(block, STONE);
        Cell other = new Cell(8, 72, 0); // what the one stone of the near one is meant for, and nobody gets to
        cells.put(other, STONE);
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of());
        b.add("b0", new Cell(-40, 65, 10), Map.of(STONE, 4));
        b.add("b1", new Cell(8, 65, 0), Map.of(STONE, 1));
        b.start();
        Crew crew = b.job.crew();
        b.run(j -> {
            crew.claims().release(Scout.cover(block), "b1");
            crew.claims().claim(Scout.cover(block), "b0", b.sim.tick());
            crew.walking("b0", new Crew.Walking(new Cell(-40, 65, 10), new Cell(18, 65, 0), 400));
            return b.sim.body("b1").inventory().count(STONE) == 0;
        }, 400);
        assertEquals(0, b.sim.body("b1").inventory().count(STONE), String.valueOf(b.job.snapshot()));
    }

    /** A bot broke two cells of ice by turns for an hour: water runs there beside blue ice, and freezes again at once (live base, December 31). */
    @Test
    void theWaterIsTakenUpBeforeTheIceItFreezesTo() {
        SimWorld w = field(70);
        Map<Cell, String> cells = ends();
        Cell hopper = new Cell(0, 66, 0), ice = new Cell(1, 66, 0), source = new Cell(0, 67, 0);
        cells.put(hopper, "minecraft:hopper[enabled=true,facing=down]");
        cells.put(ice, "minecraft:blue_ice");
        cells.put(source, "minecraft:water[level=0]");
        for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++) {
            cells.put(new Cell(x, 65, z), STONE);
            if (x != 0 || z != 0) cells.put(new Cell(x, 67, z), STONE);
            if ((x != 0 || z != 0) && !(x == 1 && z == 0)) cells.put(new Cell(x, 66, z), STONE);
        }
        cells.forEach(w::set);
        w.set(hopper, "minecraft:brittle_ice[age=0]");
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of());
        b.add("b0", new Cell(-4, 65, 0), Map.of("minecraft:bucket", 1, "minecraft:hopper", 1, "minecraft:iron_pickaxe", 1));
        b.start();
        b.run(1);
        var plan = b.job.crew().whole();
        assertTrue(plan.breaks().stream().noneMatch(c -> c.cell().equals(hopper)), String.valueOf(plan.breaks()));
        assertTrue(plan.uses().stream().anyMatch(u -> u.cell().equals(source) && "minecraft:bucket".equals(u.item())), String.valueOf(plan.uses()));
        w.set(source, "minecraft:air");
        b.job.crew().board.reread(source);
        plan = b.job.crew().whole();
        assertTrue(plan.breaks().stream().anyMatch(c -> c.cell().equals(hopper)), "then the ice");
    }

    /** Bots went from path to path of the base and dug in vain at each that had a scaffold on it: the shovel wants air over the ground (live, December 31). */
    @Test
    void aScaffoldOnAPathComesOffBeforeTheShovel() {
        SimWorld w = field(70);
        Map<Cell, String> cells = ends();
        Cell path = new Cell(20, 65, 0);
        cells.forEach(w::set);
        cells.put(path, "minecraft:dirt_path");
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of());
        b.add("b0", new Cell(0, 65, 0), Map.of("minecraft:iron_shovel", 1, "minecraft:dirt", 8, "minecraft:scaffolding", 32));
        b.start();
        b.run(j -> "minecraft:dirt".equals(w.state(path)), 600);
        assertEquals("minecraft:dirt", w.state(path), String.valueOf(b.job.snapshot()));
        Cell over = path.offset(0, 1, 0);
        b.job.crew().board.expectScaffold(over, ReachWork.SCAFFOLD, "b0", b.sim.tick());
        w.set(over, ReachWork.SCAFFOLD);
        b.run(j -> "minecraft:dirt_path".equals(w.state(path)), 1_000);
        assertEquals("minecraft:dirt_path", w.state(path), String.valueOf(b.job.snapshot()));
        assertNull(b.job.stats().get("b0").failed.get("no_effect"), "without a stroke in vain");
    }

    /**
     * A column in a shaft, indoors by the drawing, is the only way down for who works on the floor above. It was cleared away with all that stands
     * indoors as the details began, and eight of the tower's ten bots sat up there for good (live, January 1). It comes down after them.
     */
    @Test
    void theColumnInTheShaftStaysUntilEverybodyIsDown() {
        SimWorld w = field(70);
        Map<Cell, String> cells = ends();
        for (int x = 18; x <= 22; x++) for (int z = -2; z <= 2; z++) for (int y = 65; y < 85; y++) {
            boolean wall = x == 18 || x == 22 || z == -2 || z == 2, door = x == 18 && z == 0 && y < 67;
            cells.put(new Cell(x, y, z), wall && !door ? STONE : "minecraft:air");
        }
        List<Cell> column = new ArrayList<>();
        for (int y = 65; y <= 85; y++) column.add(new Cell(19, y, -1));
        for (int x = 14; x <= 26; x++) for (int z = -6; z <= 6; z++) cells.put(new Cell(x, 85, z), column.contains(new Cell(x, 85, z)) ? "minecraft:air" : STONE);
        cells.forEach(w::set);
        for (int x = 14; x <= 26; x++) for (int z : new int[] {-6, 6}) cells.put(new Cell(x, 86, z), "minecraft:torch");
        Cell chest = new Cell(8, 65, -12);
        w.putContainer(chest, "minecraft:chest", Map.of());
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of(chest));
        b.add("b0", new Cell(16, 86, -4), Map.of("minecraft:torch", 26));
        b.add("b1", new Cell(10, 65, -4), Map.of());
        for (Cell c : column) {
            b.job.crew().board.expectScaffold(c, ReachWork.SCAFFOLD, "b0", 0);
            w.set(c, ReachWork.SCAFFOLD);
        }
        b.start();
        b.run(8_000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        cells.forEach((c, state) -> assertEquals(com.vulpine.mcb.core.world.BlockState.canonical(state), w.state(c), c.text()));
        assertTrue(b.sim.body("b0").feet().y() < 70, "b0 at " + b.sim.body("b0").feet().text());
        assertTrue(b.sim.body("b0").vitals().health() >= 20, "and climbed down");
    }

    /**
     * From the roof one drops to a terrace, and only a column of scaffolding leads on from there. It was taken down while somebody was on his way to the
     * terrace, where a last scaffold stood, and he sat there for good (live tower, January 1).
     */
    @Test
    void theColumnDownFromWhereSomebodyIsGoingStays() {
        SimWorld w = field(70);
        Map<Cell, String> cells = ends();
        for (int x = 14; x <= 30; x++) for (int z = -4; z <= 4; z++) for (int y = 65; y <= (x <= 20 ? 88 : 85); y++) cells.put(new Cell(x, y, z), STONE);
        cells.forEach(w::set);
        List<Cell> scaffolds = new ArrayList<>(List.of(new Cell(27, 86, 3)));
        for (int y = 65; y <= 89; y++) scaffolds.add(new Cell(13, y, 0));
        for (int y = 65; y <= 86; y++) scaffolds.add(new Cell(31, y, 0));
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of());
        b.add("b0", new Cell(15, 89, 0), Map.of());
        b.add("b1", new Cell(33, 65, 0), Map.of());
        for (Cell c : scaffolds) {
            b.job.crew().board.expectScaffold(c, ReachWork.SCAFFOLD, "b0", 0);
            w.set(c, ReachWork.SCAFFOLD);
        }
        b.start();
        b.run(6_000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        for (Cell c : scaffolds) assertEquals("minecraft:air", w.state(c), c.text());
        assertTrue(b.sim.body("b0").feet().y() < 70, "b0 at " + b.sim.body("b0").feet().text());
        assertTrue(b.sim.body("b0").vitals().health() >= 20, "and climbed down");
    }

    /** The same of who goes down there for a supply box, and has it on his back before he looks for a way on (live tower, January 1). */
    @Test
    void theColumnDownFromTheBoxSomebodyGoesForStays() {
        SimWorld w = field(70);
        Map<Cell, String> cells = ends();
        for (int x = 14; x <= 50; x++) for (int z = -4; z <= 4; z++) for (int y = 65; y <= (x <= 40 ? 88 : 85); y++) cells.put(new Cell(x, y, z), STONE);
        cells.forEach(w::set);
        Cell box = new Cell(47, 86, 3);
        cells.put(box, "minecraft:air");
        w.putContainer(box, "minecraft:shulker_box[facing=up]", Map.of(STONE, 64));
        List<Cell> scaffolds = new ArrayList<>();
        for (int y = 65; y <= 89; y++) scaffolds.add(new Cell(13, y, 0));
        for (int y = 65; y <= 86; y++) scaffolds.add(new Cell(51, y, 0));
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of(box));
        b.rig.ledger.scope(c -> true);
        b.rig.ledger.addContainer(box);
        b.add("b0", new Cell(15, 89, 0), Map.of());
        b.add("b1", new Cell(53, 65, -8), Map.of("minecraft:stone_sword", 36)); // his bag is full
        b.job.crew().board.restoreScaffold(box, "minecraft:shulker_box[facing=up]", "b0");
        for (Cell c : scaffolds) {
            b.job.crew().board.expectScaffold(c, ReachWork.SCAFFOLD, "b0", 0);
            w.set(c, ReachWork.SCAFFOLD);
        }
        b.job.crew().ledger().stock().observe(box, Map.of(STONE, 64), 0, "b0");
        b.start();
        b.run(j -> b.sim.body("b0").feet().x() > 42, 400);
        assertEquals(86, b.sim.body("b0").feet().y(), "he is on the terrace");
        assertTrue(w.state(new Cell(51, 65, 0)).startsWith("minecraft:scaffolding"), "the way on stands");
        b.run(3_000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        for (Cell c : scaffolds) assertEquals("minecraft:air", w.state(c), c.text());
        assertTrue(!w.state(box).contains("shulker"), "the box came along");
        assertTrue(b.sim.body("b0").feet().y() < 70, "b0 at " + b.sim.body("b0").feet().text());
    }

    /** With a dozen blocks to go the tower's other bots stood by while 12,000 scaffolds waited to come down (live, December 31). */
    @Test
    void whoHasNothingToBuildTakesOutWhatIsInNobodysWay() {
        SimWorld w = field(70);
        Map<Cell, String> cells = ends();
        Cell block = new Cell(45, 65, 0);
        List<Cell> left = new ArrayList<>();
        for (int x = -15; x <= -13; x++) for (int z = -1; z <= 1; z++) left.add(new Cell(x, 65, z));
        left.forEach(c -> cells.put(c, "minecraft:air"));
        w.set(new Cell(-45, 65, 0), STONE);
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of());
        b.add("b0", new Cell(-40, 65, 10), Map.of(STONE, 4));
        b.add("b1", new Cell(0, 65, 0), Map.of());
        b.start();
        b.run(j -> "structure".equals(j.snapshot().get("phase")), 200);
        left.forEach(c -> w.set(c, "minecraft:dirt"));
        b.run(j -> STONE.equals(w.state(block)), 2000);
        assertEquals(STONE, w.state(block), String.valueOf(b.job.snapshot()));
        assertTrue(left.stream().anyMatch(c -> "minecraft:air".equals(w.state(c))), "in the meantime");
    }

    /**
     * More blocks were left than there were bots, so that none took down scaffolds; but they were in the hands of a few or had no stand, and the
     * others stood by: of the tower's last 5,000 scaffolds none came down in half an hour (live, January 1).
     */
    @Test
    void whoGetsToNoneOfTheLastBlocksTakesOutWhatIsInNobodysWay() {
        SimWorld w = field(70);
        Map<Cell, String> cells = ends();
        List<Cell> left = new ArrayList<>(), blocks = new ArrayList<>();
        for (int x = -15; x <= -13; x++) for (int z = -1; z <= 1; z++) left.add(new Cell(x, 65, z));
        left.forEach(c -> cells.put(c, "minecraft:air"));
        for (int i = 0; i < 6; i++) blocks.add(new Cell(i % 2 == 0 ? 40 : -40, 65, 50 - 20 * i));
        blocks.forEach(c -> cells.put(c, STONE));
        w.set(new Cell(-45, 65, 0), STONE);
        w.set(new Cell(45, 65, 0), STONE);
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of());
        b.add("b0", new Cell(-40, 65, 55), Map.of(STONE, 8));
        b.add("b1", new Cell(0, 65, 0), Map.of()); // the other one has all there is
        b.start();
        b.run(j -> "structure".equals(j.snapshot().get("phase")), 200);
        left.forEach(c -> w.set(c, "minecraft:dirt"));
        b.run(j -> blocks.stream().filter(c -> STONE.equals(w.state(c))).count() >= 4, 4000);
        assertTrue(blocks.stream().anyMatch(c -> !STONE.equals(w.state(c))), "there is still to build");
        assertTrue(left.stream().anyMatch(c -> "minecraft:air".equals(w.state(c))), String.valueOf(b.job.snapshot()));
    }

    /**
     * 70 candles and snow layers that wait for the last block, and 40 more cells, were too many for any scaffold to come down, and the ways to all
     * 230 boxes held half of them: of the tower's last 5,100 none came down for an hour (live, January 1).
     */
    @Test
    void whatWaitsForTheLastBlockAndBoxesNobodyNeedsKeepNoScaffoldStanding() {
        SimWorld w = field(70);
        Map<Cell, String> cells = ends();
        for (int i = 0; i < 120; i++) cells.put(new Cell(-30 + i % 12 * 2, 65, 20 + i / 12 * 2), "minecraft:red_candle[candles=2,lit=false,waterlogged=false]");
        Cell shelf = new Cell(20, 74, -30), last = new Cell(45, 65, 0);
        cells.put(shelf, STONE);
        cells.forEach((c, state) -> { if (!c.equals(last)) w.set(c, state.replace("candles=2", "candles=1")); });
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of());
        b.add("b0", new Cell(-60, 65, 0), Map.of());
        b.start();
        b.run(j -> "structure".equals(j.snapshot().get("phase")), 200);
        Crew crew = b.job.crew();
        List<Cell> tower = new ArrayList<>();
        for (int y = 65; y <= 74; y++) tower.add(new Cell(21, y, -30));
        for (Cell c : tower) {
            crew.board.expectScaffold(c, ReachWork.SCAFFOLD, "b0", b.sim.tick());
            w.set(c, ReachWork.SCAFFOLD);
        }
        w.set(new Cell(20, 75, -30), "minecraft:chest[facing=north,type=single,waterlogged=false]");
        crew.ledger().addContainer(new Cell(20, 75, -30));
        crew.ledger().stock().observe(new Cell(20, 75, -30), Map.of("minecraft:dirt", 5), b.sim.tick(), "b0"); // up there, and only the tower leads to it
        Set<Cell> left = new java.util.HashSet<>(crew.whole().tends().stream().map(t -> t.cell()).toList());
        left.add(last);
        assertEquals(121, left.size());
        assertFalse(new LastWays(crew).spare(left, Set.of(), b.sim.tick()).isEmpty());
        crew.ledger().stock().observe(new Cell(20, 75, -30), Map.of(STONE, 5), b.sim.tick(), "b0");
        assertTrue(new LastWays(crew).spare(left, Set.of(), b.sim.tick()).isEmpty(), "the last block is in that one");
    }

    /**
     * All scaffolds of the tower hung together in a few large structures, and one way up a structure kept all of it: 4,900 for its last 80 cells
     * (live, January 1). Of a structure only the way stays, with what it hangs from.
     */
    @Test
    void ofAStructureOnlyTheWayUpStays() {
        SimWorld w = field(70);
        Map<Cell, String> cells = ends();
        Cell last = new Cell(20, 85, -30);
        for (int x = 14; x <= 20; x++) cells.put(new Cell(x, 84, -30), STONE);
        cells.forEach(w::set);
        cells.put(last, STONE);
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of());
        b.add("b0", new Cell(-60, 65, 0), Map.of(STONE, 1));
        b.start();
        b.run(j -> "structure".equals(j.snapshot().get("phase")), 200);
        Crew crew = b.job.crew();
        List<Cell> up = new ArrayList<>(), rest = new ArrayList<>();
        for (int y = 65; y <= 84; y++) up.add(new Cell(21, y, -30));
        for (int x = 22; x <= 40; x++) rest.add(new Cell(x, 70, -30)); // from one column to the next
        for (int x : new int[] {28, 34, 40}) for (int y = 65; y <= 74; y++) if (y != 70) rest.add(new Cell(x, y, -30));
        for (List<Cell> part : List.of(up, rest)) for (Cell c : part) {
            crew.board.expectScaffold(c, ReachWork.SCAFFOLD, "b0", b.sim.tick());
            w.set(c, ReachWork.SCAFFOLD);
        }
        List<Cell> spare = new LastWays(crew).spare(List.of(last), Set.of(), b.sim.tick());
        assertEquals(Set.of(new Cell(28, 65, -30), new Cell(34, 65, -30), new Cell(40, 65, -30)), Set.copyOf(spare));
        // whoever works on top of one of them keeps that one
        assertEquals(Set.of(new Cell(28, 65, -30), new Cell(34, 65, -30)), Set.copyOf(new LastWays(crew).spare(List.of(last), Set.of(new Cell(40, 74, -30)), b.sim.tick())));
    }

    /** Taken out, a stair with water in it leaves the water behind, which runs down over the work (live base, January 1). */
    @Test
    void aBlockWithWaterInItIsNotTakenOutToGetAtAnother() {
        SimWorld w = field(70);
        Map<Cell, String> cells = ends();
        Cell dry = new Cell(0, 65, 0), wet = new Cell(4, 65, 0);
        for (Cell c : List.of(dry, wet)) cells.put(c, "minecraft:cobblestone_stairs[facing=south,half=bottom,shape=straight,waterlogged=" + c.equals(wet) + "]");
        cells.forEach(w::set);
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of());
        b.add("b0", new Cell(2, 65, 3), Map.of("minecraft:iron_pickaxe", 1));
        b.start();
        Crew crew = b.job.crew();
        assertTrue(crew.openings.removable(dry));
        assertFalse(crew.openings.removable(wet));
    }

    /** At the end of every leg of a far walk a body came to rest in the middle of a cell, thirteen ticks of sixty (the live base in the simulator, January 1). */
    @Test
    void theEndOfALegIsPassedWithoutAStop() {
        SimWorld w = field(70);
        Map<Cell, String> cells = ends();
        Cell block = new Cell(45, 65, 0);
        w.set(new Cell(-45, 65, 0), STONE);
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of());
        b.add("b0", new Cell(-40, 65, 3), Map.of(STONE, 4));
        b.start();
        b.run(j -> "structure".equals(j.snapshot().get("phase")), 200);
        long from = b.sim.tick();
        b.run(j -> STONE.equals(w.state(block)), 2000);
        long took = b.sim.tick() - from;
        assertEquals(STONE, w.state(block), String.valueOf(b.job.snapshot()));
        assertTrue(took < 350, "82 steps in " + took + " ticks");
    }

    /** With no storey left with much to do 850 details and panes under the tower's roof still waited for its last blocks (live, December 31). */
    @Test
    void underAFinishedRoofNothingWaits() {
        SimWorld w = field(70);
        Map<Cell, String> cells = ends();
        for (int x = 0; x < 40; x++) for (int z = 0; z < 40; z++) for (int y = 80; y < 84; y++) cells.put(new Cell(x, y, z), STONE);
        cells.forEach((c, state) -> { if (c.y() != 83 || c.x() + c.z() > 5) w.set(c, state); });
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of());
        b.add("b0", new Cell(20, 84, 35), Map.of(STONE, 64));
        b.start();
        b.run(j -> "structure".equals(j.snapshot().get("phase")), 200);
        assertEquals(Integer.MAX_VALUE, b.job.crew().supplies.finished());
    }

    /**
     * 141 doors of the tower waited for its last 700 blocks, single ones all over it, and the bots climbed past them for an hour (live, December 31). An
     * iron door nobody opens by hand still goes in last.
     */
    @Test
    void underAFinishedRoofTheDoorsDoNotWait() {
        SimWorld w = field(70);
        Map<Cell, String> cells = ends();
        for (int x = 0; x < 40; x++) for (int z = 0; z < 40; z++) for (int y = 80; y < 84; y++) cells.put(new Cell(x, y, z), STONE);
        Cell oak = new Cell(-30, 65, 5), iron = new Cell(-28, 65, 5);
        for (Cell c : List.of(oak, iron)) for (int up = 0; up < 2; up++) {
            cells.put(c.offset(0, up, 0), "minecraft:" + (c == oak ? "oak" : "iron") + "_door[facing=north,half=" + (up == 0 ? "lower" : "upper") + ",hinge=left,open=false,powered=false]");
        }
        cells.forEach((c, state) -> { if ((c.y() != 83 || c.x() + c.z() > 5) && !state.contains("door")) w.set(c, state); });
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of());
        b.add("b0", new Cell(20, 84, 35), Map.of(STONE, 64, "minecraft:oak_door", 1, "minecraft:iron_door", 1));
        b.start();
        b.run(j -> "structure".equals(j.snapshot().get("phase")), 200);
        var plan = b.job.crew().work(b.sim.tick()).plan();
        assertEquals(com.vulpine.mcb.core.build.order.PlaceStatus.READY, plan.place(oak).status());
        assertEquals(com.vulpine.mcb.core.build.order.PlaceStatus.DOOR_HELD, plan.place(iron).status());
    }

    /** Laid first the inner pane shuts the outer one out for good. */
    @Test
    void theOuterGlassOfAFrontGoesInFirst() {
        SimWorld w = field(70);
        Map<Cell, String> cells = ends();
        Cell inner = new Cell(-39, 66, 5), outer = new Cell(-39, 66, 6);
        for (int x = -42; x <= -36; x++) for (int z = 5; z <= 6; z++) cells.put(new Cell(x, 65, z), STONE);
        cells.forEach(w::set);
        cells.put(inner.offset(0, -1, -7), STONE); // the other side of the building
        cells.put(inner.offset(0, 0, -7), STONE);
        cells.forEach(w::set);
        cells.put(inner, "minecraft:black_stained_glass");
        cells.put(outer, "minecraft:cyan_stained_glass");
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of());
        b.add("b0", new Cell(-39, 65, 2), Map.of("minecraft:black_stained_glass", 1, "minecraft:cyan_stained_glass", 1));
        b.start();
        b.run(j -> !"minecraft:air".equals(w.state(inner)), 2000);
        assertEquals("minecraft:cyan_stained_glass", w.state(outer), String.valueOf(b.job.snapshot()));
    }

    /** Grass turns to dirt under a block: after a restart nobody remembers that it was right once. */
    @Test
    void dirtUnderABlockIsRightWhereGrassIsDrawn() {
        SimWorld w = field(20);
        Map<Cell, String> cells = new LinkedHashMap<>();
        Cell ground = new Cell(0, 65, 0), open = new Cell(3, 65, 0);
        cells.put(ground, "minecraft:grass_block[snowy=false]");
        cells.put(ground.offset(0, 1, 0), STONE);
        cells.put(open, "minecraft:grass_block[snowy=false]");
        w.set(ground, "minecraft:dirt");
        w.set(ground.offset(0, 1, 0), STONE);
        w.set(open, "minecraft:dirt");
        BuildBoard board = job(w, cells).crew().board;
        assertEquals(com.vulpine.mcb.core.build.rules.Verdict.OK, board.verdict(ground));
        assertEquals(com.vulpine.mcb.core.build.rules.Verdict.BREAK, board.verdict(open));
        w.set(open.offset(0, 1, 0), STONE);
        board.onChange(open.offset(0, 1, 0), "minecraft:air", STONE);
        assertEquals(com.vulpine.mcb.core.build.rules.Verdict.OK, board.verdict(open), "as soon as it is covered");
    }

    /** Live tower, December 30: ten bags full of concrete and not one scaffold in them, with 1,551 in the boxes. */
    @Test
    void aLoadLeavesRoomForWhatABodyClimbsBy() {
        SimWorld w = field(60);
        Map<Cell, String> cells = new LinkedHashMap<>();
        for (int x = -40; x < 40; x++) for (int z = -20; z < 20; z++) cells.put(new Cell(x, 65, z), STONE);
        Cell stones = new Cell(-44, 65, 0), ropes = new Cell(-44, 65, 4);
        w.putContainer(stones, "minecraft:chest", Map.of(STONE, 27 * 64));
        w.putContainer(ropes, "minecraft:chest", Map.of(STONE, 20 * 64, ScaffoldPlans.ITEM, 7 * 64));
        SimBuild b = new SimBuild(w, BuildRig.template(cells), BuildOptions.defaults(), List.of(stones, ropes));
        b.add("a", new Cell(-46, 65, 2), Map.of("minecraft:iron_pickaxe", 1));
        for (Cell c : List.of(stones, ropes)) b.rig.ledger.observe(c, w.container(c).orElseThrow().contents(), 0, "a"); // boxes it set down itself
        b.start().run(j -> b.sim.body("a").inventory().count(STONE) > 20 * 64, 2_000);
        assertTrue(b.sim.body("a").inventory().count(STONE) > 20 * 64, "a full bag " + b.sim.body("a").inventory().counts());
        b.run(j -> j.board().verdict(new Cell(-40, 65, 0)) == com.vulpine.mcb.core.build.rules.Verdict.OK, 2_000);
        assertEquals(128, b.sim.body("a").inventory().count(ScaffoldPlans.ITEM), "and its share of the scaffolding");
    }
}
