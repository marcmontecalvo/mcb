package com.vulpine.mcb.core.gather;

import com.vulpine.mcb.core.job.Task;

/** A body fetches food it was not near: from the crew's chests or a teammate who carries some, as a player would. */
final class FoodTrip extends WorkTask {
    private final Task trip;

    FoodTrip(GatherOps ops, Task trip) {
        super(ops);
        this.trip = trip;
    }

    @Override void advance(long tick) {
        switch (trip.tick(tick)) {
            case DONE -> done();
            case FAILED -> fail(trip.reason());
            case RUNNING -> { }
        }
    }

    @Override public void cancel() {
        trip.cancel();
        super.cancel();
    }

    /** The trip learns why (a hand-off's giver is told the receiver was preempted, not that it failed). */
    @Override public void cancel(String why) {
        trip.cancel(why);
        super.cancel();
    }
}
