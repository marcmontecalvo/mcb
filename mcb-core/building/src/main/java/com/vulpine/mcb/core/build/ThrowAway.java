package com.vulpine.mcb.core.build;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.job.Task;
import com.vulpine.mcb.core.world.Cell;
import java.util.Map;
import java.util.TreeMap;

/**
 * A body on a wide site empties its bag of what nobody needs ({@link Supplies#surplus}): it stands and throws, a stack of each kind at a time.
 * After the hole for a base of 60,000 blocks was dug each of ten bags held 1,900 dirt and not one slot for what is built with it.
 */
final class ThrowAway implements Task {
    private static final int AWAY = 4, FAILED_THROWS = 2;

    private final Crew crew;
    private final Body body;
    private Action toss;
    private int failures;
    private boolean cancelled;

    ThrowAway(Crew crew, Body body) {
        this.crew = crew;
        this.body = body;
    }

    @Override
    public Status tick(long tick) {
        if (cancelled || failures >= FAILED_THROWS) return Status.FAILED;
        if (toss != null) {
            if (toss.status() == Action.Status.RUNNING) return Status.RUNNING;
            failures = toss.status() == Action.Status.DONE ? 0 : failures + 1;
            toss = null;
            return failures >= FAILED_THROWS ? Status.FAILED : Status.RUNNING;
        }
        if (body.busy()) return Status.RUNNING;
        Map<String, Integer> out = new TreeMap<>();
        crew.supplies.surplus(body).forEach((item, n) -> out.put(item, Math.min(n, crew.ledger().facts().stackSize(item))));
        if (out.isEmpty()) return Status.DONE;
        double yaw = Math.toRadians(body.pose().yaw());
        Cell toward = body.pose().cell().offset((int) Math.round(-Math.sin(yaw) * AWAY), 0, (int) Math.round(Math.cos(yaw) * AWAY));
        crew.handoffSpare().thrown().away(toward, out.keySet(), tick); // told before it lies: nobody takes it for the job's
        toss = body.drop(out, toward);
        return Status.RUNNING;
    }

    @Override
    public String reason() {
        return cancelled ? "cancelled" : failures >= FAILED_THROWS ? "throw_failed" : "";
    }

    @Override
    public void cancel() {
        cancelled = true;
        if (toss != null && toss.status() == Action.Status.RUNNING) body.cancel();
    }
}
