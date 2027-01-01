package com.vulpine.mcb.core.build.rules;

import com.vulpine.mcb.core.item.BlockFacts;
import com.vulpine.mcb.core.reach.ClickRules;
import com.vulpine.mcb.core.tend.Tend;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldView;
import java.util.Arrays;
import java.util.Set;

/** Can this state be placed here right now, and if not, why not (build_plan._gate). */
public final class Gate {
    /** North, south, west, east, up, down: only the set matters, the last entry is the cell below. */
    private static final int[][] AROUND = {{0, 0, -1}, {0, 0, 1}, {-1, 0, 0}, {1, 0, 0}, {0, 1, 0}, {0, -1, 0}};

    private static final Set<String> CLICKED = Set.of("minecraft:grindstone", "minecraft:lever");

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
        // a carpet lies on anything that is there, thin as it is
        if (States.parse(state).name().endsWith("_carpet") && ClickRules.ghostHolds(around[5])) return null;
        boolean touchesSolid = false;
        for (String s : around) touchesSolid |= holds(state, s, facts);
        touchesSolid |= ClickRules.isDust(around[5]);
        if (!touchesSolid) return GateReason.FLOATING;

        if (States.livesInWater(state) && Arrays.stream(around).noneMatch(s -> s.startsWith("minecraft:water[") || States.isWaterlogged(s))) return GateReason.SUPPORT;

        BlockState target = States.parse(state);
        String ident = target.name();
        Cell below = pos.offset(0, -1, 0);
        String belowState = around[5];
        // a block with water in it goes into its own water, and what is below ran down from there
        boolean itsOwn = States.isWaterlogged(state) && States.FLUIDS.contains(States.parse(String.valueOf(world.state(pos))).name());
        if (!wetBelow && !itsOwn && !States.FLUIDS.contains(ident) && States.FLUIDS.contains(States.parse(belowState).name())) {
            return GateReason.UNFILLED; // over water: fill the column with dirt first, never float
        }
        if (facts.of(ident).gravity() && !States.isSolid(belowState, facts) && !bears(belowState)) return GateReason.BELOW;

        String axis = target.property("axis");
        if ("z".equals(axis) && !solidAt(world, facts, pos, 0, 0, -1, 0, 0, 1)) return GateReason.FLOATING;
        if ("x".equals(axis) && !solidAt(world, facts, pos, 1, 0, 0, -1, 0, 0)) return GateReason.FLOATING;
        if ("y".equals(axis) && !solidAt(world, facts, pos, 0, -1, 0, 0, 1, 0)) return GateReason.FLOATING;

        String kind = States.supportKind(target, facts);
        if (kind != null && washesAway(state, target, facts) && States.FLUIDS.contains(States.parse(String.valueOf(world.state(pos))).name())) return GateReason.FLOODED;
        Cell sup = kind == null ? null : States.supportCell(kind, target, pos);
        if (sup != null && !holds(state, world.state(sup), facts)) {
            return sup.equals(below) ? GateReason.BELOW : GateReason.SUPPORT;
        }
        return null;
    }

    /** Thin as it is, sand stays on it: it falls through nothing but what a placed block replaces. */
    private static boolean bears(String below) {
        return ClickRules.isDust(below) || States.parse(below).name().endsWith("rail");
    }

    /** What only stands on or hangs at something and keeps no water out: dust, a repeater, a torch. Doors and ladders and what can be waterlogged stay. */
    private static boolean washesAway(String state, BlockState target, BlockFacts facts) {
        return target.property("waterlogged") == null && !States.isWet(state) && !States.isSolid(state, facts) && !target.name().endsWith("_door");
    }

    /** Something to click and to stand on: a solid block, or the piece of the same plant that this one goes on from. */
    private static boolean holds(String state, String there, BlockFacts facts) {
        return clicked(there, facts) || there != null && Tend.column(state, there);
    }

    private static boolean solidAt(WorldView world, BlockFacts facts, Cell pos, int ax, int ay, int az, int bx, int by, int bz) {
        return clicked(world.state(pos.offset(ax, ay, az)), facts) || clicked(world.state(pos.offset(bx, by, bz)), facts);
    }

    /** A grindstone and a lever hang on something themselves, and yet they are as good to place against as any block. */
    private static boolean clicked(String there, BlockFacts facts) {
        return States.isSolid(there, facts) || there != null && CLICKED.contains(States.parse(there).name());
    }
}
