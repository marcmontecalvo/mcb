package com.vulpine.mcb.core.build;

import com.vulpine.mcb.core.build.rules.States;
import com.vulpine.mcb.core.build.scaffold.Cleanup;
import com.vulpine.mcb.core.build.scaffold.ScaffoldGame;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldView;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;

/**
 * Which scaffolds to break, and in what order, when the build is done (Python's {@code _clean_up}) and
 * the indoor ones when the details begin ({@code _clear_indoor_strays}). Scaffolding hangs from the
 * blocks on the ground, so only those roots are broken and the rest of each structure falls with them;
 * the roots of every structure are listed top first. Every body takes from the same list: the board's
 * scaffolds are the job's, whoever raised them.
 */
final class CleanupTasks {
    /** Farther from a scaffold than an arm's reach and a step: it is no stand for the cell. */
    static final int CLEAR = 6;
    /** The indoor strays are chosen once, when the details begin; towers raised later for a detail stay. */
    private List<Cell> strays;

    /** Every scaffold root (and every other temporary block) standing now, top first. */
    List<Cell> all(BuildBoard board) {
        return Cleanup.actions(board.template(), board.world(), board.scaffolds().keySet());
    }

    /**
     * The roots of the structures nobody needs for {@code work}: no cell of theirs is within {@link #CLEAR} of any of it, and
     * none is one of {@code used}, the cells the crew's ways there go through or stand on.
     */
    static List<Cell> clearOf(BuildBoard board, Collection<Cell> work, Set<Cell> used) {
        Set<Cell> away = new HashSet<>();
        Map<Cell, List<Cell>> boxes = boxes(work);
        for (Set<Cell> part : components(board.scaffolds().keySet())) {
            if (part.stream().noneMatch(c -> used.contains(c) || LastWays.nearOne(boxes, c))) away.addAll(part);
        }
        return away.isEmpty() ? List.of() : Cleanup.actions(board.template(), board.world(), away);
    }

    /** These cells by the boxes of {@link LastWays#box}, for {@link LastWays#nearOne}. */
    static Map<Cell, List<Cell>> boxes(Collection<Cell> work) {
        Map<Cell, List<Cell>> boxes = new HashMap<>();
        for (Cell w : work) boxes.computeIfAbsent(LastWays.box(w, 0, 0, 0), k -> new ArrayList<>()).add(w);
        return boxes;
    }

    static boolean near(Cell a, Cell b) {
        return Math.abs(a.x() - b.x()) <= CLEAR && Math.abs(a.y() - b.y()) <= CLEAR && Math.abs(a.z() - b.z()) <= CLEAR;
    }

    /**
     * The strays rooted in template air (a room or balcony): taking them down before the glazing and
     * furniture go in keeps those stances free. A tower rooted outside the template stays up for the
     * gable and roof details. {@code towered}: a cell an active tower of the crew holds.
     */
    List<Cell> indoorStrays(BuildBoard board, Predicate<Cell> towered) {
        WorldView world = board.world();
        if (strays == null) {
            Set<Cell> indoor = new HashSet<>();
            for (Cell c : board.scaffolds().keySet()) {
                String target = board.template().cells().get(c);
                if (target != null && States.AIR.contains(States.parse(target).name())) indoor.add(c);
            }
            Set<Cell> drop = new HashSet<>();
            Set<Cell> scaffolding = new HashSet<>();
            for (Cell c : indoor) {
                if (States.isScaffolding(world.state(c))) scaffolding.add(c);
                else drop.add(c); // a solid temporary: broken as it stands
            }
            for (Set<Cell> part : components(scaffolding)) {
                List<Cell> roots = ScaffoldGame.roots(part, p -> {
                    String below = world.state(p.offset(0, -1, 0));
                    return below != null && !States.REPLACEABLE.contains(States.parse(below).name())
                        && !States.isScaffolding(below);
                });
                boolean inside = !roots.isEmpty();
                for (Cell r : roots) inside &= indoor.contains(r);
                if (inside) drop.addAll(part);
            }
            strays = new ArrayList<>(Cleanup.actions(board.template(), world, drop));
        }
        // One down is no stray any more: a tower raised later in its cell is a detail's, not one to break again.
        strays.removeIf(c -> !board.scaffolds().containsKey(c) || States.AIR.contains(States.parse(world.state(c)).name()));
        List<Cell> standing = new ArrayList<>();
        for (Cell c : strays) if (!towered.test(c)) standing.add(c); // a live tower's cell is left to the tower
        return standing;
    }

    /** Connected groups of scaffolding (six neighbours). */
    static List<Set<Cell>> components(Set<Cell> cells) {
        List<Set<Cell>> out = new ArrayList<>();
        Set<Cell> seen = new HashSet<>();
        for (Cell start : cells) {
            if (!seen.add(start)) continue;
            Set<Cell> part = new HashSet<>(Set.of(start));
            ArrayDeque<Cell> todo = new ArrayDeque<>(List.of(start));
            while (!todo.isEmpty()) {
                Cell p = todo.poll();
                for (int[] v : new int[][] {{1, 0, 0}, {-1, 0, 0}, {0, 0, 1}, {0, 0, -1}, {0, 1, 0}, {0, -1, 0}}) {
                    Cell n = p.offset(v[0], v[1], v[2]);
                    if (cells.contains(n) && seen.add(n)) {
                        part.add(n);
                        todo.add(n);
                    }
                }
            }
            out.add(part);
        }
        return out;
    }
}
