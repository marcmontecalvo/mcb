package com.vulpine.mcb.core.build;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.Pose;
import com.vulpine.mcb.core.reach.ReachFixtures;
import com.vulpine.mcb.core.reach.ShapeTable;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.MemoryWorld;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** The production {@link WorkReach} over the reach unit, on small in-memory worlds. */
class ReachWorkTest {
    static final String STONE = "minecraft:stone";
    static final Cell FEET = new Cell(1, 65, 0);

    final MemoryWorld world = new MemoryWorld();
    final ReachWork work;

    ReachWorkTest() {
        world.fill(Box.of(new Cell(-12, 64, -12), new Cell(16, 64, 16)), STONE);
        work = new ReachWork(world, ShapeTable.vanilla(), ReachFixtures.blocks());
    }

    static BuildTask place(Cell c, String state) {
        return new BuildTask(BuildTask.Kind.PLACE, c, state, "x", Map.of(), null, false, 0, true, false, false, false);
    }

    static BuildTask task(BuildTask.Kind kind, Cell c) {
        String state = kind == BuildTask.Kind.PLACE || kind == BuildTask.Kind.SCAFFOLD ? STONE : null;
        return new BuildTask(kind, c, state, null, Map.of(), null, false, 0, true, false, false, false);
    }

    /** A stone wall along x at z 2, three high. */
    void wall() {
        world.fill(Box.of(new Cell(0, 65, 2), new Cell(3, 67, 2)), STONE);
    }

    static boolean covers(WorkReach.Spots spots, Cell cell) {
        return spots.spots().stream().anyMatch(s -> s.covers().stream().anyMatch(t -> t.cell().equals(cell)));
    }

    @Test
    void wallCellFromTheFloorIsInReach() {
        wall();
        BuildTask t = place(new Cell(1, 66, 1), STONE); // against the wall's front face
        assertNull(work.check(FEET, t));
        assertTrue(covers(work.spots(FEET, List.of(t), Set.of()), t.cell()));
    }

    /** A body off the middle of its cell sees past other edges, and stands in the way of other cells. */
    @Test
    void aBodyIsJudgedFromWhereItStandsInItsCell() {
        world.set(new Cell(2, 65, 0), STONE);
        world.set(new Cell(2, 66, 0), STONE);
        BuildTask beside = task(BuildTask.Kind.PLACE, new Cell(0, 65, 0));
        assertNull(work.check(FEET, beside));
        assertNull(work.check(new Pose(1.5, 65, 0.5, 0, 0, true), beside));
        assertEquals("crowded", work.check(new Pose(1.1, 65, 0.5, 0, 0, true), beside), "its box overlaps the cell");
        BuildTask behind = task(BuildTask.Kind.BREAK, new Cell(3, 64, 1));
        assertNull(work.check(new Pose(1.7, 65, 0.95, 0, 0, true), behind), "past the pillar's edge");
        assertEquals("no_line_of_sight", work.check(new Pose(1.7, 65, 0.05, 0, 0, true), behind), "behind the pillar");
    }

    /** The walk stops at the nearest way out: the rest of the floor is not looked at. */
    @Test
    void aWayOutAsksNoFurtherThanTheNearest() {
        List<Cell> asked = new ArrayList<>();
        List<Cell> way = work.wayOut(FEET, Set.of(), c -> {
            asked.add(c);
            return c.x() >= 4;
        });
        assertEquals(new Cell(4, 65, 0), way.getLast());
        assertEquals(4, way.size());
        assertTrue(asked.size() <= 26, "the cells within three steps, the start twice: " + asked.size());
    }

    /** A way out by any fall the body survives: a plain walk drops three blocks at most. */
    @Test
    void aWayOutByADropTakesTheFallsTheBodySurvives() {
        world.fill(Box.of(new Cell(0, 69, -1), new Cell(2, 69, 1)), STONE);
        Cell high = new Cell(1, 70, 0);
        java.util.function.Predicate<Cell> ground = c -> c.y() <= 65;
        assertNull(work.wayOut(high, Map.of(), ground), "five down is more than a walk drops");
        assertNotNull(work.dropOut(high, Map.of(), ground, 20));
        assertNull(work.dropOut(high, Map.of(), ground, 7), "it would leave less than the health a fall must");
    }

    @Test
    void aBlockIsHarvestedWithWhatIsCarriedOrByHandWhenItNeedsNoTool() {
        assertTrue(work.harvests("minecraft:oak_planks", Set.of()));
        assertFalse(work.harvests(STONE, Set.of("minecraft:oak_planks")));
        assertTrue(work.harvests(STONE, Set.of("minecraft:wooden_pickaxe")));
    }

    @Test
    void cellSixUpIsOutOfReach() {
        world.fill(Box.of(new Cell(1, 65, 2), new Cell(1, 71, 2)), STONE);
        BuildTask t = place(new Cell(1, 71, 1), STONE);
        assertEquals("out_of_reach", work.check(FEET, t));
        WorkReach.Spots spots = work.spots(FEET, List.of(t), Set.of());
        assertTrue(spots.spots().isEmpty());
        assertTrue(spots.complete(), "the whole walkable floor was searched: nothing reaches it");
    }

    @Test
    void breakAndUseFollowTheirOwnRules() {
        wall();
        assertNull(work.check(FEET, task(BuildTask.Kind.BREAK, new Cell(1, 66, 2))));
        assertNull(work.check(FEET, task(BuildTask.Kind.USE, new Cell(1, 66, 2))));
        assertEquals("out_of_reach", work.check(new Cell(1, 65, -8), task(BuildTask.Kind.BREAK, new Cell(1, 66, 2))));
        assertNull(work.check(FEET, task(BuildTask.Kind.SCAFFOLD, new Cell(1, 66, 1))));
    }

    /**
     * A wall sign hangs on a bed foot since the reach unit treats it as a legacy solid block.
     */
    @Test
    void wallSignOnABedFootIsPlaceable() {
        world.set(new Cell(3, 65, 0), "minecraft:red_bed[facing=east,occupied=false,part=foot]");
        BuildTask sign = place(new Cell(3, 65, -1), "minecraft:oak_wall_sign[facing=north,waterlogged=false]");
        Cell stand = new Cell(3, 65, -3);
        assertNull(work.check(stand, sign));
        WorkReach.Spots spots = work.spots(stand, List.of(sign), Set.of());
        assertTrue(covers(spots, sign.cell()));
    }

    @Test
    void oneSpotCoversARowAndTheStartIsOffered() {
        wall();
        List<BuildTask> row = new ArrayList<>();
        for (int x = 0; x < 4; x++) row.add(place(new Cell(x, 66, 1), STONE));
        WorkReach.Spots spots = work.spots(FEET, row, Set.of());
        assertTrue(spots.complete());
        assertTrue(spots.spots().stream().anyMatch(s -> s.covers().size() == 4), "one stand reaches the whole row");
        for (WorkReach.Spot s : spots.spots()) assertTrue(s.walk() >= 0);
        assertTrue(spots.spots().stream().anyMatch(s -> s.stand().equals(FEET) && s.walk() == 0)
            || spots.spots().stream().allMatch(s -> s.walk() > 0));
    }

    @Test
    void spotsOfFarApartTasksNeedSeveralStands() {
        wall();
        world.fill(Box.of(new Cell(14, 65, 2), new Cell(16, 67, 2)), STONE);
        List<BuildTask> tasks = List.of(place(new Cell(1, 66, 1), STONE), place(new Cell(15, 66, 1), STONE));
        WorkReach.Spots spots = work.spots(FEET, tasks, Set.of());
        assertTrue(spots.complete());
        assertTrue(covers(spots, tasks.get(0).cell()) && covers(spots, tasks.get(1).cell()));
        assertTrue(spots.spots().stream().noneMatch(s -> s.covers().size() == 2));
    }

    @Test
    void searchStoppedAtItsLimitIsNotComplete() {
        wall();
        world.fill(Box.of(new Cell(14, 65, 2), new Cell(16, 67, 2)), STONE);
        ReachWork one = new ReachWork(world, ShapeTable.vanilla(), ReachFixtures.blocks(), 1);
        List<BuildTask> tasks = List.of(place(new Cell(1, 66, 1), STONE), place(new Cell(15, 66, 1), STONE));
        WorkReach.Spots spots = one.spots(FEET, tasks, Set.of());
        assertEquals(1, spots.spots().size());
        assertFalse(spots.complete(), "the other task may be reachable from a stand it did not get to");
    }

    @Test
    void standsTakenByOthersAreNotOffered() {
        wall();
        BuildTask t = place(new Cell(1, 66, 1), STONE);
        Set<Cell> taken = new HashSet<>();
        for (WorkReach.Spot s : work.spots(FEET, List.of(t), Set.of()).spots()) {
            taken.add(s.stand());
            taken.add(s.stand().offset(0, 1, 0));
        }
        WorkReach.Spots left = work.spots(new Cell(8, 65, 8), List.of(t), taken);
        assertTrue(left.spots().stream().noneMatch(s -> taken.contains(s.stand())));
    }

    @Test
    void aRowLaidFromItsOwnNewFacesCountsWhole() {
        // The cell next to the wall top has a face; each next one gets its face from the one before.
        wall();
        List<BuildTask> chain = List.of(place(new Cell(4, 66, 2), STONE), place(new Cell(5, 66, 2), STONE),
            place(new Cell(6, 66, 2), STONE));
        WorkReach.Spots spots = work.spots(FEET, chain, Set.of());
        assertTrue(spots.complete());
        assertTrue(spots.spots().stream().anyMatch(s -> s.covers().size() == 3));
    }

    @Test
    void workThatOnlyAnotherSpotsWorkMakesPossibleIsNotNamedAndTheSearchIsIncomplete() {
        // A floating row 11 long: no stand reaches all of it, so a later spot would lay its part on
        // faces the first spot has not made yet. Naming those cells would send a body to a spot where
        // nothing is doable; deferring them as no_stance would be wrong too, so the answer is incomplete.
        wall();
        List<BuildTask> chain = new ArrayList<>();
        for (int x = 4; x <= 15; x++) chain.add(place(new Cell(x, 66, 2), STONE));
        WorkReach.Spots spots = work.spots(FEET, chain, Set.of());
        assertFalse(spots.complete());
        for (WorkReach.Spot s : spots.spots()) {
            assertFalse(s.covers().isEmpty());
            BuildTask first = s.covers().getFirst();
            assertNull(work.check(s.stand(), first), "the first thing a spot names is doable now");
        }
    }

    /** The step placed from one spot is the way up to the next: until it stands, nobody walks to that one. */
    @Test
    void aSpotOnlyAnotherSpotsWorkMakesWalkableIsNotNamedAndTheSearchIsIncomplete() {
        world.fill(Box.of(new Cell(-2, 65, 2), new Cell(8, 66, 2)), STONE);
        List<BuildTask> tasks = List.of(place(new Cell(1, 65, 1), STONE), place(new Cell(4, 67, 2), STONE));
        WorkReach.Spots spots = work.spots(FEET, tasks, Set.of());
        assertTrue(covers(spots, new Cell(1, 65, 1)));
        assertTrue(spots.spots().stream().allMatch(s -> s.stand().y() == 65), spots.spots().toString());
        assertFalse(spots.complete());
    }

    /** The same of a stand that has no floor yet, in open country, where the walk to it is looked for from its own side. */
    @Test
    void aSpotOnAFloorStillToBePlacedIsNotNamed() {
        world.fill(Box.of(new Cell(-60, 64, -60), new Cell(60, 64, 60)), STONE);
        world.fill(Box.of(new Cell(-2, 65, 2), new Cell(8, 66, 2)), STONE);
        List<BuildTask> tasks = List.of(place(new Cell(1, 65, 1), STONE), place(new Cell(1, 67, 2), STONE));
        WorkReach.Spots spots = work.spots(FEET, tasks, Set.of());
        assertTrue(covers(spots, new Cell(1, 65, 1)));
        assertTrue(spots.spots().stream().allMatch(s -> s.stand().y() == 65), spots.spots().toString());
        assertFalse(spots.complete());
    }

    /** The third layer goes on the second layer's top, which no eye on the floor sees; only stands up there would do it. */
    @Test
    void workOnlyStandsNobodyCanWalkToReachLeavesACompleteEmptySearch() {
        world.fill(Box.of(new Cell(-2, 65, 2), new Cell(8, 66, 2)), STONE);
        List<BuildTask> layer = new ArrayList<>();
        for (int x = -2; x <= 8; x++) layer.add(place(new Cell(x, 67, 2), STONE));
        WorkReach.Spots spots = work.spots(FEET, layer, Set.of());
        assertTrue(spots.spots().isEmpty());
        assertTrue(spots.complete(), "everything walkable was searched: these cells need scaffolding");
    }

    /** A live world goes on past the site: the walk flood never sees the end of it, and the answer is still complete. */
    @Test
    void inOpenCountryWorkNobodyCanWalkToReachIsKnownToBeSo() {
        world.fill(Box.of(new Cell(-60, 64, -60), new Cell(60, 64, 60)), STONE);
        world.fill(Box.of(new Cell(-2, 65, 2), new Cell(8, 66, 2)), STONE);
        WorkReach.Spots spots = work.spots(FEET, List.of(place(new Cell(1, 67, 2), STONE)), Set.of());
        assertTrue(spots.spots().isEmpty());
        assertTrue(spots.complete());
    }

    @Test
    void refusalsCountWhyNoStandReachesACell() {
        world.fill(Box.of(new Cell(1, 65, 2), new Cell(1, 71, 2)), STONE);
        BuildTask t = place(new Cell(1, 71, 1), STONE);
        Map<String, Integer> why = work.refusals(FEET, t, Set.of());
        assertFalse(why.isEmpty());
        assertTrue(why.getOrDefault("unstandable", 0) > 0);
        assertTrue(why.values().stream().allMatch(n -> n > 0));
    }

    /** A one-wide corridor with a ceiling, x 0..6 at z 0. */
    void corridor() {
        world.fill(Box.of(new Cell(0, 65, -1), new Cell(8, 66, -1)), STONE);
        world.fill(Box.of(new Cell(0, 65, 1), new Cell(8, 66, 1)), STONE);
        world.fill(Box.of(new Cell(0, 67, -1), new Cell(8, 67, 1)), STONE);
        world.fill(Box.of(new Cell(-1, 65, 0), new Cell(-1, 66, 0)), STONE);
    }

    @Test
    void wayOutFollowsTheFloorToTheFirstCellThatQualifies() {
        corridor();
        List<Cell> way = work.wayOut(new Cell(0, 65, 0), Set.of(), c -> c.x() >= 5);
        assertNotNull(way);
        assertEquals(new Cell(0, 65, 0), way.getFirst());
        assertEquals(new Cell(5, 65, 0), way.getLast());
        assertEquals(6, way.size());
    }

    @Test
    void wayOutStartingOutIsJustTheStart() {
        assertEquals(List.of(FEET), work.wayOut(FEET, Set.of(), c -> true));
    }

    @Test
    void aBlockedCellClosesTheOnlyWay() {
        corridor();
        assertNull(work.wayOut(new Cell(0, 65, 0), Set.of(new Cell(3, 65, 0)), c -> c.x() >= 5));
    }

    @Test
    void wayOutClimbsUpAndDropsDown() {
        // a step up and a drop along the way: the path lists feet cells at their own heights
        world.set(new Cell(2, 65, 0), STONE);
        world.set(new Cell(3, 65, 0), STONE);
        world.set(new Cell(3, 66, 0), STONE);
        List<Cell> way = work.wayOut(new Cell(1, 65, 0), Set.of(), c -> c.x() >= 4 && c.z() == 0);
        assertNotNull(way);
        assertEquals(new Cell(1, 65, 0), way.getFirst());
        assertTrue(way.getLast().x() >= 4);
        for (int i = 1; i < way.size(); i++) {
            Cell a = way.get(i - 1), b = way.get(i);
            assertEquals(1, Math.abs(a.x() - b.x()) + Math.abs(a.z() - b.z()) + (a.x() == b.x() && a.z() == b.z() ? 1 : 0));
        }
    }

    @Test
    void wayOutAcrossScaffoldingGoesUpTheColumn() {
        // a one-block-wide scaffolding column is walked up, one step at a time
        for (int y = 65; y <= 68; y++) world.set(new Cell(5, y, 0), "minecraft:scaffolding[bottom=false,distance=0,waterlogged=false]");
        List<Cell> way = work.wayOut(new Cell(5, 65, 0), Set.of(), c -> c.y() >= 68);
        assertNotNull(way);
        assertEquals(new Cell(5, 68, 0), way.getLast());
        assertEquals(4, way.size());
    }

    /**
     * A shovel does nothing to a block clicked on from underneath. A garden path over a dug room was tried from in there, 106 times without
     * effect, and the whole base waited for it (the dome, simulator, December 30).
     */
    @Test
    void aPathIsNotMadeFromUnderneath() {
        Cell path = new Cell(1, 68, 1);
        world.set(path, "minecraft:dirt");
        world.set(new Cell(3, 67, 1), STONE);
        for (String tool : List.of("#shovel", "minecraft:iron_shovel", "minecraft:diamond_hoe")) {
            BuildTask t = new BuildTask(BuildTask.Kind.USE, path, null, tool, Map.of(), null, false, 0, true, false, false, false);
            assertEquals("no_line_of_sight", work.check(FEET, t), tool);
            assertNull(work.check(new Cell(3, 68, 1), t), tool);
        }
        assertNull(work.check(FEET, new BuildTask(BuildTask.Kind.USE, path, null, "minecraft:bone_meal", Map.of(), null, false, 0, true, false, false, false)));
    }
}
