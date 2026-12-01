package com.vulpine.mcb.core.gather;

import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.job.Task;
import com.vulpine.mcb.core.world.Cell;

/** Adapts the building unit's felling task. Return null when this log has no tree to fell. */
@FunctionalInterface
public interface TreeFelling {
    /** Until the building task is wired, individual logs are acquired by the ordinary mining task. */
    TreeFelling SINGLE_LOG = (body, log) -> null;

    Task task(Body body, Cell log);
}
