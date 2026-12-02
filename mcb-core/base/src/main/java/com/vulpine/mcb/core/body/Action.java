package com.vulpine.mcb.core.body;

import java.util.Map;
import java.util.Optional;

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
     * How often a walk has got on in a way its body's place need not show: a route point reached, a block
     * broken or placed. Only ever grows; 0 for an action that does one thing.
     */
    default long advances() {
        return 0;
    }

    /**
     * For a container action, the container's contents once it settled (what the supply ledger
     * learns); empty for every other action.
     */
    default Map<String, Integer> items() {
        return Map.of();
    }

    /** Actual container transfers, when the body reports them. A failed action can have moved some items. */
    default Map<String, Integer> moved() {
        return Map.of();
    }

    /** For a furnace action that is DONE, what the furnace held after it; empty otherwise. */
    default Optional<FurnaceState> furnace() {
        return Optional.empty();
    }

    /** For a fight that is DONE, how it ended; empty otherwise. */
    default Optional<FightReport> fight() {
        return Optional.empty();
    }
}
