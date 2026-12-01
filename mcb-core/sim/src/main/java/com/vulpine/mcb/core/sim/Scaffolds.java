package com.vulpine.mcb.core.sim;

import com.vulpine.mcb.core.item.ItemIds;
import com.vulpine.mcb.core.reach.BlockShapes;
import com.vulpine.mcb.core.reach.Face;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/** Resolves scaffolding neighbour updates together, so support can travel up for free and sideways six blocks. */
final class Scaffolds {
    private static final int UNSTABLE = 7;
    private static final Face[] SIDES = {Face.NORTH, Face.EAST, Face.SOUTH, Face.WEST};
    private final Set<Cell> dirty = new TreeSet<>();
    private final SimWorld world;

    Scaffolds(SimWorld world) {
        this.world = world;
    }

    void changed(Cell cell, String before, String after) {
        if (isScaffold(before) && isScaffold(after)) return;
        if (isScaffold(after)) dirty.add(cell);
        if (isScaffold(before)) for (Face face : Face.values()) mark(face.step(cell));
        mark(Face.UP.step(cell));
    }

    private void mark(Cell cell) {
        if (isScaffold(world.state(cell))) dirty.add(cell);
    }

    void settle() {
        while (!dirty.isEmpty()) {
            Set<Cell> seeds = new TreeSet<>(dirty);
            dirty.clear();
            Set<Cell> seen = new HashSet<>();
            for (Cell seed : seeds) {
                if (isScaffold(world.state(seed)) && seen.add(seed)) update(component(seed, seen));
            }
        }
    }

    private Set<Cell> component(Cell seed, Set<Cell> seen) {
        Set<Cell> group = new TreeSet<>();
        ArrayDeque<Cell> queue = new ArrayDeque<>();
        queue.add(seed);
        while (!queue.isEmpty()) {
            Cell cell = queue.removeFirst();
            group.add(cell);
            for (Face face : Face.values()) {
                Cell beside = face.step(cell);
                if (isScaffold(world.state(beside)) && seen.add(beside)) queue.addLast(beside);
            }
        }
        return group;
    }

    private void update(Set<Cell> group) {
        Map<Cell, Integer> distance = new HashMap<>();
        ArrayDeque<Cell> frontier = new ArrayDeque<>();
        for (Cell cell : group) {
            String base = world.state(Face.DOWN.step(cell));
            // Unloaded neighbours are unknown. Keep the recorded distance until they load.
            if ((base == null && "0".equals(BlockState.property(world.state(cell), "distance")))
                || (base != null && world.shapes().sturdy(base, Face.UP, BlockShapes.Support.FULL))) {
                distance.put(cell, 0);
                frontier.addLast(cell);
            }
        }
        while (!frontier.isEmpty()) {
            Cell cell = frontier.removeFirst();
            int cost = distance.get(cell);
            Cell above = Face.UP.step(cell);
            if (relax(above, cost, group, distance)) frontier.addFirst(above);
            for (Face face : SIDES) {
                Cell side = face.step(cell);
                if (relax(side, cost + 1, group, distance)) frontier.addLast(side);
            }
        }
        for (Cell cell : group) {
            int cost = distance.getOrDefault(cell, UNSTABLE);
            if (cost == UNSTABLE) {
                world.set(cell, BlockState.AIR);
                world.scaffoldDropped(cell);
            } else {
                BlockState state = BlockState.parse(world.state(cell));
                boolean bottom = cost > 0 && !group.contains(Face.DOWN.step(cell));
                state = state.with("distance", Integer.toString(cost)).with("bottom", Boolean.toString(bottom));
                if (state.property("waterlogged") == null) state = state.with("waterlogged", "false");
                world.set(cell, state.toString());
            }
        }
    }

    private static boolean relax(Cell cell, int cost, Set<Cell> group, Map<Cell, Integer> distance) {
        if (!group.contains(cell) || cost >= distance.getOrDefault(cell, UNSTABLE)) return false;
        distance.put(cell, cost);
        return true;
    }

    static boolean isScaffold(String state) {
        return state != null && BlockState.name(state).equals(ItemIds.SCAFFOLDING);
    }
}
