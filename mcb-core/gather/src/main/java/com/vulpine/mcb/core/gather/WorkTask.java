package com.vulpine.mcb.core.gather;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.job.Task;
import com.vulpine.mcb.core.world.Cell;
import java.util.Optional;
import java.util.Set;

/** Tick a single worker's operation and let the work inspect its settled result. */
abstract class WorkTask implements Task {
    final GatherOps ops;
    private Status status = Status.RUNNING;
    private String reason = "";
    private boolean deferred;
    private boolean stopped;
    private boolean wrapAfterWalk;

    WorkTask(GatherOps ops) {
        this.ops = ops;
    }

    @Override public final Status tick(long tick) {
        if (status != Status.RUNNING) return status;
        advance(tick);
        if (wrapAfterWalk && status == Status.RUNNING && !walking()) {
            wrapAfterWalk = false;
            wrapUp();
        }
        return status;
    }

    /** Whether a walk under this task is currently in flight. */
    boolean walking() { return ops.walking(); }

    /**
     * What it is for stands though its body's share was divided anew: the walk it is on goes on, and it wraps up where
     * the walk ends, so the work that follows is sized and chosen by the new share.
     */
    final void wrapUpAfterWalk() { wrapAfterWalk = true; }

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

    /**
     * Whether what it is for stands when the body's share is divided anew. {@code sought} is every item the new share
     * needs brought in, made or kept. A task that stands in no relation to the items serves as long as there is a share.
     */
    boolean serves(Set<String> sought) { return true; }

    /** Ends at a clean point with the work not done: nothing failed, nothing was achieved, nothing is left half done. */
    final void stopShort() {
        status = Status.DONE;
        stopped = true;
    }

    /** True once it ended by {@link #stopShort}: it is neither a step done nor a failure. */
    final boolean stoppedShort() { return stopped; }

    /** Whether the body goes on digging where it did, or stays there, while this runs: else its seat on a deposit ends. */
    boolean keepsSeat() { return false; }

    /** The block it works at or is on its way to. */
    Optional<Cell> aim() { return Optional.empty(); }

    /** Ends because another owner holds what the work needs: nothing failed, and it is worth asking again. */
    final void defer(String why) {
        deferred = true;
        fail(why);
    }

    /**
     * Ends because a walk did: one that another body, another job's cells or the clock cut short says nothing about
     * where it went, so the work is asked again (as {@link #defer} does); any other end is the work's failure.
     */
    final void failUnlessHindered(String why) {
        if (Action.hindered(why)) defer(why);
        else fail(why);
    }

    final boolean deferred() { return deferred; }

    @Override public final String reason() { return reason; }

    @Override public void cancel() {
        if (status != Status.RUNNING) return;
        ops.cancel();
        fail("cancelled");
    }
}
