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
        @Override public void part(String bodyId, String part) { asked = bodyId + " " + part; }
        @Override public void cancel(String why) { status = JobStatus.CANCELLED; }
        @Override public void suspend(String bodyId, String reason) { }
        @Override public void resume(String bodyId) { }
        @Override public Set<Cell> keeps() { return Set.of(LEVER); }
    }

    private final MemoryWorld world = new MemoryWorld();
    private final ScriptedBody body = new ScriptedBody("b1");
    private boolean on;
    private int stood;
    private static String asked;

    private Job run(boolean works) {
        world.set(LEVER, "minecraft:lever[face=floor,facing=north,powered=false]");
        body.onCall(call -> {
            if (call.op().equals("useBlock")) on = !on;
            call.handle().done("");
        });
        java.util.function.Supplier<TryDeviceJob> trial = () -> new TryDeviceJob("b", new Standing(Devices.get("repeater_clock"), new Cell(0, 64, 0), 0, false), world, (x, y, z, r) -> List.of());
        Job job = new BuildAndTryJob(new Building(), () -> stood++, trial);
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

    /** As a companion is told it: a build given by order is always one that is tried. */
    @Test
    void aBodyIsGivenAPartOfTheBuildAndNoneOfTheTrial() {
        Job job = new BuildAndTryJob(new Building(), () -> { }, () -> new TryDeviceJob("b", new Standing(Devices.get("repeater_clock"), new Cell(0, 64, 0), 0, false), world, (x, y, z, r) -> List.of()));
        job.join(body);
        job.part("b1", "roof");
        assertEquals("b1 roof", asked);
        for (int t = 0; t < 12; t++) job.tick(t);
        assertEquals("trying", job.snapshot().get("phase"));
        job.part("b1", "north");
        assertEquals("b1 roof", asked);
    }

    @Test
    void itIsDoneOnceTheDeviceStandsAndWorks() {
        Job job = run(true);
        assertEquals(JobStatus.DONE, job.status());
        assertEquals(true, job.snapshot().get("works"));
        assertEquals("build", job.kind());
        assertEquals(Set.of(LEVER), job.keeps());
        assertEquals(1, stood);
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
        Job job = new BuildAndTryJob(new Building(), () -> { }, () -> new TryDeviceJob("b", new Standing(Devices.get("sugar_cane_farm"), new Cell(0, 64, 0), 0, false), world, (x, y, z, r) -> List.of()));
        job.join(body);
        for (int t = 0; t < 500 && !job.status().terminal(); t++) job.tick(t);
        assertEquals(JobStatus.DONE, job.status(), job.snapshot().toString());
        assertEquals(null, job.snapshot().get("works"));
        assertEquals(List.of("grown, it is cut and lands in the chest"), job.snapshot().get("untried"));
    }

    @Test
    void aDeviceIsWrittenDownOnceItStandsAlsoWhenNobodyTriesIt() {
        DeviceBook book = new DeviceBook();
        Job job = BuildAndTryJob.of(new Building(), new JobRequest("b", "build", Map.of("device", "repeater_clock", "origin", List.of(5, 64, 0), "rotation", 90)), new Site(world), book, () -> null, null);
        job.join(body);
        for (int t = 0; t < 9; t++) job.tick(t);
        assertEquals(null, book.nearest("minecraft:overworld", "repeater_clock", LEVER));
        job.tick(9);
        assertEquals(JobStatus.DONE, job.status());
        assertEquals("structure", job.snapshot().get("phase"));
        assertEquals(new Standing(Devices.get("repeater_clock"), new Cell(5, 64, 0), 90, false), book.nearest("minecraft:overworld", "repeater_clock", LEVER));
    }

    @Test
    void anyOtherBuildIsLeftAsItIs() {
        Job build = new Building();
        DeviceBook book = new DeviceBook();
        assertSame(build, BuildAndTryJob.of(build, new JobRequest("b", "build", Map.of("template", Map.of())), new Site(world), book, () -> null, null));
        assertSame(build, BuildAndTryJob.of(build, new JobRequest("b", "build", Map.of("device", "repeater_clock", "phase", "site")), new Site(world), book, () -> null, null));
        for (Map<String, Object> wrong : List.<Map<String, Object>>of(Map.of("device", "repeater_clock", "try", "yes"), Map.of("device", "repeater_clock", "try", true, "phase", "site"))) {
            assertThrows(IllegalArgumentException.class, () -> BuildAndTryJob.of(build, new JobRequest("b", "build", wrong), new Site(world), book, () -> null, null), wrong.toString());
        }
    }

    @Test
    void aTemplatesRedstoneIsComparedWithTheDrawing() {
        world.set(LAMP, "minecraft:redstone_lamp[lit=false]");
        Job job = BuildAndTryJob.of(new Building(), new JobRequest("b", "build", Map.of("template", Map.of(), "try", true)), new Site(world), new DeviceBook(),
                () -> com.vulpine.mcb.core.build.rules.Template.of("lamp", LAMP, new Cell(1, 1, 1), new java.util.LinkedHashMap<>(Map.of(LAMP, "minecraft:redstone_lamp[lit=true]"))), null);
        job.join(body);
        for (int t = 0; t < 500 && !job.status().terminal(); t++) {
            job.tick(t);
            if (t == 20) assertEquals("trying", job.snapshot().get("phase"));
        }
        assertEquals(JobStatus.DONE, job.status());
        assertEquals(false, job.snapshot().get("as_drawn"));
        assertEquals(1, ((Map<?, ?>) job.snapshot().get("circuits")).get("differ"));
        assertTrue(body.calls().isEmpty());
    }

    @Test
    void aCheckWithNobodyLeftFailsAndACancelledOneStops() {
        CheckCircuitsJob alone = new CheckCircuitsJob("c", Map.of(LAMP, "minecraft:redstone_lamp[lit=true]"), world, 10);
        assertEquals(CheckCircuitsJob.KIND, alone.kind());
        alone.join(body);
        alone.tick(0);
        alone.leave("b1");
        alone.tick(1);
        assertEquals("no_bodies", alone.snapshot().get("reason"));
        CheckCircuitsJob stopped = new CheckCircuitsJob("c", Map.of(LAMP, "minecraft:redstone_lamp[lit=true]"), world, 10);
        stopped.join(body);
        stopped.cancel("stop");
        assertEquals(JobStatus.CANCELLED, stopped.status());
        assertThrows(IllegalArgumentException.class, () -> CheckCircuitsJob.ticks(Map.of("ticks", 0)));
    }

    /** Only what a trial asks of its job's surroundings. */
    private record Site(com.vulpine.mcb.core.world.WorldView world) implements com.vulpine.mcb.core.job.JobContext {
        @Override public String dimension() { return "minecraft:overworld"; }
        @Override public com.vulpine.mcb.core.world.EntityView entities() { throw new AssertionError(); }
        @Override public com.vulpine.mcb.core.world.DropView drops() { return (x, y, z, r) -> List.of(); }
        @Override public com.vulpine.mcb.core.world.WorldScan scan() { throw new AssertionError(); }
        @Override public void watch(com.vulpine.mcb.core.world.Box box, com.vulpine.mcb.core.world.WorldChanges changes) { }
        @Override public com.vulpine.mcb.core.job.JobHub hub() { throw new AssertionError(); }
    }
}
