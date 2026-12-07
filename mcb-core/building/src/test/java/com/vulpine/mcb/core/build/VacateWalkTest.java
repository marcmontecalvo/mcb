package com.vulpine.mcb.core.build;

import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.ScriptedBody;
import com.vulpine.mcb.core.build.testing.BuildRig;
import com.vulpine.mcb.core.build.testing.Facts;
import com.vulpine.mcb.core.build.testing.Puppet;
import com.vulpine.mcb.core.job.JobHub;
import com.vulpine.mcb.core.reach.ReachFixtures;
import com.vulpine.mcb.core.reach.ShapeTable;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.MemoryWorld;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * A body standing where a block goes steps off the cell first. That walk is for no cell, so its failing sets no
 * cell aside: house-large run 20261207T112155596344Z sent a body from (-4,69,67) to the same stand 153 times, each
 * walk unreachable in one tick with nothing changed, until the stall rule ended the job.
 */
class VacateWalkTest {
    private static final String COBBLE = "minecraft:cobblestone";
    private static final Cell CELL = new Cell(0, 65, 0);

    private final MemoryWorld world = new MemoryWorld();
    private final JobHub hub = new JobHub();
    private final ScriptedBody body = new ScriptedBody("a").pose(Puppet.at(CELL)).inventory(Puppet.items(COBBLE, 1));
    private final BuildJob job;
    private long tick;

    VacateWalkTest() {
        world.fill(Box.of(new Cell(-12, 64, -12), new Cell(16, 64, 16)), "minecraft:stone");
        BuildRig rig = new BuildRig(world, hub);
        BuildContext ctx = BuildContext.live(world, BuildRig.NO_DROPS, Facts.vanilla(), hub, rig.ledger, ShapeTable.vanilla(),
            ReachFixtures.blocks(), BuildRig.DIMENSION, BuildRig.NOWHERE);
        job = BuildJob.create(BuildRig.JOB, BuildRig.template(Map.of(CELL, COBBLE)), BuildOptions.defaults(), ctx);
        world.listen(job.changes());
        hub.start(job, "minecraft:overworld", List.of(body));
    }

    private List<ScriptedBody.Call> walks() {
        return body.calls().stream().filter(k -> k.op().equals("goTo")).toList();
    }

    private boolean walksAgain(int before) {
        for (int i = 0; i < 20 && walks().size() <= before; i++) hub.tick(++tick);
        return walks().size() > before;
    }

    @Test
    void aStepOffThatCannotBeWalkedIsNotAskedForAgainUnchanged() {
        assertTrue(walksAgain(0), "it steps off the cell its block goes in");
        Object first = walks().getFirst().args().get(0);
        body.last().fail("unreachable", "");
        assertTrue(walksAgain(1), "it steps off another way");
        assertNotEquals(first, walks().get(1).args().get(0), "not to the stand it could not reach, with nothing changed");
    }

    /** Every walk fails: the job ends, and its reason says how the walks failed, not only that they did. */
    @Test
    void aStopNamesHowTheWalksFailed() {
        for (int i = 0; i < 6000 && job.stallReason() == null; i++) {
            if (!body.calls().isEmpty() && body.last().status() == Action.Status.RUNNING) {
                if (body.calls().getLast().op().equals("goTo")) body.last().fail("unreachable", "");
                else Puppet.play(body, world);
            }
            hub.tick(++tick);
        }
        assertNotNull(job.stallReason(), String.valueOf(job.snapshot()));
        assertTrue(job.stallReason().contains("unreachable"), job.stallReason());
    }
}
