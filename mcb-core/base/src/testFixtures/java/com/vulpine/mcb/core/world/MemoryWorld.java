package com.vulpine.mcb.core.world;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * An in-memory live world for tests: every cell is loaded air until set or unloaded, states
 * are stored canonical, and each real change is reported to the listeners like the adapter
 * reports server changes.
 */
public final class MemoryWorld implements WorldView {
    private final Map<Cell, String> cells = new HashMap<>();
    private final Set<Cell> unloaded = new HashSet<>();
    private final List<WorldChanges> listeners = new ArrayList<>();

    @Override
    public String state(Cell c) {
        if (unloaded.contains(c)) return null;
        return cells.getOrDefault(c, BlockState.AIR);
    }

    /** Sets a cell (any parseable state text; it is canonicalized) and loads it if it was unloaded. */
    public MemoryWorld set(Cell c, String state) {
        String now = BlockState.canonical(state);
        String was = state(c);
        unloaded.remove(c);
        cells.put(c, now);
        if (!now.equals(was)) {
            for (WorldChanges l : List.copyOf(listeners)) l.onChange(c, was, now);
        }
        return this;
    }

    public MemoryWorld fill(Box box, String state) {
        for (Cell c : box) set(c, state);
        return this;
    }

    /** The cell reads null (not loaded) until it is set again. */
    public MemoryWorld unload(Cell c) {
        unloaded.add(c);
        cells.remove(c);
        return this;
    }

    /** Every cell that was set and is loaded. */
    public Set<Cell> cells() {
        return Set.copyOf(cells.keySet());
    }

    public MemoryWorld listen(WorldChanges listener) {
        listeners.add(listener);
        return this;
    }
}
