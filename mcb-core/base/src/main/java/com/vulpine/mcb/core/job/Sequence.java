package com.vulpine.mcb.core.job;

import java.util.List;

/** Runs tasks in order and stops at the first failure; an empty list is DONE at once. */
public final class Sequence implements Task {
    private final List<Task> tasks;
    private int current;
    private Status status = Status.RUNNING;
    private String reason = "";

    public Sequence(List<Task> tasks) {
        this.tasks = List.copyOf(tasks);
    }

    @Override
    public Status tick(long tick) {
        // a task that ends hands over on the same tick, so a sequence adds no idle ticks
        while (status == Status.RUNNING) {
            if (current == tasks.size()) {
                status = Status.DONE;
                break;
            }
            Task t = tasks.get(current);
            switch (t.tick(tick)) {
                case RUNNING -> {
                    return status;
                }
                case DONE -> current++;
                case FAILED -> {
                    status = Status.FAILED;
                    reason = t.reason();
                }
            }
        }
        return status;
    }

    @Override public String reason() { return reason; }

    @Override
    public void cancel() {
        if (status != Status.RUNNING) return;
        if (current < tasks.size()) tasks.get(current).cancel();
        status = Status.FAILED;
        reason = "cancelled";
    }
}
