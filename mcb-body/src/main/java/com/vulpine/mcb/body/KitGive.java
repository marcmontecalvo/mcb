package com.vulpine.mcb.body;

import com.vulpine.mcb.core.arena.kit.GiveEntry;
import com.vulpine.mcb.core.arena.kit.KitRules;
import com.vulpine.mcb.core.arena.kit.Limits;
import java.util.List;

/**
 * The bridge from a trial's give list to the arena kit rules in {@code mcb-core/arena}: the same catalog, enchantment
 * and cap rules that guard the kit library guard a raw {@code give}. The first problem found is the refusal reason.
 */
final class KitGive {
    private KitGive() {}

    static List<GiveEntry> entries(List<TrialLogic.Give> gives) {
        return gives.stream()
                .map(g -> new GiveEntry(g.item(), g.count(), g.enchantments(), g.potion()))
                .toList();
    }

    /** Throws {@link BodyActions.Fail} carrying the first issue's code when the give list breaks the limits. */
    static void check(List<TrialLogic.Give> gives, Limits limits) {
        var issues = KitRules.check(entries(gives), limits);
        if (!issues.isEmpty()) throw new BodyActions.Fail(issues.get(0).code());
    }
}
