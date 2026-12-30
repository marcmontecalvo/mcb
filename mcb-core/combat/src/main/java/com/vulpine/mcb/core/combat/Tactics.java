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
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Combat technique: which tactic and weapon for which target (pure). This picks the tactic; the mod's fight op carries
 * it out tick by tick (crit timing, cooldowns, aim). Weapon numbers are in {@link Weapons}: a weapon is ranked by what
 * its hit does to this target, with its enchantments and against the target's armor.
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

        /** The same bow kept away with, running from everyone who comes after the shooter ({@link Kite}); any other plan as it is. */
        public Plan kept() {
            if (tactic == null || tactic.style() != Style.SNIPE) return this;
            return new Plan(weapon, new Tactic(Style.KITE, false, tactic.sweep(), tactic.keepMin(), tactic.keepMax(), tactic.melee(), tactic.noGaze()));
        }
    }

    /**
     * What is held, read against one target: how many of each, the wear of each, and the enchantments of the better-
     * enchanted stack of each weapon (the one worth wielding against this foe). Every hit a choice weighs comes from here.
     *
     * @param shield whether there is a shield to fight behind, in the bag or already on the arm
     */
    private record Kit(Map<String, Integer> counts, Map<String, List<Integer>> wear, Map<String, Map<String, Integer>> enchants,
                       Foe foe, boolean shield) {
        static Kit of(Inventory inventory, Foe foe) {
            Map<String, Map<String, Integer>> best = new HashMap<>();
            for (Inventory.Stack s : inventory.stacks()) {
                Weapon w = Weapons.ALL.get(s.item());
                if (w == null || s.enchantments().isEmpty()) continue;
                Map<String, Integer> have = best.get(s.item());
                if (have == null || Weapons.hit(w, s.enchantments(), foe) > Weapons.hit(w, have, foe)) best.put(s.item(), s.enchantments());
            }
            return new Kit(inventory.counts(), inventory.uses(), best, foe, inventory.holds(SHIELD));
        }

        Kit without(String item) {
            Map<String, Integer> others = new HashMap<>(counts);
            others.remove(item);
            return new Kit(others, wear, enchants, foe, shield);
        }

        Map<String, Integer> on(Weapon w) {
            return enchants.getOrDefault(w.item(), Map.of());
        }

        double hit(Weapon w) {
            return Weapons.hit(w, on(w), foe);
        }

        int hits(Weapon w, double health) {
            return Weapons.hitsToKill(w, on(w), foe, health);
        }

        int plainHits(Weapon w, double health) {
            return Weapons.plainHitsToKill(w, on(w), foe, health);
        }

        /** Ticks from the first full-strength hit to the kill: the first lands on arrival, then each waits a cycle. */
        double killTicks(Weapon w, double health) {
            return (hits(w, health) - 1) * w.cycle();
        }

        double dps(Weapon w) {
            return hit(w) / w.cycle();
        }
    }

    /** The first style in the target's profile that the held weapons allow; worn pieces come from the inventory. */
    public static Plan tactic(String target, Inventory inventory, boolean loyal) {
        return tactic(Foe.of(target), inventory, loyal);
    }

    /** As {@link #tactic(String, Inventory, boolean)}, weighing each weapon against the foe's armor too. */
    public static Plan tactic(Foe foe, Inventory inventory, boolean loyal) {
        return tactic(foe, inventory, loyal, Scene.NONE);
    }

    /** As {@link #tactic(Foe, Inventory, boolean)}, with the room to be lifted that a mace smash needs. */
    public static Plan tactic(Foe foe, Inventory inventory, boolean loyal, Scene scene) {
        Profile profile = Profiles.of(foe.type());
        Plan chosen = firstStep(profile.steps(), Kit.of(inventory, foe), loyal, scene);
        if (chosen == null) return AVOID;
        if (!profile.noGaze()) return chosen;
        Tactic t = chosen.tactic();
        return new Plan(chosen.weapon(), new Tactic(t.style(), t.crit(), t.sweep(), t.keepMin(), t.keepMax(), t.melee(), true, t.lift()));
    }

    /** The first style for a target already on the body: nothing that needs room to shoot or throw. */
    public static Plan upClose(Foe foe, Inventory inventory, Scene scene) {
        List<Step> steps = Profiles.of(foe.type()).steps().stream().filter(s -> s != Step.SNIPE && s != Step.THROW).toList();
        Plan chosen = firstStep(steps, Kit.of(inventory, foe), false, scene);
        return chosen == null ? AVOID : chosen;
    }

    /** Whether anything held fights a common mob: a blade, a bow with arrows, a trident that comes back. */
    public static boolean armed(Inventory inventory) {
        return !tactic("minecraft:zombie", inventory, loyal(inventory)).avoids();
    }

    /**
     * Whether a carried trident has Loyalty: only such a one is thrown, since it comes back. Read from the inventory's
     * slots; an inventory that reports none (counts only) has no Loyalty to read.
     */
    public static boolean loyal(Inventory inventory) {
        for (Inventory.Stack s : inventory.stacks()) {
            if (TRIDENT.equals(s.item()) && s.level(LOYALTY) > 0) return true;
        }
        return false;
    }

    /** Bare hands: what a commanded attack falls back to with nothing to wield. */
    public static Plan fists() {
        return new Plan(null, tac(Style.MELEE, false, false));
    }

    /**
     * The tactic for a foe the body cannot get away from: the guard's own when a held weapon suits it, else the best melee
     * weapon, tool or bare hands, whichever is the first held.
     */
    public static Plan cornered(Foe foe, Inventory inventory, boolean loyal, Scene scene) {
        Plan plan = tactic(foe, inventory, loyal, scene);
        if (!plan.avoids()) return plan;
        Plan melee = step(Step.MELEE, Kit.of(inventory, foe), scene);
        if (melee != null) return melee;
        Profile profile = Profiles.of(foe.type());
        Style style = profile.steps().contains(Step.HIT_AND_BACK) ? Style.HIT_AND_BACK : Style.MELEE;
        return new Plan(Weapons.improvised(inventory), new Tactic(style, false, false, 0, 0, null, profile.noGaze()));
    }

    /** The tactic for a target that keeps out of melee, or empty when nothing held can reach it (no bow with arrows, no Loyalty trident). */
    public static Optional<Plan> rangedTactic(String target, Inventory inventory, boolean loyal) {
        return rangedTactic(Foe.of(target), inventory, loyal);
    }

    /** As {@link #rangedTactic(String, Inventory, boolean)}, for a foe whose armor is known. */
    public static Optional<Plan> rangedTactic(Foe foe, Inventory inventory, boolean loyal) {
        if (Profiles.neverEngaged(foe.type())) return Optional.empty();
        return Optional.ofNullable(firstStep(RANGED_STEPS, Kit.of(inventory, foe), loyal, Scene.NONE));
    }

    /**
     * The tactic for a fight the owner ordered (an attack, an arena hunt): the guard's {@link #tactic}, except that a mob
     * the guard would avoid is fought in melee with the best weapon held, and with bare hands only when nothing is held.
     *
     * @param kiting the bot cannot close on the target, so what reaches it from range is used when held
     */
    public static Plan orderedTactic(String target, Inventory inventory, boolean loyal, boolean kiting) {
        return orderedTactic(Foe.of(target), inventory, loyal, kiting);
    }

    /** As {@link #orderedTactic(String, Inventory, boolean, boolean)}, for a foe whose armor is known. */
    public static Plan orderedTactic(Foe foe, Inventory inventory, boolean loyal, boolean kiting) {
        return orderedTactic(foe, inventory, loyal, kiting, Scene.NONE);
    }

    /** As {@link #orderedTactic(Foe, Inventory, boolean, boolean)}; a mace smashes even what the guard avoids. */
    public static Plan orderedTactic(Foe foe, Inventory inventory, boolean loyal, boolean kiting, Scene scene) {
        if (kiting) {
            Optional<Plan> ranged = rangedTactic(foe, inventory, loyal);
            if (ranged.isPresent()) return ranged.get();
        }
        Plan plan = tactic(foe, inventory, loyal, scene);
        if (!plan.avoids()) return plan;
        Kit kit = Kit.of(inventory, foe);
        Plan smash = step(Step.SMASH, kit, scene);
        if (smash != null) return smash;
        Plan melee = step(Step.MELEE, kit, scene);
        return melee != null ? melee : fists();
    }

    /**
     * The tactic for an ordered boss fight at the boss's health fraction ({@link BossPlan#UNKNOWN} when not read): the
     * ranged weapon first while the boss is in its ranged phase, else the best melee weapon held. A boss with no plan
     * is avoided.
     */
    public static Plan bossTactic(Foe foe, double healthFraction, Inventory inventory, boolean loyal) {
        return bossTactic(foe, healthFraction, inventory, loyal, false);
    }

    /** {@link #bossTactic(Foe, double, Inventory, boolean)}, told whether a dragon is perched on its portal. */
    public static Plan bossTactic(Foe foe, double healthFraction, Inventory inventory, boolean loyal, boolean perched) {
        if (!BossPlan.has(foe.type())) return AVOID;
        Kit kit = Kit.of(inventory, foe);
        if (BossPlan.phase(foe.type(), healthFraction, perched) == BossPlan.Phase.RANGED) {
            Plan ranged = firstStep(RANGED_STEPS, kit, loyal, Scene.NONE);
            if (ranged != null) return ranged;
        }
        Plan melee = step(Step.MELEE, kit, Scene.NONE);
        return melee != null ? melee : fists();
    }

    /**
     * The tactic for a named weapon (the owner's order), or empty when it is not held (a bow also needs arrows). The weapon
     * decides the style: a bow snipes (a held swing weapon backs it up close in), a spear charges, a Loyalty trident is
     * thrown, a sword, axe or other trident swings for crits, and any other item is a plain hit.
     */
    public static Optional<Plan> forcedTactic(String weapon, String target, Inventory inventory, boolean loyal) {
        return forcedTactic(weapon, Foe.of(target), inventory, loyal);
    }

    /** As {@link #forcedTactic(String, String, Inventory, boolean)}, for a foe whose armor is known. */
    public static Optional<Plan> forcedTactic(String weapon, Foe foe, Inventory inventory, boolean loyal) {
        return forcedTactic(weapon, foe, inventory, loyal, Scene.NONE);
    }

    /** As {@link #forcedTactic(String, Foe, Inventory, boolean)}; a named mace opens with a wind-charge smash when that beats its swing. */
    public static Optional<Plan> forcedTactic(String weapon, Foe foe, Inventory inventory, boolean loyal, Scene scene) {
        Kit kit = Kit.of(inventory, foe);
        if (kit.counts().getOrDefault(weapon, 0) <= 0) return Optional.empty();
        if (weapon.equals(TRIDENT) && loyal) return Optional.ofNullable(throwPlan(kit));
        Weapon w = Weapons.ALL.get(weapon);
        if (w == null) return Optional.of(new Plan(weapon, tac(Style.MELEE, false, false)));
        if (w.kind() == Kind.BOW) {
            if (!hasArrows(kit.counts())) return Optional.empty();
            return Optional.of(snipePlan(w, kit));
        }
        if (w.kind() == Kind.SPEAR) return Optional.of(new Plan(w.item(), Tactic.LANCE));
        if (w.kind() == Kind.MACE) {
            Plan smash = smash(kit, scene, kit.killTicks(w, Profiles.health(foe.type())), false);
            if (smash != null) return Optional.of(smash);
        }
        return Optional.of(new Plan(w.item(), tac(Style.MELEE, true, true)));
    }

    /**
     * What an animal is hunted with (empty: the fist). The owner's rule: the bow while there are arrows (shot, never
     * swung); else the held weapon that kills it in the fewest ticks, then with the least wear, among those the kill does not
     * break. A piece's wear is known per piece; for one not known, any survives.
     */
    public static Optional<Weapon> huntWeapon(String target, Inventory inventory) {
        return Optional.ofNullable(huntWeapon(target, Kit.of(inventory, Foe.of(target))));
    }

    /** Ticks from a weapon's first full-strength hit to the kill, bare of enchantments and armor. */
    static double killTicks(Weapon w, double health) {
        return killTicks(w, Map.of(), Foe.of(null), health);
    }

    /** Ticks from a weapon's first full-strength hit to the kill: the first lands on arrival, then each further hit waits a cycle. */
    static double killTicks(Weapon w, Map<String, Integer> enchantments, Foe foe, double health) {
        return (Weapons.hitsToKill(w, enchantments, foe, health) - 1) * w.cycle();
    }

    /**
     * Whether a spear's charge before the swing weapon kills sooner than the swing weapon alone. Alone, its first hit lands
     * on arrival: (n - 1) cycles. After the charge the swap resets its cooldown, so each of the m swings left waits a full
     * cycle: m cycles. Measured: an iron spear before an iron sword took a zombie 3.5 s against 2.7.
     */
    static boolean chargeFirst(Weapon spear, Weapon swing, double health) {
        return chargeFirst(spear, Map.of(), swing, Map.of(), Foe.of(null), health);
    }

    /** As {@link #chargeFirst(Weapon, Weapon, double)}, with each weapon's enchantments against this foe. */
    static boolean chargeFirst(Weapon spear, Map<String, Integer> spearEnchants, Weapon swing, Map<String, Integer> swingEnchants,
            Foe foe, double health) {
        int alone = Weapons.hitsToKill(swing, swingEnchants, foe, health) - 1;
        double rest = health - Weapons.hit(spear, spearEnchants, foe);
        int after = rest <= 0 ? 0 : Weapons.hitsToKill(swing, swingEnchants, foe, rest);
        return after < alone;
    }

    /** The enchantment whose jab pushes the body forward (the mod's LungeLogic). */
    private static final String LUNGE = "minecraft:lunge";

    /**
     * Whether to open with a Lunge spear's jab before the swing weapon: the jab hits from past a sword's reach and its push
     * ends inside it. A player keeps its distance, so closing the gap is worth the swap whenever one swing would not
     * already kill. A mob walks in by itself, so there the jab must save the swing that the swap's cooldown costs.
     */
    static boolean lungeFirst(Weapon spear, Map<String, Integer> spearEnchants, Weapon swing, Map<String, Integer> swingEnchants,
            Foe foe, double health) {
        if (spearEnchants.getOrDefault(LUNGE, 0) <= 0) return false;
        int alone = Weapons.hitsToKill(swing, swingEnchants, foe, health) - 1;
        if (alone == 0) return false;
        if ("minecraft:player".equals(foe.type())) return true;
        double rest = health - Weapons.plainHit(spear, spearEnchants, foe);
        return (rest <= 0 ? 0 : Weapons.hitsToKill(swing, swingEnchants, foe, rest)) <= alone;
    }

    // --- internals ------------------------------------------------------------------

    private static Tactic tac(Style style, boolean crit, boolean sweep) {
        return new Tactic(style, crit, sweep, 0, 0, null, false);
    }

    /**
     * The first step that yields a plan. A melee step with a smash after it in the profile looks ahead: once a mace is
     * held, the mace itself is a swing weapon and the later smash step would never be reached, so a smash that beats the
     * ground kill is taken in its place.
     */
    private static Plan firstStep(List<Step> steps, Kit kit, boolean loyal, Scene scene) {
        for (int i = 0; i < steps.size(); i++) {
            Step step = steps.get(i);
            if (GROUND_STEPS.contains(step) && steps.subList(i + 1, steps.size()).contains(Step.SMASH)) {
                Plan smash = step(Step.SMASH, kit, scene);
                if (smash != null) return smash;
            }
            Plan chosen = step == Step.THROW ? (loyal ? throwPlan(kit) : null) : step(step, kit, scene);
            if (chosen != null) return chosen;
        }
        return null;
    }

    /** The steps that close in and trade blows on the ground. */
    private static final Set<Step> GROUND_STEPS = Set.of(Step.MELEE, Step.SHIELDED, Step.HIT_AND_BACK, Step.CHARGE);
    /**
     * Where the mace's blow lands inside the launch's fall: the body strikes this far above the target's feet, so the
     * fall it counts is the launch's peak less this. It strikes before it drops into the target's hits, which reach as
     * high as its head: a man-high mob's 1.95 blocks and half a tick of the fall (SmashLogic in mcb-body).
     */
    public static final double STRIKE_SLACK = 2.5;
    /** Ticks from the decision to the launch: the look down, the charge selected and thrown (to be tuned live). */
    public static final double SETUP_TICKS = 6;
    /**
     * Ticks from the launch's range to the first hit of a fight on the ground: the last steps and the crit's jump. Measured
     * on play (December 21): the kill 50 ticks after the summon, 18 of them the walk to that range and 25 the cooldowns.
     */
    public static final double SWING_LEAD_TICKS = 7;

    /** Ticks the quickest held melee weapon, mace included, takes to kill {@code health} on the flat. */
    private static double groundTicks(Kit kit, double health) {
        double best = Double.MAX_VALUE;
        for (Weapon w : held(kit, MELEE_KINDS)) best = Math.min(best, kit.killTicks(w, health));
        return best;
    }

    /**
     * The mace as an opener: a wind charge lifts the body, the mace strikes on the way down, and the quickest sword or axe
     * finishes. A mace with Wind Burst throws the body up again off each blow, and strikes on until the target is down. Of the launches there is room for, the one that ends the fight soonest: the higher one
     * strikes harder, the lower one is down again sooner. Taken only when that opener plus the finisher kills sooner
     * than {@code ground}, the ticks from the first hit on the ground to the kill. Null unless a mace is held and a launch is on offer (a wind launch needs a charge; the dive and the Riptide rise, which the scene offers only with their gear and a bucket to cushion a miss, need none), the scene has room to rise, no teammate is
     * in the splash, the fall passes the smash's minimum and a miss would leave the body at its health floor. The body
     * never walks to a ledge or builds a pillar for it.
     *
     * @param fromTheAir only a launch whose blows kill: the target is not one to stand before once the body is down
     */
    private static Plan smash(Kit kit, Scene scene, double ground, boolean fromTheAir) {
        Weapon mace = best(kit, Kind.MACE);
        if (mace == null || scene.crowded()) return null;
        boolean charge = kit.counts().getOrDefault(Scenes.WIND_CHARGE, 0) > 0;
        double health = Profiles.health(kit.foe().type());
        Weapon melee = quickest(kit.without(mace.item()), SWING_KINDS, health);
        Plan soonest = null;
        double least = SWING_LEAD_TICKS + ground;
        for (Scene.Launch launch : scene.launches()) {
            // a wind launch needs its charge; the scene offers a dive or a Riptide only with its gear and a bucket for a miss
            if (launch.lift().wind() && !charge || !scene.survivesMiss(launch)) continue;
            // the Riptide rises straight up: the target has to be under where it comes down
            if (launch.lift() == com.vulpine.mcb.core.body.FightOrder.Lift.RIPTIDE && scene.from() != null && scene.target() != null
                    && Math.hypot(scene.target().x() - scene.from().x(), scene.target().z() - scene.from().z()) > Weapons.RIPTIDE_GAP) continue;
            double fall = scene.fall(launch) - STRIKE_SLACK;
            if (fall <= Weapons.SMASH_MIN_FALL) continue;
            int air = Weapons.riseTicks(launch.peak()) + Weapons.fallTicks(scene.fall(launch));
            // the mace is drawn as the body leaves the ground, so its swing recovers over the whole flight
            double rest = health - Weapons.smashHit(mace, kit.on(mace), kit.foe(), fall, air);
            // Wind Burst: the blow throws the body up for the next; a ceiling lower than the bounce only makes that one weaker
            double bounce = Weapons.bounce(kit.on(mace));
            if (bounce - STRIKE_SLACK > Weapons.SMASH_MIN_FALL) {
                int again = Weapons.riseTicks(bounce) + Weapons.fallTicks(bounce);
                double blow = Weapons.smashHit(mace, kit.on(mace), kit.foe(), bounce - STRIKE_SLACK, again);
                for (; rest > 0 && blow > 0; rest -= blow) air += again;
            }
            if (fromTheAir && rest > 0) continue;
            // the mace finishes when it is alone, or sooner than what else is held
            Weapon finisher = melee == null || rest > 0 && finishTicks(kit, mace, rest) < finishTicks(kit, melee, rest) ? mace : melee;
            double cost = SETUP_TICKS + air + (rest <= 0 ? 0 : finishTicks(kit, finisher, rest));
            if (cost < least) {
                least = cost;
                soonest = new Plan(mace.item(), Tactic.smash(launch.lift(), finisher.item()));
            }
        }
        return soonest;
    }

    /** Ticks {@code w} takes to finish {@code rest} health on the ground after a smash: each swing waits out the reset cooldown. */
    private static double finishTicks(Kit kit, Weapon w, double rest) {
        return kit.hits(w, rest) * w.cycle();
    }

    private static boolean hasArrows(Map<String, Integer> held) {
        for (String arrow : ARROWS) if (held.getOrDefault(arrow, 0) > 0) return true;
        return false;
    }

    private static List<Weapon> held(Kit kit, Set<Kind> kinds) {
        List<Weapon> out = new ArrayList<>();
        for (Map.Entry<String, Integer> e : kit.counts().entrySet()) {
            Weapon w = Weapons.ALL.get(e.getKey());
            if (e.getValue() > 0 && w != null && kinds.contains(w.kind())) out.add(w);
        }
        return out;
    }

    private static Weapon best(Kit kit, Kind kind) {
        return held(kit, Set.of(kind)).stream()
                .max(Comparator.comparingDouble(kit::dps).thenComparing(Weapon::item)).orElse(null);
    }

    /** The held weapon that kills {@code health} soonest; a tie goes to the higher damage per second. */
    private static Weapon quickest(Kit kit, Set<Kind> kinds, double health) {
        return held(kit, kinds).stream().min(Comparator.comparingDouble((Weapon w) -> kit.killTicks(w, health))
                .thenComparingDouble(w -> -kit.dps(w)).thenComparing(Weapon::item)).orElse(null);
    }

    /** The held swing weapon that kills {@code health} in the fewest plain (uncritted) hits; a tie goes to the shorter cooldown. */
    private static Weapon fewestHits(Kit kit, Set<Kind> kinds, double health) {
        return held(kit, kinds).stream().min(Comparator.comparingInt((Weapon w) -> kit.plainHits(w, health))
                .thenComparingDouble(Weapon::cooldown).thenComparing(Weapon::item)).orElse(null);
    }

    private static Weapon huntWeapon(String target, Kit kit) {
        if (hasArrows(kit.counts())) {
            Weapon bow = best(kit, Kind.BOW);
            if (bow != null) return bow;
        }
        double health = Profiles.animalHealth(target);
        Weapon best = null;
        double[] key = null;
        for (Weapon w : held(kit, MELEE_KINDS)) {
            int hits = kit.hits(w, health);
            int spend = hits * w.wear();
            List<Integer> left = kit.wear().get(w.item());
            if (left != null && !left.isEmpty() && Collections.max(left) < spend) continue;  // this kill would break every piece of it
            double[] k = {(double) (-(hits - 1)) * w.cycle(), -spend, kit.hit(w)};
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

    private static Plan snipePlan(Weapon bow, Kit kit) {
        Weapon backup = quickest(kit, SWING_KINDS, Profiles.health(kit.foe().type()));
        if (backup == null) backup = best(kit, Kind.SPEAR);
        if (Profiles.GHAST.equals(kit.foe().type())) return new Plan(bow.item(), sky(Style.SNIPE, backup));
        return new Plan(bow.item(), snipe(bow, backup));
    }

    private static Tactic sky(Style style, Weapon backup) {
        return new Tactic(style, false, true, Weapons.SKY_KEEP[0], Weapons.SKY_KEEP[1], backup == null ? null : backup.item(), false);
    }

    /** A Loyalty trident thrown from the bow's band; while it is out, the quickest other swing weapon meets one that closes in. */
    private static Plan throwPlan(Kit kit) {
        if (kit.counts().getOrDefault(TRIDENT, 0) <= 0) return null;
        Weapon backup = quickest(kit.without(TRIDENT), SWING_KINDS, Profiles.health(kit.foe().type()));
        return new Plan(TRIDENT, new Tactic(Style.THROW, false, true, SNIPE_KEEP[0], SNIPE_KEEP[1], backup == null ? null : backup.item(), false));
    }

    private static Plan step(Step step, Kit kit, Scene scene) {
        String target = kit.foe().type();
        switch (step) {
            case SMASH -> {
                return smash(kit, scene, groundTicks(kit, Profiles.health(target)), !kit.shield() && !Profiles.metInTheOpen(target));
            }
            case SNIPE -> {
                Weapon bow = best(kit, Kind.BOW);
                if (bow == null || !hasArrows(kit.counts())) return null;
                return snipePlan(bow, kit);
            }
            case MELEE -> {
                // The spear opens from range, with a Lunge jab or its charge, and the best swing weapon takes over up
                // close, when that beats the swing weapon alone.
                Weapon spear = best(kit, Kind.SPEAR);
                double health = Profiles.health(target);
                Weapon swing = quickest(kit, SWING_KINDS, health);
                if (swing == null) return spear == null ? null : new Plan(spear.item(), Tactic.LANCE);
                if (spear != null && (lungeFirst(spear, kit.on(spear), swing, kit.on(swing), kit.foe(), health)
                        || chargeFirst(spear, kit.on(spear), swing, kit.on(swing), kit.foe(), health))) {
                    return new Plan(spear.item(), new Tactic(Style.LANCE, true, true, 0, 0, swing.item(), false));
                }
                return new Plan(swing.item(), tac(Style.MELEE, true, true));
            }
            case SHIELDED -> {
                // melee behind the off-hand shield: each strike drops it, so the swing weapon with the fewest hits
                if (!kit.shield()) return null;
                Weapon w = fewestHits(kit, SWING_KINDS, Profiles.health(target));
                return w == null ? null : new Plan(w.item(), tac(Style.MELEE, true, true));
            }
            case CHARGE -> {
                // a creeper: never handed to a swing weapon, outrun after each hit
                Weapon spear = best(kit, Kind.SPEAR);
                return spear == null ? null : new Plan(spear.item(), Tactic.LANCE);
            }
            case HIT_AND_BACK -> {
                Weapon w = fewestHits(kit, SWING_KINDS, Profiles.health(target));
                return w == null ? null : new Plan(w.item(), tac(Style.HIT_AND_BACK, false, true));
            }
            case DEFLECT -> {
                Weapon w = quickest(kit, SWING_KINDS, Profiles.health(target));  // a bare hand turns a fireball as well
                return new Plan(w == null ? null : w.item(), sky(Style.DEFLECT, null));
            }
            case HUNT -> {
                Weapon w = huntWeapon(target, kit);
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
