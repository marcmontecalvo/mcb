package com.vulpine.mcb.core.consume;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.job.Task;

/** One meal: the body eats one {@code food} and the task ends when it has. */
final class Meal implements Task {
    private final Body body;
    private final String food;
    private Action action;
    private Status status = Status.RUNNING;
    private String reason = "";

    Meal(Body body, String food) {
        this.body = body;
        this.food = food;
    }

    @Override public Status tick(long tick) {
        if (status != Status.RUNNING) return status;
        if (action == null) action = body.eat(food);
        switch (action.status()) {
            case RUNNING -> { }
            case DONE -> status = Status.DONE;
            case FAILED -> {
                status = Status.FAILED;
                reason = action.reason();
            }
        }
        return status;
    }

    @Override public String reason() { return reason; }

    @Override public void cancel() {
        if (status != Status.RUNNING) return;
        if (action != null) body.cancel();
        status = Status.FAILED;
        reason = "cancelled";
    }
}
