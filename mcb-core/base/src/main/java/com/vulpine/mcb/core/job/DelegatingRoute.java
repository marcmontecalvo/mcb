package com.vulpine.mcb.core.job;

import java.util.function.Supplier;

/**
 * A job's route for one body that stays the same object while the job's worker for that body comes and goes (a body the
 * guard has taken is parked and takes work again as a fresh worker). It forwards to the worker as it is now; with none,
 * the body is the job's but doing nothing it could give up: busy, with nothing to yield, let go or rejoin.
 */
public final class DelegatingRoute implements Route {
    private final Supplier<? extends Route> worker;

    public DelegatingRoute(Supplier<? extends Route> worker) {
        this.worker = worker;
    }

    @Override public Pause pause() {
        Route to = worker.get();
        return to == null ? Pause.BUSY : to.pause();
    }

    @Override public void yieldBody(StopTicket stop) {
        Route to = worker.get();
        if (to != null) to.yieldBody(stop);
    }

    @Override public void letGo(String reason) {
        Route to = worker.get();
        if (to != null) to.letGo(reason);
    }

    @Override public void rejoin(StopTicket last) {
        Route to = worker.get();
        if (to != null) to.rejoin(last);
    }

    @Override public void end(String reason) {
        Route to = worker.get();
        if (to != null) to.end(reason);
    }

    @Override public boolean declaresBreaks() {
        Route to = worker.get();
        return to == null || to.declaresBreaks();
    }

    @Override public boolean guarded() {
        Route to = worker.get();
        return to == null || to.guarded();
    }
}
