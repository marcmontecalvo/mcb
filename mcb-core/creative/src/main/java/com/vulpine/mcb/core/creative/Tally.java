package com.vulpine.mcb.core.creative;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/** What one body spent its ticks on: every tick counts for exactly one thing, so the counts add up to the time it was there. */
final class Tally {
    enum Doing {
        PLACING, BREAKING, USING,
        /** An action that did not come off. */
        FAILED,
        /** To where the next cell can be worked, and from far away first to near it. */
        TO_STAND, ACROSS,
        /** Out of the others' way, or home. */
        ASIDE,
        /** Somebody was in the way of the flight or of the block. */
        HINDERED,
        /** The searches of the others had used up the tick, or its own goes on in the next. */
        PLANNING,
        /** Nothing it could do. */
        IDLE,
        /** The plan is still being compared with the world. */
        READING
    }

    private final int[] ticks = new int[Doing.values().length];
    /** How many of all these went on a dig or filler, and on putting back what that took. */
    private int detour;
    private int flights;

    void add(Doing doing, boolean onDetour) {
        ticks[doing.ordinal()]++;
        if (onDetour) {
            detour++;
        }
    }

    /** What was counted as done turned out not to be. */
    void failed(Doing was) {
        ticks[was.ordinal()]--;
        ticks[Doing.FAILED.ordinal()]++;
    }

    /** It sets out for a place to work from. */
    void flight() {
        flights++;
    }

    int total() {
        return Arrays.stream(ticks).sum();
    }

    Map<String, Integer> report() {
        Map<String, Integer> out = new LinkedHashMap<>();
        for (Doing doing : Doing.values()) {
            out.put(doing.name().toLowerCase(Locale.ROOT), ticks[doing.ordinal()]);
        }
        out.put("of_detours", detour);
        out.put("flights", flights);
        return out;
    }
}
