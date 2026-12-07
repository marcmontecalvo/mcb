package com.vulpine.mcb.core.supply;

import com.vulpine.mcb.core.body.Inventory;
import com.vulpine.mcb.core.item.ItemFacts;
import com.vulpine.mcb.core.item.ItemIds;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * The trip rules of companion_jobs.py as pure functions: what one trip carries, what goes back
 * to make room, which container gives what, food and scaffolding top-ups, what is junk. Maps
 * passed in keep their iteration order where Python's dict order mattered (wanted, containers).
 *
 * <p>Python charged each item the larger of its real occupied slots and its ideal packing. The
 * inventory here only knows how many slots are free, so the slots lost to split stacks are
 * charged once, up front, against the whole inventory (see {@link #fragmentation}).
 */
public final class SupplyRules {
    /** Main inventory slots (hotbar + 27). */
    public static final int INVENTORY_SLOTS = 36;
    public static final int FOOD_KEEP = 16;
    public static final int SCAFFOLD_CARRY = 128;

    /** One container visit: take {@code items} from {@code cell}. */
    public record Visit(Cell cell, Map<String, Integer> items) {}

    private SupplyRules() {}

    /** Slots occupied beyond what packing everything held into full stacks would need. */
    private static int fragmentation(Inventory held, ItemFacts facts) {
        int occupied = INVENTORY_SLOTS - held.freeSlots();
        return Math.max(0, occupied - facts.slots(held.counts()));
    }

    /**
     * Port of _load: what of {@code wanted} (target carried counts) one trip carries: missing
     * structure before held structure before details, as much as the slots beside the essentials
     * hold; within each, {@code first} (what the build is short of now) before the rest. Held
     * wanted details keep their slots so a new detail cannot evict them.
     */
    public static Map<String, Integer> load(Map<String, Integer> wanted, Inventory held, Map<String, Integer> stored,
                                            Collection<String> first, ItemFacts facts) {
        Map<String, Integer> essentialHeld = new LinkedHashMap<>();
        held.counts().forEach((item, n) -> {
            if (Items.essential(item, facts)) essentialHeld.put(item, n);
        });
        int room = INVENTORY_SLOTS - facts.slots(essentialHeld) - fragmentation(held, facts);
        Set<String> firstSet = new HashSet<>(first);
        Map<String, Integer> load = new LinkedHashMap<>();

        List<String> structure = new ArrayList<>();
        List<String> details = new ArrayList<>();
        for (String item : wanted.keySet()) (Items.isDetail(item) ? details : structure).add(item);
        // List.sort is stable, matching Python's sort over the wanted order.
        structure.sort(Comparator.comparingInt((String i) -> {
            int has = held.count(i);
            if (has >= wanted.get(i) || stored.getOrDefault(i, 0) <= 0) return 2;
            return has > 0 ? 1 : 0;
        }).thenComparing(i -> !firstSet.contains(i)));

        for (String i : structure) {
            int has = held.count(i);
            int take = Math.min(Math.max(0, wanted.get(i) - has), stored.getOrDefault(i, 0));
            if (take <= 0 && has <= 0) continue;
            take = Math.min(take, Math.max(0, room * facts.stackSize(i) - has));
            int cost = slotsOf(i, has + take, facts);
            if (cost > room) {
                if (has > 0) room = 0; // held structure already fills what is left: block details
                continue; // what is held of it may go back
            }
            if (take > 0) load.put(i, take);
            room -= cost;
        }

        details.sort(Comparator.comparing((String i) -> !firstSet.contains(i)));
        Map<String, Integer> reserved = new LinkedHashMap<>();
        for (String i : details) {
            int has = held.count(i);
            if (has <= 0) continue;
            int cost = slotsOf(i, has, facts);
            if (cost <= room) {
                room -= cost;
                reserved.put(i, cost);
            } else {
                room = 0;
            }
        }
        for (String i : details) {
            int has = held.count(i);
            int take = Math.min(Math.max(0, wanted.get(i) - has), stored.getOrDefault(i, 0));
            if (take <= 0) continue;
            int already = reserved.getOrDefault(i, 0);
            take = Math.min(take, Math.max(0, (room + already) * facts.stackSize(i) - has));
            int extra = slotsOf(i, has + take, facts) - already;
            if (extra > room || take <= 0) continue;
            load.put(i, take);
            room -= extra;
        }
        return load;
    }

    private static int slotsOf(String item, int count, ItemFacts facts) {
        return facts.slots(Map.of(item, count));
    }

    /**
     * Port of _make_room: what to deposit so {@code load} fits with {@code free} spare slots, as
     * item to count (held plus incoming). Non-wanted first, then details, then largest.
     */
    public static Map<String, Integer> makeRoom(Map<String, Integer> load, Set<String> keep, Inventory held,
                                                Collection<String> wanted, int free, ItemFacts facts) {
        if (load.isEmpty() && free <= 0) return Map.of();
        Map<String, Integer> after = new TreeMap<>(held.counts());
        load.forEach((item, n) -> after.merge(item, n, Integer::sum));
        List<String> spare = held.counts().keySet().stream()
            .filter(i -> !keep.contains(i) && !Items.essential(i, facts)).collect(java.util.stream.Collectors.toList());
        Set<String> wantedSet = new HashSet<>(wanted);
        // The id ends the key, so the held order Python iterated in cannot matter.
        spare.sort(Comparator.comparing((String i) -> wantedSet.contains(i))
            .thenComparing(i -> !Items.isDetail(i))
            .thenComparingInt(i -> -slotsOf(i, after.get(i), facts))
            .thenComparing(Comparator.naturalOrder()));
        int lost = fragmentation(held, facts);
        int limit = INVENTORY_SLOTS - free;
        Map<String, Integer> out = new LinkedHashMap<>();
        for (String i : spare) {
            if (facts.slots(after) + lost <= limit) break;
            out.put(i, after.remove(i));
        }
        return out;
    }

    /**
     * The first part of {@code items}, in order, that fits {@code slots} empty slots: what one
     * deposit may ask of a box with that much room, so the body is never asked for more than a
     * box can take (a body may refuse a request that does not fit whole).
     */
    public static Map<String, Integer> fitSlots(Map<String, Integer> items, int slots, ItemFacts facts) {
        Map<String, Integer> part = new LinkedHashMap<>();
        int left = slots;
        for (Map.Entry<String, Integer> e : items.entrySet()) {
            if (left <= 0) break;
            int stack = facts.stackSize(e.getKey());
            int n = Math.min(e.getValue(), left * stack);
            part.put(e.getKey(), n);
            left -= Math.ceilDiv(n, stack);
        }
        return part;
    }

    /**
     * What of {@code want}, in order, the body can actually take: first the room left in stacks it
     * holds, then its free slots. A {@link #load} cannot know slots that kept items fill, so a
     * withdraw is sized again here and the body is never asked for more than fits.
     */
    public static Map<String, Integer> fitFree(Map<String, Integer> want, Inventory held, ItemFacts facts) {
        Map<String, Integer> out = new LinkedHashMap<>();
        int free = held.freeSlots();
        for (Map.Entry<String, Integer> e : want.entrySet()) {
            int stack = facts.stackSize(e.getKey());
            int topUp = (stack - held.count(e.getKey()) % stack) % stack;
            int n = Math.min(e.getValue(), topUp + free * stack);
            if (n <= 0) continue;
            out.put(e.getKey(), n);
            free -= Math.max(0, Math.ceilDiv(n - topUp, stack));
        }
        return out;
    }

    /** Port of _withdraw_plan over containers in their given order. */
    public static List<Visit> withdrawPlan(Map<String, Integer> needed, Inventory held,
                                           Map<Cell, Map<String, Integer>> containers, boolean delta) {
        Map<String, Integer> have = new TreeMap<>(held.counts());
        Map<String, Integer> target = new LinkedHashMap<>();
        needed.forEach((i, n) -> target.put(i, delta ? have.getOrDefault(i, 0) + n : n));
        List<Visit> visits = new ArrayList<>();
        containers.forEach((cell, contents) -> {
            Map<String, Integer> take = new LinkedHashMap<>();
            contents.forEach((item, n) -> {
                Integer goal = target.get(item);
                if (goal != null && n > 0 && goal > have.getOrDefault(item, 0)) {
                    take.put(item, Math.min(n, goal - have.getOrDefault(item, 0)));
                }
            });
            if (take.isEmpty()) return;
            visits.add(new Visit(cell, take));
            take.forEach((item, n) -> have.merge(item, n, Integer::sum));
        });
        return visits;
    }

    /** Port of _food_topup: {best stored food: what brings carried food to FOOD_KEEP}, or empty. */
    public static Map<String, Integer> foodTopup(Inventory held, Map<String, Integer> stored, ItemFacts facts) {
        int carried = held.counts().entrySet().stream().filter(e -> facts.isFood(e.getKey()))
            .mapToInt(Map.Entry::getValue).sum();
        int short_ = FOOD_KEEP - carried;
        // Nutrition first, the item id breaks ties (as Python's max over (nutrition, id)).
        String best = null;
        for (var e : stored.entrySet()) {
            String item = e.getKey();
            if (!facts.isFood(item) || e.getValue() <= 0) continue;
            if (best == null || facts.nutrition(item) > facts.nutrition(best)
                || (facts.nutrition(item) == facts.nutrition(best) && item.compareTo(best) > 0)) {
                best = item;
            }
        }
        if (short_ <= 0 || best == null) return Map.of();
        return Map.of(best, Math.min(short_, stored.get(best)));
    }

    /**
     * Port of _scaffold_topup: the scaffolding to take from the chests, refilling to {@code share} once the body holds
     * under half of it. Python ran one body, whose share was SCAFFOLD_CARRY; several bodies split what there is
     * ({@link #scaffoldShare}), so the first at the chest does not take it all.
     */
    public static Map<String, Integer> scaffoldTopup(Inventory held, int inChests, int share) {
        int carried = held.count(ItemIds.SCAFFOLDING);
        if (share <= 0 || carried * 2 >= share || inChests <= 0) return Map.of();
        int take = Math.min(share - carried, inChests);
        return take > 0 ? Map.of(ItemIds.SCAFFOLDING, take) : Map.of();
    }

    /** One body's share of the crew's scaffolding (in the chests and carried): an even split, at most SCAFFOLD_CARRY. */
    public static int scaffoldShare(int total, int bodies) {
        if (bodies <= 0 || total <= 0) return 0;
        return Math.min(SCAFFOLD_CARRY, (total + bodies - 1) / bodies);
    }

    /** Port of junk: what may be put away (not wanted, not essential; dirt only with stowDirt). */
    public static Map<String, Integer> junk(Map<String, Integer> inventory, Map<String, Integer> wanted,
                                            ItemFacts facts, boolean stowDirt) {
        Map<String, Integer> out = new LinkedHashMap<>();
        inventory.forEach((item, n) -> {
            if (n > 0 && !wanted.containsKey(item) && !Items.essential(item, facts)) out.put(item, n);
        });
        // Dirt is scaffold (so never junk above): it goes only beyond what the build places.
        int extra = inventory.getOrDefault(ItemIds.DIRT, 0) - wanted.getOrDefault(ItemIds.DIRT, 0);
        if (stowDirt && extra > 0) out.put(ItemIds.DIRT, extra);
        return out;
    }
}
