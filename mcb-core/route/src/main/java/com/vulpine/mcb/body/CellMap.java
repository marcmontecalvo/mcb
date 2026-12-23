package com.vulpine.mcb.body;

/**
 * An object per cell, by {@link RoutePlanner#key}, as {@link CellNumbers} is for numbers. A cell can hold null (read,
 * and unknown), which is not the same as not being here: ask {@link #at} for both in one look.
 */
final class CellMap<V> {
    private static final Object NULL = new Object();
    private static final int FIRST_BITS = 8;
    private long[] keys = new long[1 << FIRST_BITS];
    private Object[] values = new Object[1 << FIRST_BITS];
    private int size, shift = 64 - FIRST_BITS;

    private int slot(long key) {
        int i = (int) (key >>> shift);
        while (keys[i] != key && values[i] != null) i = i + 1 & keys.length - 1;
        return i;
    }
    int size() { return size; }
    boolean containsKey(long key) { return values[slot(key)] != null; }
    /** The cell's object; null where it holds null, {@code none} where it is not here. */
    @SuppressWarnings("unchecked")
    V at(long key, V none) {
        Object value = values[slot(key)];
        return value == null ? none : value == NULL ? null : (V) value;
    }
    /** The cell's object, or null. */
    V get(long key) { return at(key, null); }
    void put(long key, V value) {
        int i = slot(key);
        boolean added = values[i] == null;
        keys[i] = key;
        values[i] = value == null ? NULL : value;
        if (added && ++size * 2 > keys.length) grow();
    }
    private void grow() {
        var oldKeys = keys;
        var oldValues = values;
        shift--;
        keys = new long[oldKeys.length * 2];
        values = new Object[oldKeys.length * 2];
        for (int i = 0; i < oldKeys.length; i++) {
            if (oldValues[i] == null) continue;
            int to = slot(oldKeys[i]);
            keys[to] = oldKeys[i];
            values[to] = oldValues[i];
        }
    }
}
