package com.vulpine.mcb.core.job;

import com.vulpine.mcb.core.body.Pose;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * The stall rule for one worker (port of src/mclab/progress_watch.py, in ticks): no progress
 * for 5 s is a stall; the worker ends stalled after an idle window of 30 s without moving,
 * {@link #SPOT_STALLS} failed walks in a row from one spot, or {@link #MAX_STALLS} stalls in a
 * row on the same op and target. Progress is a successful op or the feet moving
 * {@link #MOVE_BLOCKS}; a failed walk counts only if it ended nearer its goal within the stall
 * window. Call {@link #check} after each working op ends (not after bounded waits).
 */
public final class StallWatch {
    public static final long STALL_TICKS = 100;
    public static final long DEAD_TICKS = 600;
    public static final int MAX_STALLS = 3;
    /** Each stall is 40-100 s of failed tries (run 20261110T115340557226Z). */
    public static final int SPOT_STALLS = 4;
    public static final double MOVE_BLOCKS = 0.75;
    /** The op name of a walk ({@code Body.goTo}); every other op name is an edit or use. */
    public static final String WALK = "goTo";

    public enum Kind {
        /** Progress: the window starts again. */
        PROGRESS,
        /** No progress yet, still inside the window. */
        IDLE,
        /** A stall: try a recovery if {@link Verdict#mayRecover}; stop if {@link Verdict#stops} says so. */
        STALL,
        /** A stall no recovery may fix: the worker ends stalled with {@link Verdict#stopReason}. */
        STOP
    }

    /**
     * {@code stopReason} is non-null when the worker must end stalled unless a recovery
     * (escape from a hole) succeeds; {@code mayRecover} says whether one may be tried.
     */
    public record Verdict(Kind kind, long idleTicks, int streak, boolean mayRecover, String stopReason) {
        public boolean stops(boolean recovered) {
            return stopReason != null && !recovered;
        }
    }

    /** A stall or a slow op ({@code kind} "stall" / "slow_op") kept for the run report. */
    public record LongStop(String kind, String op, Cell target, Cell at, Cell end, long ticks, boolean ok, String recovery) {
        LongStop withRecovery(String r) {
            return new LongStop(kind, op, target, at, end, ticks, ok, r);
        }
    }

    private final List<LongStop> longStops = new ArrayList<>();
    private final List<LongStop> stalls = new ArrayList<>();
    private Long last;
    private Pose at;
    private int streak;
    private String key;
    private Cell spot;
    private int spotStalls;
    /** A walk failed since the last progress. */
    private boolean failing;

    /** Marks progress from outside an op (a recovery, an arrival the caller saw). */
    public void progress(long tick, Pose here) {
        last = tick;
        at = here;
        streak = 0;
        key = null;
        spotStalls = 0;
        failing = false;
    }

    /**
     * A tick on which there was nothing to do: waiting is not working without getting anywhere, so the window stands still
     * unless a walk failed: what a body does between walks that get it nowhere is no rest. Without this
     * the first walk after a wait was judged by the wait: one called off as it began was "156 s without movement", and the body left
     * a build it had only been waiting in (run 20261229T175844351534Z).
     */
    public void waited() {
        if (last != null && !failing) last++;
    }

    /** Forgets the streak: the caller gave up on the stalled operation. */
    public void reset(long tick) {
        streak = 0;
        key = null;
        // Before the first op there is no clock to set forward.
        if (last != null) last = tick;
    }

    /** The recovery offered by the last STALL worked: that is progress. */
    public void recovered(long tick, Pose here) {
        markRecovery("succeeded");
        progress(tick, here);
    }

    public void recoveryFailed() {
        markRecovery("failed");
    }

    /**
     * Judges one finished op. {@code target} may be null (eat, equip); {@code start} is the pose
     * when the op began at {@code startTick}, {@code here} the pose now.
     */
    public Verdict check(long tick, String op, Cell target, boolean ok, long startTick, Pose start, Pose here) {
        return check(tick, op, target, ok, false, startTick, start, here);
    }

    /**
     * As above; {@code hindered} says the failed walk was cut short by another body, another job's cells or the
     * clock ({@code Action.hindered}). Such a walk that made no headway is no evidence either way: it is never a
     * stall, and does not count toward a streak, a trap or death.
     */
    public Verdict check(long tick, String op, Cell target, boolean ok, boolean hindered, long startTick, Pose start, Pose here) {
        return check(tick, op, target, ok, hindered, null, startTick, start, here);
    }

    /** As above; {@code failure} is the failed op's own reason (null when it gave none), named in a stop. */
    public Verdict check(long tick, String op, Cell target, boolean ok, boolean hindered, String failure, long startTick,
            Pose start, Pose here) {
        long elapsed = tick - startTick;
        if (last == null) {
            // the clock starts when the first op did, not when it ended
            last = startTick;
            at = start;
        }
        boolean feetMoved = moved(here, at);
        boolean progressed = feetMoved;
        if (!ok && op.equals(WALK)) {
            // A failed walk is progress only when it got nearer its goal within the window:
            // moving the feet is not the objective (run 20261119T133618892664Z: a 31.7 s failed
            // goto_stance across the yard logged as a recovered slow_op).
            progressed = target != null && gotNearer(target, start, here) && elapsed <= STALL_TICKS;
        }
        if (ok || progressed) {
            if (elapsed > STALL_TICKS) {
                longStops.add(new LongStop("slow_op", op, target, start.cell(), here.cell(), elapsed, ok, ""));
            }
            progress(tick, here);
            return new Verdict(Kind.PROGRESS, 0, 0, false, null);
        }
        long idle = tick - last;
        failing |= !hindered && op.equals(WALK); // a block that does not go in says nothing of the body
        // Held up by another body, another job's cells or the clock says nothing of this body: it is not a stall, a
        // streak, a trap or death. A body held up on every walk is ended by its worker's useful-work rule instead
        // (gather: UsefulWork, as no_useful_work:<reason>).
        if (idle <= STALL_TICKS || hindered) return new Verdict(Kind.IDLE, idle, streak, false, null);

        // consecutive means the same op on the same target: different unreachable targets are
        // bounded failures, not one retry loop
        String k = op + "@" + (target == null ? "-" : target.text());
        streak = k.equals(key) ? streak + 1 : 1;
        key = k;
        // a different target each time from the same spot is still one stuck body (run
        // 20261110T075452397123Z: 174 stalls at one cell); only failed walks count, a refused
        // break is a bounded skip, not a trap
        Cell cell = here.cell();
        int walk = op.equals(WALK) ? 1 : 0;
        spotStalls = cell.equals(spot) ? spotStalls + walk : walk;
        spot = cell;

        boolean mayRecover = target != null && streak < MAX_STALLS;
        LongStop stall = new LongStop("stall", op, target, cell, cell, idle, false, mayRecover ? "pending" : "not_tried");
        stalls.add(stall);
        longStops.add(stall);
        last = tick;

        String reason = null;
        if (idle >= DEAD_TICKS && !feetMoved) { // a long walk is not standing still
            reason = "dead: " + idle / 20 + "s without movement or a successful edit at " + cell.text()
                + " during " + describe(op, target, failure);
        } else if (spotStalls >= SPOT_STALLS) {
            reason = "trapped: " + spotStalls + " stalls in a row at " + cell.text()
                + " with no movement and no successful edit (last: " + describe(op, target, failure) + ")";
        } else if (streak >= MAX_STALLS) {
            reason = "no progress for " + streak + " consecutive " + STALL_TICKS / 20 + "s windows at "
                + cell.text() + " during " + describe(op, target, failure);
        }
        Kind kind = reason != null && !mayRecover ? Kind.STOP : Kind.STALL;
        return new Verdict(kind, idle, streak, mayRecover, reason);
    }

    /** Walks in a row that failed from this cell while the body stood still. */
    public int stuckIn(Cell cell) {
        return cell.equals(spot) ? spotStalls : 0;
    }

    /** Stalls and slow ops in the order they happened. */
    public List<LongStop> longStops() {
        return List.copyOf(longStops);
    }

    /** Only the stalls, each with its recovery outcome (pending, succeeded, failed, not_tried). */
    public List<LongStop> stalls() {
        return List.copyOf(stalls);
    }

    private void markRecovery(String outcome) {
        if (stalls.isEmpty()) return;
        LongStop s = stalls.getLast();
        if (!"pending".equals(s.recovery())) return;
        LongStop r = s.withRecovery(outcome);
        stalls.set(stalls.size() - 1, r);
        int i = longStops.lastIndexOf(s);
        longStops.set(i, r);
    }

    private static boolean moved(Pose a, Pose b) {
        return Math.abs(a.x() - b.x()) >= MOVE_BLOCKS || Math.abs(a.y() - b.y()) >= MOVE_BLOCKS
            || Math.abs(a.z() - b.z()) >= MOVE_BLOCKS;
    }

    /** The feet ended at least MOVE_BLOCKS closer to the target than they started. */
    private static boolean gotNearer(Cell target, Pose before, Pose after) {
        return dist(before, target) - dist(after, target) >= MOVE_BLOCKS;
    }

    // Python measured to the target tuple itself, not the cell centre: kept so cases match.
    private static double dist(Pose p, Cell t) {
        double dx = p.x() - t.x(), dy = p.y() - t.y(), dz = p.z() - t.z();
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    private static String describe(String op, Cell target, String failure) {
        String what = op + " " + Objects.toString(target == null ? null : target.text(), "-");
        return failure == null || failure.isEmpty() ? what : what + ": " + failure;
    }
}
