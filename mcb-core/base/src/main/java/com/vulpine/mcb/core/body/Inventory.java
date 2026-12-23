package com.vulpine.mcb.core.body;

import com.vulpine.mcb.core.item.ItemKey;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;

/**
 * What a body carries: item id to count (sorted, no zero entries) and its free slots.
 *
 * @param uses for items that wear (tools, weapons): the uses each piece has left, most first. A body
 *     that does not know the wear of what it carries leaves this empty
 * @param offhand what the off hand holds (a worn shield, a totem), or null when it is empty or not known. It is not
 *     part of {@code counts}, {@code uses}, {@code stacks} or {@code freeSlots}: those are the bag, the stock a job may spend
 */
public record Inventory(Map<String, Integer> counts, int freeSlots, Map<String, List<Integer>> uses, List<Stack> stacks,
        Stack offhand) {
    /** The game's slot number for the off hand. */
    public static final int OFFHAND_SLOT = 40;

    /**
     * One occupied slot: what a body reads to choose food and potions. {@code potion} (a registry id, null when it
     * names none) and {@code effects} are set for a potion, a splash or lingering one and a tipped arrow.
     *
     * @param enchantments what the stack is enchanted with: registry id (such as {@code minecraft:loyalty}) to level.
     *     Empty when it carries none; an immutable copy
     * @param variant the data part of its {@link ItemKey}; empty for a plain item
     * @param left the uses left in it, 0 for what does not wear or is not known
     */
    public record Stack(int slot, String item, int count, String potion, List<Vitals.Effect> effects,
            Map<String, Integer> enchantments, String variant, int left) {
        public Stack {
            effects = effects == null ? List.of() : List.copyOf(effects);
            enchantments = enchantments == null ? Map.of() : Map.copyOf(enchantments);
        }

        /** A stack with no data that sets it apart, or none known. */
        public Stack(int slot, String item, int count, String potion, List<Vitals.Effect> effects,
                Map<String, Integer> enchantments) {
            this(slot, item, count, potion, effects, enchantments, "", 0);
        }

        /** Its {@link ItemKey}. */
        public String key() {
            return item + variant;
        }

        /** A stack with no enchantments. */
        public Stack(int slot, String item, int count, String potion, List<Vitals.Effect> effects) {
            this(slot, item, count, potion, effects, Map.of());
        }

        /** A stack that holds no potion and no enchantment. */
        public Stack(int slot, String item, int count) {
            this(slot, item, count, null, List.of());
        }

        /** The level of one enchantment, 0 when the stack does not carry it. */
        public int level(String enchantment) {
            return enchantments.getOrDefault(enchantment, 0);
        }
    }

    public Inventory {
        if (freeSlots < 0) throw new IllegalArgumentException("free slots < 0: " + freeSlots);
        SortedMap<String, Integer> sorted = new TreeMap<>();
        counts.forEach((item, n) -> {
            if (n < 0) throw new IllegalArgumentException("negative count for " + item + ": " + n);
            if (n > 0) sorted.put(item, n);
        });
        counts = Collections.unmodifiableSortedMap(sorted);
        SortedMap<String, List<Integer>> wear = new TreeMap<>();
        uses.forEach((item, left) -> {
            if (left.isEmpty()) return;
            if (left.size() > sorted.getOrDefault(item, 0)) throw new IllegalArgumentException("wear of more " + item + " than carried: " + left);
            List<Integer> mostFirst = new ArrayList<>(left);
            mostFirst.sort(Comparator.reverseOrder());
            if (mostFirst.getLast() <= 0) throw new IllegalArgumentException("a worn out " + item + ": " + left);
            wear.put(item, Collections.unmodifiableList(mostFirst));
        });
        uses = Collections.unmodifiableSortedMap(wear);
        List<Stack> bySlot = new ArrayList<>(stacks);
        bySlot.sort(Comparator.comparingInt(Stack::slot));
        stacks = Collections.unmodifiableList(bySlot);
    }

    /** With the off hand empty or not known. */
    public Inventory(Map<String, Integer> counts, int freeSlots, Map<String, List<Integer>> uses, List<Stack> stacks) {
        this(counts, freeSlots, uses, stacks, null);
    }

    /** With no slots known. */
    public Inventory(Map<String, Integer> counts, int freeSlots, Map<String, List<Integer>> uses) {
        this(counts, freeSlots, uses, List.of());
    }

    /** With no wear known. */
    public Inventory(Map<String, Integer> counts, int freeSlots) {
        this(counts, freeSlots, Map.of());
    }

    public static Inventory empty(int freeSlots) {
        return new Inventory(Map.of(), freeSlots);
    }

    public int count(String item) {
        return counts.getOrDefault(item, 0);
    }

    public boolean has(String item, int n) {
        return count(item) >= n;
    }

    /** Whether the body has {@code item} at all: in the bag or already in the off hand. */
    public boolean holds(String item) {
        return count(item) > 0 || offhand != null && offhand.item().equals(item);
    }

    /**
     * The same with the stacks of {@code wanted} item keys counted, listed and worn under those keys instead of their
     * id: a job that has a place for a named stone does not spend it as a stone.
     */
    public Inventory keyed(Set<String> wanted) {
        Map<String, Integer> exact = new TreeMap<>();
        for (Stack s : stacks) if (!s.variant().isEmpty() && wanted.contains(s.key())) exact.merge(s.key(), s.count(), Integer::sum);
        if (exact.isEmpty()) return this;
        Map<String, List<Integer>> wear = new TreeMap<>();
        uses.forEach((item, left) -> wear.put(item, new ArrayList<>(left)));
        List<Stack> named = new ArrayList<>();
        for (Stack s : stacks) {
            if (!exact.containsKey(s.key())) {
                named.add(s);
                continue;
            }
            named.add(new Stack(s.slot(), s.key(), s.count(), s.potion(), s.effects(), s.enchantments(), "", s.left()));
            if (s.left() > 0 && wear.getOrDefault(s.item(), List.of()).remove((Object) s.left())) {
                wear.computeIfAbsent(s.key(), k -> new ArrayList<>()).add(s.left());
            }
        }
        return new Inventory(ItemKey.split(counts, exact, wanted), freeSlots, wear, named, offhand);
    }

    /** The uses left in each piece of {@code item}, most first; empty for what does not wear or is not known. */
    public List<Integer> uses(String item) {
        return uses.getOrDefault(item, List.of());
    }

    /** The uses left in all pieces of {@code item} together. */
    public int usesLeft(String item) {
        int n = 0;
        for (int left : uses(item)) n += left;
        return n;
    }
}
