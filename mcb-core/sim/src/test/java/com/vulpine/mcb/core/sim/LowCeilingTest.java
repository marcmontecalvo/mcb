package com.vulpine.mcb.core.sim;

import static com.vulpine.mcb.core.sim.T.c;
import static org.junit.jupiter.api.Assertions.assertEquals;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.world.Cell;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** Off a repeater onto a honey block between two layers of a piston door, where the ceiling hangs less than three over the feet. */
class LowCeilingTest {
    @ParameterizedTest
    @CsvSource({"minecraft:honey_block, 1, 4", "minecraft:honey_block, 1, 5", "minecraft:obsidian, 2, 5", "minecraft:obsidian, 2, 4"})
    void upFromARepeater(String step, int feet, int ceiling) {
        Simulation sim = T.flat();
        for (int x = -1; x <= 3; x++) for (int y = 1; y <= 6; y++) for (int z = -1; z <= 1; z++) {
            if (z != 0 || x < 0 || x == 3 || y >= ceiling) sim.world().set(c(x, y, z), "minecraft:bedrock");
        }
        sim.world().set(c(1, 1, 0), "minecraft:repeater[delay=1,facing=west,locked=false,powered=false]");
        sim.world().set(c(2, 1, 0), step);
        SimBody b = sim.addBody("a", c(0, 1, 0));
        Action a = b.goTo(Goal.standOn(new Cell(2, feet, 0)), WalkRules.OPEN);
        T.run(sim, a, 600);
        assertEquals(Action.Status.DONE, a.status(), a.reason() + " " + a.detail());
    }
}
