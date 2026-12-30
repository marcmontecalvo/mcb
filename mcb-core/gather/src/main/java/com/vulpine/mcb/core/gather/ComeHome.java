package com.vulpine.mcb.core.gather;

import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.WalkPurpose;
import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.world.Cell;

/** A walk to the base from so far away that nobody can say what chests stand there. */
final class ComeHome extends WorkTask {
    private final Cell base;
    private final WalkRules rules;

    ComeHome(GatherOps ops, Cell base, WalkRules rules) {
        super(ops);
        this.base = base;
        this.rules = rules;
    }

    @Override void wrapUp() {
        ops.cancel();
        stopShort();
    }

    @Override void advance(long tick) {
        if (!ops.active()) {
            ops.walk(tick, Goal.near(base, 4, 4), base, rules.withPurpose(WalkPurpose.CHEST));
            return;
        }
        var result = ops.poll(tick);
        if (result == null) return;
        if (result.ok()) done();
        else failUnlessHindered(result.reason());
    }
}
