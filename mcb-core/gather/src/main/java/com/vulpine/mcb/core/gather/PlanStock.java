package com.vulpine.mcb.core.gather;

import java.util.Collection;
import java.util.Map;
import java.util.TreeMap;

/** What a chest could spare a plan: the plan's wants, and every item its steps use or make, as totals to hold. */
final class PlanStock {
    private PlanStock() {}

    /**
     * Item -> total to hold. A want counts as asked; an item the steps use counts as all they use, on top of
     * a want of it; an item only made (a tool, a part) counts as what is made. Groups ({@code #...}) name no
     * item a chest holds and are left out.
     */
    static Map<String, Integer> want(Map<String, Integer> targets, Collection<GatherStep> steps) {
        var used = new TreeMap<String, Integer>();
        var made = new TreeMap<String, Integer>();
        for (GatherStep step : steps) {
            switch (step) {
                case GatherStep.Craft s -> {
                    s.ingredients().forEach(i -> used.merge((String) i.get(0), ((Number) i.get(1)).intValue(), Integer::sum));
                    made.merge(s.result(), s.resultCount(), Integer::sum);
                }
                case GatherStep.Smelt s -> {
                    used.merge(s.ingredient(), s.count(), Integer::sum);
                    used.merge(s.fuel(), s.fuelCount(), Integer::sum);
                    made.merge(s.result(), s.resultCount(), Integer::sum);
                }
                case GatherStep.Transform s -> {
                    used.merge(s.input(), s.count(), Integer::sum);
                    made.merge(s.output(), s.resultCount(), Integer::sum);
                }
                case GatherStep.PlaceStation s -> used.merge("minecraft:" + s.kind(), 1, Integer::sum);
                case GatherStep.Equip s -> made.merge(s.item(), 1, Math::max);
                default -> { }
            }
        }
        var out = new TreeMap<String, Integer>();
        targets.forEach((item, n) -> out.merge(item, n, Integer::sum));
        used.forEach((item, n) -> out.merge(item, n, Integer::sum));
        made.forEach((item, n) -> out.putIfAbsent(item, n));
        out.keySet().removeIf(item -> item.startsWith("#"));
        out.values().removeIf(n -> n <= 0);
        return out;
    }
}
