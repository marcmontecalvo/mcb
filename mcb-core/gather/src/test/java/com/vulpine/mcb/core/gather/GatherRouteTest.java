package com.vulpine.mcb.core.gather;

import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.crew.CrewStock;
import com.vulpine.mcb.core.job.BodyAgenda;
import com.vulpine.mcb.core.job.JobEvent;
import com.vulpine.mcb.core.job.StopRequest;
import com.vulpine.mcb.core.job.StopTicket;
import com.vulpine.mcb.core.job.StopWork;
import com.vulpine.mcb.core.job.Task;
import com.vulpine.mcb.core.job.Urgency;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

import static com.vulpine.mcb.core.gather.GatherRig.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * The gather worker is the route of its body's agenda: a stop takes the body at the worker's break points (a plain walk
 * is one, A1), the worker drops the unit it was on unjudged and decides afresh when the body is back, and the time away
 * is no stall.
 */
class GatherRouteTest {
    private static final String PLANKS = "minecraft:oak_planks";
    /** Thirty blocks off: the walk to it takes the better part of a hundred and fifty ticks. */
    private static final Cell STORE = new Cell(-30, 64, 0);

    private final GatherRig rig = new GatherRig();
    private final CrewStock stock = new CrewStock(rig.world);
    private final ActingBody bot = rig.body("bot", 0, 0);
    private int posts;

    GatherRouteTest() {
        rig.stocks = (job, context) -> stock;
    }

    /** The job fetches its planks from a chest thirty blocks off: a long plain walk first. */
    private void walkToAChest() {
        rig.chest(STORE.x(), STORE.y(), STORE.z(), Map.of(PLANKS, 16));
        stock.observe(STORE, Map.of(PLANKS, 16), 0, "earlier");
        rig.start(Map.of("want", Map.of(PLANKS, 8), "starter_tools", false));
        rig.until(() -> rig.now >= 12);
        assertTrue(bot.busy(), "walking to the chest");
        assertTrue(bot.pose().x() > -10, "well short of the chest: " + bot.pose());
    }

    /** What a stop does on the body: stands still for {@code ticks}. */
    private static final class Wait implements StopWork {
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

    private BodyAgenda agenda() { return rig.hub.agendas().of("bot").orElseThrow(); }

    private StopTicket post(Urgency urgency, Wait work) {
        return agenda().post(new StopRequest("give", "k" + posts++, "test", urgency, StopRequest.NO_DEADLINE, work.ticks, work));
    }

    private List<JobEvent> events(String type) {
        return rig.hub.events(0).stream().filter(e -> e.type().equals(type)).toList();
    }

    private void finish() {
        rig.run(4000);
        assertEquals("done", rig.stop(), String.valueOf(rig.missing()));
        assertEquals(8, bot.count(PLANKS));
        assertTrue(events("job_worker_stalled").isEmpty(), events("job_worker_stalled").toString());
        assertTrue(events("body_conflict").isEmpty(), events("body_conflict").toString());
    }

    @Test
    void aStopPostedOnALongWalkStartsWithinAFewTicksNotAtTheWalksEnd() {
        walkToAChest();
        long posted = rig.now;
        var stop = post(Urgency.AT_BREAK, new Wait(5));
        rig.tick();
        rig.tick();
        rig.tick();
        assertNotEquals(StopTicket.State.PENDING, stop.state(), rig.hub.events(0).toString());
        assertTrue(stop.startedAt() - posted <= 3, "started at " + stop.startedAt() + ", posted " + posted);
        assertTrue(bot.pose().x() > -12, "the walk was dropped where the body stood: " + bot.pose());
    }

    @Test
    void theWalkDroppedForAStopIsNeitherAFailureNorAMiss() {
        walkToAChest();
        post(Urgency.AT_BREAK, new Wait(5));
        finish();
        assertTrue(rig.metrics("bot").get("failures") == null || rig.metrics("bot").get("failures").toString().equals("{}"),
            String.valueOf(rig.metrics("bot")));
    }

    @Test
    void theBodyDecidesAfreshWhenTheStopIsOverAndTheJobFinishes() {
        walkToAChest();
        long walks = bot.asked("goTo");
        var stop = post(Urgency.AT_BREAK, new Wait(5));
        rig.until(() -> stop.state() == StopTicket.State.DONE);
        // Back from the stop it walks to the chest again from where it stands: the unit was replanned, not retraced.
        rig.until(() -> bot.asked("goTo") > walks);
        finish();
    }

    @Test
    void theWorkerDoesNotTouchTheBodyWhileTheStopHasIt() {
        walkToAChest();
        var work = new Wait(40);
        post(Urgency.AT_BREAK, work);
        rig.tick();
        long asked = bot.log.size();
        for (int i = 0; i < 30; i++) rig.tick();
        assertEquals(1, work.started.size());
        assertEquals(asked, bot.log.size(), "no action reached the body while the stop had it: " + bot.log);
        assertTrue(events("body_conflict").isEmpty(), events("body_conflict").toString());
        finish();
    }

    @Test
    void aLongAbsenceIsNoStallAndTheJobGoesOn() {
        walkToAChest();
        // Longer than the useful-work clock allows a body without gain: the time away is not counted.
        var stop = post(Urgency.AT_BREAK, new Wait((int) UsefulWork.LIMIT + 300));
        while (stop.state() != StopTicket.State.DONE) {
            rig.tick();
            assertTrue(rig.running(), "the job ended while the body was away: " + rig.stop());
        }
        finish();
    }

    @Test
    void aStopThatIsNotShortGivesBackWhatOnlyThisBodyHeld() {
        rig.put(5, 64, 0, LOG);
        bot.breakTicks = 300;
        rig.start(Map.of("want", Map.of(LOG, 1), "starter_tools", false));
        rig.until(() -> bot.asked("break") > 0);
        assertFalse(rig.hub.claims().keysOf("bot", rig.now).isEmpty(), "it holds the block it breaks");
        var stop = post(Urgency.NOW, new Wait(700));
        rig.tick();
        rig.tick();
        assertEquals(StopTicket.State.RUNNING, stop.state());
        assertTrue(rig.hub.claims().keysOf("bot", rig.now).isEmpty(), rig.hub.claims().keysOf("bot", rig.now).toString());
        while (stop.state() != StopTicket.State.DONE) rig.tick();
        bot.breakTicks = 5;
        rig.run(4000);
        assertEquals("done", rig.stop(), String.valueOf(rig.missing()));
        assertTrue(bot.count(LOG) >= 1);
    }

    @Test
    void aShortStopKeepsTheClaims() {
        rig.put(5, 64, 0, LOG);
        bot.breakTicks = 300;
        rig.start(Map.of("want", Map.of(LOG, 1), "starter_tools", false));
        rig.until(() -> bot.asked("break") > 0);
        var stop = post(Urgency.NOW, new Wait(20));
        rig.tick();
        rig.tick();
        assertEquals(StopTicket.State.RUNNING, stop.state());
        assertFalse(rig.hub.claims().keysOf("bot", rig.now).isEmpty(), "short: the block stays its own");
        while (stop.state() != StopTicket.State.DONE) rig.tick();
        bot.breakTicks = 5;
        rig.run(4000);
        assertEquals("done", rig.stop(), String.valueOf(rig.missing()));
    }

    @Test
    void aShortStopKeepsTheClaimsPastTheirLapseBecauseTheWorkerRenewsThemWhileAway() {
        rig.put(5, 64, 0, LOG);
        bot.breakTicks = 300;
        rig.start(Map.of("want", Map.of(LOG, 1), "starter_tools", false));
        rig.until(() -> bot.asked("break") > 0);
        var stop = post(Urgency.NOW, new Wait(250));
        for (int i = 0; i < 230; i++) rig.tick(); // more than twice the ticks a claim lives unrenewed
        assertEquals(StopTicket.State.RUNNING, stop.state());
        assertFalse(rig.hub.claims().keysOf("bot", rig.now).isEmpty(), "a short stop keeps what the body held");
        while (stop.state() != StopTicket.State.DONE) rig.tick();
        bot.breakTicks = 5;
        rig.run(4000);
        assertEquals("done", rig.stop(), String.valueOf(rig.missing()));
    }

    @Test
    void aNowStopTakesTheBodyAtOnce() {
        walkToAChest();
        var stop = post(Urgency.NOW, new Wait(3));
        rig.tick();
        assertEquals(StopTicket.State.RUNNING, stop.state());
        finish();
    }

    @Test
    void endingTheRouteStopsTheWorkerLikeAStall() {
        walkToAChest();
        agenda().endRoute("guard_took_over", "test");
        rig.run(10);
        assertFalse(rig.running());
        assertEquals("stalled", rig.stop());
        assertEquals("guard_took_over", events("job_worker_stalled").getFirst().data().get("reason"));
    }

    @Test
    void stopsComingAndGoingRaiseNoBodyConflict() {
        walkToAChest();
        post(Urgency.AT_BREAK, new Wait(5));
        rig.run(10);
        post(Urgency.AT_BREAK, new Wait(5));
        finish();
    }

    @Test
    void aSettledWorkerIsIdleAndEveryStopTakesIt() {
        // One body has all it was given: it settles and waits for the other, who has far to go.
        var mate = rig.body("mate", 0, 3);
        rig.chest(STORE.x(), STORE.y(), STORE.z(), Map.of(PLANKS, 16));
        stock.observe(STORE, Map.of(PLANKS, 16), 0, "earlier");
        bot.give(PLANKS, 4);
        rig.start(Map.of("want", Map.of(PLANKS, 8), "starter_tools", false));
        rig.until(() -> rig.now >= 30);
        var work = new Wait(3);
        var stop = rig.hub.agendas().of("mate").orElseThrow()
            .post(new StopRequest("give", "idle", "test", Urgency.WHEN_IDLE, StopRequest.NO_DEADLINE, 3, work));
        rig.tick();
        rig.tick();
        rig.tick();
        rig.tick();
        assertEquals(StopTicket.State.DONE, stop.state(), rig.hub.events(0).toString());
        assertEquals(List.of(mate.id()), work.started.stream().map(Body::id).toList());
        rig.run(4000);
        assertEquals("done", rig.stop(), String.valueOf(rig.missing()));
        assertTrue(events("job_worker_stalled").isEmpty());
    }
}
