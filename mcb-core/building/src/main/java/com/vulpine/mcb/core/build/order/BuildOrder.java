package com.vulpine.mcb.core.build.order;

import com.vulpine.mcb.core.build.BuildTask;
import com.vulpine.mcb.core.build.BuildTask.Kind;
import com.vulpine.mcb.core.build.rules.States;
import com.vulpine.mcb.core.build.rules.Zone;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Turns a {@link Plan} into the pool of ready tasks the job's workers claim from (arch.md "BuildOrder").
 * The phase rules of next_actions stay job-wide: wrong blocks come out first, Uses (doors, pots, tools)
 * wait for the breaks and hold the places back while they are left, and a scaffold is offered only when
 * no cell can be placed. Which worker takes what (distance, zone affinity, items in hand) is not decided
 * here; tasks carry Python's order as {@code baseRank} so that every worker breaks ties the same way.
 */
public final class BuildOrder {
    private BuildOrder() {}

    public static Pool pool(Plan plan) {
        List<BuildTask> tasks = new ArrayList<>();
        LinkedHashMap<String, Integer> needs = new LinkedHashMap<>();
        for (int r = 0; r < plan.breaks().size(); r++) {
            BreakCell b = plan.breaks().get(r);
            tasks.add(new BuildTask(Kind.BREAK, b.cell(), null, null, Map.of(), null, false, r, false, false, false, false));
        }
        boolean usePhase = plan.breaks().isEmpty() && !plan.uses().isEmpty();
        if (usePhase) {
            for (int r = 0; r < plan.uses().size(); r++) {
                UseCell u = plan.uses().get(r);
                if (u.missingTool() != null) {
                    needs.put(u.missingTool(), 1);
                    continue;
                }
                Map<String, Integer> cost = u.item() == null || isTool(u.item()) ? Map.of() : Map.of(u.item(), 1);
                tasks.add(new BuildTask(Kind.USE, u.cell(), null, u.item(), cost, null, false, r, false, false, false, false));
            }
            return new Pool(plan.version(), tasks, needs, false);
        }
        boolean placing = false;
        for (int r = 0; r < plan.places().size(); r++) {
            PlaceCell c = plan.places().get(r);
            if (!c.open()) continue;
            placing = true;
            tasks.add(new BuildTask(Kind.PLACE, c.cell(), c.state(), c.item().item(), c.cost(), c.zone(),
                c.status() == PlaceStatus.ABOVE_LAYER, r, c.structure(), c.detail(), c.door(), false));
        }
        boolean needScaffoldItem = false;
        if (!placing && !plan.places().isEmpty()) {
            if (!plan.shortfall().isEmpty()) {
                needs.putAll(plan.remaining()); // the whole remaining bill, so one refill fetches everything
            } else if (plan.fallback() != null) {
                Fallback f = plan.fallback();
                switch (f.kind()) {
                    case SCAFFOLD, FILL -> tasks.add(new BuildTask(Kind.SCAFFOLD, f.cell(), f.item(), f.item(),
                        Map.of(f.item(), 1), zoneOf(plan, f), false, 0, false, false, false, f.kind() == Fallback.Kind.FILL));
                    case NEED_FILL -> needs.put(f.item(), 1);
                    case NEED_SCAFFOLD_ITEM -> {
                        needs.put(f.item(), 1);
                        needScaffoldItem = true;
                    }
                }
            }
        }
        zoneScaffolds(plan, tasks);
        return new Pool(plan.version(), tasks, needs, needScaffoldItem);
    }

    /**
     * Step 9 per zone: a zone with no cell ready (every cell left in it floats or waits on a hanging
     * one) gets its own scaffold task, so the body working there does not wait for the whole build to
     * stall. The job-wide fallback above still stands for the zones that have no cells of their own.
     */
    private static void zoneScaffolds(Plan plan, List<BuildTask> tasks) {
        for (Map.Entry<Zone, Fallback> e : plan.zoneFallbacks().entrySet()) {
            Fallback f = e.getValue();
            if (f.kind() != Fallback.Kind.SCAFFOLD && f.kind() != Fallback.Kind.FILL) continue;
            if (tasks.stream().anyMatch(t -> t.kind() == Kind.SCAFFOLD && t.cell().equals(f.cell()))) continue;
            // a cell the job cannot afford to place gains nothing from a scaffold
            boolean short_ = plan.places().stream().anyMatch(c -> c.cell().equals(f.forCell()) && c.shortOfStock());
            if (short_) continue;
            tasks.add(new BuildTask(Kind.SCAFFOLD, f.cell(), f.item(), f.item(), Map.of(f.item(), 1), e.getKey(), false, 0,
                false, false, false, f.kind() == Fallback.Kind.FILL));
        }
    }

    /** A scaffold works in the zone of the cell it serves. */
    private static Zone zoneOf(Plan plan, Fallback f) {
        for (PlaceCell c : plan.places()) if (c.cell().equals(f.forCell())) return c.zone();
        return null;
    }

    /** A resolved tool is held for the Use, not used up. */
    private static boolean isTool(String item) {
        String id = States.parse(item).name();
        return id.endsWith("_hoe") || id.endsWith("_shovel");
    }
}
