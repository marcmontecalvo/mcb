package com.vulpine.mcb.core.build.rules;

/** What one template cell needs, judged against the live cell (Python's classify strings, upper-cased). */
public enum Verdict {
    /** The cell already is what the template wants. */
    OK,
    /** Empty (or replaceable, or the first half of a double slab): put the target there. */
    PLACE,
    /** A wrong block stands there: break it first. */
    BREAK,
    /** Right block, wrong use state (door open, pot without its plant, dirt waiting for a hoe). */
    USE,
    /** The right block stands there, or air where a light is struck: use an item on it, once or often ({@code core.tend}). */
    TEND,
    /** Everything but the water or lava is right: empty a bucket into the cell. */
    POUR,
    /** The cell is not loaded: never assumed air or support. */
    UNKNOWN
}
