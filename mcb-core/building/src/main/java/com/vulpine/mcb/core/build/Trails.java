package com.vulpine.mcb.core.build;

import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * How each body came to where it is, without the detours: the way back is the same. What it stepped on stays until it has gone back over it. The ways
 * out were looked for every 400 ticks, and a body that had climbed in through a window since then found the scaffolding gone behind it: eight of the
 * tower's ten sat in rooms 200 blocks up (live, January 1).
 */
final class Trails {
    /** A body that walks in circles for hours keeps the last of it. */
    private static final int MOST = 2_000;

    private static final int[][] BESIDE = {{0, 0}, {1, 0}, {-1, 0}, {0, 1}, {0, -1}};

    private static final class Trail {
        private final List<Cell> path = new ArrayList<>();
        private final Map<Cell, Integer> at = new HashMap<>();
        private final Set<Cell> on = new HashSet<>();

        void step(Cell feet) {
            Integer was = at.get(feet);
            if (was != null && was == path.size() - 1) return;
            int first = was != null ? was : path.size() - 1;
            for (int[] d : BESIDE) for (int y = -1; y <= 1; y++) first = Math.min(first, at.getOrDefault(feet.offset(d[0], y, d[1]), first));
            if (path.size() > first + 1) { // it is back where it was, or a step from there
                while (path.size() > first + 1) at.remove(path.removeLast());
                stoodOn();
            }
            if (at.containsKey(feet)) return;
            if (path.size() >= MOST) forget(MOST / 2);
            at.put(feet, path.size());
            path.add(feet);
            on.add(feet);
            on.add(feet.offset(0, -1, 0));
        }

        private void forget(int first) {
            List<Cell> rest = List.copyOf(path.subList(first, path.size()));
            path.clear();
            at.clear();
            for (Cell c : rest) {
                at.put(c, path.size());
                path.add(c);
            }
            stoodOn();
        }

        private void stoodOn() {
            on.clear();
            for (Cell c : path) {
                on.add(c);
                on.add(c.offset(0, -1, 0));
            }
        }
    }

    private final Map<String, Trail> byBody = new HashMap<>();

    void step(String id, Cell feet) {
        byBody.computeIfAbsent(id, k -> new Trail()).step(feet);
    }

    /** The way it came by is of no use to it any more. */
    void forget(String id) {
        byBody.remove(id);
    }

    void keep(Collection<String> bodies) {
        byBody.keySet().retainAll(bodies);
    }

    /** The cell is one the body went through or stood on, on its way to where it is. */
    boolean leads(String id, Cell c) {
        Trail t = byBody.get(id);
        return t != null && t.on.contains(c);
    }

    /** The cells of all of them. */
    Set<Cell> cells() {
        Set<Cell> out = new HashSet<>();
        for (Trail t : byBody.values()) out.addAll(t.on);
        return out;
    }
}
