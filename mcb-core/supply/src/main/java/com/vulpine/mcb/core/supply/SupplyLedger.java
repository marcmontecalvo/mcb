package com.vulpine.mcb.core.supply;

import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.body.Inventory;
import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.item.BoxSlots;
import com.vulpine.mcb.core.item.ItemFacts;
import com.vulpine.mcb.core.item.Recipe;
import com.vulpine.mcb.core.job.ClaimTable;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldView;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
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
 * The job's one shared knowledge of supply (see API.md): containers and contents learned only
 * from container action results, what bodies carry (read live, never stored), reservations,
 * the remaining need, a once-only shortfall list and shared crafting stations. Ticks only.
 */
public final class SupplyLedger {
    /** A container the job knows; {@code seenTick} is -1 and contents empty until first seen. */
    public record Container(Cell cell, Map<String, Integer> contents, long seenTick) {
        public boolean known() { return seenTick >= 0; }
    }

    /** Stock a body is walking for; frees itself at {@code expires} unless the fetch renews it. */
    public record Reservation(String body, Cell cell, String item, int count, long expires) {}

    public static final long RESERVE_TTL = 600;

    private static final Comparator<Reservation> ORDER = Comparator
        .comparing(Reservation::body).thenComparing(Reservation::cell).thenComparing(Reservation::item);

    private final String jobId;
    private final ClaimTable claims;
    private final WorldView world;
    private final ItemFacts facts;
    private final RecipeBook recipes;
    private final StationSpots spots;

    private final Map<Cell, Container> containers = new TreeMap<>();
    private final Map<String, Body> bodies = new TreeMap<>();
    private final List<Reservation> reservations = new ArrayList<>();
    private final Map<String, Integer> need = new LinkedHashMap<>();
    private final Map<String, Integer> shortfall = new LinkedHashMap<>();
    private final List<Consumer<Map<String, Integer>>> listeners = new ArrayList<>();
    private final Stations stations;
    private Predicate<Cell> protectedCells = c -> false;
    private Supplier<WalkRules> walkRules = () -> WalkRules.OPEN;

    public SupplyLedger(String jobId, ClaimTable claims, WorldView world, ItemFacts facts, RecipeBook recipes,
                        StationSpots spots) {
        this.jobId = jobId;
        this.claims = claims;
        this.world = world;
        this.facts = facts;
        this.recipes = recipes;
        this.spots = spots;
        this.stations = new Stations(world, claims);
    }

    public StationSpots spots() { return spots; }

    public String jobId() { return jobId; }
    public ClaimTable claims() { return claims; }
    public WorldView world() { return world; }
    public ItemFacts facts() { return facts; }
    public RecipeBook recipes() { return recipes; }

    // ---- containers ----

    public void addContainer(Cell c) {
        containers.putIfAbsent(c, new Container(c, Map.of(), -1));
    }

    public void observe(Cell c, Map<String, Integer> contents, long tick) {
        Map<String, Integer> kept = new TreeMap<>();
        contents.forEach((item, n) -> {
            if (n > 0) kept.put(item, n);
        });
        containers.put(c, new Container(c, Collections.unmodifiableMap(kept), tick));
        Map<String, Integer> stock = stored();
        shortfall.keySet().removeIf(item -> stock.getOrDefault(item, 0) > 0);
    }

    public void forget(Cell c) {
        containers.remove(c);
    }

    public Optional<Container> container(Cell c) {
        prune();
        return Optional.ofNullable(containers.get(c));
    }

    public List<Container> containers() {
        prune();
        return List.copyOf(containers.values());
    }

    /** Slots of the container at {@code c}: a single one's where its block cannot be seen. */
    int slots(Cell c) {
        int slots = world == null ? 0 : BoxSlots.of(world.state(c));
        return slots > 0 ? slots : BoxSlots.SINGLE;
    }

    /** Slots of it that held nothing when it was last seen. */
    int room(Container c) {
        return slots(c.cell()) - facts.slots(c.contents());
    }

    public Map<String, Integer> stored() {
        Map<String, Integer> total = new TreeMap<>();
        for (Container c : containers()) c.contents().forEach((item, n) -> total.merge(item, n, Integer::sum));
        return total;
    }

    public int available(Cell c, String item, String forBody, long tick) {
        Container known = container(c).orElse(null);
        if (known == null) return 0;
        return Math.max(0, known.contents().getOrDefault(item, 0) - reservedAt(c, item, forBody, tick));
    }

    /** Drops containers whose live block is loaded and is no longer a container. */
    private void prune() {
        if (world == null) return;
        containers.keySet().removeIf(c -> {
            String state = world.state(c);
            return state != null && BoxSlots.of(state) == 0;
        });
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
        return b.inventory();
    }

    // ---- reservations ----

    public void reserve(String bodyId, Cell c, Map<String, Integer> items, long tick) {
        release(bodyId, c);
        items.forEach((item, n) -> {
            if (n > 0) reservations.add(new Reservation(bodyId, c, item, n, tick + RESERVE_TTL));
        });
    }

    public void renew(String bodyId, long tick) {
        reservations.replaceAll(r -> r.body().equals(bodyId)
            ? new Reservation(r.body(), r.cell(), r.item(), r.count(), tick + RESERVE_TTL) : r);
    }

    public void release(String bodyId, Cell c) {
        reservations.removeIf(r -> r.body().equals(bodyId) && r.cell().equals(c));
    }

    public void releaseAll(String bodyId) {
        reservations.removeIf(r -> r.body().equals(bodyId));
    }

    public List<Reservation> reservations(long tick) {
        List<Reservation> live = new ArrayList<>();
        for (Reservation r : reservations) if (tick < r.expires()) live.add(r);
        live.sort(ORDER);
        return live;
    }

    private int reservedAt(Cell c, String item, String exceptBody, long tick) {
        int n = 0;
        for (Reservation r : reservations) {
            if (tick < r.expires() && r.cell().equals(c) && r.item().equals(item) && !r.body().equals(exceptBody)) {
                n += r.count();
            }
        }
        return n;
    }

    private int reservedBy(String item, String exceptBody, long tick) {
        int n = 0;
        for (Reservation r : reservations) {
            if (tick < r.expires() && r.item().equals(item) && !r.body().equals(exceptBody)) n += r.count();
        }
        return n;
    }

    // ---- need and shortfall ----

    public void setNeed(Map<String, Integer> remaining) {
        need.clear();
        remaining.forEach((item, n) -> {
            if (n > 0) need.put(item, n);
        });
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
                    if (!e.getKey().equals(bodyId)) others += e.getValue().inventory().count(item);
                }
                int cap = needed - others - reservedBy(item, bodyId, tick);
                int own = self == null ? 0 : self.inventory().count(item);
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
        return new LinkedHashMap<>(shortfall);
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

    // ---- stations ----

    public void protect(Predicate<Cell> cells) {
        protectedCells = Objects.requireNonNull(cells);
    }

    public boolean isProtected(Cell c) {
        return protectedCells.test(c);
    }

    public Optional<Cell> station(Recipe.Station kind) {
        return stations.placed(kind);
    }

    public void noteStation(Recipe.Station kind, Cell c) {
        stations.note(kind, c);
    }

    /** The spot another body is placing a {@code kind} at right now (its claim is live), if any. */
    Optional<Cell> placing(Recipe.Station kind, String bodyId, long tick) {
        return stations.placing(kind, bodyId, tick);
    }

    /** The caller holds {@code ClaimKey.station(spot)} and is placing there. */
    void markPlacing(Recipe.Station kind, Cell spot) {
        stations.markPlacing(kind, spot);
    }

    void clearPlacing(Recipe.Station kind, Cell spot) {
        stations.clearPlacing(kind, spot);
    }

    // ---- tasks ----

    public Map<String, Integer> topups(Body body) {
        Inventory held = body.inventory();
        Map<String, Integer> stock = stored();
        Map<String, Integer> out = new LinkedHashMap<>();
        for (Map<String, Integer> deltas : List.of(SupplyRules.foodTopup(held, stock, facts),
                                                    SupplyRules.scaffoldTopup(held, stock))) {
            deltas.forEach((item, d) -> out.merge(item, held.count(item) + d, Math::max));
        }
        return out;
    }

    public Fetch fetch(Body body, Map<String, Integer> want) {
        if (!bodies.containsKey(body.id())) track(body);
        return new Fetch(this, body, want);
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
        out.put("shortfall", new LinkedHashMap<>(shortfall));
        Map<String, Object> placed = new LinkedHashMap<>();
        for (Recipe.Station kind : Recipe.Station.values()) {
            station(kind).ifPresent(c -> placed.put(kind.name().toLowerCase(java.util.Locale.ROOT), c.text()));
        }
        out.put("stations", placed);
        return out;
    }
}
