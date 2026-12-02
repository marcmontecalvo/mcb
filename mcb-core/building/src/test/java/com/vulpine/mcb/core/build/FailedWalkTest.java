package com.vulpine.mcb.core.build;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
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
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** A failed walk blames its stand only when the failure is about the stand; the other failures are met by what they mean. */
class FailedWalkTest {
    private static final String COBBLE = "minecraft:cobblestone";
    private static final Cell CELL = new Cell(0, 65, 0);

    private final MemoryWorld world = new MemoryWorld();
    private final JobHub hub = new JobHub();
    private final ScriptedBody body = new ScriptedBody("a").pose(Puppet.at(new Cell(0, 65, 8))).inventory(Puppet.items(COBBLE, 1));
    private final BuildJob job;
    private long tick;

    FailedWalkTest() {
        world.fill(Box.of(new Cell(-12, 64, -12), new Cell(16, 64, 16)), "minecraft:stone");
        BuildRig rig = new BuildRig(world, hub);
        BuildContext ctx = BuildContext.live(world, Facts.vanilla(), hub, rig.ledger, ShapeTable.vanilla(), ReachFixtures.blocks(),
            BuildRig.DIMENSION);
        job = BuildJob.create(BuildRig.JOB, BuildRig.template(Map.of(CELL, COBBLE)), BuildOptions.defaults(), ctx);
        world.listen(job.changes());
        hub.start(job, "minecraft:overworld", List.of(body));
    }

    private long walks() {
        return body.calls().stream().filter(k -> k.op().equals("goTo")).count();
    }

    /** Ticks until the body has been sent on one more walk than {@code before}; false when it is not within 20 ticks. */
    private boolean walksAgain(long before) {
        for (int i = 0; i < 20 && walks() <= before; i++) hub.tick(++tick);
        return walks() > before;
    }

    private void firstWalk() {
        assertTrue(walksAgain(0), "it sets out");
        assertEquals(0, job.crew().deferrals.avoiding());
    }

    @Test
    void aStandThatCannotBeReachedIsLeftAloneForAWhile() {
        firstWalk();
        body.last().fail("unreachable", "");
        assertTrue(walksAgain(1));
        assertEquals(1, job.crew().deferrals.avoiding(), "that stand for that cell");
    }

    @Test
    void aWalkAnotherEndedSaysNothingOfItsStand() {
        firstWalk();
        body.last().fail("cancelled", "replaced");
        assertTrue(walksAgain(1));
        assertEquals(0, job.crew().deferrals.avoiding());
    }

    /** Another body in the way, cells another job took and a motor that ran out of time say nothing of the stand. */
    @ParameterizedTest
    @ValueSource(strings = {"body_in_way", "cells_taken", "deadline"})
    void aWalkThatWasHinderedNotBlockedSaysNothingOfItsStand(String reason) {
        firstWalk();
        body.last().fail(reason, "");
        assertTrue(walksAgain(1), "it is sent again");
        assertEquals(0, job.crew().deferrals.avoiding());
        assertEquals(1, failed(reason), "it still says so in its numbers");
    }

    @ParameterizedTest
    @ValueSource(strings = {"stuck", "no_progress"})
    void aWalkThatGotNowhereStillBlamesItsStand(String reason) {
        firstWalk();
        body.last().fail(reason, "");
        assertTrue(walksAgain(1));
        assertEquals(1, job.crew().deferrals.avoiding());
    }

    @Test
    void aWalkTheMotorRefusedSaysNothingOfItsStand() {
        firstWalk();
        body.last().fail("refused", "motor_lost_order");
        assertTrue(walksAgain(1));
        assertEquals(0, job.crew().deferrals.avoiding());
        assertEquals(1, failed("refused"), "it still says so in its numbers");
    }

    /** The stand it was sent to is left alone by this body only; no stand is blamed for the others. */
    @Test
    void aBodyWithNowhereToGoLeavesThatStandAloneAndBlamesNoStand() {
        firstWalk();
        Object stand = goal();
        ((ActionHandle) body.last()).failBoxedIn("unreachable", "nothing to stand on");
        long walks = walks();
        assertTrue(walksAgain(walks), "it tries another stand");
        assertNotEquals(stand, goal(), "not the one it just could not leave for");
        assertEquals(0, job.crew().deferrals.avoiding());
    }

    /** Once the ground around it changes it may try the stand again. */
    @Test
    void theStandIsOpenAgainWhenTheGroundAroundTheBodyChanges() {
        firstWalk();
        Object stand = goal();
        ((ActionHandle) body.last()).failBoxedIn("unreachable", "nothing to stand on");
        assertTrue(walksAgain(1), "it goes to another stand");
        assertNotEquals(stand, goal());
        world.set(new Cell(2, 65, 1), "minecraft:stone"); // beside the cell, off the way to the stand: the board's version moves
        body.last().fail("cancelled", "");
        assertTrue(walksAgain(2));
        assertEquals(stand, goal(), "it is the best stand again");
    }

    /** Each walk it is sent on tells it the same; when none is left to offer the job is blocked, not walking until the stall rule ends it. */
    @Test
    void aJobWhoseBodyIsShutInOnEveryStandEndsBlocked() {
        firstWalk();
        for (int i = 0; i < 200 && job.snapshot().get("stop") == null; i++) {
            ActionHandle last = (ActionHandle) body.last();
            if (last.status() == com.vulpine.mcb.core.body.Action.Status.RUNNING) last.failBoxedIn("unreachable", "nothing to stand on");
            hub.tick(++tick);
        }
        assertEquals("blocked", job.snapshot().get("stop"));
        assertEquals(0, job.crew().deferrals.avoiding());
    }

    /** Where the newest walk was sent. */
    private Object goal() {
        return body.calls().getLast().args().get(0);
    }

    private Map<?, ?> bodyStats() {
        return (Map<?, ?>) ((Map<?, ?>) job.snapshot().get("bodies")).get("a");
    }

    private int failed(String reason) {
        Object n = ((Map<?, ?>) bodyStats().get("failed")).get(reason);
        return n == null ? 0 : (Integer) n;
    }
}
