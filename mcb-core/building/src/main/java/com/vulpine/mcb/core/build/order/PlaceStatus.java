package com.vulpine.mcb.core.build.order;

/**
 * Why a cell still to place is or is not ready, job-wide. A cell gets the first status that applies,
 * in the order the constants are listed from FLUID up; READY and ABOVE_LAYER both mean every rule
 * that does not depend on the worker passes.
 */
public enum PlaceStatus {
    /** Placeable now by any worker. */
    READY,
    /**
     * Above the lowest layer with ready work in its zone (never a detail): Python offers it only to a body that reaches it
     * from where it stands and only while nothing is pending below it in its column
     * ({@link PlaceCell#pendingBelow()}), so a body on the roof finishes the roof (run 20261117T130121185147Z).
     */
    ABOVE_LAYER,
    /** Glass waiting for a ready detail beside it (run 20261120T141244368734Z). */
    GLAZING_HELD,
    /** A structure cell lower in the column is short of its item (run 20261121T154048852669Z). */
    SHORT_BELOW,
    /** A detail while structure work is ready (runs 20261117T144843447702Z, 20261117T155135309814Z). */
    DETAIL_HELD,
    /** A door while other work is left: the doorway is the way out (run 20261102T225803126737Z). */
    DOOR_HELD,
    /** A cell a sealed foothold stands on or beside: the foothold is broken first. */
    SEALED_BLOCKER,
    /** Its gate is closed (unknown neighbour, floating, over water, unsupported). */
    GATED,
    /** The job cannot obtain its cost. */
    SHORT,
    /** A worker set it aside for a while. */
    DEFERRED,
    /** Water or lava: never placed by the build. */
    FLUID
}
