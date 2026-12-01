package com.vulpine.mcb.core.sim;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.Vitals;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class NavigatorSimulationTest {
    private static final String STONE = "minecraft:stone";

    @Test
    void followsANearGoalWithContinuousMovement() {
        var sim = new Simulation(new SimWorld().fill(new Box(new Cell(-2, 0, -2), new Cell(12, 0, 2)), STONE));
        var body = sim.addBody("walker", new Cell(0, 1, 0));
        var goal = Goal.near(new Cell(8, 1, 0), 1);
        var action = body.goTo(goal);
        sim.step();
        assertTrue(body.pose().x() > .5 && body.pose().x() < 1.5);
        sim.runUntil(s -> action.status().terminal(), 200);
        assertEquals(Action.Status.DONE, action.status(), action::detail);
        assertTrue(goal.contains(body.feet()));
        assertTrue(body.pose().onGround());
    }

    @Test
    void anIdleBodyLandsAndTakesFallDamage() {
        var ground = new Cell(0, 0, 0);
        var world = new SimWorld().set(ground, STONE);
        var sim = new Simulation(world);
        var body = sim.addBody("faller", ground.offset(0, 1, 0)).vitals(new Vitals(20, 20, 10, 0));
        body.setFeet(ground.offset(0, 8, 0));
        sim.runUntil(s -> body.pose().onGround(), 100);
        assertEquals(ground.offset(0, 1, 0), body.feet());
        assertEquals(16, body.vitals().health());
    }
}
