package com.vulpine.mcb.core.job;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.ScriptedBody;
import com.vulpine.mcb.core.job.AgendaFixtures.Script;
import com.vulpine.mcb.core.job.AgendaFixtures.TestRoute;
import com.vulpine.mcb.core.world.Cell;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The agenda: who gets the body, when, and what the route and the requesters are told. */
class BodyAgendaTest {
    private final JobHub hub = new JobHub();
    private final ScriptedBody body = new ScriptedBody("b1");
    private final TestRoute route = new TestRoute();
    private BodyAgenda agenda;
    private long tick;

    @BeforeEach
    void attach() {
        agenda = hub.agendas().attach(body);
        hub.agendas().bind("b1", route);
    }

    private void tick(int n) {
        for (int i = 0; i < n; i++) hub.tick(++tick);
    }

    private StopTicket post(String kind, String key, Urgency urgency, StopWork work) {
        return agenda.post(StopRequest.of(kind, key, "test", urgency, work));
    }

    private List<String> types() {
        return hub.events(0).stream().map(JobEvent::type).filter(t -> t.startsWith("stop_") || t.startsWith("body_")).toList();
    }

    private JobEvent last(String type) {
        return hub.events(0).stream().filter(e -> e.type().equals(type)).reduce((a, b) -> b).orElseThrow();
    }

    @Test
    void pendingStopsRunByUrgencyThenDeadlineThenPostOrder() {
        Script w = new Script(1);
        StopTicket idle = post("tidy", "a", Urgency.WHEN_IDLE, w);
        StopTicket late = agenda.post(StopRequest.of("eat", "b", "t", Urgency.AT_BREAK, w).withDeadline(500));
        StopTicket soon = agenda.post(StopRequest.of("pickup", "c", "t", Urgency.AT_BREAK, w).withDeadline(100));
        StopTicket first = post("give", "d", Urgency.AT_BREAK, w);
        StopTicket second = post("give", "e", Urgency.AT_BREAK, w);
        assertEquals(List.of(soon, late, first, second, idle), agenda.pending());
    }

    @Test
    void aSecondPostOfTheSameStopIsTheSameTicketWithTheUrgencyRaisedAndTheDeadlinePulledIn() {
        Script w = new Script(1);
        StopTicket a = agenda.post(StopRequest.of("eat", "k", "t", Urgency.WHEN_IDLE, w).withDeadline(900));
        StopTicket b = agenda.post(StopRequest.of("eat", "k", "t", Urgency.AT_BREAK, w).withDeadline(300));
        StopTicket c = agenda.post(StopRequest.of("eat", "k", "t", Urgency.WHEN_IDLE, w).withDeadline(700));
        assertSame(a, b);
        assertSame(a, c);
        assertEquals(1, agenda.pending().size());
        assertEquals(Urgency.AT_BREAK, a.request().urgency(), "never lowered");
        assertEquals(300, a.request().deadline(), "pulled in, never pushed out");
        assertEquals(1, types().stream().filter(t -> t.equals("stop_requested")).count());
        assertNotSame(a, post("eat", "other", Urgency.AT_BREAK, w), "another key is another stop");
        assertNotSame(a, post("take", "k", Urgency.AT_BREAK, w), "another kind is another stop");
    }

    @Test
    void anAtBreakStopWaitsForTheRoutesBreakAndAWhenIdleStopForItsIdleness() {
        StopTicket eat = post("eat", "e", Urgency.AT_BREAK, new Script(2));
        StopTicket tidy = post("tidy", "t", Urgency.WHEN_IDLE, new Script(2));
        tick(3);
        assertEquals(StopTicket.State.PENDING, eat.state(), "a route that declares its breaks is not read");
        assertFalse(agenda.atBreak(Pause.BUSY, tick));
        assertEquals(StopTicket.State.PENDING, eat.state());
        assertTrue(agenda.atBreak(Pause.BREAK, tick), "a break admits the at-break stop");
        assertEquals(StopTicket.State.RUNNING, eat.state());
        assertEquals(StopTicket.State.PENDING, tidy.state(), "and not the when-idle one");
        assertEquals(List.of("yield eat"), route.calls);
        assertTrue(agenda.away());
        assertEquals(Optional.of(eat), agenda.current());
        tick(2);
        assertEquals(StopTicket.State.DONE, eat.state());
        assertEquals(List.of("yield eat", "rejoin eat"), route.calls, "the pending when-idle stop does not follow a break");
        assertFalse(agenda.away());
        assertTrue(agenda.atBreak(Pause.IDLE, tick));
        assertEquals(StopTicket.State.RUNNING, tidy.state());
    }

    @Test
    void aRouteAtItsBreakWithNothingPendingKeepsTheBody() {
        assertFalse(agenda.atBreak(Pause.IDLE, 1));
        assertTrue(route.calls.isEmpty());
    }

    @Test
    void aNowStopTakesTheBodyAtTheNextTickMidUnitAndCancelsItsAction() {
        Action walk = body.goTo(Goal.near(new Cell(9, 64, 9), 1));
        StopTicket defend = post("defend", "z", Urgency.NOW, new Script(5));
        assertEquals(Action.Status.RUNNING, walk.status());
        tick(1);
        assertEquals(StopTicket.State.RUNNING, defend.state());
        assertEquals("cancelled", walk.reason(), "the body's action is cancelled for it");
        assertEquals(List.of("yield defend"), route.calls);
    }

    @Test
    void aNowStopPostedInMidAirStartsOnLanding() {
        Action walk = body.goTo(Goal.near(new Cell(900, 64, 9), 1));
        body.aloft(true);
        StopTicket defend = post("defend", "z", Urgency.NOW, new Script(5));
        tick(40);
        assertEquals(StopTicket.State.PENDING, defend.state());
        assertEquals(Action.Status.RUNNING, walk.status());
        body.aloft(false);
        tick(1);
        assertEquals(StopTicket.State.RUNNING, defend.state());
    }

    @Test
    void aNowStopInMidAirLeavesTheLowerOneThatFliesTheBody() {
        StopTicket eat = post("eat", "a", Urgency.AT_BREAK, new Script(90));
        agenda.atBreak(Pause.IDLE, 1);
        tick(1);
        body.aloft(true);
        StopTicket defend = post("defend", "z", Urgency.NOW, new Script(5));
        tick(3);
        assertEquals(List.of(StopTicket.State.RUNNING, StopTicket.State.PENDING), List.of(eat.state(), defend.state()));
        body.aloft(false);
        tick(1);
        assertEquals(StopTicket.State.RUNNING, defend.state());
    }

    @Test
    void aNowStopPreemptsALowerOneThatRuns() {
        Script slow = new Script(50);
        Script fast = new Script(2);
        StopTicket give = post("give", "g", Urgency.AT_BREAK, slow);
        assertTrue(agenda.atBreak(Pause.BREAK, tick));
        tick(2);
        StopTicket defend = post("defend", "z", Urgency.NOW, fast);
        tick(1);
        assertEquals(StopTicket.State.FAILED, give.state());
        assertEquals("preempted:defend", give.reason(), "named by what took the body");
        assertEquals(1, slow.cancels, "its task is cancelled");
        assertEquals(StopTicket.State.RUNNING, defend.state());
        assertEquals(1, route.count("yield"), "the body was never handed back between the two");
        assertEquals("stop_preempted", types().stream().filter(t -> t.equals("stop_preempted")).findFirst().orElseThrow());
        assertEquals("give", last("stop_preempted").data().get("kind"));
        assertEquals("defend", last("stop_preempted").data().get("by"));
        tick(2);
        assertEquals(StopTicket.State.DONE, defend.state());
        assertEquals(1, route.count("rejoin"));
    }

    @Test
    void dangerTakesTheBodyFromARunningNowStopButNotFromAnotherDanger() {
        StopTicket sleep = post("sleep", "a", Urgency.NOW, new Script(50));
        tick(1);
        StopTicket defend = post("defend", "z", Urgency.DANGER, new Script(3));
        tick(1);
        assertEquals("preempted:defend", sleep.reason());
        assertEquals(StopTicket.State.RUNNING, defend.state());
        StopTicket other = post("defend", "y", Urgency.DANGER, new Script(1));
        tick(1);
        assertEquals(StopTicket.State.PENDING, other.state());
        tick(3);
        assertEquals(StopTicket.State.DONE, other.state());
        assertEquals(1, route.count("rejoin"));
    }

    @Test
    void dangerWaitsForNoBreakAndIsDeclinedByARouteThatFightsForItself() {
        assertTrue(Pause.BUSY.admits(Urgency.DANGER));
        assertTrue(Urgency.DANGER.urgent() && Urgency.NOW.urgent());
        assertFalse(Urgency.AT_BREAK.urgent() || Urgency.WHEN_IDLE.urgent());
        assertEquals(Urgency.DANGER, Urgency.NOW.max(Urgency.DANGER));
    }

    @Test
    void aNowStopDoesNotPreemptARunningNowStop() {
        StopTicket first = post("defend", "a", Urgency.NOW, new Script(3));
        tick(1);
        StopTicket second = post("defend", "b", Urgency.NOW, new Script(1));
        tick(1);
        assertEquals(StopTicket.State.RUNNING, first.state());
        assertEquals(StopTicket.State.PENDING, second.state());
        tick(3);
        assertEquals(StopTicket.State.DONE, first.state());
        assertEquals(StopTicket.State.DONE, second.state(), "it ran after, before the route got the body back");
        assertEquals(1, route.count("rejoin"));
    }

    @Test
    void stopsThatAreDueChainBeforeTheRouteIsGivenTheBodyBack() {
        StopTicket one = post("eat", "1", Urgency.AT_BREAK, new Script(1));
        StopTicket two = post("give", "2", Urgency.AT_BREAK, new Script(1));
        assertTrue(agenda.atBreak(Pause.BREAK, tick));
        tick(1);
        assertEquals(StopTicket.State.DONE, one.state());
        assertEquals(StopTicket.State.RUNNING, two.state());
        assertEquals(0, route.count("rejoin"));
        tick(1);
        assertEquals(StopTicket.State.DONE, two.state());
        assertEquals(List.of("yield eat", "rejoin give"), route.calls);
        assertEquals(List.of(two), route.rejoined);
    }

    @Test
    void aStopStartedMidUnitDoesNotChainAtBreakStopsThatWereNotAdmitted() {
        StopTicket defend = post("defend", "z", Urgency.NOW, new Script(1));
        StopTicket eat = post("eat", "e", Urgency.AT_BREAK, new Script(1));
        tick(2);
        assertEquals(StopTicket.State.DONE, defend.state());
        assertEquals(StopTicket.State.PENDING, eat.state(), "the route was mid-unit: it takes its break first");
        assertEquals(1, route.count("rejoin"));
    }

    @Test
    void aShortStopKeepsTheClaimsAndOneThatRunsLongLetsGoOnce() {
        Script w = new Script(2000);
        StopTicket quick = agenda.post(StopRequest.of("give", "q", "t", Urgency.AT_BREAK, w).expecting(100));
        agenda.atBreak(Pause.BREAK, tick);
        tick((int) BodyAgenda.SHORT_TICKS);
        assertEquals(0, route.count("letGo"), "within the short limit");
        tick(5);
        assertEquals(1, route.count("letGo"), "it overran");
        tick(50);
        assertEquals(1, route.count("letGo"), "once per absence");
        assertEquals(List.of("yield give", "letGo stop:give"), route.calls.subList(0, 2));
        quick.cancel();
        assertEquals(StopTicket.State.CANCELLED, quick.state());
        assertEquals(1, route.count("rejoin"));
    }

    @Test
    void aStopExpectedToBeLongLetsGoAsItStartsAndAgainInTheNextAbsence() {
        agenda.post(StopRequest.of("eat", "l", "t", Urgency.AT_BREAK, new Script(1)).expecting(BodyAgenda.SHORT_TICKS + 1));
        agenda.atBreak(Pause.BREAK, tick);
        assertEquals(List.of("yield eat", "letGo stop:eat"), route.calls);
        tick(1);
        agenda.post(StopRequest.of("eat", "m", "t", Urgency.AT_BREAK, new Script(1)).expecting(BodyAgenda.SHORT_TICKS + 1));
        agenda.atBreak(Pause.BREAK, tick);
        assertEquals(2, route.count("letGo"), "a new absence");
    }

    @Test
    void aPendingStopPastItsDeadlineExpiresAndSaysSo() {
        StopTicket pick = agenda.post(StopRequest.of("pickup", "p", "build", Urgency.AT_BREAK, new Script(1)).withDeadline(5));
        tick(5);
        assertEquals(StopTicket.State.PENDING, pick.state());
        tick(1);
        assertEquals(StopTicket.State.EXPIRED, pick.state());
        assertEquals(List.of(), agenda.pending());
        JobEvent ended = last("stop_ended");
        assertEquals("EXPIRED", ended.data().get("status"));
        assertEquals("deadline", ended.data().get("reason"));
        assertEquals(0, route.count("yield"));
    }

    @Test
    void aRouteThatFightsForItselfDeclinesANowStopButTakesTheOthers() {
        route.guarded = false;
        StopTicket defend = post("defend", "z", Urgency.NOW, new Script(1));
        StopTicket eat = post("eat", "e", Urgency.AT_BREAK, new Script(1));
        assertEquals(StopTicket.State.DECLINED, defend.state());
        assertEquals("unguarded", defend.reason());
        assertEquals(StopTicket.State.PENDING, eat.state());
        assertEquals("stop_declined", types().get(1));
        assertEquals(List.of(), agenda.pending().stream().filter(t -> t == defend).toList());
    }

    @Test
    void aBodyInNoJobRunsAStopAtOnce() {
        ScriptedBody loose = new ScriptedBody("loose");
        BodyAgenda a = hub.agendas().attach(loose);
        Script w = new Script(2);
        StopTicket t = a.post(StopRequest.of("tidy", "x", "chat", Urgency.WHEN_IDLE, w));
        tick(1);
        assertEquals(StopTicket.State.RUNNING, t.state());
        assertEquals(List.of(loose), w.bodies, "its own body, not a view of it");
        assertEquals(1, w.ran, "ticked the tick it started");
        tick(1);
        assertEquals(StopTicket.State.DONE, t.state());
    }

    @Test
    void aRouteThatDoesNotDeclareBreaksIsReadEachTick() {
        route.declares = false;
        route.pause = Pause.BUSY;
        StopTicket eat = post("eat", "e", Urgency.AT_BREAK, new Script(2));
        StopTicket tidy = post("tidy", "t", Urgency.WHEN_IDLE, new Script(1));
        tick(3);
        assertEquals(StopTicket.State.PENDING, eat.state());
        route.pause = Pause.BREAK;
        tick(1);
        assertEquals(StopTicket.State.RUNNING, eat.state());
        assertEquals(StopTicket.State.PENDING, tidy.state());
        tick(1);
        route.pause = Pause.IDLE;
        tick(2);
        assertEquals(StopTicket.State.DONE, tidy.state());
    }

    @Test
    void theStopWorkGetsThePlainBodyAndAStopThatFailsEndsFailedWithItsReason() {
        Script w = new Script(2, Task.Status.FAILED, "no_pickup");
        StopTicket t = post("give", "g", Urgency.AT_BREAK, w);
        agenda.atBreak(Pause.BREAK, tick);
        tick(2);
        assertEquals(List.of(body), w.bodies);
        assertEquals(StopTicket.State.FAILED, t.state());
        assertEquals("no_pickup", t.reason());
        assertEquals(tick, t.endedAt());
        assertEquals(1, route.count("rejoin"), "a failed stop still hands the body back");
    }

    @Test
    void workThatThrowsEndsItsStopFailed() {
        Script w = new Script(1);
        w.custom = (b, t) -> { throw new IllegalStateException("boom"); };
        StopTicket t = post("give", "g", Urgency.AT_BREAK, w);
        agenda.atBreak(Pause.BREAK, tick);
        assertEquals(StopTicket.State.FAILED, t.state());
        assertTrue(t.reason().startsWith("error:"), t.reason());
        assertEquals(1, route.count("rejoin"));
    }

    @Test
    void everyChangeIsAnEventWithTheStopsFields() {
        StopTicket t = post("give", "g1", Urgency.AT_BREAK, new Script(2));
        agenda.atBreak(Pause.BREAK, tick);
        tick(3);
        assertEquals(List.of("stop_requested", "stop_started", "stop_ended"), types());
        for (String type : types()) {
            Map<String, Object> d = last(type).data();
            assertEquals("b1", d.get("body"));
            assertEquals("give", d.get("kind"));
            assertEquals("g1", d.get("key"));
            assertEquals("test", d.get("from"));
            assertEquals("AT_BREAK", d.get("urgency"));
        }
        Map<String, Object> ended = last("stop_ended").data();
        assertEquals("DONE", ended.get("status"));
        assertEquals("", ended.get("reason"));
        assertEquals(t.endedAt() - t.startedAt(), ended.get("ticks"));
        assertEquals(BodyAgenda.SHORT_TICKS, ended.get("shortTicks"));
        assertEquals("none", last("stop_started").jobId(), "a body in no job: its events carry no job id");
    }

    @Test
    void aBodyInAJobHasItsStopsEventsUnderTheJobsId() {
        JobHubTest.TestJob job = new JobHubTest.TestJob("j1");
        ScriptedBody other = new ScriptedBody("b2");
        hub.start(job, JobHubTest.OVERWORLD, List.of(other));
        hub.agendas().of("b2").orElseThrow().post(StopRequest.of("eat", "e", "t", Urgency.WHEN_IDLE, new Script(1)));
        assertEquals("j1", last("stop_requested").jobId());
    }

    @Test
    void anAtBreakStopThatSeesNoBreakIsReportedStarvedOnce() {
        post("give", "g", Urgency.AT_BREAK, new Script(1));
        tick((int) BodyAgenda.STARVED_TICKS - 2);
        assertEquals(0, types().stream().filter(t -> t.equals("stop_starved")).count());
        tick(5);
        assertEquals(1, types().stream().filter(t -> t.equals("stop_starved")).count());
        tick(500);
        assertEquals(1, types().stream().filter(t -> t.equals("stop_starved")).count(), "once");
    }

    @Test
    void aRouteThatBreaksNowAndThenIsNeverStarved() {
        post("give", "g", Urgency.AT_BREAK, new Script(1));
        for (int i = 0; i < 3000; i++) {
            tick(1);
            if (i % 500 == 0) agenda.atBreak(Pause.BUSY, tick); // a break point was reached, it just was not free
        }
        assertEquals(0, types().stream().filter(t -> t.equals("stop_starved")).count());
    }

    @Test
    void theGuardedViewFailsTheRoutesActionsWhileAStopHasTheBody() {
        Body view = hub.agendas().view("b1");
        assertEquals("b1", view.id());
        assertEquals(Action.Status.RUNNING, view.goTo(Goal.near(new Cell(1, 64, 1), 1)).status(), "free: it passes through");
        view.cancel();
        assertFalse(body.busy());

        Script w = new Script(10);
        w.custom = (b, t) -> {
            Action a = b.goTo(Goal.near(new Cell(5, 64, 5), 1));
            return new Task() {
                @Override public Status tick(long t) { return a.status() == Action.Status.RUNNING ? Status.RUNNING : Status.DONE; }
                @Override public String reason() { return ""; }
                @Override public void cancel() { }
            };
        };
        post("give", "g", Urgency.AT_BREAK, w);
        agenda.atBreak(Pause.BREAK, tick);
        int calls = body.calls().size();
        Action mine = view.goTo(Goal.near(new Cell(9, 64, 9), 1));
        assertEquals(Action.Status.FAILED, mine.status());
        assertEquals(BodyAgenda.BODY_ON_STOP, mine.reason());
        assertEquals(calls, body.calls().size(), "never reached the body");
        assertEquals(Action.Status.FAILED, view.breakBlock(new Cell(0, 63, 0)).status());
        assertEquals(Action.Status.FAILED, view.placeBlock(new Cell(0, 63, 0), "minecraft:stone").status());
        assertEquals(Action.Status.FAILED, view.eat("minecraft:bread").status());
        assertEquals(Action.Status.FAILED, view.drop(Map.of("minecraft:bread", 1), new Cell(0, 64, 0)).status());
        assertEquals(5, types().stream().filter(t -> t.equals("body_conflict")).count(), "each refused action is an event");
        view.cancel();
        assertTrue(body.busy(), "a cancel from the route does not kill what the stop does");
        assertTrue(view.busy());
        assertEquals("b1", last("body_conflict").data().get("body"));
        assertEquals("give", last("body_conflict").data().get("kind"));
        assertEquals("drop", last("body_conflict").data().get("action"));
    }

    @Test
    void theViewReadsWhatTheBodyReadsAtAllTimes() {
        Body view = hub.agendas().view("b1");
        assertEquals(body.pose(), view.pose());
        assertEquals(body.inventory(), view.inventory());
        assertEquals(body.vitals(), view.vitals());
        assertEquals(body.inWater(), view.inWater());
        assertEquals(body.footedToBreak(), view.footedToBreak());
    }

    @Test
    void endingTheRouteCancelsWhatIsPendingTellsTheRouteAndNamesWho() {
        StopTicket give = post("give", "g", Urgency.AT_BREAK, new Script(1));
        agenda.endRoute("no_food", "needs");
        assertEquals(StopTicket.State.CANCELLED, give.state());
        assertEquals("no_food", route.ended);
        assertEquals("needs", last("stop_route_ended").data().get("from"));
        assertEquals("no_food", last("stop_route_ended").data().get("reason"));
    }

    @Test
    void cancellingAPendingStopTakesItOffTheAgenda() {
        StopTicket t = post("give", "g", Urgency.AT_BREAK, new Script(1));
        t.cancel();
        assertEquals(StopTicket.State.CANCELLED, t.state());
        assertEquals(List.of(), agenda.pending());
        t.cancel();
        assertEquals(1, types().stream().filter(x -> x.equals("stop_ended")).count(), "an ended stop is not ended twice");
    }

    @Test
    void escalatingAPendingStopRaisesItToNowAndNeverLowersIt() {
        StopTicket t = post("eat", "e", Urgency.WHEN_IDLE, new Script(5));
        t.escalate(Urgency.WHEN_IDLE);
        assertEquals(Urgency.WHEN_IDLE, t.request().urgency());
        t.escalate(Urgency.NOW);
        tick(1);
        assertEquals(StopTicket.State.RUNNING, t.state());
        t.escalate(Urgency.WHEN_IDLE);
        assertEquals(Urgency.NOW, t.request().urgency());
    }

    @Test
    void aDetachedBodyEndsItsStopsAndItsRouteIsNotRejoined() {
        StopTicket running = post("give", "g", Urgency.AT_BREAK, new Script(10));
        StopTicket pending = post("eat", "e", Urgency.WHEN_IDLE, new Script(1));
        agenda.atBreak(Pause.BREAK, tick);
        hub.agendas().detach("b1");
        assertEquals(StopTicket.State.FAILED, running.state());
        assertEquals("body_gone", running.reason());
        assertEquals(StopTicket.State.DECLINED, pending.state());
        assertEquals("body_gone", pending.reason());
        assertEquals(0, route.count("rejoin"));
        assertEquals(Optional.empty(), hub.agendas().of("b1"));
        assertFalse(hub.agendas().bodies().contains("b1"));
    }

    @Test
    void attachingABodyAgainReplacesItAndTheStopOnTheOldOneEnds() {
        Script w = new Script(10);
        StopTicket t = post("give", "g", Urgency.AT_BREAK, w);
        agenda.atBreak(Pause.BREAK, tick);
        ScriptedBody fresh = new ScriptedBody("b1");
        BodyAgenda again = hub.agendas().attach(fresh);
        assertSame(agenda, again, "the same agenda: the route stays");
        assertEquals(StopTicket.State.FAILED, t.state());
        assertEquals("body_replaced", t.reason());
        Script next = new Script(1);
        post("eat", "e", Urgency.AT_BREAK, next);
        again.atBreak(Pause.BREAK, tick);
        assertEquals(List.of(fresh), next.bodies);
    }

    @Test
    void aRouteBoundWhileAStopRunsIsToldTheBodyIsAway() {
        post("give", "g", Urgency.AT_BREAK, new Script(10));
        agenda.atBreak(Pause.BREAK, tick);
        TestRoute fresh = new TestRoute();
        hub.agendas().bind("b1", fresh);
        assertEquals(List.of("yield give"), fresh.calls, "the new route does not drive the body either");
    }

    @Test
    void theSnapshotShowsTheRunningStopAndWhatWaits() {
        post("give", "g", Urgency.AT_BREAK, new Script(10));
        post("eat", "e", Urgency.WHEN_IDLE, new Script(1));
        agenda.atBreak(Pause.BREAK, tick);
        tick(3);
        Map<String, Object> snap = agenda.snapshot();
        @SuppressWarnings("unchecked") Map<String, Object> current = (Map<String, Object>) snap.get("current");
        assertEquals("give", current.get("kind"));
        assertEquals("g", current.get("key"));
        assertEquals("test", current.get("from"));
        assertEquals(3L, current.get("ticks"));
        @SuppressWarnings("unchecked") List<Map<String, Object>> pending = (List<Map<String, Object>>) snap.get("pending");
        assertEquals("eat", pending.getFirst().get("kind"));
        assertEquals("WHEN_IDLE", pending.getFirst().get("urgency"));
        assertEquals(3L, pending.getFirst().get("waited"));
        assertEquals(Map.of("pending", List.of()), hub.agendas().of("b1").map(a -> {
            a.pending().forEach(StopTicket::cancel);
            return Map.of("pending", a.snapshot().get("pending"));
        }).orElseThrow());
    }

    @Test
    void aStopPostedToABodyNoneKnowsIsDeclinedNotLost() {
        BodyAgenda gone = hub.agendas().attach(new ScriptedBody("g"));
        hub.agendas().detach("g");
        StopTicket t = gone.post(StopRequest.of("give", "g", "t", Urgency.AT_BREAK, new Script(1)));
        assertEquals(StopTicket.State.DECLINED, t.state());
        assertEquals("body_gone", t.reason());
    }

    @Test
    void theHubTicksTheAgendasBeforeItsJobs() {
        StringBuilder order = new StringBuilder();
        JobHubTest.TestJob job = new JobHubTest.TestJob("j1") {
            @Override public void tick(long t) { order.append("job;"); }
        };
        ScriptedBody other = new ScriptedBody("b2");
        hub.start(job, JobHubTest.OVERWORLD, List.of(other));
        Script w = new Script(1);
        w.custom = (b, t) -> { order.append("stop;"); return new Task() {
            @Override public Status tick(long x) { order.append("task;"); return Status.DONE; }
            @Override public String reason() { return ""; }
            @Override public void cancel() { }
        }; };
        hub.agendas().of("b2").orElseThrow().post(StopRequest.of("defend", "z", "t", Urgency.NOW, w));
        hub.tick(1);
        assertEquals("stop;task;job;", order.toString());
    }
}
