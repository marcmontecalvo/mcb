package com.vulpine.mcb.core.redstone;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.body.ScriptedBody;
import com.vulpine.mcb.core.job.Job;
import com.vulpine.mcb.core.job.JobRequest;
import com.vulpine.mcb.core.job.JobStatus;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.MemoryWorld;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class BuildAndTryJobTest {
    private static final Cell LEVER = new Cell(0, 65, 0), LAMP = new Cell(4, 65, 0);

    /** A build that takes ten ticks. */
    private static final class Building implements Job {
        int ticks;
        JobStatus status = JobStatus.RUNNING;

        @Override public String id() { return "b"; }
        @Override public String kind() { return "build"; }
        @Override public void tick(long tick) { if (++ticks == 10) status = JobStatus.DONE; }
        @Override public JobStatus status() { return status; }
        @Override public Map<String, Object> snapshot() { return Map.of("phase", "structure", "stop", "", "done", ticks); }
        @Override public void join(Body body) { }
        @Override public void leave(String bodyId) { }
        @Override public void cancel(String why) { status = JobStatus.CANCELLED; }
        @Override public void suspend(String bodyId, String reason) { }
        @Override public void resume(String bodyId) { }
        @Override public Set<Cell> keeps() { return Set.of(LEVER); }
    }

    private final MemoryWorld world = new MemoryWorld();
    private final ScriptedBody body = new ScriptedBody("b1");
    private boolean on;

    private Job run(boolean works) {
        world.set(LEVER, "minecraft:lever[face=floor,facing=north,powered=false]");
        body.onCall(call -> {
            if (call.op().equals("useBlock")) on = !on;
            call.handle().done("");
        });
        java.util.function.Supplier<TryDeviceJob> trial = () -> new TryDeviceJob("b", Devices.get("repeater_clock"), new Cell(0, 64, 0), 0, false, world, (x, y, z, r) -> List.of());
        Job job = new BuildAndTryJob(new Building(), trial);
        job.join(body);
        int beat = 0;
        for (int t = 0; t < 2_000 && !job.status().terminal(); t++) {
            world.set(LAMP, "minecraft:redstone_lamp[lit=" + (works && on && beat++ / 18 % 2 == 0) + "]");
            job.tick(t);
            if (t < 9) assertEquals("structure", job.snapshot().get("phase"));
            if (t == 9) assertEquals("trying", job.snapshot().get("phase"));
        }
        return job;
    }

    @Test
    void itIsDoneOnceTheDeviceStandsAndWorks() {
        Job job = run(true);
        assertEquals(JobStatus.DONE, job.status());
        assertEquals(true, job.snapshot().get("works"));
        assertEquals("build", job.kind());
        assertEquals(Set.of(LEVER), job.keeps());
    }

    @Test
    void oneThatStandsAndDoesNotWorkSaysWhatWasSeen() {
        Job job = run(false);
        assertEquals(JobStatus.FAILED, job.status());
        assertTrue(job.snapshot().get("stop").toString().startsWith("does_not_work: on, it blinks: lamp lit turned 0 times"), job.snapshot().toString());
    }

    @Test
    void aFarmStandsButNobodyWaitsForItToGrow() {
        for (int x = 1; x <= 3; x++) world.set(new Cell(x, 66, 2), "minecraft:sugar_cane[age=0]");
        Job job = new BuildAndTryJob(new Building(), () -> new TryDeviceJob("b", Devices.get("sugar_cane_farm"), new Cell(0, 64, 0), 0, false, world, (x, y, z, r) -> List.of()));
        job.join(body);
        for (int t = 0; t < 500 && !job.status().terminal(); t++) job.tick(t);
        assertEquals(JobStatus.DONE, job.status(), job.snapshot().toString());
        assertEquals(null, job.snapshot().get("works"));
        assertEquals(List.of("grown, it is cut and lands in the chest"), job.snapshot().get("untried"));
    }

    @Test
    void onlyABuildThatAsksIsTried() {
        Job build = new Building();
        assertSame(build, BuildAndTryJob.of(build, new JobRequest("b", "build", Map.of("device", "repeater_clock")), null));
        assertThrows(IllegalArgumentException.class, () -> BuildAndTryJob.of(build, new JobRequest("b", "build", Map.of("try", "yes")), null));
        assertThrows(IllegalArgumentException.class, () -> BuildAndTryJob.of(build, new JobRequest("b", "build", Map.of("try", true, "phase", "site")), null));
    }
}
