package com.vulpine.mcb.core.creative;

import com.vulpine.mcb.core.world.Cell;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.NavigableMap;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Predicate;

/** The cells still to be worked with the step each needs, by layer: what is to go from the top down, then the blocks from the bottom up. */
final class Layers {
    /** Above every layer number of a world, so that all breaking comes before all placing. */
    private static final int BREAKS = -100_000;

    /** Blocks along each side of a plot. */
    static final int PLOT = 16;

    /** A square of the site, from the ground up. */
    record Plot(int x, int z) {
        static Plot of(Cell cell) {
            return new Plot(Math.floorDiv(cell.x(), PLOT), Math.floorDiv(cell.z(), PLOT));
        }

        /** How far the middle of it is from the cell, along the ground. */
        double from(Cell cell) {
            return Math.hypot((x + .5) * PLOT - cell.x() - .5, (z + .5) * PLOT - cell.z() - .5);
        }
    }

    private final Predicate<Cell> last;
    private final Map<Cell, Step> steps = new HashMap<>();
    private final TreeMap<Integer, Set<Cell>> layers = new TreeMap<>();
    private final Map<Plot, TreeMap<Integer, Set<Cell>>> plots = new HashMap<>();
    private final Map<Cell, Set<Cell>> sections = new HashMap<>();

    /** {@code last}: the cells that come after everything else, whatever their layer. */
    Layers(Predicate<Cell> last) {
        this.last = last;
    }

    void put(Cell cell, Step step) {
        remove(cell);
        steps.put(cell, step);
        add(layers, cell, step);
        sections.computeIfAbsent(Spaces.sectionOf(cell), s -> new LinkedHashSet<>()).add(cell);
        add(plots.computeIfAbsent(Plot.of(cell), p -> new TreeMap<>()), cell, step);
    }

    void remove(Cell cell) {
        Step step = steps.remove(cell);
        if (step != null) {
            take(layers, cell, step);
            Set<Cell> section = sections.get(Spaces.sectionOf(cell));
            section.remove(cell);
            if (section.isEmpty()) {
                sections.remove(Spaces.sectionOf(cell));
            }
            TreeMap<Integer, Set<Cell>> plot = plots.get(Plot.of(cell));
            take(plot, cell, step);
            if (plot.isEmpty()) {
                plots.remove(Plot.of(cell));
            }
        }
    }

    private void add(TreeMap<Integer, Set<Cell>> to, Cell cell, Step step) {
        to.computeIfAbsent(layer(cell, step), y -> new LinkedHashSet<>()).add(cell);
    }

    private void take(TreeMap<Integer, Set<Cell>> from, Cell cell, Step step) {
        Set<Cell> layer = from.get(layer(cell, step));
        layer.remove(cell);
        if (layer.isEmpty()) {
            from.remove(layer(cell, step));
        }
    }

    private int layer(Cell cell, Step step) {
        return step.kind() == Step.Kind.BREAK ? BREAKS - cell.y() : last.test(cell) ? Integer.MAX_VALUE : cell.y();
    }

    Step get(Cell cell) {
        return steps.get(cell);
    }

    boolean containsKey(Cell cell) {
        return steps.containsKey(cell);
    }

    Set<Cell> cells() {
        return Collections.unmodifiableSet(steps.keySet());
    }

    int size() {
        return steps.size();
    }

    boolean isEmpty() {
        return steps.isEmpty();
    }

    /** The layers with work left, the first to be done first. */
    NavigableMap<Integer, Set<Cell>> inOrder() {
        return Collections.unmodifiableNavigableMap(layers);
    }

    /** What is left in one section of the site ({@link Spaces#sectionOf}). */
    Set<Cell> section(Cell section) {
        return sections.getOrDefault(section, Set.of());
    }

    /** The plots with work left. */
    Set<Plot> plots() {
        return Collections.unmodifiableSet(plots.keySet());
    }

    /** As {@link #inOrder()}, of one plot only. */
    NavigableMap<Integer, Set<Cell>> inOrder(Plot plot) {
        TreeMap<Integer, Set<Cell>> own = plots.get(plot);
        return own == null ? Collections.emptyNavigableMap() : Collections.unmodifiableNavigableMap(own);
    }
}
