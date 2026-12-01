package com.vulpine.mcb.core.reach;

import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.Pose;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** The stands from which a goal works: candidate cells around the target filtered by what a body may and can do there. */
final class SpotSearch {
    private static final double COLUMN_MARGIN = 0.2;

    private final ReachWorld world;
    private final ReachCheck check;

    SpotSearch(ReachWorld world, ReachCheck check) {
        this.world = world;
        this.check = check;
    }

    /** Stands that work, in cell order (the caller ranks). */
    List<Cell> stands(SpotRequest request) {
        return stands(request, null);
    }

    /** Why each candidate cell around the target was refused, counted by reason (the stands that work are not in it). */
    Map<String, Integer> refusals(SpotRequest request) {
        Map<String, Integer> why = new TreeMap<>();
        stands(request, why);
        return why;
    }

    private List<Cell> stands(SpotRequest request, Map<String, Integer> why) {
        Goal.Reach goal = request.goal();
        Cell target = goal.target();
        Cell under = target.offset(0, -1, 0);
        boolean place = goal.purpose() == Goal.Purpose.PLACE;
        boolean column = place && Stands.isScaffolding(goal.state()) && Stands.isScaffolding(world.state(under));
        int radius = Stands.radius(check.reach(goal));
        var out = new ArrayList<Cell>();
        for (Cell stand : Stands.around(target, radius, minDy(goal, radius), maxDy(goal))) {
            // never inside the target: the feet cell, or the one below (head in it)
            if (stand.equals(target) || stand.equals(under)) continue;
            if (goal.avoid().contains(stand)) { refuse(why, "avoided"); continue; }
            if (request.occupied().contains(stand)) { refuse(why, "occupied"); continue; }
            if (!world.standable(stand)) { refuse(why, "unstandable"); continue; }
            if (place && ReachCheck.crowded(new Pose(stand.x() + 0.5, stand.y(), stand.z() + 0.5, 0, 0, true), target)) { refuse(why, "crowded"); continue; }
            Verdict verdict = check.check(ReachCheck.eyeAt(stand), goal, request.supports());
            if (!verdict.ok()) { refuse(why, verdict.reason()); continue; }
            if (column && !marginOnColumn(stand, goal, request)) { refuse(why, "column_margin"); continue; }
            out.add(stand);
        }
        out.sort(null);
        return out;
    }

    private static void refuse(Map<String, Integer> why, String reason) {
        if (why != null) why.merge(reason, 1, Integer::sum);
    }

    /**
     * Extending a scaffolding column from its side is a narrow click: the motor stops within 0.2 of a
     * stand's centre, so the stand must still see the column from the four corners at that offset
     * (companion_body._reaches_scaffold_column wanted all five eyes).
     */
    private boolean marginOnColumn(Cell stand, Goal.Reach goal, SpotRequest request) {
        Vec centre = ReachCheck.eyeAt(stand);
        for (double[] o : new double[][] {{COLUMN_MARGIN, COLUMN_MARGIN}, {-COLUMN_MARGIN, COLUMN_MARGIN}, {COLUMN_MARGIN, -COLUMN_MARGIN}, {-COLUMN_MARGIN, -COLUMN_MARGIN}}) {
            if (!check.check(centre.add(o[0], 0, o[1]), goal, request.supports()).ok()) return false;
        }
        return true;
    }

    /** The eye is over the feet, so the highest stand is the one whose eye still reaches the top of the target. */
    private int maxDy(Goal.Reach goal) {
        return Math.max(1, (int) Math.floor(check.reach(goal) - ReachCheck.EYE_HEIGHT) + 1);
    }

    /**
     * A scaffolding block extends a column upward from a side click anywhere up it (ScaffoldingBlockItem),
     * so a body placing one on top of a column may stand as low as the column goes.
     */
    private int minDy(Goal.Reach goal, int radius) {
        int low = 0;
        if (goal.purpose() == Goal.Purpose.PLACE && Stands.isScaffolding(goal.state())) {
            Cell column = goal.target().offset(0, -1, 0);
            while (Stands.isScaffolding(world.state(column))) {
                low--;
                column = column.offset(0, -1, 0);
            }
        }
        return Math.min(-radius, low - radius);
    }
}
