package com.vulpine.mcb.core.build;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.build.Assignment.Want;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Who is to hand part of what it carries to a body with nothing to place: the rule measures when the job ends, with the
 * giver's queue against the receiver's walk, the hand-off and its share of the cells.
 */
class SharesTest {
    private static final String PLANK = "plank", POT = "pot";
    /** What a cell costs a body that lays them one after another (the live tail ran at about 27, a good run at 15). */
    private static final double SLOW = 27, QUICK = 15;
    private static final Map<String, Cell> AT = Map.of("a", new Cell(12, 65, 4), "b", new Cell(2, 65, 6), "c", new Cell(22, 65, 6));

    private static List<Want> wall(int n) {
        List<Want> out = new ArrayList<>();
        for (int x = 0; x < n; x++) out.add(new Want(new Cell(x, 65, 0), Map.of(PLANK, 1)));
        return out;
    }

    private static Map<String, Map<String, Integer>> purses(int a, int b, int c) {
        Map<String, Map<String, Integer>> out = new LinkedHashMap<>();
        out.put("a", a == 0 ? Map.of() : Map.of(PLANK, a));
        out.put("b", b == 0 ? Map.of() : Map.of(PLANK, b));
        out.put("c", c == 0 ? Map.of() : Map.of(PLANK, c));
        return out;
    }

    private static Assignment assign(List<Want> wants, Map<String, Map<String, Integer>> purses) {
        return Assignment.of(wants, purses, cell -> null, Map.of(), false);
    }

    private static Shares.Plan plan(String self, Assignment a, double per) {
        return Shares.plan(self, a, AT, Map.of(), per, items -> true);
    }

    /** The live tail: one body carries 39 cells and two stand by. Each is to take a third, and so the job ends sooner. */
    @Test
    void twoIdleBodiesTakeAThirdOfACarriersLongQueueEach() {
        Assignment a = assign(wall(39), purses(39, 0, 0));
        Shares.Plan b = plan("b", a, SLOW);
        Shares.Plan c = plan("c", a, SLOW);
        assertNotNull(b, "the idle body took no share of 39 cells carried by one");
        assertNotNull(c);
        assertEquals("a", b.giver());
        assertEquals(13, b.cells());
        assertEquals(Map.of(PLANK, 13), b.items());
        assertEquals(13, c.cells());
        assertTrue(b.gain() > Shares.HANDOFF_TICKS, "the plan says it saves only " + b.gain());
    }

    @Test
    void theCellsGivenAreTheOnesNearestTheReceiver() {
        Assignment a = assign(wall(39), purses(39, 0, 0));
        Shares.Plan b = plan("b", a, SLOW);
        Shares.Plan c = plan("c", a, SLOW);
        assertTrue(b.wants().stream().allMatch(w -> w.cell().x() < 13), "b is at x=2: " + b.wants());
        assertTrue(c.wants().stream().allMatch(w -> w.cell().x() >= 14 && w.cell().x() <= 30), "c is at x=22: " + c.wants());
    }

    /** A short queue ends sooner than the walk and the hand-off take. */
    @Test
    void aShortQueueIsKept() {
        assertNull(plan("b", assign(wall(6), purses(6, 0, 0)), QUICK));
        assertNull(plan("c", assign(wall(6), purses(6, 0, 0)), QUICK));
    }

    @Test
    void aSlowCarrierIsShareFromSoonerThanAQuickOne() {
        Assignment a = assign(wall(24), purses(24, 0, 0));
        assertNull(plan("b", a, QUICK));
        assertNotNull(plan("b", a, SLOW));
    }

    /** The cells that wait for later (details while structure is left) are nobody's to place now, and their items stay. */
    @Test
    void whatWaitsForLaterIsNotSharedOrCounted() {
        List<Want> wants = new ArrayList<>(wall(39));
        for (int x = 0; x < 30; x++) wants.add(new Want(new Cell(x, 66, 0), Map.of(POT, 1), true));
        Map<String, Map<String, Integer>> purses = new LinkedHashMap<>();
        purses.put("a", Map.of(PLANK, 39, POT, 30));
        purses.put("b", Map.of());
        purses.put("c", Map.of());
        Shares.Plan b = plan("b", assign(wants, purses), SLOW);
        assertNotNull(b);
        assertEquals(Map.of(PLANK, 13), b.items(), "the pots wait; the planks are what can go in");
    }

    @Test
    void bodiesWithEvenQueuesShareNothing() {
        Assignment a = assign(wall(39), purses(13, 13, 13));
        assertNull(plan("a", a, SLOW));
        assertNull(plan("b", a, SLOW));
        assertNull(plan("c", a, SLOW));
    }

    /** A body with work of its own takes only what lifts it to the level, and one already near it takes nothing. */
    @Test
    void aBodyWithSomeWorkOfItsOwnTakesOnlyWhatLevelsItUp() {
        Assignment a = assign(wall(44), purses(30, 14, 0));
        Shares.Plan c = plan("c", a, SLOW);
        assertNotNull(c);
        assertEquals(15, c.cells(), "30 and 0 level at 15");
        assertNull(plan("b", a, SLOW), "b, at 14 of the 15 the level is, takes nothing");
    }

    /** The ticks a hand-off to {@code self} costs the carrier: the receiver's walk to it and the hand-off. */
    private static double handOffCost(String self, String giver) {
        return Math.sqrt(AT.get(self).distanceSquared(AT.get(giver))) / Scout.WALK_BLOCKS_PER_TICK + Shares.HANDOFF_TICKS;
    }

    /**
     * Live 3-bot house-large, tick 2316: {@code job_share cells 1, gain 234}. The body was one cell below the level the three
     * queues make, and the third body, with nothing, was far below it: the plan was credited with the cells that other
     * body will take. One cell saves the carrier a pace; the hand-off costs it a walk and a hundred ticks.
     */
    @Test
    void aOneCellShareThatSavesLessThanItsHandOffCostsIsNotPosted() {
        Assignment a = assign(wall(93), purses(63, 30, 0));
        assertEquals(63, a.queue("a"));
        assertEquals(30, a.queue("b"));
        assertEquals(0, a.queue("c"));
        assertNull(plan("b", a, SLOW), "b is a cell short of the level: that cell does not pay for a hand-off");
        Shares.Plan c = plan("c", a, SLOW);
        assertNotNull(c, "the body with nothing still takes its share");
        assertTrue(c.cells() > 20, "c takes " + c.cells());
    }

    /** What a plan says it gains is what its own cells save, net of its own hand-off: not what the others' shares save. */
    @Test
    void aPlansGainIsWhatItsOwnHandOffSaves() {
        Assignment a = assign(wall(39), purses(39, 0, 0));
        Shares.Plan b = plan("b", a, SLOW);
        assertEquals(13, b.cells());
        assertEquals(Math.round(13 * SLOW - handOffCost("b", "a")), b.gain());
        assertTrue(b.gain() >= Shares.HANDOFF_TICKS);
    }

    /**
     * A body that already holds the blocks of a cell (beyond what its own cells use) needs no throw for it: it does the cell
     * as any idle body does another's, with what it carries. Nothing is thrown for what it holds.
     */
    @Test
    void nothingIsThrownForCellsTheReceiverHoldsTheItemsOf() {
        Assignment a = assign(wall(39), purses(39, 41, 0));
        assertEquals(39, a.queue("a"));
        assertEquals(0, a.queue("b"));
        assertNull(plan("b", a, SLOW), "b holds the planks of every cell: they move without a hand-off");
        assertNotNull(plan("c", a, SLOW), "c holds nothing: it takes its share");
    }

    @Test
    void onlyWhatTheReceiverLacksIsThrown() {
        Assignment a = assign(wall(39), purses(39, 5, 0));
        Shares.Plan b = plan("b", a, SLOW);
        assertNotNull(b);
        // two bodies level at 19 (14 thrown, 5 of b's own planks); the three level at 13, of which only 8 would be thrown:
        // that hand-off saves 8 paces and costs a walk and a hand-off, which is below what a hand-off must save
        assertEquals(14, b.cells(), "19 to level, 5 of them b's own planks");
        assertEquals(Map.of(PLANK, 14), b.items());
        assertEquals(14, b.wants().size());
        assertTrue(b.gain() >= Shares.HANDOFF_TICKS);
    }

    /** A body that carries nothing for cells that can go in now has nothing to hand over. */
    @Test
    void aGiverThatOnlyFetchesHasNothingToGive() {
        Assignment a = Assignment.of(wall(39), purses(0, 0, 0), cell -> "a", Map.of(PLANK, 39), false);
        assertEquals(39, a.queue("a"));
        assertNull(plan("b", a, SLOW));
    }

    @Test
    void theShareIsCutToWhatTheReceiverCanCarry() {
        Assignment a = assign(wall(39), purses(39, 0, 0));
        Shares.Plan small = Shares.plan("b", a, AT, Map.of(), SLOW, items -> items.getOrDefault(PLANK, 0) <= 12);
        assertNotNull(small);
        assertEquals(12, small.cells());
        assertNull(Shares.plan("b", a, AT, Map.of(), SLOW, items -> items.getOrDefault(PLANK, 0) <= 9),
            "nine cells save less than a hand-off must: they are not worth the walk");
        assertNull(Shares.plan("b", a, AT, Map.of(), SLOW, items -> items.isEmpty()));
    }

    /** What is on its way to a body counts as the body's: the next one to ask takes its own share, not the same cells. */
    @Test
    void aHandOffUnderWayIsCountedForBothSides() {
        Assignment a = assign(wall(39), purses(39, 0, 0));
        Shares.Plan b = plan("b", a, SLOW);
        Map<String, Integer> pending = Map.of("a", -b.cells(), "b", b.cells());
        Shares.Plan c = Shares.plan("c", a, AT, pending, SLOW, items -> true);
        assertNotNull(c);
        assertEquals(13, c.cells());
        assertNull(Shares.plan("b", a, AT, pending, SLOW, items -> true), "b has its share coming");
    }

    /**
     * A queue of cells far apart costs a walk to each, which the first cells a body placed (close together) did not show:
     * the pace a queue is judged by is at least what its own cells say. Cells in reach of each other cost no walk.
     */
    @Test
    void aScatteredQueueIsPacedByItsWalksNotByTheCellsAlreadyPlaced() {
        List<Cell> posts = new ArrayList<>();
        for (int x = 0; x < 7; x++) for (int z = 0; z < 7; z++) posts.add(new Cell(x * 8, 65, z * 8));
        Cell at = new Cell(24, 65, 28);
        assertTrue(Shares.pace(15, at, posts) > 30, "cells eight blocks apart: " + Shares.pace(15, at, posts));
        List<Cell> row = wall(40).stream().map(Want::cell).toList();
        assertEquals(15, Shares.pace(15, new Cell(0, 65, 1), row), "cells in reach of each other add no walk");
        assertEquals(15, Shares.pace(15, at, List.of()));
        assertEquals(40, Shares.pace(40, new Cell(0, 65, 1), row), "what the body measured stands when it is slower");
    }

    /**
     * What is on its way counts for a side only until it shows in that side's bag: the throw takes the cells out of the
     * carrier's queue and the pickup puts them into the receiver's; counted on after that, the same cells are counted
     * twice and a third body is told the receiver has twice what it has.
     */
    @Test
    void aHandOffIsCountedForASideOnlyUntilItShowsInItsBag() {
        assertEquals(Map.of("a", -13, "b", 13), Shares.pending(List.of(new Shares.Flight("a", "b", 13, true, true))));
        assertEquals(Map.of("b", 13), Shares.pending(List.of(new Shares.Flight("a", "b", 13, false, true))),
            "thrown: a's queue has dropped already, b's has not grown yet");
        assertEquals(Map.of(), Shares.pending(List.of(new Shares.Flight("a", "b", 13, false, false))),
            "picked up: both queues say it");
        assertEquals(Map.of("a", -13, "b", 13, "c", 4),
            Shares.pending(List.of(new Shares.Flight("a", "b", 13, true, true), new Shares.Flight("b", "c", 4, false, true))));
    }

    /**
     * Applied over and over, the rule moves cells only toward the body with fewer, and stops: no body hands back what it
     * took, and the longest queue shrinks at each hand-off.
     */
    @Test
    void repeatedDecisionsSettleWithoutPingPong() {
        int[] held = {39, 0, 0};
        String[] ids = {"a", "b", "c"};
        List<String> moves = new ArrayList<>();
        int longest = 39;
        for (int round = 0; round < 12; round++) {
            boolean moved = false;
            for (int i = 0; i < 3; i++) {
                Assignment a = assign(wall(39), purses(held[0], held[1], held[2]));
                Shares.Plan p = plan(ids[i], a, SLOW);
                if (p == null) continue;
                int from = List.of(ids).indexOf(p.giver());
                assertTrue(held[from] > held[i] + p.cells() - 1, ids[i] + " took from " + p.giver() + " at " + List.of(held[0], held[1], held[2]));
                held[from] -= p.cells();
                held[i] += p.cells();
                moves.add(p.giver() + ">" + ids[i] + ":" + p.cells());
                int now = Math.max(held[0], Math.max(held[1], held[2]));
                assertTrue(now < longest, "the longest queue did not shrink: " + moves);
                longest = now;
                moved = true;
            }
            if (!moved) break;
            assertTrue(round < 11, "never settled: " + moves);
        }
        assertEquals(39, held[0] + held[1] + held[2]);
        assertTrue(Math.max(held[0], Math.max(held[1], held[2])) <= 13 + 1, "left uneven: " + List.of(held[0], held[1], held[2]) + " " + moves);
        Assignment settled = assign(wall(39), purses(held[0], held[1], held[2]));
        for (String id : ids) assertNull(plan(id, settled, SLOW), id + " would still take from the others");
    }

    /** On the tower a bot with a full bag read it once for every block it did not take: a fifth of all the crew thought (December 30). */
    @Test
    void whatFitsIsFoundInAFewLooks() {
        java.util.List<Assignment.Want> wants = new java.util.ArrayList<>();
        for (int x = 0; x < 500; x++) wants.add(new Assignment.Want(new Cell(x, 65, 0), Map.of(PLANK, 1), false));
        for (int room : new int[] {0, 1, 37, 499, 500}) {
            int[] looks = {0};
            assertEquals(wants.subList(0, room), Shares.mostThatFit(wants, items -> {
                looks[0]++;
                return items.getOrDefault(PLANK, 0) <= room;
            }));
            assertTrue(looks[0] <= 10, "looks: " + looks[0]);
        }
    }
}
