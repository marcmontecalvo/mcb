package com.vulpine.mcb.core.build;

import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.body.Inventory;
import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.build.rules.States;
import com.vulpine.mcb.core.build.rules.Zones;
import com.vulpine.mcb.core.job.ClaimKey;
import com.vulpine.mcb.core.world.Cell;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Towers of plain blocks for a crew that can get hold of no scaffolding (Python's {@code _pillar}). Nothing climbs or walks
 * onto a solid column, so a body goes up on it itself: the plan ({@link ScaffoldPlans.Plan#solid}) is carried out by one
 * walk of its owner to the top, whose planner puts the blocks under its feet. It comes down the same way: with nothing
 * left to do up there the body digs out what it stands on, block by block, and has every one back.
 */
final class Pillars {
    private Pillars() {}

    /**
     * What the body can spend on a pillar and take back again: of each foothold item, how many it holds that neither the
     * house nor the crafting needs. A block its tools do not harvest would be lost, so it does not count.
     */
    static Map<String, Integer> spare(Crew crew, Inventory inv) {
        Map<String, Integer> out = new LinkedHashMap<>();
        for (String item : Supplies.FOOTHOLD_ITEMS) {
            int n = inv.count(item) - needed(crew, item);
            if (n > 0 && takenBack(crew, inv, item)) out.put(item, n);
        }
        return out;
    }

    private static int needed(Crew crew, String item) {
        return crew.whole().unbuilt().getOrDefault(item, 0) + crew.craftingReserve().getOrDefault(item, 0);
    }

    private static boolean takenBack(Crew crew, Inventory inv, String item) {
        return crew.reach().harvests(item, inv.counts().keySet());
    }

    static int total(Map<String, Integer> items) {
        return items.values().stream().mapToInt(Integer::intValue).sum();
    }

    /** The item to build {@code n} blocks of pillar of: what the body holds most to spare of, else one the chests hold enough of; null when neither does. */
    private static String material(Crew crew, Inventory inv, int n) {
        Map<String, Integer> spare = spare(crew, inv);
        if (total(spare) >= n) return spare.entrySet().stream().max(Map.Entry.comparingByValue()).orElseThrow().getKey();
        Map<String, Integer> stored = crew.ledger().stored();
        for (String item : Supplies.FOOTHOLD_ITEMS) {
            // of what the house is made of the chests' stock is counted out to the bodies already
            if (needed(crew, item) == 0 && takenBack(crew, inv, item) && spare.getOrDefault(item, 0) + stored.getOrDefault(item, 0) >= n) return item;
        }
        return null;
    }

    /** True when a pillar to do {@code target} from was registered for {@code self}, which can do it with what it carries. */
    static boolean plan(Crew crew, String self, Cell feet, BuildTask target, Inventory inv, long tick) {
        if (!LocalOrder.affordable(target, inv) || crew.scaffolding.triedOften(target.cell())) return false;
        List<Cell> cells = Scaffolder.solid(crew, target, feet, tick);
        String item = cells.isEmpty() ? null : material(crew, inv, cells.size());
        if (item == null) return false;
        ScaffoldPlans.Kind kind = target.kind() != BuildTask.Kind.BREAK ? ScaffoldPlans.Kind.REACH
            : crew.board.scaffolds().containsKey(target.cell()) ? ScaffoldPlans.Kind.DOWN : ScaffoldPlans.Kind.CLEAR;
        return Scaffolder.register(crew,
            new ScaffoldPlans.Plan(self, target.cell(), cells, kind, item, target.kind() == BuildTask.Kind.FILL), tick);
    }

    /** The walk up the body's own pillar, or null when it has none to go up. */
    static Scout.Walk climb(Crew crew, String self, Cell feet) {
        ScaffoldPlans.Plan p = crew.scaffolding.of(self);
        if (p == null || !p.solid()) return null;
        return new Scout.Walk(Zones.zoneOf(crew.board.template(), p.target()),
            new WorkReach.Spot(p.top(), Scout.flat(feet, p.top()) + p.cells().size(), List.of()), List.of());
    }

    /** The body's walk to {@code stand} is the one up its pillar. */
    static ScaffoldPlans.Plan climbed(Crew crew, String self, Cell stand) {
        ScaffoldPlans.Plan p = crew.scaffolding.of(self);
        return p != null && p.solid() && p.top().equals(stand) ? p : null;
    }

    /** The rules of the walk up: nothing is placed on the way but what a pillar is made of. */
    static WalkRules rules(Crew crew, Inventory inv, WalkRules rules) {
        Map<String, Integer> kept = new LinkedHashMap<>(rules.reserved());
        Map<String, Integer> spare = spare(crew, inv);
        inv.counts().forEach((item, n) -> kept.put(item, n - spare.getOrDefault(item, 0)));
        return rules.withReserved(kept);
    }

    /** The walk up ended: the pillar serves its target from now on, or nobody gets up it and another is tried. */
    static void settle(Crew crew, ScaffoldPlans.Plan p, boolean up, long tick) {
        for (Cell c : p.cells()) crew.claims().release(ClaimKey.cell(c), p.owner());
        crew.scaffolding.climbed(p, up);
        if (up) crew.deferrals.release(p.target());
        else crew.deferrals.noStance(p.target(), tick);
    }

    /**
     * The solid block of the job's own the body stands on, high up with no way off, to dig out from under itself; null
     * when it stands on none, cannot take it, or would fall further than a step down.
     */
    static BuildTask down(Crew crew, Body body, long tick) {
        Cell under = body.pose().cell().offset(0, -1, 0);
        if (!crew.board.scaffolds().containsKey(under) || crew.guarded().contains(under)) return null;
        String state = crew.board.world().state(under);
        if (state == null || States.isScaffolding(state) || !States.isSolid(state, crew.board.facts())) return null;
        String below = crew.board.world().state(under.offset(0, -1, 0));
        if (below == null || !States.isSolid(below, crew.board.facts())) return null;
        if (crew.scaffoldBusy(under, body.id()) || crew.claims().heldByOther(ClaimKey.cell(under), body.id(), tick)) return null;
        BuildTask dig = Openings.breaking(under);
        return crew.reach().check(body.pose(), dig) == null ? dig : null;
    }
}
