package com.vulpine.mcb.core.nav;

import com.vulpine.mcb.core.world.Cell;
import java.util.List;
import java.util.Map;

/**
 * One planned edit edge for StepMotor: break {@code breaks} then place {@code places} so the
 * body can move source -> target. kind is the planner's: step, descend, downward, pillar,
 * scaffold_drop. scaffold: the places made of scaffolding. exit: where a pillar step ends
 * standing (null otherwise). tools: block -> exact item to cut it with (may be empty).
 */
public record StepOrder(String id, Spot source, Spot target, String kind, List<Cell> breaks, List<Cell> places,
                        List<Cell> scaffold, Spot exit, StepRules rules, Map<String, String> tools) {
    public StepOrder {
        breaks = List.copyOf(breaks);
        places = List.copyOf(places);
        scaffold = List.copyOf(scaffold);
        tools = Map.copyOf(tools);
        if (breaks.isEmpty() && places.isEmpty()) throw new IllegalArgumentException("a step order needs an edit");
    }
}
