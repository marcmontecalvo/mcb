package com.vulpine.mcb.core.gather;

import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.crew.CrewStocks;
import com.vulpine.mcb.core.job.JobContext;
import com.vulpine.mcb.core.job.JobHub;
import com.vulpine.mcb.core.job.JobRequest;
import com.vulpine.mcb.core.job.Task;
import com.vulpine.mcb.core.reach.ReachFixtures;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.DropView;
import com.vulpine.mcb.core.world.EntityView;
import com.vulpine.mcb.core.world.WorldChanges;
import com.vulpine.mcb.core.world.WorldScan;
import com.vulpine.mcb.core.world.WorldView;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

import static com.vulpine.mcb.core.gather.GatherRig.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * What a task stopped short at a clean point does and does not count for: it is no step, it looked at nothing, and
 * it moves the stall clock only if the body really brought something in on the way.
 */
class StopShortAccountingTest {
    private final GatherRig rig = new GatherRig();
    private final ActingBody bot = rig.body("bot", 0, 0);
    private final Cell far = new Cell(12, 64, 0);

    private JobContext context() {
        return new JobContext() {
            @Override public String dimension() { return rig.dimension(); }
            @Override public WorldView world() { return rig.world; }
            @Override public EntityView entities() { return rig.entities(); }
            @Override public DropView drops() { return rig.drops(); }
            @Override public WorldScan scan() { return rig.scan(); }
            @Override public void watch(Box box, WorldChanges changes) { }
            @Override public JobHub hub() { return rig.hub; }
        };
    }

    private GatherJob job;

    /** A worker for the body that nobody ticks but the test, so the body stays where it is unless the rig moves it. */
    private GatherWorker worker(Map<String, Integer> share, Map<String, Object> more) {
        var payload = new java.util.LinkedHashMap<String, Object>(Map.of("want", share, "home", List.of(0, 64, 0)));
        payload.putAll(more);
        job = (GatherJob) GatherJob.factory(rig.pack, ReachFixtures::world, CrewStocks.own())
            .create(new JobRequest("g", GatherJob.KIND, payload), context());
        job.join(bot);
        var worker = new GatherWorker(job, bot);
        worker.assign(share);
        return worker;
    }

    // An Explore that is told to wrap up.

    @Test
    void aWrappedUpExploreEndsShortNotDone() {
        var ops = new GatherOps(bot, new StepBoard(rig.hub.claims(), "bot"));
        var task = new Explore(ops, far, far, WalkRules.OPEN);
        task.tick(1);
        assertTrue(ops.active());
        task.wrapUp();
        assertEquals(Task.Status.DONE, task.tick(2));
        assertTrue(task.stoppedShort());
        assertFalse(task.arrived());
        assertFalse(ops.active());
    }

    @Test
    void anExploreThatGotThereIsDoneNotStoppedShort() {
        var ops = new GatherOps(bot, new StepBoard(rig.hub.claims(), "bot"));
        var task = new Explore(ops, far, far, WalkRules.OPEN);
        for (int t = 1; t < 400 && task.tick(t) == Task.Status.RUNNING; t++) rig.tick();
        assertEquals(Task.Status.DONE, task.tick(400));
        assertTrue(task.arrived());
        assertFalse(task.stoppedShort());
    }

    @Test
    void aWrappedUpExploreDoesNotResetTheStallClock() {
        var worker = worker(Map.of(LOG, 1), Map.of("explore_cap", 32, "vision_radius", 8));
        long tick = 1;
        while (bot.asked("goTo") == 0 && tick < 50) worker.tick(tick++);
        assertEquals(1, bot.asked("goTo"), bot.log.toString());
        worker.reassign(Map.of());
        worker.tick(tick++);
        assertTrue(worker.settled());
        assertEquals(1, bot.asked("goTo"));
        // Nothing was brought in, so the clock still runs from the first tick of the body.
        assertTrue(worker.useful.stuck(1202), "the clock was reset by an Explore that looked at nothing");
    }

    @Test
    void aWrappedUpExploreLeavesNoPlaceHeldAsGoneTo() {
        var worker = worker(Map.of(LOG, 1), Map.of("explore_cap", 32, "vision_radius", 8));
        long tick = 1;
        while (bot.asked("goTo") == 0 && tick < 50) worker.tick(tick++);
        worker.reassign(Map.of());
        worker.tick(tick);
        // The body is going nowhere now: no place on its rings is kept from the others on its account.
        for (Cell place : Explore.rings(job.home(), 32)) assertFalse(job.searched.another("other", place), place.text());
    }

    // A hunt that is told to wrap up after its kill.

    @Test
    void aHuntStoppedShortAfterItsKillStillCountsTheGain() {
        rig.cow("a", 4, 0);
        var worker = worker(Map.of(BEEF, 4), Map.of("explore_cap", 0));
        while (bot.asked("fight") == 0 && rig.now < 100) {
            rig.tick();
            worker.tick(rig.now);
        }
        assertEquals(1, bot.asked("fight"), bot.log.toString());
        // The kill is already ordered; the job's shares change and the body is to settle.
        worker.reassign(Map.of());
        for (int i = 0; i < 60; i++) {
            rig.tick();
            worker.tick(rig.now);
        }
        assertEquals(1, worker.ops.killed);
        assertEquals(2, bot.count(BEEF), "the meat is brought in before it stops");
        assertTrue(worker.settled());
        assertEquals(1, bot.asked("fight"));
        assertFalse(worker.useful.stuck(1202), "a kill that brought meat in did not move the stall clock");
    }
}
