package com.vulpine.mcb.core.tend;

import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayDeque;
import java.util.Comparator;
import java.util.Deque;
import java.util.LinkedHashSet;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;

/**
 * A nether portal: the cells a light fills all at once, and the obsidian that has to stand round them first. The corners
 * of the frame do not count.
 */
public record PortalFrame(Set<Cell> inside, Set<Cell> border) {
    public static final String PORTAL = "minecraft:nether_portal";
    private static final String OBSIDIAN = "minecraft:obsidian";
    private static final int MIN_WIDTH = 2, MIN_HEIGHT = 3, MAX = 21;

    /** The portal {@code at} is part of, in the plan {@code states} gives; empty when no light can make one there. */
    public static Optional<PortalFrame> of(Cell at, Function<Cell, String> states) {
        String axis = portalAxis(states.apply(at));
        if (axis == null) return Optional.empty();
        int dx = axis.equals("x") ? 1 : 0, dz = 1 - dx;
        int[][] ways = {{dx, 0, dz}, {-dx, 0, -dz}, {0, 1, 0}, {0, -1, 0}};
        Set<Cell> inside = new LinkedHashSet<>();
        Set<Cell> border = new LinkedHashSet<>();
        Deque<Cell> open = new ArrayDeque<>();
        inside.add(at);
        open.add(at);
        while (!open.isEmpty()) {
            Cell c = open.poll();
            for (int[] way : ways) {
                Cell next = c.offset(way[0], way[1], way[2]);
                if (axis.equals(portalAxis(states.apply(next)))) {
                    if (inside.add(next)) open.add(next);
                    if (inside.size() > MAX * MAX) return Optional.empty();
                } else {
                    border.add(next);
                }
            }
        }
        int width = 1 + span(inside, Comparator.comparingInt(c -> c.x() + c.z()), dx, dz);
        int height = 1 + span(inside, Comparator.comparingInt(Cell::y), 0, 0);
        boolean whole = width >= MIN_WIDTH && width <= MAX && height >= MIN_HEIGHT && height <= MAX && inside.size() == width * height;
        if (!whole || !border.stream().allMatch(c -> obsidian(states.apply(c)))) return Optional.empty();
        return Optional.of(new PortalFrame(inside, border));
    }

    /** Every portal cell joined to {@code at}, a lit portal whatever its frame looks like; empty when none is there. */
    public static Set<Cell> joined(Cell at, Function<Cell, String> states) {
        if (portalAxis(states.apply(at)) == null) return Set.of();
        Set<Cell> cells = new LinkedHashSet<>(Set.of(at));
        Deque<Cell> open = new ArrayDeque<>(cells);
        while (!open.isEmpty() && cells.size() <= MAX * MAX) {
            for (Cell next : beside(open.poll())) {
                if (!cells.contains(next) && portalAxis(states.apply(next)) != null) {
                    cells.add(next);
                    open.add(next);
                }
            }
        }
        return cells;
    }

    /** These cells and the obsidian that touches them: what must stay as it is for the portal to stay lit. */
    public static Set<Cell> kept(Set<Cell> portal, Function<Cell, String> states) {
        Set<Cell> out = new LinkedHashSet<>(portal);
        for (Cell c : portal) {
            for (Cell next : beside(c)) if (obsidian(states.apply(next))) out.add(next);
        }
        return out;
    }

    private static Cell[] beside(Cell c) {
        return new Cell[] {c.offset(1, 0, 0), c.offset(-1, 0, 0), c.offset(0, 1, 0), c.offset(0, -1, 0), c.offset(0, 0, 1), c.offset(0, 0, -1)};
    }

    private static int span(Set<Cell> cells, Comparator<Cell> by, int dx, int dz) {
        Cell low = cells.stream().min(by).orElseThrow(), high = cells.stream().max(by).orElseThrow();
        return dx + dz == 0 ? high.y() - low.y() : (high.x() - low.x()) * dx + (high.z() - low.z()) * dz;
    }

    private static String portalAxis(String state) {
        if (state == null) return null;
        BlockState s = BlockState.parse(state);
        return s.name().equals(PORTAL) ? s.properties().getOrDefault("axis", "x") : null;
    }

    public static boolean obsidian(String state) {
        return state != null && BlockState.name(state).equals(OBSIDIAN);
    }

    /** The cell to light: at the bottom, where the obsidian under it is clicked. */
    public Cell strike() {
        return inside.stream().min(Comparator.comparingInt(Cell::y).thenComparingInt(Cell::x).thenComparingInt(Cell::z)).orElseThrow();
    }
}
