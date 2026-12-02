package com.vulpine.mcb.core.nav;

import com.vulpine.mcb.core.body.Pose;
import com.vulpine.mcb.core.world.Cell;
import java.util.HashMap;
import java.util.Map;

/**
 * The two clocks that end a walk nobody can finish, both in ticks. STUCK: nothing at all
 * happened (no route point reached, no edit confirmed, the body did not move). NO_PROGRESS: the
 * body keeps moving but gets no nearer, which the stuck clock cannot see (a walk in a loop).
 */
final class NavClock {
    static final long STUCK_TICKS = 200;
    static final long NO_GAIN_TICKS = 1200;
    /** Half a block of travel is progress; less is drift, a push or a slab edge wobble. */
    private static final double MOVED = 0.5;
    /** The goal must come this much nearer to count as gain. */
    private static final double GAIN = 1.0;

    private long lastProgress, bestTick;
    private double anchorX, anchorY, anchorZ;
    /** Nearest the body ever was to each cell it headed for: turning to another one and back is no gain. */
    private final Map<Cell, Double> best = new HashMap<>();
    private boolean paused;

    void start(long tick, Pose pose) {
        lastProgress = tick;
        bestTick = tick;
        best.clear();
        anchor(pose);
        paused = false;
    }

    /** A route point reached, a block broken or placed by a step, or an edit confirmed: the walk advanced, the body may have stood still. */
    void moved(long tick) {
        lastProgress = tick;
    }

    /** The walk got nearer its end in a way distance does not show: a stand ruled out, a route that ends nearer than any before. */
    void gained(long tick) {
        bestTick = tick;
    }

    /**
     * While a plan is searching or a step is editing the body legitimately stands still, so the
     * stuck clock does not run; it starts again from the moment the pause ends.
     */
    void pauseStuck(boolean paused) {
        this.paused = paused;
    }

    /**
     * The walk is waiting for something that is not the walk's to hurry (healing): neither clock
     * may run, so both restart from this tick. Called every tick of the wait.
     */
    void hold(long tick) {
        lastProgress = tick;
        bestTick = tick;
    }

    /**
     * "" while the walk may go on, else {@link GoToAction#STUCK} or {@link GoToAction#NO_PROGRESS}.
     *
     * @param focus    the cell the walk heads for; null while it does not know yet
     * @param distance from the body to it
     */
    String update(long tick, Pose pose, Cell focus, double distance) {
        if (paused) lastProgress = tick;
        double dx = pose.x() - anchorX, dy = pose.y() - anchorY, dz = pose.z() - anchorZ;
        if (Math.sqrt(dx * dx + dy * dy + dz * dz) >= MOVED) {
            anchor(pose);
            lastProgress = tick;
        }
        if (focus != null) gain(tick, focus, distance);
        if (tick - lastProgress >= STUCK_TICKS) return GoToAction.STUCK;
        if (tick - bestTick >= NO_GAIN_TICKS) return GoToAction.NO_PROGRESS;
        return "";
    }

    private void gain(long tick, Cell focus, double distance) {
        Double before = best.putIfAbsent(focus, distance);
        if (before == null || distance > before - GAIN) return;
        best.put(focus, distance);
        bestTick = tick;
    }

    private void anchor(Pose pose) {
        anchorX = pose.x();
        anchorY = pose.y();
        anchorZ = pose.z();
    }
}
