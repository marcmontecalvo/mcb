package com.vulpine.mcb.core.build;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.WalkPurpose;
import com.vulpine.mcb.core.job.ClaimKey;
import com.vulpine.mcb.core.job.Task;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;

/**
 * Takes shulker boxes of the crew along with all that is in them: breaks each and picks it up where it falls. One that
 * cannot be got at is left where it stands. DONE when each had its turn; FAILED when none came along.
 */
final class TakeBoxes implements Task {
    private static final long CLAIM_TTL = 40;
    /** Ticks a box that was broken is waited for: it falls, and an item is not picked up at once. */
    private static final int COMES = 60;

    private enum Step { GO, BREAK, PICK }

    private final Crew crew;
    private final Body body;
    private final Deque<Cell> left;
    private Step step = Step.GO;
    private Action action;
    private long had;
    private int waited;
    private int taken;
    private Status status = Status.RUNNING;
    private String reason = "";

    TakeBoxes(Crew crew, Body body, List<Cell> boxes) {
        this.crew = crew;
        this.body = body;
        this.left = new ArrayDeque<>(boxes);
    }

    @Override
    public Status tick(long tick) {
        while (status == Status.RUNNING) {
            Cell box = left.peek();
            if (box == null) {
                status = taken > 0 ? Status.DONE : Status.FAILED;
                break;
            }
            if (step == Step.GO && !stands(box) || !crew.claims().claim(ClaimKey.container(box), body.id(), tick, CLAIM_TTL)) {
                next(box, "gone");
                continue;
            }
            if (action == null) action = switch (step) {
                case GO -> body.goTo(Goal.reachToBreak(box), crew.walkRules(tick).withPurpose(WalkPurpose.CHEST));
                case BREAK -> {
                    had = boxes();
                    crew.board.expect(box, BlockState.AIR, body.id(), tick);
                    yield body.breakBlock(box, Tools.breakTool(crew.reach(), crew.board.world().state(box), body.inventory()));
                }
                case PICK -> body.goTo(Goal.near(box, 0.8), crew.walkRules(tick).withPurpose(WalkPurpose.PICKUP));
            };
            if (step == Step.PICK && boxes() > had) {
                if (action.status() == Action.Status.RUNNING) body.cancel();
                taken++;
                next(box, "");
                continue;
            }
            if (action.status() == Action.Status.RUNNING) break;
            Action done = action;
            if (done.status() == Action.Status.DONE || step == Step.BREAK && !stands(box)) {
                if (step == Step.PICK) {
                    if (++waited > COMES) next(box, "not_picked_up");
                    else break;
                } else {
                    action = null;
                    step = step == Step.GO ? Step.BREAK : Step.PICK;
                }
            } else {
                action = null;
                if (done.reason().equals("busy") || Action.hindered(done.reason())) break; // it says nothing of the box
                next(box, done.reason());
            }
        }
        return status;
    }

    private long boxes() {
        return body.inventory().stacks().stream().filter(s -> s.item().endsWith("shulker_box")).count();
    }

    private boolean stands(Cell box) {
        String state = crew.board.world().state(box);
        return state != null && BlockState.name(state).endsWith("shulker_box");
    }

    private void next(Cell box, String why) {
        if (!why.isEmpty()) reason = why;
        crew.claims().release(ClaimKey.container(box), body.id());
        left.poll();
        action = null;
        waited = 0;
        step = Step.GO;
    }

    @Override
    public String reason() {
        return reason;
    }

    @Override
    public void cancel() {
        if (status != Status.RUNNING) return;
        if (action != null && action.status() == Action.Status.RUNNING) body.cancel();
        if (!left.isEmpty()) crew.claims().release(ClaimKey.container(left.peek()), body.id());
        status = Status.FAILED;
        reason = "cancelled";
    }
}
