package com.vulpine.mcb.core.build;

import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.build.Assignment.Want;
import com.vulpine.mcb.core.build.order.PlaceCell;
import com.vulpine.mcb.core.build.order.PlaceStatus;
import com.vulpine.mcb.core.build.rules.Zone;
import com.vulpine.mcb.core.build.site.Column;
import com.vulpine.mcb.core.build.site.SiteRules;
import com.vulpine.mcb.core.build.rules.States;
import com.vulpine.mcb.core.build.rules.Verdict;
import com.vulpine.mcb.core.crew.CrewStock;
import com.vulpine.mcb.core.job.ClaimKey;
import com.vulpine.mcb.core.supply.Items;
import com.vulpine.mcb.core.supply.RecipeBook;
import com.vulpine.mcb.core.supply.SmeltPlan;
import com.vulpine.mcb.core.supply.SupplyLedger;
import com.vulpine.mcb.core.supply.SupplyRules;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Predicate;
import java.util.function.ToIntFunction;

/**
 * The job's materials as its workers ask for them: which cells are whose ({@link Regions}), who pays for
 * which ({@link Assignment}), what a body should fetch, hand over or put away now. A load is named only
 * when the chests are known (or, unopened, may be hoped) to fill it, and one that came back empty is not
 * named again until a chest is seen to hold something else: a waiting body is woken by what it waits for,
 * not by a clock.
 */
final class Supplies {
    /** Claim kind held while surveying an unread chest (distinct from container transfer locks). */
    static final String SURVEY = "survey";
    /** A chest that lacked what a body waits for is looked into again after this long: a person may have filled it. */
    static final long LOOK_AGAIN = 200;
    /**
     * Chests that stayed as they were through a look are looked into twice as long after, up to this: a person may still
     * fill them, but the crew stops walking to the same empty chests every {@link #LOOK_AGAIN} ticks.
     */
    static final long MAX_LOOK_AGAIN = 1600;
    /**
     * On a wide site. Whoever closes a chest there tells the crew what is in it, and every item taken out was a reason to begin anew: ten bots opened
     * the base's 400 boxes again every two minutes, 1,700 looks for 54 trips that took something, for six items nobody had (live, January 1).
     */
    static final long WIDE_LOOK_AGAIN = 24_000;

    /** How far from the house a chest still is one of "the chests here": as far as one from the player who says so. */
    static final int HERE = 16;

    static ClaimKey surveyKey(Cell chest) {
        return new ClaimKey(SURVEY, chest.text());
    }
    /**
     * A chest could not be walked to: the body tries something else until the stores change (someone got to
     * one), or this long when they do not (what closed the way may be outside all the job is told about).
     */
    static final long UNREACHABLE = 200;
    /** Slots a load leaves free for what breaking blocks drops. */
    static final int SPARE_SLOTS = 2;
    /**
     * Spare blocks a body carries to stand on (a step up, a gap bridged, a way off a roof), beyond what the job places:
     * half a stack, as a player keeps some dirt or cobble in the hotbar while building.
     */
    static final int FOOTHOLD_STOCK = 32;
    /** Below this many spare footholds the body tops them up to {@link #FOOTHOLD_STOCK} at the chests. */
    static final int FOOTHOLD_LOW = 8;
    /** What serves as footholds, best first: dirt is worth least, then cobble, then netherrack. */
    static final List<String> FOOTHOLD_ITEMS = List.of("minecraft:dirt", "minecraft:cobblestone", "minecraft:netherrack");

    private final Crew crew;
    private final Regions regions = new Regions();
    private final Floors floors = new Floors();
    /** What each running fetch is to bring back: spoken for, though nobody carries it yet. */
    private final Map<String, Map<String, Integer>> underway = new HashMap<>();
    /** What each body on such a round takes out of which box; those not {@link #underway} are over. */
    private final Map<String, Map<Cell, Map<String, Integer>>> rounds = new HashMap<>();
    /** Whose last round brought nothing, and until when it makes no other: the boxes change all the time on a site of ten bodies, its bag does not. */
    private final Map<String, Long> inVain = new HashMap<>();
    /** Bodies the stall rule stopped, putting their load away: they take nothing on any more. */
    private final Set<String> leaving = new HashSet<>();
    /**
     * Bodies out on a gather errand for what nobody has: off the site, they neither own ground nor pay for cells until
     * they are back, so a refill of the chests meanwhile goes to whoever is still building.
     */
    private final Set<String> away = new HashSet<>();
    /** The load (or gift) that last achieved nothing, with the stores as they were then. */
    private final Map<String, List<Object>> futile = new HashMap<>();
    private final Map<String, NoWay> unreachable = new HashMap<>();
    /** Chests a body failed to use, with the tick of the last failure (a chest is named unreachable while it stays unread). */
    private final Map<Cell, Long> unreachableChests = new TreeMap<>();

    private record NoWay(long until, List<Object> stores) {}

    private Assignment assignment;
    /** The parts asked for, and those of them with something ready to do. */
    private Map<String, Parts.Part> wishes = Map.of(), live = Map.of();
    /** What the assignment was made from: the work itself (never changed, so the same object is the same work) and the rest. */
    private Crew.Work assigned;
    private List<Object> key;
    /** How long after the chests were last read they are looked into again: doubles with each look that found nothing new. */
    private long lookInterval = LOOK_AGAIN;
    /** Nobody looks round for more chests before this tick. */
    private long nextRound;
    /** The job's first tick: what a chest held before that is hearsay. */
    private long began;

    /** The job starts at {@code tick}. */
    void begins(long tick) {
        began = tick;
        // "the materials are in the chests here": so is what a person puts into one by the house from now on
        if (crew.ctx.chests() != ChestView.NONE) crew.ledger().stock().welcome(crew.ctx.ledger().jobId(), this::here);
    }

    /** The job is over: what a person puts into a chest is theirs again. */
    void ends() {
        crew.ledger().stock().farewell(crew.ctx.ledger().jobId());
    }

    /** A chest at the cell is one of "the chests here": near the house, no furniture of the drawing and no other job's. */
    private boolean here(Cell c) {
        return BuildBoard.box(crew.board.template()).near(c, HERE) && crew.board.index(c) < 0 && !crew.ownedByOther(c);
    }
    /** The highest the crew has placed something at; null: nothing yet. */
    private Integer highest;
    private static final int NOTHING = Integer.MIN_VALUE / 2;
    /** Blocks that stood when {@link #highest} was last looked for in vain. */
    private int seenThen;
    /** Cells of the structure still to come within a storey that make it a floor to be built, not what was left over of one. */
    private static final int A_FLOOR = 400;
    /** What there is nothing for, or nobody gets to, keeps no crew on a floor. */
    private static final Set<PlaceStatus> WAITS = Set.of(PlaceStatus.SHORT, PlaceStatus.SHORT_BELOW, PlaceStatus.DEFERRED);
    /** The work {@link #front} was last worked out from, and the height it found. */
    private Crew.Work frontOf;
    private int front;
    /** As {@link #front}, but a storey with less than {@link #A_QUARTER} of its structure to come is left with single blocks, however large it is. */
    private int furnished;
    private static final int A_QUARTER = 4;
    private Map<Integer, Integer> storeys;
    /** What the chests held when the interval was last set (with every chest read), or null. */
    private Map<String, Integer> lookStored;

    Supplies(Crew crew) {
        this.crew = crew;
    }

    // ---- who does what ----

    /** So many blocks of a height stand before it counts as built when the job is taken up. */
    private static final int A_LAYER = 8;

    /** Something was placed at {@code c}. */
    void placed(Cell c) {
        if (c.y() > highest()) highest = c.y();
    }

    /** The highest the crew has built, what stood already with it; far below everything while that is nothing. */
    private int highest() {
        // a job taken up again asks before it has seen what stands: that is no answer to keep
        int seen = highest == null || highest == NOTHING ? crew.board.count(Verdict.OK) : 0;
        if (highest == null || highest == NOTHING && seen > 2 * seenThen + A_LAYER) {
            highest = standing();
            seenThen = seen;
        }
        return highest;
    }

    /**
     * The height the work is at: the top of the lowest storey with much still to come, or the highest the crew has built where that is lower.
     * A few columns were 25 blocks ahead of a floor with 5,300 blocks to go, which then counted as left over (live tower, December 30).
     */
    int front() {
        Crew.Work work = crew.wide() ? crew.known() : null;
        if (work == null) return highest();
        if (work != frontOf) {
            frontOf = work;
            TreeMap<Integer, Integer> left = new TreeMap<>();
            for (PlaceCell p : work.plan().places()) if (p.structure() && !WAITS.contains(p.status())) left.merge(Math.floorDiv(p.cell().y(), Trips.FLOOR), 1, Integer::sum);
            front = lowest(left, A_FLOOR, Map.of());
            furnished = lowest(left, A_FLOOR, storeys());
        }
        return Math.min(front, highest());
    }

    /** The top of the lowest storey with {@code much} still to come, and a quarter of what {@code all} says it has. */
    private static int lowest(TreeMap<Integer, Integer> left, int much, Map<Integer, Integer> all) {
        return left.entrySet().stream().filter(e -> e.getValue() >= Math.max(much, all.getOrDefault(e.getKey(), 0) / A_QUARTER)).findFirst()
            .map(e -> (e.getKey() + 1) * Trips.FLOOR - 1).orElse(Integer.MAX_VALUE);
    }

    /** The blocks of the structure the drawing has on each storey. */
    private Map<Integer, Integer> storeys() {
        if (storeys == null) {
            storeys = new HashMap<>();
            for (int i = 0; i < crew.board.size(); i++) {
                if (States.isStructure(crew.board.target(i))) storeys.merge(Math.floorDiv(crew.board.cell(i).y(), Trips.FLOOR), 1, Integer::sum);
            }
        }
        return storeys;
    }

    /**
     * The floors under this height are left with single blocks of their structure: they are furnished and glazed while the crew's front is two
     * storeys on. For a house the order of all the structure before any detail is right; the live tower held 46,000 blocks of 34 floors back for
     * its roof, and ten bots went about for the few that were not (December 30). Of 4,800 blocks of one storey 850 were left that nobody got to
     * or that hung on those: they held 14,000 panes and details over them back in the same way, with the roof on (December 31).
     */
    int finished() {
        front();
        int at = Math.min(furnished, highest());
        if (frontOf == null || at <= NOTHING) return Integer.MIN_VALUE;
        // no storey is left with much, up to the roof: nothing waits any more
        return furnished == Integer.MAX_VALUE && highest() >= storeys().entrySet().stream().filter(e -> e.getValue() >= A_FLOOR).mapToInt(Map.Entry::getKey).max().orElse(0) * Trips.FLOOR ? Integer.MAX_VALUE : at - 2 * Trips.FLOOR;
    }

    private int standing() {
        Map<Integer, Integer> built = new TreeMap<>(Comparator.reverseOrder());
        for (int i = 0; i < crew.board.size(); i++) {
            if (crew.board.verdictAt(i) == Verdict.OK && States.isStructure(crew.board.target(i))) built.merge(crew.board.cell(i).y(), 1, Integer::sum);
        }
        return built.entrySet().stream().filter(e -> e.getValue() >= A_LAYER).findFirst().map(Map.Entry::getKey).orElse(NOTHING);
    }

    /** The cell is on the floors that are going up, which all the bodies work at. */
    private boolean beside(String id, Cell c) {
        return floors.shared() ? id.equals(floors.owner(c.y())) : !Trips.leftOver(c.y(), front());
    }

    /** Whose part the cell is in, or null. */
    String owner(Cell c) {
        return crew.parts.owner(c, floors.shared() ? floors.owner(c.y()) : regions.owner(Column.of(c)), live);
    }

    /** The part of the build each body at work has, in words; empty while one body has it all. */
    Map<String, String> parts() {
        Map<String, String> out = new LinkedHashMap<>();
        if (assigned == null) return out;
        Map<String, Map<Column, Integer>> ground = new HashMap<>();
        assigned.left().forEach((column, n) -> {
            String owner = regions.owner(column);
            if (owner != null) ground.computeIfAbsent(owner, k -> new HashMap<>()).put(column, n);
        });
        for (String id : crew.members().keySet()) {
            if (!onSite(id)) continue;
            Parts.Part asked = live.get(id);
            String words = asked != null ? asked.words() : floors.shared() ? floors.words(id) : crew.members().size() < 2 ? null : crew.parts.words(ground.getOrDefault(id, Map.of()));
            if (words != null) out.put(id, words);
        }
        return out;
    }

    /** On a wide site a bot is given other ground at most this often: it has a bag full for the ground it has. */
    private static final int CUT_AGAIN = 600;
    /** What can go in now counts for so many of what comes after it. */
    private static final int NOW = 10;
    private Crew.Work nowOf;
    private Map<Column, Integer> now = Map.of();

    /**
     * What there is to do on each column of a wide site, by which the ground is shared out. All that is left on it was the measure, the windows
     * of forty floors that are held back to the end and the floors nobody gets to yet among it: a platform with most of what could go in at the
     * time was one bot's, and nine went about for single blocks (live tower, December 30).
     */
    private Map<Column, Integer> now(Crew.Work work) {
        if (work == nowOf) return now;
        nowOf = work;
        int front = front();
        Map<Column, Integer> out = new LinkedHashMap<>();
        for (PlaceCell p : work.plan().places()) {
            if (p.status() != PlaceStatus.READY && (!p.structure() || Trips.leftOver(p.cell().y(), front))) continue;
            int counts = p.status() == PlaceStatus.READY ? NOW : p.status() == PlaceStatus.GATED || p.status() == PlaceStatus.ABOVE_LAYER ? 1 : 0;
            if (counts > 0) out.merge(Column.of(p.cell()), counts, Integer::sum);
        }
        now = out.isEmpty() ? work.left() : out;
        return now;
    }

    private Crew.Work readyOf;
    private NavigableMap<Integer, Integer> ready = new TreeMap<>();

    /** How much can go in now at each height. */
    private NavigableMap<Integer, Integer> ready(Crew.Work work) {
        if (work == readyOf) return ready;
        readyOf = work;
        ready = new TreeMap<>();
        for (BuildTask t : work.pool().tasks()) if (!t.reachOnly()) ready.merge(t.cell().y(), 1, Integer::sum);
        return ready;
    }

    /** Who pays for which cell, worked out again when anything it depends on changed. */
    Assignment assignment(Crew.Work work, long tick) {
        Map<String, Cell> at = new LinkedHashMap<>();
        Map<String, Map<String, Integer>> purses = new LinkedHashMap<>();
        crew.members().forEach((id, b) -> {
            if (!onSite(id) || crew.keptIn(id)) return;
            at.put(id, b.pose().cell());
            purses.put(id, b.inventory().counts());
        });
        boolean cut = crew.wide() && crew.phase() == Phase.STRUCTURE ? regions.update(at, now(work), crew.phase(), tick, CUT_AGAIN)
            : regions.update(at, work.left(), crew.phase(), tick);
        if (crew.wide()) cut |= floors.update(at, crew.phase() == Phase.STRUCTURE || crew.phase() == Phase.DETAILS ? ready(work) : new TreeMap<>(), tick, CUT_AGAIN);
        Map<String, Integer> stored = crew.ledger().stored();
        if (work != assigned || !crew.parts.wishes().equals(wishes)) {
            wishes = crew.parts.wishes();
            live = crew.parts.live(work.pool().tasks().stream().filter(t -> !t.reachOnly()).map(BuildTask::cell).toList(), at.keySet());
        }
        List<Object> now = List.of(purses, Map.copyOf(underway), Map.copyOf(stored), unopened(), live, crew.wide() ? front() : 0);
        if (assignment != null && !cut && work == assigned && now.equals(key)) return assignment;
        Map<String, Map<String, Integer>> spoken = new LinkedHashMap<>();
        purses.forEach((id, held) -> {
            Map<String, Integer> all = new HashMap<>(held);
            underway.getOrDefault(id, Map.of()).forEach((item, n) -> {
                int coming = n - held.getOrDefault(item, 0);
                if (coming <= 0) return;
                all.merge(item, coming, Integer::sum);
                stored.computeIfPresent(item, (k, have) -> have > coming ? have - coming : null);
            });
            spoken.put(id, all);
        });
        assignment = Assignment.of(work.wants(), spoken, this::owner, stored, unopened(), crew.wide() ? this::beside : null);
        assigned = work;
        key = now;
        return assignment;
    }

    /**
     * The body is to do the task: its cell is paid by this body, or costs nothing and lies in its part, or on the floor it is
     * at while the one whose part it is in is at another.
     */
    boolean mine(Assignment a, BuildTask t, String id) {
        if (t.kind() == BuildTask.Kind.SCAFFOLD) {
            String owner = crew.scaffolding.ownerOf(t.cell());
            return owner == null || owner.equals(id);
        }
        Assignment.Due d = a.due(t.cell());
        if (d != null && !t.cost().isEmpty()) return d.body().equals(id);
        String o = owner(t.cell());
        // on a wide site it is done by whoever is on that floor
        return o == null || o.equals(id) || crew.wide() && !Trips.far(crew.members().get(id).pose().cell(), t.cell());
    }

    /** Unassigned work can be taken even when its column belongs to someone else. */
    boolean canHelp(Assignment a, BuildTask task, String id) {
        return !mine(a, task, id) && a.due(task.cell()) == null;
    }

    /**
     * A body with nothing to do does another's cell with what it carries: the other, with the same items in
     * hand, gets a cell of this one's in return. Held apart they waited for each other: three bodies built
     * a hut slower than one, two of them standing by with planks while the third walked to each end of a wall.
     */
    boolean canTrade(Assignment a, BuildTask task, Body body) {
        Assignment.Due d = a.due(task.cell());
        return d != null && !d.body().equals(body.id()) && !task.cost().isEmpty()
            && a.canSpare(body.id(), task.cost(), body.inventory().counts());
    }

    /** Some chest of the crew has not been read (or is doubted), or a body still carries full boxes: what is in there may be hoped for. */
    boolean unopened() {
        return crew.boxesCarried() && !crew.haul.up() || !crew.ledger().containers().stream().allMatch(CrewStock.Container::known);
    }

    // ---- loads ----

    /**
     * What {@code body} should go and fetch, as totals to carry; empty when it needs nothing or nothing it
     * needs can be had. {@code ahead}: also what cannot go in yet (the details while structure is left).
     */
    Map<String, Integer> load(Body body, Assignment a, boolean ahead, long tick) {
        String id = body.id();
        if (waitsForChest(id, tick)) return Map.of();
        Map<String, Integer> carried = keptCarried(body);
        int frag = fragmentation(body);
        // On a wide site it climbs all day, and a bag filled up with blocks had no slot left for what it climbs by: ten
        // bodies built a tower without a single scaffold on them, 1,551 in the boxes (live, December 30).
        if (crew.wide() && scaffoldIsTheStock(body)) scaffolding(body, Map.of()).forEach((item, n) -> carried.merge(item, n, Math::max));
        Predicate<Map<String, Integer>> fits = items -> fits(carried, frag, items);
        // One visit takes it all: what the chests hold and, on top of it, what the crafting table can make of what
        // they hold of the cells nobody can pay (Python's refill took the whole phase's bill, not the next cell's).
        // (on a wide site it goes round the boxes for what it can place, {@link #round}, once they are all read)
        Map<String, Integer> stored = !ahead && crew.wide() && crew.ledger().containers().stream().allMatch(CrewStock.Container::known) ? Map.of() : a.load(id, ahead, fits);
        Map<String, Integer> want = crafted(id, a, ahead && !a.carriesLater(id), stored, fits, tick);
        if (!ahead && crew.wide() && !want.isEmpty()) want = worthTheWay(body, a, want, frag, fits);
        if (want.isEmpty()) want = tool(body);
        String helper = crew.rails.lacks(body);
        if (helper != null) {
            want = new LinkedHashMap<>(want);
            want.merge(helper, 1, Math::max);
        }
        want = new LinkedHashMap<>(crew.ledger().share(id, want, tick));
        if (!ahead && crew.haul.up(tick)) {
            want = atHand(body, want);
            Map<String, Integer> near = near(front());
            var facts = crew.ledger().facts();
            want = byTheStack(want, body.inventory().counts(), near, crew.ledger().stored(), crew.whole().unbuilt(), facts::stackSize, fits);
        }
        // Scaffolding rides a visit the job calls for, never one of its own (Python's _scaffold_topup rode the restock):
        // on its own it took all three bodies off a site's open fills together, their dirt still in hand.
        if (!want.isEmpty() || !scaffoldIsTheStock(body)) want.putAll(footholds(body, want, tick));
        boolean lacks = want.entrySet().stream().anyMatch(e -> !body.inventory().has(e.getKey(), e.getValue()));
        return lacks && canAsk(id, want) ? want : Map.of();
    }

    /**
     * The round of the boxes that is worth most to {@code body} on a wide site, for what can go in now ({@link Tour}); {@link Tour#NONE}: the
     * boxes have nothing for that, or it was just there in vain. What it holds of the kinds it can place now stays in its bag: a bot spent 1,250
     * ticks on 384 panes, put them all back into a box and set out for something else (the live tower in the simulator, December 31).
     *
     * @param ready what can go in at once: the round is for that alone while there is any. One bot made five rounds in a row for blocks whose
     *              ground was still missing, and placed none of them
     */
    Tour round(Body body, Assignment a, Set<Cell> ready, long tick) {
        String id = body.id();
        if (!crew.wide() || waitsForChest(id, tick) || tick < inVain.getOrDefault(id, 0L)) return Tour.NONE;
        List<Want> next = a.fetches(id).stream().filter(w -> !w.later()).toList();
        List<Want> now = next.stream().filter(w -> ready.contains(w.cell())).toList(), cells = now.isEmpty() ? next : now;
        if (cells.isEmpty()) return Tour.NONE;
        var facts = crew.ledger().facts();
        Set<String> used = new HashSet<>();
        for (Want w : cells) used.addAll(w.cost().keySet());
        Map<String, Integer> places = new HashMap<>();
        for (Want w : a.placeable(id)) if (now.isEmpty() || ready.contains(w.cell())) w.cost().forEach((item, n) -> places.merge(item, n, Integer::sum));
        List<String> full = Unpack.boxes(crew, body);
        Map<String, Integer> kept = new TreeMap<>(), held = new TreeMap<>();
        body.inventory().counts().forEach((item, n) -> {
            // of the ground it dug it keeps some to climb on: 1,500 dirt from the hole were 24 of a bag's slots, and the hall in it takes 60 kinds of parts
            if (SiteRules.FILLERS.contains(item)) held.put(item, Math.min(n, Math.max(GROUND_KEPT, places.getOrDefault(item, 0))));
            else if (Items.essential(item, facts) || full.contains(item)) kept.put(item, n);
            else if (used.contains(item)) held.put(item, n);
            else if (places.containsKey(item)) held.put(item, Math.min(n, places.get(item)));
        });
        if (scaffoldIsTheStock(body)) scaffolding(body, Map.of()).forEach((item, n) -> kept.merge(item, n, Math::max));
        Map<Cell, Map<String, Integer>> spoken = new HashMap<>();
        rounds.forEach((other, from) -> {
            if (!other.equals(id) && underway.containsKey(other)) from.forEach((c, items) -> items.forEach((item, n) ->
                spoken.computeIfAbsent(c, k -> new HashMap<>()).merge(item, n, Integer::sum)));
        });
        List<Cell> shut = unreachableChests();
        List<Tour.Box> boxes = new ArrayList<>();
        for (CrewStock.Container c : crew.ledger().containers()) {
            if (!c.known() || shut.contains(c.cell())) continue;
            Map<String, Integer> holds = new TreeMap<>(), taken = spoken.getOrDefault(c.cell(), Map.of());
            for (String item : c.contents().keySet()) {
                int n = used.contains(item) ? crew.ledger().available(c.cell(), item, id, tick) - taken.getOrDefault(item, 0) : 0;
                if (n > 0) holds.put(item, n);
            }
            if (!holds.isEmpty()) boxes.add(new Tour.Box(c.cell(), holds));
        }
        int frag = fragmentation(body);
        Tour t = Tour.best(cells, held, body.pose().cell(), boxes, items -> fits(kept, frag, items));
        return t.none() || gain(body, t.want()) == 0 || !canAsk(id, t.want()) ? Tour.NONE : t;
    }

    /** Blocks a load on a wide site has to bring, or it is no trip of its own while the bag is full of other things. */
    private static final int WORTH = 64;

    /**
     * On a wide site the way to the boxes is a minute long. A bag full of what goes in floors higher up had room for one
     * block at a time, and bots came for each (live tower, December 30: 251 of 378 visits moved two things or fewer). Such a
     * bag is packed anew where that brings twice as much: what goes in next, and what goes in later back into the box. Where
     * neither brings enough the body does with what it has; empty then.
     */
    private Map<String, Integer> worthTheWay(Body body, Assignment a, Map<String, Integer> want, int frag, Predicate<Map<String, Integer>> fits) {
        int brings = gain(body, want);
        Map<String, Integer> all = a.refill(body.id(), items -> true);
        if (fits.test(all)) return want; // it is all there is to bring: the room is not what keeps it small
        Map<String, Integer> kept = new TreeMap<>();
        List<String> boxes = Unpack.boxes(crew, body);
        body.inventory().counts().forEach((item, n) -> {
            if (Items.essential(item, crew.ledger().facts()) || boxes.contains(item)) kept.put(item, n);
        });
        if (scaffoldIsTheStock(body)) scaffolding(body, Map.of()).forEach((item, n) -> kept.merge(item, n, Math::max));
        Map<String, Integer> anew = a.refill(body.id(), items -> fits(kept, frag, items));
        if (gain(body, anew) >= Math.max(WORTH, 2 * brings)) return anew;
        return brings >= WORTH ? want : Map.of();
    }

    /** Blocks the boxes round its floor have to give, or the body goes on to those far below. */
    private static final int AT_HAND = 16;

    /**
     * Of what a body high up is to fetch, what the boxes round the floor it is at hold, while that is worth a visit. The tour went on
     * to every box that had a few of something: 30 blocks down for eleven of a kind, with a bagful for the floor in hand, and
     * 40% of the crew's walking was that (live tower, December 30).
     */
    private Map<String, Integer> atHand(Body body, Map<String, Integer> want) {
        Map<String, Integer> near = near(front());
        Map<String, Integer> out = new LinkedHashMap<>();
        want.forEach((item, n) -> {
            int there = Math.min(n, body.inventory().count(item) + near.getOrDefault(item, 0));
            if (there > 0) out.put(item, there);
        });
        return gain(body, out) >= AT_HAND ? out : want;
    }

    /** What the boxes about the height of {@code floor} hold. */
    private Map<String, Integer> near(int floor) {
        Map<String, Integer> near = new HashMap<>();
        for (CrewStock.Container c : crew.ledger().containers()) {
            if (Math.abs(c.cell().y() - floor) < Haul.UP) c.contents().forEach((item, n) -> near.merge(item, n, Integer::sum));
        }
        return near;
    }

    /**
     * The load with each item that no box near its floor has enough of filled up to a stack, as far as there is one, the build still takes it and
     * the bag has room. Bots went 130 blocks down for two planks out of 231, and the next floor sent the next one for two more (live tower,
     * December 30).
     */
    static Map<String, Integer> byTheStack(Map<String, Integer> want, Map<String, Integer> held, Map<String, Integer> near, Map<String, Integer> stored,
                                           Map<String, Integer> unbuilt, ToIntFunction<String> size, Predicate<Map<String, Integer>> fits) {
        Map<String, Integer> out = new LinkedHashMap<>(want);
        want.forEach((item, n) -> {
            int has = held.getOrDefault(item, 0);
            if (n <= has + near.getOrDefault(item, 0)) return;
            int most = Math.min(has + stored.getOrDefault(item, 0), unbuilt.getOrDefault(item, 0));
            int full = Math.min(most, Math.ceilDiv(n, size.applyAsInt(item)) * size.applyAsInt(item));
            if (full <= n) return;
            out.put(item, full);
            if (!fits.test(out)) out.put(item, n);
        });
        return out;
    }

    /** How many things the load brings that the body has not got. */
    private static int gain(Body body, Map<String, Integer> want) {
        int n = 0;
        for (Map.Entry<String, Integer> e : want.entrySet()) n += Math.max(0, e.getValue() - body.inventory().count(e.getKey()));
        return n;
    }

    private Map<String, Integer> keptCarried(Body body) {
        var facts = crew.ledger().facts();
        Map<String, Integer> need = crew.ledger().need();
        Map<String, Integer> out = new TreeMap<>();
        body.inventory().counts().forEach((item, n) -> {
            if (Items.essential(item, facts) || need.containsKey(item)) out.put(item, n);
        });
        return out;
    }

    private int fragmentation(Body body) {
        int occupied = SupplyRules.INVENTORY_SLOTS - body.inventory().freeSlots();
        return Math.max(0, occupied - crew.ledger().facts().slots(body.inventory().counts()));
    }

    private boolean fits(Map<String, Integer> carried, int frag, Map<String, Integer> items) {
        Map<String, Integer> all = new HashMap<>(carried);
        items.forEach((item, n) -> all.merge(item, n, Math::max));
        return crew.ledger().facts().slots(all) + frag <= SupplyRules.INVENTORY_SLOTS - SPARE_SLOTS - (crew.haul.up() ? Haul.MOST : 0);
    }

    /**
     * The footholds {@code body} should carry, as the total of one item to hold (what it is to carry for the job,
     * {@code want}, plus the spare), or empty. Scaffolding first: when it holds some or the chests do, that is the
     * stock, topped up to its share once at half ({@link #scaffolding}). Else dirt or cobble, or empty: it carries
     * {@link #FOOTHOLD_LOW} or more spare already, the chests hold nothing to stand on beyond what the job places, or
     * the load would not fit. Spare is what it holds of a foothold item beyond the job's remaining need of it. Dirt is
     * taken before the job's own blocks: a cobble house takes dirt along while there is any. Asked again at the chests
     * (a chest is read only once opened), so the first trip of a build brings them along.
     */
    Map<String, Integer> footholds(Body body, Map<String, Integer> want, long tick) {
        if (scaffoldIsTheStock(body)) {
            Map<String, Integer> out = scaffolding(body, want);
            Map<String, Integer> all = new HashMap<>(want);
            all.putAll(out);
            return out.isEmpty() || !fits(keptCarried(body), fragmentation(body), all) ? Map.of() : out;
        }
        Map<String, Integer> reserve = crew.craftingReserve();
        Integer low = lowOnFootholds(body, reserve);
        if (low == null) return Map.of();
        int spare = low;
        var held = body.inventory();
        Map<String, Integer> need = crew.ledger().need();
        Map<String, Integer> stored = crew.ledger().stored();
        String best = null;
        int surplus = 0;
        for (String item : FOOTHOLD_ITEMS) {
            // on its way to one body for a chest it fills: another would take what is over again and again, and what
            // that one holds counts for the job, so the first never got its own together
            if (assignment != null && assignment.collected(item)) continue;
            int carried = 0;
            for (Body m : crew.members().values()) carried += m.inventory().count(item);
            int required = need.getOrDefault(item, 0) + reserve.getOrDefault(item, 0);
            int left = stored.getOrDefault(item, 0) - Math.max(0, required - carried);
            if (left <= 0) continue;
            boolean bestNeeded = best != null && (need.containsKey(best) || reserve.containsKey(best));
            boolean itemNeeded = need.containsKey(item) || reserve.containsKey(item);
            if (best == null || bestNeeded && !itemNeeded) {
                best = item;
                surplus = left;
            }
        }
        if (best == null) return Map.of();
        // What the job has this body place of it; a want that already holds the spare counts only that part.
        int part = need.containsKey(best) && want.containsKey(best)
            ? crew.ledger().share(body.id(), Map.of(best, want.get(best)), tick).getOrDefault(best, 0) : 0;
        int base = Math.max(held.count(best), part);
        Map<String, Integer> out = Map.of(best, base + Math.min(FOOTHOLD_STOCK - spare, surplus));
        Map<String, Integer> all = new HashMap<>(want);
        all.putAll(out);
        return fits(keptCarried(body), fragmentation(body), all) ? out : Map.of();
    }

    /**
     * A body short of footholds goes for them before it works on, as a player tops up the dirt in hand, from the chests
     * that hold some. With {@code look} (it has nothing else to fetch), else it looks into the nearest unopened chest:
     * it may hold some. Null when it carries enough, scaffolding is its stock, or no chest has or may have any to spare.
     * Scaffolding is topped up only on a visit the body makes anyway ({@link #footholds} on every load, and a tower's
     * own load), never by a trip of its own: Python's _scaffold_topup rode the restock and the scaffolding stage.
     */
    Scout.Move footholdTrip(Body body, Cell feet, Zone zone, boolean look, long tick) {
        if (scaffoldIsTheStock(body) || lowOnFootholds(body, crew.craftingReserve()) == null) return null;
        Map<String, Integer> want = footholds(body, Map.of(), tick);
        if (!want.isEmpty()) {
            boolean lacks = want.entrySet().stream().anyMatch(e -> !body.inventory().has(e.getKey(), e.getValue()));
            return lacks && canAsk(body.id(), want) ? new Scout.Load(zone, want, true) : null;
        }
        if (!look || waitsForChest(body.id(), tick)) return null;
        // a chest it could not get to is no place to look for them: the job's own fetches judge those
        List<Cell> unreachable = unreachableChests();
        return crew.ledger().containers().stream().filter(c -> !c.known()).map(CrewStock.Container::cell)
            .filter(c -> !unreachable.contains(c))
            .filter(c -> !crew.claims().heldByOther(ClaimKey.container(c), body.id(), tick))
            .filter(c -> !crew.claims().heldByOther(surveyKey(c), body.id(), tick))
            .min(Comparator.comparingLong(feet::distanceSquared).thenComparing(c -> c)).map(Scout.Survey::new).orElse(null);
    }

    /** Scaffolding is the temporary block whenever there is any, held or in the chests: then no dirt or cobble is taken. */
    private boolean scaffoldIsTheStock(Body body) {
        return body.inventory().count(ScaffoldPlans.ITEM) > 0 || crew.ledger().stored().getOrDefault(ScaffoldPlans.ITEM, 0) > 0;
    }

    /**
     * The scaffolding {@code body} should hold, as a total (at least what {@code want} already asks of it), or empty when
     * it holds over half its share ({@link SupplyRules#scaffoldTopup}, Python's _scaffold_topup) or the chests have none.
     */
    private Map<String, Integer> scaffolding(Body body, Map<String, Integer> want) {
        int stored = crew.ledger().stored().getOrDefault(ScaffoldPlans.ITEM, 0);
        Map<String, Integer> take = SupplyRules.scaffoldTopup(body.inventory(), stored, scaffoldShare());
        if (take.isEmpty()) return Map.of();
        int hold = body.inventory().count(ScaffoldPlans.ITEM) + take.get(ScaffoldPlans.ITEM);
        return Map.of(ScaffoldPlans.ITEM, Math.max(hold, want.getOrDefault(ScaffoldPlans.ITEM, 0)));
    }

    /** One staying body's share of the crew's scaffolding, in the chests and carried ({@link SupplyRules#scaffoldShare}). */
    int scaffoldShare() {
        int total = crew.ledger().stored().getOrDefault(ScaffoldPlans.ITEM, 0), bodies = 0;
        for (var m : crew.members().entrySet()) {
            if (!onSite(m.getKey())) continue;
            bodies++;
            total += m.getValue().inventory().count(ScaffoldPlans.ITEM);
        }
        return SupplyRules.scaffoldShare(total, bodies);
    }

    /** How many spare footholds {@code body} carries when that is under {@link #FOOTHOLD_LOW}; null when it has enough. */
    private Integer lowOnFootholds(Body body, Map<String, Integer> reserve) {
        var held = body.inventory();
        Map<String, Integer> need = crew.ledger().need();
        int spare = 0;
        for (String item : FOOTHOLD_ITEMS) {
            int kept = need.getOrDefault(item, 0) + reserve.getOrDefault(item, 0);
            spare += Math.max(0, held.count(item) - kept);
        }
        return spare >= FOOTHOLD_LOW ? null : spare;
    }

    /** The tool the breaks need and no body carries: one body goes for it, from the chests or the crafting table. */
    private Map<String, Integer> tool(Body body) {
        String tool = crew.wantedTool();
        return tool == null || body.inventory().has(tool, 1) ? Map.of() : Map.of(tool, 1);
    }

    boolean canAsk(String id, Map<String, Integer> want) {
        return !state(want).equals(futile.get(id));
    }

    /**
     * {@code base}, the load the chests give, and on top of it the cells of this body's part that nobody can pay for
     * but crafting can make from what is left, as many (kind by kind, in build order) as fit the inventory and can be
     * made together with all of it; only once every chest has been seen (an unopened one may hold the thing itself).
     * The one load is the one trip: the body crafts at the chests what they could not give.
     */
    private Map<String, Integer> crafted(String id, Assignment a, boolean ahead, Map<String, Integer> base,
                                         Predicate<Map<String, Integer>> fits, long tick) {
        Map<String, Integer> out = new LinkedHashMap<>(base);
        if (unopened() || crew.boxesCarried()) return out; // what is on its way up in a box is not made out of something else
        Map<Map<String, Integer>, Integer> kinds = new LinkedHashMap<>();
        for (Want w : a.unpaid(id)) if (ahead || !w.later()) kinds.merge(w.cost(), 1, Integer::sum);
        kinds.forEach((cost, cells) -> {
            int low = 0, high = cells;
            while (low < high) { // the most cells of this kind that fit and whose items can be made
                int mid = (low + high + 1) / 2;
                Map<String, Integer> with = plus(out, cost, mid);
                boolean room = fits.test(with) || out.isEmpty() && mid == 1; // the first cell is always taken
                if (room && crew.ledger().cannotGet(id, with, tick).isEmpty()) low = mid;
                else high = mid - 1;
            }
            if (low > 0) {
                Map<String, Integer> with = plus(out, cost, low);
                out.clear();
                out.putAll(with);
            }
        });
        return out;
    }

    private static Map<String, Integer> plus(Map<String, Integer> base, Map<String, Integer> cost, int times) {
        Map<String, Integer> out = new LinkedHashMap<>(base);
        cost.forEach((item, n) -> out.merge(item, n * times, Integer::sum));
        return out;
    }

    /** The body sets out with this errand. */
    void begin(String id, Map<String, Integer> want, Map<Cell, Map<String, Integer>> from) {
        rounds.put(id, from);
        underway.put(id, Map.copyOf(want));
    }

    /** The errand is over; {@code gained} false: {@code want} is not asked for again while the stores stay as they are. */
    void end(String id, Map<String, Integer> want, boolean gained, long tick) {
        if (underway.remove(id) != null && !gained && !rounds.getOrDefault(id, Map.of()).isEmpty()) inVain.put(id, tick + LOOK_AGAIN);
        if (gained) {
            futile.remove(id);
            lookInterval = LOOK_AGAIN;
        } else {
            futile.put(id, state(want));
        }
    }

    /** The errand was dropped for a stop that took the body: nothing is learned from it (not futile, not unreachable). */
    void dropped(String id) {
        underway.remove(id);
    }

    /** The errand ended because no chest could be reached. */
    void unreachable(String id, long tick) {
        underway.remove(id);
        unreachable.put(id, new NoWay(tick + UNREACHABLE, state(Map.of())));
    }

    /** The wait key of the body's errands: its way to the chests crosses another job's cells. */
    static String waitKey(String id) {
        return "chests:" + id;
    }

    /**
     * The body's way to the chests crosses {@code cells} of another running job: it waits on that job, and asks again
     * the moment the job ends or its cells change. False when no job owns them any more (try again at once).
     */
    boolean waitOnOthers(String id, Collection<Cell> cells) {
        return crew.waits.add(waitKey(id), cells, () -> retry(id));
    }

    /** What the body asked for is asked again, whatever the stores held when it was refused. */
    void retry(String id) {
        futile.remove(id);
        unreachable.remove(id);
    }

    /** A body could not use {@code chest} at {@code tick} (no way to it): what it holds is not known from this. */
    void unreachableChest(Cell chest, long tick) {
        unreachableChests.merge(chest, tick, Math::max);
    }

    /**
     * The chests the job could not use and has not been able to read since, in cell order. A chest that is
     * read afterwards (by any body of the crew) is reachable again and drops out.
     */
    List<Cell> unreachableChests() {
        List<Cell> out = new ArrayList<>();
        unreachableChests.forEach((cell, tick) -> {
            var box = crew.ledger().container(cell);
            if (box.isPresent() && (!box.get().known() || box.get().seenTick() <= tick)) out.add(cell);
        });
        return out;
    }

    /** This body could not get to a chest, and nothing has changed in them since. */
    boolean waitsForChest(String id, long tick) {
        if (crew.waits.has(waitKey(id))) return true; // behind another job's cells: no timer, its end or change lifts it
        NoWay no = unreachable.get(id);
        return no != null && tick < no.until() && no.stores().equals(state(Map.of()));
    }

    /**
     * The chests a waiting body may look into again: at once those last read before the job began (the crew remembers
     * them from another day, and who has filled them since is not known), else every read one it can get to, once the
     * last of them was read {@link #lookInterval} ago, and none before. Looked into together: one after another every
     * 200 ticks kept the crew walking to empty chests.
     */
    List<Cell> old(long tick) {
        restartLooks();
        List<Cell> unreachable = unreachableChests();
        List<CrewStock.Container> read = crew.ledger().containers().stream()
            .filter(c -> c.known() && !unreachable.contains(c.cell())).toList();
        List<Cell> remembered = read.stream().filter(c -> c.seenTick() < began).map(CrewStock.Container::cell).toList();
        // on a wide site that was all 400 boxes of the base after each restart, eight minutes for ten bots (live, January 1)
        if (!remembered.isEmpty() && !crew.wide()) return remembered;
        long last = read.stream().mapToLong(CrewStock.Container::seenTick).max().orElse(Long.MAX_VALUE);
        if (read.isEmpty() || tick - last < (crew.wide() ? WIDE_LOOK_AGAIN : lookInterval)) return List.of();
        return read.stream().map(CrewStock.Container::cell).toList();
    }

    /** The chests hold something else than at the last look (all of them read): the next look is as soon as ever. */
    private void restartLooks() {
        if (unopened()) return; // a chest being looked into again holds nothing known: no change to judge by
        Map<String, Integer> stored = crew.ledger().stored();
        if (stored.equals(lookStored)) return;
        lookStored = stored;
        lookInterval = LOOK_AGAIN;
    }

    Cell surveyChest(String id, Cell feet, long tick) {
        if (waitsForChest(id, tick)) return null;
        List<Cell> unreachable = unreachableChests();
        return crew.ledger().containers().stream().filter(c -> !c.known())
            .map(CrewStock.Container::cell)
            .filter(c -> !unreachable.contains(c))
            .filter(c -> !crew.claims().heldByOther(ClaimKey.container(c), id, tick))
            .filter(c -> !crew.claims().heldByOther(surveyKey(c), id, tick))
            .min(Comparator.comparingLong(feet::distanceSquared).thenComparing(c -> c)).orElse(null);
    }

    private List<Object> state(Map<String, Integer> want) {
        return List.of(Map.copyOf(want), crew.ledger().stored(), unopened());
    }

    // ---- handing over and putting away ----

    /**
     * What {@code body} should leave in a chest for others: its part of cells that another body, holding more of them,
     * is to do (the bodies and chests hold their items between them). A body that has nothing to place takes a share of
     * what a teammate carries by hand-off instead ({@link Shares}), for which it need not have the same items.
     */
    Map<String, Integer> gift(Body body, Assignment a) {
        return storable(body.id(), new TreeMap<>(a.gives(body.id())));
    }

    /**
     * The body can be handed {@code items} by a teammate: all it holds now (junk too) and what it is given fit in its
     * slots, with {@link #SPARE_SLOTS} left for what breaking drops. A chest trip counts only what the job keeps
     * ({@link #fits}) as the junk is put away at the chest first ({@link #leftovers}); a hand-off passes no chest, so what
     * the body carries stays in its slots (the Python refill sized loads by the real slots used, {@code _slots_used_real}).
     */
    boolean canHold(Body body, Map<String, Integer> items) {
        Map<String, Integer> all = new HashMap<>(body.inventory().counts());
        items.forEach((item, n) -> all.merge(item, n, Integer::sum));
        return crew.ledger().facts().slots(all) + fragmentation(body) <= SupplyRules.INVENTORY_SLOTS - SPARE_SLOTS;
    }

    /**
     * What a body on a wide site with its bag full to the last slot puts back into a box to have room for scaffolds: a stack or two of
     * what the cells it does next need least of, the glass of the whole height first. With 36 stacks of blocks on each of ten bodies
     * they took their old towers down, could not pick the pieces up, and 180 were gone in five minutes (live tower, December 30).
     */
    Map<String, Integer> room(Body body, Assignment a) {
        if (!crew.wide() || crew.phase() != Phase.STRUCTURE || crew.hasRoom(body.inventory(), ScaffoldPlans.ITEM) || !roomInABox()) return Map.of();
        Map<String, Integer> next = a.refill(body.id(), load -> true);
        List<String> boxes = Unpack.boxes(crew, body);
        String least = null;
        int most = 0;
        for (Map.Entry<String, Integer> e : new TreeMap<>(body.inventory().counts()).entrySet()) {
            if (Items.essential(e.getKey(), crew.ledger().facts()) || boxes.contains(e.getKey())) continue;
            int over = e.getValue() - next.getOrDefault(e.getKey(), 0);
            if (over <= most) continue;
            most = over;
            least = e.getKey();
        }
        if (least == null) return Map.of();
        int size = crew.ledger().facts().stackSize(least), held = body.inventory().count(least);
        int broken = held % size == 0 ? size : held % size; // the stack that is not full, and a whole one
        return storable(body.id(), Map.of(least, Math.min(held, broken + size)));
    }

    private boolean roomInABox() {
        return crew.ledger().containers().stream().anyMatch(c -> c.known() && crew.ledger().room(c) > 0);
    }

    /** What the body carries that the job has no use for; empty when there is nowhere to put it. */
    Map<String, Integer> leftovers(Body body) {
        return storable(body.id(), junk(body));
    }

    /** What the body carries that the job has no use for, wherever it may go (a chest, or the ground for a full bag). */
    Map<String, Integer> junk(Body body) {
        Map<String, Integer> held = body.inventory().counts();
        return SupplyRules.junk(held, crew.ledger().need(), crew.ledger().facts(), held.containsKey(ScaffoldPlans.ITEM));
    }

    /** Of the ground it dug a body keeps so much whatever is needed, to stand and climb on. */
    private static final int GROUND_KEPT = 128;

    /**
     * What a body on a wide site throws away once the hole is dug: what the job has no use for, and of the ground it dug
     * what is more than twice its share of what is still to be filled with it. Only with a bag that is full, and never
     * what the crew then lacks.
     */
    Map<String, Integer> surplus(Body body) {
        if (!crew.wide() || crew.phase() == Phase.SITE) return Map.of();
        Map<String, Integer> held = body.inventory().counts(), left = crew.whole().unbuilt(), out = new TreeMap<>();
        junk(body).forEach((item, n) -> { if (!SiteRules.FILLERS.contains(item)) out.put(item, n); });
        for (String item : SiteRules.FILLERS) {
            int share = 2 * left.getOrDefault(item, 0) / Math.max(1, crew.members().size());
            int over = Math.min(held.getOrDefault(item, 0) - Math.max(GROUND_KEPT, share), crew.spare(item));
            if (over > 0) out.put(item, over);
        }
        return out;
    }

    /** Everything the body carries that the job still has to place (a stalled body must not take it along). */
    Map<String, Integer> needed(Body body) {
        Map<String, Integer> out = new TreeMap<>(body.inventory().counts());
        Set<String> wanted = crew.unbuilt();
        out.keySet().removeIf(item -> !wanted.contains(item) && !crew.ledger().need().containsKey(item));
        return storable(body.id(), out);
    }

    private Map<String, Integer> storable(String id, Map<String, Integer> items) {
        boolean chest = !crew.ledger().containers().isEmpty();
        return items.isEmpty() || !chest || state(items).equals(futile.get(id)) ? Map.of() : items;
    }

    /** The body leaves: nothing is planned with what it carries any more. */
    void leaving(String id) {
        leaving.add(id);
        underway.remove(id);
    }

    /** The body sets out on a gather errand ({@code true}) or is back from it ({@code false}). */
    void away(String id, boolean out) {
        if (out) away.add(id);
        else away.remove(id);
    }

    /** It is on the site to build: neither leaving the job nor out on a gather errand. */
    boolean onSite(String id) {
        return !leaving.contains(id) && !away.contains(id);
    }

    void gone(String id) {
        leaving.remove(id);
        away.remove(id);
        underway.remove(id);
        futile.remove(id);
        unreachable.remove(id);
    }

    /**
     * A body with nothing to do whose cells nobody can pay for looks into the chests again: what is in them
     * is known only from the last time one was opened. First it looks round for a chest the crew does not know
     * ({@link #lookRound}). True when some chest counts as unopened now. Not while the crew's furnaces already cook
     * what it waits for: that comes out of them, not the chests.
     */
    boolean lookAgain(String id, Assignment a, long tick) {
        List<Assignment.Want> unpaid = a.unpaid(id).stream().filter(w -> !w.later()).toList();
        if (unpaid.isEmpty() || waitsForChest(id, tick) || cooked(unpaid)) return false;
        if (lookRound(tick)) return true;
        List<Cell> old = old(tick);
        if (old.isEmpty()) return false;
        SupplyLedger ledger = crew.ledger();
        Set<Cell> spoken = new HashSet<>();
        for (CrewStock.Reservation r : ledger.reservations(tick)) spoken.add(r.cell());
        boolean any = false;
        for (Cell c : old) {
            if (spoken.contains(c)) continue;
            // Doubted for this job only: the rest of the crew keeps what it knows.
            ledger.doubt(c);
            any = true;
        }
        // the next look waits twice as long, unless this one finds something else in them
        if (any) lookInterval = Math.min(MAX_LOOK_AGAIN, lookInterval * 2);
        return any;
    }

    /** It is time to look round for more chests again: a waiting body wakes for it. */
    boolean mayLookRound(long tick) {
        return crew.ctx.chests() != ChestView.NONE && tick >= nextRound;
    }

    /**
     * Looks for chests that came to stand by the house since the order: a person who moves the materials puts them in
     * another one. True when the crew knows of more than before. What the drawing has a place for is furniture.
     */
    private boolean lookRound(long tick) {
        if (!mayLookRound(tick)) return false;
        nextRound = tick + LOOK_AGAIN;
        SupplyLedger ledger = crew.ledger();
        Set<Cell> known = new HashSet<>();
        for (CrewStock.Container c : ledger.containers()) known.add(c.cell());
        boolean more = false;
        for (Cell c : crew.ctx.chests().near(BuildBoard.box(crew.board.template()), HERE)) {
            if (known.contains(ledger.stock().key(c)) || !here(c)) continue;
            ledger.addContainer(c);
            more = true;
        }
        return more;
    }

    /** What the furnaces still give covers every item of {@code unpaid}, or is what the item is made of. */
    private boolean cooked(List<Assignment.Want> unpaid) {
        Map<String, Integer> pending = crew.ledger().furnaces().pendingOutput();
        if (pending.isEmpty()) return false;
        Map<String, Integer> want = new HashMap<>();
        for (Assignment.Want w : unpaid) w.cost().forEach((item, n) -> want.merge(item, n, Integer::sum));
        RecipeBook recipes = crew.ledger().recipes();
        for (var e : want.entrySet()) {
            if (pending.getOrDefault(e.getKey(), 0) >= e.getValue()) continue;
            if (pending.keySet().stream().noneMatch(p -> SmeltPlan.feeds(recipes, p, List.of(e.getKey())))) return false;
        }
        return true;
    }
}
