package com.vulpine.mcb.core.build;

import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.Inventory;
import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.build.rules.Verdict;
import com.vulpine.mcb.core.build.rules.Zone;
import com.vulpine.mcb.core.build.rules.Zones;
import com.vulpine.mcb.core.job.ClaimKey;
import com.vulpine.mcb.core.reach.WalkFlood;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.Collection;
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
 * them never worked, in the November 29 baseline runs), so a worker holds its zone and prefers zones nobody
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
    /** The same in the details, where every zone with ready work is looked at (house-large has six). */
    static final int SEARCHES_ACROSS = 8;

    /**
     * A body going through the zones of a large site, a few each decision, from where it stands, until it finds something
     * to do or has been through them all. However long that takes: with a round ended after 100 ticks, a body whose
     * decisions cost more than that began again and again and never came to the last zones.
     */
    static final class Round {
        private final Set<Zone> zones = new HashSet<>(), helped = new HashSet<>(), traded = new HashSet<>();
        /** The walk found to each zone from where the body stands, and what it is worth: it goes on looking from there on its next decision. */
        private final Map<Zone, Found> found = new HashMap<>();
        private Cell from;
        /** So many of the blocks round here ({@link Scout#beside}) were asked for a stand; -1: all of them, and there is none. */
        private int beside;
        /** Where it stood when there was nothing to build for it, as long as it looks through the rest; else null. */
        private Cell spareFrom;

        private void at(Cell feet) {
            if (!feet.equals(from)) over();
            from = feet;
        }

        /** The body does something, or has looked at every zone: the next time it begins with the best zone again. */
        void over() {
            zones.clear();
            found.clear();
            helped.clear();
            traded.clear();
            beside = 0;
        }
    }

    /** A body this near the middle of its cell (blocks) is centred: its box is inside the cell it stands in. */
    static final double CENTRED = 0.15;
    static final String COVER = "cover";
    /** A body's walking speed along a route, blocks a tick (live one-bot baseline, sim calibration.json). */
    static final double WALK_BLOCKS_PER_TICK = 0.21;
    /** Ticks around a break besides the block's mining time (live: measured break ticks minus vanilla mining ticks). */
    static final int BREAK_OVERHEAD = 6;
    /** The smallest part of a layer a body walks for: fewer cells are not worth a walk of their own. */
    static final int MIN_PART = 4;
    /**
     * Blocks across the ground within which an unseen site cell is not walked toward: the server loads every chunk
     * this near a player, so what stays unseen from here never loads (the job ends {@code site_unknown}).
     */
    static final int SURVEY_NEAR = 24;
    /** How much closer each survey walk brings a body (a walk flood reaches about this far and more on open ground). */
    static final int SURVEY_STEP = 16;

    /** What to do next. */
    sealed interface Move permits Walk, Edit, Load, Store, Share, Survey, Idle, Planned, Dig {}

    record Walk(Zone zone, WorkReach.Spot spot, List<BuildTask> covers) implements Move {}

    record Edit(BuildTask task) implements Move {}

    /** {@code from}: what to take out of which box ({@link Tour}); empty: wherever it is. */
    record Load(Zone zone, Map<String, Integer> want, boolean spareOnly, Map<Cell, Map<String, Integer>> from) implements Move {
        Load(Zone zone, Map<String, Integer> want) { this(zone, want, false); }
        Load(Zone zone, Map<String, Integer> want, boolean spareOnly) { this(zone, want, spareOnly, Map.of()); }
        Load(Zone zone, Tour round) { this(zone, round.want(), false, round.from()); }
    }

    record Store(Map<String, Integer> give) implements Move {}

    /** Nothing to place, and a teammate carries more than it can place soon: ask it for part. */
    record Share(Shares.Plan plan) implements Move {}

    record Survey(Cell chest) implements Move {}

    /** A walk through some of its own blocks to where {@code target} can be done from ({@link DigIns}). */
    record Dig(Cell target, Goal goal, WalkRules rules) implements Move {}

    /** A scaffold plan was just made: the pool has its cells now, decide again. */
    record Planned() implements Move {}

    /** Nothing to do now; {@code why} is shown as the worker's task in the snapshot; {@code shareDone} when no own-share ready cell or avoid remains. */
    record Idle(String why, boolean shareDone) implements Move {
        Idle(String why) { this(why, false); }
    }

    private Scout() {}

    /**
     * @param own       the zone the worker holds, or null
     * @param assignment the cells and material loads reserved for each body
     * @param local     the best of some tasks doable from where the body stands, or null
     * @param offCentre the body stands off the middle of its cell, so its own cell is a stand to walk to
     * @param missed    the zones this body has just found no stand in: kept from one decision to the next while it goes through them
     */
    static Move next(Crew crew, Crew.Work work, List<BuildTask> open, Body body, Zone own,
                     Assignment assignment, Function<List<BuildTask>, BuildTask> local, boolean offCentre,
                     Set<Deferrals.Pair> hitAvoids, Round missed, long tick) {
        Cell feet = body.pose().cell();
        if (!feet.equals(missed.spareFrom)) { // once it has found nothing to build it goes on with the rest until it moves
            missed.spareFrom = null;
            Move move = next(crew, work, open, body, own, assignment, local, offCentre, hitAvoids, missed, false, tick);
            // the blocks that are left are in others' hands, or out of its reach: of what is in nobody's way it takes something out meanwhile
            if (!(move instanceof Idle) || !crew.wide() || open.stream().noneMatch(t -> inNobodysWay(crew, t, body.inventory()))) return move;
        }
        Move move = next(crew, work, open, body, own, assignment, local, offCentre, hitAvoids, missed, true, tick);
        missed.spareFrom = move instanceof Planned ? feet : null;
        return move;
    }

    private static Move next(Crew crew, Crew.Work work, List<BuildTask> open, Body body, Zone own,
                             Assignment assignment, Function<List<BuildTask>, BuildTask> local, boolean offCentre,
                             Set<Deferrals.Pair> hitAvoids, Round missed, boolean rest, long tick) {
        String self = body.id();
        Cell feet = body.pose().cell();
        Inventory inv = body.inventory();
        Egress egress = new Egress(crew);
        crew.clearWants(self);
        Walk clear = vacate(crew, work, egress, body, tick);
        if (clear != null) return clear;
        ScaffoldPlans.Plan lift = crew.scaffolding.of(self);
        if (lift != null && lift.kind() == ScaffoldPlans.Kind.LIFT) { // it puts up nothing else until it can go up
            List<BuildTask> next = open.stream().filter(t -> lift.cells().contains(t.cell())).toList();
            if (!next.isEmpty()) open = next;
        }
        Map<Zone, List<BuildTask>> ready = new HashMap<>();
        boolean kept = crew.wide() && egress.shut(feet); // shut in: the other end of the site is no concern of its
        // with fewer blocks left than bodies, those who carry none of them take down what is over: 12,000 scaffolds waited for the tower's last dozen
        List<BuildTask> build = crew.wide() && crew.phase() == Phase.STRUCTURE
            ? open.stream().filter(t -> t.kind() == BuildTask.Kind.PLACE || t.kind() == BuildTask.Kind.USE).toList() : List.of();
        boolean toBuild = !rest && !build.isEmpty() && (build.size() >= crew.members().size() || build.stream().anyMatch(t -> LocalOrder.affordable(t, inv) && nearest(crew, self, feet, t)));
        for (BuildTask t : open) {
            if (kept && !inPocket(feet, t.cell())) continue;
            // what the layer rule holds back is not asked about: a stand would be found that reaches a cell only after it
            if (toBuild && inNobodysWay(crew, t, inv) && Trips.way(feet, t.cell()) > IN_PASSING) continue;
            if (LocalOrder.layerOk(work, t)) ready.computeIfAbsent(crew.zoneOf(t), z -> new ArrayList<>()).add(t);
        }
        Set<Cell> now = new HashSet<>();
        if (crew.wide()) ready.values().forEach(there -> there.forEach(t -> now.add(t.cell())));
        Set<Zone> zones = new LinkedHashSet<>(work.zones().keySet());
        zones.addAll(ready.keySet());
        List<Zone> ranked = new ArrayList<>(zones);
        Map<Zone, Double> score = new HashMap<>();
        // a survival crew's site of several floors: what is worth the way to it, and a level is finished before it is left
        boolean trips = crew.wide() && crew.phase() == Phase.STRUCTURE;
        Map<Zone, List<BuildTask>> worth = trips ? new HashMap<>() : Map.of();
        // what it would fill at a source: no more than there is to pour
        int fills = (int) Math.min(inv.count(BuildTask.BUCKET), !trips ? 0 : open.stream().filter(t -> t.bucket() && !t.scoop()).limit(64).count());
        for (Zone z : ranked) {
            if (trips) {
                // whoever carries a block and is near does it: held to the part each has, bots passed what a teammate was to do for one block 200 steps on
                List<BuildTask> can = ready.getOrDefault(z, List.of()).stream().filter(t -> LocalOrder.affordable(t, inv)).toList();
                worth.put(z, can);
                score.put(z, -Trips.zone(can, feet, heldByOther(crew, z, self, tick), Trips.waiting(can), crew.supplies.front(), fills));
            } else score.put(z, zoneScore(crew, work, ready.get(z), z, self, feet, own, tick));
        }
        ranked.sort(Comparator.<Zone>comparingDouble(score::get).thenComparingInt(Zone::x).thenComparingInt(Zone::z));

        // A body takes on its part of the layer, not all it can reach: a spot's cover is claimed, and one
        // body holding a whole hut's layer left the other two waiting at the chest.
        // (riders count too: one body's cover held the last eight cells of a hut and the others waited)
        int members = Math.max(1, crew.members().size());
        int part = Math.max(MIN_PART, (open.size() + members - 1) / members);
        int searches = 0;
        Search look = new Search(crew, egress, self, feet, part, offCentre, hitAvoids, tick, assignment);
        look.fills = fills;
        if (look.marooned && ScaffoldMoves.leavePlan(work, look)) return new Planned();
        if (!look.marooned && !crew.supplies.waitsForChest(self, tick)) {
            Load stock = ScaffoldMoves.load(crew, self, inv, tick);
            if (stock != null && crew.supplies.canAsk(self, stock.want())) return stock;
            Move footholds = crew.supplies.footholdTrip(body, feet, loadZone(crew, ranked, feet), false, tick);
            if (footholds != null) return footholds;
        }
        // The structure goes up wing by wing, or cells are left behind that cost a walk each. The details have no such
        // order: the best stand of the whole house, so that one shelf is not walked to from the other end of it.
        boolean across = crew.phase() == Phase.DETAILS || crew.phase() == Phase.CLEANUP;
        Ranked best = null;
        boolean more = false; // zones with work this decision has not come to
        missed.at(feet);
        Walk pillar = Pillars.climb(crew, self, feet);
        if (pillar != null) return pillar;
        Set<Cell> begun = look.marooned ? Set.of() : crew.openings.begun(self);
        if (!begun.isEmpty()) {
            List<BuildTask> next = open.stream().filter(t -> begun.contains(t.cell()) && LocalOrder.affordable(t, inv)).toList();
            Walk through = next.isEmpty() ? null : spot(work, next, crew.zoneOf(next.getFirst()), look);
            if (through != null) return through;
        }
        // along a front the next one is a step on: to look over all the other work first took ten times as long as the opening
        if (crew.openings.another(self) && ScaffoldMoves.pane(look, inv, Double.MAX_VALUE)) return new Planned();
        Map<String, Integer> later = look.marooned ? Map.of() : crew.supplies.room(body, assignment);
        if (!later.isEmpty()) return new Store(later);
        if (trips) {
            Trip trip = trip(work, ranked, worth, score, look, missed);
            if (!look.marooned && scattered(crew) && (trip.best() == null || Trips.refills(trip.best().covers(), fills) == 0) && (trip.more() || trip.best() == null || trip.best().spot().walk() > NEXT_DOOR)) {
                Trip beside = beside(work, worth.values(), look, missed);
                if (beside.more()) return new Planned();
                if (beside.best() != null && (trip.best() == null || beside.best().spot().walk() < trip.best().spot().walk())) trip = beside;
            }
            if (trip.more()) return new Planned();
            if (trip.best() != null) {
                // a round of the boxes comes before a few blocks far off
                WorkReach.Spot to = trip.best().spot();
                if (ScaffoldMoves.pane(look, inv, to.walk())) {
                    missed.over();
                    return new Planned();
                }
                if (!look.marooned) {
                    Tour round = crew.supplies.round(body, assignment, now, tick);
                    int there = Math.min(2 * trip.best().covers().size(), worth.getOrDefault(trip.best().zone(), List.of()).size()); // it and one like it
                    int carried = worth.values().stream().mapToInt(can -> (int) can.stream().filter(t -> !t.reachOnly()).count()).sum();
                    if (!round.none() && Trips.fetchFirst(round, there, carried, to.walk())) return new Load(loadZone(crew, ranked, feet), round);
                }
                if (!look.marooned && crew.lifts.plan(body, trip.best().spot().stand(), tick)) {
                    missed.over();
                    return new Planned();
                }
                return towerFirst(look, inv, trip.best(), missed);
            }
        } else for (Zone z : ranked) {
            List<BuildTask> mine = ready.getOrDefault(z, List.of()).stream()
                .filter(t -> LocalOrder.affordable(t, inv) && crew.supplies.mine(assignment, t, self)).toList();
            if (missed.zones.contains(z) || mine.stream().allMatch(BuildTask::reachOnly)) continue;
            if (searches >= (across ? SEARCHES_ACROSS : SEARCHES)) {
                more = true;
            } else {
                searches++;
                Ranked w = spotRanked(work, mine, z, look);
                if (w == null) {
                    if (crew.wide()) missed.zones.add(z);
                    continue;
                }
                if (!across) return towerFirst(look, inv, w.walk(), missed);
                if (best == null || w.score() > best.score()) best = w;
            }
        }
        if (best != null) return ScaffoldMoves.pane(look, inv, best.walk().spot().walk()) ? new Planned() : towerFirst(look, inv, best.walk(), missed);
        // A large site has dozens of zones: with three of them looked at a body went back to the chests, its bag full of
        // what the others were waiting for, and again when it came back. In a house they are next door, and the trip comes
        // first: there one bot took 4% longer for this, and three 7%.
        if (more && crew.wide()) return new Planned();
        // when nothing else is ready, the cells no stance reaches are all there is: their tower comes before this body's
        // own trip for stock (while other work is ready, the trip is for it, and a floor may make those cells reachable)
        if (ready.isEmpty()) {
            Move early = ScaffoldMoves.plan(look, inv, true);
            if (early != null) {
                missed.over();
                return early;
            }
        }
        Zone loadZone = loadZone(crew, ranked, feet);
        Tour round = crew.supplies.round(body, assignment, now, tick);
        if (!round.none()) return new Load(loadZone, round);
        Map<String, Integer> want = crew.supplies.load(body, assignment, false, tick);
        if (!want.isEmpty()) return new Load(loadZone, want);
        if (!look.marooned) {
            Move footholds = crew.supplies.footholdTrip(body, feet, loadZone, true, tick);
            if (footholds != null) return footholds;
        }
        if (crew.siteHasFills() && work.wants().isEmpty()) {
            Cell chest = crew.supplies.surveyChest(self, feet, tick);
            if (chest != null) return new Survey(chest);
        }
        for (Zone z : ranked) {
            List<BuildTask> spare = ready.getOrDefault(z, List.of()).stream()
                .filter(t -> LocalOrder.affordable(t, inv) && crew.supplies.canHelp(assignment, t, self)).toList();
            if (missed.helped.contains(z) || spare.stream().noneMatch(t -> !t.reachOnly())) continue;
            if (searches++ >= SEARCHES) return new Planned();
            Walk w = spot(work, spare, z, look);
            if (w != null) return orPane(look, inv, w);
            missed.helped.add(z);
        }
        for (Zone z : ranked) {
            List<BuildTask> trade = ready.getOrDefault(z, List.of()).stream()
                .filter(t -> LocalOrder.affordable(t, inv) && crew.supplies.canTrade(assignment, t, body)).toList();
            BuildTask here = local.apply(trade);
            if (here != null) return new Edit(here);
            if (missed.traded.contains(z) || trade.stream().noneMatch(t -> !t.reachOnly())) continue;
            if (searches++ >= SEARCHES) return new Planned();
            Walk w = spot(work, trade, z, look);
            if (w != null) return orPane(look, inv, w);
            missed.traded.add(z);
        }
        missed.over(); // all were looked at: with a plan made now, or on its next decision, it looks again
        Move entry = enter(work, look, inv);
        if (entry != null) return entry;
        Move tower = ScaffoldMoves.plan(look, inv);
        if (tower != null) return tower;
        Map<String, Integer> give = crew.supplies.gift(body, assignment);
        if (!give.isEmpty()) return new Store(give);
        Shares.Plan share = crew.shares.ask(body, assignment, tick, items -> crew.supplies.canHold(body, items));
        if (share != null) return new Share(share);
        want = crew.supplies.load(body, assignment, true, tick);
        if (!want.isEmpty()) return new Load(loadZone, want);
        if (crew.supplies.lookAgain(self, assignment, tick)) return new Planned();
        Walk over = survey(crew, self, feet, tick);
        if (over != null) return over;
        String why = open.stream().anyMatch(t -> !t.cost().isEmpty() && crew.bodyIn(t.cell(), null)) ? "waiting_for_body"
            : assignment.unpaid(self).stream().anyMatch(w -> !w.later()) ? "waiting_for_stock"
            : open.isEmpty() ? "nothing_ready" : "no_stand_or_items";
        boolean shareDone = look.hitAvoids.isEmpty()
            && ("nothing_ready".equals(why)
                || ("no_stand_or_items".equals(why)
                    && open.stream().noneMatch(t -> LocalOrder.layerOk(work, t) && !t.reachOnly()
                        && crew.supplies.mine(assignment, t, self)
                        && !crew.claims().heldByOther(Scout.cover(t.cell()), self, tick)
                        && !look.peerReached.contains(t.cell()))));
        return new Idle(why, shareDone);
    }

    /** The best walk found; {@code more}: none yet, and zones are left to look at. */
    private record Trip(Walk best, boolean more) {}

    private record Found(Walk walk, double worth) {}

    /**
     * Before a body walks further than this (blocks) it looks at every zone that may be worth more. How far off a place is by the stairs and
     * doors shows only when a walk to it is looked for: of 98 walks on the nearly finished tower 16, for 25 blocks, took four fifths of the
     * time, and the other 82 brought 148 in a tenth of it (the live tower in the simulator, December 31).
     */
    private static final double FAR = 40;
    /** Zones it looks at for that, those of three decisions: with 200 of them open ten bots stood and thought for two thirds of the time (live tower, December 31). */
    private static final int ENOUGH = 3 * SEARCHES;

    /** The walk that places most for the time it takes. A zone is looked at only while it may lead to a better one than was found. */
    private static Trip trip(Crew.Work work, List<Zone> ranked, Map<Zone, List<BuildTask>> worth, Map<Zone, Double> score, Search look, Round missed) {
        Walk best = null;
        double most = 0;
        int searches = 0;
        for (Zone z : ranked) {
            List<BuildTask> mine = worth.get(z);
            if (missed.zones.contains(z) || mine.stream().allMatch(BuildTask::reachOnly)) continue;
            if (best != null && -score.get(z) <= most * Trips.BETTER) break;
            Found known = missed.found.get(z);
            if (known == null || !mine.containsAll(known.walk().covers())) {
                if (searches++ >= SEARCHES) return new Trip(best, best == null || best.spot().walk() > FAR && missed.found.size() + missed.zones.size() < ENOUGH);
                Ranked found = spotRanked(work, mine, z, look);
                if (found == null) {
                    missed.zones.add(z);
                    continue;
                }
                WorkReach.Spot spot = found.walk().spot();
                int more = Trips.refills(found.walk().covers(), look.fills);
                known = new Found(found.walk(), Trips.walk(Math.min(mine.size(), 2 * found.walk().covers().size()) + more, mine.size() + more, spot.walk(), heldByOther(look.crew, z, look.self, look.tick),
                    Trips.waiting(mine), found.walk().covers().stream().allMatch(t -> Trips.aside(t.cell().y(), look.crew.supplies.front()))));
                missed.found.put(z, known);
            }
            if (best != null && known.worth() <= most) continue;
            best = known.walk();
            most = known.worth();
        }
        return new Trip(best, false);
    }

    /** Within this walk (blocks) a body takes what it has found; further off it asks first what it passes on the way. */
    private static final double NEXT_DOOR = 20;
    /** With a twentieth of the blocks left, or fewer, what is left lies here and there. */
    private static final int A_TWENTIETH = 20;

    /**
     * What is left is single blocks here and there, and the nearest comes first. While there are floors to lay the order of the zones is the better one:
     * asked for near work before every walk, bots on their way to the edge of a floor laid it from below, a block at a time, and took twice as long.
     */
    private static boolean scattered(Crew crew) {
        return crew.board.count(Verdict.PLACE) * A_TWENTIETH <= crew.board.template().blocks().size();
    }

    /** Cells of the walks it looks at for that: a floor, or a hundred steps up and down between scaffolds. */
    private static final int ROUND_HERE = 10_000;
    /** Blocks it asks for a stand in one decision, and how many that have one it chooses from. */
    private static final int ASKED = 150, CHOICE = 8;

    /**
     * The nearest block it has something for, by the steps to it and whatever its zone. The zones are ranked as the crow flies and only the first few
     * looked into: with the base nearly done, ten bots crossed it on walks of 300 to 500 blocks for one block each, with two dozen they could
     * have placed within 25 steps (the live base in the simulator, December 31).
     */
    private static Trip beside(Crew.Work work, Collection<List<BuildTask>> worth, Search look, Round missed) {
        if (missed.beside < 0) return new Trip(null, false);
        Crew crew = look.crew;
        WalkFlood walks = crew.reach().around(look.feet, ROUND_HERE);
        if (walks == null) return new Trip(null, false);
        List<BuildTask> all = new ArrayList<>();
        for (List<BuildTask> can : worth) for (BuildTask t : can) if (!t.reachOnly()) all.add(t);
        List<Trips.Near> near = Trips.byWalk(all, walks);
        int until = Math.min(near.size(), missed.beside + ASKED);
        while (missed.beside < until) {
            // most of what is this near is behind a wall or over a ceiling: only what a body sees from some cell is worth a search
            List<BuildTask> some = new ArrayList<>();
            while (missed.beside < until && some.size() < CHOICE) {
                Trips.Near n = near.get(missed.beside++);
                if (n.cells().stream().anyMatch(c -> !c.equals(look.feet) && crew.reach().check(c, n.task()) == null)) some.add(n.task());
            }
            if (some.isEmpty()) continue;
            Ranked found = spotOfAll(work, some, crew.zoneOf(some.getFirst()), look);
            if (found == null) continue;
            Walk walk = found.walk();
            return new Trip(new Walk(crew.zoneOf(walk.covers().getFirst()), walk.spot(), walk.covers()), false);
        }
        if (until < near.size()) return new Trip(null, true);
        missed.beside = -1;
        return new Trip(null, false);
    }

    /** The walk, or a block that goes in through an opening nearer by ({@link ScaffoldMoves#pane}). */
    private static Move orPane(Search look, Inventory inv, Walk far) {
        return ScaffoldMoves.pane(look, inv, far.spot().walk()) ? new Planned() : far;
    }

    private static Move towerFirst(Search look, Inventory inv, Walk far, Round missed) {
        Move out = ScaffoldMoves.ledge(look, inv, far.spot().walk(), far.covers().size());
        if (out != null) return out;
        Move tower = ScaffoldMoves.beforeWalk(look, inv, far.spot().walk());
        if (tower == null) return far;
        missed.over(); // its first cell is work in a zone that had none
        return tower;
    }

    /** What only stands where the drawing has air is taken out no further off than this (blocks) while there is something to build. */
    private static final double IN_PASSING = 10;
    /** Of all who carry what the block takes this one is the nearest to it: it is the one to see to it. */
    private static boolean nearest(Crew crew, String self, Cell feet, BuildTask t) {
        double way = Trips.way(feet, t.cell());
        return crew.members().values().stream().noneMatch(b -> !b.id().equals(self) && Trips.way(b.pose().cell(), t.cell()) < way && LocalOrder.affordable(t, b.inventory()));
    }

    /** Pieces of scaffolding in the bag that do for the next tower. */
    private static final int A_TOWER = 16;

    /**
     * To be taken out some time, and nothing waits for it. With 3,000 blocks to go the tower had 9,400 scaffolds standing: ten bots climbed a thousand ticks
     * for six of those, and put up new ones on the way to the next block (live, December 31).
     */
    private static boolean inNobodysWay(Crew crew, BuildTask t, Inventory inv) {
        if (t.kind() != BuildTask.Kind.BREAK) return false;
        // short of scaffolding itself it takes it from where it is needed no more
        if (crew.board.scaffolds().containsKey(t.cell()) && inv.count(ScaffoldPlans.ITEM) < A_TOWER) return false;
        if (crew.board.verdict(t.cell().offset(0, -1, 0)) == Verdict.USE) return false; // the ground under it waits for the shovel
        String drawn = crew.board.template().cells().get(t.cell());
        if (drawn != null && crew.board.sealedAir().contains(t.cell()) && crew.keepsOpen(t.cell())) return false; // a pane waits for it
        return drawn == null || BlockState.isAir(drawn);
    }

    /** On a wide site a body that cannot walk out of where it is does nothing further off than this. */
    private static final int POCKET = 24;

    private static boolean inPocket(Cell feet, Cell c) {
        return Math.abs(feet.x() - c.x()) <= POCKET && Math.abs(feet.y() - c.y()) <= POCKET && Math.abs(feet.z() - c.z()) <= POCKET;
    }

    /** The zone a trip to the chests is held for: the best ranked, else the one the body stands in. */
    private static Zone loadZone(Crew crew, List<Zone> ranked, Cell feet) {
        return ranked.isEmpty() ? Zones.zoneOf(crew.board.template(), feet) : ranked.getFirst();
    }

    /**
     * The walk off a cell something is to be placed in, or off a block that is to come out for a shut-in body's way
     * ({@link BreakOuts}); null when the body is in neither.
     */
    private static Walk vacate(Crew crew, Crew.Work work, Egress egress, Body body, long tick) {
        String self = body.id();
        Cell feet = body.pose().cell();
        Set<Cell> wanted = crew.wantedByOthers(self);
        Predicate<Cell> inTheWay = c -> placementAt(crew, work, c) || placementAt(crew, work, c.offset(0, 1, 0))
            || crew.breakOuts.holds(c.offset(0, -1, 0)) || crew.openings.opens(c.offset(0, -1, 0)) || wanted.contains(c);
        boolean feetInWay = inTheWay.test(feet);
        // a body in a cell of its own can have its box over the edge of the one beside it: nobody can place there either
        List<Cell> clipped = feetInWay ? List.of()
            : Crew.bodyCells(body.pose()).stream().filter(c -> placementAt(crew, work, c)).toList();
        if (!feetInWay && clipped.isEmpty()) return null;
        Predicate<Cell> free = c -> !inTheWay.test(c) && !crew.atDeadEnd(self, c);
        Set<Cell> taken = new HashSet<>(crew.taken(self, tick));
        // whoever shares its cell is no more in its way than it is in his: two at the foot of a column each waited for the other to go up
        for (Body b : crew.members().values()) if (!b.id().equals(self) && b.pose().cell().equals(feet)) taken.removeAll(Crew.bodyCells(b.pose()));
        // a stand beside a clipped cell is where a walk may end off its middle, over the edge again
        Predicate<Cell> clear = c -> free.test(c) && clipped.stream().noneMatch(t -> Math.abs(c.x() - t.x()) <= 1
            && Math.abs(c.z() - t.z()) <= 1 && (c.y() == t.y() || c.y() + 1 == t.y()));
        List<Cell> route = null;
        if (!clipped.isEmpty()) route = wayOut(crew, egress, feet, taken, clear);
        if (route == null || route.size() < 2) route = wayOut(crew, egress, feet, taken, free);
        if (route == null || route.size() < 2) {
            // nowhere else to stand: the middle of its own cell is clear of the cell it clips
            double dx = body.pose().x() - (feet.x() + 0.5), dz = body.pose().z() - (feet.z() + 0.5);
            if (!clipped.isEmpty() && !crew.atDeadEnd(self, feet) && dx * dx + dz * dz > CENTRED * CENTRED) {
                return new Walk(Zones.zoneOf(crew.board.template(), feet), new WorkReach.Spot(feet, 0, List.of()), List.of());
            }
            if (feetInWay) askToStepAside(crew, egress, self, feet, free);
            return null;
        }
        Cell stand = route.getLast();
        return new Walk(Zones.zoneOf(crew.board.template(), stand), new WorkReach.Spot(stand, route.size() - 1, List.of()), List.of());
    }

    /**
     * A body that must leave its cell has no way out but through a teammate (the one-wide column of a tower: it stands on
     * top, the other below it, and neither can pass the other): it asks the teammate to leave the cells of the way it
     * would take, as a player says "move" to the one on the ladder below. The teammate steps off through its own
     * {@link #vacate} on its next decision; this body leaves on its own when the way is clear.
     */
    private static void askToStepAside(Crew crew, Egress egress, String self, Cell feet, Predicate<Cell> free) {
        Set<Cell> others = crew.bodyCellsOfOthers(self);
        List<Cell> way = wayOut(crew, egress, feet, Set.of(), c -> free.test(c) && !others.contains(c));
        if (way == null || way.size() < 2) return;
        Set<Cell> through = crew.bodiesOn(self, way); // each teammate on the way is asked by its own feet, which is what it tests
        if (!through.isEmpty()) crew.want(self, through);
    }

    private static List<Cell> wayOut(Crew crew, Egress egress, Cell feet, Set<Cell> taken, Predicate<Cell> free) {
        List<Cell> route = crew.phase() == Phase.SITE ? null
            : crew.reach().wayOut(feet, taken, c -> free.test(c) && egress.out(c)); // not into a place it could not leave
        return route != null ? route : crew.reach().wayOut(feet, taken, free);
    }

    /**
     * Part of the site has not loaded and the body stands far from it: it walks toward the nearest cell it cannot see,
     * as a player sent to build somewhere out of sight would, a stretch at a time ({@link #SURVEY_STEP}). Null when
     * everything is seen, the body is already near ({@link #SURVEY_NEAR}: what is unseen from there stays unseen and
     * the job ends {@code site_unknown}), or no walk brings it closer.
     */
    private static Walk survey(Crew crew, String self, Cell feet, long tick) {
        Cell target = null;
        double best = Double.MAX_VALUE;
        for (Cell c : crew.unseen()) {
            double d = flat(feet, c); // across the ground: an unseen cell can be any height
            if (d < best) {
                best = d;
                target = c;
            }
        }
        if (target == null || best <= SURVEY_NEAR) return null;
        Cell goal = target;
        double within = Math.max(SURVEY_NEAR, best - SURVEY_STEP);
        List<Cell> route = crew.reach().wayOut(feet, crew.taken(self, tick),
            c -> flat(c, goal) <= within && !crew.atDeadEnd(self, c));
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

    static double flat(Cell a, Cell b) {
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
    static final class Search {
        final Crew crew;
        final String self;
        final Cell feet;
        final int part;
        final boolean offCentre;
        final Set<Deferrals.Pair> hitAvoids;
        final long tick;
        final Egress egress;
        final Assignment assignment;
        /** The body stands where it cannot walk out of: what it does not reach says nothing about the others. */
        final boolean marooned;
        /** Tasks reachable or covered by an on-site teammate from their current position: not deferred globally. */
        final Set<Cell> peerReached = new HashSet<>();
        /** Empty buckets that are filled where one is ({@link Trips#refills}). */
        int fills;
        /** The best walk found to a stand it could not walk out of again. */
        Walk trap;
        double trapScore;

        Search(Crew crew, Egress egress, String self, Cell feet, int part, boolean offCentre,
               Set<Deferrals.Pair> hitAvoids, long tick) {
            this(crew, egress, self, feet, part, offCentre, hitAvoids, tick, null);
        }

        Search(Crew crew, Egress egress, String self, Cell feet, int part, boolean offCentre,
               Set<Deferrals.Pair> hitAvoids, long tick, Assignment assignment) {
            this.crew = crew;
            this.self = self;
            this.feet = feet;
            this.part = part;
            this.offCentre = offCentre;
            this.hitAvoids = hitAvoids == null ? new HashSet<>() : hitAvoids;
            this.tick = tick;
            this.egress = egress;
            this.assignment = assignment;
            marooned = egress.shut(feet);
        }

        /** Some stand it can walk to, or may be able to, reaches the task. */
        boolean reaches(BuildTask t) {
            WorkReach.Spots found = crew.reach().spots(feet, List.of(t), Set.of());
            return !found.complete() || found.spots().stream().anyMatch(s -> !s.covers().isEmpty());
        }

        /**
         * What each standing teammate that is near one of the tasks can do from where it stands ({@link #inPlace}), found
         * once per decision. One at the other end of a large site takes none of them.
         */
        Map<String, PeerWork> peerWork(Crew.Work work, List<BuildTask> tasks) {
            Map<String, PeerWork> out = new HashMap<>();
            for (Body other : crew.members().values()) {
                if (other.id().equals(self) || !crew.supplies.onSite(other.id()) || crew.walking(other.id()) != null) continue;
                Cell stands = other.pose().cell();
                if (stands.equals(feet) || tasks.stream().noneMatch(t -> LocalOrder.near(t, stands))) continue;
                PeerWork can = peerWork.computeIfAbsent(other.id(), id -> inPlace(work, this, other));
                if (!can.own().isEmpty() || !can.trade().isEmpty()) out.put(other.id(), can);
            }
            return out;
        }

        private final Map<String, PeerWork> peerWork = new HashMap<>();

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
        Ranked best = spotRanked(work, tasks, z, look);
        return best == null ? null : best.walk();
    }

    /** On a wide site a zone is looked through in {@link Trips#parts parts}, up to the first that has a stand. */
    private static Ranked spotRanked(Crew.Work work, List<BuildTask> tasks, Zone z, Search look) {
        if (!look.crew.wide()) return spotOfAll(work, tasks, z, look);
        for (List<BuildTask> part : Trips.parts(tasks, look.feet)) {
            Ranked found = spotOfAll(work, part, z, look);
            if (found != null) return found;
        }
        return null;
    }

    /** Stands of a wide site's zone looked for at first. */
    private static final int FIRST = 1;

    private static Ranked spotOfAll(Crew.Work work, List<BuildTask> tasks, Zone z, Search look) {
        Crew crew = look.crew;
        String self = look.self;
        Cell feet = look.feet;
        long tick = look.tick;
        if (crew.wide()) {
            // it walks to one of them: ten bots of the tower waited a third of their time for thoughts of a million reads each, four fifths of
            // that for the stands after the first (December 31). Only where none of these will do are all of them looked for
            WorkReach.Spots first = crew.reach().spots(feet, tasks, crew.taken(self, tick), FIRST);
            Ranked best = leavable(ranked(work, first, z, look, new HashSet<>(), new HashSet<>()), look);
            if (best != null) return best;
        }
        Set<Cell> reached = new HashSet<>();
        Set<Cell> taken = new HashSet<>(crew.taken(self, tick));
        Set<Cell> failed = new HashSet<>();
        WorkReach.Spots found = crew.reach().spots(feet, tasks, taken);
        List<Ranked> ranked = ranked(work, found, z, look, reached, failed);
        // A search names one stand per cell: without the stands that did not work, it names others.
        while (ranked.isEmpty() && taken.addAll(failed)) {
            found = crew.reach().spots(feet, tasks, taken);
            ranked = ranked(work, found, z, look, reached, failed);
        }
        Ranked best = leavable(ranked, look);
        // Nor does it say that a cell can be done from the rim too when it names the floor of the pool.
        while (best == null && !ranked.isEmpty() && taken.addAll(look.egress.pockets())) {
            found = crew.reach().spots(feet, tasks, taken);
            ranked = ranked(work, found, z, look, reached, failed);
            best = leavable(ranked, look);
        }
        if (found.complete() && !look.marooned) {
            List<BuildTask> missing = tasks.stream().filter(t -> !t.reachOnly() && !reached.contains(t.cell())).toList();
            Set<Cell> only = failed.isEmpty() ? found.only() : null;
            if (!missing.isEmpty() && !crew.taken(self, tick).isEmpty()) {
                // A stand occupied by a worker is a scheduling conflict, not a reason to defer the cell for everyone.
                WorkReach.Spots clear = crew.reach().spots(feet, missing, failed);
                if (!clear.complete()) return best;
                only = failed.isEmpty() ? clear.only() : null;
                for (WorkReach.Spot stand : clear.spots()) {
                    for (BuildTask t : stand.covers()) {
                        if (LocalOrder.standFits(crew, t, stand.stand()) && crew.deferrals.stanceAt(t.cell(), stand.stand(), false, tick)) reached.add(t.cell());
                    }
                }
                // who stands in the way is asked to step aside
                clear.spots().stream().min(Comparator.comparingDouble(WorkReach.Spot::walk)).ifPresent(near -> {
                    List<Cell> way = crew.reach().wayOut(feet, Set.of(), c -> c.equals(near.stand()));
                    // from far off that is not known: it will come by the way that leads out from there. Who left the top step
                    // of a stair only for the next one was still in the way
                    if (way == null) way = crew.waysOut.from(near.stand(), Map.of());
                    // where there is none either the stand itself is what has to be free, of a head on the ladder under it too
                    Set<Cell> free = new HashSet<>(way != null ? way : List.of(near.stand()));
                    free.addAll(crew.bodiesOn(self, List.of(near.stand())));
                    crew.want(self, free);
                });
            }
            unreached(work, look, tasks, reached, only);
        }
        return best;
    }

    /** The first walk to a stand that the body can leave again; the best of the others is kept as the search's trap. */
    private static Ranked leavable(List<Ranked> ranked, Search look) {
        for (Ranked r : ranked) {
            if (look.leaves(r.walk().spot().stand())) return r;
            if (look.trap == null || r.score() > look.trapScore) {
                look.trap = r.walk();
                look.trapScore = r.score();
            }
        }
        return null;
    }

    /**
     * The walks to the stands found, best first. What the stands found are still a way to ({@link Deferrals#stanceAt})
     * goes into {@code reached}; the stands that did not work into {@code failed}.
     */
    private static List<Ranked> ranked(Crew.Work work, WorkReach.Spots found, Zone z, Search look, Set<Cell> reached, Set<Cell> failed) {
        Crew crew = look.crew;
        String self = look.self;
        Cell feet = look.feet;
        long tick = look.tick;
        List<Ranked> ranked = new ArrayList<>();
        for (WorkReach.Spot s : found.spots()) {
            boolean own = s.stand().equals(feet) && !look.offCentre;
            // before the claims: a teammate in the way does not make a cell unreachable
            // a stand the work itself would shut in, or take from under the body, is none
            for (BuildTask t : s.covers()) {
                if (!LocalOrder.standFits(crew, t, s.stand())) failed.add(s.stand());
                else if (crew.deferrals.stanceAt(t.cell(), s.stand(), own, tick)) reached.add(t.cell());
            }
            if (own) { // nothing here was doable, or the worker would not ask
                failed.add(s.stand()); // so the search names the stands beside it, which may reach what this one did not
                continue;
            }
            List<BuildTask> usable = new ArrayList<>();
            for (BuildTask t : s.covers()) {
                if (crew.deferrals.avoided(t.cell(), s.stand(), tick)) {
                    look.hitAvoids.add(new Deferrals.Pair(t.cell(), s.stand()));
                    failed.add(s.stand());
                    continue;
                }
                if (crew.claims().heldByOther(ClaimKey.cell(t.cell()), self, tick)) continue;
                if (coverHeld(crew, t.cell(), self, s, tick)) continue;
                if (!LocalOrder.standOk(crew, work, t, s.stand(), self)) continue;
                usable.add(t);
            }
            // the layer's nearest cells first, up to this body's part; above-layer cells ride along
            Cell at = s.stand();
            usable.sort(Comparator.comparing(BuildTask::reachOnly)
                .thenComparingDouble(t -> t.cell().distanceSquared(at)).thenComparing(BuildTask::cell));
            List<BuildTask> covers = part(usable, look.part);
            Set<Cell> peers = peersTake(work, look, s, covers, usable);
            if (!peers.isEmpty()) {
                usable.removeIf(t -> peers.contains(t.cell()));
                covers = part(usable, look.part);
            }
            double value = 0;
            boolean layer = false;
            for (BuildTask t : covers) {
                value += t.reachOnly() ? ABOVE_LAYER_VALUE : 1.0;
                layer |= !t.reachOnly();
            }
            if (!layer) continue; // a spot for above-layer cells alone would build the layers out of order
            double score = COVER_VALUE * value + SPARE_VALUE * (usable.size() - covers.size()) - s.walk() - (pendingAt(crew, s.stand()) ? PENDING_STAND : 0);
            ranked.add(new Ranked(new Walk(z, s, covers), score));
        }
        ranked.sort(Comparator.comparingDouble((Ranked r) -> -r.score()).thenComparingDouble(r -> r.walk().spot().walk())
            .thenComparing(r -> r.walk().spot().stand()));
        return ranked;
    }

    /** The first {@code part} of the sorted usable tasks: what a walk to the spot covers. */
    private static List<BuildTask> part(List<BuildTask> usable, int part) {
        return new ArrayList<>(usable.subList(0, Math.min(part, usable.size())));
    }

    /**
     * The cells a standing teammate gets to before this body has walked to {@code s}. A teammate with work of its own
     * (or unpaid help) in reach leaves a walker's covered cells alone ({@code Worker.decide}) and turns to them once
     * that is done; with none left anywhere it trades for cells others pay for that it reaches ({@link #next}). So it
     * has the cells it can do from where it stands when its other work there takes it less time than the walk: a walk
     * that arrives later finds them gone and is cancelled under its walker. One that arrives earlier shares the wall:
     * the walker takes its part and the one standing keeps the rest. (Leaving a teammate every cell it could reach,
     * however much that was and whether or not it would trade for them, left a dense wall to one body.)
     */
    static Set<Cell> peersTake(Crew.Work work, Search look, WorkReach.Spot s, List<BuildTask> covers, List<BuildTask> usable) {
        Set<Cell> taken = new HashSet<>();
        if (covers.isEmpty() || look.crew.members().size() < 2) return taken;
        Set<Cell> mine = new HashSet<>();
        for (BuildTask t : covers) mine.add(t.cell());
        double arrival = s.walk() / WALK_BLOCKS_PER_TICK;
        for (Map.Entry<String, PeerWork> e : look.peerWork(work, usable).entrySet()) {
            Body other = look.crew.members().get(e.getKey());
            PeerWork p = e.getValue();
            double busy = 0; // ticks its work besides the covers keeps it there
            for (BuildTask t : p.own()) {
                if (mine.contains(t.cell()) || look.crew.claims().heldByOther(cover(t.cell()), other.id(), look.tick)) continue;
                busy += editTicks(look.crew, t, other);
                if (busy >= arrival) break;
            }
            if (busy >= arrival) continue;
            for (BuildTask t : p.own()) taken.add(t.cell());
            if (!p.elsewhere()) for (BuildTask t : p.trade()) taken.add(t.cell());
        }
        return taken;
    }

    /**
     * What a standing teammate can do from where it stands: {@code own} of its share or unpaid help, {@code trade} of
     * cells others pay for that it can spare the items for; {@code elsewhere}, it has work of its own or help out of
     * reach, which it walks to before it trades.
     */
    record PeerWork(List<BuildTask> own, List<BuildTask> trade, boolean elsewhere) {}

    /**
     * Ticks a body takes over the task once it is at it: a place or use goes in on the tick it is asked (measured live:
     * 0 ticks admitted to done, one decision a tick), a break takes the block's mining time and the overhead measured
     * live around it (sim calibration.json).
     */
    static double editTicks(Crew crew, BuildTask t, Body body) {
        if (t.kind() != BuildTask.Kind.BREAK) return 1;
        String state = crew.board.world().state(t.cell());
        if (state == null) return 1 + BREAK_OVERHEAD;
        String tool = Tools.breakTool(crew.reach(), state, body.inventory());
        int mining = crew.reach().world().blocks().breakTicks(state, tool == null || tool.equals(Body.BARE_HAND) ? null : tool, true, false);
        return Math.max(1, mining) + BREAK_OVERHEAD;
    }

    /**
     * What a teammate standing on the site (not walking) can do from where it stands now, split as its own search
     * takes it up: its share and help first, a trade only once no walk is left for those.
     */
    private static PeerWork inPlace(Crew.Work work, Search look, Body other) {
        Crew crew = look.crew;
        List<BuildTask> own = new ArrayList<>();
        List<BuildTask> trade = new ArrayList<>();
        boolean elsewhere = false;
        Inventory inv = other.inventory();
        for (BuildTask t : work.pool().tasks()) {
            // what lies out of its reach only says whether it has work elsewhere: once is enough (a large site has
            // thousands of cells ready, and a crew of eight asked this of seven teammates)
            if (elsewhere && !LocalOrder.near(t, other.pose().cell())) continue;
            if (crew.guarded().contains(t.cell()) || crew.deferrals.deferred(t.cell(), look.tick)) continue;
            if (crew.claims().heldByOther(ClaimKey.cell(t.cell()), other.id(), look.tick)) continue;
            if (!peerFit(look, other, inv, t)) continue;
            boolean ours = look.assignment == null || crew.supplies.mine(look.assignment, t, other.id())
                || crew.supplies.canHelp(look.assignment, t, other.id());
            boolean here = LocalOrder.fromHere(crew, work, t, other.pose().cell(), inv, look.tick)
                && peerOpens(work, look, other, t) && peerInPlace(work, look, other, t);
            if (here) (ours ? own : trade).add(t);
            else if (ours && LocalOrder.layerOk(work, t)) elsewhere = true;
        }
        return new PeerWork(own, trade, elsewhere);
    }

    /**
     * Cells only stands without a way out reach: the body goes in with the scaffolding that gets it out
     * again. When no scaffolding would, or there is none to be had, the cells are set aside like any
     * other no stance reaches, and get a tower from outside.
     */
    private static Move enter(Crew.Work work, Search look, Inventory inv) {
        if (look.trap == null) return null;
        Crew crew = look.crew;
        int need = look.egress.climb(look.trap.spot().stand()).size();
        if (need > 0 && inv.count(ScaffoldPlans.ITEM) >= need) return look.trap;
        if (need > 0 && Scaffolder.obtainable(crew, inv, need)) {
            Map<String, Integer> want = Map.of(ScaffoldPlans.ITEM, need);
            return crew.supplies.waitsForChest(look.self, look.tick) || !crew.supplies.canAsk(look.self, want) ? null
                : new Load(look.trap.zone(), want);
        }
        long before = crew.deferrals.generation();
        unreached(work, look, look.trap.covers(), Set.of());
        return crew.deferrals.generation() != before ? new Planned() : null;
    }

    /**
     * Cells of the layer that no standing spot reaches are set aside {@code no_stance} while the rest of
     * the build goes on: the deferral clears when a block near them changes, which is how a new floor
     * makes them reachable, and it opens the layer above them in the plan. A cell a standing plan's
     * scaffold will serve waits undeferred. A plan's own cell that no one reaches ends that plan: it is
     * the scaffold that cannot be placed. Towers come only when everything else is done
     * ({@link ScaffoldMoves#plan}).
     */
    static void unreached(Crew.Work work, Search look, List<BuildTask> tasks, Set<Cell> reached) {
        unreached(work, look, tasks, reached, null);
    }

    /** {@code only}: where a teammate has to be to get to them ({@link WorkReach.Spots#only}). */
    private static void unreached(Crew.Work work, Search look, List<BuildTask> tasks, Set<Cell> reached, Set<Cell> only) {
        Crew crew = look.crew;
        List<BuildTask> missing = new ArrayList<>();
        List<BuildTask> check = new ArrayList<>();
        for (BuildTask t : tasks) {
            if (t.reachOnly() || reached.contains(t.cell())) continue;
            missing.add(t);
            if (crew.claims().heldByOther(cover(t.cell()), look.self, look.tick)) {
                look.peerReached.add(t.cell());
            } else if (!look.peerReached.contains(t.cell())) {
                check.add(t);
            }
        }
        if (crew.members().size() > 1 && !check.isEmpty()) markPeerReached(work, look, check, only);
        for (BuildTask t : missing) {
            if (look.peerReached.contains(t.cell())) continue;
            // a temporary block may stand where a block of the house comes later: that nobody reaches that one yet is no
            // word on the plan (of two hoppers face to face each waited for the dirt in the other's cell)
            ScaffoldPlans.Plan own = t.kind() == BuildTask.Kind.SCAFFOLD ? crew.scaffolding.failedAt(t.cell()) : null;
            if (own != null) crew.deferrals.noStance(own.target(), look.tick);
            if (own != null) crew.scaffolding.unstarted(own, crew.board.version());
            if (own != null && own.kind() == ScaffoldPlans.Kind.PROP) crew.scaffolding.failed(own); // another of its sides may do
            if (own != null || !crew.scaffolding.served(t.cell())) setAside(crew, t, look.feet, look.tick, look.self);
        }
    }

    /**
     * Marks any unreached task that an on-site teammate can stand and do cleanly, so a worker on another level
     * never poisons the shared board with a global {@code no_stance} deferral or evicts that peer's standing tower.
     */
    private static void markPeerReached(Crew.Work work, Search look, List<BuildTask> tasks, Set<Cell> only) {
        Crew crew = look.crew;
        for (Body other : crew.members().values()) {
            if (other.id().equals(look.self) || !crew.supplies.onSite(other.id())) continue;
            Cell otherFeet = other.pose().cell();
            if (otherFeet.equals(look.feet)) continue;
            List<BuildTask> ask = new ArrayList<>();
            Inventory inv = other.inventory();
            for (BuildTask t : tasks) {
                if (look.peerReached.contains(t.cell())) continue;
                if (!peerFit(look, other, inv, t)) continue;
                if (peerInPlace(work, look, other, t)) {
                    look.peerReached.add(t.cell());
                    continue;
                }
                ask.add(t);
            }
            if (ask.isEmpty() || only != null && !only.contains(otherFeet) && crew.reach().world().standable(otherFeet)) continue;
            boolean otherMarooned = look.egress.shut(otherFeet);
            if (otherMarooned && crew.wide() && ask.stream().noneMatch(t -> inPocket(otherFeet, t.cell()))) continue;
            WorkReach.Spots peerSpots = crew.reach().spots(otherFeet, ask, crew.taken(other.id(), look.tick));
            for (WorkReach.Spot s : peerSpots.spots()) {
                if (s.stand().equals(otherFeet)) continue;
                if (!otherMarooned && crew.phase() != Phase.SITE && !look.egress.out(s.stand())) continue;
                for (BuildTask t : s.covers()) {
                    if (LocalOrder.standOk(crew, work, t, s.stand(), other.id())
                        && !crew.deferrals.avoided(t.cell(), s.stand(), look.tick)) {
                        look.peerReached.add(t.cell());
                    }
                }
            }
        }
    }

    /**
     * The teammate is the kind of body that could do the task at all, wherever it stood: it carries what it takes (or its
     * share), is not shut in a pocket whose way out the task is not part of, and nothing of the task is in its way.
     */
    private static boolean peerFit(Search look, Body other, Inventory inv, BuildTask t) {
        Crew crew = look.crew;
        if (!LocalOrder.affordable(t, inv)) return false;
        if (look.assignment != null
            && !crew.supplies.mine(look.assignment, t, other.id())
            && !crew.supplies.canHelp(look.assignment, t, other.id())
            && !crew.supplies.canTrade(look.assignment, t, other)) return false;
        ScaffoldPlans.Plan climb = crew.scaffolding.of(other.id());
        if (climb != null && look.egress.shut(other.pose().cell()) && !climb.cells().contains(t.cell())) return false;
        if (t.kind() == BuildTask.Kind.BREAK && !crew.canBreak(inv, t.cell())) return false;
        if (t.kind() == BuildTask.Kind.USE && crew.doorwayBusy(t.cell(), other.id())) return false;
        if (t.kind() == BuildTask.Kind.BREAK && crew.scaffoldBusy(t.cell(), other.id())) return false;
        return t.kind() != BuildTask.Kind.SCAFFOLD || crew.scaffolding.ownerOf(t.cell()) == null
            || other.id().equals(crew.scaffolding.ownerOf(t.cell()));
    }

    /** A {@link #peerFit fit} teammate does the task from where it stands now, and stays out of a pocket doing it. */
    private static boolean peerInPlace(Crew.Work work, Search look, Body other, BuildTask t) {
        return LocalOrder.doable(look.crew, work, t, other.pose(), other.inventory(), look.tick)
            && new WayOut(look.crew).keeps(other.pose().cell(), t, other.vitals().health());
    }

    /**
     * The task is among the ones the teammate's own search ({@code Worker.open}) offers it while the site is being
     * cleared: a body that borrows a tool takes only the breaking, and one that can place leaves the breaking alone.
     */
    private static boolean peerOpens(Crew.Work work, Search look, Body other, BuildTask t) {
        Crew crew = look.crew;
        if (crew.phase() != Phase.SITE || !crew.siteBorrowing()) return true;
        boolean breaks = work.pool().tasks().stream().anyMatch(p -> p.kind() == BuildTask.Kind.BREAK);
        if (crew.borrowing(other.id(), other)) {
            return !breaks || t.kind() == BuildTask.Kind.BREAK || t.kind() == BuildTask.Kind.SCAFFOLD;
        }
        return t.kind() != BuildTask.Kind.BREAK
            || work.pool().tasks().stream().noneMatch(p -> p.kind() == BuildTask.Kind.PLACE && LocalOrder.affordable(p, other.inventory()));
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

    private static boolean pendingAt(Crew crew, Cell stand) {
        return crew.board.verdict(stand) == Verdict.PLACE || crew.board.verdict(stand.offset(0, 1, 0)) == Verdict.PLACE;
    }
}
