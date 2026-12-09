package com.vulpine.mcb.core.nav;

import com.vulpine.mcb.body.CutRule;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.Pose;
import com.vulpine.mcb.core.reach.Stand;
import com.vulpine.mcb.core.world.Cell;
import java.util.Map;
import java.util.Set;
import java.util.SortedMap;
import java.util.SortedSet;
import java.util.function.Predicate;

/**
 * The navigator's one door to the reach unit (mcb-core/reach): where a body can stand to do a
 * Reach or ReachAny goal, and what it can do from where it is. Nav never judges stances itself.
 */
interface Stances {
    /** Every stand of the goal, with those a walk may dig out under {@code cuts} (null: none); occupied cells are never offered. */
    SortedMap<Cell, Stand> stands(Goal goal, Set<Cell> occupied, CutRule cuts);

    /** Every stand of the goal, also offering ungrounded pillar stands when {@code placeable} is non-null. */
    default SortedMap<Cell, Stand> stands(Goal goal, Set<Cell> occupied, CutRule cuts, Predicate<Cell> placeable) {
        return stands(goal, occupied, cuts);
    }

    /** Why no stand was offered: candidate cells counted by refusal reason (for the failure detail). */
    Map<String, Integer> refusals(Goal goal, Set<Cell> occupied);

    /** The goal's targets that can be worked from this exact pose (real eye, avoid cells, the body's box not in the target). */
    SortedSet<Cell> served(Goal goal, Pose pose);
}
