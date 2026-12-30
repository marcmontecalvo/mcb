package com.vulpine.mcb.core.companion;

import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import java.util.function.UnaryOperator;

/**
 * The named places of a world. {@code home} and {@code death} belong to one body; every other name is shared by all
 * bodies. A place is keyed by (owner or shared, dimension, name). A body is given by its id everywhere; whose places they are is
 * {@link #owners}' to say, as an id may last no longer than a session. Thread-safe; the listener runs outside the lock.
 */
public final class PlaceBook {
    public static final String HOME = "home";
    public static final String DEATH = "death";
    public static final String PLACE = "place";
    private static final int MAX_NAME = 256;
    private static final int MAX_COORD = 30_000_000;

    /** One named place; {@code owner} is the body it belongs to, or null when every body shares it. */
    public record Place(String name, String kind, String owner, String dimension, Cell cell, String provenance) {}

    private final Map<String, Place> places = new LinkedHashMap<>();
    private volatile Runnable onChange = () -> {};
    private volatile UnaryOperator<String> owners = body -> body;

    /** What a body's own places are filed under: something that outlives its id, so that its home is still its home after a restart. */
    public void owners(UnaryOperator<String> owners) {
        this.owners = owners;
    }

    /** Drops the places of these owners, who are nobody any more. Tells no listener: this is startup. */
    public synchronized void forgetOwners(Predicate<String> gone) {
        places.values().removeIf(place -> place.owner() != null && gone.test(place.owner()));
    }

    /** Called after every set or remove that changed something (not after {@link #load}). */
    public void onChange(Runnable listener) {
        onChange = listener == null ? () -> {} : listener;
    }

    /** The kind a name has: {@code home}, {@code death}, else {@code place}. */
    public static String kindOf(String name) {
        return HOME.equals(name) ? HOME : DEATH.equals(name) ? DEATH : PLACE;
    }

    private static String key(String owner, String dimension, String name) {
        return (owner == null ? "" : owner) + "\u0000" + dimension + "\u0000" + name;
    }

    private static String ownerOf(String kind, String body) {
        return PLACE.equals(kind) ? null : body;
    }

    /**
     * Stores the place, replacing one of the same key.
     *
     * @throws IllegalArgumentException a blank or over-long name, or a coordinate beyond 30,000,000
     */
    public Place set(String body, String dimension, String name, Cell cell, String provenance) {
        Place p = make(owners.apply(body), dimension, name, cell, provenance);
        synchronized (this) {
            places.put(key(p.owner(), dimension, p.name()), p);
        }
        onChange.run();
        return p;
    }

    private static Place make(String body, String dimension, String name, Cell cell, String provenance) {
        if (name == null || name.isBlank() || name.length() > MAX_NAME) {
            throw new IllegalArgumentException("bad_request: name");
        }
        if (Math.abs((long) cell.x()) > MAX_COORD || Math.abs((long) cell.y()) > MAX_COORD
                || Math.abs((long) cell.z()) > MAX_COORD) {
            throw new IllegalArgumentException("bad_request: pos");
        }
        String kind = kindOf(name);
        return new Place(name, kind, ownerOf(kind, body), dimension, cell, provenance == null ? "named" : provenance);
    }

    /** Drops the place the body would find by this name; false when there was none. */
    public boolean remove(String body, String dimension, String name) {
        boolean removed;
        synchronized (this) {
            removed = places.remove(key(ownerOf(kindOf(name), owners.apply(body)), dimension, name)) != null;
        }
        if (removed) onChange.run();
        return removed;
    }

    /** The body's own place of that name first, then the shared one; null when neither exists. */
    public synchronized Place find(String body, String dimension, String name) {
        Place own = places.get(key(owners.apply(body), dimension, name));
        return own != null ? own : places.get(key(null, dimension, name));
    }

    /** The same, and when this dimension has none of that name the one of another (its own first, then by dimension). */
    public synchronized Place findAnywhere(String body, String dimension, String name) {
        Place here = find(body, dimension, name);
        return here != null ? here : listAll(body, dimension).stream().filter(p -> p.name().equals(name))
            .min(Comparator.comparing((Place p) -> p.owner() == null)).orElse(null);
    }

    /** What a body asked for a place it does not know is told: the ones it knows, those of other dimensions with theirs. */
    String unknown(String body, String dimension, String name) {
        return "I don't know a place called '" + name + "'; known: " + String.join(", ", listAll(body, dimension).stream()
            .map(p -> p.dimension().equals(dimension) ? p.name() : p.name() + " (" + Journey.named(p.dimension()) + ")").toList());
    }

    /** The body's own and the shared places of every dimension: this one's first, each dimension's by name. */
    public synchronized List<Place> listAll(String body, String dimension) {
        List<Place> out = new ArrayList<>(list(body, dimension));
        places.values().stream().map(Place::dimension).distinct().filter(d -> !d.equals(dimension)).sorted()
            .forEach(d -> out.addAll(list(body, d)));
        return out;
    }

    /** The body's own and the shared places of that dimension, by name. */
    public synchronized List<Place> list(String body, String dimension) {
        List<Place> out = new ArrayList<>();
        String owner = owners.apply(body);
        for (Place p : places.values()) {
            if (p.dimension().equals(dimension) && (p.owner() == null || p.owner().equals(owner))) out.add(p);
        }
        out.sort(Comparator.comparing(Place::name));
        return out;
    }

    /** The places as plain data, for a file: what {@link #load} reads back. */
    public synchronized Map<String, Object> save() {
        List<Map<String, Object>> entries = new ArrayList<>();
        for (Place p : places.values()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("name", p.name());
            m.put("kind", p.kind());
            if (p.owner() != null) m.put("owner", p.owner());
            m.put("dimension", p.dimension());
            m.put("pos", List.of(p.cell().x(), p.cell().y(), p.cell().z()));
            m.put("provenance", p.provenance());
            entries.add(m);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("version", 1);
        out.put("places", entries);
        return out;
    }

    /**
     * Restores what {@link #save} wrote (numbers may be doubles, as a JSON reader gives them). An entry it cannot read is
     * skipped. Tells no listener: this is startup.
     */
    public void load(Map<String, ?> saved) {
        if (!(saved.get("places") instanceof List<?> entries)) return;
        for (Object o : entries) {
            Place p = read(o);
            if (p != null) {
                synchronized (this) {
                    places.put(key(p.owner(), p.dimension(), p.name()), p);
                }
            }
        }
    }

    private static Place read(Object o) {
        if (!(o instanceof Map<?, ?> m) || !(m.get("name") instanceof String name)
                || !(m.get("dimension") instanceof String dim) || !(m.get("pos") instanceof List<?> xyz) || xyz.size() != 3
                || !(xyz.get(0) instanceof Number x) || !(xyz.get(1) instanceof Number y) || !(xyz.get(2) instanceof Number z)) {
            return null;
        }
        String owner = m.get("owner") instanceof String s ? s : null;
        String provenance = m.get("provenance") instanceof String s ? s : "named";
        try {
            Place p = make(owner, dim, name, new Cell(x.intValue(), y.intValue(), z.intValue()), provenance);
            return PLACE.equals(p.kind()) || owner != null ? p : null;
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
