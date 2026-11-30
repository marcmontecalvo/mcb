package com.vulpine.mcb.core.build;

import com.vulpine.mcb.core.reach.Batch;
import com.vulpine.mcb.core.reach.ReachWorld;
import com.vulpine.mcb.core.reach.SpotWork;
import com.vulpine.mcb.core.reach.WalkFlood;
import com.vulpine.mcb.core.reach.Work;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Turns a reach {@link Batch} plan into the build's {@link WorkReach.Spots}: the stands to walk to, each
 * with the tasks it does, and whether anything not named could still be reachable.
 */
final class StandPlan {
    private StandPlan() {}

    static WorkReach.Spots of(ReachWorld world, Cell from, Collection<BuildTask> tasks, Set<Cell> taken, int limit) {
        // Equal works (a PLACE and a SCAFFOLD of one state into one cell) are one edit to the batch, two tasks to us.
        Map<Work, List<BuildTask>> byWork = new LinkedHashMap<>();
        for (BuildTask t : tasks) byWork.computeIfAbsent(ReachWork.workOf(t), w -> new ArrayList<>()).add(t);
        Batch batch = new Batch(world);
        List<SpotWork> plan = batch.plan(from, new ArrayList<>(byWork.keySet()), taken, Set.of(), ReachWork.MAX_DROP, limit);

        List<WorkReach.Spot> spots = new ArrayList<>();
        Set<Work> named = new HashSet<>();
        boolean dropped = false;
        for (SpotWork sw : plan) {
            if (sw.spot().walk() < 0) continue; // only reachable with edits: the cell has no stand to walk to
            // The batch plans later stands on the world with earlier work done. Keep what this stand does on
            // the world as it is (its own row laid in order counts): the rest waits for the earlier stand.
            List<Work> doable = batch.from(sw.spot().stand(), sw.works());
            dropped |= doable.size() < sw.works().size();
            List<BuildTask> covers = new ArrayList<>();
            for (Work w : doable) covers.addAll(byWork.get(w));
            named.addAll(doable);
            if (!covers.isEmpty()) spots.add(new WorkReach.Spot(sw.spot().stand(), sw.spot().walk(), covers));
        }
        // Complete: nothing reachable was left out. Out when the plan ran into its limit with work left, when a
        // stand's work had to wait on another's, or when the walk flood hit its cell limit (further stands unseen).
        boolean planEnded = plan.size() < limit || named.size() == byWork.size();
        boolean flooded = WalkFlood.costs(world, from, ReachWork.MAX_DROP, WalkFlood.LIMIT).size() >= WalkFlood.LIMIT;
        return new WorkReach.Spots(spots, planEnded && !dropped && !flooded);
    }
}
