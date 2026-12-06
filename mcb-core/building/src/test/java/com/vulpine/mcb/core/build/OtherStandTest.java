package com.vulpine.mcb.core.build;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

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

/** A walk that did not work, or cannot any more, is followed by another at once; a stand that did not work for a cell is left alone for a while. */
class OtherStandTest {
    private static final String COBBLE = "minecraft:cobblestone";
    private static final Cell CELL = new Cell(0, 65, 0);

    private final MemoryWorld world = new MemoryWorld();
    private final JobHub hub = new JobHub();
    private final ScriptedBody body = new ScriptedBody("a").pose(Puppet.at(new Cell(0, 65, 8))).inventory(Puppet.items(COBBLE, 1));
    private long tick;

    OtherStandTest() {
        world.fill(Box.of(new Cell(-12, 64, -12), new Cell(16, 64, 16)), "minecraft:stone");
        BuildRig rig = new BuildRig(world, hub);
        BuildContext ctx = BuildContext.live(world, BuildRig.NO_DROPS, Facts.vanilla(), hub, rig.ledger, ShapeTable.vanilla(), ReachFixtures.blocks(), BuildRig.DIMENSION, BuildRig.NOWHERE);
        BuildJob job = BuildJob.create(BuildRig.JOB, BuildRig.template(Map.of(CELL, COBBLE)), BuildOptions.defaults(), ctx);
        world.listen(job.changes());
        hub.start(job, "minecraft:overworld", List.of(body));
    }

    /** What the body was told to do last, once it was told something more than {@code after} calls ago. */
    private ScriptedBody.Call next(int after) {
        for (int i = 0; i < 20 && body.calls().size() <= after; i++) hub.tick(++tick);
        return body.calls().getLast();
    }

    @Test
    void aWalkThatFailsIsFollowedByOneToAnotherStand() {
        ScriptedBody.Call first = next(0);
        assertEquals("goTo", first.op());
        body.last().fail("unreachable", "");
        ScriptedBody.Call second = next(body.calls().size());
        assertEquals("goTo", second.op());
        assertNotEquals(first, second);
        assertNotEquals(first.args().get(0), second.args().get(0));
    }

    @Test
    void aWalkThatDoesNotBringItInReachIsFollowedByOneToAnotherStand() {
        ScriptedBody.Call first = next(0);
        body.last().done("");
        ScriptedBody.Call second = next(body.calls().size());
        assertNotEquals(first, second);
        assertEquals("goTo", second.op());
        assertNotEquals(first.args().get(0), second.args().get(0));
    }

    /** The way is closed before it set out: a planner would look through the whole country for another. */
    @Test
    void aWalkWhoseWayIsClosedBeforeItSetsOutIsGivenUp() {
        next(0);
        Action walk = body.last();
        world.set(new Cell(5, 65, 5), "minecraft:stone");
        for (int i = 0; i < 5; i++) hub.tick(++tick);
        assertEquals(Action.Status.RUNNING, walk.status(), "its way is open");
        world.fill(Box.of(new Cell(-1, 65, 7), new Cell(1, 67, 9)), "minecraft:stone");
        world.fill(Box.of(new Cell(0, 65, 8), new Cell(0, 67, 8)), "minecraft:air");
        for (int i = 0; i < 2; i++) hub.tick(++tick);
        assertEquals("cancelled", walk.reason());
    }
}
