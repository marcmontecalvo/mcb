package com.vulpine.mcb.core.gather;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

final class Scheduler {
    static final String REST = "#rest";
    private static final Map<String, Integer> RANK = Map.of("gather", 0, "inventory", 1, "crafting_table", 2, "furnace", 3);

    private Scheduler() {}

    static <T> List<T> order(Map<String, List<T>> tasks, Map<String, Set<String>> dependencies,
                             Function<T, String> group) {
        var pending = new ArrayList<>(tasks.keySet().stream().toList().reversed());
        var done = new HashSet<String>();
        var transitive = new HashMap<String, Set<String>>();
        var result = new ArrayList<T>();
        String previous = "";
        while (!pending.isEmpty()) {
            String choice = null;
            int priority = Integer.MAX_VALUE;
            for (String key : pending) {
                if (dependencies.getOrDefault(key, Set.of()).stream()
                    .anyMatch(dep -> waiting(key, dep, tasks, done, dependencies, transitive))) continue;
                String nextGroup = group.apply(tasks.get(key).getLast());
                int rank = nextGroup.equals(previous) ? -1 : RANK.getOrDefault(nextGroup, 9);
                if (rank < priority) {
                    choice = key;
                    priority = rank;
                }
            }
            // A dependency cycle has no ready group. Keep the oracle's deterministic order for it.
            if (choice == null) choice = pending.getFirst();
            pending.remove(choice);
            done.add(choice);
            var next = tasks.get(choice);
            result.addAll(next);
            previous = group.apply(next.getLast());
        }
        return List.copyOf(result);
    }

    private static boolean waiting(String key, String dep, Map<String, ?> tasks, Set<String> done,
                                   Map<String, Set<String>> deps, Map<String, Set<String>> transitive) {
        if (tasks.containsKey(dep) && !done.contains(dep)) return true;
        String rest = dep + REST;
        return tasks.containsKey(rest) && !done.contains(rest)
            && !transitive.computeIfAbsent(rest, r -> needs(r, deps)).contains(key);
    }

    /** Everything that comes before {@code key}, directly or through others. */
    static Set<String> needs(String key, Map<String, Set<String>> deps) {
        var seen = new HashSet<String>();
        var pending = new ArrayDeque<>(deps.getOrDefault(key, Set.of()));
        while (!pending.isEmpty()) {
            String item = pending.removeLast();
            if (seen.add(item)) pending.addAll(deps.getOrDefault(item, Set.of()));
        }
        return seen;
    }
}
