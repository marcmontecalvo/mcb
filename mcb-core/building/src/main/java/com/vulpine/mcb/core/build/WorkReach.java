package com.vulpine.mcb.core.build;

import com.vulpine.mcb.core.body.Pose;
import com.vulpine.mcb.core.reach.Effort;
import com.vulpine.mcb.core.reach.ReachWorld;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.function.ToIntBiFunction;
import java.util.function.ToIntFunction;

/**
 * The build's port to standing spots and reach: can a body do a task from where it stands, and where
 * could it stand to do some of a list of tasks. It must agree with what the body accepts (a spot that
 * this port says reaches a cell must not fail out_of_reach there), so it is {@link ReachWork} over the
 * reach unit's {@code Batch} / {@code Spots}, in the mod and in the simulator. One question per decision; nothing is kept across ticks.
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
     * from further away, so it must not be set aside as unreachable. {@code only}: of a crew
     * only a body in one of these cells can walk to a stand for the tasks no spot reaches (empty: nobody can);
     * null when that is not known.
     */
    record Spots(List<Spot> spots, boolean complete, Set<Cell> only) {
        public Spots {
            spots = List.copyOf(spots);
        }

        public Spots(List<Spot> spots, boolean complete) {
            this(spots, complete, null);
        }
    }

    /**
     * Null when a body with its feet in {@code feet} can do {@code task} now; else the reason the body
     * would give ({@code out_of_reach}, {@code no_line_of_sight}, {@code entity_in_way}, {@code no_support_face}).
     */
    String check(Cell feet, BuildTask task);

    /**
     * {@link #check(Cell, BuildTask)} from where a body really is. A walk that ends in reach of a cell ends
     * wherever the body is then, up to half a block from the centre {@code spots} and {@code check(Cell)} judge
     * from, and a corner can be in the way from the one and not from the other.
     */
    default String check(Pose body, BuildTask task) {
        return check(body.cell(), task);
    }

    /**
     * {@link #check(Cell, BuildTask)} holds and, for a block to be placed, still holds with the eye off the stand's
     * centre on each side: a walk ends near the centre, not on it (Python's {@code tower_cells}).
     */
    default boolean sound(Cell feet, BuildTask task) {
        if (check(feet, task) != null) return false;
        if (task.kind() != BuildTask.Kind.PLACE && task.kind() != BuildTask.Kind.SCAFFOLD) return true;
        double off = com.vulpine.mcb.core.reach.Spots.SOUND_OFFSET;
        for (double[] d : new double[][] {{off, 0}, {-off, 0}, {0, off}, {0, -off}}) {
            if (check(new Pose(feet.x() + 0.5 + d[0], feet.y(), feet.z() + 0.5 + d[1], 0, 0, true), task) != null) return false;
        }
        return true;
    }

    /**
     * Spots reachable on foot from {@code from} (the start itself included, walk 0), each with the tasks
     * it reaches, in no particular order. {@code taken} are cells nobody else may stand in now (other
     * bodies' feet and heads, standing cells others hold).
     */
    Spots spots(Cell from, Collection<BuildTask> tasks, Set<Cell> taken);

    /**
     * The first {@code most} of them: each further stand is looked for on the world with the work of those before it done, all over again. Not
     * complete while work is left that these do not do.
     */
    default Spots spots(Cell from, Collection<BuildTask> tasks, Set<Cell> taken, int most) {
        return spots(from, tasks, taken);
    }

    /**
     * A walk from {@code from} to some cell {@code out} accepts, with the {@code blocked} cells taken as
     * solid: the feet cells from {@code from} to the first such cell, or null when there is none. The
     * worker asks it before a place, so a body on a wall top does not build in the way it came up.
     */
    default List<Cell> wayOut(Cell from, Set<Cell> blocked, Predicate<Cell> out) {
        Map<Cell, String> solid = new HashMap<>();
        for (Cell c : blocked) solid.put(c, "minecraft:stone");
        return wayOut(from, solid, out);
    }

    /** As {@link #wayOut(Cell, Set, Predicate)}, with these blocks in the world: a door is walked through, a wall is not. */
    List<Cell> wayOut(Cell from, Map<Cell, String> placed, Predicate<Cell> out);

    /**
     * As {@link #wayOut(Cell, Map, Predicate)}, across a large site: looks first where {@code left}, the steps a walk from
     * a cell still takes at least, is least, up to {@code limit} cells, and not into the {@code dead} ones, which lead nowhere.
     */
    List<Cell> wayOut(Cell from, Map<Cell, String> placed, Predicate<Cell> out, int limit, ToIntFunction<Cell> left, Set<Cell> dead);

    /** {@link com.vulpine.mcb.core.reach.WalkFlood#beyond} with these blocks in the world. */
    Cell beyond(Collection<Cell> starts, Map<Cell, String> placed, Set<Cell> known, int limit, Predicate<Cell> out);

    /**
     * As {@link #wayOut(Cell, Map, Predicate)}, for a body with this health that may take every fall it survives
     * ({@link com.vulpine.mcb.core.reach.WalkFlood#survivableDrop}), not only the drops ordinary work walks.
     */
    List<Cell> dropOut(Cell from, Map<Cell, String> placed, Predicate<Cell> out, double health);

    /** The {@code walks} with what these changed blocks have opened; null when they are more than {@code limit}. The old ones are used up. */
    default com.vulpine.mcb.core.reach.WalkFlood grown(com.vulpine.mcb.core.reach.WalkFlood walks, Collection<Cell> changed, int limit) {
        com.vulpine.mcb.core.reach.WalkFlood out = walks.grown(world(), changed, limit);
        return out.limited() ? null : out;
    }

    /** Breaking this block with the best of the carried items leaves its drop: the hand where it needs no tool. */
    boolean harvests(String state, Set<String> carried);

    /** Lowest-tier carried tool that harvests {@code state}, or null when no carried tool matches or none is needed. */
    default String lowestTool(String state, com.vulpine.mcb.core.body.Inventory inventory) {
        return world().blocks().lowestTool(state, inventory);
    }

    /** The same questions with these blocks in the world (air where one is taken out). */
    WorkReach with(Map<Cell, String> placed);

    /** The same questions for a body that flies: any open cell with head room is a place to work from. */
    default WorkReach flying() { return this; }

    /** Where a body with its feet in {@code from} could walk with scaffolding put up: for {@link Scaffolder}. */
    Ways ways(Cell from);

    /**
     * Asks everything {@code decision} asks on one reading of the world: a body's decision looks at the same floors and
     * walks for a dozen zones. Nothing may change in the world meanwhile. {@code shared}: the steps from a cell to
     * another at least, where the crew knows of a walk, -1 where it does not.
     */
    default <T> T inOneWorld(ToIntBiFunction<Cell, Cell> shared, Supplier<T> decision) { return decision.get(); }

    /** {@link com.vulpine.mcb.core.reach.WalkFlood#inside}: the steps to each cell a walk inside {@code within} comes to; null when they are more than {@code limit}. */
    default com.vulpine.mcb.core.reach.WalkFlood inside(Cell from, Box within, int limit) { return null; }

    /** The walks of this decision from {@code from}, to {@code cells} cells at most; null from a port that knows none. */
    default com.vulpine.mcb.core.reach.WalkFlood around(Cell from, int cells) { return null; }

    /** How much every question asked of this port so far took. A port that searches nothing answers none. */
    default Effort effort() {
        return new Effort();
    }

    /** The world as reach reads it, for one question: it caches what it reads and must not outlive the tick. */
    ReachWorld world();

    /** The walks of one decision. */
    interface Ways {
        /** Some walk leads to {@code to} once the {@code scaffolding} stands (or it is too far to say that none does). */
        boolean to(Cell to, Collection<Cell> scaffolding);

        /**
         * The cells a body could do the task from if it could get there, and every cell it would come to them by;
         * empty when there is no such cell, or more ways in than the search takes in.
         */
        Set<Cell> into(BuildTask task);

        /** The stands and every cell from which a body walks to one of them; empty when that is more than the search takes in. */
        Set<Cell> before(Collection<Cell> stands);
    }

    /**
     * Why no stand reaches the task's cell: how many candidate cells around it each refusal reason took
     * out (reason -> count, e.g. {@code unstandable}, {@code out_of_reach}, {@code no_support_face}).
     * For the log and the snapshot when the cell is set aside {@code no_stance}. A port that cannot say answers empty.
     */
    default Map<String, Integer> refusals(Cell from, BuildTask task, Set<Cell> taken) {
        return Map.of();
    }
}
