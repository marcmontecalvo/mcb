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
import java.util.TreeMap;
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

    /** What {@code by} saw in the container at {@code tick}: replaces what was known. */
    public void observe(Cell c, Map<String, Integer> contents, long tick, String by) {
        Cell k = key(c);
        containers.put(k, new Container(k, positive(contents), tick, by));
    }

    /** A container from a saved memory: known, but seen so long ago that anyone relying on it looks again. */
    public void restore(Cell c, Map<String, Integer> contents, String by) {
        observe(c, contents, 0, by);
    }

    public void forget(Cell c) {
        containers.remove(key(c));
    }

    /** Before a saved memory replaces this one. */
    void clearContainers() {
        containers.clear();
    }

    /** The container at {@code c}, either half of a double chest; only that cell and its other half are checked live. */
    public Optional<Container> container(Cell c) {
        Optional<Cell> other = otherHalf(c);
        settle(c);
        other.ifPresent(this::settle);
        return Optional.ofNullable(containers.get(other.filter(o -> o.compareTo(c) < 0).orElse(c)));
    }

    public List<Container> containers() {
        prune();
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

    /** Drops every container whose live block is loaded and is no longer a container. */
    private void prune() {
        containers.keySet().removeIf(this::gone);
    }

    /** Drops the container kept under {@code c} if its live block is loaded and is no longer a container. */
    private void settle(Cell c) {
        if (containers.containsKey(c) && gone(c)) containers.remove(c);
    }

    private boolean gone(Cell c) {
        if (world == null) return false;
        String state = world.state(c);
        return state != null && BoxSlots.of(state) == 0;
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
        Cell k = key(c);
        reservations.removeIf(r -> r.body().equals(bodyId) && r.cell().equals(k));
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
        Cell k = key(c);
        int n = 0;
        for (Reservation r : reservations) {
            if (tick < r.expires() && r.cell().equals(k) && r.item().equals(item) && !r.body().equals(exceptBody)) {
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
