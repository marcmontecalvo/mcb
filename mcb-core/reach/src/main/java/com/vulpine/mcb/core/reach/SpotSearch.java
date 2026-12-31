package com.vulpine.mcb.core.reach;

import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.Pose;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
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
        var out = new ArrayList<Cell>();
        // in a hole of 60,000 blocks most of what is to be dug lies under the rest: 1,000 cells round each were asked of it
        if (why == null && goal.purpose() == Goal.Purpose.BREAK && check.buried(goal.target())) return out;
        for (Cell stand : around(goal)) {
            String refused = goal.avoid().contains(stand) ? "avoided" : request.occupied().contains(stand) ? "occupied"
                : !world.standable(stand) ? "unstandable" : refused(stand, goal, request.supports());
            if (refused == null) out.add(stand);
            else if (why != null) why.merge(refused, 1, Integer::sum);
        }
        out.sort(null);
        return out;
    }

    /** The cells a goal may be worked from, never inside the target (the feet cell, or the one below: head in it). */
    List<Cell> around(Goal.Reach goal) {
        int radius = Stands.radius(check.reach(goal));
        List<Cell> out = Stands.around(goal.target(), radius, minDy(goal, radius), maxDy(goal));
        out.remove(goal.target());
        out.remove(goal.target().offset(0, -1, 0));
        return out;
    }

    /** Why a body standing in {@code stand} cannot do the goal; null when it can. Says nothing about standing there. */
    String refused(Cell stand, Goal.Reach goal, Set<Cell> supports) {
        boolean place = goal.purpose() == Goal.Purpose.PLACE;
        if (ReachCheck.fillsCell(goal) && ReachCheck.crowded(new Pose(stand.x() + 0.5, stand.y(), stand.z() + 0.5, 0, 0, true), goal.target())) return "crowded";
        Verdict verdict = check.check(ReachCheck.eyeAt(stand), goal, supports);
        if (!verdict.ok()) return verdict.reason();
        if (goal.purpose() == Goal.Purpose.BREAK && Footing.needs(world, new Pose(stand.x() + 0.5, stand.y(), stand.z() + 0.5, 0, 0, true), goal.target())) return "long_drop";
        boolean column = place && Stands.isScaffolding(goal.state()) && Stands.isScaffolding(world.state(goal.target().offset(0, -1, 0)));
        return column && !marginOnColumn(stand, goal, supports) ? "column_margin" : null;
    }

    /**
     * Extending a scaffolding column from its side is a narrow click: the motor stops within 0.2 of a
     * stand's centre, so the stand must still see the column from the four corners at that offset
     * (companion_body._reaches_scaffold_column wanted all five eyes).
     */
    private boolean marginOnColumn(Cell stand, Goal.Reach goal, Set<Cell> supports) {
        Vec centre = ReachCheck.eyeAt(stand);
        for (double[] o : new double[][] {{COLUMN_MARGIN, COLUMN_MARGIN}, {-COLUMN_MARGIN, COLUMN_MARGIN}, {COLUMN_MARGIN, -COLUMN_MARGIN}, {-COLUMN_MARGIN, -COLUMN_MARGIN}}) {
            if (!check.check(centre.add(o[0], 0, o[1]), goal, supports).ok()) return false;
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
