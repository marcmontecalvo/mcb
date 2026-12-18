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
        BuildContext ctx = BuildContext.live(world, BuildRig.NO_DROPS, Facts.vanilla(), hub, rig.ledger, ShapeTable.vanilla(), ReachFixtures.blocks(),
            BuildRig.DIMENSION, BuildRig.NOWHERE);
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

    /** "Shut in", says the walk, and the ground round the body says otherwise: the walk failed like any other. */
    @Test
    void aBoxedInWalkOfABodyThatCanWalkAwayBlamesItsStandForAWhile() {
        firstWalk();
        Object stand = goal();
        ((ActionHandle) body.last()).failBoxedIn("unreachable", "no way");
        assertTrue(walksAgain(1), "it tries another stand");
        assertNotEquals(stand, goal());
        assertEquals(1, job.crew().deferrals.avoiding(), "for a while, as any stand that did not work");
    }

    /** The body was walled in on the way: the stand is no worse for it, the body has to get out first. */
    @Test
    void aWalkThatFailedBecauseTheBodyWasWalledInBlamesNoStand() {
        firstWalk();
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                if (dx == 0 && dz == 0) continue;
                world.set(new Cell(dx, 65, 8 + dz), "minecraft:bedrock");
                world.set(new Cell(dx, 66, 8 + dz), "minecraft:bedrock");
            }
        }
        ((ActionHandle) body.last()).failBoxedIn("unreachable", "walled in");
        hub.tick(++tick);
        assertEquals(0, job.crew().deferrals.avoiding());
    }

    /**
     * Every stand fails, the first one only once: nothing excludes it for good, so it is tried again when its
     * backoff ends and the job finishes (it used to end blocked with every stand struck off).
     */
    @Test
    void aStandThatFailedOnceIsTriedAgainThoughEveryOtherStandFailsToo() {
        firstWalk();
        Object good = goal();
        boolean refused = false;
        for (int i = 0; i < 3000 && job.snapshot().get("stop") == null; i++) {
            if (body.last().status() == com.vulpine.mcb.core.body.Action.Status.RUNNING) {
                ScriptedBody.Call call = body.calls().getLast();
                boolean walk = call.op().equals("goTo");
                if (walk && (!refused || !call.args().get(0).equals(good))) {
                    refused |= call.args().get(0).equals(good);
                    ((ActionHandle) body.last()).failBoxedIn("unreachable", "no way");
                } else {
                    Puppet.play(body, world);
                }
            }
            hub.tick(++tick);
        }
        assertEquals(COBBLE, world.state(CELL), String.valueOf(job.snapshot()));
        assertEquals("done", job.snapshot().get("stop"), String.valueOf(job.snapshot()));
    }

    /**
     * Every walk ends where the cell is not reached from (a stand judged from its middle, a walk some centimetres off it):
     * each stand is avoided for longer each time, and the second time the same stand misses it counts against the cell,
     * so the cell is set aside as any cell that fails twice is, instead of the body going to and fro for good (Fault #3).
     */
    @Test
    void aCellMissedFromTheSameStandsAgainIsSetAsideAsMissed() {
        firstWalk();
        for (int i = 0; i < 6000 && !deferred("missed_stand"); i++) {
            if (body.last().status() == com.vulpine.mcb.core.body.Action.Status.RUNNING) {
                if (body.calls().getLast().op().equals("goTo")) ((ActionHandle) body.last()).done("arrived");
                else Puppet.play(body, world);
            }
            hub.tick(++tick);
        }
        assertTrue(deferred("missed_stand"), String.valueOf(job.snapshot()));
    }

    private boolean deferred(String reason) {
        return String.valueOf(job.snapshot().get("deferred")).contains(reason);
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
