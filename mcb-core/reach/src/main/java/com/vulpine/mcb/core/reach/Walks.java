package com.vulpine.mcb.core.reach;

import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.world.Cell;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Which cells a body can walk to from one cell, as the world is and as it would be with a few more blocks in it. One
 * flood answers for all of them; a cell it did not get to is followed back from its own side ({@link WalkBack}).
 * Holds what it read: one instance per decision.
 */
public final class Walks {
    private final ReachWorld world;
    private final Cell from;
    private final int maxDrop;
    private WalkFlood flood;

    public Walks(ReachWorld world, Cell from, int maxDrop) {
        this.world = world;
        this.from = from;
        this.maxDrop = maxDrop;
    }

    /**
     * Some walk leads to {@code to} once the {@code built} blocks stand. A search cut off before it knew counts as
     * one: far across open country is not out of reach.
     */
    public boolean reaches(Cell to, Map<Cell, String> built) {
        if (flood().cost(to) >= 0) return true;
        WalkBack back = WalkBack.meet(built.isEmpty() ? world : world.with(built), flood(), List.of(to), maxDrop, WalkFlood.LIMIT);
        return back.stand() != null || back.limited();
    }

    /** The stands and every cell from which a body walks to one of them; empty when that is more than the search takes in. */
    public Set<Cell> before(Collection<Cell> stands) {
        return WalkBack.before(world, stands, maxDrop, WalkFlood.LIMIT);
    }

    /** As {@link #before}, of every stand the goal has, whether a walk leads to it or not. */
    public Set<Cell> into(Goal goal) {
        return before(new Spots(world).stands(goal, Set.of(), null).keySet());
    }

    private WalkFlood flood() {
        if (flood == null) flood = WalkFlood.from(world, from, maxDrop, WalkFlood.LIMIT);
        return flood;
    }
}
