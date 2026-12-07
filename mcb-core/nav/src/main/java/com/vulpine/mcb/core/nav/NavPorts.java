package com.vulpine.mcb.core.nav;

import com.vulpine.mcb.core.job.ClaimTable;
import com.vulpine.mcb.core.world.EntityView;
import java.util.Objects;

/**
 * Everything one body's navigator reads and drives. mcb-body builds one per body; tests build
 * one over a MemoryWorld. claims is the shared table: standing cells other bodies claim are
 * planner costs (ClaimKey.stand), never walls. meals lets a walk eat while it waits to heal; defense lets it fight
 * a hostile that closes in.
 */
public record NavPorts(MotorPort motor, BodySense body, NavTerrain terrain, EntityView entities,
                       PlanBudget budget, ClaimTable claims, NavEvents events, Meals meals, Defense defense) {
    public NavPorts {
        Objects.requireNonNull(motor, "motor");
        Objects.requireNonNull(body, "body");
        Objects.requireNonNull(terrain, "terrain");
        Objects.requireNonNull(entities, "entities");
        Objects.requireNonNull(budget, "budget");
        Objects.requireNonNull(claims, "claims");
        Objects.requireNonNull(events, "events");
        Objects.requireNonNull(meals, "meals");
        Objects.requireNonNull(defense, "defense");
    }
}
