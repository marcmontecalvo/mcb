package com.vulpine.mcb.core.sim;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import org.junit.jupiter.api.Test;

/** A swim much longer than a breath, from out on the water to a place in it (run 20261229T234219472158Z drowned on one). */
class LongSwimTest {
    @Test
    void aLongSwimIsFastAndDoesNotDrownTheSwimmer() {
        var world = new SimWorld().rest(c -> c.y() < 45 ? "minecraft:stone" : c.y() < 63 ? "minecraft:water[level=0]" : "minecraft:air");
        world.fill(new Box(new Cell(-12, 60, 0), new Cell(-12, 62, 0)), "minecraft:stone");
        var sim = new Simulation(world);
        SimBody body = sim.addBody("bot", new Cell(-12, 63, 0));
        run(sim, body, new Cell(0, 62, 0));
        int ticks = run(sim, body, new Cell(200, 62, 0));
        assertEquals(0, body.travel().physics().hurt());
        double speed = (body.travel().physics().x() - 1) / ticks * 20;
        assertTrue(speed > 3, "speed " + speed);
    }

    private static int run(Simulation sim, SimBody body, Cell to) {
        var walk = body.goTo(Goal.near(to, 2), WalkRules.OPEN);
        int t = 0;
        for (; t < 4000 && walk.status() == Action.Status.RUNNING; t++) sim.step();
        assertEquals(Action.Status.DONE, walk.status(), walk::reason);
        return t;
    }
}
