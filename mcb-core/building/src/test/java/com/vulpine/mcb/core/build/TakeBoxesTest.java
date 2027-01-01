package com.vulpine.mcb.core.build;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.ScriptedBody;
import com.vulpine.mcb.core.build.testing.BuildRig;
import com.vulpine.mcb.core.build.testing.Facts;
import com.vulpine.mcb.core.build.testing.Puppet;
import com.vulpine.mcb.core.job.JobHub;
import com.vulpine.mcb.core.job.Task;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.Drop;
import com.vulpine.mcb.core.world.MemoryWorld;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Live tower, December 30: a bot stood where a box had been, the box lay two blocks off, and it went away without it: 1,728 blocks of concrete. */
class TakeBoxesTest {
    private static final String BOX = "minecraft:shulker_box";
    private static final Cell AT = new Cell(10, 65, 0);

    private final MemoryWorld world = new MemoryWorld().fill(Box.of(new Cell(-4, 64, -8), new Cell(20, 64, 8)), "minecraft:stone").set(AT, BOX + "[facing=up]");
    private final List<Drop> lying = new ArrayList<>();
    private final ScriptedBody body = new ScriptedBody("a").pose(Puppet.at(new Cell(7, 65, 0))).inventory(Puppet.items("minecraft:iron_pickaxe", 1));
    private TakeBoxes take;

    private TakeBoxes start() {
        BuildRig rig = new BuildRig(world, new JobHub());
        BuildContext ctx = new BuildContext(world, (x, y, z, radius) -> List.copyOf(lying), Facts.vanilla(), rig.hub, rig.ledger, rig.reach,
            (c, except) -> false, BuildRig.DIMENSION, BuildRig.NOWHERE);
        BuildJob job = BuildJob.create("build", BuildRig.template(Map.of(new Cell(0, 65, 0), "minecraft:stone")), BuildOptions.defaults(), ctx);
        return new TakeBoxes(job.crew(), body, List.of(AT));
    }

    private Cell heads() {
        return ((Goal.Near) body.calls().getLast().args().getFirst()).centre();
    }

    /** Up a tower it goes by the way the crew knows: by a search of its own a bot took 4,500 ticks and built 223 scaffolds on the way (live, January 1). */
    @Test
    void itGoesToABoxFarOffByTheKnownWay() {
        Cell stairs = new Cell(3, 65, 5), landing = new Cell(8, 65, 5);
        take = start().by((from, box) -> List.of(stairs, landing));
        long tick = 0;
        take.tick(++tick);
        assertEquals(stairs, heads());
        body.last().done("there");
        take.tick(++tick);
        assertEquals(landing, heads());
        body.last().fail("unreachable", ""); // from here on it looks for itself
        take.tick(++tick);
        assertEquals(Goal.reachToBreak(AT), body.calls().getLast().args().getFirst());
    }

    @Test
    void itGoesToWhereTheBoxHasFallenAndStaysUntilItHasIt() {
        take = start();
        long tick = 0;
        take.tick(++tick);
        body.last().done("at the box");
        take.tick(++tick);
        assertEquals("breakBlock", body.calls().getLast().op());
        world.set(AT, "minecraft:air");
        lying.add(new Drop("d", BOX, 1, 12.5, 65, 1.5, true, 6000, false));
        body.last().done("broken");
        take.tick(++tick);
        assertEquals(new Cell(12, 65, 1), heads());
        // it has moved on by the time the body is there
        body.last().done("there");
        lying.set(0, new Drop("d", BOX, 1, 14.5, 65, 1.5, true, 6000, false));
        for (int i = 0; i < 100 && !heads().equals(new Cell(14, 65, 1)); i++) assertEquals(Task.Status.RUNNING, take.tick(++tick));
        assertEquals(new Cell(14, 65, 1), heads());
        body.inventory(Puppet.items("minecraft:iron_pickaxe", 1, BOX, 1));
        assertEquals(Task.Status.DONE, take.tick(++tick));
    }

    @Test
    void oneThatSomebodyElseHasPickedUpIsNotWaitedForLong() {
        take = start();
        long tick = 0;
        take.tick(++tick);
        body.last().done("at the box");
        take.tick(++tick);
        world.set(AT, "minecraft:air");
        body.last().done("broken");
        Task.Status s = Task.Status.RUNNING;
        while (s == Task.Status.RUNNING && tick < 400) {
            s = take.tick(++tick);
            if (body.busy()) body.last().done("there");
        }
        assertEquals(Task.Status.FAILED, s);
        assertEquals("not_picked_up", take.reason());
    }
}
