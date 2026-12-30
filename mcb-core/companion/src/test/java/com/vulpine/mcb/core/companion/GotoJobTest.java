package com.vulpine.mcb.core.companion;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.ScriptedBody;
import com.vulpine.mcb.core.job.Held;
import com.vulpine.mcb.core.world.Cell;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Going to a place or to a player, and how it ends. */
class GotoJobTest {
    private static final Map<String, Object> TO_STEVE = Map.of("target", Map.of("player", "steve"), "radius", 2);

    private final Rig rig = new Rig();
    private final ScriptedBody bot = rig.body("bot", 0.5);

    private static Map<String, Object> to(int x) {
        return Map.of("target", Map.of("pos", List.of(x, 64, 0)), "radius", 2);
    }

    private static Goal.Near near(int x) {
        return Goal.near(new Cell(x, 64, 0), 2);
    }

    @Test
    void itsWalkLeavesAloneWhatOtherJobsOwn() {
        rig.start("goto", to(30)).tick();
        rig.assertWalkLeavesOthersCellsAlone(bot);
    }

    @Test
    void aNamedPlaceIsLookedUpForTheFirstBodyWhenTheJobStarts() {
        rig.places.set("bot", Rig.OVERWORLD, "farm", new Cell(30, 64, 0), "named");
        rig.start("goto", Map.of("target", Map.of("place", "farm"), "radius", 2)).tick();
        assertEquals(near(30), bot.calls().getFirst().args().getFirst());
        assertEquals("to farm", rig.state().get("detail"));
        assertEquals(List.of(30, 64, 0), rig.state().get("goal"));
    }

    @Test
    void aBodysOwnHomeIsNotAnotherBodys() {
        rig.places.set("other", Rig.OVERWORLD, "home", new Cell(30, 64, 0), "spawn");
        rig.start("goto", Map.of("target", Map.of("place", "home"))).tick();
        assertEquals("FAILED", rig.status());
        assertEquals("unknown_place", rig.state().get("reason"));
    }

    @Test
    void anUnknownPlaceFailsWithTheKnownNames() {
        rig.places.set("bot", Rig.OVERWORLD, "farm", new Cell(30, 64, 0), "named");
        rig.places.set("bot", Rig.OVERWORLD, "home", new Cell(1, 64, 0), "spawn");
        rig.places.set("bot", Rig.NETHER, "gate", new Cell(2, 64, 0), "named");
        rig.start("goto", Map.of("target", Map.of("place", "mine"))).tick();
        assertEquals("FAILED", rig.status());
        assertEquals("unknown_place", rig.state().get("reason"));
        assertEquals("I don't know a place called 'mine'; known: farm, home, gate (the nether)", rig.state().get("detail"));
        assertTrue(bot.calls().isEmpty());
    }

    @Test
    void aTargetNeedsExactlyOneOfPosPlayerOrPlace() {
        assertThrows(IllegalArgumentException.class, () -> rig.start("goto",
            Map.of("target", Map.of("place", "farm", "pos", List.of(1, 64, 0)))));
        assertThrows(IllegalArgumentException.class, () -> rig.start("goto", Map.of("target", Map.of("place", " "))));
    }

    /** Zero would read as being there: a caller that stops it on that number stops it at the start. */
    @Test
    void howFarItIsIsLeftOutUntilItHasLooked() {
        rig.start("goto", to(30));
        assertFalse(rig.state().containsKey("gap"));
        assertFalse(rig.state("bot").containsKey("gap"));
        rig.tick();
        assertEquals(30.0, rig.state().get("gap"));
        assertEquals(30.0, rig.state("bot").get("gap"));
    }

    @Test
    void walksToThePlaceAndIsDone() {
        rig.start("goto", to(30)).tick();
        assertEquals(near(30), bot.calls().getFirst().args().getFirst());
        assertEquals("walking", rig.state().get("stage"));
        assertEquals("to 30 64 0", rig.state().get("detail"));
        assertEquals(List.of(30, 64, 0), rig.state().get("goal"));
        assertEquals(30.0, rig.state().get("gap"));
        assertEquals(0, rig.state().get("done"));
        assertEquals(1, rig.state().get("total"));
        rig.at(bot, 28.5);
        bot.last().done("");
        rig.tick();
        assertEquals("DONE", rig.status());
        assertEquals("arrived", rig.state().get("stage"));
        assertEquals(1, rig.state().get("done"));
        assertEquals(List.of(28.5, 64.0, 0.5), rig.state("bot").get("end_pose"));
    }

    @Test
    void theRadiusIsTwoUnlessAskedFor() {
        rig.start("goto", Map.of("target", Map.of("pos", List.of(30, 64, 0)))).tick();
        assertEquals(near(30), bot.calls().getFirst().args().getFirst());
    }

    @Test
    void aFailedWalkEndsItWithTheNavigatorsReason() {
        rig.start("goto", to(30)).tick();
        rig.at(bot, 9.5);
        bot.last().fail("unreachable", "plan 3 incomplete");
        rig.tick();
        assertEquals("FAILED", rig.status());
        assertEquals("unreachable", rig.state().get("reason"));
        assertEquals("unreachable", rig.state("bot").get("reason"));
        assertEquals(List.of(9.5, 64.0, 0.5), rig.state("bot").get("end_pose"));
        assertEquals("to 30 64 0: unreachable (plan 3 incomplete)", rig.state().get("detail"));
    }

    @Test
    void severalBodiesAllArrive() {
        ScriptedBody second = rig.body("second", 1.5);
        rig.start("goto", to(30)).tick();
        bot.last().done("");
        rig.tick();
        assertEquals("RUNNING", rig.status());
        assertEquals(1, rig.state().get("done"));
        assertEquals("arrived", rig.state("bot").get("status"));
        second.last().fail("stuck", "");
        rig.tick();
        assertEquals("FAILED", rig.status());
        assertEquals("stuck", rig.state().get("reason"));
    }

    @Test
    void theOthersStillArriveWhenOneHasNoWay() {
        ScriptedBody second = rig.body("second", 1.5);
        rig.start("goto", to(30)).tick();
        bot.last().fail("unreachable", "");
        rig.ticks(3);
        assertEquals("RUNNING", rig.status());
        assertEquals("failed", rig.state("bot").get("status"));
        assertEquals(1, bot.calls().size());
        assertTrue(second.busy());
        second.last().done("");
        rig.tick();
        assertEquals("FAILED", rig.status());
        assertEquals("unreachable", rig.state().get("reason"));
        assertEquals(1, rig.state().get("done"));
    }

    @Test
    void aBodyThatLeavesNoLongerCounts() {
        ScriptedBody second = rig.body("second", 1.5);
        rig.start("goto", to(30)).tick();
        rig.hub.leave("j", "second");
        assertFalse(second.busy());
        bot.last().done("");
        rig.tick();
        assertEquals("DONE", rig.status());
    }

    @Test
    void theOnlyBodyLeavingEndsIt() {
        rig.start("goto", to(30)).tick();
        rig.hub.leave("j", "bot");
        rig.tick();
        assertEquals("FAILED", rig.status());
        assertEquals("no_bodies", rig.state().get("reason"));
    }

    @Test
    void cancelStopsTheWalk() {
        rig.start("goto", to(30)).tick();
        rig.hub.cancel("j", "stop");
        assertEquals("CANCELLED", rig.status());
        assertEquals("stop", rig.state().get("reason"));
        assertFalse(bot.busy());
    }

    @Test
    void aBodyThatStandsStillOnItsWayReadsStalled() {
        rig.start("goto", to(30)).ticks(101);
        assertEquals(true, rig.state().get("stalled"));
        assertEquals(100L, rig.state().get("idle_ticks"));
    }

    @Test
    void aPlayerOnTheMoveIsMetWhereTheyAre() {
        rig.steve(20.5).start("goto", TO_STEVE).tick();
        assertEquals(near(20), bot.calls().getFirst().args().getFirst());
        assertEquals("to Steve", rig.state().get("detail"));
        rig.steve(28.5).tick();
        assertEquals("redirect", bot.calls().getLast().op());
        rig.at(bot, 26.5);
        bot.last().done("");
        rig.ticks((int) GotoJob.SETTLE_TICKS);
        assertEquals("RUNNING", rig.status(), "beside them, not yet sure they stopped");
        assertEquals(0, rig.state().get("done"));
        rig.tick();
        assertEquals("DONE", rig.status());
    }

    @Test
    void aPlayerPullingAwaySlowlyDoesNotLetItSettleWhileTheyKeepMoving() {
        rig.steve(20.5).start("goto", TO_STEVE).tick();
        rig.at(bot, 22.5);
        bot.last().done("");
        // One cell every 7 ticks keeps them within reach of the body: they are still setting off, not stopped.
        for (int i = 1; i <= 3; i++) rig.steve(20.5 + i).ticks(7);
        assertEquals("RUNNING", rig.status(), "they moved a cell 7 ticks ago");
        rig.ticks(11);
        assertEquals("RUNNING", rig.status(), "beside them, not yet 20 ticks of standing still");
        rig.ticks(3);
        assertEquals("DONE", rig.status());
    }

    @Test
    void aPlayerWhoSetsOffAsItGetsThereIsWalkedAfter() {
        rig.steve(20.5).start("goto", TO_STEVE).tick();
        rig.at(bot, 18.5);
        bot.last().done("");
        rig.ticks(5);
        assertEquals(1, bot.calls().size(), "beside them: it stands");
        rig.steve(24.5).tick();
        assertEquals("RUNNING", rig.status());
        assertEquals(near(24), bot.calls().getLast().args().getFirst());
    }

    @Test
    void aPlayerWhoWalkedOnWhileItArrivedIsWalkedAfter() {
        rig.steve(20.5).start("goto", TO_STEVE).tick();
        bot.last().done("");
        rig.at(bot, 18.5);
        rig.steve(40.5).tick();
        assertEquals("RUNNING", rig.status());
        assertEquals(near(40), bot.calls().getLast().args().getFirst());
    }

    @Test
    void aPlayerNobodySeesIsAFailureWithoutAHint() {
        rig.steve(200.5).start("goto", TO_STEVE).tick();
        assertEquals("FAILED", rig.status());
        assertEquals("not_seen", rig.state().get("reason"));
        assertEquals("I can't see steve", rig.state().get("detail"));
        assertTrue(bot.calls().isEmpty());
    }

    @Test
    void theHintIsWhereTheAskerStands() {
        rig.start("goto", Map.of("target", Map.of("player", "steve"), "hint", List.of(80, 64, 0))).tick();
        assertEquals(near(80), bot.calls().getFirst().args().getFirst());
        rig.at(bot, 78.5);
        bot.last().done("");
        rig.tick();
        assertEquals("DONE", rig.status(), "where the player was");
    }

    @Test
    void aPlayerWhoLeftTheDimensionIsNotThere() {
        rig.steve(20.5).start("goto", TO_STEVE).tick();
        rig.steve(0, 64, true, Rig.NETHER).tick();
        rig.at(bot, 18.5);
        bot.last().done("");
        rig.tick();
        assertEquals("FAILED", rig.status());
        assertEquals("target_left_dimension", rig.state().get("reason"));
    }

    @Test
    void aBadTargetIsRefused() {
        for (Object target : List.of(Map.of(), Map.of("pos", List.of(1, 2)), "x", Map.of("player", ""),
            Map.of("pos", List.of(1, 2, 3), "player", "steve"))) {
            assertThrows(IllegalArgumentException.class, () -> rig.start("goto", Map.of("target", target)), target.toString());
        }
        assertThrows(IllegalArgumentException.class,
            () -> rig.start("goto", Map.of("target", Map.of("pos", List.of(1, 2, 3)), "radius", 33)));
    }

    @Test
    void aSuspendedTravellerIsNotDrivenAndWalksAgainWhenResumed() {
        rig.start("goto", to(30)).tick();
        assertEquals(1, bot.calls().size());
        var stop = Held.by(rig.hub, "defend", "bot");
        rig.tick();
        assertEquals("cancelled", bot.last().reason());
        rig.ticks(5);
        assertEquals(1, bot.calls().size(), "no walk while the guard has the body");
        assertEquals("RUNNING", rig.status());
        stop.cancel();
        rig.tick();
        assertEquals(2, bot.calls().size(), "the walk is planned again");
        assertEquals(near(30), bot.calls().getLast().args().getFirst());
    }
}
