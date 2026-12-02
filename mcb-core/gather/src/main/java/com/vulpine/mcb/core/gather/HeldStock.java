package com.vulpine.mcb.core.gather;

import com.vulpine.mcb.core.body.Inventory;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Which of what the body holds is spoken for. What is held counts first toward the wants that name it, so only what is
 * over them is free to be used up.
 *
 * @param kept how many of each held item the wants keep
 * @param aside the part of {@code kept} that no want names the item for: held for a group, and never taken from stock
 */
record HeldStock(Map<String, Integer> kept, Map<String, Integer> aside) {
    static final HeldStock FREE = new HeldStock(Map.of(), Map.of());

    HeldStock {
        kept = Map.copyOf(kept);
        aside = Map.copyOf(aside);
    }

    /** A want for any of some items: how many of them together. */
    record Quota(List<String> members, int count) {}

    /** What {@code wants}, by item, and {@code quotas} keep of {@code inventory}. */
    static HeldStock of(Map<String, Integer> wants, List<Quota> quotas, Inventory inventory) {
        var kept = new LinkedHashMap<String, Integer>();
        wants.forEach((item, count) -> {
            int held = Math.min(inventory.count(item), count);
            if (held > 0) kept.put(item, held);
        });
        var aside = new LinkedHashMap<String, Integer>();
        for (Quota quota : quotas) {
            // A member asked for by name serves its group too; the rest of the quota comes from the largest stocks.
            int left = quota.count() - quota.members().stream().mapToInt(m -> kept.getOrDefault(m, 0)).sum();
            var members = quota.members().stream().sorted(Comparator
                .comparingInt((String m) -> inventory.count(m)).reversed().thenComparing(Comparator.naturalOrder())).toList();
            for (String member : members) {
                int more = Math.min(inventory.count(member) - kept.getOrDefault(member, 0), left);
                if (more <= 0) continue;
                kept.merge(member, more, Integer::sum);
                aside.merge(member, more, Integer::sum);
                left -= more;
            }
        }
        return new HeldStock(kept, aside);
    }
}
