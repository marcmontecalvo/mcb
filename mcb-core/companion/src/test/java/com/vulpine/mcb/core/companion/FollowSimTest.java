package com.vulpine.mcb.core.companion;

import static com.vulpine.mcb.core.companion.Scene.cell;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.sim.SimBody;
import com.vulpine.mcb.core.sim.SimHuman;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Companions behind a person who walks, jumps, teleports, logs out, and takes water, ladders and doors. */
class FollowSimTest {
    private final Scene scene = new Scene(cell(5, 64, 0));

    private void near(SimBody bot, double distance) {
        assertTrue(scene.gap(bot) <= distance, scene::toString);
        assertEquals("RUNNING", scene.status(), scene::toString);
    }

    @Test
    void aWalkerIsFollowedWithoutFallingBack() {
        SimBody bot = scene.bot("bot", 0, 0);
        long there = scene.walk(10, cell(100, 64, 0));
        scene.follow(3).until(there).ticks(40);
        near(bot, 4);
        assertTrue(scene.furthest.get("bot") <= 8, scene::toString);
        assertTrue(scene.longestStop.get("bot") <= 10, scene::toString);
        assertEquals("waiting", scene.state().get("stage"));
    }

    /** The follow qualification course: a leader walks a polyline with a pause at each corner, and the gaps are reported. */
    @Test
    void aLeaderWalkingACourseWithPausesIsReportedOnByGap() {
        SimBody bot = scene.bot("bot", 0, 0);
        long tick = scene.walk(10, cell(30, 64, 0));
        tick = scene.walkFrom(cell(30, 64, 0), tick + 60, cell(30, 64, 12));
        tick = scene.walkFrom(cell(30, 64, 12), tick + 60, cell(5, 64, 12));
        scene.follow(3).until(tick + 40).ticks(0);
        double mean = scene.meanGap("bot");
        assertTrue(mean > 0 && mean <= 5, "mean gap " + mean + ": " + scene);
        assertTrue(mean <= scene.furthest.get("bot"), scene::toString);
        assertEquals(0, scene.ticksBeyond("bot", 8), scene::toString);
        assertTrue(scene.ticksBeyond("bot", 0.5) > 0, "a follower is always some way behind");
        scene.clear();
        assertEquals(0, scene.meanGap("bot"));
        assertEquals(0, scene.ticksBeyond("bot", 0.5));
        near(bot, 4);
    }

    @Test
    void corneringIsFollowed() {
        SimBody bot = scene.bot("bot", 0, 0);
        long there = scene.walk(10, cell(20, 64, 0), cell(20, 64, 8), cell(5, 64, 8), cell(5, 64, -8), cell(40, 64, -8));
        scene.follow(2).until(there).ticks(40);
        near(bot, 3);
        assertTrue(scene.furthest.get("bot") <= 8, scene::toString);
        assertTrue(scene.longestStop.get("bot") <= 10, scene::toString);
    }

    @Test
    void jumpsDoNotDisturbTheWalk() {
        SimBody bot = scene.bot("bot", 0, 0);
        long tick = 10;
        for (int x = 6; x <= 50; x++, tick += Scene.WALK_TICKS) {
            if (x % 3 == 0) scene.steve.at(tick).hoverAt(cell(x, 65, 0));
            else scene.steve.at(tick).moveTo(cell(x, 64, 0));
        }
        scene.follow(3).until(tick).ticks(40);
        near(bot, 4.2);
        assertTrue(scene.furthest.get("bot") <= 8, scene::toString);
        assertEquals("", scene.state().get("last_walk_reason"), scene::toString);
    }

    @Test
    void someoneWhoTeleportsIsFollowedToWhereTheyAre() {
        SimBody bot = scene.bot("bot", 0, 0);
        scene.steve.at(60).moveTo(cell(45, 64, 4)).at(65).moveTo(cell(5, 64, -6)).at(100).moveTo(cell(50, 64, 6));
        scene.follow(3).ticks(110);
        assertEquals("following", scene.state().get("stage"), scene::toString);
        scene.ticks(250);
        near(bot, 4);
    }

    @Test
    void someoneWhoTeleportsFarAwayIsWaitedForWhereTheyWere() {
        SimBody bot = scene.bot("bot", 0, 0);
        scene.walk(10, cell(20, 64, 0));
        scene.steve.at(90).moveTo(cell(110, 64, 0)).at(600).moveTo(cell(30, 64, 5));
        scene.follow(3).ticks(400);
        assertEquals("lost sight", scene.state().get("stage"), scene::toString);
        assertTrue(Math.abs(bot.pose().x() - 20.5) <= 4, scene::toString);
        scene.ticks(400);
        near(bot, 4);
    }

    @Test
    void someoneWhoLogsOutIsWaitedForAndFollowedAgain() {
        SimBody bot = scene.bot("bot", 0, 0);
        scene.walk(10, cell(20, 64, 0));
        scene.steve.at(100).logout().at(500).moveTo(cell(30, 64, -4));
        scene.follow(3).ticks(450);
        assertEquals("lost sight", scene.state().get("stage"), scene::toString);
        assertEquals(false, scene.state().get("online"));
        assertFalse(bot.busy());
        scene.ticks(200);
        near(bot, 4);
    }

    @Test
    void someoneWhoLeavesTheDimensionEndsItWhereTheyLeft() {
        SimBody bot = scene.bot("bot", 0, 0);
        scene.walk(10, cell(30, 64, 0));
        scene.steve.at(150).enter("minecraft:the_nether", cell(4, 64, 0));
        scene.follow(3).ticks(300);
        assertEquals("FAILED", scene.status(), scene::toString);
        assertEquals("target_left_dimension", scene.state().get("reason"));
        assertTrue(Math.abs(bot.pose().x() - 30.5) <= 5, scene::toString);
        assertFalse(bot.busy());
    }

    @Test
    void throughWater() {
        SimBody bot = scene.bot("bot", 0, 0);
        scene.world.fill(Box.of(cell(12, 61, -10), cell(18, 63, 10)), Scene.WATER);
        long there = scene.walk(10, cell(40, 64, 0));
        scene.follow(3).until(there).ticks(150);
        near(bot, 4);
        assertEquals(20, bot.vitals().health());
    }

    @Test
    void someoneSwimmingIsFollowedIntoTheWater() {
        SimBody bot = scene.bot("bot", 0, 0);
        scene.world.fill(Box.of(cell(12, 61, -10), cell(60, 63, 10)), Scene.WATER);
        long tick = scene.walk(10, cell(11, 64, 0));
        for (int x = 12; x <= 30; x++, tick += 9) scene.steve.at(tick).hoverAt(cell(x, 63, 0));
        scene.follow(3).until(tick).ticks(200);
        near(bot, 4.5);
    }

    @Test
    void upALadder() {
        SimBody bot = scene.bot("bot", 0, 0);
        scene.world.fill(Box.of(cell(20, 64, -10), cell(40, 70, 10)), Scene.STONE);
        for (int y = 64; y <= 70; y++) scene.world.set(cell(19, y, 0), "minecraft:ladder[facing=west,waterlogged=false]");
        long tick = scene.walk(10, cell(19, 64, 0));
        for (int y = 65; y <= 70; y++, tick += 8) scene.steve.at(tick).hoverAt(cell(19, y, 0));
        scene.steve.at(tick).moveTo(cell(20, 71, 0));
        for (int x = 21; x <= 35; x++) scene.steve.at(tick += Scene.WALK_TICKS).moveTo(cell(x, 71, 0));
        scene.follow(3).until(tick).ticks(300);
        near(bot, 4);
        assertEquals(Set.of(), scene.edits, "nothing dug or built: the ladder is the way");
    }

    @Test
    void throughADoor() {
        SimBody bot = scene.bot("bot", 0, 0);
        scene.world.fill(Box.of(cell(20, 64, -10), cell(20, 67, 10)), "minecraft:obsidian");
        scene.world.set(cell(20, 64, 0), door("lower")).set(cell(20, 65, 0), door("upper"));
        long there = scene.walk(10, cell(40, 64, 0));
        scene.follow(3).until(there).ticks(200);
        near(bot, 4);
        assertEquals(Scene.STONE, scene.world.state(cell(20, 63, 0)));
        assertEquals("minecraft:obsidian", scene.world.state(cell(20, 64, 1)));
    }

    private static String door(String half) {
        return "minecraft:oak_door[facing=east,half=" + half + ",hinge=left,open=false,powered=false]";
    }

    @Test
    void twoFollowersDoNotBlockEachOther() {
        SimBody first = scene.bot("first", 0, 0), second = scene.bot("second", -1, 0);
        long there = scene.walk(10, cell(40, 64, 0), cell(10, 64, 0), cell(60, 64, 6));
        scene.follow(2).until(there).ticks(60);
        near(first, 3);
        near(second, 4);
        for (SimBody body : scene.sim.bodies()) assertTrue(scene.furthest.get(body.id()) <= 10, scene::toString);
        for (SimBody body : scene.sim.bodies()) assertTrue(scene.longestStop.get(body.id()) <= 20, scene::toString);
    }

    /** One block wide: whoever is in front when the person turns round has to be walked back by the other. */
    @Test
    void twoFollowersInANarrowCorridor() {
        scene.world.fill(Box.of(cell(15, 64, -10), cell(70, 67, 10)), "minecraft:bedrock");
        scene.world.fill(Box.of(cell(15, 64, 0), cell(70, 66, 0)), "minecraft:air");
        SimBody first = scene.bot("first", 0, 0), second = scene.bot("second", -1, 0);
        long there = scene.walk(10, cell(50, 64, 0));
        scene.follow(2).until(there).ticks(60);
        near(first, 3);
        near(second, 4.5);
        there = scene.walk(there + 70, cell(5, 64, 0), cell(0, 64, 6));
        scene.until(there).ticks(150);
        near(first, 3);
        near(second, 4);
    }

    @Test
    void stopEndsAWalkWhereItIs() {
        SimBody bot = scene.bot("bot", 0, 0);
        scene.steve.at(1).moveTo(cell(60, 64, 0));
        scene.follow(3).ticks(60);
        assertTrue(bot.busy());
        scene.sim.hub().stop("bot", "stop");
        assertEquals("CANCELLED", scene.status());
        assertFalse(bot.busy());
        scene.ticks(10);
        Cell rest = bot.feet();
        scene.ticks(100);
        assertEquals(rest, bot.feet());
        assertTrue(bot.pose().onGround());
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 2, 5, 9, 14})
    void stopEndsAnEditOnTheWayAndNothingMoreChanges(int later) {
        SimBody bot = scene.bot("bot", 0, 0);
        scene.world.fill(Box.of(cell(10, 60, -10), cell(13, 75, 10)), Scene.STONE);
        scene.steve.at(1).moveTo(cell(30, 64, 0));
        scene.follow(3);
        for (int i = 0; i < 400 && scene.edits.size() == 0; i++) scene.ticks(1);
        assertTrue(scene.edits.size() > 0, "it digs or builds its way: " + scene);
        scene.ticks(later);
        scene.sim.hub().stop("bot", "stop");
        assertFalse(bot.busy());
        int then = scene.edits.size();
        scene.ticks(100);
        assertEquals(then, scene.edits.size(), scene::toString);
        assertTrue(bot.pose().onGround(), scene::toString);
        assertEquals(20, bot.vitals().health());
    }

    @Test
    void aPersonInAnotherDimensionIsSeenAgainWhenBack() {
        SimBody bot = scene.bot("bot", 0, 0);
        scene.steve.at(5).moveTo(cell(50, 64, 0)).at(30).enter("minecraft:the_nether", cell(0, 64, 0))
            .at(60).moveTo(cell(20, 64, 4));
        scene.follow(3).ticks(50);
        assertEquals("minecraft:the_nether", scene.state().get("target_dimension"), scene::toString);
        scene.ticks(200);
        near(bot, 4);
        assertEquals(SimHuman.OVERWORLD, scene.steve.dimension().orElseThrow());
    }
}
