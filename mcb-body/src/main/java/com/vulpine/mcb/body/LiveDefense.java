package com.vulpine.mcb.body;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.ActionHandle;
import com.vulpine.mcb.core.body.FightOrder;
import com.vulpine.mcb.core.nav.Defense;

/**
 * nav's {@link Defense} over one live body: a walk a hostile closes in on fights through the body's own {@code fight}
 * op (the very code {@link LiveBody#fight} and an admin request run). The fight takes over whatever the body was doing
 * for the walk, a meal included, the way a player drops the bread to swing.
 */
final class LiveDefense implements Defense {
    private final BodyRuntime runtime;

    LiveDefense(BodyRuntime runtime) {
        this.runtime = runtime;
    }

    @Override
    public Action fight(FightOrder order) {
        runtime.walkStop("threat_reflex");
        var handle = new ActionHandle();
        runtime.jobOp("fight", OpRequest.fight(order), handle);
        return handle;
    }

    /** Stops the running action (the fight): its reply reads cancelled:reason. */
    @Override
    public void stop(String reason) {
        runtime.walkStop(reason);
    }
}
