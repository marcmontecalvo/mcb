package com.vulpine.mcb.core.build;

import com.vulpine.mcb.core.build.rules.States;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

/**
 * Keeps one worker from building itself in. A body that walked up the stairs onto a wall top saw a way
 * off its spot after every place (the local exit test looks one step around it), and still closed the
 * stairs behind it: it ended on the wall, every chest out of reach, holding the stairs the house was
 * short of (house-large, two bodies). So before a place inside the site the worker asks for a walk out
 * of the site with that cell solid. The way found is kept: while nothing else changed and the cell is
 * not on it, the next place needs no new search. A fall the body survives counts as a way out (Python's
 * navigator took any drop the body's health allowed): on a roof whose only walk down was a scaffold column,
 * the eave stair that caps the column was refused from every stand until the tick cap.
 */
final class WayOut {
    private final Crew crew;
    private final Box room;
    private List<Cell> way;
    /** The blocks {@link #way} was found with: it holds only once they stand. */
    private Map<Cell, String> with = Map.of();
    private long version = -1;

    WayOut(Crew crew) {
        this.crew = crew;
        this.room = Egress.room(crew);
    }

    /** The body standing in {@code feet}, with this health, can still walk out of the site once {@code t} is done. */
    boolean keeps(Cell feet, BuildTask t, double health) {
        if (t.kind() != BuildTask.Kind.PLACE && t.kind() != BuildTask.Kind.SCAFFOLD) return true;
        if (crew.flies()) return true; // nothing shuts a flying body in (Egress#out)
        if (crew.phase() == Phase.SITE) return true; // Site fills already keep a local exit and work below the feet.
        Box site = room;
        if (!site.contains(feet)) return true; // outside the site there is ground all around
        Cell c = t.cell();
        if (holds(feet) && !across(way, c)) return true;
        with = placed(t);
        Predicate<Cell> out = cell -> !site.contains(cell);
        way = crew.reach().wayOut(feet, with, out);
        version = crew.board.version();
        if (way != null) return true;
        // A fall it survives is a way down too, as it was to Python's navigator; a body shut in takes it first
        // (ShutIn). Not kept: it holds for this health only.
        if (crew.reach().dropOut(feet, with, out, health) != null) return true;
        return marooned(feet); // a body with no way out has none to keep
    }

    /** The task's block, and the upper half that comes with a door's lower one. */
    private static Map<Cell, String> placed(BuildTask t) {
        if (!t.door()) return Map.of(t.cell(), t.state());
        return Map.of(t.cell(), t.state(), t.cell().offset(0, 1, 0), States.parse(t.state()).with("half", "upper").toString());
    }

    /** The body standing in {@code feet} cannot walk out of the site. */
    boolean marooned(Cell feet) {
        if (crew.flies() || holds(feet)) return false;
        if (!room.contains(feet)) return new Egress(crew).shut(feet);
        List<Cell> found = crew.reach().wayOut(feet, Set.of(), cell -> !room.contains(cell));
        if (found == null) return true;
        way = found;
        with = Map.of();
        version = crew.board.version();
        return false;
    }

    private boolean holds(Cell feet) {
        if (way == null || version != crew.board.version() || !way.get(0).equals(feet)) return false;
        return with.entrySet().stream().allMatch(e -> e.getValue().equals(crew.board.world().state(e.getKey())));
    }

    /** The block it places changes the board: the kept way still holds if the block is not on it. */
    void placed(Cell c) {
        if (way != null && !across(way, c)) version = crew.board.version();
    }

    /** A block in {@code c} stands in the way: in the feet or head of one of its cells. */
    private static boolean across(List<Cell> way, Cell c) {
        for (Cell p : way) if (p.equals(c) || p.offset(0, 1, 0).equals(c) || p.offset(0, 2, 0).equals(c)) return true;
        return false;
    }
}
