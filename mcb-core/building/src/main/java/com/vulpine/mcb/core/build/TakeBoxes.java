package com.vulpine.mcb.core.build;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.WalkPurpose;
import com.vulpine.mcb.core.job.ClaimKey;
import com.vulpine.mcb.core.job.Task;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.Drop;
import java.util.ArrayDeque;
import java.util.Comparator;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.BiFunction;

/**
 * Takes shulker boxes of the crew along with all that is in them: breaks each and picks it up where it falls. One that
 * cannot be got at is left where it stands. DONE when each had its turn; FAILED when none came along.
 */
final class TakeBoxes implements Task {
    private static final long CLAIM_TTL = 40;
    /** Ticks a box that was broken is gone after: a bagful of bags lies there. An item is not picked up at once either. */
    private static final int COMES = 600;
    /** Ticks until one that is nowhere to be seen is somebody else's by now. */
    private static final int GONE = 60;
    /** Ticks it stands where the box fell before it looks where that lies now. */
    private static final int AFTER = 15;

    private enum Step { GO, BREAK, PICK }

    private final Crew crew;
    private final Body body;
    private final Deque<Cell> left;
    /** The ends of the legs of the way to the next box that are still before it; null until they are asked for. */
    private Deque<Cell> legs;
    private BiFunction<Cell, Cell, List<Cell>> ways;
    /** So near to the end of a leg the next one begins. */
    private static final double PASSING = 1.5;
    private Step step = Step.GO;
    private Action action;
    private long had;
    private int waited;
    private long now;
    private int taken;
    private Status status = Status.RUNNING;
    private String reason = "";

    TakeBoxes(Crew crew, Body body, List<Cell> boxes) {
        this.crew = crew;
        this.body = body;
        this.left = new ArrayDeque<>(boxes);
        BoxWays known = crew.wide() ? new BoxWays(crew) : null;
        this.ways = (from, box) -> known == null ? List.of() : known.legs(from, box);
    }

    /** For tests: to a box it is led by these. */
    TakeBoxes by(BiFunction<Cell, Cell, List<Cell>> legs) {
        ways = legs;
        return this;
    }

    @Override
    public Status tick(long tick) {
        now = tick;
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
            crew.errand(body.id(), step == Step.GO ? box : null);
            if (step == Step.GO && legs == null) legs = new ArrayDeque<>(ways.apply(body.pose().cell(), box));
            if (action == null) action = switch (step) {
                case GO -> body.goTo(legs.isEmpty() ? Goal.reachToBreak(box) : Goal.near(legs.getFirst(), PASSING, 1), crew.walkRules(tick).withPurpose(WalkPurpose.CHEST));
                case BREAK -> {
                    had = boxes();
                    crew.board.expect(box, BlockState.AIR, body.id(), tick);
                    yield body.breakBlock(box, Tools.breakTool(crew.reach(), crew.board.world().state(box), body.inventory()));
                }
                case PICK -> body.goTo(Goal.near(lies(box).orElse(box), 0.8), crew.walkRules(tick).withPurpose(WalkPurpose.PICKUP));
            };
            if (step == Step.PICK && boxes() > had) {
                if (action.status() == Action.Status.RUNNING) body.cancel();
                taken++;
                next(box, "");
                continue;
            }
            if (action.status() == Action.Status.RUNNING) break;
            Action done = action;
            if (step == Step.GO && !legs.isEmpty()) {
                action = null;
                if (done.status() == Action.Status.DONE) legs.removeFirst();
                else if (done.reason().equals("busy") || Action.hindered(done.reason())) break;
                else legs.clear(); // from here on it looks for the way by itself
                continue;
            }
            if (done.status() == Action.Status.DONE || step == Step.BREAK && !stands(box)) {
                if (step == Step.PICK) {
                    // an item hops aside as it falls: it goes after it, and stays until it has it
                    if (++waited % AFTER == 0) action = null;
                    if (waited > (lies(box).isPresent() ? COMES : GONE)) next(box, "not_picked_up");
                    else break;
                } else {
                    action = null;
                    step = step == Step.GO ? Step.BREAK : Step.PICK;
                }
            } else {
                action = null;
                if (done.reason().equals("busy") || Action.hindered(done.reason())) break; // it says nothing of the box
                if (step == Step.PICK && ++waited <= COMES) break; // it lies there: not left behind for one walk that failed
                next(box, done.reason());
            }
        }
        return status;
    }

    /** Where the box lies that stood in the cell. */
    private Optional<Cell> lies(Cell box) {
        return crew.ctx.drops().near(box, 6).stream().filter(d -> d.item().contains("shulker_box"))
            .min(Comparator.comparingLong((Drop d) -> box.distanceSquared(d.cell())).thenComparing(Drop::uuid)).map(Drop::cell);
    }

    private long boxes() {
        return body.inventory().counts().entrySet().stream().filter(e -> e.getKey().endsWith("shulker_box")).mapToInt(Map.Entry::getValue).sum();
    }

    private boolean stands(Cell box) {
        String state = crew.board.world().state(box);
        return state != null && BlockState.name(state).endsWith("shulker_box");
    }

    private void next(Cell box, String why) {
        if (!why.isEmpty()) reason = why;
        if (!why.isEmpty() && !why.equals("gone")) crew.haul.missed(box, now);
        crew.claims().release(ClaimKey.container(box), body.id());
        crew.errand(body.id(), null);
        left.poll();
        legs = null;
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
        crew.errand(body.id(), null);
        status = Status.FAILED;
        reason = "cancelled";
    }
}
