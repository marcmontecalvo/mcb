package com.vulpine.mcb.core.build.rules;

import com.vulpine.mcb.core.item.BlockFacts;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldView;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * The cells a worker has set aside (the deferred set) plus the cells that hang on or depend on them,
 * transitively: building them would only strand the worker (build_plan._given_up). Deferral expires, so
 * nothing here is permanent.
 */
public final class GivenUp {
    /** One cell still to build and its target state. */
    public record Todo(Cell cell, String state) {}

    private static final Map<String, int[]> AXIS_VEC =
        Map.of("x", new int[] {1, 0, 0}, "y", new int[] {0, 1, 0}, "z", new int[] {0, 0, 1});

    /**
     * What a cell needs before it can be built: the one cell it hangs on ({@code second} is null), or either
     * of the two neighbours along its axis.
     */
    public record Support(Cell first, Cell second) {
        public boolean hangs() {
            return second == null;
        }
    }

    private GivenUp() {}

    /** The cells {@code t} depends on; null when it depends on none. */
    public static Support support(Todo t, BlockFacts facts) {
        BlockState s = States.parse(t.state());
        String kind = States.supportKind(s, facts);
        if (kind != null) {
            Cell sup = States.supportCell(kind, s, t.cell());
            if (sup != null) return new Support(sup, null);
        }
        int[] v = AXIS_VEC.get(s.properties().getOrDefault("axis", ""));
        if (v == null) return null;
        return new Support(t.cell().offset(-v[0], -v[1], -v[2]), t.cell().offset(v[0], v[1], v[2]));
    }

    /**
     * Deferred cells and everything that depends on them. A cell hangs on its support cell (live when that
     * is live, or is neither a todo nor deferred); an axis block needs a live or anchored (solid in the
     * world, when a world is given) neighbour along its axis. {@code world} may be null: then any
     * non-todo, non-deferred neighbour anchors. The result is ordered by cell.
     */
    public static Set<Cell> of(List<Todo> todo, Set<Cell> deferred, BlockFacts facts, WorldView world) {
        Set<Cell> dead = new HashSet<>(deferred);
        Set<Cell> todoCells = new HashSet<>();
        for (Todo t : todo) todoCells.add(t.cell());
        Map<Cell, Cell> hangs = new HashMap<>();
        Map<Cell, Cell[]> axisDeps = new HashMap<>();
        for (Todo t : todo) {
            Support s = support(t, facts);
            if (s == null) continue;
            if (s.hangs()) hangs.put(t.cell(), s.first());
            else axisDeps.put(t.cell(), new Cell[] {s.first(), s.second()});
        }
        Context ctx = new Context(hangs, axisDeps, todoCells, dead, facts, world);

        // Least fixpoint of "can still be built", by a worklist over who waits on whom.
        Map<Cell, List<Cell>> waiting = new HashMap<>();
        hangs.forEach((pos, sup) -> waiting.computeIfAbsent(sup, k -> new ArrayList<>()).add(pos));
        axisDeps.forEach((pos, ns) -> {
            for (Cell n : ns) waiting.computeIfAbsent(n, k -> new ArrayList<>()).add(pos);
        });
        Set<Cell> candidates = new HashSet<>(todoCells);
        candidates.removeAll(dead);
        Set<Cell> live = new HashSet<>();
        List<Cell> work = new ArrayList<>();
        for (Cell pos : candidates) {
            if (ctx.canLive(pos, live)) {
                live.add(pos);
                work.add(pos);
            }
        }
        while (!work.isEmpty()) {
            Cell done = work.remove(work.size() - 1);
            for (Cell dependent : waiting.getOrDefault(done, List.of())) {
                if (!live.contains(dependent) && candidates.contains(dependent) && ctx.canLive(dependent, live)) {
                    live.add(dependent);
                    work.add(dependent);
                }
            }
        }
        Set<Cell> out = new TreeSet<>(dead);
        for (Cell c : candidates) if (!live.contains(c)) out.add(c);
        return out;
    }

    private record Context(Map<Cell, Cell> hangs, Map<Cell, Cell[]> axisDeps, Set<Cell> todoCells, Set<Cell> dead,
                           BlockFacts facts, WorldView world) {
        boolean canLive(Cell pos, Set<Cell> live) {
            Cell sup = hangs.get(pos);
            if (sup != null) return live.contains(sup) || (!todoCells.contains(sup) && !dead.contains(sup));
            Cell[] ns = axisDeps.get(pos);
            if (ns == null) return true;
            for (Cell n : ns) if (live.contains(n) || anchored(n)) return true;
            return false;
        }

        boolean anchored(Cell n) {
            if (todoCells.contains(n) || dead.contains(n)) return false;
            return world == null || States.isSolid(world.state(n), facts);
        }
    }
}
