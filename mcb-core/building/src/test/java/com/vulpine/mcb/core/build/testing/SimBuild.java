package com.vulpine.mcb.core.build.testing;

import com.vulpine.mcb.core.build.BuildJob;
import com.vulpine.mcb.core.build.BuildOptions;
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
    private final ScaffoldPhysics physics;
    private final java.util.List<FaceBody> members = new java.util.ArrayList<>();

    public SimBuild(SimWorld world, Template template, BuildOptions options, Collection<Cell> chests) {
        this.sim = new Simulation(world);
        this.rig = new BuildRig(world, sim.hub(), sim.rules(), c -> sim.occupant(c).isPresent());
        this.job = rig.job(template, options);
        world.listen(job.changes());
        this.physics = new ScaffoldPhysics(world, Facts.vanilla(), sim);
        world.listen(physics);
        for (Cell c : chests) rig.ledger.addContainer(c);
    }

    public SimBody add(String id, Cell feet, Map<String, Integer> items) {
        SimBody b = sim.addBody(id, feet, items);
        members.add(new FaceBody(b, sim, rig.reach));
        return b;
    }

    /** Starts the job and joins every body added, as bodies that also place against scaffolding. */
    public SimBuild start() {
        sim.start(job, java.util.List.of());
        for (FaceBody b : members) sim.hub().join(job.id(), b);
        return this;
    }

    /** Runs until the job ends or {@code done} holds. */
    public SimResult run(Predicate<BuildJob> done, long maxTicks) {
        return sim.runUntil(s -> {
            physics.drop();
            return job.status().terminal() || done.test(job);
        }, maxTicks);
    }

    public SimResult run(long maxTicks) {
        return run(j -> false, maxTicks);
    }
}
