package com.vulpine.mcb.core.build.testing;

import com.vulpine.mcb.core.build.BuildJob;
import com.vulpine.mcb.core.build.BuildOptions;
import com.vulpine.mcb.core.build.Restock;
import com.vulpine.mcb.core.build.rules.Template;
import com.vulpine.mcb.core.sim.SimBody;
import com.vulpine.mcb.core.sim.SimResult;
import com.vulpine.mcb.core.sim.SimWorld;
import com.vulpine.mcb.core.sim.Simulation;
import com.vulpine.mcb.core.world.Cell;
import java.util.Collection;
import java.util.Map;
import java.util.function.Predicate;

/**
 * A build job in the simulator, hosted as the mod hosts it: the job hears every world change, the
 * ledger knows the chests (unopened until a body looks), bodies join when the job starts.
 */
public final class SimBuild {
    public final Simulation sim;
    public final BuildRig rig;
    public final BuildJob job;

    public SimBuild(SimWorld world, Template template, BuildOptions options, Collection<Cell> chests) {
        this(world, template, options, chests, null);
    }

    /** {@code restock}: where a short builder goes for what no chest has; null for none. */
    public SimBuild(SimWorld world, Template template, BuildOptions options, Collection<Cell> chests, Restock restock) {
        this.sim = new Simulation(world);
        sim.hub().onError((job, where, error) -> {
            throw error; // a job that broke is a failed test with a stack trace, not a run that ended "cancelled"
        });
        this.rig = new BuildRig(world, sim.hub(), c -> sim.occupant(c).isPresent(), restock);
        this.job = rig.job(template, options);
        world.listen(job.changes());
        for (Cell c : chests) rig.ledger.addContainer(c);
    }

    public SimBody add(String id, Cell feet, Map<String, Integer> items) {
        return sim.addBody(id, feet, items);
    }

    /** Starts the job and joins every body added. */
    public SimBuild start() {
        sim.start(job);
        return this;
    }

    /** Runs until the job ends or {@code done} holds. */
    public SimResult run(Predicate<BuildJob> done, long maxTicks) {
        return sim.runUntil(s -> job.status().terminal() || done.test(job), maxTicks);
    }

    public SimResult run(long maxTicks) {
        return run(j -> false, maxTicks);
    }
}
