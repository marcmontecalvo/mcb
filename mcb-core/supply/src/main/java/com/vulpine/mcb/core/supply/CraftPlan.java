package com.vulpine.mcb.core.supply;

import com.vulpine.mcb.core.item.Recipe;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * How to make what was asked from what is on hand: {@code steps} in the order to run them
 * (inputs first), {@code inputs} the raw items to carry before the first step (item -> count,
 * plan order), {@code stations} the stations the steps use, {@code missing} what neither stock
 * nor any recipe can cover (empty when the plan is complete).
 */
public record CraftPlan(List<Step> steps, Map<String, Integer> inputs, Set<Recipe.Station> stations,
                        Map<String, Integer> missing) {
    /** Run {@code recipe} {@code times} times; {@code uses} are the exact items it consumes. */
    public record Step(Recipe recipe, int times, Map<String, Integer> uses) {}

    public CraftPlan {
        steps = List.copyOf(steps);
        inputs = java.util.Collections.unmodifiableMap(new java.util.LinkedHashMap<>(inputs));
        stations = Set.copyOf(stations);
        missing = java.util.Collections.unmodifiableMap(new java.util.LinkedHashMap<>(missing));
    }

    public boolean complete() {
        return missing.isEmpty();
    }
}
