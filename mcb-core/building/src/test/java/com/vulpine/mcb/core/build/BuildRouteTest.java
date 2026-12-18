package com.vulpine.mcb.core.build;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.body.ScriptedBody;
import com.vulpine.mcb.core.build.testing.BuildRig;
import com.vulpine.mcb.core.build.testing.Puppet;
import com.vulpine.mcb.core.job.BodyAgenda;
import com.vulpine.mcb.core.job.JobEvent;
import com.vulpine.mcb.core.job.JobHub;
import com.vulpine.mcb.core.job.JobStatus;
import com.vulpine.mcb.core.job.StopRequest;
import com.vulpine.mcb.core.job.StopTicket;
import com.vulpine.mcb.core.job.StopWork;
import com.vulpine.mcb.core.job.Task;
import com.vulpine.mcb.core.job.Urgency;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.MemoryWorld;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * The build worker is the route of its body's agenda: a stop takes the body at the worker's break points (a plain walk
 * to a stand is one, A1; the moment between two cells is another), the unit it was on is dropped unjudged, the body is
 * decided for afresh when it is back, and the time away is no stall.
 */
class BuildRouteTest {
    static final String PLANKS = "minecraft:oak_planks";
    static final String STONE = "minecraft:stone";

    final MemoryWorld world = new MemoryWorld();
    final JobHub hub = new JobHub();
    final BuildRig rig = new BuildRig(world, hub);
    long tick;
    int posts;

    BuildRouteTest() {
        world.fill(Box.of(new Cell(-12, 64, -12), new Cell(16, 64, 16)), STONE);
    }

    /** What a stop does on the body: stands still for {@code ticks}. */
    static final class Wait implements StopWork {
        final int ticks;
        final List<Body> started = new ArrayList<>();
        final List<String> cancelled = new ArrayList<>();
        int ran;

        Wait(int ticks) { this.ticks = ticks; }

        @Override
        public Task start(Body body, long tick) {
            started.add(body);
            return new Task() {
                private Status status = Status.RUNNING;
                private String why = "";

                @Override public Status tick(long now) {
                    if (status == Status.RUNNING && ++ran >= ticks) status = Status.DONE;
                    return status;
                }

                @Override public String reason() { return why; }

                @Override public void cancel(String reason) {
                    if (status != Status.RUNNING) return;
                    status = Status.FAILED;
                    why = reason;
                    cancelled.add(reason);
                }

                @Override public void cancel() { cancel("cancelled"); }
            };
        }
    }

    BuildJob start(Map<Cell, String> cells, ScriptedBody... bodies) {
        BuildJob job = rig.job(BuildRig.template(cells), BuildOptions.defaults());
        world.listen(job.changes());
        hub.start(job, BuildRig.DIMENSION, List.of(bodies));
        return job;
    }

    void step(ScriptedBody... bodies) {
        hub.tick(++tick);
        for (ScriptedBody b : bodies) Puppet.play(b, world);
    }

    BodyAgenda agenda(String id) {
        return hub.agendas().of(id).orElseThrow();
    }

    StopTicket post(String body, Urgency urgency, Wait work) {
        return agenda(body).post(new StopRequest("give", "k" + posts++, "test", urgency, StopRequest.NO_DEADLINE, work.ticks, work));
    }

    List<JobEvent> events(String type) {
        return hub.events(0).stream().filter(e -> e.type().equals(type)).toList();
    }

    /** Plays the job out: it must end DONE with nothing failed, stalled or fought over. */
    void finish(BuildJob job, ScriptedBody... bodies) {
        for (int i = 0; i < 4000 && !job.status().terminal(); i++) step(bodies);
        assertEquals(JobStatus.DONE, job.status(), String.valueOf(job.snapshot()));
        assertTrue(events("job_worker_stalled").isEmpty(), events("job_worker_stalled").toString());
        assertTrue(events("body_conflict").isEmpty(), events("body_conflict").toString());
    }

    /** A body far from a row of planks: its first action is a walk to a stand. */
    ScriptedBody walkerToARow() {
        return BuildJobTest.body("a", new Cell(12, 65, 12), PLANKS, 8);
    }

    @Test
    void aStopPostedOnAWalkStartsWithinAFewTicksNotAtTheWalksEnd() {
        ScriptedBody a = walkerToARow();
        BuildJob job = start(BuildJobTest.row(3), a);
        step();
        assertEquals("goTo", a.calls().getLast().op());
        assertTrue(a.busy(), "walking to its stand");
        long posted = tick;
        StopTicket stop = post("a", Urgency.AT_BREAK, new Wait(5));
        step();
        step();
        step();
        assertNotEquals(StopTicket.State.PENDING, stop.state(), hub.events(0).toString());
        assertTrue(stop.startedAt() - posted <= 3, "started at " + stop.startedAt() + ", posted " + posted);
        assertFalse(a.busy(), "the walk was dropped where the body stood");
        assertEquals(12.5, a.pose().x(), 0.001);
        finish(job, a);
    }

    @Test
    void theWalkDroppedForAStopIsNeitherAFailureNorADeferralAndItsStandIsFree() {
        ScriptedBody a = walkerToARow();
        BuildJob job = start(BuildJobTest.row(3), a);
        step();
        StopTicket stop = post("a", Urgency.AT_BREAK, new Wait(5));
        for (int i = 0; i < 4; i++) step();
        assertEquals(Map.of(), BuildJobTest.bodyStats(job, "a").get("failed"));
        assertTrue(job.crew().deferrals.snapshot(tick).isEmpty(), String.valueOf(job.crew().deferrals.snapshot(tick)));
        finish(job, a);
        assertEquals(StopTicket.State.DONE, stop.state(), "the stop ran its work");
        assertEquals(3, BuildJobTest.bodyStats(job, "a").get("placed"));
    }

    @Test
    void aBodyMidPlaceFinishesTheCellBeforeAStopStarts() {
        ScriptedBody a = BuildJobTest.body("a", new Cell(1, 65, 2), PLANKS, 8);
        BuildJob job = start(BuildJobTest.row(4), a);
        step();
        assertEquals("placeBlock", a.calls().getLast().op());
        Cell placing = (Cell) a.calls().getLast().args().get(0);
        assertEquals(Action.Status.RUNNING, a.last().status());
        StopTicket stop = post("a", Urgency.AT_BREAK, new Wait(5));
        step();
        step();
        assertEquals(StopTicket.State.PENDING, stop.state(), "a place is not a break");
        assertEquals(Action.Status.RUNNING, a.last().status(), "the place is left alone");
        Puppet.play(a, world);
        step();
        assertNotEquals(StopTicket.State.PENDING, stop.state(), "between two cells it takes the body");
        assertEquals(PLANKS, world.state(placing), "the cell it was on is finished");
        finish(job, a);
    }

    @Test
    void aNowStopTakesTheBodyMidPlaceAndTheCellIsNoFailure() {
        ScriptedBody a = BuildJobTest.body("a", new Cell(1, 65, 2), PLANKS, 8);
        BuildJob job = start(BuildJobTest.row(4), a);
        step();
        assertEquals(Action.Status.RUNNING, a.last().status());
        StopTicket stop = post("a", Urgency.NOW, new Wait(5));
        step();
        assertNotEquals(StopTicket.State.PENDING, stop.state());
        assertEquals(Map.of(), BuildJobTest.bodyStats(job, "a").get("failed"));
        assertTrue(job.crew().deferrals.snapshot(tick).isEmpty());
        finish(job, a);
    }

    @Test
    void theStallWatchIsSilentAndShareDoneFalseWhileAStopHasTheBody() {
        ScriptedBody a = BuildJobTest.body("a", new Cell(1, 65, 2), PLANKS, 8);
        BuildJob job = start(BuildJobTest.row(3), a);
        step(a);
        StopTicket stop = post("a", Urgency.NOW, new Wait(580));
        for (int i = 0; i < 590 && !stop.state().terminal(); i++) {
            step(a);
            Worker w = job.workers().get("a");
            if (w != null && !stop.state().terminal()) {
                assertFalse(w.shareDone(), "away at tick " + tick);
                assertTrue(w.busy(), "away is not free for an errand, tick " + tick);
            }
        }
        assertEquals(StopTicket.State.DONE, stop.state(), stop.reason());
        assertTrue(events("job_worker_stalled").isEmpty());
        assertFalse(job.status().terminal() && job.status() != JobStatus.DONE, String.valueOf(job.snapshot()));
        finish(job, a);
    }

    @Test
    void aShortStopKeepsTheClaimsAndALongOneGivesThemBack() {
        ScriptedBody a = walkerToARow();
        BuildJob job = start(BuildJobTest.row(3), a);
        step();
        assertFalse(rig.claims.keysOf("a", tick).isEmpty(), "the walk holds its stand");
        post("a", Urgency.AT_BREAK, new Wait(50));
        for (int i = 0; i < 20; i++) step();
        assertFalse(rig.claims.keysOf("a", tick).isEmpty(), "a short stop keeps the claims, renewed: tick " + tick);
        finish(job, a);

        ScriptedBody c = walkerToARow();
        BuildRouteTest other = new BuildRouteTest();
        BuildJob again = other.start(BuildJobTest.row(3), c);
        other.step();
        other.post("a", Urgency.AT_BREAK, new Wait((int) BodyAgenda.SHORT_TICKS + 100));
        for (int i = 0; i < 20; i++) other.step();
        assertTrue(other.rig.claims.keysOf("a", other.tick).isEmpty(), "a long stop gives back what only this body held");
        for (int i = 0; i < (int) BodyAgenda.SHORT_TICKS + 200 && !again.status().terminal(); i++) other.step(c);
        other.finish(again, c);
    }

    @Test
    void aWorkerThatIsEndedByItsRequesterStopsLikeAStall() {
        ScriptedBody a = walkerToARow();
        BuildJob job = start(BuildJobTest.row(3), a);
        step();
        agenda("a").endRoute("test_over", "tester");
        for (int i = 0; i < 5 && !job.status().terminal(); i++) step(a);
        assertEquals(JobStatus.FAILED, job.status(), String.valueOf(job.snapshot()));
        assertEquals(1, events("job_worker_stalled").size(), hub.events(0).toString());
    }

    @Test
    void aWorkerWithNothingToDoTakesAWhenIdleStop() {
        ScriptedBody a = BuildJobTest.body("a", new Cell(1, 65, 2), PLANKS, 8);
        ScriptedBody idle = BuildJobTest.body("idle", new Cell(8, 65, 2));
        BuildJob job = start(BuildJobTest.row(1), a, idle);
        for (int i = 0; i < 30; i++) step(a, idle);
        Wait work = new Wait(3);
        StopTicket stop = post("idle", Urgency.WHEN_IDLE, work);
        for (int i = 0; i < 30 && !stop.state().terminal(); i++) step(a, idle);
        assertEquals(StopTicket.State.DONE, stop.state(), stop.reason());
        assertEquals(1, work.started.size());
        assertTrue(events("body_conflict").isEmpty());
        assertTrue(job.status() == JobStatus.DONE || !job.status().terminal());
    }
}
