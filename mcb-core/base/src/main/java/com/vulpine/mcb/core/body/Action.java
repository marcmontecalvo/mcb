package com.vulpine.mcb.core.body;

import com.vulpine.mcb.core.item.Fixture;
import com.vulpine.mcb.core.item.SignText;
import com.vulpine.mcb.core.item.SlotItem;
import com.vulpine.mcb.core.world.Cell;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/** Handle of one body action, polled each tick until it settles. */
public interface Action {
    enum Status {
        RUNNING, DONE, FAILED;

        public boolean terminal() {
            return this != RUNNING;
        }
    }

    /**
     * A walk's failure reasons that say nothing against its goal: it was hindered, not refused. Another body stood
     * in the way, another job came to own cells the walk would have edited, or a motor ran out of time. The caller
     * asks again later, the way it does for a body that is busy; it does not write the stand or chest off.
     */
    String BODY_IN_WAY = "body_in_way";
    String CELLS_TAKEN = "cells_taken";
    String DEADLINE = "deadline";

    /** The reason is one of {@link #BODY_IN_WAY}, {@link #CELLS_TAKEN}, {@link #DEADLINE}. */
    static boolean hindered(String reason) {
        return reason.equals(BODY_IN_WAY) || reason.equals(CELLS_TAKEN) || reason.equals(DEADLINE);
    }

    /**
     * A walk failed because its only way edits cells another running job owns: the same search works once they are
     * allowed. Not hindered and not written against the goal; the caller waits for that job, see {@link #othersCells()}.
     */
    String OTHERS_CELLS = "others_cells";

    Status status();

    /** Why it failed (a short code such as {@code unreachable}); empty unless FAILED. */
    String reason();

    /** Free text for logs and reports; empty when there is nothing to say. */
    String detail();

    /**
     * For a walk that FAILED: the body had nowhere to go from where it stood (nothing to stand on, or walled in
     * by what it may not break), so the failure says nothing about the goal. False for every other action.
     */
    default boolean boxedIn() {
        return false;
    }

    /**
     * For a walk that failed {@link #OTHERS_CELLS}: the other jobs' cells the relaxed route would break or place in;
     * empty for every other action.
     */
    default Set<Cell> othersCells() {
        return Set.of();
    }

    /**
     * For a walk: the cells it broke on its way (so far, while it runs), each with the state it had before. A builder puts back
     * ground its walks dug out of the site. Empty for every other action.
     */
    default Map<Cell, String> broken() {
        return Map.of();
    }

    /**
     * For a walk that settled, arrived or not: the blocks it put down on its way (footholds, pillars, bridges), in
     * order. Whoever sent the walk takes them down or keeps them. Empty for every other action.
     */
    default List<Cell> placed() {
        return List.of();
    }

    /**
     * How often a walk has got on in a way its body's place need not show: a route point reached, a block
     * broken or placed. Only ever grows; 0 for an action that does one thing.
     */
    default long advances() {
        return 0;
    }

    /**
     * For a walk that somebody stands in the way of: the cells of the rest of its way, the nearest first, from when it gave
     * up waiting for them until it is past. Whoever sent the walk asks its own bodies to leave them. Empty for every other action.
     */
    default List<Cell> heldUp() {
        return List.of();
    }

    /**
     * For a container action, the container's contents by {@link com.vulpine.mcb.core.item.ItemKey} once it settled
     * (what the supply ledger learns); empty for every other action.
     */
    default Map<String, Integer> items() {
        return Map.of();
    }

    /** Actual container transfers, when the body reports them. A failed action can have moved some items. */
    default Map<String, Integer> moved() {
        return Map.of();
    }

    /** For a fill that got to see into the block, what each slot holds after it, done or failed; empty otherwise. */
    default Optional<List<SlotItem>> inside() {
        return Optional.empty();
    }

    /** For a furnish that got to the place, what hangs or stands there after it, done or failed; empty when nothing does. */
    default Optional<Fixture> fixture() {
        return Optional.empty();
    }

    /** For a write that got to the sign, what it says after it, done or failed; empty otherwise. */
    default Optional<SignText> sign() {
        return Optional.empty();
    }

    /** For a furnace action that is DONE, what the furnace held after it; empty otherwise. */
    default Optional<FurnaceState> furnace() {
        return Optional.empty();
    }

    /** For a fight that is DONE, how it ended; empty otherwise. */
    default Optional<FightReport> fight() {
        return Optional.empty();
    }

    /** For an escape that settled, how it ended; empty otherwise. */
    default Optional<EscapeReport> escape() {
        return Optional.empty();
    }

    /**
     * For a break that FAILED {@code no_line_of_sight}: the block the eye's ray met before the target, when the
     * body named one; empty for every other action.
     */
    default Optional<Cell> blocker() {
        return Optional.empty();
    }
}
