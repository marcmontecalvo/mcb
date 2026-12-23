package com.vulpine.mcb.core.build.rules;

import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.FixedCells;
import java.util.AbstractCollection;
import java.util.AbstractMap;
import java.util.AbstractSet;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.IntFunction;
import java.util.function.IntPredicate;
import java.util.stream.IntStream;

/**
 * The cells of a template with the state each is to have, numbered in the template's order. Read-only, and a map like any
 * other to whoever does not care; but nothing is kept per cell except which of the template's few hundred states it has:
 * a box of four million cells takes 8 MB. Whoever keeps something per cell keeps it in an array by {@link #index}, and
 * whoever works something out from the state alone does it once per {@link #kind}.
 */
public abstract sealed class TemplateCells extends AbstractMap<Cell, String> permits BoxCells, ListedCells {
    /** The states there are; the same state may be there twice. */
    private final String[] states;
    private Map<String, Integer> counts;

    TemplateCells(String[] states) {
        this.states = states;
    }

    /** The cell with this number. */
    public abstract Cell cell(int index);

    /** The number of the cell, -1 when it is not the template's. */
    public abstract int index(int x, int y, int z);

    /** The number of the cell's state among {@link #kinds}. */
    public abstract int kind(int index);

    /** The same cells with other states for the few in {@code changed}, all of them the template's. */
    abstract TemplateCells with(Map<Cell, String> changed);

    /** The states of this template and those of {@code changed}; {@code set} is told each changed cell's number and kind. */
    final String[] withStates(Map<Cell, String> changed, IntBinaryConsumer set) {
        List<String> all = new java.util.ArrayList<>(kinds());
        Map<String, Integer> more = new HashMap<>();
        changed.forEach((c, state) -> {
            int i = index(c);
            if (i < 0) throw new IllegalArgumentException(c + " is no cell of the template");
            set.accept(i, more.computeIfAbsent(state, s -> {
                all.add(s);
                return all.size() - 1;
            }));
        });
        return all.toArray(new String[0]);
    }

    interface IntBinaryConsumer {
        void accept(int index, int kind);
    }

    /**
     * The template leaves what is there as it is: ground its schematic was cut out with. True for a place beside, over or
     * under the template's box when the nearest place in the box is such.
     */
    public boolean asIs(Cell c) {
        return false;
    }

    @Override
    public abstract int size();

    public final int index(Cell c) {
        return index(c.x(), c.y(), c.z());
    }

    /** The state the cell with this number is to have. */
    public final String state(int index) {
        return states[kind(index)];
    }

    /** Every state in the template, by {@link #kind}; some may be on no cell. */
    public final List<String> kinds() {
        return Collections.unmodifiableList(java.util.Arrays.asList(states));
    }

    /** How many cells have each state, in the order the states first come up. */
    public final Map<String, Integer> counts() {
        if (counts == null) {
            int[] times = new int[states.length], met = new int[states.length];
            int n = 0;
            for (int i = 0, size = size(); i < size; i++) if (times[kind(i)]++ == 0) met[n++] = kind(i);
            Map<String, Integer> out = new LinkedHashMap<>();
            for (int m = 0; m < n; m++) out.merge(states[met[m]], times[met[m]], Integer::sum);
            counts = Collections.unmodifiableMap(out);
        }
        return counts;
    }

    /** The cells whose number passes, in the template's order. */
    public final FixedCells where(IntPredicate wanted) {
        return FixedCells.copyOf(() -> IntStream.range(0, size()).filter(wanted).mapToObj(this::cell).iterator());
    }

    @Override
    public final String get(Object key) {
        int i = key instanceof Cell c ? index(c) : -1;
        return i < 0 ? null : state(i);
    }

    @Override
    public final boolean containsKey(Object key) {
        return key instanceof Cell c && index(c) >= 0;
    }

    @Override
    public final void forEach(BiConsumer<? super Cell, ? super String> action) {
        for (int i = 0, size = size(); i < size; i++) action.accept(cell(i), state(i));
    }

    @Override
    public final Set<Cell> keySet() {
        return new AbstractSet<>() {
            @Override
            public Iterator<Cell> iterator() {
                return each(TemplateCells.this::cell);
            }

            @Override
            public int size() {
                return TemplateCells.this.size();
            }

            @Override
            public boolean contains(Object o) {
                return containsKey(o);
            }
        };
    }

    @Override
    public final Collection<String> values() {
        return new AbstractCollection<>() {
            @Override
            public Iterator<String> iterator() {
                return each(TemplateCells.this::state);
            }

            @Override
            public int size() {
                return TemplateCells.this.size();
            }
        };
    }

    @Override
    public final Set<Entry<Cell, String>> entrySet() {
        return new AbstractSet<>() {
            @Override
            public Iterator<Entry<Cell, String>> iterator() {
                return each(i -> new SimpleImmutableEntry<>(cell(i), state(i)));
            }

            @Override
            public int size() {
                return TemplateCells.this.size();
            }
        };
    }

    private <T> Iterator<T> each(IntFunction<T> read) {
        return new Iterator<>() {
            private final int size = size();
            private int next;

            @Override
            public boolean hasNext() {
                return next < size;
            }

            @Override
            public T next() {
                if (next >= size) throw new NoSuchElementException();
                return read.apply(next++);
            }
        };
    }

    /** The cells of a map, in its order. */
    static TemplateCells of(Map<Cell, String> cells) {
        if (cells instanceof TemplateCells t) return t;
        Cell[] at = new Cell[cells.size()];
        int[] kind = new int[at.length];
        Map<String, Integer> kinds = new HashMap<>();
        List<String> states = new java.util.ArrayList<>();
        int i = 0;
        for (Entry<Cell, String> e : cells.entrySet()) {
            at[i] = e.getKey();
            kind[i++] = kinds.computeIfAbsent(e.getValue(), s -> {
                states.add(s);
                return states.size() - 1;
            });
        }
        return new ListedCells(at, kind, states.toArray(new String[0]));
    }
}
