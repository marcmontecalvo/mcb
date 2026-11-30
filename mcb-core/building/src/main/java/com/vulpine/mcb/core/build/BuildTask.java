package com.vulpine.mcb.core.build;

import com.vulpine.mcb.core.build.rules.Zone;
import com.vulpine.mcb.core.world.Cell;
import java.util.Map;

/**
 * One piece of ready work in the job's pool: what to do to which cell. Workers claim tasks and rank
 * them for themselves (distance, zone, items in hand); {@code baseRank} is the job-wide order of
 * build_plan.next_actions (its sort without the body-distance terms), so every worker agrees on
 * what comes first when nothing else separates two tasks.
 *
 * @param state     the state to place (PLACE), the item block (SCAFFOLD), null otherwise
 * @param item      the item to hold: placed item, resolved Use tool or plant, scaffold item; null for an empty hand
 * @param cost      everything the cell uses up (the plant of a pot included); empty for BREAK and empty-hand USE
 * @param reachOnly Python's layer rule: allowed only to a worker that reaches the cell from where it
 *                  stands, with nothing pending below it in its column
 * @param permanent a SCAFFOLD that stays (dirt filling water under a block), never taken back in cleanup
 */
public record BuildTask(Kind kind, Cell cell, String state, String item, Map<String, Integer> cost, Zone zone,
                        boolean reachOnly, int baseRank, boolean structure, boolean detail, boolean door,
                        boolean permanent) {
    public enum Kind { BREAK, PLACE, USE, SCAFFOLD }

    public BuildTask {
        cost = Map.copyOf(cost);
    }
}
