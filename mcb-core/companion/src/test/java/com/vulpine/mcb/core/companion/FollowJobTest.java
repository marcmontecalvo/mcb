package com.vulpine.mcb.core.companion;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.Pose;
import com.vulpine.mcb.core.body.ScriptedBody;
import com.vulpine.mcb.core.job.Held;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.Players;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** When a follower walks, turns, waits, tries again and gives up. */
class FollowJobTest {
    private final Rig rig = new Rig();
    private final ScriptedBody bot = rig.body("bot", 0.5);

    private static Map<String, Object> follow(int distance) {
        return Map.of("player", "steve", "distance", distance);
    }

    private static Goal.Near near(int x, double radius) {
        return Goal.near(new Cell(x, 64, 0), radius);
    }

    @Test
    void itsWalksLeaveAloneWhatOtherJobsOwn() {
        rig.steve(20.5).start("follow", follow(3)).tick();
        rig.assertWalkLeavesOthersCellsAlone(bot);
    }

    @Test
    void howFarTheyAreIsLeftOutUntilItHasLooked() {
        rig.steve(20.5).start("follow", follow(3));
        assertFalse(rig.state().containsKey("gap"));
        assertFalse(rig.state("bot").containsKey("gap"));
        rig.tick();
        assertEquals(20.0, rig.state().get("gap"));
        assertEquals(20.0, rig.state("bot").get("gap"));
    }

    @Test
    void walksToWithinTheDistance() {
        rig.steve(20.5).start("follow", follow(3)).tick();
        assertEquals("goTo", bot.calls().getFirst().op());
        assertEquals(near(20, 3), bot.calls().getFirst().args().getFirst());
        assertEquals("following", rig.state().get("stage"));
        assertEquals("20 blocks from Steve", rig.state().get("detail"));
        assertEquals(20.0, rig.state().get("gap"));
        assertEquals(true, rig.state().get("seen"));
        assertEquals("Steve", rig.state().get("target"));
        assertEquals(List.of(20, 64, 0), rig.state().get("last_seen"));
        assertEquals("following", rig.state("bot").get("status"));
    }

    @Test
    void theDefaultDistanceIsFour() {
        rig.steve(20.5).start("follow", Map.of("player", "Steve")).tick();
        assertEquals(near(20, 4), bot.calls().getFirst().args().getFirst());
    }

    @Test
    void waitsWithinTheDistanceAndABlock() {
        rig.steve(4.5).start("follow", follow(3)).ticks(50);
        assertTrue(bot.calls().isEmpty(), "4 blocks is close enough for 3 and one of slack");
        assertEquals("waiting", rig.state().get("stage"));
        assertEquals("near Steve", rig.state().get("detail"));
        rig.steve(4.6).tick();
        assertEquals(1, bot.calls().size());
    }

    @Test
    void aBodyInsideTheGoalsRegionWaitsHoweverWideTheGapIs() {
        bot.pose(new Pose(0.01, 64, 0.01, 0, 0, true));
        rig.online.put("steve", new Players.Player("Steve", Rig.OVERWORLD, 2.99, 66.99, 0.99, true));
        rig.start("follow", follow(3)).ticks(3); // 4.35 blocks apart, and the cells 2 and 2: the walk would end where it starts
        assertTrue(bot.calls().isEmpty(), bot.calls().toString());
        assertEquals("waiting", rig.state().get("stage"));
    }

    @Test
    void turnsTheWalkOnlyWhenThePlayerMovedTwoBlocks() {
        rig.steve(8.5).start("follow", follow(3)).tick();
        rig.steve(9.5).ticks(5);
        assertEquals(1, bot.calls().size(), "one block is not worth a new route");
        rig.steve(10.5).ticks(5);
        assertEquals(1, bot.calls().size(), "2 of 10 blocks: less than a quarter of the way");
        rig.steve(11.5).ticks(5);
        assertEquals(2, bot.calls().size());
        assertEquals("redirect", bot.calls().getLast().op());
        assertEquals(near(11, 3), bot.calls().getLast().args().getFirst());
        rig.at(bot, 6.5);
        rig.steve(12.5).ticks(2);
        assertEquals(2, bot.calls().size());
        rig.steve(13.5).ticks(2);
        assertEquals(near(13, 3), bot.calls().getLast().args().getFirst(), "2 of 7 blocks");
    }

    @Test
    void aFarWalkTurnsForAQuarterOfTheWay() {
        rig.steve(40.5).start("follow", follow(3)).tick();
        rig.steve(49.5).ticks(2);
        assertEquals(1, bot.calls().size(), "9 blocks of 49: the way there is much the same");
        rig.steve(55.5).tick();
        assertEquals(2, bot.calls().size());
    }

    @Test
    void anEndedWalkIsFollowedByAnotherWhileThePlayerIsFar() {
        rig.steve(20.5).start("follow", follow(3)).tick();
        rig.at(bot, 17.5);
        bot.last().done("");
        rig.tick();
        assertEquals("waiting", rig.state().get("stage"));
        rig.steve(30.5).tick();
        assertEquals(2, bot.calls().size());
        assertEquals("goTo", bot.calls().getLast().op());
    }

    @Test
    void aFailedWalkIsTriedAgainASecondLater() {
        rig.steve(20.5).start("follow", follow(3)).tick();
        for (int i = 1; i <= 30; i++) {
            bot.last().fail("unreachable", "");
            rig.tick();
            assertEquals(i, bot.calls().size());
            assertEquals("unreachable", rig.state().get("last_walk_reason"));
            assertEquals("RUNNING", rig.status());
            assertEquals("following", rig.state().get("stage"));
            assertEquals("20 blocks from Steve, no way there yet (unreachable)", rig.state().get("detail"));
            rig.ticks(19);
            assertEquals(i, bot.calls().size());
            rig.tick();
            assertEquals(i + 1, bot.calls().size());
        }
        rig.at(bot, 19.5);
        bot.last().done("");
        rig.tick();
        assertEquals("", rig.state().get("last_walk_reason"));
    }

    @Test
    void goesWhereThePlayerWasLastSeenAndWaitsThere() {
        rig.steve(60.5).start("follow", follow(3)).tick();
        rig.steve(90.5).tick(); // beyond sight
        assertEquals(false, rig.state().get("seen"));
        assertEquals(List.of(60, 64, 0), rig.state().get("last_seen"));
        assertEquals("60 blocks from Steve (out of sight)", rig.state().get("detail"));
        assertEquals(1L, rig.state().get("last_seen_tick"));
        rig.steve(200.5).tick();
        rig.at(bot, 58.5);
        bot.last().done("");
        rig.ticks(200);
        assertEquals("lost sight", rig.state().get("stage"));
        assertEquals("where Steve was", rig.state().get("detail"));
        assertEquals("RUNNING", rig.status());
        rig.steve(100.5).tick();
        assertEquals(near(100, 3), bot.calls().getLast().args().getFirst(), "seen again");
    }

    @Test
    void aPlayerWhoLogsOutIsWaitedForAndFollowedAgain() {
        rig.steve(4.5).start("follow", follow(3)).tick();
        rig.logout();
        rig.ticks(300);
        assertEquals("lost sight", rig.state().get("stage"));
        assertEquals(false, rig.state().get("online"));
        assertEquals("RUNNING", rig.status());
        rig.steve(30.5).tick();
        assertEquals(true, rig.state().get("online"));
        assertEquals(near(30, 3), bot.calls().getLast().args().getFirst());
    }

    @Test
    void aPlayerWhoRelogsInAnotherCaseIsFoundAgain() {
        rig.steve(4.5).start("follow", follow(3)).tick();
        rig.logout();
        rig.ticks(300);
        assertEquals(false, rig.state().get("online"));
        rig.online.put("steve", new Players.Player("STEVE", Rig.OVERWORLD, 30.5, 64, 0.5, true));
        rig.tick();
        assertEquals(true, rig.state().get("online"));
        assertEquals(near(30, 3), bot.calls().getLast().args().getFirst());
    }

    @Test
    void endsAtTheLastPlaceWhenThePlayerIsInAnotherDimension() {
        rig.steve(20.5).start("follow", follow(3)).tick();
        rig.steve(20.5, 64, true, Rig.NETHER).ticks(5);
        assertEquals("RUNNING", rig.status(), "it walks to the portal first");
        assertEquals(Rig.NETHER, rig.state().get("target_dimension"));
        rig.at(bot, 18.5);
        bot.last().done("");
        rig.tick();
        assertEquals("FAILED", rig.status());
        assertEquals("target_left_dimension", rig.state().get("reason"));
    }

    @Test
    void endsWhenThePlaceInTheOldDimensionCannotBeReached() {
        rig.steve(20.5).start("follow", follow(3)).tick();
        rig.steve(20.5, 64, true, Rig.NETHER).tick();
        bot.last().fail("unreachable", "");
        rig.tick();
        assertEquals("target_left_dimension", rig.state().get("reason"));
    }

    @Test
    void goesOnWhenThePlayerComesBackInTime() {
        rig.steve(20.5).start("follow", follow(3)).tick();
        rig.steve(0.5, 64, true, Rig.NETHER).tick();
        rig.steve(24.5).tick();
        bot.last().fail("stuck", "");
        rig.ticks(30);
        assertEquals("RUNNING", rig.status());
        assertNull(rig.state().get("target_dimension"));
    }

    @Test
    void followsInTheDimensionTheBodyIsIn() {
        rig.steve(20.5).start("follow", follow(3)).tick();
        rig.dimensions.put("bot", Rig.NETHER);
        rig.steve(60.5, 80, true, Rig.NETHER).tick();
        assertEquals("RUNNING", rig.status());
        assertEquals(true, rig.state().get("seen"));
    }

    @Test
    void aPlayerNobodyEverSawIsAFailure() {
        rig.steve(500.5).start("follow", follow(3)).tick();
        assertEquals("FAILED", rig.status());
        assertEquals("not_seen", rig.state().get("reason"));
        assertEquals("I can't see steve", rig.state().get("detail"));
        assertTrue(bot.calls().isEmpty());
    }

    @Test
    void theHintIsTheFirstLastSeenPlace() {
        rig.start("follow", Map.of("player", "steve", "distance", 3, "hint", List.of(30, 64, 0))).tick();
        assertEquals(near(30, 3), bot.calls().getFirst().args().getFirst());
        assertEquals(false, rig.state().get("seen"));
    }

    @Test
    void aJumpDoesNotMoveTheGoal() {
        rig.steve(20.5).start("follow", follow(3)).tick();
        rig.steve(28.5, 65.2, false, Rig.OVERWORLD).ticks(10);
        assertEquals(1, bot.calls().size());
        rig.steve(28.5, 64, true, Rig.OVERWORLD).tick();
        assertEquals(near(28, 3), bot.calls().getLast().args().getFirst());
    }

    @Test
    void aFlyerIsFollowedOnTheGround() {
        rig.steve(20.5).start("follow", follow(3)).tick();
        rig.steve(40.5, 90, false, Rig.OVERWORLD).ticks(20);
        assertEquals(near(40, 3), bot.calls().getLast().args().getFirst());
        rig.at(bot, 38.5);
        bot.last().done("");
        rig.tick();
        assertEquals("waiting", rig.state().get("stage"), "right under the player, 26 blocks off");
    }

    @Test
    void aFlyerOverNothingIsTakenAtTheirPlace() {
        rig.at(bot, 170.5);
        rig.steve(200.5, 90, false, Rig.OVERWORLD).start("follow", follow(3)).tick();
        assertEquals(Goal.near(new Cell(200, 90, 0), 3), bot.calls().getLast().args().getFirst());
    }

    @Test
    void aClimberIsWhereTheyAre() {
        rig.world.set(new Cell(20, 66, 0), "minecraft:ladder[facing=north,waterlogged=false]");
        rig.steve(20.5, 66.3, false, Rig.OVERWORLD).start("follow", follow(2)).tick();
        assertEquals(Goal.near(new Cell(20, 66, 0), 2), bot.calls().getFirst().args().getFirst());
    }

    @Test
    void moreBodiesKeepMoreDistance() {
        ScriptedBody second = rig.body("second", 1.5);
        rig.steve(20.5).start("follow", follow(3)).tick();
        assertEquals(near(20, 3), bot.calls().getFirst().args().getFirst());
        assertEquals(near(20, 4), second.calls().getFirst().args().getFirst());
        rig.hub.leave("j", "bot");
        assertFalse(bot.busy());
        rig.ticks(2);
        assertEquals("RUNNING", rig.status());
        assertEquals(1, second.calls().size());
    }

    @Test
    void oneBodysSightIsEverybodys() {
        rig.body("scout", 60.5);
        rig.steve(90.5).start("follow", follow(3)).tick();
        assertEquals(true, rig.state().get("seen"));
        assertEquals(near(90, 3), bot.calls().getFirst().args().getFirst());
    }

    @Test
    void theLastBodyToLeaveEndsIt() {
        rig.steve(20.5).start("follow", follow(3)).tick();
        rig.hub.leave("j", "bot");
        rig.tick();
        assertEquals("FAILED", rig.status());
        assertEquals("no_bodies", rig.state().get("reason"));
        assertFalse(bot.busy());
    }

    @Test
    void cancelStopsTheWalk() {
        rig.steve(20.5).start("follow", follow(3)).tick();
        rig.hub.cancel("j", "stop");
        assertEquals("CANCELLED", rig.status());
        assertEquals("stop", rig.state().get("reason"));
        assertFalse(bot.busy());
    }

    @Test
    void aDeadBodyIsNotAsked() {
        rig.steve(20.5).start("follow", follow(3));
        rig.dimensions.put("bot", null);
        rig.ticks(3);
        assertTrue(bot.calls().isEmpty());
        assertEquals("RUNNING", rig.status());
    }

    @Test
    void aBodyThatStandsStillOnItsWayReadsStalled() {
        rig.steve(20.5).start("follow", follow(3)).ticks(100);
        assertEquals(false, rig.state().get("stalled"));
        rig.tick();
        assertEquals(true, rig.state().get("stalled"));
        assertEquals(100L, rig.state().get("idle_ticks"));
        rig.at(bot, 2.5);
        rig.tick();
        assertEquals(false, rig.state().get("stalled"));
        rig.steve(3.5);
        bot.last().done("");
        rig.ticks(200);
        assertEquals(false, rig.state().get("stalled"), "waiting beside the player is the job");
        assertEquals(0L, rig.state().get("idle_ticks"));
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 9})
    void theDistanceIsTwoToEight(int distance) {
        assertThrows(IllegalArgumentException.class, () -> rig.start("follow", follow(distance)));
    }

    @Test
    void thePlayerIsNeeded() {
        assertThrows(IllegalArgumentException.class, () -> rig.start("follow", Map.of()));
    }

    @Test
    void aSuspendedFollowerIsNotDrivenAndFollowsAgainWhenResumed() {
        rig.steve(20.5).start("follow", follow(3)).tick();
        assertEquals(1, bot.calls().size());
        var stop = Held.by(rig.hub, "defend", "bot");
        rig.tick();
        rig.ticks(5);
        assertEquals(1, bot.calls().size(), "no walk while the guard has the body");
        assertEquals("RUNNING", rig.status());
        stop.cancel();
        rig.tick();
        assertEquals(2, bot.calls().size(), "the walk is planned again");
        assertEquals(near(20, 3), bot.calls().getLast().args().getFirst());
    }
}
