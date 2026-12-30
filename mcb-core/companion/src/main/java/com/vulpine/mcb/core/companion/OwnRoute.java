package com.vulpine.mcb.core.companion;

import com.vulpine.mcb.core.job.Job;
import com.vulpine.mcb.core.job.Pause;
import com.vulpine.mcb.core.job.Route;
import com.vulpine.mcb.core.job.StopTicket;

/** A body's route while its job drives it itself: always busy, and the job is told when a stop has it. As the hub does for a job without routes. */
record OwnRoute(Job job, String bodyId) implements Route {
    @Override public Pause pause() { return Pause.BUSY; }
    @Override public void yieldBody(StopTicket stop) { job.suspend(bodyId, stop.request().kind()); }
    @Override public void letGo(String reason) { }
    @Override public void rejoin(StopTicket last) { job.resume(bodyId); }
    @Override public void end(String reason) { }
    @Override public boolean guarded() { return job.guarded(bodyId); }
}
