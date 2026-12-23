package com.vulpine.mcb.core.build.site;

import com.vulpine.mcb.core.build.rules.Template;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldView;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The plan one worker acts on: {@link SitePlan#plan} minus the cells the worker has set aside for a while
 * ({@code deferred}; Python's {@code skipped}, with the reasons dropped: a deferral expires, nothing is given up for
 * good). Not ported: the per-cell reason text, so a deferred cell reads {@link SitePlan#DEFERRED} in {@code blocked}.
 */
public final class RoundPlan {
    private RoundPlan() {}

    /** The site plan with deferred cells removed from breaks and fills, reported as blocked, and their fill columns held. */
    public static SitePlan of(Site site, Template template, WorldView world, Set<Cell> protectedCells, FaceTest face,
                              Set<Cell> deferred, Set<Cell> keep) {
        return of(site, SitePlan.plan(site, template, world, protectedCells, face, keep), deferred);
    }

    /** The same from a site plan that is there already. */
    public static SitePlan of(Site site, SitePlan plan, Set<Cell> deferred) {
        if (deferred.isEmpty()) return plan;
        List<Cell> breaks = new ArrayList<>();
        for (Cell p : plan.breaks()) if (!deferred.contains(p)) breaks.add(p);
        // A fill over a deferred fill would bury it: no face, no retry ever reaches it again (run
        // 20261117T043111369210Z: seagrass skipped from a far stance, dirt put on top, site blocked). The column waits
        // for the retry, bottom up.
        Set<Cell> held = new LinkedHashSet<>();
        for (Cell q : deferred) if (plan.fills().contains(q)) held.add(q);
        Map<Column, Integer> floor = new HashMap<>();
        for (Cell q : held) floor.merge(Column.of(q), q.y(), Math::min);
        List<Cell> fills = new ArrayList<>();
        for (Cell p : plan.fills()) {
            if (deferred.contains(p)) continue;
            Integer lowest = floor.get(Column.of(p));
            if (lowest == null || p.y() < lowest) fills.add(p);
        }
        Map<Cell, String> blocked = new LinkedHashMap<>(plan.blocked());
        for (Cell p : deferred) if (site.contains(p)) blocked.put(p, SitePlan.DEFERRED); // reported, not retried now
        return new SitePlan(breaks, fills, new ArrayList<>(plan.unknown()), blocked, held);
    }
}
