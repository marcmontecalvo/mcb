package com.vulpine.mcb.core.build.scaffold;

import com.vulpine.mcb.core.build.rules.States;
import com.vulpine.mcb.core.item.BlockFacts;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldView;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** Where a scaffolding column starts: the first empty cell above solid ground. */
public final class Columns {
    /** How far down a column search looks for ground. */
    public static final int MAX_SCAFFOLD_DEPTH = 64;

    /** {@link #scaffoldPos} over one world, facts and reserved cells. */
    public interface Search {
        Cell scaffoldPos(Cell pos, boolean sideways, boolean level, boolean scaffolding);

        /** {@link Columns#bridge}; null where nobody looks for one. */
        default Cell bridge(Cell pos) {
            return null;
        }

        /**
         * Where one plain block would do for a block that stands up, instead of a column: in the gap over it, close under a ceiling, or in the one
         * under it, against a wall. Null when neither is so, or where nobody looks for one.
         */
        default Cell beside(Cell pos) {
            return null;
        }
    }

    /** {@link #columnScaffold}, of one kind. */
    interface Foot {
        Cell of(int x, int z, int top);
    }

    private Columns() {}

    /**
     * Lowest empty cell of the column up to {@code top} that rests on solid ground; null if the
     * column up to {@code top} touches a reserved (template) cell (B3). With {@code scaffolding}
     * the ground must also take scaffolding on its top face.
     */
    public static Cell columnScaffold(int x, int z, int top, WorldView world, BlockFacts facts,
                                      Set<Cell> reserved, boolean scaffolding) {
        return columnScaffold(x, z, top, world, facts, reserved, scaffolding, MAX_SCAFFOLD_DEPTH);
    }

    static Cell columnScaffold(int x, int z, int top, WorldView world, BlockFacts facts, Set<Cell> reserved, boolean scaffolding, int depth) {
        int cur = top;
        for (int i = 0; i < depth; i++) {
            Cell at = new Cell(x, cur, z);
            String cell = world.state(at);
            if (cell == null) return null;
            if (States.isSolid(cell, facts)) {
                if (scaffolding && !States.sturdyUp(cell, facts)) return null;
                if (scaffolding && cell.contains("shulker_box[facing=up")) return null; // it would not open any more
                return cur == top ? null : new Cell(x, cur + 1, z);
            }
            // whatever is further down, the column would pass through this one: over a tower that is a step, not a way down
            if (reserved.contains(at)) return null;
            cur--;
        }
        return null;
    }

    /**
     * Scaffold cell for {@code pos}: its own column, or (sideways, for a floating cell) a
     * horizontal neighbour's column, never inside {@code reserved} template cells. {@code level}:
     * only a neighbour's column, built up to pos's own height. Null if none.
     */
    public static Cell scaffoldPos(Cell pos, WorldView world, BlockFacts facts, Set<Cell> reserved,
                                   boolean sideways, boolean level, boolean scaffolding) {
        return scaffoldPos(pos, sideways, level, (x, z, top) -> columnScaffold(x, z, top, world, facts, reserved, scaffolding));
    }

    /** So many blocks scaffolding holds out sideways from a column that stands. */
    private static final int OUT = ScaffoldGame.UNSTABLE - 1;

    /**
     * The next cell of scaffolding on the way to the one under {@code pos}, where none can stand below it (a half slab, a ladder): up a
     * column a few blocks beside it and from its top out sideways, the way that takes the fewest more; null if there is none.
     */
    static Cell bridge(Cell pos, WorldView world, BlockFacts facts, Set<Cell> reserved, Foot foot) {
        Cell under = pos.offset(0, -1, 0), best = null;
        if (!open(under, world, reserved)) return null;
        int least = Integer.MAX_VALUE;
        for (int[] v : Dirs.FLAT) {
            for (int k = 1; k <= OUT; k++) {
                Cell c = under.offset(v[0] * k, 0, v[2] * k);
                if (States.isScaffolding(world.state(c))) {
                    if (k < least && Towers.scaffoldDistance(c, world, facts) + k <= OUT) {
                        least = k;
                        best = under.offset(v[0] * (k - 1), 0, v[2] * (k - 1));
                    }
                    break;
                }
                if (!open(c, world, reserved)) break;
                Cell low = foot.of(c.x(), c.z(), c.y());
                if (low != null && c.y() - low.y() + 1 + k < least) {
                    least = c.y() - low.y() + 1 + k;
                    best = low;
                }
            }
        }
        return best;
    }

    /** All the scaffolding to put up, in order, for a block of it in {@code c}, which may itself be a cell of the drawing; empty if there is no way. */
    public static List<Cell> path(Cell c, WorldView world, BlockFacts facts, Set<Cell> reserved) {
        List<Cell> out = new ArrayList<>();
        WorldView with = n -> out.contains(n) ? "minecraft:scaffolding[bottom=false,distance=0,waterlogged=false]" : world.state(n);
        Set<Cell> closed = reserved.contains(c) ? com.vulpine.mcb.core.world.FixedCells.copyOf(reserved).but(Set.of(c), Set.of()) : reserved;
        while (out.size() < Towers.MAX_TOWER) {
            Cell next = bridge(c.offset(0, 1, 0), with, facts, closed, (x, z, top) -> columnScaffold(x, z, top, with, facts, closed, true));
            if (next == null || out.contains(next)) return List.of();
            out.add(next);
            if (next.equals(c)) return out;
        }
        return List.of();
    }

    private static boolean open(Cell c, WorldView world, Set<Cell> reserved) {
        String state = world.state(c);
        return state != null && !reserved.contains(c) && States.AIR.contains(States.parse(state).name());
    }

    static Cell scaffoldPos(Cell pos, boolean sideways, boolean level, Foot foot) {
        Cell found = level ? null : foot.of(pos.x(), pos.z(), pos.y() - 1);
        if (found != null || !sideways) return found;
        for (String d : Dirs.CW) {
            int[] v = Dirs.VEC.get(d);
            found = foot.of(pos.x() + v[0], pos.z() + v[2], pos.y());
            if (found != null) return found;
        }
        return null;
    }
}
