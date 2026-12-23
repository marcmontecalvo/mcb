package com.vulpine.mcb.core.creative;

import com.vulpine.mcb.core.reach.Box3;
import com.vulpine.mcb.core.reach.ReachWorld;
import com.vulpine.mcb.core.reach.Vec;
import com.vulpine.mcb.core.world.Cell;
import java.util.List;

/**
 * Where a flying body fits, and which straight moves it can make without touching a block. A body
 * is 0.6 wide and 1.8 high; its position is the middle of its feet. An unloaded cell is solid, and so is a portal:
 * a creative body that touches one is in another world at once.
 * One instance reads each cell once, so use a fresh one after the world has changed.
 */
public final class Air {
    static final double HALF_WIDTH = .3;
    static final double HEIGHT = 1.8;
    private static final double EPSILON = 1e-6;
    private static final List<Box3> SOLID = List.of(Box3.FULL);

    /** Whether others leave a line free, from the feet at one end to the feet at the other. */
    interface Others {
        boolean free(Vec from, Vec to);
    }

    private final ReachWorld world;
    private final Others others;

    public Air(ReachWorld world) {
        this(world, (from, to) -> true);
    }

    /** The air with the other bodies in it. */
    Air(ReachWorld world, Others others) {
        this.world = world;
        this.others = others;
    }

    /** The feet position of a body in the middle of {@code cell}. */
    public static Vec centre(Cell cell) {
        return new Vec(cell.x() + .5, cell.y(), cell.z() + .5);
    }

    public ReachWorld world() {
        return world;
    }

    public boolean known(Cell cell) {
        return world.state(cell) != null;
    }

    /** Whether nothing at all is in the cell that a body could touch. */
    boolean empty(Cell cell) {
        return known(cell) && !Lights.away(world.state(cell)) && world.collision(cell).isEmpty();
    }

    public boolean fits(Cell feet) {
        return fits(centre(feet));
    }

    public boolean fits(Vec feet) {
        return clear(feet, feet, false) && others.free(feet, feet);
    }

    /**
     * Whether a body can move straight from one position to the other. A block it already overlaps
     * at the start does not count, so a body caught inside a block can leave it.
     */
    public boolean clear(Vec from, Vec to) {
        return clear(from, to, true) && others.free(from, to);
    }

    private boolean clear(Vec from, Vec to, boolean mayLeave) {
        int pieces = Math.max(1, (int) Math.ceil(from.distance(to)));
        Vec start = from;
        for (int i = 1; i <= pieces; i++) {
            Vec end = i == pieces ? to : between(from, to, (double) i / pieces);
            if (!pieceClear(from, start, end, mayLeave)) return false;
            start = end;
        }
        return true;
    }

    private static Vec between(Vec from, Vec to, double t) {
        return new Vec(from.x() + (to.x() - from.x()) * t, from.y() + (to.y() - from.y()) * t,
                from.z() + (to.z() - from.z()) * t);
    }

    private boolean pieceClear(Vec origin, Vec from, Vec to, boolean mayLeave) {
        int x0 = floor(Math.min(from.x(), to.x()) - HALF_WIDTH + EPSILON);
        int x1 = floor(Math.max(from.x(), to.x()) + HALF_WIDTH - EPSILON);
        int y0 = floor(Math.min(from.y(), to.y()) + EPSILON);
        int y1 = floor(Math.max(from.y(), to.y()) + HEIGHT - EPSILON);
        int z0 = floor(Math.min(from.z(), to.z()) - HALF_WIDTH + EPSILON);
        int z1 = floor(Math.max(from.z(), to.z()) + HALF_WIDTH - EPSILON);
        // One row lower as well: a fence or wall reaches half a block into the cell above it.
        for (int y = y0 - 1; y <= y1; y++) {
            for (int x = x0; x <= x1; x++) {
                for (int z = z0; z <= z1; z++) {
                    Cell cell = new Cell(x, y, z);
                    List<Box3> boxes = !known(cell) ? y < y0 ? List.of() : SOLID
                            : y >= y0 && Lights.away(world.state(cell)) ? SOLID : world.collision(cell);
                    for (Box3 box : boxes) {
                        if (mayLeave && hits(origin, origin, cell, box)) continue;
                        if (hits(from, to, cell, box)) return false;
                    }
                }
            }
        }
        return true;
    }

    /** Whether the feet, moving from one point to the other, enter the box grown by the body's size. */
    private static boolean hits(Vec from, Vec to, Cell cell, Box3 box) {
        double enter = 0;
        double leave = 1;
        for (int axis = 0; axis < 3; axis++) {
            double corner = axis == 0 ? cell.x() : axis == 1 ? cell.y() : cell.z();
            double low = corner + box.min(axis) - (axis == 1 ? HEIGHT : HALF_WIDTH) + EPSILON;
            double high = corner + box.max(axis) + (axis == 1 ? 0 : HALF_WIDTH) - EPSILON;
            double at = from.get(axis);
            double by = to.get(axis) - at;
            if (Math.abs(by) < 1e-12) {
                if (at <= low || at >= high) return false;
                continue;
            }
            double first = (low - at) / by;
            double second = (high - at) / by;
            enter = Math.max(enter, Math.min(first, second));
            leave = Math.min(leave, Math.max(first, second));
            if (enter >= leave) return false;
        }
        return true;
    }

    private static int floor(double value) {
        return (int) Math.floor(value);
    }
}
