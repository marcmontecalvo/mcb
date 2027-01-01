package com.vulpine.mcb.core.build;

import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The way of a walk in legs, for a body whose own search gave up. That search runs for the goal as the crow flies: with the
 * goal a floor up and the only way there at the other end of the floor it looks at all that lies under the goal and is out of
 * nodes, four times over, and the bot was sent home as trapped (live run 20261230T144216356966Z). The crew's map chose the
 * stand because a walk leads there, so the body is led along that walk a stretch at a time.
 */
final class WayLegs {
    /** Cells of the way in one leg: few enough that the search for each is a short one. */
    static final int LEG = 12;
    /** A stand this much higher or lower is on another floor. */
    static final int FLOOR = 3;
    /** A stand no further off than this the body looks for itself, on its floor: over a gap it lays a few blocks of its own sooner than it goes round the building. */
    private static final int NEXT = 24;
    /** Cells the search for the way takes in where the crew has no map: a large floor. */
    private static final int LIMIT = 20_000;

    private Deque<Cell> left = new ArrayDeque<>();
    private boolean led;

    /** A walk is begun that the body finds by itself. */
    void none() {
        left = new ArrayDeque<>();
        led = false;
    }

    /**
     * The search from {@code feet} to {@code stand} gave up: whether there are legs to walk instead. {@code known} is the way
     * the crew's map has, or null: then it is looked for here. Once for each walk.
     */
    boolean lead(WorkReach reach, Cell feet, Cell stand, List<Cell> known) {
        if (led) return false;
        led = true;
        List<Cell> way = known != null ? known : reach.wayOut(feet, Map.of(), stand::equals, LIMIT, c -> steps(c, stand), Set.of());
        return way != null && along(reach, stand, way);
    }

    /**
     * The way leads to another floor, or away from the goal and round to it (out of a hall by the door at its far end): the
     * body's own search looks at all that lies toward the goal first.
     */
    static boolean round(Cell from, Cell to, List<Cell> way) {
        return Math.abs(from.y() - to.y()) > FLOOR || way.size() > 2 * steps(from, to) + 2 * LEG;
    }

    /** From the start on, for every stand that is not near: one search for a far walk costs the more the further it goes, and the crew has the way. */
    boolean ahead(WorkReach reach, Cell feet, Cell stand, List<Cell> known) {
        boolean near = Math.abs(feet.y() - stand.y()) <= FLOOR && steps(feet, stand) <= NEXT;
        return known != null && !near && along(reach, stand, known);
    }

    /** The ends of the legs of {@code way}, but for the last one: where the way itself ends. */
    static List<Cell> cut(WorkReach reach, List<Cell> way) {
        List<Cell> legs = new ArrayList<>();
        int since = 0;
        for (Cell c : way) {
            if (++since > LEG && !c.equals(way.getLast()) && reach.world().standable(c)) {
                legs.add(c);
                since = 0;
            }
        }
        return legs;
    }

    private boolean along(WorkReach reach, Cell stand, List<Cell> way) {
        Deque<Cell> legs = new ArrayDeque<>(cut(reach, way));
        if (legs.isEmpty()) return false; // nothing on the way to go by: the same search again
        legs.add(stand);
        left = legs;
        return true;
    }

    /** Where the next leg ends; null when the last one was walked. */
    Cell next() {
        return left.poll();
    }

    private static int steps(Cell from, Cell to) {
        return Math.abs(from.x() - to.x()) + Math.abs(from.y() - to.y()) + Math.abs(from.z() - to.z());
    }
}
