package com.vulpine.mcb.core.build;

import com.vulpine.mcb.core.body.Inventory;
import com.vulpine.mcb.core.build.rules.Zones;
import com.vulpine.mcb.core.crew.CrewStock;
import com.vulpine.mcb.core.job.ClaimKey;
import com.vulpine.mcb.core.supply.SupplyLedger;
import com.vulpine.mcb.core.supply.SupplyRules;
import com.vulpine.mcb.core.world.Cell;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/** What a body decides about scaffolding plans: to make one, to go for its blocks, to let it go, to climb out by one. */
final class ScaffoldMoves {
    private ScaffoldMoves() {}

    /**
     * A marooned body holds a plan whose next cell it cannot reach: it lets go of it, so that a body which can
     * (or this one, once it is out) makes the plan anew. Held, it kept every other body from the cells it serves.
     */
    static boolean leavePlan(Crew.Work work, Scout.Search look) {
        Crew crew = look.crew;
        ScaffoldPlans.Plan own = crew.scaffolding.of(look.self);
        if (own == null || own.out()) return false;
        if (work.pool().tasks().stream().filter(t -> own.cells().contains(t.cell())).allMatch(look::reaches)) return false;
        crew.scaffolding.drop(look.self);
        for (Cell c : own.cells()) crew.claims().release(ClaimKey.cell(c), look.self);
        return true;
    }

    /** The marooned body puts up the scaffolding it can leave from the top of; false when it cannot (or already does). */
    static boolean climbOut(Crew crew, String self, Cell feet, Inventory inv, long tick) {
        ScaffoldPlans.Plan now = crew.scaffolding.of(self);
        if (now != null && now.out()) return false;
        List<Cell> column = new Egress(crew).climb(feet);
        if (column.isEmpty() || inv.count(ScaffoldPlans.ITEM) < column.size()) return false;
        if (now != null) crew.scaffolding.drop(self); // a plan it can only carry out once it is out
        return Scaffolder.register(crew, new ScaffoldPlans.Plan(self, column.getLast().offset(0, 1, 0), column, false, true), tick);
    }

    /**
     * Nothing is doable and the only thing set aside is cells no stance reaches: scaffolding puts a
     * stance there. The nearest such cell that no plan serves gets a bridge or a tower (Python's
     * {@code _tower}, which also ran only when every other action was gone), so a body never builds
     * scaffolding for a cell that the next floor would have made reachable anyway.
     */
    static Scout.Move plan(Scout.Search look, Inventory inv) {
        Crew crew = look.crew;
        String self = look.self;
        Cell feet = look.feet;
        long tick = look.tick;
        if (crew.phase() == Phase.SITE || crew.scaffolding.of(self) != null) return null;
        List<BuildTask> lost = crew.stanceless(tick);
        lost.sort(Comparator.comparingDouble((BuildTask t) -> Scout.flat(feet, t.cell())).thenComparing(BuildTask::cell));
        for (BuildTask t : lost) {
            if (crew.scaffolding.served(t.cell()) || crew.scaffolding.settled(t.cell(), self)) continue;
            // a body shut in puts up only what it can begin from in there
            if (Scaffolder.plan(crew, self, t, inv, c -> !look.marooned || look.reaches(ScaffoldPlans.task(crew, t.cell(), c)), tick)) return new Scout.Planned();
        }
        return null;
    }

    /**
     * A body whose plan needs more scaffolding than it holds goes for it first: a tower of six blocks
     * with three in hand would stop half way. Null when it holds enough or has no plan; a plan the job
     * cannot supply is given up and its target set aside.
     */
    static Scout.Load load(Crew crew, String self, Inventory inv, long tick) {
        ScaffoldPlans.Plan p = crew.scaffolding.of(self);
        if (p == null) return null;
        int need = crew.scaffolding.missing(p, crew);
        int held = inv.count(ScaffoldPlans.ITEM);
        if (held >= need) return null;
        SupplyLedger ledger = crew.ledger();
        Map<String, Integer> stored = ledger.stored();
        // The top-up is a lone builder's: with more bodies each leaves the others their part of what there is.
        int part = Math.ceilDiv(held + stored.getOrDefault(ScaffoldPlans.ITEM, 0), Math.max(1, crew.members().size()));
        int topped = held + SupplyRules.scaffoldTopup(inv, stored).getOrDefault(ScaffoldPlans.ITEM, 0);
        int total = Math.max(need, Math.min(topped, part));
        Map<String, Integer> want = ledger.share(self, Map.of(ScaffoldPlans.ITEM, total), tick);
        int missing = want.getOrDefault(ScaffoldPlans.ITEM, 0) - held;
        boolean allSeen = ledger.containers().stream().allMatch(CrewStock.Container::known);
        if (allSeen && stored.getOrDefault(ScaffoldPlans.ITEM, 0) + held < need) {
            crew.scaffolding.drop(self);
            crew.deferrals.noStance(p.target(), tick);
            return null;
        }
        if (missing <= 0) return null;
        return new Scout.Load(Zones.zoneOf(crew.board.template(), p.target()), want);
    }
}
