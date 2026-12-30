package com.vulpine.mcb.core.combat;

import com.vulpine.mcb.core.body.Inventory;
import com.vulpine.mcb.core.world.Armor;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * The weapons the bot fights with and their numbers, from the 26.3 bytecode (docs/COMBAT_MECHANICS_26.3.md).
 */
public final class Weapons {
    private static final String M = "minecraft:";

    /** Base damage multiplier of a falling, non-sprinting strike. */
    public static final double CRIT = 1.5;
    /** Ticks from one jump to the next: crits cannot come faster. */
    public static final int CRIT_CYCLE = 12;
    /**
     * A spear's charge (the mod's lance) hits 2.0 to 4.5 from the eye for 1 + floor(relative b/s x the tier's
     * multiplier): a ground sprint at a still target is 5.6 b/s.
     */
    public static final double CHARGE_SPEED = 5.6;
    /** A pass: the 10-tick contact cooldown and the closing in again after the knockback. */
    public static final int CHARGE_CYCLE = 20;
    /** Outside a skeleton's comfort, inside its 15-block range: {near, far}. */
    public static final double[] SNIPE_KEEP = {8.0, 15.0};
    /** A ghast is shot from where the body stands, as far as a fight reaches: {near, far}. */
    public static final double[] SKY_KEEP = {8.0, 30.0};
    /** An animal never fights back: shoot it from wherever, closing in past 8 blocks: {near, far}. */
    public static final double[] HUNT_KEEP = {0.0, 8.0};
    public static final Set<String> ARROWS = Set.of(M + "arrow", M + "spectral_arrow", M + "tipped_arrow");
    public static final String SHIELD = M + "shield";
    public static final String TRIDENT = M + "trident";
    public static final Set<Kind> MELEE_KINDS = Set.of(Kind.SWORD, Kind.AXE, Kind.TRIDENT, Kind.SPEAR, Kind.MACE);
    /** Swung through Player.attack: they crit. */
    public static final Set<Kind> SWING_KINDS = Set.of(Kind.SWORD, Kind.AXE, Kind.TRIDENT, Kind.MACE);
    /** A fall must pass this many blocks to smash (MaceItem.canSmashAttack: fallDistance > 1.5). */
    public static final double SMASH_MIN_FALL = 1.5;

    public enum Kind {
        SWORD, AXE, SPEAR, TRIDENT, BOW, MACE
    }

    /**
     * @param damage per hit, the player's base 1 included; bow: a full-draw arrow
     * @param cooldown ticks to full strength (bow: the full draw)
     * @param charge a spear's KineticWeapon damage multiplier, 0 for any other
     */
    public record Weapon(String item, Kind kind, double damage, double cooldown, double charge) {
        public Weapon(String item, Kind kind, double damage, double cooldown) {
            this(item, kind, damage, cooldown, 0.0);
        }

        public boolean crits() {
            return SWING_KINDS.contains(kind);
        }

        /** The hit of its best technique: a crit, or a spear's charge. */
        public double hit() {
            if (charge != 0) return 1 + Math.floor(CHARGE_SPEED * charge);
            return damage * (crits() ? CRIT : 1);
        }

        /** Uses a hit spends (the Weapon component: axes 2, the rest 1). */
        public int wear() {
            return kind == Kind.AXE ? 2 : 1;
        }

        /** Ticks between full-strength hits (a crit waits for its jump, a charge for its next pass). */
        public double cycle() {
            if (charge != 0) return CHARGE_CYCLE;
            return Math.max(cooldown, crits() ? CRIT_CYCLE : 1);
        }

        /** Damage per tick with the best technique (crits where they apply). */
        public double dps() {
            return hit() / cycle();
        }

        public int hitsToKill(double health) {
            return Math.max(1, (int) Math.ceil(health / hit() - 1e-9));
        }
    }

    /** Every weapon by item id, in table order. */
    public static final Map<String, Weapon> ALL = table();
    /** Melee weapons, best damage per tick first. */
    public static final List<String> MELEE_RANKED = ranked();

    private Weapons() {
    }

    public static Optional<Weapon> of(String item) {
        return Optional.ofNullable(ALL.get(item));
    }

    // --- enchantments and armor (26.3: enchantment/*.json, CombatRules, LivingEntity.actuallyHurt) ---------------------

    public static final String SHARPNESS = M + "sharpness";
    public static final String SMITE = M + "smite";
    public static final String BANE_OF_ARTHROPODS = M + "bane_of_arthropods";
    public static final String BREACH = M + "breach";
    public static final String MACE = M + "mace";
    public static final String DENSITY = M + "density";
    public static final String WIND_BURST = M + "wind_burst";
    private static final double FALL_ACCEL = 0.08, FALL_DRAG = 0.98;
    /** Armor points the game counts at most (CombatRules clamps the blocked share to 20 of 25). */
    private static final double ARMOR_CAP = 20, ARMOR_SHARE = 25;
    /** Each Breach level takes this much off the blocked fraction (enchantment/breach.json armor_effectiveness). */
    private static final String FIRE_ASPECT = M + "fire_aspect";
    /** A Fire Aspect level sets the target alight for 4 seconds. */
    private static final double BURN_SECONDS_PER_LEVEL = 4;
    private static final double BREACH_PER_LEVEL = 0.15;
    /** Smite and Bane of Arthropods: 2.5 a level; Density: half a point a level per fallen block. */
    private static final double SMITE_PER_LEVEL = 2.5, DENSITY_PER_BLOCK_LEVEL = 0.5;

    /**
     * The damage of the weapon's best technique (a crit, or a spear's charge) against {@code foe}: the base hit plus what
     * the weapon's enchantments add, then the foe's armor and its enchantment protection. Enchantments count on a melee
     * weapon only; Breach on a mace only.
     */
    public static double hit(Weapon w, Map<String, Integer> enchantments, Foe foe) {
        return landed(w, w.hit(), enchantments, foe);
    }

    /** As {@link #hit}, for a plain (uncritted) blow: the hit-and-back and shielded fights. */
    public static double plainHit(Weapon w, Map<String, Integer> enchantments, Foe foe) {
        return landed(w, w.damage(), enchantments, foe);
    }

    /** Hits {@link #hit} needs to bring down {@code health}. */
    public static int hitsToKill(Weapon w, Map<String, Integer> enchantments, Foe foe, double health) {
        return hitsFor(hit(w, enchantments, foe), health);
    }

    /** Hits {@link #plainHit} needs to bring down {@code health}. */
    public static int plainHitsToKill(Weapon w, Map<String, Integer> enchantments, Foe foe, double health) {
        return hitsFor(plainHit(w, enchantments, foe), health);
    }

    private static int hitsFor(double perHit, double health) {
        if (perHit <= 0) return Integer.MAX_VALUE;
        return Math.max(1, (int) Math.ceil(health / perHit - 1e-9));
    }

    private static double landed(Weapon w, double base, Map<String, Integer> enchantments, Foe foe) {
        boolean melee = MELEE_KINDS.contains(w.kind());
        boolean arrow = Kind.BOW.equals(w.kind());
        double raw = base + (melee ? enchantBonus(enchantments, foe.type()) : 0) + (arrow ? powerBonus(enchantments) : 0)
                + impalingBonus(w, enchantments, foe.type());
        int breach = MACE.equals(w.item()) ? level(enchantments, BREACH) : 0;
        double afterArmor = reduceByArmor(raw, foe.armor(), breach);
        double points = Math.min(ARMOR_CAP, Math.max(0, foe.armor().protection()));
        double blow = afterArmor * (1 - points / ARMOR_SHARE);
        double burn = melee ? fireBonus(level(enchantments, FIRE_ASPECT), w.cooldown(), foe.type())
                : arrow && level(enchantments, FLAME) > 0 ? flameBonus(w.cooldown(), foe.type()) : 0;
        return blow + burn;
    }

    public static final String POWER = M + "power", FLAME = M + "flame", IMPALING = M + "impaling";
    /** Full-draw arrow speed, blocks a tick: an arrow does ceil(speed * its base), the base being 2 plus Power's share. */
    private static final double ARROW_SPEED = 3.0;
    private static final double IMPALING_PER_LEVEL = 2.5, FLAME_SECONDS = 5;
    /** What Power adds to a full-draw arrow: its base grows by 0.5 a level + 0.5 and the arrow does 3 times that, rounded up. */
    public static double powerBonus(Map<String, Integer> enchantments) {
        int level = level(enchantments, POWER);
        return level <= 0 ? 0 : Math.ceil(ARROW_SPEED * (2 + 0.5 * level + 0.5)) - ARROW_SPEED * 2;
    }

    /** What Flame adds to one arrow: the 5 s burn does 1 a second, so a shot earns the seconds until the next one. */
    public static double flameBonus(double cooldownTicks, String type) {
        if (type != null && Profiles.FIRE_IMMUNE.contains(type)) return 0;
        return Math.min(FLAME_SECONDS, cooldownTicks / 20.0);
    }

    /** Impaling adds 2.5 a level against the aquatic mobs, to a trident only. */
    private static double impalingBonus(Weapon w, Map<String, Integer> enchantments, String type) {
        int level = level(enchantments, IMPALING);
        return Kind.TRIDENT.equals(w.kind()) && level > 0 && type != null && Profiles.AQUATIC.contains(type) ? IMPALING_PER_LEVEL * level : 0;
    }

    /**
     * What a Fire Aspect burn adds to one blow: the burn lasts 4 s a level and does 1 a second, past armor, so each blow
     * earns the seconds until the next one, up to what the level gives. Nothing on a fireproof mob.
     */
    public static double fireBonus(int level, double cooldownTicks, String type) {
        if (level <= 0 || (type != null && Profiles.FIRE_IMMUNE.contains(type))) return 0;
        return Math.min(BURN_SECONDS_PER_LEVEL * level, cooldownTicks / 20.0);
    }

    private static int level(Map<String, Integer> enchantments, String id) {
        return enchantments.getOrDefault(id, 0);
    }

    /**
     * What Sharpness, Smite and Bane of Arthropods add to a blow on a target of {@code type}: Sharpness 0.5 a level + 0.5,
     * Smite 2.5 a level on the undead, Bane of Arthropods 2.5 a level on the arthropods.
     */
    public static double enchantBonus(Map<String, Integer> enchantments, String type) {
        double bonus = 0;
        int sharp = level(enchantments, SHARPNESS);
        if (sharp > 0) bonus += 0.5 * sharp + 0.5;
        int smite = level(enchantments, SMITE);
        if (smite > 0 && type != null && Profiles.UNDEAD.contains(type)) bonus += SMITE_PER_LEVEL * smite;
        int bane = level(enchantments, BANE_OF_ARTHROPODS);
        if (bane > 0 && type != null && Profiles.SENSITIVE_TO_BANE.contains(type)) bonus += SMITE_PER_LEVEL * bane;
        return bonus;
    }

    /**
     * What is left of {@code damage} after armor, CombatRules.getDamageAfterAbsorb: the share blocked is
     * clamp(armor - damage / (2 + toughness / 4), armor / 5, 20) / 25, and each Breach level takes 0.15 off that share
     * (clamped to 0..1) before it is applied. Enchantment protection is a separate step.
     */
    public static double reduceByArmor(double damage, Armor armor, int breach) {
        double points = armor.points();
        double g = Math.min(Math.max(points - damage / (2 + armor.toughness() / 4), points / 5), ARMOR_CAP);
        double blocked = Math.min(1, Math.max(0, g / ARMOR_SHARE - BREACH_PER_LEVEL * Math.max(0, breach)));
        return damage * (1 - blocked);
    }

    /**
     * What Density adds to a mace smash: half a point a level for each block fallen (enchantment/density.json
     * smash_damage_per_fallen_block).
     */
    public static double densityBonus(int level, double fallBlocks) {
        if (level <= 0 || fallBlocks <= 0) return 0;
        return DENSITY_PER_BLOCK_LEVEL * level * fallBlocks;
    }

    /**
     * What a fall of {@code fall} blocks adds to a mace blow (MaceItem.getAttackDamageBonus): 4 a block to 3, 2 a block to
     * 8, then 1 a block, plus Density's half a point a level a block; nothing unless the fall passes
     * {@link #SMASH_MIN_FALL}.
     */
    public static double smash(double fall, int density) {
        if (fall <= SMASH_MIN_FALL) return 0;
        double bonus;
        if (fall <= 3) bonus = 4 * fall;
        else if (fall <= 8) bonus = 12 + 2 * (fall - 3);
        else bonus = 22 + (fall - 8);
        return bonus + densityBonus(density, fall);
    }

    /**
     * The mace's blow after a fall of {@code fall} blocks: its base plus {@link #smash}, never a crit (a smash is not a
     * jump crit), then Breach, armor and enchantment protection as for any blow.
     */
    public static double smashHit(Weapon mace, Map<String, Integer> enchantments, Foe foe, double fall) {
        return landed(mace, mace.damage() + smash(fall, level(enchantments, DENSITY)), enchantments, foe);
    }

    /**
     * As {@link #smashHit(Weapon, Map, Foe, double)}, {@code ticks} after the mace was taken in hand, which starts its swing
     * afresh. As Player.attack has it, only the base (0.2 + 0.8 s² of it) and the enchantments (s of them) wait for the
     * strength s; the fall's bonus counts whole.
     */
    public static double smashHit(Weapon mace, Map<String, Integer> enchantments, Foe foe, double fall, int ticks) {
        double s = Math.min(1, (ticks + 0.5) / mace.cooldown());
        double unready = mace.damage() * 0.8 * (1 - s * s) + (1 - s) * enchantBonus(enchantments, foe.type());
        return landed(mace, mace.damage() - unready + smash(fall, level(enchantments, DENSITY)), enchantments, foe);
    }

    /**
     * How high a smash throws its own striker back up: 0 without Wind Burst. The burst goes off at the striker's feet and
     * pushes it straight up by its knockback multiplier (enchantment/wind_burst.json: 1.2, 1.75, 2.2, then 1.5 + 0.35 a level).
     */
    public static double bounce(Map<String, Integer> enchantments) {
        int level = level(enchantments, WIND_BURST);
        if (level <= 0) return 0;
        double v = level <= BURST.length ? BURST[level - 1] : 1.5 + 0.35 * level, up = 0;
        for (; v > 0; v = (v - FALL_ACCEL) * FALL_DRAG) up += v;
        return up;
    }

    private static final double[] BURST = {1.2, 1.75, 2.2};

    public static final String RIPTIDE = M + "riptide";

    /** Blocks a Riptide throw lifts a body straight up out of water, by enchantment level (simulator, pitch -90: 9.57, 18.79, 30.16; RiptideLiftTest keeps these equal to it). 0 with no level; a level past the table's third is the third. */
    public static double riptidePeak(int level) {
        if (level <= 0) return 0;
        return RIPTIDE_PEAK[Math.min(level, RIPTIDE_PEAK.length) - 1];
    }

    private static final double[] RIPTIDE_PEAK = {9.57, 18.79, 30.16};

    /** How far to the side of the body a target may stand for a Riptide rise, which goes straight up, to come down on it. */
    public static final double RIPTIDE_GAP = 4;
    /** The least climb a dive is worth the rockets for (DiveLogic.MIN_HEIGHT; DiveHeightTest keeps them equal). */
    public static final double DIVE_MIN = 12;
    /** The highest one rocket's flight takes the body: the first CLIMB entry less its margin (DiveLogic.CLIMB[0] - CLIMB_MARGIN). */
    public static final double DIVE_MAX = 40.1;

    /** How high a dive can climb with {@code room} open blocks over the body: 0 when that is too little. */
    public static double divePeak(double room) {
        return room < DIVE_MIN ? 0 : Math.min(room, DIVE_MAX);
    }

    /** Ticks a body takes to fall {@code blocks} from rest: v = (v + 0.08) x 0.98 a tick, summed until it has gone that far. */
    public static int fallTicks(double blocks) {
        double v = 0, d = 0;
        int ticks = 0;
        while (d < blocks - 1e-9 && ticks < 1000) {
            v = (v + FALL_ACCEL) * FALL_DRAG;
            d += v;
            ticks++;
        }
        return ticks;
    }

    /**
     * Ticks a body thrown upward takes to reach {@code blocks} over where it left: the climb run back from its top, where
     * the tick before a speed of v was v / 0.98 + 0.08. Drag works with gravity on the way up, so it is quicker than the fall.
     */
    public static int riseTicks(double blocks) {
        double v = 0, d = 0;
        int ticks = 0;
        while (d < blocks - 1e-9 && ticks < 1000) {
            v = v / FALL_DRAG + FALL_ACCEL;
            d += v;
            ticks++;
        }
        return ticks;
    }

    /** Pickaxes and shovels as clubs, best damage per tick first: no weapon to go looking for a fight with, but better than a fist. */
    private static final List<String> TOOLS = tools();

    /** The tool held that hits hardest, for a body with no weapon; null when it holds none (a hoe hits like a fist). */
    public static String improvised(Inventory inventory) {
        for (String tool : TOOLS) if (inventory.count(tool) > 0) return tool;
        return null;
    }

    private static List<String> tools() {
        Map<String, Double> perTick = new LinkedHashMap<>();
        // what the material adds to the damage; the player's base 1 and the tool's own (pickaxe 1, shovel 1.5) come on top
        Object[][] materials = {{"wooden", 0}, {"golden", 0}, {"stone", 1}, {"copper", 1}, {"iron", 2}, {"diamond", 3}, {"netherite", 4}};
        for (Object[] m : materials) {
            perTick.put(M + m[0] + "_pickaxe", (2 + (int) m[1]) * 1.2 / 20);
            perTick.put(M + m[0] + "_shovel", (2.5 + (int) m[1]) * 1.0 / 20);
        }
        return perTick.entrySet().stream().sorted(Map.Entry.<String, Double>comparingByValue().reversed()).map(Map.Entry::getKey).toList();
    }

    private static Map<String, Weapon> table() {
        Map<String, Weapon> out = new LinkedHashMap<>();
        Object[][] swords = {{"wooden", 4}, {"golden", 4}, {"stone", 5}, {"copper", 5}, {"iron", 6}, {"diamond", 7}, {"netherite", 8}};
        for (Object[] s : swords) add(out, s[0] + "_sword", Kind.SWORD, (int) s[1], 12.5, 0);
        // damage, attack speed
        Object[][] axes = {{"wooden", 7, 0.8}, {"golden", 7, 1.0}, {"stone", 9, 0.8}, {"copper", 9, 0.8}, {"iron", 9, 0.9},
                {"diamond", 9, 1.0}, {"netherite", 10, 1.0}};
        for (Object[] a : axes) add(out, a[0] + "_axe", Kind.AXE, (int) a[1], 20 / (double) a[2], 0);
        // jab damage, swing seconds, charge damage multiplier (COMBAT_MECHANICS section 4)
        Object[][] spears = {{"wooden", 1, 0.65, 0.7}, {"golden", 1, 0.95, 0.7}, {"stone", 2, 0.75, 0.82}, {"copper", 2, 0.85, 0.82},
                {"iron", 3, 0.95, 0.95}, {"diamond", 4, 1.05, 1.075}, {"netherite", 5, 1.15, 1.2}};
        for (Object[] s : spears) add(out, s[0] + "_spear", Kind.SPEAR, (int) s[1], (double) s[2] * 20, (double) s[3]);
        add(out, "trident", Kind.TRIDENT, 9, 20 / 1.1, 0);
        add(out, "mace", Kind.MACE, 6, 20 / 0.6, 0);
        add(out, "bow", Kind.BOW, 6, 20.0, 0);
        return Collections.unmodifiableMap(out);
    }

    private static void add(Map<String, Weapon> out, String name, Kind kind, double damage, double cooldown, double charge) {
        out.put(M + name, new Weapon(M + name, kind, damage, cooldown, charge));
    }

    private static List<String> ranked() {
        List<Weapon> melee = new ArrayList<>();
        for (Weapon w : ALL.values()) if (MELEE_KINDS.contains(w.kind())) melee.add(w);
        // stable: table order breaks ties. The mace is last: on the flat it is a slow club, its worth is the fall
        melee.sort(Comparator.comparing((Weapon w) -> w.kind() == Kind.MACE).thenComparingDouble(w -> -w.dps()));
        return melee.stream().map(Weapon::item).toList();
    }
}
