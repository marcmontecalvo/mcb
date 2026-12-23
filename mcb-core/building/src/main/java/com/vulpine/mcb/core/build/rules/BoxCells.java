package com.vulpine.mcb.core.build.rules;

import com.vulpine.mcb.core.world.Cell;
import java.util.Arrays;
import java.util.Map;

/**
 * The box of a build file, whose cells are in the file's order (layer by layer from the bottom, then z, then x of the
 * source), so where a cell goes in the world and which number a place in the world has are both worked out. The cells
 * the file leaves as they are ({@link Template#AS_IS}) are not the template's and have no number.
 */
final class BoxCells extends TemplateCells {
    private final Placement placement;
    private final int sx, sz;
    /** Per cell, two bytes: its place in the file's palette. */
    private final char[] kind;
    /** A bit per place of the box that is the template's, and how many of them come before each word; null when all are. */
    private final long[] here;
    private final int[] before;

    /** @param box per place of the box its state's place in {@code states} */
    BoxCells(Placement placement, char[] box, String[] states) {
        super(known(states));
        this.placement = placement;
        this.sx = placement.sx();
        this.sz = placement.sz();
        boolean[] asIs = new boolean[states.length];
        for (int k = 0; k < asIs.length; k++) asIs[k] = states[k].equals(Template.AS_IS);
        int left = 0;
        for (char k : box) if (asIs[k]) left++;
        if (left == 0) {
            kind = box;
            here = null;
            before = null;
            return;
        }
        kind = new char[box.length - left];
        here = new long[(box.length + 63) / 64];
        before = new int[here.length];
        int n = 0;
        for (int at = 0; at < box.length; at++) {
            if (at % 64 == 0) before[at / 64] = n;
            if (asIs[box[at]]) continue;
            here[at / 64] |= 1L << at % 64;
            kind[n++] = box[at];
        }
    }

    private BoxCells(BoxCells of, char[] kind, String[] states) {
        super(states);
        placement = of.placement;
        sx = of.sx;
        sz = of.sz;
        here = of.here;
        before = of.before;
        this.kind = kind;
    }

    @Override
    TemplateCells with(Map<Cell, String> changed) {
        char[] now = kind.clone();
        return new BoxCells(this, now, withStates(changed, (i, k) -> now[i] = (char) k));
    }

    /** No cell has {@link Template#AS_IS}: nobody who goes through the states has to know it. */
    private static String[] known(String[] states) {
        return Arrays.stream(states).map(s -> s.equals(Template.AS_IS) ? "minecraft:air" : s).toArray(String[]::new);
    }

    @Override
    public int size() {
        return kind.length;
    }

    @Override
    public Cell cell(int i) {
        int at = here == null ? i : place(i);
        return placement.world(at % sx, at / (sx * sz), at / sx % sz);
    }

    /** The place in the box of the cell with this number. */
    private int place(int i) {
        int word = Arrays.binarySearch(before, i);
        if (word < 0) word = -word - 2;
        while (word + 1 < before.length && before[word + 1] == i) word++; // words with none of the template's cells
        long bits = here[word];
        for (int skip = i - before[word]; skip > 0; skip--) bits &= bits - 1;
        return word * 64 + Long.numberOfTrailingZeros(bits);
    }

    @Override
    public int index(int x, int y, int z) {
        int at = placement.index(x, y, z);
        if (at < 0 || here == null) return at;
        long bit = 1L << at % 64, word = here[at / 64];
        return (word & bit) == 0 ? -1 : before[at / 64] + Long.bitCount(word & bit - 1);
    }

    @Override
    public int kind(int i) {
        return kind[i];
    }

    @Override
    public boolean asIs(Cell c) {
        if (here == null) return false;
        Cell low = placement.origin(), size = placement.size();
        return index(within(c.x(), low.x(), size.x()), within(c.y(), low.y(), size.y()), within(c.z(), low.z(), size.z())) < 0;
    }

    private static int within(int at, int low, int size) {
        return Math.max(low, Math.min(at, low + size - 1));
    }
}
