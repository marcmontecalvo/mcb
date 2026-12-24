package com.vulpine.mcb.core.gather;

import com.vulpine.mcb.core.reach.drops.DropWatch;
import com.vulpine.mcb.core.reach.drops.Strays;
import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.Pose;
import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.item.ItemFacts;
import com.vulpine.mcb.core.job.StallWatch;
import com.vulpine.mcb.core.world.Cell;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Predicate;
import java.util.function.Supplier;

final class GatherOps {
    record Result(Action action) {
        boolean ok() { return action.status() == Action.Status.DONE; }
        String reason() { return action.reason(); }
    }

    final Body body;
    final StepBoard board;
    final Rejected rejected = new Rejected();
    final StallWatch watch = new StallWatch();
    final Map<String, Integer> failures = new LinkedHashMap<>();
    private Action action;
    private String op;
    private Cell target;
    private Pose start;
    private Pose lastMove;
    private long advances;
    private long startTick;
    /** The last tick this was started or polled at: what a cancel counts the action's ticks up to. */
    private long now;
    private long motionTick;
    /** The reason the last settled operation was counted a failure by, until another begins; null when it was not. */
    private String counted;
    /** Ticks spent in waits that name what ends them, and operations that failed: what {@link UsefulWork} is judged by. */
    long declaredTicks;
    int failedOps;
    long walkTicks;
    long actTicks;
    long idleTicks;
    int mined;
    int killed;
    int crafted;
    int smelted;
    int picked;
    String wait = "planning";
    String stalled;
    /** What sank out of reach of this body's work, kept for when it floats up; null where nobody keeps it. */
    DropWatch sunk;
    /** Where the job keeps what a cancelled task of this body left lying; null where there is none. */
    Strays strays;
    /** What the game says of items: how much of one a slot holds, for whether a drop has room. */
    ItemFacts items = ItemFacts.vanilla();
    /** The worn tools the body's plan spares: they are not worn digging a spot for a station. */
    Set<String> spared = Set.of();
    /** The worn tools the plan makes a new one of before their work goes on: what they have left is for that work. */
    Set<String> replaced = Set.of();
    /**
     * Whether a body can dig itself room to stand at a cell: what is mined out of a seam one block high lies in a hole
     * nobody fits in, and a player widens it.
     */
    Predicate<Cell> opens = cell -> false;
    /** The tools no walk wears that begins now, and those the last walk was told to leave. */
    Supplier<Set<String>> keep = Set::of;
    Set<String> kept = Set.of();

    GatherOps(Body body, StepBoard board) {
        this.body = body;
        this.board = board;
    }

    boolean active() {
        return action != null;
    }

    /** The action under way is a walk. */
    boolean walking() {
        return action != null && op.equals(StallWatch.WALK);
    }

    void walk(long tick, Goal goal, Cell target, WalkRules rules) {
        kept = rules.reserved().isEmpty() ? keep.get() : rules.reserved().keySet();
        var mine = kept.isEmpty() ? rules : rules.withReserved(all(kept));
        start(tick, StallWatch.WALK, target, () -> body.goTo(goal, mine));
    }

    /** The tools whose last uses the plan has for its own work. */
    Set<String> needed() {
        var needed = new TreeSet<>(spared);
        needed.addAll(replaced);
        return needed;
    }

    /** These items with none of them to spend. */
    static Map<String, Integer> all(Set<String> items) {
        var none = new LinkedHashMap<String, Integer>();
        items.forEach(item -> none.put(item, Integer.MAX_VALUE));
        return none;
    }

    void start(long tick, String name, Cell at, Supplier<Action> call) {
        if (action != null) throw new IllegalStateException("gather action already active");
        op = name;
        target = at;
        counted = null;
        lastMove = start = body.pose();
        motionTick = startTick = now = tick;
        advances = 0;
        wait = name.equals(StallWatch.WALK) ? "walking" : name;
        action = call.get();
    }

    Result poll(long tick) {
        if (action == null) throw new IllegalStateException("no gather action");
        now = tick;
        Pose here = body.pose();
        double movement = Math.max(Math.abs(here.x() - lastMove.x()),
            Math.max(Math.abs(here.y() - lastMove.y()), Math.abs(here.z() - lastMove.z())));
        // A walk that digs its way stands still for each block.
        if (movement >= StallWatch.MOVE_BLOCKS || action.advances() > advances) {
            lastMove = here;
            advances = action.advances();
            motionTick = tick;
        }
        if (motionTick == tick || !op.equals(StallWatch.WALK)) board.renew(tick);
        if (action.status() == Action.Status.RUNNING) {
            // A motor which never settles must not hold the job indefinitely.
            if (tick - motionTick < StallWatch.DEAD_TICKS) return null;
            body.cancel();
            failure("action_timeout");
        }
        Action settled = action;
        action = null;
        used(tick);
        boolean ok = settled.status() == Action.Status.DONE;
        boolean hindered = !ok && Action.hindered(settled.reason());
        if (ok) board.renew(tick);
        else if (!hindered) {
            // A walk another body, another job's cells or the clock cut short failed nothing of this body's.
            failedOps++;
            failure(settled.reason());
            counted = settled.reason();
        }
        verdict(watch.check(tick, op, target, ok, hindered, ok ? null : settled.reason(), startTick, start, here));
        return new Result(settled);
    }

    /** Ends the action under way: what it was for is done or gone. */
    void stop(long tick) {
        now = tick;
        cancel();
    }

    private void used(long tick) {
        long used = tick - startTick;
        if (op.equals(StallWatch.WALK)) walkTicks += used;
        else actTicks += used;
    }

    /** A wait something outside the body ends: it is never a stall, and what the body holds stays its own. */
    void waiting(long tick, String reason) {
        wait = reason;
        idleTicks++;
        declaredTicks++;
        board.renew(tick);
        watch.reset(tick);
    }

    /**
     * A walk another body, another job's cells or the clock cut short: it is asked again. It is no declared wait and no
     * progress, so neither the stall clock nor {@link UsefulWork} is moved by it: a body held up on every walk is ended
     * by those rules like any other that gets nowhere.
     */
    void hindered(long tick, String reason) {
        wait = reason;
        idleTicks++;
        board.renew(tick);
    }

    /** A pause before another try; it counts as time without useful work. */
    void rest(String reason) {
        wait = reason;
        idleTicks++;
    }

    void failure(String reason) {
        if (reason != null && !reason.isEmpty()) failures.merge(reason, 1, Integer::sum);
    }

    /**
     * Counts the failure a task ended with, unless the operation that ended it was counted when it settled
     * ({@link #poll}): the same failure is one, whichever of the two sees it first.
     */
    void taskFailure(String reason) {
        if (!reason.equals(counted)) failure(reason);
        counted = null;
    }

    /** Ends the action under way, if any, and counts its ticks up to the last tick it was seen at: once, here. */
    void cancel() {
        if (action == null) return;
        used(now);
        if (action.status() == Action.Status.RUNNING) body.cancel();
        action = null;
    }

    private void verdict(StallWatch.Verdict verdict) {
        if (verdict.mayRecover()) watch.recoveryFailed();
        if (verdict.stops(false)) stalled = verdict.stopReason();
    }
}
