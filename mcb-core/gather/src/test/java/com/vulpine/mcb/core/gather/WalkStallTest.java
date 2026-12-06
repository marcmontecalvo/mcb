package com.vulpine.mcb.core.gather;

import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.job.StallWatch;
import com.vulpine.mcb.core.world.Cell;
import java.util.List;
import org.junit.jupiter.api.Test;

import static com.vulpine.mcb.core.gather.GatherRig.*;
import static org.junit.jupiter.api.Assertions.*;

/** A walk that goes nowhere fails; a wait that something outside the body ends is never a stall. */
class WalkStallTest {
    private static final Cell FAR = new Cell(12, 64, 0);

    private final GatherRig rig = new GatherRig();
    private final ActingBody bot = rig.body("bot", 0, 0);
    private final GatherOps ops = new GatherOps(bot, new StepBoard(rig.hub.claims(), "bot"));

    private void walkFar(long tick) {
        ops.walk(tick, Goal.near(FAR, 4, 4), FAR, WalkRules.OPEN);
    }

    @Test
    void aWalkThatNeverMovesIsCancelledAndFailsWhenItsTimeIsUp() {
        bot.planTicks = 1_000_000;
        walkFar(0);
        for (long tick = 1; tick < StallWatch.DEAD_TICKS; tick++) {
            bot.tick();
            assertNull(ops.poll(tick), "still waited for at tick " + tick);
        }
        bot.tick();
        var result = ops.poll(StallWatch.DEAD_TICKS);
        assertNotNull(result);
        assertFalse(result.ok());
        assertFalse(bot.busy(), "the motor is told to stop");
        assertEquals(1, ops.failures.get("action_timeout"));
        assertFalse(ops.active());
    }

    @Test
    void aWalkThatMovesIsNotTimedOut() {
        walkFar(0);
        // It keeps getting nearer, so the clock for standing still starts again at each step.
        for (long tick = 1; tick < 40 && ops.active(); tick++) {
            bot.tick();
            ops.poll(tick);
        }
        assertEquals(List.of(), ops.watch.stalls());
        assertTrue(ops.failures.isEmpty(), ops.failures.toString());
    }

    @Test
    void aWalkThatFailedWithoutMovingIsNoProgressAndThreeInARowEndTheBody() {
        for (int i = 0; i < 6 && ops.stalled == null; i++) {
            bot.hinderNext.add("stuck");
            walkFar(i * 101L);
            assertNotNull(ops.poll(i * 101L + 101));
        }
        assertNotNull(ops.stalled, "walks that got nowhere from one spot end the body");
        assertEquals(StallWatch.MAX_STALLS, ops.watch.stalls().size());
        assertEquals(StallWatch.MAX_STALLS, ops.failures.get("stuck"));
    }

    @Test
    void aWaitThatSomethingOutsideTheBodyEndsIsNeverAStall() {
        // As a body held for a long load or a slow server waits: for a long time, and it does not move.
        for (long tick = 0; tick < 5000; tick++) ops.waiting(tick, "waiting_for_world");
        assertNull(ops.stalled);
        assertEquals(List.of(), ops.watch.stalls());
        assertEquals("waiting_for_world", ops.wait);
        // The clock was kept where the wait left it: a walk that goes on from there is judged from there.
        bot.hinderNext.add("stuck");
        walkFar(5000);
        assertNotNull(ops.poll(5050));
        assertNull(ops.stalled, "one short failed walk after a long wait is not the end of the body");
        assertEquals(List.of(), ops.watch.stalls(), "50 ticks is inside the stall window");
    }
}
