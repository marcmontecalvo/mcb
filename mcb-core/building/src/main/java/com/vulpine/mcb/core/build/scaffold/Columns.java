package com.vulpine.mcb.core.build.scaffold;

import com.vulpine.mcb.core.build.rules.States;
import com.vulpine.mcb.core.item.BlockFacts;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldView;
import java.util.Set;

/** Where a scaffolding column starts: the first empty cell above solid ground. */
public final class Columns {
    /** How far down a column search looks for ground. */
    public static final int MAX_SCAFFOLD_DEPTH = 64;

    private Columns() {}

    /**
     * Lowest empty cell of the column up to {@code top} that rests on solid ground; null if the
     * column up to {@code top} touches a reserved (template) cell (B3). With {@code scaffolding}
     * the ground must also take scaffolding on its top face.
     */
    public static Cell columnScaffold(int x, int z, int top, WorldView world, BlockFacts facts,
                                      Set<Cell> reserved, boolean scaffolding) {
        int cur = top;
        for (int i = 0; i < MAX_SCAFFOLD_DEPTH; i++) {
            Cell at = new Cell(x, cur, z);
            String cell = world.state(at);
            if (cell == null) return null;
            if (States.isSolid(cell, facts)) {
                if (scaffolding && !States.sturdyUp(cell, facts)) return null;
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
        Cell found = level ? null
            : columnScaffold(pos.x(), pos.z(), pos.y() - 1, world, facts, reserved, scaffolding);
        if (found != null || !sideways) return found;
        for (String d : Dirs.CW) {
            int[] v = Dirs.VEC.get(d);
            found = columnScaffold(pos.x() + v[0], pos.z() + v[2], pos.y(), world, facts, reserved, scaffolding);
            if (found != null) return found;
        }
        return null;
    }
}
