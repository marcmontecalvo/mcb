package com.vulpine.mcb.core.reach;

import java.util.List;

/** One blockstate's two shapes: what bodies collide with and what click rays stop at. */
record Shape(List<Box3> collision, List<Box3> outline) {
    static final Shape EMPTY = new Shape(List.of(), List.of());
    static final Shape FULL = solid(Box3.FULL);

    /** Collision and outline are the same boxes. */
    static Shape solid(Box3... boxes) {
        var list = List.of(boxes);
        return new Shape(list, list);
    }

    static Shape solid(List<Box3> boxes) {
        return new Shape(List.copyOf(boxes), List.copyOf(boxes));
    }

    /** Walk-through but clickable: plants, torches, signs. */
    static Shape ghost(Box3... outline) {
        return new Shape(List.of(), List.of(outline));
    }

    static Shape ghost(List<Box3> outline) {
        return new Shape(List.of(), List.copyOf(outline));
    }
}
