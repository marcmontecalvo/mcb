package com.vulpine.mcb.core.creative;

import com.vulpine.mcb.core.reach.Face;
import com.vulpine.mcb.core.reach.ReachCheck;
import com.vulpine.mcb.core.reach.ReachWorld;
import com.vulpine.mcb.core.reach.Vec;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import java.util.Arrays;
import java.util.Set;

/** Whether a step on a cell can be done from where a body is, as the blocks are in one world. */
final class Hands {
    /** Beyond this from the eye to the middle of a cell no point of it is in reach. */
    static final double FAR = 5.9;
    /** A creative player reaches half a block further than others, 5 in all; a hair less, for a body that is on the move. */
    private static final double PLACES = 4.95;
    private static final String FIRE = "minecraft:fire";

    private final ReachWorld world;
    private final ReachCheck check;
    private final ReachCheck places;
    private final Fittings fittings;

    /** Far enough past the middle of a gate to be behind it. */
    private static final double BEHIND = .3;

    /** @param fittings what goes into, onto and beside the blocks, for {@code FILL} */
    Hands(ReachWorld world, Fittings fittings) {
        this.world = world;
        this.fittings = fittings;
        this.check = new ReachCheck(world);
        this.places = new ReachCheck(world, PLACES);
    }

    static double distance(Vec eye, Cell cell) {
        double dx = cell.x() + 0.5 - eye.x();
        double dy = cell.y() + 0.5 - eye.y();
        double dz = cell.z() + 0.5 - eye.z();
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    /**
     * At least how many cells a body has to fly, one axis at a time, until its eye is within {@code reach}
     * of the cell. Counting along the axes rather than straight keeps a long search from filling the open air.
     */
    static double left(Vec eye, Cell cell, double reach) {
        if (distance(eye, cell) <= reach) {
            return 0;
        }
        double[] off = {Math.abs(cell.x() + 0.5 - eye.x()), Math.abs(cell.y() + 0.5 - eye.y()),
            Math.abs(cell.z() + 0.5 - eye.z())};
        Arrays.sort(off);
        // The nearest point in reach leaves the same rest on every axis, or all of an axis shorter than that.
        double rest = reach * reach;
        double total = 0;
        for (int i = 0; i < off.length; i++) {
            double even = Math.sqrt(rest / (off.length - i));
            if (off[i] > even) {
                for (int j = i; j < off.length; j++) total += off[j] - even;
                return total;
            }
            rest -= off[i] * off[i];
        }
        return total;
    }

    /** From the middle of a stand. A block never goes where the body is. */
    boolean can(Step step, Cell cell, Cell stand) {
        Vec eye = ReachCheck.eyeAt(stand);
        return distance(eye, cell) <= FAR && !fills(step, cell, stand) && can(step, cell, eye);
    }

    boolean can(Step step, Cell cell, Vec eye) {
        return switch (step.kind()) {
            case BREAK -> check.breakFrom(eye, cell).ok();
            case USE -> Step.strikes(step, world.state(cell)) ? check.placeFrom(eye, cell, FIRE, Set.of()).ok()
                    : step.pours() && world.blocks().replaceable(world.state(cell)) ? check.placeFrom(eye, cell, step.puts(), Set.of()).ok()
                    : swings(cell, eye) && turns(step, cell, eye) && check.useFrom(eye, cell).ok();
            case FILL -> fittings.reached(world, check, places, eye, cell, step).ok();
            case PLACE -> places.placeFrom(eye, cell, step.what(), Set.of()).ok();
            default -> false;
        };
    }

    /** A shovel or a hoe does nothing to the underside of a block (ShovelItem.useOn): seen from above, no click lands there. */
    private static boolean turns(Step step, Cell cell, Vec eye) {
        return step.what() == null || !step.what().endsWith("_shovel") && !step.what().endsWith("_hoe") || eye.y() > cell.y();
    }

    /** A gate that is opened swings away from who opens it, and faces the other way then: it keeps its side only for one behind it. */
    private boolean swings(Cell cell, Vec eye) {
        BlockState gate = BlockState.parse(world.state(cell));
        if (!gate.name().endsWith("_fence_gate") || !"false".equals(gate.property("open"))) {
            return true;
        }
        Face facing = Face.of(gate.property("facing"));
        return facing == null || (cell.x() + .5 - eye.x()) * facing.dx + (cell.z() + .5 - eye.z()) * facing.dz > BEHIND;
    }

    private boolean fills(Step step, Cell cell, Cell stand) {
        if (fittings.stands(cell, step)) {
            return cell.equals(stand) || cell.equals(stand.offset(0, 1, 0)) || cell.equals(stand.offset(0, -1, 0));
        }
        if (step.kind() != Step.Kind.PLACE) {
            return false;
        }
        Cell head = stand.offset(0, 1, 0);
        Cell other = Step.other(cell, step.what()).orElse(cell);
        return cell.equals(stand) || cell.equals(head) || other.equals(stand) || other.equals(head);
    }
}
