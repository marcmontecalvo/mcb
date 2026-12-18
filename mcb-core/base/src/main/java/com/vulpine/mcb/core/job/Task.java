package com.vulpine.mcb.core.job;

/**
 * One unit of composable multi-tick work a worker runs, polled once per server tick until it
 * ends. A finished task keeps returning its final status and never does more work.
 */
public interface Task {
    enum Status { RUNNING, DONE, FAILED }

    /** Advances the task; call once per tick. */
    Status tick(long tick);

    /** Why it failed (a short code such as {@code unreachable}); empty unless FAILED. */
    String reason();

    /** Stops the task: a running one ends FAILED with reason {@code cancelled}; a finished one is unchanged. */
    void cancel();

    /**
     * Stops the task for a reason of the canceller's ({@code preempted:defend}): a stop that tells its partner why it ended
     * passes it on. A task that has no use for the reason just cancels.
     */
    default void cancel(String why) {
        cancel();
    }
}
