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
import com.vulpine.mcb.core.world.WorldChanges;
import com.vulpine.mcb.core.world.WorldView;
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
    /** What the world tells the job, for a test that takes the job away again. */
    public final WorldChanges changes;

    public SimBuild(SimWorld world, Template template, BuildOptions options, Collection<Cell> chests) {
        this(world, template, options, chests, BuildRig.NOWHERE);
    }

    /** {@code restock}: where a short builder goes for what no chest has. */
    public SimBuild(SimWorld world, Template template, BuildOptions options, Collection<Cell> chests, Restock restock) {
        this(world, -1, template, options, chests, restock, false);
    }

    /** As ordered with "the materials are in the chests here": the crew may look round for more than {@code chests}. */
    public static SimBuild chestsHere(SimWorld world, Template template, BuildOptions options, Collection<Cell> chests, Restock restock) {
        return new SimBuild(world, -1, template, options, chests, restock, true);
    }

    /**
     * A job that sees the world as the server loads it for players: only the chunks within {@code chunks} of a body's
     * own (as {@code LiveWorld} reads null for an unloaded chunk). The bodies themselves move in the whole world.
     */
    public static SimBuild sighted(SimWorld world, int chunks, Template template, BuildOptions options, Collection<Cell> chests) {
        return new SimBuild(world, chunks, template, options, chests, BuildRig.NOWHERE, false);
    }

    private SimBuild(SimWorld world, int chunks, Template template, BuildOptions options, Collection<Cell> chests, Restock restock, boolean here) {
        this.sim = new Simulation(world);
        sim.hub().onError((job, where, error) -> {
            throw error; // a job that broke is a failed test with a stack trace, not a run that ended "cancelled"
        });
        WorldView view = chunks < 0 ? world : c -> seen(c, chunks) ? world.state(c) : null;
        this.rig = new BuildRig(view, sim.hub(), (c, except) -> sim.occupant(c).filter(id -> !id.equals(except)).isPresent(), restock);
        this.job = rig.job(template, options, here ? rig.ctx.withChests(world::containersNear) : rig.ctx);
        this.changes = job.changes();
        world.listen(changes);
        for (Cell c : chests) rig.ledger.addContainer(c);
    }

    private boolean seen(Cell c, int chunks) {
        for (SimBody b : sim.bodies()) {
            Cell f = b.feet();
            if (Math.abs((f.x() >> 4) - (c.x() >> 4)) <= chunks && Math.abs((f.z() >> 4) - (c.z() >> 4)) <= chunks) return true;
        }
        return false;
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
