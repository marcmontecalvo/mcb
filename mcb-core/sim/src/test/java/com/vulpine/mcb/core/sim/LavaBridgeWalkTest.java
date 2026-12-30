package com.vulpine.mcb.core.sim;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Across the Nether's lava seas and gaps on blocks out of the bag, as a player bridges them: never a foot in the lava. */
class LavaBridgeWalkTest {
    private static final String ROCK = "minecraft:netherrack", LAVA = "minecraft:lava[level=0]", BEDROCK = "minecraft:bedrock";
    private static final int FLOOR = 31;

    /** Two shores of netherrack {@code width} apart, the ground at {@link #FLOOR}, with lava between them from {@code surface}
     *  down, shut in by bedrock: there is no way round. */
    private static SimWorld sea(int width, int surface) {
        int far = width + 24;
        var world = new SimWorld(Box.of(new Cell(-24, 0, -40), new Cell(width + 24, 90, 40))).dimension(SimHuman.NETHER)
            .fill(Box.of(new Cell(-24, 0, -40), new Cell(width + 24, 19, 40)), BEDROCK)
            .fill(Box.of(new Cell(-24, 20, -40), new Cell(0, FLOOR, 40)), ROCK)
            .fill(Box.of(new Cell(width + 1, 20, -40), new Cell(width + 24, FLOOR, 40)), ROCK)
            .fill(Box.of(new Cell(1, 20, -40), new Cell(width, surface, 40)), LAVA);
        for (int x : new int[] {-24, far}) world.fill(Box.of(new Cell(x, 0, -40), new Cell(x, 90, 40)), BEDROCK);
        for (int z : new int[] {-40, 40}) world.fill(Box.of(new Cell(-24, 0, z), new Cell(far, 90, z)), BEDROCK);
        return world.fill(Box.of(new Cell(-24, 90, -40), new Cell(far, 90, 40)), BEDROCK);
    }

    private static void crosses(SimWorld world, int width, int blocks, long ticks) {
        var sim = new Simulation(world);
        var log = new StringBuilder();
        sim.onNavigation((id, e) -> log.append(e).append('\n'));
        SimBody body = sim.addBody("bot", new Cell(-8, FLOOR + 1, 0), Map.of(ROCK, blocks, "minecraft:diamond_pickaxe", 1));
        Action walk = body.goTo(Goal.near(new Cell(width + 8, FLOOR + 1, 0), 2), WalkRules.OPEN);
        for (long t = 0; t < ticks && walk.status() == Action.Status.RUNNING; t++) {
            sim.step();
            assertFalse(body.travel().physics().inLava(), () -> "in the lava at " + body.pose() + "\n" + tail(log));
        }
        assertEquals(Action.Status.DONE, walk.status(), () -> walk.reason() + " " + walk.detail() + " at " + body.pose() + " tick " + sim.tick() + "\n" + tail(log));
    }

    private static String tail(StringBuilder log) { return log.substring(Math.max(0, log.length() - 4000)); }

    @ParameterizedTest
    @ValueSource(ints = {1, 2, 3, 5, 12, 30, 60, 100})
    void aLavaSeaLevelWithTheShoreIsBridged(int width) {
        crosses(sea(width, FLOOR), width, 256, 4000);
    }

    @ParameterizedTest
    @ValueSource(ints = {5, 30, 100})
    void aCliffHighOverTheLavaIsBridgedToTheOtherSide(int width) {
        crosses(sea(width, 21), width, 256, 4000);
    }

    @Test
    void aNarrowGapOverLavaIsJumpedWithNoBlocksAtAll() {
        crosses(sea(2, 25), 2, 1, 400);
    }
}
