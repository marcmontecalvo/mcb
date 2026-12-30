package com.vulpine.mcb.body;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * What the body wears (pure; BodyGear reads the game's items into Pieces): the best armor it
 * carries in each armor slot, and a shield in the off hand. A worn piece at least as good stays
 * on, and an off hand holding something that is not gear (a totem, a torch) is left alone.
 * Docs: docs/COMBAT.md, "Shields and armor".
 */
final class GearLogic {
    private GearLogic() {}

    enum Slot { HEAD, CHEST, LEGS, FEET, OFFHAND }

    /** What a piece's wearer is up against: each protection enchantment soaks only its own kind of damage. */
    enum Threat { GENERAL, FIRE, EXPLOSION, PROJECTILE, FALL }

    /** The threat a name means (an op field); anything else is GENERAL. */
    static Threat threatOf(String name) {
        if (name == null) return Threat.GENERAL;
        try { return Threat.valueOf(name.toUpperCase(java.util.Locale.ROOT)); } catch (IllegalArgumentException e) { return Threat.GENERAL; }
    }

    /**
     * An inventory index (worn pieces: any), its slot, and what makes it better: armor, toughness,
     * its enchantments (registry id to level) and uses left.
     */
    record Piece(int index, String item, Slot slot, double armor, double toughness, Map<String, Integer> enchants, int left) {
        /** A piece whose only enchantment is Protection `protection` (0: none). */
        Piece(int index, String item, Slot slot, double armor, double toughness, int protection, int left) {
            this(index, item, slot, armor, toughness,
                    protection > 0 ? Map.of("minecraft:protection", protection) : Map.of(), left);
        }

        int level(String id) { return enchants.getOrDefault("minecraft:" + id, 0); }
    }

    /** Put the piece at inventory index `from` on in `to` (what was there goes back in its place). */
    record Move(int from, Slot to) {}

    /**
     * The enchantment protection factor a piece adds against `threat` (vanilla: Protection 1 a level
     * against everything but starvation and the void; Fire, Blast and Projectile Protection 2 a level
     * against their own kind; Feather Falling 3 a level against a fall).
     */
    static int epf(Piece p, Threat threat) {
        int sum = p.level("protection");
        switch (threat) {
            case FIRE -> sum += 2 * p.level("fire_protection");
            case EXPLOSION -> sum += 2 * p.level("blast_protection");
            case PROJECTILE -> sum += 2 * p.level("projectile_protection");
            case FALL -> sum += 3 * p.level("feather_falling");
            default -> { }
        }
        return sum;
    }

    /** Uses left, stretched by Unbreaking (a level L keeps the item through L+1 times the hits). */
    private static long life(Piece p) { return (long) p.left() * (1 + p.level("unbreaking")); }

    private static Comparator<Piece> rank(Threat threat) {
        return Comparator.comparingDouble(Piece::armor).thenComparingDouble(Piece::toughness)
                .thenComparingInt((Piece p) -> epf(p, threat)).thenComparingLong(GearLogic::life);
    }

    /** Whether `a` is worth wearing over `b`. */
    static boolean better(Piece a, Piece b) { return better(a, b, Threat.GENERAL); }

    /** Whether `a` is worth wearing over `b` against `threat`. */
    static boolean better(Piece a, Piece b, Threat threat) { return rank(threat).compare(a, b) > 0; }

    /**
     * The armor points the worn pieces give (the ARMOR attribute once the body next ticks: LivingEntity
     * applies an equipment change's modifiers then, so getArmorValue right after a wear is stale).
     */
    static double armor(java.util.Collection<Piece> worn) {
        double sum = 0;
        for (var p : worn) sum += p.armor();
        return sum;
    }

    /** A piece that belongs in its slot: armor with armor points, or a shield in the off hand. */
    private static boolean wearable(Piece p) { return p.slot() == Slot.OFFHAND || p.armor() > 0; }

    /**
     * The moves that dress the body: for each slot, the best carried piece when it beats what is
     * worn there. `otherHeld`: slots holding something that is not gear, never emptied.
     */
    static List<Move> plan(List<Piece> carried, Map<Slot, Piece> worn, Set<Slot> otherHeld) {
        return plan(carried, worn, otherHeld, Threat.GENERAL);
    }

    /** As above, weighing each piece's enchantments against `threat`. */
    static List<Move> plan(List<Piece> carried, Map<Slot, Piece> worn, Set<Slot> otherHeld, Threat threat) {
        return plan(carried, worn, otherHeld, threat, false);
    }

    /**
     * As above; {@code piglins}: among them, so one piece worn is gold when any is carried (they leave a player in gold
     * be). It is the one that costs the least armor.
     */
    static List<Move> plan(List<Piece> carried, Map<Slot, Piece> worn, Set<Slot> otherHeld, Threat threat, boolean piglins) {
        var moves = best(carried, worn, otherHeld, threat);
        if (!piglins) return moves;
        var on = new java.util.EnumMap<Slot, Piece>(Slot.class);
        on.putAll(worn);
        for (var m : moves) for (var p : carried) if (p.index() == m.from()) on.put(m.to(), p);
        if (on.values().stream().anyMatch(GearLogic::gold)) return moves;
        Piece pick = null;
        double least = 0;
        for (var p : java.util.stream.Stream.concat(worn.values().stream(), carried.stream()).filter(GearLogic::gold).toList()) {
            if (otherHeld.contains(p.slot())) continue;
            var instead = on.get(p.slot());
            double cost = instead == null ? -p.armor() : instead.armor() + instead.toughness() + epf(instead, threat) - p.armor() - epf(p, threat);
            if (pick == null || cost < least) { pick = p; least = cost; }
        }
        if (pick == null) return moves;
        var gold = pick;
        var out = new ArrayList<>(moves.stream().filter(m -> m.to() != gold.slot()).toList());
        if (worn.get(gold.slot()) != gold) out.add(new Move(gold.index(), gold.slot()));
        return out;
    }

    private static boolean gold(Piece p) { return p.slot() != Slot.OFFHAND && p.item().startsWith("minecraft:golden_"); }

    private static List<Move> best(List<Piece> carried, Map<Slot, Piece> worn, Set<Slot> otherHeld, Threat threat) {
        var moves = new ArrayList<Move>();
        for (var slot : Slot.values()) {
            if (otherHeld.contains(slot)) continue;
            Piece best = null;
            for (var p : carried)
                if (p.slot() == slot && wearable(p) && (best == null || better(p, best, threat))) best = p;
            if (best == null) continue;
            var on = worn.get(slot);
            if (on == null || better(best, on, threat)) moves.add(new Move(best.index(), slot));
        }
        return moves;
    }

    static String slotName(Slot slot) { return slot.name().toLowerCase(java.util.Locale.ROOT); }
}
