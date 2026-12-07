package com.vulpine.mcb.core.combat;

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
    /** An animal never fights back: shoot it from wherever, closing in past 8 blocks: {near, far}. */
    public static final double[] HUNT_KEEP = {0.0, 8.0};
    public static final Set<String> ARROWS = Set.of(M + "arrow", M + "spectral_arrow", M + "tipped_arrow");
    public static final String SHIELD = M + "shield";
    public static final String TRIDENT = M + "trident";
    public static final Set<Kind> MELEE_KINDS = Set.of(Kind.SWORD, Kind.AXE, Kind.TRIDENT, Kind.SPEAR);
    /** Swung through Player.attack: they crit. */
    public static final Set<Kind> SWING_KINDS = Set.of(Kind.SWORD, Kind.AXE, Kind.TRIDENT);

    public enum Kind {
        SWORD, AXE, SPEAR, TRIDENT, BOW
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
        add(out, "bow", Kind.BOW, 6, 20.0, 0);
        return Collections.unmodifiableMap(out);
    }

    private static void add(Map<String, Weapon> out, String name, Kind kind, double damage, double cooldown, double charge) {
        out.put(M + name, new Weapon(M + name, kind, damage, cooldown, charge));
    }

    private static List<String> ranked() {
        List<Weapon> melee = new ArrayList<>();
        for (Weapon w : ALL.values()) if (MELEE_KINDS.contains(w.kind())) melee.add(w);
        melee.sort(Comparator.comparingDouble((Weapon w) -> -w.dps()));  // stable: table order breaks ties
        return melee.stream().map(Weapon::item).toList();
    }
}
