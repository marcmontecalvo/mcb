package com.vulpine.mcb.core.build.scaffold;

import com.vulpine.mcb.core.build.rules.States;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldView;

/** Can the body still leave a spot once a block goes in beside it? */
public final class Exits {
    /** The longest drop that is a way off a spot (no damage). */
    public static final int EXIT_DROP = 3;
    private static final int[][] SIDES = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};

    private Exits() {}

    /** Open to walk through: unknown counts as open, and {@code filled} is the cell about to hold a block. */
    private static boolean open(WorldView world, Cell p, Cell filled) {
        if (p.equals(filled)) return false;
        String s = world.state(p);
        return s == null || States.REPLACEABLE.contains(States.parse(s).name());
    }

    /**
     * The body standing at {@code stance} can still leave it with {@code filled} (may be null) solid:
     * a walk to a side cell with ground at most EXIT_DROP below, or a one-block step up, or a climb
     * down the scaffolding it stands on. Unknown cells count as open.
     */
    public static boolean hasExit(WorldView world, Cell stance, Cell filled) {
        int x = stance.x(), y = stance.y(), z = stance.z();
        if (States.isScaffolding(world.state(new Cell(x, y - 1, z)))) return true;
        boolean head = open(world, new Cell(x, y + 2, z), filled);
        for (int[] d : SIDES) {
            int nx = x + d[0], nz = z + d[1];
            boolean feet = open(world, new Cell(nx, y, nz), filled);
            if (feet && open(world, new Cell(nx, y + 1, nz), filled)) {
                for (int drop = 1; drop <= EXIT_DROP + 1; drop++) {
                    Cell below = new Cell(nx, y - drop, nz);
                    // Ground (or the filled cell itself) within the drop: a walk off. Water also breaks a fall.
                    if (!open(world, below, null) || below.equals(filled)) return true;
                    String g = world.state(below);
                    if (g != null && States.FLUIDS.contains(States.parse(g).name())) return true;
                }
            } else if (!feet && head && open(world, new Cell(nx, y + 1, nz), filled)
                && open(world, new Cell(nx, y + 2, nz), filled)) {
                return true; // a one-block step up
            }
        }
        return false;
    }

    /** Placing {@code pos} would take the last way off {@code stance} (a spot already shut in is not made worse by it). */
    public static boolean traps(WorldView world, Cell stance, Cell pos) {
        return hasExit(world, stance, null) && !hasExit(world, stance, pos);
    }
}
