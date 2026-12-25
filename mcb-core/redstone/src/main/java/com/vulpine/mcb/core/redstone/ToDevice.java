package com.vulpine.mcb.core.redstone;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.creative.FlyThenUse;
import com.vulpine.mcb.core.job.Task;
import com.vulpine.mcb.core.job.WalkThenAct;
import com.vulpine.mcb.core.reach.ReachWorld;
import com.vulpine.mcb.core.world.Cell;
import java.util.function.Function;
import java.util.function.Supplier;

/** A body goes to where it gets at one block of a device, out of the way of what moves there, and does something to it: a creative one flies. */
final class ToDevice implements Task {
    private final Task way;
    private Action act;

    /** @param blocks the world as a flying body reads it; null when everybody walks */
    ToDevice(Body body, Cell cell, Standing device, Supplier<ReachWorld> blocks, Function<Body, Action> act) {
        Function<Body, Action> then = b -> this.act = act.apply(b);
        way = blocks != null && body.creative() ? new FlyThenUse(body, cell, blocks, then).clearOf(device.clear())
            : new WalkThenAct(body, Goal.reachToUse(cell, device.clear()), device.rules(), then);
    }

    /** What it did there; null before that. */
    Action act() {
        return act;
    }

    @Override public Status tick(long tick) { return way.tick(tick); }
    @Override public String reason() { return way.reason(); }
    @Override public void cancel() { way.cancel(); }
}
