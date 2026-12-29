package com.vulpine.mcb.core.reach;

import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.world.Cell;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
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
    /** What is known of the world as it is: a walk leads to the cell (or it is too far to say), or none does. */
    private final Map<Cell, Boolean> walkedTo = new HashMap<>();

    public Walks(ReachWorld world, Cell from, int maxDrop) {
        this.world = world;
        this.from = from;
        this.maxDrop = maxDrop;
    }

    /**
     * Some walk leads to {@code to} once the {@code built} blocks stand. A search cut off before it knew counts as
     * one: far across open country is not out of reach. A body whose own walks were all followed to their ends (it is in
     * a room, or a cave) is told no more than what they come to.
     *
     * <p>A plan asks this of a hundred columns, and all but the few cells beside each are the same world. What a walk
     * leads to in that world is found out once: the search from the top of a column goes on only until it is past the
     * built blocks and comes to a cell already known.
     */
    public boolean reaches(Cell to, Map<Cell, String> built) {
        if (flood().cost(to) >= 0) return true;
        if (built.isEmpty()) return asItIs(to);
        Set<Cell> beside = beside(built.keySet());
        boolean[] asked = {false};
        WalkBack back = WalkBack.meet(world.with(built), flood(), List.of(to), maxDrop, WalkFlood.LIMIT, c -> {
            if (beside.contains(c)) return WalkBack.Known.NOTHING;
            if (asItIs(c)) return WalkBack.Known.WALKED_TO;
            // On ground no walk leads to: only a walk that comes by the built blocks could, so first whether one gets to them.
            if (!asked[0]) {
                asked[0] = true;
                if (beside.stream().noneMatch(b -> (b.equals(from) || WalkFlood.passable(world, b)) && asItIs(b))) return WalkBack.Known.NEVER;
            }
            return WalkBack.Known.NOTHING;
        });
        if (back.stand() != null || !back.limited() || flood().limited()) return back.stand() != null || back.limited();
        WalkFlood then = WalkFlood.from(world.with(built), from, maxDrop, WalkFlood.LIMIT);
        return then.cost(to) >= 0 || then.limited();
    }

    /** Some walk leads to {@code to} in the world with nothing built, or it is too far to say that none does. */
    private boolean asItIs(Cell to) {
        if (!flood().limited()) return flood().cost(to) >= 0;
        Boolean known = walkedTo.get(to);
        if (known != null) return known;
        Set<Cell> seen = new HashSet<>();
        WalkBack back = WalkBack.meet(world, flood(), List.of(to), maxDrop, WalkFlood.LIMIT, c -> {
            seen.add(c);
            Boolean k = walkedTo.get(c);
            return k == null ? WalkBack.Known.NOTHING : k ? WalkBack.Known.WALKED_TO : WalkBack.Known.NOT_FROM_HERE;
        });
        boolean reached = back.stand() != null || back.limited();
        // every walk to every cell of a search that ran out was followed to its beginning: none of them is walked to
        if (!reached) for (Cell c : seen) walkedTo.put(c, false);
        walkedTo.put(to, reached);
        return reached;
    }

    /** The cells a step from which may be another one with the built blocks there. */
    private Set<Cell> beside(Collection<Cell> built) {
        Set<Cell> out = new HashSet<>();
        int far = maxDrop + 2; // a fall and the head room over it
        for (Cell b : built) {
            for (int dx = -2; dx <= 2; dx++) for (int dz = -2; dz <= 2; dz++) for (int dy = -far; dy <= far; dy++) out.add(b.offset(dx, dy, dz));
        }
        return out;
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
