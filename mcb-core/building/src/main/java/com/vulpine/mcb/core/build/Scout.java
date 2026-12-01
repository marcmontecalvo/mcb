package com.vulpine.mcb.core.build;

import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.body.Inventory;
import com.vulpine.mcb.core.build.rules.Verdict;
import com.vulpine.mcb.core.build.rules.Zone;
import com.vulpine.mcb.core.build.rules.Zones;
import com.vulpine.mcb.core.job.ClaimKey;
import com.vulpine.mcb.core.supply.SupplyLedger;
import com.vulpine.mcb.core.supply.SupplyRules;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * What a worker does when nothing is doable from where it stands: walk to the spot that reaches the
 * most ready work of its zone, or fetch a load for that zone, or go and help in another zone. Zones
 * keep bodies apart (three uncoordinated bots doubled unfinished routes and planning time, and one of
 * them never worked: sim_calibration.md section C), so a worker holds its zone and prefers zones nobody
 * holds; it still helps in a held zone when it has nothing else, because claims on cells and standing
 * spots already keep two bodies off one cell.
 */
final class Scout {
    /** A ready task is worth this many blocks of walking (the reach unit's spot rank: walk - 3 * covers). */
    static final double COVER_VALUE = 3.0;
    /** A cell above the layer counts half: it only rides along with the layer's cells. */
    static final double ABOVE_LAYER_VALUE = 0.5;
    /** A cell the spot reaches beyond this body's part: it saves a later walk when the part is done. */
    static final double SPARE_VALUE = 0.5;
    /** Standing in a cell still to be placed means moving again before it can go in. */
    static final double PENDING_STAND = 6.0;
    /** Walking into a zone another body holds costs as much as this many blocks. */
    static final double HELD_ZONE = 40.0;
    /** A zone with nothing ready now is less attractive than one with ready work this far away. */
    static final double NOTHING_READY = 20.0;
    /** Spot searches per decision: each floods the walkable area. */
    static final int SEARCHES = 3;
    /** The smallest part of a layer a body walks for: fewer cells are not worth a walk of their own. */
    static final int MIN_PART = 4;

    /** What to do next. */
    sealed interface Move permits Walk, Load, Idle, Planned {}

    record Walk(Zone zone, WorkReach.Spot spot, List<BuildTask> covers) implements Move {}

    record Load(Zone zone, Map<String, Integer> want) implements Move {}

    /** A scaffold plan was just made: the pool has its cells now, decide again. */
    record Planned() implements Move {}

    /** Nothing to do now; {@code why} is shown as the worker's task in the snapshot. */
    record Idle(String why) implements Move {}

    private Scout() {}

    /**
     * @param own       the zone the worker holds, or null
     * @param mayFetch  false while a fetch that brought nothing is backing off
     */
    static Move next(Crew crew, Crew.Work work, List<BuildTask> open, String self, Cell feet, Inventory inv, Zone own,
                     boolean mayFetch, long tick) {
        Map<Zone, List<BuildTask>> ready = new HashMap<>();
        for (BuildTask t : open) ready.computeIfAbsent(crew.zoneOf(t), z -> new ArrayList<>()).add(t);
        Set<Zone> zones = new LinkedHashSet<>(work.zones().keySet());
        zones.addAll(ready.keySet());
        List<Zone> ranked = new ArrayList<>(zones);
        Map<Zone, Double> score = new HashMap<>();
        for (Zone z : ranked) score.put(z, zoneScore(crew, work, ready.get(z), z, self, feet, own, tick));
        ranked.sort(Comparator.<Zone>comparingDouble(score::get).thenComparingInt(Zone::x).thenComparingInt(Zone::z));

        // A body takes on its part of the layer, not all it can reach: a spot's cover is claimed, and one
        // body holding a whole hut's layer left the other two waiting at the chest.
        // (riders count too: one body's cover held the last eight cells of a hut and the others waited)
        int members = Math.max(1, crew.members().size());
        int part = Math.max(MIN_PART, (open.size() + members - 1) / members);
        int searches = 0;
        if (mayFetch) {
            Load stock = planLoad(crew, self, inv, tick);
            if (stock != null) return stock;
        }
        for (Zone z : ranked) {
            List<BuildTask> here = ready.getOrDefault(z, List.of());
            List<BuildTask> mine = new ArrayList<>();
            for (BuildTask t : here) if (LocalOrder.affordable(t, inv)) mine.add(t);
            boolean layer = mine.stream().anyMatch(t -> !t.reachOnly());
            if (layer && searches < SEARCHES) {
                searches++;
                Walk w = spot(crew, work, mine, z, self, feet, part, tick);
                if (w != null) return w;
            }
            // Helpers load for a zone someone holds too: the ledger's share keeps them from carrying
            // what the holder carries (a one-zone hut left two of three bodies idle all build).
            if (mayFetch && !here.isEmpty()) {
                Map<String, Integer> want = load(crew, work.zones().get(z), self, inv, tick);
                if (want != null) return new Load(z, want);
            }
        }
        // Nothing ready anywhere for this body. Before the first chest was opened every cell reads short,
        // and a zone may wait on others: load for what a zone has left, so the body is stocked when it opens.
        if (mayFetch) {
            for (Zone z : ranked) {
                Map<String, Integer> want = load(crew, work.zones().get(z), self, inv, tick);
                if (want != null) return new Load(z, want);
            }
        }
        if (mayFetch) {
            Load ahead = prefetch(crew, ranked, self, inv, tick);
            if (ahead != null) return ahead;
        }
        Move tower = scaffold(crew, self, feet, inv, tick);
        if (tower != null) return tower;
        String why = open.isEmpty() && work.zones().isEmpty() ? "nothing_ready" : !mayFetch ? "fetch_backoff"
            : open.isEmpty() ? "waiting" : "no_spot_or_load";
        return new Idle(why);
    }

    private static double zoneScore(Crew crew, Crew.Work work, List<BuildTask> ready, Zone z, String self, Cell feet,
                                    Zone own, long tick) {
        double best = Double.MAX_VALUE;
        if (ready != null) for (BuildTask t : ready) best = Math.min(best, flat(feet, t.cell()));
        Crew.ZoneLeft left = work.zones().get(z);
        if (best == Double.MAX_VALUE && left != null) for (Cell c : left.cells()) best = Math.min(best, flat(feet, c));
        double s = best;
        if (ready == null || ready.isEmpty()) s += NOTHING_READY;
        if (z.equals(own)) s -= 1000; // finish the wing before walking to the next
        else if (heldByOther(crew, z, self, tick)) s += HELD_ZONE;
        return s;
    }

    private static double flat(Cell a, Cell b) {
        double dx = a.x() - b.x(), dz = a.z() - b.z();
        return Math.sqrt(dx * dx + dz * dz);
    }

    /**
     * A cell a walking body means to do from its spot. Softer than the edit claim on the cell: no
     * other body walks for it, but one that can do it from where it stands now takes it (a body 60
     * ticks out held four wall cells while a body beside them, carrying planks, waited).
     */
    static ClaimKey cover(Cell c) {
        return new ClaimKey("cover", c.text());
    }

    /**
     * Another body's cover claim holds the cell, unless that body is much farther from it than this
     * stand is: its walk would lose the cell to the nearer body anyway (at the tail of a hut one body
     * walked 60 ticks for a cell a body inside, holding the item, could have placed).
     */
    private static boolean coverHeld(Crew crew, Cell c, String self, WorkReach.Spot s, long tick) {
        Optional<String> owner = crew.claims().owner(cover(c), tick);
        if (owner.isEmpty() || owner.get().equals(self)) return false;
        Body other = crew.members().get(owner.get());
        Crew.Walking theirs = crew.walking(owner.get());
        if (other == null || theirs == null) return true; // not walking yet: it is about to do them
        // what is left of its walk: the cost it set out with, in proportion to the way it has gone
        double whole = Math.max(1.0, flat(theirs.from(), theirs.stand()));
        double left = theirs.cost() * Math.min(1.0, flat(other.pose().cell(), theirs.stand()) / whole);
        return left <= s.walk();
    }

    static boolean heldByOther(Crew crew, Zone z, String self, long tick) {
        return crew.claims().heldByOther(ClaimKey.zone(z.text()), self, tick);
    }

    /**
     * The best standing spot for {@code tasks} of zone {@code z}, or null. With a complete search, a
     * task of the layer that no spot reaches is set aside as {@code no_stance} (see {@link #unreached}).
     */
    static Walk spot(Crew crew, Crew.Work work, List<BuildTask> tasks, Zone z, String self, Cell feet, int part,
                     long tick) {
        WorkReach.Spots found = crew.reach().spots(feet, tasks, crew.taken(self, tick));
        Set<Cell> reached = new HashSet<>();
        WorkReach.Spot best = null;
        List<BuildTask> bestCovers = List.of();
        double bestScore = 0;
        for (WorkReach.Spot s : found.spots()) {
            for (BuildTask t : s.covers()) reached.add(t.cell());
            if (s.stand().equals(feet)) continue; // nothing here was doable, or the worker would not ask
            List<BuildTask> usable = new ArrayList<>();
            for (BuildTask t : s.covers()) {
                if (crew.deferrals.avoided(t.cell(), s.stand(), tick)) continue;
                if (crew.claims().heldByOther(ClaimKey.cell(t.cell()), self, tick)) continue;
                if (coverHeld(crew, t.cell(), self, s, tick)) continue;
                if (!LocalOrder.standOk(crew, work, t, s.stand(), feet)) continue;
                usable.add(t);
            }
            // the layer's nearest cells first, up to this body's part; above-layer cells ride along
            Cell at = s.stand();
            usable.sort(Comparator.comparing(BuildTask::reachOnly)
                .thenComparingDouble(t -> t.cell().distanceSquared(at)).thenComparing(BuildTask::cell));
            List<BuildTask> covers = new ArrayList<>();
            double value = 0;
            boolean layer = false;
            for (BuildTask t : usable) {
                if (covers.size() >= part) break;
                covers.add(t);
                value += t.reachOnly() ? ABOVE_LAYER_VALUE : 1.0;
                layer |= !t.reachOnly();
            }
            if (!layer) continue; // a spot for above-layer cells alone would build the layers out of order
            double score = COVER_VALUE * value + SPARE_VALUE * (usable.size() - covers.size()) - s.walk() - (pendingAt(crew, s.stand()) ? PENDING_STAND : 0);
            if (best == null || score > bestScore || (score == bestScore && better(s, best))) {
                best = s;
                bestScore = score;
                bestCovers = covers;
            }
        }
        if (found.complete()) unreached(crew, tasks, reached, feet, tick, self);
        return best == null ? null : new Walk(z, best, bestCovers);
    }

    private static boolean better(WorkReach.Spot a, WorkReach.Spot b) {
        if (a.walk() != b.walk()) return a.walk() < b.walk();
        return a.stand().compareTo(b.stand()) < 0;
    }

    /**
     * Cells of the layer that no standing spot reaches are set aside {@code no_stance} while the rest of
     * the build goes on: the deferral clears when a block near them changes, which is how a new floor
     * makes them reachable, and it opens the layer above them in the plan. A cell a standing plan's
     * scaffold will serve waits undeferred. A plan's own cell that no one reaches ends that plan: it is
     * the scaffold that cannot be placed. Towers come only when everything else is done
     * ({@link #scaffold}).
     */
    static void unreached(Crew crew, List<BuildTask> tasks, Set<Cell> reached, Cell feet, long tick, String self) {
        for (BuildTask t : tasks) {
            if (t.reachOnly() || reached.contains(t.cell())) continue;
            ScaffoldPlans.Plan own = crew.scaffolding.failedAt(t.cell());
            if (own != null) crew.deferrals.noStance(own.target(), tick);
            if (own != null || !crew.scaffolding.served(t.cell())) setAside(crew, t, feet, tick, self);
        }
    }

    /**
     * Sets the cell aside {@code no_stance}. The first time (not on every look that finds it still
     * unreached) the reach unit says why no stand works, and the reasons go into the deferral and a
     * {@code job_no_stance} event: "unstandable" everywhere means no floor, "out_of_reach" a cell too
     * high or far, "no_support_face" nothing to place against.
     */
    private static void setAside(Crew crew, BuildTask t, Cell feet, long tick, String self) {
        Cell c = t.cell();
        if (crew.deferrals.stanceless(c, tick)) {
            crew.deferrals.noStance(c, tick);
            return;
        }
        Map<String, Integer> why = crew.reach().refusals(feet, t, crew.taken(self, tick));
        crew.deferrals.noStance(c, tick, why);
        crew.ctx.hub().emit(crew.jobId, "job_no_stance", Map.of("cell", c.text(), "refusals", why));
    }

    /**
     * Nothing is doable and the only thing set aside is cells no stance reaches: scaffolding puts a
     * stance there. The nearest such cell that no plan serves gets a bridge or a tower (Python's
     * {@code _tower}, which also ran only when every other action was gone), so a body never builds
     * scaffolding for a cell that the next floor would have made reachable anyway.
     */
    static Move scaffold(Crew crew, String self, Cell feet, Inventory inv, long tick) {
        if (crew.scaffolding.of(self) != null || !crew.deferrals.onlyStanceless(tick)) return null;
        List<BuildTask> lost = crew.stanceless(tick);
        lost.sort(Comparator.comparingDouble((BuildTask t) -> flat(feet, t.cell())).thenComparing(BuildTask::cell));
        for (BuildTask t : lost) {
            if (crew.scaffolding.served(t.cell()) || crew.scaffolding.towered(t.cell())) continue;
            if (Scaffolder.plan(crew, self, t, inv, tick)) return new Planned();
        }
        return null;
    }

    /**
     * A body with nothing to do fetches what the job still needs and no body carries yet, even when
     * that belongs to a later phase: the details' items were fetched only after the last structure cell,
     * so a hut's lantern waited a whole chest round trip (56 ticks) behind its last log while two bodies
     * stood idle. Items others already carry are never asked for (the ledger's share caps it too).
     */
    static Load prefetch(Crew crew, List<Zone> ranked, String self, Inventory inv, long tick) {
        if (ranked.isEmpty()) return null;
        SupplyLedger ledger = crew.ledger();
        Map<String, Integer> want = new LinkedHashMap<>(inv.counts());
        ledger.need().forEach((item, n) -> {
            int carried = 0;
            for (String id : crew.members().keySet()) carried += ledger.carried(id).count(item);
            if (n > carried) want.merge(item, n - carried, Integer::sum);
        });
        Map<String, Integer> take = ledger.share(self, want, tick);
        Map<String, Integer> missing = new LinkedHashMap<>();
        take.forEach((item, n) -> {
            if (n > inv.count(item)) missing.put(item, n - inv.count(item));
        });
        if (missing.isEmpty()) return null;
        if (ledger.containers().stream().allMatch(SupplyLedger.Container::known)) {
            ledger.cannotGet(self, missing, tick).forEach((item, n) -> missing.computeIfPresent(item, (k, m) -> m > n ? m - n : null));
            if (missing.isEmpty()) return null;
        }
        return new Load(ranked.get(0), take);
    }

    /**
     * A body whose plan needs more scaffolding than it holds goes for it first: a tower of six blocks
     * with three in hand would stop half way. Null when it holds enough or has no plan; a plan the job
     * cannot supply is given up and its target set aside.
     */
    static Load planLoad(Crew crew, String self, Inventory inv, long tick) {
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
        boolean allSeen = ledger.containers().stream().allMatch(SupplyLedger.Container::known);
        if (allSeen && stored.getOrDefault(ScaffoldPlans.ITEM, 0) + held < need) {
            crew.scaffolding.drop(self);
            crew.deferrals.noStance(p.target(), tick);
            return null;
        }
        if (missing <= 0) return null;
        return new Load(Zones.zoneOf(crew.board.template(), p.target()), want);
    }

    private static boolean pendingAt(Crew crew, Cell stand) {
        return crew.board.verdict(stand) == Verdict.PLACE || crew.board.verdict(stand.offset(0, 1, 0)) == Verdict.PLACE;
    }

    /**
     * A load for zone {@code left}: everything its cells still cost (structure items only while its
     * structure is left), as totals to carry, capped by the job's need so bodies together never carry
     * more than the build uses. Null when the worker carries it all or the job cannot get the rest.
     * A chest round trip costs about 400 ticks in structure (sim_calibration.md section 5), so the load
     * is the whole zone, not the next few cells.
     */
    static Map<String, Integer> load(Crew crew, Crew.ZoneLeft left, String self, Inventory inv, long tick) {
        if (left == null || left.cost().isEmpty()) return null;
        SupplyLedger ledger = crew.ledger();
        // No body carries more than its part of what the whole job still needs: with fewer zones than
        // bodies the first body to load would otherwise take a zone's whole cost and leave the rest idle.
        // A part is never less than one cell takes: two bodies with one slab each could not lay the
        // double slab both waited for.
        int members = Math.max(1, crew.members().size());
        Map<String, Integer> need = ledger.need();
        Map<String, Integer> part = new LinkedHashMap<>();
        left.cost().forEach((item, n) -> {
            int fair = Math.max((need.getOrDefault(item, n) + members - 1) / members, left.unit().getOrDefault(item, 1));
            part.put(item, Math.min(n, Math.max(fair, inv.count(item))));
        });
        Map<String, Integer> want = ledger.share(self, part, tick);
        Map<String, Integer> missing = new LinkedHashMap<>();
        want.forEach((item, n) -> {
            if (n > inv.count(item)) missing.put(item, n - inv.count(item));
        });
        if (missing.isEmpty()) return null;
        // an unopened chest may hold anything: only a ledger that has seen every chest can say no
        boolean allSeen = ledger.containers().stream().allMatch(SupplyLedger.Container::known);
        if (allSeen) {
            Map<String, Integer> cannot = ledger.cannotGet(self, missing, tick);
            cannot.forEach((item, n) -> missing.computeIfPresent(item, (k, m) -> m > n ? m - n : null));
            if (missing.isEmpty()) return null;
        }
        return want;
    }
}
