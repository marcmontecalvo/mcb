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

    /** As live: 63 nodes a tick, so a long search keeps the body waiting for the same ticks on every machine. */
    @Test
    void aPlanTakesTheTicksTheLiveBudgetGivesIt() {
        var world = new SimWorld().fill(new Box(new Cell(-30, 0, -30), new Cell(40, 0, 30)), STONE)
            .fill(new Box(new Cell(6, 1, -25), new Cell(6, 4, 25)), "minecraft:bedrock"); // a wall to search round
        var sim = new Simulation(world);
        var body = sim.addBody("walker", new Cell(0, 1, 0));
        long[] at = new long[2];
        int[] expanded = {0};
        sim.onNavigation((id, e) -> {
            if (e.name().equals("plan_accepted") && at[0] == 0) at[0] = e.tick();
            if (e.name().equals("plan_finished") && at[1] == 0) {
                at[1] = e.tick();
                expanded[0] = (int) e.fields().get("expanded");
            }
        });
        var action = body.goTo(Goal.near(new Cell(12, 1, 0), 1));
        sim.runUntil(s -> action.status().terminal(), 1000);
        assertEquals(Action.Status.DONE, action.status(), action::detail);
        assertTrue(expanded[0] > 300, "expanded " + expanded[0]);
        assertTrue(at[1] - at[0] >= expanded[0] / 64, (at[1] - at[0]) + " ticks for " + expanded[0] + " nodes");
    }

    /** What the stand is for is judged from its centre when the walk is over: a body that slides on is not there. */
    @Test
    void aWalkToAStandEndsWithTheBodyAtRestOnItsCentre() {
        for (int far = 1; far <= 9; far++) {
            var sim = new Simulation(new SimWorld().fill(new Box(new Cell(-2, 0, -2), new Cell(12, 0, 12)), STONE));
            var body = sim.addBody("walker", new Cell(0, 1, 0));
            var stand = new Cell(far, 1, far / 2);
            var action = body.goTo(Goal.standOn(stand));
            sim.runUntil(s -> action.status().terminal(), 200);
            assertEquals(Action.Status.DONE, action.status(), action::detail);
            for (int i = 0; i < 8; i++) sim.step();
            double off = Math.hypot(body.pose().x() - stand.x() - 0.5, body.pose().z() - stand.z() - 0.5);
            assertTrue(off < 0.06, stand.text() + " is " + off + " off its centre");
        }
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
