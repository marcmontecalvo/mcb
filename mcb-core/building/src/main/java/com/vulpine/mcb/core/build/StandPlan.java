package com.vulpine.mcb.core.build;

import com.vulpine.mcb.core.reach.Batch;
import com.vulpine.mcb.core.reach.ReachWorld;
import com.vulpine.mcb.core.reach.SpotWork;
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
        for (BuildTask t : tasks) byWork.computeIfAbsent(ReachWork.workOf(world, t), w -> new ArrayList<>()).add(t);
        // What is above the layer is done from a stand that does some of the layer, and is no reason to walk anywhere.
        List<Work> layer = new ArrayList<>(), riders = new ArrayList<>();
        byWork.forEach((w, ts) -> (ts.stream().allMatch(BuildTask::reachOnly) ? riders : layer).add(w));
        Batch batch = new Batch(world);
        Batch.Plan found = batch.plan(from, layer, riders, taken, Set.of(), ReachWork.MAX_DROP, limit);
        List<SpotWork> plan = found.spots();

        List<WorkReach.Spot> spots = new ArrayList<>();
        Set<Work> named = new HashSet<>();
        boolean dropped = false, planEnded = plan.size() < limit;
        Set<Cell> only = planEnded ? Set.of() : null;
        for (SpotWork sw : plan) {
            // Only reachable with edits: no stand to walk to. Walkable stands come first in a plan, so what follows
            // builds on work nobody can walk to do: nothing more is reachable now, however long one waits.
            if (sw.spot().walk() < 0) {
                planEnded = true;
                only = found.apart(); // somebody who is up there already could
                break;
            }
            // The batch plans later stands on the world with earlier work done. One a body can only walk to then is
            // none yet, and of one it can walk to it keeps what is done there on the world as it is (its own row laid
            // in order counts): the rest waits for the earlier stand.
            int walk = batch.walk(from, sw.spot().stand(), ReachWork.MAX_DROP);
            if (walk < 0) {
                dropped = true;
                continue;
            }
            List<Work> doable = batch.from(sw.spot().stand(), sw.works());
            dropped |= doable.size() < sw.works().size();
            List<BuildTask> covers = new ArrayList<>();
            for (Work w : doable) covers.addAll(byWork.get(w));
            named.addAll(doable);
            if (!covers.isEmpty()) spots.add(new WorkReach.Spot(sw.spot().stand(), walk, covers));
        }
        // Complete: nothing reachable was left out. Out when the plan ran into its limit with work left, when a
        // stand's work had to wait on another's, or when a stand for what is left may be walkable further than was looked.
        planEnded |= named.containsAll(layer);
        boolean complete = planEnded && !dropped && !found.unseen();
        return new WorkReach.Spots(spots, complete, complete ? only : null);
    }
}
