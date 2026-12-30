package com.vulpine.mcb.core.job;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.ScriptedBody;
import com.vulpine.mcb.core.job.AgendaFixtures.Script;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** Only one thing drives a body: the hub's other ways of taking or stopping it respect a stop that holds it. */
class JobHubAgendaTest {
    private static final String OVERWORLD = "minecraft:overworld";
    private final JobHub hub = new JobHub();
    private final ScriptedBody a = new ScriptedBody("a");
    private long tick;

    /** A job whose tick throws once told to. */
    private static final class Breaking extends JobHubTest.TestJob {
        boolean breakNow;

        Breaking(String id) { super(id); }

        @Override public void tick(long tick) {
            if (breakNow) throw new IllegalStateException("boom");
            super.tick(tick);
        }
    }

    private void tick(int n) {
        for (int i = 0; i < n; i++) hub.tick(++tick);
    }

    private BodyAgenda agenda() {
        return hub.agendas().of("a").orElseThrow();
    }

    /** Stop work that walks the body it is given and runs until cancelled; the walks it started are kept. */
    private static Script walking(List<Action> walks) {
        Script s = new Script(Integer.MAX_VALUE);
        s.custom = (Body body, Long at) -> {
            walks.add(body.goTo(Goal.near(new Cell(20, 64, 0), 1)));
            return new Task() {
                private Status status = Status.RUNNING;
                private String reason = "";

                @Override public Status tick(long t) { return status; }
                @Override public String reason() { return reason; }
                @Override public void cancel() { cancel("cancelled"); }
                @Override public void cancel(String why) {
                    status = Status.FAILED;
                    reason = why;
                    s.log.add("cancel " + why);
                }
            };
        };
        return s;
    }

    @Test
    void dangerEndsTheStopThatHasTheBodyAsPreemptedAndNoStopStartsUntilItIsOver() {
        hub.start(new JobHubTest.TestJob("j1"), OVERWORLD, List.of(a));
        List<Action> walks = new ArrayList<>();
        Script work = walking(walks);
        StopTicket running = agenda().post(StopRequest.of("give", "k1", "needs", Urgency.NOW, work));
        tick(1);
        assertEquals(Optional.of(running), agenda().current());

        StopTicket defend = agenda().post(StopRequest.of("defend", "z", "guard", Urgency.DANGER, new Script(50)));
        tick(1);

        assertEquals(StopTicket.State.FAILED, running.state());
        assertEquals("preempted:defend", running.reason());
        assertTrue(work.log.contains("cancel preempted:defend"), "the partner is told why");
        assertEquals(Action.Status.FAILED, walks.getFirst().status(), "the stop's walk is stopped for it");
        assertEquals(Optional.of(defend), agenda().current());

        StopTicket waiting = agenda().post(StopRequest.of("take", "k2", "needs", Urgency.NOW, new Script(5)));
        tick(5);
        assertEquals(Optional.of(defend), agenda().current(), "not even a NOW stop takes it from there");
        assertEquals(StopTicket.State.PENDING, waiting.state());

        defend.cancel();
        tick(1);
        assertEquals(Optional.of(waiting), agenda().current());
    }

    @Test
    void aJobThatBreaksWhileItsBodyIsOnAStopLeavesTheStopsActionAlone() {
        Breaking job = new Breaking("j1");
        hub.start(job, OVERWORLD, List.of(a));
        List<Action> walks = new ArrayList<>();
        StopTicket stop = agenda().post(StopRequest.of("give", "k", "needs", Urgency.NOW, walking(walks)));
        tick(1);
        assertEquals(Optional.of(stop), agenda().current());

        job.breakNow = true;
        tick(1);

        assertTrue(hub.jobOf("a").isEmpty(), "the job is over");
        assertEquals(Action.Status.RUNNING, walks.getFirst().status(), "the stop, not the job, drives the body");
        assertEquals(StopTicket.State.RUNNING, stop.state());
    }

    @Test
    void aJobThatBreaksStillStopsItsOwnBodyThatNoStopHolds() {
        Breaking job = new Breaking("j1");
        hub.start(job, OVERWORLD, List.of(a));
        Action walk = a.goTo(Goal.near(new Cell(20, 64, 0), 1));
        job.breakNow = true;
        tick(1);
        assertEquals("cancelled", walk.reason());
    }

    @Test
    void aRouteWhosePauseThrowsEndsItsJobLoudlyAndTheOtherAgendasStillTick() {
        ScriptedBody b = new ScriptedBody("b");
        hub.start(new JobHubTest.TestJob("j1"), OVERWORLD, List.of(a));
        hub.start(new JobHubTest.TestJob("j2"), OVERWORLD, List.of(b));
        hub.agendas().bind("a", new AgendaFixtures.TestRoute() {
            @Override public boolean declaresBreaks() { return false; }
            @Override public Pause pause() { throw new IllegalStateException("pause broke"); }
        });
        StopTicket other = hub.agendas().of("b").orElseThrow()
            .post(StopRequest.of("give", "k", "needs", Urgency.NOW, new Script(50)));

        tick(1);

        assertTrue(hub.jobOf("a").isEmpty(), "the job whose route threw is over");
        assertTrue(hub.events(0).stream().anyMatch(e -> e.type().equals("job_error")));
        assertEquals(StopTicket.State.RUNNING, other.state(), "the next body's agenda ticked in the same tick");
    }
}
