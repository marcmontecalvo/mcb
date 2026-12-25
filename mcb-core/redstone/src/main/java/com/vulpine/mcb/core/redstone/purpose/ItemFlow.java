package com.vulpine.mcb.core.redstone.purpose;

import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayDeque;
import java.util.Collection;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Where items go in a drawing, from one block with slots to the next: hoppers push into what they face and pull out of what is over
 * them, droppers push or throw, and what lies or floats over a hopper is taken in. Both halves of a double chest are one.
 */
final class ItemFlow {
    /** Cells that are looked at to see where something that is thrown may come to lie. */
    private static final int SPREAD = 3_000;
    /** How far something flies through air before it falls. */
    private static final int FLIES = 2;

    private final Drawing drawing;
    private final Map<Cell, Set<Cell>> out = new LinkedHashMap<>(), in = new LinkedHashMap<>();

    /** @param from the blocks whose items are followed; what they lead to is looked at too */
    ItemFlow(Drawing drawing, Collection<Cell> from) {
        this.drawing = drawing;
        Deque<Cell> next = new ArrayDeque<>();
        Set<Cell> known = new LinkedHashSet<>();
        for (Cell c : from) if (drawing.holds(c) && known.add(drawing.whole(c))) next.add(drawing.whole(c));
        while (!next.isEmpty()) {
            Cell c = next.poll();
            for (Cell near : round(c)) if (known.add(near)) next.add(near);
        }
    }

    /** Notes what goes in and out of it, and gives the blocks at the other ends. */
    private Set<Cell> round(Cell c) {
        Set<Cell> all = new LinkedHashSet<>();
        for (Cell half : halves(c)) {
            String name = drawing.name(half);
            Cell front = drawing.front(half), over = half.offset(0, 1, 0), under = half.offset(0, -1, 0);
            if (pushes(name)) {
                if (drawing.holds(front)) link(c, drawing.whole(front), all);
                else if (!name.equals("hopper")) takers(List.of(front)).forEach(taker -> link(c, taker, all));
            }
            if (name.equals("hopper") && drawing.holds(over)) link(drawing.whole(over), c, all);
            if (drawing.name(under).equals("hopper")) link(c, under, all);
            for (String way : Drawing.WAYS) {
                Cell near = Drawing.beside(half, way);
                if (pushes(drawing.name(near)) && drawing.front(near).equals(half)) link(near, c, all);
            }
        }
        all.remove(c);
        return all;
    }

    private static boolean pushes(String name) {
        return name.equals("hopper") || name.equals("dropper") || name.equals("crafter");
    }

    private void link(Cell from, Cell to, Set<Cell> ends) {
        if (from.equals(to)) return;
        out.computeIfAbsent(from, k -> new LinkedHashSet<>()).add(to);
        in.computeIfAbsent(to, k -> new LinkedHashSet<>()).add(from);
        ends.add(from);
        ends.add(to);
    }

    private List<Cell> halves(Cell c) {
        for (String way : Drawing.WAYS) {
            Cell near = Drawing.beside(c, way);
            if (!near.equals(c) && drawing.name(near).endsWith("chest") && drawing.whole(near).equals(c)) return List.of(c, near);
        }
        return List.of(c);
    }

    Set<Cell> out(Cell c) {
        return out.getOrDefault(c, Set.of());
    }

    Set<Cell> in(Cell c) {
        return in.getOrDefault(c, Set.of());
    }

    /** All that what is in {@code from} may come to, those cells included. */
    Set<Cell> after(Collection<Cell> from) {
        return all(from, out, Set.of());
    }

    /** The same without going through {@code not}. */
    Set<Cell> after(Collection<Cell> from, Set<Cell> not) {
        return all(from, out, not);
    }

    /** All that may lead into {@code to}, those cells included. */
    Set<Cell> before(Collection<Cell> to) {
        return all(to, in, Set.of());
    }

    private static Set<Cell> all(Collection<Cell> from, Map<Cell, Set<Cell>> ways, Set<Cell> not) {
        Set<Cell> seen = new LinkedHashSet<>(from);
        Deque<Cell> next = new ArrayDeque<>(from);
        while (!next.isEmpty()) for (Cell c : ways.getOrDefault(next.poll(), Set.of())) if (!not.contains(c) && seen.add(c)) next.add(c);
        return seen;
    }

    /** The hoppers that take in what is thrown or falls into {@code cells}, as water carries it. More than those that will, rather than fewer. */
    Set<Cell> takers(Collection<Cell> cells) {
        Set<Cell> found = new LinkedHashSet<>();
        Map<Cell, Integer> flown = new LinkedHashMap<>();
        Deque<Cell> next = new ArrayDeque<>();
        for (Cell c : cells) if (through(c) && flown.putIfAbsent(c, 0) == null) next.add(c);
        while (!next.isEmpty() && flown.size() < SPREAD) {
            Cell c = next.poll(), under = c.offset(0, -1, 0);
            if (drawing.name(under).equals("hopper")) found.add(under);
            // a hopper also takes in what lies on mud or soul sand over it, which is not quite a block high
            else if (Set.of("mud", "soul_sand", "farmland", "dirt_path").contains(drawing.name(under)) && drawing.name(under.offset(0, -1, 0)).equals("hopper")) found.add(under.offset(0, -1, 0));
            boolean wet = drawing.wet(c);
            for (String way : Drawing.WAYS) {
                Cell to = Drawing.beside(c, way);
                if (!through(to) || way.equals("up") && !(wet && drawing.wet(to))) continue;
                int far = way.equals("down") || way.equals("up") || wet && drawing.wet(to) ? flown.get(c) : flown.get(c) + 1;
                if (far <= FLIES && flown.putIfAbsent(to, far) == null) next.add(to);
            }
        }
        return found;
    }

    private boolean through(Cell c) {
        return Drawing.open(drawing.state(c)) || drawing.wet(c);
    }

    /** Where the water over a hopper comes from: something thrown in there floats over it. The cell itself when it does not run. */
    Cell spring(Cell water) {
        Set<Cell> seen = new LinkedHashSet<>(Set.of(water));
        Cell at = water;
        while (true) {
            Cell best = null;
            int level = level(at);
            for (String way : List.of("up", "north", "south", "west", "east")) {
                Cell near = Drawing.beside(at, way);
                if (!drawing.name(near).equals("water") || seen.contains(near)) continue;
                if (way.equals("up") || level(near) < level) {
                    best = near;
                    level = way.equals("up") ? -1 : level(near);
                }
            }
            if (best == null) return at;
            seen.add(best);
            at = best;
        }
    }

    private int level(Cell c) {
        String level = drawing.property(c, "level");
        return level == null ? 0 : Integer.parseInt(level) % 8;
    }
}
