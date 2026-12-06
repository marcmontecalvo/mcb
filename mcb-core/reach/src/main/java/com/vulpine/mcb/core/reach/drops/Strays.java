package com.vulpine.mcb.core.reach.drops;

import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.Drop;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Predicate;

/**
 * What the job's bodies left lying when a task was cancelled under them (a body that left, died or stalled): the
 * items that came out of their work and were not brought in. They belong to the job, not to the body or its task, so
 * whoever works near them next follows them on.
 */
public final class Strays {
    /** An item a watch followed, and when it was last seen. */
    public record Lost(Drop drop, long seen) { }

    /** Where something broke and its items had not all appeared yet, for the items the watch followed. */
    public record Origin(Cell cell, long until, Set<String> items) { }

    /** What one watch hands over: its drops and where more may yet appear. */
    public record Left(List<Lost> drops, List<Origin> origins) { }

    /** What a watch takes up. */
    public interface Taker {
        void drop(Drop drop, long seen);

        void origin(Cell cell, long until);
    }

    private final Map<String, Lost> drops = new TreeMap<>();
    private final List<Origin> origins = new ArrayList<>();

    /** Given up by a task that was cancelled. */
    public void leave(Left left) {
        left.drops().forEach(l -> drops.put(l.drop().uuid(), l));
        origins.addAll(left.origins());
    }

    /**
     * Hands what is of these items and within reach of the body (as {@code near} says, for a cell) to {@code taker}:
     * from then on it is that watch's, until its task is cancelled in turn. What no longer can appear is dropped.
     */
    public void take(Collection<String> items, Predicate<Cell> near, long tick, Taker taker) {
        if (drops.isEmpty() && origins.isEmpty()) return;
        origins.removeIf(o -> o.until() < tick);
        var mine = drops.values().stream().filter(l -> items.contains(l.drop().item()) && near.test(l.drop().cell())).toList();
        mine.forEach(l -> {
            drops.remove(l.drop().uuid());
            taker.drop(l.drop(), l.seen());
        });
        var coming = origins.stream().filter(o -> items.stream().anyMatch(o.items()::contains) && near.test(o.cell())).toList();
        origins.removeAll(coming);
        coming.forEach(o -> taker.origin(o.cell(), o.until()));
    }

    public boolean isEmpty() { return drops.isEmpty() && origins.isEmpty(); }
}
