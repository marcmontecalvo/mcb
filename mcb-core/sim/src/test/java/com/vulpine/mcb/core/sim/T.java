package com.vulpine.mcb.core.sim;

import static org.junit.jupiter.api.Assertions.fail;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.job.Job;
import com.vulpine.mcb.core.job.JobStatus;
import com.vulpine.mcb.core.job.Task;
import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.LongConsumer;

/** Shared scenery and tiny jobs for the sim tests. */
final class T {
    private T() {}

    static final String STONE = "minecraft:stone";
    static final String AIR = "minecraft:air";
    static final String DIRT = "minecraft:dirt";

    static Cell c(int x, int y, int z) {
        return new Cell(x, y, z);
    }

    /** Stone floor at y=0 over x -6..40, z -6..10; bodies stand at y=1. */
    static Simulation flat() {
        SimWorld w = new SimWorld();
        w.fill(new Box(c(-6, 0, -6), c(40, 0, 10)), STONE);
        return new Simulation(w);
    }

    /** A corridor along x 0..12 with the given width in z, floor y=0, walls two high. */
    static Simulation corridor(int width) {
        SimWorld w = new SimWorld();
        w.fill(new Box(c(-1, 0, -1), c(13, 0, width)), STONE);
        w.fill(new Box(c(-1, 1, -1), c(13, 2, -1)), STONE);
        w.fill(new Box(c(-1, 1, width), c(13, 2, width)), STONE);
        w.fill(new Box(c(-1, 1, 0), c(-1, 2, width - 1)), STONE);
        w.fill(new Box(c(13, 1, 0), c(13, 2, width - 1)), STONE);
        return new Simulation(w);
    }

    static Map<String, Integer> items(Object... kv) {
        Map<String, Integer> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) m.put((String) kv[i], (Integer) kv[i + 1]);
        return m;
    }

    /** Steps until the action settles; returns the steps taken. */
    static int run(Simulation sim, Action a, int max) {
        int n = 0;
        while (!a.status().terminal()) {
            if (n >= max) fail("still running after " + max + " steps");
            sim.step();
            n++;
        }
        return n;
    }

    static void steps(Simulation sim, int n) {
        for (int i = 0; i < n; i++) sim.step();
    }

    /** A job that runs one task per body and ends when all tasks have: FAILED if any failed. */
    static final class TaskJob implements Job {
        private final String id;
        private final List<Task> tasks;
        private JobStatus status = JobStatus.RUNNING;

        TaskJob(String id, Task... tasks) {
            this.id = id;
            this.tasks = List.of(tasks);
        }

        @Override public String id() { return id; }
        @Override public String kind() { return "test"; }

        @Override
        public void tick(long tick) {
            if (status.terminal()) return;
            boolean running = false, failed = false;
            for (Task t : tasks) {
                Task.Status s = t.tick(tick);
                running |= s == Task.Status.RUNNING;
                failed |= s == Task.Status.FAILED;
            }
            if (!running) status = failed ? JobStatus.FAILED : JobStatus.DONE;
        }

        @Override public JobStatus status() { return status; }
        @Override public Map<String, Object> snapshot() { return Map.of(); }
        @Override public void join(Body body) {}
        @Override public void leave(String bodyId) {}
        @Override public void suspend(String bodyId, String reason) { }
        @Override public void resume(String bodyId) { }

        @Override
        public void cancel(String why) {
            tasks.forEach(Task::cancel);
            status = JobStatus.CANCELLED;
        }
    }

    /** A job that calls back every tick and ends when told to. */
    static final class ProbeJob implements Job {
        private final String id;
        private final LongConsumer onTick;
        JobStatus status = JobStatus.RUNNING;

        ProbeJob(String id, LongConsumer onTick) {
            this.id = id;
            this.onTick = onTick;
        }

        @Override public String id() { return id; }
        @Override public String kind() { return "probe"; }
        @Override public void tick(long tick) { onTick.accept(tick); }
        @Override public JobStatus status() { return status; }
        @Override public Map<String, Object> snapshot() { return Map.of(); }
        @Override public void join(Body body) {}
        @Override public void leave(String bodyId) {}
        @Override public void suspend(String bodyId, String reason) { }
        @Override public void resume(String bodyId) { }
        @Override public void cancel(String why) { status = JobStatus.CANCELLED; }
    }
}
