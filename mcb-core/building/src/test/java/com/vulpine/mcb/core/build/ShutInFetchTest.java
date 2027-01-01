package com.vulpine.mcb.core.build;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.ScriptedBody;
import com.vulpine.mcb.core.build.testing.BuildRig;
import com.vulpine.mcb.core.job.JobHub;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.MemoryWorld;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * A bot on its way to a box stood in a closed aisle of the base. It tried one box after the other for twenty minutes, and only who is
 * not on a fetch looked whether there was a way out at all (live, January 1).
 */
class ShutInFetchTest {
    private final MemoryWorld world = new MemoryWorld();
    private final JobHub hub = new JobHub();
    private final BuildRig rig = new BuildRig(world, hub);

    @Test
    void whoIsShutInOnTheWayToABoxLetsGoOfIt() {
        world.fill(Box.of(new Cell(-60, 64, -60), new Cell(60, 64, 60)), BuildJobTest.STONE);
        Map<Cell, String> plan = new HashMap<>();
        for (int x : new int[] {-40, 40}) plan.put(new Cell(x, 65, 0), BuildJobTest.PLANKS);
        Cell box = new Cell(0, 65, 50);
        world.set(box, "minecraft:chest[facing=north,type=single,waterlogged=false]");
        rig.ledger.addContainer(box);
        rig.ledger.stock().observe(box, Map.of(BuildJobTest.PLANKS, 2), 0, "a");
        ScriptedBody a = BuildJobTest.body("a", new Cell(0, 65, 0), "minecraft:stick", 1);
        BuildJob job = rig.job(BuildRig.template(plan), BuildOptions.defaults());
        world.listen(job.changes());
        hub.start(job, "minecraft:overworld", List.of(a));
        long tick = 1;
        while (tick < 200 && !"fetching".equals(job.stats().get("a").state)) hub.tick(tick++);
        assertEquals("fetching", job.stats().get("a").state);

        for (int y = 65; y <= 67; y++) for (int i = -2; i <= 2; i++) {
            for (Cell c : List.of(new Cell(i, y, 2), new Cell(i, y, -2), new Cell(2, y, i), new Cell(-2, y, i))) world.set(c, BuildJobTest.STONE);
        }
        for (long until = tick + 500; tick < until; tick++) hub.tick(tick); // the walk goes on all the while
        assertTrue(job.stats().get("a").failed.containsKey("fetch_shut_in"), String.valueOf(job.snapshot()));
    }
}
