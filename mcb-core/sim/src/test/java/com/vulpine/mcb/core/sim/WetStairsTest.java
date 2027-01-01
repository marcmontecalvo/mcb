package com.vulpine.mcb.core.sim;

import static com.vulpine.mcb.core.sim.T.c;
import static org.junit.jupiter.api.Assertions.assertEquals;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.world.Cell;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * A shallow basin of waterlogged slabs with stairs round it, as in the hall of the giant base. On the low half of a stair, against its high half,
 * six of ten bots stood for half an hour and no step was safe to them (live, January 1).
 */
class WetStairsTest {
    private static Simulation basin(boolean wet) {
        Simulation sim = T.flat();
        String w = ",waterlogged=" + wet + "]";
        for (int x = -6; x <= 6; x++) for (int z = -6; z <= 7; z++) {
            String s = "minecraft:stone_bricks";
            if (x >= -3 && x <= 3) {
                if (z == 0) s = "minecraft:stone_brick_stairs[facing=north,half=bottom,shape=straight" + w;
                if (z == 1 || z == 2) s = "minecraft:stone_brick_slab[type=bottom" + w;
                if (z == 3) s = "minecraft:stone_brick_stairs[facing=south,half=bottom,shape=straight" + w;
            }
            sim.world().set(c(x, 1, z), s);
        }
        return sim;
    }

    /** Pressed against the high half a body stands a hair before the middle: none of its corners is over the top. */
    @ParameterizedTest
    @CsvSource({"true,0.72,3.19999998807907,-5,3", "true,0.41,3.19999998807907,-5,2", "true,0.72,3.19999998807907,1,5", "true,0.5,0.80000001192093,5,2", "false,0.72,3.19999998807907,-5,3"})
    void fromTheLowHalfOfAStairTheWayGoesOn(boolean wet, double x, double z, int toX, int toZ) {
        Simulation sim = basin(wet);
        SimBody b = sim.addBody("a", c(0, 2, 5));
        b.setPose(x, 1.5, z);
        Cell to = c(toX, 2, toZ);
        Action walk = b.goTo(Goal.standOn(to), WalkRules.OPEN);
        for (int i = 0; i < 200 && walk.status() == Action.Status.RUNNING; i++) sim.step();
        assertEquals(Action.Status.DONE, walk.status(), walk.reason() + " " + walk.detail() + " at " + b.pose());
    }

    /** From the middle of the slabs every walk was refused, for hours: no stance there, and none beside it (live base, January 1). */
    @ParameterizedTest
    @CsvSource({"0.5,1.5,-5,4", "0.5,2.0,5,1", "-0.5,2.5,0,-4", "2.5,1.5,0,6"})
    void fromTheMiddleOfTheBasinTheWayGoesOn(double x, double z, int toX, int toZ) {
        Simulation sim = basin(true);
        SimBody b = sim.addBody("a", c(0, 2, 5));
        b.setPose(x, 1.5, z);
        Action walk = b.goTo(Goal.standOn(c(toX, 2, toZ)), WalkRules.OPEN);
        for (int i = 0; i < 300 && walk.status() == Action.Status.RUNNING; i++) sim.step();
        assertEquals(Action.Status.DONE, walk.status(), walk.reason() + " " + walk.detail() + " at " + b.pose());
    }
}
