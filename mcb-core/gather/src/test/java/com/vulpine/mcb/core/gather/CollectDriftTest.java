package com.vulpine.mcb.core.gather;

import com.vulpine.mcb.core.reach.drops.DropWatch;
import com.vulpine.mcb.core.reach.drops.Strays;
import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.job.Task;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.Drop;
import java.util.List;
import java.util.function.LongToDoubleFunction;
import org.junit.jupiter.api.Test;

import static com.vulpine.mcb.core.gather.GatherRig.*;
import static org.junit.jupiter.api.Assertions.*;

/** A drop carried along by flowing water is given up like a still one: by how many walks to it failed, not by where it lay. */
class CollectDriftTest {
    private final GatherRig rig = new GatherRig();
    private final ActingBody bot = rig.body("bot", 0, 0);
    private final GatherOps ops = new GatherOps(bot, new StepBoard(rig.hub.claims(), "bot"));

    /**
     * Collects the one log that floats along x as {@code at} says by the tick, until the task is over or {@code ticks}
     * have passed. The body picks it up whenever it is within reach.
     */
    private Task.Status run(LongToDoubleFunction at, int ticks) {
        rig.drops.add(new Drop("log", LOG, 1, at.applyAsDouble(0), 64, 0.5, true));
        var task = CollectDrops.from(ops, rig.drops(), List.of(LOG), new Cell((int) Math.floor(at.applyAsDouble(0)), 64, 0), 1, false,
            WalkRules.OPEN);
        Task.Status status = Task.Status.RUNNING;
        for (int i = 0; i < ticks && status == Task.Status.RUNNING; i++) {
            // The stream moves it before the body acts on this tick.
            if (!rig.drops.isEmpty()) rig.drops.set(0, new Drop("log", LOG, 1, at.applyAsDouble(rig.now + 1), 64, 0.5, true));
            rig.tick();
            status = task.tick(rig.now);
        }
        return status;
    }

    @Test
    void aDropThatKeepsDriftingOutOfReachIsGivenUpAfterTwoWalksToIt() {
        // A cell more every 4 ticks for a long way: a walk of ten cells takes some 45 ticks and ends far behind it.
        assertEquals(Task.Status.DONE, run(tick -> 9.5 + tick / 4, 2000), bot.log.toString());
        assertEquals(2, bot.asked("goTo"), bot.log.toString());
        assertEquals(0, bot.count(LOG));
    }

    @Test
    void aDropThatDriftsAFewCellsDuringTheWalkIsStillGotOnTheNext() {
        // It moves on a cell every 20 ticks and comes to rest after three: the first walk ends behind it, the second is a
        // short one that gets it.
        assertEquals(Task.Status.DONE, run(tick -> 12.5 + Math.min(3, tick / 20), 2000), bot.log.toString());
        assertEquals(1, bot.count(LOG), bot.log.toString());
        assertTrue(bot.asked("goTo") <= 2, bot.log.toString());
    }

    @Test
    void aStillDropNobodyCanReachIsGivenUpAfterTwoWalksAsBefore() {
        var lying = new Drop("log", LOG, 1, 9.5, 64, 0.5, true);
        bot.unreachable.addAll(DropWatch.around(lying));
        assertEquals(Task.Status.DONE, run(tick -> 9.5, 400), bot.log.toString());
        assertEquals(2, bot.asked("goTo"), bot.log.toString());
    }
}
