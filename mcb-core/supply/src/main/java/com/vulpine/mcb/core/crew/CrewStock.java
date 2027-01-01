package com.vulpine.mcb.core.crew;

import com.vulpine.mcb.core.item.BoxSlots;
import com.vulpine.mcb.core.item.ItemKey;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldView;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Predicate;

/**
 * What one crew knows of the containers of one dimension, and what of them its bodies are walking for.
 * Every job of the crew reads and writes this one object, so what one bot sees in a chest every other bot
 * of the crew knows at once. Contents are learned only from container results. A double chest is one
 * container, kept under its smaller half. The crew's crafting stations and furnaces are kept here too, for the
 * same reason. Ticks only.
 */
public final class CrewStock {
    /**
     * A container the crew knows: its contents by item id, and of those the stacks that carry data by their
     * {@link ItemKey}; {@code seenTick} is -1, contents empty and {@code seenBy} null until first seen.
     */
    public record Container(Cell cell, Map<String, Integer> contents, Map<String, Integer> exact, long seenTick, String seenBy) {
        /** One that holds nothing but plain items. */
        public Container(Cell cell, Map<String, Integer> contents, long seenTick, String seenBy) {
            this(cell, contents, Map.of(), seenTick, seenBy);
        }

        /** Its contents by full item key. */
        public Map<String, Integer> keyed() {
            return ItemKey.split(contents, exact, exact.keySet());
        }

        /** The same with the stacks of {@code wanted} keys counted under those keys instead of their id. */
        public Container keyed(Set<String> wanted) {
            Map<String, Integer> split = ItemKey.split(contents, exact, wanted);
            return split == contents ? this : new Container(cell, split, exact, seenTick, seenBy);
        }

        public boolean known() { return seenTick >= 0; }
    }

    /** Stock a body is walking for; frees itself at {@code expires} unless the fetch renews it. */
    public record Reservation(String body, Cell cell, String item, int count, long expires) {}

    public static final long RESERVE_TTL = 600;

    private static final Comparator<Reservation> ORDER = Comparator
        .comparing(Reservation::body).thenComparing(Reservation::cell).thenComparing(Reservation::item);

    private WorldView world;
    private final Map<Cell, Container> containers = new TreeMap<>();
    private long records;
    /** Keys whose record was last seen while the block was a single container: a chest joined to it later is half seen. */
    private final Set<Cell> singles = new TreeSet<>();
    /** Both ways, for each double chest kept: its smaller half to its larger, and back. Lets a broken half be found. */
    private final Map<Cell, Cell> halves = new TreeMap<>();
    private final List<Reservation> reservations = new ArrayList<>();
    private final CrewStations stations = new CrewStations(this::world);
    private final CrewFurnaces furnaces = new CrewFurnaces(this::world);
    private final Sightings sightings = new Sightings(this::world);
    /** Per job, the cells where a chest that a person fills is meant for it ({@link #welcome}). Not saved: a job says it again. */
    private final Map<String, Predicate<Cell>> welcomes = new TreeMap<>();
    /** Counts the times a container was added to the stock or removed from it, however it came about. */
    private long cells;

    /** {@code world} null: nothing is pruned and no chest is seen joined (slots are a single chest's). */
    public CrewStock(WorldView world) {
        this.world = world;
    }

    public WorldView world() { return world; }

    /** The crew's crafting stations, placed and being placed. */
    public CrewStations stations() { return stations; }

    /** The crew's furnaces and what cooks in them. */
    public CrewFurnaces furnaces() { return furnaces; }

    /** Where the crew has seen what can be gathered. */
    public Sightings sightings() { return sightings; }

    /** Changes whenever a container is added or removed (not when one is seen again): lets a reader keep what it derived. */
    public long cellsVersion() { return cells; }

    /** Changes with every record that is made, replaced or dropped. */
    public long version() { return records; }

    /** A stock made without a world takes the one its dimension has now; one that has a world keeps it. */
    void adopt(WorldView found) {
        if (world == null) world = found;
    }

    /** The cell the container at {@code c} is kept under: the smaller half of a double chest, else {@code c}. */
    public Cell key(Cell c) {
        return otherHalf(c).filter(other -> other.compareTo(c) < 0).orElse(c);
    }

    /** The other half of the double chest at {@code c}, judged by the live block; none without a world. */
    private Optional<Cell> otherHalf(Cell c) {
        return world == null ? Optional.empty() : BoxSlots.otherHalf(c, world::state);
    }

    // ---- containers ----

    public void addContainer(Cell c) {
        Cell k = key(c);
        if (!containers.containsKey(k)) keep(k, new Container(k, Map.of(), -1, null));
    }

    /**
     * What {@code by} saw in the container at {@code tick}, by {@link ItemKey}: replaces what was known, of both halves of a double
     * chest. Remembers whether the block was a single container then, so a chest joined later is not taken whole.
     */
    public void observe(Cell c, Map<String, Integer> contents, long tick, String by) {
        Optional<Cell> other = otherHalf(c);
        Cell k = keyOf(c, other);
        other.ifPresent(o -> {
            Cell swallowed = k.equals(c) ? o : c;
            drop(swallowed);
            rehome(swallowed, k);
        });
        Map<String, Integer> held = positive(contents);
        keep(k, new Container(k, Collections.unmodifiableMap(new TreeMap<>(ItemKey.byId(held))),
            Collections.unmodifiableMap(ItemKey.exactOnly(held)), tick, by));
        if (other.isEmpty() && single(c)) singles.add(k);
        else singles.remove(k);
        other.ifPresent(o -> mate(k, k.equals(c) ? o : c));
    }

    /** A chest a person fills where {@code place} says is meant for {@code job}, until {@link #farewell}: the crew learns of it. */
    public void welcome(String job, Predicate<Cell> place) {
        welcomes.put(job, place);
    }

    public void farewell(String job) {
        welcomes.remove(job);
    }

    /**
     * {@code person} closed the container at {@code c} with this in it. The crew knows it as if one of its bots had looked,
     * but only where a job welcomes it: what a person keeps elsewhere is theirs. Whether the crew took note.
     */
    public boolean left(Cell c, Map<String, Integer> contents, long tick, String person) {
        if (welcomes.values().stream().noneMatch(place -> place.test(c))) return false;
        observe(c, contents, tick, person);
        return true;
    }

    /**
     * A container from a saved memory: known, but seen so long ago that anyone relying on it looks again.
     * {@code single}: it was seen as a single chest. {@code other}: the larger half it was kept with, if a double.
     */
    public void restore(Cell c, Map<String, Integer> contents, String by, boolean single, Cell other) {
        observe(c, contents, 0, by);
        Cell k = key(c);
        if (single) singles.add(k);
        else singles.remove(k);
        if (other != null && !halves.containsKey(k)) mate(k, other);
    }

    /** Whether the record kept under {@code key} was last seen while the block was a single container. */
    public boolean seenSingle(Cell key) {
        return singles.contains(key);
    }

    /** The larger half the record kept under {@code key} stands for, when it is a double chest. */
    public Optional<Cell> otherOf(Cell key) {
        return Optional.ofNullable(halves.get(key)).filter(o -> o.compareTo(key) > 0);
    }

    private void mate(Cell small, Cell large) {
        halves.put(small, large);
        halves.put(large, small);
    }

    /** The container at {@code c} is gone: what either half of a double chest said goes with it. */
    public void forget(Cell c) {
        lost(c, otherHalf(c));
    }

    /** The container at {@code c} (and its other half) is no more: its record goes, and so does what was reserved at it. */
    private void lost(Cell c, Optional<Cell> other) {
        drop(c);
        unreserve(c);
        other.ifPresent(o -> {
            drop(o);
            unreserve(o);
        });
    }

    private void unreserve(Cell c) {
        reservations.removeIf(r -> r.cell().equals(c));
    }

    /** Before a saved memory replaces this one. */
    void clearContainers() {
        records++;
        if (!containers.isEmpty()) cells++;
        containers.clear();
        singles.clear();
        halves.clear();
    }

    /** The container at {@code c}, either half of a double chest; only that cell and its other half are checked live. */
    public Optional<Container> container(Cell c) {
        Optional<Cell> other = otherHalf(c);
        if (other.isPresent()) join(c, other.get());
        else settle(c);
        return Optional.ofNullable(containers.get(keyOf(c, other)));
    }

    /** Every container, each settled against its live block first. */
    public List<Container> containers() {
        return containers(c -> true);
    }

    /**
     * The containers whose kept cell {@code wanted} accepts, settled against their live blocks first. A record is
     * settled only when {@code wanted} accepts its cell or one beside it: a double chest is kept under one of its
     * halves, which is always beside the cell a record of the other half was made at. The rest are not read.
     */
    public List<Container> containers(Predicate<Cell> wanted) {
        settleAll(wanted);
        List<Container> out = new ArrayList<>();
        for (Container c : containers.values()) if (wanted.test(c.cell())) out.add(c);
        return List.copyOf(out);
    }

    /** Slots of the container at {@code c}: a single one's where its block cannot be seen. */
    public int slots(Cell c) {
        int slots = world == null ? 0 : BoxSlots.of(world.state(c));
        return slots > 0 ? slots : BoxSlots.SINGLE;
    }

    public Map<String, Integer> stored() {
        Map<String, Integer> total = new TreeMap<>();
        for (Container c : containers()) c.contents().forEach((item, n) -> total.merge(item, n, Integer::sum));
        return total;
    }

    /** What of {@code item} the container holds that no body but {@code forBody} is walking for. */
    public int available(Cell c, String item, String forBody, long tick) {
        Container known = container(c).orElse(null);
        if (known == null) return 0;
        return Math.max(0, known.contents().getOrDefault(item, 0) - reservedAt(c, item, forBody, tick));
    }

    /**
     * Settles every container whose live block is loaded: one no longer a container is dropped, and the records of
     * two chests seen single and joined since become one. One world read per container, two more per double chest.
     */
    private void settleAll(Predicate<Cell> wanted) {
        if (world == null) return;
        for (Cell c : List.copyOf(containers.keySet())) {
            if (!containers.containsKey(c)) continue; // its other half has taken it in
            if (!near(c, wanted)) continue;
            String state = world.state(c);
            if (state == null) continue; // unloaded: kept as it is
            int slots = BoxSlots.of(state);
            Cell mate = halves.get(c);
            if (mate != null && split(c, mate)) continue;
            if (slots == 0) lost(c, Optional.empty());
            else if (slots == 2 * BoxSlots.SINGLE) otherHalf(c).ifPresent(o -> join(c, o));
        }
    }

    /** {@code c} or a cell beside it (where the other half of a double chest stands) is accepted. */
    private static boolean near(Cell c, Predicate<Cell> wanted) {
        return wanted.test(c) || wanted.test(c.offset(1, 0, 0)) || wanted.test(c.offset(-1, 0, 0))
            || wanted.test(c.offset(0, 0, 1)) || wanted.test(c.offset(0, 0, -1));
    }

    /** Drops the container kept under {@code c} if its live block is loaded and is no longer a container. */
    private void settle(Cell c) {
        Cell mate = halves.get(c);
        if (mate != null && split(c, mate)) return;
        if (containers.containsKey(c) && gone(c)) lost(c, Optional.empty());
    }

    /**
     * The double chest of halves {@code a} and {@code b}, kept under the smaller. A record under the other half, or
     * one under the key seen while it was a single chest, is a look at half the chest: both known halves add up,
     * as old as the older look; a half never seen leaves the whole chest unopened.
     */
    private void join(Cell a, Cell b) {
        Cell k = a.compareTo(b) <= 0 ? a : b;
        Cell other = k.equals(a) ? b : a;
        Container half = lose(other);
        singles.remove(other);
        rehome(other, k);
        mate(k, other);
        boolean keptSingle = singles.remove(k);
        if (half == null && !keptSingle) return;
        Container kept = containers.get(k);
        keep(k, both(k, kept, half));
    }

    /**
     * The double chest kept under the smaller of {@code a} and {@code b} no longer is one, both halves loaded: each
     * half still standing is a single chest of its own. What it holds is certain only when the double was known
     * empty; otherwise it is unopened until seen again, and any reservations on either half are dropped so nobody
     * relies on phantom stock before re-reading the surviving half. Returns whether it was split.
     */
    private boolean split(Cell a, Cell b) {
        if (world == null) return false;
        Cell k = a.compareTo(b) <= 0 ? a : b;
        Cell m = k.equals(a) ? b : a;
        if (world.state(k) == null || world.state(m) == null) return false;
        if (otherHalf(k).filter(m::equals).isPresent()) return false;
        halves.remove(k);
        halves.remove(m);
        unreserve(k);
        unreserve(m);
        Container was = lose(k);
        singles.remove(k);
        if (was == null) return true;
        boolean empty = was.known() && was.contents().isEmpty();
        for (Cell half : List.of(k, m)) {
            if (BoxSlots.of(world.state(half)) != BoxSlots.SINGLE) continue;
            keep(half, empty
                ? new Container(half, Map.of(), was.seenTick(), was.seenBy())
                : new Container(half, Map.of(), -1, null));
            if (empty) singles.add(half);
        }
        return true;
    }

    private static Container both(Cell k, Container kept, Container half) {
        if (kept == null || half == null || !kept.known() || !half.known()) return new Container(k, Map.of(), -1, null);
        Map<String, Integer> sum = new TreeMap<>(kept.keyed());
        half.keyed().forEach((item, n) -> sum.merge(item, n, Integer::sum));
        Container older = half.seenTick() < kept.seenTick() ? half : kept;
        return new Container(k, Collections.unmodifiableMap(new TreeMap<>(ItemKey.byId(sum))),
            Collections.unmodifiableMap(ItemKey.exactOnly(sum)), older.seenTick(), older.seenBy());
    }

    private void keep(Cell k, Container c) {
        records++;
        if (containers.put(k, c) == null) cells++;
    }

    private Container lose(Cell k) {
        records++;
        Container was = containers.remove(k);
        if (was != null) cells++;
        return was;
    }

    private void drop(Cell c) {
        lose(c);
        singles.remove(c);
        Cell mate = halves.remove(c);
        if (mate != null) halves.remove(mate);
    }

    private boolean gone(Cell c) {
        if (world == null) return false;
        String state = world.state(c);
        return state != null && BoxSlots.of(state) == 0;
    }

    /** The live block at {@code c} is loaded and opens as one single container. */
    private boolean single(Cell c) {
        return world != null && BoxSlots.of(world.state(c)) == BoxSlots.SINGLE;
    }

    private static Cell keyOf(Cell c, Optional<Cell> other) {
        return other.filter(o -> o.compareTo(c) < 0).orElse(c);
    }

    private static Map<String, Integer> positive(Map<String, Integer> contents) {
        Map<String, Integer> kept = new TreeMap<>();
        contents.forEach((item, n) -> {
            if (n > 0) kept.put(item, n);
        });
        return Collections.unmodifiableMap(kept);
    }

    // ---- reservations ----

    public void reserve(String bodyId, Cell c, Map<String, Integer> items, long tick) {
        release(bodyId, c);
        Cell k = key(c);
        items.forEach((item, n) -> {
            if (n > 0) reservations.add(new Reservation(bodyId, k, item, n, tick + RESERVE_TTL));
        });
    }

    /** The record that was kept under {@code from} is now kept under {@code to}: what was reserved at it goes along. */
    private void rehome(Cell from, Cell to) {
        if (from.equals(to)) return;
        reservations.replaceAll(r -> r.cell().equals(from)
            ? new Reservation(r.body(), to, r.item(), r.count(), r.expires()) : r);
    }

    public void renew(String bodyId, long tick) {
        reservations.replaceAll(r -> r.body().equals(bodyId)
            ? new Reservation(r.body(), r.cell(), r.item(), r.count(), tick + RESERVE_TTL) : r);
    }

    public void release(String bodyId, Cell c) {
        Predicate<Cell> here = at(c);
        reservations.removeIf(r -> r.body().equals(bodyId) && here.test(r.cell()));
    }

    /**
     * Either half of the container at {@code c}: a reservation made while a chest was single stays under the cell it
     * was made at, and holds for the double chest it joins.
     */
    private Predicate<Cell> at(Cell c) {
        Optional<Cell> other = otherHalf(c);
        return cell -> cell.equals(c) || other.filter(cell::equals).isPresent();
    }

    public void releaseAll(String bodyId) {
        reservations.removeIf(r -> r.body().equals(bodyId));
    }

    /** The live reservations, each under the cell its container's record is kept at now. */
    public List<Reservation> reservations(long tick) {
        for (Cell c : new TreeSet<>(reservations.stream().map(Reservation::cell).toList())) container(c);
        List<Reservation> live = new ArrayList<>();
        for (Reservation r : reservations) if (tick < r.expires()) live.add(r);
        live.sort(ORDER);
        return live;
    }

    /** What of {@code item} at {@code c} bodies other than {@code exceptBody} are walking for. */
    public int reservedAt(Cell c, String item, String exceptBody, long tick) {
        if (world != null && !reservations.isEmpty()) container(c);
        Predicate<Cell> here = at(c);
        int n = 0;
        for (Reservation r : reservations) {
            if (tick < r.expires() && here.test(r.cell()) && r.item().equals(item) && !r.body().equals(exceptBody)) {
                n += r.count();
            }
        }
        return n;
    }

    /** What of {@code item} the bodies {@code by} accepts are walking for, wherever it is. */
    public int reserved(String item, Predicate<String> by, long tick) {
        if (world != null && !reservations.isEmpty()) {
            Set<Cell> live = new TreeSet<>();
            for (Reservation r : reservations) {
                if (tick < r.expires() && r.item().equals(item) && by.test(r.body())) live.add(r.cell());
            }
            for (Cell c : live) container(c);
        }
        int n = 0;
        for (Reservation r : reservations) {
            if (tick < r.expires() && r.item().equals(item) && by.test(r.body())) n += r.count();
        }
        return n;
    }
}
