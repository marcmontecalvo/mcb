package com.vulpine.mcb.core.build;

import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.build.rules.States;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import java.util.HashMap;
import java.util.Map;

/**
 * Keeps one worker from building itself in. A body that walked up the stairs onto a wall top saw a way
 * off its spot after every place (the local exit test looks one step around it), and still closed the
 * stairs behind it: it ended on the wall, every chest out of reach, holding the stairs the house was
 * short of (house-large, two bodies). So before a place inside the site the worker asks for a walk out
 * of the site with that cell solid ({@link WaysOut}). A fall the body survives counts as a way out (Python's
 * navigator took any drop the body's health allowed): on a roof whose only walk down was a scaffold column,
 * the eave stair that caps the column was refused from every stand until the tick cap.
 */
final class WayOut {
    /** Who is further off than this has other ways, or time to take this one. */
    private static final int NEAR = 12;

    private final Crew crew;
    private final Box room;

    WayOut(Crew crew) {
        this.crew = crew;
        this.room = Egress.room(crew);
    }

    /** The body standing in {@code feet}, with this health, can still walk out of the site once {@code t} is done. */
    boolean keeps(Cell feet, BuildTask t, double health) {
        if (t.kind() == BuildTask.Kind.BREAK && crew.scaffolding.way(t.cell())) return keepsColumn(feet, t.cell(), health);
        if (t.kind() == BuildTask.Kind.BREAK && crew.wide() && crew.board.scaffolds().containsKey(t.cell()) && cutsOff(feet, t.cell())) return false;
        if (t.kind() != BuildTask.Kind.PLACE && t.kind() != BuildTask.Kind.SCAFFOLD) return true;
        if (crew.options.setIn()) return true; // it closes nothing
        if (crew.phase() == Phase.SITE) return true; // Site fills already keep a local exit and work below the feet.
        if (!room.contains(feet)) return true; // outside the site there is ground all around
        Map<Cell, String> with = placed(t);
        if (crew.wide() && shutsIn(feet, t.cell(), with)) return false;
        if (crew.waysOut.from(feet, with) != null) return true;
        // A fall it survives is a way down too, as it was to Python's navigator; a body shut in takes it first (ShutIn).
        if (crew.reach().dropOut(feet, with, c -> !room.contains(c), health) != null) return true;
        return marooned(feet); // a body with no way out has none to keep
    }

    /** Another of the crew near by walks out past there, and would not any more. The first out of a hole put its lid on over the two still in it (live tower, January 1). */
    private boolean shutsIn(Cell feet, Cell block, Map<Cell, String> with) {
        for (Body b : crew.members().values()) {
            Cell other = b.pose().cell();
            if (other.equals(feet) || !room.contains(other) || other.distanceSquared(block) > NEAR * NEAR) continue;
            if (crew.waysOut.from(other, Map.of()) != null && crew.waysOut.from(other, with) == null) return true;
        }
        return false;
    }

    /**
     * The scaffold, with the column that stands on it, is the last way out of somebody else of the crew who is in the building, however far off. The one
     * column from the upper floors of the tower to the ground came down with eight bots still inside (live, January 1).
     */
    private boolean cutsOff(Cell feet, Cell scaffold) {
        Map<Cell, String> without = new HashMap<>();
        for (Cell c = scaffold; crew.board.scaffolds().containsKey(c); c = c.offset(0, 1, 0)) without.put(c, BlockState.AIR);
        for (Body b : crew.members().values()) {
            Cell other = b.pose().cell();
            if (!other.equals(feet) && room.contains(other) && crew.waysOut.from(other, Map.of()) != null && crew.waysOut.from(other, without) == null) return true;
        }
        return false;
    }

    /**
     * As {@link #keeps}, of taking down a scaffold a shut-in body climbed out by: that is done from outside. A bot in a pit, all its other
     * work set aside, took down its scaffold and put it up again, 4,500 times over (a shaft in the ground, December 31).
     */
    private boolean keepsColumn(Cell feet, Cell column, double health) {
        if (crew.options.setIn() || marooned(feet)) return true;
        Map<Cell, String> without = Map.of(column, BlockState.AIR);
        if (crew.waysOut.from(feet, without) != null) return true;
        return room.contains(feet) && crew.reach().dropOut(feet, without, c -> !room.contains(c), health) != null;
    }

    /** The task's block, and the upper half that comes with a door's lower one. */
    private static Map<Cell, String> placed(BuildTask t) {
        if (!t.door()) return Map.of(t.cell(), t.state());
        return Map.of(t.cell(), t.state(), t.cell().offset(0, 1, 0), States.parse(t.state()).with("half", "upper").toString());
    }

    /** The body standing in {@code feet} cannot walk out of the site. */
    boolean marooned(Cell feet) {
        if (crew.options.setIn()) return false;
        return room.contains(feet) ? crew.waysOut.from(feet, Map.of()) == null : new Egress(crew).shut(feet);
    }
}
