package com.vulpine.mcb.core.supply;

import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.body.Inventory;
import com.vulpine.mcb.core.body.Pose;
import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.crew.CrewStock;
import com.vulpine.mcb.core.crew.CrewStock.Container;
import com.vulpine.mcb.core.crew.CrewStock.Reservation;
import com.vulpine.mcb.core.item.BoxSlots;
import com.vulpine.mcb.core.item.ItemFacts;
import com.vulpine.mcb.core.item.Recipe;
import com.vulpine.mcb.core.job.ClaimTable;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldView;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * What one job knows of supply (see API.md). Containers and reservations live in the crew's
 * {@link CrewStock}, shared with every other job of the crew; this job reads the part of it in its
 * scope and may doubt a container on its own. What belongs to the job alone stays here: what its
 * bodies carry (read live, never stored), the remaining need and a once-only shortfall list. The crew's
 * crafting stations and furnaces are read through the job's scope. Ticks only.
 */
public final class SupplyLedger {
    private final String jobId;
    private final ClaimTable claims;
    private final CrewStock stock;
    private final ItemFacts facts;
    private final RecipeBook recipes;
    private final StationSpots spots;

    private final Map<String, Body> bodies = new TreeMap<>();
    /** Containers the job was told of, by stock key: in scope whatever the scope says. */
    private final Set<Cell> told = new TreeSet<>();
    /** Stations and furnaces the job placed or noted: in scope whatever the scope says. */
    private final Set<Cell> sites = new TreeSet<>();
    /** Containers this job doubts, by stock key, with the record it doubted: a newer one ends the doubt. */
    private final Map<Cell, Container> doubts = new TreeMap<>();
    private final Map<String, Integer> need = new LinkedHashMap<>();
    private final Map<String, Integer> shortfall = new LinkedHashMap<>();
    private final List<Consumer<Map<String, Integer>>> listeners = new ArrayList<>();
    private final Furnaces furnaces;
    private long scopeChanges;
    /** So often this job began to see a container, or its items, in another way. */
    private long views;
    /** What {@link #stored} found this tick; only for a job that tells of its ticks. */
    private Map<String, Integer> stored;
    private long storedAt;
    private boolean ticks;
    /** The exact items the job has a place for, by {@link com.vulpine.mcb.core.item.ItemKey}: counted apart from their id. */
    private Set<String> exact = Set.of();
    private Predicate<Cell> scope = c -> true;
    private Predicate<Cell> protectedCells = c -> false;
    private Supplier<WalkRules> walkRules = () -> WalkRules.OPEN;
    private Ways ways = Ways.STRAIGHT;

    /** What the job knows of the ways to its boxes: on a site of several floors the nearest box may be the furthest off. */
    public interface Ways {
        Ways STRAIGHT = new Ways() {
            @Override
            public double far(Pose from, Cell box) {
                return from.distanceTo(box);
            }

            @Override
            public List<Cell> legs(Cell from, Cell box) {
                return List.of();
            }
        };

        /** How far off the box is for a body at {@code from}: only compared. */
        double far(Pose from, Cell box);

        /** Stands on the way to the box, to walk to one after the other before the box itself; empty: the body finds it by itself. */
        List<Cell> legs(Cell from, Cell box);
    }

    /** A job whose crew is only itself: tests, and jobs that share with no one. */
    public SupplyLedger(String jobId, ClaimTable claims, WorldView world, ItemFacts facts, RecipeBook recipes,
                        StationSpots spots) {
        this(jobId, claims, new CrewStock(world), facts, recipes, spots);
    }

    public SupplyLedger(String jobId, ClaimTable claims, CrewStock stock, ItemFacts facts, RecipeBook recipes,
                        StationSpots spots) {
        this.jobId = jobId;
        this.claims = claims;
        this.stock = Objects.requireNonNull(stock);
        this.facts = facts;
        this.recipes = recipes;
        this.spots = spots;
        this.furnaces = furnaces(jobId);
    }

    public StationSpots spots() { return spots; }

    public String jobId() { return jobId; }
    public ClaimTable claims() { return claims; }
    public CrewStock stock() { return stock; }
    public WorldView world() { return stock.world(); }
    public ItemFacts facts() { return facts; }
    public RecipeBook recipes() { return recipes; }

    // ---- containers ----

    /** A container the job was told of: in its scope whatever the scope says. */
    public void addContainer(Cell c) {
        stock.addContainer(c);
        if (told.add(stock.key(c))) scopeChanges++;
    }

    /**
     * Changes whenever the set of containers {@link #containers()} may return changes its cells: one added to or
     * removed from the crew's stock, one told of, or a new scope. A container seen again does not change it.
     */
    public long containersVersion() {
        return stock.cellsVersion() + scopeChanges;
    }

    /** What {@code by} saw in the container: written to the crew's stock, in scope or not. */
    public void observe(Cell c, Map<String, Integer> contents, long tick, String by) {
        stock.observe(c, contents, tick, by);
    }

    public void forget(Cell c) {
        stock.forget(c);
    }

    /**
     * The containers this job reads: those it was told of, and the crew's others that {@code inScope}
     * accepts (asked of the kept cell, the smaller half of a double chest), as the job's walks go on.
     */
    public void scope(Predicate<Cell> inScope) {
        scope = Objects.requireNonNull(inScope);
        scopeChanges++;
    }

    public boolean inScope(Cell c) {
        return keptInScope(stock.key(c));
    }

    /** {@code k} is a kept cell (the smaller half of a double chest): no world read. */
    private boolean keptInScope(Cell k) {
        return told.contains(k) || scope.test(k);
    }

    /**
     * This job treats the container as unopened until someone looks inside again: what the crew remembers
     * of it is kept for everyone else, and any newer look, by any body of the crew, ends the doubt.
     */
    public void doubt(Cell c) {
        stock.container(c).ifPresent(seen -> doubts.put(seen.cell(), seen));
        views++;
    }

    public Optional<Container> container(Cell c) {
        return stock.container(c).filter(box -> inScope(box.cell())).map(this::asSeen);
    }

    public List<Container> containers() {
        List<Container> out = new ArrayList<>();
        // Only the crew's containers in scope are looked at in the world; the rest of the stock is left as it is.
        for (Container box : stock.containers(this::keptInScope)) out.add(asSeen(box));
        // A doubt whose record was replaced or forgotten is over.
        doubts.entrySet().removeIf(e -> stock.container(e.getKey()).map(box -> box != e.getValue()).orElse(true));
        return out;
    }

    /** Every block of the containers this job reads (both halves of a double chest): what its work must leave standing. */
    public Set<Cell> containerCells() {
        Set<Cell> out = new TreeSet<>();
        for (Container box : containers()) {
            out.add(box.cell());
            if (world() != null) BoxSlots.otherHalf(box.cell(), world()::state).ifPresent(out::add);
        }
        return out;
    }

    /** The container as this job sees it: unopened while it doubts this very record. */
    private Container asSeen(Container box) {
        return doubts.get(box.cell()) == box ? new Container(box.cell(), Map.of(), -1, null) : box.keyed(exact);
    }

    /**
     * The exact items (item keys with data) this job has a place for. From now on containers and carried stacks that
     * hold one count it under its key and no longer under its plain id; every other job still sees the id.
     */
    public void exact(Set<String> keys) {
        exact = Set.copyOf(keys);
        views++;
    }

    /** Slots of the container at {@code c}: a single one's where its block cannot be seen. */
    int slots(Cell c) {
        return stock.slots(c);
    }

    /** Slots of it that held nothing when it was last seen. */
    public int room(Container c) {
        return slots(c.cell()) - facts.slots(c.contents());
    }

    public Map<String, Integer> stored() {
        if (stored != null && storedAt == version()) return new TreeMap<>(stored); // the one who asks may take from it
        Map<String, Integer> total = new TreeMap<>();
        for (Container c : containers()) c.contents().forEach((item, n) -> total.merge(item, n, Integer::sum));
        if (ticks) {
            stored = new TreeMap<>(total);
            storedAt = version(); // after the read: settling it may drop a broken one
        }
        return total;
    }

    /**
     * A new tick of a job that says so each time: what its containers are is read in the world again on the next ask, and until the next tick
     * only what the crew learns changes it. The base has 400 boxes, and its job added them up dozens of times a tick, a seventh of the server's time.
     */
    public void newTick() {
        ticks = true;
        stored = null;
    }

    private long version() {
        return stock.version() + scopeChanges + views;
    }

    public int available(Cell c, String item, String forBody, long tick) {
        Container known = container(c).orElse(null);
        if (known == null) return 0;
        return Math.max(0, known.contents().getOrDefault(item, 0) - stock.reservedAt(c, item, forBody, tick));
    }

    // ---- bodies ----

    public void track(Body body) {
        bodies.put(body.id(), body);
    }

    public void untrack(String bodyId) {
        bodies.remove(bodyId);
        releaseAll(bodyId);
    }

    public Set<String> bodies() {
        return Collections.unmodifiableSet(new TreeSet<>(bodies.keySet()));
    }

    public Inventory carried(String bodyId) {
        Body b = bodies.get(bodyId);
        if (b == null) throw new IllegalArgumentException("unknown body: " + bodyId);
        return b.inventory().keyed(exact);
    }

    // ---- reservations: the crew's, seen by every job of it ----

    public void reserve(String bodyId, Cell c, Map<String, Integer> items, long tick) {
        stock.reserve(bodyId, c, items, tick);
    }

    public void renew(String bodyId, long tick) {
        stock.renew(bodyId, tick);
    }

    public void release(String bodyId, Cell c) {
        stock.release(bodyId, c);
    }

    public void releaseAll(String bodyId) {
        stock.releaseAll(bodyId);
    }

    public List<Reservation> reservations(long tick) {
        return stock.reservations(tick);
    }

    // ---- need and shortfall ----

    public void setNeed(Map<String, Integer> remaining) {
        boolean hadNeed = !need.isEmpty();
        Set<String> prev = hadNeed ? new TreeSet<>(need.keySet()) : Set.of();
        need.clear();
        remaining.forEach((item, n) -> {
            if (n > 0) need.put(item, n);
        });
        if (hadNeed && !shortfall.isEmpty()) {
            if (need.isEmpty()) shortfall.clear();
            else shortfall.keySet().removeIf(item -> prev.contains(item) && !need.containsKey(item));
        }
    }

    public Map<String, Integer> need() {
        return Collections.unmodifiableMap(new LinkedHashMap<>(need));
    }

    public Map<String, Integer> share(String bodyId, Map<String, Integer> want, long tick) {
        Map<String, Integer> out = new LinkedHashMap<>();
        Body self = bodies.get(bodyId);
        want.forEach((item, n) -> {
            int target = n;
            Integer needed = need.get(item);
            if (needed != null) {
                int others = 0;
                for (Map.Entry<String, Body> e : bodies.entrySet()) {
                    if (!e.getKey().equals(bodyId)) others += e.getValue().inventory().keyed(exact).count(item);
                }
                // Only this job's bodies walk for this job's need; other jobs' reservations serve theirs.
                int cap = needed - others
                    - stock.reserved(item, b -> !b.equals(bodyId) && bodies.containsKey(b), tick);
                int own = self == null ? 0 : self.inventory().keyed(exact).count(item);
                target = Math.min(n, Math.max(own, cap));
            }
            if (target > 0) out.put(item, target);
        });
        return out;
    }

    public Map<String, Integer> cannotGet(String bodyId, Map<String, Integer> wanted, long tick) {
        Map<String, Integer> pool = new TreeMap<>(carried(bodyId).counts());
        for (Container c : containers()) {
            for (String item : c.contents().keySet()) {
                int n = available(c.cell(), item, bodyId, tick);
                if (n > 0) pool.merge(item, n, Integer::sum);
            }
        }
        Map<String, Integer> rest = new LinkedHashMap<>();
        wanted.forEach((item, n) -> {
            if (n <= 0) return;
            int have = pool.getOrDefault(item, 0);
            int used = Math.min(have, n);
            if (used > 0 && used == have) pool.remove(item);
            else if (used > 0) pool.put(item, have - used);
            if (n > used) rest.put(item, n - used);
        });
        if (rest.isEmpty()) return new LinkedHashMap<>();
        // Crafting never eats what the job still has to place.
        Map<String, Integer> missing = Crafting.missing(this, bodyId, rest, Crafting.spare(pool, need), tick);
        Map<String, Integer> ordered = new LinkedHashMap<>();
        for (String item : wanted.keySet()) if (missing.containsKey(item)) ordered.put(item, missing.get(item));
        missing.forEach(ordered::putIfAbsent);
        return ordered;
    }

    public boolean reportShortfall(Map<String, Integer> items, long tick) {
        settleShortfall();
        Map<String, Integer> fresh = new LinkedHashMap<>();
        items.forEach((item, n) -> {
            if (n <= 0) return;
            if (!shortfall.containsKey(item)) fresh.put(item, n);
            shortfall.put(item, n);
        });
        if (fresh.isEmpty()) return false;
        for (Consumer<Map<String, Integer>> l : List.copyOf(listeners)) l.accept(Collections.unmodifiableMap(fresh));
        return true;
    }

    /**
     * What of {@code items} (item -> count still missing) the job cannot get at all: no known
     * container holds any and no recipe makes it from stock plus what the body carries besides
     * the item itself. Reservations and other bodies' stock are ignored on purpose: stock that is
     * merely taken or out of reach for now is not a shortfall, only stock that does not exist is.
     * Crafting is judged as {@link Crafting} would do it: what the job has to place is not
     * spare, and a table that can be neither found nor made makes table recipes impossible.
     * {@code crafting} false (it was tried and gave up) counts every unstocked item as missing.
     */
    Map<String, Integer> unobtainable(String bodyId, Map<String, Integer> items, long tick, boolean crafting) {
        Map<String, Integer> stock = stored();
        Map<String, Integer> pool = new TreeMap<>(stock);
        carried(bodyId).counts().forEach((item, n) -> {
            if (!items.containsKey(item)) pool.merge(item, n, Integer::sum);
        });
        Map<String, Integer> unstocked = new LinkedHashMap<>();
        items.forEach((item, n) -> {
            if (n > 0 && stock.getOrDefault(item, 0) == 0) unstocked.put(item, n);
        });
        if (!crafting) return unstocked;
        Map<String, Integer> missing = Crafting.missing(this, bodyId, unstocked, Crafting.spare(pool, need), tick);
        Map<String, Integer> out = new LinkedHashMap<>();
        unstocked.forEach((item, n) -> {
            if (missing.containsKey(item)) out.put(item, n);
        });
        return out;
    }

    public Map<String, Integer> shortfall() {
        settleShortfall();
        return new LinkedHashMap<>(shortfall);
    }

    /** An item leaves the list once stock of it is seen, by any body of the crew, so it reports again. */
    private void settleShortfall() {
        if (shortfall.isEmpty()) return;
        Map<String, Integer> held = stored();
        shortfall.keySet().removeIf(item -> held.getOrDefault(item, 0) > 0);
    }

    public void onShortfall(Consumer<Map<String, Integer>> listener) {
        listeners.add(Objects.requireNonNull(listener));
    }

    // ---- walking ----

    /**
     * The rules every walk of this job's supply tasks is made under, asked for as each walk starts: a fetch
     * crossing the site must keep the cells the job protects at that moment, like the job's own walks.
     */
    public void walkRules(Supplier<WalkRules> rules) {
        walkRules = Objects.requireNonNull(rules);
    }

    WalkRules walkRules() {
        return walkRules.get();
    }

    /** What the job knows of the ways to its boxes, asked for as each visit is chosen and begun. */
    public void ways(Ways ways) {
        this.ways = Objects.requireNonNull(ways);
    }

    Ways ways() {
        return ways;
    }

    // ---- stations ----

    public void protect(Predicate<Cell> cells) {
        protectedCells = Objects.requireNonNull(cells);
    }

    public boolean isProtected(Cell c) {
        return protectedCells.test(c);
    }

    /** A crew station of {@code kind} in the job's scope that still stands: one any job of the crew placed. */
    public Optional<Cell> station(Recipe.Station kind) {
        return stock.stations().placed(kind, this::siteInScope);
    }

    public void noteStation(Recipe.Station kind, Cell c) {
        ownSite(c);
        stock.stations().note(kind, c);
    }

    /** The spot in scope another body is placing a {@code kind} at right now (its claim is live), if any. */
    Optional<Cell> placing(Recipe.Station kind, String bodyId, long tick) {
        return stock.stations().placing(kind, bodyId, claims, this::siteInScope, tick);
    }

    /** The caller holds {@code ClaimKey.station(spot)} and is placing there. */
    void markPlacing(Recipe.Station kind, Cell spot) {
        ownSite(spot);
        stock.stations().markPlacing(kind, spot);
    }

    void clearPlacing(Recipe.Station kind, Cell spot) {
        stock.stations().clearPlacing(kind, spot);
    }

    /** The crew's furnaces as this job sees them: its scope, its claims, its batches. */
    public Furnaces furnaces() {
        return furnaces;
    }

    /**
     * The crew's furnaces in this job's scope, its batches held under {@code owner}: a job running for another one
     * (a gather errand of a build, under the build's id) keeps its batches apart from the enclosing job's.
     */
    public Furnaces furnaces(String owner) {
        return new Furnaces(stock.furnaces(), owner, claims, this::siteInScope, this::ownSite);
    }

    /** A station or furnace cell is in scope when the scope says so or the job placed (or noted) it itself. */
    private boolean siteInScope(Cell c) {
        return sites.contains(c) || scope.test(c);
    }

    /** A station or furnace this job placed: in its scope whatever the scope says, like a container it was told of. */
    void ownSite(Cell c) {
        sites.add(c);
    }

    // ---- tasks ----

    /** Totals of food to carry (what the body holds plus what to take from the stores); empty when none is stored. */
    public Map<String, Integer> foodTopup(Body body) {
        Inventory held = body.inventory();
        Map<String, Integer> out = new LinkedHashMap<>();
        SupplyRules.foodTopup(held, stored(), facts).forEach((item, d) -> out.put(item, held.count(item) + d));
        return out;
    }

    /** A trip to the chests for food, or null when none of them is known to hold any. */
    public Fetch fetchFood(Body body) {
        Map<String, Integer> want = foodTopup(body);
        return want.isEmpty() ? null : fetch(body, want);
    }

    public Fetch fetch(Body body, Map<String, Integer> want) {
        if (!bodies.containsKey(body.id())) track(body);
        return new Fetch(this, body, want);
    }

    /** Walks {@code body} to {@code cell}, clears any lid blocker if needed, and reads its contents into this ledger. */
    public Peek peek(Body body, Cell cell) {
        if (!bodies.containsKey(body.id())) track(body);
        return new Peek(this, body, cell);
    }

    public Stow stow(Body body) {
        if (!bodies.containsKey(body.id())) track(body);
        return new Stow(this, body, null);
    }

    /** Puts away up to {@code give} of what the body carries, needed or not: another body is to have it. */
    public Stow stow(Body body, Map<String, Integer> give) {
        if (!bodies.containsKey(body.id())) track(body);
        return new Stow(this, body, give);
    }

    // ---- snapshot ----

    public Map<String, Object> snapshot(long tick) {
        Map<String, Object> out = new LinkedHashMap<>();
        List<Object> boxes = new ArrayList<>();
        for (Container c : containers()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("cell", c.cell().text());
            m.put("contents", new LinkedHashMap<>(c.contents()));
            m.put("seen_by", c.seenBy());
            m.put("seen_tick", c.seenTick());
            boxes.add(m);
        }
        out.put("containers", boxes);
        out.put("stored", new LinkedHashMap<>(stored()));
        Map<String, Object> carriedByBody = new LinkedHashMap<>();
        bodies.forEach((id, b) -> carriedByBody.put(id, new LinkedHashMap<>(b.inventory().counts())));
        out.put("carried", carriedByBody);
        List<Object> held = new ArrayList<>();
        for (Reservation r : reservations(tick)) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("body", r.body());
            m.put("cell", r.cell().text());
            m.put("item", r.item());
            m.put("count", r.count());
            m.put("expires", r.expires());
            held.add(m);
        }
        out.put("reservations", held);
        out.put("need", new LinkedHashMap<>(need));
        out.put("shortfall", shortfall());
        Map<String, Object> placed = new LinkedHashMap<>();
        for (Recipe.Station kind : Recipe.Station.values()) {
            station(kind).ifPresent(c -> placed.put(kind.name().toLowerCase(java.util.Locale.ROOT), c.text()));
        }
        out.put("stations", placed);
        return out;
    }
}
