package com.vulpine.mcb.core.sim;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Whole walks that leave the ground: planned, made and gone on from, by the navigator over the simulated player. */
class LeapWalkTest {
    private static final String STONE = "minecraft:bedrock", CHARGE = "minecraft:wind_charge", WATER = "minecraft:water_bucket";

    private static SimWorld ground() {
        return new SimWorld().fill(new Box(new Cell(-4, 0, -4), new Cell(24, 0, 4)), STONE);
    }

    private static Action walk(Simulation sim, SimBody body, Cell to, WalkRules rules) {
        var action = body.goTo(Goal.standOn(to), rules);
        sim.runUntil(s -> action.status().terminal(), 1200);
        assertEquals(Action.Status.DONE, action.status(), action.reason() + " " + action.detail() + " at " + body.pose());
        assertEquals(to, body.feet());
        assertEquals(20, body.vitals().health(), "unhurt");
        return action;
    }

    @Test
    void upTwoCliffsOnTwoCharges() {
        var world = ground().fill(new Box(new Cell(5, 1, -4), new Cell(24, 6, 4)), STONE).fill(new Box(new Cell(12, 7, -4), new Cell(24, 14, 4)), STONE);
        var sim = new Simulation(world);
        var body = sim.addBody("walker", new Cell(0, 1, 0));
        body.items().add(CHARGE, 3);
        walk(sim, body, new Cell(18, 15, 0), WalkRules.OPEN);
        assertEquals(1, body.items().count(CHARGE));
    }

    @Test
    void downATowerWithTheWaterBackInTheBucket() {
        var world = ground().fill(new Box(new Cell(-1, 1, -1), new Cell(1, 20, 1)), STONE);
        var sim = new Simulation(world);
        var body = sim.addBody("walker", new Cell(0, 21, 0));
        body.items().add(WATER, 1);
        walk(sim, body, new Cell(8, 1, 0), WalkRules.OPEN);
        assertEquals(1, body.items().count(WATER));
        for (int x = -4; x <= 24; x++) for (int z = -4; z <= 4; z++) assertTrue(!world.state(new Cell(x, 1, z)).contains("water"));
    }

    @Test
    void overALongGapInTheMiddleOfAWalk() {
        var world = ground().fill(new Box(new Cell(6, 0, -4), new Cell(8, 0, 4)), "minecraft:air");
        var sim = new Simulation(world);
        walk(sim, sim.addBody("walker", new Cell(0, 1, 0)), new Cell(14, 1, 0), WalkRules.OPEN);
    }

    @Test
    void whatTheOwnerKeepsBackIsNotUsed() {
        var world = ground().fill(new Box(new Cell(5, 1, -4), new Cell(24, 6, 4)), STONE);
        var sim = new Simulation(world);
        var body = sim.addBody("walker", new Cell(0, 1, 0));
        body.items().add(CHARGE, 2);
        var action = body.goTo(Goal.standOn(new Cell(10, 7, 0)), WalkRules.OPEN.withReserved(Map.of(CHARGE, 2)));
        sim.runUntil(s -> action.status().terminal(), 1200);
        assertEquals(Action.Status.FAILED, action.status());
        assertEquals(2, body.items().count(CHARGE));
    }
}
