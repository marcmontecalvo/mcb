package com.vulpine.mcb.core.consume;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.Inventory;
import com.vulpine.mcb.core.body.Pose;
import com.vulpine.mcb.core.body.ScriptedBody;
import com.vulpine.mcb.core.body.Vitals;
import com.vulpine.mcb.core.item.ItemFacts;
import com.vulpine.mcb.core.job.Task;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** A body on a long job eats what it carries, else gets food from a chest or a teammate, else says it has none. */
class ConsumablesTest {
    private static final String BREAD = "minecraft:bread";
    private final ItemFacts items = ItemFacts.vanilla();

    private static ScriptedBody body(String id, int food, Map<String, Integer> held) {
        return new ScriptedBody(id).vitals(new Vitals(20, 20, food, 0)).inventory(new Inventory(held, 30));
    }

    /** Settles each meal the way the game does: the food is eaten and the bar fills. */
    private static void eatsWhenAsked(ScriptedBody b) {
        b.onCall(call -> {
            if (!call.op().equals("eat")) return;
            b.inventory(new Inventory(Map.of(), 30));
            b.vitals(new Vitals(20, 20, 20, 5));
            call.handle().done("ate");
        });
    }

    private static long run(Consumables c, int ticks, long from) {
        long t = from;
        for (int i = 0; i < ticks; i++) c.tick(++t);
        return t;
    }

    @Test
    void aHungryBodyStopsAndEats() {
        ScriptedBody b = body("a", 8, Map.of(BREAD, 3));
        eatsWhenAsked(b);
        Consumables c = new Consumables(b, items, List.of());
        assertEquals(Consumables.State.BUSY, c.tick(1));
        run(c, 3, 1);
        assertEquals(1, b.calls().stream().filter(x -> x.op().equals("eat")).count());
        assertEquals(20, b.vitals().food());
        assertEquals(Consumables.State.FREE, c.tick(10));
    }

    @Test
    void aBodyThatIsNotHungryKeepsWorking() {
        ScriptedBody b = body("a", 19, Map.of(BREAD, 3));
        Consumables c = new Consumables(b, items, List.of());
        assertEquals(Consumables.State.FREE, c.tick(1));
        assertTrue(b.calls().isEmpty());
    }

    /** A chest that holds bread: a trip that puts it in the body's pack. */
    private static FoodSource chestWithBread(ScriptedBody b, int[] trips) {
        return (body, tick) -> {
            trips[0]++;
            return new Task() {
                public Status tick(long t) {
                    b.inventory(new Inventory(Map.of(BREAD, 4), 30));
                    return Status.DONE;
                }
                public String reason() { return ""; }
                public void cancel() {}
            };
        };
    }

    @Test
    void aHungryBodyWithNoFoodTakesSomeFromTheChest() {
        ScriptedBody b = body("a", 6, Map.of());
        eatsWhenAsked(b);
        int[] trips = {0};
        Consumables c = new Consumables(b, items, List.of(chestWithBread(b, trips)));
        run(c, 6, 0);
        assertEquals(1, trips[0]);
        assertEquals(20, b.vitals().food(), "it went to the chest, then ate what it took");
    }

    @Test
    void aHungryBodyWithNoFoodAndNoChestAsksATeammateWhoHasSome() {
        ScriptedBody hungry = body("a", 6, Map.of());
        eatsWhenAsked(hungry);
        hungry.pose(new Pose(0.5, 64, 0.5, 0, 0, true));
        ScriptedBody mate = body("b", 20, Map.of(BREAD, 6));
        mate.pose(new Pose(9.5, 64, 0.5, 0, 0, true));
        // The walk to the teammate ends at once; the teammate's toss lands in the hungry body's pack.
        hungry.onCall(call -> {
            if (call.op().equals("goTo")) call.handle().done("arrived");
            if (call.op().equals("eat")) {
                hungry.inventory(new Inventory(Map.of(), 30));
                hungry.vitals(new Vitals(20, 20, 20, 5));
                call.handle().done("ate");
            }
        });
        mate.onCall(call -> {
            if (!call.op().equals("drop")) return;
            @SuppressWarnings("unchecked") Map<String, Integer> given = (Map<String, Integer>) call.args().getFirst();
            hungry.inventory(new Inventory(given, 30));
            mate.inventory(new Inventory(Map.of(BREAD, 6 - given.get(BREAD)), 30));
            call.handle().done("threw");
        });
        Consumables c = new Consumables(hungry, items, List.of(new TeammateFood(items, () -> List.of(hungry, mate))));
        run(c, 12, 0);
        assertEquals(1, mate.calls().stream().filter(x -> x.op().equals("drop")).count(), "the teammate tossed some over");
        assertEquals(3, mate.inventory().count(BREAD), "and kept half for itself");
        assertEquals(20, hungry.vitals().food());
    }

    @Test
    void aTeammateWithNoFoodIsNotAsked() {
        ScriptedBody hungry = body("a", 6, Map.of());
        ScriptedBody mate = body("b", 20, Map.of("minecraft:cobblestone", 40));
        Consumables c = new Consumables(hungry, items, List.of(new TeammateFood(items, () -> List.of(hungry, mate))));
        run(c, 3, 0);
        assertTrue(hungry.calls().isEmpty() && mate.calls().isEmpty());
    }

    @Test
    void withNoFoodAnywhereTheBodyKeepsWorkingOnceThenEndsOnTheSecondMissNamingIt() {
        ScriptedBody b = body("a", 4, Map.of());
        int[] asked = {0};
        FoodSource nothing = (body, tick) -> { asked[0]++; return null; };
        Consumables c = new Consumables(b, items, List.of(nothing));
        assertEquals(Consumables.State.FREE, c.tick(1), "the first miss does not stop the work");
        assertEquals(Consumables.State.FREE, c.tick(2), "and it is not asked about again at once");
        assertEquals(1, asked[0]);
        Consumables.State last = Consumables.State.FREE;
        for (long t = 3; t < 600 && last == Consumables.State.FREE; t++) last = c.tick(t);
        assertEquals(Consumables.State.FAILED, last);
        assertEquals("no_food", c.reason());
        assertEquals(2, asked[0], "two misses, no more");
        assertEquals(Consumables.State.FAILED, c.tick(700), "and it stays ended");
        assertEquals(2, asked[0]);
    }

    @Test
    void foodFoundAfterAMissClearsIt() {
        ScriptedBody b = body("a", 4, Map.of());
        eatsWhenAsked(b);
        int[] asked = {0};
        FoodSource later = (body, tick) -> {
            if (asked[0]++ == 0) return null;
            b.inventory(new Inventory(Map.of(BREAD, 2), 30));
            return Consumables.done();
        };
        Consumables c = new Consumables(b, items, List.of(later));
        run(c, 400, 0);
        assertNotNull(c.reason());
        assertEquals("", c.reason());
        assertEquals(20, b.vitals().food());
        assertFalse(b.calls().isEmpty());
    }

    @Test
    void aMealThatFailsIsNotRepeatedAtOnce() {
        ScriptedBody b = body("a", 8, Map.of(BREAD, 3));
        b.onCall(call -> call.handle().fail("refused", "no"));
        Consumables c = new Consumables(b, items, List.of());
        run(c, 10, 0);
        assertEquals(1, b.calls().stream().filter(x -> x.op().equals("eat")).count());
        assertEquals("", c.reason());
    }

    @Test
    void cancellingStopsAMealAndATripAndDoneIsDone() {
        ScriptedBody b = body("a", 8, Map.of(BREAD, 3));
        Consumables c = new Consumables(b, items, List.of());
        c.tick(1);
        assertTrue(c.active());
        c.cancel();
        assertFalse(c.active());
        assertEquals(Task.Status.DONE, Consumables.done().tick(1));
        assertEquals("", Consumables.done().reason());
        Consumables.done().cancel();
    }

    @Test
    void aTripThatBringsNoFoodHomeCountsAsAMiss() {
        ScriptedBody b = body("a", 4, Map.of());
        Consumables c = new Consumables(b, items, List.of((body, tick) -> Consumables.done()));
        assertEquals(Consumables.State.BUSY, c.tick(1));
        assertEquals(Consumables.State.FREE, c.tick(2), "first miss");
        Consumables.State last = Consumables.State.FREE;
        for (long t = 3; t < 600 && last != Consumables.State.FAILED; t++) last = c.tick(t);
        assertEquals(Consumables.State.FAILED, last);
        assertEquals("no_food", c.reason());
    }

    @Test
    void aBodyNotAllowedToAskIsNeitherSentNorCountedMissed() {
        ScriptedBody b = body("a", 4, Map.of());
        int[] asked = {0};
        Consumables c = new Consumables(b, items, List.of((body, tick) -> { asked[0]++; return null; }));
        for (long t = 1; t < 500; t++) assertEquals(Consumables.State.FREE, c.tick(t, () -> false));
        assertEquals(0, asked[0]);
    }

    private ScriptedBody pair(ScriptedBody[] out) {
        ScriptedBody hungry = body("a", 6, Map.of());
        ScriptedBody mate = body("b", 20, Map.of(BREAD, 6));
        mate.pose(new Pose(9.5, 64, 0.5, 0, 0, true));
        hungry.pose(new Pose(0.5, 64, 0.5, 0, 0, true));
        out[0] = hungry;
        return mate;
    }

    private static int tickUntilDone(com.vulpine.mcb.core.job.Task t, int limit) {
        for (int i = 1; i <= limit; i++) if (t.tick(i) != Task.Status.RUNNING) return i;
        return -1;
    }

    @Test
    void aWalkToTheTeammateThatFailsEndsTheAsk() {
        ScriptedBody[] h = new ScriptedBody[1];
        ScriptedBody mate = pair(h);
        h[0].onCall(call -> call.handle().fail("no_path", "x"));
        Task ask = new TeammateFood(items, () -> List.of(h[0], mate)).bring(h[0], 0);
        assertTrue(tickUntilDone(ask, 5) > 0);
        assertEquals("no_path", ask.reason());
    }

    @Test
    void aTossNobodyPicksUpEndsTheAskAfterAWhile() {
        ScriptedBody[] h = new ScriptedBody[1];
        ScriptedBody mate = pair(h);
        h[0].onCall(call -> call.handle().done("arrived"));
        Task ask = new TeammateFood(items, () -> List.of(h[0], mate)).bring(h[0], 0);
        assertTrue(tickUntilDone(ask, 500) > 0);
        assertEquals("no_pickup", ask.reason());
    }

    @Test
    void aTeammateWhoRanOutOfFoodOnTheWayEndsTheAsk() {
        ScriptedBody[] h = new ScriptedBody[1];
        ScriptedBody mate = pair(h);
        h[0].onCall(call -> {
            mate.inventory(new Inventory(Map.of(), 30));
            call.handle().done("arrived");
        });
        Task ask = new TeammateFood(items, () -> List.of(h[0], mate)).bring(h[0], 0);
        assertTrue(tickUntilDone(ask, 5) > 0);
        assertEquals("teammate_out_of_food", ask.reason());
    }

    @Test
    void aBusyTeammateIsWaitedForAndACancelledAskEndsAtOnce() {
        ScriptedBody[] h = new ScriptedBody[1];
        ScriptedBody mate = pair(h);
        h[0].onCall(call -> call.handle().done("arrived"));
        mate.goTo(new com.vulpine.mcb.core.body.Goal.Near(new com.vulpine.mcb.core.world.Cell(0, 64, 0), 1, 1));
        Task ask = new TeammateFood(items, () -> List.of(h[0], mate)).bring(h[0], 0);
        for (int i = 1; i <= 4; i++) assertEquals(Task.Status.RUNNING, ask.tick(i));
        assertTrue(mate.calls().stream().noneMatch(x -> x.op().equals("drop")), "it waits while the teammate is busy");
        ask.cancel();
        assertEquals(Task.Status.FAILED, ask.tick(9));
        assertEquals("cancelled", ask.reason());
        ask.cancel();
    }

    @Test
    void noTeammateAtAllIsNoFoodSource() {
        ScriptedBody hungry = body("a", 6, Map.of());
        assertNull(new TeammateFood(items, () -> List.of(hungry)).bring(hungry, 0));
    }
}
