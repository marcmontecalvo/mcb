package com.vulpine.mcb.core.tend;

import com.vulpine.mcb.core.world.Cell;
import java.util.AbstractMap;
import java.util.AbstractSet;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * The cells of a build with a few of their states changed: a view, for they may be millions. Changes on top of changes
 * are one layer, so a cell takes one look more however many there were.
 */
public final class AmendedCells extends AbstractMap<Cell, String> {
    private final Map<Cell, String> cells, changed;

    private AmendedCells(Map<Cell, String> cells, Map<Cell, String> changed) {
        this.cells = cells;
        this.changed = changed;
    }

    /** {@code cells} with the states of {@code changed}, all of them cells of the map; the map itself when there are none. */
    public static Map<Cell, String> of(Map<Cell, String> cells, Map<Cell, String> changed) {
        if (changed.isEmpty()) return cells;
        if (!(cells instanceof AmendedCells before)) return new AmendedCells(cells, new LinkedHashMap<>(changed));
        Map<Cell, String> all = new LinkedHashMap<>(before.changed);
        all.putAll(changed);
        return new AmendedCells(before.cells, all);
    }

    /** What is different from the cells underneath; nothing for a map without changes. */
    public static Map<Cell, String> changes(Map<Cell, String> cells) {
        return cells instanceof AmendedCells a ? Collections.unmodifiableMap(a.changed) : Map.of();
    }

    @Override
    public int size() {
        return cells.size();
    }

    @Override
    public boolean containsKey(Object cell) {
        return cells.containsKey(cell);
    }

    @Override
    public String get(Object cell) {
        String now = changed.get(cell);
        return now != null ? now : cells.get(cell);
    }

    @Override
    public Set<Cell> keySet() {
        return Collections.unmodifiableSet(cells.keySet());
    }

    @Override
    public Set<Entry<Cell, String>> entrySet() {
        return new AbstractSet<>() {
            @Override
            public int size() {
                return cells.size();
            }

            @Override
            public Iterator<Entry<Cell, String>> iterator() {
                Iterator<Entry<Cell, String>> each = cells.entrySet().iterator();
                return new Iterator<>() {
                    @Override
                    public boolean hasNext() {
                        return each.hasNext();
                    }

                    @Override
                    public Entry<Cell, String> next() {
                        Entry<Cell, String> e = each.next();
                        String now = changed.get(e.getKey());
                        return Map.entry(e.getKey(), now != null ? now : e.getValue());
                    }
                };
            }
        };
    }
}
