package com.vulpine.mcb.body;

import java.util.Arrays;

/**
 * A number per cell, by {@link RoutePlanner#key}: open addressing over plain arrays. The route estimate reads and writes
 * millions of these per plan, and a {@code HashMap<Long, Double>} makes objects of each key and value. NaN is "none".
 */
final class CellNumbers {
    private static final int FIRST_BITS = 8;
    private long[] keys = new long[1 << FIRST_BITS];
    private double[] values = empty(1 << FIRST_BITS);
    private int size, shift = 64 - FIRST_BITS;

    private static double[] empty(int length) {
        var values = new double[length];
        Arrays.fill(values, Double.NaN);
        return values;
    }

    /** The slot of the key, or the free one it would go in. The key's high bits are its well mixed ones. */
    private int slot(long key) {
        int i = (int) (key >>> shift);
        while (keys[i] != key && !Double.isNaN(values[i])) i = i + 1 & keys.length - 1;
        return i;
    }
    int size() { return size; }
    boolean containsKey(long key) { return !Double.isNaN(values[slot(key)]); }
    /** The cell's number, or NaN. */
    double get(long key) { return values[slot(key)]; }
    double getOrDefault(long key, double none) {
        double value = values[slot(key)];
        return Double.isNaN(value) ? none : value;
    }
    void put(long key, double value) {
        if (Double.isNaN(value)) throw new IllegalArgumentException("NaN is no number for a cell");
        int i = slot(key);
        boolean added = Double.isNaN(values[i]);
        keys[i] = key;
        values[i] = value;
        if (added && ++size * 2 > keys.length) grow();
    }
    /** Puts the number unless the cell has one; whether it did not. */
    boolean add(long key, double value) {
        if (containsKey(key)) return false;
        put(key, value);
        return true;
    }
    private void grow() {
        var oldKeys = keys;
        var oldValues = values;
        shift--;
        keys = new long[oldKeys.length * 2];
        values = empty(oldKeys.length * 2);
        for (int i = 0; i < oldKeys.length; i++) {
            if (Double.isNaN(oldValues[i])) continue;
            int to = slot(oldKeys[i]);
            keys[to] = oldKeys[i];
            values[to] = oldValues[i];
        }
    }
}
