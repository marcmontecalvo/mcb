package com.vulpine.mcb.core.nav;

import com.vulpine.mcb.body.Skyline;
import com.vulpine.mcb.core.reach.BlockShapes;
import com.vulpine.mcb.core.reach.BlockTable;
import com.vulpine.mcb.core.world.WorldView;

/**
 * The live world as the walk reads it: canonical blockstates (null = not loaded), and the two
 * block tables the reach unit turns them into shapes and facts with. The planner, the motor's
 * geometry and the standing-spot search all read the same cells through one
 * {@code ReachWorld(world, shapes, blocks)} per tick, so they cannot disagree about a block.
 * mcb-body: the server level, its {@code BlockShapes} adapter, and the KnowledgeDump pack.
 */
public interface NavTerrain {
    WorldView world();

    BlockShapes shapes();

    BlockTable blocks();

    /** Water poured here is gone at once, as in the Nether. */
    default boolean waterBoils() {
        return false;
    }

    /**
     * How high the ground, a roof, a tree or a fluid reaches in this column, as {@link Skyline#top}; not known here, and
     * then nobody flies.
     */
    default int top(int x, int z) {
        return Skyline.UNKNOWN;
    }
}
