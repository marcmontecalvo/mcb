package com.vulpine.mcb.core.consume;

import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.job.Task;

/** A place food may come from: a chest, a teammate. */
@FunctionalInterface
public interface FoodSource {
    /** A task that brings food into the body's pack, or null when this source knows of none. */
    Task bring(Body body, long tick);
}
