package com.vulpine.mcb.core.build;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.vulpine.mcb.core.body.ScriptedBody;
import com.vulpine.mcb.core.build.testing.BuildRig;
import com.vulpine.mcb.core.build.testing.Facts;
import com.vulpine.mcb.core.build.testing.Puppet;
import com.vulpine.mcb.core.job.JobHub;
import com.vulpine.mcb.core.reach.ReachFixtures;
import com.vulpine.mcb.core.reach.ShapeTable;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.MemoryWorld;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * One bot carries the last torch; the other, with nothing to do, has left for the chests ({@link Worker#GATHER_AFTER}). What
 * calls it back is work for it, and nothing else.
 */
class MeetingPointTest {
    private static final Cell TORCH = new Cell(0, 65, 0), DOOR = new Cell(4, 65, -4), ROOM = new Cell(4, 65, 4), CHEST = new Cell(-9, 65, 9);

    private final MemoryWorld world = new MemoryWorld();
    private final JobHub hub = new JobHub();
    private final ScriptedBody idle = new ScriptedBody("a").pose(Puppet.at(new Cell(6, 65, -2)));
    private final ScriptedBody builder = new ScriptedBody("b").pose(Puppet.at(new Cell(0, 65, 14))).inventory(Puppet.items("minecraft:torch", 1));
    private long tick;

    MeetingPointTest() {
        world.fill(Box.of(new Cell(-12, 64, -12), new Cell(16, 64, 16)), "minecraft:stone");
        door(false);
        world.set(CHEST, "minecraft:barrel");
        BuildRig rig = new BuildRig(world, hub);
        rig.ledger.addContainer(CHEST);
        rig.ledger.stock().observe(CHEST, Map.of(), 0, "b");
        BuildContext ctx = BuildContext.live(world, BuildRig.NO_DROPS, Facts.vanilla(), hub, rig.ledger, ShapeTable.vanilla(), ReachFixtures.blocks(), BuildRig.DIMENSION, BuildRig.NOWHERE);
        BuildJob job = BuildJob.create(BuildRig.JOB, BuildRig.template(Map.of(TORCH, "minecraft:torch", ROOM, BlockState.AIR,
            DOOR, half("lower", false), DOOR.offset(0, 1, 0), half("upper", false))), BuildOptions.defaults(), ctx);
        world.listen(job.changes());
        hub.start(job, "minecraft:overworld", List.of(idle, builder));
        ticks(Worker.GATHER_AFTER + 20);
        assertEquals("goTo", idle.last() == null ? "nothing" : idle.calls().getLast().op(), "it has left for the chests");
    }

    private static String half(String half, boolean open) {
        return "minecraft:oak_door[facing=north,half=" + half + ",hinge=left,open=" + open + ",powered=false]";
    }

    private void door(boolean open) {
        world.set(DOOR, half("lower", open));
        world.set(DOOR.offset(0, 1, 0), half("upper", open));
    }

    private void ticks(int n) {
        for (int i = 0; i < n; i++) hub.tick(++tick);
    }

    /** It opened the front door on its way out, turned back to shut it, and never got outside. */
    @Test
    void theDoorItGoesThroughDoesNotCallItBack() {
        door(true);
        ticks(5);
        assertEquals(1, idle.calls().size(), "it goes on: " + idle.calls());
    }

    @Test
    void aBlockInTheWrongPlaceCallsItBack() {
        world.set(ROOM, "minecraft:dirt");
        ticks(5);
        assertEquals(2, idle.calls().size(), "it turns back for it: " + idle.calls());
    }
}