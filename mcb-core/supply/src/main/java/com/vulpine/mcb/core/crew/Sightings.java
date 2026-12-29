package com.vulpine.mcb.core.crew;

import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldScan;
import com.vulpine.mcb.core.world.WorldView;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * Where a crew has seen what can be gathered, in one dimension: one record for each kind of block and each 16 blocks of
 * the world, so a grove is one place and not two hundred logs. What a record says is believed until the place is loaded
 * and the blocks are gone. Ticks only.
 */
public final class Sightings {
    /** Places kept for one kind of block; the one seen longest ago makes room for a new one. */
    public static final int KEPT = 32;
    /** Blocks of a place remembered one by one: with some of them gone the place is still known by the others. */
    private static final int CELLS = 8;
    private static final int SIZE = 16;

    /** A place where some of {@code block} was: a cell of it, and how many were in sight there at the last look. */
    public record Sighting(String block, Cell cell, int count, long seenTick) {}

    /** A place as it is kept. */
    record Place(String block, List<Cell> cells, int count, long seenTick) {
        Sighting at(Cell cell) { return new Sighting(block, cell, count, seenTick); }
    }

    private final Supplier<WorldView> world;
    private final Map<String, Map<Cell, Place>> places = new TreeMap<>();

    /** {@code world}: the live world, or null while there is none (then nothing is found gone). */
    public Sightings(Supplier<WorldView> world) {
        this.world = world;
    }

    /** What a look round showed at {@code tick}: it replaces what was known of the places it shows. */
    public void note(Collection<WorldScan.Found> found, long tick) {
        var shown = new LinkedHashMap<String, Map<Cell, List<Cell>>>();
        for (var f : found) {
            shown.computeIfAbsent(f.block(), b -> new LinkedHashMap<>()).computeIfAbsent(area(f.cell()), a -> new ArrayList<>()).add(f.cell());
        }
        shown.forEach((block, areas) -> areas.forEach((area, cells) ->
            // The lowest of them: one goes to the foot of a tree.
            keep(area, new Place(block, cells.stream().sorted(Comparator.comparingInt(Cell::y)).limit(CELLS).toList(), cells.size(), tick))));
    }

    private void keep(Cell area, Place place) {
        var kind = places.computeIfAbsent(place.block(), b -> new TreeMap<>());
        kind.put(area, place);
        if (kind.size() <= KEPT) return;
        kind.entrySet().stream().min(Comparator.comparingLong(e -> e.getValue().seenTick())).map(Map.Entry::getKey).ifPresent(kind::remove);
    }

    /** The place nearest to {@code from} with one of these blocks, of those {@code wanted} accepts; what is found gone is forgotten. */
    public Optional<Sighting> nearest(Set<String> blocks, Cell from, Predicate<Cell> wanted) {
        return blocks.stream().sorted().flatMap(block -> standing(block).stream()).filter(s -> wanted.test(s.cell()))
            .min(Comparator.<Sighting>comparingLong(s -> s.cell().distanceSquared(from)).thenComparing(Sighting::cell));
    }

    /** Every place known, by kind. */
    public List<Sighting> all() {
        return List.copyOf(places.keySet()).stream().flatMap(block -> standing(block).stream()).toList();
    }

    private List<Sighting> standing(String block) {
        var kind = places.get(block);
        if (kind == null) return List.of();
        var out = new ArrayList<Sighting>();
        kind.values().removeIf(place -> {
            var cell = place.cells().stream().filter(c -> !gone(c, block)).findFirst();
            cell.ifPresent(c -> out.add(place.at(c)));
            return cell.isEmpty();
        });
        if (kind.isEmpty()) places.remove(block);
        return out;
    }

    /** The cell is loaded and another block is there. */
    private boolean gone(Cell cell, String block) {
        var live = world.get();
        String state = live == null ? null : live.state(cell);
        return state != null && !BlockState.name(state).equals(block);
    }

    private static Cell area(Cell c) {
        return new Cell(Math.floorDiv(c.x(), SIZE), Math.floorDiv(c.y(), SIZE), Math.floorDiv(c.z(), SIZE));
    }

    // ---- saving ----

    /** {@code [{block, cells: ["x,y,z"], count}]}. */
    List<Object> save() {
        var out = new ArrayList<Object>();
        places.values().forEach(kind -> kind.values().forEach(place -> {
            var row = new LinkedHashMap<String, Object>();
            row.put("block", place.block());
            row.put("cells", place.cells().stream().map(Cell::text).toList());
            row.put("count", place.count());
            out.add(row);
        }));
        return out;
    }

    /** Reads a {@link #save()} as parsed from JSON; anything malformed is an {@link IllegalArgumentException}. */
    static List<Place> read(Object saved) {
        if (!(saved instanceof List<?> rows)) throw new IllegalArgumentException("sightings must be a list");
        var out = new ArrayList<Place>();
        for (Object row : rows) {
            if (!(row instanceof Map<?, ?> m) || !(m.get("block") instanceof String block) || !(m.get("cells") instanceof List<?> cells)
                || cells.isEmpty() || !(m.get("count") instanceof Number count)) throw new IllegalArgumentException("bad sighting: " + row);
            try {
                out.add(new Place(block, cells.stream().map(c -> Cell.parse(String.valueOf(c))).toList(), count.intValue(), 0));
            } catch (RuntimeException e) {
                throw new IllegalArgumentException("bad sighting: " + row, e);
            }
        }
        return out;
    }

    /** Replaces what is known by these; they were seen before this launch, so their tick is 0. */
    void load(List<Place> read) {
        places.clear();
        read.forEach(place -> keep(area(place.cells().getFirst()), place));
    }
}
