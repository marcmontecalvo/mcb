package com.vulpine.mcb.core.sim;

import static com.vulpine.mcb.core.sim.T.c;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.world.Cell;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Into the bowl of a composter or a cauldron a body drops, and out of it a jump gets it, less than a block high. In the giant base the only way
 * out of a furnace aisle goes over a row of composters: a bot stood shut in behind them (live, December 31).
 */
class BowlsTest {
    private static final String HOPPER = "minecraft:hopper[enabled=true,facing=down]";

    /** A bench one block up between two walls, with {@code row} set into it from x 1 on. */
    private static Simulation aisle(String... row) {
        Simulation sim = T.flat();
        for (int x = -2; x <= 7; x++) {
            sim.world().set(c(x, 1, 0), "minecraft:oak_planks");
            for (int y = 1; y <= 6; y++) for (int z : new int[] {-1, 1}) sim.world().set(c(x, y, z), "minecraft:white_concrete");
        }
        for (int i = 0; i < row.length; i++) sim.world().set(c(i + 1, 1, 0), row[i]);
        return sim;
    }

    private static void walks(Simulation sim, SimBody b, Cell to) {
        Action walk = b.goTo(Goal.standOn(to), WalkRules.OPEN);
        for (int i = 0; i < 400 && walk.status() == Action.Status.RUNNING; i++) sim.step();
        assertEquals(Action.Status.DONE, walk.status(), walk.reason() + " " + walk.detail() + " at " + b.pose());
        assertEquals(to, b.feet());
    }

    @ParameterizedTest
    @ValueSource(strings = {"minecraft:composter[level=0]", "minecraft:composter[level=8]", "minecraft:cauldron", "minecraft:water_cauldron[level=3]"})
    void theWayGoesThroughABowl(String bowl) {
        Simulation sim = aisle(bowl);
        walks(sim, sim.addBody("a", c(0, 2, 0)), c(4, 2, 0));
    }

    @ParameterizedTest
    @ValueSource(strings = {"minecraft:composter[level=0]", "minecraft:cauldron"})
    void outOfABowlABodyGets(String bowl) {
        Simulation sim = aisle(bowl, bowl);
        SimBody b = sim.addBody("a", c(0, 2, 0));
        b.setPose(1.5, bowl.contains("cauldron") ? 1.25 : 1.125, 0.5);
        walks(sim, b, c(4, 2, 0));
    }

    /** As in the base: from hopper to hopper, over the composter and onto the block behind. */
    @ParameterizedTest
    @ValueSource(strings = {"minecraft:composter[level=0]", "minecraft:cauldron"})
    void fromHoppersTheWayGoesThroughABowl(String bowl) {
        Simulation sim = aisle(HOPPER, HOPPER, bowl);
        SimBody b = sim.addBody("a", c(0, 2, 0));
        b.setPose(1.5, 1.6875, 0.5);
        walks(sim, b, c(5, 2, 0));
        walks(sim, b, c(0, 2, 0));
    }

    /**
     * Water runs over the composters of the base's furnace aisle: a bot dropped into one, and with the water over its feet no step out of there
     * counted as possible (live, January 1: it was let go there five times).
     */
    @ParameterizedTest
    @ValueSource(ints = {0, 4})
    void outOfABowlUnderRunningWaterABodyGets(int to) {
        Simulation sim = aisle("minecraft:composter[level=0]");
        sim.world().set(c(0, 2, 0), "minecraft:water[level=1]");
        sim.world().set(c(1, 2, 0), "minecraft:water[level=2]");
        sim.world().set(c(2, 2, 0), "minecraft:water[level=3]");
        SimBody b = sim.addBody("a", c(-1, 2, 0));
        b.setPose(1.5, 1.125, 0.5);
        walks(sim, b, c(to, 2, 0));
    }

    /** As the two bots of the tower sat: scaffolding beside the cauldron, and more of it hanging over the floor there. */
    @ParameterizedTest
    @ValueSource(ints = {2, 3})
    void outOfABowlIntoTheScaffoldingBeside(int from) {
        Simulation sim = aisle("minecraft:cauldron");
        for (int y = 2; y <= 5; y++) sim.world().set(c(0, y, 0), "minecraft:scaffolding[bottom=false,distance=0,waterlogged=false]");
        for (int y = from; y <= 5; y++) sim.world().set(c(2, y, 0), "minecraft:scaffolding[bottom=" + (from > 2 && y == from) + ",distance=" + (from > 2 ? 2 : 0) + ",waterlogged=false]");
        sim.world().set(c(1, 5, 0), "minecraft:scaffolding[bottom=true,distance=1,waterlogged=false]");
        SimBody b = sim.addBody("a", c(-1, 2, 0));
        b.setPose(1.5, 1.25, 0.5);
        walks(sim, b, c(4, 2, 0));
    }

    /**
     * A little off its middle a body rests on the rim of a hopper: it is there all the same. Walks to hoppers in the base ended as failed with the
     * body standing on them (January 1).
     */
    @Test
    void onItsRimABodyHasComeToTheHopper() {
        Simulation sim = aisle(HOPPER, HOPPER);
        SimBody b = sim.addBody("a", c(0, 2, 0));
        b.setPose(2.6, 2, 0.6);
        Action walk = b.goTo(Goal.standOn(c(2, 1, 0)), WalkRules.OPEN);
        for (int i = 0; i < 200 && walk.status() == Action.Status.RUNNING; i++) sim.step();
        assertEquals(Action.Status.DONE, walk.status(), walk.reason() + " " + walk.detail() + " at " + b.pose());
    }

    /**
     * Onto a hopper from the floor beside it a body comes at the height of its rim, and drops into the bowl only right over the middle. In the base
     * it went back and forth there until the step counted as failed (January 1).
     */
    @ParameterizedTest
    @ValueSource(doubles = {.3, .4, .5, .6, .7})
    void overTheRimsOfHoppersTheWalkGoesOn(double z) {
        Simulation sim = aisle(HOPPER, HOPPER, HOPPER, HOPPER);
        SimBody b = sim.addBody("a", c(0, 2, 0));
        b.setPose(.3, 2, z);
        Action walk = b.goTo(Goal.standOn(c(3, 1, 0)), WalkRules.OPEN);
        int ticks = 0;
        for (; ticks < 400 && walk.status() == Action.Status.RUNNING; ticks++) sim.step();
        assertEquals(Action.Status.DONE, walk.status(), walk.reason() + " " + walk.detail() + " at " + b.pose());
        assertTrue(ticks < 60, ticks + " ticks for three steps");
    }
}
