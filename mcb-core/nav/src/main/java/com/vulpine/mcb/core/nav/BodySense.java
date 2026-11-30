package com.vulpine.mcb.core.nav;

import com.vulpine.mcb.core.body.Inventory;
import com.vulpine.mcb.core.body.Pose;

/** The body as the navigator reads it each tick (mcb-body: the live player; tests: a fake). */
public interface BodySense {
    Pose pose();

    Condition condition();

    /** Main inventory and hotbar (36 slots): what edits may spend. */
    Inventory inventory();
}
