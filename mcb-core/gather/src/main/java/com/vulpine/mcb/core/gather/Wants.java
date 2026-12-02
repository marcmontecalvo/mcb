package com.vulpine.mcb.core.gather;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * Counts items against wants. One item fills one want: a wanted item takes its own first, a group
 * ("#tag") takes what is left of its members.
 */
final class Wants {
    /** What of each want is there, and which items make it up. */
    record Share(Map<String, Integer> filled, Map<String, Integer> items) {}

    private final Function<String, List<String>> members;

    Wants(Function<String, List<String>> members) {
        this.members = members;
    }

    private static boolean group(String want) { return want.startsWith("#"); }

    /** Whether the item counts towards the want: it is the wanted item, or a member of the wanted group. */
    boolean fills(String want, String item) { return members.apply(want).contains(item); }

    Share share(Map<String, Integer> wants, Map<String, Integer> counts) {
        var pool = new HashMap<>(counts);
        return share(wants, pool);
    }

    private Share share(Map<String, Integer> wants, HashMap<String, Integer> pool) {
        var filled = new LinkedHashMap<String, Integer>();
        var items = new LinkedHashMap<String, Integer>();
        for (boolean groups : new boolean[] {false, true}) {
            wants.forEach((want, n) -> {
                if (group(want) == groups) take(want, n, pool, filled, items);
            });
        }
        return new Share(filled, items);
    }

    private void take(String want, int n, HashMap<String, Integer> pool, Map<String, Integer> filled, Map<String, Integer> items) {
        int left = n;
        for (String member : members.apply(want)) {
            int taken = Math.min(left, pool.getOrDefault(member, 0));
            if (taken <= 0) continue;
            pool.merge(member, -taken, Integer::sum);
            items.merge(member, taken, Integer::sum);
            filled.merge(want, taken, Integer::sum);
            left -= taken;
        }
    }

    Map<String, Integer> shortage(Map<String, Integer> wants, Map<String, Integer> counts) {
        return minus(wants, share(wants, counts).filled());
    }

    static Map<String, Integer> minus(Map<String, Integer> wants, Map<String, Integer> filled) {
        var left = new LinkedHashMap<String, Integer>();
        wants.forEach((want, n) -> {
            int gap = n - filled.getOrDefault(want, 0);
            if (gap > 0) left.put(want, gap);
        });
        return left;
    }

    /** Everything there is of each want, more than was asked for included. */
    Map<String, Integer> have(Map<String, Integer> wants, Map<String, Integer> counts) {
        var pool = new HashMap<>(counts);
        var share = share(wants, pool);
        var all = new LinkedHashMap<>(share.filled());
        for (boolean groups : new boolean[] {false, true}) {
            wants.forEach((want, n) -> {
                if (group(want) == groups) take(want, Integer.MAX_VALUE, pool, all, new LinkedHashMap<>());
            });
        }
        var ordered = new LinkedHashMap<String, Integer>();
        wants.keySet().forEach(want -> {
            if (all.containsKey(want)) ordered.put(want, all.get(want));
        });
        return ordered;
    }

    /**
     * The same wants as the planner reads them: totals to hold, where everything held of a group counts
     * towards it. What its members' own wants take is added, or the planner would count it twice.
     */
    Map<String, Integer> planned(Map<String, Integer> wants, Map<String, Integer> counts) {
        var shortage = shortage(wants, counts);
        var totals = new LinkedHashMap<String, Integer>();
        wants.forEach((want, n) -> {
            if (!group(want)) {
                totals.put(want, n);
                return;
            }
            int held = members.apply(want).stream().mapToInt(m -> counts.getOrDefault(m, 0)).sum();
            int own = members.apply(want).stream().mapToInt(m -> shortage.getOrDefault(m, 0)).sum();
            int left = shortage.getOrDefault(want, 0);
            totals.put(want, left == 0 ? Math.min(n, held) : held + left + own);
        });
        totals.values().removeIf(n -> n == 0);
        return totals;
    }
}
