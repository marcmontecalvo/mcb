package com.vulpine.mcb.core.job;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.ScriptedBody;
import com.vulpine.mcb.core.world.Cell;
import java.util.Map;
import org.junit.jupiter.api.Test;

class WalkThenActTest {
    private static final Cell C = new Cell(3, 64, 3);
    private final ScriptedBody body = new ScriptedBody("b1");
    private final Goal goal = Goal.reachToBreak(C);

    private WalkThenAct breakTask() {
        return new WalkThenAct(body, goal, b -> b.breakBlock(C));
    }

    @Test
    void nothingStartsBeforeTheFirstTick() {
        breakTask();
        assertEquals(0, body.calls().size());
    }

    @Test
    void walksThenActsThenEndsWithTheActResult() {
        WalkThenAct t = breakTask();
        assertEquals(Task.Status.RUNNING, t.tick(1));
        assertEquals(WalkThenAct.Stage.WALKING, t.stage());
        assertEquals("goTo", body.calls().getLast().op());
        assertEquals(goal, body.calls().getLast().args().getFirst());
        assertNull(t.act());

        assertEquals(Task.Status.RUNNING, t.tick(2));
        assertEquals(1, body.calls().size());

        body.last().done("arrived");
        assertEquals(Task.Status.RUNNING, t.tick(3));
        assertEquals(WalkThenAct.Stage.ACTING, t.stage());
        assertEquals("breakBlock", body.calls().getLast().op());
        assertEquals(2, body.calls().size());

        body.last().done("broken");
        assertEquals(Task.Status.DONE, t.tick(4));
        assertEquals("", t.reason());
        assertSame(body.last(), t.act());
    }

    @Test
    void aFailedWalkEndsFailedAndNeverActs() {
        WalkThenAct t = breakTask();
        t.tick(1);
        body.last().fail("unreachable", "no stance");
        assertEquals(Task.Status.FAILED, t.tick(2));
        assertEquals("unreachable", t.reason());
        assertEquals(WalkThenAct.Stage.WALKING, t.stage());
        assertEquals(1, body.calls().size());
        assertNull(t.act());
    }

    @Test
    void aFailedActEndsFailedWithItsReason() {
        WalkThenAct t = breakTask();
        t.tick(1);
        body.last().done("arrived");
        t.tick(2);
        body.last().fail("blocked", "");
        assertEquals(Task.Status.FAILED, t.tick(3));
        assertEquals("blocked", t.reason());
        assertEquals(WalkThenAct.Stage.ACTING, t.stage());
    }

    @Test
    void anActRefusedAtOnceFailsOnTheSameTick() {
        // the first eat() takes the body, so the second is refused as busy
        WalkThenAct t = new WalkThenAct(body, goal, b -> {
            b.eat();
            return b.eat();
        });
        t.tick(1);
        body.last().done("arrived");
        assertEquals(Task.Status.FAILED, t.tick(2));
        assertEquals("busy", t.reason());
    }

    @Test
    void theSettledActKeepsItsItems() {
        WalkThenAct t = new WalkThenAct(body, goal, b -> b.container(C, Body.ContainerOp.PEEK, Map.of()));
        t.tick(1);
        body.last().done("arrived");
        t.tick(2);
        body.last().done("peeked", Map.of("minecraft:stone", 5));
        assertEquals(Task.Status.DONE, t.tick(3));
        assertEquals(Map.of("minecraft:stone", 5), t.act().items());
    }

    @Test
    void aFinishedTaskKeepsItsFinalStatus() {
        WalkThenAct t = breakTask();
        t.tick(1);
        body.last().fail("unreachable", "");
        t.tick(2);
        assertEquals(Task.Status.FAILED, t.tick(3));
        assertEquals(1, body.calls().size());
        assertEquals("unreachable", t.reason());
    }

    @Test
    void cancelWhileWalkingCancelsTheWalk() {
        WalkThenAct t = breakTask();
        t.tick(1);
        t.cancel();
        assertEquals("cancelled", body.last().reason());
        assertEquals(Task.Status.FAILED, t.tick(2));
        assertEquals("cancelled", t.reason());
        assertEquals(1, body.calls().size());
    }

    @Test
    void cancelWhileActingCancelsTheAct() {
        WalkThenAct t = breakTask();
        t.tick(1);
        body.last().done("arrived");
        t.tick(2);
        t.cancel();
        assertEquals("cancelled", body.last().reason());
        assertEquals(Task.Status.FAILED, t.tick(3));
        assertEquals("cancelled", t.reason());
    }

    @Test
    void cancelBeforeTheFirstTickNeverStartsAnything() {
        WalkThenAct t = breakTask();
        t.cancel();
        assertEquals(Task.Status.FAILED, t.tick(1));
        assertEquals(0, body.calls().size());
    }

    @Test
    void cancelAfterTheEndChangesNothing() {
        WalkThenAct t = breakTask();
        t.tick(1);
        body.last().done("arrived");
        t.tick(2);
        body.last().done("broken");
        t.tick(3);
        t.cancel();
        assertEquals(Task.Status.DONE, t.tick(4));
        assertEquals("", t.reason());
    }

    @Test
    void reasonIsEmptyWhileRunning() {
        WalkThenAct t = breakTask();
        t.tick(1);
        assertEquals("", t.reason());
    }
}
