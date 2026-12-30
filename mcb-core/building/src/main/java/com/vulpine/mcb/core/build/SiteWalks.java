package com.vulpine.mcb.core.build;

import com.vulpine.mcb.core.reach.Batch;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import java.util.List;
import java.util.Map;

/**
 * What of the site a body that comes from outside walks to, found once for the crew. Late in a wide build the few cells
 * that are ready lie at the far ends of it, and each body looked for its own walk to each of them over the whole site:
 * four fifths of its time it stood thinking. A body that can leave the site ({@link WaysOut}) gets to all of this, since
 * it can walk out and in again; its walk is no longer than that, and it is the navigator that finds it.
 *
 * <p>It is as old as {@link #EVERY} ticks at most. A cell that has come into reach since is looked for by the body
 * itself; a walk that has been closed since ends as any walk does that somebody builds over.
 */
final class SiteWalks {
    static final long EVERY = 100;
    /** Blocks round the site that a walk from one part of it to another may take. */
    private static final int ROUND = 16;
    /** Cells of the map: more than all the ground and floors of a site of 170 by 140. On a site that has more, each body looks for itself. */
    private static final int MOST = 2 * Batch.FAR;

    private final Crew crew;
    private final Box within;
    private Map<Cell, Integer> steps;
    private boolean stale;
    private long since;

    SiteWalks(Crew crew) {
        this.crew = crew;
        this.within = Egress.room(crew).grow(ROUND);
    }

    void changed() {
        stale = true;
    }

    /** From now on it may be asked at {@code tick}. */
    void at(long tick) {
        if (stale && tick - since >= EVERY) steps = null;
        if (steps == null) since = tick;
    }

    /**
     * The steps from {@code from} to {@code to}, at least; {@link Batch#NEVER} when no walk leads there, -1 when that is
     * not known. A body that can walk out, and from there back to where it is, gets to what one from outside gets to, and to nothing else.
     */
    int walk(Cell from, Cell to) {
        List<Cell> way = crew.waysOut.from(from, Map.of());
        if (way == null) return -1;
        if (steps == null) {
            steps = crew.reach().inside(way.getLast(), within, MOST);
            if (steps == null) steps = Map.of();
            stale = false;
        }
        if (!steps.containsKey(way.getLast())) return -1;
        Integer there = steps.get(to);
        if (there == null) return steps.containsKey(from) && within.contains(to) ? Batch.NEVER : -1;
        int flat = Math.abs(from.x() - to.x()) + Math.abs(from.z() - to.z());
        return Math.max(flat, Math.abs(there - steps.getOrDefault(from, there)));
    }
}
