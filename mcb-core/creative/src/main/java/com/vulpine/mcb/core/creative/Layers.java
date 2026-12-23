package com.vulpine.mcb.core.creative;

import com.vulpine.mcb.core.world.Cell;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.NavigableMap;
import java.util.Set;
import java.util.TreeMap;

/** The cells still to be worked with the step each needs, by layer: what is to go from the top down, then the blocks from the bottom up. */
final class Layers {
    /** Above every layer number of a world, so that all breaking comes before all placing. */
    private static final int BREAKS = -100_000;

    private final Map<Cell, Step> steps = new HashMap<>();
    private final TreeMap<Integer, Set<Cell>> layers = new TreeMap<>();

    void put(Cell cell, Step step) {
        remove(cell);
        steps.put(cell, step);
        layers.computeIfAbsent(layer(cell, step), y -> new LinkedHashSet<>()).add(cell);
    }

    void remove(Cell cell) {
        Step step = steps.remove(cell);
        if (step != null) {
            Set<Cell> layer = layers.get(layer(cell, step));
            layer.remove(cell);
            if (layer.isEmpty()) {
                layers.remove(layer(cell, step));
            }
        }
    }

    private static int layer(Cell cell, Step step) {
        return step.kind() == Step.Kind.BREAK ? BREAKS - cell.y() : cell.y();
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
}
