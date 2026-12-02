package com.vulpine.mcb.core.build;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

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

/** A stand that did not work for a cell is left alone for a while; the cell is done from another one at once. */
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
        BuildContext ctx = BuildContext.live(world, Facts.vanilla(), hub, rig.ledger, ShapeTable.vanilla(), ReachFixtures.blocks(), BuildRig.DIMENSION);
        BuildJob job = BuildJob.create(BuildRig.JOB, BuildRig.template(Map.of(CELL, COBBLE)), BuildOptions.defaults(), ctx);
        world.listen(job.changes());
        hub.start(job, List.of(body));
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
}
