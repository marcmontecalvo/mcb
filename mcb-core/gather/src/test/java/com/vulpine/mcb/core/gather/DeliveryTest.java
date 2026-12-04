package com.vulpine.mcb.core.gather;

import static com.vulpine.mcb.core.gather.GatherRig.LOG;
import static com.vulpine.mcb.core.gather.GatherRig.TABLE;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.job.Task;
import com.vulpine.mcb.core.reach.ReachFixtures;
import com.vulpine.mcb.core.supply.RecipeBook;
import com.vulpine.mcb.core.supply.StationSpots;
import com.vulpine.mcb.core.supply.SupplyLedger;
import com.vulpine.mcb.core.world.Cell;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * A chest that will not open is not given up: a block on its lid is broken (and put down elsewhere), a chest not seen
 * or not reached from one stance is tried from another, and the deposit goes on. It ends with the named reason only
 * when the blocker cannot be removed and no stance works.
 */
class DeliveryTest {
    private static final Cell CHEST = new Cell(3, 64, 0);
    private static final Cell LID = CHEST.offset(0, 1, 0);

    private final GatherRig rig = new GatherRig();
    private final ActingBody bot = rig.body("bot", 0, 0);
    private final GatherOps ops = new GatherOps(bot, new StepBoard(rig.hub.claims(), "bot"));
    private final SupplyLedger supply = new SupplyLedger("g", rig.hub.claims(), rig.world, rig.pack.items(),
        new RecipeBook(), StationSpots.reach(() -> ReachFixtures.world(rig.world)));

    private Delivery deliver() {
        rig.chest(3, 64, 0, Map.of());
        bot.give(LOG, 1);
        return new Delivery(ops, supply, Delivery.Why.DELIVER, CHEST, () -> Map.of(LOG, 1), WalkRules.OPEN);
    }

    private Task.Status run(Delivery task) {
        for (long tick = 1; tick < 600; tick++) {
            rig.tick();
            var status = task.tick(tick);
            if (status != Task.Status.RUNNING) return status;
        }
        return fail("never ended: " + bot.log);
    }

    @Test
    void aTableOnTheChestIsBrokenAndReplacedBeforeTheDepositIsRetried() {
        var task = deliver();
        rig.put(3, 65, 0, TABLE);

        assertEquals(Task.Status.DONE, run(task));

        assertEquals(1, rig.chests.get(CHEST).get(LOG));
        assertEquals("minecraft:air", rig.world.state(LID));
        assertEquals(1, bot.asked("break " + LID.text()));
        assertEquals(1, bot.asked("place " + TABLE), bot.log.toString());
        assertEquals(0, bot.count(TABLE), "the table was put down again, not kept");
        assertEquals(Map.of(LOG, 1), task.moved());
    }

    @ParameterizedTest
    @ValueSource(strings = {"no_line_of_sight", "out_of_reach"})
    void aChestRefusedNoLineOfSightIsOpenedFromAnotherStance(String reason) {
        var task = deliver();
        bot.refusals.add(reason);

        assertEquals(Task.Status.DONE, run(task));

        assertEquals(1, rig.chests.get(CHEST).get(LOG));
        assertEquals(2, bot.asked("goTo"), "the second walk goes to another stance: " + bot.log);
        assertEquals(Map.of(LOG, 1), task.moved());
    }

    @ParameterizedTest
    @ValueSource(strings = {"no_line_of_sight", "out_of_reach"})
    void aChestSeenFromNoStanceEndsWithTheNamedReason(String reason) {
        var task = deliver();
        for (int i = 0; i < 20; i++) bot.refusals.add(reason);

        assertEquals(Task.Status.FAILED, run(task));

        assertEquals(reason, task.reason());
        assertEquals(1, bot.count(LOG));
    }

    @Test
    void aChestThatWillNotOpenWithNothingOnItsLidEndsWithTheNamedReason() {
        var task = deliver();
        bot.refusals.add("cannot_open");

        assertEquals(Task.Status.FAILED, run(task));

        assertEquals("cannot_open", task.reason());
        assertEquals(0, bot.asked("break"));
    }

    @Test
    void aBlockOnTheLidThatMustNotBeTouchedEndsWithTheNamedReason() {
        var task = deliver();
        rig.put(3, 65, 0, TABLE);
        supply.protect(LID::equals);

        assertEquals(Task.Status.FAILED, run(task));

        assertEquals("cannot_open", task.reason());
        assertTrue(bot.log.stream().noneMatch(l -> l.startsWith("break")), bot.log.toString());
    }

    @Test
    void aBlockThatCannotBeBrokenEndsWithTheNamedReason() {
        var task = deliver();
        rig.put(3, 65, 0, TABLE);
        bot.breakFails.put(TABLE, "unbreakable");

        assertEquals(Task.Status.FAILED, run(task));

        assertEquals("cannot_open", task.reason());
    }

    @Test
    void theTableTheJobKnowsIsNotedWhereItWasPutDown() {
        var task = deliver();
        rig.put(3, 65, 0, TABLE);
        supply.noteStation(com.vulpine.mcb.core.item.Recipe.Station.CRAFTING_TABLE, LID);

        assertEquals(Task.Status.DONE, run(task));

        var noted = supply.station(com.vulpine.mcb.core.item.Recipe.Station.CRAFTING_TABLE);
        assertTrue(noted.isPresent() && !noted.get().equals(LID), "the table is where it was put down: " + noted);
    }

    @Test
    void aWalkToAClearedLidThatWasHinderedIsAskedAgain() {
        var task = deliver();
        rig.put(3, 65, 0, TABLE);
        bot.hindered.put(LID, "body_in_way");

        assertEquals(Task.Status.DONE, run(task));

        assertEquals(1, rig.chests.get(CHEST).get(LOG));
    }
}
