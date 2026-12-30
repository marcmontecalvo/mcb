package com.vulpine.mcb.core.build;

import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Columns that stay when the build is over. A balcony that nobody can walk off is left by a column up to the roof, and the
 * column can only be taken down from the balcony: whoever did it was shut in there again and put up the next one (the
 * mansion's clean-up, twenty minutes long and without an end). In the clean-up the third column in one place is left
 * standing, and the job names it among its leftovers.
 */
final class WaysOutLeft {
    /** So many columns are put up in one place and taken down again before one stays. */
    static final int TIMES = 2;
    /** Columns whose feet are this near to each other lead out of the same place. */
    private static final int NEAR = 6;

    private final List<Cell> feet = new ArrayList<>();
    private final Set<Cell> kept = new HashSet<>();

    /** A body put {@code plan} up. */
    void built(Crew crew, ScaffoldPlans.Plan plan) {
        if (plan.kind() != ScaffoldPlans.Kind.OUT || crew.phase() != Phase.CLEANUP) return;
        Cell foot = plan.cells().getFirst();
        // the next piece of the same column is no new one
        if (crew.board.scaffolds().containsKey(foot.offset(0, -1, 0))) {
            if (kept.contains(foot.offset(0, -1, 0))) kept.addAll(plan.cells());
            return;
        }
        if (feet.stream().filter(f -> near(f, foot)).count() >= TIMES) kept.addAll(plan.cells());
        feet.add(foot);
    }

    /** The cells of the columns that stay. */
    Set<Cell> kept() {
        return kept;
    }

    private static boolean near(Cell a, Cell b) {
        return Math.abs(a.x() - b.x()) <= NEAR && Math.abs(a.y() - b.y()) <= NEAR && Math.abs(a.z() - b.z()) <= NEAR;
    }
}
