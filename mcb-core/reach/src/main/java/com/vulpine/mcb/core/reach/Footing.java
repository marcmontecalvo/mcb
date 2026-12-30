package com.vulpine.mcb.core.reach;

import com.vulpine.mcb.core.body.Pose;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.List;

/**
 * What a body stands on. A player digs a block away under their own feet when they land close below, and never over a
 * deep hole or lava: there they stand beside it.
 */
public final class Footing {
    /** A fall of so many blocks costs no health. */
    public static final int SAFE_DROP = 3;
    private static final double HALF_WIDTH = 0.3, EPSILON = 1e-3;

    private Footing() {}

    /** Whether the body falls further than {@link #SAFE_DROP}, or into lava, once {@code block} is gone. */
    public static boolean needs(ReachWorld world, Pose body, Cell block) {
        int floor = (int) Math.floor(body.y() - EPSILON);
        if (world.isFlying() || block.y() != floor) return false;
        List<Cell> under = under(body, floor);
        if (!under.contains(block) || wet(world, body.cell())) return false;
        if (under.stream().anyMatch(c -> !c.equals(block) && holds(world, c))) return false;
        for (int down = 1; down <= SAFE_DROP; down++) {
            int y = floor - down;
            List<Cell> landing = under(body, y);
            if (landing.stream().anyMatch(c -> lava(world, c))) return true;
            if (landing.stream().anyMatch(c -> holds(world, c) || wet(world, c))) return false;
        }
        return true;
    }

    /** The cells of one layer that the body's box is over. */
    private static List<Cell> under(Pose body, int y) {
        var out = new ArrayList<Cell>(4);
        for (int x = (int) Math.floor(body.x() - HALF_WIDTH + EPSILON); x <= (int) Math.floor(body.x() + HALF_WIDTH - EPSILON); x++) {
            for (int z = (int) Math.floor(body.z() - HALF_WIDTH + EPSILON); z <= (int) Math.floor(body.z() + HALF_WIDTH - EPSILON); z++) {
                out.add(new Cell(x, y, z));
            }
        }
        return out;
    }

    private static boolean holds(ReachWorld world, Cell c) { return !world.collision(c).isEmpty(); }

    private static boolean wet(ReachWorld world, Cell c) {
        var fluid = fluid(world, c);
        return fluid == BlockTable.Fluid.WATER || fluid == BlockTable.Fluid.FLOWING_WATER;
    }

    private static boolean lava(ReachWorld world, Cell c) {
        var fluid = fluid(world, c);
        return fluid == BlockTable.Fluid.LAVA || fluid == BlockTable.Fluid.FLOWING_LAVA;
    }

    private static BlockTable.Fluid fluid(ReachWorld world, Cell c) {
        String state = world.state(c);
        return state == null ? BlockTable.Fluid.NONE : world.blocks().fluid(state);
    }
}
