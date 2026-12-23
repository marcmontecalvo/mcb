package com.vulpine.mcb.body;

import com.vulpine.mcb.core.item.ItemKey;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Pure decisions of the wave-3 ops (no Minecraft types), checked by ActionLogicTest. */
final class ActionLogic {
    private ActionLogic() {}

    static final int ATTACK_TIMEOUT_TICKS = 200;
    static final float FULL_STRENGTH = 0.95f;
    static final int HOTBAR_KEPT = 3;

    record Stack(String item, int count) {}

    /**
     * The hotbar slot (0-8) a creative player puts a menu item into: an empty one, else the fullest stack
     * (blocks, which the menu gives again), so single items such as tools and weapons stay; else the one in hand.
     */
    static int creativeSlot(List<Stack> hotbar, int selected) {
        int fullest = selected, most = 1;
        for (int i = 0; i < 9 && i < hotbar.size(); i++) {
            int count = hotbar.get(i).count();
            if (count == 0) return i;
            if (count > most) { fullest = i; most = count; }
        }
        return fullest;
    }
    record Slot(int index, String item, int count, boolean toolOrFood) {}
    /** Take {@code count} items out of inventory slot {@code slot}. */
    record Take(int slot, int count) {}

    /** Animals and hostile mobs: not tamed, not a player and not a villager. */
    static boolean allowedTarget(boolean animal, boolean hostile, boolean tamed, boolean player, boolean villager) {
        return allowedTarget(animal, hostile, tamed, player, villager, false, false);
    }

    /**
     * As the five-argument form, for a request the owner commanded (allowPlayer, set by Python only for an
     * attack job against a named player): a player may then be the target, never the body itself. Auto-defence
     * never sets it. Villagers and tamed animals stay refused whoever asks.
     */
    static boolean allowedTarget(boolean animal, boolean hostile, boolean tamed, boolean player, boolean villager,
                                 boolean allowPlayer, boolean self) {
        if (self || villager || tamed) return false;
        if (player) return allowPlayer;
        return animal || hostile;
    }

    /**
     * Whether a target is someone's pet, never to be hit: it has an owner and is not hostile. A vex is Ownable (its
     * evoker is the owner) and a monster, so it is fought.
     */
    static boolean pet(boolean owned, boolean hostile) { return owned && !hostile; }

    /** A player can be hurt unless in creative or spectator mode or invulnerable. */
    static boolean hurtable(boolean creative, boolean spectator, boolean invulnerable) {
        return !creative && !spectator && !invulnerable;
    }

    /**
     * Why a target is refused, or null: "not_allowed" (a kind the op never hits) or "invulnerable" (a commanded player
     * target that cannot be hurt; hurtable is only asked of a player).
     */
    static String refusal(boolean animal, boolean hostile, boolean tamed, boolean player, boolean villager,
                          boolean allowPlayer, boolean self, boolean hurtable) {
        if (!allowedTarget(animal, hostile, tamed, player, villager, allowPlayer, self)) return "not_allowed";
        return player && !hurtable ? "invulnerable" : null;
    }

    /** Attack only with a full cooldown. */
    static boolean shouldSwing(float strengthScale) { return strengthScale >= FULL_STRENGTH; }

    /** Best food by nutrition (first wins ties); null when the map is empty. */
    static String bestFood(Map<String, Integer> nutritionByItem) {
        String best = null;
        int bestValue = -1;
        for (var e : nutritionByItem.entrySet()) if (e.getValue() > bestValue) { best = e.getKey(); bestValue = e.getValue(); }
        return best;
    }

    /** Default deposit: every stack except tools, food and the first hotbar slots. */
    static List<Slot> defaultDeposit(List<Slot> inventory) {
        var out = new ArrayList<Slot>();
        for (var s : inventory) if (s.index() >= HOTBAR_KEPT && !s.toolOrFood() && s.count() > 0) out.add(s);
        return out;
    }

    /** Total per item of a stack list. */
    static Map<String, Integer> totals(List<Stack> stacks) {
        var out = new LinkedHashMap<String, Integer>();
        for (var s : stacks) out.merge(s.item(), s.count(), Integer::sum);
        return out;
    }

    /** First requested item whose total exceeds what is available, or null when all can be moved. */
    static String firstMissing(List<Stack> requested, List<Stack> available) {
        var have = totals(available);
        for (var e : totals(requested).entrySet()) {
            int n = 0;
            for (var held : have.entrySet()) if (ItemKey.serves(held.getKey(), e.getKey())) n += held.getValue();
            if (n < e.getValue()) return e.getKey();
        }
        return null;
    }

    /**
     * Which slots a drop of {@code wanted} (item -> count, in its iteration order) takes from, so that slots come
     * free: the smallest stacks of an item first, whole while they fit in what is left, then part of the next
     * smallest. Equal stacks give from the higher slot first, so the main inventory (9..35) before the hotbar.
     * {@code slots} is indexed by inventory slot; takes no more than there is. Items are {@link ItemKey}s: a plain id
     * takes plain stacks first, then any of its id.
     */
    static List<Take> dropPlan(List<Stack> slots, Map<String, Integer> wanted) {
        var out = new ArrayList<Take>();
        for (var e : wanted.entrySet()) {
            var order = new ArrayList<Integer>();
            for (int i = 0; i < slots.size(); i++) {
                var s = slots.get(i);
                if (s.count() > 0 && ItemKey.serves(s.item(), e.getKey())) order.add(i);
            }
            order.sort((a, b) -> !slots.get(a).item().equals(slots.get(b).item())
                    && (slots.get(a).item().equals(e.getKey()) || slots.get(b).item().equals(e.getKey()))
                    ? (slots.get(a).item().equals(e.getKey()) ? -1 : 1)
                    : slots.get(a).count() != slots.get(b).count() ? Integer.compare(slots.get(a).count(), slots.get(b).count()) : Integer.compare(b, a));
            int left = e.getValue();
            for (int i : order) {
                if (left <= 0) break;
                int n = Math.min(left, slots.get(i).count());
                out.add(new Take(i, n));
                left -= n;
            }
        }
        return out;
    }

    /**
     * The slot to place or spend {@code item} from: its smallest stack, the lowest slot (the hotbar first) on a tie;
     * -1 when none is held. A pickup fills a part stack before it takes a free slot, so spending the smallest stack
     * first keeps at most one part stack of an item and never holds a slot that merging would free. Items are
     * {@link ItemKey}s: a plain id is spent from a stack with data only when no plain one is held.
     */
    static int spendSlot(List<Stack> slots, String item) {
        int best = -1, other = -1;
        for (int i = 0; i < slots.size(); i++) {
            var s = slots.get(i);
            if (s.count() <= 0 || !ItemKey.serves(s.item(), item)) continue;
            if (!s.item().equals(item)) {
                if (other < 0 || s.count() < slots.get(other).count()) other = i;
            } else if (best < 0 || s.count() < slots.get(best).count()) best = i;
        }
        return best < 0 ? other : best;
    }

    /**
     * Picks one allowed and held item id per crafting-grid slot, or null when no valid assignment fits
     * within both {@code remainingUses} and {@code held}. Slots with fewer valid options are assigned
     * first so narrower ingredients keep what they need.
     */
    static List<String> chooseCraftItems(List<Set<String>> slotMatches, Map<String, Integer> remainingUses,
                                         Map<String, Integer> held) {
        if (slotMatches.isEmpty()) return List.of();
        Map<String, Integer> avail = new HashMap<>();
        remainingUses.forEach((item, n) -> {
            int ok = Math.min(n, held.getOrDefault(item, 0));
            if (ok > 0) avail.put(item, ok);
        });
        int n = slotMatches.size();
        List<List<String>> options = new ArrayList<>(n);
        for (Set<String> matches : slotMatches) {
            List<String> list = new ArrayList<>();
            for (String item : matches) if (avail.getOrDefault(item, 0) > 0) list.add(item);
            if (list.isEmpty()) return null;
            list.sort((a, b) -> {
                int cmp = Integer.compare(avail.get(b), avail.get(a));
                return cmp != 0 ? cmp : a.compareTo(b);
            });
            options.add(list);
        }
        List<Integer> order = new ArrayList<>(n);
        for (int i = 0; i < n; i++) order.add(i);
        order.sort((a, b) -> Integer.compare(options.get(a).size(), options.get(b).size()));
        String[] chosen = new String[n];
        return assignCraftSlot(order, 0, options, avail, chosen) ? List.of(chosen) : null;
    }

    private static boolean assignCraftSlot(List<Integer> order, int depth, List<List<String>> options,
                                           Map<String, Integer> avail, String[] chosen) {
        if (depth == order.size()) return true;
        int slot = order.get(depth);
        for (String item : options.get(slot)) {
            int left = avail.getOrDefault(item, 0);
            if (left <= 0) continue;
            avail.put(item, left - 1);
            chosen[slot] = item;
            if (assignCraftSlot(order, depth + 1, options, avail, chosen)) return true;
            avail.put(item, left);
        }
        chosen[slot] = null;
        return false;
    }
}
