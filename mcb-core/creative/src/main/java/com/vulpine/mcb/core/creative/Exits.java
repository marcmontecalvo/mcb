package com.vulpine.mcb.core.creative;

import com.vulpine.mcb.core.reach.Face;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;

/** Whether a body can fly from a cell to outside the building. Remembers what it found: make a new one when the world changes. */
public final class Exits {
    /** A space this large is never one the building has just closed off. */
    private static final int LARGE = 3_000;

    private final Air air;
    private final Box building;
    private final Set<Cell> open = new HashSet<>();
    private final Set<Cell> sealed = new HashSet<>();

    public Exits(Air air, Box building) {
        this.air = air;
        this.building = building;
    }

    /**
     * Whether a block now in {@code cell} may have cut the air round it in two. When all of that is still one space, the
     * block shuts nobody in wherever they are, and there is no need to look for a way out.
     */
    static boolean divides(Air air, Cell cell) {
        Box round = Box.of(cell.offset(-1, -2, -1), cell.offset(1, 2, 1));
        Set<Cell> left = new HashSet<>();
        for (Cell at : round) {
            if (air.fits(at)) left.add(at);
        }
        if (left.isEmpty()) return false;
        Box reach = round.grow(1);
        Deque<Cell> open = new ArrayDeque<>(List.of(left.iterator().next()));
        Set<Cell> seen = new HashSet<>(open);
        while (!open.isEmpty()) {
            Cell at = open.poll();
            left.remove(at);
            if (left.isEmpty()) return false;
            for (Face face : Face.values()) {
                Cell next = face.step(at);
                if (reach.contains(next) && !seen.contains(next) && air.fits(next)
                        && air.clear(Air.centre(at), Air.centre(next))) {
                    seen.add(next);
                    open.add(next);
                }
            }
        }
        return true;
    }

    Air air() {
        return air;
    }

    /** The cells a body can be in without getting out, of the spaces found closed so far. */
    Set<Cell> sealed() {
        return sealed;
    }

    public boolean open(Cell from) {
        if (!building.contains(from) || open.contains(from)) return true;
        if (sealed.contains(from)) return false;
        // Highest first: a building grows upwards, so the way out is mostly straight up. Any way will do, not the shortest.
        Map<Cell, Cell> previous = new HashMap<>();
        PriorityQueue<Way> next = new PriorityQueue<>();
        previous.put(from, from);
        next.add(new Way(from, 0));
        int looked = 0;
        while (!next.isEmpty() && looked++ < LARGE) {
            Cell at = next.poll().cell();
            if (!building.contains(at) || open.contains(at)) {
                for (Cell way = at; !way.equals(from); way = previous.get(way)) open.add(way);
                open.add(from);
                return true;
            }
            for (Face face : Face.values()) {
                Cell step = face.step(at);
                if (!previous.containsKey(step) && air.fits(step) && air.clear(Air.centre(at), Air.centre(step))) {
                    previous.put(step, at);
                    next.add(new Way(step, previous.size()));
                }
            }
        }
        if (!next.isEmpty()) {
            open.add(from);
            return true;
        }
        sealed.addAll(previous.keySet());
        return false;
    }

    /** A cell to look on from: the highest first, of those the last found. */
    private record Way(Cell cell, int order) implements Comparable<Way> {
        @Override
        public int compareTo(Way other) {
            int by = Integer.compare(other.cell.y(), cell.y());
            return by != 0 ? by : Integer.compare(other.order, order);
        }
    }
}
