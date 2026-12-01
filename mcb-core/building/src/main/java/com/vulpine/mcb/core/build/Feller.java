package com.vulpine.mcb.core.build;

import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.build.site.Fell;
import com.vulpine.mcb.core.build.site.Tree;
import com.vulpine.mcb.core.job.StallWatch;
import com.vulpine.mcb.core.job.Task;
import com.vulpine.mcb.core.world.BlockState;

/** A worker's {@link Fell} of one tree as part of the job: the tree is its own, its breaks are the job's. */
final class Feller {
    private final Crew crew;
    private final Body body;
    private final WorkerStats stats;
    private final Tree tree;
    private final Fell fell;

    Feller(Crew crew, Body body, WorkerStats stats, Tree tree, long tick) {
        this.crew = crew;
        this.body = body;
        this.stats = stats;
        this.tree = tree;
        crew.claims().claim(Felling.key(tree), body.id(), tick);
        // not the cells of the walls: the tree stands where some of them go
        fell = new Fell(body, crew.board.world(), tree, crew.walkRules(tick).withProtected(crew.felling.kept()));
    }

    /** What the tick went on; IDLE when the tree is down or given up, and nothing was started. */
    WorkerStats.Use tick(long tick) {
        Task.Status s = fell.tick(tick);
        Fell.Ended e = fell.ended();
        if (e != null) {
            if (!e.ok()) stats.failure(e.reason());
            else if (!e.op().equals(StallWatch.WALK)) stats.broken();
        }
        if (s == Task.Status.RUNNING) {
            if (fell.op().equals(StallWatch.WALK)) return WorkerStats.Use.WALK;
            crew.board.expect(fell.target(), BlockState.AIR, body.id(), tick);
            return WorkerStats.Use.ACT;
        }
        if (s == Task.Status.FAILED) crew.felling.giveUp(tree, body.id());
        return WorkerStats.Use.IDLE;
    }

    /** The op that ended in the last tick, or null. */
    Fell.Ended ended() {
        return fell.ended();
    }

    /** Over, or stopped half way: the tree is anybody's again. */
    void end() {
        fell.cancel();
        crew.claims().release(Felling.key(tree), body.id());
    }
}
