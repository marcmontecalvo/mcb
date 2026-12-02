package com.vulpine.mcb.core.gather;

import com.vulpine.mcb.core.job.Task;
import com.vulpine.mcb.core.world.Cell;
import java.util.Optional;

/** Tick a single worker's operation and let the work inspect its settled result. */
abstract class WorkTask implements Task {
    final GatherOps ops;
    private Status status = Status.RUNNING;
    private String reason = "";
    private boolean deferred;
    private boolean stopped;

    WorkTask(GatherOps ops) {
        this.ops = ops;
    }

    @Override public final Status tick(long tick) {
        if (status != Status.RUNNING) return status;
        advance(tick);
        return status;
    }

    abstract void advance(long tick);

    final void done() { status = Status.DONE; }

    final void fail(String why) {
        status = Status.FAILED;
        reason = why;
    }

    /**
     * What it is for may be another's by now: it stops at its first clean point. Where nothing is begun that is at
     * once, by {@link #stopShort}; where something is, finishing it is the clean point and it ends as it would.
     */
    void wrapUp() {}

    /** Ends at a clean point with the work not done: nothing failed, nothing was achieved, nothing is left half done. */
    final void stopShort() {
        status = Status.DONE;
        stopped = true;
    }

    /** True once it ended by {@link #stopShort}: it is neither a step done nor a failure. */
    final boolean stoppedShort() { return stopped; }

    /** The block it works at or is on its way to. */
    Optional<Cell> aim() { return Optional.empty(); }

    /** Ends because another owner holds what the work needs: nothing failed, and it is worth asking again. */
    final void defer(String why) {
        deferred = true;
        fail(why);
    }

    final boolean deferred() { return deferred; }

    @Override public final String reason() { return reason; }

    @Override public void cancel() {
        if (status != Status.RUNNING) return;
        ops.cancel();
        fail("cancelled");
    }
}
