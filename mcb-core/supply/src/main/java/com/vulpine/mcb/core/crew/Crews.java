package com.vulpine.mcb.core.crew;

import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldView;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Function;

/**
 * The server's crews: which bodies share what they know of containers, one {@link CrewStock} per crew and
 * dimension. Every body is in exactly one crew ({@link #DEFAULT} unless assigned); a crew of its own turns
 * sharing off for it. What a body carries is read live from it, never stored. Ticks only.
 */
public final class Crews {
    public static final String DEFAULT = "all";

    private record Place(String crew, String dimension) implements Comparable<Place> {
        @Override
        public int compareTo(Place o) {
            int c = crew.compareTo(o.crew);
            return c != 0 ? c : dimension.compareTo(o.dimension);
        }
    }

    private record Attached(Body body, String dimension) {}

    private final Function<String, WorldView> worlds;
    private final Map<Place, CrewStock> stocks = new TreeMap<>();
    private final Map<String, String> crewOf = new TreeMap<>();
    private final Map<String, Attached> attached = new TreeMap<>();

    /**
     * {@code worlds}: the live world of a dimension, asked once, when its first stock is made; it throws
     * {@link IllegalArgumentException} for a dimension the server does not have.
     */
    public Crews(Function<String, WorldView> worlds) {
        this.worlds = worlds;
    }

    // ---- membership ----

    /** Moves the body to {@code crew}; what it had reserved in its old crew is let go. */
    public void assign(String bodyId, String crew) {
        if (crew == null || crew.isBlank()) throw new IllegalArgumentException("crew must not be blank");
        stockOf(bodyId).ifPresent(s -> s.releaseAll(bodyId));
        if (crew.equals(DEFAULT)) crewOf.remove(bodyId);
        else crewOf.put(bodyId, crew);
    }

    public String crewOf(String bodyId) {
        return crewOf.getOrDefault(bodyId, DEFAULT);
    }

    /** The body is in {@code dimension} now; attaching again elsewhere lets go of what it reserved there. */
    public void attach(Body body, String dimension) {
        Attached was = attached.get(body.id());
        if (was != null && !was.dimension().equals(dimension)) stockOf(body.id()).ifPresent(s -> s.releaseAll(body.id()));
        attached.put(body.id(), new Attached(body, dimension));
    }

    /** The body is gone: it is no member anywhere and holds no reservation. Its crew is kept for when it returns. */
    public void detach(String bodyId) {
        stockOf(bodyId).ifPresent(s -> s.releaseAll(bodyId));
        attached.remove(bodyId);
    }

    public Optional<String> dimensionOf(String bodyId) {
        return Optional.ofNullable(attached.get(bodyId)).map(Attached::dimension);
    }

    /** The stock of the body's crew in the dimension it is attached in; empty when it is not attached. */
    public Optional<CrewStock> stockOf(String bodyId) {
        return dimensionOf(bodyId).map(dim -> stock(crewOf(bodyId), dim));
    }

    /** The attached bodies of {@code crew} in {@code dimension}, by id. */
    public List<Body> members(String crew, String dimension) {
        List<Body> out = new ArrayList<>();
        attached.forEach((id, a) -> {
            if (a.dimension().equals(dimension) && crewOf(id).equals(crew)) out.add(a.body());
        });
        return out;
    }

    // ---- stock ----

    /**
     * Made on first use; everyone asking for the same crew and dimension gets the same object. A dimension the
     * server does not have (its world refused with {@link IllegalArgumentException}, as a saved memory may name
     * one a mod no longer adds) gets a stock without a world: what was seen there is kept, and saved again. Such a
     * stock takes the world as soon as its dimension has one, and stays the same object.
     */
    public CrewStock stock(String crew, String dimension) {
        CrewStock stock = stocks.computeIfAbsent(new Place(crew, dimension), p -> new CrewStock(world(dimension)));
        if (stock.world() == null) stock.adopt(world(dimension));
        return stock;
    }

    /** A person closed a container in {@code dimension}: every crew with a job that welcomes it there knows what is in it. */
    public void personLeft(String dimension, Cell c, Map<String, Integer> contents, long tick, String person) {
        stocks.forEach((place, stock) -> {
            if (place.dimension().equals(dimension)) stock.left(c, contents, tick, person);
        });
    }

    private WorldView world(String dimension) {
        try {
            return worlds.apply(dimension);
        } catch (IllegalArgumentException notThere) {
            return null;
        }
    }

    /** Per crew and dimension (stocks made so far, and those with members): containers, members, reservations, sightings. */
    public List<Map<String, Object>> snapshot(long tick) {
        var places = new TreeSet<>(stocks.keySet());
        attached.forEach((id, a) -> places.add(new Place(crewOf(id), a.dimension())));
        List<Map<String, Object>> out = new ArrayList<>();
        for (Place p : places) {
            CrewStock stock = stock(p.crew(), p.dimension());
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("crew", p.crew());
            m.put("dimension", p.dimension());
            List<Object> boxes = new ArrayList<>();
            for (CrewStock.Container c : stock.containers()) {
                Map<String, Object> box = new LinkedHashMap<>();
                box.put("cell", c.cell().text());
                box.put("contents", new LinkedHashMap<>(c.contents()));
                box.put("seen_by", c.seenBy());
                box.put("seen_tick", c.seenTick());
                boxes.add(box);
            }
            m.put("containers", boxes);
            Map<String, Object> members = new LinkedHashMap<>();
            for (Body b : members(p.crew(), p.dimension())) members.put(b.id(), new LinkedHashMap<>(b.inventory().counts()));
            m.put("members", members);
            List<Object> held = new ArrayList<>();
            for (CrewStock.Reservation r : stock.reservations(tick)) {
                Map<String, Object> res = new LinkedHashMap<>();
                res.put("body", r.body());
                res.put("cell", r.cell().text());
                res.put("item", r.item());
                res.put("count", r.count());
                res.put("expires", r.expires());
                held.add(res);
            }
            m.put("reservations", held);
            List<Object> seen = new ArrayList<>();
            for (Sightings.Sighting s : stock.sightings().all()) {
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("block", s.block());
                row.put("cell", s.cell().text());
                row.put("count", s.count());
                row.put("seen_tick", s.seenTick());
                seen.add(row);
            }
            m.put("sightings", seen);
            out.add(m);
        }
        return out;
    }

    // ---- saving ----

    /**
     * {@code {crews: {crew: {dimension: [{cell, contents, seen_by, single?, other?}]}}}}: the containers that
     * were seen; {@code single}: seen as a single chest, {@code other}: the larger half of a double. Unseen
     * ones, reservations and bodies are not kept. Beside it {@code sightings: {crew: {dimension: [...]}}}
     * ({@link Sightings#save}).
     */
    public Map<String, Object> save() {
        Map<String, Object> byCrew = new TreeMap<>(), seenBy = new TreeMap<>();
        stocks.forEach((p, stock) -> {
            put(seenBy, p, stock.sightings().save());
            List<Object> boxes = new ArrayList<>();
            for (CrewStock.Container c : stock.containers()) {
                if (!c.known()) continue;
                Map<String, Object> box = new LinkedHashMap<>();
                box.put("cell", c.cell().text());
                box.put("contents", new TreeMap<>(c.keyed()));
                box.put("seen_by", c.seenBy());
                if (stock.seenSingle(c.cell())) box.put("single", true);
                stock.otherOf(c.cell()).ifPresent(o -> box.put("other", o.text()));
                boxes.add(box);
            }
            put(byCrew, p, boxes);
        });
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("crews", byCrew);
        out.put("sightings", seenBy);
        return out;
    }

    private static void put(Map<String, Object> byCrew, Place p, List<Object> rows) {
        if (rows.isEmpty()) return;
        @SuppressWarnings("unchecked")
        var dims = (Map<String, Object>) byCrew.computeIfAbsent(p.crew(), k -> new TreeMap<String, Object>());
        dims.put(p.dimension(), rows);
    }

    /**
     * Replaces every stock's containers and sightings by {@code saved} (a {@link #save()} map, as parsed from JSON). A loaded
     * container is known with {@code seenTick} 0. Anything malformed refuses the whole map and changes nothing.
     */
    public void load(Map<String, ?> saved) {
        Map<Place, List<Loaded>> read = new TreeMap<>();
        for (var crew : asMap(saved.get("crews"), "crews").entrySet()) {
            for (var dim : asMap(crew.getValue(), "crew " + crew.getKey()).entrySet()) {
                if (!(dim.getValue() instanceof List<?> boxes)) throw new IllegalArgumentException("containers must be a list");
                List<Loaded> list = new ArrayList<>();
                for (Object o : boxes) list.add(Loaded.of(asMap(o, "container")));
                read.put(new Place(crew.getKey(), dim.getKey()), list);
            }
        }
        Map<Place, List<Sightings.Place>> seen = new TreeMap<>();
        // A file from before there were any has none.
        for (var crew : asMap(saved.containsKey("sightings") ? saved.get("sightings") : Map.of(), "sightings").entrySet()) {
            for (var dim : asMap(crew.getValue(), "crew " + crew.getKey()).entrySet()) {
                seen.put(new Place(crew.getKey(), dim.getKey()), Sightings.read(dim.getValue()));
            }
        }
        // The stocks stay the same objects: a job may already hold one.
        stocks.values().forEach(stock -> {
            stock.clearContainers();
            stock.sightings().load(List.of());
        });
        seen.forEach((p, places) -> stock(p.crew(), p.dimension()).sightings().load(places));
        read.forEach((p, boxes) -> {
            CrewStock stock = stock(p.crew(), p.dimension());
            boxes.forEach(b -> stock.restore(b.cell(), b.contents(), b.seenBy(), b.single(), b.other()));
        });
    }

    private record Loaded(Cell cell, Map<String, Integer> contents, String seenBy, boolean single, Cell other) {
        static Loaded of(Map<String, ?> m) {
            Cell cell = cell(m.get("cell"));
            Map<String, Integer> contents = new TreeMap<>();
            for (var e : asMap(m.get("contents"), "contents").entrySet()) {
                if (!(e.getValue() instanceof Number n)) throw new IllegalArgumentException("bad count for " + e.getKey());
                contents.put(e.getKey(), n.intValue());
            }
            Object by = m.get("seen_by");
            if (m.get("single") != null && !(m.get("single") instanceof Boolean)) throw new IllegalArgumentException("bad single");
            Object other = m.get("other");
            return new Loaded(cell, contents, by == null ? null : by.toString(), Boolean.TRUE.equals(m.get("single")),
                other == null ? null : cell(other));
        }

        private static Cell cell(Object text) {
            try {
                return Cell.parse(String.valueOf(text));
            } catch (RuntimeException e) {
                throw new IllegalArgumentException("bad cell: " + text, e);
            }
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<String, ?> asMap(Object o, String what) {
        if (!(o instanceof Map<?, ?> m)) throw new IllegalArgumentException(what + " must be an object");
        return (Map<String, ?>) m;
    }
}
