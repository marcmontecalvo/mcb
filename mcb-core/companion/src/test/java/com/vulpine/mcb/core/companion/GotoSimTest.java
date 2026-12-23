package com.vulpine.mcb.core.companion;

import static com.vulpine.mcb.core.companion.Scene.cell;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.sim.SimBody;
import com.vulpine.mcb.core.world.Box;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Going to places and to people, on the real navigator and motors. */
class GotoSimTest {
    private final Scene scene = new Scene(cell(5, 64, 0));

    private Scene to(int x, int y, int z) {
        return scene.go(Map.of("pos", List.of(x, y, z)));
    }

    private void ends(String status, int withinTicks) {
        for (int i = 0; i < withinTicks && scene.status().equals("RUNNING"); i++) scene.ticks(1);
        assertEquals(status, scene.status(), scene::toString);
        for (SimBody body : scene.sim.bodies()) assertFalse(body.busy());
    }

    @Test
    void toAPlace() {
        SimBody bot = scene.bot("bot", 0, 0);
        to(60, 64, 3);
        ends("DONE", 400);
        assertTrue(bot.pose().distanceTo(cell(60, 64, 3)) <= 3, scene::toString);
        assertEquals("arrived", scene.state().get("stage"));
    }

    @Test
    void toAPlaceItStandsAt() {
        scene.bot("bot", 0, 0);
        to(1, 64, 0);
        ends("DONE", 5);
    }

    @Test
    void severalToOnePlace() {
        for (int i = 0; i < 4; i++) scene.bot("bot" + i, -i, 0);
        to(40, 64, 0);
        ends("DONE", 400);
        assertEquals(4, scene.state().get("done"));
    }

    @Test
    void toAPlaceNobodyCanReach() {
        scene.world.fill(Box.of(cell(28, 64, -2), cell(32, 68, 2)), "minecraft:bedrock");
        scene.bot("bot", 0, 0);
        scene.go(Map.of("pos", List.of(30, 66, 0)));
        ends("FAILED", 2400);
        assertEquals("ended", scene.state().get("stage"));
        assertEquals("unreachable", scene.state().get("reason"), scene::toString);
    }

    @Test
    void toSomeoneOnTheMove() {
        SimBody bot = scene.bot("bot", 0, 0);
        scene.walk(10, cell(40, 64, 0), cell(20, 64, 8));
        scene.go(Map.of("player", "steve"));
        ends("DONE", 600);
        assertTrue(scene.gap(bot) <= 4, scene::toString);
    }

    @Test
    void aWalkingPlayerIsKeptUpWithOnTheWay() {
        SimBody bot = scene.bot("bot", 0, 0);
        long there = 10;
        for (int x = 6; x <= 118; x++, there += x % 4 == 0 ? 4 : 5) scene.steve.at(there).moveTo(cell(x, 64, 0));
        for (int i = 0; i < 150; i++) scene.sim.step();
        scene.go(Map.of("player", "steve"));
        double start = scene.gap(bot);
        // The way there is priced and searched over some ticks before the first step (the server used to freeze for it).
        long asked = scene.sim.tick();
        double stood = bot.pose().x();
        while (bot.pose().x() < stood + 0.5 && scene.sim.tick() < asked + 60) scene.ticks(1);
        assertTrue(scene.sim.tick() - asked <= 20, "set off after " + (scene.sim.tick() - asked) + " ticks " + scene);
        double off = scene.gap(bot);
        scene.clear();
        while (scene.sim.tick() < there && scene.status().equals("RUNNING")) scene.ticks(1);
        // Someone chasing a friend who walks steadily closes the gap; it must not open past where the walk began.
        assertTrue(scene.furthest.get("bot") <= off + 0.5, "set off at " + off + " " + scene);
        assertTrue(scene.gap(bot) <= start / 2, "started " + start + " " + scene);
    }

    @Test
    void aPlayerWhoWalksOffJustAsItGetsThereIsGoneAfter() {
        SimBody bot = scene.bot("bot", 3, 0);
        assertTrue(scene.gap(bot) <= 2, scene::toString);
        long there = scene.walk(2, cell(40, 64, 0));
        scene.go(Map.of("player", "steve"));
        while (scene.status().equals("RUNNING") && scene.sim.tick() < there + 400) scene.ticks(1);
        // Beside someone as they set off is not there yet: whoever was asked over ends up where the other one stops
        // (live run 20261206T050233181566Z ended at once and was 16.9 blocks behind when the player stopped).
        assertEquals("DONE", scene.status(), scene::toString);
        assertTrue(scene.sim.tick() >= there, "ended at " + scene.sim.tick() + " before " + there + " " + scene);
        assertTrue(scene.gap(bot) <= 4, scene::toString);
    }

    @Test
    void someoneStandingNextToItIsReachedAtOnce() {
        scene.bot("bot", 3, 0);
        scene.go(Map.of("player", "steve"));
        ends("DONE", 40);
    }

    @Test
    void stoppedOnTheWay() {
        SimBody bot = scene.bot("bot", 0, 0);
        to(60, 64, 3).ticks(40);
        scene.sim.hub().stop("bot", "stop");
        assertEquals("CANCELLED", scene.status());
        assertFalse(bot.busy());
    }
}
