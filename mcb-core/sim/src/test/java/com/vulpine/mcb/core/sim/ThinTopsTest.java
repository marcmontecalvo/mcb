package com.vulpine.mcb.core.sim;

import static com.vulpine.mcb.core.sim.T.c;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.world.Cell;
import org.junit.jupiter.api.Test;

/**
 * Two lightning rods lying side by side on a sideboard (the live tower, December 30): a bot walked from the top of one to
 * the top of the other, fell in between, where it just fits, and had no walk out. After 45 s it left the crew.
 */
class ThinTopsTest {
    /** The sideboard one up along a wall, with the rods on it at x 1 and x 2. */
    private static Simulation sideboard() {
        Simulation sim = T.flat();
        for (int x = -1; x <= 4; x++) {
            sim.world().set(c(x, 1, 0), "minecraft:oak_planks");
            for (int y = 1; y <= 6; y++) sim.world().set(c(x, y, -1), "minecraft:white_concrete");
        }
        sim.world().set(c(1, 2, 0), "minecraft:lightning_rod[facing=south]");
        sim.world().set(c(2, 2, 0), "minecraft:lightning_rod[facing=south]");
        return sim;
    }

    private static void walks(Simulation sim, SimBody b, Cell to) {
        Action walk = b.goTo(Goal.standOn(to), WalkRules.OPEN);
        for (int i = 0; i < 400 && walk.status() == Action.Status.RUNNING; i++) sim.step();
        assertEquals(Action.Status.DONE, walk.status(), walk.reason() + " " + walk.detail() + " at " + b.pose());
        assertEquals(to, b.feet());
    }

    @Test
    void aBodyBetweenTwoRodsWalksOutTheOpenSide() {
        Simulation sim = sideboard();
        SimBody b = sim.addBody("a", c(3, 2, 0));
        b.setPose(1.93, 2, 0.5);
        walks(sim, b, c(4, 2, 0));
    }

    @Test
    void aBodyOnARodDoesNotFallInBetweenThem() {
        Simulation sim = sideboard();
        SimBody b = sim.addBody("a", c(3, 2, 0));
        b.setPose(1.9, 2.625, 0.5);
        Action walk = b.goTo(Goal.standOn(c(3, 2, 0)), WalkRules.OPEN);
        for (int i = 0; i < 400 && walk.status() == Action.Status.RUNNING; i++) {
            sim.step();
            var p = b.pose();
            assertTrue(p.y() != 2 || p.x() < 1.8 || p.x() > 2.2 || p.z() > .9, "in between at " + p);
        }
        assertEquals(Action.Status.DONE, walk.status(), walk.reason() + " " + walk.detail() + " at " + b.pose());
    }

    /** Pressed against the rod of a brewing stand, on its low foot: it gets off to every side, past the rod as well (the live tower, January 1). */
    @Test
    void aBodyOnTheFootOfABrewingStandGetsOffToEverySide() {
        for (Cell to : new Cell[] {c(3, 2, 0), c(-1, 2, 0), c(1, 1, 2)}) {
            Simulation sim = sideboard();
            sim.world().set(c(1, 2, 0), "minecraft:brewing_stand[has_bottle_0=false,has_bottle_1=false,has_bottle_2=false]");
            sim.world().set(c(2, 2, 0), "minecraft:air");
            SimBody b = sim.addBody("a", c(0, 2, 0));
            b.setPose(1.1375, 2.125, 0.5);
            walks(sim, b, to);
        }
    }
}
