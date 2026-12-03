package com.vulpine.mcb.core.gather;

import com.vulpine.mcb.core.body.Body;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.function.ToDoubleBiFunction;

/** Splits wants by quantity: each body keeps what it already has of them, the rest goes to the best placed. */
final class WantSplitter {
    /** A share worth setting a body up for. */
    static final int MIN_SHARE = 32;

    private WantSplitter() {}

    /**
     * For wants that are crafted: a raw want is the whole team's ({@link WorkPool}). {@code owned} is what counts as
     * a body's: its inventory and what cooks for it.
     */
    static Map<String, Map<String, Integer>> divide(Map<String, Integer> wants, List<Body> workers, Wants rules,
                                                    Function<Body, Map<String, Integer>> owned,
                                                    ToDoubleBiFunction<Body, String> headStart) {
        var allocation = new LinkedHashMap<String, Map<String, Integer>>();
        workers.forEach(body -> allocation.put(body.id(), new LinkedHashMap<>()));
        if (workers.isEmpty()) return allocation;
        var shares = new LinkedHashMap<Body, Integer>();
        workers.forEach(body -> shares.put(body, total(rules.share(wants, owned.apply(body)).filled())));
        Map<String, Integer> left = new LinkedHashMap<>(wants);
        for (Body body : workers.stream().sorted(Comparator.comparingInt((Body b) -> -shares.get(b)).thenComparing(Body::id)).toList()) {
            var filled = rules.share(left, owned.apply(body)).filled();
            allocation.get(body.id()).putAll(filled);
            left = Wants.minus(left, filled);
        }
        left.forEach((want, count) -> {
            var order = workers.stream().sorted(Comparator
                .comparingInt((Body body) -> -allocation.get(body.id()).getOrDefault(want, 0))
                .thenComparingDouble(body -> headStart.applyAsDouble(body, want)).thenComparing(Body::id)).toList();
            int owners = Math.clamp(count / MIN_SHARE, 1, order.size());
            int remaining = count;
            for (int i = 0; i < owners; i++) {
                int portion = Math.ceilDiv(remaining, owners - i);
                allocation.get(order.get(i).id()).merge(want, portion, Integer::sum);
                remaining -= portion;
            }
        });
        allocation.replaceAll((id, share) -> Collections.unmodifiableMap(share));
        return Collections.unmodifiableMap(allocation);
    }

    private static int total(Map<String, Integer> counts) {
        return counts.values().stream().mapToInt(Integer::intValue).sum();
    }
}
