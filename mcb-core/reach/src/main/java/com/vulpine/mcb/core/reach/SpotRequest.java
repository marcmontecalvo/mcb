package com.vulpine.mcb.core.reach;

import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.world.Cell;
import java.util.Collections;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * What {@link Spots#find} needs besides the world. {@code from}: the body's feet cell.
 * {@code occupied}: cells other bodies' boxes are in (never offered). {@code claimed}: stand cells
 * other bodies hold (ranked after the rest). {@code supports}: the only neighbours a place may
 * click (empty: any). {@code cover}: cells to be placed soon (cell to state); a spot that also
 * places them ranks higher. {@code maxDrop}: the walk flood's drop.
 */
public record SpotRequest(Goal.Reach goal, Cell from, Set<Cell> occupied, Set<Cell> claimed, Set<Cell> supports,
                          Map<Cell, String> cover, int maxDrop) {
    public static final int DEFAULT_DROP = 3;

    public SpotRequest {
        Objects.requireNonNull(goal, "goal");
        Objects.requireNonNull(from, "from");
        occupied = Collections.unmodifiableSortedSet(new TreeSet<>(occupied));
        claimed = Collections.unmodifiableSortedSet(new TreeSet<>(claimed));
        supports = Collections.unmodifiableSortedSet(new TreeSet<>(supports));
        cover = Collections.unmodifiableSortedMap(new TreeMap<>(cover));
        if (maxDrop < 0) throw new IllegalArgumentException("maxDrop < 0: " + maxDrop);
    }

    public static SpotRequest of(Goal.Reach goal, Cell from) {
        return new SpotRequest(goal, from, Set.of(), Set.of(), Set.of(), Map.of(), DEFAULT_DROP);
    }

    public SpotRequest occupied(Set<Cell> cells) { return new SpotRequest(goal, from, cells, claimed, supports, cover, maxDrop); }

    public SpotRequest claimed(Set<Cell> cells) { return new SpotRequest(goal, from, occupied, cells, supports, cover, maxDrop); }

    public SpotRequest supports(Set<Cell> cells) { return new SpotRequest(goal, from, occupied, claimed, cells, cover, maxDrop); }

    public SpotRequest cover(Map<Cell, String> cells) { return new SpotRequest(goal, from, occupied, claimed, supports, cells, maxDrop); }

    public SpotRequest maxDrop(int drop) { return new SpotRequest(goal, from, occupied, claimed, supports, cover, drop); }
}
