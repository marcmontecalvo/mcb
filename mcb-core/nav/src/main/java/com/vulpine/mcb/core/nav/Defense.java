package com.vulpine.mcb.core.nav;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.FightOrder;

/**
 * What a walk may do about a hostile that closes in: fight it through the body's own {@code fight} action (polled
 * until it settles), and break that fight off when the walk ends first.
 */
public interface Defense {
    Action fight(FightOrder order);

    /** Stops the fight this port started, if it still runs; its action settles failed. */
    void stop(String reason);
}
