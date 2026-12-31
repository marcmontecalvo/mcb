package com.vulpine.mcb.core.build.order;

import com.vulpine.mcb.core.build.BuildTask;
import com.vulpine.mcb.core.build.BuildTask.Kind;
import com.vulpine.mcb.core.build.rules.States;
import com.vulpine.mcb.core.build.rules.Zone;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Turns a {@link Plan} into the pool of ready tasks the job's workers claim from (arch.md "BuildOrder").
 * The phase rules of next_actions stay job-wide: wrong blocks come out first, Uses that something rests on
 * (a hoe or shovel on dirt, a plant in its pot) wait for the breaks and hold the places back while they are
 * left, a door, gate or trapdoor to open or shut is offered beside the places without holding them back
 * (the crew's walks open and shut doors on the way: run 20261207T074435634117Z), and a scaffold is offered
 * only when no cell can be placed. Which worker takes what (distance, zone affinity, items in hand) is not decided
 * here; tasks carry Python's order as {@code baseRank} so that every worker breaks ties the same way.
 */
public final class BuildOrder {
    private BuildOrder() {}

    public static Pool pool(Plan plan) {
        return pool(plan, false);
    }

    /**
     * {@code wide}: ground to be tilled or trodden holds back what goes on top of it only. The base dome has 2,754 blocks of
     * garden path: with the places behind them one bot had a shovel and nine stood by (simulator, December 30).
     * Nor does anything there wait until no scaffold is left to take out: 1,200 pots of the tower stood without their poppies for that, 400 of them in
     * the bots' own bags (live, December 31).
     */
    public static Pool pool(Plan plan, boolean wide) {
        List<BuildTask> tasks = new ArrayList<>();
        LinkedHashMap<String, Integer> needs = new LinkedHashMap<>();
        for (int r = 0; r < plan.breaks().size(); r++) {
            BreakCell b = plan.breaks().get(r);
            tasks.add(new BuildTask(Kind.BREAK, b.cell(), null, null, Map.of(), null, false, r, false, false, false, false));
        }
        List<UseCell> prep = plan.uses().stream().filter(u -> !u.toggle()).toList();
        Set<Cell> under = new HashSet<>();
        if ((wide || plan.breaks().isEmpty()) && !prep.isEmpty()) {
            for (int r = 0; r < prep.size(); r++) {
                UseCell u = prep.get(r);
                if (u.missingTool() != null) {
                    needs.put(u.missingTool(), 1);
                    continue;
                }
                Map<String, Integer> cost = u.item() == null ? Map.of() : Map.of(u.item(), 1);
                tasks.add(new BuildTask(Kind.USE, u.cell(), null, u.item(), cost, null, false, r, false, false, false, false));
            }
            if (!wide) return new Pool(plan.version(), tasks, needs, false);
            for (UseCell u : prep) under.add(u.cell());
        }
        // a foothold the build has closed in keeps no door from being set: nobody may ever get it out
        if (plan.breaks().stream().allMatch(BreakCell::sealedFoothold)) {
            // a door to shut sits beside the places: the crew's own walks open and shut doors on the way, and hiding
            // the places behind it cancelled the walk that had opened it (run 20261207T074435634117Z)
            int r = plan.places().size();
            for (UseCell u : plan.uses()) {
                if (!u.toggle()) continue;
                tasks.add(new BuildTask(Kind.USE, u.cell(), null, null, Map.of(), null, false, r++, false, false, false, false));
            }
        }
        PlaceList places = plan.placeList();
        for (int n = 0; n < places.openCount(); n++) {
            int r = places.openRank(n);
            PlaceCell c = places.get(r);
            if (!under.isEmpty() && under.contains(c.cell().offset(0, -1, 0))) continue;
            tasks.add(new BuildTask(Kind.PLACE, c.cell(), c.state(), c.item().item(), c.cost(), c.zone(),
                c.status() == PlaceStatus.ABOVE_LAYER, r, c.structure(), c.detail(), c.door(), false));
        }
        boolean pouring = pours(plan, tasks), tending = tends(plan, tasks), filling = fills(plan, tasks);
        boolean needScaffoldItem = false;
        if (places.openCount() == 0 && !places.isEmpty()) {
            if (plan.placesShort()) {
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
        if (places.isEmpty() && !pouring && !tending && !filling && !(plan.pours().isEmpty() && plan.tends().isEmpty() && plan.fills().isEmpty())) {
            needs.putAll(plan.shortfall());
        }
        zoneScaffolds(plan, tasks);
        return new Pool(plan.version(), tasks, needs, needScaffoldItem);
    }

    /**
     * The cells to pour now, and the empty buckets to fill at the build's own water while cells wait for it. After the
     * places: a body pours what nothing else needs it for. True when there is any.
     */
    private static boolean pours(Plan plan, List<BuildTask> tasks) {
        int rank = plan.places().size() + plan.uses().size(), before = tasks.size();
        for (PourCell p : plan.pours()) {
            if (p.status() == PourCell.Status.READY) tasks.add(use(p.cell(), p.item(), p.zone(), rank++));
        }
        for (Cell well : plan.scoops()) tasks.add(use(well, PourRules.BUCKET, null, rank++));
        return tasks.size() > before;
    }

    /** The blocks to stack, light and feed now, after the pours. True when there is any. */
    private static boolean tends(Plan plan, List<BuildTask> tasks) {
        int rank = plan.places().size() + plan.uses().size() + plan.pours().size() + plan.scoops().size(), before = tasks.size();
        for (TendCell t : plan.tends()) {
            if (t.status() == TendCell.Status.READY) tasks.add(new BuildTask(Kind.USE, t.cell(), t.seen(), t.item(), Map.of(t.item(), 1), t.zone(),
                false, rank++, false, true, false, false));
        }
        return tasks.size() > before;
    }

    /** The containers to fill, or look into, now; last of all. True when there is any. */
    private static boolean fills(Plan plan, List<BuildTask> tasks) {
        int rank = plan.places().size() + plan.uses().size() + plan.pours().size() + plan.scoops().size() + plan.tends().size(), before = tasks.size();
        for (FillCell f : plan.fills()) {
            if (f.status() == FillCell.Status.READY) tasks.add(BuildTask.fill(f, rank++));
        }
        return tasks.size() > before;
    }

    private static BuildTask use(Cell cell, String item, Zone zone, int rank) {
        return new BuildTask(Kind.USE, cell, null, item, Map.of(item, 1), zone, false, rank, false, true, false, false);
    }

    /**
     * Step 9 per zone: a zone with no cell ready (every cell left in it floats or waits on a hanging
     * one) gets its own scaffold task, so the body working there does not wait for the whole build to
     * stall. The job-wide fallback above still stands for the zones that have no cells of their own.
     */
    private static void zoneScaffolds(Plan plan, List<BuildTask> tasks) {
        if (plan.zoneFallbacks().isEmpty()) return;
        Set<Cell> scaffolded = new HashSet<>();
        for (BuildTask t : tasks) if (t.kind() == Kind.SCAFFOLD) scaffolded.add(t.cell());
        for (Map.Entry<Zone, Fallback> e : plan.zoneFallbacks().entrySet()) {
            Fallback f = e.getValue();
            if (f.kind() != Fallback.Kind.SCAFFOLD && f.kind() != Fallback.Kind.FILL) continue;
            if (scaffolded.contains(f.cell())) continue;
            // a cell the job cannot afford to place gains nothing from a scaffold
            PlaceCell served = served(plan, f);
            if (served != null && served.shortOfStock()) continue;
            scaffolded.add(f.cell());
            tasks.add(new BuildTask(Kind.SCAFFOLD, f.cell(), f.item(), f.item(), Map.of(f.item(), 1), e.getKey(), false, 0,
                false, false, false, f.kind() == Fallback.Kind.FILL));
        }
    }

    /** A scaffold works in the zone of the cell it serves. */
    private static Zone zoneOf(Plan plan, Fallback f) {
        PlaceCell served = served(plan, f);
        return served == null ? null : served.zone();
    }

    private static PlaceCell served(Plan plan, Fallback f) {
        return f.forCell() == null ? null : plan.place(f.forCell());
    }
}
