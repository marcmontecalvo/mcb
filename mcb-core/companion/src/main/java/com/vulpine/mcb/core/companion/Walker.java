package com.vulpine.mcb.core.companion;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.Pose;
import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.job.JobContext;
import com.vulpine.mcb.core.world.Cell;
import java.util.List;
import java.util.function.Supplier;

/** One body's walk of a companion job: one at a time, turned when its goal moves, with a clock for standing still on it. */
final class Walker {
    /** A goal that moved less than this, or than this part of the way left, is not worth a new route. */
    private static final double TURN_BLOCKS = 2, TURN_SHARE = 0.25;
    /** The stall rule: five seconds on the way without getting anywhere. */
    static final long STALL_TICKS = 100;
    private static final double MOVE_BLOCKS = 0.75;

    private final Body body;
    private final WalkRules rules;
    private Action walk;
    private Goal.Near goal;
    private Pose still;
    private long stillSince, idle;

    /** {@code rules} hold for every walk. */
    Walker(Body body, WalkRules rules) {
        this.body = body;
        this.rules = rules;
    }

    /** What any other job owns where the body is ({@code dimension}) is left alone for as long as that job runs. */
    static WalkRules rules(String jobId, JobContext context, Supplier<String> dimension) {
        return WalkRules.OPEN.withOthers(cell -> context.hub().ownedByOther(jobId, dimension.get(), cell));
    }

    Body body() { return body; }

    boolean walking() { return walk != null; }

    Goal.Near goal() { return goal; }

    /** The feet are in the goal's region; a walk there would end where it starts. */
    static boolean inside(Goal.Near goal, Pose pose) {
        return goal.contains(new Cell((int) Math.floor(pose.x()), (int) Math.floor(pose.y() + 1e-6), (int) Math.floor(pose.z())));
    }

    void start(Goal.Near to) {
        goal = to;
        walk = body.goTo(to, rules);
    }

    /** A walk of its own kind, under rules of its own; {@link #turn} leaves it as it is. */
    void start(Goal to, WalkRules under) {
        goal = null;
        walk = body.goTo(to, under);
    }

    /** Turns the running walk when its goal has moved far enough for that; nothing while no walk runs. */
    void turn(Goal.Near to) {
        if (walk == null || goal == null || to.equals(goal)) return;
        double moved = Math.sqrt(squared(to.centre(), goal.centre()));
        if (moved < Math.max(TURN_BLOCKS, TURN_SHARE * body.pose().distanceTo(to.centre()))) return;
        if (body.redirect(to)) goal = to;
    }

    /** The walk that has ended since, once; null while it runs and when there is none. */
    Action ended() {
        if (walk == null || walk.status() == Action.Status.RUNNING) return null;
        Action ended = walk;
        walk = null;
        return ended;
    }

    void stop() {
        if (walk != null && walk.status() == Action.Status.RUNNING) body.cancel();
        walk = null;
    }

    /** Gives up the walk without touching the body (the one who took it cancels it): the next tick starts over. */
    void forget() {
        walk = null;
        goal = null;
        still = null;
        idle = 0;
    }

    /** Runs the still clock; only a body on its way somewhere can stall. */
    void clock(long tick) {
        Pose here = body.pose();
        boolean moved = still == null || Math.abs(here.x() - still.x()) >= MOVE_BLOCKS
            || Math.abs(here.y() - still.y()) >= MOVE_BLOCKS || Math.abs(here.z() - still.z()) >= MOVE_BLOCKS;
        if (moved || walk == null) {
            still = here;
            stillSince = tick;
        }
        idle = tick - stillSince;
    }

    /** Ticks on the way without getting anywhere. */
    long idle() { return idle; }

    static List<Object> at(Pose p) {
        return List.of(p.x(), p.y(), p.z());
    }

    /** A distance for a snapshot, to a tenth of a block. */
    static double tenths(double blocks) {
        return Math.round(blocks * 10) / 10.0;
    }

    private static double squared(Cell a, Cell b) {
        double dx = a.x() - b.x(), dy = a.y() - b.y(), dz = a.z() - b.z();
        return dx * dx + dy * dy + dz * dz;
    }
}
