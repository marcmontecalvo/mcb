package com.vulpine.mcb.core.build;

import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.build.Assignment.Want;
import com.vulpine.mcb.core.build.site.Column;
import com.vulpine.mcb.core.crew.CrewStock;
import com.vulpine.mcb.core.supply.Items;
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
import java.util.Set;
import java.util.TreeMap;

/**
 * The job's materials as its workers ask for them: which cells are whose ({@link Regions}), who pays for
 * which ({@link Assignment}), what a body should fetch, hand over or put away now. A load is named only
 * when the chests are known (or, unopened, may be hoped) to fill it, and one that came back empty is not
 * named again until a chest is seen to hold something else: a waiting body is woken by what it waits for,
 * not by a clock.
 */
final class Supplies {
    /** A chest that lacked what a body waits for is looked into again after this long: a person may have filled it. */
    static final long LOOK_AGAIN = 200;
    /** A body at work hands part of its load to an idle one only when that gives it this many cells to do. */
    static final int GIVE_WORTH = 24;
    /**
     * A chest could not be walked to: the body tries something else until the stores change (someone got to
     * one), or this long when they do not (what closed the way may be outside all the job is told about).
     */
    static final long UNREACHABLE = 200;
    /** Slots a load leaves free for what breaking blocks drops. */
    private static final int SPARE_SLOTS = 2;

    private final Crew crew;
    private final Regions regions = new Regions();
    /** What each running fetch is to bring back: spoken for, though nobody carries it yet. */
    private final Map<String, Map<String, Integer>> underway = new HashMap<>();
    /** Bodies the stall rule stopped, putting their load away: they take nothing on any more. */
    private final Set<String> leaving = new HashSet<>();
    /** The load (or gift) that last achieved nothing, with the stores as they were then. */
    private final Map<String, List<Object>> futile = new HashMap<>();
    private final Map<String, NoWay> unreachable = new HashMap<>();
    /** Chests a body failed to use, with the tick of the last failure (a chest is named unreachable while it stays unread). */
    private final Map<Cell, Long> unreachableChests = new TreeMap<>();

    private record NoWay(long until, List<Object> stores) {}

    private Assignment assignment;
    private List<Object> key;

    Supplies(Crew crew) {
        this.crew = crew;
    }

    // ---- who does what ----

    /** Whose part the cell is in, or null. */
    String owner(Cell c) {
        return regions.owner(Column.of(c));
    }

    /** Who pays for which cell, worked out again when anything it depends on changed. */
    Assignment assignment(Crew.Work work, long tick) {
        Map<String, Cell> at = new LinkedHashMap<>();
        Map<String, Map<String, Integer>> purses = new LinkedHashMap<>();
        crew.members().forEach((id, b) -> {
            if (leaving.contains(id)) return;
            at.put(id, b.pose().cell());
            purses.put(id, b.inventory().counts());
        });
        boolean cut = regions.update(at, work.left(), crew.phase(), tick);
        Map<String, Integer> stored = crew.ledger().stored();
        List<Object> now = List.of(work, purses, Map.copyOf(underway), Map.copyOf(stored), unopened());
        if (assignment != null && !cut && now.equals(key)) return assignment;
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
        assignment = Assignment.of(work.wants(), spoken, this::owner, stored, unopened());
        key = now;
        return assignment;
    }

    /** The body is to do the task: its cell is paid by this body, or costs nothing and lies in its part. */
    boolean mine(Assignment a, BuildTask t, String id) {
        if (t.kind() == BuildTask.Kind.SCAFFOLD) return true;
        Assignment.Due d = a.due(t.cell());
        if (d != null && !t.cost().isEmpty()) return d.body().equals(id);
        String o = owner(t.cell());
        return o == null || o.equals(id);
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

    private boolean unopened() {
        return !crew.ledger().containers().stream().allMatch(CrewStock.Container::known);
    }

    // ---- loads ----

    /**
     * What {@code body} should go and fetch, as totals to carry; empty when it needs nothing or nothing it
     * needs can be had. {@code ahead}: also what cannot go in yet (the details while structure is left).
     */
    Map<String, Integer> load(Body body, Assignment a, boolean ahead, long tick) {
        String id = body.id();
        if (waitsForChest(id, tick)) return Map.of();
        Map<String, Integer> essentials = new TreeMap<>();
        body.inventory().counts().forEach((item, n) -> {
            if (Items.essential(item, crew.ledger().facts())) essentials.put(item, n);
        });
        Map<String, Integer> want = a.load(id, ahead, items -> {
            Map<String, Integer> all = new HashMap<>(essentials);
            items.forEach((item, n) -> all.merge(item, n, Math::max));
            return crew.ledger().facts().slots(all) <= SupplyRules.INVENTORY_SLOTS - SPARE_SLOTS;
        });
        if (want.isEmpty()) want = crafted(id, a, ahead && !a.carriesLater(id), tick);
        if (want.isEmpty()) want = tool(body);
        want = crew.ledger().share(id, want, tick);
        boolean lacks = want.entrySet().stream().anyMatch(e -> !body.inventory().has(e.getKey(), e.getValue()));
        return lacks && canAsk(id, want) ? want : Map.of();
    }

    /** The tool the site's breaks need and no body carries: one body goes for it, from the chests or the crafting table. */
    private Map<String, Integer> tool(Body body) {
        String tool = crew.siteTool();
        return tool == null || body.inventory().has(tool, 1) ? Map.of() : Map.of(tool, 1);
    }

    boolean canAsk(String id, Map<String, Integer> want) {
        return !state(want).equals(futile.get(id));
    }

    /**
     * Of the cells of this body's part that nobody can pay for, what crafting can make from what is left;
     * only once every chest has been seen (an unopened one may hold the thing itself).
     */
    private Map<String, Integer> crafted(String id, Assignment a, boolean ahead, long tick) {
        Map<String, Integer> out = new LinkedHashMap<>();
        if (unopened()) return out;
        Map<Map<String, Integer>, Integer> kinds = new LinkedHashMap<>();
        for (Want w : a.unpaid(id)) if (ahead || !w.later()) kinds.merge(w.cost(), 1, Integer::sum);
        kinds.forEach((cost, cells) -> {
            int low = 0, high = cells;
            while (low < high) { // the most cells of this kind whose items can be made
                int mid = (low + high + 1) / 2;
                if (crew.ledger().cannotGet(id, plus(out, cost, mid), tick).isEmpty()) low = mid;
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
    void begin(String id, Map<String, Integer> want) {
        underway.put(id, Map.copyOf(want));
    }

    /** The errand is over; {@code gained} false: {@code want} is not asked for again while the stores stay as they are. */
    void end(String id, Map<String, Integer> want, boolean gained) {
        underway.remove(id);
        if (gained) futile.remove(id);
        else futile.put(id, state(want));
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

    /** True when some chest the job could not use was never read: what it holds is unknown, not missing. */
    boolean unreadChestUnreachable() {
        for (Cell cell : unreachableChests()) {
            var box = crew.ledger().container(cell);
            if (box.isPresent() && !box.get().known()) return true;
        }
        return false;
    }

    /** This body could not get to a chest, and nothing has changed in them since. */
    boolean waitsForChest(String id, long tick) {
        if (crew.waits.has(waitKey(id))) return true; // behind another job's cells: no timer, its end or change lifts it
        NoWay no = unreachable.get(id);
        return no != null && tick < no.until() && no.stores().equals(state(Map.of()));
    }

    /** The chests long enough unopened that a waiting body may look into them again. */
    List<Cell> old(long tick) {
        return crew.ledger().containers().stream().filter(c -> c.known() && tick - c.seenTick() >= LOOK_AGAIN)
            .map(CrewStock.Container::cell).toList();
    }

    Cell surveyChest(String id, Cell feet, long tick) {
        if (waitsForChest(id, tick)) return null;
        return crew.ledger().containers().stream().filter(c -> !c.known())
            .map(CrewStock.Container::cell)
            .filter(c -> !crew.claims().heldByOther(com.vulpine.mcb.core.job.ClaimKey.container(c), id, tick))
            .min(Comparator.comparingLong(feet::distanceSquared).thenComparing(c -> c)).orElse(null);
    }

    private List<Object> state(Map<String, Integer> want) {
        return List.of(Map.copyOf(want), crew.ledger().stored(), unopened());
    }

    // ---- handing over and putting away ----

    /**
     * What {@code body} should leave in a chest for others: its part of cells that another body, holding
     * more of them, is to do. With {@code idle} false only when that gives a body with nothing to do
     * enough work to be worth this body's trip.
     */
    Map<String, Integer> gift(Body body, Assignment a, boolean idle) {
        String id = body.id();
        Map<String, Integer> out = new TreeMap<>(idle ? a.gives(id) : Map.of());
        for (String other : crew.members().keySet()) {
            if (other.equals(id) || leaving.contains(other) || !a.broke(other)) continue;
            List<Want> cells = a.helping(id, other);
            if (cells.size() < GIVE_WORTH) continue;
            for (Want w : cells) w.cost().forEach((item, n) -> out.merge(item, n, Integer::sum));
        }
        return storable(id, out);
    }

    /** What the body carries that the job has no use for; empty when there is nowhere to put it. */
    Map<String, Integer> leftovers(Body body) {
        Map<String, Integer> held = body.inventory().counts();
        Map<String, Integer> junk = SupplyRules.junk(held, crew.ledger().need(), crew.ledger().facts(),
            held.containsKey(ScaffoldPlans.ITEM));
        return storable(body.id(), junk);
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

    void gone(String id) {
        leaving.remove(id);
        underway.remove(id);
        futile.remove(id);
        unreachable.remove(id);
    }

    /**
     * A body with nothing to do whose cells nobody can pay for looks into the chests again: what is in them
     * is known only from the last time one was opened. True when some chest counts as unopened now.
     */
    boolean lookAgain(String id, Assignment a, long tick) {
        if (a.unpaid(id).isEmpty() || waitsForChest(id, tick)) return false;
        SupplyLedger ledger = crew.ledger();
        Set<Cell> spoken = new HashSet<>();
        for (CrewStock.Reservation r : ledger.reservations(tick)) spoken.add(r.cell());
        boolean any = false;
        for (Cell c : old(tick)) {
            if (spoken.contains(c)) continue;
            // Doubted for this job only: the rest of the crew keeps what it knows.
            ledger.doubt(c);
            any = true;
        }
        return any;
    }
}
