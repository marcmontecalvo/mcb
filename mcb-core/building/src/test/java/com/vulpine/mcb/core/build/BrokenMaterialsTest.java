package com.vulpine.mcb.core.build;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.build.rules.States;
import com.vulpine.mcb.core.build.testing.BuildRig;
import com.vulpine.mcb.core.build.testing.SimBuild;
import com.vulpine.mcb.core.job.JobStatus;
import com.vulpine.mcb.core.sim.SimWorld;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * A block the crew breaks out of the build gives an item the job still needs: a player picks it up and uses it rather
 * than walking off for more. Run 20261207T064200753928Z broke two detector rails placed the wrong way, left both lying
 * and failed the job for want of redstone to craft new ones.
 */
class BrokenMaterialsTest {
    static final String STAIRS = "minecraft:oak_stairs";
    static final String EAST = STAIRS + "[facing=east,half=bottom,shape=straight,waterlogged=false]";

    @Test
    void aWrongBlockBrokenOutOfTheBuildIsPickedUpAndPutBackRight() {
        Map<Cell, String> beam = new LinkedHashMap<>();
        for (int x = 0; x <= 2; x++) beam.put(new Cell(x, 65, 0), EAST);
        SimWorld w = new SimWorld().drops(SimWorld.DropMode.ENTITIES);
        w.fill(Box.of(new Cell(-12, 64, -12), new Cell(12, 64, 12)), "minecraft:stone");
        w.set(new Cell(1, 65, 0), STAIRS + "[facing=west,half=bottom,shape=straight,waterlogged=false]");
        SimBuild b = new SimBuild(w, BuildRig.template(beam), BuildOptions.defaults(), List.of());
        var body = b.add("b0", new Cell(-3, 65, 0), Map.of(STAIRS, 2));
        b.start();
        b.run(4000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        for (Cell c : beam.keySet()) assertTrue(States.same(EAST, w.state(c)), c.text() + " " + w.state(c));
        assertEquals(List.of(), w.drops().near(1, 65, 0, 32).stream().filter(d -> d.item().equals(STAIRS))
            .map(d -> d.count() + "@" + d.cell().text()).toList(), "nothing of it lies about");
        assertEquals(0, body.inventory().count(STAIRS), "the broken stair went back in");
    }
}
