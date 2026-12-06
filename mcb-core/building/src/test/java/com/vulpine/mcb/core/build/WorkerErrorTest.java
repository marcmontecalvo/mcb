package com.vulpine.mcb.core.build;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.build.testing.Puppet;
import com.vulpine.mcb.core.body.ScriptedBody;
import com.vulpine.mcb.core.build.testing.BuildRig;
import com.vulpine.mcb.core.job.JobEvent;
import com.vulpine.mcb.core.job.JobHub;
import com.vulpine.mcb.core.job.JobStatus;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.MemoryWorld;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/**
 * A worker whose own code throws drops out loudly, with the error in the report; the rest of the crew carries on and
 * picks up its share. The job fails only when nobody is left, and then names the error.
 */
class WorkerErrorTest {
    static final String PLANKS = BuildJobTest.PLANKS;

    final MemoryWorld world = new MemoryWorld();
    final List<String> errors = new ArrayList<>();
    final JobHub hub = new JobHub().onError((job, where, e) -> errors.add(job + " " + where + " " + e.getMessage()));
    final BuildRig rig = new BuildRig(world, hub);
    long tick;

    WorkerErrorTest() {
        world.fill(Box.of(new Cell(-12, 64, -12), new Cell(16, 64, 16)), BuildJobTest.STONE);
    }

    BuildJob start(ScriptedBody... bodies) {
        BuildJob job = rig.job(BuildRig.template(BuildJobTest.row(6)), BuildOptions.defaults());
        world.listen(job.changes());
        hub.start(job, "minecraft:overworld", List.of(bodies));
        return job;
    }

    void run(BuildJob job, int max, ScriptedBody... bodies) {
        for (int i = 0; i < max && !job.status().terminal(); i++) {
            hub.tick(++tick);
            for (ScriptedBody b : bodies) Puppet.play(b, world);
        }
    }

    /** A body whose every place request throws inside the worker's tick. */
    static ScriptedBody breaking(String id, Cell feet) {
        return BuildJobTest.body(id, feet, PLANKS, 8).onCall(call -> {
            if (call.op().equals("placeBlock")) throw new IllegalStateException("worker broke");
        });
    }

    private List<JobEvent> ofType(String type) {
        return hub.events(0).stream().filter(e -> e.type().equals(type)).toList();
    }

    @Test
    void theRestOfTheCrewFinishesTheJobWithoutTheBrokenWorker() {
        ScriptedBody a = breaking("a", new Cell(0, 65, 2));
        ScriptedBody b = BuildJobTest.body("b", new Cell(5, 65, 2), PLANKS, 8);
        BuildJob job = start(a, b);
        run(job, 80, a, b);

        assertEquals(JobStatus.DONE, job.status(), String.valueOf(job.snapshot()));
        for (int x = 0; x < 6; x++) assertEquals(PLANKS, world.state(new Cell(x, 65, 0)));
        assertEquals(1, ofType("job_worker_error").size());
        assertEquals("a", ofType("job_worker_error").getFirst().data().get("body"));
        assertEquals("java.lang.IllegalStateException: worker broke", ofType("job_worker_error").getFirst().data().get("error"));
        assertTrue(ofType("job_error").isEmpty(), "the job is not broken");
        assertEquals(List.of(job.id() + " worker a worker broke"), errors);
        assertEquals(Optional.empty(), hub.jobOf("a"));
        assertFalse(a.busy(), "the place it was asked for is stopped");
    }

    @Test
    void theReportNamesTheBrokenWorkerAndItsError() {
        ScriptedBody a = breaking("a", new Cell(0, 65, 2));
        ScriptedBody b = BuildJobTest.body("b", new Cell(5, 65, 2), PLANKS, 8);
        BuildJob job = start(a, b);
        run(job, 80, a, b);

        @SuppressWarnings("unchecked")
        var broken = (List<Map<String, Object>>) job.snapshot().get("worker_errors");
        assertEquals(1, broken.size());
        assertEquals("a", broken.getFirst().get("body"));
        assertEquals("java.lang.IllegalStateException: worker broke", broken.getFirst().get("error"));
        assertTrue((long) broken.getFirst().get("tick") > 0);
        assertEquals("error", BuildJobTest.bodyStats(job, "a").get("state"));
    }

    @Test
    void aJobWhoseLastWorkerBrokeFailsNamingTheError() {
        ScriptedBody a = breaking("a", new Cell(0, 65, 2));
        BuildJob job = start(a);
        run(job, 20, a);

        assertEquals(JobStatus.FAILED, job.status());
        assertEquals(BuildJob.WORKER_ERROR, job.stop());
        assertEquals(BuildJob.WORKER_ERROR, job.snapshot().get("stall_reason"));
        assertTrue(ofType("job_error").isEmpty(), "a worker broke, not the job");
    }
}
