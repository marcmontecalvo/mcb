package com.vulpine.mcb.core.supply;

import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.job.Job;
import com.vulpine.mcb.core.job.JobStatus;
import com.vulpine.mcb.core.job.Task;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Function;

/**
 * Test job: every joined body gets its own task (a Fetch or a Stow from the shared ledger) and the
 * job is DONE when all tasks ended, whatever their status. Tests read each task with {@link #task}.
 */
final class FetchJob implements Job {
    private final String id;
    private final SupplyLedger ledger;
    private final Function<Body, Task> factory;
    private final Map<String, Task> tasks = new LinkedHashMap<>();
    private final Map<String, Task.Status> last = new LinkedHashMap<>();
    private JobStatus status = JobStatus.RUNNING;

    FetchJob(String id, SupplyLedger ledger, Function<Body, Task> factory) {
        this.id = id;
        this.ledger = ledger;
        this.factory = factory;
    }

    Task task(String bodyId) {
        return tasks.get(bodyId);
    }

    @Override public String id() { return id; }

    @Override public String kind() { return "fetch_test"; }

    @Override
    public void tick(long tick) {
        if (status.terminal()) return;
        boolean running = false;
        for (Map.Entry<String, Task> e : tasks.entrySet()) {
            Task.Status s = e.getValue().tick(tick);
            last.put(e.getKey(), s);
            if (s == Task.Status.RUNNING) running = true;
        }
        if (!running && !tasks.isEmpty()) status = JobStatus.DONE;
    }

    @Override public JobStatus status() { return status; }

    @Override
    public Map<String, Object> snapshot() {
        Map<String, Object> m = new LinkedHashMap<>();
        last.forEach((body, s) -> m.put(body, s.name()));
        return m;
    }

    @Override
    public void join(Body body) {
        ledger.track(body);
        tasks.putIfAbsent(body.id(), factory.apply(body));
    }

    @Override
    public void leave(String bodyId) {
        Task t = tasks.remove(bodyId);
        if (t != null) t.cancel();
    }

    @Override public void suspend(String bodyId, String reason) { }

    @Override public void resume(String bodyId) { }

    @Override
    public void cancel(String why) {
        tasks.values().forEach(Task::cancel);
        status = JobStatus.CANCELLED;
    }
}
