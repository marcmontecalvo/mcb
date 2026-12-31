package com.vulpine.mcb.core.build.rules;

import com.vulpine.mcb.core.item.BlockFacts;
import com.vulpine.mcb.core.reach.ClickRules;
import com.vulpine.mcb.core.tend.Tend;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldView;

/** Can this state be placed here right now, and if not, why not (build_plan._gate). */
public final class Gate {
    /** North, south, west, east, up, down: only the set matters, the last entry is the cell below. */
    private static final int[][] AROUND = {{0, 0, -1}, {0, 0, 1}, {-1, 0, 0}, {1, 0, 0}, {0, 1, 0}, {0, -1, 0}};

    private Gate() {}

    /** Null when {@code state} is placeable at {@code pos} now, else the reason. */
    public static GateReason check(Cell pos, String state, WorldView world, BlockFacts facts) {
        return check(pos, state, world, facts, false);
    }

    /** The same; with {@code wetBelow} the build wants the fluid under the cell, so that is no hole to fill first. */
    public static GateReason check(Cell pos, String state, WorldView world, BlockFacts facts, boolean wetBelow) {
        String[] around = new String[AROUND.length];
        for (int i = 0; i < AROUND.length; i++) {
            around[i] = world.state(pos.offset(AROUND[i][0], AROUND[i][1], AROUND[i][2]));
            if (around[i] == null) return GateReason.UNKNOWN;
        }
        boolean touchesSolid = false;
        for (String s : around) touchesSolid |= holds(state, s, facts);
        touchesSolid |= ClickRules.isDust(around[5]);
        if (!touchesSolid) return GateReason.FLOATING;

        BlockState target = States.parse(state);
        String ident = target.name();
        Cell below = pos.offset(0, -1, 0);
        String belowState = around[5];
        if (!wetBelow && !States.FLUIDS.contains(ident) && States.FLUIDS.contains(States.parse(belowState).name())) {
            return GateReason.UNFILLED; // over water: fill the column with dirt first, never float
        }
        if (facts.of(ident).gravity() && !States.isSolid(belowState, facts)) return GateReason.BELOW;

        String axis = target.property("axis");
        if ("z".equals(axis) && !solidAt(world, facts, pos, 0, 0, -1, 0, 0, 1)) return GateReason.FLOATING;
        if ("x".equals(axis) && !solidAt(world, facts, pos, 1, 0, 0, -1, 0, 0)) return GateReason.FLOATING;
        if ("y".equals(axis) && !solidAt(world, facts, pos, 0, -1, 0, 0, 1, 0)) return GateReason.FLOATING;

        String kind = States.supportKind(target, facts);
        Cell sup = kind == null ? null : States.supportCell(kind, target, pos);
        if (sup != null && !holds(state, world.state(sup), facts)) {
            return sup.equals(below) ? GateReason.BELOW : GateReason.SUPPORT;
        }
        return null;
    }

    /** Something to click and to stand on: a solid block, or the piece of the same plant that this one goes on from. */
    private static boolean holds(String state, String there, BlockFacts facts) {
        return clicked(there, facts) || there != null && Tend.column(state, there);
    }

    private static boolean solidAt(WorldView world, BlockFacts facts, Cell pos, int ax, int ay, int az, int bx, int by, int bz) {
        return clicked(world.state(pos.offset(ax, ay, az)), facts) || clicked(world.state(pos.offset(bx, by, bz)), facts);
    }

    /** A grindstone hangs on something itself, and yet it is as good to place against as any block. */
    private static boolean clicked(String there, BlockFacts facts) {
        return States.isSolid(there, facts) || there != null && States.parse(there).name().equals("minecraft:grindstone");
    }
}
