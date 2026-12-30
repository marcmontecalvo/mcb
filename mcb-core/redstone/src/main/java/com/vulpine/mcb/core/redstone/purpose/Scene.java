package com.vulpine.mcb.core.redstone.purpose;

import com.vulpine.mcb.core.world.DropView;
import com.vulpine.mcb.core.world.EntityView;
import com.vulpine.mcb.core.world.WorldView;
import java.util.function.BooleanSupplier;
import java.util.function.LongSupplier;

/**
 * What somebody who tries a machine sees: the blocks, what lies about, and who walks or rides there.
 *
 * @param clock the ticks of the world's days; a day has 24,000 of them and begins in the morning
 * @param rain  whether it rains
 */
public record Scene(WorldView world, DropView drops, EntityView entities, LongSupplier clock, BooleanSupplier rain) {
    private static final int DAY = 24_000, EVENING = 9_000;

    /** Where it is always a fine morning. */
    public Scene(WorldView world, DropView drops, EntityView entities) {
        this(world, drops, entities, () -> 0, () -> false);
    }

    /** Bees fly now, and it stays light long enough for all of them to come out of their hives once. */
    boolean fine() {
        return !rain.getAsBoolean() && Math.floorMod(clock.getAsLong(), DAY) < EVENING;
    }
}
