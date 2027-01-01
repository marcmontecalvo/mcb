package com.vulpine.mcb.core.build;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.ScriptedBody;
import com.vulpine.mcb.core.build.testing.BuildRig;
import com.vulpine.mcb.core.build.testing.Puppet;
import com.vulpine.mcb.core.job.JobHub;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.MemoryWorld;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Live tower, December 30: a bot that was led along the crew's way forgot each leg as soon as it was on it, and asked for
 * something else, which its body refused as busy; after 300 ticks of that it was sent home as stalled, still walking.
 */
class LedWalkTest {
    private static final Cell FEET = new Cell(0, 65, 2);

    private final MemoryWorld world = new MemoryWorld();
    private final JobHub hub = new JobHub();
    private final BuildRig rig = new BuildRig(world, hub);

    @Test
    void nothingElseIsAskedOfTheBodyWhileItWalksALeg() {
        // two floors joined by steps at the far end only; the work is on the upper one, over the body's head
        world.fill(Box.of(new Cell(-4, 64, -4), new Cell(40, 64, 6)), BuildJobTest.STONE);
        world.fill(Box.of(new Cell(-4, 71, -4), new Cell(32, 71, 6)), BuildJobTest.STONE);
        for (int i = 0; i < 7; i++) world.set(new Cell(39 - i, 65 + i, 2), BuildJobTest.STONE);
        Map<Cell, String> plan = new HashMap<>();
        for (int x = 0; x < 3; x++) plan.put(new Cell(x, 72, 0), BuildJobTest.PLANKS);
        ScriptedBody a = BuildJobTest.body("a", FEET, BuildJobTest.PLANKS, 8);
        BuildJob job = rig.job(BuildRig.template(plan), BuildOptions.defaults());
        world.listen(job.changes());
        hub.start(job, "minecraft:overworld", List.of(a));

        boolean gaveUp = false;
        for (long tick = 1; tick < 600 && !job.status().terminal(); tick++) {
            hub.tick(tick);
            if (tick % 5 != 0) continue; // a walk takes a while
            if (!gaveUp && a.busy() && a.calls().getLast().op().equals("goTo")) {
                a.last().fail("unreachable", "plans=4 last_plan=incomplete");
                gaveUp = true;
            } else Puppet.play(a, world);
        }

        assertTrue(gaveUp, a.calls() + " " + job.snapshot());
        assertEquals(0, a.calls().stream().filter(c -> c.handle().reason().equals("busy")).count(), "asked while it walked: " + a.calls());
        List<Cell> ends = a.calls().stream().filter(c -> c.op().equals("goTo")).map(c -> c.args().getFirst() instanceof Goal.Near leg ? leg.centre() : ((Goal.StandOn) c.args().getFirst()).cells().first()).toList();
        assertTrue(ends.size() > 4 && ends.stream().anyMatch(c -> c.x() > 28), "by the steps: " + ends);
        for (int x = 0; x < 3; x++) assertEquals(BuildJobTest.PLANKS, world.state(new Cell(x, 72, 0)));
    }
}
