package com.vulpine.mcb.core.combat;

import static com.vulpine.mcb.core.combat.Weapons.ARROWS;
import static com.vulpine.mcb.core.combat.Weapons.MELEE_KINDS;
import static com.vulpine.mcb.core.combat.Weapons.SHIELD;
import static com.vulpine.mcb.core.combat.Weapons.SNIPE_KEEP;
import static com.vulpine.mcb.core.combat.Weapons.SWING_KINDS;
import static com.vulpine.mcb.core.combat.Weapons.TRIDENT;

import com.vulpine.mcb.core.body.FightOrder.Style;
import com.vulpine.mcb.core.body.FightOrder.Tactic;
import com.vulpine.mcb.core.body.Inventory;
import com.vulpine.mcb.core.combat.Profiles.Profile;
import com.vulpine.mcb.core.combat.Profiles.Step;
import com.vulpine.mcb.core.combat.Weapons.Kind;
import com.vulpine.mcb.core.combat.Weapons.Weapon;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Combat technique: which tactic and weapon for which target (pure). This picks the tactic; the mod's fight op carries
 * it out tick by tick (crit timing, cooldowns, aim). Weapon numbers are in {@link Weapons}.
 */
public final class Tactics {
    private static final String M = "minecraft:";
    public static final String LOYALTY = M + "loyalty";
    /** What a target the bot cannot close on is fought with, best first. */
    public static final List<Step> RANGED_STEPS = List.of(Step.SNIPE, Step.THROW);
    /** Never engaged: no weapon, no tactic. */
    public static final Plan AVOID = new Plan(null, null);

    private Tactics() {
    }

    /**
     * What to fight with and how.
     *
     * @param weapon item id to wield, or null for bare hands
     * @param tactic how to fight, or null when the target is to be avoided
     */
    public record Plan(String weapon, Tactic tactic) {
        public boolean avoids() {
            return tactic == null;
        }
    }

    /** A carried stack as the body's inventory rows report it: the item and its enchantments by id. */
    public record Stack(String item, Map<String, Integer> enchantments) {
    }

    /** The first style in the target's profile that the held weapons allow; worn pieces come from the inventory. */
    public static Plan tactic(String target, Inventory inventory, boolean loyal) {
        Profile profile = Profiles.of(target);
        Plan chosen = firstStep(profile.steps(), target, inventory, loyal);
        if (chosen == null) return AVOID;
        if (!profile.noGaze()) return chosen;
        Tactic t = chosen.tactic();
        return new Plan(chosen.weapon(), new Tactic(t.style(), t.crit(), t.sweep(), t.keepMin(), t.keepMax(), t.melee(), true));
    }

    /** Whether a carried trident has Loyalty: only such a one is thrown, since it comes back. */
    public static boolean loyal(Collection<Stack> stacks) {
        for (Stack s : stacks) {
            if (TRIDENT.equals(s.item()) && s.enchantments().getOrDefault(LOYALTY, 0) > 0) return true;
        }
        return false;
    }

    /** Bare hands: what a commanded attack falls back to with nothing to wield. */
    public static Plan fists() {
        return new Plan(null, tac(Style.MELEE, false, false));
    }

    /** The tactic for a target that keeps out of melee, or empty when nothing held can reach it (no bow with arrows, no Loyalty trident). */
    public static Optional<Plan> rangedTactic(String target, Inventory inventory, boolean loyal) {
        if (Profiles.neverEngaged(target)) return Optional.empty();
        return Optional.ofNullable(firstStep(RANGED_STEPS, target, inventory, loyal));
    }

    /**
     * The tactic for a fight the owner ordered (an attack, an arena hunt): the guard's {@link #tactic}, except that a mob
     * the guard would avoid is fought in melee with the best weapon held, and with bare hands only when nothing is held.
     *
     * @param kiting the bot cannot close on the target, so what reaches it from range is used when held
     */
    public static Plan orderedTactic(String target, Inventory inventory, boolean loyal, boolean kiting) {
        if (kiting) {
            Optional<Plan> ranged = rangedTactic(target, inventory, loyal);
            if (ranged.isPresent()) return ranged.get();
        }
        Plan plan = tactic(target, inventory, loyal);
        if (!plan.avoids()) return plan;
        Plan melee = step(Step.MELEE, inventory.counts(), inventory.uses(), target);
        return melee != null ? melee : fists();
    }

    /**
     * The tactic for a named weapon (the owner's order), or empty when it is not held (a bow also needs arrows). The weapon
     * decides the style: a bow snipes (a held swing weapon backs it up close in), a spear charges, a Loyalty trident is
     * thrown, a sword, axe or other trident swings for crits, and any other item is a plain hit.
     */
    public static Optional<Plan> forcedTactic(String weapon, String target, Inventory inventory, boolean loyal) {
        Map<String, Integer> held = inventory.counts();
        if (held.getOrDefault(weapon, 0) <= 0) return Optional.empty();
        if (weapon.equals(TRIDENT) && loyal) return Optional.ofNullable(throwPlan(held, target));
        Weapon w = Weapons.ALL.get(weapon);
        if (w == null) return Optional.of(new Plan(weapon, tac(Style.MELEE, false, false)));
        if (w.kind() == Kind.BOW) {
            if (!hasArrows(held)) return Optional.empty();
            return Optional.of(snipePlan(w, held, target));
        }
        if (w.kind() == Kind.SPEAR) return Optional.of(new Plan(w.item(), Tactic.LANCE));
        return Optional.of(new Plan(w.item(), tac(Style.MELEE, true, true)));
    }

    /**
     * What an animal is hunted with (empty: the fist). The owner's rule: the bow while there are arrows (shot, never
     * swung); else the held weapon that kills it in the fewest ticks, then with the least wear, among those the kill does not
     * break. A piece's wear is known per piece; for one not known, any survives.
     */
    public static Optional<Weapon> huntWeapon(String target, Inventory inventory) {
        return Optional.ofNullable(huntWeapon(target, inventory.counts(), inventory.uses()));
    }

    /** Ticks from a weapon's first full-strength hit to the kill: the first lands on arrival, then each further hit waits a cycle. */
    static double killTicks(Weapon w, double health) {
        return (w.hitsToKill(health) - 1) * w.cycle();
    }

    /**
     * Whether a spear's charge before the swing weapon kills sooner than the swing weapon alone. Alone, its first hit lands
     * on arrival: (n - 1) cycles. After the charge the swap resets its cooldown, so each of the m swings left waits a full
     * cycle: m cycles. Measured: an iron spear before an iron sword took a zombie 3.5 s against 2.7.
     */
    static boolean chargeFirst(Weapon spear, Weapon swing, double health) {
        int alone = swing.hitsToKill(health) - 1;
        double rest = health - spear.hit();
        int after = rest <= 0 ? 0 : swing.hitsToKill(rest);
        return after < alone;
    }

    // --- internals ------------------------------------------------------------------

    private static Tactic tac(Style style, boolean crit, boolean sweep) {
        return new Tactic(style, crit, sweep, 0, 0, null, false);
    }

    private static Plan firstStep(List<Step> steps, String target, Inventory inventory, boolean loyal) {
        Map<String, Integer> held = inventory.counts();
        for (Step step : steps) {
            Plan chosen = step == Step.THROW ? (loyal ? throwPlan(held, target) : null) : step(step, held, inventory.uses(), target);
            if (chosen != null) return chosen;
        }
        return null;
    }

    private static boolean hasArrows(Map<String, Integer> held) {
        for (String arrow : ARROWS) if (held.getOrDefault(arrow, 0) > 0) return true;
        return false;
    }

    private static List<Weapon> held(Map<String, Integer> held, Set<Kind> kinds) {
        List<Weapon> out = new ArrayList<>();
        for (Map.Entry<String, Integer> e : held.entrySet()) {
            Weapon w = Weapons.ALL.get(e.getKey());
            if (e.getValue() > 0 && w != null && kinds.contains(w.kind())) out.add(w);
        }
        return out;
    }

    private static Weapon best(Map<String, Integer> held, Kind kind) {
        return held(held, Set.of(kind)).stream()
                .max(Comparator.comparingDouble(Weapon::dps).thenComparing(Weapon::item)).orElse(null);
    }

    /** The held weapon that kills {@code health} soonest; a tie goes to the higher damage per second. */
    private static Weapon quickest(Map<String, Integer> held, Set<Kind> kinds, double health) {
        return held(held, kinds).stream().min(Comparator.comparingDouble((Weapon w) -> killTicks(w, health))
                .thenComparingDouble(w -> -w.dps()).thenComparing(Weapon::item)).orElse(null);
    }

    /** The held swing weapon that kills {@code health} in the fewest plain (uncritted) hits; a tie goes to the shorter cooldown. */
    private static Weapon fewestHits(Map<String, Integer> held, Set<Kind> kinds, double health) {
        return held(held, kinds).stream().min(Comparator.comparingInt((Weapon w) -> (int) Math.ceil(health / w.damage() - 1e-9))
                .thenComparingDouble(Weapon::cooldown).thenComparing(Weapon::item)).orElse(null);
    }

    private static Weapon huntWeapon(String target, Map<String, Integer> held, Map<String, List<Integer>> wear) {
        if (hasArrows(held)) {
            Weapon bow = best(held, Kind.BOW);
            if (bow != null) return bow;
        }
        double health = Profiles.animalHealth(target);
        Weapon best = null;
        double[] key = null;
        for (Weapon w : held(held, MELEE_KINDS)) {
            int hits = w.hitsToKill(health);
            int spend = hits * w.wear();
            List<Integer> left = wear.get(w.item());
            if (left != null && !left.isEmpty() && Collections.max(left) < spend) continue;  // this kill would break every piece of it
            double[] k = {(double) (-(hits - 1)) * w.cycle(), -spend, w.hit()};
            // the item id settles an exact tie
            if (key == null || compare(k, w.item(), key, best.item()) > 0) {
                best = w;
                key = k;
            }
        }
        return best;
    }

    private static int compare(double[] a, String itemA, double[] b, String itemB) {
        for (int i = 0; i < a.length; i++) {
            int c = Double.compare(a[i] == 0 ? 0.0 : a[i], b[i] == 0 ? 0.0 : b[i]);
            if (c != 0) return c;
        }
        return itemA.compareTo(itemB);
    }

    private static Tactic snipe(Weapon bow, Weapon backup) {
        return new Tactic(Style.SNIPE, false, true, SNIPE_KEEP[0], SNIPE_KEEP[1], backup == null ? null : backup.item(), false);
    }

    private static Plan snipePlan(Weapon bow, Map<String, Integer> held, String target) {
        Weapon backup = quickest(held, SWING_KINDS, Profiles.health(target));
        if (backup == null) backup = best(held, Kind.SPEAR);
        return new Plan(bow.item(), snipe(bow, backup));
    }

    /** A Loyalty trident thrown from the bow's band; while it is out, the quickest other swing weapon meets one that closes in. */
    private static Plan throwPlan(Map<String, Integer> held, String target) {
        if (held.getOrDefault(TRIDENT, 0) <= 0) return null;
        Map<String, Integer> others = new HashMap<>(held);
        others.remove(TRIDENT);
        Weapon backup = quickest(others, SWING_KINDS, Profiles.health(target));
        return new Plan(TRIDENT, new Tactic(Style.THROW, false, true, SNIPE_KEEP[0], SNIPE_KEEP[1], backup == null ? null : backup.item(), false));
    }

    private static Plan step(Step step, Map<String, Integer> held, Map<String, List<Integer>> wear, String target) {
        switch (step) {
            case SNIPE -> {
                Weapon bow = best(held, Kind.BOW);
                if (bow == null || !hasArrows(held)) return null;
                return snipePlan(bow, held, target);
            }
            case MELEE -> {
                // The spear's charge opens from range and the best swing weapon takes over up close, when that kills
                // sooner than the swing weapon alone.
                Weapon spear = best(held, Kind.SPEAR);
                double health = Profiles.health(target);
                Weapon swing = quickest(held, SWING_KINDS, health);
                if (swing == null) return spear == null ? null : new Plan(spear.item(), Tactic.LANCE);
                if (spear != null && chargeFirst(spear, swing, health)) {
                    return new Plan(spear.item(), new Tactic(Style.LANCE, true, true, 0, 0, swing.item(), false));
                }
                return new Plan(swing.item(), tac(Style.MELEE, true, true));
            }
            case SHIELDED -> {
                // melee behind the off-hand shield: each strike drops it, so the swing weapon with the fewest hits
                if (held.getOrDefault(SHIELD, 0) <= 0) return null;
                Weapon w = fewestHits(held, SWING_KINDS, Profiles.health(target));
                return w == null ? null : new Plan(w.item(), tac(Style.MELEE, true, true));
            }
            case CHARGE -> {
                // a creeper: never handed to a swing weapon, outrun after each hit
                Weapon spear = best(held, Kind.SPEAR);
                return spear == null ? null : new Plan(spear.item(), Tactic.LANCE);
            }
            case HIT_AND_BACK -> {
                Weapon w = fewestHits(held, SWING_KINDS, Profiles.health(target));
                return w == null ? null : new Plan(w.item(), tac(Style.HIT_AND_BACK, false, true));
            }
            case HUNT -> {
                Weapon w = huntWeapon(target, held, wear);
                if (w != null && w.kind() == Kind.BOW) {
                    return new Plan(w.item(), new Tactic(Style.SNIPE, false, true, Weapons.HUNT_KEEP[0], Weapons.HUNT_KEEP[1], null, false));
                }
                if (w != null && w.kind() == Kind.SPEAR) return new Plan(w.item(), Tactic.LANCE);
                return new Plan(w == null ? null : w.item(), tac(Style.HUNT, w == null || w.crits(), false));
            }
            default -> throw new IllegalArgumentException("unknown combat style: " + step);
        }
    }
}
