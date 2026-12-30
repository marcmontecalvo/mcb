package com.vulpine.mcb.core.build;

import com.vulpine.mcb.core.world.Cell;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The scaffolding that may come down while the last few details are still in somebody's hands. Whoever has nothing to do
 * takes it down meanwhile, but none that a teammate needs: what stands within reach of the work stays, and so does what
 * the ways from outside to the places round it, to the chests, and from every body out of the house go over. A tower at one end of the
 * roof may be the only way up to a chimney at the other.
 *
 * <p>The ways are found once and hold until a block of one of them changes or there is other work.
 */
final class LastWays {
    /** With no more than this left of the details the scaffolds nobody needs begin to come down. */
    static final int LAST_FEW = 8;

    private final Crew crew;
    private Set<Cell> work = Set.of();
    /** The cells the ways go through and stand on, with what is in them; null when no ways are known. */
    private Map<Cell, String> ways;

    LastWays(Crew crew) {
        this.crew = crew;
    }

    /** The roots of what nobody needs for {@code left}; none while it is not known how the crew gets there. */
    List<Cell> spare(Collection<Cell> left, Set<Cell> held) {
        if (left.isEmpty() || left.size() > LAST_FEW || crew.board.scaffolds().isEmpty()) return List.of();
        if (!holds(left)) find(left);
        if (ways == null) return List.of();
        Set<Cell> used = new HashSet<>(ways.keySet());
        used.addAll(held);
        return CleanupTasks.clearOf(crew.board, left, used);
    }

    private boolean holds(Collection<Cell> left) {
        return ways != null && work.containsAll(left)
            && ways.entrySet().stream().allMatch(e -> e.getValue().equals(crew.board.world().state(e.getKey())));
    }

    private void find(Collection<Cell> left) {
        work = Set.copyOf(left);
        ways = null;
        Set<Cell> all = new HashSet<>();
        List<Cell> from = null;
        for (var b : crew.members().values()) {
            List<Cell> out = crew.waysOut.from(b.pose().cell(), Map.of());
            if (out == null) continue; // it is in the air or shut in; what it stands on is busy (Crew.scaffoldBusy)
            all.addAll(out);
            from = out;
        }
        if (from == null) return;
        crew.siteWalks.renew();
        Set<Cell> to = new HashSet<>(work);
        for (var c : crew.ledger().containers()) if (BuildBoard.box(crew.board.template()).near(c.cell(), Supplies.HERE)) to.add(c.cell());
        for (Cell c : to) {
            Set<Cell> there = crew.siteWalks.routes(from.getLast(), s -> CleanupTasks.near(s, c));
            if (there == null || there.isEmpty() && work.contains(c)) return; // nobody gets there yet: it may take any of them
            all.addAll(there);
        }
        Map<Cell, String> found = new HashMap<>();
        for (Cell c : all) {
            found.put(c, crew.board.world().state(c));
            Cell under = c.offset(0, -1, 0);
            found.put(under, crew.board.world().state(under));
        }
        ways = found;
    }
}
