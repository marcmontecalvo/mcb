package com.vulpine.mcb.core.job;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.WalkRules;
import java.util.Objects;
import java.util.function.Function;

/**
 * Walk to a goal, then do one body action, and end with that action's result. A failed walk
 * ends the task FAILED with the walk's reason and the action never starts. Nothing is sent to
 * the body before the first {@link #tick}, so a task can be built ahead of its turn.
 */
public final class WalkThenAct implements Task {
    public enum Stage { WALKING, ACTING }

    private final Body body;
    private final Goal goal;
    private final WalkRules rules;
    private final Function<Body, Action> act;
    private Action walkAction;
    private Action actAction;
    private Stage stage = Stage.WALKING;
    private Status status = Status.RUNNING;
    private String reason = "";

    /** {@code act} starts the action once the walk is done, for example {@code b -> b.breakBlock(cell)}. */
    public WalkThenAct(Body body, Goal goal, Function<Body, Action> act) {
        this(body, goal, WalkRules.OPEN, act);
    }

    /** The walk keeps to {@code rules}. */
    public WalkThenAct(Body body, Goal goal, WalkRules rules, Function<Body, Action> act) {
        this.body = Objects.requireNonNull(body, "body");
        this.goal = Objects.requireNonNull(goal, "goal");
        this.rules = Objects.requireNonNull(rules, "rules");
        this.act = Objects.requireNonNull(act, "act");
    }

    @Override
    public Status tick(long tick) {
        if (status != Status.RUNNING) return status;
        if (walkAction == null) walkAction = body.goTo(goal, rules);
        if (actAction == null) {
            switch (walkAction.status()) {
                case RUNNING -> {
                    return status;
                }
                case FAILED -> {
                    return end(Status.FAILED, walkAction.reason());
                }
                case DONE -> {
                    stage = Stage.ACTING;
                    actAction = act.apply(body);
                }
            }
        }
        return switch (actAction.status()) {
            case RUNNING -> status;
            case DONE -> end(Status.DONE, "");
            case FAILED -> end(Status.FAILED, actAction.reason());
        };
    }

    @Override public String reason() { return reason; }

    @Override
    public void cancel() {
        if (status != Status.RUNNING) return;
        Action current = actAction != null ? actAction : walkAction;
        if (current != null && current.status() == Action.Status.RUNNING) body.cancel();
        end(Status.FAILED, "cancelled");
    }

    /** Which op is running, for a stall watch to name; after the end, the stage it ended in. */
    public Stage stage() { return stage; }

    /** The action once the walk is done (settled when this task has ended); null before that. */
    public Action act() { return actAction; }

    private Status end(Status to, String why) {
        status = to;
        reason = why;
        return to;
    }
}
