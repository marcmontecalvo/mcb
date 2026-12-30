package com.vulpine.mcb.core.companion;

import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;

/**
 * What the world remembers of each companion between runs, by the name players know it by: the cell it last stood in
 * well ({@link SafeSpot}), the order it goes on with after a death or a restart (plain data, the order desk's own) and the guard settings it was given in play (the ones changed from its profile). Thread-safe;
 * the listener runs outside the lock. Saved as plain data like the {@link PlaceBook}.
 */
public final class CompanionBook {
    /** The guard's numeric settings, the only ones a companion keeps. */
    public static final Set<String> DEFENSE_KEYS = Set.of("floor_health", "threat_radius", "ally_radius", "base_radius");
    public static final String OVERWORLD = "minecraft:overworld";
    private static final int VERSION = 1;
    private static final int MAX_COORD = 30_000_000;

    private static final class Entry {
        Cell position;
        String dimension = OVERWORLD;
        final Map<String, Double> defense = new TreeMap<>();
        Map<String, Object> order;

        boolean empty() {
            return position == null && defense.isEmpty() && order == null;
        }
    }

    private final Map<String, Entry> companions = new LinkedHashMap<>();
    private volatile Runnable onChange = () -> { };

    /** Called after every change (not after {@link #load}). */
    public void onChange(Runnable listener) {
        onChange = listener == null ? () -> { } : listener;
    }

    /** Whether the book holds anything for this companion. */
    public synchronized boolean known(String name) {
        return companions.containsKey(name);
    }

    /** Where the companion was last kept, or null. */
    public synchronized Cell position(String name) {
        Entry entry = companions.get(name);
        return entry == null ? null : entry.position;
    }

    /** The dimension of {@link #position}; the overworld when nothing is kept. */
    public synchronized String dimension(String name) {
        Entry entry = companions.get(name);
        return entry == null ? OVERWORLD : entry.dimension;
    }

    /** {@link #position(String, Cell, String)} in the overworld. */
    public void position(String name, Cell cell) {
        position(name, cell, OVERWORLD);
    }

    /**
     * Keeps where the companion stands well; null forgets it.
     *
     * @throws IllegalArgumentException a coordinate beyond 30,000,000
     */
    public void position(String name, Cell cell, String dimension) {
        if (cell != null && (Math.abs(cell.x()) > MAX_COORD || Math.abs(cell.y()) > MAX_COORD || Math.abs(cell.z()) > MAX_COORD)) {
            throw new IllegalArgumentException("position out of the world: " + cell);
        }
        boolean changed;
        synchronized (this) {
            Entry entry = companions.get(name);
            if (entry == null && cell == null) return;
            if (entry == null) entry = companions.computeIfAbsent(name, n -> new Entry());
            changed = !java.util.Objects.equals(entry.position, cell) || cell != null && !dimension.equals(entry.dimension);
            entry.position = cell;
            entry.dimension = cell == null ? OVERWORLD : dimension;
            if (entry.empty()) companions.remove(name);
        }
        if (changed) onChange.run();
    }

    /** The guard settings kept for the companion (a copy), empty when there are none. */
    public synchronized Map<String, Double> defense(String name) {
        Entry entry = companions.get(name);
        return entry == null ? Map.of() : new TreeMap<>(entry.defense);
    }

    /**
     * Merges settings over the ones kept.
     *
     * @throws IllegalArgumentException a key that is not one of the guard's numbers, or a value that is not finite
     */
    public void defense(String name, Map<String, Double> changes) {
        for (var change : changes.entrySet()) {
            if (!DEFENSE_KEYS.contains(change.getKey())) throw new IllegalArgumentException("unknown defense setting: " + change.getKey());
            if (change.getValue() == null || !Double.isFinite(change.getValue())) {
                throw new IllegalArgumentException(change.getKey() + " must be a number");
            }
        }
        boolean changed = false;
        synchronized (this) {
            if (changes.isEmpty()) return;
            Entry entry = companions.computeIfAbsent(name, n -> new Entry());
            for (var change : changes.entrySet()) {
                changed |= !change.getValue().equals(entry.defense.put(change.getKey(), change.getValue()));
            }
        }
        if (changed) onChange.run();
    }

    /** The order the companion goes on with, or null. */
    public synchronized Map<String, Object> order(String name) {
        Entry entry = companions.get(name);
        return entry == null ? null : entry.order;
    }

    /** Keeps the order the companion goes on with; null: none. */
    public void order(String name, Map<String, Object> order) {
        synchronized (this) {
            Entry entry = companions.get(name);
            if (Objects.equals(order, entry == null ? null : entry.order)) return;
            if (entry == null) companions.put(name, entry = new Entry());
            entry.order = order == null ? null : Collections.unmodifiableMap(new LinkedHashMap<>(order));
        }
        onChange.run();
    }

    /** The book as plain data: {@code {version, companions: {name: {position: [x,y,z], dimension?: name, defense: {key: number}, order?: {...}}}}}. */
    public synchronized Map<String, Object> save() {
        var out = new LinkedHashMap<String, Object>();
        for (var kept : companions.entrySet()) {
            var row = new LinkedHashMap<String, Object>();
            Cell at = kept.getValue().position;
            if (at != null) row.put("position", List.of(at.x(), at.y(), at.z()));
            if (at != null && !kept.getValue().dimension.equals(OVERWORLD)) row.put("dimension", kept.getValue().dimension);
            if (!kept.getValue().defense.isEmpty()) row.put("defense", new TreeMap<>(kept.getValue().defense));
            if (kept.getValue().order != null) row.put("order", kept.getValue().order);
            out.put(kept.getKey(), row);
        }
        return Map.of("version", VERSION, "companions", out);
    }

    /**
     * Replaces the book with saved data. A setting that is unknown or not a number, and a position that is not three
     * numbers, is dropped and the rest kept.
     *
     * @throws IllegalArgumentException data of another version or without its companions
     */
    public void load(Map<String, Object> saved) {
        if (!(saved.get("version") instanceof Number version) || version.intValue() != VERSION
            || !(saved.get("companions") instanceof Map<?, ?> rows)) {
            throw new IllegalArgumentException("not a companion book of version " + VERSION);
        }
        var read = new LinkedHashMap<String, Entry>();
        for (var row : rows.entrySet()) {
            if (!(row.getValue() instanceof Map<?, ?> fields)) continue;
            var entry = new Entry();
            entry.position = cell(fields.get("position"));
            if (entry.position != null && fields.get("dimension") instanceof String dimension) entry.dimension = dimension;
            if (fields.get("defense") instanceof Map<?, ?> kept) {
                for (var setting : kept.entrySet()) {
                    if (DEFENSE_KEYS.contains(setting.getKey()) && setting.getValue() instanceof Number n
                        && Double.isFinite(n.doubleValue())) {
                        entry.defense.put((String) setting.getKey(), n.doubleValue());
                    }
                }
            }
            if (fields.get("order") instanceof Map<?, ?> order) {
                var kept = new LinkedHashMap<String, Object>();
                order.forEach((key, value) -> kept.put(String.valueOf(key), value));
                entry.order = Collections.unmodifiableMap(kept);
            }
            if (!entry.empty()) read.put(String.valueOf(row.getKey()), entry);
        }
        synchronized (this) {
            companions.clear();
            companions.putAll(read);
        }
    }

    private static Cell cell(Object value) {
        if (!(value instanceof List<?> parts) || parts.size() != 3) return null;
        var numbers = new ArrayList<Integer>();
        for (Object part : parts) {
            if (!(part instanceof Number n) || !Double.isFinite(n.doubleValue()) || Math.abs(n.doubleValue()) > MAX_COORD) return null;
            numbers.add((int) Math.floor(n.doubleValue()));
        }
        return new Cell(numbers.get(0), numbers.get(1), numbers.get(2));
    }
}
