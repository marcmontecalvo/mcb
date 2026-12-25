package com.vulpine.mcb.core.redstone.purpose;

import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * A way through that is there at one moment and shut at another. What moves inside the walls opens no way: one has to get through from
 * the cell before to the cell behind.
 *
 * @param axis   the way one goes through: x, y or z
 * @param lanes  the cells across that way, each as its place on the other two axes, that were open and are shut
 * @param gaps   those of the same opening that stay open
 * @param openAt the first of the two moments was the open one
 */
record Doorway(char axis, Set<Lane> lanes, Set<Lane> gaps, int from, int to, boolean openAt, int wide, int high) {
    record Lane(int u, int v) {}

    /** Blocks that the parts of one door may lie behind each other. */
    private static final int BEHIND = 4;

    /** The largest that shut or opened between two moments; null when none did. A bit of {@code before} and {@code after} is a cell of the box that lets a body through. */
    static Doorway between(Box box, BitSet before, BitSet after) {
        Doorway best = null;
        for (char axis : new char[] {'x', 'z', 'y'}) {
            for (boolean first : new boolean[] {true, false}) {
                for (Doorway one : along(axis, box, first ? before : after, first ? after : before, first)) if (best == null || one.size() > best.size()) best = one;
            }
        }
        return best;
    }

    private static List<Doorway> along(char axis, Box box, BitSet open, BitSet shut, boolean first) {
        Set<Cell> changed = new HashSet<>();
        for (int i = open.nextSetBit(0); i >= 0; i = open.nextSetBit(i + 1)) if (!shut.get(i)) changed.add(cell(box, i));
        List<Doorway> out = new ArrayList<>();
        while (!changed.isEmpty()) {
            Set<Cell> group = together(axis, changed);
            int from = Integer.MAX_VALUE, to = Integer.MIN_VALUE;
            for (Cell c : group) {
                from = Math.min(from, along(axis, c));
                to = Math.max(to, along(axis, c));
            }
            Set<Lane> lanes = new HashSet<>();
            for (Cell c : group) {
                Lane lane = lane(axis, c);
                if (free(axis, lane, from - 1, to + 1, box, open)) lanes.add(lane);
            }
            if (lanes.isEmpty()) continue;
            int u0 = lanes.stream().mapToInt(Lane::u).min().orElseThrow(), u1 = lanes.stream().mapToInt(Lane::u).max().orElseThrow();
            int v0 = lanes.stream().mapToInt(Lane::v).min().orElseThrow(), v1 = lanes.stream().mapToInt(Lane::v).max().orElseThrow();
            // a whole side that is open beside it, and stays so, belongs to the same opening; a single hole there is just a hole
            Set<Lane> gaps = new HashSet<>();
            for (int side = 0; side < 4; side++) {
                List<Lane> edge = new ArrayList<>();
                if (side < 2) for (int v = v0; v <= v1; v++) edge.add(new Lane(side == 0 ? u0 - 1 : u1 + 1, v));
                else for (int u = u0; u <= u1; u++) edge.add(new Lane(u, side == 2 ? v0 - 1 : v1 + 1));
                int near = from - 1, far = to + 1;
                if (edge.stream().allMatch(lane -> free(axis, lane, near, far, box, open) && free(axis, lane, near, far, box, shut))) gaps.addAll(edge);
            }
            int wide = u1 - u0 + 1, high = v1 - v0 + 1;
            // a body is two high, unless it falls or climbs through
            if (axis != 'y' && high < 2 && gaps.isEmpty()) continue;
            out.add(new Doorway(axis, lanes, gaps, from, to, first, wide, high));
        }
        return out;
    }

    /** Takes out one cell and all that belong to the same opening: beside each other, though one may be a few blocks behind the other. */
    private static Set<Cell> together(char axis, Set<Cell> cells) {
        Set<Cell> group = new HashSet<>();
        Cell first = cells.iterator().next();
        cells.remove(first);
        Deque<Cell> next = new ArrayDeque<>(List.of(first));
        while (!next.isEmpty()) {
            Cell c = next.poll();
            group.add(c);
            Lane lane = lane(axis, c);
            for (int k = along(axis, c) - BEHIND; k <= along(axis, c) + BEHIND; k++) {
                for (int[] d : new int[][] {{0, 0}, {1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
                    Cell near = cell(axis, new Lane(lane.u + d[0], lane.v + d[1]), k);
                    if (cells.remove(near)) next.add(near);
                }
            }
        }
        return group;
    }

    /** One gets all the way through there. */
    private static boolean free(char axis, Lane lane, int from, int to, Box box, BitSet open) {
        for (int k = from; k <= to; k++) {
            Cell c = cell(axis, lane, k);
            if (!box.contains(c) || !open.get(index(box, c))) return false;
        }
        return true;
    }

    private static Cell cell(char axis, Lane lane, int k) {
        return switch (axis) {
            case 'x' -> new Cell(k, lane.v, lane.u);
            case 'z' -> new Cell(lane.u, lane.v, k);
            default -> new Cell(lane.u, k, lane.v);
        };
    }

    private static int along(char axis, Cell c) {
        return axis == 'x' ? c.x() : axis == 'z' ? c.z() : c.y();
    }

    private static Lane lane(char axis, Cell c) {
        return axis == 'x' ? new Lane(c.z(), c.y()) : axis == 'z' ? new Lane(c.x(), c.y()) : new Lane(c.x(), c.z());
    }

    static int index(Box box, Cell c) {
        Cell size = box.size();
        return ((c.y() - box.min().y()) * size.z() + c.z() - box.min().z()) * size.x() + c.x() - box.min().x();
    }

    static Cell cell(Box box, int i) {
        Cell size = box.size();
        return box.min().offset(i % size.x(), i / (size.x() * size.z()), i / size.x() % size.z());
    }

    int size() {
        return lanes.size() + gaps.size();
    }

    /** Every part of it shuts. */
    boolean whole() {
        return gaps.isEmpty() && lanes.size() == wide * high;
    }

    /** How many of its lanes let a body through at that moment. */
    int open(Box box, BitSet now) {
        return (int) lanes.stream().filter(lane -> free(axis, lane, from - 1, to + 1, box, now)).count();
    }

    /** The same opening, seen another time. */
    boolean same(Doorway other) {
        return axis == other.axis && lanes.equals(other.lanes);
    }

    @Override
    public String toString() {
        return axis == 'y' ? "a hatch " + wide + " by " + high : "a doorway " + wide + " wide and " + high + " high";
    }
}
