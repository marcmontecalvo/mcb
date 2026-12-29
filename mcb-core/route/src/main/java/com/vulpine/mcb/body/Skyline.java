package com.vulpine.mcb.body;

/**
 * How high the world stands in each column: what a flight looks at, for it is over the ground and sees far more of it than
 * could be read block by block (the server keeps this as its MOTION_BLOCKING height map).
 */
@FunctionalInterface
public interface Skyline {
    /** The column is not loaded. */
    int UNKNOWN = Integer.MAX_VALUE;

    /** The first y over the highest block of the column that stops a body or holds a fluid; {@link #UNKNOWN} when not loaded. */
    int top(int x, int z);

    /** The column ends in a fluid: a body sinks into it, and a shore as high as its surface is a wall then. */
    default boolean fluid(int x, int z) { return false; }
}
