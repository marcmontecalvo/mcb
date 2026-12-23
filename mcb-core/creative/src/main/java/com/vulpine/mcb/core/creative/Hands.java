package com.vulpine.mcb.core.creative;

import com.vulpine.mcb.core.reach.ReachCheck;
import com.vulpine.mcb.core.reach.ReachWorld;
import com.vulpine.mcb.core.reach.Vec;
import com.vulpine.mcb.core.world.Cell;
import java.util.Set;

/** Whether a step on a cell can be done from where a body is, as the blocks are in one world. */
final class Hands {
    /** Beyond this from the eye to the middle of a cell no point of it is in reach. */
    static final double FAR = 5.4;

    private final ReachCheck check;

    Hands(ReachWorld world) {
        this.check = new ReachCheck(world);
    }

    static double distance(Vec eye, Cell cell) {
        double dx = cell.x() + 0.5 - eye.x();
        double dy = cell.y() + 0.5 - eye.y();
        double dz = cell.z() + 0.5 - eye.z();
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    /** From the middle of a stand. A block never goes where the body is. */
    boolean can(Step step, Cell cell, Cell stand) {
        Vec eye = ReachCheck.eyeAt(stand);
        return distance(eye, cell) <= FAR && !fills(step, cell, stand) && can(step, cell, eye);
    }

    boolean can(Step step, Cell cell, Vec eye) {
        return switch (step.kind()) {
            case BREAK -> check.breakFrom(eye, cell).ok();
            case USE -> check.useFrom(eye, cell).ok();
            case PLACE -> check.placeFrom(eye, cell, step.what(), Set.of()).ok();
            default -> false;
        };
    }

    private static boolean fills(Step step, Cell cell, Cell stand) {
        if (step.kind() != Step.Kind.PLACE) {
            return false;
        }
        Cell head = stand.offset(0, 1, 0);
        Cell other = Step.other(cell, step.what()).orElse(cell);
        return cell.equals(stand) || cell.equals(head) || other.equals(stand) || other.equals(head);
    }
}
