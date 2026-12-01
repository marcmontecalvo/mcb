package com.vulpine.mcb.core.gather;

import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.job.Task;
import com.vulpine.mcb.core.reach.ReachFixtures;
import com.vulpine.mcb.core.supply.RecipeBook;
import com.vulpine.mcb.core.supply.StationSpots;
import com.vulpine.mcb.core.supply.SupplyLedger;
import java.util.Map;
import com.vulpine.mcb.core.world.Cell;
import org.junit.jupiter.api.Test;

import static com.vulpine.mcb.core.gather.GatherRig.*;
import static org.junit.jupiter.api.Assertions.*;

/** The wrap-up signal: each task stops at its first clean point, or finishes where finishing is the clean point. */
class WrapUpTest {
    private final GatherRig rig = new GatherRig();
    private final ActingBody bot = rig.body("bot", 0, 0);
    private final GatherOps ops = new GatherOps(bot, new StepBoard(rig.hub.claims(), "bot"));
    private final Cell far = new Cell(12, 64, 0);

    @Test
    void aCancelledWalkCountsItsTicksOnce() {
        ops.walk(1, Goal.near(far, 1), far, WalkRules.OPEN);
        assertNull(ops.poll(5));
        ops.cancel();
        assertEquals(4, ops.walkTicks);
        assertFalse(ops.active());
        ops.cancel();
        assertEquals(4, ops.walkTicks);
    }

    @Test
    void aStoppedWalkCountsItsTicksOnce() {
        ops.walk(1, Goal.near(far, 1), far, WalkRules.OPEN);
        ops.stop(7);
        assertEquals(6, ops.walkTicks);
    }

    @Test
    void aWalkThatEndedIsNotCountedAgainByCancel() {
        ops.walk(1, Goal.near(far, 1), far, WalkRules.OPEN);
        for (int t = 2; t < 400 && ops.poll(t) == null; t++) rig.tick();
        long counted = ops.walkTicks;
        assertTrue(counted > 0);
        ops.cancel();
        assertEquals(counted, ops.walkTicks);
    }

    private static void tickTo(WorkTask task, GatherRig rig, long from, int ticks) {
        for (int i = 0; i < ticks; i++) {
            rig.tick();
            task.tick(from + i);
        }
    }

    private SupplyLedger ledger() {
        var recipes = new RecipeBook();
        return new SupplyLedger("g", rig.hub.claims(), rig.world, rig.pack.items(), recipes,
            StationSpots.reach(() -> ReachFixtures.world(rig.world)));
    }

    @Test
    void aDeliveryOnItsWayStopsAndKeepsWhatItHolds() {
        var chest = new Cell(12, 64, 0);
        rig.chest(12, 64, 0, Map.of());
        bot.give(COBBLE, 5);
        var task = new Delivery(ops, ledger(), Delivery.Why.DELIVER, chest, () -> Map.of(COBBLE, 5), WalkRules.OPEN);
        tickTo(task, rig, 1, 5);
        assertEquals(Task.Status.RUNNING, task.tick(6));
        task.wrapUp();
        assertEquals(Task.Status.DONE, task.tick(7));
        assertTrue(task.stoppedShort());
        assertFalse(ops.active());
        assertTrue(ops.walkTicks > 0);
        assertEquals(5, bot.count(COBBLE));
        assertEquals(0, bot.asked("container"));
    }

    @Test
    void aDeliveryAtTheChestFinishesIt() {
        var chest = new Cell(2, 64, 0);
        rig.chest(2, 64, 0, Map.of());
        bot.give(COBBLE, 5);
        var task = new Delivery(ops, ledger(), Delivery.Why.DELIVER, chest, () -> Map.of(COBBLE, 5), WalkRules.OPEN);
        long tick = 1;
        while (!task.arrived() && tick < 200) tickTo(task, rig, tick++, 1);
        assertTrue(task.arrived());
        task.wrapUp();
        for (; tick < 300 && task.tick(tick) == Task.Status.RUNNING; tick++) rig.tick();
        assertEquals(Task.Status.DONE, task.tick(tick));
        assertFalse(task.stoppedShort());
        assertEquals(0, bot.count(COBBLE));
        assertEquals(5, rig.chests.get(chest).get(COBBLE));
    }

    private ThrowAway thrower() {
        bot.give(COBBLE, 3);
        return new ThrowAway(ops, () -> Map.of(COBBLE, 3), () -> ReachFixtures.world(rig.world), WalkRules.OPEN);
    }

    @Test
    void aThrowThatHasNotBegunStops() {
        var task = thrower();
        task.wrapUp();
        assertEquals(Task.Status.DONE, task.tick(1));
        assertTrue(task.stoppedShort());
        assertEquals(3, bot.count(COBBLE));
        assertEquals(0, bot.asked("drop"));
    }

    @Test
    void aThrowUnderWayIsFinished() {
        var task = thrower();
        long tick = 1;
        while (bot.asked("drop") == 0 && tick < 100) tickTo(task, rig, tick++, 1);
        assertEquals(1, bot.asked("drop"));
        task.wrapUp();
        for (; tick < 200 && task.tick(tick) == Task.Status.RUNNING; tick++) rig.tick();
        assertEquals(Task.Status.DONE, task.tick(tick));
        assertFalse(task.stoppedShort());
        assertEquals(0, bot.count(COBBLE));
    }

    @Test
    void sparedDropsAreLeftToTheOthersButAWantedFetchIsNot() {
        rig.drops.add(new com.vulpine.mcb.core.world.Drop("d", COBBLE, 1, 12.5, 64, 0.5, true));
        var spare = CollectDrops.from(ops, rig.drops(), java.util.List.of(COBBLE), far, 1, false, WalkRules.OPEN).spare();
        spare.wrapUp();
        assertEquals(Task.Status.DONE, spare.tick(2));
        assertTrue(spare.stoppedShort());
        var wanted = CollectDrops.from(ops, rig.drops(), java.util.List.of(COBBLE), far, 1, false, WalkRules.OPEN);
        wanted.wrapUp();
        assertEquals(Task.Status.RUNNING, wanted.tick(2));
        assertFalse(wanted.stoppedShort());
    }

    @Test
    void aHuntThatIsOnItsWayStopsWhenTheNeedIsMet() {
        rig.cow("a", 14, 0).start(Map.of("want", Map.of(BEEF, 1), "explore_cap", 0));
        rig.until(() -> bot.asked("goTo") > 0);
        rig.run(3);
        bot.give(BEEF, 1);
        assertEquals("done", rig.run(100).stop());
        assertEquals(0, bot.asked("fight"));
        assertEquals(0, rig.metrics("bot").get("killed"));
        assertTrue(rig.hub.claims().keysOf("bot", rig.now).isEmpty());
    }
}
