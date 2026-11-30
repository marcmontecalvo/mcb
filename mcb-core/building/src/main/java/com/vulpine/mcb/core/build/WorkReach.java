package com.vulpine.mcb.core.build;

import com.vulpine.mcb.core.world.Cell;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

/**
 * The build's port to standing spots and reach: can a body do a task from where it stands, and where
 * could it stand to do some of a list of tasks. It must agree with what the body accepts (a spot that
 * this port says reaches a cell must not fail out_of_reach there), so production is {@link ReachWork}
 * over the reach unit's {@code Batch} / {@code Spots} and the simulator wraps its SimRules (test side,
 * {@code build.testing.SimReach}). One question per decision; nothing is kept across ticks.
 */
public interface WorkReach {
    /** A cell a body can walk to and stand in, the walk to it (blocks) and the tasks it reaches from there. */
    record Spot(Cell stand, double walk, List<BuildTask> covers) {
        public Spot {
            covers = List.copyOf(covers);
        }
    }

    /**
     * Spots that reach at least one of the tasks. {@code complete} is false when the search stopped at
     * its limit before every walkable cell was seen: a task no spot reaches may then still be reachable
     * from further away, so it must not be set aside as unreachable.
     */
    record Spots(List<Spot> spots, boolean complete) {
        public Spots {
            spots = List.copyOf(spots);
        }
    }

    /**
     * Null when a body with its feet in {@code feet} can do {@code task} now; else the reason the body
     * would give ({@code out_of_reach}, {@code no_line_of_sight}, {@code entity_in_way}, {@code no_support_face}).
     */
    String check(Cell feet, BuildTask task);

    /**
     * Spots reachable on foot from {@code from} (the start itself included, walk 0), each with the tasks
     * it reaches, in no particular order. {@code taken} are cells nobody else may stand in now (other
     * bodies' feet and heads, standing cells others hold).
     */
    Spots spots(Cell from, Collection<BuildTask> tasks, Set<Cell> taken);

    /**
     * A walk from {@code from} to some cell {@code out} accepts, with the {@code blocked} cells taken as
     * solid: the feet cells from {@code from} to the first such cell, or null when there is none. The
     * worker asks it before a place, so a body on a wall top does not build in the way it came up.
     */
    List<Cell> wayOut(Cell from, Set<Cell> blocked, Predicate<Cell> out);

    /**
     * Why no stand reaches the task's cell: how many candidate cells around it each refusal reason took
     * out (reason -> count, e.g. {@code unstandable}, {@code out_of_reach}, {@code no_support_face}).
     * For the log and the snapshot when the cell is set aside {@code no_stance}. A port that cannot say
     * (the simulator's) answers empty.
     */
    default Map<String, Integer> refusals(Cell from, BuildTask task, Set<Cell> taken) {
        return Map.of();
    }
}
