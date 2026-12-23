package com.vulpine.mcb.core.build.rules;

import com.vulpine.mcb.core.world.Cell;

/**
 * The full box of a build file: a cell's place in the file (layer by layer from the bottom, then z, then x of the source)
 * is its number, so where it goes in the world and which number a place in the world has are both worked out.
 */
final class BoxCells extends TemplateCells {
    private final Placement placement;
    private final int sx, sz;
    /** Per cell, two bytes: its place in the file's palette. */
    private final char[] kind;

    BoxCells(Placement placement, char[] kind, String[] states) {
        super(states);
        this.placement = placement;
        this.sx = placement.sx();
        this.sz = placement.sz();
        this.kind = kind;
    }

    @Override
    public int size() {
        return kind.length;
    }

    @Override
    public Cell cell(int i) {
        return placement.world(i % sx, i / (sx * sz), i / sx % sz);
    }

    @Override
    public int index(int x, int y, int z) {
        return placement.index(x, y, z);
    }

    @Override
    public int kind(int i) {
        return kind[i];
    }
}
