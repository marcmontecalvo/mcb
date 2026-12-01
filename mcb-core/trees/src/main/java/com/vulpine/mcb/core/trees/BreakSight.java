package com.vulpine.mcb.core.trees;

import com.vulpine.mcb.core.body.Pose;
import com.vulpine.mcb.core.world.Cell;

/**
 * The body's own verdict on a break, asked before anything is sent to it: from this pose, is the cell within
 * reach with a point of it in sight? It is the rule the body applies when it is told to break (reach's
 * {@code ReachCheck.breakFrom} from the real eye), so a block it says yes to is not refused for reach or sight.
 * The host builds it from its reach unit; trees does not depend on that unit.
 */
@FunctionalInterface
public interface BreakSight {
    /** True when a body at {@code from} can break {@code cell} now. A cell nobody has loaded is not seen. */
    boolean breaks(Pose from, Cell cell);
}
