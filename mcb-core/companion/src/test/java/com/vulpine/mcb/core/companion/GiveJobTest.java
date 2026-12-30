package com.vulpine.mcb.core.companion;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.Inventory;
import com.vulpine.mcb.core.body.ScriptedBody;
import com.vulpine.mcb.core.job.Held;
import com.vulpine.mcb.core.world.Cell;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class GiveJobTest {
    private final Rig rig = new Rig();
    private final ScriptedBody bot = rig.body("bot", 0.5);

    GiveJobTest() {
        rig.hub.register(GiveJob.KIND, GiveJob.factory(rig, rig.places, rig.gates, tag -> tag.equals("#minecraft:logs") ? List.of("minecraft:birch_log", "minecraft:oak_log") : List.of()));
    }

    private void holds(Object... itemsAndCounts) {
        var bag = new java.util.HashMap<String, Integer>();
        for (int i = 0; i < itemsAndCounts.length; i += 2) bag.put("minecraft:" + itemsAndCounts[i], (Integer) itemsAndCounts[i + 1]);
        bot.inventory(new Inventory(bag, 30));
    }

    private Rig give(String item, Integer count) {
        return rig.start(GiveJob.KIND, count == null ? Map.of("player", "Steve", "item", item) : Map.of("player", "Steve", "item", item, "count", count));
    }

    /** It stands beside Steve and has seen him stand still. */
    private void there() {
        rig.at(bot, 8);
        bot.last().done("");
        rig.ticks((int) GotoJob.SETTLE_TICKS + 2);
    }

    private Object thrown() {
        assertEquals("drop", bot.calls().getLast().op());
        return bot.calls().getLast().args().getFirst();
    }

    @Test
    void walksToThePlayerAndThrowsThemTheItems() {
        holds("oak_planks", 40);
        rig.steve(10.5);
        give("minecraft:oak_planks", 10).tick();
        assertEquals("goTo", bot.last() == null ? "" : bot.calls().getLast().op());
        there();
        assertEquals(Map.of("minecraft:oak_planks", 10), thrown());
        assertEquals(new Cell(10, 65, 0), bot.calls().getLast().args().get(1));
        assertEquals("RUNNING", rig.status());
        bot.last().done("");
        rig.tick();
        assertEquals("DONE", rig.status());
        assertEquals(Map.of("minecraft:oak_planks", 10), rig.state().get("given"));
    }

    @Test
    void fromAStepBelowItThrowsOverTheEdge() {
        holds("oak_planks", 1);
        rig.steve(10.5, 65, true, Rig.OVERWORLD);
        give("minecraft:oak_planks", 1).tick();
        there();
        thrown();
        assertEquals(new Cell(12, 66, 0), bot.calls().getLast().args().get(1));
    }

    @Test
    void withoutACountItIsAllItHas() {
        holds("oak_planks", 40, "dirt", 3);
        rig.steve(10.5);
        give("minecraft:oak_planks", null).tick();
        there();
        assertEquals(Map.of("minecraft:oak_planks", 40), thrown());
    }

    @Test
    void aGroupIsMadeUpOfWhatItHasOfIt() {
        holds("oak_log", 5, "birch_log", 3);
        rig.steve(10.5);
        give("#minecraft:logs", 6).tick();
        there();
        assertEquals(Map.of("minecraft:birch_log", 3, "minecraft:oak_log", 3), thrown());
    }

    @Test
    void lessThanAskedForIsGivenAllTheSame() {
        holds("oak_log", 5);
        rig.steve(10.5);
        give("minecraft:oak_log", 64).tick();
        there();
        assertEquals(Map.of("minecraft:oak_log", 5), thrown());
    }

    @Test
    void withNothingToGiveItDoesNotSetOut() {
        rig.steve(10.5);
        give("minecraft:oak_log", 1).tick();
        assertEquals("FAILED", rig.status());
        assertEquals("nothing_to_give", rig.state().get("reason"));
        assertTrue(bot.calls().isEmpty());
    }

    @Test
    void aPlayerNobodySeesIsNotGivenAnything() {
        holds("oak_log", 5);
        give("minecraft:oak_log", 1).tick();
        assertEquals("FAILED", rig.status());
        assertEquals("not_seen", rig.state().get("reason"));
    }

    @Test
    void aPlayerWhoWalkedOnIsWalkedAfterBeforeTheThrow() {
        holds("oak_log", 5);
        rig.steve(10.5);
        give("minecraft:oak_log", 1).tick();
        rig.at(bot, 8);
        bot.last().done("");
        rig.ticks((int) GotoJob.SETTLE_TICKS - 5);
        rig.steve(30.5).ticks(2);
        assertEquals("goTo", bot.calls().getLast().op());
        assertEquals("RUNNING", rig.status());
    }

    @Test
    void aThrowThatFailsIsTold() {
        holds("oak_log", 5);
        rig.steve(10.5);
        give("minecraft:oak_log", 1).tick();
        there();
        bot.last().fail("missing_item", "");
        rig.tick();
        assertEquals("FAILED", rig.status());
        assertEquals("missing_item", rig.state().get("reason"));
        assertEquals(Map.of(), rig.state().get("given"));
    }

    @Test
    void afterTheGuardHadTheBodyItGoesToThePlayerAgain() {
        holds("oak_log", 5);
        rig.steve(10.5);
        give("minecraft:oak_log", 1).tick();
        there();
        assertEquals("drop", bot.calls().getLast().op());
        var stop = Held.by(rig.hub, "defend", "bot");
        rig.ticks(5);
        assertEquals("RUNNING", rig.status());
        assertEquals("drop", bot.calls().getLast().op(), "nothing is asked of the body while the guard has it");
        stop.cancel();
        rig.at(bot, 0.5);
        rig.tick();
        assertEquals("goTo", bot.calls().getLast().op());
    }

    @Test
    void stopEndsItOnTheWay() {
        holds("oak_log", 5);
        rig.steve(10.5);
        give("minecraft:oak_log", 1).tick();
        rig.hub.cancel("j", "player_stop");
        assertEquals("CANCELLED", rig.status());
        assertFalse(bot.busy());
    }

    @Test
    void aBadRequestIsRefused() {
        assertThrows(IllegalArgumentException.class, () -> rig.start(GiveJob.KIND, Map.of("player", "Steve")));
        assertThrows(IllegalArgumentException.class, () -> give("minecraft:dirt", 0));
    }
}
