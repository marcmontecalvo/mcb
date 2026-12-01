package com.vulpine.mcb.core.gather;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * What a chest could spare a plan. A plan makes each item from the items below it, so taking an item and also
 * what would have made it is a hoard: what the plan lacks comes in tiers, the wants first, then what makes the
 * part of them still lacking, and so on down. A body takes every tier its stock can spare in one go ({@link #load}).
 */
final class PlanStock {
    private PlanStock() {}

    /** One step that makes {@code output} of {@code item} from {@code inputs} (totals for the whole step). */
    private static final class Maker {
        final int times, output;
        final Map<String, Integer> inputs = new LinkedHashMap<>();
        /** Items needed once whatever the step makes: its station and its tool. */
        final Set<String> once = new LinkedHashSet<>();
        int left;

        Maker(int times, int output) {
            this.times = Math.max(1, times);
            this.output = output;
            this.left = output;
        }
    }

    /**
     * Item -> count still lacking, by tier: the wants beyond what is held, then the inputs of the steps that
     * make what is still lacking, and so on. Held items count towards the nearest tier first. A station or a
     * tool is lacked once, below the first item whose making needs it. Groups ({@code #...}) name no item a
     * chest holds and are left out. Empty when the plan lacks nothing.
     */
    static List<Map<String, Integer>> missing(Map<String, Integer> targets, Collection<GatherStep> steps,
                                              Map<String, Integer> held) {
        var makers = makers(steps);
        var left = new HashMap<>(held);
        var asked = new HashSet<String>();
        var tiers = new ArrayList<Map<String, Integer>>();
        Map<String, Integer> demand = new LinkedHashMap<>(targets);
        while (!demand.isEmpty()) {
            var lack = new TreeMap<String, Integer>();
            var next = new LinkedHashMap<String, Integer>();
            demand.forEach((item, n) -> {
                if (item.startsWith("#") || n <= 0) return;
                int have = left.getOrDefault(item, 0);
                int shortBy = n - Math.min(have, n);
                left.put(item, have - (n - shortBy));
                if (shortBy == 0) return;
                lack.merge(item, shortBy, Integer::sum);
                for (Maker maker : makers.getOrDefault(item, List.of())) {
                    int made = Math.min(shortBy, maker.left);
                    if (made <= 0) continue;
                    maker.left -= made;
                    shortBy -= made;
                    int runs = Math.ceilDiv(made * maker.times, maker.output);
                    maker.inputs.forEach((input, total) -> next.merge(input, Math.ceilDiv(total * runs, maker.times), Integer::sum));
                    maker.once.forEach(input -> {
                        if (asked.add(input)) next.merge(input, 1, Integer::sum);
                    });
                }
            });
            if (!lack.isEmpty()) tiers.add(lack);
            demand = next;
        }
        return tiers;
    }

    /**
     * What a body should take from a stock in one go: the first tier the stock holds some of, then, as if that were
     * held, the next tier it holds some of, and so on. What the plan lacks above is covered before what makes it is
     * taken, so the load is what every trip of a tier at a time would have brought. Item -> count to take, in tier
     * order; {@code stock} is what can be spared (item -> count).
     */
    static Map<String, Integer> load(Map<String, Integer> targets, Collection<GatherStep> steps,
                                     Map<String, Integer> held, Map<String, Integer> stock) {
        var taken = new LinkedHashMap<String, Integer>();
        while (true) {
            var have = new HashMap<>(held);
            taken.forEach((item, n) -> have.merge(item, n, Integer::sum));
            Map<String, Integer> next = null;
            for (var tier : missing(targets, steps, have)) {
                var part = new LinkedHashMap<String, Integer>();
                tier.forEach((item, n) -> {
                    int spare = stock.getOrDefault(item, 0) - taken.getOrDefault(item, 0);
                    if (spare > 0) part.put(item, Math.min(n, spare));
                });
                if (!part.isEmpty()) {
                    next = part;
                    break;
                }
            }
            if (next == null) return taken;
            next.forEach((item, n) -> taken.merge(item, n, Integer::sum));
        }
    }

    /** Every item the plan wants, uses or makes: what a body taking from a chest must not put away for room. */
    static Set<String> items(Map<String, Integer> targets, Collection<GatherStep> steps) {
        var out = new TreeSet<>(targets.keySet());
        makers(steps).forEach((item, list) -> {
            out.add(item);
            list.forEach(maker -> {
                out.addAll(maker.inputs.keySet());
                out.addAll(maker.once);
            });
        });
        out.removeIf(item -> item.startsWith("#"));
        return out;
    }

    /** Item -> the steps that make it, in plan order. An {@code Equip} is the tool of the step after it. */
    private static Map<String, List<Maker>> makers(Collection<GatherStep> steps) {
        var placed = new HashSet<String>();
        for (GatherStep step : steps) {
            if (step instanceof GatherStep.PlaceStation s) placed.add(s.kind());
        }
        var out = new LinkedHashMap<String, List<Maker>>();
        String tool = null;
        for (GatherStep step : steps) {
            Maker maker = null;
            String item = null;
            switch (step) {
                case GatherStep.Equip s -> {
                    tool = s.item();
                    continue;
                }
                case GatherStep.Craft s -> {
                    maker = new Maker(s.times(), s.resultCount());
                    item = s.result();
                    for (List<Object> i : s.ingredients()) maker.inputs.merge((String) i.get(0), ((Number) i.get(1)).intValue(), Integer::sum);
                    if (placed.contains(s.station())) maker.once.add("minecraft:" + s.station());
                }
                case GatherStep.Smelt s -> {
                    maker = new Maker(s.count(), s.resultCount());
                    item = s.result();
                    maker.inputs.merge(s.ingredient(), s.count(), Integer::sum);
                    maker.inputs.merge(s.fuel(), s.fuelCount(), Integer::sum);
                    if (placed.contains(s.station())) maker.once.add("minecraft:" + s.station());
                }
                case GatherStep.Transform s -> {
                    maker = new Maker(s.count(), s.resultCount());
                    item = s.output();
                    maker.inputs.merge(s.input(), s.count(), Integer::sum);
                }
                case GatherStep.Gather s -> {
                    maker = new Maker(1, s.itemCount());
                    item = s.item();
                }
                case GatherStep.Hunt s -> {
                    maker = new Maker(1, s.itemCount());
                    item = s.item();
                }
                case GatherStep.Shear s -> {
                    maker = new Maker(1, s.itemCount());
                    item = s.item();
                }
                case GatherStep.PlaceStation s -> { }
            }
            if (maker != null) {
                if (tool != null) maker.once.add(tool);
                out.computeIfAbsent(item, k -> new ArrayList<>()).add(maker);
            }
            tool = null;
        }
        return out;
    }
}
