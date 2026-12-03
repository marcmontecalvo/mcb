package com.vulpine.mcb.core.gather;

import com.vulpine.mcb.core.body.Body;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.BiFunction;
import java.util.function.Function;

/**
 * Splits the wants that are crafted or smelted among the bodies, in whole crafts. Each body keeps what it owns of them;
 * the rest goes to the bodies that can make it, the cheapest plan first and the larger parts first. A raw want is not
 * split: it is the whole team's ({@link WorkPool}).
 */
final class CraftSplit {
    /**
     * What making one unit of a want takes a body.
     *
     * @param cost the planner's cost of one unit from what the body holds
     * @param perCraft how many units one craft (or smelt) of the final step makes
     */
    record Unit(double cost, int perCraft) {
        public Unit {
            perCraft = Math.max(1, perCraft);
        }
    }

    private CraftSplit() {}

    /**
     * @param owned what counts as a body's: its inventory, what cooks for it and the craft under way
     * @param committed the whole units of each want a body can make from inputs it already holds, nothing to fetch
     * @param unit the body's way to one unit of the want; empty when its plan misses something or the want is lost
     *     for it
     */
    static Map<String, Map<String, Integer>> divide(Map<String, Integer> wants, List<Body> workers, Wants rules,
                                                    Function<Body, Map<String, Integer>> owned,
                                                    Function<Body, Map<String, Integer>> committed,
                                                    BiFunction<Body, String, Optional<Unit>> unit) {
        var allocation = new LinkedHashMap<String, Map<String, Integer>>();
        workers.forEach(body -> allocation.put(body.id(), new LinkedHashMap<>()));
        if (workers.isEmpty()) return allocation;
        // What each already owns, and can make from what it holds, stays with it, whoever keeps most first.
        Function<Body, Map<String, Integer>> kept = body -> {
            var all = new java.util.TreeMap<>(owned.apply(body));
            committed.apply(body).forEach((item, n) -> all.merge(item, n, Integer::sum));
            return all;
        };
        var shares = new LinkedHashMap<Body, Integer>();
        workers.forEach(body -> shares.put(body, rules.share(wants, kept.apply(body)).filled().values().stream()
            .mapToInt(Integer::intValue).sum()));
        Map<String, Integer> left = new LinkedHashMap<>(wants);
        for (Body body : workers.stream().sorted(Comparator.comparingInt((Body b) -> -shares.get(b)).thenComparing(Body::id)).toList()) {
            var filled = rules.share(left, kept.apply(body)).filled();
            allocation.get(body.id()).putAll(filled);
            left = Wants.minus(left, filled);
        }
        left.forEach((want, count) -> splitRest(want, count, workers, unit, allocation));
        allocation.replaceAll((id, share) -> Collections.unmodifiableMap(share));
        return Collections.unmodifiableMap(allocation);
    }

    /** The rest of a want, in whole crafts among the bodies that can make it. */
    private static void splitRest(String want, int count, List<Body> workers, BiFunction<Body, String, Optional<Unit>> unit,
                                  Map<String, Map<String, Integer>> allocation) {
        record Maker(Body body, Unit unit) {}
        var makers = new ArrayList<Maker>();
        workers.forEach(body -> unit.apply(body, want).ifPresent(u -> makers.add(new Maker(body, u))));
        if (makers.isEmpty()) {
            // None can: the first body holds the want whole, and says why it cannot be had.
            var first = workers.stream().min(Comparator.comparing(Body::id)).orElseThrow();
            allocation.get(first.id()).merge(want, count, Integer::sum);
            return;
        }
        makers.sort(Comparator.comparingDouble((Maker m) -> m.unit().cost()).thenComparing(m -> m.body().id()));
        int perCraft = makers.getFirst().unit().perCraft();
        int crafts = Math.ceilDiv(count, perCraft);
        int owners = Math.min(makers.size(), crafts);
        int remaining = count;
        for (int i = 0; i < owners; i++) {
            int mine = Math.ceilDiv(crafts, owners - i);
            int portion = Math.min(remaining, mine * makers.get(i).unit().perCraft());
            crafts -= mine;
            allocation.get(makers.get(i).body().id()).merge(want, portion, Integer::sum);
            remaining -= portion;
        }
    }
}
