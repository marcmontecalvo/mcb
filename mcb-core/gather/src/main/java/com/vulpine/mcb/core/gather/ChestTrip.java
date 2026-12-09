package com.vulpine.mcb.core.gather;

import com.vulpine.mcb.core.supply.Fetch;
import java.util.Map;
import java.util.Set;

/**
 * A body takes from its crew's chests what its plan would otherwise gather or make. The fetch crafts nothing:
 * the job crafts by its own plan, which is made again once the body holds what the chests gave.
 */
final class ChestTrip extends WorkTask {
    private final Fetch fetch;

    ChestTrip(GatherOps ops, Fetch fetch) {
        super(ops);
        this.fetch = fetch.withoutCrafting();
    }

    @Override boolean walking() { return fetch.walking(); }

    /** Re-sized on every plan, so a reassigned share starts a fresh fetch for the new load instead of walking for the old. */
    @Override boolean serves(Set<String> sought) { return false; }

    @Override void wrapUp() {
        fetch.wrapUp();
        if (fetch.wrappedUp()) stopShort();
    }

    @Override void advance(long tick) {
        switch (fetch.tick(tick)) {
            case DONE -> {
                if (fetch.wrappedUp()) stopShort();
                else done();
            }
            case FAILED -> fail(fetch.reason());
            case RUNNING -> { }
        }
    }

    /** What the trip brought, so far or in the end. */
    Map<String, Integer> got() { return fetch.result().got(); }

    @Override public void cancel() {
        fetch.cancel();
        super.cancel();
    }
}
