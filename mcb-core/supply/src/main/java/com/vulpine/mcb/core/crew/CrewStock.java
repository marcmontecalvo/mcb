package com.vulpine.mcb.core.crew;

import com.vulpine.mcb.core.item.BoxSlots;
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
 * container, kept under its smaller half. Ticks only.
 */
public final class CrewStock {
    /** A container the crew knows; {@code seenTick} is -1, contents empty and {@code seenBy} null until first seen. */
    public record Container(Cell cell, Map<String, Integer> contents, long seenTick, String seenBy) {
        public boolean known() { return seenTick >= 0; }
    }

    /** Stock a body is walking for; frees itself at {@code expires} unless the fetch renews it. */
    public record Reservation(String body, Cell cell, String item, int count, long expires) {}

    public static final long RESERVE_TTL = 600;

    private static final Comparator<Reservation> ORDER = Comparator
        .comparing(Reservation::body).thenComparing(Reservation::cell).thenComparing(Reservation::item);

    private final WorldView world;
    private final Map<Cell, Container> containers = new TreeMap<>();
    /** Keys whose record was last seen while the block was a single container: a chest joined to it later is half seen. */
    private final Set<Cell> singles = new TreeSet<>();
    private final List<Reservation> reservations = new ArrayList<>();

    /** {@code world} null: nothing is pruned and no chest is seen joined (slots are a single chest's). */
    public CrewStock(WorldView world) {
        this.world = world;
    }

    public WorldView world() { return world; }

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
        containers.putIfAbsent(k, new Container(k, Map.of(), -1, null));
    }

    /**
     * What {@code by} saw in the container at {@code tick}: replaces what was known, of both halves of a double
     * chest. Remembers whether the block was a single container then, so a chest joined later is not taken whole.
     */
    public void observe(Cell c, Map<String, Integer> contents, long tick, String by) {
        Optional<Cell> other = otherHalf(c);
        Cell k = keyOf(c, other);
        other.ifPresent(o -> drop(k.equals(c) ? o : c));
        containers.put(k, new Container(k, positive(contents), tick, by));
        if (other.isEmpty() && single(c)) singles.add(k);
        else singles.remove(k);
    }

    /** A container from a saved memory: known, but seen so long ago that anyone relying on it looks again. */
    public void restore(Cell c, Map<String, Integer> contents, String by) {
        observe(c, contents, 0, by);
    }

    /** The container at {@code c} is gone: what either half of a double chest said goes with it. */
    public void forget(Cell c) {
        drop(c);
        otherHalf(c).ifPresent(this::drop);
    }

    /** Before a saved memory replaces this one. */
    void clearContainers() {
        containers.clear();
        singles.clear();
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
        settleAll();
        return List.copyOf(containers.values());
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
    private void settleAll() {
        if (world == null) return;
        for (Cell c : List.copyOf(containers.keySet())) {
            if (!containers.containsKey(c)) continue; // its other half has taken it in
            String state = world.state(c);
            if (state == null) continue; // unloaded: kept as it is
            int slots = BoxSlots.of(state);
            if (slots == 0) drop(c);
            else if (slots == 2 * BoxSlots.SINGLE) otherHalf(c).ifPresent(o -> join(c, o));
        }
    }

    /** Drops the container kept under {@code c} if its live block is loaded and is no longer a container. */
    private void settle(Cell c) {
        if (containers.containsKey(c) && gone(c)) drop(c);
    }

    /**
     * The double chest of halves {@code a} and {@code b}, kept under the smaller. A record under the other half, or
     * one under the key seen while it was a single chest, is a look at half the chest: both known halves add up,
     * as old as the older look; a half never seen leaves the whole chest unopened.
     */
    private void join(Cell a, Cell b) {
        Cell k = a.compareTo(b) <= 0 ? a : b;
        Cell other = k.equals(a) ? b : a;
        Container half = containers.remove(other);
        singles.remove(other);
        boolean keptSingle = singles.remove(k);
        if (half == null && !keptSingle) return;
        Container kept = containers.get(k);
        containers.put(k, both(k, kept, half));
    }

    private static Container both(Cell k, Container kept, Container half) {
        if (kept == null || half == null || !kept.known() || !half.known()) return new Container(k, Map.of(), -1, null);
        Map<String, Integer> sum = new TreeMap<>(kept.contents());
        half.contents().forEach((item, n) -> sum.merge(item, n, Integer::sum));
        Container older = half.seenTick() < kept.seenTick() ? half : kept;
        return new Container(k, Collections.unmodifiableMap(sum), older.seenTick(), older.seenBy());
    }

    private void drop(Cell c) {
        containers.remove(c);
        singles.remove(c);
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

    public List<Reservation> reservations(long tick) {
        List<Reservation> live = new ArrayList<>();
        for (Reservation r : reservations) if (tick < r.expires()) live.add(r);
        live.sort(ORDER);
        return live;
    }

    /** What of {@code item} at {@code c} bodies other than {@code exceptBody} are walking for. */
    public int reservedAt(Cell c, String item, String exceptBody, long tick) {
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
        int n = 0;
        for (Reservation r : reservations) {
            if (tick < r.expires() && r.item().equals(item) && by.test(r.body())) n += r.count();
        }
        return n;
    }
}
