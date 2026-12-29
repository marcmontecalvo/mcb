package com.vulpine.mcb.core.sim;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import org.junit.jupiter.api.Test;

/** A body walks a one-wide strip of powder snow, too long to jump, in leather boots, and the planner refuses it without them. */
class PowderSnowWalkTest {
    private static Simulation strip() {
        var world = new SimWorld().fill(new Box(new Cell(-1, 0, -1), new Cell(12, 0, 1)), "minecraft:stone")
            .fill(new Box(new Cell(-1, 1, -1), new Cell(12, 3, -1)), "minecraft:stone")
            .fill(new Box(new Cell(-1, 1, 1), new Cell(12, 3, 1)), "minecraft:stone")
            .fill(new Box(new Cell(4, 0, 0), new Cell(7, 0, 0)), "minecraft:powder_snow");
        return new Simulation(world);
    }

    @Test
    void leatherBootsCarryABodyAcrossPowderSnow() {
        var sim = strip();
        var body = sim.addBody("walker", new Cell(0, 1, 0));
        body.worn().put("boots", "minecraft:leather_boots");
        var goal = Goal.near(new Cell(10, 1, 0), 1);
        var action = body.goTo(goal);
        sim.runUntil(s -> action.status().terminal(), 400);
        assertEquals(Action.Status.DONE, action.status(), action.detail() + " at " + body.pose().x() + "," + body.pose().y());
        assertTrue(goal.contains(body.feet()));
    }

    @Test
    void withoutBootsThePlannerWillNotSendTheBodyIn() {
        var sim = strip();
        var body = sim.addBody("walker", new Cell(0, 1, 0));
        var action = body.goTo(Goal.near(new Cell(10, 1, 0), 1));
        sim.runUntil(s -> action.status().terminal(), 400);
        assertFalse(action.status() == Action.Status.DONE, "walked through powder snow bare-footed");
    }

    @Test
    void theConditionReportsLeatherAndFreezeTicks() {
        var sim = strip();
        var body = sim.addBody("walker", new Cell(3, 1, 0));
        sim.step();
        assertFalse(body.health().condition(body.physics()).frost().leatherBoots());
    }

    @Test
    void aBodyFallenIntoPowderSnowClimbsOutToItsGoal() {
        // A body stands on a stone pillar in a pit of powder snow; the pillar goes and the body drops in.
        var world = new SimWorld().fill(new Box(new Cell(-2, 0, -4), new Cell(8, 0, 4)), "minecraft:stone")
            .fill(new Box(new Cell(2, 1, -1), new Cell(4, 3, 1)), "minecraft:powder_snow")
            .fill(new Box(new Cell(3, 1, 0), new Cell(3, 3, 0)), "minecraft:stone");
        var sim = new Simulation(world);
        var body = sim.addBody("walker", new Cell(3, 4, 0));
        sim.step();
        world.fill(new Box(new Cell(3, 1, 0), new Cell(3, 3, 0)), "minecraft:powder_snow");
        for (int i = 0; i < 40; i++) sim.step();
        assertTrue(body.physics().powderSnow().inPowderSnow(), "the body is in the snow");
        var goal = Goal.near(new Cell(7, 1, 0), 1);
        var action = body.goTo(goal);
        sim.runUntil(s -> action.status().terminal(), 600);
        assertEquals(Action.Status.DONE, action.status(), action.detail() + " at " + body.pose().x() + "," + body.pose().y() + "," + body.pose().z()
            + " frozen=" + body.physics().powderSnow().ticksFrozen());
        assertTrue(goal.contains(body.feet()));
    }
}
