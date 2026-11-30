package com.vulpine.mcb.core.nav;

import com.vulpine.mcb.body.RouteMotor;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.job.ClaimKey;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** Which cells a walk tries to stand on, in order, and the stand claim on the one in play. */
final class SpotChoice {
    private SpotChoice() { }

    /** StandOn: the goal's cells standable now first, then nearest the body (ties by cell order). Reach: the reach unit's ranking. Near: its centre. */
    static List<Cell> candidates(Goal goal, Frame f, Env env) {
        return switch (goal) {
            case Goal.StandOn s -> {
                List<Cell> cells = new ArrayList<>(s.cells());
                // Cells standable now first; the rest stay (an edit may make them standable) but come later.
                cells.sort(Comparator.comparingInt((Cell c) -> f.geometry.standable(new RouteMotor.Point(c.x(), c.y(), c.z())) ? 0 : 1)
                    .thenComparingDouble((Cell c) -> f.pose.distanceTo(c)).thenComparing(Comparator.naturalOrder()));
                yield cells;
            }
            case Goal.Reach r -> env.stances.spots(r, f.pose.cell(), f.crowd().occupied(), f.crowd().claimed(), PlanRequests.dropDepth(f.body, f.rules));
            // One plan to the whole region: the planner stops at the first stance in it.
            case Goal.Near n -> List.of(n.centre());
        };
    }

    /** "reason=count ..." for the candidates the reach unit turned away; the log line of a no_spot. */
    static String refusals(Env env, Goal.Reach r, Frame f) {
        StringBuilder b = new StringBuilder();
        env.stances.refusals(r, f.pose.cell(), f.crowd().occupied(), f.crowd().claimed(), PlanRequests.dropDepth(f.body, f.rules))
            .forEach((reason, n) -> b.append(b.length() == 0 ? "" : " ").append(reason).append('=').append(n));
        return b.toString();
    }

    /**
     * Claims the Reach spot in play, or renews the claim. A claim another body holds does not stop
     * the walk (claims are not truth): the stance cost already steers other bodies away.
     */
    static void claim(Env env, Walk w, long tick) {
        if (!(w.goal instanceof Goal.Reach) || w.candidates.isEmpty()) return;
        ClaimKey key = ClaimKey.stand(w.target());
        if (!env.ports.claims().renew(key, env.bodyId, tick)) env.ports.claims().claim(key, env.bodyId, tick);
    }

    /** A failed walk gives its spot back; an arrived one lets the claim run out. */
    static void release(Env env, Walk w) {
        if (w.goal instanceof Goal.Reach && !w.candidates.isEmpty()) {
            env.ports.claims().release(ClaimKey.stand(w.target()), env.bodyId);
        }
    }

    /**
     * The spot in play cannot be used: try the next one, from where the body is now, or end the
     * walk with this reason when none is left.
     */
    static void failed(Env env, Walk w, Frame f, String reason) {
        release(env, w);
        w.candidate++;
        w.cleared = false;
        if (w.candidate >= w.candidates.size()) {
            w.candidate = w.candidates.size() - 1;
            w.fail(reason);
            return;
        }
        claim(env, w, f.tick);
        w.clock.start(f.tick, f.pose, f.pose.distanceTo(w.target()));
        w.feed = null;
        w.replan();
    }
}
