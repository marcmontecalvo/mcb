package com.vulpine.mcb.core.gather;

import com.vulpine.mcb.core.reach.drops.DropWatch;
import com.vulpine.mcb.core.reach.drops.Strays;
import static com.vulpine.mcb.core.gather.GatherRig.LOG;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.Pose;
import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.job.Task;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.Drop;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * A pick-up of what one cell's work gave (a kill, a table taken up, a transformed block) that is cancelled hands what
 * it had not brought in to the job, for the next body to work near it.
 */
class CancelledCollectionTest {
    private static final Cell ORIGIN = new Cell(9, 64, 0);
    private final GatherRig rig = new GatherRig();
    private final ActingBody bot = rig.body("bot", 0, 0);
    private final GatherOps ops = new GatherOps(bot, new StepBoard(rig.hub.claims(), "bot"));
    private final Strays strays = new Strays();

    private CollectDrops collect(boolean mayAppear) {
        ops.strays = strays;
        return CollectDrops.from(ops, rig.drops(), List.of(LOG), ORIGIN, 1, mayAppear, WalkRules.OPEN);
    }

    private DropWatch next() {
        return new DropWatch(rig.drops(), List.of(LOG), null, null, strays);
    }

    @Test
    void aDropItWasWalkingToIsTheNextBodysWhenItIsCancelled() {
        rig.drops.add(new Drop("log", LOG, 1, 9.5, 64, 0.5, true));
        var task = collect(false);
        rig.tick();
        task.tick(rig.now);
        assertTrue(strays.isEmpty(), "while it runs the drop is its own");
        task.cancel();
        assertEquals(Task.Status.FAILED, task.tick(rig.now));
        assertFalse(strays.isEmpty());

        var other = next();
        other.look(rig.now, new Pose(12.5, 64, 0.5, 0, 0, true));
        assertEquals(1, other.count());
        assertTrue(strays.isEmpty());
    }

    @Test
    void whatHadNotAppearedYetIsWatchedForByTheNext() {
        var task = collect(true);
        rig.tick();
        task.tick(rig.now);
        task.cancel();
        rig.drops.add(new Drop("log", LOG, 1, 9.5, 64, 0.5, true));
        var other = next();
        other.look(rig.now + 1, new Pose(12.5, 64, 0.5, 0, 0, true));
        assertEquals(1, other.count());
    }

    @Test
    void withNoJobPoolNothingIsHandedOverAndCancelStillWorks() {
        rig.drops.add(new Drop("log", LOG, 1, 9.5, 64, 0.5, true));
        var task = CollectDrops.from(ops, rig.drops(), List.of(LOG), ORIGIN, 1, false, WalkRules.OPEN);
        rig.tick();
        task.tick(rig.now);
        task.cancel();
        assertEquals(Task.Status.FAILED, task.tick(rig.now));
        assertTrue(strays.isEmpty());
    }

    @Test
    void aWatchHandedToItIsNotItsToHandOver() {
        rig.drops.add(new Drop("log", LOG, 1, 9.5, 64, 0.5, true));
        var watch = new DropWatch(rig.drops(), List.of(LOG), null, null, strays);
        watch.at(ORIGIN, 1);
        var task = new CollectDrops(ops, watch, List.of(LOG), WalkRules.OPEN, 1, d -> true);
        rig.tick();
        task.tick(rig.now);
        task.cancel();
        assertTrue(strays.isEmpty(), "whoever gave it the watch hands it over");
        assertFalse(watch.isEmpty());
    }
}
