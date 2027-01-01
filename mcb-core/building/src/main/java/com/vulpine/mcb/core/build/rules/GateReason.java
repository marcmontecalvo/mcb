package com.vulpine.mcb.core.build.rules;

/** Why a cell cannot be placed right now (Python's gate strings, upper-cased). */
public enum GateReason {
    /** A neighbour is not loaded. */
    UNKNOWN,
    /** Nothing solid touches the cell (or its axis line): needs a scaffold or a neighbour first. */
    FLOATING,
    /** Over water: the column is filled with dirt first. */
    UNFILLED,
    /** A gravity block, or something that stands on the block below, with no solid block below. */
    BELOW,
    /** Water runs through the cell and would wash it away. */
    FLOODED,
    /** Its support cell (ceiling, wall behind) is not solid yet. */
    SUPPORT
}
