package com.vulpine.mcb.core.job;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.Inventory;
import com.vulpine.mcb.core.body.Pose;
import com.vulpine.mcb.core.body.ScriptedBody;
import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.item.ItemFacts;
import com.vulpine.mcb.core.job.Rendezvous.Meet;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.Drop;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * A receiver whose bag is full when the stack it is owed lies at its feet makes room as a player does: it throws away a
 * stack the job has no use for and takes the owed one (run 20261218T232742729399Z: 36 slots full, the oak stairs lay
 * 0.36 blocks from its feet for 27 s, until both stops ended {@code no_pickup}).
 */
class TakeStopRoomTest {
    private static final String BREAD = "minecraft:bread", STICK = "minecraft:stick", SAPLING = "minecraft:oak_sapling",
        POPPY = "minecraft:poppy";
    private static final ItemFacts FACTS = ItemFacts.of(Map.of(), Map.of());

    private final List<Drop> ground = new ArrayList<>();
    private final Handoffs registry = new Handoffs();
    private final ScriptedBody giver = new ScriptedBody("t").inventory(new Inventory(Map.of(BREAD, 8), 30))
        .pose(new Pose(0.5, 64, 0.5, 0, 0, true));
    private final ScriptedBody receiver = new ScriptedBody("r").pose(new Pose(3.5, 64, 0.5, 0, 0, true));
    private final List<Map<String, Integer>> tossed = new ArrayList<>();
    private final List<Cell> tossedToward = new ArrayList<>();
    private final List<String> told = new ArrayList<>();
    private Map<String, Integer> junk = Map.of();
    private int drops;
    private long tick;
    private boolean tossFails;
    private HandoffRendezvous rv;
    private GiveStop give;
    private TakeStop take;

    private HandoffSite site() {
        return new HandoffSite(registry, (x, y, z, r) -> ground.stream()
            .filter(d -> Math.hypot(Math.hypot(d.x() - x, d.y() - y), d.z() - z) <= r).toList(), c -> true, WalkRules.OPEN);
    }

    /** The receiver holds {@code held}, in as many slots as they take, with {@code free} left; the rest of its bag is other things. */
    private void bag(Map<String, Integer> held, int free) {
        receiver.inventory(new Inventory(held, free));
    }

    private void start() {
        giver.onCall(call -> {
            switch (call.op()) {
                case "drop" -> {
                    @SuppressWarnings("unchecked") Map<String, Integer> given = (Map<String, Integer>) call.args().getFirst();
                    giver.inventory(new Inventory(Map.of(BREAD, giver.inventory().count(BREAD) - given.get(BREAD)), 30));
                    ground.add(new Drop("d" + ++drops, BREAD, given.get(BREAD), 5.5, 64, 0.5, true));
                    call.handle().done("threw");
                }
                case "goTo" -> moveTo(giver, call);
                default -> { }
            }
        });
        receiver.onCall(call -> {
            switch (call.op()) {
                case "goTo" -> moveTo(receiver, call);
                case "drop" -> toss(call);
                default -> { }
            }
        });
        rv = new HandoffRendezvous("h1", giver.id(), receiver.id(), Meet.AT_GIVER);
        give = new GiveStop(giver, rv, () -> Map.of(BREAD, 4), site());
        Spare spare = new Spare(FACTS, b -> junk, (at, items, now) -> told.add(at + " " + List.copyOf(items) + " @" + now));
        take = new TakeStop(receiver, rv, site(), spare);
    }

    private static void moveTo(ScriptedBody who, ScriptedBody.Call call) {
        if (call.args().getFirst() instanceof com.vulpine.mcb.core.body.Goal.Near n) {
            who.pose(new Pose(n.centre().x() + .5, n.centre().y(), n.centre().z() + .5, 0, 0, true));
        }
        call.handle().done("arrived");
    }

    /** The receiver throws a stack out: it leaves the bag and lies where it lands. */
    private void toss(ScriptedBody.Call call) {
        @SuppressWarnings("unchecked") Map<String, Integer> out = (Map<String, Integer>) call.args().getFirst();
        Cell toward = (Cell) call.args().get(1);
        if (tossFails) {
            call.handle().fail("missing", "an item is not there");
            return;
        }
        tossed.add(out);
        tossedToward.add(toward);
        Map<String, Integer> now = new LinkedHashMap<>(receiver.inventory().counts());
        out.forEach((item, n) -> {
            now.merge(item, -n, Integer::sum);
            junk = remainder(junk, item, n);
            ground.add(new Drop("j" + ++drops, item, n, toward.x() + .5, 64, toward.z() + .5, true));
        });
        receiver.inventory(new Inventory(now, receiver.inventory().freeSlots() + out.size()));
        call.handle().done("threw");
    }

    private static Map<String, Integer> remainder(Map<String, Integer> junk, String item, int n) {
        Map<String, Integer> out = new LinkedHashMap<>(junk);
        out.computeIfPresent(item, (k, have) -> have - n > 0 ? have - n : null);
        return out;
    }

    /** The game lets the receiver take a stack in reach only when a slot is free or one of that item has room. */
    private void pickUp() {
        var p = receiver.pose();
        for (Drop d : List.copyOf(ground)) {
            if (Math.hypot(d.x() - p.x(), d.z() - p.z()) > 1.0) continue;
            int stack = FACTS.stackSize(d.item());
            int held = receiver.inventory().count(d.item());
            int room = receiver.inventory().freeSlots() * stack + (held % stack == 0 ? 0 : stack - held % stack);
            if (d.count() > room) continue;
            ground.remove(d);
            Map<String, Integer> now = new LinkedHashMap<>(receiver.inventory().counts());
            now.merge(d.item(), d.count(), Integer::sum);
            int used = Math.ceilDiv(held + d.count(), stack) - Math.ceilDiv(held, stack);
            receiver.inventory(new Inventory(now, receiver.inventory().freeSlots() - used));
        }
    }

    /** Both stops until they end (or {@code ticks}), the game taking what it may of what lies about each tick. */
    private void run(int ticks) {
        for (int i = 0; i < ticks; i++) {
            ++tick;
            Task.Status g = give.tick(tick);
            Task.Status t = take.tick(tick);
            pickUp();
            if (g != Task.Status.RUNNING && t != Task.Status.RUNNING) return;
        }
    }

    @Test
    void aReceiverWithAFullBagThrowsAStackTheJobHasNoUseForAndTakesTheOwedOne() {
        bag(Map.of(SAPLING, 9, POPPY, 19, STICK, 7), 0);
        junk = Map.of(SAPLING, 9, POPPY, 19, STICK, 7);
        start();
        run(60);
        assertEquals(Task.Status.DONE, take.tick(tick + 1), "ended " + take.reason());
        assertEquals(4, receiver.inventory().count(BREAD), "it took the owed stack once there was room");
        assertEquals(1, tossed.size(), "one slot was all it needed");
        assertEquals(Map.of(STICK, 7), tossed.getFirst(), "the stack that costs the fewest items to throw away");
        assertEquals("", rv.reason());
    }

    @Test
    void theStackIsThrownAwayFromWhereTheOwedOneLies() {
        bag(Map.of(SAPLING, 9), 0);
        junk = Map.of(SAPLING, 9);
        start();
        run(60);
        Cell to = tossedToward.getFirst();
        Drop owed = ground.stream().filter(d -> d.item().equals(BREAD)).findFirst().orElse(new Drop("gone", BREAD, 1, 5.5, 64, 0.5));
        double far = Math.hypot(to.x() + .5 - owed.x(), to.z() + .5 - owed.z());
        assertTrue(far >= 3, "thrown " + far + " blocks from the owed stack, which it then takes: " + to);
    }

    @Test
    void theJobIsToldWhatWasThrownAwayAndWhere() {
        bag(Map.of(SAPLING, 9), 0);
        junk = Map.of(SAPLING, 9);
        start();
        run(60);
        assertEquals(1, told.size(), String.valueOf(told));
        assertTrue(told.getFirst().contains(SAPLING), told.getFirst());
    }

    @Test
    void aReceiverWithRoomThrowsNothing() {
        bag(Map.of(SAPLING, 9), 3);
        junk = Map.of(SAPLING, 9);
        start();
        run(60);
        assertEquals(Task.Status.DONE, take.tick(tick + 1));
        assertEquals(List.of(), tossed);
        assertEquals(List.of(), told);
    }

    @Test
    void aStackThatFitsOnWhatIsAlreadyHeldNeedsNoSlot() {
        bag(Map.of(BREAD, 62, SAPLING, 9), 0);
        junk = Map.of(SAPLING, 9);
        start();
        // 62 of 64 leaves room for two; four is owed, so one more slot is needed
        run(60);
        assertEquals(1, tossed.size());
        assertEquals(66, receiver.inventory().count(BREAD));
    }

    @Test
    void aFullBagOfWhatTheJobNeedsEndsNamingTheLackOfRoomAtOnce() {
        bag(Map.of(SAPLING, 9), 0);
        junk = Map.of();
        start();
        run(60);
        assertEquals(Task.Status.FAILED, take.tick(tick + 1));
        assertEquals("no_room", take.reason());
        assertEquals("no_room", rv.reason(), "the giver learns why");
        assertTrue(tick < 40, "it said so as soon as it stood on the stack, at tick " + tick);
    }

    @Test
    void whatIsOwedIsNeverThrownAwayWhateverTheJobSaysOfIt() {
        bag(Map.of(BREAD, 64), 0);
        junk = Map.of(BREAD, 64);
        start();
        run(60);
        assertEquals("no_room", take.reason());
        assertEquals(List.of(), tossed);
        assertEquals(64, receiver.inventory().count(BREAD));
    }

    @Test
    void aThrowThatFailsTwiceEndsTheStopWithItsReason() {
        bag(Map.of(SAPLING, 9), 0);
        junk = Map.of(SAPLING, 9);
        tossFails = true;
        start();
        run(80);
        assertEquals(Task.Status.FAILED, take.tick(tick + 1));
        assertEquals("missing", take.reason());
        assertFalse(rv.reason().isEmpty());
    }

    @Test
    void aStopWithoutASpareThrowsNothingAsBefore() {
        bag(Map.of(SAPLING, 9), 0);
        junk = Map.of(SAPLING, 9);
        start();
        take = new TakeStop(receiver, rv, site());
        run(60);
        assertEquals(List.of(), tossed);
    }
}
