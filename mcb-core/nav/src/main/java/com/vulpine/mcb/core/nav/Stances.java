package com.vulpine.mcb.core.nav;

import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.Pose;
import com.vulpine.mcb.core.world.Cell;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The navigator's one door to the reach unit (mcb-core/reach): where a body can stand to do a
 * Reach goal, and whether it can do it from where it is. Nav never judges stances itself.
 */
interface Stances {
    /** Standing cells for the goal, best first; occupied cells are never offered, claimed ones rank last. */
    List<Cell> spots(Goal.Reach goal, Cell from, Set<Cell> occupied, Set<Cell> claimed, int maxDrop);

    /** Why no spot was offered: candidate cells counted by refusal reason (for the failure detail). */
    Map<String, Integer> refusals(Goal.Reach goal, Cell from, Set<Cell> occupied, Set<Cell> claimed, int maxDrop);

    /** The goal can be done from this exact pose (real eye, avoid cells, the body's box not in the target). */
    boolean reaches(Goal.Reach goal, Pose pose);
}
