package com.vulpine.mcb.core.gather;

import com.vulpine.mcb.core.world.Cell;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * What idle bodies gather for the others, and what of it lies in a chest. What a helper put there is fetched as help
 * (and written off here); the rest of the chest is the crew's stock, taken from like any other chest's.
 */
final class HelpDesk {
    private record Quota(String item, int count) {}

    private final Map<String, Quota> quotas = new LinkedHashMap<>();
    private final Map<Cell, Map<String, Integer>> credits = new LinkedHashMap<>();

    void clearQuotas() { quotas.clear(); }
    void quota(String helper, String item, int count) { quotas.put(helper, new Quota(item, count)); }
    void left(String body) { quotas.remove(body); }

    /** What this body is asked to gather for others; empty for one with work of its own. */
    Map<String, Integer> quotaOf(String body) {
        var quota = quotas.get(body);
        return quota == null ? Map.of() : Map.of(quota.item(), quota.count());
    }

    boolean helps(String body) { return quotas.containsKey(body); }

    /** How much of the item helpers have still to bring. */
    int outstanding(String item) {
        return quotas.values().stream().filter(q -> q.item().equals(item)).mapToInt(Quota::count).sum();
    }

    void delivered(String helper, Cell chest, Map<String, Integer> sent) {
        var credit = credits.computeIfAbsent(chest, ignored -> new LinkedHashMap<>());
        sent.forEach((item, n) -> {
            credit.merge(item, n, Integer::sum);
            quotas.computeIfPresent(helper, (id, q) -> q.item().equals(item) ? new Quota(item, Math.max(0, q.count() - n)) : q);
        });
    }

    int credit(Cell chest, String item) { return credits.getOrDefault(chest, Map.of()).getOrDefault(item, 0); }

    void fetched(Cell chest, Map<String, Integer> taken) {
        taken.forEach((item, n) -> credits.getOrDefault(chest, new LinkedHashMap<>()).merge(item, -n, Integer::sum));
    }

    /** The chest is gone or someone emptied it. */
    void lost(Cell chest) { credits.remove(chest); }
}
