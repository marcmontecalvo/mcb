package com.vulpine.mcb.core.job;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.ScriptedBody;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.DropView;
import com.vulpine.mcb.core.world.EntityView;
import com.vulpine.mcb.core.world.MemoryWorld;
import com.vulpine.mcb.core.world.WorldChanges;
import com.vulpine.mcb.core.world.WorldFeed;
import com.vulpine.mcb.core.world.WorldScan;
import com.vulpine.mcb.core.world.WorldView;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** A body that leaves the server (despawned, retired, dead) leaves its job and its agenda in one step. */
class JobHubDepartTest {
    private final MemoryWorld memory = new MemoryWorld();
    private final WorldFeed feed = new WorldFeed() {
        @Override public String dimension() { return "minecraft:overworld"; }
        @Override public WorldView world() { return memory; }
        @Override public EntityView entities() { return (x, y, z, radius) -> List.of(); }
        @Override public DropView drops() { return (x, y, z, radius) -> List.of(); }
        @Override public WorldScan scan() { return WorldScan.over(memory); }
        @Override public Watch watch(Box box, WorldChanges changes) { return () -> { }; }
    };
    private final JobHub hub = new JobHub();
    private JobHubTest.TestJob job;

    private void start(String... bodies) {
        hub.register("probe", (request, context) -> job = new JobHubTest.TestJob(request.id()));
        hub.start(new JobRequest("j1", "probe", Map.of()), feed,
                java.util.Arrays.stream(bodies).map(ScriptedBody::new).toList());
    }

    private List<String> types() {
        return hub.events(0).stream().map(JobEvent::type).toList();
    }

    @Test
    void aBodyThatLeftTheServerLeavesItsJobAndItsAgenda() {
        start("a", "b");
        assertTrue(hub.agendas().of("a").isPresent());

        hub.depart("a");

        assertTrue(hub.jobOf("a").isEmpty());
        assertTrue(hub.agendas().of("a").isEmpty(), "its agenda went with it");
        assertTrue(hub.agendas().of("b").isPresent(), "a teammate keeps its own");
        assertTrue(types().contains("job_body_gone"));
        assertTrue(types().contains("job_left"));
    }

    @Test
    void aStopWaitingForABodyThatLeftEndsNamingItAtOnceInsteadOfStarving() {
        start("a");
        StopTicket ticket = hub.agendas().of("a").orElseThrow()
                .post(StopRequest.of("take", "k", "test", Urgency.AT_BREAK, new AgendaFixtures.Script(5)));

        hub.depart("a");

        assertTrue(ticket.state().terminal());
        assertEquals("body_gone", ticket.reason());
    }

    @Test
    void aBodyInNoJobStillLosesItsAgenda() {
        hub.agendas().attach(new ScriptedBody("idle"));

        hub.depart("idle");

        assertTrue(hub.agendas().of("idle").isEmpty());
        assertFalse(types().contains("job_body_gone"), "no job to tell");
    }

    @Test
    void aBodyTheHubNeverHadIsNothingToDo() {
        hub.depart("stranger");
        hub.died("stranger", "minecraft:zombie");
        assertEquals(List.of(), hub.events(0));
    }

    // --- a death ----------------------------------------------------------------------

    private Map<String, Object> gone() {
        return hub.events(0).stream().filter(e -> e.type().equals("job_body_gone")).findFirst().orElseThrow().data();
    }

    @Test
    void aBodyThatDiedTellsItsJobWhoKilledItBeforeItLeaves() {
        start("a", "b");

        hub.died("a", "minecraft:player");

        assertEquals(List.of("join a", "join b", "died a minecraft:player", "leave a"),
            job.calls.stream().filter(c -> !c.startsWith("tick")).toList(), "the job hears the death, then the leave");
        assertEquals(Map.of("body", "a", "died", true, "killed_by", "minecraft:player"), gone());
        assertTrue(hub.jobOf("a").isEmpty());
        assertTrue(hub.agendas().of("a").isEmpty(), "its agenda went with it");
        assertTrue(types().contains("job_left"));
    }

    @Test
    void aDeathWithNoKillerSaysSo() {
        start("a");

        hub.died("a", null);

        assertTrue(job.calls.contains("died a null"));
        assertEquals(Map.of("body", "a", "died", true), gone(), "no killer, no killed_by");
    }

    @Test
    void aJobThatBreaksOnTheDeathEndsWithTheErrorAndTheBodyIsStillFree() {
        start("a");
        job.diesBadly = new IllegalStateException("boom");

        hub.died("a", "minecraft:zombie");

        assertTrue(hub.jobOf("a").isEmpty(), "the body is free whatever the job did");
        assertTrue(types().contains("job_error"), "the job's own fault is said: " + types());
    }

    @Test
    void aDeadBodyInNoJobStillLosesItsAgenda() {
        hub.agendas().attach(new ScriptedBody("idle"));

        hub.died("idle", "minecraft:zombie");

        assertTrue(hub.agendas().of("idle").isEmpty());
        assertFalse(types().contains("job_body_gone"), "no job to tell");
    }
}
