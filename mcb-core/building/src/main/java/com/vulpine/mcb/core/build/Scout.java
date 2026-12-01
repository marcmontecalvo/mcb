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
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;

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
    static final String COVER = "cover";
    /** The smallest part of a layer a body walks for: fewer cells are not worth a walk of their own. */
    static final int MIN_PART = 4;

    /** What to do next. */
    sealed interface Move permits Walk, Edit, Load, Store, Survey, Idle, Planned {}

    record Walk(Zone zone, WorkReach.Spot spot, List<BuildTask> covers) implements Move {}

    record Edit(BuildTask task) implements Move {}

    record Load(Zone zone, Map<String, Integer> want) implements Move {}

    record Store(Map<String, Integer> give) implements Move {}

    record Survey(Cell chest) implements Move {}

    /** A scaffold plan was just made: the pool has its cells now, decide again. */
    record Planned() implements Move {}

    /** Nothing to do now; {@code why} is shown as the worker's task in the snapshot. */
    record Idle(String why) implements Move {}

    private Scout() {}

    /**
     * @param own       the zone the worker holds, or null
     * @param assignment the cells and material loads reserved for each body
     * @param local     the best of some tasks doable from where the body stands, or null
     */
    static Move next(Crew crew, Crew.Work work, List<BuildTask> open, Body body, Zone own,
                     Assignment assignment, Function<List<BuildTask>, BuildTask> local, long tick) {
        String self = body.id();
        Cell feet = body.pose().cell();
        Inventory inv = body.inventory();
        Egress egress = new Egress(crew);
        Walk clear = vacate(crew, work, egress, self, feet, tick);
        if (clear != null) return clear;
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
        Search look = new Search(crew, egress, self, feet, part, tick);
        if (look.marooned && leavePlan(work, look)) return new Planned();
        if (!look.marooned && !crew.supplies.waitsForChest(self, tick)) {
            Load stock = planLoad(crew, self, inv, tick);
            if (stock != null && crew.supplies.canAsk(self, stock.want())) return stock;
        }
        Map<String, Integer> give = look.marooned ? Map.of() : crew.supplies.gift(body, assignment, false);
        if (!give.isEmpty()) return new Store(give);
        for (Zone z : ranked) {
            List<BuildTask> mine = ready.getOrDefault(z, List.of()).stream()
                .filter(t -> LocalOrder.affordable(t, inv) && crew.supplies.mine(assignment, t, self)).toList();
            if (searches < SEARCHES && mine.stream().anyMatch(t -> !t.reachOnly())) {
                searches++;
                Walk w = spot(work, mine, z, look);
                if (w != null) return w;
            }
        }
        Zone loadZone = ranked.isEmpty() ? Zones.zoneOf(crew.board.template(), feet) : ranked.getFirst();
        Map<String, Integer> want = crew.supplies.load(body, assignment, false, tick);
        if (!want.isEmpty()) return new Load(loadZone, want);
        if (crew.siteHasFills() && work.wants().isEmpty()) {
            Cell chest = crew.supplies.surveyChest(self, feet, tick);
            if (chest != null) return new Survey(chest);
        }
        for (Zone z : ranked) {
            List<BuildTask> spare = ready.getOrDefault(z, List.of()).stream()
                .filter(t -> LocalOrder.affordable(t, inv) && crew.supplies.canHelp(assignment, t, self)).toList();
            if (spare.stream().noneMatch(t -> !t.reachOnly())) continue;
            Walk w = spot(work, spare, z, look);
            if (w != null) return w;
        }
        for (Zone z : ranked) {
            List<BuildTask> trade = ready.getOrDefault(z, List.of()).stream()
                .filter(t -> LocalOrder.affordable(t, inv) && crew.supplies.canTrade(assignment, t, body)).toList();
            BuildTask here = local.apply(trade);
            if (here != null) return new Edit(here);
            if (trade.stream().noneMatch(t -> !t.reachOnly())) continue;
            Walk w = spot(work, trade, z, look);
            if (w != null) return w;
        }
        Move entry = enter(look, inv);
        if (entry != null) return entry;
        Move tower = scaffold(look, inv);
        if (tower != null) return tower;
        give = crew.supplies.gift(body, assignment, true);
        if (!give.isEmpty()) return new Store(give);
        want = crew.supplies.load(body, assignment, true, tick);
        if (!want.isEmpty()) return new Load(loadZone, want);
        if (crew.supplies.lookAgain(self, assignment, tick)) return new Planned();
        String why = open.stream().anyMatch(t -> !t.cost().isEmpty() && crew.bodyIn(t.cell(), null)) ? "waiting_for_body"
            : !assignment.unpaid(self).isEmpty() ? "waiting_for_stock"
            : open.isEmpty() ? "nothing_ready" : "no_stand_or_items";
        return new Idle(why);
    }

    private static Walk vacate(Crew crew, Crew.Work work, Egress egress, String self, Cell feet, long tick) {
        if (!placementAt(crew, work, feet) && !placementAt(crew, work, feet.offset(0, 1, 0))) return null;
        Predicate<Cell> free = c -> !placementAt(crew, work, c) && !placementAt(crew, work, c.offset(0, 1, 0));
        Set<Cell> taken = crew.taken(self, tick);
        List<Cell> route = crew.phase() == Phase.SITE ? null
            : crew.reach().wayOut(feet, taken, c -> free.test(c) && egress.out(c)); // not into a place it could not leave
        if (route == null) route = crew.reach().wayOut(feet, taken, free);
        if (route == null || route.size() < 2) return null;
        Cell stand = route.getLast();
        return new Walk(Zones.zoneOf(crew.board.template(), stand), new WorkReach.Spot(stand, route.size() - 1, List.of()), List.of());
    }

    private static boolean placementAt(Crew crew, Crew.Work work, Cell c) {
        if (crew.fillAt(c)) return true;
        return work.poolCells().contains(c) && work.pool().tasks().stream()
            .anyMatch(t -> t.cell().equals(c) && (t.kind() == BuildTask.Kind.PLACE || t.kind() == BuildTask.Kind.SCAFFOLD));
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
        return new ClaimKey(COVER, c.text());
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

    /** One body's decision: what every spot search of it has in common, and what it came across. */
    private static final class Search {
        final Crew crew;
        final String self;
        final Cell feet;
        final int part;
        final long tick;
        final Egress egress;
        /** The body stands where it cannot walk out of: what it does not reach says nothing about the others. */
        final boolean marooned;
        /** The best walk found to a stand it could not walk out of again. */
        Walk trap;
        double trapScore;

        Search(Crew crew, Egress egress, String self, Cell feet, int part, long tick) {
            this.crew = crew;
            this.self = self;
            this.feet = feet;
            this.part = part;
            this.tick = tick;
            this.egress = egress;
            marooned = crew.phase() != Phase.SITE && !egress.out(feet);
        }

        /** Some stand it can walk to, or may be able to, reaches the task. */
        boolean reaches(BuildTask t) {
            WorkReach.Spots found = crew.reach().spots(feet, List.of(t), Set.of());
            return !found.complete() || found.spots().stream().anyMatch(s -> !s.covers().isEmpty());
        }

        /** The body can leave the stand again (or is already somewhere it cannot leave, and may as well work there). */
        boolean leaves(Cell stand) {
            return marooned || crew.phase() == Phase.SITE || egress.out(stand);
        }
    }

    private record Ranked(Walk walk, double score) {}

    /**
     * The best standing spot for {@code tasks} of zone {@code z} that the body can leave again, or null.
     * With a complete search, a task of the layer that no spot reaches is set aside as {@code no_stance}
     * (see {@link #unreached}).
     */
    private static Walk spot(Crew.Work work, List<BuildTask> tasks, Zone z, Search look) {
        Crew crew = look.crew;
        String self = look.self;
        Cell feet = look.feet;
        long tick = look.tick;
        WorkReach.Spots found = crew.reach().spots(feet, tasks, crew.taken(self, tick));
        Set<Cell> reached = new HashSet<>();
        List<Ranked> ranked = new ArrayList<>();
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
                if (covers.size() >= look.part) break;
                covers.add(t);
                value += t.reachOnly() ? ABOVE_LAYER_VALUE : 1.0;
                layer |= !t.reachOnly();
            }
            if (!layer) continue; // a spot for above-layer cells alone would build the layers out of order
            double score = COVER_VALUE * value + SPARE_VALUE * (usable.size() - covers.size()) - s.walk() - (pendingAt(crew, s.stand()) ? PENDING_STAND : 0);
            ranked.add(new Ranked(new Walk(z, s, covers), score));
        }
        ranked.sort(Comparator.comparingDouble((Ranked r) -> -r.score()).thenComparingDouble(r -> r.walk().spot().walk())
            .thenComparing(r -> r.walk().spot().stand()));
        Walk best = null;
        for (Ranked r : ranked) {
            if (look.leaves(r.walk().spot().stand())) {
                best = r.walk();
                break;
            }
            if (look.trap == null || r.score() > look.trapScore) {
                look.trap = r.walk();
                look.trapScore = r.score();
            }
        }
        if (found.complete() && !look.marooned) {
            List<BuildTask> missing = tasks.stream().filter(t -> !t.reachOnly() && !reached.contains(t.cell())).toList();
            if (!missing.isEmpty() && !crew.taken(self, tick).isEmpty()) {
                // A stand occupied by a worker is a scheduling conflict, not a reason to defer the cell for everyone.
                WorkReach.Spots clear = crew.reach().spots(feet, missing, Set.of());
                if (!clear.complete()) return best;
                for (WorkReach.Spot stand : clear.spots()) for (BuildTask t : stand.covers()) reached.add(t.cell());
            }
            unreached(crew, tasks, reached, feet, tick, self);
        }
        return best;
    }

    /**
     * Cells only stands without a way out reach: the body goes in with the scaffolding that gets it out
     * again. When no scaffolding would, or there is none to be had, the cells are set aside like any
     * other no stance reaches, and get a tower from outside.
     */
    private static Move enter(Search look, Inventory inv) {
        if (look.trap == null) return null;
        Crew crew = look.crew;
        int need = look.egress.climb(look.trap.spot().stand()).size();
        if (need > 0 && inv.count(ScaffoldPlans.ITEM) >= need) return look.trap;
        if (need > 0 && Scaffolder.obtainable(crew, inv, need)) {
            Map<String, Integer> want = Map.of(ScaffoldPlans.ITEM, need);
            return crew.supplies.waitsForChest(look.self, look.tick) || !crew.supplies.canAsk(look.self, want) ? null
                : new Load(look.trap.zone(), want);
        }
        unreached(crew, look.trap.covers(), Set.of(), look.feet, look.tick, look.self);
        return new Planned();
    }

    /**
     * A marooned body holds a plan whose next cell it cannot reach: it lets go of it, so that a body which can
     * (or this one, once it is out) makes the plan anew. Held, it kept every other body from the cells it serves.
     */
    private static boolean leavePlan(Crew.Work work, Search look) {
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
    private static Move scaffold(Search look, Inventory inv) {
        Crew crew = look.crew;
        String self = look.self;
        Cell feet = look.feet;
        long tick = look.tick;
        if (crew.phase() == Phase.SITE || crew.scaffolding.of(self) != null) return null;
        List<BuildTask> lost = crew.stanceless(tick);
        lost.sort(Comparator.comparingDouble((BuildTask t) -> flat(feet, t.cell())).thenComparing(BuildTask::cell));
        for (BuildTask t : lost) {
            if (crew.scaffolding.served(t.cell()) || crew.scaffolding.settled(t.cell(), self)) continue;
            // a body shut in puts up only what it can begin from in there
            if (Scaffolder.plan(crew, self, t, inv, c -> !look.marooned || look.reaches(ScaffoldPlans.task(crew, t.cell(), c)), tick)) return new Planned();
        }
        return null;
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
        int total = Math.max(need, held + SupplyRules.scaffoldTopup(inv, stored).getOrDefault(ScaffoldPlans.ITEM, 0));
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

}
