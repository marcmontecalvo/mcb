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

    Status status();

    /** Why it failed (a short code such as {@code unreachable}); empty unless FAILED. */
    String reason();

    /** Free text for logs and reports; empty when there is nothing to say. */
    String detail();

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
