package com.vulpine.mcb.core.job;

import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.DropView;
import com.vulpine.mcb.core.world.EntityView;
import com.vulpine.mcb.core.world.WorldChanges;
import com.vulpine.mcb.core.world.WorldScan;
import com.vulpine.mcb.core.world.WorldView;

/** What the hub gives a job besides its bodies, for as long as the job runs. */
public interface JobContext {
    /** The id of the dimension the job works in; what it asks {@link JobHub#ownedByOther} with. */
    String dimension();

    /** The live world the job works in. */
    WorldView world();

    /** Everything alive in that world, our bodies included. */
    EntityView entities();

    /** What lies on its ground. */
    DropView drops();

    /** Where its blocks of a kind are. */
    WorldScan scan();

    /** Reports every block change in {@code box} until the job ends; the hub closes it. */
    void watch(Box box, WorldChanges changes);

    /** Keeps the chunks of {@code box} loaded until the job ends: a site can be wider than its bodies see. They load over the next ticks. */
    default void hold(Box box) { }

    /** The hub running the job: its events, membership and claims. */
    JobHub hub();
}
