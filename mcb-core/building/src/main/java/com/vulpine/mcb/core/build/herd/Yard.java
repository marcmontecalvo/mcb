package com.vulpine.mcb.core.build.herd;

import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.reach.ReachWorld;
import com.vulpine.mcb.core.supply.SupplyLedger;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.DropView;
import com.vulpine.mcb.core.world.Entity;
import com.vulpine.mcb.core.world.EntityView;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.LongFunction;
import java.util.function.Supplier;

/**
 * What a body that brings animals goes by.
 *
 * @param target what the build has in a cell; null outside it
 * @param rules  what its walks leave alone, by tick
 */
public record Yard(EntityView entities, DropView drops, SupplyLedger ledger, Supplier<ReachWorld> reach, Function<Cell, String> target,
                   LongFunction<WalkRules> rules) {
    /** Further than an animal gets between two looks at it. */
    private static final double AWAY = 24;

    /** The animal as it is now, last seen as {@code was}; empty when it is gone. */
    Optional<Entity> now(Entity was) {
        return entities.near(was.x(), was.y(), was.z(), AWAY).stream().filter(e -> e.uuid().equals(was.uuid())).findFirst();
    }
}
