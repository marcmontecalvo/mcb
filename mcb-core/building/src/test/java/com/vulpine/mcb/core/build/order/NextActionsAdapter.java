package com.vulpine.mcb.core.build.order;

import com.vulpine.mcb.core.build.BuildBoard;
import com.vulpine.mcb.core.build.rules.Zone;
import com.vulpine.mcb.core.build.rules.Zones;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Rebuilds Python's {@code next_actions(..., order="zones")} for ONE bot from a {@link Plan}: what is
 * single-bot shaped lives here, not in the rules. That is the breaks-first batch, the in-reach test on
 * {@code near}, the body-distance sort terms, the active-zone choice from focus/near, the {@code limit},
 * the running {@code left} inventory budget, the fetch_first starved rule, and adding a proposed scaffold
 * to the caller's set.
 */
final class NextActionsAdapter {
    private static final double REACH2 = Zones.WORK_REACH * Zones.WORK_REACH;
    private static final String DIRT = "minecraft:dirt";

    private NextActionsAdapter() {}

    /** One call. {@code scaffolds} is the caller's set and gains a proposed scaffold, like Python's. */
    static List<Act> nextActions(BuildBoard board, PlaceRules rules, Map<String, Integer> inventory, int limit,
                                 Set<Cell> scaffolds, Set<Cell> skipped, Cell near, Cell focus, boolean fetchFirst) {
        Plan plan = rules.plan(Stock.of(inventory), skipped, scaffolds);
        return fromPlan(board, plan, inventory, limit, scaffolds, near, focus, fetchFirst);
    }

    static List<Act> fromPlan(BuildBoard board, Plan plan, Map<String, Integer> inventory, int limit,
                              Set<Cell> scaffolds, Cell near, Cell focus, boolean fetchFirst) {
        Body body = new Body(near);
        List<BreakCell> breaks = new ArrayList<>(plan.breaks());
        breaks.sort(Comparator.comparing((BreakCell b) -> b.canopyLeaf())
            .thenComparingInt(b -> b.cell().y()).thenComparingLong(b -> body.far(b.cell()))
            .thenComparingInt(b -> b.cell().x()).thenComparingInt(b -> b.cell().z()));
        if (!breaks.isEmpty() && (near == null || breaks.stream().anyMatch(b -> body.inReach(b.cell())))) {
            return breakActs(breaks, limit);
        }
        if (!plan.uses().isEmpty() && breaks.isEmpty()) return uses(plan, body, limit);

        List<PlaceCell> todo = new ArrayList<>(plan.places());
        if (todo.isEmpty()) return List.of();
        if (near != null) {
            todo.sort(Comparator.comparing(PlaceCell::fluid).thenComparingInt(t -> t.cell().y())
                .thenComparing(t -> !t.groundSupported()).thenComparingLong(t -> body.far(t.cell()))
                .thenComparingInt(t -> t.cell().x()).thenComparingInt(t -> t.cell().z()));
        }
        Integer lowest = plan.lowest();
        // ponytail: run 20261110T150634125260Z built walls without the staircase that was still in the chests
        boolean starved = fetchFirst && todo.stream().anyMatch(t -> !t.glazingHeld()
            && (lowest == null || t.cell().y() < lowest) && !t.fluid() && !t.door() && !(plan.structureLeft() && t.detail())
            && !t.deferred() && t.shortOfStock() && t.gate() == null);

        Zone active = null;
        if (near != null && !starved) {
            List<Cell> ready = new ArrayList<>();
            for (PlaceCell t : todo) if (offerable(plan, body, t, inventory)) ready.add(t.cell());
            Set<Zone> zones = new HashSet<>();
            for (Cell p : ready) zones.add(Zones.zoneOf(board.template(), p));
            if (focus != null && zones.contains(Zones.zoneOf(board.template(), focus))) {
                active = Zones.zoneOf(board.template(), focus);
            } else if (zones.contains(Zones.zoneOf(board.template(), near))) {
                active = Zones.zoneOf(board.template(), near);
            } else if (!ready.isEmpty()) {
                Cell best = ready.stream().min(Comparator.comparingLong(body::far).thenComparing(c -> c)).orElseThrow();
                active = Zones.zoneOf(board.template(), best);
            }
        }
        Map<String, Integer> left = new LinkedHashMap<>(inventory);
        List<Act> out = new ArrayList<>();
        for (PlaceCell t : starved ? List.<PlaceCell>of() : todo) {
            if (out.size() >= limit) break;
            if (active != null && !t.zone().equals(active)) continue;
            if (offerable(plan, body, t, left)) {
                t.cost().forEach((i, c) -> left.merge(i, -c, Integer::sum));
                out.add(new Act.Place(t.cell(), t.state(), t.item().item(), t.item().count()));
            }
        }
        if (!breaks.isEmpty()) { // none in reach: place what is in reach here, then walk to the breaks
            out.removeIf(a -> !body.inReach(a.pos()));
            return out.isEmpty() ? breakActs(breaks, limit) : out;
        }
        if (!out.isEmpty()) return out;
        if (!plan.shortfall().isEmpty()) return List.of(new Act.Need(plan.remaining(), false));
        Fallback f = plan.fallback();
        if (f == null) return List.of();
        return switch (f.kind()) {
            case SCAFFOLD -> {
                scaffolds.add(f.cell());
                yield List.of(new Act.Scaffold(f.cell(), f.item()));
            }
            case FILL -> List.of(new Act.Scaffold(f.cell(), f.item()));
            case NEED_FILL -> List.of(new Act.Need(one(DIRT), false));
            case NEED_SCAFFOLD_ITEM -> List.of(new Act.Need(one(DIRT), true));
        };
    }

    /** Python's offerable: the worker-free rules (the status) plus the layer rule and the running budget. */
    private static boolean offerable(Plan plan, Body body, PlaceCell t, Map<String, Integer> held) {
        if (!t.open()) return false;
        Integer low = body.near == null ? plan.lowest() : plan.zoneLowest().get(t.zone());
        if (low != null && t.cell().y() > low && !(body.inReach(t.cell()) && !t.pendingBelow())) return false;
        for (Map.Entry<String, Integer> e : t.cost().entrySet()) {
            if (held.getOrDefault(e.getKey(), 0) < e.getValue()) return false;
        }
        return true;
    }

    private static List<Act> uses(Plan plan, Body body, int limit) {
        List<UseCell> uses = new ArrayList<>(plan.uses());
        uses.sort(Comparator.comparingInt((UseCell u) -> u.cell().y()).thenComparingLong(u -> body.far(u.cell()))
            .thenComparingInt(u -> u.cell().x()).thenComparingInt(u -> u.cell().z()));
        List<Act> acts = new ArrayList<>();
        LinkedHashMap<String, Integer> missing = new LinkedHashMap<>();
        for (UseCell u : uses.subList(0, Math.min(limit, uses.size()))) {
            if (u.missingTool() != null) {
                missing.put(u.missingTool(), 1);
                continue;
            }
            acts.add(new Act.Use(u.cell(), u.item()));
        }
        return acts.isEmpty() ? List.of(new Act.Need(missing, false)) : acts;
    }

    private static List<Act> breakActs(List<BreakCell> breaks, int limit) {
        List<Act> out = new ArrayList<>();
        for (BreakCell b : breaks.subList(0, Math.min(limit, breaks.size()))) out.add(new Act.Break(b.cell()));
        return out;
    }

    private static LinkedHashMap<String, Integer> one(String item) {
        LinkedHashMap<String, Integer> m = new LinkedHashMap<>();
        m.put(item, 1);
        return m;
    }

    /** Where the one bot stands; distances are 0 without a position (Python's template order). */
    private record Body(Cell near) {
        long far(Cell p) {
            return near == null ? 0 : p.distanceSquared(near);
        }

        boolean inReach(Cell p) {
            return near != null && far(p) <= REACH2;
        }
    }
}
