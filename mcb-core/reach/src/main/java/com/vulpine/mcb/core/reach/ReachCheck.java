package com.vulpine.mcb.core.reach;

import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.Pose;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import java.util.Set;

/**
 * From this eye, can the body break / place this exact state / use this cell, as the executor
 * decides (BodyBuild.hits / place / nearestHit, BreakTask.start)? Reach is the survival
 * {@code blockInteractionRange} 4.5 from the eye; rays clip block outlines and ignore fluids.
 */
public final class ReachCheck {
    public static final double REACH = Goal.DEFAULT_REACH;
    public static final double EYE_HEIGHT = 1.62;

    private final ReachWorld world;
    private final double reach;
    private final boolean anyPoint;

    public ReachCheck(ReachWorld world) {
        this(world, REACH);
    }

    /** A different reach (creative 5.0, a test's short arm); the body's own is {@link #REACH}. */
    public ReachCheck(ReachWorld world, double reach) {
        this(world, reach, false);
    }

    /** @param anyPoint the first visible point of a block will do, not the nearest: for searches that ask only whether there is one */
    ReachCheck(ReachWorld world, double reach, boolean anyPoint) {
        this.world = world;
        this.reach = reach;
        this.anyPoint = anyPoint;
    }

    /** The real eye of a body at {@code pose}. */
    public static Vec eye(Pose pose) { return new Vec(pose.x(), pose.y() + EYE_HEIGHT, pose.z()); }

    /** The eye of a body standing at the centre of {@code stand}. */
    public static Vec eyeAt(Cell stand) { return new Vec(stand.x() + 0.5, stand.y() + EYE_HEIGHT, stand.z() + 0.5); }

    /** The body's 0.6 x 1.8 box at {@code pose} overlaps {@code target}: nothing can be placed there. */
    public static boolean crowded(Pose pose, Cell target) {
        double half = 0.3;
        return target.x() - half < pose.x() && pose.x() < target.x() + 1 + half
            && target.z() - half < pose.z() && pose.z() < target.z() + 1 + half
            && target.y() - 1.8 < pose.y() && pose.y() < target.y() + 1;
    }

    /** BreakTask.start: nothing_to_break, unbreakable, then the nearest visible point of the block. */
    public Verdict breakFrom(Vec eye, Cell target) {
        String state = world.state(target);
        if (state == null) return Verdict.no("unknown");
        if (BlockState.isAir(state) || world.blocks().liquid(state)) return Verdict.no("nothing_to_break");
        if (world.blocks().hardness(state) < 0) return Verdict.no("unbreakable");
        return nearestHit(eye, target);
    }

    /** BodyBuild.use: a block to click, then the nearest visible point of it. */
    public Verdict useFrom(Vec eye, Cell target) {
        String state = world.state(target);
        if (state == null) return Verdict.no("unknown");
        if (BlockState.isAir(state) || world.blocks().liquid(state)) return Verdict.no("nothing_to_use");
        return nearestHit(eye, target);
    }

    /** {@code sources}: the only neighbours to click (empty: any). */
    public Verdict placeFrom(Vec eye, Cell target, String state, Set<Cell> sources) {
        return new PlaceSearch(world, reach).run(eye, target, state, sources);
    }

    /**
     * BodyBuild.nearestHit: of the sample points on all six faces of the block's outline that are
     * in reach and whose ray meets this block first, the one nearest the eye. A ray that has to
     * cross a cell nobody has loaded cannot be judged: that is {@code unknown}, not a refusal.
     */
    private Verdict nearestHit(Vec eye, Cell target) {
        var outline = world.outline(target, false);
        int inReach = 0;
        boolean unknown = false;
        Vec best = null;
        double bestDistance = Double.MAX_VALUE;
        for (Face face : Face.values()) {
            for (Vec point : Sight.facePoints(target, face, outline)) {
                if (eye.distance(point) > reach) continue;
                inReach++;
                Sight.Clip clip = Sight.clip(world, false, eye, Sight.beyond(eye, point));
                unknown |= clip.unknown();
                Sight.Hit hit = clip.hit();
                if (hit == null || !hit.cell().equals(target)) continue;
                double d = eye.distance(hit.point());
                if (d > reach || d >= bestDistance) continue;
                best = hit.point();
                if (anyPoint) return Verdict.hitAt(best);
                bestDistance = d;
            }
        }
        if (best != null) return Verdict.hitAt(best);
        if (inReach == 0) return Verdict.no("out_of_reach");
        return Verdict.no(unknown ? "unknown" : "no_line_of_sight");
    }

    /** How far this goal may be worked from: the caller's distance, never past the body's own reach. */
    public double reach(Goal.Reach goal) {
        return Math.min(reach, goal.distance());
    }

    /** The goal's purpose from this eye (no crowding or avoid check: see {@link Spots#arrived}). */
    public Verdict check(Vec eye, Goal.Reach goal, Set<Cell> sources) {
        if (goal.distance() < reach) return new ReachCheck(world, goal.distance(), anyPoint).check(eye, goal, sources);
        return switch (goal.purpose()) {
            case BREAK -> breakFrom(eye, goal.target());
            case USE -> useFrom(eye, goal.target());
            case PLACE -> placeFrom(eye, goal.target(), goal.state(), sources);
        };
    }
}
