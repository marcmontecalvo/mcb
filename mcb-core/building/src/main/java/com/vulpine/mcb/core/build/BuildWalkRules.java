package com.vulpine.mcb.core.build;

import java.util.Map;
import java.util.Set;

/**
 * What a build adds to a walk, and nothing else: abilities (break, place, drop, climb, swim) stay on.
 * The host maps this onto the base walk rules ({@code Body.goTo(Goal, WalkRules)}) when it exists.
 *
 * @param protectedCells cells a walk must not edit: what the template builds plus the job's own
 *                       protected cells
 * @param reservedItems  what the job still needs for its remaining cells; a walk must not spend it
 *                       (placing bridge blocks, say)
 */
public record BuildWalkRules(Set<com.vulpine.mcb.core.world.Cell> protectedCells, Map<String, Integer> reservedItems) {
    public BuildWalkRules {
        protectedCells = Set.copyOf(protectedCells);
        reservedItems = Map.copyOf(reservedItems);
    }
}
