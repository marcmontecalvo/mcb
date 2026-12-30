package com.vulpine.mcb.core.redstone.purpose;

import com.vulpine.mcb.core.world.DropView;
import com.vulpine.mcb.core.world.EntityView;
import com.vulpine.mcb.core.world.WorldView;
import java.util.function.LongSupplier;

/**
 * What somebody who tries a machine sees: the blocks, what lies about, and who walks or rides there.
 *
 * @param clock the ticks of the world's days; a day has 24,000 of them and begins in the morning
 */
public record Scene(WorldView world, DropView drops, EntityView entities, LongSupplier clock) {
    private static final int DAY = 24_000, EVENING = 9_000;

    /** Where it is always morning. */
    public Scene(WorldView world, DropView drops, EntityView entities) {
        this(world, drops, entities, () -> 0);
    }

    /** There is enough of the day left for bees to find their hive before it gets dark. */
    boolean day() {
        return Math.floorMod(clock.getAsLong(), DAY) < EVENING;
    }
}
