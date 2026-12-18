package com.vulpine.mcb.core.job;

import com.vulpine.mcb.core.world.Cell;
import java.util.Map;

/**
 * Two-body work done as two stops, one on each body, that meet through this record: each stop moves only its own body,
 * writes only its own {@link Leg} and reads the other's. A hand-off is a {@code give} stop on the giver and a
 * {@code take} stop on the receiver; the items thrown stay reserved for the receiver ({@code Handoffs}) until it ends.
 *
 * <p>Either stop that ends without DONE ends the rendezvous with its reason; the other stop sees {@link #ended} and ends
 * FAILED {@code partner:<reason>}. The 2nd suck-back ends it {@code sucked_back}.
 */
public interface Rendezvous {
    enum Side { GIVER, RECEIVER }

    /** Who walks to whom. */
    enum Meet {
        /** The receiver comes to where the giver is at its break (food for a body that has stopped anyway). */
        AT_GIVER,
        /** The giver comes over to the receiver (materials for a body at work). */
        AT_RECEIVER
    }

    /** Where one side is in the hand-off. */
    enum Leg {
        /** Its stop is posted and has not started: the body is still on its route. */
        WAITING,
        /** Walking to the meeting point. */
        COMING,
        /** At the meeting point, ready: the giver may throw once both are. */
        READY,
        /** The giver threw; the receiver walks onto what landed. */
        THROWN,
        /** Items went back to the giver: the receiver stands where they landed, the giver steps back, then READY again. */
        REPOSITION,
        /** This side is through. */
        DONE
    }

    String id();

    String giver();

    String receiver();

    /** What the giver offers, as last read when it threw (or as asked before). */
    Map<String, Integer> items();

    Meet meet();

    /** The giver says what it offers: a copy. */
    void offer(Map<String, Integer> items);

    /** Where a side stands for the throw: the cell the receiver reports (and the throw aims at); null until named. */
    void place(Side side, Cell cell);

    Cell place(Side side);

    /** The cell to meet at, once the side that stays has reached its break; null before. */
    Cell point();

    Leg leg(Side side);

    /** A side moves its own leg on; a leg never moves once the rendezvous has ended. */
    void advance(Side side, Leg leg);

    /** The stay-put side names where it stands, at its break. */
    void meetAt(Cell point);

    /** How many times what was thrown went back to the giver. */
    int suckbacks();

    /** The giver saw items come back: counted, both legs go to {@link Leg#REPOSITION}; the 2nd ends it {@code sucked_back}. */
    void suckedBack(Cell landed);

    /** Where the last throw landed, or null. */
    Cell landed();

    /** Ends it for both sides; the first reason stands, a later end does nothing. Empty reason: DONE. */
    void end(String reason);

    boolean ended();

    /** Why it ended; empty for DONE or while it runs. */
    String reason();
}
