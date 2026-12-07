package com.vulpine.mcb.core.sim;

import com.vulpine.mcb.core.reach.Vec;
import com.vulpine.mcb.core.sim.physics.Aabb;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.Entity;
import java.util.Map;

/** A living thing of the simulation a body can fight: an animal or a hostile mob. */
abstract class SimCreature {
    public abstract String id();

    public abstract String type();

    public abstract double health();

    /** The cell its feet are in. */
    public abstract Cell feet();

    abstract void tick(Simulation sim, long tick);

    abstract Aabb box();

    /** Where a line of sight to it ends. */
    abstract Vec eye();

    abstract Vec at();

    abstract Entity entity();

    /** A blow; true when it died of it. */
    abstract boolean hit(double damage);

    /** What it leaves when a player kills it. */
    abstract Map<String, Integer> killed();
}
