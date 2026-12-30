package com.vulpine.mcb.core.build;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.ActionHandle;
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
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * A body with nothing to do that stands where another body means to stand or walk to do its work steps aside, as a
 * player would; one that stands clear of it stays put.
 */
class IdleOccupantTest {
    private static final String COBBLE = "minecraft:cobblestone";
    private static final Cell CELL = new Cell(0, 65, 0), IN_THE_WAY = new Cell(0, 65, 3), CLEAR = new Cell(6, 65, 6);

    private final MemoryWorld world = new MemoryWorld();
    private final JobHub hub = new JobHub();
    private final ScriptedBody idle = new ScriptedBody("a").pose(Puppet.at(IN_THE_WAY));
    private final ScriptedBody other = new ScriptedBody("c").pose(Puppet.at(CLEAR));
    private final ScriptedBody builder = new ScriptedBody("b").pose(Puppet.at(new Cell(0, 65, 12))).inventory(Puppet.items(COBBLE, 1));
    private final BuildJob job;
    private final BuildRig rig;
    private long tick;

    IdleOccupantTest() {
        world.fill(Box.of(new Cell(-12, 64, -12), new Cell(16, 64, 16)), "minecraft:stone");
        rig = new BuildRig(world, hub);
        BuildContext ctx = BuildContext.live(world, BuildRig.NO_DROPS, Facts.vanilla(), hub, rig.ledger, ShapeTable.vanilla(), ReachFixtures.blocks(), BuildRig.DIMENSION, BuildRig.NOWHERE);
        job = BuildJob.create(BuildRig.JOB, BuildRig.template(Map.of(CELL, COBBLE)), BuildOptions.defaults(), ctx);
        world.listen(job.changes());
        hub.start(job, "minecraft:overworld", List.of(idle, other, builder));
    }

    private static List<ScriptedBody.Call> walks(ScriptedBody b) {
        return b.calls().stream().filter(c -> c.op().equals("goTo")).toList();
    }

    @Test
    void anIdleBodyOnTheWayAnotherAsksToKeepClearStepsAside() {
        for (int i = 0; i < 5; i++) hub.tick(++tick);
        int before = walks(idle).size();
        job.crew().want("b", Set.of(IN_THE_WAY, new Cell(0, 65, 4)));
        for (int i = 0; i < 5; i++) hub.tick(++tick);
        List<ScriptedBody.Call> now = walks(idle);
        assertTrue(now.size() > before, "the body in the way makes room: " + idle.calls());
        assertFalse(now.getLast().args().get(0).toString().contains("x=0, y=65, z=3"), "somewhere else than where it stood: " + now);
    }

    /** The one with the last block waited two minutes on a ledge for one with nothing to do, who stood ahead of it. */
    @Test
    void aWalkSomebodyStandsInTheWayOfHasTheIdleOneAskedToLeave() {
        for (int i = 0; i < 5; i++) hub.tick(++tick);
        int before = walks(idle).size();
        assertFalse(walks(builder).isEmpty(), "it is on its way to the block");
        ((ActionHandle) builder.last()).holdUp(List.of(new Cell(0, 65, 5), new Cell(0, 65, 4), IN_THE_WAY, new Cell(0, 65, 2)));
        for (int i = 0; i < 5; i++) hub.tick(++tick);
        List<ScriptedBody.Call> now = walks(idle);
        assertTrue(now.size() > before, "it makes room: " + idle.calls());
        assertTrue(walks(other).isEmpty(), "who stands clear stays: " + other.calls());
    }

    /** Bots that had nothing left to do stood on the roof, each staring at a wall as if it were broken. */
    @Test
    void whoHasNothingToDoWaitsWithTheOthersByTheChests() {
        Cell chest = new Cell(-9, 65, 9);
        world.set(chest, "minecraft:barrel");
        rig.ledger.addContainer(chest);
        rig.ledger.stock().observe(chest, Map.of(), 0, "b");
        for (int i = 0; i < Worker.GATHER_AFTER - 10; i++) hub.tick(++tick);
        assertTrue(walks(idle).isEmpty(), "a short wait is spent where it is: " + idle.calls());
        for (int i = 0; i < 30; i++) hub.tick(++tick);
        java.util.Set<String> goals = new java.util.HashSet<>();
        for (ScriptedBody b : List.of(idle, other)) {
            assertEquals(1, walks(b).size(), b.calls().toString());
            goals.add(walks(b).getFirst().args().getFirst().toString());
        }
        assertEquals(2, goals.size(), "each has its own spot: " + goals);
        for (int i = 0; i < 60; i++) hub.tick(++tick);
        assertEquals(1, walks(idle).size(), "it goes there once");
    }

    @Test
    void aBodyNotOnTheWayStaysWhereItIs() {
        for (int i = 0; i < 5; i++) hub.tick(++tick);
        job.crew().want("b", Set.of(IN_THE_WAY, new Cell(0, 65, 4)));
        for (int i = 0; i < 5; i++) hub.tick(++tick);
        assertTrue(walks(other).isEmpty(), other.calls().toString());
    }
}
